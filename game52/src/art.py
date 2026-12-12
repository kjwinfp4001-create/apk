"""art.py - 코드로 그려 만든 픽셀 아트 에셋(스프라이트, 배경 레이어). 모두 캐시되어 재사용된다."""
import math
import random

import pygame

from core import W, H, SURF_Y, FLOOR_Y, lerp_col, mul_col, clamp
from data import ARTIFACT_COLORS

OUT = (8, 20, 46)


def S(w, h):
    return pygame.Surface((w, h), pygame.SRCALPHA)


def outline(s, col=OUT):
    m = pygame.mask.from_surface(s)
    o = m.to_surface(setcolor=col + (255,), unsetcolor=(0, 0, 0, 0))
    r = S(s.get_width() + 2, s.get_height() + 2)
    for dx, dy in ((0, 1), (2, 1), (1, 0), (1, 2)):
        r.blit(o, (dx, dy))
    r.blit(s, (1, 1))
    return r


# ------------------------------------------------------------------ 돌고래
def dolphin_frame(phase, mood="swim"):
    s = S(46, 30)
    wob = math.sin(phase)
    wy = wob * 4
    body, dk, belly, hi = (98, 158, 208), (58, 108, 168), (214, 234, 246), (160, 208, 238)
    pygame.draw.polygon(s, dk, [(7, 15 + wy * .6), (1, 10 + wy * 1.5), (3, 15 + wy * 1.5), (1, 20 + wy * 1.5)])
    pygame.draw.polygon(s, body, [(14, 11), (14, 20), (7, 16 + wy * .6), (7, 14 + wy * .6)])
    pygame.draw.ellipse(s, body, (10, 8, 30, 14))
    pygame.draw.ellipse(s, belly, (13, 15, 26, 6))
    pygame.draw.rect(s, body, (36, 13, 9, 4))
    pygame.draw.rect(s, belly, (36, 17, 9, 1))
    pygame.draw.polygon(s, dk, [(19, 9), (27, 9), (22, 1 - wob)])
    pygame.draw.polygon(s, dk, [(25, 19), (31, 19), (23, 27 + wob * 1.5)])
    pygame.draw.line(s, hi, (15, 11), (33, 10))
    ey = (15, 20, 40)
    if mood == "happy":
        for p in ((32, 13), (33, 12), (34, 12), (35, 13)):
            s.set_at(p, ey)
        for p in ((40, 18), (41, 19), (42, 19), (43, 18)):
            s.set_at(p, ey)
        s.set_at((30, 15), (255, 150, 160)); s.set_at((31, 15), (255, 150, 160))
    elif mood == "sad":
        pygame.draw.rect(s, ey, (33, 12, 2, 2))
        pygame.draw.line(s, ey, (31, 12), (35, 9))
        s.set_at((34, 15), (150, 210, 255)); s.set_at((34, 16), (150, 210, 255))
        for p in ((41, 19), (42, 18), (43, 18)):
            s.set_at(p, ey)
    elif mood == "hit":
        pygame.draw.line(s, ey, (32, 11), (35, 14)); pygame.draw.line(s, ey, (35, 11), (32, 14))
        pygame.draw.line(s, ey, (40, 18), (44, 18))
        s.fill((130, 0, 0, 0), special_flags=pygame.BLEND_RGB_ADD)
    elif mood == "shock":                                   # 충격: 휘둥그레진 눈과 벌어진 입
        pygame.draw.circle(s, (240, 244, 250), (34, 13), 3)
        s.set_at((34, 13), ey); s.set_at((34, 14), ey)
        pygame.draw.line(s, ey, (31, 8), (36, 9))
        pygame.draw.rect(s, ey, (41, 17, 3, 3))
    elif mood == "dash":
        pygame.draw.line(s, ey, (32, 12), (35, 12))
        pygame.draw.line(s, ey, (40, 18), (44, 18))
    else:
        pygame.draw.rect(s, ey, (33, 12, 2, 2)); s.set_at((33, 12), (255, 255, 255))
        pygame.draw.line(s, ey, (40, 18), (44, 18))
    return outline(s)


def whale_frame(phase, mood="sad"):
    s = S(170, 84)
    wy = math.sin(phase) * 6
    body, dk, belly = (72, 108, 166), (44, 72, 126), (176, 204, 232)
    pygame.draw.polygon(s, dk, [(46, 38 + wy * .3), (20, 30 + wy), (4, 14 + wy * 1.6), (12, 34 + wy * 1.4), (12, 46 + wy * 1.4), (4, 66 + wy * 1.6), (20, 54 + wy)])
    pygame.draw.polygon(s, body, [(54, 26), (54, 58), (22, 44 + wy * .7), (22, 38 + wy * .7)])
    pygame.draw.ellipse(s, body, (36, 12, 128, 58))
    pygame.draw.ellipse(s, belly, (44, 42, 114, 26))
    pygame.draw.rect(s, body, (60, 44, 80, 4))
    for i in range(7):
        pygame.draw.line(s, (150, 180, 214), (94 + i * 7, 50), (92 + i * 7, 64))
    pygame.draw.polygon(s, dk, [(86, 58), (112, 60), (92, 82 + wy * .3)])
    pygame.draw.polygon(s, dk, [(78, 15), (94, 15), (84, 5)])
    pygame.draw.line(s, (118, 150, 200), (50, 20), (140, 16), 2)
    pygame.draw.line(s, (20, 28, 56), (118, 54), (152, 46))
    ey = (12, 16, 36)
    if mood == "happy":
        for p in ((133, 37), (134, 35), (135, 34), (136, 34), (137, 35), (138, 37)):
            s.set_at(p, ey); s.set_at((p[0], p[1] + 1), ey)
        s.set_at((132, 44), (255, 160, 170)); s.set_at((133, 44), (255, 160, 170)); s.set_at((134, 44), (255, 160, 170))
        pygame.draw.line(s, ey, (120, 52), (146, 46)); pygame.draw.line(s, ey, (146, 46), (150, 42))
    else:
        pygame.draw.ellipse(s, ey, (132, 34, 6, 7))
        s.set_at((133, 35), (255, 255, 255)); s.set_at((134, 35), (255, 255, 255))
        pygame.draw.line(s, ey, (128, 34), (140, 29), 2) if mood == 'sad' else None
    return outline(s)


_BONE, _BONE_D = (214, 200, 160), (150, 136, 104)


