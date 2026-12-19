"""프나펑(Friday Night Funkin') 자동 매크로.

화살표 노트가 판정 화살표에 닿는 순간 그 방향 키를 눌러 준다 (롱노트는 꾹 누름).
F8 = 시작/정지
"""
import argparse
import json
import os
import socket
import sys
import threading
import time

import numpy as np

from fnf_engine import Engine, geometry

IS_WIN = sys.platform == "win32"
APP = "FNF 자동 매크로"

# ------------------------------------------------------------------ 윈도우 기본 설정
if IS_WIN:
    import ctypes
    from ctypes import wintypes
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(2)
    except Exception:
        try:
            ctypes.windll.user32.SetProcessDPIAware()
        except Exception:
            pass
    user32 = ctypes.WinDLL("user32", use_last_error=True)
    ULONG_PTR = ctypes.c_size_t

    class KEYBDINPUT(ctypes.Structure):
        _fields_ = [("wVk", wintypes.WORD), ("wScan", wintypes.WORD), ("dwFlags", wintypes.DWORD),
                    ("time", wintypes.DWORD), ("dwExtraInfo", ULONG_PTR)]

    class MOUSEINPUT(ctypes.Structure):
        _fields_ = [("dx", wintypes.LONG), ("dy", wintypes.LONG), ("mouseData", wintypes.DWORD),
                    ("dwFlags", wintypes.DWORD), ("time", wintypes.DWORD), ("dwExtraInfo", ULONG_PTR)]

    class HARDWAREINPUT(ctypes.Structure):
        _fields_ = [("uMsg", wintypes.DWORD), ("wParamL", wintypes.WORD), ("wParamH", wintypes.WORD)]

    class _U(ctypes.Union):
        _fields_ = [("ki", KEYBDINPUT), ("mi", MOUSEINPUT), ("hi", HARDWAREINPUT)]

    class INPUT(ctypes.Structure):
        _anonymous_ = ("u",)
        _fields_ = [("type", wintypes.DWORD), ("u", _U)]

    user32.SendInput.argtypes = (wintypes.UINT, ctypes.POINTER(INPUT), ctypes.c_int)
    user32.GetForegroundWindow.restype = wintypes.HWND
    user32.SetForegroundWindow.argtypes = (wintypes.HWND,)
    user32.IsWindowVisible.argtypes = (wintypes.HWND,)
    user32.IsIconic.argtypes = (wintypes.HWND,)
    user32.GetWindowThreadProcessId.argtypes = (wintypes.HWND, ctypes.POINTER(wintypes.DWORD))
    user32.GetWindowRect.argtypes = (wintypes.HWND, ctypes.POINTER(wintypes.RECT))

# 줄 순서: 왼쪽, 아래, 위, 오른쪽.  (가상키, 스캔코드, 확장키)
KEYSETS = {
    "arrows": [(0x25, 0x4B, True), (0x28, 0x50, True), (0x26, 0x48, True), (0x27, 0x4D, True)],
    "dfjk": [(0x44, 0x20, False), (0x46, 0x21, False), (0x4A, 0x24, False), (0x4B, 0x25, False)],
    "wasd": [(0x41, 0x1E, False), (0x53, 0x1F, False), (0x57, 0x11, False), (0x44, 0x20, False)],
}
KEYSET_NAMES = [("arrows", "← ↓ ↑ →"), ("dfjk", "D F J K"), ("wasd", "A S W D")]


class WinKeys:
    def __init__(self, keyset):
        self.keys = KEYSETS.get(keyset, KEYSETS["arrows"])

    def __call__(self, lane, down):
        vk, sc, ext = self.keys[lane]
        flags = (0x0001 if ext else 0) | (0 if down else 0x0002)
        inp = INPUT(type=1, ki=KEYBDINPUT(wVk=vk, wScan=sc, dwFlags=flags, time=0, dwExtraInfo=0))
        user32.SendInput(1, ctypes.byref(inp), ctypes.sizeof(INPUT))


def game_window_at(x, y):
    """(x, y) 를 덮는 맨 위 창 중 이 매크로가 아닌 것"""
    me = os.getpid()
    found = []
    pid = wintypes.DWORD()
    rect = wintypes.RECT()

    @ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
    def cb(h, _):
        if not user32.IsWindowVisible(h) or user32.IsIconic(h):
            return True
        user32.GetWindowThreadProcessId(h, ctypes.byref(pid))
        if pid.value == me:
            return True
        user32.GetWindowRect(h, ctypes.byref(rect))
        if rect.left <= x < rect.right and rect.top <= y < rect.bottom and rect.right - rect.left > 50:
            found.append(h)
            return False
        return True

    user32.EnumWindows(cb, 0)
    return found[0] if found else None


