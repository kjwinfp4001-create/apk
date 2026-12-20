# 화면 위 아이콘·창·작업표시줄이 떨어져서 유리처럼 깨지는 효과 (화면에서만, 진짜 파일은 그대로)
import sys, os, math, random, json
import numpy as np
import pygame

IS_WIN = sys.platform.startswith("win")
OWN = {"hwnd": None}      # 우리 창은 빼기


# ---------------------------------------------------------------- 진단 기록 (exe 옆 peel_log.txt)
_LOG = []


def log(*a):
    try:
        _LOG.append(" ".join(str(x) for x in a))
        base = os.path.dirname(sys.executable) if getattr(sys, "frozen", False) else os.path.dirname(os.path.abspath(__file__))
        if sys.platform == "darwin" and getattr(sys, "frozen", False):
            base = os.path.expanduser("~/Library/Logs")    # 맥: 앱 안에 쓰면 서명이 깨짐
        with open(os.path.join(base, "badapple_log.txt"), "w", encoding="utf-8") as f:
            f.write("\n".join(_LOG[-400:]))
    except Exception:
        pass


def black_ratio(img):
    """거의 검은 픽셀 비율 (0~1). img: Surface 또는 (h,w,3) 배열"""
    try:
        a = pygame.surfarray.array3d(img) if isinstance(img, pygame.Surface) else img
        a = a[::4, ::4]
        return float((a.max(axis=2) < 6).mean())
    except Exception:
        return 0.0


def _skip_reason(u32, h, rect, mon_w, mon_h):
    """눈에 안 보이는 창(투명 오버레이 등)이면 이유를, 아니면 None"""
    ex = u32.GetWindowLongW(h, -20) & 0xFFFFFFFF            # GWL_EXSTYLE
    if ex & 0x20:
        return "transparent"                                    # WS_EX_TRANSPARENT (클릭이 통과하는 오버레이)
    if ex & 0x80:
        return "toolwindow"
    if ex & 0x08000000 and ex & 0x8:
        return "noactivate-topmost"
    if ex & 0x80000:                                            # WS_EX_LAYERED: 투명도 확인
        import ctypes
        key, alpha, flags = ctypes.c_uint(0), ctypes.c_ubyte(255), ctypes.c_uint(0)
        try:
            if u32.GetLayeredWindowAttributes(h, ctypes.byref(key), ctypes.byref(alpha), ctypes.byref(flags)):
                if (flags.value & 2 and alpha.value < 200) or flags.value & 1:
                    return "layered-transparent"
        except Exception:
            pass
        if rect and rect[2] >= mon_w * 0.95 and rect[3] >= mon_h * 0.9:
            return "layered-fullscreen"
    return None


