"""core.py - 공통 상수, 저장, 입력, 화면 출력, 폰트, 파티클/효과 시스템"""
import json
import math
import os
import random
import sys

import pygame
from i18n import tr

W, H = 480, 270            # 내부 렌더링 해상도
SURF_Y = 100               # 수면 높이
LANE_Y = 150               # 돌고래 기본 헤엄 높이
FLOOR_Y = 232              # 바다 밑(잠수 위치)
BASE_DIR = os.path.dirname(os.path.abspath(__file__))
# exe(PyInstaller)로 묶이면 BASE_DIR은 임시 폴더라서, 저장 파일은 exe 옆에 둔다
SAVE_DIR = os.path.dirname(os.path.abspath(sys.executable)) if getattr(sys, "frozen", False) else BASE_DIR
SAVE_FILE = os.path.join(SAVE_DIR, "save.json")


def clamp(v, a, b):
    return a if v < a else b if v > b else v


def lerp(a, b, t):
    return a + (b - a) * t


def lerp_col(c1, c2, t):
    return tuple(int(lerp(c1[i], c2[i], t)) for i in range(3))


def mul_col(c, k):
    return tuple(clamp(int(v * k), 0, 255) for v in c[:3])


def ease_out(t):
    t = clamp(t, 0, 1)
    return 1 - (1 - t) ** 3


def ease_in_out(t):
    t = clamp(t, 0, 1)
    return t * t * (3 - 2 * t)


# ----------------------------------------------------------------- 저장
DEFAULT_SAVE = {
    "normal_clear": False,
    "exit_glitched": False,
    "menu_glitched": False,
    "hidden_clear": False,
    "error_unlocked": False,
    "high_score": 0,
    "rope_route": False,       # 히든 엔딩 뒤 모든 아티팩트를 버리면 열리는 '동아줄' 경로
    "true_clear": False,
    "settings": {"master": 0.8, "music": 0.7, "sfx": 0.8, "shake": True, "touch": True,
                 "fullscreen": False, "resolution": 0, "fx": 1, "difficulty": 1, "language": "ko"},
    "lang_chosen": False,
    "progress": {"stage": 1, "artifacts": [], "score": 0, "has_error": False, "tentacle": False, "hearts": 3,
                 "upgrades": [0, 0, 0, 0, 0], "shields": 0, "overflow": False,
                 "rope_choices": [], "ally": False, "s5_deaths": 0},
}


def _merge(dst, src):
    for k, v in src.items():
        if k not in dst:
            continue
        if isinstance(dst[k], dict) and isinstance(v, dict):
            _merge(dst[k], v)
        elif isinstance(v, type(dst[k])) or (isinstance(dst[k], float) and isinstance(v, int)):
            dst[k] = v


def new_progress():
    return json.loads(json.dumps(DEFAULT_SAVE["progress"]))


class SaveData:
    def __init__(self, path=SAVE_FILE):
        self.path = path
        self.data = json.loads(json.dumps(DEFAULT_SAVE))
        self.load()

    @property
    def settings(self):
        return self.data["settings"]

    @property
    def progress(self):
        return self.data["progress"]

    def load(self):
        try:
            with open(self.path, "r", encoding="utf-8") as f:
                raw = json.load(f)
            if isinstance(raw, dict):
                _merge(self.data, raw)
        except FileNotFoundError:
            pass
        except (OSError, ValueError) as e:
            print("[save] 불러오기 실패, 기본값 사용:", e)
        st = self.data["settings"]
        for k in ("master", "music", "sfx"):
            st[k] = clamp(float(st[k]), 0.0, 1.0)
        st["resolution"] = int(clamp(st["resolution"], 0, 2))
        st["fx"] = int(clamp(st["fx"], 0, 1))
        st["difficulty"] = int(clamp(st["difficulty"], 0, 2))
        if st.get("language") not in ("ko", "en", "ja", "zh", "es"):
            st["language"] = "ko"
        pg = self.data["progress"]
        pg["hearts"] = int(clamp(pg["hearts"], 1, 3))
        pg["shields"] = int(clamp(pg["shields"], 0, 3))
        ups = [int(clamp(v, 0, 3)) if isinstance(v, (int, float)) else 0 for v in pg["upgrades"]][:5]
        pg["upgrades"] = ups + [0] * (5 - len(ups))
        pg["rope_choices"] = [c for c in pg["rope_choices"] if c in ("hope", "courage", "overcome")][:3]
        pg["s5_deaths"] = int(clamp(pg["s5_deaths"], 0, 99))

    def save(self):
        try:
            tmp = self.path + ".tmp"
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(self.data, f, ensure_ascii=False, indent=2)
            os.replace(tmp, self.path)
        except OSError as e:
            print("[save] 저장 실패:", e)