def focus_game(box):
    """판정 화살표 아래에 있는 창(게임)을 맨 앞으로 가져와 키가 게임으로 가게 함"""
    if not IS_WIN or not box:
        return False
    try:
        h = game_window_at(int((box[0] + box[2]) / 2), int((box[1] + box[3]) / 2))
        if not h:
            return False
        if h == user32.GetForegroundWindow():
            return True
        user32.keybd_event(0x12, 0, 0, 0)
        user32.keybd_event(0x12, 0, 2, 0)
        return bool(user32.SetForegroundWindow(h))
    except Exception:
        log_error("focus")
        return False


class UdpKeys:
    """시험용: 키 대신 UDP 로 보냄"""
    def __init__(self, port):
        self.s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.addr = ("127.0.0.1", port)

    def __call__(self, lane, down):
        self.s.sendto(f"{lane},{1 if down else 0}".encode(), self.addr)


def base_dir():
    if getattr(sys, "frozen", False):
        return os.path.dirname(sys.executable)
    return os.path.dirname(os.path.abspath(__file__))


def log_error(where):
    import traceback
    msg = f"[{time.strftime('%Y-%m-%d %H:%M:%S')}] {where}\n{traceback.format_exc()}\n"
    try:
        with open(os.path.join(base_dir(), "fnf_macro_log.txt"), "a", encoding="utf-8") as f:
            f.write(msg)
    except Exception:
        pass
    return msg


def res_path(name):
    root = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(root, name)


def sens_to_thr(sens):
    sens = max(1, min(10, int(sens)))
    return 0.70 - 0.05 * (sens - 1), 160 - 10 * (sens - 1)


def make_mss():
    import mss
    try:
        import mss.windows.gdi as gdi   # 마우스 깜빡임·느려짐 방지
        gdi.CAPTUREBLT = 0
    except Exception:
        try:
            import mss.windows as mw
            mw.CAPTUREBLT = 0
        except Exception:
            pass
    return mss.mss()


def black_ratio(a):
    a = np.asarray(a).reshape(-1, a.shape[-1] if a.ndim == 3 else 4)
    return float((a[:, :3].max(axis=1) == 0).mean()) if len(a) else 1.0


class Capture:
    """화면 읽기. 기본은 GDI(BitBlt), 까맣게 찍히는 컴퓨터면 DXGI(데스크톱 복제)로 바꿈."""

    def __init__(self, mode="auto"):
        self.sct = make_mss()
        self.mon = self.sct.monitors[1]
        self.cam = None
        self.kind = "gdi"
        self.err = ""
        # 기본: DXGI(빠르고 까만 화면 문제 없음) → 안 되면 GDI
        if mode in ("auto", "dxgi") and IS_WIN and self._try_dxgi():
            self.kind = "dxgi"
        elif mode != "gdi" and self._gdi_black():
            self.kind = "black"

    def _gdi_black(self):
        try:
            shot = self.sct.grab(self.mon)
            a = np.frombuffer(shot.raw, np.uint8).reshape(shot.height, shot.width, 4)[::4, ::4]
            return black_ratio(a) > 0.95
        except Exception:
            return True

    def _try_dxgi(self):
        try:
            import dxcam
            self.cam = dxcam.create(output_color="BGRA", processor_backend="numpy")
            f = None
            for _ in range(15):
                f = self.cam.grab()
                if f is not None:
                    break
                time.sleep(0.05)
            if f is not None and black_ratio(f[::4, ::4]) > 0.95:
                self.err = "dxgi black"
                self.cam = None
                return False
            return True
        except Exception as e:
            self.err = repr(e)[:200]
            self.cam = None
            return False

    def grab(self, region):
        """새 화면이 없으면 None"""
        if self.cam is not None:
            l = region["left"] - self.mon["left"]
            t = region["top"] - self.mon["top"]
            try:
                return self.cam.grab(region=(l, t, l + region["width"], t + region["height"]))
            except Exception:
                self.err = log_error("dxgi grab")[-200:]
                self.cam = None
                self.kind = "gdi"
        shot = self.sct.grab(region)
        return np.frombuffer(shot.raw, np.uint8).reshape(shot.height, shot.width, 4)

    def full(self):
        """주 모니터 전체 사진 (PIL)"""
        from PIL import Image
        if self.cam is not None:
            f = None
            for _ in range(10):
                f = self.cam.grab(new_frame_only=False)
                if f is not None:
                    break
                time.sleep(0.05)
            if f is not None:
                return Image.fromarray(np.ascontiguousarray(f[..., 2::-1]))
        shot = self.sct.grab(self.mon)
        return Image.frombytes("RGB", shot.size, bytes(shot.raw), "raw", "BGRX")

    def close(self):
        try:
            self.sct.close()
        except Exception:
            pass


