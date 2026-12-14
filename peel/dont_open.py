# dont_open - 바탕화면이 종이처럼 벗겨지는 장난 프로그램 (컴퓨터는 아무것도 바꾸지 않음)
# ESC: 즉시 종료
import os, sys, math, random, wave, subprocess

IS_WIN = sys.platform.startswith("win")
RECORD = os.environ.get("PEEL_RECORD")          # 테스트 녹화용 (파일 경로)

if IS_WIN:
    import ctypes
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(2)
    except Exception:
        try:
            ctypes.windll.user32.SetProcessDPIAware()
        except Exception:
            pass

import numpy as np
import mss

os.environ["SDL_VIDEO_WINDOW_POS"] = "0,0"
os.environ["PYGAME_HIDE_SUPPORT_PROMPT"] = "1"
import pygame

# ---------------------------------------------------------------- 타임라인(초)
T_LIFT, T_PEEL, T_HOLD, T_SNAP, T_SNAP_END, T_GLITCH_END, T_END = 0.4, 0.9, 3.3, 6.5, 7.25, 7.8, 8.1
T_TENT = 5.2          # 촉수가 나오기 시작

SR = 22050
CURL = 0.6


def ease(x):
    x = max(0.0, min(1.0, x))
    return x * x * (3 - 2 * x)


# ---------------------------------------------------------------- 소리 (직접 합성)
def build_track():
    n = int(SR * (T_END + 0.5))
    t = np.arange(n) / SR
    out = np.zeros(n)
    rng = np.random.default_rng(7)
    noise = rng.standard_normal(n)

    def env(a, b, fade=0.3):
        e = np.clip((t - a) / fade, 0, 1) * np.clip((b - t) / fade, 0, 1)
        return e

    # 낮은 웅웅 소리
    drone = (np.sin(2 * np.pi * 55 * t) + 0.6 * np.sin(2 * np.pi * 82.4 * t + 1)
             + 0.3 * np.sin(2 * np.pi * 110.7 * t)) * (0.6 + 0.4 * np.sin(2 * np.pi * 0.7 * t))
    out += 0.22 * drone * env(T_PEEL, T_SNAP_END, 0.8)
    # 종이 바스락
    hp = noise - np.concatenate([[0], noise[:-1]])
    pulses = np.zeros(n)
    for _ in range(140):
        c = rng.uniform(T_LIFT, T_HOLD)
        i = int(c * SR); L = int(rng.uniform(0.004, 0.03) * SR)
        pulses[i:i + L] += rng.uniform(0.3, 1.0) * np.exp(-np.arange(min(L, n - i)) / (L / 4))
    out += 0.25 * hp * pulses
    # 해골이 나타날 때 올라가는 소리
    a = (t >= 3.8) & (t < T_TENT + 0.3)
    f = 300 + 500 * (t - 3.8) / (T_TENT - 3.8)
    out += 0.07 * np.sin(2 * np.pi * np.cumsum(f) / SR) * a * env(3.8, T_TENT + 0.3, 1.0)
    # 촉수 꿈틀 소리 (거친 저음 + 지글지글)
    fr = 38 + 14 * np.sin(2 * np.pi * 3.1 * t) + 9 * np.sin(2 * np.pi * 7.3 * t)
    saw = 2 * ((np.cumsum(fr) / SR) % 1) - 1
    crush = np.round(saw * 6) / 6
    wob = 0.6 + 0.4 * (np.sin(2 * np.pi * 11 * t) > 0)
    out += 0.28 * crush * wob * env(T_TENT, T_SNAP_END, 0.4)
    out += 0.08 * noise * (rng.random(n) > 0.97) * env(T_TENT, T_SNAP_END, 0.3)
    # 쾅 (다시 덮일 때)
    i0 = int(T_SNAP_END * SR)
    k = np.arange(n - i0) / SR
    out[i0:] += 0.9 * np.sin(2 * np.pi * 48 * k) * np.exp(-k * 7)
    out[i0:] += 0.35 * noise[i0:] * np.exp(-k * 18)
    # 지지직
    g = (t >= T_SNAP_END) & (t < T_GLITCH_END)
    sq = np.sign(np.sin(2 * np.pi * 740 * t)) * (rng.random(n) > 0.5)
    out += 0.12 * sq * g * (np.sin(2 * np.pi * 23 * t) > 0)
    out = np.clip(out, -1, 1)
    st = np.stack([out, out], axis=1)
    return (st * 30000).astype(np.int16)


def error_ding():
    n = int(SR * 0.6)
    t = np.arange(n) / SR
    s = (np.sin(2 * np.pi * 523 * t) + 0.7 * np.sin(2 * np.pi * 659 * t)) * np.exp(-t * 6) * 0.35
    st = np.stack([s, s], axis=1)
    return (st * 30000).astype(np.int16)


