# 맥(macOS)용: 배경화면·바탕화면 아이콘·창·메뉴 막대/Dock을 읽어서 장면을 다시 만듦
import os, io, sys, subprocess, plistlib, tempfile
import numpy as np
import pygame

IS_MAC = sys.platform == "darwin"


_ERR = {"v": ""}


def _run(args, t=5):
    try:
        r = subprocess.run(args, capture_output=True, timeout=t)
        _ERR["v"] = r.stderr.decode("utf-8", "ignore")[:200]
        return r.stdout if r.returncode == 0 else None
    except Exception as ex:
        _ERR["v"] = repr(ex)
        return None


def _defaults(domain):
    out = _run(["defaults", "export", domain, "-"], 3)
    try:
        return plistlib.loads(out) if out else {}
    except Exception:
        return {}


# ---------------------------------------------------------------- 권한
def screen_access():
    """화면 기록 권한이 있는지"""
    try:
        import Quartz
        return bool(Quartz.CGPreflightScreenCaptureAccess())
    except Exception:
        return True


def request_access():
    try:
        import Quartz
        Quartz.CGRequestScreenCaptureAccess()
    except Exception:
        pass


# ---------------------------------------------------------------- 화면 크기 (포인트 단위)
_FRAMES = {"v": None}


def remember_frames():
    """메뉴 막대·Dock을 숨기기 전에 크기를 기억해 둠"""
    _FRAMES["v"] = _frames_now()


def screen_frames():
    return _FRAMES["v"] or _frames_now()


def _frames_now():
    """(W, H, 메뉴 막대 높이, Dock (쪽, 두께))"""
    try:
        from AppKit import NSScreen
        s = NSScreen.mainScreen(); f = s.frame(); v = s.visibleFrame()
        W, H = int(f.size.width), int(f.size.height)
        mb = int(H - (v.origin.y + v.size.height))
        dock = ("bottom", int(v.origin.y))
        if v.origin.x > 0: dock = ("left", int(v.origin.x))
        elif v.origin.x + v.size.width < W: dock = ("right", int(W - v.origin.x - v.size.width))
        return W, H, mb, dock
    except Exception:
        return None