# ---------------------------------------------------------------- 위치 찾기
def _win_layout(mon):
    """윈도우: 바탕화면 아이콘, 열린 창, 작업표시줄 위치"""
    import ctypes
    from ctypes import wintypes as wt
    u32 = ctypes.windll.user32
    k32 = ctypes.windll.kernel32
    ox, oy, MW, MH = mon["left"], mon["top"], mon["width"], mon["height"]
    icons, wins, bar = [], [], []

    u32.FindWindowW.restype = wt.HWND
    u32.FindWindowExW.restype = wt.HWND
    u32.FindWindowExW.argtypes = [wt.HWND, wt.HWND, wt.LPCWSTR, wt.LPCWSTR]
    u32.SendMessageW.restype = ctypes.c_ssize_t
    u32.SendMessageW.argtypes = [wt.HWND, wt.UINT, ctypes.c_size_t, ctypes.c_ssize_t]

    def clip(l, t, r, b):
        l, t, r, b = max(l - ox, 0), max(t - oy, 0), min(r - ox, MW), min(b - oy, MH)
        return (l, t, r - l, b - t) if r - l > 6 and b - t > 6 else None

    # --- 바탕화면 아이콘 (탐색기 목록에서 직접 읽기)
    try:
        dv = u32.FindWindowExW(u32.FindWindowW("Progman", None), None, "SHELLDLL_DefView", None)
        if not dv:
            w = None
            while True:
                w = u32.FindWindowExW(None, w, "WorkerW", None)
                if not w:
                    break
                dv = u32.FindWindowExW(w, None, "SHELLDLL_DefView", None)
                if dv:
                    break
        lv = u32.FindWindowExW(dv, None, "SysListView32", None)
        cnt = u32.SendMessageW(lv, 0x1004, 0, 0)
        pid = wt.DWORD()
        u32.GetWindowThreadProcessId(lv, ctypes.byref(pid))
        k32.OpenProcess.restype = wt.HANDLE
        k32.VirtualAllocEx.restype = ctypes.c_void_p
        k32.VirtualAllocEx.argtypes = [wt.HANDLE, ctypes.c_void_p, ctypes.c_size_t, wt.DWORD, wt.DWORD]
        k32.WriteProcessMemory.argtypes = [wt.HANDLE, ctypes.c_void_p, ctypes.c_void_p, ctypes.c_size_t, ctypes.c_void_p]
        k32.ReadProcessMemory.argtypes = [wt.HANDLE, ctypes.c_void_p, ctypes.c_void_p, ctypes.c_size_t, ctypes.c_void_p]
        k32.VirtualFreeEx.argtypes = [wt.HANDLE, ctypes.c_void_p, ctypes.c_size_t, wt.DWORD]
        hp = k32.OpenProcess(0x0008 | 0x0010 | 0x0020 | 0x0400, False, pid.value)
        mem = k32.VirtualAllocEx(hp, None, 64, 0x1000, 0x04)
        for i in range(min(cnt, 200)):
            rc = wt.RECT(0, 0, 0, 0)          # left=0 → 아이콘+글자 전체
            k32.WriteProcessMemory(hp, mem, ctypes.byref(rc), ctypes.sizeof(rc), None)
            if not u32.SendMessageW(lv, 0x100E, i, mem):
                continue
            k32.ReadProcessMemory(hp, mem, ctypes.byref(rc), ctypes.sizeof(rc), None)
            pts = (wt.POINT * 2)((rc.left, rc.top), (rc.right, rc.bottom))
            u32.MapWindowPoints(lv, None, pts, 2)
            r = clip(pts[0].x, pts[0].y, pts[1].x, pts[1].y)
            if r:
                icons.append(r)
        k32.VirtualFreeEx(hp, mem, 0, 0x8000)
        k32.CloseHandle(hp)
    except Exception:
        pass

    # --- 열린 창 (위에 있는 것부터)
    try:
        dwm = ctypes.windll.dwmapi
        order = []
        CB = ctypes.WINFUNCTYPE(wt.BOOL, wt.HWND, wt.LPARAM)

        def cb(h, _):
            order.append(h)
            return True
        u32.EnumWindows(CB(cb), 0)
        cls = ctypes.create_unicode_buffer(256)
        for h in order:
            if not u32.IsWindowVisible(h) or u32.IsIconic(h):
                continue
            u32.GetClassNameW(h, cls, 256)
            c = cls.value
            if c in ("Progman", "WorkerW", "Shell_SecondaryTrayWnd"):
                continue
            cloaked = wt.DWORD(0)
            dwm.DwmGetWindowAttribute(h, 14, ctypes.byref(cloaked), 4)
            if cloaked.value:
                continue
            rc = wt.RECT()
            if dwm.DwmGetWindowAttribute(h, 9, ctypes.byref(rc), ctypes.sizeof(rc)) != 0:
                u32.GetWindowRect(h, ctypes.byref(rc))
            r = clip(rc.left, rc.top, rc.right, rc.bottom)
            if not r:
                continue
            if c == "Shell_TrayWnd":
                bar.append(r)
                continue
            if u32.GetWindowTextLengthW(h) == 0 or r[2] < 120 or r[3] < 60:
                continue
            if _skip_reason(u32, h, r, mon["width"], mon["height"]):
                continue
            wins.append(r)
            if len(wins) >= 6:
                break
    except Exception:
        pass
    wins.reverse()                       # 아래 창부터 그리기
    return icons, wins, bar


