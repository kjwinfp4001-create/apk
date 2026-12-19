"""프나펑 자동 매크로 - 감지/타이밍 엔진 (화면·키보드와 무관한 순수 계산 부분).

좌표계: 받는 이미지는 '판정선 바깥쪽 띠'이고, 0번째 줄이 판정 화살표에 가장 가까운 줄이다.
줄 r 의 위치 p = s0 + r  (판정 화살표 중심에서 노트가 오는 쪽으로 잰 거리, 픽셀).
노트의 앞쪽 끝(판정선에 가까운 끝)을 계속 추적해서 속도를 재고,
노트 중심이 판정 화살표 중심에 오는 순간을 예측해 그때 키를 누른다.
"""
from collections import deque
import statistics


class _Track:
    __slots__ = ("t", "p", "last_t", "last_p", "press_t", "slope", "miss")

    def __init__(self, t, p):
        self.t = [t]
        self.p = [p]
        self.last_t = t
        self.last_p = p
        self.press_t = None
        self.slope = None
        self.miss = 0

    def add(self, t, p):
        self.t.append(t)
        self.p.append(p)
        self.last_t = t
        self.last_p = p
        self.miss = 0


class _Lane:
    def __init__(self):
        self.tracks = []
        self.presses = []          # 예약된 누르기 시각 (정렬)
        self.held = False
        self.press_time = -1e9     # 마지막으로 누른 시각
        self.last_press = -1e9
        self.tail_end = -1e9       # 꼬리(롱노트)/노트 뒤끝이 판정 중심에 닿는 예상 시각
        self.tail_upd = -1e9       # tail_end 를 마지막으로 갱신한 시각
        self.tail_far = None
        self.tail_moved = -1e9
        self.hits = 0
        self.d_samples = deque(maxlen=15)
        self.d = 0.0


