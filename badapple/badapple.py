# BadApple - 바탕화면 아이콘으로 배드애플 재생 (화면에서만 연출, 진짜 파일·창은 그대로)
# exe 옆에 badapple.mp4 를 두고 실행.  ESC: 즉시 종료
import os, sys, math, random, glob, subprocess, threading, tempfile, time, json

IS_WIN = sys.platform.startswith("win")
RECORD = os.environ.get("BA_RECORD")            # 테스트 녹화 (경로)
LIMIT = float(os.environ.get("BA_LIMIT", "0"))  # 테스트: 영상 길이 제한(초)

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
os.environ["SDL_VIDEO_WINDOW_POS"] = "0,0"
os.environ["PYGAME_HIDE_SUPPORT_PROMPT"] = "1"
import pygame
from scene import build_scene, OWN

COLS, ROWS = 64, 48          # 영상 칸 (4:3)
FPS_V = 30                   # 영상 프레임
NOWIN = 0x08000000 if IS_WIN else 0

# ---------------------------------------------------------------- 타임라인(초)
T_FALL = 0.0                 # 창 떨어짐
T_GATHER, T_GATHER_E = 1.5, 3.2     # 아이콘이 가운데로
T_GROW_E = 4.6               # 복사본이 늘어나며 공이 커짐
T_SQUEEZE = 4.6              # 살짝 오므림
T_BURST = 5.0                # 퍼짐
T_VIDEO = 5.75               # 노래 + 영상 시작
END_FALL = 1.2               # 끝: 떨어지는 시간
END_HOLD = 2.5               # The End 보여 주기
END_DROP = 1.1               # The End 떨어짐
RESTORE = 1.6                # 원위치


def ease(x):
    x = max(0.0, min(1.0, x)); return x * x * (3 - 2 * x)


def ease_out(x):
    x = max(0.0, min(1.0, x)); return 1 - (1 - x) ** 3


def ease_back(x, s=1.4):
    x = max(0.0, min(1.0, x)) - 1; return 1 + x * x * ((s + 1) * x + s)


def bounce(x):
    x = max(0.0, min(1.0, x))
    n, d = 7.5625, 2.75
    if x < 1 / d: return n * x * x
    if x < 2 / d: x -= 1.5 / d; return n * x * x + 0.75
    if x < 2.5 / d: x -= 2.25 / d; return n * x * x + 0.9375
    x -= 2.625 / d; return n * x * x + 0.984375


IS_MAC = sys.platform == "darwin"


def here():
    if getattr(sys, "frozen", False):
        d = os.path.dirname(sys.executable)
        if IS_MAC and d.endswith(".app/Contents/MacOS"):
            return os.path.dirname(os.path.dirname(os.path.dirname(d)))
        return d
    return os.path.dirname(os.path.abspath(__file__))


def ffmpeg_exe():
    try:
        import imageio_ffmpeg
        return imageio_ffmpeg.get_ffmpeg_exe()
    except Exception:
        return "ffmpeg"


TAIL = b"BAMP4END"


def embedded_video():
    """exe 끝에 붙여 넣은 영상이 있으면 임시 파일로 꺼내기"""
    if not getattr(sys, "frozen", False):
        return None
    try:
        with open(sys.executable, "rb") as f:
            f.seek(-16, 2)
            tail = f.read(16)
            if tail[8:] != TAIL:
                return None
            n = int.from_bytes(tail[:8], "little")
            f.seek(-16 - n, 2)
            out = os.path.join(tempfile.gettempdir(), "badapple_embed_%d.mp4" % os.getpid())
            with open(out, "wb") as g:
                left = n
                while left > 0:
                    b = f.read(min(left, 1 << 20))
                    if not b:
                        break
                    g.write(b); left -= len(b)
            return out
    except Exception:
        return None


def find_video():
    env = os.environ.get("BA_VIDEO")
    if env and os.path.isfile(env):
        return env
    e = embedded_video()
    if e:
        return e
    for d in (here(), os.getcwd()):
        p = os.path.join(d, "badapple.mp4")
        if os.path.isfile(p):
            return p
    for d in (here(), os.getcwd()):
        c = sorted(glob.glob(os.path.join(d, "*.mp4")))
        if c:
            return c[0]
    if IS_MAC:
        home = os.path.expanduser("~")
        for pat in ("Downloads/badapple.mp4", "Downloads/*/badapple.mp4", "Downloads/*/*/badapple.mp4",
                    "Desktop/badapple.mp4", "Desktop/*/badapple.mp4", "Documents/*/badapple.mp4"):
            c = sorted(glob.glob(os.path.join(home, pat)))
            if c:
                return c[0]
        try:   # 못 찾으면 직접 고르기
            r = subprocess.run(["osascript", "-e", 'POSIX path of (choose file with prompt "badapple.mp4 파일을 골라 주세요")'],
                               capture_output=True, text=True, timeout=300)
            p = r.stdout.strip()
            if p and os.path.isfile(p):
                return p
        except Exception:
            pass
    return None


