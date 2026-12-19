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


# ------------------------------------------------------------------ 엔진 스레드
def engine_loop(cfg, stop, shared, sender):
    if IS_WIN:
        try:
            ctypes.windll.winmm.timeBeginPeriod(1)
            ctypes.windll.kernel32.SetThreadPriority(ctypes.windll.kernel32.GetCurrentThread(), 2)
        except Exception:
            pass
    pc = time.perf_counter
    sct = make_mss()
    mon = sct.monitors[0]
    screen = (mon["left"], mon["top"], mon["width"], mon["height"])
    region, lw, s0, s1 = geometry(cfg["box"], cfg["scroll"], screen)
    sat, val = sens_to_thr(cfg.get("sens", 6))
    eng = Engine(lw, s0, s1, offset=cfg.get("offset", 0) / 1000.0, sat=sat, val=val)
    down = cfg["scroll"] == "down"
    held = [False] * 4
    presses = 0
    cap = 0.004
    last_pub = pc()
    loops = 0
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
            shot = sct.grab(region)
            t1 = pc()
            cap = cap * 0.9 + (t1 - t0) * 0.1
            arr = np.frombuffer(shot.raw, np.uint8).reshape(shot.height, shot.width, 4)
            if down:
                arr = arr[::-1]
            eng.process(arr, (t0 + t1) / 2)
            loops += 1
            if t1 - last_pub > 0.25:
                shared.update(v=eng.v or 0, notes=presses, held=list(held),
                              fps=round(loops / (t1 - last_pub)), frames=eng.frames)
                last_pub = t1
                loops = 0
    finally:
        for ln, d in eng.release_all():
            sender(ln, d)
        shared.update(held=[False] * 4, running=False)
        try:
            sct.close()
        except Exception:
            pass


# ------------------------------------------------------------------ 시험용 자동 모드
def run_auto(a):
    with open(a.auto, encoding="utf-8") as f:
        info = json.load(f)
    cfg = {"box": info["box"], "scroll": a.scroll or info.get("scroll", "up"),
           "offset": a.offset, "sens": a.sens}
    sender = UdpKeys(a.udp) if a.udp else WinKeys(a.keys)
    stop = threading.Event()
    shared = {}
    th = threading.Thread(target=engine_loop, args=(cfg, stop, shared, sender), daemon=True)
    th.start()
    time.sleep(a.seconds)
    stop.set()
    th.join(3)
    out = {k: shared.get(k) for k in ("v", "notes", "fps", "frames")}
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
        self.cfg = {"box": None, "scroll": "up", "keys": "arrows", "offset": -10, "sens": 6}
        try:
            with open(self.cfg_path, encoding="utf-8") as f:
                self.cfg.update(json.load(f))
        except Exception:
            pass
        self.stop = None
        self.thread = None
        self.shared = {}
        self.sct = None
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
        self.v_off = tk.IntVar(value=self.cfg["offset"])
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
        self.info = tk.Label(r, text="", bg=BG, fg=GREY, font=(FONT, 9))
        self.info.pack()
        tk.Label(r, text="타이밍: 늦게 치면 ← 왼쪽, 빨리 치면 → 오른쪽\n노트를 못 보면 색 감도 ↑, 아무 때나 누르면 색 감도 ↓",
                 bg=BG, fg="#666", font=(FONT, 8), justify="center").pack(pady=(2, 12))

    def save(self):
        self.cfg.update(scroll=self.v_scroll.get(), keys=self.v_keys.get(),
                        offset=int(self.v_off.get()), sens=int(self.v_sens.get()))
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
        sct = make_mss()
        mon = sct.monitors[1]
        shot = sct.grab(mon)
        sct.close()
        img = Image.frombytes("RGB", shot.size, bytes(shot.raw), "raw", "BGRX")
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
        self.state.config(text="작동 중 — 게임 창을 클릭해 두세요", fg=YEL)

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
                self.toggle()
            v = s.get("v", 0)
            self.info.config(text=f"노트 속도 {v:.0f}px/s   ·   누른 노트 {s.get('notes', 0)}   ·   감시 {s.get('fps', 0)}회/초")
        self.root.after(120 if self.thread else 200, self._tick)

    def _preview(self):
        from PIL import Image, ImageTk
        cv = self.cv
        box = self.cfg.get("box")
        cv.delete("all")
        if not box:
            cv.create_text(160, 95, text="① 버튼으로 화살표 위치를 지정하세요", fill=GREY, font=(FONT, 10))
            return
        if self.sct is None:
            self.sct = make_mss()
        mon = self.sct.monitors[0]
        screen = (mon["left"], mon["top"], mon["width"], mon["height"])
        reg, lw, s0, s1 = geometry(box, self.v_scroll.get(), screen)
        x0, y0 = box[0] - 8, min(box[1], reg["top"]) - 8
        x1, y1 = box[2] + 8, max(box[3], reg["top"] + reg["height"]) + 8
        x0, y0 = max(x0, mon["left"]), max(y0, mon["top"])
        x1, y1 = min(x1, mon["left"] + mon["width"]), min(y1, mon["top"] + mon["height"])
        shot = self.sct.grab({"left": x0, "top": y0, "width": x1 - x0, "height": y1 - y0})
        img = Image.frombytes("RGB", shot.size, bytes(shot.raw), "raw", "BGRX")
        sc = min(320 / img.width, 190 / img.height)
        img = img.resize((max(1, int(img.width * sc)), max(1, int(img.height * sc))))
        ox, oy = (320 - img.width) // 2, (190 - img.height) // 2
        self._ph = ImageTk.PhotoImage(img)
        cv.create_image(ox, oy, image=self._ph, anchor="nw")
        X = lambda x: ox + (x - x0) * sc
        Y = lambda y: oy + (y - y0) * sc
        cv.create_rectangle(X(reg["left"]), Y(reg["top"]), X(reg["left"] + reg["width"]),
                            Y(reg["top"] + reg["height"]), outline=WHITE, dash=(2, 3))
        cv.create_rectangle(X(box[0]), Y(box[1]), X(box[2]), Y(box[3]), outline=YEL, width=2)
        held = self.shared.get("held", [False] * 4) if self.thread else [False] * 4
        for k in range(4):
            lx0 = box[0] + lw * k
            if held[k]:
                cv.create_rectangle(X(lx0), Y(box[1]), X(lx0 + lw), Y(box[3]), outline="", fill=YEL, stipple="gray50")
            if k:
                cv.create_line(X(lx0), Y(box[1]), X(lx0), Y(box[3]), fill=YEL, dash=(2, 2))

    def run(self):
        self.root.mainloop()
        if self.stop:
            self.stop.set()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--auto", default="")
    ap.add_argument("--scroll", default="")
    ap.add_argument("--keys", default="arrows")
    ap.add_argument("--offset", type=float, default=-10)
    ap.add_argument("--sens", type=int, default=6)
    ap.add_argument("--seconds", type=float, default=30)
    ap.add_argument("--udp", type=int, default=0)
    ap.add_argument("--stats", default="")
    a = ap.parse_args()
    if a.auto:
        run_auto(a)
    else:
        App().run()


if __name__ == "__main__":
    main()