# ----------------------------------------------------------------- 입력
K = pygame
KEYMAP = {
    "jump": (K.K_SPACE,),
    "dash": (K.K_z, K.K_x, K.K_RIGHT, K.K_LSHIFT, K.K_d),
    "confirm": (K.K_RETURN, K.K_KP_ENTER, K.K_SPACE, K.K_z),
    "back": (K.K_ESCAPE, K.K_AC_BACK),
    "up": (K.K_UP, K.K_w),
    "down": (K.K_DOWN, K.K_s),
    "left": (K.K_LEFT, K.K_a),
    "right": (K.K_RIGHT, K.K_d),
}


class Input:
    def __init__(self):
        self.just = set()
        self.held = set()
        self.click = None
        self.mouse = (0, 0)
        self.moved = False
        self.pad = None                     # touch.TouchPad (모바일 화면 버튼)

    def _finger_pos(self, e, display):
        return display.finger_to_internal(e.x, e.y)

    def handle(self, e, display):
        if e.type == pygame.FINGERDOWN:
            pos = self._finger_pos(e, display)
            acts = None
            if self.pad is not None:
                if not self.pad.seen:
                    self.pad.seen = True
                acts = self.pad.press(e.finger_id, pos)
            if acts:
                self.just.update(acts)
            else:
                self.click = pos
                self.mouse = pos
                self.moved = True
                self.just.add("confirm_click")
            return
        if e.type == pygame.FINGERMOTION:
            if self.pad is None or e.finger_id not in self.pad.hold:
                self.mouse = self._finger_pos(e, display)
                self.moved = True
            return
        if e.type == pygame.FINGERUP:
            if self.pad is not None:
                self.pad.release(e.finger_id)
            return
        if getattr(e, "touch", False) and e.type in (pygame.MOUSEBUTTONDOWN, pygame.MOUSEBUTTONUP, pygame.MOUSEMOTION):
            return                          # 손가락이 만든 가짜 마우스 이벤트는 위에서 이미 처리했다
        if e.type == pygame.KEYDOWN:
            if e.key == pygame.K_r:
                self.just.add("devkey")
            for act, keys in KEYMAP.items():
                if e.key in keys:
                    self.just.add(act)
        elif e.type == pygame.MOUSEBUTTONDOWN and e.button == 1:
            self.click = display.to_internal(e.pos)
            self.just.add("confirm_click")
        elif e.type == pygame.MOUSEMOTION:
            self.mouse = display.to_internal(e.pos)
            self.moved = True

    def poll_held(self):
        keys = pygame.key.get_pressed()
        self.held = {a for a, ks in KEYMAP.items() if any(keys[k] for k in ks)}

    def consume(self):
        self.just = set()
        self.click = None
        self.moved = False