def _rot_whale(seed, var, hide=False, dark=0.0, rib_glitch=False):
    rnd = random.Random(seed * 7 + var)
    ph = seed * 0.9
    base = whale_frame(ph, "sad").copy()
    s = S(190, 100)
    out = S(190, 100)
    # 몸통을 회청색으로 탁하게
    tones = [((70, 84, 100), (48, 58, 74), (150, 150, 140)),
             ((64, 88, 92), (42, 62, 68), (140, 152, 140)),
             ((78, 78, 98), (52, 52, 72), (152, 146, 150))][var]
    for x in range(170):
        for y in range(84):
            r, g, b, a = base.get_at((x, y))
            if a:
                lum = (r + g + b) / 3
                c = tones[2] if lum > 150 else (tones[1] if lum < 85 else tones[0])
                s.set_at((x + 10, y + 8), (*c, a))
    # 꼬리 지느러미 찢김: 몸 밖 파편 지우기
    for _ in range(6):
        x, y = rnd.randint(14, 40), rnd.randint(24, 78)
        pygame.draw.rect(s, (0, 0, 0, 0), (x, y, rnd.randint(2, 4), rnd.randint(2, 4)))
    # 갈비뼈가 드러난 창
    rx, ry = 52 + var * 3, 40
    pygame.draw.ellipse(s, (14, 22, 34), (rx, ry, 62, 30))
    pygame.draw.ellipse(s, (40, 100, 120), (rx + 6, ry + 6, 50, 18))          # 안쪽 푸른빛
    for i in range(6):
        x = rx + 6 + i * 9
        pygame.draw.arc(s, _BONE, (x, ry - 2, 14, 34), math.radians(100), math.radians(260), 2)
        pygame.draw.arc(s, _BONE_D, (x + 2, ry - 2, 14, 34), math.radians(100), math.radians(260), 1)
    pygame.draw.line(s, _BONE_D, (rx + 4, ry + 14), (rx + 58, ry + 14))        # 척추
    # 찢긴 살 가장자리
    for i in range(14):
        a = i / 14 * math.tau
        px = rx + 31 + math.cos(a) * (32 + rnd.randint(-2, 4)); py = ry + 15 + math.sin(a) * (16 + rnd.randint(-2, 4))
        pygame.draw.rect(s, (92, 58, 70), (int(px), int(py), 3, 2))
    # 등 가시(뼈)
    for i in range(6):
        x = 66 + i * 11; yb = 21 + abs(i - 2.5) * 1.5
        h = 11 + rnd.randint(0, 7) if i != 2 else 17
        pygame.draw.polygon(s, _BONE, [(x, yb + 4), (x + 5, yb + 4), (x + 2 + rnd.randint(-2, 2), yb - h)])
        pygame.draw.line(s, _BONE_D, (x + 4, yb + 3), (x + 3, yb - h + 3))
    # 금과 상처
    for _ in range(6 + var * 2):
        x, y = rnd.randint(60, 150), rnd.randint(24, 52)
        pts = [(x, y)]
        for _ in range(4):
            x += rnd.randint(-6, 8); y += rnd.randint(2, 6); pts.append((x, y))
        pygame.draw.lines(s, (28, 20, 30), False, pts, 1)
        pygame.draw.lines(s, (110, 70, 84), False, [(a + 1, b) for a, b in pts][:3], 1)
    if not hide:
        # 열린 입과 이빨 (원래 입선에서 아래턱이 벌어진 모습)
        pygame.draw.polygon(s, (22, 12, 22), [(128, 62), (169, 50), (173, 61), (141, 73)])
        for i in range(8):
            u = i / 7
            x, y = 130 + 38 * u, 61.5 - 11.5 * u
            pygame.draw.polygon(s, (232, 228, 214), [(x - 2, y), (x + 2, y - 1), (x, y + 5)])
            x2, y2 = 143 + 29 * u, 72.5 - 11 * u
            pygame.draw.polygon(s, (232, 228, 214), [(x2 - 2, y2), (x2 + 2, y2 - 1), (x2 + 1, y2 - 5)])
        # 눈(처진 눈 + 눈물)
        ex, ey = 146, 42
        pygame.draw.ellipse(s, (210, 214, 214), (ex - 4, ey - 3, 9, 7))
        pygame.draw.circle(s, (30, 30, 40), (ex, ey), 2)
        pygame.draw.line(s, (40, 40, 50), (ex - 6, ey - 4), (ex + 5, ey - 2))
        for k in range(7):
            pygame.draw.line(s, (130, 200, 230), (ex - 3, ey + 4 + k * 3), (ex - 3, ey + 6 + k * 3))
        pygame.draw.line(s, (130, 200, 230), (ex + 3, ey + 4), (ex + 3, ey + 14))
    if hide:                                              # 얼굴: 어둠과 늘어진 해초로 자연스럽게 가린다
        for x in range(112, 184):
            for y in range(14, 84):
                r, g, b, a = s.get_at((x, y))
                if a:
                    k = max(0.12, 1.0 - (x - 112) / 38.0 * 0.95) if x < 150 else 0.12
                    k = min(k, 1.0)
                    s.set_at((x, y), (int(r * k), int(g * k), int(b * k), a))
        for i in range(11):
            x = 122 + i * 5 + rnd.randint(-1, 1)
            top = 20 + rnd.randint(0, 10) + abs(i - 5)
            ln = rnd.randint(30, 52)
            pts = [(x + math.sin(j * 0.5 + seed * 0.9 + i) * 2.5, top + j * 1.4) for j in range(int(ln / 1.4))]
            pygame.draw.lines(s, rnd.choice(((8, 10, 18), (14, 20, 34), (20, 44, 58))), False, pts, rnd.choice((2, 2, 3)))
        pygame.draw.rect(s, (230, 20, 40), (148, 43 + int(math.sin(seed) * 1), 3, 2))   # 틈 사이로 보이는 붉은 눈빛
        pygame.draw.rect(s, (255, 150, 150), (149, 43, 1, 1))
    # 뒤로 길게 늘어진 해초 같은 가닥들 (몸에서 흘러나와 흔들린다)
    for i in range(9):
        x0 = rnd.randint(40, 110); y0 = rnd.randint(34, 70)
        pts = []
        for j in range(22):
            pts.append((x0 - j * 3.6, y0 + math.sin(j * 0.45 + seed * 0.9 + i) * 6 + j * rnd.choice((0.3, 0.6, 0.9)) * 0.7))
        col = rnd.choice(((14, 18, 30), (24, 34, 52), (34, 84, 100)))
        pygame.draw.lines(s, col, False, pts, rnd.choice((2, 2, 3)))
        if i % 3 == 0:
            pygame.draw.circle(s, (90, 210, 230), (int(pts[-1][0]), int(pts[-1][1])), 2)
    if rib_glitch:
        rx2, ry2 = rx - 4, ry - 6
        for x in range(rx2, rx2 + 72):
            for y in range(ry2, ry2 + 44):
                r, g, b, a = s.get_at((x, y))
                if a and (x - rx - 31) ** 2 / 36.0 ** 2 + (y - ry - 15) ** 2 / 22.0 ** 2 <= 1.0:
                    c = rnd.choice(((6, 4, 12), (6, 4, 12), (18, 6, 20), (120, 10, 40), (10, 200, 210), (60, 60, 70)))
                    if rnd.random() < 0.55:
                        s.set_at((x, y), (*c, 255))
        for _ in range(26):
            bx, by = rnd.randint(rx2, rx2 + 60), rnd.randint(ry2 + 2, ry2 + 40)
            pygame.draw.rect(s, rnd.choice(((6, 4, 12), (200, 10, 50), (10, 210, 220), (6, 4, 12))), (bx, by, rnd.randint(4, 18), rnd.randint(1, 4)))
    if dark:
        for x in range(190):
            for y in range(100):
                r, g, b, a = s.get_at((x, y))
                if a:
                    lum = (r + g + b) / 3
                    s.set_at((x, y), (int(lum * (0.55 - dark * 0.2) + 24 * dark), int(lum * (0.42 - dark * 0.2) + 6), int(lum * (0.5 - dark * 0.2) + 14), a))
    if hide and dark:                                      # 붉은 눈빛은 어두워지지 않게 다시 그린다
        pygame.draw.rect(s, (255, 30, 50), (148, 43, 3, 2))
        pygame.draw.rect(s, (255, 170, 170), (149, 43, 1, 1))
    return outline(s, (6, 10, 20))



def _glitch(img, seed, strength=1.0):
    rnd = random.Random(seed * 131 + 7)
    w, h = img.get_size()
    out = pygame.Surface((w, h), pygame.SRCALPHA)
    # RGB 분리 (빨강은 왼쪽, 청록은 오른쪽으로 어긋남)
    dx = int(rnd.choice((2, 3, 4)) * strength)
    red = img.copy(); cy = img.copy()
    red.fill((255, 40, 70, 255), special_flags=pygame.BLEND_RGBA_MULT)
    cy.fill((40, 255, 240, 255), special_flags=pygame.BLEND_RGBA_MULT)
    out.blit(red, (-dx, 0)); out.blit(cy, (dx, 0), special_flags=pygame.BLEND_RGBA_ADD)
    out.blit(img, (0, 0))
    # 가로 띠 밀림
    res = out.copy()
    for _ in range(rnd.randint(4, 7)):
        y = rnd.randint(0, h - 8); bh = min(rnd.randint(3, 12), h - y); off = rnd.choice((-1, 1)) * rnd.randint(4, 22)
        band = out.subsurface((0, y, w, bh)).copy()
        res.fill((0, 0, 0, 0), (0, y, w, bh))
        res.blit(band, (off, y))
    # 몸 일부가 어긋나 복제된 잔상 조각
    for _ in range(rnd.randint(2, 4)):
        x, y = rnd.randint(30, w - 60), rnd.randint(10, h - 30)
        pw, ph = rnd.randint(16, 40), rnd.randint(8, 20)
        piece = out.subsurface((x, y, pw, ph)).copy()
        piece.fill((255, 60, 90, 255) if rnd.random() < .5 else (60, 255, 240, 255), special_flags=pygame.BLEND_RGBA_MULT)
        res.blit(piece, (x + rnd.randint(-14, 14), y + rnd.randint(-8, 8)))
    # 깨진 블록과 스캔라인
    for _ in range(rnd.randint(6, 10)):
        x, y = rnd.randint(0, w - 20), rnd.randint(0, h - 6)
        bw, bh = rnd.randint(6, 30), rnd.randint(1, 4)
        pygame.draw.rect(res, rnd.choice(((255, 0, 60), (0, 230, 230), (8, 0, 16), (240, 240, 240))), (x, y, bw, bh))
    for y in range(0, h, 4):
        res.fill((0, 0, 0, 90), (0, y, w, 1), special_flags=pygame.BLEND_RGBA_SUB) if False else None
    return res