def say(msg):
    if IS_WIN:
        ctypes.windll.user32.MessageBoxW(None, msg, "Bad Apple", 0x40)
    elif IS_MAC:
        subprocess.run(["osascript", "-e", 'display dialog "%s" buttons {"확인"} with title "Bad Apple"' % msg.replace('"', "'")])
    else:
        print(msg)


# ---------------------------------------------------------------- 영상 읽기 (뒤에서)
class Video:
    def __init__(self, path):
        self.path = path
        self.frames = []          # (ROWS, COLS) bool  True = 검정 = 파일
        self.done = False
        self.wav = None
        self.dur = None
        ff = ffmpeg_exe()
        # 소리 먼저 (빠름)
        tmp = os.path.join(tempfile.gettempdir(), "badapple_%d.wav" % os.getpid())
        try:
            subprocess.run([ff, "-y", "-v", "error", "-i", path, "-vn", "-ac", "2", "-ar", "44100", tmp],
                           creationflags=NOWIN, check=True, stdin=subprocess.DEVNULL)
            self.wav = tmp
        except Exception:
            self.wav = None
        args = [ff, "-v", "error", "-i", path]
        if LIMIT > 0:
            args += ["-t", str(LIMIT)]
        args += ["-vf", f"fps={FPS_V},scale={COLS}:{ROWS}:flags=area,format=gray", "-f", "rawvideo", "-"]
        self.p = subprocess.Popen(args, stdout=subprocess.PIPE, stdin=subprocess.DEVNULL, creationflags=NOWIN)
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        n = COLS * ROWS
        while True:
            b = self.p.stdout.read(n)
            if not b or len(b) < n:
                break
            a = np.frombuffer(b, np.uint8).reshape(ROWS, COLS)
            self.frames.append(a < 128)
        self.done = True

    def wait_first(self, timeout=20):
        t0 = time.time()
        while not self.frames and not self.done and time.time() - t0 < timeout:
            time.sleep(0.02)
        return bool(self.frames)

    def length(self):
        return len(self.frames) / FPS_V

    def get(self, i):
        if not self.frames:
            return np.zeros((ROWS, COLS), bool)
        return self.frames[min(i, len(self.frames) - 1)]


