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


# ---------------------------------------------------------------- 패턴
class Pattern:
    def __init__(self, kind, t0, g):
        self.kind, self.t0, self.g = kind, t0, g
        self.done = False; self.fired = set(); self.lang = None
        p2 = g.phase == 2
        W, H = g.W, g.H
        self.side = random.choice((-1, 1))
        if kind == "rain":
            rnd = random.Random()
            self.rain = [(0.6 + i * (0.11 if p2 else 0.15), min(W - 50, max(50, g.mouse[0] + rnd.uniform(-W * 0.35, W * 0.35))), rnd.randrange(len(g.files))) for i in range(20 if p2 else 14)]
        if kind == "sweep":
            top = g.mouse[1] < H * 0.5
            self.zone = pygame.Rect(0, 0 if top else int(H * 0.62), W, int(H * 0.38))
            self.dir = random.choice((-1, 1))

    def update(self, ft, dt, curves, haz):
        g = self.g; W, H = g.W, g.H; e = ft - self.t0
        p2 = g.phase == 2
        sp = 1.25 if p2 else 1.0
        cur = g.mouse
        k = self.kind
        if k == "throw":                          # 양쪽 끝에서 나와 위(다운로드)에서 파일을 꺼내 던짐
            side = self.side
            base = (W / 2 + side * (W / 2 + 60), H * 0.3)
            up = (W / 2 + side * W * 0.3, -90); hold = (W / 2 + side * W * 0.33, H * 0.28)
            back = (W / 2 + side * W * 0.42, H * 0.12)
            e2 = e * sp
            if e2 < 0.5: c = B.reach_curve(base, lerp(hold, up, ease(e2 / 0.5)), ft, 0.15, side); it = False
            elif e2 < 0.9: c = B.reach_curve(base, lerp(up, hold, ease((e2 - 0.5) / 0.4)), ft, 0.15, side); it = True
            elif e2 < 1.15: c = B.reach_curve(base, lerp(hold, back, ease((e2 - 0.9) / 0.25)), ft, 0.1, side); it = True
            elif e2 < 1.6: c = B.reach_curve(base, lerp(back, hold, ease((e2 - 1.15) / 0.45)), ft, 0.1, side); it = False
            elif e2 < 2.0: c = B.bez_cut(B.reach_curve(base, hold, ft, 0.1, side), 1 - ease((e2 - 1.6) / 0.4)); it = False
            else: self.done = True; return
            curves.append((c, 24, True))
            if not hasattr(self, "fi"): self.fi = random.randrange(len(g.files)); g.sfx("swing", 0.5)
            if it: g.draw_held_file(self.fi, c[3])
            if e2 >= 1.15 and 1 not in self.fired:
                self.fired.add(1); g.shoot(self.fi, c[3], cur, 950 * sp)
        elif k == "aim":                          # 조준 사격
            side = self.side
            tip = (W / 2 + side * W * 0.34, H * 0.22)
            warn = 0.6 if p2 else 0.85
            if e < warn:
                if not hasattr(self, "fi"): self.fi = random.randrange(len(g.files))
                curves.append((B.reach_curve((W / 2 + side * (W / 2 + 60), H * 0.05), tip, ft, 0.1, side), 22, True))
                g.draw_held_file(self.fi, tip)
                g.warn_line(tip, cur, ft)
            elif 1 not in self.fired:
                self.fired.add(1); g.shoot(self.fi, tip, cur, 1700 * sp)
            elif e > warn + 0.4:
                self.done = True
        elif k == "fan":                          # 부채꼴
            tip = (W * 0.5, H * 0.1); n = 7 if p2 else 5
            if e < 1.0:
                curves.append((B.reach_curve((W * 0.5, -70), tip, ft, 0.1, 3), 30, True))
                for j in range(n):
                    a = math.radians(90 + (j - (n - 1) / 2) * (66 / (n - 1) * 2 / 2) * 1.3)
                    g.warn_line(tip, (tip[0] + math.cos(a) * 900, tip[1] + math.sin(a) * 900), ft)
            elif 1 not in self.fired:
                self.fired.add(1); g.sfx("swing")
                for j in range(n):
                    a = math.radians(90 + (j - (n - 1) / 2) * (66 / (n - 1) * 2 / 2) * 1.3)
                    g.shoot(random.randrange(len(g.files)), tip, (tip[0] + math.cos(a) * 100, tip[1] + math.sin(a) * 100), 850 * sp)
            elif e > 1.6:
                self.done = True
        elif k == "sweep":                        # 촉수 휘두르기
            warn = 0.75 if p2 else 0.95
            z = self.zone
            if e < warn:
                g.warn_zone(z, ft)
            elif e < warn + 0.6:
                kk = ease((e - warn) / 0.55)
                if 1 not in self.fired: self.fired.add(1); g.sfx("swing"); g.sfx("roar", 0.4)
                d = self.dir
                tipx = (-200 + (W + 400) * kk) if d > 0 else (W + 200 - (W + 400) * kk)
                yy = z.centery
                base = (-80 if d > 0 else W + 80, min(H + 40, z.bottom + 20) if z.y > 0 else -40)
                curves.append(((base, (W * (0.15 if d > 0 else 0.85), yy), (tipx - d * 250, yy + 10), (tipx, yy)), 70, True))
                haz.append(("box", pygame.Rect(tipx - 90, z.y, 180, z.h)))
            else:
                self.done = True
        elif k == "rain":                         # 파일 비
            last = 0
            for st, x, fi in self.rain:
                last = max(last, st)
                if st - 0.6 <= e < st:
                    g.warn_shadow(x, ft)
                if e >= st and st not in self.fired:
                    self.fired.add(st); g.shoot(fi, (x, -60), (x + random.uniform(-40, 40), H), 950 * sp, spin=random.uniform(-500, 500), quiet=random.random() > 0.35)
            if e > last + 0.8:
                self.done = True
        elif k == "laser":                        # 눈 레이저
            pc = g.EC
            if e < 1.0:
                if 0 not in self.fired: self.fired.add(0); g.sfx("charge")
                g.charge(pc, e)
                want = math.atan2(cur[1] - pc[1], cur[0] - pc[0]); self.lang = want
                g.warn_line(pc, (pc[0] + math.cos(want) * 2000, pc[1] + math.sin(want) * 2000), ft)
            elif e < 3.2:
                if 1 not in self.fired: self.fired.add(1); g.sfx("laser")
                want = math.atan2(cur[1] - pc[1], cur[0] - pc[0])
                dd = (want - self.lang + math.pi) % (2 * math.pi) - math.pi
                self.lang += max(-1.05 * dt, min(1.05 * dt, dd))
                wdt = 26 * (1 + 0.15 * math.sin(ft * 40))
                end = B.laser(g.fr, pc, self.lang, wdt, ft, W, H)
                haz.append(("beam", pc, end, wdt * 0.5))
                g.shake = max(g.shake, 3)
            else:
                self.done = True