CAP_NAMES = {"gdi": "정상(GDI)", "dxgi": "정상", "black": "까맣게 찍힘 ✕"}


# ------------------------------------------------------------------ 엔진 스레드
def engine_loop(cfg, stop, shared, sender):
    if IS_WIN:
        try:
            ctypes.windll.winmm.timeBeginPeriod(1)
            ctypes.windll.kernel32.SetThreadPriority(ctypes.windll.kernel32.GetCurrentThread(), 2)
        except Exception:
            pass
    try:
        _engine_loop(cfg, stop, shared, sender)
    except Exception:
        shared["error"] = log_error("engine")
        shared["running"] = False


def _engine_loop(cfg, stop, shared, sender):
    pc = time.perf_counter
    cap_obj = Capture(cfg.get("cap", "auto"))
    shared.update(cap=cap_obj.kind, cap_err=cap_obj.err)
    mon = cap_obj.sct.monitors[0]
    screen = (mon["left"], mon["top"], mon["width"], mon["height"])
    region, lw, pa, s0, s1 = geometry(cfg["box"], cfg["scroll"], screen)
    sat, val = sens_to_thr(cfg.get("sens", 6))
    eng = Engine(lw, pa, s0, s1, offset=cfg.get("fine", 0) / 1000.0,
                 auto_offset=cfg.get("auto_off", -25) / 1000.0, sat=sat, val=val)
    down = cfg["scroll"] == "down"
    held = [False] * 4
    presses = 0
    cap = 0.004
    last_pub = pc()
    loops = 0
    arr = None
    try:
        while not stop.is_set():
            now = pc()
            for ln, d in eng.due_events(now):
                sender(ln, d)
                held[ln] = d
                presses += d
            nxt = eng.next_event_time()
            if nxt is not None and nxt - now < cap * 1.3:
                while pc() < nxt:
                    pass
                for ln, d in eng.due_events(pc()):
                    sender(ln, d)
                    held[ln] = d
                    presses += d
            t0 = pc()
            img = cap_obj.grab(region)
            t1 = pc()
            cap = cap * 0.9 + (t1 - t0) * 0.1
            loops += 1
            if img is not None:
                arr = img[::-1] if down else img
                eng.process(arr, (t0 + t1) / 2)
            else:
                time.sleep(0.0005)
            if t1 - last_pub > 0.12:
                shared.update(v=eng.v or 0, notes=presses, seen=eng.notes, held=list(held),
                              auto_off=round(eng.auto_offset * 1000), err=eng.timing_ms(), ncal=len(eng.cal),
                              fps=round(loops / (t1 - last_pub)), frames=eng.frames,
                              strip=None if arr is None else (arr[::-1] if down else arr).copy(),
                              sat=sat, val=val)
                last_pub = t1
                loops = 0
    finally:
        for ln, d in eng.release_all():
            sender(ln, d)
        shared.update(held=[False] * 4, running=False)
        cap_obj.close()


# ------------------------------------------------------------------ 시험용 자동 모드
def run_auto(a):
    try:
        _run_auto(a)
    except Exception:
        msg = log_error("auto")
        if a.stats:
            with open(a.stats, "w") as f:
                json.dump({"error": msg}, f)


