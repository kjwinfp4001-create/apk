# 맥: 바탕화면 아이콘(Finder), 창 위치, 메뉴 막대·Dock, 배경화면 읽기
import os, subprocess
import numpy as np
import pygame


def _sh(args, timeout=6):
    try:
        r = subprocess.run(args, capture_output=True, text=True, timeout=timeout)
        return r.stdout
    except Exception:
        return ""


FINDER = '''
tell application "Finder"
	set s to 64
	try
		set s to icon size of icon view options of window of desktop
	end try
	set out to (s as text) & linefeed
	repeat with i in (every item of desktop)
		try
			set p to desktop position of i
			set out to out & ((item 1 of p) as text) & "," & ((item 2 of p) as text) & linefeed
		end try
	end repeat
	return out
end tell
'''


def desktop_icons(W, H):
    """바탕화면 아이콘 칸들 [(x,y,w,h)] (Finder에 물어봄, 처음엔 허용 창이 뜸)"""
    txt = _sh(["osascript", "-e", FINDER])
    lines = [l.strip() for l in txt.splitlines() if l.strip()]
    if not lines:
        return []
    try:
        s = int(float(lines[0]))
    except Exception:
        s = 64
    out = []
    for l in lines[1:]:
        try:
            px, py = [float(v) for v in l.split(",")[:2]]
        except Exception:
            continue
        w = s + 40; h = s + 34
        r = pygame.Rect(int(px - w / 2), int(py - s / 2 - 3), int(w), int(h)).clip(pygame.Rect(0, 0, W, H))
        if r.w > 10 and r.h > 10:
            out.append(tuple(r))
    return out


def screen_info():
    from AppKit import NSScreen
    scr = NSScreen.mainScreen()
    fr = scr.frame(); vf = scr.visibleFrame()
    W, H = fr.size.width, fr.size.height
    menu = H - (vf.origin.y + vf.size.height)
    dock_b = vf.origin.y
    dock_l = vf.origin.x
    dock_r = W - (vf.origin.x + vf.size.width)
    return scr, menu, dock_b, dock_l, dock_r


def window_list(W, H):
    """앞에서부터 보이는 일반 창들 [(rect, 이름)] 과 Dock 창 자리"""
    import Quartz
    me = os.getpid()
    info = Quartz.CGWindowListCopyWindowInfo(
        Quartz.kCGWindowListOptionOnScreenOnly | Quartz.kCGWindowListExcludeDesktopElements, Quartz.kCGNullWindowID) or []
    wins, docks = [], []
    for d in info:
        try:
            if int(d.get("kCGWindowOwnerPID", 0)) == me:
                continue
            b = d.get("kCGWindowBounds") or {}
            r = (int(b.get("X", 0)), int(b.get("Y", 0)), int(b.get("Width", 0)), int(b.get("Height", 0)))
            layer = int(d.get("kCGWindowLayer", 0))
            owner = str(d.get("kCGWindowOwnerName", ""))
            alpha = float(d.get("kCGWindowAlpha", 1))
            if owner == "Dock" and layer >= 20 and r[2] < W * 0.98:
                docks.append(r)
                continue
            if layer != 0 or alpha < 0.05 or owner in ("Window Server", "Dock"):
                continue
            if r[2] < 120 or r[3] < 60:
                continue
            if r[2] >= W * 0.99 and r[3] >= H * 0.99 and alpha < 0.99:
                continue                      # 투명 전체화면 덮개
            wins.append((r, owner))
        except Exception:
            continue
    return wins, docks


def wallpaper_image(scr):
    try:
        from AppKit import NSWorkspace
        u = NSWorkspace.sharedWorkspace().desktopImageURLForScreen_(scr)
        p = u.path() if u else None
        if p and os.path.isfile(p):
            return p
    except Exception:
        pass
    return None


def mac_scene(shot, mon, W, H, finish_scene, render_wallpaper, load_image_any, black_ratio, log):
    shot_a = pygame.surfarray.array3d(shot).transpose(1, 0, 2)
    covered = np.zeros((H, W), bool)
    scr, menu, dock_b, dock_l, dock_r = screen_info()
    sc = W / max(1.0, scr.frame().size.width)       # 점 → 화면 픽셀 비율 (보통 1)

    # 메뉴 막대 + Dock (움직이지 않는 막대)
    bar = []
    def add_bar(r):
        r = pygame.Rect([int(v * sc) for v in r]).clip(pygame.Rect(0, 0, W, H))
        if r.w > 4 and r.h > 4:
            bar.append((shot.subsurface(r).copy(), tuple(r)))
    if menu > 2:
        add_bar((0, 0, W / sc, menu))
    wins_l, docks = window_list(W / sc, H / sc)
    if docks:
        for r in docks:
            add_bar(r)
    else:
        if dock_b > 2: add_bar((0, H / sc - dock_b, W / sc, dock_b))
        if dock_l > 2: add_bar((0, 0, dock_l, H / sc))
        if dock_r > 2: add_bar((W / sc - dock_r, 0, dock_r, H / sc))
    for _, r in bar:
        covered[r[1]:r[1] + r[3], r[0]:r[0] + r[2]] = True

    # 창: 화면 사진에서 잘라 쓰고, 위 창에 가려진 부분은 그 창 색으로 채움
    wins = []
    for r0, owner in wins_l:
        r = pygame.Rect([int(v * sc) for v in r0]).clip(pygame.Rect(0, menu * sc if menu > 2 else 0, W, H))
        if r.w < 60 or r.h < 40:
            continue
        x, y, w, h = r
        vis = ~covered[y:y + h, x:x + w]
        if vis.mean() < 0.15:
            covered[y:y + h, x:x + w] = True
            continue
        sh = shot_a[y:y + h, x:x + w].copy()
        if (~vis).any():
            col = np.median(sh[vis], axis=0)
            sh[~vis] = col.astype(np.uint8)
        img = pygame.image.frombuffer(np.ascontiguousarray(sh).tobytes(), (w, h), "RGB").convert()
        if black_ratio(img) > 0.85:
            continue
        covered[y:y + h, x:x + w] = True
        wins.append((img, tuple(r)))
        log("mac win", owner, tuple(r))
        if len(wins) >= 8:
            break
    wins.reverse()                       # 아래 창부터

    # 바탕화면 아이콘 (창에 가려진 건 빼기)
    icons = []
    for r in desktop_icons(W / sc, H / sc):
        rr = pygame.Rect([int(v * sc) for v in r])
        cx, cy = rr.centerx, rr.y + rr.h // 3
        if 0 <= cx < W and 0 <= cy < H and covered[cy, cx]:
            continue
        icons.append(tuple(rr))
    log("mac icons", len(icons), "wins", len(wins), "menu", menu, "dock", dock_b, dock_l, dock_r)

    wall = None
    p = wallpaper_image(scr)
    if p:
        img = load_image_any(p)
        if img is not None:
            try:
                wall = render_wallpaper(img, 10, 0, (0, 0, 0), W, H)
            except Exception:
                wall = None
    return finish_scene(shot, wall, icons, wins, bar, W, H)