# ----------------------------------------------------------------- 화면
class Display:
    RES_SCALE = [2, 3, 4]
    RES_LABEL = ["960×540", "1440×810", "1920×1080"]

    def __init__(self, save):
        self.save = save
        self.headless = os.environ.get("SDL_VIDEODRIVER") == "dummy"
        self.screen = None
        self.scale = 2
        self.ox = self.oy = 0
        self.tmp = None
        self.apply()

    def apply(self):
        st = self.save.settings
        try:
            dw, dh = pygame.display.get_desktop_sizes()[0]
        except Exception:
            dw, dh = 1920, 1080
        from touch import MOBILE
        self.gpu = False
        if MOBILE and not self.headless:
            # 모바일: 늘리기는 폰 GPU(SDL 렌더러)가 한다. 비율 유지, 화면 높이에 꽉 차게
            try:
                self.screen = pygame.display.set_mode((W, H), pygame.FULLSCREEN | pygame.SCALED, vsync=1)
            except Exception:
                self.screen = pygame.display.set_mode((W, H), pygame.FULLSCREEN | pygame.SCALED)
            self.gpu = True
            self.scale, self.ox, self.oy = 1, 0, 0
            self.tmp = None
            self.screen.fill((0, 0, 0))
            return
        if st["fullscreen"] and not self.headless:
            self.screen = pygame.display.set_mode((0, 0), pygame.FULLSCREEN)
        else:
            sc = self.RES_SCALE[st["resolution"]]
            if not self.headless:
                while sc > 1 and (W * sc > dw or H * sc > dh - 60):
                    sc -= 1
            self.screen = pygame.display.set_mode((W * sc, H * sc))
        sw, sh = self.screen.get_size()
        self.scale = max(1, min(sw // W, sh // H))
        self.ox = (sw - W * self.scale) // 2
        self.oy = (sh - H * self.scale) // 2
        self.tmp = pygame.Surface((W * self.scale, H * self.scale))
        self.screen.fill((0, 0, 0))
        pygame.display.set_caption("52Hz - LOST FREQUENCY")

    def to_internal(self, pos):
        return ((pos[0] - self.ox) // self.scale, (pos[1] - self.oy) // self.scale)

    def finger_to_internal(self, fx, fy):
        """손가락 좌표(창 기준 0~1)를 게임 내부 좌표로."""
        if self.gpu:
            try:
                ww, wh = pygame.display.get_window_size()
            except Exception:
                ww, wh = self.screen.get_size()
            s = min(ww / W, wh / H)
            ox, oy = (ww - W * s) / 2, (wh - H * s) / 2
            return (int((fx * ww - ox) / s), int((fy * wh - oy) / s))
        sw, sh = self.screen.get_size()
        return self.to_internal((fx * sw, fy * sh))

    def present(self, surf):
        if self.gpu:
            self.screen.blit(surf, (0, 0))
            pygame.display.flip()
            return
        pygame.transform.scale(surf, self.tmp.get_size(), self.tmp)   # 정수 배율, 최근접
        self.screen.blit(self.tmp, (self.ox, self.oy))
        pygame.display.flip()


def faded(img, a):
    """set_alpha() 없이 투명도만 낮춘 복사본 (일부 맥 빌드에서 픽셀 투명도 + set_alpha 가 깨지는 문제를 피한다)."""
    out = img.copy() if img.get_flags() & pygame.SRCALPHA else img.convert_alpha()
    out.fill((255, 255, 255, max(0, min(255, int(255 * a)))), special_flags=pygame.BLEND_RGBA_MULT)
    return out


# ----------------------------------------------------------------- 폰트
def find_font():
    local = os.path.join(BASE_DIR, "assets", "fonts")
    if os.path.isdir(local):
        for f in sorted(os.listdir(local)):
            if f.lower().endswith((".ttf", ".otf", ".ttc")):
                return os.path.join(local, f)
    names = ("malgungothic,malgun gothic,applegothic,applesdgothicneo,nanumgothic,nanumbarungothic,"
             "notosanscjkkr,notosanskr,notosanscjk,notosanscjkjp,notosanscjksc,dotum,gulim,"
             "baekmukgulim,unbatang,droidsansfallback,wenquanyi")
    try:
        p = pygame.font.match_font(names)
        if p:
            return p
    except Exception:
        pass
    for root in ("/system/fonts", "/usr/share/fonts", "/System/Library/Fonts", "C:/Windows/Fonts"):
        for dp, _, fs in os.walk(root):
            for f in fs:
                if "cjk" in f.lower() and f.lower().endswith((".ttc", ".otf", ".ttf")) and "sans" in f.lower():
                    return os.path.join(dp, f)
    return None


class Fonts:
    def __init__(self):
        path = find_font()

        def mk(size):
            try:
                if path:
                    return pygame.font.Font(path, size)
            except Exception:
                pass
            return pygame.font.Font(None, size + 6)
        self.path = path
        self.s, self.m, self.l, self.xl, self.title = mk(11), mk(13), mk(17), mk(30), mk(58)
        self._cache = {}
        self._size = {}
        self._wrap = {}

    def render(self, font, s, color, aa=True):
        s = tr(s)
        key = (id(font), s, color, aa)
        img = self._cache.get(key)
        if img is None:
            if len(self._cache) > 600:
                self._cache.clear()
            img = font.render(s, aa, color)
            self._cache[key] = img
        return img

    def text(self, surf, font, s, pos, color=(255, 255, 255), anchor="topleft", shadow=(0, 0, 0)):
        img = self.render(font, s, color)
        r = img.get_rect(**{anchor: (int(pos[0]), int(pos[1]))})
        if shadow:
            surf.blit(self.render(font, s, shadow), (r.x + 1, r.y + 1))
        surf.blit(img, r)
        return r

    def size(self, font, s):
        s = tr(s)
        key = (id(font), s)
        r = self._size.get(key)
        if r is None:
            if len(self._size) > 2000:
                self._size.clear()
            r = self._size[key] = font.size(s)
        return r

    def wrap(self, font, s, maxw):
        key = (id(font), tr(s), maxw)
        r = self._wrap.get(key)
        if r is None:
            if len(self._wrap) > 500:
                self._wrap.clear()
            r = self._wrap[key] = self._wrap_raw(font, s, maxw)
        return list(r)

    def _wrap_raw(self, font, s, maxw):
        s = tr(s)
        lines, cur = [], ""
        for ch in s:
            if ch == "\n":
                lines.append(cur)
                cur = ""
                continue
            if font.size(cur + ch)[0] > maxw:
                sp = cur.rfind(" ")
                if sp > 0 and ch != " ":
                    lines.append(cur[:sp])
                    cur = cur[sp + 1:] + ch
                else:
                    lines.append(cur)
                    cur = ch.lstrip()
            else:
                cur += ch
        lines.append(cur)
        return lines


# ----------------------------------------------------------------- 파티클/효과
class Particles:
    """가벼운 파티클 풀. 사망한 입자는 즉시 제거하고 상한을 둔다."""

    def __init__(self):
        self.items = []
        self.limit = 700
        self.scale = 1.0

    def add(self, x, y, vx, vy, life, color, size=1, kind="sq", grav=0.0, drag=0.0):
        if len(self.items) < self.limit:
            self.items.append([x, y, vx, vy, life, life, color, size, kind, grav, drag])

    def n(self, k):
        return max(1, int(k * self.scale)) if k > 0 else 0

    def splash(self, x, y, k=14, up=True, col=(210, 240, 255)):
        for _ in range(self.n(k)):
            a = random.uniform(-2.5, -0.6) if up else random.uniform(0.6, 2.5)
            sp = random.uniform(40, 130)
            self.add(x, y, math.cos(a) * sp, math.sin(a) * sp, random.uniform(0.4, 0.8), col,
                     random.choice((1, 1, 2)), "sq", 260)

    def bubbles(self, x, y, k=5, spread=8):
        for _ in range(self.n(k)):
            self.add(x + random.uniform(-spread, spread), y + random.uniform(-spread, spread),
                     random.uniform(-8, 8), random.uniform(-40, -15), random.uniform(0.8, 1.6),
                     (200, 240, 255), random.choice((1, 2, 2, 3)), "bub")

    def sparks(self, x, y, col=(255, 240, 180), k=10, speed=120):
        for _ in range(self.n(k)):
            a = random.uniform(0, math.tau)
            sp = random.uniform(speed * 0.3, speed)
            self.add(x, y, math.cos(a) * sp, math.sin(a) * sp, random.uniform(0.2, 0.5), col, 1, "sq", 0, 3)

    def explosion(self, x, y, r=40):
        for _ in range(self.n(34)):
            a = random.uniform(0, math.tau)
            sp = random.uniform(30, r * 3.2)
            c = random.choice(((255, 240, 150), (255, 170, 60), (255, 90, 40), (120, 60, 40)))
            self.add(x, y, math.cos(a) * sp, math.sin(a) * sp, random.uniform(0.3, 0.8), c,
                     random.choice((1, 2, 2, 3)), "sq", 0, 2.5)
        for _ in range(self.n(12)):          # 나무 파편
            a = random.uniform(0, math.tau)
            sp = random.uniform(60, 190)
            self.add(x, y, math.cos(a) * sp, math.sin(a) * sp - 40, random.uniform(0.6, 1.1),
                     random.choice(((140, 90, 50), (100, 64, 36))), 2, "sq", 220)
        self.bubbles(x, y, 10, r * 0.6)
        self.splash(x, y, 10, True)

    def update(self, dt):
        out = []
        for p in self.items:
            p[4] -= dt
            if p[4] <= 0:
                continue
            p[2] -= p[2] * p[10] * dt
            p[3] += p[9] * dt
            p[0] += p[2] * dt
            p[1] += p[3] * dt
            if p[8] == "bub":
                p[0] += math.sin(p[4] * 6 + p[1] * 0.1) * 0.25
            out.append(p)
        self.items = out

    def draw(self, surf, ox=0):
        for x, y, vx, vy, life, mx, col, size, kind, g, d in self.items:
            if kind == "bub":
                pygame.draw.circle(surf, col, (int(x) + ox, int(y)), size, 1)
            else:
                s = size if life > mx * 0.3 else max(1, size - 1)
                surf.fill(col, (int(x) + ox, int(y), s, s))


class FX:
    """화면 흔들림, 플래시, 링, 파티클을 한 곳에서 관리."""

    def __init__(self, game):
        self.g = game
        self.p = Particles()
        self.rings = []
        self.shake_t = self.shake_dur = self.shake_mag = 0.0
        self.flash_t = self.flash_dur = 0.0
        self.flash_col = (255, 255, 255)
        self.flash_alpha = 160
        self.apply_settings()

    def apply_settings(self):
        self.p.scale = 1.0 if self.g.save.settings["fx"] else 0.5

    def sfx(self, name, vol=1.0):
        self.g.audio.play(name, vol)

    def shake(self, mag, dur):
        if self.g.save.settings["shake"] and mag >= self.shake_mag * (self.shake_t / max(self.shake_dur, 0.001)):
            self.shake_mag, self.shake_t, self.shake_dur = mag, dur, dur

    def flash(self, col, dur, alpha=170):
        k = 1.0 if self.g.save.settings["fx"] else 0.45
        self.flash_col, self.flash_t, self.flash_dur = col, dur, dur
        self.flash_alpha = int(alpha * k)

    def ring(self, x, y, r0, r1, dur, col, width=2):
        if len(self.rings) < 30:
            self.rings.append([x, y, r0, r1, dur, 0.0, col, width])

    def offset(self):
        if self.shake_t <= 0:
            return 0, 0
        m = self.shake_mag * (self.shake_t / self.shake_dur)
        return int(random.uniform(-m, m)), int(random.uniform(-m, m))

    def update(self, dt):
        self.p.update(dt)
        self.shake_t = max(0.0, self.shake_t - dt)
        if self.shake_t == 0:
            self.shake_mag = 0
        self.flash_t = max(0.0, self.flash_t - dt)
        for r in self.rings:
            r[5] += dt
        self.rings = [r for r in self.rings if r[5] < r[4]]

    def draw_rings(self, surf):
        for x, y, r0, r1, dur, t, col, w in self.rings:
            k = t / dur
            pygame.draw.circle(surf, col, (int(x), int(y)), int(lerp(r0, r1, ease_out(k))), max(1, int(w * (1 - k)) + 1))

    def draw_flash(self, surf):
        if self.flash_t > 0:
            ov = pygame.Surface((W, H))
            ov.fill(self.flash_col)
            ov.set_alpha(int(self.flash_alpha * self.flash_t / self.flash_dur))
            surf.blit(ov, (0, 0))
