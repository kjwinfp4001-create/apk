"""CodePet.exe와 VS Code를 진짜로 켜서 사용하는 모습을 녹화한다. 표시(marks.json)는 나중에 편집할 때 쓴다"""
import ctypes, json, os, shutil, subprocess, sys, threading, time, zipfile
from ctypes import wintypes as W
from PIL import ImageGrab

u, k32 = ctypes.windll.user32, ctypes.windll.kernel32
ctypes.windll.shcore.SetProcessDpiAwareness(1)
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.abspath("rec"); os.makedirs(OUT, exist_ok=True)
G = r"C:\my52hz"; SRC = r"C:\demo_src"; APP = os.environ["APPDATA"]
EXE = os.path.abspath(r"exe\CodePet.exe")
CODE = r"C:\Program Files\Microsoft VS Code\bin\code.cmd"
MAIN = os.path.join(G, "main.py")
marks, T0 = [], time.time()


def mark(name, shot=True):
    marks.append([round(time.time() - T0, 3), name])
    print(marks[-1], flush=True)
    json.dump(marks, open(os.path.join(OUT, "marks.json"), "w"))
    if shot and not name[1:].isdigit():
        ImageGrab.grab().convert("RGB").save(os.path.join(OUT, f"s_{len(marks):03d}_{name}.jpg"), quality=70)


def warn(s):
    print("경고:", s, flush=True); marks.append([round(time.time() - T0, 3), "WARN " + s])


# ---------------------------------------------------------------- 키보드, 마우스
class KI(ctypes.Structure): _fields_ = [("vk", W.WORD), ("scan", W.WORD), ("flags", W.DWORD), ("time", W.DWORD), ("extra", ctypes.c_void_p)]
class MI(ctypes.Structure): _fields_ = [("dx", W.LONG), ("dy", W.LONG), ("data", W.DWORD), ("flags", W.DWORD), ("time", W.DWORD), ("extra", ctypes.c_void_p)]
class UN(ctypes.Union): _fields_ = [("ki", KI), ("mi", MI)]
class IN(ctypes.Structure): _fields_ = [("type", W.DWORD), ("un", UN)]


def send(vk=0, scan=0, flags=0):
    i = IN(1, UN(ki=KI(vk, scan, flags, 0, None))); u.SendInput(1, ctypes.byref(i), ctypes.sizeof(IN))


VK = {"enter": 13, "esc": 27, "home": 36, "end": 35, "up": 38, "down": 40, "ctrl": 17, "shift": 16, "alt": 18, "tab": 9, "del": 46}


def key(combo):
    ks = [VK.get(x) or ord(x.upper()) for x in combo.split("+")]
    for v in ks: send(v, 0, 1 if v in (35, 36, 38, 40, 46) else 0); time.sleep(.03)
    for v in reversed(ks): send(v, 0, 2 | (1 if v in (35, 36, 38, 40, 46) else 0)); time.sleep(.02)


def typ(s, cps=26):
    for ch in s:
        if ch == "\n": key("enter")
        else: send(0, ord(ch), 4); send(0, ord(ch), 6)
        time.sleep(1 / cps)


def pos():
    p = W.POINT(); u.GetCursorPos(ctypes.byref(p)); return p.x, p.y


def move(x, y, sec=.45):
    a, b = pos(); n = max(2, int(sec * 60))
    for i in range(1, n + 1):
        t = i / n; e = t * t * (3 - 2 * t)
        u.SetCursorPos(int(a + (x - a) * e), int(b + (y - b) * e)); time.sleep(sec / n)


def click(x, y, right=False, sec=.45):
    move(x, y, sec); time.sleep(.12)
    u.mouse_event(8 if right else 2, 0, 0, 0, 0); time.sleep(.07); u.mouse_event(16 if right else 4, 0, 0, 0, 0); time.sleep(.1)


# ---------------------------------------------------------------- 창 찾기
PROC = ctypes.WINFUNCTYPE(ctypes.c_bool, W.HWND, W.LPARAM)
u.GetClassNameW.argtypes = [W.HWND, W.LPWSTR, ctypes.c_int]