# ---------------------------------------------------------------- 도형 도우미
def clip_half(poly, C, d, f, keep_less):
    """poly를 dot(p-C,d) <= f (keep_less) 또는 >= f 로 자르기"""
    def val(p):
        v = (p[0] - C[0]) * d[0] + (p[1] - C[1]) * d[1] - f
        return -v if not keep_less else v
    res = []
    for i in range(len(poly)):
        P, Q = poly[i], poly[(i + 1) % len(poly)]
        vp, vq = val(P), val(Q)
        if vp <= 0:
            res.append(P)
        if (vp <= 0) != (vq <= 0):
            s = vp / (vp - vq)
            res.append((P[0] + (Q[0] - P[0]) * s, P[1] + (Q[1] - P[1]) * s))
    return res


def reflect(p, C, d, f):
    v = (p[0] - C[0]) * d[0] + (p[1] - C[1]) * d[1]
    k = (1 + CURL) * (f - v)   # 말려서 접힌 면이 짧아 보이게
    return (p[0] + k * d[0], p[1] + k * d[1])


def bbox(poly, W, H):
    xs = [p[0] for p in poly]; ys = [p[1] for p in poly]
    x0 = max(0, int(min(xs)) - 2); y0 = max(0, int(min(ys)) - 2)
    x1 = min(W, int(max(xs)) + 3); y1 = min(H, int(max(ys)) + 3)
    if x1 <= x0 or y1 <= y0:
        return None
    return pygame.Rect(x0, y0, x1 - x0, y1 - y0)


# ---------------------------------------------------------------- 뒤쪽 해킹 화면
WORDS = ["CLOSE_IT_NOW", "0x0000DEAD", "WATCHING_YOU", "KERNEL_BREACH", "SEGMENTATION",
         "VOID_ENTITY", "EYE_TRACK", "DO_NOT_LOOK_BEHIND", "LAYER_0", "UNSEALED",
         "SURFACE_DETACHED", "WALLPAPER_DEAD", "SYS_LAYER_0", "PROC_MEM", "IT_SEES_YOU"]