def whale_hidden_frame(seed):
    """뒤틀린 고래: 썩어 가며 갈비뼈가 드러난 몸을 글리치가 가리고, 얼굴은 어둠과 해초에 묻혀 붉은 눈빛만 보인다."""
    base = _rot_whale(seed, 0, True, 0.8, True)
    lvl = (0.0, 0.35, 0.7, 0.5, 0.9, 0.25)[seed % 6]
    return _glitch(base, seed, lvl) if lvl else base


def whale_front_frame(seed):
    """뒤틀린 고래를 정면에서 본 얼굴: 입을 크게 벌리고 달려든다 (점프스케어용). 입 한가운데가 스프라이트 중심."""
    rnd = random.Random(seed + 91)
    W_, H_ = 124, 84
    s = S(W_, H_)
    cx, cy = W_ // 2, H_ // 2
    skin, shade = (74, 46, 62), (44, 26, 40)
    pygame.draw.ellipse(s, shade, (cx - 58, cy - 38, 116, 76))                    # 머리 윤곽
    pygame.draw.ellipse(s, skin, (cx - 54, cy - 36, 108, 68))
    for i in range(9):                                                            # 머리 위 뼈 가시
        x = cx - 40 + i * 10
        h = 10 + rnd.randint(0, 8)
        pygame.draw.polygon(s, _BONE, [(x - 2, cy - 30 + abs(i - 4)), (x + 3, cy - 30 + abs(i - 4)), (x, cy - 30 - h + abs(i - 4) * 2)])
    for i in range(14):                                                           # 금
        x, y = rnd.randint(cx - 50, cx + 50), rnd.randint(cy - 34, cy - 20)
        pygame.draw.lines(s, (20, 10, 18), False, [(x, y), (x + rnd.randint(-4, 4), y + 4), (x + rnd.randint(-5, 5), y + 9)], 1)
    # 입: 바깥에서 안쪽으로 점점 어두워지는 고리 (삼켜지는 터널)
    rings = ((34, 24, (60, 10, 26)), (31, 21, (40, 6, 20)), (26, 17, (24, 3, 12)), (20, 13, (12, 2, 8)), (12, 8, (4, 0, 4)), (5, 3, (0, 0, 0)))
    for rx, ry, c in rings:
        pygame.draw.ellipse(s, c, (cx - rx, cy - ry, rx * 2, ry * 2))
    for i in range(26):                                                           # 입 둘레의 이빨 (안쪽을 향한다)
        ang = i / 26 * math.tau + rnd.uniform(-0.05, 0.05)
        ox, oy = cx + math.cos(ang) * 34, cy + math.sin(ang) * 24
        ln = rnd.randint(7, 11)
        ix, iy = cx + math.cos(ang) * (34 - ln), cy + math.sin(ang) * (24 - ln * 0.7)
        px, py = -math.sin(ang) * 2.4, math.cos(ang) * 2.4
        pygame.draw.polygon(s, (232, 226, 210), [(ox + px, oy + py), (ox - px, oy - py), (ix, iy)])
    for i in range(20):                                                           # 안쪽 두 번째 이빨 고리 (더 깊은 곳)
        ang = i / 20 * math.tau + rnd.uniform(-0.08, 0.08)
        ox, oy = cx + math.cos(ang) * 21, cy + math.sin(ang) * 14.5
        ix, iy = cx + math.cos(ang) * 14, cy + math.sin(ang) * 9.5
        px, py = -math.sin(ang) * 1.6, math.cos(ang) * 1.6
        pygame.draw.polygon(s, (200, 190, 176), [(ox + px, oy + py), (ox - px, oy - py), (ix, iy)])
    for _ in range(9):                                                            # 입 속 어둠에서 쳐다보는 붉은 눈들
        ang = rnd.uniform(0, math.tau); rr = rnd.uniform(0.15, 0.55)
        ex, ey = int(cx + math.cos(ang) * 12 * rr * 2), int(cy + math.sin(ang) * 8 * rr * 2)
        pygame.draw.rect(s, (230, 20, 40), (ex, ey, 2, 1)); pygame.draw.rect(s, (230, 20, 40), (ex + 4, ey, 2, 1))
    for ex in (cx - 40, cx + 40):                                                 # 어둠 속에서 번뜩이는 붉은 눈빛(크게)
        pygame.draw.rect(s, (120, 0, 16), (ex - 5, cy - 32, 11, 7))
        pygame.draw.rect(s, (255, 30, 50), (ex - 4, cy - 31, 9, 5))
        pygame.draw.rect(s, (255, 200, 200), (ex - 1, cy - 30, 3, 2))
    for i in range(10):                                                           # 얼굴 앞으로 늘어진 해초
        x = cx - 50 + i * 11 + rnd.randint(-2, 2)
        pts = [(x + math.sin(j * 0.5 + seed + i) * 2.5, cy - 34 + j * 1.5) for j in range(rnd.randint(14, 26))]
        pygame.draw.lines(s, rnd.choice(((8, 10, 18), (14, 22, 34), (22, 50, 62))), False, pts, rnd.choice((2, 2, 3)))
    img = outline(s, (6, 4, 12))
    return _glitch(img, seed, (0.3, 0.7, 0.5, 0.9, 0.4, 0.8)[seed % 6])


def shrimp_frame(claw=0):
    s = S(34, 28)
    col, lt, dk = (255, 140, 115), (255, 196, 165), (205, 84, 84)
    for (x, y, r) in ((22, 16, 6), (17, 18, 6), (12, 17, 5), (8, 14, 4)):
        pygame.draw.circle(s, col, (x, y), r)
    pygame.draw.polygon(s, dk, [(5, 11), (0, 6), (1, 12), (0, 17)])
    pygame.draw.circle(s, lt, (23, 18), 3)
    for i in range(3):
        pygame.draw.line(s, dk, (12 + i * 4, 22), (11 + i * 4, 26))
    pygame.draw.line(s, dk, (24, 11), (26, 6)); pygame.draw.line(s, dk, (20, 11), (21, 6))
    for ex in (26, 21):
        pygame.draw.circle(s, (255, 255, 255), (ex, 5), 2); s.set_at((ex + 1, 5), (10, 10, 30))
    if claw:
        pygame.draw.line(s, col, (26, 17), (30, 10), 2); pygame.draw.circle(s, dk, (30, 8), 3)
    else:
        pygame.draw.line(s, col, (26, 18), (31, 20), 2); pygame.draw.circle(s, dk, (32, 20), 3)
    pygame.draw.line(s, (80, 20, 40), (25, 17), (27, 18))
    return outline(s, (90, 20, 40))


