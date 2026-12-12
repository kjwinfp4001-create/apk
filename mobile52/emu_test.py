"""에뮬레이터에서 apk를 켜 보고 화면·로그를 모은다 (게임에는 포함되지 않음)."""
import subprocess
import sys
import time

APK, OUT = sys.argv[1], sys.argv[2]
PKG = "io.github.kjwinfp4001.whale52hz"


def adb(*a, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True)
    return r.stdout if binary else r.stdout.decode("utf-8", "replace") + r.stderr.decode("utf-8", "replace")


import os
os.makedirs(OUT, exist_ok=True)
print(adb("install", "-r", APK))
adb("logcat", "-c")
print(adb("shell", "am", "start", "-n", PKG + "/org.kivy.android.PythonActivity"))
t0 = time.time()
for i, t in enumerate([4, 10, 20, 35, 50]):
    while time.time() - t0 < t:
        time.sleep(0.5)
    open(f"{OUT}/shot_{t:02d}s.png", "wb").write(adb("exec-out", "screencap", "-p", binary=True))
    print(t, "s pid:", adb("shell", "pidof", PKG).strip())
log = adb("logcat", "-d", "-v", "time")
open(f"{OUT}/logcat_all.txt", "w").write(log)
keys = ("python", "Python", "SDL", "AndroidRuntime", "DEBUG", "libc", "linker", PKG, "FATAL", "crash")
open(f"{OUT}/logcat_app.txt", "w").write("\n".join(l for l in log.splitlines() if any(k in l for k in keys)))
