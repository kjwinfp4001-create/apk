"""에뮬레이터에서 apk를 켜고 스테이지까지 탭으로 들어가 화면·로그·프레임 기록을 모은다 (게임에는 포함되지 않음)."""
import os
import re
import subprocess
import sys
import time

APK, OUT = sys.argv[1], sys.argv[2]
PKG = "io.github.kjwinfp4001.whale52hz"
W, H = 480, 270


def adb(*a, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True)
    return r.stdout if binary else r.stdout.decode("utf-8", "replace") + r.stderr.decode("utf-8", "replace")


os.makedirs(OUT, exist_ok=True)
print(adb("install", "-r", APK))
adb("logcat", "-c")
print(adb("shell", "am", "start", "-n", PKG + "/org.kivy.android.PythonActivity"))
t0 = time.time()
size = None


def screen_size():
    m = re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))
    a, b = map(int, m[-1])
    return max(a, b), min(a, b)


def tap(ix, iy):
    sw, sh = size
    s = min(sw / W, sh / H)
    x, y = (sw - W * s) / 2 + ix * s, (sh - H * s) / 2 + iy * s
    adb("shell", "input", "tap", str(int(x)), str(int(y)))


def shot(name):
    open(f"{OUT}/{name}.png", "wb").write(adb("exec-out", "screencap", "-p", binary=True))


def at(t):
    while time.time() - t0 < t:
        time.sleep(0.1)


size = screen_size()
print("screen", size)
plan = [(10, "shot", "a_lang"), (10.5, "tap", (245, 96)), (17, "shot", "b_title"), (17.5, "tap", (245, 146)),
        (21, "shot", "c_next"), (21.5, "tap", (245, 136)), (25, "shot", "d_next"), (25.5, "tap", (462, 44)),
        (28, "tap", (462, 44)), (31, "tap", (240, 120)), (33, "shot", "e_next")]
t = 34.0
while t < 85:
    plan.append((t, "tap", (240, 120)))
    plan.append((t + 0.7, "tap", (448, 212)))
    t += 1.6
plan += [(50, "shot", "f_play"), (70, "shot", "g_play"), (86, "shot", "h_end")]
plan.sort(key=lambda p: p[0])
for tt, kind, arg in plan:
    at(tt)
    if kind == "tap":
        tap(*arg)
    else:
        shot(arg)
log = adb("logcat", "-d", "-v", "time")
open(f"{OUT}/logcat_all.txt", "w").write(log)
open(f"{OUT}/perf.txt", "w").write("\n".join(l for l in log.splitlines() if "[perf]" in l or "Traceback" in l or "Error" in l))
print(open(f"{OUT}/perf.txt").read())
