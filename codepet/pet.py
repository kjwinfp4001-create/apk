"""pet.py - 코드 펫. 화면 위에 떠서 52Hz 1스테이지 만드는 법을 알려 주고 main.py를 검사한다."""
import ctypes
import json
import math
import os
import queue
import re
import shutil
import subprocess
import sys
import threading
import time
import tkinter as tk
from tkinter import filedialog, messagebox

import checker
from checker import josa
from steps import GROUPS, STEPS

WIN = sys.platform == "win32"
HERE = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
SAVE_DIR = os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~"), "CodePet")
SAVE = os.path.join(SAVE_DIR, "state.json")
NOWIN = 0x08000000 if WIN else 0
KEYC = "#ff00fe"        # 투명 처리되는 색

BG, PANEL, CODE, LINE = "#0b1a33", "#12264a", "#060f20", "#2b4a7d"
TEXT, DIM, TEAL, PURPLE = "#eaf4ff", "#9db4d6", "#4fd8cf", "#a99bff"
RED, GREEN, YELLOW = "#ff7a86", "#63e6a0", "#ffd166"

if WIN:
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(1)
    except Exception:
        pass


# ------------------------------------------------------------------ 바깥 프로그램 실행
def child_env(dummy=False):
    """exe 안에서 다른 파이썬을 켤 때 우리 쪽 설정이 섞이지 않게"""
    env = {k: v for k, v in os.environ.items() if not k.upper().startswith(("_PYI", "_MEI")) and k.upper() not in ("TCL_LIBRARY", "TK_LIBRARY", "PYTHONHOME")}
    mei = getattr(sys, "_MEIPASS", None)
    if mei:
        env["PATH"] = os.pathsep.join(p for p in env.get("PATH", "").split(os.pathsep) if not p.startswith(mei))
    env["PYTHONIOENCODING"] = "utf-8"
    env["PYGAME_HIDE_SUPPORT_PROMPT"] = "1"
    if dummy:
        env["SDL_VIDEODRIVER"] = env["SDL_AUDIODRIVER"] = "dummy"
    return env


def popen(cmd, dummy=False, **kw):
    if WIN and getattr(sys, "frozen", False):
        ctypes.windll.kernel32.SetDllDirectoryW(None)
    return subprocess.Popen(cmd, env=child_env(dummy), creationflags=NOWIN, stdin=subprocess.DEVNULL, **kw)