# ---------------------------------------------------------------- 아이콘 모으기
def crop_icon(img):
    """아이콘+글자 → 아이콘 그림 부분만 (원래 크기 그대로)"""
    w, h = img.get_size()
    try:
        a = pygame.surfarray.array_alpha(img)          # (w, h)
        rows = (a > 40).any(axis=0)
        ys = np.nonzero(rows)[0]
        if len(ys):
            y0 = ys[0]; y1 = y0
            while y1 + 1 < h and rows[y1 + 1]:
                y1 += 1
            if y1 - y0 + 1 >= 12:
                xs = np.nonzero((a[:, y0:y1 + 1] > 40).any(axis=1))[0]
                r = pygame.Rect(xs[0], y0, xs[-1] - xs[0] + 1, y1 - y0 + 1)
                side = max(r.w, r.h)
                sq = pygame.Rect(0, 0, side, side); sq.center = r.center
                out = pygame.Surface((side, side), pygame.SRCALPHA)
                out.blit(img, (0, 0), sq)
                return out, sq.center
    except Exception:
        pass
    side = max(8, min(w, int(h * 0.62)))
    r = pygame.Rect((w - side) // 2, 1, side, side).clip(img.get_rect())
    return img.subsurface(r).copy(), r.center


def system_icons(limit=60):
    """내 컴퓨터 폴더(문서·다운로드·사진…)에 있는 파일들의 아이콘 (읽기만)"""
    if not IS_WIN:
        return []
    out = []
    try:
        from ctypes import wintypes as wt
        sh = ctypes.windll.shell32; u32 = ctypes.windll.user32; g32 = ctypes.windll.gdi32

        class SHFILEINFOW(ctypes.Structure):
            _fields_ = [("hIcon", ctypes.c_void_p), ("iIcon", ctypes.c_int), ("dwAttributes", wt.DWORD),
                        ("szDisplayName", wt.WCHAR * 260), ("szTypeName", wt.WCHAR * 80)]

        class BIH(ctypes.Structure):
            _fields_ = [("biSize", wt.DWORD), ("biWidth", ctypes.c_long), ("biHeight", ctypes.c_long),
                        ("biPlanes", wt.WORD), ("biBitCount", wt.WORD), ("biCompression", wt.DWORD),
                        ("biSizeImage", wt.DWORD), ("biXPelsPerMeter", ctypes.c_long), ("biYPelsPerMeter", ctypes.c_long),
                        ("biClrUsed", wt.DWORD), ("biClrImportant", wt.DWORD)]
        sh.SHGetFileInfoW.argtypes = [wt.LPCWSTR, wt.DWORD, ctypes.POINTER(SHFILEINFOW), wt.UINT, wt.UINT]
        sh.SHGetFileInfoW.restype = ctypes.c_size_t
        g32.CreateCompatibleDC.restype = ctypes.c_void_p; g32.CreateCompatibleDC.argtypes = [ctypes.c_void_p]
        g32.CreateDIBSection.restype = ctypes.c_void_p
        g32.CreateDIBSection.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_uint, ctypes.POINTER(ctypes.c_void_p), ctypes.c_void_p, wt.DWORD]
        g32.SelectObject.restype = ctypes.c_void_p; g32.SelectObject.argtypes = [ctypes.c_void_p, ctypes.c_void_p]
        g32.DeleteObject.argtypes = [ctypes.c_void_p]; g32.DeleteDC.argtypes = [ctypes.c_void_p]
        u32.DrawIconEx.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_int, ctypes.c_void_p, ctypes.c_int, ctypes.c_int, wt.UINT, ctypes.c_void_p, wt.UINT]
        u32.DestroyIcon.argtypes = [ctypes.c_void_p]

        home = os.path.expanduser("~")
        win = os.environ.get("WINDIR", r"C:\Windows")
        paths = []
        for d in ("Desktop", "Documents", "Downloads", "Pictures", "Music", "Videos", "OneDrive"):
            p = os.path.join(home, d)
            if os.path.isdir(p):
                try:
                    for i, n in enumerate(os.listdir(p)):
                        if i > 150: break
                        paths.append(os.path.join(p, n))
                except Exception:
                    pass
        for n in ("notepad.exe", "explorer.exe", "regedit.exe", r"System32\calc.exe", r"System32\cmd.exe",
                  r"System32\mspaint.exe", r"System32\taskmgr.exe", r"System32\control.exe"):
            paths.append(os.path.join(win, n))
        seen = set()
        S = 48
        for p in paths:
            ext = os.path.splitext(p)[1].lower()
            k = p.lower() if ext in (".exe", ".lnk", ".ico", ".url") or os.path.isdir(p) and len(seen) < 3 else ext or "dir"
            if os.path.isdir(p):
                k = "dir"
            if k in seen:
                continue
            seen.add(k)
            info = SHFILEINFOW()
            if not sh.SHGetFileInfoW(p, 0, ctypes.byref(info), ctypes.sizeof(info), 0x100) or not info.hIcon:
                continue
            dc = g32.CreateCompatibleDC(None)
            bi = BIH(ctypes.sizeof(BIH), S, -S, 1, 32, 0, 0, 0, 0, 0, 0)
            bits = ctypes.c_void_p()
            bm = g32.CreateDIBSection(dc, ctypes.byref(bi), 0, ctypes.byref(bits), None, 0)
            old = g32.SelectObject(dc, bm)
            u32.DrawIconEx(dc, 0, 0, info.hIcon, S, S, 0, None, 3)
            raw = ctypes.string_at(bits, S * S * 4)
            g32.SelectObject(dc, old); g32.DeleteObject(bm); g32.DeleteDC(dc); u32.DestroyIcon(info.hIcon)
            a = np.frombuffer(raw, np.uint8).reshape(S, S, 4).copy()
            rgba = a[..., [2, 1, 0, 3]].copy()
            if rgba[..., 3].max() == 0:
                rgba[..., 3] = np.where(rgba[..., :3].max(axis=2) > 0, 255, 0)
            if rgba[..., 3].mean() < 3:
                continue
            out.append(pygame.image.frombuffer(rgba.tobytes(), (S, S), "RGBA").convert_alpha())
            if len(out) >= limit:
                break
    except Exception:
        pass
    return out