# ---------------------------------------------------------------- 보스전 전체
class BossGame:
    def __init__(self, W, H, P, scene_wall, toys, bar, compose, sfx_play, music, hit_t, cine_t, f_hit, easy=False):
        self.W, self.H = W, H
        self.P = P; self.wall = scene_wall; self.toys = toys; self.bar = bar; self.compose = compose
        self.play_snd = sfx_play; self.music = music
        self.SFX = B.make_sfx()
        self.arena = B.Arena(W, H); self.eye = B.EyeBoss(W, H); self.tent = B.Tentacles(W, H)
        self.EC = (W / 2, H * 0.42)
        self.files = [B.file_icon(n, max(40, H // 18)) for n in B.download_files()]
        self.fr = pygame.Surface((W, H))
        self.desk = pygame.Surface((W, H))
        compose(self.desk, scene_wall, toys, bar)
        self.tear = None
        self.bits = B.Bits()
        self.t0 = hit_t; self.cine_t = cine_t; self.f_hit = f_hit
        self.state = "intro"
        size, hp = B.hp_from_cursor_setting()
        self.hpmax = hp if not easy else max(hp, 15); self.hp = self.hpmax
        self.cbase = 1.6 * (1 + (size - 1) * 0.2) * max(1.0, H / 900)
        self.boss = 1.0; self.chip = 1.0; self.hurt = 0.0; self.shake = 0.0
        self.phase = 1; self.projs = []; self.pat = None; self.next_pat = 1.2; self.order = []
        self.inv = 0.0; self.hit_flash = 0.0; self.held = None; self.hist = []
        self.mouse = (W / 2, H * 0.8); self.slash_cd = 0.0; self.slash_pts = []
        self.end_t = None; self.result = None; self.ft = 0.0
        self.dmg_throw = 0.075 if not easy else 0.2
        self.dmg_slash = 0.035 if not easy else 0.08
        self.pieces = None; self.restored = None
        self.epos = (W * 0.78, H * 0.30)

    # ---------- 도우미
    def sfx(self, key, vol=1.0):
        s = self.SFX[key]
        if vol != 1.0: s = (s.astype(np.float32) * vol).astype(np.int16)
        self.play_snd(s)

    def draw_held_file(self, fi, p):
        im = self.files[fi]; self.fr.blit(im, (p[0] - im.get_width() / 2, p[1] - im.get_height() / 2))

    def warn_line(self, a, b, t): B.warn_line(self.fr, a, b, t)
    def warn_zone(self, r, t): B.warn_zone(self.fr, r, t)

    def warn_shadow(self, x, t):
        s = pygame.Surface((60, 14), pygame.SRCALPHA)
        pygame.draw.ellipse(s, (255, 30, 20, int(120 + 100 * math.sin(t * 30))), s.get_rect())
        self.fr.blit(s, (x - 30, self.H * 0.9))

    def charge(self, pc, e):
        R = int(40 + 240 * e)
        g = pygame.Surface((R // 4 * 2 + 2, R // 4 * 2 + 2)); pygame.draw.circle(g, (255, 60, 30), (R // 4 + 1, R // 4 + 1), max(1, R // 8))
        g = pygame.transform.smoothscale(g, (R * 2, R * 2))
        self.fr.blit(g, (pc[0] - R, pc[1] - R), special_flags=pygame.BLEND_ADD)

    def shoot(self, fi, a, b, sp, spin=None, quiet=False):
        dx, dy = b[0] - a[0], b[1] - a[1]; L = math.hypot(dx, dy) or 1
        self.projs.append(B.Proj(self.files[fi], a[0], a[1], dx / L * sp, dy / L * sp, spin if spin is not None else random.uniform(-700, 700)))
        if not quiet: self.sfx("whoosh", 0.7)

    def look(self, p):
        dx, dy = p[0] - self.EC[0], p[1] - self.EC[1]; L = math.hypot(dx, dy) or 1
        return (dx / L * min(1, L / 400), dy / L * min(1, L / 400))

    def cur_scale(self):
        return B.cursor_scale(self.hp, self.hpmax, self.cbase)

    def cur_center(self):
        s = self.cur_scale(); return (self.mouse[0] + 5 * s, self.mouse[1] + 8 * s), 8 * s

    def damage_player(self):
        if self.inv > 0 or self.state != "fight":
            return
        self.hp -= 1; self.inv = 1.2; self.hit_flash = 1.0; self.shake = 12
        self.sfx("hit")
        c, _ = self.cur_center()
        self.bits.burst(c[0], c[1], 30, 500, [(255, 255, 255), (255, 60, 40)])
        if self.hp <= 0:
            self.state = "lose"; self.end_t = self.ft
            self.sfx("shatter_cursor")
            self.bits.burst(c[0], c[1], 90, 600, [(255, 255, 255), (200, 200, 200), (255, 60, 40)], size=(2, 4), life=(0.6, 1.4))

    def damage_boss(self, amt, p):
        self.boss = max(0.0, self.boss - amt); self.hurt = 1.0; self.shake = max(self.shake, 10)
        self.sfx("eye_hurt", 0.8); self.sfx("hit", 0.7)
        self.bits.burst(p[0], p[1], 45, 700, [(255, 255, 230), (255, 80, 40)])
        if self.boss <= 0 and self.state == "fight":
            self.state = "win"; self.end_t = self.ft; self.projs = []; self.pat = None
            self.sfx("glow")
        elif self.boss < 0.5 and self.phase == 1:
            self.phase = 2; self.sfx("roar"); self.music.play("boss2.ogg", self.ft_abs, 0.5)

    # ---------- 한 프레임
    def step(self, screen, now, dt, mouse, down, pressed, released):
        self.ft_abs = now
        self.ft = now - self.t0
        e = self.ft
        self.mouse = mouse
        self.chip += (self.boss - self.chip) * min(1, dt * 2.5)
        self.hurt = max(0, self.hurt - dt * 3); self.shake = max(0, self.shake - dt * 30)
        self.inv = max(0, self.inv - dt); self.hit_flash = max(0, self.hit_flash - dt * 3)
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
        if shake > 0.5:
            screen.fill((0, 0, 0))
            screen.blit(fr, (random.uniform(-shake, shake), random.uniform(-shake, shake)))
        else:
            screen.blit(fr, (0, 0))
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
            self._once("i_hit", e >= 0, lambda: (self.sfx("eye_hurt"), self.sfx("hit"), self.bits.burst(*self.epos, 60, 700, [(255, 255, 230), (255, 80, 40)])))
            self._once("i_hurt2", e >= 0.5, lambda: self.sfx("eye_hurt", 0.8))
            self._once("i_close", e >= 1.75, lambda: self.sfx("hit", 0.8))
            self.bits.update_draw(fr, dt)
            return sh
        if self.tear is None:
            self.tear = B.HalfTear(self.desk, W, H)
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
            tear.draw(fr, kc)
            gk = ease(k / 0.45); curves = []
            for i, fy in enumerate((0.2, 0.42, 0.62, 0.82)):
                gl, gr = tear.grip(kc, fy); by = H * fy
                for side, gp in ((-1, gl), (1, gr)):
                    tip = (gp[0] + side * (30 + 60 * gk), gp[1] + math.sin(e * 8 + i) * 8)
                    base = (W / 2, by + 20)
                    Pp = (base, (base[0] + side * 15, by - 70), (tip[0] - side * 50, tip[1] - 70), tip)
                    curves.append((B.bez_cut(Pp, gk), (20 + 10 * ease((k - 0.4) / 0.5)) * max(1, H / 720), True))
            self.tent.draw(fr, e, curves)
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
        if k < 2.0:
            tear.draw(fr, kk)
        rel = ease((k - 0.18) / 0.45)
        if rel < 1:
            curves = []
            for i, fy in enumerate((0.2, 0.42, 0.62, 0.82)):
                gl, gr = tear.grip(min(kk, 0.35), fy); by = H * fy
                for side, gp in ((-1, gl), (1, gr)):
                    tip = lerp((gp[0] + side * 90, gp[1]), (W / 2 + side * 60, by), rel)
                    base = (W / 2, by + 20)
                    Pp = (base, (base[0] + side * 40, by - 90), (tip[0] - side * 80, tip[1] - 70), tip)
                    curves.append((B.bez_cut(Pp, 1 - rel * 0.95), 30 * max(1, H / 720), rel < 0.3))
            self.tent.draw(fr, e, curves)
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

    def _once(self, key, cond, fn):
        if not hasattr(self, "_done"): self._done = set()
        if cond and key not in self._done:
            self._done.add(key); fn()

    # ---------- 전투
    def _fight(self, e, dt, down, pressed, released):
        fr = self.fr; W, H = self.W, self.H
        self.arena.draw(fr, e, 0.25 if self.phase == 1 else 0.9)
        self.eye.draw(fr, e, *self.EC, self.look(self.mouse), anger=0.3 if self.phase == 1 else 1.0, hurt=self.hurt)
        curves, haz = [], []
        # 패턴 고르기
        if self.pat is None and e >= self.next_pat:
            if not self.order:
                self.order = ["throw", "aim", "fan", "sweep", "throw"] if self.phase == 1 else ["aim", "rain", "laser", "fan", "sweep", "throw", "laser"]
                random.shuffle(self.order)
            self.pat = Pattern(self.order.pop(), e, self)
        if self.pat:
            self.pat.update(e, dt, curves, haz)
            if self.pat.done:
                self.pat = None; self.next_pat = e + (1.0 if self.phase == 1 else 0.55)
        self.tent.draw(fr, e, curves)
        c, r = self.cur_center()
        # 날아오는 파일
        for p in self.projs:
            if p is self.held: continue
            p.update(dt, W, H)
            if p.owner == "boss":
                d = math.hypot(p.x - c[0], p.y - c[1])
                if pressed and self.held is None and d < 60 + r:
                    self.held = p; p.vx = p.vy = 0; p.owner = "player"; self.hist = []; self.sfx("swing", 0.5); pressed = False
                    continue
                if d < 24 + r:
                    p.alive = False; self.damage_player()
            elif p.owner == "player":
                dx, dy = self.EC[0] - p.x, self.EC[1] - p.y; dist = math.hypot(dx, dy) or 1
                sp = math.hypot(p.vx, p.vy) or 1
                if (p.vx * dx + p.vy * dy) / (sp * dist) > 0.6:          # 눈 쪽이면 따라가게 (조준 보정)
                    k_ = min(1.0, dt * 7)
                    p.vx += (dx / dist * sp - p.vx) * k_; p.vy += (dy / dist * sp - p.vy) * k_
                if dist < self.eye.S * 0.42:
                    p.alive = False; self.damage_boss(self.dmg_throw, (p.x, p.y))
        # 잡은 파일 던지기
        if self.held:
            h = self.held
            h.x, h.y = self.mouse[0] + 18, self.mouse[1] + 30
            self.hist.append((e, self.mouse)); self.hist = [q for q in self.hist if e - q[0] < 0.1]
            if not down:
                if len(self.hist) >= 2 and self.hist[-1][0] > self.hist[0][0]:
                    sp = self.hist[-1][0] - self.hist[0][0]
                    h.vx = (self.hist[-1][1][0] - self.hist[0][1][0]) / sp * 1.3
                    h.vy = (self.hist[-1][1][1] - self.hist[0][1][1]) / sp * 1.3
                if math.hypot(h.vx, h.vy) < 300:                     # 살짝 놓으면 눈 쪽으로 약하게
                    dx, dy = self.EC[0] - h.x, self.EC[1] - h.y; L = math.hypot(dx, dy) or 1
                    h.vx, h.vy = dx / L * 600, dy / L * 600
                h.spin = -900; self.held = None; self.sfx("whoosh", 0.7)
        # 위험 지역
        for hz in haz:
            if hz[0] == "box" and hz[1].collidepoint(c): self.damage_player()
            if hz[0] == "beam" and B.seg_dist(c, hz[1], hz[2]) < hz[3] + r: self.damage_player()
        # 베기 (눈 위를 빠르게 긁기)
        self.slash_cd = max(0, self.slash_cd - dt)
        self.slash_pts.append((e, self.mouse)); self.slash_pts = [q for q in self.slash_pts if e - q[0] < 0.15]
        if len(self.slash_pts) >= 2 and self.held is None:
            (t1, a), (t2, b) = self.slash_pts[0], self.slash_pts[-1]
            spd = math.hypot(b[0] - a[0], b[1] - a[1]) / max(1e-3, t2 - t1)
            pts = [q[1] for q in self.slash_pts]
            if spd > 1600 * max(1, H / 900):
                pygame.draw.lines(fr, (255, 240, 220), False, pts, 6)
                if self.slash_cd <= 0 and B.seg_dist(self.EC, a, b) < self.eye.S * 0.22:
                    self.slash_cd = 0.4; self.sfx("swing"); self.damage_boss(self.dmg_slash, self.EC)
        self.projs = [p for p in self.projs if p.alive]
        for p in self.projs:
            if p is not self.held: p.draw(fr, e)
        self.bits.update_draw(fr, dt)
        B.draw_boss_bar(fr, W, self.boss, self.chip, e)
        if self.held:
            fr.blit(self.held.img, (self.held.x - self.held.img.get_width() / 2, self.held.y - self.held.img.get_height() / 2))
        if self.state == "fight" and not (self.inv > 0 and int(e * 16) % 2):
            B.draw_arrow(fr, *self.mouse, self.cur_scale(), hit=self.hit_flash)
        B.draw_hearts(fr, 20, H - 46, max(0, self.hp), self.hpmax, size=int(18 * max(1, H / 900)))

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
            B.draw_arrow(fr, *self.mouse, self.cbase)
            if k > 3.8:
                f = B.font(B.KR_FONT, max(18, H // 36), True)
                tx = f.render("떨어진 두 조각을 원래 자리에 놓으세요", True, (255, 230, 220))
                fr.blit(tx, ((W - tx.get_width()) // 2, H * 0.08))
        return None


# ---------------------------------------------------------------- 녹화 시험용 자동 마우스
class Bot:
    def __init__(self, W, H, lose=False):
        self.W, self.H = W, H; self.p = (W / 2, H * 0.8); self.down = False; self.lose = lose
        self.mode = "idle"; self.timer = 0.0; self.goal = None; self.wander = 0.0

    def move(self, target, dt, speed):
        dx, dy = target[0] - self.p[0], target[1] - self.p[1]; L = math.hypot(dx, dy)
        st = speed * dt
        self.p = target if L <= st else (self.p[0] + dx / L * st, self.p[1] + dy / L * st)

    def step(self, g, dt):
        W, H = self.W, self.H
        if g.state == "intro":
            self.move((W / 2, H * 0.82), dt, 600); return self.p, False
        if g.state == "win":
            pcs = g.pieces
            if pcs is None: return self.p, False
            for side in (-1, 1):
                pc = pcs[side]
                if pc["st"] == "rest":
                    if math.hypot(self.p[0] - pc["pos"][0], self.p[1] - pc["pos"][1]) > 8:
                        self.move(pc["pos"], dt, 1200); return self.p, False
                    return self.p, True
                if pc["st"] == "drag":
                    _, ox, oy = g.drag
                    home = g.tear.home(side)
                    self.move((home[0] - ox, home[1] - oy), dt, 700); return self.p, True
            return self.p, False
        if g.state != "fight":
            return self.p, False
        c, r = g.cur_center()
        if g.held:                                          # 들고 있으면: 아래로 가서 눈 쪽으로 휙
            if self.mode != "throw":
                self.mode = "throw"; self.timer = 0.0; self.goal = (W * random.choice((0.3, 0.7)), H * 0.85)
            self.timer += dt
            if self.timer < 0.35:
                self.move(self.goal, dt, 1400); return self.p, True
            tgt = (g.EC[0] - (g.EC[0] - self.goal[0]) * 0.55, g.EC[1] - (g.EC[1] - self.goal[1]) * 0.55)
            self.move(tgt, dt, 2600)
            if math.hypot(self.p[0] - tgt[0], self.p[1] - tgt[1]) < 5:
                self.mode = "idle"; return self.p, False
            return self.p, True
        if self.lose:
            self.move((W / 2 + math.sin(g.ft * 0.7) * 100, H * 0.75), dt, 300); return self.p, False
        # 잡을 만한 파일
        best = None
        for p in g.projs:
            if p.owner != "boss": continue
            d = math.hypot(p.x - c[0], p.y - c[1])
            if d < 200 and (best is None or d < best[0]): best = (d, p)
        if best and best[0] < 200 and (len(g.projs) <= 3):
            p = best[1]
            self.move((p.x - 5, p.y - 8), dt, 2200)
            return self.p, math.hypot(p.x - c[0], p.y - c[1]) < 50
        # 피하기: 위험 반대쪽으로
        push = [0.0, 0.0]
        for p in g.projs:
            if p.owner != "boss": continue
            dx, dy = c[0] - p.x, c[1] - p.y; d = math.hypot(dx, dy) or 1
            if d < 260:
                push[0] += dx / d * (260 - d); push[1] += dy / d * (260 - d)
        if g.pat and g.pat.kind == "sweep":
            z = g.pat.zone
            tgt = (c[0], H * 0.4 if z.y > 0 else H * 0.75)
            self.move(tgt, dt, 1800); return self.p, False
        if g.pat and g.pat.kind == "laser" and g.pat.lang is not None:
            a = g.pat.lang + math.pi / 2
            self.move((self.p[0] + math.cos(a) * 300, min(H * 0.9, max(H * 0.6, self.p[1] + math.sin(a) * 300))), dt, 900)
            return self.p, False
        if push != [0.0, 0.0]:
            self.move((self.p[0] + push[0], self.p[1] + push[1]), dt, 1600)
        else:
            self.wander += dt
            if g.pat is None and g.slash_cd <= 0 and int(self.wander * 2) % 4 == 0:      # 가끔 베기
                self.move((g.EC[0] + 220, g.EC[1] + 40), dt, 1600)
                if math.hypot(self.p[0] - g.EC[0] - 220, self.p[1] - g.EC[1] - 40) < 10:
                    self.p = (g.EC[0] - 220, g.EC[1] - 30)
            else:
                self.move((W / 2 + math.sin(self.wander * 0.9) * W * 0.3, H * 0.8), dt, 700)
        self.p = (min(W - 10, max(10, self.p[0])), min(H - 10, max(10, self.p[1])))
        return self.p, False
