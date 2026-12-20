# 보스전 연출 모음: 눈 보스, 촉수, 날아오는 파일, 마우스 체력, 종이 뜯기, 승리/패배
import math, random, os, sys
import numpy as np
import pygame

SR = 22050
Q = {"q": 2}         # 자동 화질: 2 보통, 1 줄임, 0 최소


def set_quality(q):
    Q["q"] = max(0, min(2, q))


# ---------------------------------------------------------------- 공통 도우미
def blur(surf, k=8):
    w, h = surf.get_size()
    a = pygame.transform.smoothscale(surf, (max(1, w // k), max(1, h // k)))
    a = pygame.transform.smoothscale(a, (max(1, w // (k * 2)), max(1, h // (k * 2))))
    return pygame.transform.smoothscale(a, (w, h))


def halftone(field, step, color, rmax=None, alpha=255):
    S = pygame.Surface(field.shape, pygame.SRCALPHA)
    rmax = rmax or step * 0.55
    xs = range(step // 2, field.shape[0], step)
    for y in range(step // 2, field.shape[1], step):
        row = field[step // 2::step, y]
        for x, v in zip(xs, row):
            if v > 0.06:
                pygame.draw.circle(S, (*color, alpha), (x, y), max(1, rmax * v ** 0.7))
    return S


def bez(P, s):
    a = (1 - s) ** 3; b = 3 * (1 - s) ** 2 * s; c = 3 * (1 - s) * s * s; d = s ** 3
    return (a * P[0][0] + b * P[1][0] + c * P[2][0] + d * P[3][0], a * P[0][1] + b * P[1][1] + c * P[2][1] + d * P[3][1])


def bez_cut(P, g):
    """곡선을 0~g 까지만 (자라는 촉수)"""
    (x0, y0), (x1, y1), (x2, y2), (x3, y3) = P
    def L(a, b, t): return (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)
    p01 = L(P[0], P[1], g); p12 = L(P[1], P[2], g); p23 = L(P[2], P[3], g)
    p012 = L(p01, p12, g); p123 = L(p12, p23, g); p = L(p012, p123, g)
    return [P[0], p01, p012, p]


def tent_poly(P, w0, N=36, wave=0.0):
    pts = [bez(P, i / N) for i in range(N + 1)]
    Lp, Rp = [], []
    for i, p in enumerate(pts):
        q = pts[min(i + 1, N)]; pr = pts[max(i - 1, 0)]
        tx, ty = q[0] - pr[0], q[1] - pr[1]; l = math.hypot(tx, ty) or 1
        nx, ny = -ty / l, tx / l
        k = i / N
        w = w0 * (1 - k) ** 0.9 * (1 + 0.35 * math.sin(k * 14 + wave)) + 1.5
        Lp.append((p[0] + nx * w, p[1] + ny * w)); Rp.append((p[0] - nx * w, p[1] - ny * w))
    return pts, Lp + Rp[::-1]


def glitch_slices(dst, img, pos, t, amt=1.0, seed=0):
    rnd = random.Random(int(t * 14) + seed)
    S_w, S_h = img.get_size()
    y = 0
    while y < S_h:
        h = rnd.randint(3, max(4, S_h // 20))
        dx = rnd.randint(-int(S_w * 0.08 * amt), int(S_w * 0.08 * amt)) if rnd.random() < 0.22 * amt else 0
        if rnd.random() > 0.05 * amt:
            dst.blit(img, (pos[0] + dx, pos[1] + y), pygame.Rect(0, y, S_w, min(h, S_h - y)))
        y += h


def body_texture(dots):
    """촉수 몸통 무늬(어두운 빨강 + 점)를 미리 한 장으로 구움"""
    tex = pygame.Surface(dots.get_size(), pygame.SRCALPHA)
    tex.fill((70, 0, 0, 255))
    tex.blit(dots, (0, 0))
    return tex.convert_alpha()


def composite_tentacles(dst, mask, rim, tex, bb, t):
    """촉수 마스크·테두리에서 그려진 영역(bb)만 합성 (전체 화면 대신)"""
    bb = bb.clip(mask.get_rect())
    if bb.w < 2 or bb.h < 2:
        return
    m = mask.subsurface(bb); r = rim.subsurface(bb)
    if Q["q"] >= 2:
        lo = pygame.transform.smoothscale(r, (max(1, bb.w // 8), max(1, bb.h // 8)))
        dst.blit(pygame.transform.smoothscale(lo, bb.size), bb.topleft, special_flags=pygame.BLEND_ADD)
    L = tex.subsurface(bb).copy()                       # 구워 둔 무늬에서 촉수 모양만 남김
    L.blit(m, (0, 0), special_flags=pygame.BLEND_RGBA_MULT)
    L.blit(r, (0, 0))
    if Q["q"] == 0:
        dst.blit(L, bb.topleft)
        return
    rnd = random.Random(int(t * 16) + 7)
    y = 0
    step = max(8, bb.h // 12)
    while y < bb.h:
        h = rnd.randint(step // 2, step)
        dx = rnd.randint(-dst.get_width() // 60, dst.get_width() // 60) if rnd.random() < 0.3 else 0
        area = pygame.Rect(0, y, bb.w, min(h, bb.h - y))
        if Q["q"] >= 2 and rnd.random() < 0.15:
            dst.blit(L, (bb.x + dx + rnd.randint(4, 10), bb.y + y), area, special_flags=pygame.BLEND_ADD)
        if rnd.random() > 0.04:
            dst.blit(L, (bb.x + dx, bb.y + y), area)
        y += h


# ---------------------------------------------------------------- 효과음 (직접 합성)
def load_wav(name, vol=1.0):
    """assets 폴더의 wav(22050Hz 스테레오 16비트) → int16 배열"""
    import wave
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    try:
        with wave.open(os.path.join(base, "assets", name)) as w:
            a = np.frombuffer(w.readframes(w.getnframes()), np.int16).reshape(-1, w.getnchannels())
        if a.shape[1] == 1: a = np.repeat(a, 2, 1)
        return (a.astype(np.float32) * vol).astype(np.int16)
    except Exception:
        return None


def _st(s, vol=0.6):
    s = np.clip(s * vol, -1, 1)
    return (np.stack([s, s], 1) * 30000).astype(np.int16)


def make_sfx():
    rng = np.random.default_rng(9)
    def T(sec): return np.arange(int(sec * SR)) / SR
    def nz(sec): return rng.standard_normal(int(sec * SR))
    def hpf(x): return x - np.concatenate([[0], x[:-1]])
    def lpf(x, k=0.1):
        y = np.empty_like(x); a = 0.0
        for i in range(0, len(x), 64):       # 대충 빠르게
            seg = x[i:i + 64]; a = a + (seg.mean() - a) * k * 8; y[i:i + 64] = a
        return y
    sfx = {}
    t = T(0.45); sfx["whoosh"] = _st(hpf(nz(0.45)) * np.sin(np.pi * t / 0.45) ** 2 * 0.5, 0.5)
    t = T(0.35); sfx["hit"] = _st(np.sin(2 * np.pi * (60 + 200 * np.exp(-t * 30)) * t) * np.exp(-t * 9) + 0.5 * nz(0.35) * np.exp(-t * 25), 0.8)
    t = T(0.6)
    f = 900 - 500 * t
    scr = np.sign(np.sin(2 * np.pi * np.cumsum(f) / SR)) * (rng.random(len(t)) > 0.3)
    sfx["eye_hurt"] = _st(scr * np.exp(-t * 4) * 0.5 + 0.4 * nz(0.6) * np.exp(-t * 8), 0.6)
    t = T(2.2)
    fr = 55 + 25 * np.sin(2 * np.pi * 6 * t) + 40 * np.exp(-((t - 0.6) ** 2) * 6)
    roar = np.tanh(3 * (np.sin(2 * np.pi * np.cumsum(fr) / SR) + 0.5 * np.sin(2 * np.pi * np.cumsum(fr * 1.5) / SR)))
    roar += 0.6 * hpf(nz(2.2))
    sfx["roar"] = _st(roar * np.clip(t / 0.15, 0, 1) * np.exp(-np.clip(t - 1.4, 0, None) * 3), 0.6)
    pul = np.zeros(int(1.6 * SR))
    for _ in range(90):
        i = rng.integers(0, len(pul) - 800); L = rng.integers(100, 700)
        pul[i:i + L] += np.exp(-np.arange(L) / (L / 4)) * rng.uniform(0.4, 1)
    sfx["rip"] = _st(hpf(nz(1.6)) * pul * 0.6 + 0.2 * nz(1.6) * pul, 0.6)
    t = T(1.0); sfx["charge"] = _st(np.sin(2 * np.pi * np.cumsum(200 + 900 * t ** 2) / SR) * t * 0.6 + 0.2 * hpf(nz(1.0)) * t, 0.5)
    t = T(1.5)
    sfx["laser"] = _st((np.sign(np.sin(2 * np.pi * 110 * t)) * 0.4 + np.sin(2 * np.pi * 880 * t) * 0.3 + 0.3 * hpf(nz(1.5))) * np.clip((1.5 - t) / 0.2, 0, 1), 0.5)
    t = T(1.4)
    sfx["boom"] = _st(np.tanh(2 * (np.sin(2 * np.pi * (40 + 90 * np.exp(-t * 6)) * t) * np.exp(-t * 2.5) + nz(1.4) * np.exp(-t * 4) * 0.8)), 0.8)
    t = T(1.6)
    ch = sum(np.sin(2 * np.pi * f * t) * np.exp(-(t - d) * 3) * (t > d) for f, d in ((523, 0), (659, 0.12), (784, 0.24), (1047, 0.36)))
    sfx["win"] = _st(ch * 0.35, 0.6)
    t = T(1.8); sfx["static"] = _st(nz(1.8) * 0.5 * (0.6 + 0.4 * np.sign(np.sin(2 * np.pi * 9 * t))), 0.5)
    t = T(0.5)
    sfx["shatter_cursor"] = _st(hpf(nz(0.5)) * np.exp(-t * 7) * 0.7 + sum(0.1 * np.sin(2 * np.pi * f * t) * np.exp(-t * 12) for f in (3100, 4700, 6200)), 0.6)
    t = T(1.2)
    lf = 0.5 * (np.sin(2 * np.pi * 3.3 * t) > 0) + 0.5
    sfx["laugh"] = _st(np.tanh(2.5 * np.sin(2 * np.pi * np.cumsum(90 + 30 * np.sin(2 * np.pi * 3.3 * t)) / SR)) * lf * 0.6 + 0.1 * nz(1.2), 0.55)
    t = T(0.6)
    th = lambda d: np.sin(2 * np.pi * (45 + 60 * np.exp(-(t - d).clip(0) * 25)) * (t - d).clip(0)) * np.exp(-(t - d).clip(0) * 12) * (t >= d)
    sfx["beat"] = _st(np.tanh(2.5 * (th(0) + 0.7 * th(0.18))), 0.9)
    t = T(1.8); sfx["glow"] = _st(np.sin(2 * np.pi * np.cumsum(300 + 1500 * (t / 1.8) ** 2) / SR) * (t / 1.8) * 0.4 + 0.15 * hpf(nz(1.8)) * (t / 1.8), 0.6)
    t = T(0.35); sfx["snap"] = _st(np.sin(2 * np.pi * 880 * t) * np.exp(-t * 18) * 0.4 + np.sin(2 * np.pi * 1320 * t) * np.exp(-t * 22) * 0.3 + 0.3 * nz(0.35) * np.exp(-t * 60), 0.6)
    sfx["eye_hit"] = load_wav("eyehit.wav", 0.9)
    if sfx["eye_hit"] is None: sfx["eye_hit"] = sfx["eye_hurt"]
    t = T(0.25); sfx["swing"] = _st(hpf(nz(0.25)) * np.sin(np.pi * t / 0.25) * 0.8, 0.6)
    return sfx


# ---------------------------------------------------------------- 파일 아이콘
EXT_STYLE = {
    "pdf": ((220, 50, 45), "PDF"), "jpg": ((60, 170, 90), "JPG"), "png": ((60, 170, 90), "PNG"),
    "mp3": ((140, 80, 200), "MP3"), "mp4": ((200, 80, 140), "MP4"), "exe": ((40, 110, 210), "EXE"),
    "zip": ((220, 170, 40), "ZIP"), "docx": ((45, 95, 190), "DOC"), "txt": ((130, 130, 130), "TXT"),
    "xlsx": ((40, 140, 80), "XLS"), "pptx": ((210, 90, 40), "PPT"),
}
KR_FONT = "malgungothic,notosanscjkkr,notosanscjk,nanumgothic,dejavusans"


def file_icon(name, size):
    ext = name.rsplit(".", 1)[-1].lower() if "." in name else ""
    col, tag = EXT_STYLE.get(ext, ((150, 150, 160), (ext[:3] or "FILE").upper()))
    w = size; h = int(size * 1.25)
    lab_f = pygame.font.SysFont(KR_FONT, max(10, size // 5))
    tag_f = pygame.font.SysFont("dejavusans,arial", max(8, size // 5), bold=True)
    label = name if len(name) <= 14 else name[:12] + "…"
    lt = lab_f.render(label, True, (255, 255, 255))
    ls = lab_f.render(label, True, (0, 0, 0))
    W = max(w + 8, lt.get_width() + 6); Hh = h + lt.get_height() + 6
    s = pygame.Surface((W, Hh), pygame.SRCALPHA)
    x0 = (W - w) // 2
    fold = w // 4
    page = [(x0, 0), (x0 + w - fold, 0), (x0 + w, fold), (x0 + w, h), (x0, h)]
    pygame.draw.polygon(s, (245, 245, 248), page)
    pygame.draw.polygon(s, (150, 150, 160), page, 1)
    pygame.draw.polygon(s, (205, 205, 215), [(x0 + w - fold, 0), (x0 + w - fold, fold), (x0 + w, fold)])
    band = pygame.Rect(x0 + 3, int(h * 0.52), w - 6, int(h * 0.3))
    pygame.draw.rect(s, col, band, border_radius=2)
    tt = tag_f.render(tag, True, (255, 255, 255))
    s.blit(tt, tt.get_rect(center=band.center))
    for i in range(3):
        pygame.draw.line(s, (200, 200, 210), (x0 + 5, int(h * (0.2 + i * 0.1))), (x0 + w - fold - 2 if i == 0 else x0 + w - 6, int(h * (0.2 + i * 0.1))), 1)
    s.blit(ls, ((W - lt.get_width()) // 2 + 1, h + 4))
    s.blit(lt, ((W - lt.get_width()) // 2, h + 3))
    return s


def download_files(limit=40):
    """다운로드 폴더의 파일 이름만 읽기 (파일은 건드리지 않음)"""
    names = []
    try:
        d = os.path.join(os.path.expanduser("~"), "Downloads")
        for n in sorted(os.listdir(d), key=lambda n: -os.path.getmtime(os.path.join(d, n)))[:limit]:
            if not n.startswith("."):
                names.append(n)
    except Exception:
        pass
    if not names:
        names = ["homework_final.pdf", "IMG_0423.jpg", "setup.exe", "music.mp3", "report.docx",
                 "game_mod.zip", "notes.txt", "screenshot.png", "video.mp4", "score.xlsx"]
    return names


# ---------------------------------------------------------------- 눈 보스
class EyeBoss:
    def __init__(self, W, H):
        self.W, self.H = W, H
        self.S = int(H * 0.62)
        self.frames = {}
        for key, op, col, fr in (("calm", 1.0, (255, 60, 30), (255, 220, 70)),
                                  ("angry", 0.78, (255, 25, 20), (255, 140, 40)),
                                  ("closed", 0.0, (255, 60, 30), (255, 220, 70))):
            self.frames[key] = self._sclera(self.S, op, col, fr, key == "angry")
        self.iris = self._iris(int(self.S * 0.42)).convert_alpha()
        for k_ in list(self.frames):
            self.frames[k_] = self.frames[k_].convert_alpha()
        self.cracks = self._cracks()
        self.flare = self._flare().convert()
        self.flares = []
        for lv in range(1, 9):
            c = self.flare.copy(); v = int(255 * lv / 8); c.fill((v, v, v), special_flags=pygame.BLEND_MULT); self.flares.append(c)

    def _sclera(self, S, OPEN, col, fr, angry):
        u = (np.arange(S)[:, None] / S) * 2 - 1
        v = (np.arange(S)[None, :] / S) * 2 - 1
        r = np.hypot(u, v)
        shape = np.clip(1 - u ** 2, 0, 1) ** 0.8
        lid = np.abs(v) < 0.5 * shape
        seam = 0.12 * shape
        top = seam - (seam + 0.5 * shape) * OPEN
        bot = seam + (0.5 * shape - seam) * OPEN
        ball = lid & (v > top) & (v < bot)
        f = np.zeros_like(r)
        skin = lid & ~ball
        f[skin] = (0.32 + 0.18 * np.sin((v - seam) * 60))[skin]
        f[ball] = 0.33
        nv = 11 if angry else 7
        veins = ball & (r > 0.2) & (np.abs(np.sin(np.arctan2(v, u) * nv + r * 9)) < (0.13 if angry else 0.08))
        f[veins] = 0.95
        edge = lid & ((np.abs(v - top) < 0.022) | (np.abs(v - bot) < 0.022))
        f[edge] = 1.0
        if OPEN < 0.3:
            for k in range(-7, 8):
                uu = k * 0.11; y0 = 0.12 * max(0, 1 - uu ** 2) ** 0.8
                for j in range(12):
                    t = j / 11
                    ix = int((uu + uu * 0.25 * t + 1) / 2 * S); iy = int((y0 + 0.16 * t + 1) / 2 * S)
                    if 0 <= ix < S and 0 <= iy < S:
                        f[max(0, ix - 3):ix + 3, max(0, iy - 3):iy + 3] = 0.95
        step = max(7, S // 44)
        out = pygame.Surface((S + 8, S + 8), pygame.SRCALPHA)
        out.blit(halftone(f, step, (60, 200, 255), rmax=step * 0.45, alpha=60), (1, 5))
        out.blit(halftone(f, step, fr, rmax=step * 0.58, alpha=120), (7, 3))
        out.blit(halftone(f, step, col, rmax=step * 0.58), (4, 4))
        # 흰자 영역 모양 (눈동자를 그 안에만 그리기 위해)
        self.ball_mask = pygame.Surface((S + 8, S + 8), pygame.SRCALPHA)
        bm = np.zeros((S + 8, S + 8), np.uint8)
        bm[4:S + 4, 4:S + 4] = ball * 255
        if OPEN > 0.5:
            pa = pygame.surfarray.pixels_alpha(self.ball_mask); pa[:] = bm; del pa
        return out

    def _iris(self, D):
        R = D / 2
        u = (np.arange(D)[:, None] - R) / R; v = (np.arange(D)[None, :] - R) / R
        r = np.hypot(u, v)
        f = (r < 1) * (0.25 + 0.4 * np.abs(np.sin(np.arctan2(v, u) * 12)) * r)
        f[(r > 0.9) & (r < 1)] = 1.0
        step = max(6, D // 26)
        s = pygame.Surface((D + 6, D + 6), pygame.SRCALPHA)
        s.blit(halftone(f, step, (255, 220, 70), rmax=step * 0.6, alpha=110), (5, 2))
        s.blit(halftone(f, step, (255, 70, 30), rmax=step * 0.6), (3, 3))
        return s

    def _cracks(self):
        rnd = random.Random(4)
        out = []
        for k in range(9):
            a = rnd.uniform(0, 2 * math.pi)
            pts = [(0.0, 0.0)]
            L = 0
            while L < 0.55:
                a += rnd.uniform(-0.5, 0.5)
                st = rnd.uniform(0.04, 0.08)
                pts.append((pts[-1][0] + math.cos(a) * st, pts[-1][1] + math.sin(a) * st * 0.6))
                L += st
            out.append(pts)
        return out

    def _flare(self):
        W, H, S = self.W, self.H, self.S
        g = pygame.Surface((int(S * 3.2), 60))
        cx, cy = g.get_width() / 2, 30
        pygame.draw.ellipse(g, (255, 60, 20), (cx - S * 1.5, cy - 7, S * 3, 14))
        pygame.draw.ellipse(g, (255, 120, 60), (cx - S * 0.6, cy - 5, S * 1.2, 10))
        return blur(g, 4)

    def draw(self, dst, t, cx, cy, look=(0, 0), anger=0.0, hurt=0.0, crack=0.0, scale=1.0,
             mode=None, glitch=1.0, alpha=255):
        mode = mode or ("angry" if anger > 0.5 else "calm")
        img = self.frames[mode]
        S = img.get_width()
        lay = pygame.Surface((S, S), pygame.SRCALPHA)
        glitch_slices(lay, img, (0, 0), t, glitch * (1 + anger))
        if mode != "closed":
            # 눈동자 (마우스를 봄)
            ir = self.iris
            m = min(1.0, math.hypot(*look))
            ang = math.atan2(look[1], look[0]) if m > 0 else 0
            ox = math.cos(ang) * m * S * 0.16; oy = math.sin(ang) * m * S * 0.07
            irl = pygame.Surface((S, S), pygame.SRCALPHA)
            irl.blit(ir, (S / 2 - ir.get_width() / 2 + ox, S / 2 - ir.get_height() / 2 + oy))
            pw = S * (0.022 if anger < 0.5 else 0.012) * (1 + 0.15 * math.sin(t * 9))
            ph = S * 0.13
            pc = (S / 2 + ox, S / 2 + oy)
            pygame.draw.ellipse(irl, (255, 245, 220), (pc[0] - pw, pc[1] - ph, pw * 2, ph * 2))
            lay.blit(irl, (0, 0))
        if crack > 0:
            for pts in self.cracks:
                n = max(2, int(len(pts) * crack))
                P = [(S / 2 + x * S, S / 2 + y * S) for x, y in pts[:n]]
                pygame.draw.lines(lay, (255, 255, 230), False, P, max(2, S // 120))
                pygame.draw.lines(lay, (20, 0, 0), False, [(x + 2, y + 2) for x, y in P], 1)
        if hurt > 0:
            v = int(200 * hurt)
            lay.fill((v, v, v, 0), special_flags=pygame.BLEND_RGB_ADD)      # 새 면 없이 바로 밝게
        if scale != 1.0:
            lay = pygame.transform.smoothscale(lay, (int(S * scale), int(S * scale)))
        if alpha < 255:
            lay.set_alpha(alpha)
        dst.blit(lay, (cx - lay.get_width() / 2, cy - lay.get_height() / 2))
        if mode != "closed" and Q["q"] > 0:
            k = (0.6 + 0.4 * math.sin(t * 8)) * (1 + anger * 0.6) * min(1, alpha / 255)
            fl = self.flares[max(0, min(7, int(min(1, k) * 8) - 1))]
            if scale != 1.0:
                fl = pygame.transform.smoothscale(fl, (int(fl.get_width() * scale), int(fl.get_height() * scale)))
            dst.blit(fl, (cx - fl.get_width() / 2, cy - fl.get_height() / 2), special_flags=pygame.BLEND_ADD)


# ---------------------------------------------------------------- 전장 배경
class Arena:
    def __init__(self, W, H):
        self.W, self.H = W, H
        self.bg = pygame.Surface((W, H))
        self.bg.fill((10, 0, 0))
        g = pygame.Surface((W // 8, H // 8), pygame.SRCALPHA)
        R = max(W, H) // 8
        for r in range(R, 0, -2):
            pygame.draw.circle(g, (140, 0, 0, int(55 * (1 - r / R))), (W // 16, int(H * 0.42) // 8), r)
        self.bg.blit(pygame.transform.smoothscale(g, (W, H)), (0, 0))
        hx = np.arange(W)[:, None]; hy = np.arange(H)[None, :]
        hf = 0.2 + 0.15 * np.sin(hx / 37.0) * np.cos(hy / 29.0)
        self.bg.blit(halftone(hf, max(10, H // 55), (110, 10, 10), alpha=140), (0, 0))
        f = pygame.font.SysFont("consolas,dejavusansmono,couriernew,monospace", max(11, H // 55), bold=True)
        rnd = random.Random(2)
        words = ["LAYER_0", "IT_SEES_YOU", "0x0000DEAD", "DO_NOT_LOOK_BEHIND", "KERNEL_BREACH", "WATCHING", "VOID"]
        self.cols = []
        x = 0
        while x < W:
            lines = []
            for _ in range(int(H * 2 / f.get_linesize())):
                r = rnd.random()
                if r < 0.15: lines.append((rnd.choice(words), (130, 22, 16)))
                elif r < 0.5: lines.append(("0x%04X %02X %02X %02X" % (rnd.randint(0, 65535), rnd.randint(0, 255), rnd.randint(0, 255), rnd.randint(0, 255)), (80, 6, 6)))
                else: lines.append(("", 0))
            cw = max(f.size(s)[0] for s, _ in lines) + 20
            surf = pygame.Surface((cw, len(lines) * f.get_linesize())); surf.set_colorkey((0, 0, 0))
            for i, (s, c) in enumerate(lines):
                if s: surf.blit(f.render(s, True, c), (0, i * f.get_linesize()))
            self.cols.append((x, surf.convert(), rnd.uniform(15, 50) * rnd.choice([1, -1])))
            x += cw
        scan = pygame.Surface((W, H), pygame.SRCALPHA)
        for y in range(0, H, 3):
            pygame.draw.line(scan, (0, 0, 0, 60), (0, y), (W, y))
        self.bg.blit(scan, (0, 0))
        self.levels = []
        for v in (0, 12, 24, 36):
            b = self.bg.copy()
            if v: b.fill((v, 0, 0), special_flags=pygame.BLEND_RGB_ADD)
            self.levels.append(b)

    def draw(self, dst, t, anger=0.0):
        if Q["q"] == 0:
            dst.blit(self.levels[0], (0, 0)); return
        k = 0 if anger <= 0 else min(3, int(1 + 2.99 * anger * (0.5 + 0.5 * math.sin(t * 6))))
        dst.blit(self.levels[k], (0, 0))
        for x, surf, sp in self.cols:
            h = surf.get_height()
            dst.blit(surf, (x, -((sp * t * (1 + anger)) % (h - self.H))))


# ---------------------------------------------------------------- 촉수 그리기
class Tentacles:
    def __init__(self, W, H):
        self.W, self.H = W, H
        self.mask = pygame.Surface((W, H), pygame.SRCALPHA)
        self.rim = pygame.Surface((W, H), pygame.SRCALPHA)
        self.layer = pygame.Surface((W, H), pygame.SRCALPHA)
        d = max(5, H // 140)
        self.dots = pygame.Surface((W, H), pygame.SRCALPHA)
        for y in range(0, H, d):
            for x in range((y // d % 2) * d // 2, W, d):
                pygame.draw.circle(self.dots, (210, 25, 18, 255), (x, y), max(1, d * (0.22 + 0.2 * math.sin(x / 9.0) ** 2)))
        self.dots = body_texture(self.dots)
        self.rw = max(2, H // 280)

    def draw(self, dst, t, curves):
        """curves: [(P0,P1,P2,P3), 굵기, 갈고리?]"""
        if not curves:
            return
        if getattr(self, "last", None):
            self.mask.fill((0, 0, 0, 0), self.last); self.rim.fill((0, 0, 0, 0), self.last)
        bb = None
        for i, (P, w0, claw) in enumerate(curves):
            pts, poly = tent_poly(P, w0, 36, t * 4 + i)
            r = pygame.draw.polygon(self.mask, (255, 255, 255, 255), poly)
            pygame.draw.polygon(self.rim, (255, 40, 30, 255), poly, self.rw)
            bb = r if bb is None else bb.union(r)
            if claw:
                e, b = pts[-1], pts[-6]
                a0 = math.atan2(e[1] - b[1], e[0] - b[0]); L = w0 * 1.6
                for a in (-0.35, 0.3):
                    c = 1 if a > 0 else -1
                    cu = 0.9 + 0.3 * math.sin(t * 10 + i)
                    Pc = [e, (e[0] + math.cos(a0 + a) * L * 0.6, e[1] + math.sin(a0 + a) * L * 0.6),
                          (e[0] + math.cos(a0 + a + c * cu) * L, e[1] + math.sin(a0 + a + c * cu) * L),
                          (e[0] + math.cos(a0 + a + c * cu * 2.1) * L * 0.9, e[1] + math.sin(a0 + a + c * cu * 2.1) * L * 0.9)]
                    _, fp = tent_poly(Pc, max(3, w0 * 0.2), 14)
                    bb = bb.union(pygame.draw.polygon(self.mask, (255, 255, 255, 255), fp))
                    pygame.draw.polygon(self.rim, (255, 40, 30, 255), fp, max(1, self.rw - 1))
        bb = bb.inflate(8, 8).clip(self.mask.get_rect())
        self.last = bb
        composite_tentacles(dst, self.mask, self.rim, self.dots, bb, t)


def reach_curve(base, tip, t, sway=0.25, seed=0):
    """뿌리→끝 꿈틀거리는 곡선"""
    dx, dy = tip[0] - base[0], tip[1] - base[1]
    L = math.hypot(dx, dy) or 1
    nx, ny = -dy / L, dx / L
    s1 = math.sin(t * 3 + seed) * L * sway; s2 = math.cos(t * 2.3 + seed * 1.7) * L * sway
    return (base, (base[0] + dx * 0.33 + nx * s1, base[1] + dy * 0.33 + ny * s1),
            (base[0] + dx * 0.66 - nx * s2, base[1] + dy * 0.66 - ny * s2), tip)


# ---------------------------------------------------------------- 마우스 (체력 = 크기)
ARROW = [(0, 0), (0, 17), (4, 13), (7, 20), (10, 19), (7, 12), (12, 12)]


def draw_arrow(dst, x, y, scale, hit=0.0, alpha=255):
    pts = [(x + a * scale, y + b * scale) for a, b in ARROW]
    col = (255, int(255 * (1 - hit)), int(255 * (1 - hit)))
    pygame.draw.polygon(dst, col, pts)
    pygame.draw.polygon(dst, (0, 0, 0), pts, max(1, int(scale * 0.8)))


def glitch_outline(dst, x, y, s, t):
    """맞은 뒤(독) 커서 둘레 붉은 글리치 테두리"""
    rnd = random.Random(int(t * 20))
    for k, col in enumerate(((255, 30, 20), (255, 90, 60), (180, 0, 0))):
        dx, dy = rnd.uniform(-3, 3) * s * 0.6, rnd.uniform(-2, 2) * s * 0.6
        sc = s * (1.12 + 0.06 * k)
        pts = [(x + dx + a * sc - 1.5 * s * (1.12 + 0.06 * k - 1), y + dy + b * sc - 1.5 * s * (1.12 + 0.06 * k - 1)) for a, b in ARROW]
        pygame.draw.polygon(dst, col, pts, max(2, int(s)))
    for _ in range(2):
        yy = y + rnd.uniform(0, 20 * s)
        pygame.draw.line(dst, (255, 40, 30), (x - 6 * s, yy), (x + 14 * s, yy), 2)


def draw_hearts(dst, x, y, hp, hpmax, size=18):
    for i in range(hpmax):
        cx = x + i * (size + 6) + size / 2; cy = y + size / 2
        col = (240, 40, 40) if i + 1 <= hp + 1e-6 else ((150, 50, 160) if i < hp else (60, 20, 20))   # 보라 = 독에 깎이는 중
        r = size * 0.28
        pygame.draw.circle(dst, col, (cx - r, cy - r * 0.3), r)
        pygame.draw.circle(dst, col, (cx + r, cy - r * 0.3), r)
        pygame.draw.polygon(dst, col, [(cx - r * 2, cy), (cx + r * 2, cy), (cx, cy + r * 2.2)])


def cursor_scale(hp, hpmax, base):
    """체력이 줄수록 커서가 작아짐 (B)"""
    return base * (0.45 + 0.55 * hp / max(1, hpmax))


CURSOR_PX = {"v": None}       # 맥: 실제 포인터 크기(포인트)


def hp_from_cursor_setting():
    """윈도우 마우스 포인터 크기 설정(1~15) → 시작 체력 (A)"""
    size = 1
    if os.environ.get("PEEL_TEST_SIZE"):
        size = int(os.environ["PEEL_TEST_SIZE"])
        return size, min(15, 3 + size - 1 + (size - 1) // 2)
    if sys.platform == "darwin":                     # 맥: 손쉬운 사용 포인터 크기 1~4배 → 1~15 단계
        try:
            import macplat
            f = macplat.cursor_setting()[0]
            CURSOR_PX["v"] = 32 * f
            size = 1 + int(round((f - 1) / 3 * 14))
        except Exception:
            size = 1
        return size, min(15, 3 + size - 1 + (size - 1) // 2)
    try:
        import winreg
        k = winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Software\Microsoft\Accessibility")
        size = int(winreg.QueryValueEx(k, "CursorSize")[0])
    except Exception:
        try:
            import winreg
            k = winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Control Panel\Cursors")
            base = int(winreg.QueryValueEx(k, "CursorBaseSize")[0])
            size = max(1, (base - 32) // 16 + 1)
        except Exception:
            size = 1
    return size, min(15, 3 + size - 1 + (size - 1) // 2)    # 1→3, 5→9, 10→16(최대 15)


# ---------------------------------------------------------------- 보스 체력바
_FONTS = {}


def font(names, size, bold=False):
    k = (names, size, bold)
    if k not in _FONTS:
        _FONTS[k] = pygame.font.SysFont(names, size, bold=bold)
    return _FONTS[k]


def draw_boss_bar(dst, W, frac, chip, t, name="LAYER_0", alpha=1.0):
    bw = int(W * 0.5); bh = 14
    x = (W - bw) // 2; y = 26
    f = font("consolas,dejavusansmono,monospace", 16, True)
    tt = f.render(name, True, (255, 70, 60))
    dst.blit(f.render(name, True, (60, 200, 255)), (x - 2, y - 22))
    dst.blit(tt, (x, y - 22))
    pygame.draw.rect(dst, (40, 0, 0), (x, y, bw, bh))
    pygame.draw.rect(dst, (255, 240, 230), (x, y, int(bw * chip), bh))
    pygame.draw.rect(dst, (220, 20, 20), (x, y, int(bw * frac), bh))
    rnd = random.Random(int(t * 12))
    for _ in range(3):
        gx = x + rnd.randint(0, bw); pygame.draw.rect(dst, (255, 80, 70), (gx, y + rnd.randint(-3, bh), rnd.randint(8, 40), 2))
    pygame.draw.rect(dst, (255, 60, 50), (x - 2, y - 2, bw + 4, bh + 4), 1)


# ---------------------------------------------------------------- 날아가는 파일
_HALO = {}


def halo(size):
    """빛나는 파일 둘레 금빛"""
    if size not in _HALO:
        g = pygame.Surface((size, size))
        for r in range(size // 2, 0, -2):
            k = (1 - r / (size / 2)) ** 1.8
            pygame.draw.circle(g, (int(255 * k), int(200 * k), int(60 * k)), (size // 2, size // 2), r)
        _HALO[size] = g.convert()
    return _HALO[size]


class Proj:
    def __init__(self, img, x, y, vx, vy, spin=0.0, owner="boss", glow=False):
        self.img, self.x, self.y, self.vx, self.vy = img, x, y, vx, vy
        self.a = 0.0; self.spin = spin; self.owner = owner; self.glow = glow
        self.trail = []; self.alive = True; self.age = 0.0
        self._rot = None; self._ra = None

    def update(self, dt, W, H):
        self.trail.append((self.x, self.y)); self.trail = self.trail[-(8 if Q["q"] >= 2 else 4):]
        self.x += self.vx * dt; self.y += self.vy * dt; self.a += self.spin * dt; self.age += dt
        if self.x < -200 or self.x > W + 200 or self.y < -200 or self.y > H + 200:
            self.alive = False

    def draw(self, dst, t):
        gold = self.glow
        if len(self.trail) > 1 and Q["q"] > 0:
            for i in range(1, len(self.trail)):
                k = i / len(self.trail)
                c = (int(255 * k), int(200 * k), int(70 * k)) if gold else (int(255 * k), int(30 * k), int(20 * k))
                pygame.draw.line(dst, c, self.trail[i - 1], self.trail[i], max(1, int(8 * k)))
        if gold:
            hs = int(max(self.img.get_width(), self.img.get_height()) * (2.0 + 0.25 * math.sin(t * 12)))
            hl = halo(hs - hs % 4)
            dst.blit(hl, (self.x - hl.get_width() / 2, self.y - hl.get_height() / 2), special_flags=pygame.BLEND_ADD)
        if self._ra is None or abs(self._ra - self.a) > 6:
            self._rot = pygame.transform.rotate(self.img, self.a); self._ra = self.a
        im = self._rot
        dst.blit(im, (self.x - im.get_width() / 2, self.y - im.get_height() / 2))
        if gold:
            for j in range(3):
                a = t * 7 + j * 2.1; r = im.get_width() * 0.7
                px, py = self.x + math.cos(a) * r, self.y + math.sin(a) * r * 0.7
                pygame.draw.line(dst, (255, 250, 210), (px - 5, py), (px + 5, py), 2)
                pygame.draw.line(dst, (255, 250, 210), (px, py - 5), (px, py + 5), 2)


def warn_line(dst, a, b, t, alpha=1.0):
    """조준 경고선 (깜빡이는 점선)"""
    L = math.hypot(b[0] - a[0], b[1] - a[1]) or 1
    n = int(L / 18)
    on = (int(t * 12) % 2) == 0
    for i in range(n):
        if (i % 2 == 0) == on:
            p = (a[0] + (b[0] - a[0]) * i / n, a[1] + (b[1] - a[1]) * i / n)
            q = (a[0] + (b[0] - a[0]) * (i + 1) / n, a[1] + (b[1] - a[1]) * (i + 1) / n)
            pygame.draw.line(dst, (255, 40, 30), p, q, 3)


def warn_zone(dst, rect, t):
    s = pygame.Surface(rect.size, pygame.SRCALPHA)
    s.fill((255, 20, 20, int(50 + 40 * math.sin(t * 20))))
    for x in range(-rect.h, rect.w, 24):
        pygame.draw.line(s, (255, 40, 30, 110), (x, rect.h), (x + rect.h, 0), 6)
    dst.blit(s, rect.topleft)
    pygame.draw.rect(dst, (255, 50, 40), rect, 2)


def laser(dst, a, ang, width, t, W, H):
    L = (W + H) * 1.5
    b = (a[0] + math.cos(ang) * L, a[1] + math.sin(ang) * L)
    g = pygame.Surface((W // 8, H // 8))
    pygame.draw.line(g, (255, 30, 20), (a[0] / 8, a[1] / 8), (b[0] / 8, b[1] / 8), max(1, int(width * 2.5 / 8)))
    g = pygame.transform.smoothscale(g, (W // 16, H // 16))
    dst.blit(pygame.transform.smoothscale(g, (W, H)), (0, 0), special_flags=pygame.BLEND_ADD)
    pygame.draw.line(dst, (255, 60, 40), a, b, int(width))
    pygame.draw.line(dst, (255, 240, 220), a, b, max(2, int(width * 0.35)))
    return b


def seg_dist(p, a, b):
    ax, ay = b[0] - a[0], b[1] - a[1]
    L2 = ax * ax + ay * ay or 1
    k = max(0, min(1, ((p[0] - a[0]) * ax + (p[1] - a[1]) * ay) / L2))
    return math.hypot(p[0] - a[0] - ax * k, p[1] - a[1] - ay * k)


# ---------------------------------------------------------------- 바탕화면 종이 뜯기 / 다시 붙기
class TornPaper:
    def __init__(self, desk, W, H, origin, seed=3):
        rnd = random.Random(seed)
        cols, rows = 6, 4
        gx = [W * i / cols for i in range(cols + 1)]; gy = [H * j / rows for j in range(rows + 1)]
        V = {}
        for i in range(cols + 1):
            for j in range(rows + 1):
                jx = 0 if i in (0, cols) else rnd.uniform(-W / cols * 0.25, W / cols * 0.25)
                jy = 0 if j in (0, rows) else rnd.uniform(-H / rows * 0.25, H / rows * 0.25)
                V[i, j] = (gx[i] + jx, gy[j] + jy)
        E = {}

        def edge(a, b):
            key = (a, b) if a < b else (b, a)
            if key not in E:
                P, Q = V[key[0]], V[key[1]]
                pts = [P]
                n = 9
                for k in range(1, n):
                    m = k / n
                    nx, ny = -(Q[1] - P[1]), Q[0] - P[0]
                    L = math.hypot(nx, ny) or 1
                    o = rnd.uniform(-1, 1) * 9
                    pts.append((P[0] + (Q[0] - P[0]) * m + nx / L * o, P[1] + (Q[1] - P[1]) * m + ny / L * o))
                pts.append(Q)
                E[key] = pts
            pts = E[key]
            return pts if key == (a, b) else pts[::-1]
        paper = pygame.Surface((64, 64)); paper.fill((232, 236, 240))
        for k in range(0, 64, 16):
            pygame.draw.line(paper, (150, 170, 200), (k, 0), (k, 64)); pygame.draw.line(paper, (150, 170, 200), (0, k), (64, k))
        self.pieces = []
        ox, oy = origin
        for i in range(cols):
            for j in range(rows):
                poly = edge((i, j), (i + 1, j))[:-1] + edge((i + 1, j), (i + 1, j + 1))[:-1] + \
                    edge((i + 1, j + 1), (i, j + 1))[:-1] + edge((i, j + 1), (i, j))[:-1]
                xs = [p[0] for p in poly]; ys = [p[1] for p in poly]
                r = pygame.Rect(int(min(xs)), int(min(ys)), int(max(xs) - min(xs)) + 2, int(max(ys) - min(ys)) + 2).clip(pygame.Rect(0, 0, W, H))
                front = pygame.Surface(r.size, pygame.SRCALPHA); front.blit(desk, (-r.x, -r.y))
                back = pygame.Surface(r.size, pygame.SRCALPHA)
                for yy in range(0, r.h, 64):
                    for xx in range(0, r.w, 64):
                        back.blit(paper, (xx, yy))
                m = pygame.Surface(r.size, pygame.SRCALPHA); m.fill((255, 255, 255, 0))
                lp = [(p[0] - r.x, p[1] - r.y) for p in poly]
                pygame.draw.polygon(m, (255, 255, 255, 255), lp)
                front.blit(m, (0, 0), special_flags=pygame.BLEND_RGBA_MULT)
                back.blit(m, (0, 0), special_flags=pygame.BLEND_RGBA_MULT)
                pygame.draw.lines(front, (250, 250, 250), True, lp, 2)
                cx, cy = r.centerx, r.centery
                dist = math.hypot(cx - ox, cy - oy)
                ang = math.atan2(cy - oy, cx - ox)
                self.pieces.append({"front": front, "back": back, "x": cx, "y": cy, "delay": dist / (W + H) * 1.6 + rnd.uniform(0, 0.25),
                                    "vx": math.cos(ang) * rnd.uniform(0.6, 1.2) * W, "vy": math.sin(ang) * rnd.uniform(0.4, 1.0) * H - H * 0.5,
                                    "spin": rnd.uniform(-300, 300), "flip": rnd.uniform(2, 5)})

    def draw(self, dst, k):
        """k: 뜯긴 뒤 지난 시간(초). 음수면 그대로, 크면 날아감. (승리 때는 시간을 거꾸로)"""
        for p in self.pieces:
            e = k - p["delay"]
            if e <= 0:
                dst.blit(p["front"], (p["x"] - p["front"].get_width() / 2, p["y"] - p["front"].get_height() / 2))
                continue
            x = p["x"] + p["vx"] * e; y = p["y"] + p["vy"] * e + 0.5 * 2400 * e * e
            if y > dst.get_height() + 400 or x < -600 or x > dst.get_width() + 600:
                continue
            fl = math.cos(e * p["flip"] * math.pi)
            img = p["front"] if fl >= 0 else p["back"]
            w = max(2, int(img.get_width() * abs(fl)))
            im = pygame.transform.smoothscale(img, (w, img.get_height()))
            im = pygame.transform.rotate(im, p["spin"] * e)
            sc = 1 + e * 0.6
            if sc != 1:
                im = pygame.transform.smoothscale(im, (int(im.get_width() * sc), int(im.get_height() * sc)))
            dst.blit(im, (x - im.get_width() / 2, y - im.get_height() / 2))

    def done(self, k):
        return all(k - p["delay"] > 1.6 for p in self.pieces)


# ---------------------------------------------------------------- 가루 (커서 깨짐, 눈 폭발)
class Bits:
    def __init__(self):
        self.p = []

    def burst(self, x, y, n, speed, cols, size=(2, 5), life=(0.5, 1.2), g=1200):
        n = int(n * (1.0, 0.5, 0.25)[2 - Q["q"]])
        for _ in range(n):
            a = random.uniform(0, 2 * math.pi); s = random.uniform(0.2, 1) * speed
            self.p.append([x, y, math.cos(a) * s, math.sin(a) * s - speed * 0.2, random.uniform(*life), random.choice(cols), random.uniform(*size), g])

    def update_draw(self, dst, dt):
        out = []
        for q in self.p:
            q[3] += q[7] * dt; q[0] += q[2] * dt; q[1] += q[3] * dt; q[4] -= dt
            if q[4] > 0:
                out.append(q)
                pygame.draw.circle(dst, q[5], (int(q[0]), int(q[1])), max(1, int(q[6] * min(1, q[4] * 2))))
        self.p = out


def glitch_text(dst, text, center, size, t):
    f = font("consolas,dejavusansmono,monospace", size, True)
    for off, col in (((-4, 0), (60, 200, 255)), ((4, 0), (255, 220, 70)), ((0, 0), (255, 50, 40))):
        s = f.render(text, True, col)
        r = s.get_rect(center=(center[0] + off[0] + random.randint(-3, 3), center[1] + off[1]))
        dst.blit(s, r)


def toast(dst, W, H, title, body, k):
    """윈도우 알림 (오른쪽 아래에서 올라옴)"""
    f1 = font(KR_FONT, 16, True); f2 = font(KR_FONT, 14)
    w, h = 360, 92
    x = W - w - 16; y = H - 60 - h + int((1 - min(1, k * 3)) * (h + 70))
    pygame.draw.rect(dst, (32, 32, 36), (x, y, w, h), border_radius=8)
    pygame.draw.rect(dst, (70, 70, 80), (x, y, w, h), 1, border_radius=8)
    pygame.draw.circle(dst, (60, 180, 90), (x + 34, y + h // 2), 16)
    pygame.draw.lines(dst, (255, 255, 255), False, [(x + 26, y + h // 2), (x + 32, y + h // 2 + 7), (x + 43, y + h // 2 - 7)], 3)
    dst.blit(f1.render(title, True, (255, 255, 255)), (x + 62, y + 22))
    dst.blit(f2.render(body, True, (200, 200, 205)), (x + 62, y + 50))


# ---------------------------------------------------------------- 바탕화면 절반 찢기
class HalfTear:
    def __init__(self, desk, W, H, seed=6):
        rnd = random.Random(seed)
        self.W, self.H = W, H
        seam = []
        x = W / 2; y = 0
        while y <= H:
            x += rnd.uniform(-W * 0.012, W * 0.012)
            x = max(W * 0.44, min(W * 0.56, x))
            seam.append((x + rnd.uniform(-5, 5), y))
            y += rnd.randint(10, 26)
        seam[-1] = (seam[-1][0], H)
        self.seam = seam
        self.halves = []
        for side in (-1, 1):
            poly = ([(0, 0)] + seam + [(0, H)]) if side < 0 else (seam + [(W, H), (W, 0)])
            s = pygame.Surface((W, H), pygame.SRCALPHA)
            s.blit(desk, (0, 0))
            m = pygame.Surface((W, H), pygame.SRCALPHA); m.fill((255, 255, 255, 0))
            pygame.draw.polygon(m, (255, 255, 255, 255), poly)
            s.blit(m, (0, 0), special_flags=pygame.BLEND_RGBA_MULT)
            # 찢어진 종이 단면 (흰 섬유)
            edge = [(px + side * 2, py) for px, py in seam]
            pygame.draw.lines(s, (245, 245, 240), False, edge, 4)
            for px, py in seam[::2]:
                pygame.draw.line(s, (255, 255, 255), (px, py), (px + side * rnd.uniform(3, 10), py + rnd.uniform(-6, 6)), 2)
            self.halves.append(s)
        self.halves = [h.convert_alpha() for h in self.halves]
        self.small = [pygame.transform.smoothscale(h, (W // 2, H // 2)) for h in self.halves]

    def grip(self, k, frac):
        """찢어지는 동안 촉수가 잡는 점 (frac: 위→아래 비율)"""
        i = min(len(self.seam) - 1, int(frac * (len(self.seam) - 1)))
        px, py = self.seam[i]
        dx = k * self.W * 0.62
        return (px - dx - 14, py), (px + dx + 14, py)

    def draw(self, dst, k):
        """k: 0 붙어 있음 → 1 양쪽으로 끌려 나감"""
        if k <= 0:
            for h in self.halves: dst.blit(h, (0, 0))
            return
        for side, h in zip((-1, 1), self.halves):
            im = h
            cx = self.W / 2 + side * k * self.W * 0.62
            dst.blit(im, (cx - im.get_width() / 2, self.H / 2 - im.get_height() / 2 + math.sin(k * 6) * 6))

    def draw_piece(self, dst, side, pos, ang, scale):
        """승리 때: 한 조각을 원하는 자리·각도·크기로 (pos = 조각 가운데)"""
        h = self.halves[0 if side < 0 else 1]
        base = self.small[0 if side < 0 else 1] if scale <= 0.5 else h
        # 조각의 실제 부분만 (반쪽 사각형의 가운데 기준)
        w = self.W // 2
        crop = pygame.Rect(0 if side < 0 else self.W - w - 0, 0, w + int(self.W * 0.06), self.H)
        if side > 0:
            crop.x = self.W - crop.w
        if base is not h:
            crop = pygame.Rect(crop.x // 2, 0, crop.w // 2, self.H // 2)
            sc = scale / 0.5
        else:
            sc = scale
        im = base.subsurface(crop)
        if abs(sc - 1) > 0.01:
            im = pygame.transform.smoothscale(im, (max(1, int(crop.w * sc)), max(1, int(crop.h * sc))))
        if abs(ang) > 0.2:
            im = pygame.transform.rotate(im, ang)
        dst.blit(im, (pos[0] - im.get_width() / 2, pos[1] - im.get_height() / 2))

    def home(self, side):
        """조각이 원래 있던 자리의 가운데"""
        w = self.W // 2 + int(self.W * 0.06)
        return ((w / 2) if side < 0 else (self.W - w / 2), self.H / 2)


class BleedEye:
    """보스 체력 10% 아래: 눈 아랫부분이 녹아 붉게 흘러내림 (시안 7)"""
    def __init__(self, S):
        self.S = S; self.HW, self.HH = S * 0.5, S * 0.25
        u = S / 450.0; self.cw = max(3, int(6 * u)); self.u = u
        rnd = random.Random(7); self.cols = []
        n = int(self.HW * 0.85 * 2 / self.cw)
        for i in range(n):
            dx = -self.HW * 0.85 + i * self.cw
            L = rnd.uniform(12, 160) * u if rnd.random() < 0.6 else 6 * u
            self.cols.append((dx, L, rnd.uniform(0, 6.28), rnd.uniform(0.6, 1.4)))

    def draw(self, dst, x, y, lv, t):
        """lv: 0~1 (보스 체력 10%→0%) — 흘러내림 길이가 점점 길어짐"""
        Wd, Hd = dst.get_size(); cw = self.cw
        grow = 0.25 + 0.75 * max(0.0, min(1.0, lv))
        for dx, L, ph, sp in self.cols:
            cx = int(x + dx)
            k = dx / self.HW
            y0 = int(y + self.HH * max(0.0, 1 - k * k) ** 0.9 * 0.6)
            ln = int(max(4, L * grow * (0.88 + 0.12 * math.sin(t * sp + ph))))
            if cx < 0 or cx + cw > Wd or y0 < 0 or y0 + 4 > Hd:
                continue
            col = dst.subsurface((cx, y0, cw, 4)).copy()
            col.fill((200, 20, 15), special_flags=pygame.BLEND_RGB_MULT)
            dst.blit(pygame.transform.scale(col, (cw, ln)), (cx, y0))


# ---------------------------------------------------------------- 내 마우스 포인터(스킨·색) 그대로 따오기
def _alpha_from_bw(b, w):
    """검은 바탕/흰 바탕에 그린 두 장(BGR, int16) → RGBA"""
    a = np.clip(255 - (w - b).max(axis=2), 0, 255).astype(np.float32)
    rgb = np.where(a[..., None] > 0, np.clip(b * 255.0 / np.maximum(a[..., None], 1), 0, 255), 0)
    out = np.zeros(b.shape[:2] + (4,), np.uint8)
    out[..., 0], out[..., 1], out[..., 2] = rgb[..., 2], rgb[..., 1], rgb[..., 0]
    out[..., 3] = a
    return out


CURSOR_RAW = {"v": None}      # 프로그램 켜자마자 따 둔 포인터 (rgba 배열, 핫스팟)


def grab_cursor_early():
    """창을 띄우기 전에, 지금 화면에 보이는 진짜 포인터를 따 둠 (크기 바꾼 포인터 포함)"""
    try:
        CURSOR_RAW["v"] = _capture_raw(current=True)
    except Exception:
        CURSOR_RAW["v"] = None


def capture_cursor():
    """포인터 그림 (색·스킨) → (Surface, 핫스팟) / 실패면 None. 크기는 게임이 설정값으로 맞춤"""
    tp = os.environ.get("PEEL_TEST_CURSOR")
    if tp:
        return pygame.image.load(tp).convert_alpha(), (0, 0)
    if sys.platform == "darwin" or os.environ.get("PEEL_TEST_MACCUR"):   # 맥: 손쉬운 사용 포인터 색으로 화살표 그리기
        try:
            import macplat
            _, fill, line = macplat.cursor_setting()
        except Exception:
            fill, line = (0, 0, 0), (255, 255, 255)
        surf = pygame.Surface((64, 64), pygame.SRCALPHA)
        pts = [(4 + a * 2.6, 4 + b * 2.6) for a, b in ARROW]
        pygame.draw.polygon(surf, line, pts); pygame.draw.polygon(surf, line, pts, 7)
        inner = [(4 + a * 2.6, 4 + b * 2.6) for a, b in ARROW]
        cx = sum(p[0] for p in inner) / len(inner); cy = sum(p[1] for p in inner) / len(inner)
        inner = [(cx + (x - cx) * 0.78, cy + (y - cy) * 0.78) for x, y in inner]
        pygame.draw.polygon(surf, fill, inner)
        return surf.convert_alpha(), (4, 4)
    best = None
    for raw in (CURSOR_RAW["v"], _safe_raw()):
        if raw is not None and (best is None or raw[0].shape[0] > best[0].shape[0]):
            best = raw
    if best is None:
        return None
    rgba, hot = best
    h, w = rgba.shape[:2]
    return pygame.image.frombuffer(rgba.tobytes(), (w, h), "RGBA").convert_alpha(), hot


def _safe_raw():
    try:
        return _capture_raw(current=False)
    except Exception:
        return None


def _capture_raw(current=False):
    """current=True: 지금 보이는 포인터(GetCursorInfo), False: 시스템 화살표(LoadCursor)"""
    if True:
        import ctypes
        from ctypes import wintypes as wt
        u32, g32 = ctypes.windll.user32, ctypes.windll.gdi32
        H_ = ctypes.c_void_p

        class ICONINFO(ctypes.Structure):
            _fields_ = [("fIcon", wt.BOOL), ("xHotspot", wt.DWORD), ("yHotspot", wt.DWORD), ("hbmMask", H_), ("hbmColor", H_)]

        class BITMAP(ctypes.Structure):
            _fields_ = [("bmType", wt.LONG), ("bmWidth", wt.LONG), ("bmHeight", wt.LONG), ("bmWidthBytes", wt.LONG),
                        ("bmPlanes", wt.WORD), ("bmBitsPixel", wt.WORD), ("bmBits", H_)]

        class BMIH(ctypes.Structure):
            _fields_ = [("biSize", wt.DWORD), ("biWidth", wt.LONG), ("biHeight", wt.LONG), ("biPlanes", wt.WORD), ("biBitCount", wt.WORD),
                        ("biCompression", wt.DWORD), ("biSizeImage", wt.DWORD), ("biXPelsPerMeter", wt.LONG), ("biYPelsPerMeter", wt.LONG),
                        ("biClrUsed", wt.DWORD), ("biClrImportant", wt.DWORD)]
        u32.LoadCursorW.restype = H_; u32.LoadCursorW.argtypes = [H_, H_]
        u32.GetIconInfo.argtypes = [H_, ctypes.POINTER(ICONINFO)]
        u32.DrawIconEx.argtypes = [H_, ctypes.c_int, ctypes.c_int, H_, ctypes.c_int, ctypes.c_int, wt.UINT, H_, wt.UINT]
        g32.GetObjectW.argtypes = [H_, ctypes.c_int, ctypes.c_void_p]
        g32.CreateCompatibleDC.restype = H_; g32.CreateCompatibleDC.argtypes = [H_]
        g32.CreateDIBSection.restype = H_
        g32.CreateDIBSection.argtypes = [H_, ctypes.c_void_p, wt.UINT, ctypes.POINTER(ctypes.c_void_p), H_, wt.DWORD]
        g32.SelectObject.restype = H_; g32.SelectObject.argtypes = [H_, H_]
        g32.DeleteObject.argtypes = [H_]; g32.DeleteDC.argtypes = [H_]

        if current:
            class CURSORINFO(ctypes.Structure):
                _fields_ = [("cbSize", wt.DWORD), ("flags", wt.DWORD), ("hCursor", H_), ("x", wt.LONG), ("y", wt.LONG)]
            ci = CURSORINFO(); ci.cbSize = ctypes.sizeof(CURSORINFO)
            u32.GetCursorInfo.argtypes = [ctypes.POINTER(CURSORINFO)]
            if not u32.GetCursorInfo(ctypes.byref(ci)) or not ci.hCursor or not (ci.flags & 1):
                return None
            arrow = u32.LoadCursorW(None, H_(32512))
            hc = ci.hCursor
            # 지금 포인터가 화살표가 아니면(손가락·모래시계 등) 쓰지 않음
            if arrow and hc != arrow:
                try:
                    ii0 = ICONINFO()
                    if not u32.GetIconInfo(hc, ctypes.byref(ii0)): return None
                    for hb in (ii0.hbmMask, ii0.hbmColor):
                        if hb: g32.DeleteObject(hb)
                    if ii0.xHotspot > 8 or ii0.yHotspot > 8:   # 화살표는 핫스팟이 왼쪽 위
                        return None
                except Exception:
                    return None
        else:
            hc = u32.LoadCursorW(None, H_(32512))             # IDC_ARROW (구성표·색 반영된 시스템 화살표)
        if not hc:
            return None
        ii = ICONINFO()
        if not u32.GetIconInfo(hc, ctypes.byref(ii)):
            return None
        bm = BITMAP()
        if ii.hbmColor:
            g32.GetObjectW(ii.hbmColor, ctypes.sizeof(bm), ctypes.byref(bm)); w, h = bm.bmWidth, bm.bmHeight
        else:
            g32.GetObjectW(ii.hbmMask, ctypes.sizeof(bm), ctypes.byref(bm)); w, h = bm.bmWidth, bm.bmHeight // 2
        for hb in (ii.hbmMask, ii.hbmColor):
            if hb: g32.DeleteObject(hb)
        if w <= 0 or h <= 0 or w > 512 or h > 512:
            return None

        def render(bg):
            dc = g32.CreateCompatibleDC(None)
            bi = BMIH(ctypes.sizeof(BMIH), w, -h, 1, 32, 0, 0, 0, 0, 0, 0)
            bits = ctypes.c_void_p()
            hb = g32.CreateDIBSection(dc, ctypes.byref(bi), 0, ctypes.byref(bits), None, 0)
            old = g32.SelectObject(dc, hb)
            ctypes.memset(bits, bg, w * h * 4)
            u32.DrawIconEx(dc, 0, 0, hc, w, h, 0, None, 3)        # DI_NORMAL
            arr = np.frombuffer((ctypes.c_ubyte * (w * h * 4)).from_address(bits.value), np.uint8).reshape(h, w, 4)[:, :, :3].astype(np.int16).copy()
            g32.SelectObject(dc, old); g32.DeleteObject(hb); g32.DeleteDC(dc)
            return arr
        rgba = _alpha_from_bw(render(0), render(255))
        if rgba[..., 3].max() == 0:
            return None
        return rgba, (int(ii.xHotspot), int(ii.yHotspot))


class CursorSkin:
    """따온 포인터를 크기만 바꿔 그림 + 맞았을 때 빨갛게, 독일 때 모양 따라 글리치 테두리"""
    def __init__(self, img, hot):
        self.img, self.hot = img, hot
        self.h = img.get_height()
        self.cache = {}
        m = pygame.mask.from_surface(img)
        self.outline = m.outline(2) or [(0, 0)]
        self.cx, self.cy = (m.centroid() if m.count() else (0, 0))
        px = pygame.surfarray.pixels3d(img); al = pygame.surfarray.pixels_alpha(img)
        sel = px[al > 128]
        self.colors = [tuple(int(v) for v in sel[i]) for i in np.linspace(0, len(sel) - 1, 6).astype(int)] if len(sel) else [(255, 255, 255)]
        del px, al

    def _get(self, size):
        k = max(4, int(size))
        if k not in self.cache:
            f = k / self.h
            im = pygame.transform.smoothscale(self.img, (max(1, int(self.img.get_width() * f)), k))
            red = im.copy(); red.fill((255, 0, 0, 0), special_flags=pygame.BLEND_RGBA_MAX)
            red.fill((255, 60, 60, 255), special_flags=pygame.BLEND_RGBA_MULT)
            self.cache[k] = (im, red)
            if len(self.cache) > 40: self.cache.pop(next(iter(self.cache)))
        return self.cache[k]

    def draw(self, dst, x, y, size, hit=0.0):
        im, red = self._get(size); f = int(max(4, size)) / self.h
        pos = (x - self.hot[0] * f, y - self.hot[1] * f)
        dst.blit(im, pos)
        if hit > 0.02:
            red.set_alpha(int(255 * min(1, hit))); dst.blit(red, pos)

    def center(self, x, y, size):
        f = size / self.h
        return (x + (self.cx - self.hot[0]) * f, y + (self.cy - self.hot[1]) * f)

    def glitch(self, dst, x, y, size, t):
        f = size / self.h; s = size / 32.0
        rnd = random.Random(int(t * 20))
        ox, oy = x - self.hot[0] * f, y - self.hot[1] * f
        mx, my = self.center(x, y, size)
        for k, col in enumerate(((255, 30, 20), (255, 90, 60), (180, 0, 0))):
            dx, dy = rnd.uniform(-3, 3) * s * 0.6, rnd.uniform(-2, 2) * s * 0.6
            g = 1.12 + 0.06 * k
            pts = [(mx + (ox + a * f - mx) * g + dx, my + (oy + b * f - my) * g + dy) for a, b in self.outline]
            if len(pts) > 2: pygame.draw.polygon(dst, col, pts, max(2, int(s)))
        for _ in range(2):
            yy = oy + rnd.uniform(0, size * 0.7)
            pygame.draw.line(dst, (255, 40, 30), (ox - 6 * s, yy), (ox + size * 0.5, yy), 2)
