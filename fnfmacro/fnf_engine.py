"""프나펑 자동 매크로 - 감지/타이밍 엔진 (화면·키보드와 무관한 순수 계산 부분).

좌표계: 받는 이미지(띠)의 r 번째 줄 위치 p = pa + r
  p = 판정 화살표 중심에서 노트가 오는 쪽으로 잰 거리(픽셀). 0 = 판정 중심, 음수 = 지나친 쪽.
노트 머리(줄에서 가장 넓은 부분)를 추적해 속도를 재고, 중심이 0 에 오는 순간에 키를 누른다.
누른 뒤 노트가 사라진 위치로 '늦게/빨리 눌렀는지'를 재서 타이밍을 스스로 맞춘다.
"""
from collections import deque
import statistics


class _Track:
    __slots__ = ("t", "p", "last_t", "last_p", "press_t", "slope", "miss", "committed", "off_used", "align")

    def __init__(self, t, p):
        self.t = [t]
        self.p = [p]
        self.last_t = t
        self.last_p = p
        self.press_t = None
        self.slope = None
        self.miss = 0
        self.committed = False
        self.off_used = 0.0
        self.align = None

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
        self.tail_upd = -1e9
        self.tail_far = None
        self.tail_moved = -1e9
        self.hits = 0
        self.d_samples = deque(maxlen=15)
        self.d = 0.0


