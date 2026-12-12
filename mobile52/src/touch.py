"""모바일 터치 컨트롤: 화면 버튼(위·아래·점프·돌진·일시정지)과 손가락 입력 처리."""
import os
import sys

import pygame

MOBILE = ("ANDROID_ARGUMENT" in os.environ or "ANDROID_PRIVATE" in os.environ
          or hasattr(sys, "getandroidapilevel") or os.environ.get("FORCE_TOUCH") == "1")

# 이름, 중심(내부 해상도 480x270 기준), 반지름, 보내는 입력(키보드와 똑같이)
BUTTONS = [
    ("up", (26, 150), 17, ("up",)),
    ("down", (26, 196), 17, ("down",)),
    ("jump", (448, 212), 22, ("jump", "confirm")),
    ("dash", (398, 238), 17, ("dash",)),
    ("pause", (462, 44), 11, ("back",)),
]
PLAY_SET = {"up", "down", "jump", "dash", "pause"}
SKIP_SET = {"pause"}


class TouchPad:
    def __init__(self):
        self.seen = MOBILE          # 터치를 한 번이라도 받았으면 PC(터치 노트북)에서도 버튼을 보여 준다
        self.show = set()           # 지금 장면에서 보이는 버튼
        self.hold = {}              # 손가락 id -> 버튼 이름
        self.flash = {}
        self._img = {}

    # ------------------------------------------------------------ 상태
    def update_scene(self, game):
        import scenes
        sc = game.scene
        on = self.seen and game.save.settings.get("touch", True) and game.pending is None
        if not on or sc is None:
            self.show = set()
        elif isinstance(sc, scenes.StageScene):
            self.show = PLAY_SET
        elif isinstance(sc, scenes.Cutscene):
            self.show = SKIP_SET
        else:
            self.show = set()

    def hit(self, pos):
        best, bd = None, 1e9
        for name, (cx, cy), r, acts in BUTTONS:
            if name not in self.show:
                continue
            d = ((pos[0] - cx) ** 2 + (pos[1] - cy) ** 2) ** 0.5
            if d <= r * 1.55 and d < bd:
                best, bd = (name, acts), d
        return best

    def press(self, fid, pos):
        h = self.hit(pos)
        if h is None:
            return None
        self.hold[fid] = h[0]
        self.flash[h[0]] = 0.12
        return h[1]

    def release(self, fid):
        self.hold.pop(fid, None)

    def tick(self, dt):
        for k in list(self.flash):
            self.flash[k] -= dt
            if self.flash[k] <= 0:
                del self.flash[k]

    # ------------------------------------------------------------ 그리기 (픽셀 룩)
    def _icon(self, name, r, lit, fonts):
        import i18n
        key = (name, lit, i18n.get_lang())
        if key in self._img:
            return self._img[key]
        s = r * 2 + 2
        img = pygame.Surface((s, s), pygame.SRCALPHA)
        c = (r + 1, r + 1)
        fill = (90, 170, 255, 150) if lit else (8, 22, 52, 120)
        edge = (190, 235, 255, 230) if lit else (140, 200, 255, 170)
        ink = (255, 255, 255, 255) if lit else (210, 235, 255, 220)
        pygame.draw.circle(img, fill, c, r)
        pygame.draw.circle(img, edge, c, r, 2)
        pygame.draw.circle(img, (255, 255, 255, 40), (c[0] - r // 3, c[1] - r // 3), max(2, r // 4))
        x, y = c
        if name == "up":
            pygame.draw.polygon(img, ink, [(x, y - 7), (x - 7, y + 4), (x + 7, y + 4)])
        elif name == "down":
            pygame.draw.polygon(img, ink, [(x, y + 7), (x - 7, y - 4), (x + 7, y - 4)])
        elif name == "pause":
            img.fill(ink, (x - 4, y - 5, 3, 10))
            img.fill(ink, (x + 1, y - 5, 3, 10))
        else:
            label = fonts.render(fonts.s, "점프" if name == "jump" else "돌진", ink[:3])
            if label.get_width() > r * 2 - 4:
                label = pygame.transform.scale(label, (r * 2 - 4, label.get_height()))
            img.blit(label, label.get_rect(center=(x, y + (4 if name == "jump" else 0))))
            if name == "jump":
                pygame.draw.polygon(img, ink, [(x, y - 13), (x - 5, y - 7), (x + 5, y - 7)])
        self._img[key] = img
        return img

    def draw(self, surf, fonts):
        if not self.show:
            return
        held = set(self.hold.values())
        for name, (cx, cy), r, _ in BUTTONS:
            if name not in self.show:
                continue
            lit = name in held or name in self.flash
            img = self._icon(name, r, lit, fonts)
            surf.blit(img, img.get_rect(center=(cx, cy + (1 if lit else 0))))

    def clear_cache(self):
        self._img = {}