def crab_frame(claw=0):
    """꽃게: 한쪽 눈이 잘리고 온몸에 상처가 난 늙은 꽃게 (왼쪽을 보고 있다)."""
    s = S(44, 34)
    col, lt, dk = (196, 84, 70), (226, 128, 104), (132, 48, 52)
    scar, bone = (60, 18, 28), (236, 226, 205)
    for dy, x0 in ((0, 8), (4, 6), (8, 7)):                          # 다리 (오른쪽 다리 하나는 부러져 짧다)
        pygame.draw.line(s, dk, (x0 + 4, 22 + dy // 2), (x0 - 4, 28 + dy // 2), 2)
    for i, x0 in enumerate((24, 28, 32)):
        ln = 4 if i == 2 else 8
        pygame.draw.line(s, dk, (x0, 22), (x0 + ln, 29), 2)
    pygame.draw.ellipse(s, col, (8, 12, 28, 16))                      # 등딱지
    pygame.draw.ellipse(s, lt, (13, 14, 18, 7))
    pygame.draw.polygon(s, dk, [(8, 18), (4, 15), (6, 22)])           # 등딱지 가장자리 가시
    pygame.draw.polygon(s, dk, [(36, 18), (40, 15), (38, 22)])
    pygame.draw.line(s, scar, (14, 15), (20, 25), 1)                   # 등딱지의 긴 상처 두 줄
    pygame.draw.line(s, scar, (16, 14), (22, 24), 1)
    pygame.draw.line(s, bone, (15, 17), (17, 21), 1)                   # 상처 사이로 보이는 흰 속살
    pygame.draw.line(s, scar, (28, 17), (33, 22), 1)
    for p in ((26, 22), (30, 15), (12, 23)):                          # 긁힌 자국
        s.set_at(p, scar)
    pygame.draw.rect(s, bone, (31, 20, 3, 1)); pygame.draw.rect(s, dk, (30, 19, 5, 1))   # 깨진 등딱지 조각
    # 눈: 왼쪽 눈자루는 중간에서 잘려 있고, 오른쪽 눈만 남았다
    pygame.draw.line(s, dk, (16, 12), (15, 8), 2)                      # 잘린 눈자루
    pygame.draw.rect(s, (210, 40, 60), (14, 7, 3, 2))                  # 상처 부위(피)
    s.set_at((15, 6), bone)
    pygame.draw.line(s, dk, (24, 12), (25, 6), 2)                      # 남은 눈
    pygame.draw.circle(s, (250, 245, 225), (25, 5), 3)
    pygame.draw.circle(s, (20, 10, 20), (24, 5), 1)
    pygame.draw.line(s, scar, (21, 2), (28, 4), 1)                     # 눈썹 위로 난 흉터
    pygame.draw.line(s, (60, 20, 30), (20, 25), (25, 26), 1)           # 굳게 다문 입
    # 집게: 왼쪽은 크지만 끝이 부러졌고, 오른쪽은 작다
    cy = 6 if claw else 12
    pygame.draw.line(s, col, (10, 17), (4, cy + 8), 3)
    pygame.draw.ellipse(s, col, (0, cy, 10, 9))
    pygame.draw.polygon(s, (0, 0, 0, 0), [(0, cy + 2), (4, cy + 4), (0, cy + 5)])      # 집게 틈
    pygame.draw.line(s, bone, (2, cy + 2), (3, cy + 4), 1)                              # 부러진 집게 끝
    pygame.draw.line(s, scar, (4, cy + 6), (8, cy + 3), 1)
    pygame.draw.line(s, col, (35, 18), (39, 20), 2)
    pygame.draw.ellipse(s, col, (37, 17, 6, 6))
    pygame.draw.line(s, scar, (38, 20), (41, 19), 1)
    return outline(s, (60, 18, 30))


def crab_crushed():
    """2회차 1스테이지 바닥의 꽃게: 온전한 것은 집게 하나와 눈 하나뿐, 나머지는 모두 으스러져 모자이크 조각이 되었다."""
    rnd_ = random.Random(9)
    s = S(60, 34)
    col, lt, dk = (196, 84, 70), (226, 128, 104), (132, 48, 52)
    blood, blood2, bdark, bone = (150, 18, 40), (205, 34, 54), (84, 8, 26), (236, 226, 205)
    for bx in range(0, 20):                                                      # 바닥의 피웅덩이
        for by in range(0, 3):
            if ((bx - 9.5) / 9.8) ** 2 + ((by - 1.0) / 1.5) ** 2 < 1.0 + rnd_.uniform(-0.25, 0.25):
                pygame.draw.rect(s, rnd_.choice((blood, blood, bdark, blood2)), (bx * 3, 27 + by * 2 - 1, 3, 2))
    mos = (col, lt, dk, dk, blood, bdark, (160, 60, 60), blood2)
    # 몸통: 꽃게의 납작한 타원 실루엣은 남아 있지만 전부 3x3 모자이크 조각으로 으스러졌다
    for x in range(12, 52, 3):
        for y in range(12, 30, 3):
            cx, cy = (x + 1.5 - 31) / 20.0, (y + 1.5 - 21) / 9.0
            if cx * cx + cy * cy > 1.0 + rnd_.uniform(-0.15, 0.15):
                continue
            c = rnd_.choice(mos)
            if abs(cx) < 0.28:
                c = rnd_.choice((blood, bdark, blood2))                         # 한가운데: 터져 나온 속
            pygame.draw.rect(s, c, (x, y, 3, 3))
    for x, y in ((24, 17), (33, 22), (41, 16), (19, 24)):                        # 박힌 하얀 껍데기 조각
        pygame.draw.polygon(s, bone, [(x, y), (x + 3, y + 1), (x + 1, y + 4)])
    # 다리: 모두 부러지고 으스러져 토막과 타일로 흩어져 있다
    for x, y in ((9, 22), (6, 26), (3, 23), (50, 22), (54, 26), (47, 28), (57, 22)):
        pygame.draw.rect(s, rnd_.choice((dk, dk, col)), (x, y, 3, 3))
    for (x0, y0, x1, y1) in ((11, 24, 7, 21), (49, 21, 54, 19), (48, 27, 52, 29)):
        pygame.draw.line(s, dk, (x0, y0), (x1, y1), 2)
    pygame.draw.rect(s, bone, (5, 20, 2, 2)); pygame.draw.rect(s, bone, (54, 18, 2, 2))
    # 남은 눈 하나 (온전한 눈자루와 눈알)
    pygame.draw.line(s, dk, (36, 13), (36, 6), 2)
    pygame.draw.circle(s, (250, 245, 225), (36, 4), 3)
    pygame.draw.circle(s, (20, 10, 20), (35, 5), 1)
    pygame.draw.line(s, blood2, (36, 14), (35, 11), 1)
    # 남은 집게 하나 (온전한 큰 집게, 몸에서 떨어져 바닥에 놓여 있다)
    pygame.draw.line(s, col, (14, 18), (9, 13), 3)
    pygame.draw.ellipse(s, col, (2, 4, 12, 10))
    pygame.draw.polygon(s, (0, 0, 0, 0), [(2, 7), (7, 8), (2, 11)])
    pygame.draw.ellipse(s, lt, (5, 6, 6, 3))
    pygame.draw.line(s, dk, (9, 12), (12, 8), 1)
    return outline(s, (40, 6, 18))


def crab_crushed_mosaic(block=4):
    """으스러진 꽃게에 모자이크(검열) 처리: 집게와 눈만 그대로 두고 나머지(몸통·피)는 큰 블록으로 뭉갠다."""
    src = crab_crushed()
    w, h = src.get_size()
    out = src.copy()
    keep = (pygame.Rect(0, 0, 19, 24), pygame.Rect(30, 0, 13, 16))          # 집게 / 눈은 그대로
    for bx in range(0, w, block):
        for by in range(0, h, block):
            r = pygame.Rect(bx, by, block, block)
            if any(r.colliderect(k) for k in keep):
                continue
            tot, n = [0, 0, 0], 0
            for x in range(bx, min(w, bx + block)):
                for y in range(by, min(h, by + block)):
                    c = src.get_at((x, y))
                    if c.a:
                        tot[0] += c.r; tot[1] += c.g; tot[2] += c.b; n += 1
            for x in range(bx, min(w, bx + block)):
                for y in range(by, min(h, by + block)):
                    out.set_at((x, y), (tot[0] // n, tot[1] // n, tot[2] // n, 255) if n * 2 >= block * block else (0, 0, 0, 0))
    return out


def seafit(img, mix=0.3, tint=(70, 122, 142), darken=0.9, out_from=(60, 18, 30), out_to=(24, 58, 78)):
    """꽃게를 주변 바다에 섞는다: 쨍한 색을 바다색 쪽으로 눌러 주고, 검은 외곽선은 짙은 청록색으로 바꾼다."""
    r = img.copy()
    for x in range(r.get_width()):
        for y in range(r.get_height()):
            c = r.get_at((x, y))
            if not c.a:
                continue
            if (c.r, c.g, c.b) in (out_from, (40, 6, 18)):
                r.set_at((x, y), out_to + (255,))
                continue
            r.set_at((x, y), (int((c.r + (tint[0] - c.r) * mix) * darken), int((c.g + (tint[1] - c.g) * mix) * darken),
                              int((c.b + (tint[2] - c.b) * mix) * darken), 255))
    return r


def deadfit(img, scale=0.72, mix=0.5, tint=(150, 128, 104)):
    """2회차 꽃게 잔해: 작게 줄이고 모래색으로 탁하게 눌러 배경과 일체화한다 (외곽선 없음)."""
    w, h = img.get_size()
    sm = pygame.transform.scale(img, (max(8, int(w * scale)), max(6, int(h * scale))))
    r = S(*sm.get_size())
    for x in range(sm.get_width()):
        for y in range(sm.get_height()):
            c = sm.get_at((x, y))
            if c.a < 128 or (c.r, c.g, c.b) == (40, 6, 18):
                continue                                          # 외곽선은 없앤다
            r.set_at((x, y), (int(c.r + (tint[0] - c.r) * mix), int(c.g + (tint[1] - c.g) * mix), int(c.b + (tint[2] - c.b) * mix), 255))
    return r


def sandmerge(img, sand=(232, 218, 164), seed=4):
    """잔해를 모래에 완전히 묻어 바닥 그림의 일부로 만든다: 아래쪽은 모래로 덮고, 위쪽에는 모래 알갱이를 뿌리고, 가장자리는 모래에 번지게 한다."""
    rnd = random.Random(seed)
    w, h = img.get_size()
    shades = (sand, mul_col(sand, 0.9), mul_col(sand, 1.08), mul_col(sand, 0.8))
    out = S(w, h)
    for x in range(w):
        cut = int(h * 0.8 + rnd.randint(-1, 1))                           # 이 줄부터 아래는 모래 속
        for y in range(h):
            c = img.get_at((x, y))
            if not c.a or y >= cut:
                continue
            if rnd.random() < 0.12 or y >= cut - 1:                           # 알갱이로 덮인 곳
                c = pygame.Color(*rnd.choice(shades))
            out.set_at((x, y), (c.r, c.g, c.b, 255))
    for x in range(w):                                                        # 가장자리: 모래색에 가깝게 번지게
        for y in range(h):
            c = out.get_at((x, y))
            if not c.a:
                continue
            nb = sum(1 for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))
                     if not (0 <= x + dx < w and 0 <= y + dy < h) or not out.get_at((x + dx, y + dy)).a)
            if nb and rnd.random() < 0.6:
                m = pygame.Color(*sand)
                out.set_at((x, y), ((c.r + m.r) // 2, (c.g + m.g) // 2, (c.b + m.b) // 2, 255))
    return out


LEG_KEEP = (1, 2, 0, 3)          # 다리가 줄 때 바깥쪽 다리부터 사라진다


def octopus_frame(f=0, legs=4):
    """문어: 다리 4개가 따로따로 보인다 (legs 로 남은 다리 수를 정한다)."""
    s = S(34, 32)
    col, lt = (170, 90, 190), (230, 160, 230)
    pygame.draw.ellipse(s, col, (5, 2, 24, 17))
    xs = (6, 13, 20, 27)
    for i in range(4):
        if i not in LEG_KEEP[:max(0, min(4, legs))]:
            continue
        x = xs[i]
        sway = (2 if (i + f) % 2 else -2)
        pygame.draw.line(s, col, (x, 15), (x + sway // 2, 22), 3)
        pygame.draw.line(s, col, (x + sway // 2, 22), (x + sway, 29), 3)
    pygame.draw.ellipse(s, lt, (10, 4, 8, 4))
    for ex in (12, 22):
        pygame.draw.circle(s, (255, 255, 255), (ex, 11), 3); pygame.draw.circle(s, (20, 10, 40), (ex, 12), 1)
    return outline(s, (50, 20, 70))


# ------------------------------------------------------------------ 장애물
def harpoon_frame(i, fake=False):
    s = S(46, 12)
    steel = (214, 224, 238) if not fake else (130, 255, 170)
    shaft = (150, 108, 66) if not fake else (60, 180, 110)
    dark = (96, 104, 124) if not fake else (30, 110, 64)
    pygame.draw.line(s, (60, 50, 40), (0, 6), (7, 6))
    pygame.draw.rect(s, shaft, (7, 5, 30, 2))
    pygame.draw.polygon(s, steel, [(36, 1), (45, 6), (36, 10)])
    pygame.draw.polygon(s, dark, [(36, 3), (33, 0), (37, 4)])
    pygame.draw.polygon(s, dark, [(36, 9), (33, 12), (37, 8)])
    pygame.draw.line(s, dark, (37, 6), (44, 6))
    if fake:
        s.set_at((20 + (i * 3) % 10, 3), (200, 255, 220)); s.set_at((14 + (i * 5) % 14, 8), (200, 255, 220))
    sx = 34 + (i * 4) % 12
    if sx < 45:
        s.set_at((sx, 5), (255, 255, 255)); s.set_at((sx, 4), (255, 255, 255))
    return pygame.transform.flip(outline(s), True, False)     # 작살은 왼쪽으로 날아오므로 날이 왼쪽(진행 방향)을 향한다


def shark_sprite():
    s = S(84, 40)
    body, belly, dk = (104, 122, 156), (226, 234, 244), (62, 76, 108)
    pygame.draw.polygon(s, body, [(0, 23), (14, 14), (46, 12), (66, 18), (83, 6), (74, 23), (83, 38), (66, 28), (46, 34), (14, 32)])
    pygame.draw.polygon(s, belly, [(4, 26), (14, 30), (46, 32), (64, 27), (46, 26), (14, 26)])
    pygame.draw.polygon(s, dk, [(34, 13), (50, 12), (47, 1)])
    pygame.draw.polygon(s, dk, [(30, 30), (42, 30), (36, 39)])
    for gx in (26, 29, 32):
        pygame.draw.line(s, dk, (gx, 19), (gx - 1, 25))
    pygame.draw.line(s, (20, 10, 20), (4, 27), (24, 29), 2)
    for tx in range(5, 24, 4):
        pygame.draw.polygon(s, (255, 255, 255), [(tx, 27), (tx + 3, 27), (tx + 1, 31)])
    pygame.draw.circle(s, (255, 230, 120), (11, 21), 3); pygame.draw.circle(s, (10, 0, 0), (10, 21), 1)
    pygame.draw.line(s, (20, 10, 20), (6, 17), (15, 20), 2)
    return outline(s)


def barrel_frame(red=False):
    s = S(24, 28)
    wood, dk, band = (160, 104, 60), (112, 70, 40), (74, 78, 92)
    if red:
        wood, dk, band = (255, 90, 80), (200, 40, 40), (255, 210, 190)
    pygame.draw.rect(s, wood, (3, 5, 18, 20), border_radius=4)
    for x in (8, 13, 18):
        pygame.draw.line(s, dk, (x, 6), (x, 24))
    pygame.draw.rect(s, band, (3, 8, 18, 3)); pygame.draw.rect(s, band, (3, 19, 18, 3))
    pygame.draw.line(s, (90, 70, 50), (12, 5), (14, 1))
    s.set_at((14, 0), (255, 220, 90)); s.set_at((15, 1), (255, 140, 40))
    return outline(s)


def tornado_frame(i, n=6):
    s = S(46, 128)
    ph = i / n * math.tau
    for y in range(0, 126, 5):
        cx = 23 + math.sin(y * 0.07 + ph) * 3
        w = 8 + y * 0.28
        t = (y / 126)
        col = lerp_col((235, 250, 255), (120, 190, 230), t)
        pygame.draw.ellipse(s, col + (225,), (cx - w / 2, y, w, 8), 2)
        if (y // 5 + i) % 3 == 0:
            pygame.draw.line(s, (255, 255, 255, 255), (cx - w / 2 + 2, y + 4), (cx - w / 2 + 6, y + 6))
    return s


def artifact_icon(i, lit=True, size=18):
    s = S(size, size)
    c = ARTIFACT_COLORS[i] if lit else (46, 50, 66)
    d = mul_col(c, 0.55)
    m = size // 2
    if i == 0:      # 산호
        for x, y in ((m, size - 2), (m - 4, m + 1), (m + 4, m)):
            pygame.draw.line(s, c, (m, size - 2), (x, 2 + abs(x - m)), 2)
        pygame.draw.line(s, d, (m, size - 2), (m, size - 6), 3)
    elif i == 1:    # 진주
        pygame.draw.circle(s, c, (m, m), 6); pygame.draw.circle(s, (255, 255, 255) if lit else (70, 74, 90), (m - 2, m - 2), 2)
    elif i == 2:    # 별무늬 조개
        pygame.draw.polygon(s, c, [(m, 2), (m + 3, m - 2), (size - 2, m - 1), (m + 4, m + 3), (size - 4, size - 2), (m, m + 5), (4, size - 2), (m - 4, m + 3), (2, m - 1), (m - 3, m - 2)])
    elif i == 3:    # 수정
        pygame.draw.polygon(s, c, [(m, 1), (size - 4, m), (m, size - 1), (4, m)])
        pygame.draw.polygon(s, d, [(m, 1), (m, size - 1), (4, m)])
    else:           # 고래의 눈물
        pygame.draw.polygon(s, c, [(m, 1), (size - 4, m + 3), (m, size - 1), (4, m + 3)])
        pygame.draw.circle(s, c, (m, m + 3), 5)
        s.set_at((m - 2, m + 1), (255, 255, 255))
    return outline(s, (8, 12, 30)) if lit else outline(s, (20, 22, 34))


def tentacle_icon(lit=True, size=18):
    s = S(size, size)
    c = (190, 110, 255) if lit else (64, 48, 78)
    highlight = (238, 202, 255) if lit else (96, 78, 112)
    mid = size // 2
    points = [(mid + 3, size - 3), (mid, mid + 4), (mid + 2, mid), (mid - 2, mid - 3), (mid - 1, 4), (mid - 5, 2)]
    pygame.draw.lines(s, (58, 24, 92) if lit else (30, 27, 38), False, points, 6)
    pygame.draw.lines(s, c, False, points, 4)
    pygame.draw.lines(s, highlight, False, points, 1)
    for x, y in points[1:4]:
        pygame.draw.circle(s, highlight, (x + 3, y + 1), 1)
    return outline(s, (20, 8, 32) if lit else (20, 22, 34))


def heart_icon(kind="full"):
    rows = ["  XX  XX  ", " XXXXXXXXX", "XXXXXXXXXXX", "XXXXXXXXXXX", " XXXXXXXXX ", "  XXXXXXX  ", "   XXXXX   ", "    XXX    ", "     X     "]
    s = S(11, 10)
    for y, r in enumerate(rows):
        for x, ch in enumerate(r):
            if ch == "X":
                s.set_at((x, y), (255, 80, 110) if kind == "full" else (60, 50, 70) if kind == "empty" else (255, 255, 255))
    if kind == "full":
        s.set_at((2, 2), (255, 200, 210)); s.set_at((2, 3), (255, 200, 210))
    return outline(s, (40, 10, 30))


def rope_icon(lit=True, size=18):
    """끊어진 동아줄: 꼬인 밧줄 한 가닥과 풀어진 끝"""
    s = S(size, size)
    c1, c2 = ((214, 182, 118), (150, 112, 66)) if lit else ((58, 62, 78), (38, 42, 56))
    pts = [(3, 15), (6, 11), (9, 8), (11, 5)]
    for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
        pygame.draw.line(s, c2, (x0 + 1, y0), (x1 + 1, y1), 3)
        pygame.draw.line(s, c1, (x0, y0), (x1, y1), 3)
    for k, (x, y) in enumerate(pts):          # 꼰 무늬
        pygame.draw.line(s, c2, (x - 1, y + 1), (x + 2, y - 1))
    for dx, dy in ((12, 3), (13, 5), (14, 4), (11, 2), (13, 2)):   # 끊어져 풀어진 끝
        pygame.draw.line(s, c1, (11, 5), (dx, dy))
    pygame.draw.line(s, c2, (3, 15), (2, 17))
    pygame.draw.line(s, c1, (2, 15), (1, 17))
    return outline(s, (30, 20, 10) if lit else (14, 16, 24))


def shield_icon():
    rows = ["XXXXXXXXXXX", "XXXXXXXXXXX", "XXXXXXXXXXX", "XXXXXXXXXXX", " XXXXXXXXX ", " XXXXXXXXX ", "  XXXXXXX  ", "   XXXXX   ", "    XXX    ", "     X     "]
    s = S(11, 10)
    for y, r in enumerate(rows):
        for x, ch in enumerate(r):
            if ch == "X":
                s.set_at((x, y), (70, 150, 255))
    for x in range(1, 10):
        s.set_at((x, 0), (150, 205, 255))
    for y in range(1, 4):
        s.set_at((1, y), (170, 220, 255))
    for y in range(1, 8):
        s.set_at((5, y), (120, 185, 255))
    return outline(s, (10, 30, 80))


def error_frame(i):
    rnd = random.Random(i * 13 + 1)
    s = S(16, 16)
    pygame.draw.rect(s, (4, 4, 6), (2, 2, 12, 12))
    for _ in range(6):
        c = rnd.choice(((255, 0, 60), (0, 230, 230), (10, 10, 14), (90, 0, 20)))
        s.fill(c, (rnd.randint(0, 13), rnd.randint(0, 13), rnd.randint(1, 5), rnd.randint(1, 2)))
    return s


def portrait(kind, emo="normal"):
    s = S(34, 34)
    bg = {"dolphin": (98, 158, 208), "whale": (72, 108, 166), "shrimp": (255, 140, 115), "octopus": (170, 90, 190), "crab": (196, 84, 70), "none": (60, 70, 100)}[kind]
    if kind == "none":
        pygame.draw.circle(s, bg, (17, 17), 12, 2)
        pygame.draw.line(s, bg, (11, 17), (23, 17)); pygame.draw.line(s, bg, (17, 11), (17, 23))
        return outline(s)
    pygame.draw.ellipse(s, bg, (3, 5, 28, 25))
    if kind == "dolphin":
        pygame.draw.rect(s, bg, (21, 16, 12, 6)); pygame.draw.polygon(s, mul_col(bg, .7), [(12, 7), (20, 7), (14, 0)])
        pygame.draw.ellipse(s, (214, 234, 246), (6, 20, 22, 8))
    elif kind == "whale":
        pygame.draw.ellipse(s, (176, 204, 232), (5, 20, 25, 9))
    elif kind == "shrimp":
        pygame.draw.line(s, bg, (11, 6), (9, 0)); pygame.draw.line(s, bg, (22, 6), (24, 0))
    elif kind == "crab":
        pygame.draw.circle(s, bg, (4, 9), 4); pygame.draw.circle(s, bg, (29, 9), 4)
        pygame.draw.line(s, (60, 18, 28), (14, 8), (22, 22), 1)           # 얼굴을 가로지른 흉터
    else:
        for x in (8, 14, 20, 26):
            pygame.draw.line(s, bg, (x, 26), (x - 2, 33), 3)
    ey = (12, 14, 34)
    ex = (11, 22) if kind != "dolphin" else (13, 22)
    if kind == "crab":
        ex = (22,)                                                         # 한쪽 눈은 잘려 있다
        pygame.draw.line(s, (150, 18, 40), (9, 13), (13, 18), 1)
    for x in ex:
        if emo == "happy":
            pygame.draw.arc(s, ey, (x - 3, 11, 6, 6), 0.3, 2.85, 2)
        elif emo == "surprise":
            pygame.draw.circle(s, (255, 255, 255), (x, 15), 4); pygame.draw.circle(s, ey, (x, 15), 2)
        elif emo == "sad":
            pygame.draw.circle(s, (255, 255, 255), (x, 15), 3); pygame.draw.circle(s, ey, (x, 16), 1)
            pygame.draw.line(s, ey, (x - 3, 11 if x < 17 else 12), (x + 3, 12 if x < 17 else 11), 1)
            s.set_at((x, 19), (150, 210, 255)); s.set_at((x, 21), (150, 210, 255))
        else:
            pygame.draw.circle(s, (255, 255, 255), (x, 15), 3); pygame.draw.circle(s, ey, (x, 15), 1)
    if emo == "happy":
        pygame.draw.arc(s, ey, (11, 18, 12, 8), 3.5, 5.9, 2)
    elif emo == "surprise":
        pygame.draw.circle(s, ey, (17, 24), 2)
    elif emo == "sad":
        pygame.draw.arc(s, ey, (12, 23, 10, 6), 0.4, 2.7, 1)
    else:
        pygame.draw.line(s, ey, (13, 24), (21, 24))
    return outline(s)


# ------------------------------------------------------------------ 크라켄
def _put(s, x, y, c):
    x, y = int(x), int(y)
    if 0 <= x < s.get_width() and 0 <= y < s.get_height():
        s.set_at((x, y), c)


class PixelKraken:
    """72x72 저해상도 캔버스에 직접 그린 뒤 3배로 키운다 → 굵은 픽셀 느낌.
    갈색 돔 머리, 고글 같은 눈, 끝이 말리는 촉수 8개가 각각 따로 움직인다."""
    G = 72
    SCALE = 3
    HEAD = (36, 26)

    def __init__(self):
        self.s = S(self.G, self.G)

    def render(self, t, hp_ratio=1.0, flash=0.0, atk_idx=-1, atk_k=0.0, flail=0.0, crystal=True):
        s = self.s
        s.fill((0, 0, 0, 0))
        body, shade, light, pale, dark = (160, 104, 66), (108, 66, 44), (226, 176, 112), (244, 218, 174), (54, 32, 24)
        rage = 1 - hp_ratio
        cx, cy = self.HEAD
        for i in range(8):
            ph = i * 1.37
            ang = math.pi / 2 + (i - 3.5) * 0.46 + math.sin(t * 1.6 + ph) * (0.22 + flail * 0.8)
            if i == atk_idx:
                ang = lerp_ang(ang, math.pi * 0.97, atk_k)
            x, y = cx - 17 + i * 4.9, cy + 10
            side = 1 if i % 2 else -1
            for j in range(20):
                r = 4.6 - j * 0.19
                pygame.draw.circle(s, body if j % 2 == 0 else shade, (int(x), int(y)), max(1, int(r + 0.5)))
                if j % 2 == 1 and j < 16:           # 연한 빨판
                    _put(s, x - math.sin(ang) * r * 0.6, y + math.cos(ang) * r * 0.6, pale)
                ang += math.sin(t * 2.1 + ph + j * 0.5) * (0.08 + flail * 0.12) + side * (j / 20.0) ** 2 * 0.34
                x += math.cos(ang) * 1.9
                y += math.sin(ang) * 1.9
                if y > 69:
                    y = 69
        # 머리(돔)
        for sg in (-1, 1):                           # 머리 위 말린 뿔
            for k in range(7):
                _put(s, cx + sg * (14 + k * 0.6), cy - 12 - k, body)
                _put(s, cx + sg * (14 + k * 0.6 + 1), cy - 12 - k, shade)
            _put(s, cx + sg * 17, cy - 19, pale); _put(s, cx + sg * 16, cy - 19, pale)
        pygame.draw.ellipse(s, shade, (cx - 18, cy - 17, 36, 33))
        pygame.draw.ellipse(s, body, (cx - 18, cy - 17, 34, 30))
        pygame.draw.ellipse(s, light, (cx - 10, cy - 15, 17, 10))
        pygame.draw.ellipse(s, pale, (cx - 6, cy - 14, 8, 4))
        pygame.draw.ellipse(s, shade, (cx - 14, cy + 6, 28, 9))
        for k in range(5):
            _put(s, cx - 12 + k * 6, cy - 6 + k % 2, shade)
        # 눈: 고글처럼 테두리가 있고, 화가 나면 붉게 빛난다
        iris = (255, 48, 60) if rage > 0.25 else (74, 214, 214)
        for ex, sg in ((cx - 8, -1), (cx + 8, 1)):
            pygame.draw.circle(s, (92, 92, 104), (ex, cy + 1), 6)
            pygame.draw.circle(s, (22, 22, 32), (ex, cy + 1), 5)
            pygame.draw.circle(s, iris, (ex, cy + 1), 3)
            pygame.draw.rect(s, (0, 0, 0), (ex, cy - 1, 1, 4))
            _put(s, ex - 1, cy, (255, 255, 255))
            pygame.draw.line(s, dark, (ex - 7 * sg, cy - 7 + (0 if sg < 0 else 3)), (ex + 6 * sg, cy - 4 - (0 if sg < 0 else 3) + (3 if sg < 0 else 0)))
        # 입: 작은 부리와 뾰족한 이빨
        mw = 3 + int(2 * (atk_k + rage))
        pygame.draw.polygon(s, dark, [(cx - mw - 1, cy + 8), (cx + mw + 1, cy + 8), (cx, cy + 13 + int(atk_k * 3))])
        for k in range(-mw, mw + 1, 2):
            _put(s, cx + k, cy + 9, (245, 240, 225))
        if crystal:
            g = 3 + int(math.sin(t * 4))
            pygame.draw.circle(s, (92, 72, 134), (cx, cy - 22), g + 2)
            pygame.draw.polygon(s, (150, 236, 255), [(cx, cy - 27), (cx + 3, cy - 22), (cx, cy - 17), (cx - 3, cy - 22)])
            _put(s, cx - 1, cy - 24, (255, 255, 255))
        if flash > 0:
            s.fill((150, 150, 150, 0), special_flags=pygame.BLEND_RGB_ADD)
        out = outline(s, dark)
        return pygame.transform.scale(out, (out.get_width() * self.SCALE, out.get_height() * self.SCALE))


def lerp_ang(a, b, k):
    return a + (b - a) * k


# ------------------------------------------------------------------ 에셋 번들
class Art:
    def __init__(self):
        self.dolphin = {m: [dolphin_frame(i / 8 * math.tau, m) for i in range(8)] for m in ("swim", "happy", "sad", "hit", "dash", "shock")}
        self.whale = {m: [whale_frame(i / 8 * math.tau, m) for i in range(8)] for m in ("sad", "happy")}
        self.whale_hidden = [whale_hidden_frame(i) for i in range(6)]
        self.whale_hidden_r = [pygame.transform.flip(f, True, False) for f in self.whale_hidden]   # 왼쪽을 향해 헤엄치는 모습
        self.whale_front = [whale_front_frame(i) for i in range(6)]
        self.shrimp = [shrimp_frame(0), shrimp_frame(1)]
        self.crab = [seafit(crab_frame(0)), seafit(crab_frame(1))]
        self.crab_dead = sandmerge(deadfit(crab_crushed_mosaic()))          # 2회차 1스테이지 바닥에 남은 꽃게 (모자이크 처리)
        self.octopus = [octopus_frame(0), octopus_frame(1)]
        _d = self.dolphin["swim"][0]
        _r = _d.get_bounding_rect()
        self.dolphin_icon = pygame.transform.scale(_d.subsurface(_r), (round(_r.w * 0.42), round(_r.h * 0.42)))    # 진행도 바에 쓰는 작은 돌고래 (잘리지 않게 통째로 줄인다)
        self.octopus_big = [pygame.transform.scale(o, (54, 48)) for o in self.octopus]
        self.octopus_legs = [[pygame.transform.scale(octopus_frame(f, n), (54, 48)) for f in (0, 1)] for n in range(5)]   # 다리 0~4개       # 크라켄이 변한 보라색 문어
        self.harpoon = {False: [harpoon_frame(i, False) for i in range(4)], True: [harpoon_frame(i, True) for i in range(4)]}
        self.barrel = [barrel_frame(False), barrel_frame(True)]
        self.shark = shark_sprite()
        self.pkraken = PixelKraken()
        self.kraken_small = pygame.transform.scale(self.pkraken.render(0.0, crystal=False), (56, 56))
        self.tornado = [tornado_frame(i) for i in range(6)]
        self.artifact = {(i, lit): artifact_icon(i, lit) for i in range(5) for lit in (True, False)}
        self.tentacle = {lit: tentacle_icon(lit) for lit in (True, False)}
        self.heart = {k: heart_icon(k) for k in ("full", "empty", "flash")}
        self.shield = shield_icon()
        self.rope = {lit: rope_icon(lit) for lit in (True, False)}
        self.error = [error_frame(i) for i in range(6)]
        self.portraits = {}
        for k in ("dolphin", "whale", "shrimp", "octopus", "crab", "none"):
            for e in ("normal", "happy", "sad", "surprise"):
                self.portraits[(k, e)] = portrait(k, e)
        self._ring = {}

    def danger_circle(self, r):
        s = self._ring.get(r)
        if s is None:
            s = S(r * 2 + 2, r * 2 + 2)
            pygame.draw.circle(s, (255, 60, 40, 60), (r + 1, r + 1), r)
            pygame.draw.circle(s, (255, 90, 70, 230), (r + 1, r + 1), r, 1)
            self._ring[r] = s
        return s


# ------------------------------------------------------------------ 배경
def _wrap_blit(layer, x, y, surf):
    x = int(x) % W
    surf.blit(layer, (-x, y))
    surf.blit(layer, (W - x, y))


def tile(surf, layer, off, y):
    _wrap_blit(layer, off, y, surf)


class Background:
    """다중 패럴랙스: 먼 바다 / 산호 / 바위 / 광선 / 물고기 / 입자 / 전경 해초와 모래"""

    def __init__(self, pal, seed=7):
        self.pal = pal
        self.rnd = random.Random(seed)
        self.t = 0.0
        self.offs = [0.0] * 6
        self.fish_on = True
        rnd = self.rnd
        # 하늘 + 물 그라디언트
        g = pygame.Surface((W, H))
        for y in range(H):
            if y < SURF_Y:
                c = lerp_col(pal["sky"][0], pal["sky"][1], y / SURF_Y)
            else:
                c = lerp_col(pal["water"][0], pal["water"][1], (y - SURF_Y) / (H - SURF_Y))
            pygame.draw.line(g, c, (0, y), (W, y))
        self.grad = g
        self.far = self._far(pal, rnd)
        self.mid = self._mid(pal, rnd)
        self.near = self._near(pal, rnd)
        self.rays = self._rays(pal, rnd)
        self.sand = self._sand(pal, rnd)
        self.decals = []                                  # 바닥에 그려 넣은 그림: (그림, 가로 위치, 세로 위치) — 모래와 함께 흘러간다
        self.clouds = self._clouds(pal, rnd)
        self.stars = [(rnd.randint(0, W), rnd.randint(2, SURF_Y - 6), rnd.random() * 6) for _ in range(34)]
        self.fish = [[rnd.uniform(0, W), rnd.uniform(SURF_Y + 25, FLOOR_Y - 30), rnd.uniform(18, 50), rnd.uniform(0, 6)] for _ in range(22)]
        self.motes = [[rnd.uniform(0, W), rnd.uniform(SURF_Y, H), rnd.uniform(4, 14), rnd.randint(1, 2)] for _ in range(48)]
        self.kelp = [(rnd.uniform(0, W), rnd.randint(34, 60), rnd.uniform(0, 6)) for _ in range(9)]
        self.night = 0.0

    def _far(self, pal, rnd):
        h = H - SURF_Y
        s = S(W, h)
        col = pal["far"]
        for x in range(W):
            hh = 52 + 16 * math.sin(math.tau * 2 * x / W + 1) + 10 * math.sin(math.tau * 5 * x / W + 2) + 6 * math.sin(math.tau * 11 * x / W)
            pygame.draw.line(s, col, (x, h - hh), (x, h))
            s.set_at((x, int(h - hh)), mul_col(col, 1.25))
        for _ in range(16):
            x = rnd.randint(0, W)
            wd, ht = rnd.randint(3, 6), rnd.randint(12, 30)
            for dx in (0, -W, W):
                pygame.draw.rect(s, mul_col(col, 1.1), (x + dx, h - 56 - ht, wd, ht + 10))
        return s

    def _mid(self, pal, rnd):
        h = H - SURF_Y
        s = S(W, h)
        col = pal["mid"]
        hi = mul_col(col, 1.35)
        for i in range(12):
            x = int(i * W / 12 + rnd.randint(-10, 10))
            kind = rnd.choice(("branch", "fan", "tube", "dome"))
            base = h - 20 - rnd.randint(0, 18)
            for dx in (0, -W, W):
                X = x + dx
                if kind == "branch":
                    self._branch(s, X, base, -math.pi / 2, 24, 3, col, hi, rnd)
                elif kind == "fan":
                    for k in range(-3, 4):
                        pygame.draw.line(s, col, (X, base), (X + k * 7, base - 30 + abs(k) * 4), 3)
                    pygame.draw.circle(s, hi, (X, base - 32), 2)
                elif kind == "tube":
                    for k in range(3):
                        pygame.draw.rect(s, col, (X + k * 6, base - 18 - k * 4, 5, 26), border_radius=2)
                        pygame.draw.ellipse(s, hi, (X + k * 6, base - 20 - k * 4, 5, 4))
                else:
                    pygame.draw.ellipse(s, col, (X - 14, base - 12, 30, 26))
                    pygame.draw.ellipse(s, hi, (X - 8, base - 9, 12, 6))
        pygame.draw.rect(s, mul_col(col, 0.8), (0, h - 22, W, 22))
        return s

    def _branch(self, s, x, y, ang, ln, depth, col, hi, rnd):
        if depth == 0 or ln < 4:
            return
        x2, y2 = x + math.cos(ang) * ln, y + math.sin(ang) * ln
        pygame.draw.line(s, col, (x, y), (x2, y2), max(1, depth))
        if depth == 1:
            s.set_at((int(x2), int(y2)), hi)
        for da in (-0.55, 0.5):
            self._branch(s, x2, y2, ang + da + rnd.uniform(-.2, .2), ln * 0.72, depth - 1, col, hi, rnd)

    def _near(self, pal, rnd):
        h = 90
        s = S(W, h)
        col = pal["near"]
        for i in range(7):
            x = int(i * W / 7 + rnd.randint(-14, 14))
            w, ht = rnd.randint(36, 70), rnd.randint(28, 62)
            for dx in (0, -W, W):
                pygame.draw.ellipse(s, col, (x + dx, h - ht, w, ht * 2))
                pygame.draw.ellipse(s, mul_col(col, 1.5), (x + dx + 6, h - ht + 3, w // 2, ht // 3))
        return s

    def _rays(self, pal, rnd):
        """빛줄기: set_alpha() 대신 투명도별 그림을 미리 만들어 둔다 (맥 등에서 set_alpha 가 픽셀 투명도를 무시해 바다가 까맣게 깨지는 문제 방지)."""
        polys = []
        for _ in range(7):
            x = rnd.randint(-40, W)
            wd = rnd.randint(14, 36)
            polys.append([(x, 0), (x + wd, 0), (x + wd + 70, H - SURF_Y), (x + 50, H - SURF_Y)])
        variants = []
        for k in range(12):
            f = (150 - 80 + 160 * k / 11) / 255            # 기존 set_alpha(150±80) 과 같은 범위
            s = S(W, H - SURF_Y)
            for p in polys:
                pygame.draw.polygon(s, pal["ray"] + (max(1, int(round(34 * f))),), p)
            variants.append(s)
        return variants

    def _sand(self, pal, rnd):
        s = S(W, H - FLOOR_Y + 6)
        col = pal["sand"]
        s.fill(col)
        pygame.draw.rect(s, mul_col(col, 1.18), (0, 0, W, 3))
        for _ in range(70):
            x, y = rnd.randint(0, W - 2), rnd.randint(4, s.get_height() - 2)
            s.fill(rnd.choice((mul_col(col, 0.82), mul_col(col, 1.15))), (x, y, rnd.randint(1, 3), 1))
        for _ in range(8):
            x, y = rnd.randint(0, W - 8), rnd.randint(6, s.get_height() - 6)
            pygame.draw.ellipse(s, mul_col(col, 0.7), (x, y, 7, 4))
        return s

    def _clouds(self, pal, rnd):
        s = S(W, SURF_Y)
        for i in range(5):
            x, y = int(i * W / 5 + rnd.randint(0, 30)), rnd.randint(12, 55)
            w = rnd.randint(40, 80)
            for dx in (0, -W):
                pygame.draw.ellipse(s, pal["cloud"] + (150,), (x + dx, y, w, 12))
                pygame.draw.ellipse(s, pal["cloud"] + (150,), (x + dx + 12, y - 6, w // 2, 12))
        return s

    def update(self, dt, speed):
        self.t += dt
        for i, f in enumerate((0.04, 0.12, 0.3, 0.55, 0.05, 1.0)):
            self.offs[i] += speed * f * dt
        for f in self.fish:
            f[0] -= (f[2] + speed * 0.4) * dt
            f[1] += math.sin(self.t * 2 + f[3]) * 4 * dt
            if f[0] < -10:
                f[0] = W + 10
        for m in self.motes:
            m[0] -= (m[2] + speed * 0.5) * dt
            m[1] -= 3 * dt
            if m[0] < 0:
                m[0] = W
            if m[1] < SURF_Y:
                m[1] = H

    def draw_back(self, surf, night=0.0):
        pal = self.pal
        surf.blit(self.grad, (0, 0))
        if night > 0.3 or pal is not None and pal["sky"][0][2] < 70:
            for x, y, p in self.stars:
                if math.sin(self.t * 2 + p) > -0.2:
                    surf.set_at((int(x), int(y)), (255, 255, 255))
        tile(surf, self.clouds, self.offs[0], 0)
        tile(surf, self.far, self.offs[1], SURF_Y)
        tile(surf, self.mid, self.offs[2], SURF_Y)
        ray = self.rays[int(round((math.sin(self.t * 0.8) + 1) / 2 * 11))]
        surf.blit(ray, (int(math.sin(self.t * 0.5) * 8) - 10, SURF_Y))
        tile(surf, self.near, self.offs[3], H - 90)
        if self.fish_on:
            col = mul_col(pal["acc"], 0.85)
            for x, y, sp, p in self.fish:
                x, y = int(x), int(y)
                surf.fill(col, (x, y, 5, 2)); surf.fill(col, (x + 5, y - 1 + int(self.t * 6 + p) % 2, 2, 3))
        for x, y, sp, sz in self.motes:
            surf.fill((200, 230, 255), (int(x), int(y), sz, 1))
        # 수면 물결
        top = lerp_col(self.pal["water"][0], (255, 255, 255), 0.5)
        pts = [(x, SURF_Y + math.sin(x * 0.045 + self.t * 2.2) * 1.6) for x in range(0, W + 8, 8)]
        pygame.draw.lines(surf, top, False, pts, 2)
        pts2 = [(x, SURF_Y + 5 + math.sin(x * 0.06 - self.t * 1.7) * 1.4) for x in range(0, W + 8, 8)]
        pygame.draw.lines(surf, mul_col(self.pal["water"][0], 1.1), False, pts2, 1)

    def draw_front(self, surf):
        pal = self.pal
        sw = _wrap = None
        o = self.offs[5]
        kcol = mul_col(pal["mid"], 0.7)
        for x, ht, ph in self.kelp:
            bx = (x - o * 1.0) % W
            pts = []
            for j in range(9):
                pts.append((bx + math.sin(self.t * 1.4 + ph + j * 0.5) * (j * 1.4), FLOOR_Y + 8 - j * ht / 8))
            pygame.draw.lines(surf, kcol, False, pts, 3)
            pygame.draw.lines(surf, mul_col(kcol, 1.4), False, [(p[0] - 1, p[1]) for p in pts], 1)
        tile(surf, self.sand, o, FLOOR_Y + 2)
        for img, wx, wy in self.decals:
            x = int(wx - o)
            if -img.get_width() < x < W:
                surf.blit(img, (x, wy))
