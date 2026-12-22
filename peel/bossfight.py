# 눈 보스전: 등장(맞음→고통→숨음→절반 찢기) · 전투(패턴 5개) · 패배 · 승리(조각 맞추기)
import math, random, os, sys
import numpy as np
import pygame
import boss as B

SR = 22050


def ease(x):
    x = max(0.0, min(1.0, x)); return x * x * (3 - 2 * x)


def lerp(a, b, k):
    return (a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k)


def asset(name):
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(base, "assets", name)


class Music:
    """브금: 실제 실행은 pygame.mixer.music, 녹화 때는 소리 배열로 기록"""
    def __init__(self, record_ev=None):
        self.rec = record_ev; self.cur = None; self.cache = {}

    def _arr(self, name):
        if name not in self.cache:
            try:
                self.cache[name] = pygame.sndarray.array(pygame.mixer.Sound(asset(name)))
            except Exception:
                self.cache[name] = None
        return self.cache[name]

    def play(self, name, now, fade=1.0):
        if self.cur == name:
            return
        if self.rec is None and self.cur is not None:
            # 곡 바꾸기: 앞 곡이 꺼질 때까지 기다리는 동안 게임이 멈추지 않게 뒤에서 처리
            self.cur = name
            import threading
            def sw():
                try:
                    pygame.mixer.music.fadeout(600)
                    pygame.mixer.music.load(asset(name))
                    pygame.mixer.music.set_volume(0.6)
                    if self.cur == name:
                        pygame.mixer.music.play(-1, fade_ms=int(fade * 1000))
                except Exception:
                    pass
            threading.Thread(target=sw, daemon=True).start()
            return
        self.stop(now, 0.6)
        self.cur = name
        if self.rec is not None:
            a = self._arr(name)
            if a is not None:
                reps = np.tile(a, (4, 1)) if a.ndim == 2 else np.tile(a, 4)
                self.rec.append([now, reps.astype(np.int16), 0.55, None, fade])
            return
        try:
            pygame.mixer.music.load(asset(name))
            pygame.mixer.music.set_volume(0.6)
            pygame.mixer.music.play(-1, fade_ms=int(fade * 1000))
        except Exception:
            pass

    def stop(self, now, fade=0.8):
        if self.cur is None:
            return
        self.cur = None
        if self.rec is not None:
            for ev in self.rec:
                if len(ev) == 5 and ev[3] is None:
                    ev[3] = now
            return
        try:
            pygame.mixer.music.fadeout(int(fade * 1000))
        except Exception:
            pass


# ---------------------------------------------------------------- 패턴 (샌즈전 참고: 쉴 틈 없이, 많이, 빠르게)
TALK = ["STILL HERE?", "GIVE UP.", "STOP LOOKING.", "YOU'RE SLOW.", "I SEE YOU.", "WHY WON'T YOU CLOSE ME?"]