def rect(h): r = W.RECT(); u.GetWindowRect(h, ctypes.byref(r)); return r.left, r.top, r.right, r.bottom
def cls(h): b = ctypes.create_unicode_buffer(99); u.GetClassNameW(h, b, 99); return b.value
def title(h): b = ctypes.create_unicode_buffer(300); u.GetWindowTextW(h, b, 300); return b.value


def wins(f):
    out = []
    def cb(h, _):
        if u.IsWindowVisible(h) and f(h): out.append(h)
        return True
    u.EnumWindows(PROC(cb), 0); return out


def kids(h):
    out = []
    def cb(c, _):
        if u.IsWindowVisible(c): out.append(rect(c))
        return True
    u.EnumChildWindows(h, PROC(cb), 0); return out


def until(f, sec, what):
    e = time.time() + sec
    while time.time() < e:
        r = f()
        if r: return r
        time.sleep(.1)
    warn(what); return None


def bubble():
    b = [h for h in wins(lambda h: cls(h) == "TkTopLevel") if rect(h)[2] - rect(h)[0] == 560]
    return b[0] if b else None


def foot():
    """아래 버튼들 (왼쪽부터)"""
    b = bubble(); l, t, r, bo = rect(b)
    return sorted({x for x in kids(b) if x[3] - x[1] >= 31 and x[2] - x[0] < 130 and bo - x[3] < 40 and x[1] > bo - 80})


def small():
    """본문 안 작은 버튼들"""
    b = bubble(); l, t, r, bo = rect(b)
    return sorted({x for x in kids(b) if 23 <= x[3] - x[1] <= 29 and 40 < x[2] - x[0] < 140 and x[1] > t + 115 and x[3] < bo - 55}, key=lambda x: (x[1], x[0]))


def mid(r): return (r[0] + r[2]) // 2, (r[1] + r[3]) // 2
def hit(rs, i, what):
    if len(rs) <= i and i >= 0 or not rs: warn("버튼 못 찾음 " + what + " " + str(rs)); return False
    click(*mid(rs[i])); return True


def dlg(): return [h for h in wins(lambda h: cls(h) == "#32770")]
def state():
    for _ in range(20):
        try: return json.load(open(os.path.join(APP, "CodePet", "state.json"), encoding="utf-8"))
        except Exception: time.sleep(.05)
    return {"done": [], "step": -1, "x": 0, "y": 0}


def folder_dialog(what):
    d = until(dlg, 15, what + " 창 안 뜸")
    time.sleep(1.2)
    if d: u.SetForegroundWindow(d[0]); time.sleep(.2)
    typ(G, 22); time.sleep(.5); key("enter")
    time.sleep(1)
    if dlg(): key("enter"); time.sleep(1)
    if dlg(): warn(what + " 창 안 닫힘")


def vs():
    v = wins(lambda h: cls(h) == "Chrome_WidgetWin_1" and "Visual Studio Code" in title(h)); return v[0] if v else None


def place_vs():
    v = vs()
    if v: u.ShowWindow(v, 9); u.SetWindowPos(v, 0, 0, 0, 1184, 896, 0x40); u.SetForegroundWindow(v)
    return v


def editor(): click(760, 520, sec=.35); time.sleep(.15)
def passed(n, sec=25): return until(lambda: n in state()["done"], sec, f"{n}단계 통과 안 됨")


# ---------------------------------------------------------------- 준비
for d in (G, SRC, os.path.join(APP, "CodePet")): shutil.rmtree(d, ignore_errors=True)
os.makedirs(G); os.makedirs(SRC)
zipfile.ZipFile(os.path.join(HERE, "demo.dat")).extractall(SRC)
subprocess.run(["git", "init", "-q", G]); subprocess.run(["git", "config", "--global", "user.name", "jiwon"]); subprocess.run(["git", "config", "--global", "user.email", "demo@example.com"])
ud = os.path.join(os.environ["APPDATA"], "Code", "User"); os.makedirs(ud, exist_ok=True)
json.dump({"security.workspace.trust.enabled": False, "workbench.startupEditor": "none", "telemetry.telemetryLevel": "off", "update.mode": "none", "chat.disableAIFeatures": True, "chat.commandCenter.enabled": False,
           "workbench.secondarySideBar.defaultVisibility": "hidden", "editor.autoClosingBrackets": "never", "editor.autoClosingQuotes": "never", "editor.quickSuggestions": {"other": False, "comments": False, "strings": False},
           "editor.suggestOnTriggerCharacters": False, "editor.parameterHints.enabled": False, "editor.autoIndent": "none", "editor.wordBasedSuggestions": "off", "editor.fontSize": 21, "editor.minimap.enabled": False,
           "extensions.ignoreRecommendations": True, "git.enableSmartCommit": True, "git.confirmSync": False, "git.openRepositoryInParentFolders": "never", "workbench.colorTheme": "Default Dark Modern", "window.restoreWindows": "none",
           "workbench.tips.enabled": False, "window.commandCenter": False, "workbench.layoutControl.enabled": False, "files.autoSave": "off", "editor.unicodeHighlight.ambiguousCharacters": False, "window.dialogStyle": "native"}, open(os.path.join(ud, "settings.json"), "w"))