class Engine:
    def __init__(self, lane_w, s0, s1, lanes=4, offset=0.0, min_hold=0.06,
                 sat=0.45, val=100, col_stride=2):
        self.lw = float(lane_w)
        self.s0 = float(s0)
        self.s1 = float(s1)
        self.n = lanes
        self.offset = offset
        self.min_hold = min_hold
        self.sat100 = int(sat * 100)
        self.val = int(val)
        self.cs = col_stride
        self.v = None
        self.v_samples = deque(maxlen=9)
        self.L = [_Lane() for _ in range(lanes)]
        self.prev_mask = None
        self.frames = 0
        self.notes = 0
        self._cols = None

    # ------------------------------------------------------------ 색 판정
    def colored(self, bgra):
        import numpy as np
        a = bgra[:, ::self.cs, :3]
        mx = a.max(axis=2).astype(np.int16)
        mn = a.min(axis=2).astype(np.int16)
        return (mx >= self.val) & ((mx - mn) * 100 >= self.sat100 * mx)

    def _lane_cols(self, w):
        if self._cols is None or self._cols[0] != w:
            cols = []
            for i in range(self.n):
                a = int((i * self.lw + 0.04 * self.lw) / self.cs)
                b = int(((i + 1) * self.lw - 0.04 * self.lw) / self.cs)
                cols.append((max(0, a), min(w, max(a + 1, b))))
            self._cols = (w, cols)
        return self._cols[1]

    # ------------------------------------------------------------ 프레임 처리
    def process(self, bgra, t):
        """bgra: (H, W, 4) uint8, 0번 줄 = 판정선에 가장 가까운 줄. t: 찍은 시각(초)."""
        m = self.colored(bgra)
        if self.prev_mask is not None and self.prev_mask.shape == m.shape and (m == self.prev_mask).all():
            return False          # 게임 화면이 아직 안 바뀜
        self.prev_mask = m
        self.frames += 1
        H = m.shape[0]
        cols = self._lane_cols(m.shape[1])
        for i in range(self.n):
            a, b = cols[i]
            span = b - a
            cnt = m[:, a:b].sum(axis=1)
            k = 2 if span < 40 else 3
            segs = self._segments(cnt >= k)
            peaks = self._segments(cnt >= max(k, 0.55 * span))
            self._lane_update(i, segs, peaks, H, t)
        return True

    @staticmethod
    def _segments(cov):
        segs = []
        start = None
        last = -1
        for r, c in enumerate(cov.tolist()):
            if c:
                if start is None:
                    start = r
                elif r - last - 1 > 2:
                    segs.append((start, last))
                    start = r
                last = r
        if start is not None:
            segs.append((start, last))
        return segs

    def _lane_update(self, i, segs, peaks, H, t):
        ln = self.L[i]
        s0 = self.s0
        lw = self.lw
        boundary = None
        for (r0, r1) in segs:
            if r0 <= 1:
                boundary = (r1, r1 >= H - 2)
            elif r1 < H - 2:
                length = r1 - r0 + 1
                if 0.6 * lw <= length <= 1.05 * lw:
                    inside = [(q0 + q1) / 2.0 for q0, q1 in peaks if q0 >= r0 and q1 <= r1]
                    if len(inside) == 1:   # 혼자 있는 노트: 가장 넓은 곳과 중심의 차이 보정값
                        ln.d_samples.append(inside[0] - (r0 + r1) / 2.0)
                        if len(ln.d_samples) >= 5:
                            ln.d = statistics.median(ln.d_samples)
        # 노트 머리 = 줄에서 가장 넓은 부분 (꼬리·스플래시는 좁아서 제외)
        centers = [s0 + (q0 + q1) / 2.0 - ln.d for q0, q1 in peaks if q0 > 1 and q1 < H - 2]

        # ---- 노트 추적
        centers.sort()
        used = [False] * len(centers)
        for tr in sorted(ln.tracks, key=lambda x: x.last_p):
            dt = t - tr.last_t
            if self.v:
                pred = tr.last_p - self.v * dt
                w = 0.12 * lw + 0.5 * self.v * dt
                lo, hi = pred - w, min(pred + w, tr.last_p + 4)
            else:
                pred = tr.last_p
                lo, hi = tr.last_p - 8000 * dt - 4, tr.last_p + 4
            best = None
            for j, pe in enumerate(centers):
                if used[j] or pe < lo or pe > hi:
                    continue
                if best is None or abs(pe - pred) < abs(centers[best] - pred):
                    best = j
            if best is not None:
                used[best] = True
                tr.add(t, centers[best])
                self._estimate(tr)
            else:
                tr.miss += 1
        for j, pe in enumerate(centers):
            if not used[j]:
                ln.tracks.append(_Track(t, pe))

        # 판정선 근처까지 온(또는 놓친) 트랙 정리
        keep = []
        for tr in ln.tracks:
            ppred = tr.last_p - (self.v or tr.slope or 0) * (t - tr.last_t)
            arrived = tr.miss > 0 and ppred <= s0 + 0.25 * lw
            if arrived or tr.miss > 4:
                self._commit(ln, tr, t)
            else:
                keep.append(tr)
        ln.tracks = keep

        # ---- 꼬리(롱노트) / 노트 뒤끝 → 떼는 시각
        if boundary is not None:
            r1, to_end = boundary
            far = s0 + r1
            v = self.v or 900.0
            if to_end:
                ln.tail_end = max(ln.tail_end, t + far / v + 0.03)
                ln.tail_upd = t
                ln.tail_far = None
                ln.tail_moved = t
            else:
                moved = ln.tail_far is None or far < ln.tail_far - 0.5 or far > ln.tail_far + 0.1 * lw
                if moved:
                    ln.tail_far = far
                    ln.tail_moved = t
                    ln.tail_end = t + far / v
                    ln.tail_upd = t
                elif t - ln.tail_moved < 0.12:
                    ln.tail_upd = t
        else:
            ln.tail_far = None

    def _estimate(self, tr):
        n = len(tr.t)
        if n < 3:
            return
        travel = tr.p[0] - tr.p[-1]
        if travel < 0.2 * self.lw:
            return
        ts, ps = tr.t[-10:], tr.p[-10:]
        mt = sum(ts) / len(ts)
        mp = sum(ps) / len(ps)
        num = sum((a - mt) * (b - mp) for a, b in zip(ts, ps))
        den = sum((a - mt) ** 2 for a in ts)
        if den <= 0:
            return
        slope = -num / den
        if not (60 <= slope <= 12000):
            return
        tr.slope = slope
        if self.v:
            if abs(slope - self.v) / self.v > 0.4 and n < 8:
                return
            v = self.v
        else:
            v = slope
        est = sum(a + b / v for a, b in zip(ts[-8:], ps[-8:])) / len(ts[-8:])
        tr.press_t = est + self.offset

    def _commit(self, ln, tr, t):
        if tr.press_t is None:
            return
        if tr.slope and len(tr.t) >= 4:
            self.v_samples.append(tr.slope)
            self.v = statistics.median(self.v_samples)
        pt = tr.press_t
        if pt < t - 0.05:
            return
        for k, q in enumerate(ln.presses):
            if abs(q - pt) < 0.04:
                ln.presses[k] = (q + pt) / 2
                return
        if abs(ln.last_press - pt) < 0.04:
            return
        ln.presses.append(pt)
        ln.presses.sort()
        self.notes += 1

    # ------------------------------------------------------------ 키 이벤트
    def _release_time(self, ln):
        rel = ln.press_time + self.min_hold
        if ln.tail_upd >= ln.press_time - 0.3:
            rel = max(rel, ln.tail_end)
        if ln.presses:
            rel = min(rel, ln.presses[0] - 0.012)
        return min(rel, ln.press_time + 12.0)

    def next_event_time(self):
        best = None
        for ln in self.L:
            if ln.presses:
                q = ln.presses[0]
                best = q if best is None else min(best, q)
            if ln.held:
                q = self._release_time(ln)
                best = q if best is None else min(best, q)
        return best

    def due_events(self, now):
        ev = []
        for i, ln in enumerate(self.L):
            if ln.held and now >= self._release_time(ln):
                ln.held = False
                ev.append((i, False))
            if ln.presses and ln.presses[0] <= now:
                pt = ln.presses.pop(0)
                if ln.held:
                    ev.append((i, False))
                ln.held = True
                ln.press_time = pt
                ln.last_press = pt
                ln.hits += 1
                ev.append((i, True))
        return ev

    def release_all(self):
        ev = []
        for i, ln in enumerate(self.L):
            if ln.held:
                ln.held = False
                ev.append((i, False))
            ln.presses.clear()
        return ev


def geometry(box, scroll, screen):
    """box=(x0,y0,x1,y1): 판정 화살표 4개를 감싼 사각형. screen=(left, top, width, height).
    돌려줌: (캡처 영역 dict, lane_w, s0, s1)"""
    x0, y0, x1, y1 = box
    lw = (x1 - x0) / 4.0
    cy = (y0 + y1) / 2.0
    s0 = 0.62 * lw
    s1 = s0 + 2.0 * lw
    sl, st, sw, sh = screen
    if scroll == "down":
        top = int(round(cy - s1))
        if top < st:
            s1 -= st - top
            top = st
        bottom = int(round(cy - s0))
    else:
        top = int(round(cy + s0))
        bottom = int(round(cy + s1))
        if bottom > st + sh:
            s1 -= bottom - (st + sh)
            bottom = st + sh
    left = int(round(x0))
    width = int(round(4 * lw))
    region = {"left": left, "top": top, "width": width, "height": max(4, bottom - top)}
    return region, lw, s0, s0 + region["height"]