def fallback_icons():
    """아이콘을 못 찾았을 때 쓰는 기본 파일 그림"""
    out = []
    cols = [(255, 214, 90), (90, 160, 255), (120, 210, 120), (240, 110, 110), (200, 200, 210)]
    for c in cols:
        s = pygame.Surface((48, 48), pygame.SRCALPHA)
        pygame.draw.polygon(s, (250, 250, 250), [(10, 4), (30, 4), (40, 14), (40, 44), (10, 44)])
        pygame.draw.polygon(s, (90, 90, 90), [(10, 4), (30, 4), (40, 14), (40, 44), (10, 44)], 2)
        pygame.draw.rect(s, c, (14, 24, 22, 14))
        out.append(s)
    return out


# ---------------------------------------------------------------- 아이콘 입자
def cell_key(r, c):
    return ((r >> 2) * 16 + (c >> 2)) * 16 + (r & 3) * 4 + (c & 3)


class Mosaic:
    LV = 6

    def __init__(self, W, H, Hv, pool, n_real, size):
        self.W, self.H = W, H
        cs = min(Hv / ROWS, W / COLS)
        self.cs = cs
        self.gx0 = (W - COLS * cs) / 2
        self.gy0 = (Hv - ROWS * cs) / 2
        self.ds = max(8, int(size))            # 바탕화면 아이콘 원래 크기 (겹쳐도 됨)
        N = COLS * ROWS
        self.N = N
        rnd = np.random.default_rng(7)
        self.img = np.where(np.arange(N) < n_real, np.arange(N) % max(1, len(pool)),
                            rnd.integers(0, len(pool), N))
        self.levels = []          # [pool][level] 이미지
        for im in pool:
            lv = []
            for k in range(1, self.LV + 1):
                s = max(2, int(self.ds * k / self.LV))
                lv.append(pygame.transform.smoothscale(im, (s, s)))
            self.levels.append(lv)
        self.x = np.zeros(N); self.y = np.zeros(N)
        self.tx = np.zeros(N); self.ty = np.zeros(N)
        self.s = np.zeros(N); self.ts = np.zeros(N)
        self.vx = np.zeros(N); self.vy = np.zeros(N)
        self.active = np.zeros(N, bool)
        self.cr = np.zeros(N, int); self.cc = np.zeros(N, int)
        self.owner = -np.ones((ROWS, COLS), int)
        self.speed = 16.0

    def cell_xy(self, r, c):
        return self.gx0 + (c + 0.5) * self.cs, self.gy0 + (r + 0.5) * self.cs

    def place(self, idx, r, c, pop=False):
        """입자들을 칸에 배정"""
        self.owner[r, c] = idx
        self.cr[idx] = r; self.cc[idx] = c
        x, y = self.cell_xy(r, c)
        self.tx[idx] = x; self.ty[idx] = y; self.ts[idx] = 1.0
        self.active[idx] = True
        if pop:
            self.x[idx] = x; self.y[idx] = y; self.s[idx] = 0.0

    def assign(self, M):
        own = self.owner
        lose = (own >= 0) & ~M
        freed = own[lose]
        own[lose] = -1
        nr, nc = np.nonzero(M & (own < 0))
        n = len(nr)
        if len(freed):
            freed = freed[np.argsort(cell_key(self.cr[freed], self.cc[freed]))]
        if n:
            o = np.argsort(cell_key(nr, nc)); nr, nc = nr[o], nc[o]
        f = len(freed)
        if f >= n:
            pick = np.linspace(0, f - 1, n).round().astype(int) if n else np.array([], int)
            use = freed[pick] if n else np.array([], int)
            rest = np.setdiff1d(freed, use)
            if n:
                self.place(use, nr, nc)
            self.ts[rest] = 0.0; self.active[rest] = False
        else:
            pick = np.linspace(0, n - 1, f).round().astype(int) if f else np.array([], int)
            if f:
                self.place(freed, nr[pick], nc[pick])
            mask = np.ones(n, bool); mask[pick] = False
            rr, cc = nr[mask], nc[mask]
            idle = np.nonzero(~self.active)[0]
            idle = idle[self.s[idle] < 0.05][:len(rr)] if len(idle) else idle
            if len(idle) < len(rr):              # 아직 사라지는 중인 것까지 사용
                more = np.nonzero(~self.active)[0]
                more = np.setdiff1d(more, idle)[:len(rr) - len(idle)]
                idle = np.concatenate([idle, more])
            k = min(len(idle), len(rr))
            if k:
                self.place(idle[:k], rr[:k], cc[:k], pop=True)

    def step(self, dt):
        a = min(1.0, dt * self.speed)
        self.x += (self.tx - self.x) * a
        self.y += (self.ty - self.y) * a
        self.s += (self.ts - self.s) * min(1.0, dt * 14)

    def physics(self, dt, g=2600):
        self.vy += g * dt
        self.x += self.vx * dt; self.y += self.vy * dt

    def draw(self, out, idx=None):
        if idx is None:
            idx = np.nonzero(self.s > 0.05)[0]
        if not len(idx):
            return
        lv = np.clip((self.s[idx] * self.LV).round().astype(int), 1, self.LV) - 1
        L = self.levels
        half = (lv + 1) * self.ds / self.LV / 2
        xs = (self.x[idx] - half).astype(int); ys = (self.y[idx] - half).astype(int)
        im = self.img[idx]
        out.blits([(L[a][b], (c, d)) for a, b, c, d in zip(im.tolist(), lv.tolist(), xs.tolist(), ys.tolist())], False)