subprocess.run([CODE, "--install-extension", "MS-CEINTL.vscode-language-pack-ko", "--force"])
vd = os.path.join(os.environ["USERPROFILE"], ".vscode"); os.makedirs(vd, exist_ok=True)
json.dump({"locale": "ko", "enable-crash-reporter": False}, open(os.path.join(vd, "argv.json"), "w"))
for h in wins(lambda h: cls(h) in ("ConsoleWindowClass", "CASCADIA_HOSTING_WINDOW_CLASS")): u.ShowWindow(h, 6)
back = subprocess.Popen([sys.executable, "-c", "import tkinter as t;r=t.Tk();r.overrideredirect(1);r.geometry('1920x1032+0+0');r.configure(bg='#16294a');r.mainloop()"])
time.sleep(2)
env = dict(os.environ)
subprocess.Popen([CODE, "-n"]); until(vs, 40, "VS Code 안 켜짐"); time.sleep(20)      # 한국어 팩은 두 번째 켤 때부터 적용됨
subprocess.run(["taskkill", "/F", "/IM", "Code.exe"], capture_output=True); time.sleep(3)
subprocess.Popen([CODE, "-n"]); until(vs, 40, "VS Code 안 켜짐"); time.sleep(14); place_vs(); time.sleep(1); place_vs()
u.SetCursorPos(900, 600)
ff = subprocess.Popen(["ffmpeg", "-y", "-loglevel", "error", "-f", "gdigrab", "-framerate", "30", "-draw_mouse", "1", "-video_size", "1920x1080", "-i", "desktop", "-c:v", "libx264", "-preset", "superfast", "-crf", "19", "-pix_fmt", "yuv420p", "-g", "60", os.path.join(OUT, "raw.mkv")], stdin=subprocess.PIPE)
time.sleep(4)


def flash():
    """편집할 때 시간을 맞출 하얀 번쩍임"""
    p = subprocess.Popen([sys.executable, "-c", "import tkinter as t,time;r=t.Tk();r.overrideredirect(1);r.geometry('1920x1080+0+0');r.configure(bg='#fff');r.attributes('-topmost',1);r.update();print(time.time(),flush=True);time.sleep(.5)"], stdout=subprocess.PIPE, text=True)
    t = float(p.stdout.readline()); p.wait(); marks.append([round(t - T0, 3), "FLASH"]); time.sleep(1)


