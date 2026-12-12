"""scenes.py - 상태 머신의 각 장면(타이틀/설정/컷신/스테이지/엔딩 등)"""
import json
import math
import os
import random

import pygame

import art as artmod
import i18n
from i18n import tr
from art import Background
from core import (BASE_DIR, W, H, SURF_Y, LANE_Y, FLOOR_Y, FX, Display, clamp, lerp, ease_out, ease_in_out, lerp_col, mul_col, new_progress, faded)
from data import (STAGES, PAL, DIFFS, PEARLS, PEARL_TOTAL, PEARL_GOALS, CD_MULT, BREATH_MULT, SHIELD_GAIN, MAX_SHIELD,
                  UPGRADES, FINAL_CHOICES, ROPE_ORDER)
from touch import MOBILE
from entities import (LANE_CD, LANE_MID, LANE_LOW, World, Harpoon, Tornado, Barrel, ErrorObj, ArtifactItem, Kraken, DASH_CD,
                      Jellyfish, Urchin, Puffer, Shark, Anchor, Mine, Net, Gull, ElectricEel, Pearl, Companion)

ACCENT = (150, 230, 255)
SPK_NAME = {"dolphin": "돌고래", "whale": "52Hz 고래", "shrimp": "새우", "octopus": "문어", "crab": "꽃게", None: ""}
SPK_COL = {"dolphin": (140, 200, 255), "whale": (170, 190, 255), "shrimp": (255, 170, 140), "octopus": (220, 150, 240), "crab": (226, 128, 104), None: (200, 200, 200)}


# ------------------------------------------------------------------ 공용 도구
class Script:
    """제너레이터 기반 연출 스크립트. yield 숫자=초 대기, yield 함수=조건 대기."""

    def __init__(self, gen):
        self.gen, self.wait, self.cond, self.done = gen, 0.0, None, False

    def update(self, dt):
        if self.done:
            return
        if self.cond is not None:
            if not self.cond():
                return
            self.cond = None
        if self.wait > 0:
            self.wait -= dt
            if self.wait > 0:
                return
        try:
            y = next(self.gen)
        except StopIteration:
            self.done = True
            return
        if callable(y):
            self.cond = y
        elif y:
            self.wait = float(y)


def glitch_on(sv):
    """일반 엔딩 뒤의 '종료가 막히는' 연출. 진엔딩을 보고 나면 사라진다."""
    return bool(sv.get("normal_clear", False)) and not sv.get("true_clear", False)


def panel(surf, rect, alpha=205, border=(120, 175, 235)):
    s = pygame.Surface(rect.size, pygame.SRCALPHA)
    s.fill((8, 16, 46, alpha))
    surf.blit(s, rect.topleft)
    pygame.draw.rect(surf, border, rect, 1)
    for cx, cy in ((rect.left, rect.top), (rect.right - 1, rect.top), (rect.left, rect.bottom - 1), (rect.right - 1, rect.bottom - 1)):
        surf.fill((255, 255, 255), (cx, cy, 1, 1))


class Scene:
    def __init__(self, g):
        self.g = g
        self.t = 0.0

    def enter(self):
        pass

    def update(self, dt):
        self.t += dt

    def draw(self, surf):
        pass


class DialogueBox:
    def __init__(self, g):
        self.g = g
        self.visible = False
        self.slide = 0.0
        self.speaker, self.emo, self.text = None, "normal", ""
        self.shown, self.finished, self.lines, self.blip = 0.0, False, [""], 0
        self.top = False                       # True면 화면 위쪽에 나온다 (아래쪽 장면을 가리지 않게)

    def show(self, spk, text, emo="normal"):
        text = tr(text)
        self.visible, self.speaker, self.emo, self.text = True, spk, emo, text
        self.lines = self.g.fonts.wrap(self.g.fonts.m, text, 372)
        self.shown, self.finished, self.blip = 0.0, False, 0

    def hide(self):
        self.visible = False

    @property
    def typed(self):
        return self.shown >= len(self.text)

    @property
    def talking(self):
        return self.visible and not self.typed

    def update(self, dt):
        self.slide += ((1.0 if self.visible else 0.0) - self.slide) * min(1, dt * 12)
        if not self.visible:
            return
        inp = self.g.inp
        press = "confirm" in inp.just or inp.click is not None
        if not self.typed:
            self.shown = min(len(self.text), self.shown + dt * 40)
            n = int(self.shown)
            if n > self.blip:
                if n % 2 == 0 and self.text[n - 1] not in " .,…":
                    self.g.audio.play("talk_%s" % (self.speaker or "none"), 0.5)
                self.blip = n
            if press:
                self.shown = len(self.text)
        elif press and not self.finished:
            self.finished = True
            self.g.audio.play("select", 0.6)

    def draw(self, surf, t):
        if self.slide < 0.02:
            return
        fonts = self.g.fonts
        y = int(-74 + 98 * ease_out(self.slide)) if self.top else int(H - 84 * ease_out(self.slide))
        r = pygame.Rect(12, y, W - 24, 74)
        panel(surf, r, 215)
        port = self.g.art.portraits[(self.speaker or "none", self.emo)]
        pr = pygame.Rect(r.x + 8, r.y + 10, 38, 38)
        pygame.draw.rect(surf, (20, 40, 90), pr)
        pygame.draw.rect(surf, SPK_COL[self.speaker], pr, 1)
        surf.blit(port, (pr.x + 2 + int(math.sin(t * 8) * 0.8 if self.talking else 0), pr.y + 2))
        if self.speaker:
            fonts.text(surf, fonts.s, SPK_NAME[self.speaker], (pr.centerx, pr.bottom + 4), SPK_COL[self.speaker], "midtop")
        shown = self.text[:int(self.shown)]
        lines = fonts.wrap(fonts.m, shown, 372)
        for i, ln in enumerate(lines[:4]):
            fonts.text(surf, fonts.m, ln, (r.x + 62, r.y + 8 + i * 16), (240, 248, 255))
        if self.typed and int(t * 3) % 2 == 0:
            fonts.text(surf, fonts.s, "▼", (r.right - 14, r.bottom - 14), ACCENT)


class DialogueMixin:
    def say(self, who, text, emo="normal"):
        self.dlg.show(who, text, emo)
        yield lambda: self.dlg.finished


# ------------------------------------------------------------------ 메뉴
class MenuScene(Scene):
    def __init__(self, g):
        super().__init__(g)
        self.items = []
        self.sel = 0
        self.rects = []
        self.anim = []

    def move(self, d):
        self.sel = (self.sel + d) % len(self.items)
        self.g.audio.play("select", 0.7)

    def activate(self):
        self.g.audio.play("confirm", 0.8)
        self.items[self.sel][1]()

    def update_menu(self, dt):
        inp = self.g.inp
        if "up" in inp.just:
            self.move(-1)
        if "down" in inp.just:
            self.move(1)
        if inp.moved:
            for i, r in enumerate(self.rects):
                if r.collidepoint(inp.mouse) and i != self.sel:
                    self.sel = i
                    self.g.audio.play("select", 0.5)
        if inp.click is not None:
            for i, r in enumerate(self.rects):
                if r.collidepoint(inp.click):
                    self.sel = i
                    self.activate()
                    return
        elif "confirm" in inp.just:
            self.activate()
        while len(self.anim) < len(self.items):
            self.anim.append(0.0)
        for i in range(len(self.items)):
            self.anim[i] += ((1.0 if i == self.sel else 0.0) - self.anim[i]) * min(1, dt * 14)

    def draw_menu(self, surf, x, y0, gap=22, anchor="center"):
        f = self.g.fonts
        self.rects = []
        for i, (label, _) in enumerate(self.items):
            a = self.anim[i] if i < len(self.anim) else 0
            col = lerp_col((170, 190, 215), (255, 255, 255), a)
            r = f.text(surf, f.l, label, (x + int(a * 6), y0 + i * gap), col, anchor)
            if a > 0.1:
                f.text(surf, f.l, "▶", (r.left - 12 - int(math.sin(self.t * 8) * 1.5), r.top), ACCENT)
            self.rects.append(r.inflate(40, 6))


LANG_TITLE = "Language · 언어 · 言語 · 语言 · Idioma"