def end_text_mask():
    """'The End' 글자를 칸 모양으로"""
    pygame.font.init()
    try:
        f = pygame.font.SysFont("arial,segoeui,dejavusans", 120, bold=True)
    except Exception:
        f = pygame.font.Font(None, 140)
    t = f.render("The End", True, (255, 255, 255))
    tw, th = t.get_size()
    C2, R2 = COLS // 2, ROWS // 2          # 아이콘이 커서 두 칸마다 하나씩
    gw = int(C2 * 0.9); gh = max(4, int(gw * th / tw))
    small = pygame.transform.smoothscale(t, (gw, gh))
    a = pygame.surfarray.array_alpha(small).T > 110
    M = np.zeros((ROWS, COLS), bool)
    r0 = (R2 - gh) // 2; c0 = (C2 - gw) // 2
    rr, cc = np.nonzero(a)
    M[(r0 + rr) * 2, (c0 + cc) * 2] = True
    return M


def mac_on_top(W, H):
    """맥: 메뉴 막대·Dock 위까지 덮는 창으로 올리기"""
    try:
        from AppKit import NSApplication, NSScreen
        app = NSApplication.sharedApplication()
        fr = NSScreen.mainScreen().frame()
        for w in app.windows():
            w.setLevel_(1000)                       # 화면보호기 높이
            w.setFrame_display_(fr, True)
            w.setHasShadow_(False)
            w.setCollectionBehavior_(1 << 0 | 1 << 8)  # 모든 공간에, 전체화면 위에도
            w.makeKeyAndOrderFront_(None)
        app.activateIgnoringOtherApps_(True)
    except Exception:
        pass