# ---------------------------------------------------------------- 배경화면
def wallpaper(W, H):
    path = None
    try:
        from AppKit import NSWorkspace, NSScreen
        url = NSWorkspace.sharedWorkspace().desktopImageURLForScreen_(NSScreen.mainScreen())
        path = str(url.path()) if url else None
    except Exception:
        path = None
    if not path or not os.path.isfile(path):
        return None
    img = None
    try:
        img = pygame.image.load(path).convert()
    except Exception:
        tmp = os.path.join(tempfile.gettempdir(), "peel_wall.png")       # heic 등은 sips로 png 변환
        _run(["sips", "-s", "format", "png", path, "--out", tmp], 15)
        try:
            img = pygame.image.load(tmp).convert()
        except Exception:
            img = None
    if img is None:
        return None
    iw, ih = img.get_size(); k = max(W / iw, H / ih)                    # 화면 채우기
    sw, sh = int(round(iw * k)), int(round(ih * k))
    out = pygame.Surface((W, H)); out.blit(pygame.transform.smoothscale(img, (sw, sh)), ((W - sw) // 2, (H - sh) // 2))
    return out


# ---------------------------------------------------------------- 바탕화면 아이콘 (Finder)
_FINDER = '''tell application "Finder"
set out to ""
repeat with i in (get every item of desktop)
try
set p to desktop position of i
set out to out & (POSIX path of (i as alias)) & tab & (displayed name of i) & tab & (item 1 of p) & tab & (item 2 of p) & linefeed
end try
end repeat
return out
end tell'''


def _icon_image(path, s):
    try:
        from AppKit import NSWorkspace, NSBitmapImageRep
        im = NSWorkspace.sharedWorkspace().iconForFile_(path)
        im.setSize_((s * 2, s * 2))
        rep = NSBitmapImageRep.imageRepWithData_(im.TIFFRepresentation())
        png = bytes(rep.representationUsingType_properties_(4, None))      # NSPNGFileType
        return pygame.transform.smoothscale(pygame.image.load(io.BytesIO(png), "a.png").convert_alpha(), (s, s))
    except Exception:
        surf = pygame.Surface((s, s), pygame.SRCALPHA)
        pygame.draw.rect(surf, (235, 235, 240), (s * 0.18, s * 0.08, s * 0.64, s * 0.84), border_radius=4)
        return surf


def _label(text, width, size):
    f = pygame.font.SysFont("applesdgothicneo,helveticaneue,arial", size)
    words, lines, cur = list(text), [], ""
    for ch in words:                                        # 글자 단위 줄바꿈 (한글 포함), 최대 2줄
        if f.size(cur + ch)[0] > width - 6 and cur:
            lines.append(cur); cur = ch
            if len(lines) == 2: break
        else:
            cur += ch
    if len(lines) < 2 and cur: lines.append(cur)
    if len(lines) == 2 and len("".join(lines)) < len(text): lines[1] = lines[1][:-1] + "…"
    out = pygame.Surface((width, (size + 3) * len(lines) + 2), pygame.SRCALPHA)
    for i, ln in enumerate(lines):
        sh = f.render(ln, True, (0, 0, 0)); tx = f.render(ln, True, (255, 255, 255))
        x = (width - tx.get_width()) // 2
        out.blit(sh, (x + 1, i * (size + 3) + 1)); out.blit(tx, (x, i * (size + 3)))
    return out


def _desktop_items_finder(log):
    """Finder에게 바탕화면 파일과 위치를 물어봄 (처음엔 '제어 허용' 창이 떠서 기다림)"""
    out = _run(["osascript", "-e", _FINDER], 25)
    if out is None:
        log("mac finder 실패:", _ERR["v"]); return None
    items = []
    for line in out.decode("utf-8", "ignore").splitlines():
        parts = line.split("\t")
        if len(parts) < 4:
            continue
        try:
            items.append((parts[0], parts[1], float(parts[2]), float(parts[3])))
        except ValueError:
            pass
    log("mac finder 항목", len(items))
    return items


def _desktop_items_folder(W, H, s, cw, log):
    """예비: 바탕화면 폴더를 직접 읽고, 위치는 .DS_Store(없으면 Finder 기본 배치: 오른쪽 위부터)"""
    d = os.path.expanduser("~/Desktop")
    try:
        names = sorted(n for n in os.listdir(d) if not n.startswith("."))
    except Exception as ex:
        log("mac 바탕화면 폴더 못 읽음:", ex); return []
    pos = {}
    try:
        from ds_store import DSStore
        with DSStore.open(os.path.join(d, ".DS_Store"), "r") as ds:
            for e in ds:
                if e.code == b"Iloc":
                    pos[e.filename] = tuple(e.value)
    except Exception:
        pass
    show_ext = bool(_defaults("NSGlobalDomain").get("AppleShowAllExtensions", False))
    fr = screen_frames(); mb = fr[2] if fr else 25
    rows = max(1, int((H - mb - 20) // (s + 48)))
    items = []
    for i, n in enumerate(names):
        disp = n if show_ext or os.path.isdir(os.path.join(d, n)) and not n.endswith(".app") else os.path.splitext(n)[0]
        if n in pos:
            x, y = pos[n]
        else:
            col, row = divmod(i, rows)
            x = W - 16 - cw / 2 - col * (cw + 8); y = mb + 14 + s / 2 + row * (s + 48)
        items.append((os.path.join(d, n), disp, float(x), float(y)))
    log("mac 폴더 항목", len(items), "위치 기록", len(pos))
    return items


def desktop_icons(W, H, log=lambda *a: None):
    st = _defaults("com.apple.finder").get("DesktopViewSettings", {}).get("IconViewSettings", {})
    s = int(st.get("iconSize", 64)); ts = int(st.get("textSize", 12))
    cw = max(s + 36, 92)
    items = _desktop_items_finder(log)
    if items:
        log("mac finder 첫 위치", items[0][2:])
        ok = [it for it in items if -cw < it[2] < W + cw and -s < it[3] < H + s]
        if not ok:                                    # 위치가 화면 밖으로만 나오면 폴더 방식으로
            log("mac finder 위치가 화면 밖 → 폴더 방식"); items = None
    if not items:
        items = _desktop_items_folder(W, H, s, cw, log)
    icons = []
    for path, name, x, y in items:
        ic = _icon_image(path, s); lb = _label(name, cw, ts + 1)
        tile = pygame.Surface((cw, s + 4 + lb.get_height()), pygame.SRCALPHA)
        tile.blit(ic, ((cw - s) // 2, 0)); tile.blit(lb, (0, s + 4))
        r = (int(x - cw / 2), int(y - s / 2), tile.get_width(), tile.get_height())
        if r[0] + r[2] > 0 and r[1] + r[3] > 0 and r[0] < W and r[1] < H:
            icons.append((tile, r))
        if len(icons) >= 60:
            break
    return icons


# ---------------------------------------------------------------- 열린 창 (Quartz)
def _cg_to_surface(img):
    import Quartz
    w, h = Quartz.CGImageGetWidth(img), Quartz.CGImageGetHeight(img)
    bpr = Quartz.CGImageGetBytesPerRow(img)
    data = bytes(Quartz.CGDataProviderCopyData(Quartz.CGImageGetDataProvider(img)))
    a = np.frombuffer(data, np.uint8)[: bpr * h].reshape(h, bpr // 4, 4)[:, :w]
    rgba = np.ascontiguousarray(a[..., [2, 1, 0, 3]])
    return pygame.image.frombuffer(rgba.tobytes(), (w, h), "RGBA").convert_alpha()


def windows(W, H, log=lambda *a: None):
    if not screen_access():
        log("mac: 화면 기록 권한 없음 → 창은 빼고 배경·아이콘만")
        return []
    try:
        import Quartz
    except Exception:
        return []
    opts = Quartz.kCGWindowListOptionOnScreenOnly | Quartz.kCGWindowListExcludeDesktopElements
    info = Quartz.CGWindowListCopyWindowInfo(opts, Quartz.kCGNullWindowID) or []
    me = os.getpid(); wins = []
    for d in info:
        try:
            if int(d.get("kCGWindowLayer", 1)) != 0 or int(d.get("kCGWindowOwnerPID", 0)) == me:
                continue
            if float(d.get("kCGWindowAlpha", 1)) < 0.5:
                continue
            b = d["kCGWindowBounds"]; r = (int(b["X"]), int(b["Y"]), int(b["Width"]), int(b["Height"]))
            if r[2] < 120 or r[3] < 60 or r[0] >= W or r[1] >= H:
                continue
            img = Quartz.CGWindowListCreateImage(Quartz.CGRectNull, Quartz.kCGWindowListOptionIncludingWindow,
                                                 int(d["kCGWindowNumber"]),
                                                 Quartz.kCGWindowImageBoundsIgnoreFraming | Quartz.kCGWindowImageNominalResolution)
            if img is None:
                continue
            surf = _cg_to_surface(img)
            if surf.get_size() != (r[2], r[3]):
                surf = pygame.transform.smoothscale(surf, (r[2], r[3]))
            log("mac win", d.get("kCGWindowOwnerName", ""), r)
            wins.append((surf, r))
            if len(wins) >= 8:
                break
        except Exception as ex:
            log("mac win err", ex)
    return wins


# ---------------------------------------------------------------- 장면
def mac_scene(desk, W, H, inpaint, log=lambda *a: None):
    fr = screen_frames()
    mb, dock = (fr[2], fr[3]) if fr else (25, ("bottom", 0))
    wall = wallpaper(W, H)
    icons = desktop_icons(W, H, log)
    wins = windows(W, H, log)
    if wall is None:
        wall = inpaint(desk, [r for _, r in icons])
    bar = []
    if mb > 0:
        bar.append((desk.subsurface(pygame.Rect(0, 0, W, mb)).copy(), (0, 0, W, mb)))
    side, th = dock
    if th > 4:
        r = {"bottom": (0, H - th, W, th), "left": (0, mb, th, H - mb), "right": (W - th, mb, th, H - mb)}[side]
        bar.append((desk.subsurface(pygame.Rect(r)).copy(), r))
    log("mac scene icons", len(icons), "wins", len(wins), "menubar", mb, "dock", dock)
    return {"wall": wall, "icons": icons, "wins": wins, "bar": bar}


# ---------------------------------------------------------------- 창을 맨 위로, 메뉴 막대·Dock 숨기기
def cover_screen(W, H):
    try:
        from AppKit import NSApp, NSApplication
        app = NSApplication.sharedApplication()
        app.setPresentationOptions_(2 | 8)                  # Dock 숨기기 + 메뉴 막대 숨기기
        for w in app.windows():
            w.setLevel_(25)                                 # 메뉴 막대보다 위
            w.setFrame_display_(((0, 0), (W, H)), True)
        app.activateIgnoringOtherApps_(True)
    except Exception:
        pass


def uncover():
    try:
        from AppKit import NSApplication
        app = NSApplication.sharedApplication(); app.setPresentationOptions_(0)
    except Exception:
        pass


# ---------------------------------------------------------------- 포인터 (손쉬운 사용 설정)
def cursor_setting():
    """(크기 배율 1~4, 채우기 색, 테두리 색)"""
    d = _defaults("com.apple.universalaccess")
    try:
        f = float(d.get("mouseDriverCursorSize", 1.0))
    except Exception:
        f = 1.0

    def col(key, dflt):
        c = d.get(key)
        if isinstance(c, dict) and d.get("cursorIsCustomized", True):
            try:
                return tuple(int(float(c.get(k, 0)) * 255) for k in ("red", "green", "blue"))
            except Exception:
                pass
        return dflt
    return max(1.0, min(4.0, f)), col("cursorFill", (0, 0, 0)), col("cursorOutline", (255, 255, 255))