class LanguageScene(MenuScene):
    """게임 시작 전 언어 선택 (첫 실행 시 자동 표시, 설정에서도 바꿀 수 있다)."""

    def __init__(self, g, first=False):
        super().__init__(g)
        self.first = first
        self.bg = Background(PAL[1], seed=3)
        self.items = [(name, (lambda c=code: self.pick(c))) for code, name in i18n.LANGS]
        self.sel = i18n.CODES.index(g.save.settings.get("language", "ko"))

    def pick(self, code):
        st = self.g.save.settings
        st["language"] = code
        self.g.save.data["lang_chosen"] = True
        i18n.set_lang(code)
        self.g.save.save()
        self.g.go(TitleScene(self.g), 0.3)

    def update(self, dt):
        super().update(dt)
        self.bg.update(dt, 20)
        self.update_menu(dt)

    def draw(self, surf):
        self.bg.draw_back(surf)
        f = self.g.fonts
        panel(surf, pygame.Rect(120, 28, W - 240, H - 56), 215)
        f.text(surf, f.m, LANG_TITLE, (W // 2, 44), (200, 225, 255), "midtop")
        self.draw_menu(surf, W // 2, 84, 30, "midtop")


class TitleScene(MenuScene):
    def __init__(self, g):
        super().__init__(g)
        self.bg = Background(PAL[1], seed=3)
        self.art = g.art
        self.items = [("게임 시작", self.start), ("조작 보기", lambda: g.go(ControlsScene(g), 0.2)),
                      ("게임 다시 시작하기", self.restart), ("설정", lambda: g.go(SettingsScene(g, TitleScene), 0.2)),
                      ("종료", self.quit)]
        self.fx = FX(g)
        self.glitch_feedback = 0.0
        self.glitch_cooldown = 0.0
        self.exit_glitched = g.save.data.get("exit_glitched", False)
        self.whale_rect = pygame.Rect(300, 150, 0, 0)

    def enter(self):
        self.g.audio.music("prologue", 1.0)

    def start(self):
        pg = self.g.save.progress
        if pg["stage"] > 1 or pg["artifacts"]:
            self.g.start_run(new=False)
        else:
            self.g.start_run(new=True)

    def restart(self):
        self.g.start_run(new=True)

    def quit(self):
        if glitch_on(self.g.save.data):
            self.glitch_exit()
        else:
            self.g.running = False

    def glitch_exit(self):
        self.exit_glitched = True
        if not self.g.save.data.get("exit_glitched", False):
            self.g.save.data["exit_glitched"] = True
            self.g.save.save()
        self.glitch()

    def glitch(self):
        self.glitch_feedback = 0.45
        if self.glitch_cooldown <= 0:
            self.g.audio.play("glitch", 0.55)
            self.glitch_cooldown = 0.3

    def update_broken_menu(self, dt):
        inp = self.g.inp
        if "up" in inp.just:
            self.move(-1)
            if self.sel != 0:
                self.glitch()
        if "down" in inp.just:
            self.move(1)
            if self.sel != 0:
                self.glitch()
        if inp.moved:
            for i, rect in enumerate(self.rects):
                if rect.collidepoint(inp.mouse) and i != self.sel:
                    self.sel = i
                    if i != 0:
                        self.glitch()
        if inp.click is not None:
            for i, rect in enumerate(self.rects):
                if rect.collidepoint(inp.click):
                    self.sel = i
                    if i == 0:
                        self.start()
                    else:
                        self.glitch()
                    return
        if "confirm" in inp.just:
            if self.sel == 0:
                self.start()
            else:
                self.glitch()
        while len(self.anim) < len(self.items):
            self.anim.append(0.0)
        for i in range(len(self.items)):
            self.anim[i] += ((1.0 if i == self.sel else 0.0) - self.anim[i]) * min(1, dt * 14)

    def update(self, dt):
        super().update(dt)
        if "devkey" in self.g.inp.just and self.whale_rect.collidepoint(self.g.inp.mouse):
            self.g.dev.open()                       # 메인 화면의 고래 위에서 R: 개발자 창
        self.bg.update(dt, 30)
        self.fx.update(dt)
        if random.random() < dt * 4:
            self.fx.p.bubbles(random.uniform(0, W), FLOOR_Y, 1, 3)
        if (self.g.save.data.get("menu_glitched", False) and not self.g.save.data.get("true_clear", False)):
            self.update_broken_menu(dt)
        elif glitch_on(self.g.save.data):
            previous = self.sel
            self.update_menu(dt)
            if self.sel == len(self.items) - 1 and self.sel != previous:
                self.glitch_exit()
        else:
            self.update_menu(dt)
        if glitch_on(self.g.save.data):
            self.glitch_feedback = max(0.0, self.glitch_feedback - dt)
            self.glitch_cooldown = max(0.0, self.glitch_cooldown - dt)

    def draw(self, surf):
        self.bg.draw_back(surf)
        t = self.t
        wh = self.art.whale["sad"][int(t * 5) % 8].copy()
        wh.fill((40, 70, 110, 255), special_flags=pygame.BLEND_RGBA_MULT)
        wh = pygame.transform.scale(wh, (int(wh.get_width() * 0.7), int(wh.get_height() * 0.7)))
        wpos = (300 - int(t * 2) % 8, 150 + int(math.sin(t * 0.9) * 4))
        self.whale_rect = pygame.Rect(wpos, wh.get_size())
        surf.blit(wh, wpos)
        d = self.art.dolphin["swim"][int(t * 9) % 8]
        dx = int((t * 40) % (W + 100)) - 50
        surf.blit(d, (dx, 130 + int(math.sin(t * 1.5 + dx * 0.02) * 12)))
        self.bg.draw_front(surf)
        self.fx.p.draw(surf)
        f = self.g.fonts
        # 로고
        tx, ty = W // 2, 38
        for k, ch in enumerate("52Hz"):
            yy = ty + int(math.sin(t * 2.2 + k * 0.7) * 3)
            xx = tx - 74 + k * 36
            f.text(surf, f.title, ch, (xx, yy), (230, 250, 255), "midtop", (10, 40, 90))
        pts = [(tx - 90 + i * 3, 104 + math.sin(i * 0.28 - t * 5) * (2 + 8 * math.sin(i / 60 * math.pi))) for i in range(61)]
        pygame.draw.lines(surf, ACCENT, False, pts, 2)
        f.text(surf, f.m, "L O S T   F R E Q U E N C Y", (tx, 114), (255, 200, 175), "midtop")
        panel(surf, pygame.Rect(W // 2 - 90, 136, 180, 22 * len(self.items) + 12), 150)
        if (self.g.save.data.get("menu_glitched", False) and not self.g.save.data.get("true_clear", False)):
            self.draw_broken_menu(surf)
        elif glitch_on(self.g.save.data):
            self.draw_exit_corrupted_menu(surf)
        else:
            self.draw_menu(surf, W // 2, 146)
        sv = self.g.save.data
        f.text(surf, f.s, "BEST %d" % sv["high_score"], (8, H - 14), (255, 255, 255))
        f.text(surf, f.s, "난이도: %s" % DIFFS[sv["settings"]["difficulty"]]["name"], (W // 2, H - 14), (200, 225, 255), "midtop")
        badges = []
        if sv["normal_clear"]:
            badges.append("★ 일반 엔딩")
        if sv["hidden_clear"]:
            badges.append("☠ 히든 엔딩")
        for i, b in enumerate(badges):
            f.text(surf, f.s, b, (W - 8, H - 14 - i * 12), (255, 210, 180) if i == 0 else (255, 90, 90), "topright")
        if sv["error_unlocked"] and int(t * 6) % 23 == 0:
            surf.fill((0, 0, 0), (W - 30, 30, 8, 8))
            surf.fill((255, 0, 60), (W - 31, 33, 4, 1))

    def draw_exit_corrupted_menu(self, surf):
        f = self.g.fonts
        self.rects = []
        exit_index = len(self.items) - 1
        for i, (label, _) in enumerate(self.items):
            a = self.anim[i] if i < len(self.anim) else 0.0
            x, y = W // 2 + int(a * 6), 146 + i * 22
            corrupt = i == exit_index and (self.exit_glitched or i == self.sel or self.glitch_feedback > 0)
            if corrupt:
                dx = int(math.sin(self.t * 35 + i) * 2)
                r = self.draw_shattered_label(surf, label, (x + dx, y), i, True)
            else:
                color = lerp_col((170, 190, 215), (255, 255, 255), a)
                r = f.text(surf, f.l, label, (x, y), color, "center")
                if a > 0.1:
                    f.text(surf, f.l, "▶", (r.left - 12, r.top), ACCENT)
            hit = f.render(f.l, label, (255, 255, 255)).get_rect(midtop=(x, y))
            self.rects.append(hit.inflate(40, 6))

    def draw_shattered_label(self, surf, label, center, index, active):
        """원래 글씨를 유지하면서 유리 파편과 색분리 글리치로 깨진 인상을 준다."""
        f = self.g.fonts
        base = f.render(f.l, label, (230, 238, 250)).copy()
        x, y = int(center[0] - base.get_width() / 2), int(center[1] - base.get_height() / 2)
        bounds = pygame.Rect(x, y, base.get_width(), base.get_height())

        for color, offset in (((255, 35, 70), -2), ((70, 230, 255), 2)):
            ghost = base.copy()
            ghost.fill((*color, 255), special_flags=pygame.BLEND_RGBA_MULT)
            ghost.set_alpha(75 if active else 48)
            surf.blit(ghost, (x + offset, y + (1 if offset < 0 else -1)))
        band = max(2, base.get_height() // 4)
        phase = int(self.t * (22 if active else 10))
        for top in range(0, base.get_height(), band):
            height = min(band, base.get_height() - top)
            jitter = int(math.sin(self.t * 38 + top * 1.7 + index) * (3 if active else 1))
            surf.blit(base, (x + jitter, y + top), pygame.Rect(0, top, base.get_width(), height))

        rng = random.Random(1801 + index * 37)
        cx = bounds.left + int(bounds.width * rng.uniform(0.30, 0.70))
        cy = bounds.top + int(bounds.height * rng.uniform(0.30, 0.70))
        old_clip = surf.get_clip()
        surf.set_clip(bounds)
        endpoints = [
            (bounds.left, bounds.top + rng.randint(0, bounds.height - 1)),
            (bounds.right - 1, bounds.top + rng.randint(0, bounds.height - 1)),
            (bounds.left + rng.randint(0, bounds.width - 1), bounds.top),
            (bounds.left + rng.randint(0, bounds.width - 1), bounds.bottom - 1),
        ]
        for ex, ey in endpoints:
            mx = (cx + ex) // 2 + rng.randint(-2, 2)
            my = (cy + ey) // 2 + rng.randint(-1, 1)
            pygame.draw.lines(surf, (255, 255, 255), False, [(cx, cy), (mx, my), (ex, ey)], 1)
            pygame.draw.lines(surf, (95, 215, 255), False, [(cx + 1, cy), (mx + 1, my), (ex + 1, ey)], 1)
            if bounds.width > 12:
                bx, by = mx + rng.randint(-3, 3), my + rng.choice((-2, 2))
                pygame.draw.line(surf, (220, 230, 245), (mx, my), (bx, by), 1)
        surf.set_clip(old_clip)
        if active and phase % 3 == 0:
            glitch_y = bounds.top + phase % max(1, bounds.height)
            pygame.draw.line(surf, (255, 35, 70), (bounds.left - 3, glitch_y), (bounds.right + 2, glitch_y), 1)
        return bounds

    def draw_broken_menu(self, surf):
        f = self.g.fonts
        self.rects = []
        for i, (label, _) in enumerate(self.items):
            a = self.anim[i] if i < len(self.anim) else 0.0
            x, y = W // 2 + int(a * 6), 146 + i * 22
            if i == 0:
                r = f.text(surf, f.l, label, (x, y), (255, 255, 255), "center")
                if a > 0.1:
                    f.text(surf, f.l, "▶", (r.left - 12, r.top), ACCENT)
            else:
                active = i == self.sel or self.glitch_feedback > 0
                dx = int(math.sin(self.t * 35 + i) * 2) if active else 0
                r = self.draw_shattered_label(surf, label, (x + dx, y), i, active)
            hit = f.render(f.l, label, (255, 255, 255)).get_rect(midtop=(x, y))
            self.rects.append(hit.inflate(40, 6))


class DifficultyScene(MenuScene):
    def __init__(self, g):
        super().__init__(g)
        self.bg = Background(PAL[1], seed=8)
        self.items = [(d["name"], (lambda i=i: self.pick(i))) for i, d in enumerate(DIFFS)]
        self.sel = g.save.settings["difficulty"]

    def pick(self, i):
        self.g.save.settings["difficulty"] = i
        self.g.save.save()
        self.g.start_run(new=True, ask=False)

    def update(self, dt):
        super().update(dt)
        self.bg.update(dt, 20)
        if "back" in self.g.inp.just:
            self.g.go(TitleScene(self.g), 0.2)
            return
        self.update_menu(dt)

    def draw(self, surf):
        self.bg.draw_back(surf)
        f = self.g.fonts
        panel(surf, pygame.Rect(90, 50, W - 180, 170), 225)
        f.text(surf, f.xl, "난이도 선택", (W // 2, 60), (255, 255, 255), "midtop")
        self.draw_menu(surf, W // 2, 108, 28)
        f.text(surf, f.m, DIFFS[self.sel]["desc"], (W // 2, 196), (255, 220, 180), "midtop")
        f.text(surf, f.s, "설정에서 언제든 바꿀 수 있어요 · ESC 돌아가기", (W // 2, 226), (150, 170, 200), "midtop")


class ControlsScene(Scene):
    def __init__(self, g):
        super().__init__(g)
        self.bg = Background(PAL[2], seed=9)

    def update(self, dt):
        super().update(dt)
        self.bg.update(dt, 20)
        if {"back", "confirm"} & self.g.inp.just or self.g.inp.click:
            self.g.audio.play("confirm")
            self.g.go(TitleScene(self.g), 0.2)

    def draw(self, surf):
        self.bg.draw_back(surf)
        f = self.g.fonts
        panel(surf, pygame.Rect(30, 20, W - 60, H - 40), 215)
        f.text(surf, f.xl, "조작 방법", (W // 2, 30), (255, 255, 255), "midtop")
        rows = [("Space / ↑ / W", "점프  (바다 중간에서 ↑도 점프. 수면 위에서 숨 쉬기)"), ("↓ / S", "바다 아래로 내려가기  (아래에서 ↑ / W = 중간으로 올라가기)"),
                ("→ / Z / X / Shift", "돌진  (짧은 무적, 화약통을 날려 보낸다)"), ("이동 쿨타임", "위아래 이동은 쓰고 나면 잠깐 기다려야 한다"), ("Space / Enter / 클릭", "대화 넘기기 · 메뉴 선택"),
                ("ESC", "일시정지  (컷신에서는 건너뛰기)"), ("F11", "전체 화면 전환")]
        if MOBILE:
            rows = [("점프 버튼", "점프  (바다 중간에서 ↑도 점프. 수면 위에서 숨 쉬기)"),
                    ("↑ / ↓ 버튼", "↓ = 바다 아래로, ↑ = 중간으로  (중간에서 ↑ = 점프)"),
                    ("돌진 버튼", "돌진  (짧은 무적, 화약통을 날려 보낸다)"), ("이동 쿨타임", "위아래 이동은 쓰고 나면 잠깐 기다려야 한다"),
                    ("화면 탭", "대화 넘기기 · 메뉴 선택"), ("Ⅱ 버튼", "일시정지  (컷신에서는 건너뛰기)"),
                    ("뒤로 가기", "메뉴에서 돌아가기")]
        vx = 135 if MOBILE else 190
        for i, (k, v) in enumerate(rows):
            f.text(surf, f.m, k, (50, 64 + i * 21), ACCENT)
            f.text(surf, f.m, v, (vx, 64 + i * 21), (235, 240, 255))
        f.text(surf, f.m, "토네이도는 점프로만 피할 수 있다! 숨 게이지가 0이면 즉시 게임 오버.", (W // 2, 222), (255, 220, 180), "midtop")
        f.text(surf, f.m, "화약통은 돌진으로 날려 버리고, 초록 회복 작살은 일부러 맞자!", (W // 2, 238), (150, 255, 190), "midtop")
        f.text(surf, f.s, "화면을 탭해 돌아가기" if MOBILE else "아무 키나 눌러 돌아가기", (W // 2, 254), (150, 170, 200), "midtop")


class SettingsScene(MenuScene):
    def __init__(self, g, back):
        super().__init__(g)
        self.back = back          # Scene 클래스 또는 인스턴스
        self.bg = Background(PAL[5], seed=5)
        self.rows = (["difficulty", "language", "master", "music", "sfx", "shake", "fx", "touch", "back"] if MOBILE else
                     ["difficulty", "language", "master", "music", "sfx", "shake", "fx", "fullscreen", "resolution", "back"])
        self.quit_label = "그가 기다리고 있어" if glitch_on(g.save.data) else "강제 종료"
        self.items = [(self.quit_label, self.force_quit)] + [(r, lambda: None) for r in self.rows]
        self.sel = 1
        self.quit_rect = pygame.Rect(76, 25, 142, 21)
        self.row_rects = []
        self.glitch_t = 0.0
        self.leaving = False
        self.leave_timer = 0.0
        self.red_bg = Background(PAL["hidden"], seed=53)

    def force_quit(self):
        if glitch_on(self.g.save.data):
            self.glitch()
            return
        self.g.save.save()
        self.g.running = False

    def glitch(self):
        self.glitch_t = 0.4
        self.g.audio.play("glitch", 0.55)

    def label(self, r):
        return {"language": "언어", "difficulty": "난이도", "master": "전체 음량", "music": "음악 음량", "sfx": "효과음 음량", "shake": "화면 흔들림",
                "fx": "시각 효과", "fullscreen": "전체 화면", "resolution": "해상도", "touch": "터치 버튼", "back": "돌아가기"}[r]

    def value(self, r):
        st = self.g.save.settings
        if r in ("master", "music", "sfx"):
            return st[r]
        if r in ("shake", "fullscreen", "touch"):
            return "ON" if st[r] else "OFF"
        if r == "fx":
            return "보통" if st["fx"] else "줄임"
        if r == "language":
            return i18n.NATIVE[st["language"]]
        if r == "resolution":
            return Display.RES_LABEL[st["resolution"]]
        if r == "difficulty":
            return DIFFS[st["difficulty"]]["name"]
        return ""

    def change(self, r, d):
        g, st = self.g, self.g.save.settings
        if r in ("master", "music", "sfx"):
            st[r] = round(clamp(st[r] + 0.1 * d, 0, 1), 2)
            g.audio.apply_volumes()
            g.audio.play("select")
        elif r in ("shake", "fullscreen", "touch"):
            st[r] = not st[r]
            if r == "fullscreen":
                g.display.apply()
        elif r == "fx":
            st["fx"] = 1 - st["fx"]
        elif r == "resolution":
            st["resolution"] = (st["resolution"] + d) % 3
            g.display.apply()
        elif r == "difficulty":
            st["difficulty"] = (st["difficulty"] + d) % 3
        elif r == "language":
            i = (i18n.CODES.index(st["language"]) + d) % len(i18n.CODES)
            st["language"] = i18n.CODES[i]
            i18n.set_lang(st["language"])
            st["lang_chosen"] = True
        elif r == "back":
            self.leave()
            return
        g.save.save()
        self.g.apply_settings()
        g.audio.play("select", 0.6)

    def leave(self):
        if self.leaving:
            return
        if glitch_on(self.g.save.data):
            self.g.save.data["menu_glitched"] = True
            self.g.save.save()
            self.leaving = True
            self.leave_timer = 0.3
            return
        self.g.save.save()
        self.finish_leave(0.2)

    def finish_leave(self, fade):
        self.leaving = False
        self.leave_timer = 0.0
        if isinstance(self.back, type):
            self.g.go(self.back(self.g), fade)
        else:
            self.g.scene = self.back

    def update(self, dt):
        super().update(dt)
        self.glitch_t = max(0.0, self.glitch_t - dt)
        if self.leaving:
            self.red_bg.update(dt, 20)
            self.leave_timer -= dt
            if self.leave_timer <= 0:
                self.finish_leave(0.0)
            return
        self.bg.update(dt, 20)
        inp = self.g.inp
        r = self.rows[self.sel - 1] if self.sel > 0 else None
        if "back" in inp.just:
            self.leave()
            return
        if r is not None and "left" in inp.just:
            self.change(r, -1)
            if self.leaving:
                return
        if r is not None and "right" in inp.just:
            self.change(r, 1)
            if self.leaving:
                return
        if "confirm" in inp.just:
            if self.sel == 0:
                self.force_quit()
                return
            if r != "back":
                self.change(r, 1)
            else:
                self.leave()
                return
        if inp.moved and self.quit_rect.collidepoint(inp.mouse):
            self.sel = 0
        elif inp.moved:
            for i, rr in enumerate(self.row_rects):
                if rr.collidepoint(inp.mouse):
                    self.sel = i + 1
        if inp.click is not None and self.quit_rect.collidepoint(inp.click):
            self.sel = 0
            self.force_quit()
            return
        if inp.click is not None:
            for i, rr in enumerate(self.row_rects):
                if rr.collidepoint(inp.click):
                    self.sel = i + 1
                    name = self.rows[i]
                    if name in ("master", "music", "sfx") and inp.click[0] > 250:
                        v = clamp(round((inp.click[0] - 270) / 100, 1), 0, 1)
                        self.g.save.settings[name] = v
                        self.g.audio.apply_volumes()
                        self.g.save.save()
                        self.g.audio.play("select")
                    else:
                        self.change(name, 1)
                    if self.leaving:
                        return
                    break
        if "up" in inp.just:
            self.move(-1)
        if "down" in inp.just:
            self.move(1)

    def draw(self, surf):
        (self.red_bg if self.leaving else self.bg).draw_back(surf)
        f = self.g.fonts
        panel(surf, pygame.Rect(60, 18, W - 120, H - 36), 220)
        f.text(surf, f.xl, "설정", (W // 2 + 40, 24), (255, 255, 255), "midtop")
        quit_bg = (120, 45, 55) if self.sel == 0 else (48, 34, 56)
        quit_border = (255, 150, 155) if self.sel == 0 else (160, 105, 125)
        pygame.draw.rect(surf, quit_bg, self.quit_rect)
        pygame.draw.rect(surf, quit_border, self.quit_rect, 1)
        if self.glitch_t > 0:
            label = f.render(f.s, self.quit_label, (255, 235, 245)).copy()
            lx, ly = label.get_rect(center=self.quit_rect.center).topleft
            for tint, offset in (((255, 35, 70), -2), ((70, 230, 255), 2)):
                ghost = label.copy()
                ghost.fill((*tint, 255), special_flags=pygame.BLEND_RGBA_MULT)
                ghost.set_alpha(90)
                surf.blit(ghost, (lx + offset, ly))
            band = max(2, label.get_height() // 3)
            for top in range(0, label.get_height(), band):
                h = min(band, label.get_height() - top)
                jitter = int(math.sin(self.t * 44 + top) * 2)
                surf.blit(label, (lx + jitter, ly + top), pygame.Rect(0, top, label.get_width(), h))
            crack = label.get_rect(topleft=(lx, ly))
            old_clip = surf.get_clip()
            surf.set_clip(crack)
            center = (crack.centerx, crack.centery)
            for end in ((crack.left, crack.top), (crack.right - 1, crack.top + 2),
                        (crack.left + 4, crack.bottom - 1), (crack.right - 1, crack.bottom - 2)):
                mid = ((center[0] + end[0]) // 2, (center[1] + end[1]) // 2 + 1)
                pygame.draw.lines(surf, (255, 255, 255), False, (center, mid, end), 1)
            surf.set_clip(old_clip)
        else:
            f.text(surf, f.s, self.quit_label, self.quit_rect.center, (255, 225, 225), "center")
        self.row_rects = []
        for i, r in enumerate(self.rows):
            y = 56 + i * 18
            sel = i + 1 == self.sel
            col = (255, 255, 255) if sel else (170, 190, 215)
            rect = pygame.Rect(76, y - 3, W - 152, 17)
            self.row_rects.append(rect)
            if sel:
                pygame.draw.rect(surf, (40, 80, 150), rect)
                f.text(surf, f.m, "▶", (80, y), ACCENT)
            f.text(surf, f.m, self.label(r), (96, y), col)
            v = self.value(r)
            if isinstance(v, float):
                for k in range(10):
                    c = ACCENT if k < round(v * 10) else (50, 70, 110)
                    surf.fill(c, (270 + k * 10, y + 3, 8, 8))
                f.text(surf, f.s, "%d%%" % round(v * 100), (W - 82, y + 1), col, "topright")
            elif v:
                f.text(surf, f.m, v, (W - 82, y), ACCENT if sel else col, "topright")
        f.text(surf, f.s, "탭해서 조절 · 뒤로 가기 버튼으로 돌아가기" if MOBILE else "←/→ 조절 · ESC 돌아가기",
               (W // 2, H - 34), (150, 170, 200), "midtop")


class PauseScene(MenuScene):
    def __init__(self, g, parent):
        super().__init__(g)
        self.parent = parent
        self.items = [("계속하기", self.resume), ("설정", lambda: setattr(g, "scene", SettingsScene(g, self))),
                      ("타이틀로", lambda: g.go(TitleScene(g), 0.3))]

    def resume(self):
        self.g.scene = self.parent

    def update(self, dt):
        self.t += dt
        if "back" in self.g.inp.just:
            self.resume()
            return
        self.update_menu(dt)

    def draw(self, surf):
        self.parent.draw(surf)
        ov = pygame.Surface((W, H))
        ov.set_alpha(150)
        surf.blit(ov, (0, 0))
        f = self.g.fonts
        panel(surf, pygame.Rect(W // 2 - 80, 80, 160, 110), 225)
        f.text(surf, f.l, "일시정지", (W // 2, 88), (255, 255, 255), "midtop")
        self.draw_menu(surf, W // 2, 118)


class GameOverScene(MenuScene):
    def __init__(self, g, retry, reason=None):
        super().__init__(g)
        self.reason = reason
        self.items = [("다시 도전", retry), ("타이틀로", lambda: g.go(TitleScene(g), 0.3))]
        self.bg = Background(PAL[4], seed=2)

    def enter(self):
        self.g.audio.stop_music()

    def update(self, dt):
        super().update(dt)
        self.bg.update(dt, 8)
        self.update_menu(dt)

    def draw(self, surf):
        self.bg.draw_back(surf)
        ov = pygame.Surface((W, H))
        ov.set_alpha(150)
        surf.blit(ov, (0, 0))
        f = self.g.fonts
        d = self.g.art.dolphin["hit"][0]
        surf.blit(pygame.transform.flip(d, False, True), (W // 2 - 23, 70 + int(math.sin(self.t * 2) * 3)))
        f.text(surf, f.xl, "GAME OVER", (W // 2, 106), (255, 110, 120), "midtop")
        f.text(surf, f.m, "숨이 다해 버렸어… 가끔은 수면 위로 올라가자." if self.reason == "drown" else "아직 고래의 노래는 닿지 않았어…", (W // 2, 142), (220, 225, 245), "midtop")
        self.draw_menu(surf, W // 2, 172)


# ------------------------------------------------------------------ 컷신
class Actor:
    def __init__(self, kind, x, y, scale=1.0, mood="normal"):
        self.kind, self.x, self.y, self.scale, self.mood = kind, float(x), float(y), scale, mood
        self.t = random.random() * 5
        self.talking = False
        self.tw = None
        self.sc = None
        self.visible = True
        self.dark = False

    def move(self, x, y, dur):
        self.tw = [self.x, self.y, x, y, dur, 0.0]

    def scale_to(self, s, dur):
        self.sc = [self.scale, s, dur, 0.0]

    @property
    def moving(self):
        return self.tw is not None

    def update(self, dt):
        self.t += dt
        if self.tw:
            x0, y0, x1, y1, d, e = self.tw
            e += dt
            k = ease_in_out(e / d)
            self.x, self.y = lerp(x0, x1, k), lerp(y0, y1, k)
            self.tw = None if e >= d else [x0, y0, x1, y1, d, e]
        if self.sc:
            a, b, d, e = self.sc
            e += dt
            self.scale = lerp(a, b, ease_in_out(e / d))
            self.sc = None if e >= d else [a, b, d, e]

    def image(self, art):
        t = self.t
        if self.kind == "dolphin":
            m = self.mood if self.mood in ("happy", "sad") else "swim"
            return art.dolphin[m][int(t * 9) % 8]
        if self.kind == "twisted":
            return art.whale_hidden[int(t * 9) % 6]
        if self.kind == "whale":
            m = "happy" if self.mood == "happy" else "sad"
            return art.whale[m][int(t * 4) % 8]
        if self.kind == "shrimp":
            return art.shrimp[1 if self.talking and int(t * 8) % 2 else 0]
        return art.octopus[int(t * 3) % 2]

    def draw(self, surf, art):
        if not self.visible:
            return
        img = self.image(art)
        if abs(self.scale - 1) > 0.01:
            img = pygame.transform.scale(img, (int(img.get_width() * self.scale), int(img.get_height() * self.scale)))
        bob = math.sin(self.t * 2.2) * (3 if self.kind in ("whale", "twisted") else 2)
        jx = random.choice((0, 0, 0, 2, -2)) if self.kind == "twisted" else 0      # 뒤틀린 고래는 떨린다
        surf.blit(img, img.get_rect(center=(int(self.x) + jx, int(self.y + bob))))

    def eye(self):
        return self.x + 48 * self.scale, self.y - 6 * self.scale


class Cutscene(Scene, DialogueMixin):
    def __init__(self, g, pal, music):
        super().__init__(g)
        self.bg = Background(PAL[pal], seed=21)
        self.fx = FX(g)
        self.dlg = DialogueBox(g)
        self.a = {}
        self.music = music
        self.zoom, self.zoom_t = 1.0, 1.0
        self.focus = [W / 2, H / 2]
        self.focus_t = [W / 2, H / 2]
        self.bars, self.bars_t = 0.0, 0.0
        self.speed = 40
        self.script = None
        self.done = False
        self.world = pygame.Surface((W, H))
        self.tear_t = 0.0

    def enter(self):
        if self.music:
            self.g.audio.music(self.music, 1.0)

    def look(self, actor=None, zoom=1.0):
        if actor is None:
            self.focus_t, self.zoom_t = [W / 2, H / 2], 1.0
        else:
            self.focus_t, self.zoom_t = [actor.x, actor.y], zoom

    def two_shot(self, a, b, zoom=1.3, margin=14):
        """두 인물이 모두 화면 안에 들어오게 카메라를 맞춘다 (한쪽이 화면 끝에서 잘리지 않게)."""
        boxes = []
        for act in (a, b):
            img = act.image(self.g.art)
            hw, hh = img.get_width() * act.scale / 2, img.get_height() * act.scale / 2
            ax, ay = (act.tw[2], act.tw[3]) if act.moving else (act.x, act.y)
            boxes.append((ax - hw, ay - hh, ax + hw, ay + hh))
        x0, y0 = min(q[0] for q in boxes) - margin, min(q[1] for q in boxes) - margin
        x1, y1 = max(q[2] for q in boxes) + margin, max(q[3] for q in boxes) + margin
        self.focus_t = [(x0 + x1) / 2, (y0 + y1) / 2]
        self.zoom_t = max(1.0, min(zoom, W / (x1 - x0), H / (y1 - y0)))

    def wait_move(self, *actors):
        return lambda: not any(a.moving for a in actors)

    def finish(self):
        raise NotImplementedError

    def update(self, dt):
        super().update(dt)
        self.bg.update(dt, self.speed)
        self.fx.update(dt)
        for a in self.a.values():
            a.update(dt)
            a.talking = self.dlg.talking and self.dlg.speaker == a.kind
        self.dlg.update(dt)
        k = min(1, dt * 3)
        self.zoom += (self.zoom_t - self.zoom) * k
        self.focus[0] += (self.focus_t[0] - self.focus[0]) * k
        self.focus[1] += (self.focus_t[1] - self.focus[1]) * k
        self.bars += (self.bars_t - self.bars) * min(1, dt * 4)
        self.tear_t = max(0.0, self.tear_t - dt)
        self.script.update(dt)
        if "back" in self.g.inp.just and not self.done:
            self.finish()

    def draw_world(self, surf):
        self.bg.draw_back(surf)
        for a in self.a.values():
            a.draw(surf, self.g.art)
        self.bg.draw_front(surf)
        self.fx.p.draw(surf)
        self.fx.draw_rings(surf)

    def draw(self, surf):
        w = self.world
        self.draw_world(w)
        if self.zoom > 1.003:
            vw, vh = W / self.zoom, H / self.zoom
            x = clamp(self.focus[0] - vw / 2, 0, W - vw)
            y = clamp(self.focus[1] - vh / 2, 0, H - vh)
            sub = w.subsurface(pygame.Rect(int(x), int(y), int(vw), int(vh)))
            pygame.transform.scale(sub, (W, H), surf)
        else:
            surf.blit(w, (0, 0))
        self.fx.draw_flash(surf)
        if self.bars > 0.5:
            hb = int(self.bars)
            surf.fill((0, 0, 0), (0, 0, W, hb))
            surf.fill((0, 0, 0), (0, H - hb, W, hb))
        self.dlg.draw(surf, self.t)
        if not self.done and not getattr(self, "song_started", False):      # 진엔딩의 노래 중에는 건너뛸 수 없다
            if MOBILE and self.g.save.settings.get("touch", True):
                self.g.fonts.text(surf, self.g.fonts.s, "건너뛰기", (W - 22, 38), (200, 215, 240), "topright")
            else:
                self.g.fonts.text(surf, self.g.fonts.s, "ESC: 건너뛰기", (W - 8, 6), (200, 215, 240), "topright")


class PrologueScene(Cutscene):
    def __init__(self, g):
        super().__init__(g, 1, "prologue")
        self.script = Script(self.flow())
        self.bars_t = 16
        self.tear_t = 0.0
        self.tear_emit = 0.0

    def finish(self):
        if self.done:
            return
        self.done = True
        self.g.begin_stage(1)

    def update(self, dt):
        super().update(dt)
        wh = self.a.get("whale")
        if wh and wh.mood == "sad" and wh.visible:
            self.tear_emit -= dt
            if self.tear_emit <= 0:
                self.tear_emit = 0.35
                ex, ey = wh.eye()
                self.fx.p.add(ex, ey + 4, 0, 10, 1.2, (170, 225, 255), 1, "sq", 60)

    def flow(self):
        sv = self.g.save.data
        if sv.get("normal_clear") and not sv.get("rope_route"):      # 2회차: 고래가 나오지 않는 시작
            yield from self.flow_second()
            return
        say = self.say
        d = self.a["dolphin"] = Actor("dolphin", -40, 140)
        d.move(130, 140, 3.5)
        yield 1.2
        yield from say(None, "넓고 푸른 바다. 돌고래는 오늘도 새로운 친구를 찾아 헤엄치고 있었다.")
        yield self.wait_move(d)
        self.g.audio.play("whale", 0.7)
        yield 1.2
        yield from say(None, "……? 아주 낮고 먼 곳에서, 누군가의 노랫소리가 들려온다.")
        wh = self.a["whale"] = Actor("whale", 450, 118, 0.75, "sad")
        wh.move(360, 112, 3.0)
        self.look(wh, 1.15)
        yield self.wait_move(wh)
        yield from say(None, "혼자 헤엄치는 커다란 고래였다. 어딘가 쓸쓸해 보인다.")
        d.move(235, 125, 2.4)
        yield self.wait_move(d)
        self.look(d, 1.35)
        d.mood = "happy"
        yield from say("dolphin", "안녕! 나는 돌고래야. 너는 누구니? 혼자서 뭐 하고 있어?", "happy")
        self.look(wh, 1.35)
        self.g.audio.play("whale", 0.9)
        yield from say("whale", "(우우우우웅……  우우……)", "sad")
        self.look(d, 1.35)
        d.mood = "normal"
        yield from say("dolphin", "……? 무슨 말인지 하나도 모르겠어. 다시 한 번 말해 줄래?", "surprise")
        yield from say("dolphin", "내 말, 들리니? 나는 돌고래라고! 돌-고-래!", "surprise")
        self.look(wh, 1.35)
        wh.scale_to(0.8, 1.0)
        self.g.audio.play("whale", 1.0)
        yield from say("whale", "(우우…… 우웅……?)", "surprise")
        self.look(None)
        yield from say(None, "52Hz. 다른 고래들은 들을 수 없는 높이로 노래하는 고래. 서로의 목소리는 끝내 닿지 않았다.")
        self.look(wh, 1.35)
        yield from say("whale", "(…………우우우우웅…….)", "sad")
        self.fx.shake(2, 0.3)
        self.dlg.hide()
        wh.move(640, 96, 6.0)
        wh.scale_to(0.45, 6.0)
        self.g.audio.play("whale", 1.0)
        d.mood = "sad"
        self.look(d, 1.2)
        yield from say("dolphin", "잠깐, 가지 마! ……내 말이, 닿지 않았어.", "sad")
        self.dlg.hide()
        yield 1.0
        self.look(None)
        sh = self.a["shrimp"] = Actor("shrimp", 345, 272, 1.5)       # 대사창에 가리지 않게 위쪽에서 튀어나온다
        sh.move(345, 146, 0.7)
        self.g.audio.play("bubble", 0.8)
        yield self.wait_move(sh)
        self.look(sh, 1.4)
        yield from say("shrimp", "휴, 저런……. 방금 52Hz 고래를 만난 거지?", "surprise")
        yield from say("shrimp", "그 고래의 노래는 너무 낮아서, 바다 그 누구와도 대화할 수 없었어. 평생 혼자 노래해 왔지.", "sad")
        self.look(d, 1.3)
        yield from say("dolphin", "……그럼 이대로 포기해야 하는 거야?", "sad")
        self.look(sh, 1.4)
        yield from say("shrimp", "포기하긴! 일단 바다를 헤엄쳐 봐. 위험한 것도 많으니까 조심하고!", "happy")
        self.dlg.hide()
        self.look(None)
        yield 0.4
        self.finish()

    def flow_second(self):
        """2회차의 시작: 고래도, 고래 이야기도 없다."""
        say = self.say
        d = self.a["dolphin"] = Actor("dolphin", -40, 140)
        d.move(150, 140, 3.5)
        yield 1.2
        yield from say(None, "넓고 푸른 바다. 돌고래는 오늘도 새로운 친구를 찾아 헤엄치고 있었다.")
        yield self.wait_move(d)
        yield 0.6
        sh = self.a["shrimp"] = Actor("shrimp", 345, 272, 1.5)
        sh.move(345, 146, 0.7)
        self.g.audio.play("bubble", 0.8)
        yield self.wait_move(sh)
        self.look(sh, 1.4)
        yield from say("shrimp", "어서 와! 바다 곳곳에 서로 다른 Hz를 지닌 아티팩트 다섯 개가 흩어져 있어.", "happy")
        self.look(d, 1.3)
        d.mood = "happy"
        yield from say("dolphin", "정말? 그럼 모아 볼래!", "happy")
        self.look(sh, 1.4)
        yield from say("shrimp", "좋아! 하지만 조심해. 바다엔 작살과 토네이도(이건 점프로만 피할 수 있어), 해파리, 상어까지 위험한 것투성이야. 아, 가끔 초록빛 회복 작살이 날아오는데, 그건 일부러 맞아야 체력이 차오르니까 놓치지 마!", "normal")
        yield from say("shrimp", "점프로 뛰어오르고, 위아래 바다를 오가며 피하고(자주 옮기면 잠깐 쉬어야 해), 돌진으로 헤쳐 나가!", "happy")
        yield from say("shrimp", "참, 돌고래는 숨을 쉬어야 하잖아? 가끔 점프해서 수면 위에서 숨을 쉬어. 숨이 다 닳으면 끝이야! 행운을 빌게!", "surprise")
        self.dlg.hide()
        self.look(None)
        yield 0.4
        self.finish()


ENDING_LINES = {
    "hope": dict(
        whale1="오래전부터 계속 노래했어. 누군가 대답해 주길 바라면서……. 그 마음이 희망이었나 봐.",
        dolphin1="그 희망이 나한테까지 닿았어. 이제 내가 대답할게. 넌 더 이상 혼자가 아니야.",
        whale2="고마워……. 내 노래가 누군가에게 닿은 건, 처음이야.",
        sun_d="내일 아침의 해도 같이 볼 수 있겠지?", sun_w="응. 내일도, 그다음 날도. 우리의 노래는 계속될 거야.",
        night_w="응. 오늘 밤은 내 노래가 아주 멀리까지 닿을 것 같아.",
        night_d="앞으로도 계속 이야기하자. 별이 질 때까지, 매일 밤."),
    "courage": dict(
        whale1="사실 무서웠어. 아무도 듣지 못할 노래를 계속 부르는 게. 그래도 멈출 수 없었어.",
        dolphin1="그 용기가 날 여기까지 데려왔어. 이제 내가 대답할게. 넌 더 이상 혼자가 아니야.",
        whale2="고마워……. 용기를 내길 잘했어. 내 노래가 누군가에게 닿았으니까.",
        sun_d="무서워도 한 걸음씩 나아가길 잘했어.", sun_w="그래, 그 한 걸음 덕분에 우리가 만났잖아.",
        night_w="응. 이제는 어두운 밤바다도 무섭지 않아.",
        night_d="앞으로 어떤 바다가 와도, 같이 헤엄치자."),
    "overcome": dict(
        whale1="우린 목소리의 높이가 너무 달랐지. 그 벽을 넘을 수 있을 거라곤 생각도 못 했어.",
        dolphin1="다섯 개의 조각이 그 벽을 넘게 해 줬어. 이제 내가 대답할게. 넌 더 이상 혼자가 아니야.",
        whale2="고마워……. 다르다고 해서 닿지 못하는 건 아니었구나.",
        sun_d="다르다는 게 더 이상 멀다는 뜻은 아니야.", sun_w="맞아. 다른 소리라서, 하나로 겹쳤을 때 더 아름다운 거야.",
        night_w="응. 이 별빛처럼, 우리의 소리도 끝까지 닿을 거야.",
        night_d="앞으로 무슨 일이 와도, 우리 같이 넘어가자."),
}


class EndingScene(Cutscene):
    """일반 엔딩: 대화 → 석양 → 별이 뜬 밤 → 엔딩 크레딧 → 오류 물체 → 타이틀"""
    rope_form, rope_a = 0.0, 1.0                     # (진엔딩 장면은 __init__ 을 따로 쓰므로 기본값을 둔다)

    def __init__(self, g, choice="hope"):
        super().__init__(g, 5, "ending")
        self.choice = choice if choice in ENDING_LINES else "hope"
        self.bgs = [self.bg, Background(PAL["end"], seed=4), Background(PAL["night"], seed=6)]
        self.mix = 0.0
        self.orbit = 0.0
        self.merge = 0.0
        self.rope_form, self.rope_a = 0.0, 1.0           # 아티팩트가 진한 밧줄로 바뀌어 돌고래와 고래를 이어 준다
        self.sun_y = 70.0
        self.sun_on = False
        self.stars_on = 0.0
        self.black = 0.0
        self.credits = 0.0
        self.err_x = None
        self.tear_emit = 0.0
        self.script = Script(self.flow())
        self.tmp = pygame.Surface((W, H))
        g.audio.music("s5", 0.5)
        sv = g.save.data
        sv["normal_clear"] = True
        sv["error_unlocked"] = True
        sv["high_score"] = max(sv["high_score"], g.run.score if g.run else 0)
        sv["progress"] = new_progress()
        g.save.save()

    def enter(self):
        pass

    def finish(self):
        if self.done:
            return
        self.done = True
        self.g.go(TitleScene(self.g), 0.6)

    def update(self, dt):
        for b in self.bgs:
            b.update(dt, 20)
        super().update(dt)
        wh = self.a.get("whale")
        if wh:
            self.tear_emit -= dt
            if self.tear_emit <= 0 and wh.mood == "sad":
                self.tear_emit = 0.3
                ex, ey = wh.eye()
                self.fx.p.add(ex, ey + 4, 0, 10, 1.2, (170, 225, 255), 1, "sq", 60)
        if self.sun_on:
            self.sun_y += dt * 4.5

    def draw_world(self, surf):
        i = int(min(self.mix, 1.999))
        k = self.mix - i
        self.bgs[i].draw_back(surf)
        if k > 0.01 and i < 2:
            self.bgs[i + 1].draw_back(self.tmp)
            self.tmp.set_alpha(int(255 * k))
            surf.blit(self.tmp, (0, 0))
        if self.sun_on and self.mix < 1.6:
            surf.set_clip(pygame.Rect(0, 0, W, SURF_Y + 1))
            for r, c in ((46, (255, 170, 120)), (34, (255, 205, 140)), (26, (255, 238, 170))):
                pygame.draw.circle(surf, c, (W // 2 - 10, int(self.sun_y)), r)
            surf.set_clip(None)
        if self.stars_on > 0:
            for x, y, p in self.bgs[2].stars:
                if math.sin(self.t * 2 + p) > -0.3 and (x * 7 + y * 3) % 100 < self.stars_on * 100:
                    surf.set_at((int(x), int(y)), (255, 255, 255))
                    if p > 4.5:
                        surf.fill((200, 220, 255), (int(x) - 1, int(y), 3, 1))
                        surf.fill((200, 220, 255), (int(x), int(y) - 1, 1, 3))
        for a in self.a.values():
            a.draw(surf, self.g.art)
        # 아티팩트가 돌고래 곁에 머물다 둘 사이에 줄줄이 이어져 늘어서고, 그 줄이 굵어지며 밧줄로 바뀐다
        if "dolphin" in self.a:
            d, wh = self.a["dolphin"], self.a.get("whale")
            if wh and self.orbit > 0.01 and (self.merge > 0 or self.rope_form > 0):
                m = clamp(self.merge, 0, 1)
                if self.rope_form < 0.05:                                  # 돌고래에서 고래 쪽으로 가는 줄이 늘어나고, 줄을 따라 아티팩트가 하나씩 나타난다
                    n = 40
                    last = None
                    for j in range(int(n * m) + 1):
                        x, y = self.rope_pt(j / n, d, wh)
                        if last:
                            pygame.draw.line(surf, self.ROPE[0], (int(last[0]), int(last[1]) + 1), (int(x), int(y) + 1), 1)
                            pygame.draw.line(surf, self.ROPE[2], (int(last[0]), int(last[1])), (int(x), int(y)), 1)
                        last = (x, y)
                if self.rope_form > 0.01 and self.rope_a > 0.01:
                    self.draw_rope(surf, d, wh)
                if self.rope_form < 1.0:
                    for i in range(5):
                        u = (i + 1) / 6
                        pop = clamp((m - u * 0.9) / 0.1, 0, 1)             # 줄이 닿는 순간 그 자리에 나타난다
                        vis = pop * (1.0 - self.rope_form)
                        if vis <= 0.01:
                            continue
                        px, py = self.rope_pt(u, d, wh)
                        img = self.g.art.artifact[(i, True)]
                        if vis < 0.99:
                            img = faded(img, vis)
                        else:
                            pygame.draw.circle(surf, artmod.ARTIFACT_COLORS[i], (int(px), int(py)), 11, 1)
                        surf.blit(img, img.get_rect(center=(int(px), int(py))))
        self.bgs[min(2, int(round(self.mix)))].draw_front(surf)
        self.fx.p.draw(surf)
        self.fx.draw_rings(surf)

    ROPE = ((60, 38, 6), (128, 92, 18), (176, 134, 36))      # 윤곽 / 몸 / 하이라이트 (3회차 동아줄보다 진한 겨자색)

    def rope_pt(self, u, d, wh):
        """밧줄 위의 점 (돌고래 코 → 고래 몸, 가운데가 살짝 늘어진다)."""
        ax, ay, bx, by = d.x + 14, d.y + 6, wh.x - 38, wh.y + 8
        sag = 11 + math.sin(self.t * 2.0) * 1.5
        return lerp(ax, bx, u), lerp(ay, by, u) + math.sin(math.pi * u) * sag

    def draw_rope(self, surf, d, wh):
        """아티팩트를 잇던 가는 줄이 굵어져 돌고래와 고래를 잇는 진한 밧줄이 된다."""
        n = 44
        form = ease_out(clamp(self.rope_form, 0, 1))
        P = [self.rope_pt(j / n, d, wh) + (j,) for j in range(n + 1)]
        xs, ys = [p[0] for p in P], [p[1] for p in P]
        x0, y0 = int(min(xs)) - 8, int(min(ys)) - 8
        tmp = artmod.S(int(max(xs) - min(xs)) + 16, int(max(ys) - min(ys)) + 16)
        line = [(p[0] - x0, p[1] - y0) for p in P]
        wid = 1 + int(round(2 * form))                              # 1px 줄 → 3px 밧줄
        pygame.draw.lines(tmp, self.ROPE[0], False, line, wid + 2)
        pygame.draw.lines(tmp, self.ROPE[1], False, line, wid)
        if wid >= 2:
            pygame.draw.lines(tmp, self.ROPE[2], False, [(x, y - 1) for x, y in line], 1)
        if form > 0.5:                                              # 꼬인 줄의 결
            for (x, y), p in zip(line, P):
                if p[2] % 3 == 0:
                    pygame.draw.line(tmp, self.ROPE[0], (x - 1, y - 1), (x + 1, y + 1))
        if form > 0.9:                                              # 양쪽 끝의 매듭
            for x, y in (line[0], line[-1]):
                pygame.draw.circle(tmp, self.ROPE[0], (int(x), int(y)), 4)
                pygame.draw.circle(tmp, self.ROPE[1], (int(x), int(y)), 3)
        if self.rope_a < 0.99:
            tmp = faded(tmp, self.rope_a)
        surf.blit(tmp, (x0, y0))

    def draw(self, surf):
        super().draw(surf)
        f = self.g.fonts
        if self.black > 0.01:
            ov = pygame.Surface((W, H))
            ov.set_alpha(int(255 * self.black))
            surf.blit(ov, (0, 0))
        if self.credits > 0.01:
            a = int(255 * self.credits)
            for txt, y, font, col in (("52Hz", 90, f.title, (230, 250, 255)), ("LOST FREQUENCY", 140, f.m, (255, 205, 175)),
                                      ("— %s —" % FINAL_CHOICES[self.choice]["name"], 160, f.m, FINAL_CHOICES[self.choice]["col"]),
                                      ("플레이해 주셔서 감사합니다", 180, f.m, (200, 215, 240))):
                img = f.render(font, txt, col).copy()
                img.set_alpha(a)
                surf.blit(img, img.get_rect(midtop=(W // 2, y)))
        if self.err_x is not None:
            ey = 132
            x = int(self.err_x)
            ef = self.g.art.error[int(self.t * 20) % 6]
            surf.blit(ef, (x - 8 + random.choice((0, 0, 3, -3)), ey))
            if random.random() < 0.5:
                surf.fill((255, 0, 60), (x - 30, ey + random.randint(-5, 20), 60, 1))
            if random.random() < 0.3:
                surf.fill((0, 230, 230), (x - 20, ey + random.randint(-5, 20), 40, 1))

    def flow(self):
        say, g = self.say, self.g
        L = ENDING_LINES[self.choice]
        self.bars_t = 14
        d = self.a["dolphin"] = Actor("dolphin", -40, 150)
        wh = self.a["whale"] = Actor("whale", 380, 140, 1.0, "sad")
        d.move(120, 150, 2.5)
        yield 1.0
        yield from say(None, "다섯 개의 아티팩트가 모두 모였다. 저마다 다른 Hz로 반짝인다.")
        self.orbit = 1.0
        d.move(250, 140, 3.0)
        yield self.wait_move(d)
        self.look(wh, 1.3)
        yield from say("whale", "(……우웅……?)", "surprise")
        self.look(d, 1.3)
        yield from say("dolphin", "안녕! 내 말, 들리니……?", "happy")
        self.dlg.hide()
        self.merge = 0.0
        for _ in range(30):                                 # 아티팩트가 돌고래와 고래 사이로 모인다
            self.merge += 1 / 30
            yield 0.03
        g.audio.play("bubble", 0.8)
        for _ in range(22):                                 # 진한 밧줄로 바뀌어 둘을 잇는다
            self.rope_form += 1 / 22
            yield 0.03
        self.rope_form = 1.0
        yield 1.4
        for _ in range(12):                                 # 빠르게 옅어지며 사라진다
            self.rope_a -= 1 / 12
            yield 0.03
        self.rope_a = 0.0
        g.audio.play("artifact")
        self.fx.flash((255, 255, 255), 0.8, 220)
        self.fx.ring(wh.x, wh.y, 10, 160, 1.0, (255, 255, 255), 3)
        self.fx.ring(d.x, d.y, 10, 120, 1.2, (150, 230, 255), 2)
        self.fx.p.sparks(wh.x, wh.y, (255, 240, 200), 40, 160)
        g.audio.music("ending", 1.0)
        self.orbit = 0.0
        wh.mood, d.mood = "happy", "happy"
        yield 1.4
        self.look(wh, 1.35)
        yield from say("whale", "……들려. 네 목소리가, 정말로 들려.", "happy")
        yield from say("whale", L["whale1"], "sad")
        wh.mood = "happy"
        self.look(d, 1.35)
        yield from say("dolphin", L["dolphin1"], "happy")
        self.look(wh, 1.35)
        yield from say("whale", L["whale2"], "happy")
        self.look(None)
        yield from say("whale", "저기 봐, 해가 지고 있어. 같이 볼래?", "happy")
        self.dlg.hide()
        self.sun_on = True
        wh.move(340, 112, 4)
        d.move(215, 114, 4)
        for i in range(60):
            self.mix = min(1.0, self.mix + 1 / 60)
            yield 0.07
        yield self.wait_move(d, wh)
        self.look(None)
        yield from say("dolphin", "바다가 이렇게 예뻤구나. 혼자일 땐 몰랐어.", "happy")
        yield from say("whale", "나도 그래. 같이 보니까 모든 색이 더 따뜻해 보여.", "happy")
        yield from say("dolphin", L["sun_d"], "happy")
        yield from say("whale", L["sun_w"], "happy")
        self.dlg.hide()
        for i in range(60):
            self.mix = min(2.0, self.mix + 1 / 60)
            self.stars_on = clamp((self.mix - 1.2) / 0.8, 0, 1)
            yield 0.07
        self.sun_on = False
        yield 1.0
        yield from say("dolphin", "와, 별이 정말 많아!", "happy")
        yield from say("whale", L["night_w"], "happy")
        yield from say("dolphin", L["night_d"], "happy")
        self.dlg.hide()
        yield 2.0
        for i in range(40):
            self.black = min(1.0, self.black + 1 / 40)
            yield 0.04
        g.audio.stop_music()
        self.bars_t = 0
        for i in range(30):
            self.credits = min(1.0, self.credits + 1 / 30)
            yield 0.05
        yield 3.0
        for i in range(30):
            self.credits = max(0.0, self.credits - 1 / 30)
            yield 0.05
        yield 1.6
        self.err_x = -20.0       # 검은 화면 위로 지나가는 오류 물체 ???
        g.audio.play("error", 0.5)
        for i in range(110):
            self.err_x += 4.6
            if i % 25 == 0:
                g.audio.play("glitch", 0.3)
            yield 0.033
        self.err_x = None
        yield 1.2
        self.finish()


# ------------------------------------------------------------------ 스테이지
SONG_FILE = os.path.join(BASE_DIR, "assets", "music", "trueend.mp3")
LYRICS_FILE = os.path.join(BASE_DIR, "assets", "music", "trueend_lyrics.json")
LYRIC_DROP = 38                       # 노래 중 고래·돌고래를 이만큼 아래로 내리고, 그 위 가운데쯤에 가사를 놓는다
SONG_LEN = 102.66                     # 제공된 노래의 전체 길이(초)


def load_lyrics():
    """진엔딩 가사(영어 원문)와 타이밍. 파일에서 그대로 읽는다."""
    try:
        with open(LYRICS_FILE, "r", encoding="utf-8") as fh:
            return json.load(fh)["lines"]
    except (OSError, ValueError, KeyError):
        return []


class TrueEndingScene(EndingScene):
    """동아줄 경로의 끝: 뒤틀린 고래와 마주함 → 빛 → 노을 속을 함께 헤엄침 → 저녁 → 검은 화면 → The End"""

    def __init__(self, g):
        Cutscene.__init__(self, g, "hidden", "s3")           # 뒤틀린 고래 앞의 바다는 5스테이지처럼 붉다
        self.choice = "hope"
        self.bgs = [self.bg, Background(PAL["end"], seed=4), Background(PAL["night"], seed=6)]
        self.mix, self.orbit, self.merge = 0.0, 0.0, 0.0
        self.sun_y, self.sun_on, self.stars_on = 62.0, False, 0.0
        self.black, self.credits, self.err_x, self.tear_emit = 0.0, 0.0, None, 0.0
        self.white, self.light, self.the_end, self.adv_end = 0.0, (W // 2, H // 2), 0.0, 0.0
        self.tmp = pygame.Surface((W, H))
        self.log = []
        self.song_started, self.song_t, self.song_clock = False, 0.0, 0.0
        self.song_over, self.end_ready, self.ready_t = False, False, 0.0
        self.lyrics = load_lyrics()
        self.beats = set()
        self.sel_btn = 0
        self.btns = [pygame.Rect(W // 2 - 128, 200, 120, 24), pygame.Rect(W // 2 + 8, 200, 120, 24)]
        self.epi_t, self.epi_vis, self.epi_sfx = -1.0, 0.0, set()          # 노래가 끝난 뒤의 여운 (깊은 바다의 문어)
        self.deep = Background(PAL["night"], seed=9)
        self.epi_surf = pygame.Surface((W, H))
        self.deep_grad = None
        self.script = Script(self.flow())

    def enter(self):
        self.g.audio.music("s3", 1.0)

    # ---- 노래 / 가사 ---------------------------------------------------------
    def start_song(self):
        g = self.g
        g.audio.stop_music()
        self.bars_t = 0
        self.song_started, self.song_clock = True, 0.0
        g.audio.play_file(SONG_FILE)

    def tick_song(self, dt):
        ft = self.g.audio.file_time()
        if ft is None:                                       # 소리가 꺼져 있어도 같은 길이로 진행한다
            self.song_clock += dt
        else:
            self.song_clock = ft
        self.song_t = self.song_clock
        self.stage_song(self.song_t)
        if self.song_t >= SONG_LEN and not self.song_over:
            self.song_over = True

    def stage_song(self, t):
        """노래의 흐름에 맞춰 배경·카메라·두 주인공의 움직임을 정한다 (t = 노래 위치, 초)."""
        d, wh = self.a["dolphin"], self.a["whale"]
        sm = lambda k: ease_in_out(clamp(k, 0.0, 1.0))
        self.mix = lerp(1.0, 2.0, sm((t - 55.0) / 11.0))                       # 'golden sunlight fades away' 즈음 해가 진다
        self.stars_on = clamp((self.mix - 1.2) / 0.8, 0, 1)
        self.sun_on = self.mix < 1.95
        self.black = clamp((t - 92.0) / 7.5, 0.0, 1.0)                         # 마지막 소절 뒤 검은 화면으로 (The End 는 여운 장면 뒤에)
        wh.mood = d.mood = "happy"
        wh.tw = d.tw = None
        wh.x, wh.y = 332 + 14 * math.sin(t * 0.45), 122 + LYRIC_DROP + 7 * math.sin(t * 0.6 + 1.0)
        gap = lerp(165, 84, sm(t / 12.6))                                     # 앞소절: 서로를 향해 다가온다
        gap = lerp(gap, 98, sm((t - 30.0) / 6.0))
        gap = lerp(gap, 76, sm((t - 45.0) / 5.0))                             # 후렴: 함께 헤엄친다
        gap = lerp(gap, 54, sm((t - 85.0) / 6.0))                             # 마지막 소절: 곁에 나란히
        d.x = wh.x - gap + 20 * math.sin(t * 0.9) * (1.0 - sm((t - 85.0) / 6.0))
        d.y = wh.y + 12 + 12 * math.sin(t * 1.3) * (1.0 - sm((t - 85.0) / 6.0))
        for b in (12.6, 30.5, 45.2, 69.2, 87.2):                             # 소절의 시작마다 돌고래가 뛰어오른다
            k = (t - b) / 1.5
            if 0 <= k <= 1:
                d.y -= 34 * math.sin(math.pi * k)
                if b not in self.beats:
                    self.beats.add(b)
                    self.fx.ring(d.x, d.y, 8, 90, 1.0, (255, 235, 190), 2)
                    self.fx.p.sparks(d.x, d.y, (255, 230, 170), 22, 120)
                    self.fx.flash((255, 235, 190), 0.4, 70)
        self.focus_t = [(d.x + wh.x) / 2, (d.y + wh.y) / 2]
        self.zoom_t = 1.0 + 0.10 * sm((t - 45.0) / 6.0) + 0.14 * sm((t - 84.0) / 8.0)

    def lyric_state(self):
        """지금 보여 줄 가사: (줄 번호, 투명도). 가사가 없으면 None."""
        t = self.song_t - self.g.lyric_offset
        for i, ln in enumerate(self.lyrics):
            if ln["t"] - 0.25 <= t <= ln["end"] + 0.6:
                a = min(clamp((t - (ln["t"] - 0.25)) / 0.4, 0.0, 1.0), clamp((ln["end"] + 0.6 - t) / 0.5, 0.0, 1.0))
                return i, a
        return None

    def draw_lyrics(self, surf):
        """가사는 위쪽(바다 위로 비워 둔 띠)에 굵은 흰 글씨로만 보여 준다."""
        st = self.lyric_state()
        if st is None:
            return
        cur, a = st
        key = "lyric_bold"
        if not hasattr(self, "_bold"):
            self._bold = None
            try:
                if self.g.fonts.path:
                    self._bold = pygame.font.Font(self.g.fonts.path, 13)
                    self._bold.set_bold(True)
            except Exception:
                self._bold = None
            if self._bold is None:
                self._bold = pygame.font.Font(None, 20)
                self._bold.set_bold(True)
        text = self.lyrics[cur]["text"]
        img = self._bold.render(text, True, (255, 255, 255))
        sh = self._bold.render(text, True, (0, 0, 0))
        img.set_alpha(int(255 * a))
        sh.set_alpha(int(150 * a))
        r = img.get_rect(center=(W // 2, 42))
        surf.blit(sh, r.move(1, 1))
        surf.blit(img, r)

    def update(self, dt):
        super().update(dt)
        if self.song_started:
            self.tick_song(dt)
        if self.song_over:
            self.tick_epilogue(dt)
        if self.song_over and self.adv_end >= 0.99:
            self.end_ready = True
        if self.end_ready:
            self.ready_t += dt                               # 연타하던 키로 바로 종료되지 않도록 잠깐 기다린다
        if self.end_ready and not self.done and self.ready_t > 0.8:
            inp = self.g.inp
            if "left" in inp.just or "up" in inp.just:
                self.sel_btn = 0
            if "right" in inp.just or "down" in inp.just:
                self.sel_btn = 1
            if inp.moved:
                for i, r in enumerate(self.btns):
                    if r.collidepoint(inp.mouse):
                        self.sel_btn = i
            if inp.click is not None:
                for i, r in enumerate(self.btns):
                    if r.collidepoint(inp.click):
                        self.sel_btn = i
                        self.choose()
                        return
            elif "confirm" in inp.just:
                self.choose()

    # ---- 노래가 끝난 뒤: 아주 깊은 바다, 끊어진 동아줄 곁의 문어 --------------------------------
    EPI_LINES = ((8.0, 12.6, "그날 이후, 바다에는 두 개의 노래가 흐른다."),
                 (13.2, 17.8, "그리고 아주 깊은 곳에서도, 그 노래는 들려왔다."))
    EPI_OCTO = (18.0, 21.8, "…약속, 지켜 줬구나.")
    EPI_WAVES = (5.0, 6.3, 7.6)
    EPI_THE_END, EPI_ADV_END = 26.0, 28.0

    def tick_epilogue(self, dt):
        if self.epi_t < 0:
            self.epi_t = 0.0
        self.epi_t += dt
        t = self.epi_t
        self.deep.update(dt, 5)
        self.epi_vis = clamp((t - 1.5) / 2.6, 0, 1) * (1 - clamp((t - 23.0) / 2.4, 0, 1))
        for at, name, vol in ((1.8, "bubble", 0.35), (4.6, "whale", 0.45), (7.0, "bubble", 0.3), (18.4, "bubble", 0.3)):
            if t >= at and at not in self.epi_sfx:
                self.epi_sfx.add(at)
                self.g.audio.play(name, vol)
        self.the_end = clamp((t - self.EPI_THE_END) / 1.6, 0.0, 1.0)
        self.adv_end = clamp((t - self.EPI_ADV_END) / 1.4, 0.0, 1.0)

    @staticmethod
    def epi_alpha(t, t0, t1, fade=0.9):
        return min(clamp((t - t0) / fade, 0, 1), clamp((t1 - t) / fade, 0, 1))

    def deep_col(self, y):
        return lerp_col((14, 26, 66), (2, 4, 16), clamp(y / H, 0, 1))

    def draw_deep(self, s):
        """햇빛도 닿지 않는 깊은 바다: 위에서 노래가 물결처럼 내려와 문어에게 닿는다."""
        t = self.epi_t
        if self.deep_grad is None:
            g = pygame.Surface((W, H))
            for y in range(H):
                pygame.draw.line(g, self.deep_col(y), (0, y), (W, y))
            self.deep_grad = g
        s.blit(self.deep_grad, (0, 0))
        for i in range(3):                                   # 아주 희미한 빛줄기
            x = 60 + i * 150 + math.sin(t * 0.3 + i) * 10
            pygame.draw.polygon(s, lerp_col(self.deep_col(60), (60, 80, 140), 0.18),
                                [(x, 0), (x + 22, 0), (x + 70, H), (x + 30, H)])
        rx = W - 90                                           # 줄과 문어는 오른쪽에 두고 가운데는 비워 둔다
        cx = rx - 34
        for t0 in self.EPI_WAVES:                            # 수면 위의 노래가 물결이 되어 내려온다
            k = t - t0
            if 0 < k < 5.0:
                y = 8 + k * 38
                wd = 70 + k * 60
                c = lerp_col(self.deep_col(y), (255, 222, 150), 0.65 * (1 - k / 5.0))
                pygame.draw.ellipse(s, c, (int(cx - wd / 2), int(y - 3 - k), int(wd), int(6 + k * 2)), 1)
        self.deep.draw_front(s)
        for bx, by, ln, ang, bend in self.ROPE_BITS:          # 끊어진 동아줄이 토막 나 바닥에 흩어져 있다
            self.draw_rope_bit(s, rx + bx, FLOOR_Y + by, ln, ang, bend)
        sp = self.spirit_state(t)                            # 문어는 돌고래 대신 떠났다: 바닥엔 끊어진 줄만 남고, 노래가 닿으면 영혼이 빛이 되어 올라간다
        if sp is not None:
            ox, oy, a = sp
            waving = 9.0 <= t <= 15.0
            fr = int(t * 2) % 2
            img = self.spirit_img(3 if waving else 4, fr, a)          # 떠난 문어는 다리 4개가 모두 돌아와 있다
            s.blit(img, img.get_rect(center=(int(ox), int(oy))))
            if waving:                                               # 다리 하나로 아래(돌고래가 있는 쪽)를 향해 손을 흔든다
                ang = 1.15 + 0.45 * math.sin((t - 9.0) * 5.0)
                bx, by = ox - 12, oy + 8
                ex, ey = bx - math.cos(ang) * 20, by - math.sin(ang) * 20
                bg = self.deep_col(oy)
                pygame.draw.line(s, lerp_col(bg, (120, 96, 170), a), (int(bx), int(by)), (int(ex), int(ey)), 7)
                pygame.draw.line(s, lerp_col(bg, (226, 206, 255), a), (int(bx), int(by)), (int(ex), int(ey)), 5)
                pygame.draw.circle(s, lerp_col(bg, (245, 236, 255), a), (int(ex), int(ey)), 3)
            for i in range(5):                                       # 영혼 둘레로 작은 빛가루가 올라간다
                k = (t * 0.5 + i * 0.2) % 1.0
                py = oy + 14 - k * 46
                c = lerp_col(self.deep_col(py), (236, 220, 255), 0.8 * a * (1 - k))
                s.fill(c, (int(ox - 16 + i * 8 + math.sin(t * 2 + i) * 3), int(py), 2, 2))
        if 6.6 <= t <= 9.5:                                  # 노래가 바닥에 닿은 순간, 흩어진 줄 위에 작은 빛 (그 자리에서 영혼이 떠오른다)
            k = (t - 6.6) / 2.9
            c = lerp_col(self.deep_col(FLOOR_Y - 12), (255, 230, 170), 1 - k)
            y = FLOOR_Y - 8 - k * 8
            pygame.draw.circle(s, c, (rx - 30, int(y)), 2)
            s.fill(c, (rx - 34, int(y), 9, 1))
            s.fill(c, (rx - 30, int(y) - 4, 1, 9))

    SPIRIT_IN, SPIRIT_OUT = (6.8, 8.2), (19.8, 22.6)
    ROPE_BITS = ((-158, 14, 30, -0.28, 0.7), (-110, 25, 22, 0.42, -0.6), (-70, 9, 38, -0.10, 1.0),
                 (-18, 21, 18, 0.58, 0.4), (12, 12, 30, -0.32, -0.9), (58, 24, 14, 0.15, 0.3))

    @staticmethod
    def draw_rope_bit(s, x, y, ln, ang, bend):
        """바닥에 놓인 동아줄 한 토막 (꼬인 줄 무늬, 양 끝은 올이 풀려 있다)."""
        n = max(3, int(ln / 3))
        pts = []
        for i in range(n):
            u = i / (n - 1)
            pts.append((x + math.cos(ang) * ln * u, y + math.sin(ang) * ln * u - bend * math.sin(math.pi * u) * 3))
        for px, py in pts:
            s.fill((34, 24, 16), (int(px) - 3, int(py) - 3, 7, 7))
        for i, (px, py) in enumerate(pts):
            s.fill((150, 118, 74) if i % 2 else (104, 78, 48), (int(px) - 2, int(py) - 2, 5, 5))
        for (ex, ey), d in ((pts[0], -1), (pts[-1], 1)):           # 끊어진 끝의 풀린 올
            for k, (dx, dy) in enumerate(((4, -2), (5, 0), (3, 2))):
                c = (176, 140, 90) if k != 1 else (128, 98, 60)
                pygame.draw.line(s, c, (int(ex), int(ey)), (int(ex + d * dx * math.cos(ang) - dy * math.sin(ang) * d),
                                                             int(ey + d * dx * math.sin(ang) + dy)))

    def spirit_state(self, t):
        """문어 영혼의 (x, y, 투명도). 흩어진 동아줄 위에서 나타나 위로 올라가며 사라진다."""
        if not (self.SPIRIT_IN[0] <= t <= self.SPIRIT_OUT[1]):
            return None
        a = min(clamp((t - self.SPIRIT_IN[0]) / (self.SPIRIT_IN[1] - self.SPIRIT_IN[0]), 0, 1),
                clamp((self.SPIRIT_OUT[1] - t) / (self.SPIRIT_OUT[1] - self.SPIRIT_OUT[0]), 0, 1))
        k = ease_in_out(clamp((t - 7.4) / 15.0, 0, 1))
        rx = W - 90
        x = rx - 30 + math.sin(t * 0.9) * 4
        y = lerp(FLOOR_Y - 38, 62, k) + math.sin(t * 1.6) * 3
        return x, y, a * 0.62

    @staticmethod
    def octo_speech_pos(sp, tw):
        """문어 영혼의 말 위치 (가운데 좌표): 글자 오른쪽 끝이 영혼 그림 왼쪽보다 앞에 오게."""
        return max(4 + tw // 2, int(sp[0]) - 34 - tw // 2), int(sp[1]) + 2

    def spirit_img(self, legs, fr, a):
        if not hasattr(self, "_spirit"):
            self._spirit = {}
        q = int(round(clamp(a, 0, 1) * 16))
        key = (legs, fr, q)
        img = self._spirit.get(key)
        if img is None:
            base = self.g.art.octopus_legs[legs][fr].copy()
            base.fill((120, 116, 140), special_flags=pygame.BLEND_RGB_ADD)      # 하얗게 빛나는 영혼의 빛깔
            img = self._spirit[key] = faded(base, q / 16)
        return img

    def draw_fade_text(self, surf, font, text, pos, col, a, bg, shadow=False):
        """검은·어두운 바탕 위의 글자를 set_alpha 없이 서서히 나타나게 한다 (색을 바탕색에서 끌어올림)."""
        if a <= 0.01:
            return
        q = round(a * 16) / 16
        img = self.g.fonts.render(font, text, lerp_col(bg, col, q))
        r = img.get_rect(center=pos)
        if shadow:
            surf.blit(self.g.fonts.render(font, text, lerp_col(bg, (0, 0, 6), q)), r.move(1, 1))
        surf.blit(img, r)

    def draw_epilogue(self, surf):
        t, f = self.epi_t, self.g.fonts
        if self.epi_vis > 0.01:
            self.draw_deep(self.epi_surf)
            self.epi_surf.set_alpha(int(255 * self.epi_vis))      # 알파 채널이 없는 표면이라 어느 환경에서도 같다
            surf.blit(self.epi_surf, (0, 0))
            for t0, t1, text in self.EPI_LINES:
                a = self.epi_alpha(t, t0, t1) * self.epi_vis
                self.draw_fade_text(surf, f.m, text, (W // 2 - 20, 46), (236, 232, 255), a, self.deep_col(46), True)
            t0, t1, text = self.EPI_OCTO
            a = self.epi_alpha(t, t0, t1) * self.epi_vis
            sp = self.spirit_state(t)
            if sp is not None:                              # 글자 길이와 상관없이 영혼 그림 왼쪽에 둔다 (겹치지 않게)
                tw = f.render(f.s, text, (255, 255, 255)).get_width()
                tx, ty = self.octo_speech_pos(sp, tw)
                self.draw_fade_text(surf, f.s, text, (tx, ty), (232, 214, 255), a, self.deep_col(ty), True)

    def choose(self):
        """노래가 모두 끝난 뒤: 게임을 완전히 종료하거나 타이틀로 돌아간다."""
        if self.done:
            return
        self.done = True
        g = self.g
        g.save.data["true_clear"] = True
        g.save.data["progress"] = new_progress()
        g.save.save()
        if self.sel_btn == 0:
            g.running = False
        else:
            g.go(TitleScene(g), 1.0)

    def say(self, who, text, emo="normal"):
        self.log.append(text)
        yield from super().say(who, text, emo)

    def finish(self):
        """ESC: 노래가 끝나기 전에는 건너뛸 수 없다."""
        if self.done or not self.end_ready or self.ready_t <= 0.8:
            return
        self.sel_btn = 1
        self.choose()

    def swim_leg(self, wp, secs, mix0, mix1, black0, black1):
        wh, d = self.a["whale"], self.a["dolphin"]
        wh.move(wp[0], wp[1], secs)
        d.move(wp[0] - 100, wp[1] + 12, secs * 0.95)
        n = max(1, int(secs / 0.05))
        for i in range(n):
            k = (i + 1) / n
            self.mix = lerp(mix0, mix1, k)
            self.stars_on = clamp((self.mix - 1.2) / 0.8, 0, 1)
            self.black = lerp(black0, black1, k)
            yield 0.05

    def flow(self):
        say, g = self.say, self.g
        self.bars_t = 14
        d = self.a["dolphin"] = Actor("dolphin", -40, 148, 1.0, "sad")
        tw = self.a["twisted"] = Actor("twisted", 344, 128, 1.25)    # 화면 오른쪽 끝에서 잘리지 않는 자리
        d.move(120, 146, 2.8)
        yield 1.2
        self.look(tw, 1.25)
        yield from say("whale", "저리 가… 괴물 같은 모습을 보여 주고 싶지 않아", "sad")
        yield from say("whale", "누구도 해치고 싶지 않아…", "sad")
        self.two_shot(d, tw, 1.3)                           # 돌고래가 말할 때도 고래가 잘리지 않게 둘을 함께 잡는다
        d.mood = "happy"
        yield from say("dolphin", "너는 누구보다 아름다워", "happy")
        yield from say("dolphin", "친구와 약속했어. 네 곁에 있겠다고.", "happy")
        yield from say("dolphin", "나는 너를 믿어. 난 너의 노래가 듣고 싶어", "happy")
        self.dlg.hide()
        self.look(None)
        d.move(300, 134, 3.6)                               # 고래에게 다가간다
        yield self.wait_move(d)
        self.light = (d.x, d.y)
        g.audio.play("light", 1.0)                          # 만나는 순간 화면 전체가 서서히 하얗게 물든다
        g.audio.fade_music(2.4)
        for i in range(60):
            self.white = ease_in_out((i + 1) / 60)
            yield 0.04
        g.audio.stop_music()
        self.bars_t, self.mix, self.sun_on, self.sun_y = 0, 0.0, False, 62.0
        del self.a["twisted"]
        wh = self.a["whale"] = Actor("whale", 330, 124, 1.0, "happy")
        d.x, d.y, d.mood = 215.0, 128.0, "happy"
        d.tw = None
        yield 1.0
        for i in range(110):                                # 빛이 걷히면서 붉은 바다가 노을빛 바다로 돌아온다
            k = (i + 1) / 110
            self.white = 1.0 - ease_in_out(min(1.0, k / 0.55))
            self.mix = ease_in_out(k)
            self.sun_on = self.mix > 0.55
            yield 0.04
        self.white = 0.0
        yield 0.8
        self.look(wh, 1.3)
        yield from say("whale", "오랜만이네… 나… 어때?", "surprise")
        self.two_shot(d, wh, 1.3)
        yield from say("dolphin", "응. 처음 만났을 때 그대로야.", "happy")
        self.look(wh, 1.3)
        wh.mood = "sad"
        yield from say("whale", "아무도 내 노래를 듣지 못했어. 그래서 늘 혼자 불렀어.", "sad")
        self.two_shot(d, wh, 1.3)
        yield from say("dolphin", "이제는 내가 들을게. 들려줘, 너의 노래.", "happy")
        self.look(wh, 1.3)
        wh.mood = "happy"
        yield from say("whale", "…응. 이번에는 혼자가 아니니까.", "happy")
        self.dlg.hide()
        self.look(None)
        ty = 122 + LYRIC_DROP + 7 * math.sin(1.0)            # 노래가 시작될 자리로 천천히 (가사 자리를 비워 둔다)
        wh.move(332, ty, 2.6)
        d.move(332 - 165, ty + 12, 2.6)
        yield 0.8
        g.audio.play("whale", 0.8)                          # 고래가 숨을 고르고 첫 소리를 낸다
        self.fx.ring(wh.x + 40, wh.y, 10, 120, 1.6, (255, 235, 190), 2)
        yield self.wait_move(wh, d)
        yield 0.6
        self.start_song()                                   # 제공된 노래를 그대로, 처음부터 끝까지 재생
        yield lambda: self.song_over                        # 노래(와 가사)가 끝나기 전에는 장면이 끝나지 않는다
        yield lambda: self.end_ready                        # The End / 모험 종료 뒤에 종료 버튼이 나타난다

    def draw(self, surf):
        super().draw(surf)
        if self.white > 0.01:                               # 화면 전체가 고르게 하얘진다 (원으로 퍼지지 않는다)
            if self.white > 0.995:
                surf.fill((255, 255, 255))
            else:
                ov = pygame.Surface((W, H))
                ov.fill((255, 255, 255))
                ov.set_alpha(int(255 * self.white))     # 알파 채널 없는 표면이라 어느 환경에서도 같다
                surf.blit(ov, (0, 0))
        if self.song_started:
            self.draw_lyrics(surf)
        if self.song_over:
            self.draw_epilogue(surf)
        f = self.g.fonts
        self.draw_fade_text(surf, f.title, "The End", (W // 2, H // 2 - 18), (255, 255, 255), self.the_end, (0, 0, 0))
        self.draw_fade_text(surf, f.l, "모험 종료", (W // 2, H // 2 + 40), (255, 255, 255), self.adv_end, (0, 0, 0))
        if self.end_ready and not self.done:
            f = self.g.fonts
            for i, (r, label) in enumerate(zip(self.btns, ("게임 종료", "타이틀로"))):
                on = i == self.sel_btn
                box = pygame.Surface(r.size, pygame.SRCALPHA)
                box.fill((255, 255, 255, 70 if on else 22))
                surf.blit(box, r.topleft)
                pygame.draw.rect(surf, (255, 255, 255) if on else (150, 160, 185), r, 1)
                f.text(surf, f.m, label, r.center, (255, 255, 255) if on else (170, 180, 205), "center", shadow=None)


class HiddenWhale:
    """히든 엔딩의 뒤틀린 고래"""

    def __init__(self, art, player):
        self.art, self.player = art, player
        self.p = 0.0
        self.x, self.y, self.scale = W + 110.0, 118.0, 0.55
        self.t = 0.0
        self.slow = False
        self.slow_t = 1.0
        self.jit = 0.0
        self.jit_t = 2.0
        self.jit_v = (0, 0)
        self.frame = 0
        self.done = False

    def update(self, dt):
        self.t += dt
        self.slow_t -= dt
        if self.slow_t <= 0:
            self.slow = not self.slow if random.random() < 0.7 else self.slow
            self.slow_t = random.uniform(0.6, 1.6)
        self.p = min(1.0, self.p + dt / 17 * (0.25 if self.slow else 1.0))
        self.jit_t -= dt
        if self.jit_t <= 0:
            self.jit, self.jit_t = 0.12, random.uniform(1.0, 2.4)
            self.jit_v = (random.randint(-70, 70), random.randint(-40, 40))
        self.jit = max(0.0, self.jit - dt)
        self.scale = 1.35                                           # 크기는 그대로, 왼쪽으로 헤엄쳐 온다
        half = self.art.whale_hidden[0].get_width() * self.scale / 2
        self.x = lerp(W + half + 10, self.player.x + 14 + half, ease_in_out(self.p))
        self.y = lerp(118, self.player.y, self.p)
        if int(self.t * 9) != self.frame:
            self.frame = int(self.t * 9)
        if self.p >= 1.0:
            self.done = True

    def draw(self, surf):
        img = self.art.whale_hidden_r[self.frame % 6]
        sz = (int(img.get_width() * self.scale), int(img.get_height() * self.scale))
        img = pygame.transform.scale(img, sz)
        ox, oy = self.jit_v if self.jit > 0 else (0, 0)
        r = img.get_rect(center=(int(self.x + ox), int(self.y + oy)))
        surf.blit(img, r)
        if self.p > 0.9:                                           # 다가온 고래의 붉은 눈이 어둠 속에서 번뜩인다
            ex, ey = r.x + int(img.get_width() * 0.23), r.y + int(img.get_height() * 0.43)
            if int(self.t * 12) % 3 != 0:
                pygame.draw.rect(surf, (120, 0, 16), (ex - 4, ey - 3, 9, 6))
                pygame.draw.rect(surf, (255, 30, 50), (ex - 3, ey - 2, 7, 4))
                pygame.draw.rect(surf, (255, 210, 210), (ex - 1, ey - 1, 2, 1))


class RunState:
    def __init__(self):
        self.stage, self.artifacts, self.score, self.has_error = 1, [], 0, False
        self.tentacle = False
        self.rope = False                              # 동아줄 경로 (히든 엔딩 뒤 모든 아티팩트를 버린 뒤의 여행)
        self.rope_choices, self.ally, self.s5_deaths = [], False, 0
        self.ally_legs = 4                             # 문어 동료의 남은 다리 4개 (작살을 막을 때마다 1개씩 줄어든다)
        self.hearts = 3
        self.upgrades, self.shields, self.overflow, self.final = [0] * 5, 0, False, None

    def to_progress(self):
        return {"stage": self.stage, "artifacts": list(self.artifacts), "score": self.score, "has_error": self.has_error,
                "tentacle": self.tentacle,
                "hearts": self.hearts, "upgrades": list(self.upgrades), "shields": self.shields, "overflow": self.overflow,
                "rope_choices": list(self.rope_choices), "ally": self.ally, "s5_deaths": self.s5_deaths, "ally_legs": self.ally_legs}

    @classmethod
    def from_progress(cls, pg):
        r = cls()
        r.stage, r.artifacts, r.score, r.has_error = pg["stage"], list(pg["artifacts"]), pg["score"], pg["has_error"]
        r.tentacle = pg.get("tentacle", False)
        r.rope_choices, r.ally, r.s5_deaths = list(pg.get("rope_choices", [])), pg.get("ally", False), pg.get("s5_deaths", 0)
        r.ally_legs = min(4, pg.get("ally_legs", 4))
        r.hearts, r.upgrades, r.shields, r.overflow = pg["hearts"], list(pg["upgrades"]), pg["shields"], pg["overflow"]
        return r



DOOM_RANGE = (26.0, 38.0)   # 동아줄 경로 5스테이지: 이 시간(초) 사이에 한 번도 안 죽었으면 보이지 않게 위기 모드가 시작된다 (매번 다름)

GLITCH_CHARS = "#@%?*&/\\~=+"


def corrupt(text, t, seed=0, ratio=0.3):
    """글자 일부를 기호로 바꿔 깨진 문구를 만든다 (0.14초마다 모양이 바뀜)."""
    rng = random.Random(int(t * 7) * 131 + seed)
    text = tr(text)
    return "".join(rng.choice(GLITCH_CHARS) if (ch != " " and rng.random() < ratio) else ch for ch in text)


class UpgradeScene(MenuScene):
    """스테이지 클리어 후: 이번 스테이지에서 모은 진주 점수로 아티팩트의 능력을 고른다."""

    def __init__(self, g, stage, pts, intro=False):
        super().__init__(g)
        self.big_icon = pygame.transform.scale(g.art.dolphin_icon, (g.art.dolphin_icon.get_width() * 3, g.art.dolphin_icon.get_height() * 3)) if intro else None
        self.intro = intro                               # 첫 플레이 1스테이지: 왼쪽 아래에 작은 돌고래가 혼잣말을 한다
        self.stage, self.pts, self.idx = stage, pts, stage - 1
        self.up = UPGRADES[self.idx]
        self.bg = Background(PAL[stage], seed=stage * 5)
        self.afford = [pts >= c for c in PEARL_GOALS]
        self.items = [("%d단계" % (i + 1), (lambda i=i: self.pick(i + 1))) for i in range(3)]
        self.items.append(("선택하지 않고 넘어가기", lambda: self.pick(0)))
        best = [i for i, a in enumerate(self.afford) if a]
        self.sel = best[-1] if best else 3               # 살 수 있는 가장 높은 단계에 커서를 둔다
        self.done = False
        # 일반 엔딩을 본 뒤의 2번째 판(???가 나오는 판): 능력 선택이 전부 깨져 있다
        self.broken = bool(g.save.data.get("normal_clear")) and not g.save.data.get("rope_route") and not g.run.rope
        self.fb = 0.0
        if self.broken:
            self.sel = 3

    def activate(self):
        if self.broken and self.sel < 3:                # 깨진 항목은 글리치만 난다
            self.fb = 0.45
            self.g.audio.play("glitch", 0.6)
            return
        if self.sel < 3 and not self.afford[self.sel]:
            self.g.audio.play("warn", 0.5)              # 진주가 모자라서 고를 수 없다
            return
        super().activate()

    def pick(self, tier):
        if self.done:
            return
        self.done = True
        g, run = self.g, self.g.run
        if tier:
            run.upgrades[self.idx] = tier
            if self.idx == 1:
                run.shields = min(MAX_SHIELD, run.shields + SHIELD_GAIN[tier])
                if tier == 3:
                    run.overflow = True
        nxt = self.stage + 1
        run.stage = nxt
        g.save.data["progress"] = run.to_progress()
        g.save.data["high_score"] = max(g.save.data["high_score"], run.score)
        g.save.save()
        g.go(StageScene(g, nxt), 0.5)

    def update(self, dt):
        super().update(dt)
        self.bg.update(dt, 12)
        self.fb = max(0.0, self.fb - dt)
        if self.t >= 0.6:                                # 넘어가기 키를 연타해도 바로 선택되지 않게
            self.update_menu(dt)

    def draw_broken(self, surf):
        f, art, t = self.g.fonts, self.g.art, self.t
        self.bg.draw_back(surf)
        self.bg.draw_front(surf)
        ov = pygame.Surface((W, H))
        ov.set_alpha(150)
        surf.blit(ov, (0, 0))
        panel(surf, pygame.Rect(24, 8, W - 48, H - 16), 232, (200, 60, 90))
        cfg = STAGES[self.stage]
        f.text(surf, f.l, corrupt("아티팩트의 힘", t, 1, 0.5), (W // 2 + random.randint(-2, 2), 14), (255, 255, 255), "midtop")
        surf.blit(art.artifact[(self.idx, True)], (42 + random.choice((0, 0, 2, -2)), 38))
        f.text(surf, f.m, corrupt("%s %s · %s" % (cfg["hz"], cfg["art"], self.up["name"]), t, 2, 0.4), (68, 36), (255, 120, 140))
        f.text(surf, f.s, corrupt(self.up["desc"], t, 3, 0.35), (68, 54), (200, 215, 240))
        pc = PEARLS[self.stage]["core"]
        f.text(surf, f.m, corrupt("이번 스테이지에서 모은 진주", t, 4, 0.3), (42, 76), (235, 240, 255))
        f.text(surf, f.m, corrupt("%d / %d" % (self.pts, PEARL_TOTAL), t, 5, 0.45), (W - 42, 76), pc, "topright")
        bx, bw = 42, W - 84
        pygame.draw.rect(surf, (10, 20, 50), (bx - 1, 95, bw + 2, 10))
        surf.fill((200, 60, 90), (bx, 96, int(bw * random.uniform(0.2, 1.0)), 8))
        self.rects = []
        for i in range(4):
            r = pygame.Rect(40, 126 + i * 29, W - 80, 25)
            self.rects.append(r)
            sel = i == self.sel
            if sel:
                pygame.draw.rect(surf, (90, 30, 60), r)
                pygame.draw.rect(surf, (255, 90, 120), r, 1)
            label = corrupt("%d단계  %s" % (i + 1, self.up["tiers"][i]), t, 10 + i, 0.22) if i < 3 else "선택하지 않고 넘어가기"
            TitleScene.draw_shattered_label(self, surf, label, (r.centerx, r.centery), i, sel)
        f.text(surf, f.s, corrupt("↑/↓ 선택 · Enter/클릭 확정 · 능력은 이번 한 번만 고를 수 있어요", t, 7, 0.25), (W // 2, H - 22), (150, 170, 200), "midtop")
        for _ in range(4 if self.fb <= 0 else 9):        # 화면이 찢어진다
            y, h = random.randint(0, H - 12), random.randint(3, 10)
            sl = surf.subsurface(pygame.Rect(0, y, W, h)).copy()
            surf.blit(sl, (random.randint(-12, 12), y))
        if random.random() < 0.3:
            surf.fill((255, 40, 80), (0, random.randint(0, H), W, 1))

    def draw(self, surf):
        if self.broken:
            self.draw_broken(surf)
            return
        f, art = self.g.fonts, self.g.art
        self.bg.draw_back(surf)
        self.bg.draw_front(surf)
        ov = pygame.Surface((W, H))
        ov.set_alpha(120)
        surf.blit(ov, (0, 0))
        panel(surf, pygame.Rect(24, 8, W - 48, H - 16), 232)
        f.text(surf, f.l, "아티팩트의 힘", (W // 2, 14), (255, 255, 255), "midtop")
        cfg = STAGES[self.stage]
        surf.blit(art.artifact[(self.idx, True)], (42, 38))
        f.text(surf, f.m, "%s %s · %s" % (cfg["hz"], cfg["art"], self.up["name"]), (68, 36), ACCENT)
        f.text(surf, f.s, self.up["desc"], (68, 54), (200, 215, 240))
        pc = PEARLS[self.stage]["core"]
        f.text(surf, f.m, "이번 스테이지에서 모은 진주", (42, 76), (235, 240, 255))
        f.text(surf, f.m, "%d / %d" % (self.pts, PEARL_TOTAL), (W - 42, 76), pc, "topright")
        bx, bw = 42, W - 84
        pygame.draw.rect(surf, (10, 20, 50), (bx - 1, 95, bw + 2, 10))
        surf.fill(pc, (bx, 96, int(bw * min(1.0, self.pts / PEARL_TOTAL)), 8))
        for goal in PEARL_GOALS:
            tx = bx + int(bw * goal / PEARL_TOTAL) - (1 if goal == PEARL_TOTAL else 0)
            surf.fill((255, 255, 255) if self.pts >= goal else (110, 150, 200), (tx, 93, 1, 14))
            f.text(surf, f.s, str(goal), (tx, 108), (255, 255, 255) if self.pts >= goal else (140, 160, 195), "midtop")
        self.rects = []
        for i in range(4):
            r = pygame.Rect(40, 126 + i * 29, W - 80, 25)
            self.rects.append(r)
            sel = i == self.sel
            if sel:
                pygame.draw.rect(surf, (40, 84, 160), r)
                pygame.draw.rect(surf, (170, 220, 255), r, 1)
            if i < 3:
                ok = self.afford[i]
                col = (255, 255, 255) if ok else (120, 130, 155)
                f.text(surf, f.m, "%d단계  %s" % (i + 1, self.up["tiers"][i]), (r.x + 10, r.y + 5), col)
                f.text(surf, f.m, str(PEARL_GOALS[i]) if ok else "진주 부족", (r.right - 10, r.y + 5), pc if ok else (200, 90, 90), "topright")
            else:
                f.text(surf, f.m, "선택하지 않고 넘어가기", (r.centerx, r.y + 5), (255, 255, 255) if sel else (170, 185, 210), "midtop")
        if self.intro:
            f.text(surf, f.s, "↑/↓ 선택 · Enter/클릭 확정 · 능력은 이번 한 번만 고를 수 있어요", (W - 30, H - 22), (150, 170, 200), "topright")
            self.draw_intro_bubble(surf)
        else:
            f.text(surf, f.s, "↑/↓ 선택 · Enter/클릭 확정 · 능력은 이번 한 번만 고를 수 있어요", (W // 2, H - 22), (150, 170, 200), "midtop")

    def draw_intro_bubble(self, surf):
        """왼쪽 아래의 작은 돌고래와 말풍선."""
        f, art, t = self.g.fonts, self.g.art, self.t
        if t < 1.0 or 3.4 <= t < 4.2:                  # 말풍선은 텀을 두고 하나씩 나온다
            text = None
        else:
            text = "앗 이게 뭐지?" if t < 3.4 else "뭔가 좋아보이는데?"
        icon = self.big_icon
        iy = H - 4 - icon.get_height() + int(math.sin(t * 4) * 2)
        surf.blit(icon, (6, iy))
        if text is None:
            return
        img = f.render(f.s, text, (30, 40, 70))
        r = pygame.Rect(0, 0, img.get_width() + 12, img.get_height() + 8)
        r.bottomleft = (6 + icon.get_width() + 8, iy + 14)
        pygame.draw.rect(surf, (240, 248, 255), r, 0, 4)
        pygame.draw.rect(surf, (120, 175, 235), r, 1, 4)
        pygame.draw.polygon(surf, (240, 248, 255), [(r.x + 1, r.bottom - 6), (r.x - 6, r.bottom - 1), (r.x + 1, r.bottom - 1)])
        surf.blit(img, (r.x + 6, r.y + 4))


class FinalChoiceScene(MenuScene):
    """5스테이지 클리어 후: 포인트 없이 마음을 고른다. 선택에 따라 엔딩 대사가 달라진다."""

    def __init__(self, g):
        super().__init__(g)
        self.keys = list(FINAL_CHOICES)
        self.bg = Background(PAL[5], seed=51)
        self.items = [(FINAL_CHOICES[k]["name"], (lambda k=k: self.pick(k))) for k in self.keys]
        self.done = False

    def pick(self, key):
        if self.done:
            return
        self.done = True
        self.g.run.final = key
        self.g.go(EndingScene(self.g, key), 0.8)

    def update(self, dt):
        super().update(dt)
        self.bg.update(dt, 12)
        if self.t >= 0.6:
            self.update_menu(dt)

    def draw(self, surf):
        f = self.g.fonts
        self.bg.draw_back(surf)
        self.bg.draw_front(surf)
        ov = pygame.Surface((W, H))
        ov.set_alpha(110)
        surf.blit(ov, (0, 0))
        panel(surf, pygame.Rect(40, 14, W - 80, H - 28), 232)
        f.text(surf, f.l, "52Hz 고래의 눈물", (W // 2, 22), (255, 255, 255), "midtop")
        f.text(surf, f.m, "고래에게 전하고 싶은 마음을 고르세요", (W // 2, 46), ACCENT, "midtop")
        f.text(surf, f.s, "포인트는 쓰지 않아요 · 이 선택에 따라 엔딩 대사가 달라져요", (W // 2, 66), (200, 215, 240), "midtop")
        self.rects = []
        for i, k in enumerate(self.keys):
            ch = FINAL_CHOICES[k]
            r = pygame.Rect(62, 96 + i * 48, W - 124, 42)
            self.rects.append(r)
            sel = i == self.sel
            if sel:
                pygame.draw.rect(surf, (40, 84, 160), r)
                pygame.draw.rect(surf, ch["col"], r, 1)
            pygame.draw.circle(surf, ch["col"], (r.x + 18, r.centery), 7)
            pygame.draw.circle(surf, (255, 255, 255), (r.x + 16, r.centery - 2), 2)
            f.text(surf, f.l, ch["name"], (r.x + 36, r.y + 4), ch["col"] if sel else (200, 210, 230))
            f.text(surf, f.s, ch["desc"], (r.x + 36, r.y + 25), (230, 238, 255) if sel else (150, 165, 195))
        f.text(surf, f.s, "↑/↓ 선택 · Enter/클릭 확정", (W // 2, H - 30), (150, 170, 200), "midtop")



class RopeChoiceScene(MenuScene):
    """동아줄 경로: 1~3스테이지를 클리어할 때마다 끊어진 동아줄의 끝에서 마음 하나를 붙잡는다."""

    def __init__(self, g, stage):
        super().__init__(g)
        self.stage = stage
        self.bg = Background(PAL[stage], seed=stage * 7)
        self.keys = list(FINAL_CHOICES)
        self.items = [(FINAL_CHOICES[k]["name"], (lambda k=k: self.pick(k))) for k in self.keys]
        self.done = False

    def pick(self, key):
        if self.done:
            return
        self.done = True
        g, run = self.g, self.g.run
        run.rope_choices.append(key)
        if self.stage < 3:
            run.stage = self.stage + 1
            g.save.data["progress"] = run.to_progress()
            g.save.save()
            g.go(StageScene(g, run.stage), 0.5)
        elif run.rope_choices == ROPE_ORDER:             # 용기 → 희망 → 극복: 문어가 동료가 된다
            run.ally, run.stage = True, 4
            g.save.data["progress"] = run.to_progress()
            g.save.save()
            g.go(StageScene(g, 4), 0.8)
        else:                                            # 순서가 맞지 않으면 무언가를 잊고 온 것이다
            g.go(ForgotScene(g), 1.0)

    def update(self, dt):
        super().update(dt)
        self.bg.update(dt, 12)
        if self.t >= 0.6:
            self.update_menu(dt)

    def draw(self, surf):
        f, art = self.g.fonts, self.g.art
        self.bg.draw_back(surf)
        self.bg.draw_front(surf)
        ov = pygame.Surface((W, H))
        ov.set_alpha(130)
        surf.blit(ov, (0, 0))
        panel(surf, pygame.Rect(40, 12, W - 80, H - 24), 232, (190, 160, 100))
        rope = pygame.transform.scale(art.rope[True], (36, 36))
        surf.blit(rope, rope.get_rect(center=(W // 2, 38 + int(math.sin(self.t * 2) * 2))))
        f.text(surf, f.l, "동아줄  %d / 3" % self.stage, (W // 2, 60), (255, 255, 255), "midtop")
        f.text(surf, f.m, "끊어진 동아줄의 끝에서, 마음 하나를 붙잡으세요", (W // 2, 84), (230, 205, 150), "midtop")
        self.rects = []
        for i, k in enumerate(self.keys):
            ch = FINAL_CHOICES[k]
            r = pygame.Rect(66, 108 + i * 40, W - 132, 36)
            self.rects.append(r)
            sel = i == self.sel
            if sel:
                pygame.draw.rect(surf, (60, 70, 120), r)
                pygame.draw.rect(surf, ch["col"], r, 1)
            pygame.draw.circle(surf, ch["col"], (r.x + 18, r.centery), 7)
            f.text(surf, f.xl, ch["name"], (r.x + 40, r.y + 1), ch["col"] if sel else mul_col(ch["col"], 0.7))
            f.text(surf, f.s, ch["desc"], (r.x + 110, r.y + 12), (230, 238, 255) if sel else (150, 165, 195))
        if self.g.run.rope_choices:
            names = " → ".join(FINAL_CHOICES[c]["name"] for c in self.g.run.rope_choices)
            f.text(surf, f.s, tr("붙잡은 마음: %s") % names, (W // 2, H - 44), (200, 210, 235), "midtop")
        f.text(surf, f.s, "↑/↓ 선택 · Enter/클릭 확정", (W // 2, H - 28), (150, 170, 200), "midtop")


class ForgotScene(Scene):
    """마음의 순서가 맞지 않았을 때: 검은 화면 → 다시 1스테이지로"""

    def __init__(self, g):
        super().__init__(g)
        self.done = False
        self.log = ["뭔가… 뭔가 잊어버리고 온 것 같아"]

    def enter(self):
        self.g.audio.stop_music()

    def update(self, dt):
        super().update(dt)
        if self.t > 5.4 and not self.done:
            self.done = True
            g = self.g
            g.run = RunState()
            g.run.rope = True
            g.save.data["progress"] = new_progress()
            g.save.save()
            g.go(StageScene(g, 1), 0.8)

    def draw(self, surf):
        surf.fill((0, 0, 0))
        f = self.g.fonts
        a = clamp(min((self.t - 0.8) / 1.6, (5.2 - self.t) / 0.8), 0, 1)
        if a > 0:
            img = f.render(f.l, self.log[0], (255, 255, 255)).copy()
            img.set_alpha(int(255 * a))
            surf.blit(img, img.get_rect(center=(W // 2, H // 2)))


class AfterHiddenScene(Scene):
    """히든 엔딩 뒤: 검은 화면에서 일자로 나열된 아티팩트 5개가 위아래로 꿀틀거리며 묻는다 (대화창 없음).
    마지막에 '모든 아티팩트 버리기'를 누르면 동아줄 경로가 열린다."""
    T_Q1, T_Q2, T_Q3, T_BTN = 1.5, 5.0, 8.5, 12.0

    def __init__(self, g):
        super().__init__(g)
        self.icons = [pygame.transform.scale(g.art.artifact[(i, True)], (36, 36)) for i in range(5)]
        self.btn = pygame.Rect(W // 2 - 95, 216, 190, 26)
        self.state, self.ts = "ask", 0.0
        self.log = []
        self.done = False

    def enter(self):
        self.g.audio.stop_music()

    def note(self, text):
        if text not in self.log:
            self.log.append(text)

    def discard(self):
        self.state, self.ts = "discard", 0.0
        self.g.audio.play("dash", 0.7)

    def finish(self):
        if self.done:
            return
        self.done = True
        g = self.g
        g.save.data["rope_route"] = True
        g.save.data["progress"] = new_progress()
        g.save.save()
        g.run = RunState()
        g.start_run(new=True, ask=False)          # 타이틀로 돌아가지 않고 바로 3회차 시작

    def update(self, dt):
        super().update(dt)
        self.ts += dt
        inp = self.g.inp
        if self.state == "ask":
            for tt, txt in ((self.T_Q1, "당신은 이 여행을 잘 즐겼나요?"), (self.T_Q2, "다시 시작한다면 어떻게 하시겠습니까?"),
                            (self.T_Q3, "용기, 희망, 극복 — 이 모든 걸 다시 해 보겠습니까?")):
                if self.ts >= tt:
                    self.note(txt)
            if self.ts >= self.T_BTN:
                self.note("모든 아티팩트 버리기")
                if ("confirm" in inp.just) or (inp.click is not None and self.btn.collidepoint(inp.click)):
                    self.discard()
        else:
            if self.ts >= 2.4:
                self.note("당신의 선택을 지지하겠습니다.")
            if self.ts >= 5.2:
                self.note("멀리서 지켜볼게요.")
            if self.ts >= 10.0:
                self.finish()

    def draw(self, surf):
        surf.fill((0, 0, 0))
        f, ts, ask = self.g.fonts, self.ts, self.state == "ask"
        cx, cy = W // 2, 52
        if ask:
            spread, a = 1.0, 255
        else:
            k = ts / 2.2
            spread, a = 1 + 5 * k * k, int(255 * clamp(1 - k, 0, 1))
        if a > 0:
            for i, img in enumerate(self.icons):          # 일자로 나열된 아티팩트 5개가 위아래로 꿀틀거린다
                wob = math.sin(self.t * 3.2 + i * 0.95) * 7 + math.sin(self.t * 1.7 + i * 1.9) * 2
                im = img if a >= 250 else faded(img, a / 255)
                surf.blit(im, im.get_rect(center=(int(cx + (i - 2) * 40 * spread), int(cy + wob))))

        def alpha(tt):
            return clamp((ts - tt) / 1.2, 0, 1) if ask else clamp(1 - ts / 1.2, 0, 1)

        def put(text, y, font, col, a_):
            if a_ > 0.01:
                img = f.render(font, text, col).copy()
                img.set_alpha(int(255 * a_))
                surf.blit(img, img.get_rect(center=(W // 2, y)))
        white = (255, 255, 255)
        put("당신은 이 여행을 잘 즐겼나요?", 98, f.m, white, alpha(self.T_Q1))
        put("다시 시작한다면 어떻게 하시겠습니까?", 120, f.m, white, alpha(self.T_Q2))
        a3 = alpha(self.T_Q3)
        if a3 > 0.01:                                   # 용기, 희망, 극복 — 강조
            words = [("용기", FINAL_CHOICES["courage"]["col"]), (", ", white), ("희망", FINAL_CHOICES["hope"]["col"]),
                     (", ", white), ("극복", FINAL_CHOICES["overcome"]["col"])]
            total = sum(f.size(f.xl, w)[0] for w, _ in words)
            x = W // 2 - total // 2
            for w, col in words:
                img = f.render(f.xl, w, col).copy()
                img.set_alpha(int(255 * a3))
                surf.blit(img, (x, 134))
                x += img.get_width()
            put("이 모든 걸 다시 해 보겠습니까?", 188, f.m, white, a3)
        if ask and ts >= self.T_BTN:
            ba = clamp((ts - self.T_BTN) / 0.8, 0, 1)
            hover = self.btn.collidepoint(self.g.inp.mouse)
            box = pygame.Surface(self.btn.size, pygame.SRCALPHA)
            box.fill((255, 255, 255, int((60 if hover else 20) * ba)))
            surf.blit(box, self.btn.topleft)
            pygame.draw.rect(surf, mul_col(white, ba), self.btn, 1)
            put("모든 아티팩트 버리기", self.btn.centery, f.m, white, ba)
        if not ask:
            out = clamp((10.0 - ts) / 1.6, 0, 1)
            put("당신의 선택을 지지하겠습니다.", 128, f.l, white, clamp((ts - 2.4) / 1.2, 0, 1) * out)
            put("멀리서 지켜볼게요.", 158, f.l, white, clamp((ts - 5.2) / 1.2, 0, 1) * out)


# ------------------------------------------------------------------ 장애물 패턴 (무작위가 아니라 '배치된 구간')
def _other(lane):
    return LANE_LOW if lane == LANE_MID else LANE_MID


def _pearls(at, lane, n=4, step=0.12):
    return [(at + i * step, "pearl", {"y": lane}) for i in range(n)]


def _arc(at, n=7, step=0.12, apex=84):
    out = []
    for i in range(n):
        k = (i - (n - 1) / 2) / ((n - 1) / 2)
        out.append((at + (i - (n - 1) / 2) * step, "pearl", {"y": LANE_MID - (LANE_MID - apex) * (1 - k * k)}))
    return out


def error_pearl_slot(schedule, target_time):
    """???를 스테이지 3의 진주 줄 사이, 수영으로 닿기 쉬운 높이에 배치한다."""
    pearls = sorted((event for event in schedule if event[1] == "pearl"), key=lambda event: event[0])
    pairs = []
    for a, b in zip(pearls, pearls[1:]):
        gap = b[0] - a[0]
        when = (a[0] + b[0]) / 2
        y = (a[2]["y"] + b[2]["y"]) / 2
        if (0.08 <= gap <= 0.4 and abs(a[2]["y"] - b[2]["y"]) <= 28
                and 12 <= when <= 30 and LANE_MID - 15 <= y <= LANE_LOW + 15):
            pairs.append((abs(when - target_time), when, y))
    if pairs:
        _, when, y = min(pairs, key=lambda pair: pair[0])
        return when, y
    nearby = [event for event in pearls if 12 <= event[0] <= 30]
    if nearby:
        event = min(nearby, key=lambda pearl: abs(pearl[0] - target_time))
        return event[0], clamp(event[2]["y"], LANE_MID, LANE_LOW)
    return target_time, LANE_MID


def pat_zigzag():
    lane, ev = random.choice((LANE_MID, LANE_LOW)), []
    for i in range(4):
        ev.append((i * 1.0, "harpoon", {"lane": lane}))
        ev += _pearls(i * 1.0 - 0.1, _other(lane), 3)
        lane = _other(lane)
    return ev


def pat_tornado_arcs():
    return [(0.0, "tornado", {}), (2.0, "tornado", {})] + _arc(0.0) + _arc(2.0)


def pat_jelly_wave():
    return [(0.0, "jelly", {"y": 150}), (0.9, "jelly", {"y": 195}), (1.8, "jelly", {"y": 150}), (2.7, "jelly", {"y": 190})] + _pearls(0.4, LANE_MID, 3) + _pearls(2.3, LANE_LOW, 3)


def pat_mine_alley():
    # 기뢰(철구)가 지나갈 때는 아래로 내려가 진주를 먹고, 지나간 뒤에는 다시 올라와 진주를 먹는다
    ev = []
    for i in range(3):
        at = i * 1.4
        ev.append((at, "mine", {}))
        ev += _pearls(at - 0.18, LANE_LOW, 4, 0.12)          # 기뢰 아래를 지나가며
        if i < 2:
            ev += _pearls(at + 0.58, LANE_MID, 3, 0.1)       # 지나간 뒤 중간 레인에서
    return ev


def pat_greedy_low():
    # 아래 레인에 진주가 가득! 하지만 끝에는 성게가 기다린다
    return _pearls(-0.9, LANE_LOW, 8, 0.12) + [(0.5, "urchin", {})] + _pearls(0.4, LANE_MID, 4)


def pat_net_dance():
    return [(0.0, "net", {}), (0.95, "urchin", {}), (1.9, "net", {}), (2.85, "anchor", {})] + _pearls(-0.1, LANE_LOW, 3) + _pearls(0.85, LANE_MID, 3) + _pearls(1.8, LANE_LOW, 3)


def pat_gull_greedy():
    # 높이 뜬 진주 곡선을 먹으러 점프 → 착지해서 물속 진주를 먹는 동안 갈매기가 머리 위로 지나감 → 다시 점프
    return (_arc(0.0, 7, 0.12, 78) + _pearls(0.85, LANE_MID, 3, 0.1) + [(1.0, "gull", {})]
            + _arc(2.1, 7, 0.12, 78))


def pat_sandwich():
    # 중간엔 전기뱀장어, 아래엔 작살 → 점프로 빠져나가야 한다
    return [(1.0, "eel", {"band": "mid"}), (1.05, "harpoon", {"lane": LANE_LOW})] + _arc(1.0, 5, 0.1, 86)


def pat_barrel_alley():
    return [(0.0, "barrel", {"lane": LANE_MID}), (1.0, "barrel", {"lane": LANE_LOW}), (2.0, "barrel", {"lane": LANE_MID})] + _pearls(0.6, LANE_LOW, 3) + _pearls(1.6, LANE_MID, 3)


def pat_puffer_pair():
    # 복어가 지나가는 동안 안전한 아래 레인에서 진주를 먹고,
    # 두 번째 복어 뒤에는 중간 레인 진주를 먹도록 동선을 나눈다.
    return ([(0.0, "puffer", {"lane": LANE_MID}), (0.8, "puffer", {"lane": LANE_LOW})]
            + _pearls(-0.3, LANE_LOW, 4, 0.12)
            + _pearls(1.1, LANE_MID, 4, 0.12))


def pat_anchor_net():
    return [(0.0, "anchor", {}), (0.95, "net", {}), (1.9, "anchor", {}), (2.85, "net", {})] + _pearls(0.9, LANE_LOW, 3) + _pearls(1.8, LANE_MID, 3)


def pat_shark_rush():
    a = random.choice((LANE_MID, LANE_LOW))
    return [(0.0, "shark", {"lane": a}), (1.5, "shark", {"lane": _other(a)})] + _pearls(0.2, _other(a), 4) + _pearls(1.7, a, 4)


def pat_mixed():
    a = random.choice((LANE_MID, LANE_LOW))
    return [(0.0, "harpoon", {"lane": a}), (0.9, "tornado", {}), (2.0, "harpoon", {"lane": _other(a)}), (2.9, "jelly", {}), (3.8, "mine", {})] + _arc(0.9) + _pearls(3.6, LANE_LOW, 4, 0.12)


PATTERNS = {
    "zigzag": (1, pat_zigzag), "tornado_arcs": (1, pat_tornado_arcs), "jelly_wave": (1, pat_jelly_wave),
    "mine_alley": (1, pat_mine_alley), "greedy_low": (2, pat_greedy_low), "net_dance": (2, pat_net_dance),
    "gull_greedy": (2, pat_gull_greedy), "sandwich": (3, pat_sandwich), "barrel_alley": (3, pat_barrel_alley),
    "puffer_pair": (3, pat_puffer_pair), "anchor_net": (3, pat_anchor_net), "mixed": (3, pat_mixed),
    "shark_rush": (4, pat_shark_rush),
}


class CrabProp:
    """1회차 1스테이지: 아티팩트 밑에 숨어 있던, 한쪽 눈이 잘린 상처투성이 꽃게."""
    alive = True

    def __init__(self, x, feet):
        self.x, self.feet, self.rise, self.t = float(x), float(feet), 0.0, 0.0
        self.talking, self.carried = False, False

    def update(self, dt, sc):
        self.t += dt

    SAND = ((232, 218, 164), (222, 205, 150), (240, 226, 176))

    def draw(self, surf, art):
        img = art.crab[1 if self.talking and int(self.t * 8) % 2 else 0]
        w, h = img.get_size()
        if self.carried:
            surf.blit(img, (int(self.x - w / 2), int(self.feet - h)))
            return
        clip = surf.get_clip()
        surf.set_clip(pygame.Rect(0, 0, W, int(self.feet) - 3))          # 발은 모래에 반쯤 묻혀 있다
        surf.blit(img, (int(self.x - w / 2), int(self.feet - h * self.rise) + 3))
        surf.set_clip(clip)
        if self.rise > 0.2:                                               # 앞쪽 모래 가장자리와 해초
            rnd = random.Random(3)
            x0 = int(self.x - w / 2) - 2
            for i in range(w + 4):
                dy = rnd.choice((0, 0, 1, 2))
                surf.fill(self.SAND[rnd.randint(0, 2)], (x0 + i, int(self.feet) - 3 + dy, 1, 4 - dy))
            for gx, gh in ((x0 + 2, 11), (x0 + w - 4, 9), (x0 + w // 2 + 3, 6)):
                for k in range(gh):
                    sway = int(math.sin(self.t * 2.2 + gx * 0.4 + k * 0.35) * (k / gh) * 2.5)
                    surf.fill((28, 112, 84) if k % 3 else (46, 140, 98), (gx + sway, int(self.feet) - 2 - k, 2, 1))


class SharkProp:
    """꽃게를 낚아채며 지나가는 상어 (흙먼지를 일으킨다)."""
    alive = True

    def __init__(self, x, y, crab, item):
        self.x, self.y, self.crab, self.item = float(x), float(y), crab, item
        self.hit = False

    def update(self, dt, sc):
        w = sc.world
        self.x -= 1050 * dt
        for _ in range(14):                                              # 지나간 자리에 흙먼지가 휘날린다
            c = random.choice(((196, 170, 120), (150, 128, 92), (222, 200, 150)))
            w.fx.p.add(self.x + random.uniform(10, 70), self.y + random.uniform(6, 24), random.uniform(80, 340), random.uniform(-190, -30),
                       random.uniform(0.6, 1.1), c, random.choice((3, 4, 5)), "sq", 150, 1.2)
        cr = self.crab
        if not cr.carried and self.x <= cr.x + 40:
            cr.carried = True
            sc.g.audio.play("hit", 0.8)
        if cr.carried:
            cr.x, cr.feet = self.x - 36, self.y + 4
        if not self.hit and self.x <= self.item.x + 12:                  # 상어가 지나가는 충격으로 아티팩트가 돌고래에게 날아간다
            self.hit = True
            self.item.mode, self.item.t = "home", 3.0
            w.fx.flash((255, 255, 255), 0.18, 140)
            w.fx.shake(7, 0.5)
            sc.g.audio.play("explosion", 0.5)
        if self.x < -110:
            self.alive = cr.alive = False

    def draw(self, surf, art):
        surf.blit(art.shark, (int(self.x) - 42, int(self.y) - 20))


class BombProp:
    """2회차 3스테이지: 문어의 등 뒤에서 날아오는 크라켄의 화약통."""
    alive = True

    def __init__(self, x, y, tx, secs):
        self.x, self.y, self.tx = float(x), float(y), float(tx)
        self.vx = (x - tx) / secs
        self.t, self.hit = 0.0, False

    def update(self, dt, sc):
        self.t += dt
        self.x -= self.vx * dt
        sc.fx.p.add(self.x + 8, self.y - 7, 40, random.uniform(-12, -4), 0.35, random.choice(((255, 220, 120), (255, 150, 60))), 1, "sq")
        if self.x <= self.tx and not self.hit:
            self.hit, self.alive = True, False

    def draw(self, surf, art):
        red = (self.x - self.tx) < 70 and int(self.t * 14) % 2 == 0           # 닿기 직전 빨갛게 점멸
        surf.blit(art.barrel[1 if red else 0], (int(self.x) - 13, int(self.y) - 15))


class ChunkProp:
    """폭발로 흩어진 문어 조각(다리·눈·살점). 본체 문어와 같은 보라색 픽셀 도트, 붉은 표현 없이."""
    alive = True
    PURPLE, DARK, LIGHT = (170, 90, 190), (50, 20, 70), (230, 160, 230)
    _cache = {}

    def __init__(self, kind, x, y, vx, vy, vrot, rot=0.0, drag=1.1, sink=14.0, pass_mode=False, img=None):
        self.kind, self.x, self.y, self.vx, self.vy = kind, float(x), float(y), vx, vy
        self.vrot, self.rot, self.drag, self.sink, self.pass_mode = vrot, rot, drag, sink, pass_mode
        self.t = 0.0
        self.floating, self.phase = False, random.uniform(0, math.tau)
        self.img = img if img is not None else self.sprite(kind)

    @staticmethod
    def octo_parts(art):
        """본체 문어 도트에서 그대로 오려 낸 다리 4개와 눈 2개."""
        if getattr(art, "_octo_parts", None):
            return art._octo_parts
        src = art.octopus_big[0]
        D, L = ChunkProp.DARK, ChunkProp.LIGHT
        legs = []
        for x0, x1 in ((6, 15), (20, 27), (27, 35), (41, 49)):
            leg = src.subsurface(pygame.Rect(x0, 26, x1 - x0, 22)).copy()
            for x in range(leg.get_width()):                      # 잘린 단면은 밝은 보라색
                if leg.get_at((x, 0))[3] > 0:
                    leg.set_at((x, 0), L)
            legs.append(artmod.outline(leg, D))
        eyes = [artmod.outline(src.subsurface(pygame.Rect(x0, 14, 9, 8)).copy(), D) for x0 in (15, 30)]
        art._octo_parts = {"legs": legs, "eyes": eyes}
        return art._octo_parts

    @classmethod
    def sprite(cls, kind):
        key = kind if isinstance(kind, str) else tuple(kind)
        if key in cls._cache:
            return cls._cache[key]
        P, D, L = cls.PURPLE, cls.DARK, cls.LIGHT
        if kind == "leg":                                     # 본체 다리와 같은 굵기(8px)·길이
            s = artmod.S(10, 24)
            s.fill(P, (1, 0, 8, 22))
            s.fill(P, (0, 19, 10, 4))                         # 끝이 살짝 넓어지는 발
            s.fill(D, (4, 6, 2, 10))                          # 다리 중앙의 어두운 줄
            s.fill(L, (1, 0, 8, 2))                           # 잘린 단면 (밝은 분홍보라)
            s.fill(L, (2, 3, 2, 1)); s.fill(L, (6, 2, 2, 1))
            img = artmod.outline(s, D)
        elif kind == "eye":
            s = artmod.S(13, 11)
            pygame.draw.ellipse(s, (255, 255, 255), (1, 1, 11, 9))
            s.fill((20, 10, 40), (6, 3, 4, 5))
            s.fill((255, 255, 255), (6, 3, 1, 1))
            s.fill(P, (1, 7, 11, 3))                           # 아래쪽에 남은 보라색 살점
            s.fill(L, (3, 7, 3, 1))
            img = artmod.outline(s, D)
        else:                                                  # ("chunk", w, h): 보라색 살점 덩어리
            w, h = kind[1], kind[2]
            s = artmod.S(w, h)
            s.fill(P, (0, 0, w, h))
            s.fill(L, (1, 1, max(1, w // 2), 1))
            s.fill((120, 60, 140), (0, h - 2, w, 2))
            s.set_at((0, 0), (0, 0, 0, 0)); s.set_at((w - 1, h - 1), (0, 0, 0, 0))
            img = artmod.outline(s, D)
        cls._cache[key] = img
        return img

    def update(self, dt, sc):
        self.t += dt
        if self.pass_mode:                                    # 돌고래 옆을 지나가는 다리: 일정하게 떠내려간다
            self.x += self.vx * dt
            self.y += self.vy * dt
        elif self.floating:                                   # 수면에 닿으면 공중에 뜨지 않고 둥둥 떠 있는다
            self.vx *= math.exp(-2.5 * dt)
            self.vrot *= math.exp(-3.0 * dt)
            self.x += self.vx * dt
            self.y = SURF_Y + 3 + math.sin(self.t * 2.4 + self.phase) * 1.6
        else:
            k = math.exp(-self.drag * dt)
            self.vx *= k
            self.vy = self.vy * k + self.sink * dt
            self.x += self.vx * dt
            self.y += self.vy * dt
            if self.y < SURF_Y + 3:
                self.floating, self.vy = True, 0.0
        self.rot += self.vrot * dt + (math.sin(self.t * 2.4 + self.phase) * 0.25 if self.floating else 0.0)
        if self.x < -60 or self.x > W + 60 or self.y > H + 40 or self.y < -60:
            self.alive = False

    def draw(self, surf, art):
        img = pygame.transform.rotate(self.img, self.rot)
        surf.blit(img, img.get_rect(center=(int(self.x), int(self.y))))


class StageScene(Scene, DialogueMixin):
    def __init__(self, g, stage):
        super().__init__(g)
        self.stage = stage
        self.cfg = dict(STAGES[stage])
        run = g.run
        self.rope = bool(run.rope)
        if self.rope and stage == 5:             # 동아줄 경로의 5스테이지: 어떤 스테이지보다 길고 어렵다
            self.cfg["dur"] = 100
            self.cfg["speed"] = int(self.cfg["speed"] * 1.12)
            self.cfg["gap"] = (self.cfg["gap"][0] * 0.72, self.cfg["gap"][1] * 0.72)
        elif self.rope and stage == 4 and run.ally:
            self.cfg["dur"] = 40                 # 보스가 없는 대신 조금 더 길다
        self.hidden = stage == 5 and run.has_error
        self.fast_scare = False                   # 개발자 옵션: 점프스케어로 바로 이동
        self.skip_to_end = False                  # 개발자 옵션: 스테이지 끝(보스)으로 바로 이동
        pal = "hidden" if (self.hidden or (self.rope and stage == 5)) else stage     # 3회차 5스테이지도 2회차 5스테이지와 같은 배경
        self.bg = Background(PAL[pal], seed=stage * 11)
        self.fx = FX(g)
        self.diff = DIFFS[g.save.settings["difficulty"]]
        self.world = World(g, self.bg, self.cfg["speed"] * self.diff["speed"], self.fx)
        pl = self.world.player
        pl.reset(run.hearts)                          # 체력은 다음 스테이지로 이어진다
        up = run.upgrades                             # 아티팩트 능력 적용
        pl.drain = self.diff["drain"] * BREATH_MULT[up[3]]
        pl.lane_cd_max = LANE_CD * CD_MULT[up[0]]
        pl.dash_cd_max = DASH_CD * CD_MULT[up[2]]
        pl.shield, pl.overflow = run.shields, run.overflow
        if run.ally and stage in (4, 5):
            self.world.ally = Companion(g.art, pl)         # 문어 동료가 옆에서 같이 헤엄친다
            if stage == 4:                                 # 문어의 다리 방패: 4스테이지에서만 (5스테이지에서는 작동하지 않는다)
                self.world.ally_shield = True
        self.snap = (run.has_error, list(run.artifacts), run.score, run.hearts, run.shields, run.tentacle)
        self.camp_lane, self.camp_t, self.camp_cd = LANE_MID, 0.0, 2.0
        self.base_speed = self.world.speed
        self.patterns_on, self.queue, self.clk = True, [], 0.0
        self.pearl = PEARLS["despair"] if (stage == 5 and run.has_error) else PEARLS[stage]
        if (run.has_error and stage >= 3) or (self.rope and stage == 5):
            self.world.night = self.world.night_target = 1.0
        self.queue = [] if self.hidden else self.build_schedule()      # 스테이지 전체 배치를 미리 만든다
        self.dlg = DialogueBox(g)
        self.canvas = pygame.Surface((W, H))
        self.elapsed = 0.0
        self.spawning = False
        self.spawn_t = 1.6
        self.card_t = 0.0
        self.show_card = False
        self.boss_ui = 0.0
        self.control = True
        self.clear_t = 0.0
        self.dying = 0.0
        self.hidden_whale = None
        self.scare_t = -1.0
        self.black = 0.0
        self.heal_times = sorted(random.uniform(0.15, 0.85) * self.cfg["dur"] for _ in range(random.randint(*self.diff["heal"])))
        self.err_at = random.uniform(12, 30)
        self.err_y = LANE_MID
        if self.stage == 3 and g.save.data["error_unlocked"] and not run.has_error and not run.rope:
            self.err_at, self.err_y = error_pearl_slot(self.queue, self.err_at)
        self.error_spawned = False
        self.glitch_t = random.uniform(3, 6)
        self.tear_t = 0.0
        self.ui_shake = 0.0
        self.fish_back = 0.0
        self.finished = False
        self.inter, self.iv, self.iv_t = None, {}, 0.0        # 5스테이지 사망 연출
        self.doom, self.doom_q, self.doom_next, self.doom_i = False, [], 0.0, 0     # 한 번도 안 죽었을 때의 '위기 모드'
        self.doom_at = random.uniform(*DOOM_RANGE)
        self.after_t, self.thoughts, self.thought, self.ghost_t = None, [], None, None     # 문어와 헤어진 뒤의 여운
        self.red_q, self.red_t, self.red_hold = [], -1.0, 2.0        # 2·3회차: 바다가 잠깐 붉게 물드는 공포 연출
        if glitch_on(g.save.data) and stage <= 4 and not self.hidden:
            self.world.bg_alt = Background(PAL["hidden"], seed=stage * 11)
            n = 1 if self.cfg["dur"] < 35 else 2
            self.red_q = sorted(random.uniform(0.18, 0.85) * self.cfg["dur"] for _ in range(n))
            if n == 2 and self.red_q[1] - self.red_q[0] < 10:
                self.red_q[1] = min(self.cfg["dur"] * 0.92, self.red_q[0] + 10)
        self._fade_surf = None
        self.fade_a, self.fade_goal, self.fade_dur = 0.0, 0.0, 0.5       # 검정 화면 덮개 (1회차 1스테이지 연출용)
        self.props = []                                                # 꽃게·상어 같은 연출용 소품
        self.frozen, self.zoom_c = -1.0, (W // 2, H // 2)             # 1회차 1스테이지: 시간이 멈추고 확대되는 연출
        self.rewind_t = -1.0                                           # 2회차 3스테이지: ??? 를 놓치면 처음으로 되감긴다
        self._fade_cache = {}
        self.script = Script(self.flow())

    # ----------------------------------------------------------- 흐름
    def enter(self):
        pass

    def progress(self):
        return clamp(self.elapsed / self.cfg["dur"], 0, 1)

    def flow(self):
        g, w, cfg, run = self.g, self.world, self.cfg, self.g.run
        g.audio.music("hidden" if self.hidden else cfg["music"], 0.8)
        self.show_card = True
        self.card_t = 0.0
        yield 2.4
        self.show_card = False
        if self.stage == 1:
            w.say("물속에서는 숨이 줄어들어요! 가끔 점프로 수면 위에서 숨을 쉬세요.", 5.0)
        if self.hidden:
            yield from self.hidden_flow()
            return
        if self.rope and run.ally and self.stage == 4:
            yield from self.ally_intro()
        self.spawning = True
        if self.skip_to_end:
            self.elapsed, self.queue = cfg["dur"], []
        yield lambda: self.elapsed >= cfg["dur"] and not self.queue
        self.spawning = False
        t0 = self.t
        yield lambda: w.hazards_clear() or self.t - t0 > 4
        t0 = self.t          # 남은 진주를 다 지나칠 때까지 기다린 뒤 아티팩트가 나온다
        yield lambda: not any(isinstance(i, Pearl) and i.alive and i.x > w.player.cx - 50 for i in w.items) or self.t - t0 > 6
        if self.rope and self.stage == 5:
            yield from self.true_end_flow()
            return
        if self.kraken_here():
            yield from self.boss_flow()                  # 동료가 된 문어가 있으면 크라켄은 나오지 않는다
        elif self.rope and run.ally and self.stage == 4:
            pass                                         # 3회차 4스테이지: 아티팩트는 나오지 않는다
        else:
            if self.must_rewind():
                yield from self.rewind_flow()            # ??? 를 놓쳤다: 아티팩트 바로 앞에서 3스테이지 처음으로 되감긴다
                return
            if self.crab_intro_on():
                yield from self.crab_intro_flow()        # 첫 플레이 1스테이지: 아티팩트 앞에서 꽃게를 만난다
                return
            yield from self.artifact_flow(self.stage - 1)
        yield from self.clear_flow()

    def stage_name(self):
        """2회차(??? 를 주운 뒤)의 4스테이지는 '크라켄의 둥지'가 아니라 '누군가의 둥지'."""
        run = self.g.run
        if self.stage == 4 and run.has_error and not self.rope:
            return "누군가의 둥지"
        return self.cfg["name"]

    def kraken_here(self):
        """크라켄이 나오는 스테이지: 보통은 4스테이지, 2회차(??? 를 주운 뒤)에는 3스테이지."""
        run = self.g.run
        if self.rope and run.ally:
            return False
        if run.has_error and not self.rope:
            return self.stage == 3
        return self.stage == 4

    # ----------------------------------------------------------- 2회차 3스테이지: 되감기
    def must_rewind(self):
        run, sv = self.g.run, self.g.save.data
        return (self.stage == 3 and sv.get("error_unlocked") and not sv.get("true_clear") and not run.has_error
                and not self.rope and not self.world.error_taken)

    REWIND_DUR = 2.6

    def rewind_flow(self):
        g, w = self.g, self.world
        item = ArtifactItem(W + 20, LANE_Y, self.stage - 1, "incoming")
        w.items.append(item)
        yield lambda: item.x - w.player.cx < 132           # 집어 들기 바로 앞
        self.control = False
        w.player.control = False
        w.player.invuln = 0.0                                # 멈춘 화면에서 돌고래가 깜빡이다 사라지지 않게
        self.rewind_t = 0.0                                  # 이 순간부터 세계가 멈추고 거꾸로 감긴다
        self.rw_elapsed = self.elapsed
        g.audio.cut(0.5)
        g.audio.play("glitch", 0.9)
        g.audio.play("error", 0.5)
        self.fx.flash((255, 0, 40), 0.15, 210)
        self.fx.shake(6, 0.4)
        self.tear_t = 0.5
        yield lambda: self.rewind_t >= self.REWIND_DUR
        run = g.run                                          # 스테이지를 시작하던 순간으로 모두 되돌린다
        run.has_error, run.artifacts, run.score = self.snap[0], list(self.snap[1]), self.snap[2]
        run.hearts, run.shields, run.tentacle = self.snap[3], self.snap[4], self.snap[5]
        self.finished = True
        g.go(StageScene(g, self.stage), 0.0)

    def tick_rewind(self, dt):
        """되감기: 모든 것이 거꾸로 흘러가고, 진행도도 처음으로 돌아간다."""
        w = self.world
        self.rewind_t += dt
        k = clamp((self.rewind_t - 0.45) / (self.REWIND_DUR - 0.6), 0, 1)
        if self.rewind_t >= 0.45:                           # 잠깐 멈춘 뒤 거꾸로 감기 시작
            sp = -260 - 900 * min(1.0, (self.rewind_t - 0.45) * 1.5)
            w.bg.update(dt, sp)
            for obj in list(w.hazards) + list(w.items):
                if hasattr(obj, "x"):
                    obj.x -= sp * dt * 1.2
            self.elapsed = self.rw_elapsed * (1 - ease_in_out(k))
            if random.random() < dt * 4:
                self.g.audio.play("glitch", 0.35)
            self.tear_t = max(self.tear_t, 0.12)
        self.fx.update(dt)

    def draw_rewind(self, surf):
        """비디오테이프 되감기 화면: 줄무늬 잡음과 ◀◀ 표시."""
        if self.rewind_t < 0:
            return
        t, f = self.rewind_t, self.g.fonts
        if t >= 0.45:
            for _ in range(7):                               # 가로 잡음 줄
                y = random.randint(0, H - 3)
                c = random.choice(((235, 235, 235), (150, 150, 160), (40, 40, 48)))
                surf.fill(c, (random.randint(-80, 40), y, random.randint(120, 420), random.choice((1, 1, 2))))
            band = int((t * 140) % (H + 40)) - 20             # 위로 흘러가는 굵은 잡음 띠
            for y in range(band, band + 10, 2):
                if 0 <= y < H:
                    surf.fill((210, 210, 220), (random.randint(-30, 0), y, W + 30, 1))

    # ----------------------------------------------------------- 첫 플레이 1스테이지: 꽃게
    def crab_intro_on(self):
        return self.stage == 1 and not self.g.save.data.get("normal_clear") and not self.rope

    def crab_intro_flow(self):
        g, w, run = self.g, self.world, self.g.run
        p = w.player
        item = ArtifactItem(W + 20, LANE_Y, 0, "sit")
        item.stop_x = p.cx + 135
        w.items.append(item)
        w.artifact_taken = None
        self.dlg.top = True                                               # 대사창이 바닥의 꽃게를 가리지 않게 위쪽에 띄운다
        yield lambda: item.x <= item.stop_x + 0.5                         # 아티팩트 앞에서 멈춘다
        self.control = False
        p.control = False
        sp0 = w.speed
        self.fade_goal, self.fade_dur = 1.0, 0.6                          # 화면이 까맣게 어두워지는 동안 속도가 줄어든다
        for i in range(14):
            w.speed = lerp(sp0, 0, ease_out((i + 1) / 14))
            yield 0.05
        w.speed = 0
        yield lambda: self.fade_a >= 1.0
        yield 0.5                                                         # 잠깐 검정 화면
        self.fade_goal, self.fade_dur = 0.0, 1.0                          # 그라데이션으로 (약간 빠르게) 밝아진다
        yield 0.45
        yield from self.say("dolphin", "어? 신기한 돌이다", "surprise")
        self.dlg.hide()
        item.mode = "creep"                                               # 천천히 다가간다
        yield lambda: item.x - p.cx < 84
        item.mode = "hold"
        crab = CrabProp(item.x + 8, 252)
        self.props.append(crab)
        g.audio.play("warn", 0.5)
        self.fx.shake(3, 0.3)
        for _ in range(18):
            w.fx.p.add(crab.x + random.uniform(-14, 14), crab.feet - 2, random.uniform(-90, 90), random.uniform(-120, -30), 0.6,
                       random.choice(((196, 170, 120), (150, 128, 92))), 2, "sq", 160, 1.5)
        for i in range(10):
            crab.rise = ease_out((i + 1) / 10)
            yield 0.03
        yield 0.3
        yield from self.say("crab", "건들지 마!! 그건 무서운 물건이야", "surprise")
        yield from self.say("dolphin", "무 무슨 물건인데?", "surprise")
        yield from self.say("crab", "그 물건은 서로를 이어준다는 전설이 있지만 아주 무서운 저주가 있다는 전설이 있어", "sad")
        yield from self.say("crab", "그 전설은…", "sad")
        self.dlg.hide()
        shark = SharkProp(W + 90, 238, crab, item)                       # 상어가 꽃게를 낚아채 간다
        self.props.append(shark)
        g.audio.play("boss", 0.8)
        yield lambda: item.mode == "home" or not shark.alive
        item.mode = "home"
        yield lambda: w.artifact_taken == 0                               # 날아온 아티팩트를 우연히 먹는다
        if 0 not in run.artifacts:
            run.artifacts.append(0)
        self.fx.flash_t = 0.0
        self.zoom_c = (p.cx, p.y)
        self.frozen = 0.0                                                  # 시간이 멈춘다
        g.audio.cut(0.4)
        yield 0.4
        g.audio.play("dash", 0.7)
        yield lambda: self.frozen >= 1.5
        w.add_score(100 * p.hearts, False)
        run.score += w.score
        w.score = 0
        run.hearts, run.shields = max(1, p.hearts), p.shield
        g.save.data["high_score"] = max(g.save.data["high_score"], run.score)
        self.finished = True
        g.go(UpgradeScene(g, 1, w.pearl_pts, intro=True), 0.0)            # 바로 능력 선택 화면으로

    def bury_crab(self, item):
        """꽃게 잔해를 바닥 그림(모래)에 그려 넣는다. 모래와 같은 속도로 흘러와 아티팩트 바로 아래를 지나간다."""
        w, p = self.world, self.world.player
        img = self.g.art.crab_dead
        t = max(0.0, (item.x - (p.cx + 120)) / 90.0)                      # 아티팩트가 돌고래 앞 120px에 올 때까지
        for bg in (w.bg, w.bg_alt):
            if bg is not None:
                wx = bg.offs[5] + p.cx + 120 + w.speed * t - img.get_width() // 2
                bg.decals.append((img, wx, FLOOR_Y + 8))

    def apply_zoom(self, surf):
        """돌고래와 아티팩트 사이로 빠르게 확대한다."""
        k = clamp((self.frozen - 0.4) / 1.0, 0, 1)
        if k <= 0:
            return
        s = 1 + 11 * k ** 3
        cw, ch = W / s, H / s
        cx, cy = self.zoom_c
        r = pygame.Rect(int(clamp(cx - cw / 2, 0, W - cw)), int(clamp(cy - ch / 2, 0, H - ch)), max(2, int(cw)), max(2, int(ch)))
        surf.blit(pygame.transform.scale(surf.subsurface(r).copy(), (W, H)), (0, 0))
        if k > 0.7:
            ov = pygame.Surface((W, H))
            ov.fill((255, 255, 255))
            ov.set_alpha(int(255 * clamp((k - 0.7) / 0.3, 0, 1)))
            surf.blit(ov, (0, 0))

    def artifact_flow(self, idx, item=None):
        w = self.world
        w.artifact_taken = None
        if item is None:
            item = ArtifactItem(W + 20, LANE_Y, idx, "incoming", variant="rope" if (self.rope and self.stage <= 3) else None)
            w.items.append(item)
            if idx == 0 and self.stage == 1 and self.g.save.data.get("normal_clear") and not self.rope:
                self.bury_crab(item)                              # 2회차: 아티팩트 밑 바닥(모래)에 으스러진 꽃게가 묻혀 있다
        yield lambda: w.artifact_taken == idx
        if idx not in self.g.run.artifacts:
            self.g.run.artifacts.append(idx)
        if w.tentacle_taken:
            self.g.run.tentacle = True
        w.add_score(200, False)

    def clear_flow(self):
        g, run, w = self.g, self.g.run, self.world
        quiet = self.rope and run.ally and self.stage == 4          # 3회차 4스테이지: 클리어 표시 없이 그냥 넘어간다
        if not quiet:
            self.clear_t = 0.01
        w.add_score(100 * w.player.hearts, False)
        run.score += w.score
        w.score = 0
        run.hearts = max(1, w.player.hearts)
        run.shields = w.player.shield
        pts = w.pearl_pts                      # 이번 스테이지에서 모은 진주 점수 (최대 5200)
        g.save.data["high_score"] = max(g.save.data["high_score"], run.score)
        yield 0.4 if quiet else 2.6
        self.finished = True
        if self.stage < 5:
            if self.rope and self.stage <= 3:
                g.go(RopeChoiceScene(g, self.stage), 0.5)          # 능력 대신 희망 / 용기 / 극복
            elif self.rope:
                run.stage = 5
                g.save.data["progress"] = run.to_progress()
                g.save.data["high_score"] = max(g.save.data["high_score"], run.score)
                g.save.save()
                g.go(StageScene(g, 5), 0.5)
            elif self.stage == 4 and run.has_error:
                run.stage = 5
                g.save.data["progress"] = run.to_progress()
                g.save.data["high_score"] = max(g.save.data["high_score"], run.score)
                g.save.save()
                g.go(StageScene(g, 5), 0.5)
            else:
                g.go(UpgradeScene(g, self.stage, pts), 0.5)   # 진주 점수로 아티팩트 능력 선택
        else:
            g.go(FinalChoiceScene(g), 0.8)                    # 5스테이지: 희망 / 용기 / 극복

    def boss_flow(self):
        g, w = self.g, self.world
        b = w.boss = Kraken(g.art, self.fx, self.diff["boss"], self.diff["aggr"])
        b.state = "intro"
        self.fx.shake(6, 2.4)
        g.audio.play("boss")
        yield lambda: b.appear >= 1
        self.boss_ui = 0.01
        g.audio.play("boss")
        yield 1.4
        b.state = "fight"
        self.spawn_float = 2.0
        yield lambda: b.state == "defeated"
        if self.stage == 3:
            yield from self.octo_boom_flow(b)            # 2회차: 작아진 문어가 폭탄에 맞아 산산이 부서진다
            return
        tentacle = self.g.run.has_error
        reward = ArtifactItem(b.x, b.y - 60, 3, "fall", variant="rope" if self.rope else None, with_tentacle=tentacle)
        w.items.append(reward)
        w.hazards = [h for h in w.hazards if isinstance(h, ArtifactItem)]
        w.add_score(500)
        if tentacle:
            b.no_small = True
            yield lambda: b.state == "gone"
            self.dlg.hide()
        else:
            yield lambda: b.state == "small"
            self.control = False
            for who, txt, emo in (("octopus", "으으……. 나, 어떻게 된 거지? 몸이 왜 이렇게 작아졌지…?", "sad"),
                                  ("octopus", "그 반짝이는 조각을 줍고부터 몸이 자꾸만 커졌어. 그러다가 정신을 잃어버렸나 봐…….", "sad"),
                                  ("dolphin", "아티팩트 때문에 커졌던 거구나! 그 조각, 나한테 꼭 필요해. 가져가도 될까?", "happy"),
                                  ("octopus", "응, 가져가. 대신 그 조각으로 꼭 누군가의 목소리를 이어 줘.", "happy")):
                yield from self.say(who, txt, emo)
        self.dlg.hide()
        self.control = True
        reward.mode = "home"
        yield from self.artifact_flow(3, reward)

    def octo_boom_flow(self, b):
        g, w, run = self.g, self.world, self.g.run
        p = w.player
        w.hazards = [h for h in w.hazards if isinstance(h, ArtifactItem)]
        w.add_score(500)
        yield lambda: b.state == "small"
        self.control = False
        reward = ArtifactItem(b.x - 110, b.y - 70, 2, "fall")
        w.items.append(reward)
        ox, oy = b.x - 60, 150
        yield 0.7
        self.dlg.top = True                                               # 아래쪽 돌고래를 가리지 않게
        yield from self.say("octopus", "앗 내가 또 누군가를 해쳤어?", "sad")
        yield from self.say("octopus", "흠......", "normal")
        yield from self.say("octopus", "그런데", "normal")
        self.dlg.show("octopus", "우리 어디서 본 적 있ㅈ....", "normal")
        bomb = BombProp(W + 24, oy, ox + 10, 0.9)
        self.props.append(bomb)
        g.audio.play("warn", 0.5)
        yield lambda: bomb.hit
        self.dlg.hide()
        self.dlg.top = False
        self.boom_octo(ox, oy, reward)
        b.state = "gone"
        p.mood = "shock"
        parts = ChunkProp.octo_parts(g.art)
        legs = list(parts["legs"])
        random.shuffle(legs)
        leg = ChunkProp("leg", ox - 10, oy - 10, -150.0, 0.0, 70.0, rot=20.0, pass_mode=True, img=legs[0])
        leg.vy = (p.y - 22 - leg.y) / max(0.3, (leg.x - p.cx) / 150.0)    # 돌고래 바로 옆을 스쳐 지나간다
        self.props.append(leg)
        for img in legs[1:] + parts["eyes"]:                              # 나머지 다리 3개와 눈 2개가 사방으로
            self.scatter(ox, oy, img=img)
        for _ in range(5):
            self.scatter(ox, oy)
        sp0 = w.speed
        for i in range(16):                                              # 바다가 멈춰 선다
            w.speed = lerp(sp0, 0, ease_out((i + 1) / 16))
            yield 0.05
        w.speed = 0
        yield lambda: not leg.alive or leg.x < p.cx - 50
        yield 2.0                                                        # 정적
        self.fade_goal, self.fade_dur = 1.0, 1.4                         # 그라데이션으로 검게
        yield lambda: self.fade_a >= 1.0
        yield 0.4
        w.add_score(100 * p.hearts, False)
        run.score += w.score
        w.score = 0
        run.hearts = max(1, p.hearts)
        run.shields = p.shield
        run.stage = 4
        g.save.data["progress"] = run.to_progress()
        g.save.data["high_score"] = max(g.save.data["high_score"], run.score)
        g.save.save()
        self.finished = True
        g.go(StageScene(g, 4), 0.0)

    def scatter(self, x, y, img=None):
        a = random.uniform(0, math.tau)
        sp = random.uniform(110, 320)
        kind = "part" if img is not None else random.choice((("chunk", 8, 7), ("chunk", 11, 9), ("chunk", 6, 6)))
        self.props.append(ChunkProp(kind, x + random.uniform(-8, 8), y + random.uniform(-8, 8),
                                    math.cos(a) * sp, math.sin(a) * sp * 0.8, random.uniform(-260, 260),
                                    rot=random.uniform(0, 360), drag=random.uniform(0.7, 1.3), img=img))

    def boom_octo(self, x, y, reward):
        """문어와 아티팩트가 함께 부서진다: 붉은 불꽃 없이 보라색 조각과 하얀 섬광으로."""
        g, w, fx = self.g, self.world, self.fx
        g.audio.stop_music()
        g.audio.play("explosion", 0.9)
        fx.flash((255, 255, 255), 0.5, 235)
        fx.shake(8, 0.5)
        fx.ring(x, y, 6, 120, 0.6, (255, 255, 255), 2)
        fx.ring(x, y, 4, 80, 0.5, (210, 160, 255), 2)
        for _ in range(120):
            a = random.uniform(0, math.tau)
            sp = random.uniform(90, 360)
            c = random.choice(((118, 70, 160), (190, 140, 230), (240, 190, 235), (255, 255, 255)))
            fx.p.add(x, y, math.cos(a) * sp, math.sin(a) * sp, random.uniform(1.2, 2.0), c, random.choice((3, 3, 4, 4, 5)), "sq", 20, 0.8)
        col = artmod.ARTIFACT_COLORS[reward.idx]
        for _ in range(26):
            a = random.uniform(0, math.tau)
            sp = random.uniform(30, 150)
            fx.p.add(reward.x, reward.y, math.cos(a) * sp, math.sin(a) * sp, random.uniform(0.6, 1.2), col, random.choice((1, 2, 2)), "sq", 40, 2.0)
        fx.p.bubbles(x, y, 12, 30)
        reward.alive = False
        if reward in w.items:
            w.items.remove(reward)

    def hidden_flow(self):
        g, w = self.g, self.world
        w.night = w.night_target = 1.0
        for i in range(0 if self.fast_scare else 6):      # 장애물은 없고, 절망의 진주만 떠다닌다
            ln = random.choice((LANE_MID, LANE_LOW))
            for k in range(3):
                w.items.append(Pearl(W + 30 + k * 26, ln, self.pearl))
            yield 2.6
        self.glitch_t = 0.1
        g.audio.cut(0.25)
        w.player.control = False          # 고래가 다가올 때는 이동·점프·돌진을 할 수 없다
        yield lambda: w.player.state == "swim" and abs(w.player.y - w.player.lane) < 1 and abs(w.player.dx) < 1
        w.player.mood = "sad"
        self.hidden_whale = HiddenWhale(g.art, w.player)
        g.audio.play("whale", 0.4)
        yield lambda: self.hidden_whale.done
        g.audio.stop_music()
        yield 0.9                                                  # 고래가 멈춰 선다 — 숨 막히는 정적
        # 점프스케어
        self.scare_t = 0.0
        g.audio.stop_music()
        g.audio.play("scare", 1.0)
        g.audio.play("scare_cry", 1.0)               # 기괴하게 뒤틀린 고래 울음
        w.player.control = False
        self.fx.shake(30, 1.2)
        yield 0.5
        g.audio.play("scare_cry2", 1.0)
        yield 0.9
        self.black = 1.0
        self.scare_t = -1.0
        self.hidden_whale = None
        sv = g.save.data
        sv["hidden_clear"] = True
        sv["high_score"] = max(sv["high_score"], g.run.score + w.score)
        sv["progress"] = new_progress()
        g.save.save()
        yield 3.0
        self.finished = True
        g.go(AfterHiddenScene(g), 0.0)                 # 히든 엔딩 뒤: 모든 아티팩트를 버릴 것인가

    def ally_intro(self):
        self.control = False
        yield 1.4
        yield from self.say("octopus", "너희를 기다렸어. 이번에는 내가 같이 갈게!", "happy")
        yield from self.say("dolphin", "고마워. 같이 가자!", "happy")
        self.dlg.hide()
        self.control = True

    def think(self, text, dur=4.0):
        """돌고래의 속마음: 게임을 멈추지 않고 하늘에 조용히 떠올랐다 사라진다."""
        self.thought = [text, 0.0, dur]

    def true_end_flow(self):
        g, w = self.g, self.world
        w.player.control = False
        self.control = False                            # 숨도 줄지 않는다
        g.audio.fade_music(3.0)                         # 음악이 잦아들고 바다가 고요해진다
        sp0 = w.speed
        for i in range(60):
            w.speed = lerp(sp0, 40, ease_out((i + 1) / 60))
            yield 0.05
        self.thoughts = []
        self.think("여기까지 오는 동안, 나는 한 번도 혼자가 아니었어.", 4.4)
        yield 4.8
        g.audio.play("whale", 0.55)                     # 아주 멀리서 낮은 노래가 들린다
        self.think("…들린다. 그 노래가.", 3.6)
        yield 4.2
        self.finished = True
        g.go(TrueEndingScene(g), 1.6)                   # 끝까지 오면 뒤틀린 고래가 기다린다

    # ----------------------------------------------------------- 위기 모드 (한 번도 안 죽었을 때)
    DOOM_SETS = (
        (("tornado", {}), ("gull", {})),                                         # 점프 → 갈매기, 가만히 → 토네이도
        (("mine", {}), ("urchin", {}), ("gull", {})),                            # 중간·아래·위가 전부 막힘
        (("eel", {"band": "mid"}), ("shark", {"lane": LANE_LOW}), ("gull", {})),
        (("net", {}), ("anchor", {}), ("gull", {})),
    )

    def start_doom(self):
        self.doom, self.doom_q, self.doom_next = True, [], self.clk
        self.heal_times = []                                # 더 이상 회복 작살은 나오지 않는다
        # 플레이어가 눈치채지 못하도록 화면·소리·글자 신호는 일절 없다

    def end_doom(self):
        """처음 죽은 뒤에는 기존(동아줄 5스테이지)의 난이도로 돌아간다."""
        self.doom, self.doom_q = False, []

    def update_doom(self):
        w = self.world
        if self.clk >= self.doom_next:
            arrive = self.clk + 2.8
            group = self.DOOM_SETS[self.doom_i % len(self.DOOM_SETS)]
            self.doom_i += 1
            for kind, kw in group:                          # 한 번에 같은 시각에 도착하도록 스폰 시각을 맞춘다
                self.doom_q.append([arrive - self.travel(kind), kind, dict(kw)])
            self.doom_next += 1.45                           # 피격 무적(1.4초)이 끝나자마자 다음 구간이 온다
        for ev in list(self.doom_q):
            if self.clk >= ev[0]:
                self.doom_q.remove(ev)
                self.spawn_kind(ev[1], **ev[2])

    # ----------------------------------------------------------- 5스테이지 사망 연출 (동아줄 경로)
    def iv_ramp(self, key, a, b, secs):
        n = max(1, int(secs / 0.03))
        for i in range(n):
            self.iv[key] = lerp(a, b, (i + 1) / n)
            yield 0.03

    def begin_interlude(self):
        run = self.g.run
        first = run.s5_deaths == 0
        run.s5_deaths += 1
        self.iv = dict(black=0.0, white=0.0, text="", tcol=(255, 255, 255), ta=0.0, rope=-60.0, octo=False, ox=0.0, cam=0.0)
        self.iv_t = 0.0
        self.g.audio.stop_music()
        self.inter = Script(self.revive_first() if first else self.revive_again())

    def revive_first(self):
        iv, g = self.iv, self.g
        yield from self.iv_ramp("black", 0, 1, 1.0)
        iv["text"], iv["tcol"] = "당신은 더 나아갈 의지를 잃었다", (255, 255, 255)
        yield from self.iv_ramp("ta", 0, 1, 1.4)
        yield 2.0
        yield from self.iv_ramp("ta", 1, 0, 0.8)
        g.audio.play("light", 1.0)
        yield from self.iv_ramp("white", 0, 1, 2.2)       # 가운데에서부터 하얀 빛이 퍼진다
        iv["text"], iv["tcol"], iv["ty"] = "하지만 당신은 혼자가 아니었다", (0, 0, 0), 214     # 문어가 내려와도 글자를 가리지 않게 아래에
        yield from self.iv_ramp("ta", 0, 1, 1.4)
        yield 1.6
        iv["octo"] = True
        yield from self.iv_ramp("rope", -60, 128, 2.2)    # 동아줄과 문어가 위에서 내려온다
        yield from self.iv_ramp("ta", 1, 0, 0.6)
        yield 0.4
        yield from self.iv_ramp("ox", 0, 96, 1.3)         # 문어는 줄에서 내려와 옆으로 비켜 길을 터 준다 (다시 올라가지 않는다)
        self.dlg.show("octopus", "고래 옆에 있어 줘. 여기는 내가 있을게.", "happy")
        yield lambda: self.dlg.finished
        self.dlg.hide()
        yield 0.3
        yield from self.iv_ramp("cam", 0, 420, 3.6)       # 화면이 동아줄을 따라 위로 올라간다 (줄과 문어가 아래로 흘러 내려간다)
        iv["black"] = 0.0
        self.respawn()                                    # 죽었던 자리에서 다시 시작 (문어는 없다)
        iv["octo"], iv["cam"] = False, 0.0
        yield from self.iv_ramp("white", 1, 0, 1.4)

    def revive_again(self):
        iv = self.iv
        yield from self.iv_ramp("black", 0, 1, 0.8)
        iv["text"], iv["tcol"] = "아직은 올 때가 아니야", (255, 255, 255)
        yield from self.iv_ramp("ta", 0, 1, 1.2)
        yield 1.8
        yield from self.iv_ramp("ta", 1, 0, 0.8)
        self.respawn()
        yield from self.iv_ramp("black", 1, 0, 0.8)

    def respawn(self):
        w, p, run = self.world, self.world.player, self.g.run
        p.state, p.vy, p.dx = "swim", 0.0, 0.0
        p.y = float(p.lane)
        p.hearts, p.shown_hearts, p.breath = 3, 3.0, 1.0
        p.drowned, p.invuln, p.hurt_flash, p.control = False, 2.5, 0.0, True
        w.hazards = [h for h in w.hazards if getattr(h, "x", 999) > 330]
        if w.ally is not None and self.after_t is None:             # 문어와 헤어졌다: 남은 길에 빈자리가 느껴지게
            self.after_t = 0.0
            self.thoughts = [(3.0, "…옆이 너무 조용하다.", True), (16.0, "문어는 아직 그 자리에 있을까.", False)]
        w.ally = None
        run.ally = False
        self.dying = 0.0
        self.end_doom()                                   # 한 번 죽었으니 기존 난이도로
        w.speed = self.base_speed * (1 + 0.18 * self.progress())
        self.g.audio.music(self.cfg["music"], 0.8)

    def draw_interlude(self, surf):
        iv, f = self.iv, self.g.fonts
        if iv["black"] > 0.01:
            ov = pygame.Surface((W, H))
            ov.set_alpha(int(255 * iv["black"]))
            surf.blit(ov, (0, 0))
        if iv["white"] > 0.01:
            pygame.draw.circle(surf, (255, 255, 255), (W // 2, H // 2), int(iv["white"] * 330))
            if iv["white"] > 0.96:
                surf.fill((255, 255, 255))
        if iv["octo"]:                                    # 끊어진 동아줄과 문어
            cam = int(iv.get("cam", 0))
            ry = int(iv["rope"]) + cam
            for y in range(0, min(H, max(0, ry)), 6):             # 화면이 올라가면 줄 무늬가 아래로 흘러내린다
                surf.fill((176, 140, 90) if ((y - cam) // 6) % 2 else (128, 94, 56), (W // 2 - 3, y, 6, 6))
            if ry < H + 20:
                for k in range(5):
                    pygame.draw.line(surf, (176, 140, 90), (W // 2, ry), (W // 2 + k * 2 - 4, ry + 8 + k % 2 * 3))
                octo = self.g.art.octopus_big[int(self.iv_t * 3) % 2]
                ox = int(iv.get("ox", 0))
                surf.blit(octo, octo.get_rect(center=(W // 2 + ox, ry + 30 + int(math.sin(self.iv_t * 3) * 2 * (ox > 0)))))
        if iv["text"] and iv["ta"] > 0.01:
            img = f.render(f.l, iv["text"], iv["tcol"]).copy()
            img.set_alpha(int(255 * iv["ta"]))
            surf.blit(img, img.get_rect(center=(W // 2, iv.get("ty", H // 2 - 30))))
        self.dlg.draw(surf, self.t)

    # ----------------------------------------------------------- 생성
    def travel(self, kind):
        spd, d = self.world.speed, W + 30 - 96
        return {"harpoon": d / (spd + 110), "gull": d / (spd + 70), "shark": 0.9 + (W - 64) / 560.0, "eel": 1.0 + (W - 24 - 96) / 950.0,
                "jelly": d / (spd * 0.9), "puffer": d / (spd * 0.95)}.get(kind, d / spd)

    def build_schedule(self):
        """스테이지 전체의 장애물·진주 배치를 미리 만든다.
        진주 하나하나의 점수를 나눠 두어서, 전부 모으면 정확히 PEARL_TOTAL(5200)이 된다."""
        sched, clk, free, last = [], 0.0, -1.0, None
        dur = self.cfg["dur"]
        while True:
            names = [n for n, (ms, fn) in PATTERNS.items() if ms <= self.stage and n != last]
            names = names or [n for n, (ms, fn) in PATTERNS.items() if ms <= self.stage]
            last = random.choice(names)
            ev = PATTERNS[last][1]()
            s0 = min(at - self.travel(k) for at, k, kw in ev)
            first = clk + min(at for at, k, kw in ev) - s0
            lo, hi = self.cfg["gap"]
            gap = random.uniform(lo, hi) * 0.85 * (1 - 0.18 * min(1.0, clk / dur)) * self.diff["gap"]
            shift = max(0.0, free + gap - first)
            spawns = [[clk + (at - self.travel(k)) - s0 + shift, k, dict(kw)] for at, k, kw in ev]
            if sched and min(x[0] for x in spawns) >= dur:
                break
            sched += spawns
            free = max(x[0] + self.travel(x[1]) for x in spawns)
            clk = max(x[0] for x in spawns)
        sched.sort(key=lambda x: x[0])
        pearls = [x for x in sched if x[1] == "pearl"]
        if pearls:
            base, rem = divmod(PEARL_TOTAL, len(pearls))
            for i, x in enumerate(pearls):
                x[2]["v"] = base + (1 if i < rem else 0)
        return sched

    def spawn(self):
        kinds = [k for k, wt in self.cfg["pool"] for _ in range(wt)]
        self.last_kind = random.choice(kinds)
        self.spawn_kind(self.last_kind)

    def spawn_kind(self, kind, **kw):
        w, spd, x = self.world, self.world.speed, W + 30
        lane = kw.get("lane")
        if kind == "harpoon":
            w.hazards.append(Harpoon(x, (lane or random.choice((LANE_MID, LANE_LOW))) + random.randint(-3, 3), spd + 110))
        elif kind == "tornado":
            w.hazards.append(Tornado(x))
        elif kind == "jelly":
            w.hazards.append(Jellyfish(x, kw.get("y") or random.randint(135, 190), random.randint(22, 38)))
        elif kind == "urchin":
            w.hazards.append(Urchin(x))
        elif kind == "puffer":
            w.hazards.append(Puffer(x, lane or random.choice((130, 150, LANE_LOW))))
        elif kind == "shark":
            w.hazards.append(Shark(lane or random.choice((LANE_MID, LANE_LOW))))
        elif kind == "anchor":
            w.hazards.append(Anchor(x))
        elif kind == "mine":
            w.hazards.append(Mine(x, LANE_MID + random.randint(-6, 6)))
        elif kind == "net":
            w.hazards.append(Net(x))
        elif kind == "gull":
            w.hazards.append(Gull(x))
        elif kind == "eel":
            w.hazards.append(ElectricEel(kw.get("band") or random.choice(("mid", "mid", "low"))))
        elif kind == "barrel":
            w.hazards.append(Barrel(x, lane or random.choice((120, 150, LANE_LOW)), spd, random.uniform(1.5, 2.8), 1.1 * self.diff["blink"], bob=self.stage == 5))
        elif kind == "pearl":
            w.items.append(Pearl(x, kw["y"], self.pearl, kw.get("v", 0)))

    RED_IN, RED_OUT = 0.45, 0.6

    def tick_red(self, dt):
        """공포 연출: 바다가 깜빡이며 붉게 물들었다가, 다시 깜빡이며 원래 색으로 돌아온다."""
        w = self.world
        if self.red_t < 0:
            if self.red_q and self.spawning and self.elapsed >= self.red_q[0] and not w.player.dead:
                self.red_q.pop(0)
                self.red_t = 0.0
                self.red_hold = random.uniform(1.6, 2.6)
                self.g.audio.play("glitch", 0.6)
                self.g.audio.cut(0.18)
            return
        self.red_t += dt
        t, a, b = self.red_t, self.RED_IN, self.RED_IN + self.red_hold
        if t < a:
            w.alt_on = int(t * 18) % 2 == 0 or t > a * 0.7
        elif t < b:
            if not w.alt_on:
                self.g.audio.play("scare_cry2", 0.16)       # 아주 멀리서 뒤틀린 울음
            w.alt_on = True
        elif t < b + self.RED_OUT:
            if w.alt_on and int((t - b) * 18) % 2 == 1:
                self.g.audio.play("glitch", 0.35)
            w.alt_on = int((t - b) * 18) % 2 == 0 and t - b < self.RED_OUT * 0.7
        else:
            w.alt_on, self.red_t = False, -1.0

    def glitch_event(self):
        w, fx, g = self.world, self.fx, self.g
        ev = random.choice(("flash", "cut", "tear", "ui", "fish", "tear"))
        if ev == "flash":
            fx.flash(random.choice(((255, 0, 40), (255, 255, 255), (0, 0, 0))), 0.12, 200)
        elif ev == "cut":
            g.audio.cut(random.uniform(0.1, 0.3))
        elif ev == "tear":
            self.tear_t = 0.3
        elif ev == "ui":
            self.ui_shake = 0.5
        else:
            self.bg.fish_on = False
            self.fish_back = 5.0
        g.audio.play("glitch", 0.5)

    # ----------------------------------------------------------- 갱신
    def update(self, dt):
        super().update(dt)
        g, w, inp = self.g, self.world, self.g.inp
        if "back" in inp.just and not self.finished and self.scare_t < 0 and self.inter is None:
            g.scene = PauseScene(g, self)
            return
        if self.fade_a != self.fade_goal:              # 검정 화면이 서서히 어두워지거나 밝아진다
            step = dt / max(0.01, self.fade_dur)
            self.fade_a = min(self.fade_goal, self.fade_a + step) if self.fade_goal > self.fade_a else max(self.fade_goal, self.fade_a - step)
        if self.frozen >= 0:                           # 시간이 멈춘 연출: 세계도 소리도 멈춘다
            self.frozen += dt
            self.script.update(dt)
            return
        if self.rewind_t >= 0:                         # 되감기 중에는 세계가 거꾸로 흐른다
            self.tick_rewind(dt)
            self.script.update(dt)
            self.tear_t = max(0.0, self.tear_t - dt)
            return
        if self.inter is not None:                     # 5스테이지 사망 연출 중에는 세계가 멈춘다
            self.iv_t += dt
            self.inter.update(dt)
            self.dlg.update(dt)
            self.fx.update(dt)
            if self.inter.done:
                self.inter = None
            return
        ctrl = self.control and not w.player.dead
        w.player.breath_on = not (self.hidden or self.show_card or self.clear_t > 0 or not self.control or self.scare_t >= 0)
        w.update(dt, "jump" in inp.just if ctrl else False, "up" in inp.just if ctrl else False,
                 "down" in inp.just if ctrl else False, "dash" in inp.just if ctrl else False)
        self.dlg.update(dt)
        if self.spawning:
            self.elapsed += dt
            self.clk += dt
            doom_on = (self.rope and self.stage == 5 and self.g.run.s5_deaths == 0 and self.elapsed >= self.doom_at
                       and not w.player.god)
            if doom_on and not self.doom:
                self.start_doom()
            elif self.doom and not doom_on:
                self.end_doom()
            w.speed = self.base_speed * (1 + 0.18 * self.progress())      # 진행될수록 빨라진다 (위기 모드라고 속도가 달라지지 않는다)
            while self.patterns_on and self.queue and self.clk >= self.queue[0][0]:
                _, kind, kw = self.queue.pop(0)
                if self.doom and kind != "pearl":              # 위기 모드에서는 평소 장애물 대신 피할 수 없는 구간만 나온다
                    continue
                self.spawn_kind(kind, **kw)
            if self.doom:
                self.update_doom()
            while self.heal_times and self.elapsed >= self.heal_times[0]:
                self.heal_times.pop(0)
                w.hazards.append(Harpoon(W + 30, random.choice((LANE_MID, LANE_LOW)), w.speed + 70, heal=True))
            if (self.stage == 3 and not self.error_spawned and g.save.data["error_unlocked"] and not g.run.has_error and not g.run.rope
                    and self.elapsed >= self.err_at):
                self.error_spawned = True
                w.items.append(ErrorObj(W + 30, self.err_y))
        # 한 레인에 오래 머물면 그 레인에 전기가 흐른다
        pl = w.player
        self.camp_cd = max(0.0, self.camp_cd - dt)
        if pl.state == "swim" and pl.lane == self.camp_lane and (self.spawning or (w.boss and w.boss.state == "fight")):
            self.camp_t += dt
        else:
            self.camp_lane, self.camp_t = pl.lane, 0.0
        if self.camp_t >= self.diff["camp"] and self.camp_cd <= 0 and not pl.dead:
            self.camp_t, self.camp_cd = 0.0, 3.5
            w.hazards.append(ElectricEel("mid" if pl.lane == LANE_MID else "low"))
            w.say("전기뱀장어가 나타났다! 한 곳에 오래 머물지 마!", 2.2)
        if w.boss and w.boss.state == "fight":
            self.spawn_float = getattr(self, "spawn_float", 2.0) - dt
            if self.spawn_float <= 0:
                self.spawn_float = random.uniform(3.8, 5.0)
                w.hazards.append(Barrel(W + 20, LANE_Y + random.randint(-8, 8), 55, 0, fuse=False, floating=True, bob=True))
        if w.error_taken and not g.run.has_error:
            g.run.has_error = True
            w.night_target = 1.0
            self.glitch_t = 0.4
        if w.boss and self.boss_ui > 0:
            self.boss_ui = min(1.0, self.boss_ui + dt * 2)
        if g.run.has_error and self.stage >= 3 and not self.hidden:
            self.glitch_t -= dt
            if self.glitch_t <= 0:
                self.glitch_t = random.uniform(*{3: (6, 10), 4: (4, 7), 5: (2.5, 5)}[self.stage])
                self.glitch_event()
        elif self.hidden and self.hidden_whale:
            self.glitch_t -= dt
            if self.glitch_t <= 0:
                self.glitch_t = random.uniform(1.2, 2.6)
                self.glitch_event()
        elif self.hidden:
            self.glitch_t -= dt
            if self.glitch_t <= 0:
                self.glitch_t = random.uniform(3, 6)
                self.glitch_event()
        self.tick_red(dt)
        if self.props:
            for pr in self.props:
                if isinstance(pr, CrabProp):
                    pr.talking = self.dlg.talking and self.dlg.speaker == "crab"
                pr.update(dt, self)
            self.props = [pr for pr in self.props if pr.alive]
        self.tear_t = max(0.0, self.tear_t - dt)
        self.ui_shake = max(0.0, self.ui_shake - dt)
        if self.fish_back > 0:
            self.fish_back -= dt
            if self.fish_back <= 0:
                self.bg.fish_on = True
        if self.hidden_whale:
            self.hidden_whale.update(dt)
            w.dark = clamp(0.35 + self.hidden_whale.p * 0.6, 0, 0.95)
        if self.scare_t >= 0:
            self.scare_t += dt
        if self.show_card:
            self.card_t += dt
        if self.clear_t > 0:
            self.clear_t += dt
        if w.player.dead:
            if self.rope and self.stage == 5:            # 죽어도 끝이 아니다: 같은 자리에서 다시 시작한다
                if self.inter is None and not self.finished:
                    self.begin_interlude()
                    return
            else:
                self.dying += dt
                if self.dying > (0.8 if w.player.drowned else 1.5) and not self.finished:
                    self.finished = True
                    g.audio.play("select", 0.2)
                    g.go(GameOverScene(g, self.retry, "drown" if w.player.drowned else None), 0.5)
        self.script.update(dt)
        self.tick_afterglow(dt)

    # ----------------------------------------------------------- 문어와 헤어진 뒤의 여운 (동아줄 경로 5스테이지)
    def tick_afterglow(self, dt):
        if self.after_t is not None:
            self.after_t += dt
            while self.thoughts and self.after_t >= self.thoughts[0][0]:
                _, text, ghost = self.thoughts.pop(0)
                if self.thought is not None or (not ghost and self.progress() > 0.86):
                    continue                                 # 끝이 가까우면 마지막 속마음에 자리를 내준다
                self.think(text, 4.0)
                if ghost:
                    self.ghost_t = 0.0
        if self.thought is not None:
            self.thought[1] += dt
            if self.thought[1] >= self.thought[2]:
                self.thought = None
        if self.ghost_t is not None:
            self.ghost_t += dt
            if self.ghost_t > 3.2:
                self.ghost_t = None

    def fade_img(self, key, img, a):
        q = int(round(clamp(a, 0, 1) * 16))
        k = (key, q)
        out = self._fade_cache.get(k)
        if out is None:
            if len(self._fade_cache) > 120:
                self._fade_cache.clear()
            out = self._fade_cache[k] = faded(img, q / 16)
        return out

    def draw_ghost(self, cv):
        """문어가 늘 헤엄치던 자리에 잠깐 남는 잔상."""
        p = self.world.player
        if self.ghost_t is not None and not p.dead:
            k = self.ghost_t / 3.2
            a = 0.5 * min(1.0, self.ghost_t / 0.6) * (1 - k)
            legs = max(0, min(4, self.g.run.ally_legs))
            fr = int(self.t * 3) % 2
            img = self.g.art.octopus_legs[legs][fr]
            cv.blit(self.fade_img(("ghost", legs, fr), img, a),
                    img.get_rect(center=(int(p.cx - 46), int(p.y + 8 + math.sin(self.t * 2.2) * 5 - k * 10))))

    def draw_thought(self, surf):
        """돌고래의 속마음: 하늘에 조용히 떠올랐다 사라진다."""
        if self.thought is None:
            return
        text, t, dur = self.thought
        a = min(clamp(t / 0.9, 0, 1), clamp((dur - t) / 0.9, 0, 1))
        f = self.g.fonts
        img = f.render(f.m, text, (226, 216, 255))
        sh = f.render(f.m, text, (8, 6, 24))
        r = img.get_rect(center=(W // 2, 70))
        surf.blit(self.fade_img(("tsh", text), sh, a * 0.7), r.move(1, 1))
        surf.blit(self.fade_img(("t", text), img, a), r)

    def retry(self):
        g, run = self.g, self.g.run
        run.has_error, run.artifacts, run.score = self.snap[0], list(self.snap[1]), self.snap[2]
        run.hearts = max(self.snap[3], 2)             # 다시 도전할 때는 최소 2칸으로 시작
        run.shields = self.snap[4]
        run.tentacle = self.snap[5]
        g.go(StageScene(g, self.stage), 0.4)

    # ----------------------------------------------------------- 그리기
    def msg_layout(self, text):
        """안내 문구를 글자 길이에 맞춰 박스 크기를 정하고, 길면 줄바꿈한다."""
        f = self.g.fonts
        lines = f.wrap(f.m, text, 400)
        tw = max(f.size(f.m, ln)[0] for ln in lines)
        rect = pygame.Rect(0, 82, tw + 24, 10 + 16 * len(lines))
        rect.centerx = W // 2
        return lines, rect

    def draw_hud(self, surf):
        g, w, f = self.g, self.world, self.g.fonts
        art = g.art
        ox = random.randint(-3, 3) if self.ui_shake > 0 else 0
        oy = random.randint(-2, 2) if self.ui_shake > 0 else 0
        p = w.player
        for i in range(3):
            if i < p.shield:                          # 방어막이 있으면 그 자리의 하트가 파란 방패로 바뀐다
                img = art.shield
            elif p.shield_flash_t > 0 and i == p.shield_flash_slot:
                img = art.heart["flash"]              # 방패가 깨지면 하트로 돌아온다
            elif i < p.shown_hearts - 0.5:
                img = art.heart["full"]
            elif i < p.shown_hearts + 0.5 and p.shown_hearts > p.hearts:
                img = art.heart["flash"]
            else:
                img = art.heart["empty"]
            surf.blit(img, (8 + i * 15 + ox, 7 + oy))
        f.text(surf, f.s, "SCORE %d" % (self.g.run.score + w.score), (8 + ox, 23 + oy), (255, 255, 255))
        if not self.hidden:      # 숨 게이지
            b = p.breath
            low = b < 0.3
            col = (120, 230, 255) if not low else ((255, 80, 80) if int(self.t * 6) % 2 else (255, 200, 200))
            f.text(surf, f.s, "숨", (8 + ox, 36 + oy), (255, 255, 255))
            pygame.draw.rect(surf, (10, 20, 50), (22 + ox, 37 + oy, 74, 9))
            surf.fill(col, (23 + ox, 38 + oy, int(72 * b), 7))
            pygame.draw.rect(surf, (255, 255, 255) if low else (110, 160, 210), (22 + ox, 37 + oy, 74, 9), 1)
        if not self.hidden:      # 진주 점수 게이지 (2300 / 4200 / 5200에서 아티팩트 능력 단계 해금)
            pts = w.pearl_pts
            f.text(surf, f.s, "진주", (8 + ox, 48 + oy), (255, 255, 255))
            bx, bw = 34 + ox, 72
            pygame.draw.rect(surf, (10, 20, 50), (bx - 1, 49 + oy, bw + 2, 9))
            surf.fill(self.pearl["core"], (bx, 50 + oy, int(bw * min(1.0, pts / PEARL_TOTAL)), 7))
            for goal in PEARL_GOALS[:2]:
                surf.fill((255, 255, 255) if pts >= goal else (110, 150, 200), (bx + int(bw * goal / PEARL_TOTAL), 49 + oy, 1, 9))
            pygame.draw.rect(surf, (110, 160, 210), (bx - 1, 49 + oy, bw + 2, 9), 1)
            f.text(surf, f.s, "%d" % pts, (bx + bw + 6, 48 + oy), self.pearl["core"])
        if w.combo >= 2:
            f.text(surf, f.m, "COMBO %d  x%d" % (w.combo, w.mult), (8 + ox, 62 + oy), (255, 225, 130))
        if self.g.run.rope:                      # 3회차: 동아줄 외의 아티팩트는 없다
            for i in range(3):
                surf.blit(art.rope[i in self.g.run.artifacts], (W - 8 - (3 - i) * 22 + ox, 5 + oy))
        else:
            for i in range(5):
                lit = i in self.g.run.artifacts
                surf.blit(art.artifact[(i, lit)], (W - 8 - (5 - i) * 22 + ox, 5 + oy))
        # 스테이지 이름 + 진행도
        f.text(surf, f.s, "STAGE %d  %s" % (self.stage, self.stage_name()), (W // 2 + ox, 5 + oy), (255, 255, 255), "midtop")
        bw = 120
        bx, by = W // 2 - bw // 2 + ox, 19 + oy
        pygame.draw.rect(surf, (10, 20, 50), (bx - 1, by - 1, bw + 2, 7))
        prog = 1.0 if self.clear_t > 0 or w.boss else self.progress()
        if self.hidden:
            prog = 0.0
        surf.fill(ACCENT, (bx, by, int(bw * prog), 5))
        icon = art.dolphin_icon
        surf.blit(icon, icon.get_rect(center=(bx + int(bw * prog), by + 2)))     # 바 위에 걸쳐 제목 글자를 가리지 않게
        if self.hidden and int(self.t * 3) % 2:
            f.text(surf, f.s, "? ? ?", (bx + bw // 2, by - 1), (200, 30, 40), "midtop")
        # 돌진 재사용 대기시간
        if self.dlg.slide > 0.05:          # 대사 중에는 왼쪽 아래 게이지를 숨긴다
            return
        k = p.dash_ready
        f.text(surf, f.s, "돌진", (8 + ox, H - 24 + oy), (255, 255, 255))
        pygame.draw.rect(surf, (10, 20, 50), (33 + ox, H - 22 + oy, 52, 7))
        surf.fill((255, 230, 120) if k >= 1 else (120, 160, 210), (34 + ox, H - 21 + oy, int(50 * k), 5))
        if k >= 1 and int(self.t * 4) % 2 == 0:
            pygame.draw.rect(surf, (255, 255, 255), (33 + ox, H - 22 + oy, 52, 7), 1)
        lk = p.lane_ready
        f.text(surf, f.s, "이동", (8 + ox, H - 38 + oy), (255, 255, 255))
        pygame.draw.rect(surf, (10, 20, 50), (33 + ox, H - 36 + oy, 52, 7))
        surf.fill((150, 220, 255) if lk >= 1 else (90, 120, 170), (34 + ox, H - 35 + oy, int(50 * lk), 5))

    def draw_boss_ui(self, surf):
        b, f = self.world.boss, self.g.fonts
        if not b or self.boss_ui <= 0 or b.state in ("small", "gone"):
            return
        a = ease_out(self.boss_ui)
        x, y, bw = 112, int(-10 + 62 * a), 270
        f.text(surf, f.m, "크라켄", (x, y - 16), (255, 190, 255))
        pygame.draw.rect(surf, (10, 5, 24), (x - 2, y - 2, bw + 4, 12))
        pygame.draw.rect(surf, (230, 160, 255), (x - 2, y - 2, bw + 4, 12), 1)
        surf.fill((255, 255, 255), (x, y, int(bw * b.shown_hp / b.max_hp), 8))
        surf.fill((220, 60, 140), (x, y, int(bw * b.hp / b.max_hp), 8))

    def draw_card(self, surf):
        f = self.g.fonts
        t = self.card_t
        a = clamp(min(t / 0.5, (2.4 - t) / 0.5), 0, 1)
        if a <= 0:
            return
        panel_s = pygame.Surface((W, 86), pygame.SRCALPHA)
        panel_s.fill((0, 0, 0, int(150 * a)))
        surf.blit(panel_s, (0, 88))
        title = "STAGE %d" % self.stage if not self.hidden else "STAGE 5"
        name = self.stage_name() if not self.hidden else "고요한 밤바다"
        for txt, y, font, col in ((title, 94, f.m, ACCENT), (name, 108, f.xl, (255, 255, 255)),
                                  ("%s 아티팩트 · %s" % (self.cfg["hz"], self.cfg["art"]) if not self.hidden else "", 142, f.s, (255, 210, 180))):
            if txt:
                img = f.render(font, txt, col).copy()
                img.set_alpha(int(255 * a))
                surf.blit(img, img.get_rect(midtop=(W // 2 + int((1 - a) * 30), y)))
        pm = "진주 ● %s" % self.pearl["name"]
        img = f.render(f.s, pm, self.pearl["core"] if not self.pearl.get("dark") else (200, 40, 70)).copy()
        img.set_alpha(int(255 * a))
        surf.blit(img, img.get_rect(midtop=(W // 2 + int((1 - a) * 30), 156)))

    def draw(self, surf):
        cv = self.canvas
        self.world.draw(cv, self.t)
        for pr in self.props:
            pr.draw(cv, self.g.art)
        if self.ghost_t is not None:
            self.draw_ghost(cv)
        if self.hidden_whale:
            self.hidden_whale.draw(cv)
        if self.tear_t > 0:
            for _ in range(5):
                y = random.randint(0, H - 20)
                h = random.randint(3, 16)
                sl = cv.subsurface(pygame.Rect(0, y, W, h)).copy()
                cv.blit(sl, (random.randint(-16, 16), y))
            cv.fill((255, 0, 60), (0, random.randint(0, H), W, 1))
        ox, oy = self.fx.offset()
        if ox or oy:
            surf.fill((0, 0, 0))
        surf.blit(cv, (ox, oy))
        self.fx.draw_flash(surf)
        pl = self.world.player
        if pl.breath < 0.3 and not pl.dead and not self.hidden:     # 숨이 모자라면 화면 가장자리가 붉어진다
            ov = pygame.Surface((W, H), pygame.SRCALPHA)
            a = int(60 + 40 * math.sin(self.t * 8))
            pygame.draw.rect(ov, (200, 0, 20, a), (0, 0, W, H), 14)
            surf.blit(ov, (0, 0))
        if self.scare_t >= 0:
            self.draw_scare(surf)
        else:
            self.draw_hud(surf)
            self.draw_boss_ui(surf)
            self.draw_card(surf)
            if self.inter is None:
                self.draw_thought(surf)
            self.draw_rewind(surf)
            w = self.world
            if w.msg_t > 0:
                f = self.g.fonts
                lines, rect = self.msg_layout(w.msg)
                panel(surf, rect, 220, (255, 110, 110))
                for i, ln in enumerate(lines):
                    f.text(surf, f.m, ln, (rect.centerx, rect.y + 5 + i * 16), (255, 225, 140), "midtop")
            if self.clear_t > 0:
                f = self.g.fonts
                a = clamp(self.clear_t / 0.5, 0, 1)
                img = f.render(f.xl, "STAGE CLEAR!" if self.stage < 5 else "모든 아티팩트를 모았다!", (255, 255, 255)).copy()
                img.set_alpha(int(255 * a))
                surf.blit(img, img.get_rect(center=(W // 2, 100 - int(10 * a))))
            if self.fade_a > 0.004:
                if self._fade_surf is None:
                    self._fade_surf = pygame.Surface((W, H))
                self._fade_surf.set_alpha(int(255 * clamp(self.fade_a, 0, 1)))
                surf.blit(self._fade_surf, (0, 0))
            self.dlg.draw(surf, self.t)
        if self.black > 0:
            surf.fill((0, 0, 0))
            if self.scare_t < 0 and self.hidden:
                pass
        if self.inter is not None:
            self.draw_interlude(surf)
        if self.frozen >= 0:
            self.apply_zoom(surf)

    def draw_scare(self, surf):
        """정면에서 입을 벌린 고래가 달려와 삼켜진다: 이빨 고리가 화면 밖으로 지나가고 입 속 어둠으로 덮인다."""
        t = self.scare_t
        if t < 1.2:
            fr = int(t * 30)
            if fr < 2:                                              # 기습: 첫 두 프레임은 흰 섬광과 정면 얼굴
                surf.fill((255, 255, 255) if fr == 0 else (255, 0, 20))
            else:
                ph = int(t * 22) % 3
                surf.fill(((120, 0, 0), (0, 0, 0), (50, 0, 0))[ph])
            k = clamp(t / 0.5, 0, 1) ** 1.8
            k = min(1.0, k + (0.08 if random.random() < 0.25 else 0.0))        # 순간순간 훅 튀어나온다
            sc = lerp(0.9, 17.0, k)
            img = self.g.art.whale_front[fr % 6]
            sz = (max(2, int(img.get_width() * sc)), max(2, int(img.get_height() * sc)))
            img = pygame.transform.scale(img, sz)
            shake = 4 + int(22 * k)
            surf.blit(img, img.get_rect(center=(W // 2 + random.randint(-shake, shake), H // 2 + random.randint(-shake, shake))))
            for _ in range(8):
                surf.fill(random.choice(((255, 255, 255), (255, 0, 40), (0, 0, 0), (0, 230, 230))),
                          (0, random.randint(0, H), W, random.randint(1, 7)))
            if 0.2 < k < 0.9 and random.random() < 0.3:           # 색이 반전되는 번쩍임
                inv = pygame.Surface((W, H)); inv.fill((255, 255, 255))
                surf.blit(inv, (0, 0), special_flags=pygame.BLEND_RGB_SUB)
                inv2 = pygame.Surface((W, H)); inv2.fill((255, 20, 40))
                surf.blit(inv2, (0, 0), special_flags=pygame.BLEND_RGB_ADD)
        else:
            surf.fill((0, 0, 0))