class Pattern:
    def __init__(self, kind, t0, g):
        self.kind, self.t0, self.g = kind, t0, g
        self.done = False; self.fired = set(); self.lang = None
        W, H, u = g.W, g.H, g.u
        self.side = random.choice((-1, 1))
        self.glow_left = 1 if kind in ("aim", "sweep", "laser", "turrets", "grab") else 2
        if kind == "rain":
            self.rain = [(0.5 + i * 0.06, random.uniform(40 * u, W - 40 * u), random.randrange(len(g.files))) for i in range(40)]
            self.rain_glow = set(random.sample(range(40), 2))
        if kind == "sweep":
            self.zones = []
            for k in range(2):
                top = (g.mouse[1] < H * 0.5) if k == 0 else not (g.mouse[1] < H * 0.5)
                self.zones.append((pygame.Rect(0, 0 if top else int(H * 0.62), W, int(H * 0.38)), random.choice((-1, 1))))
        if kind == "wall":
            self.walls = []
            vert = random.random() < 0.5
            for k in range(3):
                v = vert if k % 2 == 0 else not vert
                d = random.choice((-1, 1))
                self.walls.append({"t": 0.45 + k * 1.15, "vert": v, "dir": d, "gap": random.uniform(0.22, 0.78), "glow": k == 1})
        if kind == "turrets":
            self.waves = []
            for w in range(2):
                pts = []
                for i in range(5):
                    edge = random.randrange(4)
                    if edge == 0: p = (random.uniform(0.1, 0.9) * W, 45 * u)
                    elif edge == 1: p = (random.uniform(0.1, 0.9) * W, H - 45 * u)
                    elif edge == 2: p = (45 * u, random.uniform(0.15, 0.85) * H)
                    else: p = (W - 45 * u, random.uniform(0.15, 0.85) * H)
                    pts.append(p)
                self.waves.append({"t": w * 1.6, "pts": pts, "aim": None})
        if kind == "grab":
            self.glow_spawn = []
            self.set_edge(random.randrange(3))

    def set_edge(self, edge):
        """잡기 촉수가 나오는 쪽: 0 왼쪽, 1 오른쪽, 2 아래, 3 위"""
        g = self.g; W, H, u = g.W, g.H, g.u
        self.edge = edge
        self.base = [(-60 * u, random.uniform(0.3, 0.8) * H), (W + 60 * u, random.uniform(0.3, 0.8) * H),
                     (random.uniform(0.2, 0.8) * W, H + 60 * u), (random.uniform(0.2, 0.8) * W, -60 * u)][edge]
        self.wall_pt = [(14 * u, self.base[1]), (W - 14 * u, self.base[1]), (self.base[0], H - 14 * u), (self.base[0], 14 * u)][edge]
        self.tip = self.base; self.cut = None; self.caught = None; self.pts = []

    def shoot(self, fi, a, b, sp):
        """패턴마다 1~2개는 빛나는 파일"""
        glow = False
        if self.glow_left > 0 and random.random() < 0.35:
            glow = True; self.glow_left -= 1
        self.g.shoot(fi, a, b, sp, glow=glow)

    def update(self, ft, dt, curves, haz):
        g = self.g; W, H, u = g.W, g.H, g.u; e = ft - self.t0
        sp = (1.15 if g.phase == 2 else 1.0) * 1.4 * u
        cur = g.mouse
        k = self.kind
        if k == "opening":                     # 시작 연출: 천천히 4개 → 빛나는 파일이 빗나가 눈에 맞음 → 다른 촉수가 잘라 버림
            base = (-60 * u, H * 0.22); hold = (W * 0.22, H * 0.3)
            hit = None if g.open_hit is None else g.open_hit - self.t0
            if hit is None and e > 9.5:                # 혹시 안 맞으면 그냥 맞은 걸로
                g.open_hit = ft; hit = e
            cut = getattr(self, "cut_e", None)
            # 촉수 A (던지는 촉수)
            if e < 0.6: tip = lerp(base, hold, ease(e / 0.6))
            else: tip = (hold[0] + math.sin(e * 3) * 15 * u, hold[1] + math.cos(e * 2.3) * 10 * u)
            if 5.1 < e < 5.7:                          # 휘청
                tip = (tip[0] + math.sin(e * 40) * 28 * u, tip[1] + math.sin(e * 31) * 22 * u)
            cA = B.reach_curve(base, tip, ft, 0.12, -1)
            if cut is None:
                curves.append((cA, 24 * u, True)); self.cA = cA
                for n in range(4):                     # 일반 파일 4개 (반 속도, 맞으면 하트만, 독 없음)
                    if e >= 0.9 + n * 1.2 and n not in self.fired:
                        self.fired.add(n); g.shoot(random.randrange(len(g.files)), cA[3], cur, 950 * sp * 0.5)
                        g.projs[-1].nopois = True
                if e >= 5.7 and "glow" not in self.fired:   # 5번째: 빛나는 파일이 빗나가 눈으로
                    self.fired.add("glow"); g.sfx("swing")
                    g.shoot(0, cA[3], g.EC, 560 * u, glow=True, quiet=True, keep=True); g.projs[-1].script = True
                if 0.6 < e < 5.7:
                    g.draw_held_file(0, cA[3])
            else:
                kk = ease(min(1, (e - cut) / 0.6))       # 잘린 촉수: 반만 남아 움츠러듦
                curves.append((B.bez_cut(self.cA, 0.5 * (1 - kk) + 0.02), 24 * u, False))
                fall = e - cut                           # 잘린 끝부분: 떨어지며 부서짐
                if fall < 0.9:
                    rev = B.bez_cut(self.cA[::-1], 0.5)[::-1]
                    dy = 900 * u * fall * fall; rot = fall * 0.8
                    piece = [(x + 40 * u * fall, y + dy + (x - rev[0][0]) * rot * 0.3) for x, y in rev]
                    curves.append((piece, 22 * u * (1 - fall), True))
                    if int(fall * 20) % 3 == 0:
                        g.bits.burst(piece[2][0], piece[2][1], 4, 200 * u, [(255, 40, 30), (120, 0, 0)], size=(2, 4), life=(0.3, 0.6))
            # 촉수 B (자르는 촉수): 눈에 맞고 0.35초 뒤 오른쪽 위에서 휘둘러 옴
            if hit is not None:
                bb = (W + 60 * u, H * 0.08)
                mid = B.bez_cut(self.cA, 0.5)[3]
                if cut is None and e - hit > 0.3:
                    g.look_at = self.cA[3]                 # 1초 동안 던진 촉수를 노려봄
                elif cut is not None and e - cut > 0.25:
                    g.look_at = "front"                    # 자른 뒤 앞을 1.5초 응시
                k2 = e - hit - 1.3
                if k2 >= 0:
                    if k2 < 0.22:
                        tipB = lerp((W * 0.75, H * 0.05), (mid[0] - 30 * u, mid[1]), ease(k2 / 0.22))
                    else:
                        tipB = lerp((mid[0] - 30 * u, mid[1]), bb, ease(min(1, (k2 - 0.22) / 0.6)))
                    if k2 >= 0.22 and cut is None:
                        self.cut_e = e; g.sfx("rip", 0.9); g.sfx("hit", 0.8); g.shake = max(g.shake, 16)
                        g.bits.burst(mid[0], mid[1], 70, 800 * u, [(255, 40, 30), (255, 255, 255), (120, 0, 0)])
                    if k2 < 0.85:
                        curves.append((B.reach_curve(bb, tipB, ft, 0.05, 7), 30 * u, True))
                if cut is not None and e - cut > 0.35 and "talk" not in self.fired:
                    self.fired.add("talk"); g.say("YOU SAW NOTHING.", 1.8)
                if cut is not None and e - cut > 1.75:
                    self.done = True; g.look_at = None
            return
        if k == "throw":                       # 양쪽 촉수가 다운로드에서 파일을 꺼내 3개씩 연달아
            for side in (-1, 1):
                base = (W / 2 + side * (W / 2 + 60 * u), H * 0.3)
                hold = (W / 2 + side * W * 0.33, H * 0.25)
                up = (W / 2 + side * W * 0.3, -90 * u)
                e2 = e - (0 if side < 0 else 0.25)
                if e2 < 0: continue
                if e2 < 0.35: tip = lerp(hold, up, ease(e2 / 0.35)) if e2 < 0.18 else lerp(up, hold, ease((e2 - 0.18) / 0.17))
                elif e2 < 1.6: tip = (hold[0] + math.sin(e2 * 20) * 20 * u, hold[1])
                elif e2 < 2.0: tip = hold
                else: continue
                c = B.bez_cut(B.reach_curve(base, tip, ft, 0.12, side), 1 - ease((e2 - 1.6) / 0.4) if e2 > 1.6 else 1)
                curves.append((c, 24 * u, True))
                for n in range(3):
                    tt = 0.45 + n * 0.35
                    if e2 >= tt and (side, n) not in self.fired:
                        self.fired.add((side, n)); self.shoot(random.randrange(len(g.files)), c[3], cur, 950 * sp)
                if e2 < 1.5: g.draw_held_file(random.randrange(len(g.files)) if False else 0, c[3])
            if e > 2.3: self.done = True
        elif k == "aim":                       # 조준 사격 4발
            for n in range(4):
                side = -1 if n % 2 == 0 else 1
                t0 = n * 0.42; warn = 0.4
                tip = (W / 2 + side * W * 0.36, H * (0.18 + 0.12 * (n // 2)))
                if t0 <= e < t0 + warn:
                    curves.append((B.reach_curve((W / 2 + side * (W / 2 + 60 * u), H * 0.05), tip, ft, 0.1, n), 22 * u, True))
                    g.draw_held_file(n, tip); g.warn_line(tip, cur, ft)
                if e >= t0 + warn and n not in self.fired:
                    self.fired.add(n); self.shoot(n, tip, cur, 1700 * sp)
            if e > 4 * 0.42 + 0.7: self.done = True
        elif k == "fan":                       # 부채꼴 2번
            tip = (W * 0.5, H * 0.08); n = 13 if g.phase == 2 else 9
            for w in range(2):
                t0 = w * 0.75
                if t0 <= e < t0 + 0.55:
                    curves.append((B.reach_curve((W * 0.5, -70 * u), tip, ft, 0.1, 3), 30 * u, True))
                    for j in range(n):
                        a = math.radians(90 + (j - (n - 1) / 2) * (120 / (n - 1)) + (8 if w else 0))
                        g.warn_line(tip, (tip[0] + math.cos(a) * 900 * u, tip[1] + math.sin(a) * 900 * u), ft)
                if e >= t0 + 0.55 and w not in self.fired:
                    self.fired.add(w); g.sfx("swing")
                    for j in range(n):
                        a = math.radians(90 + (j - (n - 1) / 2) * (120 / (n - 1)) + (8 if w else 0))
                        self.shoot(random.randrange(len(g.files)), tip, (tip[0] + math.cos(a) * 100, tip[1] + math.sin(a) * 100), 850 * sp)
            if e > 2.2: self.done = True
        elif k == "sweep":                     # 휘두르기 2번
            for i, (z, d) in enumerate(self.zones):
                t0 = i * 1.3; warn = 0.6
                e2 = e - t0
                if 0 <= e2 < warn: g.warn_zone(z, ft)
                elif warn <= e2 < warn + 0.5:
                    kk = ease((e2 - warn) / 0.45)
                    if i not in self.fired: self.fired.add(i); g.sfx("swing"); g.sfx("roar", 0.3)
                    tipx = (-200 * u + (W + 400 * u) * kk) if d > 0 else (W + 200 * u - (W + 400 * u) * kk)
                    yy = z.centery
                    base = (-80 * u if d > 0 else W + 80 * u, min(H + 40 * u, z.bottom + 20 * u) if z.y > 0 else -40 * u)
                    curves.append(((base, (W * (0.15 if d > 0 else 0.85), yy), (tipx - d * 250 * u, yy + 10), (tipx, yy)), 70 * u, True))
                    haz.append(("box", pygame.Rect(tipx - 90 * u, z.y, 180 * u, z.h)))
            if e > 2.5: self.done = True
        elif k == "rain":                      # 파일 비 40개
            for i, (st, x, fi) in enumerate(self.rain):
                if st - 0.45 <= e < st: g.warn_shadow(x, ft)
                if e >= st and i not in self.fired:
                    self.fired.add(i)
                    g.shoot(fi, (x, -60 * u), (x + random.uniform(-40, 40), H), 950 * sp, glow=i in self.rain_glow, quiet=random.random() > 0.3)
            if e > self.rain[-1][0] + 0.8: self.done = True
        elif k == "laser":                     # 눈 레이저 + 조준 사격
            pc = g.EC
            if e < 0.8:
                if 0 not in self.fired: self.fired.add(0); g.sfx("charge")
                g.charge(pc, e / 0.8)
                want = math.atan2(cur[1] - pc[1], cur[0] - pc[0]); self.lang = want
                g.warn_line(pc, (pc[0] + math.cos(want) * 3000, pc[1] + math.sin(want) * 3000), ft)
            elif e < 2.8:
                if 1 not in self.fired: self.fired.add(1); g.sfx("laser")
                want = math.atan2(cur[1] - pc[1], cur[0] - pc[0])
                dd = (want - self.lang + math.pi) % (2 * math.pi) - math.pi
                self.lang += max(-1.5 * dt, min(1.5 * dt, dd))
                wdt = 26 * u * (1 + 0.15 * math.sin(ft * 40))
                end = B.laser(g.fr, pc, self.lang, wdt, ft, W, H)
                haz.append(("beam", pc, end, wdt * 0.5))
                g.shake = max(g.shake, 3)
                for n, tt in enumerate((1.3, 2.0)):
                    if e >= tt and ("s", n) not in self.fired:
                        self.fired.add(("s", n)); side = random.choice((-1, 1))
                        self.shoot(random.randrange(len(g.files)), (W / 2 + side * W * 0.45, H * 0.1), cur, 1500 * sp)
            else:
                self.done = True
        elif k == "wall":                      # 파일 벽: 작은 커서만 지나갈 틈
            r_pass = g.r_pass
            alive = False
            for i, w in enumerate(self.walls):
                e2 = e - w["t"]
                if e2 < -0.45: alive = True; continue
                thick = 75 * u
                span = W if w["vert"] else H
                travel = (H if w["vert"] else W) if False else (W if w["vert"] else H)
                speed = 560 * u
                if e2 < 0:                      # 경고: 가장자리에서 깜빡
                    alive = True
                    pos = -thick if w["dir"] > 0 else travel
                    if int(ft * 10) % 2:
                        g.draw_wall(w, (thick if w["dir"] > 0 else travel - thick), thick, warn=True)
                    continue
                pos = (-thick + speed * e2) if w["dir"] > 0 else (travel - speed * e2)
                if -thick * 2 < pos < travel + thick:
                    alive = True
                    rects = g.draw_wall(w, pos, thick)
                    for rr in rects:
                        haz.append(("box", rr))
                    if w["glow"] and g.phase == 1 and g.final_t is None and ("g", i) not in self.fired:
                        self.fired.add(("g", i))
                        gc = w["gap"] * (H if w["vert"] else W)
                        p = (pos + thick / 2, gc) if w["vert"] else (gc, pos + thick / 2)
                        g.shoot(random.randrange(len(g.files)), p, (p[0] + w["dir"] * 10, p[1]) if w["vert"] else (p[0], p[1] + w["dir"] * 10), speed, glow=True, quiet=True, keep=True, spin=0)
                if i not in self.fired and e2 >= 0:
                    self.fired.add(i); g.sfx("rip", 0.4)
            if not alive: self.done = True
        elif k == "turrets":                   # 작은 눈 포대: 교차 레이저
            alive = False
            for i, wv in enumerate(self.waves):
                e2 = e - wv["t"]
                if e2 < 0: alive = True; continue
                if e2 < 1.45: alive = True
                for p in wv["pts"]:
                    if e2 < 1.45:
                        g.draw_turret(p, ft, min(1, e2 / 0.3))
                if 0.3 <= e2 < 1.0:
                    if wv["aim"] is None: wv["aim"] = (cur[0], cur[1]); g.sfx("charge", 0.4)
                    for p in wv["pts"]:
                        g.warn_line(p, g.extend(p, wv["aim"]), ft)
                elif 1.0 <= e2 < 1.35:
                    if ("f", i) not in self.fired: self.fired.add(("f", i)); g.sfx("laser", 0.6)
                    for p in wv["pts"]:
                        end = g.extend(p, wv["aim"])
                        pygame.draw.line(g.fr, (255, 60, 40), p, end, int(16 * u))
                        pygame.draw.line(g.fr, (255, 235, 220), p, end, max(2, int(5 * u)))
                        haz.append(("beam", p, end, 8 * u))
                    if self.glow_left and ("gl", i) not in self.fired:
                        self.fired.add(("gl", i)); p = random.choice(wv["pts"])
                        self.glow_left = 0; g.shoot(0, p, g.EC, 500 * u, glow=True, quiet=True)
            if not alive: self.done = True
        elif k == "grab":                      # 촉수가 잡으러 옴 → 잡히면 내동댕이 / 빛나는 파일로 자르기
            for j, (gs, ge) in enumerate(self.glow_spawn):   # 촉수가 없는 쪽에서 빛나는 파일 (촉수 수만큼)
                if e >= 0.35 + j * 0.25 and ("gl", j) not in self.fired:
                    self.fired.add(("gl", j))
                    tgt = (W * random.uniform(0.35, 0.65), H * random.uniform(0.35, 0.65))
                    g.shoot(random.randrange(len(g.files)), gs, (gs[0] + (tgt[0] - gs[0]) * 2, gs[1] + (tgt[1] - gs[1]) * 2), 620 * u, glow=True)
            if e < 0.5:
                if 0 not in self.fired: self.fired.add(0); g.sfx("beat"); g.flash = 0.6
                g.alarm = True
            if self.cut is not None:           # 잘림: 움찔하며 물러남
                kk = ease((ft - self.cut) / 0.5)
                tip = lerp(self.cut_tip, self.base, kk)
                if kk < 1:
                    curves.append((B.reach_curve(self.base, tip, ft, 0.3, 9), 34 * u * (1 - kk * 0.5), False))
                else:
                    self.done = True
                return
            if self.caught is not None:        # 잡힘: 벽으로 끌고 가서 쾅
                kk = (ft - self.caught) / 0.45
                p = lerp(self.caught_at, self.wall_pt, ease(min(1, kk)))
                g.force(p)
                curves.append((B.reach_curve(self.base, p, ft, 0.05, 9), 34 * u, True))
                if kk >= 1 and "slam" not in self.fired:
                    self.fired.add("slam"); g.slam(self.wall_pt)
                    for j in range(6):
                        a = math.atan2(H / 2 - self.wall_pt[1], W / 2 - self.wall_pt[0]) + (j - 2.5) * 0.25
                        self.shoot(random.randrange(len(g.files)), self.wall_pt, (self.wall_pt[0] + math.cos(a) * 100, self.wall_pt[1] + math.sin(a) * 100), 900 * sp)
                if kk >= 1.35:
                    g.force(None); self.done = True
                return
            if e >= 0.5:
                spd = 650 * u * (1.2 if g.phase == 2 else 1.0)
                dx, dy = cur[0] - self.tip[0], cur[1] - self.tip[1]; L = math.hypot(dx, dy) or 1
                self.tip = (self.tip[0] + dx / L * min(L, spd * dt), self.tip[1] + dy / L * min(L, spd * dt))
                c = B.reach_curve(self.base, self.tip, ft, 0.2, 9)
                curves.append((c, 34 * u, True))
                self.pts = [B.bez(c, i / 16) for i in range(17)]
                cc, r = g.cur_center()
                other = any(q is not self and q.kind == "grab" and q.caught is not None for q in g.pats)
                if not other and g.forced is None and math.hypot(self.tip[0] - cc[0], self.tip[1] - cc[1]) < 26 * u + r and g.inv <= 0:
                    self.caught = ft; self.caught_at = cc; g.sfx("hit"); g.sfx("roar", 0.4)
                elif g.blade_hits(self.pts, 34 * u):
                    self.cut = ft; self.cut_tip = self.tip; g.sfx("rip", 0.7); g.sfx("eye_hurt", 0.5)
                    g.bits.burst(self.tip[0], self.tip[1], 50, 700 * u, [(255, 60, 30), (255, 200, 80), (120, 0, 0)])
                if e > 3.2:
                    self.cut = ft; self.cut_tip = self.tip


# ---------------------------------------------------------------- 보스전 준비물 (프로그램을 켜면 뒤에서 미리 만듦)
def internal_size(Wf, Hf):
    sc = max(1.0, Hf / 1080.0) if Wf * Hf > 2200000 else 1.0
    return sc, int(Wf / sc), int(Hf / sc)


class BossAssets:
    def __init__(self, Wf, Hf, peeler_factory):
        self.sc, W, H = internal_size(Wf, Hf)
        self.W, self.H = W, H
        u = H / 720.0
        self.u = u
        self.peeler = peeler_factory(W, H) if self.sc != 1.0 else None
        self.SFX = B.make_sfx()
        self.arena = B.Arena(W, H); self.eye = B.EyeBoss(W, H); self.tent = B.Tentacles(W, H)
        self.icon_size = max(38, int(H / 19))
        self.files = [B.file_icon(n, self.icon_size).convert_alpha() for n in B.download_files()]
        self.turret_img = pygame.transform.smoothscale(self.eye.frames["angry"], (int(110 * u), int(110 * u)))
        self.wall_cache = {}
        for vert in (True, False):
            pile, pad = BossGame._pile(self, H if vert else W, int(75 * u))
            self.wall_cache[(vert, int(75 * u))] = (pygame.transform.rotate(pile, 90) if not vert else pile, pad)


def preload(Wf, Hf, peeler_factory):
    """뒤에서 보스전 준비물 만들기 → 눈에 맞을 때 멈추지 않음"""
    import threading
    box = {"a": None}
    def run():
        try:
            box["a"] = BossAssets(Wf, Hf, peeler_factory)
        except Exception:
            box["a"] = None
    th = threading.Thread(target=run, daemon=True); th.start()
    box["thread"] = th
    return box


# ---------------------------------------------------------------- 보스전 전체
class BossGame:
    def __init__(self, Wf, Hf, P, desk_full, peeler_factory, sfx_play, music, hit_t, cine_t, f_hit, easy=False, pre=None):
        # 큰 화면(2K·4K)은 보스전을 작게 그리고 키움
        self.sc = max(1.0, Hf / 1080.0) if Wf * Hf > 2200000 else 1.0
        W, H = int(Wf / self.sc), int(Hf / self.sc)
        self.Wf, self.Hf = Wf, Hf
        self.W, self.H = W, H
        self.u = H / 720.0
        A = None
        if pre is not None:
            th = pre.get("thread")
            if th is not None and th.is_alive():
                th.join(5.0)                     # 거의 다 됐으면 잠깐 기다림
            A = pre.get("a")
        if A is None:
            A = BossAssets(Wf, Hf, peeler_factory)
        self.P = P if self.sc == 1.0 else A.peeler
        self.play_snd = sfx_play; self.music = music
        self.SFX = A.SFX
        self.arena, self.eye, self.tent = A.arena, A.eye, A.tent
        self.EC = (W / 2, H * 0.42)
        self.icon_size = A.icon_size
        self.files = A.files
        self.fr = pygame.Surface((W, H)).convert()
        self.desk = pygame.transform.smoothscale(desk_full, (W, H)).convert() if self.sc != 1.0 else desk_full.copy()
        self.tear = None
        self.bits = B.Bits()
        self.t0 = hit_t; self.cine_t = cine_t; self.f_hit = f_hit / self.sc
        self.state = "intro"
        size, hp = B.hp_from_cursor_setting()
        self.real_vid = bool(os.environ.get("PEEL_REAL"))       # 플레이 영상 녹화용: 진짜 체력 표시, 1칸 아래로는 안 줄어듦
        self.hpmax = hp if (not easy or self.real_vid) else max(hp, int(os.environ.get("PEEL_TEST_HP", "20"))); self.hp = float(self.hpmax)
        self.cunit = 1.2 * self.u                     # 기본 단위 (벽 틈 등)
        # 실제 윈도우 포인터 크기(픽셀): 설정 1=32, 칸마다 +16, 화면 배율(DPI) 반영
        dpi = 1.0
        try:
            import ctypes; dpi = ctypes.windll.user32.GetDpiForSystem() / 96.0
        except Exception: pass
        self.cur_px0 = 32 * dpi / self.sc                       # 체력 1칸 = 설정 1 크기
        self.cur_px1 = (32 + (size - 1) * 16) * dpi / self.sc   # 시작 체력 = 내가 설정한 크기
        if B.CURSOR_PX["v"]:                                     # 맥: 실제 포인터 크기
            self.cur_px1 = max(self.cur_px0, B.CURSOR_PX["v"] / self.sc)
        cap = B.capture_cursor()                                 # 내 포인터 그림(스킨·색) 그대로
        self.skin = B.CursorSkin(*cap) if cap else None
        # 크기는 그림 크기가 아니라 윈도우 포인터 크기 설정값으로 (그림은 그 크기에 맞춰 늘림)
        self.cbase = self.cunit
        self.r_pass = 8 * self.cunit * 1.4            # 벽 틈 기준 (체력 약 3칸 크기)
        self.boss = 1.0; self.chip = 1.0; self.hurt = 0.0; self.shake = 0.0
        self.phase = 1; self.projs = []; self.pats = []; self.next_pat = 0.0; self.bag = []
        self.inv = 0.0; self.hit_flash = 0.0; self.poison = []
        self.blade = None; self.open_hit = None; self.look_at = None
        self.mouse = (W / 2, H * 0.8)
        self.end_t = None; self.ft = 0.0
        self.dmg = 0.035 if (not easy or self.real_vid) else 0.08
        self.pieces = None; self.restored = None
        self.epos = (W * 0.78, H * 0.30)
        self.forced = None; self.flash = 0.0; self.alarm = False
        self.talk = None; self.final_t = None; self.tired = False; self.tired_drop = 0.0
        self.wall_cache = A.wall_cache                 # 파일 더미 벽 (미리 만들어 둔 것)
        tp = os.environ.get("PEEL_TEST_PATS")
        if tp: self.bag = tp.split(",")[::-1]
        self.turret_img = A.turret_img
        # 바탕화면을 반으로 찢을 종이도 지금 뒤에서 만들어 둠
        import threading
        self._tear_box = {}
        def mk():
            try: self._tear_box["t"] = B.HalfTear(self.desk, W, H)
            except Exception: pass
        self._tear_th = threading.Thread(target=mk, daemon=True); self._tear_th.start()
        self.bleed_eye = None
        def mk2():
            try: self.bleed_eye = B.BleedEye(self.eye.S)
            except Exception: pass
        threading.Thread(target=mk2, daemon=True).start()

    # ---------- 도우미
    def sfx(self, key, vol=1.0):
        s = self.SFX[key]
        if vol != 1.0: s = (s.astype(np.float32) * vol).astype(np.int16)
        self.play_snd(s)

    def draw_held_file(self, fi, p):
        im = self.files[fi % len(self.files)]; self.fr.blit(im, (p[0] - im.get_width() / 2, p[1] - im.get_height() / 2))

    def warn_line(self, a, b, t): B.warn_line(self.fr, a, b, t)
    def warn_zone(self, r, t): B.warn_zone(self.fr, r, t)

    def warn_shadow(self, x, t):
        s = pygame.Surface((int(60 * self.u), int(14 * self.u)), pygame.SRCALPHA)
        pygame.draw.ellipse(s, (255, 30, 20, int(120 + 100 * math.sin(t * 30))), s.get_rect())
        self.fr.blit(s, (x - s.get_width() / 2, self.H * 0.9))

    def charge(self, pc, e):
        R = int((40 + 240 * e) * self.u)
        g = pygame.Surface((R // 4 * 2 + 2, R // 4 * 2 + 2)); pygame.draw.circle(g, (255, 60, 30), (R // 4 + 1, R // 4 + 1), max(1, R // 8))
        g = pygame.transform.smoothscale(g, (R * 2, R * 2))
        self.fr.blit(g, (pc[0] - R, pc[1] - R), special_flags=pygame.BLEND_ADD)

    def extend(self, a, b):
        dx, dy = b[0] - a[0], b[1] - a[1]; L = math.hypot(dx, dy) or 1
        return (a[0] + dx / L * (self.W + self.H) * 1.5, a[1] + dy / L * (self.W + self.H) * 1.5)

    def draw_turret(self, p, t, k):
        im = self.turret_img
        if k < 1:
            im = pygame.transform.smoothscale(im, (max(2, int(im.get_width() * k)), max(2, int(im.get_height() * k))))
        self.fr.blit(im, (p[0] - im.get_width() / 2, p[1] - im.get_height() / 2))
        pygame.draw.ellipse(self.fr, (255, 245, 220), (p[0] - 3 * self.u, p[1] - 12 * self.u * k, 6 * self.u, 24 * self.u * k))

    def _pile(self, length, TW):
        """기울어진 파일이 3~4줄로 마구 쌓인 세로 더미 (한 번만 만들어 둠)"""
        rnd = random.Random(2)
        pad = int(20 * self.u)
        col = pygame.Surface((TW + pad * 2, length), pygame.SRCALPHA)
        isz = self.icon_size
        lanes = max(1, int(TW / (34 * self.u)))
        for lane in range(lanes):
            y = -20 * self.u + rnd.uniform(0, 18 * self.u)
            while y < length + 20 * self.u:
                sz = int(rnd.uniform(30, 46) * self.u)
                im = self.files[rnd.randrange(len(self.files))]
                x0 = (im.get_width() - isz) // 2
                pg = im.subsurface((max(0, x0), 0, min(isz, im.get_width()), min(int(isz * 1.25), im.get_height())))
                pg = pygame.transform.rotate(pygame.transform.smoothscale(pg, (sz, int(sz * 1.25))), rnd.uniform(-40, 40))
                cx = pad + (lane + 0.5) * TW / lanes + rnd.uniform(-10, 10) * self.u
                col.blit(pg, (cx - pg.get_width() / 2, y - pg.get_height() / 2))
                y += rnd.uniform(13, 21) * self.u
        out = pygame.Surface(col.get_size(), pygame.SRCALPHA)
        ol = pygame.mask.from_surface(col).outline()
        if ol:
            gl = pygame.Surface(col.get_size(), pygame.SRCALPHA)
            pygame.draw.lines(gl, (255, 50, 30, 255), False, ol, max(2, int(3 * self.u)))
            out.blit(B.blur(gl, 3), (0, 0))
        out.blit(col, (0, 0))
        return out.convert_alpha(), pad

    def draw_wall(self, w, pos, thick, warn=False):
        """쏟아진 파일 더미 벽 (틈 하나). 부딪히는 사각형들을 돌려줌"""
        W, H, u = self.W, self.H, self.u
        vert = w["vert"]
        span = H if vert else W
        key = (vert, int(thick))
        if key not in self.wall_cache:
            pile, pad = self._pile(span, int(thick))
            if not vert:
                pile = pygame.transform.rotate(pile, 90)
            self.wall_cache[key] = (pile, pad)
        img, pad = self.wall_cache[key]
        gap = self.r_pass * 2.0 * 5      # 구멍 5배
        gc = w["gap"] * span
        a0, a1 = gc - gap / 2, gc + gap / 2
        if vert:
            r1 = pygame.Rect(int(pos), 0, int(thick), int(a0)); r2 = pygame.Rect(int(pos), int(a1), int(thick), int(span - a1))
        else:
            r1 = pygame.Rect(0, int(pos), int(a0), int(thick)); r2 = pygame.Rect(int(a1), int(pos), int(span - a1), int(thick))
        rects = [rr for rr in (r1, r2) if rr.w > 0 and rr.h > 0]
        if warn:
            for rr in rects:
                pygame.draw.rect(self.fr, (255, 40, 30), rr, max(2, int(3 * u)))
            return []
        # 더미 그림을 틈만 빼고 두 조각으로
        if vert:
            ox = int(pos) - pad
            self.fr.blit(img, (ox, 0), pygame.Rect(0, 0, img.get_width(), int(a0)))
            self.fr.blit(img, (ox, int(a1)), pygame.Rect(0, int(a1), img.get_width(), span - int(a1)))
            pygame.draw.line(self.fr, (255, 90, 60), (pos, a0), (pos + thick, a0), 2)
            pygame.draw.line(self.fr, (255, 90, 60), (pos, a1), (pos + thick, a1), 2)
        else:
            oy = int(pos) - pad
            self.fr.blit(img, (0, oy), pygame.Rect(0, 0, int(a0), img.get_height()))
            self.fr.blit(img, (int(a1), oy), pygame.Rect(int(a1), 0, span - int(a1), img.get_height()))
            pygame.draw.line(self.fr, (255, 90, 60), (a0, pos), (a0, pos + thick), 2)
            pygame.draw.line(self.fr, (255, 90, 60), (a1, pos), (a1, pos + thick), 2)
        gp = pygame.Rect(int(pos), int(a0), int(thick), int(gap)) if vert else pygame.Rect(int(a0), int(pos), int(gap), int(thick))
        pygame.draw.rect(self.fr, (255, 230, 120), gp, max(1, int(2 * u)))
        return rects

    def shoot(self, fi, a, b, sp, spin=None, quiet=False, glow=False, keep=False):
        dx, dy = b[0] - a[0], b[1] - a[1]; L = math.hypot(dx, dy) or 1
        if glow and (self.final_t is not None or self.phase == 2):
            glow = False                                 # 50% 아래: 빛나는 파일 안 나옴
        if glow and not keep:
            sp *= 0.7
        self.projs.append(B.Proj(self.files[fi % len(self.files)], a[0], a[1], dx / L * sp, dy / L * sp,
                                 spin if spin is not None else random.uniform(-700, 700), glow=glow))
        if not quiet: self.sfx("whoosh", 0.6)

    def look(self, p):
        dx, dy = p[0] - self.EC[0], p[1] - self.EC[1]; L = math.hypot(dx, dy) or 1
        return (dx / L * min(1, L / 400), dy / L * min(1, L / 400))

    def cur_scale(self):
        # 시작은 내가 설정한 포인터 크기, 체력이 줄면 같이 작아져서 1칸 = 설정 1 크기
        hp = max(0.0, self.hp)
        k = (hp - 1) / (self.hpmax - 1) if self.hpmax > 1 else 1.0
        if os.environ.get("PEEL_TEST_HP"):            # 시험 영상용: 큰 체력이어도 커서는 보통 크기로
            k = min(k, 0.15)
        return self.cur_px(k) / 32.0

    def cur_px(self, k=None):
        if k is None:
            hp = max(0.0, self.hp)
            k = (hp - 1) / (self.hpmax - 1) if self.hpmax > 1 else 1.0
            if os.environ.get("PEEL_TEST_HP"): k = min(k, 0.15)
        return self.cur_px0 + (self.cur_px1 - self.cur_px0) * max(0.0, min(1.0, k))                              # 윈도우 화살표: 32픽셀 상자 안에 높이 약 20픽셀

    def cur_center(self):
        s = self.cur_scale()
        if self.skin:
            return self.skin.center(*self.mouse, self.cur_px()), 8 * s
        return (self.mouse[0] + 5 * s, self.mouse[1] + 8 * s), 8 * s

    def blade_pos(self):
        return (self.mouse[0] + 18 * self.u, self.mouse[1] + 30 * self.u)

    def blade_hits(self, pts, width):
        if not self.blade:
            return False
        b = self.blade_pos()
        for p in pts:
            if math.hypot(p[0] - b[0], p[1] - b[1]) < width + 24 * self.u:
                self.use_blade(b)
                return True
        return False

    def use_blade(self, p):
        self.blade["uses"] -= 1
        if self.blade["uses"] <= 0:
            self.bits.burst(p[0], p[1], 40, 500 * self.u, [(255, 230, 120), (255, 255, 230)])
            self.sfx("shatter_cursor", 0.6); self.blade = None

    def force(self, p):
        """촉수에 잡혀 끌려감 (진짜 마우스도 움직임)"""
        self.forced = p
        if p is not None:
            self.mouse = p
            if self.live:
                try:
                    pygame.mouse.set_pos((int(p[0] * self.sc), int(p[1] * self.sc)))
                except Exception:
                    pass

    def slam(self, p):
        self.shake = 24; self.flash = 0.4
        self.sfx("boom", 0.7)
        self.bits.burst(p[0], p[1], 60, 800 * self.u, [(255, 255, 255), (255, 60, 40)])
        self.inv = 0
        self.damage_player(force=True)

    def damage_player(self, force=False, poison=True):
        if (self.inv > 0 and not force) or self.state not in ("fight",):
            return
        if self.final_t is not None and self.tired:
            return
        self.hp -= (1 if not self.real_vid or random.random() < 0.3 else 0)
        if self.real_vid: self.hp = max(1.0, self.hp)
        self.inv = 0.6; self.hit_flash = 1.0; self.shake = max(self.shake, 12)
        if poison:
            self.poison.append([0.35, 1.5])              # 독: 1.5초 동안 0.35칸 더
        self.sfx("hit")
        c, _ = self.cur_center()
        self.bits.burst(c[0], c[1], 30, 500 * self.u, [(255, 255, 255), (255, 60, 40), (170, 60, 200)])
        self.check_dead()

    def check_dead(self):
        if self.hp <= 0 and self.state == "fight":
            self.hp = 0; self.state = "lose"; self.end_t = self.ft; self.force(None); self.blade = None
            self.sfx("shatter_cursor")
            c, _ = self.cur_center()
            cols = (self.skin.colors if self.skin else [(255, 255, 255), (200, 200, 200)]) + [(255, 60, 40)]
            self.bits.burst(c[0], c[1], 90, 600 * self.u, cols, size=(2, 4), life=(0.6, 1.4))

    def damage_boss(self, amt, p):
        if self.final_t is not None and not self.tired:
            self.sfx("hit", 0.4); return                # 필살기 중엔 안 들어감
        self.boss = max(0.0, self.boss - amt); self.hurt = 1.0; self.shake = max(self.shake, 10)
        self.sfx("eye_hurt", 0.8); self.sfx("hit", 0.7)
        self.bits.burst(p[0], p[1], 45, 700 * self.u, [(255, 255, 230), (255, 80, 40)])
        self._stage()

    def _stage(self):
        if self.boss <= 0 and self.state == "fight":
            self.start_win()
        elif self.boss <= 0.1 and self.final_t is None:
            self.final_t = self.ft; self.pats = []; self.say("THEN DIE.", 2.0); self.sfx("roar")
            self.blade = None; self.projs = [p for p in self.projs if not p.glow]
        elif self.boss < 0.5 and self.phase == 1:
            # 50% 아래: 빛나는 파일은 더 안 나오고, 출혈로 40초 동안 50% → 10%
            self.phase = 2; self.sfx("roar"); self.music.play("boss2.ogg", self.ft_abs, 0.5); self.say("ENOUGH.", 1.5)
            self.projs = [p for p in self.projs if not p.glow]

    def start_win(self):
        self.state = "win"; self.end_t = self.ft; self.projs = []; self.pats = []; self.blade = None; self.force(None)
        self.sfx("glow")

    def say(self, text, dur=1.3):
        self.talk = (text, self.ft + dur)

    # ---------- 한 프레임
    def step(self, screen, now, dt, mouse, down, pressed, released, live=True):
        self.live = live
        self.ft_abs = now
        self.ft = now - self.t0
        e = self.ft
        self.mouse = self.forced if self.forced is not None else (mouse[0] / self.sc, mouse[1] / self.sc)
        if not hasattr(self, "_mh"): self._mh = []
        self._mh.append((e, self.mouse)); self._mh = [m for m in self._mh if e - m[0] <= 0.1]
        self.chip += (self.boss - self.chip) * min(1, dt * 2.5)
        self.hurt = max(0, self.hurt - dt * 3); self.shake = max(0, self.shake - dt * 30)
        self.inv = max(0, self.inv - dt); self.hit_flash = max(0, self.hit_flash - dt * 3); self.flash = max(0, self.flash - dt)
        fr = self.fr
        shake = self.shake
        if self.state == "intro":
            shake = max(shake, self._intro(e, dt))
        elif self.state == "fight":
            self._fight(e, dt, down, pressed, released)
        elif self.state == "lose":
            r = self._lose(e - self.end_t, dt)
            if r: return r
        elif self.state == "win":
            r = self._win(e - self.end_t, dt, down, pressed, released)
            if r: return r
        out = fr
        if shake > 0.5:
            if not hasattr(self, "fr2"): self.fr2 = pygame.Surface((self.W, self.H)).convert()
            self.fr2.fill((0, 0, 0)); self.fr2.blit(fr, (random.uniform(-shake, shake), random.uniform(-shake, shake))); out = self.fr2
        if self.sc != 1.0:
            pygame.transform.scale(out, (self.Wf, self.Hf), screen)
        else:
            screen.blit(out, (0, 0))
        return None

    # ---------- 등장
    def _intro(self, e, dt):
        fr = self.fr; W, H = self.W, self.H; P = self.P
        tt = self.cine_t + e
        if e < 1.9:
            fr.blit(self.desk, (0, 0))
            if e < 1.4:
                op = 0.15 + 0.85 * abs(math.sin(e * 9)) * (1 - e / 1.6)
                ea = 1.0; f = self.f_hit * (1 + 0.06 * math.sin(e * 37)); sh = 9 * (1 - e / 1.6) + 3
            else:
                k = (e - 1.4) / 0.5
                op = 0.0; ea = max(0, 1 - k * 2); f = self.f_hit * max(0, 1 - ease(k) ** 0.7); sh = 2
            P.draw(fr, tt, f, ea, op, 0)
            if e < 0.25:
                v = int(255 * (1 - e / 0.25)); fl = pygame.Surface((W, H)); fl.fill((v, v, v))
                fr.blit(fl, (0, 0), special_flags=pygame.BLEND_RGB_ADD)
            if e < 1.4:
                rnd = random.Random(int(e * 20))
                for _ in range(rnd.randint(3, 8)):
                    hh = rnd.randint(4, 30); y = rnd.randint(0, H - hh)
                    strip = fr.subsurface((0, y, W, hh)).copy(); fr.blit(strip, (rnd.randint(-50, 50), y))
            self._once("i_hit", e >= 0, lambda: (self.sfx("eye_hit"), self.bits.burst(*self.epos, 60, 700, [(255, 255, 230), (255, 80, 40)])))
            self._once("i_hurt2", e >= 0.5, lambda: self.sfx("eye_hurt", 0.8))
            self._once("i_close", e >= 1.75, lambda: self.sfx("hit", 0.8))
            self.bits.update_draw(fr, dt)
            return sh
        if self.tear is None:
            self._tear_th.join(3.0)
            self.tear = self._tear_box.get("t") or B.HalfTear(self.desk, W, H)
        tear = self.tear
        if e < 3.9:                                       # 쿵… 쿵…
            beats = (2.3, 2.95, 3.5)
            pulse = max([math.exp(-(e - b) * 6) if e >= b else 0 for b in beats])
            for i, b in enumerate(beats):
                self._once(f"beat{i}", e >= b, lambda: self.sfx("beat"))
            if not hasattr(self, "desk_zoom"):
                self.desk_zoom = pygame.transform.smoothscale(self.desk, (int(W * 1.012), int(H * 1.012)))
            if pulse > 0.35:
                fr.blit(self.desk_zoom, ((W - self.desk_zoom.get_width()) / 2, (H - self.desk_zoom.get_height()) / 2))
            else:
                fr.blit(self.desk, (0, 0))
            grow = ease((e - 2.2) / 1.6)
            n = int(len(tear.seam) * (0.15 + 0.85 * grow)); mid = len(tear.seam) // 2
            seg = tear.seam[max(0, mid - n // 2): mid + n // 2 + 1]
            if len(seg) > 1:
                band = pygame.Rect(int(W * 0.36), 0, int(W * 0.28), H)
                g = pygame.Surface((band.w // 6, H // 6))
                pygame.draw.lines(g, (255, 40, 20), False, [((x - band.x) / 6, y / 6) for x, y in seg], max(1, int((6 + 18 * pulse) / 6)))
                g = pygame.transform.smoothscale(g, (max(1, band.w // 12), max(1, H // 12)))
                fr.blit(pygame.transform.smoothscale(g, band.size), band.topleft, special_flags=pygame.BLEND_ADD)
                pygame.draw.lines(fr, (255, 210, 180), False, seg, 2)
            v = int(50 * pulse); fr.fill((v, 0, 0), special_flags=pygame.BLEND_RGB_ADD)
            return 4 * pulse
        if e < 4.8:                                       # 틈에서 촉수가 비집고 나와 버팀
            k = e - 3.9
            kc = 0.025 * ease(k / 0.4) + 0.05 * ease((k - 0.4) / 0.5) + 0.006 * math.sin(e * 70) * (k > 0.3)
            self._once("i_creak", True, lambda: (self.sfx("rip", 0.5), self.sfx("hit", 0.6)))
            self._once("i_growl", k >= 0.5, lambda: self.sfx("roar", 0.4))
            self.arena.draw(fr, e, 1.0)
            self.eye.draw(fr, e, *self.EC, (0, 0), anger=1.0, mode="closed", scale=0.85)
            self._seam_glow(fr, kc, 0.7 + 0.3 * math.sin(e * 20))
            bodies, claws = self._tear_tentacles(e, k, kc, 1.0, 0.0)
            self.tent.draw(fr, e, bodies)                 # 몸통은 종이 뒤 (틈으로만 보임)
            tear.draw(fr, kc)
            self._claw_shadows(fr, claws)
            self.tent.draw(fr, e, claws)                  # 가장자리를 움켜쥔 갈고리만 종이 위로
            return 3 + 8 * ease((k - 0.4) / 0.5)
        k = e - 4.8                                       # 힘있게 쫙!
        k0 = 0.075
        kk = k0 + (1 - k0) * (1 - (1 - min(1, k / 0.55)) ** 3)
        def burst():
            self.sfx("rip"); self.sfx("rip", 0.8); self.sfx("boom", 0.6); self.sfx("roar")
            for fy in [i / 20 for i in range(21)]:
                p_ = tear.grip(k0, fy)[0]
                self.bits.burst(W / 2, p_[1], 6, 900, [(250, 250, 245), (230, 235, 240), (255, 80, 60)], size=(2, 5), life=(0.5, 1.2))
        self._once("i_burst", True, burst)
        self.arena.draw(fr, e, 1.0)
        self.eye.draw(fr, e, *self.EC, self.look(self.mouse), anger=1.0, mode="closed" if k < 0.45 else None,
                      scale=0.85 + 0.15 * ease((k - 0.45) / 0.4))
        rel = ease((k - 0.08) / 0.3)                      # 벌리자마자 놓고 틈 안쪽으로 빨려 들어감
        bodies, claws = self._tear_tentacles(e, 9.0, kk, 1 - rel, rel)
        if rel < 1:
            self.tent.draw(fr, e, bodies)
        if k < 2.0:
            tear.draw(fr, kk)
        if claws:
            self._claw_shadows(fr, claws)
            self.tent.draw(fr, e, claws)
        self.bits.update_draw(fr, dt)
        self._once("i_roar", k >= 0.45, lambda: self.sfx("roar", 0.8))
        if 0.5 < k < 1.3 and int(e * 10) % 2:
            B.glitch_text(fr, "HOW DARE YOU.", (W / 2, H * 0.85), max(40, H // 14), e)
        if k >= 1.5:
            fill = ease((k - 1.5) / 1.2)
            B.draw_boss_bar(fr, W, fill, fill, e)
            self._once("i_bgm", True, lambda: self.music.play("boss1.ogg", self.ft_abs, 1.0))
        if k >= 2.8:
            self.state = "fight"; self.fight_t0 = e
        return max(0, 22 * (1 - k / 0.8)) + (8 if 0.45 < k < 1.1 else 0)

    def _tear_tentacles(self, e, k, kc, reach, rel):
        """찢는 촉수: 몸통(틈 뒤) + 갈고리(종이 위)"""
        W, H, u = self.W, self.H, self.u
        tear = self.tear
        bodies, claws = [], []
        for i, fy in enumerate((0.18, 0.38, 0.6, 0.8)):
            gl, gr = tear.grip(kc, fy)
            by = H * fy
            for side, gp in ((-1, gl), (1, gr)):
                delay = i * 0.07 + (0.035 if side > 0 else 0)
                gi = ease((k - delay) / 0.45)
                edge = (gp[0] - side * 14, gp[1])                       # 찢어진 가장자리
                base = (W / 2 + side * 3 * u, by + 40 * u)             # 틈 안쪽(종이 뒤)
                wob = math.sin(e * 9 + i * 1.7 + side) * 10 * u
                Pb = (base, (base[0], by + 10 * u), (edge[0] - side * 18 * u, edge[1] - 30 * u + wob), edge)
                body_g = min(1.0, gi / 0.6) * (1 - rel * 0.9)
                if body_g > 0.02:
                    bodies.append((B.bez_cut(Pb, body_g), 26 * u, False))
                cl = ease((gi - 0.6) / 0.4) * reach
                if cl > 0.02:
                    tip = (edge[0] + side * (25 + 70 * cl) * u, edge[1] + 18 * u + wob * 0.5)
                    Pc = (edge, (edge[0] + side * 12 * u, edge[1] - 26 * u), (tip[0] - side * 22 * u, tip[1] - 22 * u), tip)
                    claws.append((B.bez_cut(Pc, cl), 18 * u, True))
        return bodies, claws

    def _claw_shadows(self, fr, claws):
        """움켜쥔 갈고리 아래 종이에 그림자"""
        if not claws:
            return
        sh = pygame.Surface((int(64 * self.u), int(20 * self.u)), pygame.SRCALPHA)
        pygame.draw.ellipse(sh, (0, 0, 0, 60), sh.get_rect())
        for P, w0, _ in claws:
            m = P[-1]
            fr.blit(sh, (m[0] - sh.get_width() / 2, m[1] - sh.get_height() / 2 + 14 * self.u))

    def _seam_glow(self, fr, kc, inten):
        """벌어지는 틈 안쪽이 붉게 빛남"""
        W, H = self.W, self.H
        band = pygame.Rect(int(W * 0.3), 0, int(W * 0.4), H)
        g = pygame.Surface((band.w // 8, H // 8))
        wpx = max(1, int((kc * W * 1.3 + 20) / 8))
        v = int(255 * min(1, inten))
        pygame.draw.lines(g, (v, int(v * 0.15), 0), False, [((x - band.x) / 8, y / 8) for x, y in self.tear.seam], wpx)
        g = pygame.transform.smoothscale(g, (max(1, band.w // 16), max(1, H // 16)))
        fr.blit(pygame.transform.smoothscale(g, band.size), band.topleft, special_flags=pygame.BLEND_ADD)

    def _once(self, key, cond, fn):
        if not hasattr(self, "_done"): self._done = set()
        if cond and key not in self._done:
            self._done.add(key); fn()

    # ---------- 전투
    def _fight(self, e, dt, down, pressed, released):
        fr = self.fr; W, H, u = self.W, self.H, self.u
        final = self.final_t is not None
        fe = e - self.final_t if final else 0
        if self.phase == 2 and not final and self.state == "fight":   # 출혈: 14초 동안 50% → 10%
            self.boss = max(0.1, self.boss - 0.4 / 14.0 * dt); self.chip = min(self.chip, self.boss + 0.004)
            if int(e / 2.5) != getattr(self, "_bl_m", -1):
                self._bl_m = int(e / 2.5); self.sfx("eye_hurt", 0.3)
            if self.boss <= 0.1 + 1e-6:
                self._stage()
        if final and not self.tired and self.state == "fight":   # 출혈: 11초 동안 10% → 0% (50%부터 합쳐서 25초)
            self.boss = max(0.0, self.boss - 0.1 / 11.0 * dt); self.chip = min(self.chip, self.boss + 0.004)
            if int(fe / 2.5) != getattr(self, "_bl_n", -1):
                self._bl_n = int(fe / 2.5); self.sfx("eye_hurt", 0.35)
        if final and not self.tired and self.boss <= 0:    # 다 닳음 → 새 공격은 멈추고, 날아가던 건 끝까지
            if not getattr(self, "final_over", False):
                self.final_over = True; self.say("NO... NO!", 2.0)
            if not self.pats and not any(not p.glow for p in self.projs):
                self.tired = True; self.agony_t = e; self.sfx("eye_hurt"); self.sfx("roar", 0.6)
        self.arena.draw(fr, e, 0.25 if self.phase == 1 else 0.9)
        if self.tired:                                     # 고통스러워함 (승리 연출과 이어짐)
            ae = e - self.agony_t
            sh = (6 + 4 * math.sin(e * 3)) * u
            mode = "closed" if math.sin(e * 9) > 0.55 else "angry"
            ex, ey = self.EC[0] + random.uniform(-sh, sh), self.EC[1] + random.uniform(-sh, sh) * 0.5
            self.eye.draw(fr, e, ex, ey,
                          (random.uniform(-1, 1), random.uniform(-1, 1)), anger=1.0, mode=mode,
                          hurt=max(self.hurt, 0.35 * (int(e * 10) % 2)), crack=min(0.35, ae * 0.05))
            if self.bleed_eye and mode != "closed":
                self.bleed_eye.draw(fr, ex, ey, 1.0, e)
            if ae > 3.0 and self.state == "fight":
                self.start_win()
            if int(ae / 1.3) != getattr(self, "_ag_n", -1):
                self._ag_n = int(ae / 1.3); self.sfx("eye_hurt", 0.6)
            self.shake = max(self.shake, 3)
        else:
            self.eye.draw(fr, e, *self.EC, self.look(self.mouse) if self.look_at is None else ((0.0, 0.0) if self.look_at == "front" else self.look(self.look_at)), anger=0.3 if self.phase == 1 else 1.0, hurt=self.hurt)
            if self.phase == 2 and self.bleed_eye:          # 50%부터 녹아내림, 줄수록 길어짐
                self.bleed_eye.draw(fr, *self.EC, min(1.0, (0.5 - self.boss) / 0.5 + 0.1), e)
        curves, haz = [], []
        # 패턴: 쉴 틈 없이 (필살기 땐 3개 겹침)
        conc = 3 if (final and not self.tired) else (2 if self.phase == 2 else 1)
        if self.tired:                                     # 양쪽 끝에서 촉수가 버둥거림
            for i, (bx, by) in enumerate(((-60 * u, H * 0.3), (W + 60 * u, H * 0.35), (-60 * u, H * 0.75), (W + 60 * u, H * 0.8))):
                tip = (W / 2 + (bx - W / 2) * 0.35, by + math.sin(e * 7 + i) * 60 * u)
                curves.append((B.reach_curve((bx, by), tip, e * 2.5, 0.3, i), 26 * u, True))
        if not getattr(self, "_opened", False):            # 보스전 시작 연출 (매번)
            self._opened = True; self.open_hit = None
            if not os.environ.get("PEEL_NO_OPEN"):
                self.pats.append(Pattern("opening", e, self))
        if not self.tired and not getattr(self, "final_over", False) and len(self.pats) < conc and e >= self.next_pat:
            if not self.bag:
                self.bag = ["throw", "aim", "fan", "sweep", "wall", "rain", "turrets", "grab"]
                if self.phase == 2:                              # 50% 아래: 잡아서 내려찍기 없음
                    self.bag = [k for k in self.bag if k != "grab"] + ["laser", "wall"]
                random.shuffle(self.bag)
            kinds = [p.kind for p in self.pats]
            pick = self.bag[-1] if os.environ.get("PEEL_TEST_PATS") else next((k for k in self.bag if k not in kinds and not (k == "grab" and "grab" in kinds)), self.bag[0])
            self.bag.remove(pick)
            if pick == "grab" and self.phase == 2:
                pick = "throw"
            if pick == "grab":                                  # 잡기: 서로 다른 쪽에서 촉수 2개 동시에
                edges = random.choice(([0, 1], [2, 3]))          # 촉수: 좌우 또는 위아래 (마주 보게)
                pa, pb = Pattern("grab", e, self), Pattern("grab", e, self)
                pa.set_edge(edges[0]); pb.set_edge(edges[1])
                free = [k for k in (0, 1, 2, 3) if k not in edges]    # 빛나는 파일: 촉수 없는 마주 보는 두 쪽
                def edge_pt(k):
                    return [(-30 * u, random.uniform(0.25, 0.75) * H), (W + 30 * u, random.uniform(0.25, 0.75) * H),
                            (random.uniform(0.25, 0.75) * W, H + 30 * u), (random.uniform(0.25, 0.75) * W, -30 * u)][k]
                pa.glow_spawn = [(edge_pt(k), k) for k in free[:2]]
                self.pats += [pa, pb]
            else:
                self.pats.append(Pattern(pick, e, self))
            self.next_pat = e + (0.2 if len(self.pats) >= conc else 0.9 if conc > 1 else 0.2)
            if random.random() < 0.25 and not final: self.say(random.choice(TALK))
        for p in list(self.pats):
            p.update(e, dt, curves, haz)
            if p.done:
                self.pats.remove(p); self.next_pat = min(self.next_pat, e + 0.2) if self.pats else e + 0.2
        self.tent.draw(fr, e, curves)
        c, r = self.cur_center()
        # 날아오는 파일
        for p in self.projs:
            p.update(dt, W, H)
            d = math.hypot(p.x - c[0], p.y - c[1])
            if getattr(p, "script", False):
                if math.hypot(p.x - self.EC[0], (p.y - self.EC[1]) * 1.6) < self.eye.S * 0.3:
                    p.alive = False; self.open_hit = e
                    self.damage_boss(self.dmg / 4, (p.x, p.y)); self.sfx("eye_hit")
                continue
            if p.glow:
                if pressed and self.blade is None and d < 60 * u + r:     # 빛나는 파일만 잡을 수 있음
                    self.blade = {"img": p.img, "uses": 3, "cd": 0.0}
                    p.alive = False; self.sfx("snap", 0.8); pressed = False
                continue
            if d < 22 * u + r:
                p.alive = False; self.damage_player(poison=not getattr(p, "nopois", False))
        # 빛나는 파일(칼): 누르고 있는 동안만
        if self.blade:
            if not down:
                bp = self.blade_pos(); self.bits.burst(bp[0], bp[1], 20, 300 * u, [(255, 230, 120)]); self.blade = None
            else:
                self.blade["cd"] = max(0, self.blade["cd"] - dt)
                bp = self.blade_pos()
                if self.blade["cd"] <= 0 and math.hypot(bp[0] - self.EC[0], (bp[1] - self.EC[1]) * 1.6) < self.eye.S * 0.42:
                    self.blade["cd"] = 0.4
                    # 크리티컬: 10% + 마우스 속도가 (화면 폭×0.1)/초 늘 때마다 +1%, 최대 50% → 피해 4배
                    mh = self._mh; dist = sum(math.hypot(b[1][0] - a[1][0], b[1][1] - a[1][1]) for a, b in zip(mh, mh[1:]))
                    span = (mh[-1][0] - mh[0][0]) if len(mh) > 1 else 0
                    v = dist / span if span > 0.02 else 0.0
                    chance = min(0.5, 0.10 + int(v / (W * 0.1)) * 0.01)
                    self.damage_boss(self.dmg * (4 if random.random() < chance else 1), bp)
                    if self.blade: self.use_blade(bp)
        # 위험 지역
        for hz in haz:
            if hz[0] == "box" and hz[1].inflate(r * 2, r * 2).collidepoint(c) and self._circle_rect(c, r, hz[1]): self.damage_player()
            if hz[0] == "beam" and B.seg_dist(c, hz[1], hz[2]) < hz[3] + r: self.damage_player()
        # 독
        for pz in self.poison:
            take = min(pz[0], pz[0] / max(0.05, pz[1]) * dt)
            self.hp -= take * (0.3 if self.real_vid else 1); pz[0] -= take; pz[1] -= dt
            if self.real_vid: self.hp = max(1.0, self.hp)
        self.poison = [pz for pz in self.poison if pz[0] > 0.001 and pz[1] > 0]
        self.check_dead()
        self.projs = [p for p in self.projs if p.alive]
        for p in self.projs:
            p.draw(fr, e)
        self.bits.update_draw(fr, dt)
        if self.alarm or self.flash > 0:
            v = int(90 * max(self.flash / 0.6, 0.5 if self.alarm and int(e * 8) % 2 else 0))
            if v: fr.fill((v, 0, 0), special_flags=pygame.BLEND_RGB_ADD)
            self.alarm = False
        B.draw_boss_bar(fr, W, self.boss, self.chip, e)
        if (final or self.phase == 2) and not self.tired and not getattr(self, "final_over", False):
            tf = B.font("consolas,dejavusansmono,monospace", int(20 * u), True)
            txt = tf.render("BLEEDING...", True, (255, 60, 40) if int(e * 3) % 2 else (180, 20, 15))
            fr.blit(txt, (W / 2 - txt.get_width() / 2, 48 * u))
        if self.talk and e < self.talk[1]:
            B.glitch_text(fr, self.talk[0], (W / 2, H * 0.14), int(34 * u), e)
        # 칼(빛나는 파일)과 커서
        if self.blade:
            bp = self.blade_pos(); im = self.blade["img"]
            hl = B.halo(int(im.get_width() * 2.2) // 4 * 4)
            fr.blit(hl, (bp[0] - hl.get_width() / 2, bp[1] - hl.get_height() / 2), special_flags=pygame.BLEND_ADD)
            fr.blit(im, (bp[0] - im.get_width() / 2, bp[1] - im.get_height() / 2))
            for j in range(self.blade["uses"]):
                pygame.draw.circle(fr, (255, 230, 120), (int(bp[0] - 12 * u + j * 12 * u), int(bp[1] + im.get_height() / 2 + 8 * u)), int(4 * u))
        poisoned = bool(self.poison)
        if self.state == "fight" and not (self.inv > 0 and int(e * 16) % 2):
            cx, cy = self.mouse
            if poisoned and random.random() < 0.5:
                cx += random.uniform(-4, 4) * u
            if self.skin:
                if poisoned:
                    self.skin.glitch(fr, cx, cy, self.cur_px(), e)
                self.skin.draw(fr, cx, cy, self.cur_px(), hit=self.hit_flash)
            else:
                if poisoned:
                    B.glitch_outline(fr, cx, cy, self.cur_scale(), e)
                B.draw_arrow(fr, cx, cy, self.cur_scale(), hit=self.hit_flash)
        if os.environ.get("PEEL_TEST_HP"):
            B.draw_hearts(fr, 20 * u, H - 46 * u, min(5, max(0, self.hp)), 5, size=int(18 * u))
        else:
            B.draw_hearts(fr, 20 * u, H - 46 * u, max(0, self.hp), self.hpmax, size=int(18 * u))

    @staticmethod
    def _circle_rect(c, r, rect):
        nx = max(rect.left, min(c[0], rect.right)); ny = max(rect.top, min(c[1], rect.bottom))
        return math.hypot(c[0] - nx, c[1] - ny) < r

    # ---------- 패배
    def _lose(self, k, dt):
        fr = self.fr; W, H = self.W, self.H
        if k < 2.8:
            self.arena.draw(fr, self.ft, 1.0)
            laugh = 0.2 < k < 1.5
            sc = 1.0 + (0.05 * abs(math.sin(k * 18)) if laugh else 0) + (ease((k - 1.5) / 1.3) ** 2 * 3.5 if k > 1.5 else 0)
            cy = self.EC[1] + (H / 2 - self.EC[1]) * ease((k - 1.5) / 1.3)
            self.eye.draw(fr, self.ft, self.EC[0], cy, (0, 0), anger=1.0, scale=sc)
            for p in self.projs: p.update(dt, W, H); p.draw(fr, self.ft)
            self.bits.update_draw(fr, dt)
            self._once("l_laugh", k >= 0.2, lambda: self.sfx("laugh"))
            self._once("l_fade", k >= 1.4, lambda: self.music.stop(self.ft_abs, 1.2))
            if 0.3 < k < 1.5 and int(k * 8) % 2:
                B.glitch_text(fr, "GOT YOU.", (W / 2, H * 0.85), max(44, H // 13), k)
            self.shake = max(self.shake, 6 if laugh else 0)
            return None
        if k < 3.7:
            self._once("l_static", True, lambda: self.sfx("static"))
            n = np.random.randint(0, 255, (W // 4, H // 4), np.uint8)
            arr = np.stack([n, (n * 0.15).astype(np.uint8), (n * 0.1).astype(np.uint8)], 2)
            fr.blit(pygame.transform.scale(pygame.surfarray.make_surface(arr), (W, H)), (0, 0))
            return None
        return "lose"

    # ---------- 승리
    def _win(self, k, dt, down, pressed, released):
        fr = self.fr; W, H = self.W, self.H
        if k < 1.9:                                    # 빛이 새어 나옴
            gk = ease(k / 1.8)
            self.arena.draw(fr, self.ft, 1.0)
            sh = 3 + 12 * gk
            self.eye.draw(fr, self.ft, self.EC[0] + random.uniform(-sh, sh) * gk, self.EC[1] + random.uniform(-sh, sh) * gk * 0.5, (0, 0),
                          anger=1.0, hurt=gk * 0.8, crack=gk)
            g = pygame.Surface((W, H)); EC = self.EC
            for i in range(int(4 + 14 * gk)):
                a = i * 2.39 + k * 0.4; L = (200 + 900 * gk) * (0.6 + 0.4 * math.sin(i * 7.1)) * max(1, H / 720)
                pygame.draw.polygon(g, (255, 230, 200), [EC, (EC[0] + math.cos(a - 0.03) * L, EC[1] + math.sin(a - 0.03) * L),
                                                         (EC[0] + math.cos(a + 0.03) * L, EC[1] + math.sin(a + 0.03) * L)])
            pygame.draw.circle(g, (255, 240, 220), (int(EC[0]), int(EC[1])), int((30 + 160 * gk) * max(1, H / 720)))
            sm = pygame.transform.smoothscale(g, (W // 4, H // 4))
            fr.blit(pygame.transform.smoothscale(sm, (W, H)), (0, 0), special_flags=pygame.BLEND_ADD)
            sm2 = pygame.transform.smoothscale(sm, (W // 16, H // 16))
            fr.blit(pygame.transform.smoothscale(sm2, (W, H)), (0, 0), special_flags=pygame.BLEND_ADD)
            curves = []
            for i, (bx, by) in enumerate(((-60, H * 0.3), (W + 60, H * 0.35), (-60, H * 0.75), (W + 60, H * 0.8))):
                tip = (W / 2 + (bx - W / 2) * 0.35, by + math.sin(k * 7 + i) * 60)
                curves.append((B.reach_curve((bx, by), tip, k * (1 + 3 * gk), 0.3, i), 26, True))
            self.tent.draw(fr, k, curves)
            self.shake = max(self.shake, 12 * gk)
            self._once("w_music", True, lambda: self.music.stop(self.ft_abs, 1.5))
            return None
        def boom():
            self.sfx("boom")
            self.bits.burst(self.EC[0], self.EC[1], 300, 1200 * max(1, H / 720), [(255, 60, 30), (255, 220, 70), (255, 255, 230), (120, 0, 0)], size=(3, 8), life=(0.6, 1.8), g=500)
            self.shake = 18
        self._once("w_boom", True, boom)
        self.arena.draw(fr, self.ft, 0.0)
        if self.pieces is None:
            self.pieces = {-1: {"pos": (W * 0.3, -H * 0.4), "ang": 25.0, "sc": 0.5, "st": "fall", "t": 2.4},
                           1: {"pos": (W * 0.7, -H * 0.7), "ang": -30.0, "sc": 0.5, "st": "fall", "t": 2.75}}
            self.land = {-1: ((W * 0.3, H * 0.7), -14), 1: ((W * 0.7, H * 0.72), 11)}
            self.drag = None
        tear = self.tear
        if self.restored is None:
            for side in (-1, 1):
                if self.pieces[side]["st"] != "placed":
                    hx, _ = tear.home(side); w = W * 0.56
                    on = int(k * 4) % 2
                    for x in range(int(hx - w / 2), int(hx + w / 2), 24):
                        col = (255, 120, 100) if on else (180, 60, 50)
                        pygame.draw.line(fr, col, (x, 2), (x + 12, 2), 2); pygame.draw.line(fr, col, (x, H - 3), (x + 12, H - 3), 2)
            for side in (-1, 1):
                pc = self.pieces[side]
                (lx, ly), la = self.land[side]
                if pc["st"] == "fall" and k >= pc["t"]:
                    q = min(1, (k - pc["t"]) / 1.0); y0 = -H * 0.4
                    pc["pos"] = (lx + math.sin(q * 9) * 40 * (1 - q), y0 + (ly - y0) * (q ** 1.6))
                    pc["ang"] = la + math.sin(q * 11) * 25 * (1 - q)
                    if q >= 1: pc["st"] = "rest"; self.sfx("hit", 0.4)
                # 마우스로 잡기
                if pc["st"] == "rest" and pressed and self.drag is None:
                    pw, ph = W * 0.56 * pc["sc"], H * pc["sc"]
                    if abs(self.mouse[0] - pc["pos"][0]) < pw / 2 and abs(self.mouse[1] - pc["pos"][1]) < ph / 2:
                        self.drag = (side, pc["pos"][0] - self.mouse[0], pc["pos"][1] - self.mouse[1]); pc["st"] = "drag"; pressed = False
                if pc["st"] == "drag":
                    _, ox, oy = self.drag
                    home = tear.home(side)
                    pos = (self.mouse[0] + ox, self.mouse[1] + oy)
                    dist = math.hypot(pos[0] - home[0], pos[1] - home[1])
                    near = max(0.0, min(1.0, 1 - dist / (W * 0.5)))
                    pc["sc"] = 0.5 + 0.5 * near
                    pc["ang"] *= 0.85
                    pc["pos"] = pos
                    if dist < W * 0.07:
                        pc.update(pos=home, ang=0.0, sc=1.0, st="placed"); self.drag = None; self.sfx("snap")
                    elif not down:
                        pc["st"] = "rest"; self.drag = None
                if k >= pc["t"]:
                    tear.draw_piece(fr, side, pc["pos"], pc["ang"], pc["sc"])
            if all(self.pieces[s]["st"] == "placed" for s in (-1, 1)):
                self.restored = k
        if 1.9 <= k < 2.6:
            fl = pygame.Surface((W, H)); v = int(255 * (1 - (k - 1.9) / 0.7)); fl.fill((v, v, v))
            fr.blit(fl, (0, 0), special_flags=pygame.BLEND_RGB_ADD)
        self.bits.update_draw(fr, dt)
        if self.restored is not None:
            fr.blit(self.desk, (0, 0))
            r = k - self.restored
            if r < 0.8:
                g = pygame.Surface((W, H))
                pygame.draw.lines(g, (255, 255, 230), False, tear.seam, int(10 * (1 - r / 0.8)) + 2)
                fr.blit(B.blur(g, 3), (0, 0), special_flags=pygame.BLEND_ADD)
            self._once("w_win", r >= 0.3, lambda: self.sfx("win"))
            if r >= 0.3:
                B.toast(fr, W, H, "LAYER_0 제거됨", "바탕화면을 되찾았습니다.", r - 0.3)
            if r > 4.0:
                return "win"
        else:
            if self.skin: self.skin.draw(fr, *self.mouse, self.cur_px1)
            else: B.draw_arrow(fr, *self.mouse, self.cbase)
            if k > 3.8:
                f = B.font(B.KR_FONT, max(18, H // 36), True)
                tx = f.render("떨어진 두 조각을 원래 자리에 놓으세요", True, (255, 230, 220))
                fr.blit(tx, ((W - tx.get_width()) // 2, H * 0.08))
        return None


# ---------------------------------------------------------------- 녹화 시험용 자동 마우스
class Bot:
    def __init__(self, W, H, lose=False):
        self.W, self.H = W, H; self.p = (W / 2, H * 0.8); self.lose = lose; self.wander = 0.0; self.sc = 1.0

    def move(self, target, dt, speed):
        dx, dy = target[0] - self.p[0], target[1] - self.p[1]; L = math.hypot(dx, dy)
        st = speed * dt
        self.p = target if L <= st else (self.p[0] + dx / L * st, self.p[1] + dy / L * st)

    def step(self, g, dt):
        """g 좌표(내부 해상도)로 움직이고, 화면 좌표로 돌려줌"""
        self.sc = g.sc
        W, H, u = g.W, g.H, g.u
        out = lambda d: ((self.p[0] * g.sc, self.p[1] * g.sc), d)
        if g.state == "intro":
            self.move((W / 2, H * 0.82), dt, 600 * u); return out(False)
        if g.state == "win":
            pcs = g.pieces
            if pcs is None: return out(False)
            for side in (-1, 1):
                pc = pcs[side]
                if pc["st"] == "rest":
                    if math.hypot(self.p[0] - pc["pos"][0], self.p[1] - pc["pos"][1]) > 8:
                        self.move(pc["pos"], dt, 1200 * u); return out(False)
                    return out(True)
                if pc["st"] == "drag":
                    _, ox, oy = g.drag
                    home = g.tear.home(side)
                    self.move((home[0] - ox, home[1] - oy), dt, 700 * u); return out(True)
            return out(False)
        if g.state != "fight":
            return out(False)
        if g.forced is not None:
            self.p = g.forced; return out(bool(g.blade))
        c, r = g.cur_center()
        if self.lose:
            self.move((W / 2 + math.sin(g.ft * 0.7) * 100 * u, H * 0.75), dt, 300 * u); return out(False)
        grab = next((p for p in g.pats if p.kind == "grab" and p.cut is None and p.caught is None and g.ft - p.t0 > 0.5), None)
        if g.blade:
            off = (18 * u, 30 * u)
            if grab:                                       # 촉수를 칼로 자르러
                tgt = (grab.tip[0] - off[0], grab.tip[1] - off[1])
                self.move(tgt, dt, 2600 * u); return out(True)
            tgt = (g.EC[0] - off[0] + math.sin(g.ft * 5) * 40 * u, g.EC[1] - off[1])
            self.move(tgt, dt, 1800 * u); return out(True)
        # 빛나는 파일 잡기
        best = None
        for p in g.projs:
            if not p.glow or getattr(p, "script", False): continue
            d = math.hypot(p.x - c[0], p.y - c[1])
            if best is None or d < best[0]: best = (d, p)
        if best and best[0] < 500 * u:
            p = best[1]
            self.move((p.x + p.vx * 0.12 - 5 * u, p.y + p.vy * 0.12 - 8 * u), dt, 2600 * u)
            return out(best[0] < 60 * u)
        # 피하기
        push = [0.0, 0.0]
        for p in g.projs:
            if p.glow: continue
            dx, dy = c[0] - p.x, c[1] - p.y; d = math.hypot(dx, dy) or 1
            if d < 240 * u:
                push[0] += dx / d * (240 * u - d); push[1] += dy / d * (240 * u - d)
        if grab:
            dx, dy = c[0] - grab.tip[0], c[1] - grab.tip[1]; d = math.hypot(dx, dy) or 1
            push[0] += dx / d * 400 * u; push[1] += dy / d * 400 * u
        for pt in g.pats:
            if pt.kind == "sweep":
                for i, (z, d_) in enumerate(pt.zones):
                    if 0 <= g.ft - pt.t0 - i * 1.3 < 1.1 and z.collidepoint(c):
                        push[1] += (-1 if z.y > 0 else 1) * 600 * u
            if pt.kind == "wall":
                for w in pt.walls:
                    span = H if w["vert"] else W
                    gc = w["gap"] * span
                    if w["vert"]: push[1] += (gc - c[1]) * 3
                    else: push[0] += (gc - c[0]) * 3
        if push != [0.0, 0.0]:
            self.move((self.p[0] + push[0], self.p[1] + push[1]), dt, 1700 * u)
        else:
            self.wander += dt
            self.move((W / 2 + math.sin(self.wander * 0.9) * W * 0.3, H * 0.8), dt, 600 * u)
        self.p = (min(W - 10, max(10, self.p[0])), min(H - 10, max(10, self.p[1])))
        return out(False)
