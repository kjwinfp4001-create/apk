# dont_open - 바탕화면이 종이처럼 벗겨지는 장난 프로그램 (컴퓨터는 아무것도 바꾸지 않음)
# ESC: 즉시 종료
import os, sys, math, random, wave, subprocess

IS_WIN = sys.platform.startswith("win")
IS_MAC = sys.platform == "darwin"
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
from shatter import Shatter, build_scene, OWN
from bossfight import BossGame, Music, Bot, preload

os.environ["SDL_VIDEO_WINDOW_POS"] = "0,0"
os.environ["PYGAME_HIDE_SUPPORT_PROMPT"] = "1"
import pygame

# ---------------------------------------------------------------- 타임라인(초)
T_LIFT, T_PEEL, T_HOLD, T_SNAP, T_SNAP_END, T_GLITCH_END, T_END = 0.4, 0.9, 3.3, 8.5, 9.25, 9.8, 10.1
T_BREAK = 3.2          # 깨지는 장면 최대 길이
T_TENT = 7.2          # 촉수가 나오기 시작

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


def blur(surf, k=8):
    w, h = surf.get_size()
    a = pygame.transform.smoothscale(surf, (max(1, w // k), max(1, h // k)))
    a = pygame.transform.smoothscale(a, (max(1, w // (k * 2)), max(1, h // (k * 2))))
    return pygame.transform.smoothscale(a, (w, h))


def halftone(field, step, color, rmax=None, alpha=255):
    """밝기(0~1) → 크기가 다른 점"""
    S = pygame.Surface(field.shape, pygame.SRCALPHA)
    rmax = rmax or step * 0.55
    xs = range(step // 2, field.shape[0], step)
    for y in range(step // 2, field.shape[1], step):
        row = field[step // 2::step, y]
        for x, v in zip(xs, row):
            if v > 0.06:
                pygame.draw.circle(S, (*color, alpha), (x, y), max(1, rmax * v ** 0.7))
    return S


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
        # 점무늬 배경 (오른쪽으로 갈수록)
        hx = np.arange(W)[:, None]; hy = np.arange(H)[None, :]
        hf = (0.22 + 0.18 * np.sin(hx / 37.0) * np.cos(hy / 29.0)) * np.clip((hx - W * 0.3) / (W * 0.3), 0, 1)
        self.bg.blit(halftone(hf, max(10, H // 55), (120, 10, 10), alpha=150), (0, 0))
        # 거대한 눈 (감음 → 뜸) 미리 그려 두기
        self.eye_S = int(H * 0.6)
        self.eye_pos = (int(W * 0.78 - self.eye_S / 2), int(H * 0.30 - self.eye_S / 2))
        self.eye_frames = [self._eye(self.eye_S, k / 9) for k in range(10)]
        self.streaks = self._streaks()
        # 주사선
        self.scan = pygame.Surface((W, H), pygame.SRCALPHA)
        for y in range(0, H, 3):
            pygame.draw.line(self.scan, (0, 0, 0, 70), (0, y), (W, y))
        self.frame = pygame.Surface((W, H))

    def _eye(self, S, OPEN):
        u = (np.arange(S)[:, None] / S) * 2 - 1
        v = (np.arange(S)[None, :] / S) * 2 - 1
        r = np.hypot(u, v)
        shape = np.clip(1 - u ** 2, 0, 1) ** 0.8
        lid = np.abs(v) < 0.5 * shape
        seam = 0.12 * shape
        top = seam - (seam + 0.5 * shape) * OPEN
        bot = seam + (0.5 * shape - seam) * OPEN
        ball = lid & (v > top) & (v < bot)
        iris = r < 0.42
        pupil = (np.abs(u) < 0.07 * np.sqrt(np.clip(1 - (v / 0.38) ** 2, 0, 1))) & (np.abs(v) < 0.38)
        f = np.zeros_like(r)
        skin = lid & ~ball
        f[skin] = (0.32 + 0.18 * np.sin((v - seam) * 60))[skin]
        eyeball = 0.35 + iris * (0.25 + 0.4 * np.abs(np.sin(np.arctan2(v, u) * 12)) * r / 0.42)
        f[ball] = eyeball[ball]
        f[ball & pupil] = 0
        veins = ball & ~iris & (np.abs(np.sin(np.arctan2(v, u) * 7 + r * 9)) < 0.08)
        f[veins] = 0.9
        edge = lid & ((np.abs(v - top) < 0.022) | (np.abs(v - bot) < 0.022))
        f[edge] = 1.0
        if OPEN < 0.3:   # 속눈썹
            for k in range(-7, 8):
                uu = k * 0.11
                y0 = 0.12 * max(0, 1 - uu ** 2) ** 0.8
                for j in range(12):
                    t = j / 11
                    ix = int((uu + uu * 0.25 * t + 1) / 2 * S); iy = int((y0 + 0.16 * t * (1 - OPEN * 3) + 1) / 2 * S)
                    if 0 <= ix < S and 0 <= iy < S:
                        f[max(0, ix - 3):ix + 3, max(0, iy - 3):iy + 3] = 0.95
        f = np.clip(f, 0, 1)
        step = max(7, S // 44)
        out = pygame.Surface((S + 8, S + 8), pygame.SRCALPHA)
        out.blit(halftone(f, step, (60, 200, 255), rmax=step * 0.45, alpha=60), (1, 5))
        out.blit(halftone(f, step, (255, 220, 70), rmax=step * 0.58, alpha=120), (7, 3))
        out.blit(halftone(f, step, (255, 60, 30), rmax=step * 0.58), (4, 4))
        return out

    def _streaks(self):
        """눈을 떴을 때 가로 빛줄기 (밝기 단계별)"""
        W, H = self.W, self.H
        g = pygame.Surface((W, H))
        S = self.eye_S
        cx = self.eye_pos[0] + S / 2; cy = self.eye_pos[1] + S / 2
        pygame.draw.ellipse(g, (255, 60, 20), (cx - S * 1.2, cy - 7, S * 2.4, 14))
        pygame.draw.ellipse(g, (255, 120, 60), (cx - S * 0.5, cy - 5, S, 10))
        pygame.draw.circle(g, (255, 120, 60), (int(cx), int(cy)), int(S * 0.08))
        rnd = random.Random(8)
        for _ in range(3):
            y = rnd.randint(int(H * 0.05), int(H * 0.6)); x = rnd.randint(int(W * 0.5), int(W * 0.95))
            pygame.draw.ellipse(g, (230, 30, 10), (x - S * 0.6, y - 3, S * 1.2, 6))
        sm = blur(g, 6); sm.blit(blur(g, 2), (0, 0), special_flags=pygame.BLEND_ADD)
        levels = []
        for k in range(1, 9):
            c = sm.copy(); v = int(255 * k / 8)
            c.fill((v, v, v), special_flags=pygame.BLEND_MULT)
            levels.append(c)
        return levels

    def draw_eye(self, fr, t, alpha, op):
        img = self.eye_frames[int(round(op * 9))]
        S = img.get_height()
        x0, y0 = self.eye_pos
        rnd = random.Random(int(t * 14))
        img.set_alpha(int(255 * alpha))
        y = 0
        while y < S:
            h = rnd.randint(3, max(4, S // 20))
            dx = rnd.randint(-S // 12, S // 12) if rnd.random() < 0.22 else 0
            if rnd.random() > 0.05:
                fr.blit(img, (x0 + dx, y0 + y), pygame.Rect(0, y, S, min(h, S - y)))
            y += h
        if op > 0.25:
            k = int(min(1, (op - 0.25) / 0.75 * alpha) * (0.85 + 0.15 * math.sin(t * 8)) * 8)
            if k > 0:
                fr.blit(self.streaks[min(7, k - 1)], (0, 0), special_flags=pygame.BLEND_ADD)
            cx = x0 + S / 2 + 4; cy = y0 + S / 2 + 4
            ph = S * 0.13 * op
            pygame.draw.ellipse(fr, (255, 245, 220), (cx - S * 0.022, cy - ph, S * 0.044, ph * 2))

    def render(self, t, eye_a, op, clip=None):
        fr = self.frame
        fr.set_clip(clip)
        fr.blit(self.bg, (0, 0))
        for x, surf, sp, off in self.cols:
            h = surf.get_height()
            y = -((off + sp * t) % (h - self.H)) if h > self.H else 0
            fr.blit(surf, (x, y))
        if eye_a > 0:
            self.draw_eye(fr, t, eye_a, op)
        fr.blit(self.scan, (0, 0))
        fr.set_clip(None)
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
        L = W + H
        n = (-d[1], d[0])
        Fp = (C[0] + d[0] * f, C[1] + d[1] * f)
        steps = 14
        width = max(30, f * 0.25)
        base = (232, 236, 240)
        for s_ in range(steps):
            a0 = width * s_ / steps; a1 = width * (s_ + 1) / steps
            al = 85 * (1 - s_ / steps) ** 1.6 / 255
            col = tuple(int(base[i] * (1 - al) + (60, 60, 80)[i] * al) for i in range(3))
            P0 = (Fp[0] + d[0] * a0 + n[0] * L, Fp[1] + d[1] * a0 + n[1] * L)
            P1 = (Fp[0] + d[0] * a0 - n[0] * L, Fp[1] + d[1] * a0 - n[1] * L)
            P2 = (Fp[0] + d[0] * a1 - n[0] * L, Fp[1] + d[1] * a1 - n[1] * L)
            P3 = (Fp[0] + d[0] * a1 + n[0] * L, Fp[1] + d[1] * a1 + n[1] * L)
            pygame.draw.polygon(surf, (*col, 255), [(p[0] - ox, p[1] - oy) for p in (P0, P1, P2, P3)])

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


def tent_poly(P, w0, N, wave):
    pts = [bez(P[0], P[1], P[2], P[3], i / N) for i in range(N + 1)]
    L, R = [], []
    for i, p in enumerate(pts):
        q = pts[min(i + 1, N)]; pr = pts[max(i - 1, 0)]
        tx, ty = q[0] - pr[0], q[1] - pr[1]; l = math.hypot(tx, ty) or 1
        nx, ny = -ty / l, tx / l
        k = i / N
        w = w0 * (1 - k) ** 0.9 * (1 + 0.35 * math.sin(k * 14 + wave)) + 1.5   # 울퉁불퉁
        L.append((p[0] + nx * w, p[1] + ny * w)); R.append((p[0] - nx * w, p[1] - ny * w))
    return pts, L + R[::-1]


def draw_tentacles(mask, rim, t, C, d, f, grow, W, H):
    """mask: 몸통 모양(흰색), rim: 빛나는 테두리"""
    if grow <= 0 or f < 5:
        return None
    bb = None
    n = (-d[1], d[0])
    Fp = (C[0] + d[0] * f, C[1] + d[1] * f)
    flap_tip = reflect(C, C, d, f)          # 접힌 종이 끝 (원래 모서리)
    seeds = [(-0.55, 0.00, 1.0), (-0.2, 0.25, 0.85), (0.15, -0.2, 0.9), (0.45, 0.15, 0.7)]
    rw = max(2, H // 280)
    for idx, (side, tipoff, wmul) in enumerate(seeds):
        base = (Fp[0] - d[0] * f * 0.55 + n[0] * f * side * 0.8, Fp[1] - d[1] * f * 0.55 + n[1] * f * side * 0.8)
        base = (min(W + 40, max(-40, base[0])), min(H + 40, max(-40, base[1])))
        tip = (flap_tip[0] + n[0] * f * tipoff * 0.35 - d[0] * f * 0.05 * idx,
               flap_tip[1] + n[1] * f * tipoff * 0.35 - d[1] * f * 0.05 * idx)
        ph = t * (3 + idx) + idx * 2
        sway = f * 0.35
        P1 = (base[0] + n[0] * sway * math.sin(ph) - d[0] * f * 0.2, base[1] + n[1] * sway * math.sin(ph) - d[1] * f * 0.2)
        P2 = (tip[0] + n[0] * sway * math.cos(ph * 1.3) + d[0] * f * 0.1, tip[1] + n[1] * sway * math.cos(ph * 1.3) + d[1] * f * 0.1)
        g = min(1.0, max(0.0, grow * 1.25 - idx * 0.08))
        if g <= 0:
            continue
        # 자라는 만큼만 (곡선을 g에서 자름)
        Q = [base, P1, P2, tip]
        def sub(s0):
            a = bez(*Q, 0); b1 = ((1 - s0) * Q[0][0] + s0 * Q[1][0], (1 - s0) * Q[0][1] + s0 * Q[1][1])
            m1 = ((1 - s0) * Q[1][0] + s0 * Q[2][0], (1 - s0) * Q[1][1] + s0 * Q[2][1])
            c1 = ((1 - s0) * b1[0] + s0 * m1[0], (1 - s0) * b1[1] + s0 * m1[1])
            e = bez(*Q, s0)
            m2 = ((1 - s0) * Q[2][0] + s0 * Q[3][0], (1 - s0) * Q[2][1] + s0 * Q[3][1])
            m12 = ((1 - s0) * m1[0] + s0 * m2[0], (1 - s0) * m1[1] + s0 * m2[1])
            c2 = ((1 - s0) * c1[0] + s0 * m12[0], (1 - s0) * c1[1] + s0 * m12[1])
            return [a, b1, c1, c2] if False else [a, b1, c1, e]
        Pg = sub(g)
        w0 = max(10, f * 0.085) * wmul
        pts, poly = tent_poly(Pg, w0, 40, ph)
        r_ = pygame.draw.polygon(mask, (255, 255, 255, 255), poly)
        bb = r_ if bb is None else bb.union(r_)
        pygame.draw.polygon(rim, (255, 40, 30, 255), poly, rw)
        # 끝 갈고리
        if g > 0.9:
            e, b = pts[-1], pts[-6]
            a0 = math.atan2(e[1] - b[1], e[0] - b[0])
            L = w0 * 1.6
            for a in (-0.35, 0.3):
                c = 1 if a > 0 else -1
                curl = 0.9 + 0.3 * math.sin(t * 10 + idx)
                P2c = [e, (e[0] + math.cos(a0 + a) * L * 0.6, e[1] + math.sin(a0 + a) * L * 0.6),
                       (e[0] + math.cos(a0 + a + c * curl) * L, e[1] + math.sin(a0 + a + c * curl) * L),
                       (e[0] + math.cos(a0 + a + c * curl * 2.1) * L * 0.9, e[1] + math.sin(a0 + a + c * curl * 2.1) * L * 0.9)]
                _, fp = tent_poly(P2c, max(3, w0 * 0.2), 14, 0)
                bb = bb.union(pygame.draw.polygon(mask, (255, 255, 255, 255), fp))
                pygame.draw.polygon(rim, (255, 40, 30, 255), fp, max(1, rw - 1))
    return bb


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


# ---------------------------------------------------------------- 벗겨짐 그리기 (한 곳에 모음)
class Peeler:
    def __init__(self, W, H):
        self.W, self.H = W, H
        self.C = (float(W), 0.0)
        self.diag = math.hypot(W, H)
        self.fmax = self.diag * 0.33
        self.back = Back(W, H)
        self.paper = Paper(W, H)
        self.rect_poly = [(0.0, 0.0), (float(W), 0.0), (float(W), float(H)), (0.0, float(H))]
        self.shadow_lo = pygame.Surface((W // 8, H // 8), pygame.SRCALPHA)
        self.tent_layer = pygame.Surface((W, H), pygame.SRCALPHA)
        self.tent_mask = pygame.Surface((W, H), pygame.SRCALPHA)
        self.tent_rim = pygame.Surface((W, H), pygame.SRCALPHA)
        dstep = max(5, H // 140)
        self.dot_pat = pygame.Surface((W, H), pygame.SRCALPHA)
        for yy in range(0, H, dstep):
            for xx in range((yy // dstep % 2) * dstep // 2, W, dstep):
                rr = dstep * (0.22 + 0.2 * math.sin(xx / 9.0) ** 2)
                pygame.draw.circle(self.dot_pat, (210, 25, 18, 255), (xx, yy), max(1, rr))
        import boss as _B0
        self.dot_pat = _B0.body_texture(self.dot_pat)

    def dir(self, f, t):
        prog = min(1, f / self.fmax)
        ang = math.radians(40 - 7 * prog + 1.5 * math.sin(t * 1.7) * prog)
        return (-math.cos(ang), math.sin(ang)), prog

    def tip(self, f, t):
        d, _ = self.dir(f, t)
        return reflect(self.C, self.C, d, f), d

    def flap_poly(self, f, t):
        d, _ = self.dir(f, t)
        removed = clip_half(self.rect_poly, self.C, d, f, True)
        return [reflect(p, self.C, d, f) for p in removed]

    def draw(self, screen, t, f, eye_a=0.0, op=0.0, grow=0.0):
        if f <= 1:
            return
        W, H, C = self.W, self.H, self.C
        d, prog = self.dir(f, t)
        removed = clip_half(self.rect_poly, C, d, f, True)
        kept = clip_half(self.rect_poly, C, d, f, False)
        flap = [reflect(p, C, d, f) for p in removed]
        rb = bbox(removed, W, H)
        bf = self.back.render(t, eye_a, op, rb)
        tmp = None
        if rb:
            tmp = pygame.Surface(rb.size)
            tmp.blit(bf, (0, 0), area=rb)
            if len(kept) >= 3:
                pygame.draw.polygon(tmp, (255, 0, 255), [(p[0] - rb.x, p[1] - rb.y) for p in kept])
            tmp.set_colorkey((255, 0, 255))
        off = 3 + 10 * prog
        sp = [(p[0] - off * 0.6, p[1] + off) for p in flap]
        sb = bbox(sp, W, H)
        if sb:
            sb = sb.inflate(40, 40).clip(pygame.Rect(0, 0, W, H))
            lo = pygame.Surface((max(1, sb.w // 8), max(1, sb.h // 8)), pygame.SRCALPHA)
            pygame.draw.polygon(lo, (0, 0, 0, 120), [((x - sb.x) / 8, (y - sb.y) / 8) for x, y in sp])
            lo = pygame.transform.smoothscale(lo, (max(1, sb.w // 16), max(1, sb.h // 16)))
            screen.blit(pygame.transform.smoothscale(lo, sb.size), sb.topleft)
        if tmp:
            screen.blit(tmp, rb.topleft)
        self.paper.draw(screen, C, d, f, removed, flap)
        if grow > 0:
            if getattr(self, "tlast", None):
                self.tent_mask.fill((0, 0, 0, 0), self.tlast); self.tent_rim.fill((0, 0, 0, 0), self.tlast)
            bb = draw_tentacles(self.tent_mask, self.tent_rim, t, C, d, f, grow, W, H)
            if bb:
                bb = bb.inflate(8, 8).clip(pygame.Rect(0, 0, W, H)); self.tlast = bb
                import boss as _B
                _B.composite_tentacles(screen, self.tent_mask, self.tent_rim, self.dot_pat, bb, t)


def cine_f(t, P):
    """영상 장면에서 벗겨진 정도"""
    diag, fmax = P.diag, P.fmax
    lift = diag * 0.025
    if t < T_HOLD:
        return lift + (fmax - lift) * ease((t - T_PEEL) / (T_HOLD - T_PEEL))
    if t < T_SNAP:
        return fmax * (1 + 0.025 * math.sin(t * 2.3) + 0.01 * math.sin(t * 7.1))
    if t < T_SNAP_END:
        x = (t - T_SNAP) / (T_SNAP_END - T_SNAP)
        return max(0.0, fmax * (1 - (0.12 * math.sin(x * 20) * (1 - x) * x + x ** 2.6)))
    return 0.0


def eye_open(t):
    if t < 4.3:
        return 0.0
    if t < 4.6:
        return 0.33 * ease((t - 4.3) / 0.3)
    if t < 4.95:
        return 0.33 + 0.03 * math.sin(t * 40)
    return 0.33 + 0.67 * ease((t - 4.95) / 0.15)


def crinkle(sec, seed=3, vol=0.3):
    rng = np.random.default_rng(seed)
    n = int(SR * sec)
    nz = rng.standard_normal(n)
    hp = nz - np.concatenate([[0], nz[:-1]])
    pul = np.zeros(n)
    for _ in range(int(40 * sec)):
        i = rng.integers(0, n); L = int(rng.uniform(0.004, 0.03) * SR)
        pul[i:i + L] += rng.uniform(0.3, 1) * np.exp(-np.arange(min(L, n - i)) / (L / 4))
    s = np.clip(hp * pul * vol, -1, 1)
    return (np.stack([s, s], 1) * 30000).astype(np.int16)


# ---------------------------------------------------------------- 던질 수 있는 아이콘·창
class Toy:
    def __init__(self, img, rect, kind):
        self.img = img if img.get_flags() & pygame.SRCALPHA else img.convert_alpha()
        self.w, self.h = rect[2], rect[3]
        self.hx = rect[0] + self.w / 2; self.hy = rect[1] + self.h / 2       # 원래 자리(가운데)
        self.x, self.y = self.hx, self.hy
        self.vx = self.vy = 0.0
        self.a = 0.0; self.va = 0.0
        self.kind = kind
        self.held = False
        self.ret = None            # 리셋 중: (시작 x, y, a, 시작 시각)
        self._rot = None; self._rot_a = None

    def image(self):
        if abs(self.a) < 0.2:
            return self.img
        if self._rot_a is None or abs(self._rot_a - self.a) > 0.4:
            self._rot = pygame.transform.rotate(self.img, self.a); self._rot_a = self.a
        return self._rot

    def topleft(self):
        im = self.image()
        return self.x - im.get_width() / 2, self.y - im.get_height() / 2

    def hit(self, p):
        im = self.image()
        x0, y0 = self.topleft()
        ix, iy = int(p[0] - x0), int(p[1] - y0)
        if 0 <= ix < im.get_width() and 0 <= iy < im.get_height():
            return im.get_at((ix, iy))[3] > 20
        return False

    def moved(self):
        return abs(self.x - self.hx) > 1 or abs(self.y - self.hy) > 1 or abs(self.a) > 0.5


def compose(out, wall, toys, bar):
    out.blit(wall, (0, 0))
    for t in toys:
        out.blit(t.image(), t.topleft())
    for img, r in bar:
        out.blit(img, r[:2])


# ---------------------------------------------------------------- 버튼 (시안 C)
KR_FONT = "malgungothic,notosanscjkkr,notosanscjk,nanumgothic,dejavusans"


class Buttons:
    def __init__(self, H, floor):
        k = max(1.0, H / 900)
        self.k = k
        self.font = pygame.font.SysFont(KR_FONT, int(14 * k), bold=True)
        self.reset = pygame.Rect(int(16 * k), int(floor - 116 * k), int(132 * k), int(46 * k))
        self.off = pygame.Rect(self.reset.x, self.reset.bottom + int(10 * k), int(46 * k), int(46 * k))
        self.home = (self.reset.copy(), self.off.copy())
        self.show = 0.0          # 0 숨김 → 1 다 나옴
        self.last_in = -9.0

    def update(self, mouse, now, dt):
        """왼쪽 아래 모서리에 마우스를 가져가면 미끄러져 나옴"""
        k = self.k
        r0, o0 = self.home
        corner = pygame.Rect(0, r0.y - int(40 * k), int(28 * k), o0.bottom - r0.y + int(80 * k))
        area = pygame.Rect(0, r0.y - int(40 * k), r0.right + int(40 * k), o0.bottom - r0.y + int(80 * k))
        if corner.collidepoint(mouse) or (self.show > 0.5 and area.collidepoint(mouse)):
            self.last_in = now
        target = 1.0 if now - self.last_in < 0.6 else 0.0
        self.show += (target - self.show) * min(1.0, dt * 12)
        dx = int((1 - self.show) * -(r0.right + 30 * k))
        self.reset = r0.move(dx, 0); self.off = o0.move(dx, 0)

    def ready(self):
        return self.show > 0.8

    def _shadow(self, s, r, rad):
        n = 8
        sh = pygame.Surface((r.w + n * 2, r.h + n * 2), pygame.SRCALPHA)
        for i in range(n):
            pygame.draw.rect(sh, (0, 0, 0, 12), sh.get_rect().inflate(-i * 2, -i * 2), border_radius=rad + n - i)
        s.blit(sh, (r.x - n, r.y - n + 4))

    def draw(self, s, mouse):
        k = self.k
        b1, b2 = self.reset, self.off
        self._shadow(s, b1, b1.h // 2); self._shadow(s, b2, b2.h // 2)
        h1 = b1.collidepoint(mouse); h2 = b2.collidepoint(mouse)
        pygame.draw.rect(s, (52, 52, 58) if h1 else (32, 32, 36), b1, border_radius=b1.h // 2)
        pygame.draw.rect(s, (80, 80, 90), b1, 1, border_radius=b1.h // 2)
        cx, cy = b1.x + int(24 * k), b1.centery
        R = int(8 * k)
        col = (120, 200, 255)
        pygame.draw.arc(s, col, (cx - R, cy - R, R * 2, R * 2), math.radians(40), math.radians(330), max(2, int(2 * k)))
        a = math.radians(40); tx, ty = cx + math.cos(a) * R, cy - math.sin(a) * R
        pygame.draw.polygon(s, col, [(tx + 4 * k, ty - 1 * k), (tx - 3 * k, ty - 4 * k), (tx - 1 * k, ty + 4 * k)])
        txt = self.font.render("파일 리셋", True, (240, 240, 240))
        s.blit(txt, (b1.x + int(42 * k), b1.centery - txt.get_height() // 2))
        pygame.draw.circle(s, (230, 60, 60) if h2 else (205, 45, 45), b2.center, b2.w // 2)
        cx, cy = b2.center
        pygame.draw.arc(s, (255, 255, 255), (cx - R, cy - R, R * 2, R * 2), math.radians(-230), math.radians(50), max(2, int(2 * k)))
        pygame.draw.line(s, (255, 255, 255), (cx, cy - R - 2), (cx, cy - 1), max(2, int(2 * k)))


# ---------------------------------------------------------------- 녹화용 마우스 대본
class Script:
    def __init__(self, keys):
        self.k = keys

    def at(self, t):
        k = self.k
        if t <= k[0][0]:
            return (k[0][1], k[0][2]), bool(k[0][3])
        for a, b in zip(k, k[1:]):
            if a[0] <= t < b[0]:
                m = (t - a[0]) / (b[0] - a[0])
                if len(b) < 5:
                    m = m * m * (3 - 2 * m)
                return (a[1] + (b[1] - a[1]) * m, a[2] + (b[2] - a[2]) * m), bool(a[3])
        return (k[-1][1], k[-1][2]), bool(k[-1][3])


# ---------------------------------------------------------------- 녹화 소리 합치기
def mix_audio(audio_ev, frame_i):
    n_end = int(SR * (frame_i / 30.0 + 1))
    mix = np.zeros((n_end, 2), np.float32)
    for ev in audio_ev:
        te, snd, vol, stop, fade = ev
        i = int(te * SR)
        j = min(n_end, i + len(snd))
        if stop is not None:
            j = min(j, int((stop + 0.6) * SR))
        if j <= i:
            continue
        seg = snd[:j - i].astype(np.float32) * vol
        if seg.ndim == 1:
            seg = np.stack([seg, seg], 1)
        g = np.ones(len(seg), np.float32)
        if fade:
            fn = min(len(g), int(fade * SR)); g[:fn] = np.linspace(0, 1, fn)
        if stop is not None:
            si = max(0, int(stop * SR) - i)
            if si < len(g):
                fo = np.linspace(1, 0, len(g) - si); g[si:] *= fo
        mix[i:j] += seg * g[:, None]
    with wave.open(RECORD + ".wav", "wb") as wf:
        wf.setnchannels(2); wf.setsampwidth(2); wf.setframerate(SR)
        wf.writeframes(np.clip(mix, -32767, 32767).astype(np.int16).tobytes())


# ---------------------------------------------------------------- 메인
def main():
    try:
        import boss as _Bc; _Bc.grab_cursor_early()        # 창 띄우기 전에 진짜 포인터 따 두기
    except Exception:
        pass
    with (mss.MSS() if hasattr(mss, 'MSS') else mss.mss()) as sct:
        mon = sct.monitors[1]
        shot = sct.grab(mon)
    W, H = shot.size
    if IS_MAC:                                            # 레티나: 캡처는 2배 픽셀, 창은 포인트 단위
        W, H = int(mon["width"]), int(mon["height"])
        try:
            import macplat; macplat.remember_frames()
        except Exception:
            pass
        os.environ["SDL_VIDEO_WINDOW_POS"] = "0,0"
    pygame.mixer.pre_init(SR, -16, 2, 512)
    pygame.init()
    screen = pygame.display.set_mode((W, H), pygame.NOFRAME)
    if IS_MAC and not RECORD:
        try:
            import macplat; macplat.cover_screen(W, H)
        except Exception:
            pass
    if not RECORD:
        try: pygame.event.set_grab(True)                  # 마우스가 화면 밖(다른 모니터)으로 못 나가게
        except Exception: pass
    pygame.display.set_caption("Peel")
    desk = pygame.image.frombytes(shot.rgb, shot.size, "RGB").convert()
    if desk.get_size() != (W, H):
        desk = pygame.transform.smoothscale(desk, (W, H))
    screen.blit(desk, (0, 0)); pygame.display.flip()
    try:
        OWN["hwnd"] = pygame.display.get_wm_info().get("window")
    except Exception:
        pass
    if IS_WIN:
        try:
            hwnd = pygame.display.get_wm_info()["window"]
            ctypes.windll.user32.SetWindowPos(hwnd, -1, mon["left"], mon["top"], W, H, 0x0040)
            ctypes.windll.user32.SetForegroundWindow(hwnd)
        except Exception:
            pass

    # 배경화면 파일·아이콘·창을 따로 읽어서 장면 다시 만들기
    scene = build_scene(desk, mon, W, H)
    try:
        from shatter import log as _slog
        _slog("scene icons", len(scene["icons"]), "wins", len(scene["wins"]), "bar", len(scene["bar"]), "size", W, H)
    except Exception:
        pass
    toys = [Toy(img, r, "icon") for img, r in scene["icons"]] + [Toy(img, r, "win") for img, r in scene["wins"]]
    bar = scene["bar"]
    boss_pre = preload(W, H, lambda w_, h_: Peeler(w_, h_))      # 보스전 준비물을 뒤에서 미리
    floor = min([r[1] for _, r in bar] + [H])
    btn = Buttons(H, floor)
    P = Peeler(W, H)
    track = build_track()
    import boss as _Bw
    fold_snd = _Bw.load_wav("fold.wav", 0.85)            # 모서리에 맞고 살짝 접힘: 톡 + 사락
    if fold_snd is None: fold_snd = crinkle(0.5, 4, 0.35)
    pull_snd = crinkle(1.2, 5, 0.25)

    rec = None
    script = None
    if RECORD:
        rec = subprocess.Popen(["ffmpeg", "-y", "-v", "error", "-f", "rawvideo", "-pix_fmt", "rgb24",
                                "-s", f"{W}x{H}", "-r", "30", "-i", "-", "-c:v", "libx264", "-preset", "veryfast",
                                "-pix_fmt", "yuv420p", RECORD + ".video.mp4"], stdin=subprocess.PIPE)
        # 대본: 창 던지기 → 리셋 → 아이콘을 오른쪽 위로 던지기 → 접힌 모서리 당기기
        icon = toys[1] if len(toys) > 1 else toys[0]
        win = next((t for t in toys if t.kind == "win"), toys[-1])
        wt_ = (win.hx, win.hy - win.h / 2 + 15)
        tip0, d0 = P.tip(P.diag * 0.07, 0)
        far = (P.C[0] + d0[0] * P.diag * 0.42, P.C[1] + d0[1] * P.diag * 0.42)
        rc = btn.reset.center
        script = Script([
            (0.0, W * 0.5, H * 0.7, 0), (0.6, wt_[0], wt_[1], 0), (0.7, wt_[0], wt_[1], 1),
            (1.2, wt_[0] - W * 0.11, wt_[1] + H * 0.28, 1), (1.3, wt_[0] - W * 0.2, wt_[1] + H * 0.4, 1),
            (1.32, wt_[0] - W * 0.2, wt_[1] + H * 0.4, 0),
            (1.9, 8, rc[1], 0), (2.3, rc[0], rc[1], 0), (2.4, rc[0], rc[1], 1), (2.5, rc[0], rc[1], 0),
            (2.9, icon.hx, icon.hy, 0), (3.0, icon.hx, icon.hy, 1),
            (3.25, W * 0.25, icon.hy, 1), (3.35, W * 0.44, H * 0.06, 1), (3.36, W * 0.44, H * 0.06, 0),
            (4.6, tip0[0], tip0[1], 0), (4.8, tip0[0], tip0[1], 1), (6.0, far[0], far[1], 1), (6.1, far[0], far[1], 0),
        ])

    audio_ev = []       # [녹화 시각, 소리, 크기, 멈춘 시각, 페이드인]

    def play(snd, now):
        if RECORD:
            ev = [now, snd, 1.0, None, 0]
            audio_ev.append(ev)
            return ev
        try:
            return pygame.sndarray.make_sound(snd).play()
        except Exception:
            return None

    music = Music(audio_ev if RECORD else None)
    game = None
    track_ch = None
    bot = Bot(W, H, lose=os.environ.get("PEEL_BOT") == "lose") if RECORD else None

    def toys_step(now, dt, mouse, down, pressed, released, allow_fold):
        nonlocal held, hist, fold_target, fold_t, flap_drag
        # --- 잡기
        if pressed:
            tip, _ = P.tip(fold, now)
            if allow_fold and fold > 5 and (math.hypot(mouse[0] - tip[0], mouse[1] - tip[1]) < P.diag * 0.06):
                flap_drag = True
                play(pull_snd, now)
            else:
                for t in reversed(toys):
                    if t.hit(mouse):
                        held = t; t.held = True; t.ret = None
                        t.gx, t.gy = mouse[0] - t.x, mouse[1] - t.y
                        toys.remove(t); toys.append(t)      # 맨 위로
                        hist = [(now, mouse)]
                        break
        if held:
            held.x, held.y = mouse[0] - held.gx, mouse[1] - held.gy
            hist.append((now, mouse)); hist = [h for h in hist if now - h[0] < 0.1]
            if released or not down:
                if len(hist) >= 2 and hist[-1][0] > hist[0][0]:
                    span = hist[-1][0] - hist[0][0]
                    held.vx = (hist[-1][1][0] - hist[0][1][0]) / span
                    held.vy = (hist[-1][1][1] - hist[0][1][1]) / span
                held.va = -held.vx * 0.05 + random.uniform(-40, 40)
                held.held = False; held = None
        # --- 움직임
        for t in toys:
            if t.held:
                continue
            if t.ret:
                sx, sy, sa, t0 = t.ret
                m = ease((now - t0) / 0.5)
                t.x = sx + (t.hx - sx) * m; t.y = sy + (t.hy - sy) * m; t.a = sa * (1 - m)
                if m >= 1:
                    t.ret = None
                continue
            if abs(t.vx) + abs(t.vy) + abs(t.va) < 1:
                continue
            t.x += t.vx * dt; t.y += t.vy * dt; t.a += t.va * dt
            fr = math.exp(-dt * 2.0)
            t.vx *= fr; t.vy *= fr; t.va *= math.exp(-dt * 3.0)
            im = t.image(); hw, hh = im.get_width() / 2, im.get_height() / 2
            hit_top = hit_right = False
            if t.x - hw < 0: t.x = hw; t.vx = abs(t.vx) * 0.6
            if t.x + hw > W: t.x = W - hw; t.vx = -abs(t.vx) * 0.6; hit_right = True
            if t.y - hh < 0: t.y = hh; t.vy = abs(t.vy) * 0.6; hit_top = True
            if t.y + hh > floor: t.y = floor - hh; t.vy = -abs(t.vy) * 0.6
            speed = math.hypot(t.vx, t.vy) / 0.6
            if allow_fold and fold_target == 0 and speed > 250 and ((hit_top and t.x > W - corner_r - hw) or (hit_right and t.y < corner_r + hh)):
                fold_target = P.diag * 0.07; fold_t = now
                play(fold_snd, now)

    clock = pygame.time.Clock()
    start = pygame.time.get_ticks()
    frame_i = 0
    rnd = random.Random(1)
    base = pygame.Surface((W, H))
    comp = pygame.Surface((W, H))
    phase = "play"
    held = None; hist = []
    fold = 0.0; fold_target = 0.0; fold_t = -9.0
    flap_drag = False
    prev_down = False
    corner_r = min(W, H) * 0.2
    cine_t0 = cine_start = 0.0
    shat = None
    played = 0
    quit_now = False
    boss_lost = False; won = False; bot_prev = False
    import boss as _B
    q_ema = 10.0; q_level = 2; q_last = 0.0
    cine_bot = None

    while True:
        now = frame_i / 30.0 if RECORD else (pygame.time.get_ticks() - start) / 1000.0
        dt = 1 / 30.0 if RECORD else min(0.05, clock.get_time() / 1000.0 or 1 / 60)
        if os.environ.get("PEEL_AUTOQUIT") and now > float(os.environ["PEEL_AUTOQUIT"]):     # 시험용: ESC 누른 것처럼
            pygame.event.post(pygame.event.Event(pygame.KEYDOWN, key=pygame.K_ESCAPE))
        for e in pygame.event.get():
            if e.type == pygame.QUIT or (e.type == pygame.KEYDOWN and e.key == pygame.K_ESCAPE):
                quit_now = True
        if script and phase == "cine" and RECORD and os.environ.get("PEEL_BOT") != "skip":
            if cine_bot is None:
                tw = cine_t0 + (5.3 - cine_start)
                cands = [tt for tt in toys if tt.kind == "icon" and tt.x < W * 0.4 and not any(w.kind == "win" and abs(w.x - tt.x) < w.w / 2 and abs(w.y - tt.y) < w.h / 2 for w in toys)]
                ic = cands[0] if cands else toys[0]
                # 아이콘 그림이 있는 점 찾기
                im = ic.image(); x0, y0 = ic.topleft(); gp = (ic.x, ic.y)
                for yy in range(im.get_height()):
                    row = [xx for xx in range(im.get_width()) if im.get_at((xx, yy))[3] > 60]
                    if row:
                        gp = (x0 + row[len(row) // 2], y0 + yy + 8); break
                ex, ey = P.back.eye_pos[0] + P.back.eye_S / 2, P.back.eye_pos[1] + P.back.eye_S / 2
                aimk = 0.3
                ang_off = math.radians(float(os.environ.get("PEEL_AIM_OFF", "0")))
                vx_, vy_ = (ex - ic.x) * aimk, (ey - ic.y) * aimk
                vx_, vy_ = vx_ * math.cos(ang_off) - vy_ * math.sin(ang_off), vx_ * math.sin(ang_off) + vy_ * math.cos(ang_off)
                sc_ = float(os.environ.get("PEEL_AIM_SPEED", "1"))
                r_ = (gp[0] + vx_ * sc_, gp[1] + vy_ * sc_)
                cine_bot = Script([(now, *script.at(now)[0], 0), (tw, gp[0], gp[1], 0), (tw + 0.1, gp[0], gp[1], 1), (tw + 0.2, gp[0], gp[1], 1),
                                   (tw + 0.32, r_[0], r_[1], 1, "lin"), (tw + 0.33, r_[0], r_[1], 0)])
            mouse, down = cine_bot.at(now)
        elif script:
            mouse, down = script.at(now)
        else:
            mouse, down = pygame.mouse.get_pos(), pygame.mouse.get_pressed()[0]
        pressed = down and not prev_down
        released = prev_down and not down
        prev_down = down
        if quit_now:
            break

        if phase == "play":
            # --- 버튼
            btn.update(mouse, now, dt)
            if pressed and btn.ready() and btn.off.collidepoint(mouse):
                quit_now = True
                break
            if pressed and btn.ready() and btn.reset.collidepoint(mouse):
                for t in toys:
                    t.ret = (t.x, t.y, t.a, now); t.vx = t.vy = t.va = 0
                fold_target = 0.0
                pressed = False
            toys_step(now, dt, mouse, down, pressed, released, True)
            # --- 모서리
            if flap_drag:
                _, d = P.tip(fold, now)
                proj = ((mouse[0] - P.C[0]) * d[0] + (mouse[1] - P.C[1]) * d[1]) / (1 + CURL)
                fold = max(P.diag * 0.03, proj)
                if not down:
                    flap_drag = False
                if fold > P.diag * 0.2:           # 충분히 당기면 영상 장면 시작
                    lo, hi = 0.0, 1.0
                    lift = P.diag * 0.025
                    for _ in range(30):
                        mid = (lo + hi) / 2
                        if lift + (P.fmax - lift) * ease(mid) < fold: lo = mid
                        else: hi = mid
                    cine_start = T_PEEL + lo * (T_HOLD - T_PEEL)
                    cine_t0 = now
                    phase = "cine"
                    held = None; flap_drag = False
                    compose(base, scene["wall"], toys, bar)
                    track_ch = play(track[int(cine_start * SR):], now)
            else:
                wob = 1 + 0.25 * math.sin((now - fold_t) * 18) * math.exp(-(now - fold_t) * 4) if fold_target else 1
                fold += (fold_target * wob - fold) * min(1.0, dt * 12)
                if fold_target == 0 and fold < 0.5:
                    fold = 0.0
            if phase == "play":
                compose(screen, scene["wall"], toys, bar)
                P.draw(screen, now, fold)
                if btn.show > 0.01:
                    btn.draw(screen, mouse)

        if phase == "cine":
            t = cine_start + (now - cine_t0)
            if t < T_SNAP_END:
                if not boss_lost:
                    toys_step(now, dt, mouse, down, pressed, released, False)
                active = [tt for tt in toys if tt.held or abs(tt.vx) + abs(tt.vy) > 5]
                compose(screen, scene["wall"], [tt for tt in toys if tt not in active], bar)
                f = cine_f(t, P)
                eye_a = ease((t - 1.6) / 1.2) if t > 1.6 else 0
                grow = ease((t - T_TENT) / (T_SNAP - T_TENT - 0.15)) if t > T_TENT else 0
                P.draw(screen, t, f, eye_a, eye_open(t), grow)
                for tt in active:
                    screen.blit(tt.image(), tt.topleft())
                # 눈을 뜬 동안 눈에 맞히면 → 보스전
                ex, ey = P.back.eye_pos[0] + P.back.eye_S / 2, P.back.eye_pos[1] + P.back.eye_S / 2
                if 4.3 < t < T_SNAP and not boss_lost:
                    dpos, _ = P.dir(f, t)
                    R = P.back.eye_S * 0.45
                    for tt in toys:
                        sp = math.hypot(tt.vx, tt.vy)
                        if tt.held or sp < 80:
                            continue
                        rt = max(tt.w, tt.h) * 0.4
                        dx, dy = ex - tt.x, ey - tt.y; dist = math.hypot(dx, dy) or 1
                        # 눈 쪽으로 던졌으면 살짝 끌어당김 (조준 보정)
                        if (tt.vx * dx + tt.vy * dy) / (sp * dist) > 0.8 and dist < P.diag * 0.6:
                            k_ = min(1.0, dt * 6)
                            sp2 = max(sp, 750)                     # 눈까지 닿도록 속도 유지
                            tt.vx += (dx / dist * sp2 - tt.vx) * k_; tt.vy += (dy / dist * sp2 - tt.vy) * k_
                        # 이번 프레임에 지나간 길 전체로 확인 (빨라도 안 빠짐)
                        px_, py_ = tt.x - tt.vx * dt, tt.y - tt.vy * dt
                        ax, ay = tt.x - px_, tt.y - py_; L2 = ax * ax + ay * ay or 1
                        kk = max(0.0, min(1.0, ((ex - px_) * ax + (ey - py_) * ay) / L2))
                        near = math.hypot(px_ + ax * kk - ex, py_ + ay * kk - ey)
                        inside = (tt.x - P.C[0]) * dpos[0] + (tt.y - P.C[1]) * dpos[1] < f * 1.2
                        if inside and near < R + rt:
                            tt.vx = -tt.vx * 0.3; tt.vy = abs(tt.vy) * 0.3 + 200
                            if RECORD:
                                if track_ch: track_ch[3] = now
                            elif track_ch:
                                track_ch.stop()
                            dfull = pygame.Surface((W, H)).convert()
                            compose(dfull, scene["wall"], toys, bar)
                            game = BossGame(W, H, P, dfull, lambda w_, h_: Peeler(w_, h_), lambda snd: play(snd, frame_i / 30.0 if RECORD else (pygame.time.get_ticks() - start) / 1000.0),
                                            music, now, t, f, easy=bool(RECORD), pre=boss_pre)
                            phase = "boss"
                            break
            else:
                if shat is None:
                    sc = {"wall": scene["wall"], "bar": bar,
                          "icons": [(tt.image(), (*[int(v) for v in tt.topleft()], tt.image().get_width(), tt.image().get_height())) for tt in toys if tt.kind == "icon"],
                          "wins": [(tt.image(), (*[int(v) for v in tt.topleft()], tt.image().get_width(), tt.image().get_height())) for tt in toys if tt.kind == "win"]}
                    shat = Shatter(sc, W, H, SR)
                off = shat.update_draw(comp, t, T_SNAP_END, dt)
                if off != (0, 0):
                    screen.fill((0, 0, 0))
                screen.blit(comp, off)
                while played < len(shat.events):
                    te, snd = shat.events[played]
                    play(snd, cine_t0 + (te - cine_start))
                    played += 1
                if t >= T_SNAP_END + T_BREAK or (t > T_SNAP_END + 1.2 and shat.finished()):
                    break
            if T_SNAP_END <= t < T_GLITCH_END or (T_HOLD < t < T_SNAP and rnd.random() < 0.04):
                for _ in range(rnd.randint(4, 10)):
                    y = rnd.randint(0, H - 10); hh = rnd.randint(4, max(5, H // 14))
                    dx = rnd.randint(-W // 18, W // 18)
                    strip = screen.subsurface(pygame.Rect(0, y, W, min(hh, H - y))).copy()
                    screen.blit(strip, (dx, y))
                red = pygame.Surface((W, H)); red.fill((rnd.randint(30, 80), 0, 0))
                screen.blit(red, (0, 0), special_flags=pygame.BLEND_ADD)

        if phase == "boss":
            if bot:
                mouse, down = bot.step(game, dt)
                pressed = down and not bot_prev; released = bot_prev and not down; bot_prev = down
            if not RECORD:
                pygame.mouse.set_visible(game.state == "intro")
            res = game.step(screen, now, dt, mouse, down, pressed, released, live=not RECORD)
            if RECORD and frame_i % 150 == 0:
                print("boss", round(now, 1), game.state, "hp", game.hp, "boss", round(game.boss, 2), flush=True)
            if RECORD and now > float(os.environ.get("PEEL_MAXT", "240")):
                res = "lose"
            if res == "lose":
                pygame.mouse.set_visible(False)          # 패배: 경고창 전까지 마우스 안 보임
                music.stop(now, 0.3)
                phase = "cine"; boss_lost = True
                cine_start = T_SNAP_END - 0.01; cine_t0 = now
                for tt in toys:
                    tt.vx = tt.vy = tt.va = 0; tt.held = False
                held = None
            elif res == "win":
                pygame.mouse.set_visible(True)
                won = True
                break

        if script and phase in ("play", "cine") and (phase == "play" or cine_bot is not None):
            draw_cursor(screen, int(mouse[0]), int(mouse[1]))
        if bot and phase == "boss" and game.state in ("intro", "lose", "win"):
            pass
        pygame.display.flip()
        if rec:
            rec.stdin.write(pygame.image.tobytes(screen, "RGB"))
        else:
            clock.tick(60)
            # 자동 화질: 느리면 꾸밈 효과를 줄이고, 여유 있으면 다시 올림
            ft_ms = clock.get_rawtime()
            q_ema = q_ema * 0.9 + ft_ms * 0.1
            if q_ema > 19 and now - q_last > 1.0:
                q_level = max(0, q_level - 1); _B.set_quality(q_level); q_last = now
            elif q_ema < 11 and now - q_last > 3.0 and q_level < 2:
                q_level += 1; _B.set_quality(q_level); q_last = now
        frame_i += 1

    final_bg = screen.copy()
    if won and rec:
        # 녹화: 끝 정리 (소리 합치기)
        quit_now = True
    if quit_now:
        if rec and won:
            rec.stdin.close(); rec.wait()
            mix_audio(audio_ev, frame_i)
            pygame.quit()
            return
        if rec:
            rec.stdin.close(); rec.wait()
        pygame.quit()
        return

    # ------------------------------------------------ 오류창
    pygame.mouse.set_visible(True)                   # 경고창 OK를 누를 수 있게
    try: pygame.event.set_grab(False)                     # 창 띄우기 전에 마우스 풀어 주기
    except Exception: pass
    if IS_MAC:
        try:
            import macplat; macplat.uncover()
        except Exception:
            pass
    if IS_WIN and not RECORD:
        try:
            owner = pygame.display.get_wm_info()["window"]
        except Exception:
            owner = 0
        try:
            ctypes.windll.user32.MessageBoxW(owner, "DO NOT LOOK BEHIND THE WALLPAPER.\n\n— With love, Verity",
                                             "Windows Explorer", 0x10 | 0x1000 | 0x40000)
        except Exception:
            pass
        pygame.quit()
        return

    play(error_ding(), frame_i / 30.0)
    t0 = frame_i
    cur_from = (W * 0.62, H * 0.75)
    while True:
        k = (frame_i - t0) / 30.0
        done = False
        for e in pygame.event.get():
            if e.type == pygame.QUIT or (e.type == pygame.KEYDOWN and e.key in (pygame.K_ESCAPE, pygame.K_RETURN)):
                done = True
        screen.blit(final_bg, (0, 0))
        okr = draw_dialog(screen, W, H)
        if RECORD:
            m = ease((k - 0.8) / 1.2)
            cx = cur_from[0] + (okr.centerx - cur_from[0]) * m
            cy = cur_from[1] + (okr.centery - cur_from[1]) * m
            if okr.collidepoint(cx, cy):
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
        screen.blit(desk, (0, 0)); pygame.display.flip()
        for _ in range(20):
            rec.stdin.write(pygame.image.tobytes(screen, "RGB"))
        frame_i += 20
        rec.stdin.close(); rec.wait()
        mix_audio(audio_ev, frame_i)
    pygame.quit()


def _hard_exit():
    """소리·창을 모두 닫고 프로세스를 확실히 끝냄 (뒤에 남아서 파일이 '사용 중'이 되지 않게)"""
    try:
        pygame.event.set_grab(False)
        if IS_WIN:
            import ctypes; ctypes.windll.user32.ClipCursor(None)   # 마우스 가두기 확실히 풀기
    except Exception:
        pass
    try:
        pygame.mixer.music.stop()
    except Exception:
        pass
    try:
        pygame.mixer.quit()
    except Exception:
        pass
    try:
        pygame.quit()
    except Exception:
        pass
    try:
        sys.stdout.flush(); sys.stderr.flush()
    except Exception:
        pass
    os._exit(0)


if __name__ == "__main__":
    try:
        main()
    except BaseException:
        pass
    finally:
        _hard_exit()