def _image_layout(arr, W, H):
    """윈도우가 아닐 때: 사진에서 바탕과 다른 덩어리 찾기"""
    s = 4
    g = arr[::s, ::s].astype(np.int16).mean(axis=2)
    gx = np.abs(np.diff(g, axis=0, append=g[-1:, :]))
    gy = np.abs(np.diff(g, axis=1, append=g[:, -1:]))
    m = (gx + gy) > 45
    for _ in range(2):
        m = m | np.roll(m, 1, 0) | np.roll(m, -1, 0) | np.roll(m, 1, 1) | np.roll(m, -1, 1)
    gw, gh = m.shape
    seen = np.zeros_like(m)
    boxes = []
    for x in range(gw):
        for y in range(gh):
            if m[x, y] and not seen[x, y]:
                st = [(x, y)]; seen[x, y] = True
                x0 = x1 = x; y0 = y1 = y; n = 0
                while st:
                    a, b = st.pop(); n += 1
                    x0 = min(x0, a); x1 = max(x1, a); y0 = min(y0, b); y1 = max(y1, b)
                    for c, d in ((a + 1, b), (a - 1, b), (a, b + 1), (a, b - 1)):
                        if 0 <= c < gw and 0 <= d < gh and m[c, d] and not seen[c, d]:
                            seen[c, d] = True; st.append((c, d))
                bw, bh = x1 - x0 + 1, y1 - y0 + 1
                if n > 12 and 5 <= bw < gw * 0.7 and 5 <= bh < gh * 0.7 and y1 * s < H * 0.95:
                    boxes.append((x0 * s, y0 * s, bw * s, bh * s))
    return boxes, [], [(0, int(H * 0.955), W, H - int(H * 0.955))]


def find_layout(desk, mon, W, H):
    """(옛 방식 호환) 위치만"""
    if IS_WIN:
        icons, wins, bar = _win_layout(mon)
        if icons or wins or bar:
            return icons, wins, bar
    return _image_layout(pygame.surfarray.array3d(desk), W, H)


