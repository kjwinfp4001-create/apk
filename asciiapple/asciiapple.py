# AsciiApple - 배드애플을 글자로 재생 (하양: ·  검정: #)
# exe 옆에 badapple.mp4 를 두고 실행.  ESC: 즉시 종료
# exe 옆에 lyrics.txt 가 있으면 검정 자리를 그 글자(가사)로 채움
import os, sys, glob, time, subprocess, tempfile, threading, unicodedata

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


def load_lyrics():
    """lyrics.txt → 두 칸 폭 글자들 (빈칸·줄바꿈은 빼고, 영어·숫자는 전각으로)"""
    for d in (here(), os.getcwd()):
        p = os.path.join(d, "lyrics.txt")
        if not os.path.isfile(p):
            continue
        raw = open(p, "rb").read()
        txt = None
        for enc in ("utf-8-sig", "utf-16", "cp932", "cp949"):
            try:
                txt = raw.decode(enc); break
            except Exception:
                pass
        if not txt:
            continue
        out = []
        for ch in txt:
            if ch.isspace():
                continue
            o = ord(ch)
            if 0x21 <= o <= 0x7E:
                ch = chr(o + 0xFEE0)
            if unicodedata.east_asian_width(ch) in ("W", "F"):
                out.append(ch)
        if out:
            return out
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


def frames(path, lyrics=None):
    """영상 → 칸(True=검정) 정보들 (뒤에서 계속 읽음)"""
    out = []
    state = {"done": False}
    cw = COLS // 2 if lyrics else COLS          # 가사 글자는 두 칸 폭
    p = subprocess.Popen([ffmpeg_exe(), "-v", "error", "-i", path, "-vf",
                          f"fps={FPS},scale={cw}:{ROWS}:flags=area,format=gray", "-f", "rawvideo", "-"],
                         stdout=subprocess.PIPE, stdin=subprocess.DEVNULL, creationflags=NOWIN)
    table = [WHITE if v >= 128 else BLACK for v in range(256)]

    def read():
        n = cw * ROWS
        while True:
            b = p.stdout.read(n)
            if len(b) < n:
                break
            if lyrics:
                out.append(b)
            else:
                lines = ["".join(table[v] for v in b[r * cw:(r + 1) * cw]) for r in range(ROWS)]
                out.append("\n".join(lines))
        state["done"] = True
    threading.Thread(target=read, daemon=True).start()
    return out, state


def lyric_screen(b, lyrics, start):
    """검정 칸을 가사로 이어서 채우기 (프레임마다 조금씩 흘러감)"""
    cw = COLS // 2
    L = len(lyrics)
    k = start
    rows = []
    for r in range(ROWS):
        line = []
        for v in b[r * cw:(r + 1) * cw]:
            if v < 128:
                line.append(lyrics[k % L]); k += 1
            else:
                line.append(WHITE + WHITE)
        rows.append("".join(line))
    return "\n".join(rows)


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
    lyrics = load_lyrics()
    fr, st = frames(vpath, lyrics)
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
                scr = lyric_screen(fr[i], lyrics, i * 2) if lyrics else fr[i]
                w.write(b"\x1b[H" + scr.encode("utf-8"))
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
