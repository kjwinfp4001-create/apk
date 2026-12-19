"""시험용 가짜 프나펑 화면 (pygame).

- 회색 판정 화살표 4개, 색 노트(보라/하늘/초록/빨강), 롱노트 꼬리(반투명), 누르면 빛남, Sick 이펙트(스플래시)
- 키 입력(방향키/DFJK) 또는 UDP 로 받은 입력을 판정해서 결과를 json 으로 저장
사용: python fakefnf.py --scroll up --speed 900 --seconds 40 --out result.json [--udp 47777]
"""
import argparse
import json
import math
import os
import random
import socket
import sys
import time

COLORS = [(194, 75, 153), (0, 255, 255), (18, 250, 5), (249, 57, 63)]
GREY = (135, 163, 173)
W, H = 1280, 720
LW = 112

# 위쪽 화살표 모양 (단위: 노트 크기 1, 중심 0)
_UP = [(0, -0.47), (0.47, 0.0), (0.2, 0.0), (0.2, 0.47), (-0.2, 0.47), (-0.2, 0.0), (-0.47, 0.0)]
_ROT = [-90, 180, 0, 90]  # 왼, 아래, 위, 오른


def arrow_pts(lane, cx, cy, size):
    a = math.radians(_ROT[lane])
    ca, sa = math.cos(a), math.sin(a)
    return [(cx + (x * ca - y * sa) * size, cy + (x * sa + y * ca) * size) for x, y in _UP]


def make_chart(seconds, seed=1, bpm=150):
    rnd = random.Random(seed)
    beat = 60.0 / bpm
    t = 2.0
    notes = []
    while t < seconds - 1.0:
        kind = rnd.random()
        if kind < 0.35:      # 단타
            notes.append([t, rnd.randrange(4), 0.0])
            t += beat * rnd.choice([0.5, 1.0])
        elif kind < 0.5:     # 동시치기
            a, b = rnd.sample(range(4), 2)
            notes.append([t, a, 0.0])
            notes.append([t, b, 0.0])
            t += beat
        elif kind < 0.65:    # 연타 (같은 줄 8분/16분)
            ln = rnd.randrange(4)
            step = rnd.choice([0.5, 0.25])
            for k in range(4):
                notes.append([t + k * beat * step, ln, 0.0])
            t += beat * 2
        elif kind < 0.82:    # 16분 계단
            for k in range(6):
                notes.append([t + k * beat * 0.25, (k if rnd.random() < 0.5 else 3 - k % 4) % 4, 0.0])
            t += beat * 2
        else:                # 롱노트
            ln = rnd.randrange(4)
            length = beat * rnd.choice([0.75, 1.5, 2.5])
            notes.append([t, ln, length])
            other = (ln + rnd.randrange(1, 4)) % 4
            notes.append([t + beat * 0.5, other, 0.0])
            notes.append([t + beat, other, 0.0])
            t += length + beat * 0.75
    notes.sort()
    return [{"t": n[0], "lane": n[1], "len": n[2], "hit": None, "drop": False, "done": False} for n in notes]