# ---------------------------------------------------------------- 메인
def main():
    vpath = find_video()
    if not vpath:
        say("badapple.mp4 파일을 이 exe와 같은 폴더에 넣어 주세요.")
        return
    video = Video(vpath)

    fake = os.environ.get("PEEL_FAKE_LAYOUT")
    if RECORD:
        os.environ.setdefault("SDL_VIDEODRIVER", "dummy")
    if fake and RECORD:
        j = json.load(open(fake))
        pygame.init()
        im = pygame.image.load(j.get("shot", j["desktop"]))
        W, H = im.get_size()
        mon = {"left": 0, "top": 0, "width": W, "height": H}
        screen = pygame.display.set_mode((W, H))
        shot = im.convert()
    else:
        import mss
        with (mss.MSS() if hasattr(mss, "MSS") else mss.mss()) as sct:
            mon = sct.monitors[1]
            g = sct.grab(mon)
        W, H = g.size
        pygame.mixer.pre_init(44100, -16, 2, 1024)
        pygame.init()
        if IS_MAC:          # 맥(레티나): 사진은 2배 픽셀 → 화면 점 크기로 맞추기
            gw, gh = W, H
            W, H = int(mon["width"]), int(mon["height"])
        screen = pygame.display.set_mode((W, H), pygame.NOFRAME)
        if IS_MAC:
            shot = pygame.transform.smoothscale(pygame.image.frombytes(g.rgb, (gw, gh), "RGB"), (W, H)).convert()
        else:
            shot = pygame.image.frombytes(g.rgb, (W, H), "RGB").convert()
        screen.blit(shot, (0, 0)); pygame.display.flip()
        if IS_MAC:
            mac_on_top(W, H)
    pygame.display.set_caption("Bad Apple")
    try:
        OWN["hwnd"] = pygame.display.get_wm_info().get("window")
    except Exception:
        pass
    if IS_WIN and not RECORD:
        try:
            hwnd = pygame.display.get_wm_info()["window"]
            ctypes.windll.user32.SetWindowPos(hwnd, -1, mon["left"], mon["top"], W, H, 0x0040)
            ctypes.windll.user32.SetForegroundWindow(hwnd)
        except Exception:
            pass

    sc = build_scene(shot, mon, W, H)
    wall = sc["wall"]
    icons = sc["icons"]                       # [(이미지, rect)]
    wins = sc["wins"]                         # 아래 창부터
    bar = sc["bar"]
    Hv = min([r[1] for _, r in bar if r[1] > H * 0.5] + [H])

    cc_ = [crop_icon(im) for im, r in icons]
    crops = [c for c, _ in cc_]
    pool = crops + system_icons()
    if not pool:
        pool = fallback_icons()
    k = len(icons)
    size = int(np.median([c.get_width() for c in crops])) if crops else 48
    size = max(24, min(96, size))
    mo = Mosaic(W, H, Hv, pool, k, size)
    cx, cy = W / 2, Hv / 2

    if not video.wait_first():
        say("영상을 읽지 못했어요: " + os.path.basename(vpath))
        return
    F0 = video.get(0)
    n_ball = int(max(F0.sum(), k, 260))
    n_ball = min(n_ball, mo.N)

    # 공 모양 위치 (해바라기 배치)
    def ball_pos(n, t, R):
        i = np.arange(n)
        r = R * np.sqrt((i + 0.5) / n)
        a = i * 2.399963 + t * 2.2 * (1.2 - r / max(R, 1))
        return cx + r * np.cos(a), cy + r * np.sin(a)

    def ball_R(n):
        return min(max(mo.cs, mo.ds * 0.55) * 0.5 * math.sqrt(n) * 1.05, Hv * 0.44)

    # 진짜 아이콘 시작 위치 (아이콘 그림 가운데)
    icon_c = []
    for (im, r), (cr, ctr) in zip(icons, cc_):
        icon_c.append((r[0] + ctr[0], r[1] + ctr[1]))

    # 창 떨어짐 준비
    rnd = random.Random(5)
    wfall = []
    for i, (im, r) in enumerate(wins):
        order = len(wins) - 1 - i           # 위 창부터 먼저
        wfall.append({"d": order * 0.16, "vx": rnd.uniform(-160, 160), "va": rnd.uniform(-40, 40),
                      "big": r[2] * r[3] > 1_400_000})
    T_WIN_E = (max([w["d"] for w in wfall]) if wfall else 0) + 1.4

    rec = None
    if RECORD:
        rec = subprocess.Popen([ffmpeg_exe(), "-y", "-v", "error", "-f", "rawvideo", "-pix_fmt", "rgb24",
                                "-s", f"{W}x{H}", "-r", "30", "-i", "-", "-c:v", "libx264", "-preset", "veryfast",
                                "-pix_fmt", "yuv420p", RECORD + ".video.mp4"], stdin=subprocess.PIPE)

    clock = pygame.time.Clock()
    t = 0.0
    last = time.perf_counter()
    music_on = False
    music_t0 = None
    vlen = None
    cur_f = -1
    burst_done = False
    end_state = None
    T_END = None
    textM = end_text_mask()
    bar_layer = bar

    def draw_bar(out):
        for im, r in bar_layer:
            out.blit(im, r[:2])

    def draw_wins_static(out):
        for im, r in wins:
            out.blit(im, r[:2])

    running = True
    while running:
        for e in pygame.event.get():
            if e.type == pygame.QUIT or (e.type == pygame.KEYDOWN and e.key == pygame.K_ESCAPE):
                running = False
        if RECORD:
            dt = 1 / 30
        else:
            now = time.perf_counter(); dt = min(0.05, now - last); last = now
        t += dt
        out = screen
        out.blit(wall, (0, 0))

        # ---------------- 1) 창 떨어짐 + 2) 아이콘 모임 + 3) 공 + 4) 퍼짐
        if t < T_VIDEO:
            # 아이콘
            if t < T_GATHER:
                for im, r in icons:
                    out.blit(im, r[:2])
            elif t < T_GATHER_E + 0.01:
                e = ease((t - T_GATHER) / (T_GATHER_E - T_GATHER))
                bx, by = ball_pos(max(k, 1), t, ball_R(max(k, 1)))
                for i, (im, r) in enumerate(icons):
                    sx, sy = icon_c[i]
                    # 나선으로 빨려 들어감
                    ang = (1 - e) * 2.6
                    px = sx + (bx[i] - sx) * e; py = sy + (by[i] - sy) * e
                    dx, dy = px - cx, py - cy
                    ca, sa = math.cos(ang * e), math.sin(ang * e)
                    px, py = cx + dx * ca - dy * sa, cy + dx * sa + dy * ca
                    side = crops[i].get_width()
                    f = 1 + (mo.ds / side - 1) * e
                    sz = max(2, int(side * f))
                    sm = crops[i] if sz == side else pygame.transform.smoothscale(crops[i], (sz, sz))
                    out.blit(sm, (px - sz / 2, py - sz / 2))
                # 글자(이름)는 제자리에서 흐려지며 사라짐
                la = int(255 * (1 - min(1.0, (t - T_GATHER) / 0.35)))
                if la > 0:
                    for i, (im, r) in enumerate(icons):
                        ctr = cc_[i][1]; side = crops[i].get_width()
                        y0 = int(ctr[1] + side / 2)
                        if y0 < im.get_height():
                            lab = im.subsurface(pygame.Rect(0, y0, im.get_width(), im.get_height() - y0)).copy()
                            lab.set_alpha(la)
                            out.blit(lab, (r[0], r[1] + y0))
                if t >= T_GATHER_E:
                    mo.x[:k], mo.y[:k] = bx, by
            else:
                if t < T_BURST:
                    gk = ease((t - T_GATHER_E) / (T_GROW_E - T_GATHER_E))
                    n = int(k + (n_ball - k) * gk)
                    R = ball_R(max(n, 1))
                    if t > T_SQUEEZE:
                        R *= 1 - 0.16 * ease((t - T_SQUEEZE) / (T_BURST - T_SQUEEZE))
                    bx, by = ball_pos(max(n, 1), t, R)
                    mo.x[:n], mo.y[:n] = bx, by
                    grow = np.zeros(mo.N); grow[:n] = 1.0
                    newb = (mo.s < 1) & (grow > 0)
                    mo.s[newb] = np.minimum(1, mo.s[newb] + dt * 6)
                    if k:
                        mo.s[:k] = 1
                    mo.draw(out, np.arange(n))
                else:
                    if not burst_done:
                        burst_done = True
                        # 공 → 첫 장면: 가운데에서 먼 칸일수록 바깥 입자
                        fr, fc = np.nonzero(F0)
                        px, py = mo.cell_xy(fr, fc)
                        o = np.argsort(np.hypot(px - cx, py - cy))
                        fr, fc = fr[o], fc[o]
                        m = min(len(fr), n_ball)
                        idx = np.arange(m)
                        mo.place(idx, fr[:m], fc[:m])
                        mo.s[:n_ball] = 1
                        rest = np.arange(m, n_ball)
                        if len(rest):          # 남는 건 바깥으로 날아가며 작아짐
                            ang = np.arctan2(mo.y[rest] - cy, mo.x[rest] - cx)
                            mo.tx[rest] = cx + np.cos(ang) * W; mo.ty[rest] = cy + np.sin(ang) * W
                            mo.ts[rest] = 0
                        mo.speed = 7.0
                        cur_f = 0
                    mo.speed = 7.0 + 30 * ease((t - T_BURST) / (T_VIDEO - T_BURST))
                    mo.step(dt)
                    mo.draw(out)
            # 창
            for i, (im, r) in enumerate(wins):
                w = wfall[i]
                u = t - T_FALL - w["d"]
                if u <= 0:
                    out.blit(im, r[:2]); continue
                y = r[1] + 0.5 * 2600 * u * u - 120 * u
                x = r[0] + w["vx"] * u
                if y > H + 40:
                    continue
                if w["big"]:
                    out.blit(im, (x, y))
                else:
                    ri = pygame.transform.rotate(im, w["va"] * u)
                    out.blit(ri, (x + r[2] / 2 - ri.get_width() / 2, y + r[3] / 2 - ri.get_height() / 2))

        # ---------------- 5) 영상
        elif T_END is None:
            if not music_on:
                music_on = True
                music_t0 = t
                if video.wav and not RECORD:
                    try:
                        pygame.mixer.music.load(video.wav)
                        pygame.mixer.music.play()
                    except Exception:
                        pass
                mo.speed = 38.0
            vt = t - music_t0
            if not RECORD and video.wav:
                p = pygame.mixer.music.get_pos()
                if p > 0:
                    vt = p / 1000.0
            fi = int(vt * FPS_V)
            if video.done and fi >= len(video.frames):
                T_END = t
                # 끝: 글자 칸 정하기, 나머지는 떨어짐
                tr, tc = np.nonzero(textM)
                act = np.nonzero(mo.active & (mo.s > 0.3))[0]
                if len(act) < len(tr):
                    extra = np.nonzero(~mo.active)[0][:len(tr) - len(act)]
                    mo.x[extra] = cx; mo.y[extra] = -50; mo.s[extra] = 1
                    act = np.concatenate([act, extra])
                # 글자 칸과 가까운 입자를 고르기 (위치 순 정렬 매칭)
                key_a = np.argsort(mo.x[act] * 3 + mo.y[act])
                sel = act[key_a][np.linspace(0, len(act) - 1, len(tr)).round().astype(int)]
                key_t = np.argsort(tc * 3 * mo.cs + tr * mo.cs)
                mo.owner[:] = -1
                mo.active[:] = False
                txt_idx = sel
                mo.place(sel, tr[key_t], tc[key_t])
                fall = np.setdiff1d(np.nonzero(mo.s > 0.05)[0], sel)
                mo.vx[fall] = np.random.default_rng(3).uniform(-260, 260, len(fall))
                mo.vy[fall] = np.random.default_rng(4).uniform(-500, -50, len(fall))
                end_state = {"text": txt_idx, "fall": fall}
                mo.speed = 4.5
            else:
                if fi != cur_f:
                    cur_f = fi
                    mo.assign(video.get(fi))
                mo.step(dt)
                mo.draw(out)

        # ---------------- 6) 끝: 떨어짐 → The End → 떨어짐 → 7) 원위치
        if T_END is not None:
            u = t - T_END
            tx_i, fl = end_state["text"], end_state["fall"]
            if u < END_FALL + END_HOLD:
                # 떨어지는 입자
                mo.vy[fl] += 2600 * dt
                mo.x[fl] += mo.vx[fl] * dt; mo.y[fl] += mo.vy[fl] * dt
                vis = fl[mo.y[fl] < H + 60]
                mo.draw(out, vis)
                # 글자 입자
                a = min(1.0, dt * (3.0 + 8 * ease(u / END_FALL)))
                mo.x[tx_i] += (mo.tx[tx_i] - mo.x[tx_i]) * a
                mo.y[tx_i] += (mo.ty[tx_i] - mo.y[tx_i]) * a
                mo.s[tx_i] = 1
                mo.draw(out, tx_i)
            elif u < END_FALL + END_HOLD + END_DROP:
                if "drop" not in end_state:
                    end_state["drop"] = True
                    g = np.random.default_rng(9)
                    mo.vx[tx_i] = g.uniform(-120, 120, len(tx_i))
                    mo.vy[tx_i] = g.uniform(-420, -100, len(tx_i))
                    end_state["delay"] = (mo.cc[tx_i] / COLS) * 0.35
                uu = u - END_FALL - END_HOLD
                go = end_state["delay"] < uu
                ii = tx_i[go]
                mo.vy[ii] += 2600 * dt
                mo.x[ii] += mo.vx[ii] * dt; mo.y[ii] += mo.vy[ii] * dt
                mo.draw(out, tx_i[mo.y[tx_i] < H + 60])
            else:
                # 원위치: 아이콘은 위에서, 창은 옆에서
                v = u - END_FALL - END_HOLD - END_DROP
                for i, (im, r) in enumerate(icons):
                    d = (i % 12) * 0.05 + (r[0] / max(W, 1)) * 0.25
                    e = bounce((v - d) / 0.9)
                    if v - d <= 0:
                        continue
                    y0 = -r[3] - 40 - (i % 5) * 30
                    out.blit(im, (r[0], y0 + (r[1] - y0) * e))
                for i, (im, r) in enumerate(wins):
                    d = 0.25 + i * 0.12
                    e = ease_back((v - d) / 0.85, 1.1)
                    if v - d <= 0:
                        continue
                    left = (i % 2 == 0)
                    x0 = -r[2] - 30 if left else W + 30
                    out.blit(im, (x0 + (r[0] - x0) * e, r[1]))
                last_d = max([0.25 + i * 0.12 for i in range(len(wins))] + [0.85]) + 0.95
                if v > max(RESTORE, last_d) + 0.25:
                    running = False

        draw_bar(out)
        if rec:
            rec.stdin.write(pygame.image.tobytes(out, "RGB"))
        else:
            pygame.display.flip()
            clock.tick(60)

    if rec:
        rec.stdin.close(); rec.wait()
        with open(RECORD + ".json", "w") as f:
            json.dump({"music_start": music_t0}, f)
    try:
        pygame.mixer.music.stop()
    except Exception:
        pass
    pygame.quit()
    try:
        if video.wav and os.path.exists(video.wav):
            os.remove(video.wav)
        if "badapple_embed_" in vpath and os.path.exists(vpath):
            os.remove(vpath)
    except Exception:
        pass


if __name__ == "__main__":
    try:
        main()
    finally:
        os._exit(0)