def _run_auto(a):
    with open(a.auto, encoding="utf-8") as f:
        info = json.load(f)
    cfg = {"box": info["box"], "scroll": a.scroll or info.get("scroll", "up"),
           "fine": a.offset, "auto_off": a.auto_off, "sens": a.sens, "cap": a.cap}
    sender = UdpKeys(a.udp) if a.udp else WinKeys(a.keys)
    if not a.udp:
        focus_game(cfg["box"])
    stop = threading.Event()
    shared = {}
    th = threading.Thread(target=engine_loop, args=(cfg, stop, shared, sender), daemon=True)
    th.start()
    time.sleep(a.seconds)
    stop.set()
    th.join(3)
    out = {k: shared.get(k) for k in ("v", "notes", "seen", "fps", "frames", "cap", "cap_err", "error",
                                      "auto_off", "err", "ncal")}
    if sys.stdout:
        print(json.dumps(out))
    if a.stats:
        with open(a.stats, "w") as f:
            json.dump(out, f)


# ------------------------------------------------------------------ 화면 (GUI)
BG = "#0E0E0E"
CARD = "#1A1A1A"
YEL = "#FFD400"
WHITE = "#FFFFFF"
GREY = "#9A9A9A"
FONT = "Malgun Gothic"


class App:
    def __init__(self):
        import tkinter as tk
        self.tk = tk
        self.root = tk.Tk()
        self.root.title(APP)
        self.root.configure(bg=BG)
        self.root.resizable(False, False)
        try:
            self.root.iconbitmap(res_path("icon.ico"))
        except Exception:
            pass
        self.cfg_path = os.path.join(base_dir(), "fnf_macro_settings.json")
        self.cfg = {"box": None, "scroll": "up", "keys": "arrows", "fine": 0, "auto_off": -25, "sens": 6}
        try:
            with open(self.cfg_path, encoding="utf-8") as f:
                self.cfg.update(json.load(f))
        except Exception:
            pass
        self.stop = None
        self.thread = None
        self.shared = {}
        self.capt = None
        self._build()
        self._hotkey_thread()
        self.root.after(200, self._tick)

    # ---------------- 화면 구성
    def _build(self):
        tk = self.tk
        r = self.root
        tk.Label(r, text="FNF 자동 매크로", bg=BG, fg=YEL, font=(FONT, 16, "bold")).pack(pady=(14, 0))
        self.state = tk.Label(r, text="대기 중", bg=BG, fg=GREY, font=(FONT, 10))
        self.state.pack()

        self.btn_pick = tk.Button(r, text="①  화살표 위치 지정", command=self.pick, bg=WHITE, fg="#000",
                                  activebackground=YEL, relief="flat", font=(FONT, 11, "bold"), width=26, pady=6)
        self.btn_pick.pack(pady=(12, 6))

        self.cv = tk.Canvas(r, width=320, height=190, bg=CARD, highlightthickness=1, highlightbackground="#333")
        self.cv.pack(pady=4)

        card = tk.Frame(r, bg=CARD)
        card.pack(fill="x", padx=16, pady=8)

        def row(label):
            f = tk.Frame(card, bg=CARD)
            f.pack(fill="x", padx=10, pady=5)
            tk.Label(f, text=label, bg=CARD, fg=WHITE, font=(FONT, 10), width=8, anchor="w").pack(side="left")
            return f

        f = row("스크롤")
        self.v_scroll = tk.StringVar(value=self.cfg["scroll"])
        for val, txt in (("up", "업 (위에 판정)"), ("down", "다운 (아래에 판정)")):
            tk.Radiobutton(f, text=txt, value=val, variable=self.v_scroll, command=self.save, bg=CARD, fg=WHITE,
                           selectcolor="#000", activebackground=CARD, activeforeground=YEL,
                           font=(FONT, 9)).pack(side="left")
        f = row("키")
        self.v_keys = tk.StringVar(value=self.cfg["keys"])
        for val, txt in KEYSET_NAMES:
            tk.Radiobutton(f, text=txt, value=val, variable=self.v_keys, command=self.save, bg=CARD, fg=WHITE,
                           selectcolor="#000", activebackground=CARD, activeforeground=YEL,
                           font=(FONT, 9)).pack(side="left")
        f = row("타이밍")
        self.v_off = tk.IntVar(value=self.cfg.get("fine", 0))
        tk.Scale(f, from_=-80, to=80, orient="horizontal", variable=self.v_off, command=lambda _: self.save(),
                 bg=CARD, fg=WHITE, troughcolor="#333", highlightthickness=0, activebackground=YEL,
                 length=190, font=(FONT, 8)).pack(side="left")
        tk.Label(f, text="ms", bg=CARD, fg=GREY, font=(FONT, 8)).pack(side="left")
        f = row("색 감도")
        self.v_sens = tk.IntVar(value=self.cfg["sens"])
        tk.Scale(f, from_=1, to=10, orient="horizontal", variable=self.v_sens, command=lambda _: self.save(),
                 bg=CARD, fg=WHITE, troughcolor="#333", highlightthickness=0, activebackground=YEL,
                 length=190, font=(FONT, 8)).pack(side="left")

        self.btn_run = tk.Button(r, text="▶  시작  (F8)", command=self.toggle, bg=YEL, fg="#000",
                                 activebackground=WHITE, relief="flat", font=(FONT, 13, "bold"), width=22, pady=8)
        self.btn_run.pack(pady=(6, 4))
        self.btn_test = tk.Button(r, text="키 테스트 (3초 뒤 ← ↓ ↑ → 누름)", command=self.key_test, bg=CARD, fg=WHITE,
                                  activebackground=YEL, relief="flat", font=(FONT, 9), width=30)
        self.btn_test.pack(pady=(2, 4))
        self.info = tk.Label(r, text="", bg=BG, fg=GREY, font=(FONT, 9))
        self.info.pack()
        tk.Label(r, text="타이밍은 자동으로 맞춰져요 (미세 조절: 늦으면 ←, 빠르면 →)\n노트를 못 보면 색 감도 ↑, 아무 때나 누르면 색 감도 ↓",
                 bg=BG, fg="#666", font=(FONT, 8), justify="center").pack(pady=(2, 12))

    def save(self):
        self.cfg.update(scroll=self.v_scroll.get(), keys=self.v_keys.get(),
                        fine=int(self.v_off.get()), sens=int(self.v_sens.get()))
        self.cfg.pop("offset", None)
        try:
            with open(self.cfg_path, "w", encoding="utf-8") as f:
                json.dump(self.cfg, f, ensure_ascii=False)
        except Exception:
            pass

    # ---------------- 위치 지정 (전체 화면 캡처 위에서 드래그)
    def pick(self):
        if self.thread:
            self.toggle()
        self.root.withdraw()
        self.root.after(300, self._pick_overlay)

    def _pick_overlay(self):
        tk = self.tk
        from PIL import Image, ImageTk, ImageEnhance
        capt = self._capture()
        mon = capt.mon
        img = capt.full()
        dim = ImageEnhance.Brightness(img).enhance(0.55)
        top = tk.Toplevel(self.root)
        top.overrideredirect(True)
        top.geometry(f"{mon['width']}x{mon['height']}+{mon['left']}+{mon['top']}")
        top.attributes("-topmost", True)
        cv = tk.Canvas(top, width=mon["width"], height=mon["height"], highlightthickness=0, cursor="crosshair")
        cv.pack()
        ph_dim = ImageTk.PhotoImage(dim)
        cv.create_image(0, 0, image=ph_dim, anchor="nw")
        cv.create_rectangle(0, 0, mon["width"], 56, fill="#000", outline="")
        cv.create_text(mon["width"] // 2, 28, fill=YEL, font=(FONT, 16, "bold"),
                       text="내 쪽(오른쪽) 회색 화살표 4개를 딱 맞게 드래그하세요   ·   Esc = 취소")
        st = {"p": None, "rect": None, "crop": None}
        top._keep = (ph_dim,)

        def down(e):
            st["p"] = (e.x, e.y)

        def move(e):
            if not st["p"]:
                return
            x0, y0 = st["p"]
            a, b = sorted((x0, e.x)), sorted((y0, e.y))
            cv.delete("lane")
            if st["rect"]:
                cv.delete(st["rect"])
            if st["crop"]:
                cv.delete(st["crop"])
            if a[1] - a[0] > 2 and b[1] - b[0] > 2:
                ph = ImageTk.PhotoImage(img.crop((a[0], b[0], a[1], b[1])))
                top._crop = ph
                st["crop"] = cv.create_image(a[0], b[0], image=ph, anchor="nw")
            st["rect"] = cv.create_rectangle(a[0], b[0], a[1], b[1], outline=YEL, width=2)
            for k in (1, 2, 3):
                x = a[0] + (a[1] - a[0]) * k / 4
                cv.create_line(x, b[0], x, b[1], fill=YEL, dash=(3, 3), tags="lane")
            cv.tag_raise("lane")

        def up(e):
            if not st["p"]:
                return
            x0, y0 = st["p"]
            a, b = sorted((x0, e.x)), sorted((y0, e.y))
            close()
            if a[1] - a[0] >= 40 and b[1] - b[0] >= 10:
                self.cfg["box"] = [a[0] + mon["left"], b[0] + mon["top"], a[1] + mon["left"], b[1] + mon["top"]]
                self.save()

        def close(_=None):
            top.destroy()
            self.root.deiconify()

        cv.bind("<ButtonPress-1>", down)
        cv.bind("<B1-Motion>", move)
        cv.bind("<ButtonRelease-1>", up)
        top.bind("<Escape>", close)
        top.focus_force()

    # ---------------- 시작 / 정지
    def toggle(self):
        if self.thread:
            self.stop.set()
            self.thread.join(2)
            self.thread = None
            if self.shared.get("ncal", 0) >= 5:
                self.cfg["auto_off"] = self.shared.get("auto_off", self.cfg.get("auto_off", -25))
                self.save()
            self.btn_run.config(text="▶  시작  (F8)", bg=YEL)
            self.state.config(text="대기 중", fg=GREY)
            return
        if not self.cfg.get("box"):
            self.state.config(text="먼저 ① 화살표 위치를 지정하세요", fg=YEL)
            return
        self.save()
        sender = WinKeys(self.cfg["keys"]) if IS_WIN else (lambda ln, d: None)
        self.stop = threading.Event()
        self.shared = {"running": True}
        self.thread = threading.Thread(target=engine_loop, args=(dict(self.cfg), self.stop, self.shared, sender),
                                       daemon=True)
        self.thread.start()
        self.btn_run.config(text="■  정지  (F8)", bg=WHITE)
        ok = focus_game(self.cfg.get("box"))
        self.state.config(text="작동 중" if ok else "작동 중 — 게임 창을 클릭해 두세요", fg=YEL)

    def _capture(self):
        if self.capt is None:
            self.capt = Capture("auto")
        return self.capt

    def key_test(self):
        if not IS_WIN:
            return
        keys = WinKeys(self.v_keys.get())

        def run():
            for k in (3, 2, 1):
                self.root.after(0, lambda k=k: self.state.config(text=f"키 테스트 {k}…", fg=YEL))
                time.sleep(1)
            focus_game(self.cfg.get("box"))
            time.sleep(0.2)
            for ln in range(4):
                keys(ln, True)
                time.sleep(0.12)
                keys(ln, False)
                time.sleep(0.3)
            self.root.after(0, lambda: self.state.config(text="키 테스트 끝 — 게임에서 움직였나요?", fg=GREY))

        threading.Thread(target=run, daemon=True).start()

    def _hotkey_thread(self):
        if not IS_WIN:
            return

        def loop():
            prev = False
            while True:
                now = bool(user32.GetAsyncKeyState(0x77) & 0x8000)  # F8
                if now and not prev:
                    self.root.after(0, self.toggle)
                prev = now
                time.sleep(0.03)

        threading.Thread(target=loop, daemon=True).start()

    # ---------------- 미리보기
    def _tick(self):
        try:
            self._preview()
        except Exception:
            pass
        if self.thread:
            s = self.shared
            if s.get("running") is False:
                err = s.get("error")
                self.toggle()
                if err:
                    last = [x for x in err.strip().splitlines() if x.strip()][-1][:60]
                    self.state.config(text="오류: " + last, fg="#FF5050")
            v = s.get("v", 0)
            cap = CAP_NAMES.get(s.get("cap"), "확인 중")
            err = s.get("err")
            tm = f"자동 타이밍 {s.get('auto_off', 0):+d}ms" + (f" (오차 {err:+d})" if err is not None else " (맞추는 중)")
            self.info.config(text=f"화면 {cap} · 찾은 노트 {s.get('seen', 0)} · 누른 키 {s.get('notes', 0)} · {s.get('fps', 0)}회/초\n{tm}",
                             fg=("#FF5050" if s.get("cap") == "black" else GREY))
        self.root.after(120 if self.thread else 200, self._tick)

    def _preview(self):
        from PIL import Image, ImageTk
        cv = self.cv
        box = self.cfg.get("box")
        if not box:
            cv.delete("all")
            cv.create_text(160, 95, text="① 버튼으로 화살표 위치를 지정하세요", fill=GREY, font=(FONT, 10))
            return
        if self.thread:
            # 작동 중: 매크로가 보고 있는 띠 + 색으로 잡힌 곳(노랑)
            strip = self.shared.get("strip")
            if strip is None:
                return
            a = strip[..., :3]
            mx = a.max(axis=2).astype(np.int16)
            mn = a.min(axis=2).astype(np.int16)
            m = (mx >= self.shared.get("val", 110)) & ((mx - mn) * 100 >= int(self.shared.get("sat", 0.45) * 100) * mx)
            rgb = np.ascontiguousarray(a[..., 2::-1]).copy()
            rgb[m] = (255, 212, 0)
            img = Image.fromarray(rgb)
            sc = min(320 / img.width, 190 / img.height)
            img = img.resize((max(1, int(img.width * sc)), max(1, int(img.height * sc))))
            ox, oy = (320 - img.width) // 2, (190 - img.height) // 2
            self._ph = ImageTk.PhotoImage(img)
            cv.delete("all")
            cv.create_image(ox, oy, image=self._ph, anchor="nw")
            held = self.shared.get("held", [False] * 4)
            lw = img.width / 4
            for k in range(4):
                if held[k]:
                    cv.create_rectangle(ox + lw * k + 2, oy - 6 if oy >= 6 else 0, ox + lw * (k + 1) - 2,
                                        (oy if oy >= 6 else 6), fill=YEL, outline="")
                if k:
                    cv.create_line(ox + lw * k, oy, ox + lw * k, oy + img.height, fill=WHITE, dash=(2, 2))
            cv.create_text(160, 184, text="노란색 = 노트로 보이는 곳", fill=YEL, font=(FONT, 8))
            return
        capt = self._capture()
        mon = capt.sct.monitors[0]
        screen = (mon["left"], mon["top"], mon["width"], mon["height"])
        reg, lw, pa, s0, s1 = geometry(box, self.v_scroll.get(), screen)
        x0, y0 = box[0] - 8, min(box[1], reg["top"]) - 8
        x1, y1 = box[2] + 8, max(box[3], reg["top"] + reg["height"]) + 8
        pm = capt.mon
        x0, y0 = max(x0, pm["left"]), max(y0, pm["top"])
        x1, y1 = min(x1, pm["left"] + pm["width"]), min(y1, pm["top"] + pm["height"])
        f = capt.grab({"left": x0, "top": y0, "width": x1 - x0, "height": y1 - y0})
        if f is None:
            return
        img = Image.fromarray(np.ascontiguousarray(f[..., 2::-1]))
        sc = min(320 / img.width, 190 / img.height)
        img = img.resize((max(1, int(img.width * sc)), max(1, int(img.height * sc))))
        ox, oy = (320 - img.width) // 2, (190 - img.height) // 2
        self._ph = ImageTk.PhotoImage(img)
        cv.delete("all")
        cv.create_image(ox, oy, image=self._ph, anchor="nw")
        X = lambda x: ox + (x - x0) * sc
        Y = lambda y: oy + (y - y0) * sc
        cv.create_rectangle(X(reg["left"]), Y(reg["top"]), X(reg["left"] + reg["width"]),
                            Y(reg["top"] + reg["height"]), outline=WHITE, dash=(2, 3))
        cv.create_rectangle(X(box[0]), Y(box[1]), X(box[2]), Y(box[3]), outline=YEL, width=2)
        for k in range(1, 4):
            lx0 = box[0] + lw * k
            cv.create_line(X(lx0), Y(box[1]), X(lx0), Y(box[3]), fill=YEL, dash=(2, 2))
        if capt.kind == "black":
            cv.create_text(160, 95, text="화면이 까맣게 찍혀요", fill="#FF5050", font=(FONT, 11, "bold"))

    def run(self):
        self.root.mainloop()
        if self.stop:
            self.stop.set()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--auto", default="")
    ap.add_argument("--scroll", default="")
    ap.add_argument("--keys", default="arrows")
    ap.add_argument("--offset", type=float, default=0)
    ap.add_argument("--auto-off", dest="auto_off", type=float, default=-25)
    ap.add_argument("--sens", type=int, default=6)
    ap.add_argument("--seconds", type=float, default=30)
    ap.add_argument("--udp", type=int, default=0)
    ap.add_argument("--stats", default="")
    ap.add_argument("--cap", default="auto")
    a = ap.parse_args()
    if a.auto:
        run_auto(a)
    else:
        App().run()


if __name__ == "__main__":
    main()
