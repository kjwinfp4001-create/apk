"""윈도우에서 매크로가 가짜 프나펑을 치는 모습 녹화 (CI 용)."""
import ctypes
import json
import os
import subprocess
import sys
import time
from ctypes import wintypes

u32 = ctypes.windll.user32
os.makedirs("video", exist_ok=True)
log = open("video/log.txt", "w", encoding="utf-8")


def L(*a):
    print(*a, flush=True)
    print(*a, file=log, flush=True)


class DEVMODEW(ctypes.Structure):
    _fields_ = [("dmDeviceName", ctypes.c_wchar * 32), ("dmSpecVersion", wintypes.WORD),
                ("dmDriverVersion", wintypes.WORD), ("dmSize", wintypes.WORD), ("dmDriverExtra", wintypes.WORD),
                ("dmFields", wintypes.DWORD), ("dmPositionX", wintypes.LONG), ("dmPositionY", wintypes.LONG),
                ("dmDisplayOrientation", wintypes.DWORD), ("dmDisplayFixedOutput", wintypes.DWORD),
                ("dmColor", ctypes.c_short), ("dmDuplex", ctypes.c_short), ("dmYResolution", ctypes.c_short),
                ("dmTTOption", ctypes.c_short), ("dmCollate", ctypes.c_short), ("dmFormName", ctypes.c_wchar * 32),
                ("dmLogPixels", wintypes.WORD), ("dmBitsPerPel", wintypes.DWORD), ("dmPelsWidth", wintypes.DWORD),
                ("dmPelsHeight", wintypes.DWORD), ("dmDisplayFlags", wintypes.DWORD),
                ("dmDisplayFrequency", wintypes.DWORD), ("dmICMMethod", wintypes.DWORD),
                ("dmICMIntent", wintypes.DWORD), ("dmMediaType", wintypes.DWORD), ("dmDitherType", wintypes.DWORD),
                ("dmReserved1", wintypes.DWORD), ("dmReserved2", wintypes.DWORD),
                ("dmPanningWidth", wintypes.DWORD), ("dmPanningHeight", wintypes.DWORD)]


def set_res():
    for w, h in ((1920, 1080), (1680, 1050), (1600, 900), (1440, 900), (1366, 768)):
        dm = DEVMODEW()
        dm.dmSize = ctypes.sizeof(DEVMODEW)
        u32.EnumDisplaySettingsW(None, -1, ctypes.byref(dm))
        dm.dmPelsWidth, dm.dmPelsHeight = w, h
        dm.dmFields = 0x80000 | 0x100000
        r = u32.ChangeDisplaySettingsW(ctypes.byref(dm), 0)
        L("res", w, h, "->", r)
        if r == 0:
            time.sleep(2)
            return
    L("res change failed")


set_res()
SW, SH = u32.GetSystemMetrics(0), u32.GetSystemMetrics(1)
L("screen", SW, SH)
GW = min(1280, SW - 390)
GW -= GW % 2
GH = round(GW * 720 / 1280)

game = subprocess.Popen([sys.executable, "fnfmacro/tools/fakefnf.py", "--scroll", "up", "--speed", "950",
                         "--seconds", "34", "--win", str(GW), "--hud", "--out", "video/res.json",
                         "--box", "video/box.json"])
t0 = time.time()
while not os.path.exists("video/box.json") and time.time() - t0 < 40:
    time.sleep(0.2)
box = json.load(open("video/box.json"))["box"]
json.dump({"box": box, "scroll": "up", "keys": "arrows", "fine": 0, "auto_off": -25, "sens": 6},
          open("dist/fnf_macro_settings.json", "w"))
macro = subprocess.Popen(["dist/FNFMacro.exe"])
hwnd = None
for _ in range(60):
    hwnd = u32.FindWindowW(None, "FNF 자동 매크로")
    if hwnd:
        break
    time.sleep(0.2)
L("macro hwnd", hwnd)
if hwnd:
    u32.SetWindowPos(hwnd, 0, GW + 10, 0, 0, 0, 0x0001 | 0x0004)
time.sleep(1.0)

import imageio_ffmpeg
ff = imageio_ffmpeg.get_ffmpeg_exe()
RW = min(SW, GW + 400)
RW -= RW % 2
RH = min(SH - 50, max(GH, 760))
RH -= RH % 2
rec = subprocess.Popen([ff, "-y", "-f", "gdigrab", "-framerate", "30", "-offset_x", "0", "-offset_y", "0",
                        "-video_size", f"{RW}x{RH}", "-draw_mouse", "0", "-i", "desktop", "-t", "34",
                        "-c:v", "libx264", "-preset", "ultrafast", "-crf", "20", "-pix_fmt", "yuv420p",
                        "video/raw.mp4"], stdin=subprocess.PIPE, stdout=log, stderr=log)
time.sleep(3.0)
u32.keybd_event(0x77, 0, 0, 0)      # F8 → 매크로 시작
time.sleep(0.12)
u32.keybd_event(0x77, 0, 2, 0)
L("F8 sent")
try:
    game.wait(60)
except subprocess.TimeoutExpired:
    game.kill()
time.sleep(1.0)
try:
    rec.communicate(b"q", timeout=20)
except Exception:
    rec.kill()
macro.kill()
L("game result", open("video/res.json").read() if os.path.exists("video/res.json") else "none")
subprocess.run([ff, "-y", "-i", "video/raw.mp4", "-vf", "scale=1280:-2", "-c:v", "libx264", "-preset", "veryfast",
                "-crf", "26", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "video/FNF_macro_test.mp4"],
               stdout=log, stderr=log)
L("done", os.path.getsize("video/FNF_macro_test.mp4") if os.path.exists("video/FNF_macro_test.mp4") else 0)