# ---------------------------------------------------------------- 장면 다시 만들기
def render_wallpaper(img, style, tile, color, W, H):
    """배경화면 파일을 윈도우 배치 방식대로 그리기"""
    out = pygame.Surface((W, H))
    out.fill(color)
    if img is None:
        return out
    iw, ih = img.get_size()
    if style == 2:                                   # 늘이기
        out.blit(pygame.transform.smoothscale(img, (W, H)), (0, 0))
    elif style == 6:                                 # 맞춤
        k = min(W / iw, H / ih); sw, sh = int(iw * k), int(ih * k)
        out.blit(pygame.transform.smoothscale(img, (sw, sh)), ((W - sw) // 2, (H - sh) // 2))
    elif style == 0 and tile:                        # 바둑판
        for y in range(0, H, ih):
            for x in range(0, W, iw):
                out.blit(img, (x, y))
    elif style == 0:                                 # 가운데
        out.blit(img, ((W - iw) // 2, (H - ih) // 2))
    else:                                            # 채우기(10), 확장(22) 등
        k = max(W / iw, H / ih); sw, sh = int(round(iw * k)), int(round(ih * k))
        out.blit(pygame.transform.smoothscale(img, (sw, sh)), ((W - sw) // 2, (H - sh) // 2))
    return out


def load_image_any(path):
    import io
    data = open(path, "rb").read()
    for hint in (os.path.basename(path), "a.jpg", "a.png", "a.bmp", "a.webp"):
        try:
            return pygame.image.load(io.BytesIO(data), hint).convert()
        except Exception:
            pass
    return None


def _win_wallpaper(W, H):
    import ctypes, winreg
    buf = ctypes.create_unicode_buffer(1024)
    ctypes.windll.user32.SystemParametersInfoW(0x0073, 1024, buf, 0)
    paths = [buf.value, os.path.join(os.environ.get("APPDATA", ""), r"Microsoft\Windows\Themes\TranscodedWallpaper")]
    img = None
    for pth in paths:
        if pth and os.path.isfile(pth):
            img = load_image_any(pth)
            if img:
                break
    style, tile, color = 10, 0, (0, 0, 0)
    try:
        k = winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Control Panel\Desktop")
        style = int(winreg.QueryValueEx(k, "WallpaperStyle")[0])
        tile = int(winreg.QueryValueEx(k, "TileWallpaper")[0])
    except Exception:
        pass
    try:
        k = winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Control Panel\Colors")
        color = tuple(int(v) for v in winreg.QueryValueEx(k, "Background")[0].split()[:3])
    except Exception:
        pass
    return render_wallpaper(img, style, tile, color, W, H) if (img or color) else None


def _print_window(hwnd, w, h):
    """창 하나만 따로 찍기 (다른 창에 가려져도 온전히)"""
    import ctypes
    from ctypes import wintypes as wt
    u32 = ctypes.windll.user32; g32 = ctypes.windll.gdi32
    for fn in ("GetDC", "CreateCompatibleDC", "CreateCompatibleBitmap", "SelectObject"):
        pass
    u32.GetDC.restype = ctypes.c_void_p; u32.GetDC.argtypes = [ctypes.c_void_p]
    u32.ReleaseDC.argtypes = [ctypes.c_void_p, ctypes.c_void_p]
    g32.CreateCompatibleDC.restype = ctypes.c_void_p; g32.CreateCompatibleDC.argtypes = [ctypes.c_void_p]
    g32.CreateCompatibleBitmap.restype = ctypes.c_void_p
    g32.CreateCompatibleBitmap.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_int]
    g32.SelectObject.restype = ctypes.c_void_p; g32.SelectObject.argtypes = [ctypes.c_void_p, ctypes.c_void_p]
    g32.DeleteObject.argtypes = [ctypes.c_void_p]; g32.DeleteDC.argtypes = [ctypes.c_void_p]
    g32.GetDIBits.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_uint, ctypes.c_uint, ctypes.c_void_p, ctypes.c_void_p, ctypes.c_uint]
    u32.PrintWindow.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_uint]
    sdc = u32.GetDC(None)
    mdc = g32.CreateCompatibleDC(sdc)
    bmp = g32.CreateCompatibleBitmap(sdc, w, h)
    old = g32.SelectObject(mdc, bmp)
    ok = u32.PrintWindow(hwnd, mdc, 2)

    class BIH(ctypes.Structure):
        _fields_ = [("biSize", wt.DWORD), ("biWidth", ctypes.c_long), ("biHeight", ctypes.c_long),
                    ("biPlanes", wt.WORD), ("biBitCount", wt.WORD), ("biCompression", wt.DWORD),
                    ("biSizeImage", wt.DWORD), ("biXPelsPerMeter", ctypes.c_long), ("biYPelsPerMeter", ctypes.c_long),
                    ("biClrUsed", wt.DWORD), ("biClrImportant", wt.DWORD)]
    bi = BIH(ctypes.sizeof(BIH), w, -h, 1, 32, 0, 0, 0, 0, 0, 0)
    buf = ctypes.create_string_buffer(w * h * 4)
    g32.SelectObject(mdc, old)
    g32.GetDIBits(mdc, bmp, 0, h, buf, ctypes.byref(bi), 0)
    g32.DeleteObject(bmp); g32.DeleteDC(mdc); u32.ReleaseDC(None, sdc)
    if not ok:
        return None
    arr = np.frombuffer(buf.raw, np.uint8).reshape(h, w, 4)
    if arr[..., :3].mean() < 2:            # 까맣게만 찍히면 실패
        return None
    rgb = np.ascontiguousarray(arr[..., 2::-1])
    return pygame.image.frombuffer(rgb.tobytes(), (w, h), "RGB").convert()


def _win_scene(shot, mon, W, H):
    import ctypes
    from ctypes import wintypes as wt
    u32 = ctypes.windll.user32
    u32.FindWindowW.restype = wt.HWND
    u32.FindWindowExW.restype = wt.HWND
    u32.FindWindowExW.argtypes = [wt.HWND, wt.HWND, wt.LPCWSTR, wt.LPCWSTR]
    ox, oy = mon["left"], mon["top"]
    icons, _, _ = _win_layout(mon)
    # 창 핸들 다시 모으기 (위 → 아래 순서)
    dwm = ctypes.windll.dwmapi
    order = []
    CB = ctypes.WINFUNCTYPE(wt.BOOL, wt.HWND, wt.LPARAM)

    def cb(h, _):
        order.append(h)
        return True
    u32.EnumWindows(CB(cb), 0)
    cls = ctypes.create_unicode_buffer(256)
    wins, bar = [], []

    shot_a = pygame.surfarray.array3d(shot).transpose(1, 0, 2)      # (H, W, 3)
    covered = np.zeros((H, W), bool)                                 # 위쪽 창에 가려진 곳

    def bad_capture(a, sh, vis):
        """찍은 그림이 실제 화면과 많이 다르거나 더 까마면 실패"""
        if not vis.any():
            return False
        diff = np.abs(a[vis].astype(np.int16) - sh[vis].astype(np.int16)).mean()
        dark = (a[vis].max(axis=1) < 12).mean() - (sh[vis].max(axis=1) < 12).mean()
        return diff > 28 or dark > 0.15

    def fix_with_shot(img, cr):
        """보이는 부분은 실제 화면으로, 찍기가 틀렸으면 화면 사진으로"""
        x, y, w, h = cr
        vis = ~covered[y:y + h, x:x + w]
        sh = shot_a[y:y + h, x:x + w]
        a = None
        if img is not None:
            a = pygame.surfarray.array3d(img).transpose(1, 0, 2)
            if a.shape[:2] != sh.shape[:2] or bad_capture(a, sh, vis):
                a = None
        if a is None:
            out = sh.copy()
            if (~vis).any():
                col = np.median(sh[vis], axis=0) if vis.any() else np.array([235, 235, 240])
                out[~vis] = col.astype(np.uint8)
        else:
            out = a.copy()
            out[vis] = sh[vis]
        return pygame.image.frombuffer(np.ascontiguousarray(out).tobytes(), (w, h), "RGB").convert()

    def grab(h):
        wr = wt.RECT(); u32.GetWindowRect(h, ctypes.byref(wr))
        er = wt.RECT()
        if dwm.DwmGetWindowAttribute(h, 9, ctypes.byref(er), ctypes.sizeof(er)) != 0:
            er = wr
        r = (er.left - ox, er.top - oy, er.right - er.left, er.bottom - er.top)
        cr = pygame.Rect(r).clip(pygame.Rect(0, 0, W, H))
        if cr.w < 8 or cr.h < 8:
            return None, None
        img = None
        try:
            full = _print_window(h, wr.right - wr.left, wr.bottom - wr.top)
            if full is not None:
                img = full.subsurface(pygame.Rect(er.left - wr.left + (cr.x - r[0]), er.top - wr.top + (cr.y - r[1]), cr.w, cr.h)).copy()
        except Exception:
            img = None
        how = "print"
        if img is not None and black_ratio(img) > 0.85:  # 까맣게 찍힘 → 실패로 봄
            img = None
        if img is None:                                  # 예비: 화면 사진에서 자르기
            img = shot.subsurface(cr).copy(); how = "shot"
            if black_ratio(img) > 0.85:                  # 그것도 까마면 빼기
                return None, ("black", tuple(cr))
        try:
            img = fix_with_shot(img, tuple(cr))
        except Exception:
            pass
        covered[cr.y:cr.y + cr.h, cr.x:cr.x + cr.w] = True
        return img, (how, tuple(cr))

    for h in order:
        if (OWN["hwnd"] and h == OWN["hwnd"]) or not u32.IsWindowVisible(h) or u32.IsIconic(h):
            continue
        u32.GetClassNameW(h, cls, 256)
        c = cls.value
        if c in ("Progman", "WorkerW", "Shell_SecondaryTrayWnd"):
            continue
        cloaked = wt.DWORD(0)
        dwm.DwmGetWindowAttribute(h, 14, ctypes.byref(cloaked), 4)
        if cloaked.value:
            continue
        title = ctypes.create_unicode_buffer(128); u32.GetWindowTextW(h, title, 128)
        if c == "Shell_TrayWnd":
            img, info = grab(h)
            if img:
                bar.append((img, info[1]))
            continue
        if u32.GetWindowTextLengthW(h) == 0:
            continue
        wr0 = wt.RECT(); u32.GetWindowRect(h, ctypes.byref(wr0))
        why = _skip_reason(u32, h, (0, 0, wr0.right - wr0.left, wr0.bottom - wr0.top), W, H)
        if why:
            log("skip", why, c, title.value[:40]); continue
        img, info = grab(h)
        if info is None:
            continue
        if img is None:
            log("skip", info[0], c, title.value[:40], info[1]); continue
        r = info[1]
        if r[2] >= 120 and r[3] >= 60:
            log("win", info[0], c, title.value[:40], r)
            wins.append((img, r))
            if len(wins) >= 8:
                break
    wins.reverse()
    # 바탕화면(아이콘만, 창 없이) 따로 찍기
    desk = None
    try:
        pm = u32.FindWindowW("Progman", None)
        vr = wt.RECT(); u32.GetWindowRect(pm, ctypes.byref(vr))
        full = _print_window(pm, vr.right - vr.left, vr.bottom - vr.top)
        if full is not None:
            desk = full.subsurface(pygame.Rect(ox - vr.left, oy - vr.top, W, H)).copy()
    except Exception:
        desk = None
    if desk is not None and black_ratio(desk) > 0.85:
        log("desk print black"); desk = None
    if desk is None:
        desk = shot
    log("shot black", round(black_ratio(shot), 2), "desk black", round(black_ratio(desk), 2))
    wall = None
    try:
        wall = _win_wallpaper(W, H)
    except Exception:
        wall = None
    return finish_scene(desk, wall, icons, wins, bar, W, H)


def inpaint(img, rects):
    out = img.copy()
    for r in rects:
        R = pygame.Rect(r).inflate(16, 16).clip(out.get_rect())
        sm = pygame.transform.smoothscale(out.subsurface(R).copy(), (2, 2))
        out.blit(pygame.transform.smoothscale(sm, R.size), R.topleft)
    return out


def matte(crop, wall_crop):
    """배경화면과 다른 부분만 남기기 → 아이콘만 투명하게 오려짐"""
    a = pygame.surfarray.array3d(crop).astype(np.int16)
    b = pygame.surfarray.array3d(wall_crop).astype(np.int16)
    d = np.abs(a - b).max(axis=2)
    al = np.clip((d - 10) * 12, 0, 255)
    al = np.maximum.reduce([al, np.roll(al, 1, 0), np.roll(al, -1, 0), np.roll(al, 1, 1), np.roll(al, -1, 1)])
    out = pygame.Surface(crop.get_size(), pygame.SRCALPHA)
    out.blit(crop, (0, 0))
    pa = pygame.surfarray.pixels_alpha(out)
    pa[:] = al.astype(np.uint8)
    del pa
    return out


def finish_scene(desk, wall, icons, wins, bar, W, H):
    # 배경화면 파일이 실제 화면과 맞는지 확인 (아이콘 자리는 빼고)
    desk_black = black_ratio(desk) > 0.85
    if wall is not None and not desk_black:
        a = pygame.surfarray.array3d(pygame.transform.smoothscale(desk, (W // 8, H // 8))).astype(np.int16)
        b = pygame.surfarray.array3d(pygame.transform.smoothscale(wall, (W // 8, H // 8))).astype(np.int16)
        m = np.ones(a.shape[:2], bool)
        for x, y, w, h in icons:
            m[x // 8:(x + w) // 8 + 1, y // 8:(y + h) // 8 + 1] = False
        diff = np.abs(a - b).mean(axis=2)[m].mean() if m.any() else 99
        if diff > 18:
            wall = None
    if wall is None:
        wall = inpaint(desk, icons)
    elif desk_black:                                  # 화면 캡처가 까맣게 나온 노트북: 배경화면 파일로 대신
        log("desk black → wallpaper file"); desk = wall; icons = []
    ic = [(matte(desk.subsurface(pygame.Rect(r)).copy(), wall.subsurface(pygame.Rect(r)).copy()), tuple(r)) for r in icons]
    return {"wall": wall, "icons": ic, "wins": wins, "bar": bar}


def build_scene(shot, mon, W, H):
    fake = os.environ.get("PEEL_FAKE_LAYOUT")
    if fake and os.path.exists(fake):            # 테스트: 윈도우 기능이 돌려줄 결과를 파일로 흉내
        j = json.load(open(fake))
        desk = pygame.image.load(j["desktop"]).convert()
        wall = render_wallpaper(load_image_any(j["wallpaper"]), j.get("style", 10), 0, (0, 0, 0), W, H)
        wins = [(pygame.image.load(w["img"]).convert(), tuple(w["rect"])) for w in j["windows"]]
        bar = [(shot.subsurface(pygame.Rect(r)).copy(), tuple(r)) for r in j["taskbar"]]
        return finish_scene(desk, wall, j["icons"], wins, bar, W, H)
    if IS_WIN:
        try:
            return _win_scene(shot, mon, W, H)
        except Exception:
            pass
    if sys.platform == "darwin":
        try:
            from macscene import mac_scene
            return mac_scene(shot, mon, W, H, finish_scene, render_wallpaper, load_image_any, black_ratio, log)
        except Exception as e:
            log("mac scene fail", repr(e))
    icons, wins, bar = _image_layout(pygame.surfarray.array3d(shot), W, H)
    wall = inpaint(shot, icons + wins)
    return {"wall": wall, "icons": [(shot.subsurface(pygame.Rect(r)).copy(), r) for r in icons],
            "wins": [], "bar": [(shot.subsurface(pygame.Rect(r)).copy(), tuple(r)) for r in bar]}


# ---------------------------------------------------------------- 깨지는 조각
class Shard:
    __slots__ = ("img", "x", "y", "vx", "vy", "a", "va", "life", "max")

    def __init__(self, img, x, y, vx, vy, va, life):
        self.img, self.x, self.y, self.vx, self.vy = img, x, y, vx, vy
        self.a, self.va, self.life, self.max = 0.0, va, life, life


class Piece:
    def __init__(self, surf, rect, delay, kind):
        self.surf = surf if surf.get_flags() & pygame.SRCALPHA else surf.convert_alpha()   # 돌릴 때 모서리 투명
        self.x, self.y, self.w, self.h = rect
        self.ox, self.oy = rect[0], rect[1]
        self.delay = delay
        self.kind = kind
        self.state = "wait"
        self.vx = 0.0; self.vy = 0.0
        self.a = 0.0; self.va = 0.0


def glass_sound(sr, seed):
    rng = np.random.default_rng(seed)
    n = int(sr * 0.7)
    t = np.arange(n) / sr
    nz = rng.standard_normal(n)
    hp = nz - np.concatenate([[0], nz[:-1]])
    s = 0.5 * hp * np.exp(-t * 9)
    for _ in range(9):
        f = rng.uniform(2500, 7500); a = rng.uniform(0.02, 0.15)
        t0 = rng.uniform(0, 0.25)
        k = np.clip(t - t0, 0, None)
        s += a * np.sin(2 * np.pi * f * k) * np.exp(-k * rng.uniform(10, 25)) * (t > t0)
    s += 0.25 * np.sin(2 * np.pi * 70 * t) * np.exp(-t * 20)
    s = np.clip(s, -1, 1) * 0.55
    return (np.stack([s, s], 1) * 30000).astype(np.int16)


class Shatter:
    def __init__(self, scene, W, H, sr, seed=11):
        self.W, self.H = W, H
        self.rnd = random.Random(seed)
        self.pieces = []
        R = self.rnd
        for img, r in scene["icons"]:
            self.pieces.append(Piece(img, r, R.uniform(0.0, 0.7), "icon"))
        for img, r in scene["wins"]:
            self.pieces.append(Piece(img, r, R.uniform(0.15, 0.6), "win"))
        for img, r in scene["bar"]:          # 작업표시줄은 여러 토막으로
            x, y, w, h = r
            n = max(3, int(w / max(h * 3.5, 60)))
            for k in range(n):
                xs = w * k // n; xe = w * (k + 1) // n
                sub = img.subsurface(pygame.Rect(xs, 0, xe - xs, h)).copy()
                self.pieces.append(Piece(sub, (x + xs, y, xe - xs, h), R.uniform(0.35, 1.0), "bar"))
        # 창 밑에 가려진 아이콘은 그 창이 떨어진 뒤에 떨어지기
        for p in self.pieces:
            if p.kind != "icon":
                continue
            pr = pygame.Rect(p.ox, p.oy, p.w, p.h)
            for q in self.pieces:
                if q.kind == "win" and pr.colliderect(pygame.Rect(q.ox, q.oy, q.w, q.h)):
                    p.delay = max(p.delay, q.delay + R.uniform(0.6, 0.9))
        self.broken = scene["wall"].copy()
        self.shards = []
        self.sparks = []
        self.g = H * 3.0
        self.sounds = [glass_sound(sr, s) for s in range(3)]
        self.events = []          # (시간, 소리)
        self.shake = 0.0
        self.t_last = None

    def _break(self, p, img, cx, cy, t):
        R = self.rnd
        w, h = img.get_size()
        ix = w * R.uniform(0.3, 0.7); iy = h * R.uniform(0.75, 0.95)     # 부딪힌 곳
        n = 8 if p.kind == "icon" else (10 if p.kind == "bar" else 16)
        per = []
        for k in range(n):        # 둘레 점 (각도 순서)
            a = 2 * math.pi * (k + R.uniform(-0.35, 0.35)) / n
            dx, dy = math.cos(a), math.sin(a)
            s = min(abs((w - ix) / dx) if dx > 0 else abs(ix / dx) if dx < 0 else 1e9,
                    abs((h - iy) / dy) if dy > 0 else abs(iy / dy) if dy < 0 else 1e9)
            per.append((ix + dx * s, iy + dy * s))
        # 모서리도 넣기
        corners = [(0, 0), (w, 0), (w, h), (0, h)]
        allp = per + corners
        allp.sort(key=lambda q: math.atan2(q[1] - iy, q[0] - ix))
        x0, y0 = cx - w / 2, cy - h / 2
        for k in range(len(allp)):
            A, B = allp[k], allp[(k + 1) % len(allp)]
            tri = [(ix, iy), A, B]
            bx0 = int(max(0, min(q[0] for q in tri))); by0 = int(max(0, min(q[1] for q in tri)))
            bx1 = int(min(w, max(q[0] for q in tri)) + 1); by1 = int(min(h, max(q[1] for q in tri)) + 1)
            if bx1 - bx0 < 3 or by1 - by0 < 3:
                continue
            sub = pygame.Surface((bx1 - bx0, by1 - by0), pygame.SRCALPHA)
            sub.blit(img, (-bx0, -by0))
            msk = pygame.Surface(sub.get_size(), pygame.SRCALPHA)
            msk.fill((255, 255, 255, 0))
            pygame.draw.polygon(msk, (255, 255, 255, 255), [(q[0] - bx0, q[1] - by0) for q in tri])
            sub.blit(msk, (0, 0), special_flags=pygame.BLEND_RGBA_MULT)
            pygame.draw.aalines(sub, (230, 240, 255), True, [(q[0] - bx0, q[1] - by0) for q in tri])
            mx = (tri[0][0] + tri[1][0] + tri[2][0]) / 3; my = (tri[0][1] + tri[1][1] + tri[2][1]) / 3
            dx, dy = mx - ix, my - iy
            L = math.hypot(dx, dy) or 1
            sp = R.uniform(0.25, 0.8) * self.H
            self.shards.append(Shard(sub, x0 + (bx0 + bx1) / 2, y0 + (by0 + by1) / 2,
                                     dx / L * sp * 0.8 + p.vx * 0.2, -abs(dy / L) * sp * 0.5 - R.uniform(0.15, 0.6) * self.H,
                                     R.uniform(-500, 500), R.uniform(1.0, 1.8)))
        for _ in range(14 if p.kind != "icon" else 6):     # 반짝이 가루
            self.sparks.append([x0 + ix, y0 + iy, R.uniform(-1, 1) * self.H * 0.7, -R.uniform(0.2, 1) * self.H * 0.8, R.uniform(0.3, 0.7)])
        self.events.append((t, self.sounds[R.randrange(3)]))
        self.shake = max(self.shake, 1.0 if p.kind == "win" else 0.5)

    def update_draw(self, out, t, t0, dt):
        """t0: 깨지기 시작한 시각"""
        W, H = self.W, self.H
        R = self.rnd
        el = t - t0
        out.blit(self.broken, (0, 0))
        for p in self.pieces:           # 아직 안 떨어진 것
            if p.state == "wait":
                if el >= p.delay:
                    p.state = "fall"
                    p.vx = R.uniform(-0.05, 0.05) * W
                    p.vy = -R.uniform(0.0, 0.12) * H
                    p.va = R.uniform(-90, 90) if p.kind != "win" else R.uniform(-30, 30)
                else:
                    jig = (R.uniform(-2, 2), R.uniform(-2, 2)) if el > p.delay - 0.25 else (0, 0)
                    out.blit(p.surf, (p.ox + jig[0], p.oy + jig[1]))
        for p in self.pieces:           # 떨어지는 것
            if p.state != "fall":
                continue
            p.vy += self.g * dt
            p.x += p.vx * dt; p.y += p.vy * dt; p.a += p.va * dt
            img = pygame.transform.rotate(p.surf, p.a)
            cx = p.x + p.w / 2; cy = p.y + p.h / 2
            if cy + img.get_height() / 2 >= H:
                cy = H - img.get_height() / 2
                p.state = "done"
                self._break(p, img, cx, cy, t)
                continue
            out.blit(img, (cx - img.get_width() / 2, cy - img.get_height() / 2))
        alive = []
        for s in self.shards:
            s.vy += self.g * dt
            s.x += s.vx * dt; s.y += s.vy * dt; s.a += s.va * dt
            s.life -= dt
            if s.life <= 0 or s.y > H + 200:
                continue
            alive.append(s)
            img = pygame.transform.rotate(s.img, s.a)
            if s.life < 0.4:
                img.set_alpha(int(255 * s.life / 0.4))
            out.blit(img, (s.x - img.get_width() / 2, s.y - img.get_height() / 2))
        self.shards = alive
        sp = []
        for k in self.sparks:
            k[3] += self.g * dt; k[0] += k[2] * dt; k[1] += k[3] * dt; k[4] -= dt
            if k[4] > 0:
                sp.append(k)
                pygame.draw.line(out, (235, 245, 255), (k[0], k[1]), (k[0] - k[2] * 0.015, k[1] - k[3] * 0.015), 2)
        self.sparks = sp
        # 화면 흔들림
        off = (0, 0)
        if self.shake > 0.01:
            m = self.shake * H * 0.012
            off = (int(R.uniform(-m, m)), int(R.uniform(-m, m)))
            self.shake *= math.exp(-dt * 7)
        return off

    def finished(self):
        return all(p.state == "done" for p in self.pieces) and not self.shards and not self.sparks