class Back:
    def __init__(self, W, H):
        self.W, self.H = W, H
        rnd = random.Random(3)
        fs = max(11, H // 52)
        self.font = pygame.font.SysFont("consolas,dejavusansmono,couriernew,monospace", fs, bold=True)
        lh = self.font.get_linesize()
        # 배경 (어두운 빨강 + 가운데 밝게)
        self.bg = pygame.Surface((W, H))
        self.bg.fill((6, 0, 0))
        g = pygame.Surface((W // 8, H // 8), pygame.SRCALPHA)
        for r in range(max(W, H) // 8, 0, -2):
            a = int(60 * (1 - r / (max(W, H) / 8)))
            pygame.draw.circle(g, (120, 0, 0, a), (int(W * 0.72) // 8, int(H * 0.35) // 8), r)
        self.bg.blit(pygame.transform.smoothscale(g, (W, H)), (0, 0))
        # 글자 기둥들
        self.cols = []
        x = rnd.randint(0, 20)
        while x < W:
            lines = []
            for _ in range(int(H * 2 / lh) + 2):
                r = rnd.random()
                if r < 0.18:
                    s = rnd.choice(WORDS) + rnd.choice(["", " // " + rnd.choice(WORDS), ": " + hex(rnd.randint(0, 65535))])
                    lines.append((s, (255, 40, 30)))
                elif r < 0.5:
                    s = "0x%04X: " % rnd.randint(0, 65535) + " ".join("%02X" % rnd.randint(0, 255) for _ in range(rnd.randint(2, 6)))
                    lines.append((s, (190, 10, 10)))
                elif r < 0.75:
                    s = " ".join(format(rnd.randint(0, 255), "08b") for _ in range(rnd.randint(1, 3)))
                    lines.append((s, (120, 0, 0)))
                else:
                    lines.append(("", (0, 0, 0)))
            cw = max(self.font.size(s)[0] for s, _ in lines) + 18
            surf = pygame.Surface((cw, len(lines) * lh))
            surf.fill((0, 0, 0)); surf.set_colorkey((0, 0, 0))
            for i, (s, c) in enumerate(lines):
                if s:
                    surf.blit(self.font.render(s, True, c), (0, i * lh))
            speed = rnd.uniform(10, 45) * rnd.choice([1, -1])
            self.cols.append((x, surf, speed, rnd.uniform(0, surf.get_height())))
            x += cw
        # 해골 (점으로)
        self.sk_size = int(H * 0.42)
        self.skull = self._skull(self.sk_size)
        self.sk_pos = (int(W * 0.80 - self.sk_size / 2), int(H * 0.30 - self.sk_size / 2))
        self.glow = self._glow(int(H * 0.09))
        # 주사선
        self.scan = pygame.Surface((W, H), pygame.SRCALPHA)
        for y in range(0, H, 3):
            pygame.draw.line(self.scan, (0, 0, 0, 70), (0, y), (W, y))
        self.frame = pygame.Surface((W, H))

    def _skull(self, S):
        """붉은 글리치 해골 (꽉 찬 모양 + 가로 줄무늬 잡음)"""
        rng = np.random.default_rng(5)
        u = (np.arange(S)[:, None] / S) * 2 - 1      # [x, y] 순서
        v = (np.arange(S)[None, :] / S) * 2 - 1
        e = (u / 0.78) ** 2 + ((v + 0.18) / 0.68) ** 2
        m = (e < 1) | ((np.abs(u) < 0.46) & (v > 0.25) & (v < 0.86))
        eye = (((np.abs(u) - 0.32) / 0.2) ** 2 + ((v - 0.08) / 0.17) ** 2) < 1
        nose = (v > 0.26) & (v < 0.46) & (np.abs(u) < (v - 0.26) * 0.45)
        teeth = (v > 0.58) & (v < 0.8) & (np.abs(u) < 0.4) & ((((u + 1) / 0.1).astype(int) % 2) == 0)
        jawline = (v > 0.5) & (v < 0.54) & (np.abs(u) < 0.46)
        m = m & ~eye & ~nose & ~teeth & ~jawline
        row = rng.uniform(0.45, 1.0, S)[None, :]            # 줄마다 밝기 다르게
        row = np.repeat(row[:, ::3], 3, axis=1)[:, :S]
        edge = np.clip(e, 0, 1)
        r = (255 * row * (0.55 + 0.45 * edge)).clip(0, 255)
        surf = pygame.Surface((S, S), pygame.SRCALPHA)
        rgb = np.zeros((S, S, 3), np.uint8)
        rgb[..., 0] = r; rgb[..., 1] = (r * 0.08); rgb[..., 2] = (r * 0.06)
        pygame.surfarray.blit_array(surf, rgb)
        a = pygame.surfarray.pixels_alpha(surf)
        a[:] = (m * 235).astype(np.uint8)
        del a
        self.skull_hot = surf.copy()
        self.skull_hot.fill((255, 120, 120, 0), special_flags=pygame.BLEND_RGBA_ADD)
        return surf

    def draw_skull(self, fr, t, alpha):
        S = self.sk_size
        x0, y0 = self.sk_pos
        k = int(t * 14)
        rnd = random.Random(k)
        self.skull.set_alpha(int(255 * alpha))
        self.skull_hot.set_alpha(int(110 * alpha))
        y = 0
        while y < S:
            h = rnd.randint(3, max(4, S // 18))
            dx = 0
            if rnd.random() < 0.3:
                dx = rnd.randint(-S // 10, S // 10)
            if rnd.random() < 0.06:
                y += h
                continue  # 줄 빠짐
            area = pygame.Rect(0, y, S, min(h, S - y))
            fr.blit(self.skull, (x0 + dx, y0 + y), area)
            if rnd.random() < 0.35:
                fr.blit(self.skull_hot, (x0 + dx + rnd.randint(4, 10), y0 + y), area)
            y += h
        # 지지직 블록
        for _ in range(int(6 * alpha)):
            bw = rnd.randint(S // 20, S // 5); bh = rnd.randint(2, 6)
            pygame.draw.rect(fr, (rnd.randint(150, 255), 0, 0),
                             (x0 + rnd.randint(-S // 8, S), y0 + rnd.randint(0, S), bw, bh))

    def _glow(self, R):
        g = pygame.Surface((R * 2, R * 2))
        for r in range(R, 0, -1):
            k = (1 - r / R) ** 2
            g.fill((0, 0, 0), None)
        for r in range(R, 0, -1):
            k = (1 - r / R) ** 2.2
            pygame.draw.circle(g, (int(255 * k), int(40 * k * k), int(30 * k * k)), (R, R), r)
        return g

    def render(self, t, skull_a):
        fr = self.frame
        fr.blit(self.bg, (0, 0))
        for x, surf, sp, off in self.cols:
            h = surf.get_height()
            y = -((off + sp * t) % (h - self.H)) if h > self.H else 0
            fr.blit(surf, (x, y))
        if skull_a > 0:
            self.draw_skull(fr, t, skull_a)
            S = self.sk_size
            pulse = 0.75 + 0.25 * math.sin(t * 9)
            R = self.glow.get_width() // 2
            for ex in (-0.32, 0.32):
                cx = self.sk_pos[0] + (ex + 1) / 2 * S
                cy = self.sk_pos[1] + (0.08 + 1) / 2 * S
                sz = int(R * 2 * pulse * skull_a)
                if sz > 2:
                    gl = pygame.transform.smoothscale(self.glow, (sz, sz))
                    fr.blit(gl, (cx - sz / 2, cy - sz / 2), special_flags=pygame.BLEND_ADD)
                    pygame.draw.circle(fr, (255, int(200 * skull_a), int(180 * skull_a)), (int(cx), int(cy)), max(1, int(S * 0.018)))
        fr.blit(self.scan, (0, 0))
        return fr


# ---------------------------------------------------------------- 종이 뒷면
class Paper:
    def __init__(self, W, H):
        self.W, self.H = W, H
        self.grid = max(16, H // 30)
        f = pygame.font.SysFont("consolas,dejavusansmono,couriernew,monospace", max(14, H // 26), bold=True)
        txt = f.render("LAYER_0 // DO NOT PEEL", True, (205, 40, 40))
        pad = 10
        self.stamp = pygame.Surface((txt.get_width() + pad * 2, txt.get_height() + pad), pygame.SRCALPHA)
        pygame.draw.rect(self.stamp, (205, 40, 40, 255), self.stamp.get_rect(), 3, border_radius=4)
        self.stamp.blit(txt, (pad, pad // 2))
        self.stamp.set_alpha(200)

    def draw(self, screen, C, d, f, removed, flap):
        W, H = self.W, self.H
        rb = bbox(flap, W, H)
        if rb is None:
            return
        surf = pygame.Surface(rb.size, pygame.SRCALPHA)
        surf.fill((232, 236, 240, 255))
        ox, oy = rb.x, rb.y

        def seg(P, Q, col, w=1):
            # 원래 자리(벗겨진 부분)에서 잘라서 접힌 쪽으로 뒤집기
            vp = (P[0] - C[0]) * d[0] + (P[1] - C[1]) * d[1] - f
            vq = (Q[0] - C[0]) * d[0] + (Q[1] - C[1]) * d[1] - f
            if vp > 0 and vq > 0:
                return
            if vp > 0 or vq > 0:
                s = vp / (vp - vq)
                M = (P[0] + (Q[0] - P[0]) * s, P[1] + (Q[1] - P[1]) * s)
                if vp > 0: P = M
                else: Q = M
            A = reflect(P, C, d, f); B = reflect(Q, C, d, f)
            pygame.draw.line(surf, col, (A[0] - ox, A[1] - oy), (B[0] - ox, B[1] - oy), w)

        g = self.grid
        i = 0
        x = W
        while x > W - 2.6 * f - g:
            seg((x, 0), (x, H), (150, 170, 200) if i % 5 else (110, 135, 175), 1)
            x -= g; i += 1
        y = 0; i = 0
        while y < H:
            seg((0, y), (W, y), (150, 170, 200) if i % 5 else (110, 135, 175), 1)
            y += g; i += 1
            if y > 2.6 * f + g:
                break
        seg((W - 3 * g, 0), (W - 3 * g, H), (220, 90, 90), 2)
        # 빨간 도장 글씨
        if f > H * 0.12:
            e = (1, 0)
            k = 2 * (e[0] * d[0] + e[1] * d[1])
            e2 = (e[0] - k * d[0], e[1] - k * d[1])
            ang = math.degrees(math.atan2(e2[1], e2[0]))
            Q = (C[0] + d[0] * f * 0.55 + (-d[1]) * f * 0.15, C[1] + d[1] * f * 0.55 + d[0] * f * 0.15)
            Q2 = reflect(Q, C, d, f)
            rot = pygame.transform.rotate(self.stamp, -ang)
            surf.blit(rot, (Q2[0] - ox - rot.get_width() / 2, Q2[1] - oy - rot.get_height() / 2))
        # 접힌 곳 근처 그림자 (말린 느낌)
        L = W + H
        n = (-d[1], d[0])
        Fp = (C[0] + d[0] * f, C[1] + d[1] * f)
        steps = 14
        width = max(30, f * 0.25)
        for s in range(steps):
            a0 = width * s / steps; a1 = width * (s + 1) / steps
            al = int(85 * (1 - s / steps) ** 1.6)
            pts = []
            for a in (a0, a1):
                c = (Fp[0] - d[0] * 0 + d[0] * a, Fp[1] + d[1] * a)  # 접힌 쪽(바깥 방향)
                pts.append(c)
            # 접힌 쪽은 dot 증가 방향
            P0 = (Fp[0] + d[0] * a0 + n[0] * L, Fp[1] + d[1] * a0 + n[1] * L)
            P1 = (Fp[0] + d[0] * a0 - n[0] * L, Fp[1] + d[1] * a0 - n[1] * L)
            P2 = (Fp[0] + d[0] * a1 - n[0] * L, Fp[1] + d[1] * a1 - n[1] * L)
            P3 = (Fp[0] + d[0] * a1 + n[0] * L, Fp[1] + d[1] * a1 + n[1] * L)
            sh = pygame.Surface(rb.size, pygame.SRCALPHA)
            pygame.draw.polygon(sh, (60, 60, 80, al), [(p[0] - ox, p[1] - oy) for p in (P0, P1, P2, P3)])
            surf.blit(sh, (0, 0))
        # 모양대로 자르기
        mask = pygame.Surface(rb.size, pygame.SRCALPHA)
        mask.fill((255, 255, 255, 0))
        pygame.draw.polygon(mask, (255, 255, 255, 255), [(p[0] - ox, p[1] - oy) for p in flap])
        surf.blit(mask, (0, 0), special_flags=pygame.BLEND_RGBA_MULT)
        screen.blit(surf, rb.topleft)
        pygame.draw.aalines(screen, (150, 155, 165), True, flap)


# ---------------------------------------------------------------- 붉은 글리치 촉수
def bez(P0, P1, P2, P3, s):
    a = (1 - s) ** 3; b = 3 * (1 - s) ** 2 * s; c = 3 * (1 - s) * s * s; d = s ** 3
    return (a * P0[0] + b * P1[0] + c * P2[0] + d * P3[0], a * P0[1] + b * P1[1] + c * P2[1] + d * P3[1])


def draw_tentacles(screen, t, C, d, f, grow, W, H):
    if grow <= 0 or f < 5:
        return
    n = (-d[1], d[0])
    Fp = (C[0] + d[0] * f, C[1] + d[1] * f)
    flap_tip = reflect(C, C, d, f)          # 접힌 종이 끝 (원래 모서리)
    seeds = [(-0.55, 0.00, 1.0), (-0.2, 0.25, 0.85), (0.15, -0.2, 0.9), (0.45, 0.15, 0.7)]
    rnd = random.Random(int(t * 20))
    for idx, (side, tipoff, wmul) in enumerate(seeds):
        # 뿌리: 벗겨진 틈 안쪽
        base = (Fp[0] - d[0] * f * 0.55 + n[0] * f * side * 0.8, Fp[1] - d[1] * f * 0.55 + n[1] * f * side * 0.8)
        base = (min(W - 5, max(5, base[0])), min(H - 5, max(5, base[1])))
        # 끝: 종이 끝 근처를 잡음
        tip = (flap_tip[0] + n[0] * f * tipoff * 0.35 - d[0] * f * 0.05 * idx,
               flap_tip[1] + n[1] * f * tipoff * 0.35 - d[1] * f * 0.05 * idx)
        ph = t * (3 + idx) + idx * 2
        sway = f * 0.35
        P1 = (base[0] + n[0] * sway * math.sin(ph) - d[0] * f * 0.2, base[1] + n[1] * sway * math.sin(ph) - d[1] * f * 0.2)
        P2 = (tip[0] + n[0] * sway * math.cos(ph * 1.3) + d[0] * f * 0.1, tip[1] + n[1] * sway * math.cos(ph * 1.3) + d[1] * f * 0.1)
        g = min(1.0, max(0.0, grow * 1.25 - idx * 0.08))
        if g <= 0:
            continue
        N = 34
        pts = [bez(base, P1, P2, tip, g * i / N) for i in range(N + 1)]
        w0 = max(8, f * 0.075) * wmul
        left, right = [], []
        for i, p in enumerate(pts):
            q = pts[min(i + 1, N)] if i < N else p
            pr = pts[i - 1] if i > 0 else p
            tx, ty = q[0] - pr[0], q[1] - pr[1]
            L = math.hypot(tx, ty) or 1
            nx, ny = -ty / L, tx / L
            w = w0 * (1 - i / N * 0.85) * (1 + 0.15 * math.sin(i * 0.9 + t * 12))
            gx = rnd.randint(-6, 6) if rnd.random() < 0.12 else 0   # 글리치 흔들림
            left.append((p[0] + nx * w + gx, p[1] + ny * w))
            right.append((p[0] - nx * w + gx, p[1] - ny * w))
        poly = left + right[::-1]
        pygame.draw.polygon(screen, (95, 0, 0), poly)
        inner = [((l[0] * 0.65 + r[0] * 0.35), (l[1] * 0.65 + r[1] * 0.35)) for l, r in zip(left, right)]
        pygame.draw.lines(screen, (200, 10, 10), False, [((l[0] + r[0]) / 2, (l[1] + r[1]) / 2) for l, r in zip(left, right)], max(2, int(w0 * 0.9)))
        pygame.draw.lines(screen, (255, 70, 60), False, inner, max(1, int(w0 * 0.25)))
        # 마디 (가로로 찢어지는 조각)
        for i in range(3, N, 4):
            if rnd.random() < 0.5:
                p = pts[i]
                bw = int(w0 * rnd.uniform(1.2, 3.0))
                pygame.draw.rect(screen, (rnd.randint(180, 255), 0, 0), (p[0] - bw / 2 + rnd.randint(-8, 8), p[1], bw, rnd.randint(2, 4)))
        # 잡는 손가락
        if g > 0.95:
            e = pts[-1]
            for a in (-0.9, -0.2, 0.5):
                ang = math.atan2(pts[-1][1] - pts[-4][1], pts[-1][0] - pts[-4][0]) + a
                L = w0 * 2.2
                pygame.draw.line(screen, (230, 20, 20), e, (e[0] + math.cos(ang) * L, e[1] + math.sin(ang) * L), max(2, int(w0 * 0.35)))


def glitch_blit(screen, layer, t, W, H):
    """가로로 잘게 찢어서 어긋나게 + 붉은 잔상"""
    rnd = random.Random(int(t * 16) + 99)
    y = 0
    while y < H:
        h = rnd.randint(4, max(6, H // 40))
        dx = rnd.randint(-W // 50, W // 50) if rnd.random() < 0.35 else 0
        area = pygame.Rect(0, y, W, min(h, H - y))
        if rnd.random() < 0.25:
            screen.blit(layer, (dx + rnd.randint(5, 14), y), area, special_flags=pygame.BLEND_ADD)
        if rnd.random() > 0.05:
            screen.blit(layer, (dx, y), area)
        y += h


# ---------------------------------------------------------------- 가짜 오류창 (윈도우가 아닐 때 / 녹화용)
def draw_dialog(screen, W, H, hover=False):
    fs = pygame.font.SysFont("segoeui,dejavusans,arial", 15)
    fb = pygame.font.SysFont("segoeui,dejavusans,arial", 15, bold=True)
    fi = pygame.font.SysFont("segoeui,dejavusans,arial", 12, italic=True)
    w, h = 440, 170
    r = pygame.Rect((W - w) // 2, (H - h) // 2, w, h)
    sh = pygame.Surface((w + 30, h + 30), pygame.SRCALPHA)
    for i in range(15):
        pygame.draw.rect(sh, (0, 0, 0, 6), sh.get_rect().inflate(-i * 2, -i * 2), border_radius=12)
    screen.blit(sh, (r.x - 12, r.y - 8))
    pygame.draw.rect(screen, (255, 255, 255), r)
    pygame.draw.rect(screen, (110, 110, 110), r, 1)
    screen.blit(fs.render("Windows Explorer", True, (0, 0, 0)), (r.x + 12, r.y + 8))
    xr = pygame.Rect(r.right - 46, r.y + 1, 45, 30)
    pygame.draw.line(screen, (0, 0, 0), (xr.centerx - 5, xr.centery - 5), (xr.centerx + 5, xr.centery + 5))
    pygame.draw.line(screen, (0, 0, 0), (xr.centerx + 5, xr.centery - 5), (xr.centerx - 5, xr.centery + 5))
    ic = (r.x + 40, r.y + 70)
    pygame.draw.circle(screen, (220, 40, 40), ic, 17)
    pygame.draw.line(screen, (255, 255, 255), (ic[0] - 6, ic[1] - 6), (ic[0] + 6, ic[1] + 6), 3)
    pygame.draw.line(screen, (255, 255, 255), (ic[0] + 6, ic[1] - 6), (ic[0] - 6, ic[1] + 6), 3)
    screen.blit(fb.render("DO NOT LOOK BEHIND THE WALLPAPER.", True, (0, 0, 0)), (r.x + 72, r.y + 56))
    screen.blit(fi.render("— With love, Verity", True, (120, 120, 120)), (r.x + 72, r.y + 80))
    foot = pygame.Rect(r.x + 1, r.bottom - 48, w - 2, 47)
    pygame.draw.rect(screen, (240, 240, 240), foot)
    ok = pygame.Rect(r.right - 100, r.bottom - 37, 86, 26)
    pygame.draw.rect(screen, (229, 241, 251) if hover else (225, 225, 225), ok)
    pygame.draw.rect(screen, (0, 120, 215), ok, 2 if hover else 1)
    t = fs.render("OK", True, (0, 0, 0))
    screen.blit(t, t.get_rect(center=ok.center))
    return ok


def draw_cursor(screen, x, y):
    pts = [(0, 0), (0, 17), (4, 13), (7, 20), (10, 19), (7, 12), (12, 12)]
    pts = [(x + a, y + b) for a, b in pts]
    pygame.draw.polygon(screen, (255, 255, 255), pts)
    pygame.draw.polygon(screen, (0, 0, 0), pts, 1)


# ---------------------------------------------------------------- 메인
def main():
    with (mss.MSS() if hasattr(mss, 'MSS') else mss.mss()) as sct:
        mon = sct.monitors[1]
        shot = sct.grab(mon)
    W, H = shot.size
    pygame.mixer.pre_init(SR, -16, 2, 512)
    pygame.init()
    screen = pygame.display.set_mode((W, H), pygame.NOFRAME)
    pygame.display.set_caption("dont_open")
    desk = pygame.image.frombytes(shot.rgb, (W, H), "RGB").convert()
    screen.blit(desk, (0, 0)); pygame.display.flip()
    if IS_WIN:
        try:
            hwnd = pygame.display.get_wm_info()["window"]
            ctypes.windll.user32.SetWindowPos(hwnd, -1, mon["left"], mon["top"], W, H, 0x0040)
            ctypes.windll.user32.SetForegroundWindow(hwnd)
        except Exception:
            pass

    back = Back(W, H)
    paper = Paper(W, H)
    track = build_track()
    audio_ok = False
    try:
        if not RECORD:
            pygame.sndarray.make_sound(track).play()
            audio_ok = True
    except Exception:
        pass

    rec = None
    if RECORD:
        with wave.open(RECORD + ".wav", "wb") as wf:
            wf.setnchannels(2); wf.setsampwidth(2); wf.setframerate(SR)
            wf.writeframes(track.tobytes())
        rec = subprocess.Popen(["ffmpeg", "-y", "-v", "error", "-f", "rawvideo", "-pix_fmt", "rgb24",
                                "-s", f"{W}x{H}", "-r", "30", "-i", "-", "-c:v", "libx264", "-preset", "veryfast",
                                "-pix_fmt", "yuv420p", RECORD + ".video.mp4"], stdin=subprocess.PIPE)

    C = (float(W), 0.0)
    diag = math.hypot(W, H)
    shadow_lo = pygame.Surface((W // 8, H // 8), pygame.SRCALPHA)
    tent_layer = pygame.Surface((W, H), pygame.SRCALPHA)
    clock = pygame.time.Clock()
    start = pygame.time.get_ticks()
    frame_i = 0
    rnd = random.Random(1)
    rect_poly = [(0.0, 0.0), (float(W), 0.0), (float(W), float(H)), (0.0, float(H))]
    quit_now = False

    while True:
        t = frame_i / 30.0 if RECORD else (pygame.time.get_ticks() - start) / 1000.0
        for e in pygame.event.get():
            if e.type == pygame.QUIT or (e.type == pygame.KEYDOWN and e.key == pygame.K_ESCAPE):
                quit_now = True
        if quit_now or t >= T_END:
            break

        # 벗겨진 정도
        fmax = diag * 0.33
        if t < T_LIFT:
            f = 0
        elif t < T_PEEL:
            f = diag * 0.025 * ease((t - T_LIFT) / (T_PEEL - T_LIFT)) * (1 + 0.3 * math.sin(t * 30))
        elif t < T_HOLD:
            f = diag * 0.025 + (fmax - diag * 0.025) * ease((t - T_PEEL) / (T_HOLD - T_PEEL))
        elif t < T_SNAP:
            f = fmax * (1 + 0.025 * math.sin(t * 2.3) + 0.01 * math.sin(t * 7.1))
        elif t < T_SNAP_END:
            x = (t - T_SNAP) / (T_SNAP_END - T_SNAP)
            # 처음엔 힘겹게 버티다가 확 당겨짐
            f = fmax * (1 - (0.12 * math.sin(x * 20) * (1 - x) * x + x ** 2.6))
            f = max(0.0, f)
        else:
            f = 0
        prog = min(1, f / fmax)
        ang = math.radians(40 - 7 * prog + 1.5 * math.sin(t * 1.7) * prog)
        d = (-math.cos(ang), math.sin(ang))

        screen.blit(desk, (0, 0))
        if f > 1:
            removed = clip_half(rect_poly, C, d, f, True)
            kept = clip_half(rect_poly, C, d, f, False)
            flap = [reflect(p, C, d, f) for p in removed]
            skull_a = ease((t - 3.7) / 1.3) if t > 3.7 else 0
            if t > 4.8 and rnd.random() < 0.25:
                skull_a = min(1, skull_a + 0.4)
            bf = back.render(t, skull_a)
            rb = bbox(removed, W, H)
            if rb:
                tmp = pygame.Surface(rb.size)
                tmp.blit(bf, (0, 0), area=rb)
                if len(kept) >= 3:
                    pygame.draw.polygon(tmp, (255, 0, 255), [(p[0] - rb.x, p[1] - rb.y) for p in kept])
                tmp.set_colorkey((255, 0, 255))
            # 종이 그림자
            shadow_lo.fill((0, 0, 0, 0))
            off = 3 + 10 * prog
            pygame.draw.polygon(shadow_lo, (0, 0, 0, 120), [((p[0] - off * 0.6) / 8, (p[1] + off) / 8) for p in flap])
            big = pygame.transform.smoothscale(pygame.transform.smoothscale(shadow_lo, (W // 16, H // 16)), (W, H))
            screen.blit(big, (0, 0))
            if rb:
                screen.blit(tmp, rb.topleft)
            paper.draw(screen, C, d, f, removed, flap)
            if t > T_TENT:
                grow = ease((t - T_TENT) / (T_SNAP - T_TENT - 0.15))
                tent_layer.fill((0, 0, 0, 0))
                draw_tentacles(tent_layer, t, C, d, f, grow, W, H)
                glitch_blit(screen, tent_layer, t, W, H)

        # 다시 덮인 뒤 지지직
        if T_SNAP_END <= t < T_GLITCH_END or (T_HOLD < t < T_SNAP and rnd.random() < 0.04):
            for _ in range(rnd.randint(4, 10)):
                y = rnd.randint(0, H - 10); hh = rnd.randint(4, max(5, H // 14))
                dx = rnd.randint(-W // 18, W // 18)
                strip = screen.subsurface(pygame.Rect(0, y, W, min(hh, H - y))).copy()
                screen.blit(strip, (dx, y))
            red = pygame.Surface((W, H)); red.fill((rnd.randint(30, 80), 0, 0))
            screen.blit(red, (0, 0), special_flags=pygame.BLEND_ADD)

        pygame.display.flip()
        if rec:
            rec.stdin.write(pygame.image.tobytes(screen, "RGB"))
        else:
            clock.tick(60)
        frame_i += 1

    if quit_now:
        if rec:
            rec.stdin.close(); rec.wait()
        pygame.quit()
        return

    # ------------------------------------------------ 오류창
    if IS_WIN and not RECORD:
        pygame.quit()
        try:
            ctypes.windll.user32.MessageBoxW(0, "DO NOT LOOK BEHIND THE WALLPAPER.\n\n— With love, Verity",
                                             "Windows Explorer", 0x10 | 0x1000 | 0x40000)
        except Exception:
            pass
        return

    try:
        if not RECORD:
            pygame.sndarray.make_sound(error_ding()).play()
    except Exception:
        pass
    t0 = frame_i
    cur_from = (W * 0.62, H * 0.75)
    while True:
        k = (frame_i - t0) / 30.0
        done = False
        for e in pygame.event.get():
            if e.type == pygame.QUIT or (e.type == pygame.KEYDOWN and e.key in (pygame.K_ESCAPE, pygame.K_RETURN)):
                done = True
        screen.blit(desk, (0, 0))
        okr = draw_dialog(screen, W, H)
        if RECORD:
            m = ease((k - 0.8) / 1.2)
            cx = cur_from[0] + (okr.centerx - cur_from[0]) * m
            cy = cur_from[1] + (okr.centery - cur_from[1]) * m
            hover = okr.collidepoint(cx, cy)
            if hover:
                draw_dialog(screen, W, H, hover=True)
            draw_cursor(screen, int(cx), int(cy))
            if k > 2.6:
                done = True
        else:
            mp = pygame.mouse.get_pos()
            draw_dialog(screen, W, H, hover=okr.collidepoint(mp))
            if pygame.mouse.get_pressed()[0] and okr.collidepoint(mp):
                done = True
        pygame.display.flip()
        if rec:
            rec.stdin.write(pygame.image.tobytes(screen, "RGB"))
        else:
            clock.tick(60)
        frame_i += 1
        if done:
            break
    if rec:
        # 끝: 원래 바탕화면 잠깐
        screen.blit(desk, (0, 0)); pygame.display.flip()
        for _ in range(20):
            rec.stdin.write(pygame.image.tobytes(screen, "RGB"))
        rec.stdin.close(); rec.wait()
    pygame.quit()


if __name__ == "__main__":
    main()