class FakeFNF:
    def __init__(self, scroll="up", speed=900.0, seconds=40, seed=1):
        import pygame
        self.pg = pygame
        self.scroll = scroll
        self.v = speed
        self.notes = make_chart(seconds, seed)
        self.seconds = seconds
        self.x0 = 690
        self.cy = 50 + 56 if scroll == "up" else H - 150 + 56 - 50
        self.sign = 1 if scroll == "up" else -1
        self.down = [False] * 4
        self.confirm = [-9.0] * 4
        self.splash = [-9.0] * 4
        self.holding = [None] * 4
        self.ghost = 0
        self.events = []
        self.combo = 0
        self.last_judge = ("", -9.0)
        self._font = None
        self.bg = self._make_bg()

    def lane_cx(self, i):
        return self.x0 + i * LW + LW / 2

    def box(self, jitter=0, seed=3):
        rnd = random.Random(seed)
        j = lambda: rnd.randint(-jitter, jitter)
        return [self.x0 + 3 + j(), self.cy - 52 + j(), self.x0 + 4 * LW - 3 + j(), self.cy + 52 + j()]

    def _make_bg(self):
        pg = self.pg
        s = pg.Surface((W, H))
        for y in range(H):
            k = y / H
            s.fill((int(25 + 20 * k), int(15 + 10 * k), int(45 + 30 * k)), (0, y, W, 1))
        rnd = random.Random(9)
        for _ in range(40):  # 어두운 건물 창문 (채도 높지만 어두움)
            c = rnd.choice([(90, 40, 20), (20, 60, 90), (80, 80, 10)])
            pg.draw.rect(s, c, (rnd.randrange(W), rnd.randrange(H), 18, 26))
        pg.draw.circle(s, (255, 60, 200), (200, 160), 60)   # 밝은 장식 (판정선과 먼 곳)
        return s

    # ---------------------------------------------------------- 그리기
    def render(self, surf, st):
        pg = self.pg
        surf.blit(self.bg, (0, 0))
        # 움직이는 어두운 배경 덩어리
        for k in range(3):
            x = int((st * 60 * (k + 1)) % (W + 200)) - 100
            pg.draw.circle(surf, (60, 30, 70), (x, 300 + k * 120), 70)
        # 판정 화살표
        for i in range(4):
            cx = self.lane_cx(i)
            age = st - self.confirm[i]
            if age < 0.15 or self.holding[i] is not None:
                pg.draw.polygon(surf, (255, 255, 255), arrow_pts(i, cx, self.cy, LW * 1.35))
                light = tuple(min(255, c + 60) for c in COLORS[i])
                pg.draw.polygon(surf, light, arrow_pts(i, cx, self.cy, LW * 1.05))
            elif self.down[i]:
                pale = tuple(int(c * 0.3 + 200 * 0.7) for c in COLORS[i])
                pg.draw.polygon(surf, pale, arrow_pts(i, cx, self.cy, LW * 0.95))
                pg.draw.polygon(surf, (20, 20, 20), arrow_pts(i, cx, self.cy, LW * 0.95), 3)
            else:
                pg.draw.polygon(surf, GREY, arrow_pts(i, cx, self.cy, LW))
                pg.draw.polygon(surf, (20, 20, 20), arrow_pts(i, cx, self.cy, LW), 3)
        # 노트 (꼬리 먼저)
        for n in self.notes:
            dy = (n["t"] - st) * self.v
            tail = n["len"] * self.v
            if dy > H + 200 or dy + tail < -H:
                continue
            i = n["lane"]
            cx = self.lane_cx(i)
            if n["len"] > 0 and not n["drop"] and not (n["done"] and n["hit"] is not None and st > n["t"] + n["len"]):
                a = dy
                if n["hit"] is not None and self.holding[i] is n:
                    a = max(dy, 0)
                b = dy + tail
                if b > a:
                    c = tuple(int(0.6 * x + 0.4 * 35) for x in COLORS[i])
                    y0 = self.cy + self.sign * a
                    y1 = self.cy + self.sign * b
                    top, bot = min(y0, y1), max(y0, y1)
                    tw = LW * 0.36
                    pg.draw.rect(surf, c, (cx - tw / 2, top, tw, bot - top))
            if n["hit"] is None:
                y = self.cy + self.sign * dy
                pg.draw.polygon(surf, COLORS[i], arrow_pts(i, cx, y, LW))
                pg.draw.polygon(surf, (10, 10, 10), arrow_pts(i, cx, y, LW), 3)
        # 스플래시
        for i in range(4):
            age = st - self.splash[i]
            if 0 <= age < 0.25:
                k = age / 0.25
                r = LW * (0.5 + 0.5 * k)
                cx = self.lane_cx(i)
                c = tuple(int(x * (1 - 0.6 * k)) for x in COLORS[i])
                for a in range(5):
                    ang = a * 72 + 20
                    px = cx + math.cos(math.radians(ang)) * r
                    py = self.cy + math.sin(math.radians(ang)) * r
                    pg.draw.circle(surf, c, (int(px), int(py)), int(LW * 0.13))

    def hud(self, surf, st):
        pg = self.pg
        if self._font is None:
            pg.font.init()
            self._font = pg.font.SysFont("arial", 26, bold=True)
            self._big = pg.font.SysFont("arial", 54, bold=True)
        hits = [n["hit"] for n in self.notes if n["hit"] is not None]
        sick = sum(1 for e in hits if abs(e) <= 0.045)
        good = len(hits) - sick
        miss = sum(1 for n in self.notes if n["hit"] is None and n["done"])
        txt = f"Sick {sick}   Good {good}   Miss {miss}   Combo {self.combo}   (TEST)"
        surf.blit(self._font.render(txt, True, (0, 0, 0)), (22, H - 48))
        surf.blit(self._font.render(txt, True, (255, 255, 255)), (20, H - 50))
        name, t = self.last_judge
        if name and st - t < 0.35:
            col = {"Sick!!": (255, 212, 0), "Good": (120, 220, 120), "Bad": (200, 120, 60), "Miss": (255, 70, 70)}[name]
            img = self._big.render(name, True, col)
            surf.blit(img, (W * 0.42 - img.get_width() / 2, H * 0.45 - (st - t) * 40))

    # ---------------------------------------------------------- 판정
    def key(self, lane, is_down, st):
        if is_down:
            if self.down[lane]:
                return
            self.down[lane] = True
            best = None
            for n in self.notes:
                if n["lane"] != lane or n["hit"] is not None or n["done"]:
                    continue
                if abs(st - n["t"]) <= 0.166:
                    best = n
                    break
                if n["t"] > st + 0.166:
                    break
            if best is None:
                self.ghost += 1
                return
            err = st - best["t"]
            best["hit"] = err
            self.combo += 1
            self.last_judge = ("Sick!!" if abs(err) <= 0.045 else "Good" if abs(err) <= 0.09 else "Bad", st)
            self.confirm[lane] = st
            if abs(err) <= 0.045:
                self.splash[lane] = st
            if best["len"] > 0:
                self.holding[lane] = best
            else:
                best["done"] = True
        else:
            if not self.down[lane]:
                return
            self.down[lane] = False
            n = self.holding[lane]
            if n is not None:
                if st < n["t"] + n["len"] - 0.12:
                    n["drop"] = True
                n["done"] = True
                self.holding[lane] = None

    def update(self, st):
        for i in range(4):
            n = self.holding[i]
            if n is not None and st >= n["t"] + n["len"]:
                n["done"] = True
                self.holding[i] = None
        for n in self.notes:
            if n["hit"] is None and not n["done"] and st > n["t"] + 0.166:
                n["done"] = True
                self.combo = 0
                self.last_judge = ("Miss", st)

    def results(self):
        hits = [n["hit"] for n in self.notes if n["hit"] is not None]
        miss = sum(1 for n in self.notes if n["hit"] is None)
        sick = sum(1 for e in hits if abs(e) <= 0.045)
        good = sum(1 for e in hits if 0.045 < abs(e) <= 0.09)
        bad = len(hits) - sick - good
        mean = sum(hits) / len(hits) if hits else 0
        sd = (sum((e - mean) ** 2 for e in hits) / len(hits)) ** 0.5 if hits else 0
        holds = [n for n in self.notes if n["len"] > 0]
        return {
            "notes": len(self.notes), "hit": len(hits), "miss": miss,
            "sick": sick, "good": good, "bad": bad,
            "mean_ms": round(mean * 1000, 1), "sd_ms": round(sd * 1000, 1),
            "holds": len(holds), "hold_drop": sum(1 for n in holds if n["drop"]),
            "ghost": self.ghost,
        }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--scroll", default="up")
    ap.add_argument("--speed", type=float, default=900)
    ap.add_argument("--seconds", type=float, default=40)
    ap.add_argument("--seed", type=int, default=1)
    ap.add_argument("--out", default="result.json")
    ap.add_argument("--box", default="box.json")
    ap.add_argument("--udp", type=int, default=0)
    ap.add_argument("--shot", default="")
    ap.add_argument("--win", type=int, default=1280)
    ap.add_argument("--hud", action="store_true")
    a = ap.parse_args()

    os.environ["SDL_VIDEO_WINDOW_POS"] = "0,0"
    import pygame
    pygame.init()
    ww, wh = a.win, round(a.win * H / W)
    k = ww / W
    window = pygame.display.set_mode((ww, wh), pygame.NOFRAME)
    screen = pygame.Surface((W, H)) if ww != W else window
    pygame.display.set_caption("FakeFNF")
    poll = None
    if sys.platform == "win32":
        try:
            import ctypes
            u32 = ctypes.windll.user32
            hwnd = pygame.display.get_wm_info()["window"]
            u32.keybd_event(0x12, 0, 0, 0)      # Alt 눌렀다 떼기 → 앞으로 가져오기 허용
            u32.keybd_event(0x12, 0, 2, 0)
            u32.SetForegroundWindow(hwnd)
            vks = [(0x25, 0x44), (0x28, 0x46), (0x26, 0x4A), (0x27, 0x4B)]
            poll = lambda i: any(u32.GetAsyncKeyState(v) & 0x8000 for v in vks[i])
        except Exception:
            poll = None
    g = FakeFNF(a.scroll, a.speed, a.seconds, a.seed)
    with open(a.box, "w") as f:
        json.dump({"box": [round(v * k) for v in g.box(jitter=4)], "scroll": a.scroll}, f)
    sock = None
    if a.udp:
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.bind(("127.0.0.1", a.udp))
        sock.setblocking(False)
    keymap = {pygame.K_LEFT: 0, pygame.K_DOWN: 1, pygame.K_UP: 2, pygame.K_RIGHT: 3,
              pygame.K_d: 0, pygame.K_f: 1, pygame.K_j: 2, pygame.K_k: 3}
    clock = pygame.time.Clock()
    t0 = time.perf_counter() + 1.0
    shot_done = False
    while True:
        st = time.perf_counter() - t0
        for ev in pygame.event.get():
            if ev.type == pygame.QUIT:
                st = 1e9
            elif ev.type in (pygame.KEYDOWN, pygame.KEYUP) and ev.key in keymap:
                g.key(keymap[ev.key], ev.type == pygame.KEYDOWN, time.perf_counter() - t0)
                g.events.append([round(st, 4), keymap[ev.key], ev.type == pygame.KEYDOWN])
        if poll:   # 창이 앞에 없어도 키 상태로 판정
            for i in range(4):
                p = poll(i)
                if p != g.down[i]:
                    g.key(i, p, time.perf_counter() - t0)
        if sock:
            while True:
                try:
                    data, _ = sock.recvfrom(64)
                except (BlockingIOError, OSError):
                    break
                ln, d = data.decode().split(",")
                g.key(int(ln), d == "1", time.perf_counter() - t0)
        g.update(st)
        if st > a.seconds:
            break
        g.render(screen, st)
        if a.hud:
            g.hud(screen, st)
        if screen is not window:
            pygame.transform.smoothscale(screen, (ww, wh), window)
        pygame.display.flip()
        if a.shot and not shot_done and st > 6.0:
            pygame.image.save(screen, a.shot)
            shot_done = True
        clock.tick(60)
    res = g.results()
    res["scroll"] = a.scroll
    res["speed"] = a.speed
    with open(a.out, "w") as f:
        json.dump(res, f, ensure_ascii=False)
    print(json.dumps(res, ensure_ascii=False))
    pygame.quit()


if __name__ == "__main__":
    main()
