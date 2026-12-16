# AsciiApple - 배드애플을 글자로 재생 (하양: ·  검정: #)
# exe 옆에 badapple.mp4 를 두고 실행.  ESC: 즉시 종료
import os, sys, glob, time, subprocess, tempfile, threading

IS_WIN = sys.platform.startswith("win")
NOWIN = 0x08000000 if IS_WIN else 0
COLS, ROWS = 120, 45          # 글자 칸 (글자는 세로로 길어서 4:3 영상 = 120×45)
FPS = 30
WHITE, BLACK = "·", "#"
os.environ["PYGAME_HIDE_SUPPORT_PROMPT"] = "1"


def here():
    if getattr(sys, "frozen", False):
        return os.path.dirname(sys.executable)
    return os.path.dirname(os.path.abspath(__file__))


def ffmpeg_exe():
    try:
        import imageio_ffmpeg
        return imageio_ffmpeg.get_ffmpeg_exe()
    except Exception:
        return "ffmpeg"


def find_video():
    env = os.environ.get("BA_VIDEO")
    if env and os.path.isfile(env):
        return env
    for d in (here(), os.getcwd()):
        p = os.path.join(d, "badapple.mp4")
        if os.path.isfile(p):
            return p
    for d in (here(), os.getcwd()):
        c = sorted(glob.glob(os.path.join(d, "*.mp4")))
        if c:
            return c[0]
    return None


def setup_console():
    if not IS_WIN:
        return
    import ctypes
    k = ctypes.windll.kernel32
    k.SetConsoleOutputCP(65001)
    h = k.GetStdHandle(-11)
    m = ctypes.c_uint32()
    if k.GetConsoleMode(h, ctypes.byref(m)):
        k.SetConsoleMode(h, m.value | 0x0004)          # ANSI 글자 제어 켜기
    os.system(f"mode con: cols={COLS + 1} lines={ROWS + 1}")
    k.SetConsoleTitleW("Bad Apple")


def key_esc():
    if IS_WIN:
        import msvcrt
        while msvcrt.kbhit():
            if msvcrt.getch() == b"\x1b":
                return True
    return False


def frames(path):
    """영상 → 글자 화면들 (뒤에서 계속 읽음)"""
    out = []
    state = {"done": False}
    p = subprocess.Popen([ffmpeg_exe(), "-v", "error", "-i", path, "-vf",
                          f"fps={FPS},scale={COLS}:{ROWS}:flags=area,format=gray", "-f", "rawvideo", "-"],
                         stdout=subprocess.PIPE, stdin=subprocess.DEVNULL, creationflags=NOWIN)
    table = [WHITE if v >= 128 else BLACK for v in range(256)]

    def read():
        n = COLS * ROWS
        while True:
            b = p.stdout.read(n)
            if len(b) < n:
                break
            lines = ["".join(table[v] for v in b[r * COLS:(r + 1) * COLS]) for r in range(ROWS)]
            out.append("\n".join(lines))
        state["done"] = True
    threading.Thread(target=read, daemon=True).start()
    return out, state


def main():
    vpath = find_video()
    setup_console()
    w = sys.stdout.buffer
    if not vpath:
        print("badapple.mp4 파일을 이 exe와 같은 폴더에 넣어 주세요.")
        if IS_WIN:
            os.system("pause")
        return
    print("불러오는 중...")
    wav = os.path.join(tempfile.gettempdir(), "asciiapple_%d.wav" % os.getpid())
    try:
        subprocess.run([ffmpeg_exe(), "-y", "-v", "error", "-i", vpath, "-vn", "-ac", "2", "-ar", "44100", wav],
                       creationflags=NOWIN, check=True, stdin=subprocess.DEVNULL)
    except Exception:
        wav = None
    fr, st = frames(vpath)
    t0 = time.time()
    while len(fr) < 10 and not st["done"] and time.time() - t0 < 20:
        time.sleep(0.02)

    music = False
    try:
        import pygame
        pygame.mixer.init(44100, -16, 2, 1024)
        if wav:
            pygame.mixer.music.load(wav)
            music = True
    except Exception:
        music = False

    w.write(b"\x1b[2J\x1b[?25l")                 # 화면 지우기, 커서 숨기기
    w.flush()
    if music:
        pygame.mixer.music.play()
    start = time.perf_counter()
    last = -1
    try:
        while True:
            if key_esc():
                break
            t = time.perf_counter() - start
            if music:
                p = pygame.mixer.music.get_pos()
                if p > 0:
                    t = p / 1000.0
            i = int(t * FPS)
            if st["done"] and i >= len(fr):
                break
            if i != last and i < len(fr):
                last = i
                w.write(b"\x1b[H" + fr[i].encode("utf-8"))
                w.flush()
            time.sleep(0.004)
    finally:
        w.write(b"\x1b[?25h\x1b[0m")
        w.flush()
        try:
            pygame.mixer.music.stop()
        except Exception:
            pass
        try:
            if wav and os.path.exists(wav):
                os.remove(wav)
        except Exception:
            pass


if __name__ == "__main__":
    main()