flash()
try:
    # ------------------------------------------------------------ 1. 켜기
    place_vs(); time.sleep(.5)
    mark("launch")
    subprocess.Popen([EXE], env=env)
    until(bubble, 40, "펫 안 뜸"); mark("pet"); time.sleep(5); mark("prep"); time.sleep(3)
    print("작은 버튼", small(), "아래", foot(), flush=True)
    hit(small(), 0, "새로 만들기"); mark("newclick"); folder_dialog("새로 만들기"); time.sleep(1.5)
    if not os.path.exists(MAIN): warn("main.py 안 생김"); 
    mark("made"); time.sleep(2.5)
    v = vs(); u.SetForegroundWindow(v); click(620, 480); time.sleep(.4)
    mark("openkey"); key("ctrl+k"); time.sleep(.15); key("ctrl+o"); folder_dialog("폴더 열기"); time.sleep(6)
    mark("opened"); place_vs()
    if "my52hz" not in title(vs() or 0): warn("폴더 안 열림 " + title(vs() or 0)); subprocess.run([CODE, "-r", G]); time.sleep(6); place_vs()
    key("ctrl+p"); time.sleep(.8); typ("main.py"); time.sleep(1.2); key("enter"); time.sleep(1.5); mark("file")
    # ------------------------------------------------------------ 2. 1단계
    hit(foot(), -1, "다음"); time.sleep(.6); mark("s1"); time.sleep(3.5)
    editor(); mark("s1type"); typ("import pygame\npygame.init()\n", 14); time.sleep(.5); key("ctrl+s"); mark("s1save"); passed(1); time.sleep(.3); mark("s1pass"); time.sleep(3)
    hit(small(), 0, "커밋 복사"); mark("s1copy"); time.sleep(1.5)
    v = vs(); u.SetForegroundWindow(v); key("ctrl+shift+g"); time.sleep(.3); key("g") if False else None; time.sleep(1.8); mark("scm"); click(200, 118); time.sleep(.4); key("ctrl+v"); time.sleep(1.2); mark("scmpaste"); key("ctrl+enter"); time.sleep(3)
    lg = subprocess.run(["git", "-C", G, "log", "--format=%s"], capture_output=True, text=True, encoding="utf-8").stdout
    mark("scmdone"); print("커밋:", lg, flush=True)
    if not lg.strip(): warn("커밋 안 됨"); key("esc")
    key("ctrl+shift+e"); time.sleep(.6)
    # ------------------------------------------------------------ 3. 2단계
    hit(foot(), -1, "다음"); time.sleep(.6); mark("s2"); time.sleep(3.5)
    editor(); key("ctrl+end"); mark("s2type"); typ("screen = pygame.display.set_mode(1280, 720)", 18); key("ctrl+s"); time.sleep(1); mark("s2bad"); time.sleep(4)
    editor(); key("ctrl+end")
    for i in range(2):
        typ(" ", 10); time.sleep(.4); key("ctrl+s"); time.sleep(1.6); mark(f"s2again{i}")
    time.sleep(3)
    key("ctrl+home"); time.sleep(.7); print("작은 버튼", small(), flush=True)
    hit(small(), -1, "그 줄로 가기"); mark("goto"); time.sleep(5); place_vs(); mark("gone"); time.sleep(1)
    key("ctrl+l"); time.sleep(.3); typ("screen = pygame.display.set_mode((1280, 720))\n", 18); mark("s2fix"); key("ctrl+s"); passed(2); time.sleep(.3); mark("s2pass"); time.sleep(3)
    # ------------------------------------------------------------ 4. 3단계
    hit(foot(), -1, "다음"); time.sleep(.6); mark("s3"); time.sleep(3.5)
    editor(); key("ctrl+end"); mark("s3type")
    typ("pygame.display.set_caption(52)\n\nrunning = True\nwhile running:\n    for event in pygame.event.get():\n        if event.type == pygame.QUIT:\n            running = False\n", 24)
    key("ctrl+s"); mark("s3save"); until(lambda: any(r[3] - r[1] in range(23, 30) for r in small()), 15, "실행 오류 안 뜸"); time.sleep(.5); mark("s3bad"); time.sleep(4)
    editor(); key("ctrl+g"); time.sleep(.5); typ("4\n"); time.sleep(.4); key("ctrl+l"); time.sleep(.3); typ('pygame.display.set_caption("52Hz")\n', 18); mark("s3fix"); key("ctrl+s"); passed(3); time.sleep(.3); mark("s3pass"); time.sleep(3)
    hit(foot(), 2, "실행"); mark("run"); g = until(lambda: u.FindWindowW(None, "52Hz"), 40, "게임 창 안 뜸"); time.sleep(1); mark("game"); time.sleep(3)
    if g:
        r = rect(g); click(r[2] - 28, r[1] + 16); time.sleep(1.5); mark("gameclose")
        if u.FindWindowW(None, "52Hz"): u.PostMessageW(g, 16, 0, 0); warn("X가 안 눌림")
    time.sleep(1)
    # ------------------------------------------------------------ 5. 나머지 기능
    hit(foot(), 1, "예시 복사"); mark("excopy"); time.sleep(1.4)
    s = state(); px, py = s["x"] + 70, s["y"] + 92
    move(px, py); time.sleep(.3); mark("drag"); u.mouse_event(2, 0, 0, 0, 0); move(px - 560, py - 330, 1.3); move(px - 760, py - 120, .9); time.sleep(.4); move(px, py, 1.2); u.mouse_event(4, 0, 0, 0, 0); time.sleep(.8); mark("dragend")
    s = state(); px, py = s["x"] + 70, s["y"] + 92
    hit(foot(), 3, "숨기기"); mark("hide"); time.sleep(1.6); click(px, py); mark("show"); time.sleep(1.6)
    click(px, py, right=True); time.sleep(1); mark("menu"); time.sleep(1)
    M = lambda: sorted(wins(lambda h: cls(h) == "#32768"), key=lambda h: rect(h)[0], reverse=True)
    m = M()
    if m:
        r = rect(m[0]); move(r[0] + 50, r[1] + 13); time.sleep(1.5); m2 = [h for h in M() if h not in m]; mark("menu2")
        if m2:
            r2 = rect(m2[0]); hh = (r2[3] - r2[1] - 6) / 8
            move(r2[2] - 20, r[1] + 13, .3)
            for i in (7, 6, 5, 4, 3, 2, 1): move(r2[0] + 70, int(r2[1] + 3 + hh * (i + .5)), .25); time.sleep(.45)
            time.sleep(.5); m3 = [h for h in M() if h not in m and h not in m2]; mark("menu3")
            if m3:
                r3 = rect(m3[0]); h3 = (r3[3] - r3[1] - 6) / 5
                y1 = int(r2[1] + 3 + hh * 1.5)
                move(max(r3[0] + 20, min(r3[2] - 20, r2[0])), y1, .3); click(r3[0] + 70, int(r3[1] + 3 + h3 * 3.5)); time.sleep(1); mark("menupick")
            else: warn("셋째 메뉴 없음"); [key("esc") for _ in range(3)]
        else: warn("둘째 메뉴 없음"); key("esc"); key("esc")
    else: warn("메뉴 없음")
    if state()["step"] != 4: warn("4단계로 안 감 " + str(state()["step"]))
    while state()["step"] < 4: hit(foot(), -1, "다음"); time.sleep(1)
    # ------------------------------------------------------------ 6. 4~45단계
    u.ShowWindow(vs(), 6); time.sleep(1.2)
    for d in ("images", "sounds"): shutil.copytree(os.path.join(SRC, d), os.path.join(G, d), dirs_exist_ok=True)
    B = json.load(open(os.path.join(SRC, "b.json"), encoding="utf-8"))
    nx = mid(foot()[-1]); move(*nx)
    for n in range(4, 46):
        if state()["step"] != n: warn(f"단계 어긋남 {n} {state()['step']}")
        time.sleep(.35); mark(f"e{n}"); time.sleep(1.5)
        open(MAIN, "w", encoding="utf-8").write(B[str(n)])
        if not passed(n, 20):
            miss = globals().get("miss", 0) + 1
            if miss >= 2: raise RuntimeError("두 번 통과 못 함")
        time.sleep(.45); mark(f"p{n}"); time.sleep(.95); mark(f"q{n}"); click(*nx, sec=.05); time.sleep(.35)
    # ------------------------------------------------------------ 7. 마무리
    mark("final"); move(nx[0] - 200, nx[1] - 330, .6); time.sleep(5); mark("end")
except Exception as e:
    ImageGrab.grab().convert("RGB").save(os.path.join(OUT, "s_999_crash.jpg"))
    import traceback; traceback.print_exc(); warn("멈춤 " + repr(e)); mark("crash")
flash()
time.sleep(1)
ff.stdin.write(b"q"); ff.stdin.flush(); ff.wait(30)
json.dump(marks, open(os.path.join(OUT, "marks.json"), "w"))
subprocess.run(["taskkill", "/F", "/IM", "CodePet.exe"], capture_output=True); back.kill()
print("크기", os.path.getsize(os.path.join(OUT, "raw.mkv")) / 1e6, "MB")
print("경고 목록:", [m for m in marks if m[1].startswith("WARN")])
