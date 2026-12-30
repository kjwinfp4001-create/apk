"""완성된 CodePet.exe를 진짜 윈도우에서 켜 보고 사진을 찍는다"""
import ctypes, json, os, shutil, subprocess, sys, time
from PIL import ImageGrab
ctypes.windll.shcore.SetProcessDpiAwareness(1)
OUT = os.path.abspath("wintest"); os.makedirs(OUT, exist_ok=True)
APP = os.path.abspath("wt_appdata"); G = os.path.abspath("wt_game")
EXE = os.path.abspath("dist/CodePet.exe")
env = dict(os.environ, APPDATA=APP)
bad = []


def state(): return json.load(open(os.path.join(APP, "CodePet", "state.json"), encoding="utf-8"))


def shot(n): ImageGrab.grab().save(os.path.join(OUT, n + ".png"))


def write(s): open(os.path.join(G, "main.py"), "w", encoding="utf-8").write(s)


def start(step, src, path=True):
    shutil.rmtree(APP, ignore_errors=True); shutil.rmtree(G, ignore_errors=True)
    os.makedirs(os.path.join(APP, "CodePet")); os.makedirs(os.path.join(G, "images")); os.makedirs(os.path.join(G, "sounds"))
    write(src)
    json.dump({"step": step, "path": os.path.join(G, "main.py") if path else ""}, open(os.path.join(APP, "CodePet", "state.json"), "w"))
    p = subprocess.Popen([EXE], env=env)
    time.sleep(14)
    if p.poll() is not None:
        bad.append(f"바로 꺼짐 {step}")
    return p


def stop(p): subprocess.run(["taskkill", "/F", "/T", "/PID", str(p.pid)], capture_output=True); time.sleep(1)


def click(x, y):
    u = ctypes.windll.user32; u.SetCursorPos(int(x), int(y)); time.sleep(.2); u.mouse_event(2, 0, 0, 0, 0); time.sleep(.1); u.mouse_event(4, 0, 0, 0, 0); time.sleep(1)


A = "import pygame\npygame.init()\n"
p = start(0, "", False); shot("0_준비"); stop(p)
p = start(2, A); shot("1_설명")
write(A + "screen = pygame.display.set_mode(1280, 720)\n"); time.sleep(3); shot("2_틀림")
for i in range(2):
    write(A + "screen = pygame.display.set_mode(1280, 720)\n" + "\n" * (i + 1)); time.sleep(2)
shot("3_세번틀림")
if 2 in state()["done"]: bad.append("틀린데 통과")
write(A + "screen = pygame.display.set_mode((1280, 720))\nprint([1][3])\n"); time.sleep(9); shot("4_실행오류")
if 2 in state()["done"]: bad.append("실행 오류인데 통과")
write(A + "screen = pygame.display.set_mode((1280, 720))\n"); time.sleep(9); shot("5_통과")
if 2 not in state()["done"]: bad.append("맞는데 통과 안 됨")
s = state(); w = ctypes.windll.user32
click(s["x"] + 70, s["y"] + 90); shot("6_숨김")
if state()["open"]: bad.append("클릭해도 안 숨음")
click(s["x"] + 70, s["y"] + 90)
if not state()["open"]: bad.append("클릭해도 안 나옴")
L, B = s["x"] - 568, s["y"] + 135          # 말풍선 왼쪽, 아래
click(L + 514, B - 34); time.sleep(1)
if state()["step"] != 3: bad.append("다음 버튼이 안 됨")
write(A + "screen = pygame.display.set_mode((1280, 720))\nrunning = True\nwhile running:\n    for event in pygame.event.get():\n        if event.type == pygame.QUIT:\n            running = False\n")
time.sleep(8); click(L + 198, B - 34)
for _ in range(30):          # 시험 컴퓨터는 첫 창이 늦게 뜬다
    time.sleep(1)
    if w.FindWindowW(None, "pygame window"): break
time.sleep(1); shot("6_실행")
if 3 not in state()["done"]: bad.append("3단계 통과 안 됨")
g = w.FindWindowW(None, "pygame window")
if not g: bad.append("실행 버튼으로 게임 창이 안 뜸")
else: w.PostMessageW(g, 0x10, 0, 0); time.sleep(2)
w.SetCursorPos(s["x"] + 70, s["y"] + 90); w.mouse_event(8, 0, 0, 0, 0); w.mouse_event(16, 0, 0, 0, 0); time.sleep(1.5); shot("7_메뉴")
stop(p)
env["CODEPET_SCALE"] = "1.5"
p = start(12, A); shot("8_배율150"); stop(p)
del env["CODEPET_SCALE"]
for n in (1, 7, 45, 46):
    p = start(n, A); shot(f"8_단계{n}"); stop(p)
print("문제:", bad)
sys.exit(1 if bad else 0)