def ask_python(cmd, code, timeout=20):
    try:
        p = popen(cmd + ["-c", code], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        out, _ = p.communicate(timeout=timeout)
        return out.decode("utf-8", "replace").strip() if p.returncode == 0 else None
    except subprocess.TimeoutExpired:
        p.kill()
    except OSError:
        pass
    return None


def find_python(folder):
    """(파이썬 경로, pygame 있음?)  VS Code가 만든 .venv를 먼저 본다"""
    cands = []
    for v in (".venv", "venv"):
        p = os.path.join(folder or "", v, "Scripts" if WIN else "bin", "python.exe" if WIN else "python")
        if folder and os.path.exists(p):
            cands.append([p])
    if WIN:
        cands += [["python"], ["py", "-3"]]
        base = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Programs", "Python")
        if os.path.isdir(base):
            cands += [[os.path.join(base, d, "python.exe")] for d in sorted(os.listdir(base), reverse=True) if os.path.exists(os.path.join(base, d, "python.exe"))]
    else:
        cands += [["python3"], ["python"]]
    first = None
    for c in cands:
        exe = ask_python(c, "import sys;print(sys.executable)")
        if not exe:
            continue
        has = ask_python([exe], "import pygame;print('ok')")
        if has and has.endswith("ok"):
            return exe, True
        first = first or exe
    return first, False


def find_vscode():
    p = shutil.which("code")
    if p:
        return p
    for b in (os.environ.get("LOCALAPPDATA", "") + r"\Programs\Microsoft VS Code\bin\code.cmd", os.environ.get("ProgramFiles", "") + r"\Microsoft VS Code\bin\code.cmd"):
        if WIN and os.path.exists(b):
            return b
    return None


# ------------------------------------------------------------------ 화면 정보
def work_area(x, y, root):
    """(x, y)가 있는 모니터에서 작업표시줄을 뺀 자리"""
    if WIN:
        class RECT(ctypes.Structure):
            _fields_ = [(n, ctypes.c_long) for n in ("l", "t", "r", "b")]

        class MI(ctypes.Structure):
            _fields_ = [("size", ctypes.c_ulong), ("mon", RECT), ("work", RECT), ("flags", ctypes.c_ulong)]

        class PT(ctypes.Structure):
            _fields_ = [("x", ctypes.c_long), ("y", ctypes.c_long)]
        try:
            u = ctypes.windll.user32
            u.MonitorFromPoint.restype = ctypes.c_void_p
            u.MonitorFromPoint.argtypes = [PT, ctypes.c_ulong]
            u.GetMonitorInfoW.argtypes = [ctypes.c_void_p, ctypes.c_void_p]
            mi = MI()
            mi.size = ctypes.sizeof(MI)
            if u.GetMonitorInfoW(u.MonitorFromPoint(PT(int(x), int(y)), 2), ctypes.byref(mi)):
                w = mi.work
                return w.l, w.t, w.r, w.b
        except Exception:
            pass
    return 0, 0, root.winfo_screenwidth(), root.winfo_screenheight()


class Pet:
    def __init__(self):
        self.root = r = tk.Tk()
        r.withdraw()
        r.title("CodePet")
        self.S = float(os.environ.get("CODEPET_SCALE") or max(1.0, r.winfo_fpixels("1i") / 96))
        self.data = {"step": 0, "path": "", "x": None, "y": None, "done": [], "open": True}
        try:
            self.data.update(json.load(open(SAVE, encoding="utf-8")))
        except Exception:
            pass
        self.data["step"] = max(0, min(int(self.data["step"]), len(STEPS) + 1))
        self.fonts()
        self.q = queue.Queue()
        self.token = 0
        self.mtime = None
        self.issue = None
        self.count = 0               # 같은 곳에서 틀린 횟수
        self.status = "wait"         # wait / checking / bad / good
        self.tab = "learn"
        self.python, self.has_pygame = None, False
        self.prep_ready = False
        self.game = None
        self.vscode = find_vscode()
        self.make_pet()
        self.make_bubble()
        r.deiconify()
        self.look_python()
        self.enter_step(first=True)
        self.show_bubble(self.data["open"])
        self.animate()
        self.watch()
        self.pump()

    # ------------------------------------------------------------- 글꼴
    def fonts(self):
        S = self.S
        if WIN:
            try:
                ctypes.windll.gdi32.AddFontResourceExW(os.path.join(HERE, "assets", "pet.ttf"), 0x10, 0)
            except Exception:
                pass
        fam = set(self.root.tk.splitlist(self.root.tk.call("font", "families")))
        body = "Malgun Gothic" if "Malgun Gothic" in fam or WIN else "Noto Sans CJK KR"
        code = "Consolas" if "Consolas" in fam or WIN else "Noto Sans Mono CJK KR"
        pix = next((f for f in sorted(fam) if f.startswith("Galmuri11")), body)
        px = lambda n: -int(round(n * S))
        self.f_title = (pix, -12 * max(2, int(round(2 * S))))
        self.f_body = (body, px(14))
        self.f_bold = (body, px(14), "bold")
        self.f_small = (body, px(12))
        self.f_code = (code, px(13))

    def px(self, n):
        return int(round(n * self.S))

    # ------------------------------------------------------------- 돌고래
    def make_pet(self):
        r = self.root
        r.overrideredirect(True)
        r.attributes("-topmost", True)
        z = max(2, int(round(3 * self.S)))
        self.frames = {}
        for m in ("swim", "happy", "sad", "shock"):
            right = [tk.PhotoImage(file=os.path.join(HERE, "assets", f"{m}{i}.png")).zoom(z) for i in range(8)]
            self.frames[m] = {"right": right, "left": [i.subsample(-1, 1) for i in right]}
        w, h = self.frames["swim"]["right"][0].width(), self.frames["swim"]["right"][0].height()
        self.pw, self.ph = w, h + z * 14
        r.configure(bg=KEYC)
        if WIN:
            r.attributes("-transparentcolor", KEYC)
        self.cv = tk.Canvas(r, width=self.pw, height=self.ph, bg=KEYC, highlightthickness=0, bd=0, cursor="hand2")
        self.cv.pack()
        self.z = z
        self.img = self.cv.create_image(0, z * 10, anchor="nw")
        self.mood, self.mood_until, self.face, self.t = "swim", 0, "right", 0
        x, y = self.data["x"], self.data["y"]
        if x is None:
            l, t, rr, b = work_area(0, 0, r)
            x, y = rr - self.pw - self.px(24), b - self.ph - self.px(16)
        x, y = self.clamp(x, y)
        r.geometry(f"{self.pw}x{self.ph}+{x}+{y}")
        self.data["x"], self.data["y"] = x, y
        self.drag = None
        self.cv.bind("<Button-1>", self.press)
        self.cv.bind("<B1-Motion>", self.move)
        self.cv.bind("<ButtonRelease-1>", self.release)
        self.cv.bind("<Button-3>", self.menu)

    def clamp(self, x, y):
        l, t, r, b = work_area(x + self.pw // 2, y + self.ph // 2, self.root)
        return int(max(l, min(x, r - self.pw))), int(max(t, min(y, b - self.ph)))

    def press(self, e):
        self.drag = [e.x_root, e.y_root, self.data["x"], self.data["y"], False]

    def move(self, e):
        if not self.drag:
            return
        dx, dy = e.x_root - self.drag[0], e.y_root - self.drag[1]
        if abs(dx) + abs(dy) > self.px(5):
            self.drag[4] = True
        if self.drag[4]:
            self.data["x"], self.data["y"] = self.drag[2] + dx, self.drag[3] + dy
            self.root.geometry(f"+{self.data['x']}+{self.data['y']}")
            if self.data["open"]:
                self.place()

    def release(self, e):
        if self.drag and not self.drag[4]:
            self.show_bubble(not self.data["open"])
        elif self.drag:
            self.data["x"], self.data["y"] = self.clamp(self.data["x"], self.data["y"])
            self.root.geometry(f"+{self.data['x']}+{self.data['y']}")
            self.place()
        self.drag = None
        self.save()

    def feel(self, mood, sec):
        self.mood, self.mood_until = mood, time.time() + sec

    def animate(self):
        self.t += 1
        if self.mood_until and time.time() > self.mood_until:
            self.mood, self.mood_until = ("sad" if self.status == "bad" else "swim"), 0
        fast = 2 if self.mood == "happy" else 1
        fr = self.frames[self.mood][self.face]
        self.cv.itemconfigure(self.img, image=fr[self.t * fast % 8])
        bob = math.sin(self.t / 5) * 1.5 * self.z if self.mood != "happy" else -abs(math.sin(self.t / 2.5)) * 7 * self.z + 2 * self.z
        self.cv.coords(self.img, 0, int(round((self.z * 11 + bob) / self.z)) * self.z)
        self.mark()
        self.root.after(110, self.animate)

    def mark(self):
        """머리 위 표시: 틀리면 느낌표, 통과면 체크, 검사 중이면 점 3개"""
        c, z = self.cv, self.z
        c.delete("mark")
        if self.status not in ("bad", "good", "checking"):
            return
        x0 = self.pw - z * 14 if self.face == "right" else z * 5
        shapes = {"bad": ["011", "011", "011", "011", "000", "011"], "good": ["000001", "000011", "100110", "111100", "011000"],
                  "checking": ["11011011", "11011011"]}[self.status]
        col = {"bad": RED, "good": GREEN, "checking": YELLOW}[self.status]
        if self.status == "checking" and self.t % 6 < 2:
            return
        for pas in (0, 1):
            for j, row in enumerate(shapes):
                for i, ch in enumerate(row):
                    if ch == "1":
                        x, y = x0 + i * z, z + j * z
                        if pas == 0:
                            c.create_rectangle(x - z, y - z, x + 2 * z, y + 2 * z, fill="#0a1226", width=0, tags="mark")
                        else:
                            c.create_rectangle(x, y, x + z, y + z, fill=col, width=0, tags="mark")

    # ------------------------------------------------------------- 말풍선
    def make_bubble(self):
        b = self.b = tk.Toplevel(self.root)
        b.withdraw()
        b.overrideredirect(True)
        b.attributes("-topmost", True)
        b.configure(bg="#050b18")
        self.bw = self.px(560)
        outer = tk.Frame(b, bg=TEAL)
        outer.pack(fill="both", expand=True, padx=self.px(3), pady=self.px(3))
        inn = tk.Frame(outer, bg=BG)
        inn.pack(fill="both", expand=True, padx=self.px(3), pady=self.px(3))
        self.inn = inn
        p = self.px(14)
        head = tk.Frame(inn, bg=BG)
        head.pack(fill="x", padx=p, pady=(self.px(10), 0))
        self.l_group = tk.Label(head, bg=BG, fg=TEAL, font=self.f_small, anchor="w")
        self.l_group.pack(side="left")
        self.l_num = tk.Label(head, bg=BG, fg=DIM, font=self.f_small, anchor="e")
        self.l_num.pack(side="right")
        self.l_title = tk.Label(inn, bg=BG, fg=TEXT, font=self.f_title, anchor="w")
        self.l_title.pack(fill="x", padx=p, pady=(self.px(2), self.px(6)))
        self.bar = tk.Canvas(inn, height=self.px(8), bg=CODE, highlightthickness=0, bd=0)
        self.bar.pack(fill="x", padx=p)
        tabs = tk.Frame(inn, bg=BG)
        tabs.pack(fill="x", padx=p, pady=(self.px(10), 0))
        self.tabs = {}
        for k, t in (("learn", "설명"), ("done", "확인·커밋")):
            l = tk.Label(tabs, text=t, font=self.f_bold, padx=self.px(12), pady=self.px(4), cursor="hand2")
            l.pack(side="left", padx=(0, self.px(4)))
            l.bind("<Button-1>", lambda e, k=k: self.set_tab(k))
            self.tabs[k] = l
        self.tabrow = tabs
        self.st = tk.Frame(inn, bg=PANEL)
        self.st.pack(fill="x", padx=p, pady=(self.px(8), 0))
        body = self.body = tk.Frame(inn, bg=BG)
        body.pack(fill="both", expand=True, padx=p, pady=(self.px(8), 0))
        self.sb = tk.Canvas(body, width=self.px(8), height=1, bg=BG, highlightthickness=0, bd=0)
        self.sb.pack(side="right", fill="y")
        self.sb.bind("<B1-Motion>", self.drag_scroll)
        self.sb.bind("<Button-1>", self.drag_scroll)
        self.tx = tk.Text(body, bg=BG, fg=TEXT, font=self.f_body, bd=0, highlightthickness=0, wrap="word", cursor="arrow", height=1, width=1,
                          spacing1=self.px(2), spacing3=self.px(2), selectbackground=LINE, yscrollcommand=self.on_scroll, padx=0, pady=0)
        self.tx.pack(side="left", fill="both", expand=True)
        self.tx.bind("<Key>", lambda e: None if (e.state & 4 and e.keysym.lower() == "c") else "break")
        T = self.tx.tag_configure
        ind = self.px(16)
        T("h", foreground=TEAL, font=self.f_bold, spacing1=self.px(10))
        T("p", lmargin1=0, lmargin2=0)
        T("li", lmargin1=0, lmargin2=ind)
        T("ic", foreground=YELLOW, font=self.f_code)
        T("code", background=CODE, foreground="#cfe6ff", font=self.f_code, lmargin1=self.px(10), lmargin2=self.px(34), spacing1=self.px(1), spacing3=self.px(1), rmargin=self.px(8), lmargincolor=CODE, selectbackground=LINE)
        T("cm", foreground="#7f98bf")
        T("dim", foreground=DIM)
        T("big", foreground=GREEN, font=self.f_title)
        T("bad", foreground=RED)
        T("good", foreground=GREEN)
        foot = self.foot = tk.Frame(inn, bg=BG)
        foot.pack(side="bottom", fill="x", padx=p, pady=self.px(12), before=body)
        self.btns = {}
        for k, t, f in (("prev", "이전", self.prev), ("copy", "예시 복사", self.copy_example), ("run", "실행", self.run_game), ("hide", "숨기기", lambda: self.show_bubble(False)), ("next", "다음", self.next)):
            self.btns[k] = self.button(foot, t, f)
            self.btns[k].pack(side="right" if k == "next" else "left", padx=(0 if k == "next" else 0, 0 if k == "next" else self.px(6)))
        b.bind("<MouseWheel>", lambda e: self.tx.yview_scroll(-1 if e.delta > 0 else 1, "units"))
        b.bind("<Button-3>", self.menu)

    def button(self, parent, text, fn, main=False, small=False):
        l = tk.Label(parent, text=text, font=self.f_small if small else self.f_bold, bg=LINE, fg=TEXT, padx=self.px(9 if small else 11), pady=self.px(3 if small else 6), cursor="hand2")
        l.normal = LINE
        l.bind("<Button-1>", lambda e: fn())
        l.bind("<Enter>", lambda e: l.configure(bg="#3b62a3" if l.normal == LINE else "#8ff0e8"))
        l.bind("<Leave>", lambda e: l.configure(bg=l.normal))
        if main:
            self.paint(l, True)
        return l

    def paint(self, l, on):
        l.normal = TEAL if on else LINE
        l.configure(bg=l.normal, fg="#04222a" if on else TEXT)

    def on_scroll(self, a, b):
        self.sb.delete("all")
        a, b = float(a), float(b)
        if b - a < 0.999:
            h = self.sb.winfo_height()
            self.sb.create_rectangle(self.px(3), 0, self.px(8), h, fill=CODE, width=0)
            self.sb.create_rectangle(self.px(3), a * h, self.px(8), b * h, fill=LINE, width=0)

    def drag_scroll(self, e):
        a, b = self.tx.yview()
        self.tx.yview_moveto(max(0, e.y / max(1, self.sb.winfo_height()) - (b - a) / 2))

    def show_bubble(self, on):
        self.data["open"] = bool(on)
        if on:
            if not self.b.winfo_viewable():
                self.b.geometry(f"{self.bw}x{self.px(300)}+-9000+-9000")
                self.b.deiconify()
                self.b.update_idletasks()
            self.render()
            self.b.lift()
        else:
            self.b.withdraw()
        self.save()

    def place(self):
        """말풍선을 돌고래 옆 빈 쪽에"""
        x, y = self.data["x"], self.data["y"]
        l, t, r, b = work_area(x + self.pw // 2, y + self.ph // 2, self.root)
        g = self.px(8)
        w, h = self.bw, self.bh
        left = x - g - w >= l
        self.face = "left" if left else "right"
        bx = x - g - w if left else min(x + self.pw + g, r - w)
        by = max(t + g, min(y + self.ph - h, b - h - g))
        self.b.geometry(f"{w}x{h}+{int(bx)}+{int(by)}")

    # ------------------------------------------------------------- 내용 그리기
    def rich(self, s, tag="p", end="\n"):
        for i, part in enumerate(re.split(r"`([^`]+)`", josa(s))):
            if part:
                self.tx.insert("end", part, (tag, "ic") if i % 2 else (tag,))
        self.tx.insert("end", end, tag)

    def code(self, s, tx=None):
        tx = tx or self.tx
        for ln in re.sub(r" {2,}#", "  #", s).split("\n"):
            k = ln.find("#")
            tx.insert("end", ln if k < 0 else ln[:k], ("code",))
            if k >= 0:
                tx.insert("end", ln[k:], ("code", "cm"))
            tx.insert("end", "\n", ("code",))

    def head(self, s):
        self.tx.insert("end", s + "\n", "h")

    def items(self, xs):
        for x in xs:
            self.rich("· " + x, "li")

    def inline_button(self, text, fn, main=False):
        self.tx.window_create("end", window=self.button(self.tx, text, fn, main, small=True), padx=0, pady=self.px(4))
        self.tx.insert("end", "  ")

    def render(self):
        n, N = self.data["step"], len(STEPS)
        prep, end = n == 0, n > N
        st = None if prep or end else STEPS[n - 1]
        self.l_group.configure(text="0. 준비" if prep else "끝" if end else f"{st['group'] + 1}. {GROUPS[st['group']]}")
        self.l_num.configure(text=f"{min(n, N)} / {N}")
        self.l_title.configure(text="준비하기" if prep else "마무리" if end else st["title"])
        self.b.update_idletasks()
        w = self.bw - self.px(40)
        self.bar.delete("all")
        done = len([i for i in set(self.data["done"]) if 1 <= i <= N])
        self.bar.create_rectangle(0, 0, w * done / N, self.px(8), fill=TEAL, width=0)
        if not prep and not end:
            self.bar.create_rectangle(w * (n - 1) / N, 0, max(w * n / N, w * (n - 1) / N + 3), self.px(8), fill=PURPLE, width=0)
        for k, l in self.tabs.items():
            on = k == self.tab
            l.configure(bg=PANEL if on else BG, fg=TEXT if on else DIM)
        self.tabrow.pack_forget()
        if not prep and not end:
            self.tabrow.pack(fill="x", padx=self.px(14), pady=(self.px(10), 0), before=self.body)
        self.draw_status(prep, end)
        t = self.tx
        t.configure(state="normal")
        for w_ in t.window_names():
            t.nametowidget(w_).destroy()
        t.delete("1.0", "end")
        if prep:
            self.body_prep()
        elif end:
            self.body_end()
        elif self.tab == "learn":
            self.body_learn(st)
        else:
            self.body_done(st)
        # 끝의 빈 줄 하나 지우기
        t.delete("end-1c", "end")
        self.btns["copy"].configure(text="예시 복사")
        self.paint(self.btns["next"], n in self.data["done"] and not end)
        for k in ("prev", "copy", "run", "next"):
            self.btns[k].pack_forget()
        self.btns["hide"].pack_forget()
        order = ["prev"] if n > 0 else []
        order += ["copy"] if st else []
        order += ["run"] if not prep else []
        order += ["hide"]
        for k in order:
            self.btns[k].pack(side="left", padx=(0, self.px(6)))
        if not end:
            self.btns["next"].pack(side="right")
        self.fit()

    def fit(self, again=True):
        """내용 길이에 맞게 말풍선 높이 정하기 (화면의 86%까지). 안에 든 버튼 크기는 한 번 그려진 뒤에야 나와서 두 번 잰다"""
        if not self.data["open"]:
            return
        x, y = self.data["x"], self.data["y"]
        l, t, r, b = work_area(x + self.pw // 2, y + self.ph // 2, self.root)
        maxh = int((b - t) * 0.86)
        self.b.update_idletasks()
        need = self.tx.count("1.0", "end", "update", "ypixels")
        need = need[-1] if isinstance(need, tuple) else (need or 0)
        other = self.b.winfo_reqheight() - self.tx.winfo_reqheight()      # 글 상자 빼고 나머지 높이
        self.bh = max(self.px(240), min(maxh, need + other + self.px(6)))
        self.place()
        self.tx.yview_moveto(0)
        if again:
            self.root.after(30, lambda: self.fit(False))

    def draw_status(self, prep, end):
        for w in self.st.winfo_children():
            w.destroy()
        self.st.pack_forget()
        if prep or end or self.tab == "done" and self.status != "bad":
            return
        self.st.pack(fill="x", padx=self.px(14), pady=(self.px(8), 0), before=self.body)
        col = {"wait": LINE, "checking": YELLOW, "bad": RED, "good": GREEN}[self.status]
        tk.Frame(self.st, bg=col, width=self.px(5)).pack(side="left", fill="y")
        box = tk.Frame(self.st, bg=PANEL)
        box.pack(side="left", fill="both", expand=True, padx=self.px(10), pady=self.px(8))
        wrap = self.bw - self.px(80)

        def lab(s, fg=TEXT, font=None, pady=0):
            l = tk.Label(box, text=josa(s).replace("`", ""), bg=PANEL, fg=fg, font=font or self.f_body, wraplength=wrap, justify="left", anchor="w")
            l.pack(fill="x", pady=pady)
        if self.status == "wait":
            lab("다 치고 `Ctrl+S`로 저장하면 검사함.", DIM)
        elif self.status == "checking":
            lab("검사 중…", YELLOW)
        elif self.status == "good":
            lab("통과!", GREEN, self.f_bold)
        else:
            i = self.issue
            if i.line:
                lab(f"{i.line}번째 줄", RED, self.f_title)
            lab(i.msg, TEXT, self.f_bold)
            if self.count >= 3 and i.more:
                lab("힌트: " + i.more, YELLOW, None, (self.px(6), 0))
            if i.example:
                lab("예시", TEAL, self.f_bold, (self.px(6), 0))
                c = tk.Label(box, text=i.example, bg=CODE, fg="#cfe6ff", font=self.f_code, justify="left", anchor="w", padx=self.px(10), pady=self.px(6), wraplength=wrap - self.px(20))
                c.pack(fill="x", pady=(self.px(2), 0))
            if i.line and self.vscode:
                self.button(box, "그 줄로 가기", lambda: self.goto(i.line), small=True).pack(anchor="w", pady=(self.px(8), 0))

    def body_learn(self, st):
        self.head("설명")
        for x in st["explain"]:
            self.rich(x)
        self.head("예시")
        self.code(st["example"])
        self.rich("→ " + st["after"], "dim")
        if st["files"]:
            self.head("필요한 파일 (main.py 옆 폴더에)")
            base = os.path.dirname(self.data["path"]) if self.data["path"] else ""
            for f, d in st["files"]:
                stem = os.path.splitext(f)[0]
                have = base and any(os.path.exists(os.path.join(base, stem + e)) for e in (".png", ".jpg", ".mp3", ".ogg", ".wav"))
                self.rich(f"· `{f}` {d}", "li", "")
                self.tx.insert("end", "  있음\n" if have else "  없음\n", ("li", "good" if have else "bad"))
        self.head("할 일")
        self.items(st["todo"])

    def body_done(self, st):
        ok = self.data["step"] in self.data["done"]
        self.tx.insert("end", "통과!\n" if ok else "아직 통과 안 함\n", ("big",) if ok else ("dim",))
        self.head("이렇게 보여야 정상")
        self.items(st["look"])
        self.rich("다르면 숫자를 다시 보기.", "dim")
        self.head("커밋에 쓸 것")
        self.code(st["commit"])
        self.inline_button("커밋 복사", lambda: self.clip(st["commit"], "커밋 메시지"), ok)
        self.tx.insert("end", "\n")
        self.rich("VS Code 왼쪽 소스 제어(`Ctrl+Shift+G`) → 메시지 칸에 붙여넣기 → 커밋", "dim")

    def body_prep(self):
        ok, no = ("good", "됨"), ("bad", "안 됨")

        def row(name, good, wait=False):
            tag, w = ("dim", "찾는 중…") if wait else ok if good else no
            self.tx.insert("end", f"{name}  ", "p")
            self.tx.insert("end", w + "\n", tag)
        self.rich("VS Code 옆에 두고 씀. 정답 코드는 안 주고 설명이랑 다른 예시만 줌.")
        self.head("1. 파이썬")
        row("파이썬", self.python, not self.prep_ready)
        if self.prep_ready and not self.python:
            self.rich("python.org에서 받아 설치. 설치 첫 화면에서 `Add python.exe to PATH` 체크.")
        if self.python or not self.prep_ready:
            row("pygame", self.has_pygame, not self.prep_ready)
        if self.prep_ready and self.python and not self.has_pygame:
            self.rich("VS Code 위쪽 메뉴 터미널 → 새 터미널. 아래 줄 붙여넣고 엔터.")
            self.code("python -m pip install pygame-ce")
            self.inline_button("복사", lambda: self.clip("python -m pip install pygame-ce", "설치 명령"))
        if self.prep_ready and not self.has_pygame:
            self.inline_button("다시 확인", self.look_python)
            self.tx.insert("end", "\n")
        self.head("2. main.py")
        p = self.data["path"]
        row("main.py", bool(p and os.path.exists(p)))
        if p:
            self.rich(p, "dim")
        self.inline_button("새로 만들기", self.new_project, not p)
        self.inline_button("있는 거 고르기", self.pick)
        self.tx.insert("end", "\n")
        self.head("3. VS Code")
        self.items(["파일 → 폴더 열기 → `main.py`가 있는 폴더", "`main.py`를 열고 옆에 나를 두기", "커밋하려면 소스 제어(`Ctrl+Shift+G`) → 리포지토리 초기화"])

    def body_end(self):
        left = [i for i in range(1, len(STEPS) + 1) if i not in self.data["done"]]
        if left:
            self.tx.insert("end", f"{len(left)}개 남음\n", "big")
            self.rich("아직 통과 안 한 단계: " + ", ".join(map(str, left)))
            self.rich("나를 오른쪽 클릭 → 단계 고르기.", "dim")
            return
        self.tx.insert("end", "전부 통과!\n", "big")
        self.rich("52Hz 1스테이지를 직접 다 만들었음.")
        self.head("커밋에 쓸 것")
        self.code("52Hz 1스테이지 완성")
        self.inline_button("커밋 복사", lambda: self.clip("52Hz 1스테이지 완성", "커밋 메시지"), True)
        self.tx.insert("end", "\n")

    # ------------------------------------------------------------- 버튼 동작
    def set_tab(self, k):
        self.tab = k
        self.render()

    def clip(self, s, what):
        self.root.clipboard_clear()
        self.root.clipboard_append(s)
        self.root.update()
        self.toast(f"{what} 복사됨")

    def toast(self, s):
        old = self.l_num.cget("text")
        self.l_num.configure(text=s, fg=GREEN)
        self.root.after(1500, lambda: self.l_num.configure(text=f"{min(self.data['step'], len(STEPS))} / {len(STEPS)}", fg=DIM))
        return old

    def copy_example(self):
        n = self.data["step"]
        if 1 <= n <= len(STEPS):
            self.clip(STEPS[n - 1]["example"], "예시")

    def prev(self):
        self.go(self.data["step"] - 1)

    def next(self):
        n = self.data["step"]
        if n == 0 and not (self.data["path"] and os.path.exists(self.data["path"])):
            self.toast("main.py부터 정하기")
            return
        if 1 <= n <= len(STEPS) and n not in self.data["done"]:
            if not messagebox.askyesno("코드 펫", "아직 통과 안 함. 그래도 넘어갈까?", parent=self.b):
                return
        self.go(n + 1)

    def go(self, n):
        self.data["step"] = max(0, min(n, len(STEPS) + 1))
        self.enter_step()

    def enter_step(self, first=False):
        self.issue, self.count, self.tab = None, 0, "learn"
        self.status = "wait"
        self.token += 1
        n = self.data["step"]
        p = self.data["path"]
        self.mtime = self.stamp()
        # 이미 되어 있으면 바로 통과로 보여 줌. 틀린 건 저장할 때까지 말하지 않음
        if 1 <= n <= len(STEPS) and p and os.path.exists(p):
            iss, _ = checker.check(p, STEPS[n - 1])
            if not iss:
                self.status = "good"
                if n not in self.data["done"]:
                    self.data["done"].append(n)
        self.save()
        if not first and self.data["open"]:
            self.render()

    def new_project(self):
        d = filedialog.askdirectory(parent=self.b, title="게임을 만들 폴더 고르기")
        if not d:
            return
        for s in ("images", "sounds"):
            os.makedirs(os.path.join(d, s), exist_ok=True)
        p = os.path.join(d, "main.py")
        if not os.path.exists(p):
            open(p, "w", encoding="utf-8").close()
        self.set_path(p)

    def pick(self):
        p = filedialog.askopenfilename(parent=self.b, title="main.py 고르기", filetypes=[("파이썬 파일", "*.py")])
        if p:
            self.set_path(p)

    def set_path(self, p):
        self.data["path"] = os.path.normpath(p)
        self.data["done"] = []
        self.look_python()
        self.enter_step()

    def goto(self, line):
        try:
            popen([self.vscode, "-g", f"{self.data['path']}:{line}"])
        except OSError:
            self.toast("VS Code를 못 엶")

    def menu(self, e):
        kw = dict(tearoff=0, bg=PANEL, fg=TEXT, activebackground=LINE, activeforeground=TEXT, bd=0, font=self.f_small)
        m = tk.Menu(self.root, **kw)
        s = tk.Menu(m, **kw)
        s.add_command(label="0. 준비하기", command=lambda: self.jump(0))
        for g, name in enumerate(GROUPS):
            sub = tk.Menu(s, **kw)
            for i, st in enumerate(STEPS, 1):
                if st["group"] == g:
                    sub.add_command(label=("✓ " if i in self.data["done"] else "   ") + f"{i}. {st['title']}", command=lambda i=i: self.jump(i))
            s.add_cascade(label=f"{g + 1}. {name}", menu=sub)
        m.add_cascade(label="단계 고르기", menu=s)
        m.add_command(label="main.py 고르기", command=self.pick)
        if self.data["path"]:
            m.add_command(label="게임 폴더 열기", command=self.open_folder)
        m.add_separator()
        m.add_command(label="펫 끄기", command=self.quit)
        m.tk_popup(e.x_root, e.y_root)

    def jump(self, n):
        self.go(n)
        self.show_bubble(True)

    def open_folder(self):
        d = os.path.dirname(self.data["path"])
        if WIN and os.path.isdir(d):
            os.startfile(d)

    def quit(self):
        self.save()
        if self.game and self.game.poll() is None:
            self.game.kill()
        self.root.destroy()

    def save(self):
        try:
            os.makedirs(SAVE_DIR, exist_ok=True)
            tmp = SAVE + ".tmp"
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(self.data, f, ensure_ascii=False)
            os.replace(tmp, SAVE)
        except OSError:
            pass

    # ------------------------------------------------------------- 검사
    def look_python(self):
        self.prep_ready = False
        folder = os.path.dirname(self.data["path"]) if self.data["path"] else None

        def job():
            self.q.put(("python", find_python(folder)))
        threading.Thread(target=job, daemon=True).start()
        if self.data["step"] == 0 and self.data["open"] and self.b.winfo_viewable():
            self.render()

    def stamp(self):
        try:
            s = os.stat(self.data["path"])
            return s.st_mtime_ns, s.st_size
        except OSError:
            return None

    def watch(self):
        if self.data["path"]:
            s = self.stamp()
            if s and s != self.mtime:
                self.mtime = s
                if 1 <= self.data["step"] <= len(STEPS):
                    self.root.after(120, self.inspect)
        self.root.after(500, self.watch)

    def inspect(self):
        self.token += 1
        n, path = self.data["step"], self.data["path"]
        if not 1 <= n <= len(STEPS):
            return
        iss, _ = checker.check(path, STEPS[n - 1])
        if iss:
            self.fail(iss[0])
            return
        if not (self.python and self.has_pygame):
            self.passed()
            return
        self.status = "checking"
        self.refresh()
        tok = self.token

        def job():
            self.q.put(("dry", tok, self.dry_run(path)))
        threading.Thread(target=job, daemon=True).start()

    def dry_run(self, path):
        """창 없이 몰래 몇 초 돌려서 실행 오류를 찾는다"""
        try:
            p = popen([self.python, path], True, cwd=os.path.dirname(path), stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
        except OSError:
            return ""
        try:
            _, err = p.communicate(timeout=4)
            return err.decode("utf-8", "replace") if p.returncode else ""
        except subprocess.TimeoutExpired:
            p.kill()
            p.communicate()
            return ""

    def fail(self, i):
        if self.issue and (self.issue.code == i.code or (i.line and self.issue.line == i.line)):
            self.count += 1
        else:
            self.count = 1
        self.issue, self.status, self.tab = i, "bad", "learn"
        n = self.data["step"]
        if n in self.data["done"]:
            self.data["done"].remove(n)
        self.feel("shock", 1.6)
        self.refresh()
        self.save()

    def passed(self):
        self.issue, self.count, self.status, self.tab = None, 0, "good", "done"
        n = self.data["step"]
        if n not in self.data["done"]:
            self.data["done"].append(n)
        self.feel("happy", 3)
        self.refresh()
        self.save()

    def refresh(self):
        if self.data["open"]:
            self.render()

    def run_game(self):
        path = self.data["path"]
        if not path or not os.path.exists(path):
            self.toast("main.py가 없음")
            return
        if not self.python:
            self.toast("파이썬이 없음")
            return
        if self.game and self.game.poll() is None:
            self.game.kill()
        try:
            self.game = g = popen([self.python, path], cwd=os.path.dirname(path), stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
        except OSError:
            self.toast("실행이 안 됨")
            return
        self.toast("실행함")

        def job():
            err = g.stderr.read().decode("utf-8", "replace")
            g.wait()
            if g is self.game:
                self.q.put(("game", err if g.returncode else ""))
        threading.Thread(target=job, daemon=True).start()

    def pump(self):
        try:
            while True:
                m = self.q.get_nowait()
                if m[0] == "python":
                    self.python, self.has_pygame = m[1]
                    self.prep_ready = True
                    if self.data["step"] == 0:
                        if self.python and self.has_pygame and self.data["path"] and 0 not in self.data["done"]:
                            self.data["done"].append(0)
                        self.refresh()
                elif m[0] == "dry" and m[1] == self.token:
                    i = checker.runtime_issue(m[2], self.data["path"]) if m[2] else None
                    self.fail(i) if i else self.passed()
                elif m[0] == "game" and m[1] and 1 <= self.data["step"] <= len(STEPS):
                    i = checker.runtime_issue(m[1], self.data["path"])
                    if i:
                        self.fail(i)
        except queue.Empty:
            pass
        self.root.after(100, self.pump)


def main():
    if WIN:
        h = ctypes.windll.kernel32.CreateMutexW(None, False, "CodePet_52Hz_single")
        if ctypes.windll.kernel32.GetLastError() == 183:
            return
        main.keep = h
    p = Pet()
    p.root.mainloop()


if __name__ == "__main__":
    main()