class Engine:
    def __init__(self, lane_w, pa, s0, s1, lanes=4, offset=0.0, auto_offset=-0.02, auto=True,
                 min_hold=0.06, sat=0.45, val=100, col_stride=2):
        self.lw = float(lane_w)
        self.pa = float(pa)        # 띠 0번 줄의 위치 (판정 중심 너머, 음수)
        self.s0 = float(s0)        # 이 위치를 지나면 누르기 시각 확정
        self.s1 = float(s1)
        self.n = lanes
        self.user_offset = offset
        self.auto_offset = auto_offset
        self.auto = auto
        self.min_hold = min_hold
        self.sat100 = int(sat * 100)
        self.val = int(val)
        self.cs = col_stride
        self.v = None
        self.v_samples = deque(maxlen=9)
        self.cal = deque(maxlen=21)     # 이상적인 오프셋 표본
        self.errs = deque(maxlen=40)    # 잰 오차 (초, +면 늦음)
        self.L = [_Lane() for _ in range(lanes)]
        self.prev_mask = None
        self.frames = 0
        self.notes = 0
        self._cols = None

    @property
    def offset(self):
        return self.user_offset + (self.auto_offset if self.auto else 0.0)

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
        """bgra: (H, W, 3|4) uint8, r 번째 줄 = 위치 pa + r. t: 찍은 시각(초)."""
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
        pa, s0, lw = self.pa, self.s0, self.lw
        rb = int(round(s0 - pa))            # s0 에 해당하는 줄
        boundary = None
        for (r0, r1) in segs:
            if r0 <= rb + 1 <= r1 + 1 and r1 >= rb:
                boundary = (r1, r1 >= H - 2)
            elif r0 > rb + 1 and r1 < H - 2:
                length = r1 - r0 + 1
                if 0.6 * lw <= length <= 1.05 * lw:
                    inside = [(q0 + q1) / 2.0 for q0, q1 in peaks if q0 >= r0 and q1 <= r1]
                    if len(inside) == 1:   # 혼자 있는 노트: 가장 넓은 곳과 중심의 차이 보정값
                        ln.d_samples.append(inside[0] - (r0 + r1) / 2.0)
                        if len(ln.d_samples) >= 5:
                            ln.d = statistics.median(ln.d_samples)
        # 노트 머리 = 줄에서 가장 넓은 부분 (꼬리·스플래시는 좁아서 제외)
        centers = sorted(pa + (q0 + q1) / 2.0 - ln.d for q0, q1 in peaks if q0 > 1 and q1 < H - 2)

        # ---- 노트 추적
        used = [False] * len(centers)
        for tr in sorted(ln.tracks, key=lambda x: x.last_p):
            dt = t - tr.last_t
            v = self.v or tr.slope
            if tr.committed and tr.align is not None and self.v:
                # 누른 뒤에는 예상 궤도에 딱 맞는 것만 노트로 봄 (번쩍임·이펙트 제외)
                pred = self.v * (tr.align - t)
                w = max(8.0, 0.35 * self.v * dt)
                lo, hi = pred - w, min(pred + w, tr.last_p + 4)
            elif v:
                pred = tr.last_p - v * dt
                w = 0.12 * lw + 0.5 * v * dt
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
                if not tr.committed:
                    self._estimate(tr)
            else:
                tr.miss += 1
        for j, pe in enumerate(centers):
            if not used[j] and pe > s0:
                ln.tracks.append(_Track(t, pe))

        keep = []
        for tr in ln.tracks:
            v = self.v or tr.slope or 0
            if not tr.committed:
                ppred = tr.last_p - v * (t - tr.last_t)
                soon = tr.press_t is not None and tr.press_t - t < 0.07 and len(tr.t) >= 3
                if soon or tr.last_p <= s0 + 0.1 * lw or (tr.miss > 0 and ppred <= s0 + 0.25 * lw):
                    self._commit(ln, tr, t)
                    tr.committed = True
                elif tr.miss > 4:
                    self._commit(ln, tr, t)
                    continue
            if tr.committed and tr.miss > 0:
                self._calibrate(tr, t, centers)
                continue
            if tr.miss > 4:
                continue
            keep.append(tr)
        ln.tracks = keep

        # ---- 꼬리(롱노트) / 노트 뒤끝 → 떼는 시각
        if boundary is not None:
            r1, to_end = boundary
            far = pa + r1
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
        if n < 2:
            return
        travel = tr.p[0] - tr.p[-1]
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
        if self.v:
            # 속도를 이미 알면 2장면만 봐도 됨 (움직임이 속도와 맞는지만 확인)
            if travel < 0.04 * self.lw or (abs(slope - self.v) / self.v > 0.4 and n < 8):
                return
            v = self.v
        else:
            if n < 3 or travel < 0.2 * self.lw:
                return
            v = slope
        tr.slope = slope
        est = sum(a + b / v for a, b in zip(ts[-8:], ps[-8:])) / len(ts[-8:])
        tr.align = est
        tr.press_t = est + self.offset
        tr.off_used = self.offset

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

    def _calibrate(self, tr, t, now_centers=()):
        """누른 뒤 노트가 사라짐 → 사라지기 직전 위치로 늦음/빠름을 잰다"""
        if tr.press_t is None or not self.v:
            return
        if not (tr.press_t - 0.02 <= t <= tr.press_t + 0.35):
            return                      # 우리가 누른 직후에 사라진 게 아님
        v = self.v
        ps, ts = tr.p, tr.t
        k = len(ps) - 1
        nt = t
        for _ in range(2):       # 마지막 걸음이 속도와 안 맞으면(이펙트) 한 장면 버림
            if k < 1:
                return
            dt = ts[k] - ts[k - 1]
            if dt > 0 and 0.75 * v * dt - 2 <= ps[k - 1] - ps[k] <= 1.3 * v * dt + 2:
                break
            nt = ts[k]
            k -= 1
        else:
            return
        lp, lt = ps[k], ts[k]
        if not (self.pa + 0.12 * self.lw < lp < 0.55 * self.lw):
            return                      # 띠 밖으로 나간 것(놓침) 등
        if nt - lt > 0.026:
            return                      # 화면을 너무 띄엄띄엄 봄 (느린 캡처) → 측정 안 함
        err = -lp / v + (nt - lt) / 2
        if abs(err) > 0.2:
            return
        self.errs.append(err)
        self.cal.append(tr.off_used - err)
        if self.auto and len(self.cal) >= 5:
            ideal = statistics.median(self.cal)
            self.auto_offset = max(-0.2, min(0.1, ideal - self.user_offset))

    def timing_ms(self):
        """최근 오차 중앙값(ms, +면 늦음)"""
        if len(self.errs) < 3:
            return None
        return round(statistics.median(list(self.errs)[-15:]) * 1000)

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
    돌려줌: (캡처 영역 dict, lane_w, pa, s0, s1)
    띠는 판정 중심 너머(pa<0)부터 노트가 오는 쪽 s1 까지."""
    x0, y0, x1, y1 = box
    lw = (x1 - x0) / 4.0
    cy = (y0 + y1) / 2.0
    pa = -0.8 * lw
    s0 = 0.62 * lw
    s1 = s0 + 3.0 * lw
    sl, st, sw, sh = screen
    if scroll == "down":       # 노트가 위에서 내려옴: p 가 클수록 위쪽
        top = int(round(cy - s1))
        bottom = int(round(cy - pa))
        if top < st:
            top = st
        if bottom > st + sh:
            bottom = st + sh
        pa = cy - bottom
    else:                      # 노트가 아래에서 올라옴: p 가 클수록 아래쪽
        top = int(round(cy + pa))
        bottom = int(round(cy + s1))
        if top < st:
            top = st
        if bottom > st + sh:
            bottom = st + sh
        pa = top - cy
    left = int(round(x0))
    width = int(round(4 * lw))
    h = max(4, bottom - top)
    region = {"left": left, "top": top, "width": width, "height": h}
    return region, lw, pa, s0, pa + h
