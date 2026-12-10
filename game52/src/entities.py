"""entities.py - 플레이어, 장애물, 크라켄, 아티팩트, 월드(충돌 판정/그리기)"""
import math
import random

import pygame

import art as artmod
from data import PEARLS, PEARL_GOALS, MAX_SHIELD
from core import W, H, SURF_Y, LANE_Y, FLOOR_Y, clamp, lerp, ease_out, ease_in_out, lerp_col

DASH_T = 0.32
DASH_CD = 2.2
LANE_MID, LANE_LOW = LANE_Y, 204   # 바다 중간 / 바다 아래 헤엄 레인
LANE_CD = 0.5          # 레인 이동 재사용 대기시간
BREATH_DRAIN = 1 / 14  # 물속에서 초당 줄어드는 숨 (14초)
BREATH_FILL = 3.0      # 수면 위에서 초당 차오르는 숨
BOOM_R = 38


class Player:
    X = 96

    def __init__(self, art, fx):
        self.art, self.fx = art, fx
        self.cache = {}
        self.god = False
        self.ignore_hit = False                  # 개발자 옵션: 충돌 피해 완전 무시
        self.on_hurt = None
        self.reset()

    def reset(self, hearts=3):
        self.x, self.y, self.vy = self.X, float(LANE_MID), 0.0
        self.dx = 0.0
        self.state = "swim"          # swim / jump / dash / dead
        self.lane = LANE_MID         # 목표 레인 (바다 중간 / 바다 아래)
        self.hearts = hearts
        self.invuln = self.dash_cd = self.dash_t = self.lane_cd = self.hurt_flash = 0.0
        self.breath, self.breath_on, self.drowned, self.warn_t = 1.0, True, False, 0.0
        self.drain = BREATH_DRAIN
        self.dash_len = DASH_T
        self.lane_cd_max, self.dash_cd_max = LANE_CD, DASH_CD      # 아티팩트 능력으로 줄어든다
        self.shield, self.overflow = 0, False                       # 방어막 / 체력 초과 회복 시 방어막 전환
        self.shield_flash_slot, self.shield_flash_t = -1, 0.0       # 방패가 깨져 하트로 돌아오는 연출
        self.anim = 0.0
        self.tilt = 0.0
        self.trail = []
        self.trail_t = 0.0
        self.control = True
        self.mood = None
        self.shown_hearts = float(hearts)

    @property
    def cx(self):
        return self.x + self.dx

    @property
    def rect(self):
        w = 56 if self.state == "dash" else 30
        h = 20 if self.state == "dash" else 12
        return pygame.Rect(int(self.cx - w / 2), int(self.y - h / 2), w, h)

    @property
    def dead(self):
        return self.state == "dead"

    @property
    def dash_ready(self):
        return clamp(1 - self.dash_cd / self.dash_cd_max, 0, 1)

    @property
    def lane_ready(self):
        return clamp(1 - self.lane_cd / self.lane_cd_max, 0, 1)

    def hurt(self, n=1, force=False):
        if self.dead or self.ignore_hit or self.god and not force:
            return False
        if not force and (self.invuln > 0 or self.state in ("dash", "carried")):
            return False
        if self.shield > 0:                      # 방어막이 대신 맞는다
            self.shield -= 1
            self.shield_flash_slot, self.shield_flash_t = self.shield, 0.4     # 그 자리의 방패가 하트로 돌아온다
            self.invuln = 1.4
            self.fx.shake(3, 0.2)
            self.fx.flash((90, 170, 255), 0.25, 110)
            self.fx.sfx("hit", 0.6)
            self.fx.ring(self.cx, self.y, 6, 34, 0.4, (130, 200, 255), 3)
            self.fx.p.sparks(self.cx, self.y, (130, 200, 255), 14, 110)
            if self.on_hurt:
                self.on_hurt()
            return True
        self.hearts -= n
        self.invuln, self.hurt_flash = 1.4, 0.4
        self.fx.shake(5, 0.3)
        self.fx.flash((255, 40, 40), 0.3, 120)
        self.fx.sfx("hit")
        self.fx.p.sparks(self.cx, self.y, (255, 90, 90), 12, 100)
        if self.on_hurt:
            self.on_hurt()
        if self.hearts <= 0:
            self.hearts = 0
            self.state, self.vy = "dead", -90.0
        return True

    def heal(self, n=1):
        """'heal'(체력 회복) / 'shield'(초과 회복이 방어막이 됨) / None(효과 없음)"""
        if self.dead:
            return None
        if self.hearts < 3:
            self.hearts = min(3, self.hearts + n)
            self.fx.sfx("heal")
            self.fx.ring(self.cx, self.y, 6, 40, 0.5, (130, 255, 170), 2)
            self.fx.p.sparks(self.cx, self.y, (150, 255, 190), 16, 90)
            return "heal"
        if self.overflow and self.shield < MAX_SHIELD:
            self.shield += 1
            self.fx.sfx("heal")
            self.fx.ring(self.cx, self.y, 6, 40, 0.5, (130, 200, 255), 2)
            self.fx.p.sparks(self.cx, self.y, (150, 210, 255), 16, 90)
            return "shield"
        return None

    def update(self, dt, jump=False, up=False, down=False, dash=False):
        fx = self.fx
        self.anim += dt * (16 if self.state == "dash" else 9)
        self.invuln = max(0.0, self.invuln - dt)
        self.dash_cd = max(0.0, self.dash_cd - dt)
        self.lane_cd = max(0.0, self.lane_cd - dt)
        self.hurt_flash = max(0.0, self.hurt_flash - dt)
        self.shield_flash_t = max(0.0, self.shield_flash_t - dt)
        self.shown_hearts += (self.hearts - self.shown_hearts) * min(1, dt * 6)
        prev = self.y
        if self.state == "dead":
            self.vy += 260 * dt
            self.y = min(FLOOR_Y - 6, self.y + self.vy * dt)
            self.dx *= 0.9
            return
        if not self.control:
            jump = up = down = dash = False
        if up and self.lane == LANE_MID and self.state == "swim":
            jump = True                      # 바다 중간에서 ↑ = 점프
        if dash and self.dash_cd <= 0 and self.state != "dash":
            self.state, self.dash_t, self.vy = "dash", 0.0, 0.0
            self.dash_cd = self.dash_cd_max
            fx.sfx("dash")
            fx.shake(3, 0.15)
            fx.ring(self.cx + 20, self.y, 6, 34, 0.3, (220, 245, 255), 2)
            fx.p.splash(self.cx, self.y, 8, True, (200, 235, 255))
        if self.state == "dash":
            self.dash_t += dt
            k = self.dash_t / self.dash_len
            self.dx = 90 * math.sin(math.pi * min(k, 1.0))
            self.trail_t -= dt
            if self.trail_t <= 0:
                self.trail_t = 0.03
                self.trail.append([self.cx, self.y, 0.22, int(self.anim) % 8])
            fx.p.add(self.cx - 18, self.y + random.uniform(-6, 6), -120, random.uniform(-15, 15), 0.3, (220, 245, 255), 1, "sq")
            fx.p.bubbles(self.cx - 16, self.y, 1, 4)
            if self.dash_t >= self.dash_len:
                self.dx = 0.0
                self.state = "jump" if self.y < self.lane - 4 else "swim"
        else:
            if self.state == "swim" and self.lane_cd <= 0:
                if down and self.lane == LANE_MID:
                    self.lane, self.lane_cd = LANE_LOW, self.lane_cd_max
                    fx.sfx("dive", 0.7)
                    fx.p.bubbles(self.cx, self.y, 5, 8)
                elif up and self.lane == LANE_LOW:
                    self.lane, self.lane_cd = LANE_MID, self.lane_cd_max
                    fx.sfx("dive", 0.7)
                    fx.p.bubbles(self.cx, self.y, 5, 8)
            if jump and self.state == "swim":
                self.vy = -380.0 if self.lane == LANE_MID else -500.0
                self.state = "jump"
                fx.sfx("jump")
            if self.state == "swim":
                dy = self.lane - self.y
                step = min(abs(dy), 380 * dt)
                move = step if dy > 0 else -step
                self.y += move
                self.tilt = clamp(-(move / dt) * 0.07, -32, 32) if dt > 0 else 0.0
                if random.random() < dt * 20 and step > 0:
                    fx.p.bubbles(self.cx - 12, self.y, 1, 3)
            elif self.state == "jump":
                self.tilt = 0.0
                self.vy += 900 * dt
                self.y += self.vy * dt
                if self.y >= self.lane and self.vy > 0:
                    self.y, self.vy, self.state = float(self.lane), 0.0, "swim"
        if prev >= SURF_Y > self.y:                    # 물 밖으로
            fx.p.splash(self.cx, SURF_Y, 12, True)
            fx.sfx("splash", 0.7)
        elif prev < SURF_Y <= self.y:                  # 입수 (착지 물방울)
            fx.p.splash(self.cx, SURF_Y, 18, True)
            fx.p.bubbles(self.cx, SURF_Y + 6, 6, 8)
            fx.ring(self.cx, SURF_Y, 4, 26, 0.35, (230, 250, 255), 1)
            fx.sfx("splash")
            fx.shake(1.5, 0.1)
        # 숨 게이지: 물속에서는 줄고, 수면 위로 뛰어오르면 차오른다
        if self.y < SURF_Y - 6:
            if self.breath < 0.95 and prev >= SURF_Y - 6:
                fx.sfx("heal", 0.4)
                fx.p.bubbles(self.cx + 18, self.y, 5, 4)
            self.breath = min(1.0, self.breath + BREATH_FILL * dt)
        elif self.breath_on and not self.god:
            self.breath -= self.drain * dt
            if self.breath < 0.3:
                self.warn_t -= dt
                if self.warn_t <= 0:
                    self.warn_t = 0.9
                    fx.sfx("warn", 0.5)
                if random.random() < dt * 10:
                    fx.p.bubbles(self.cx + 18, self.y - 2, 1, 3)
            if self.breath <= 0:
                self.breath, self.drowned, self.hearts = 0.0, True, 0
                self.state, self.vy = "dead", -30.0
                fx.shake(8, 0.4)
                fx.flash((0, 0, 40), 0.6, 220)
                fx.sfx("hit")
        for tr in self.trail:
            tr[2] -= dt
        self.trail = [t for t in self.trail if t[2] > 0]

    def _img(self, mood, frame, ang):
        key = (mood, frame, int(ang // 6))
        img = self.cache.get(key)
        if img is None:
            img = self.art.dolphin[mood][frame]
            if ang:
                img = pygame.transform.rotate(img, ang)
            self.cache[key] = img
        return img

    def draw(self, surf, t):
        if self.invuln > 0 and self.state != "dead" and int(self.invuln * 14) % 2 == 0:
            return
        mood = self.mood or ("hit" if self.hurt_flash > 0 or self.dead else "dash" if self.state == "dash" else "swim")
        fr = int(self.anim) % 8
        if self.state == "jump":
            ang = clamp(-self.vy * 0.11, -48, 52)
        elif self.state == "dash":
            ang = 0
        else:
            ang = self.tilt + math.sin(t * 3) * 3
        for tx, ty, life, f in self.trail:
            im = self._img("dash", f, 0).copy()
            im.set_alpha(int(150 * life / 0.22))
            surf.blit(im, im.get_rect(center=(int(tx), int(ty))))
        img = self._img(mood, fr, int(ang))
        if self.dead:
            img = pygame.transform.flip(img, False, True)
        bob = math.sin(t * 3) * 1.5 if self.state == "swim" else 0
        surf.blit(img, img.get_rect(center=(int(self.cx), int(self.y + bob))))


# ------------------------------------------------------------------ 장애물
class Harpoon:
    def __init__(self, x, y, speed, heal=False):
        self.x, self.y, self.speed, self.heal = float(x), float(y), speed, heal
        self.t = random.random()
        self.alive = True
        self.passed = False
        self.trail_t = 0.0

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 20), int(self.y - 4), 40, 8)

    def update(self, dt, w):
        self.x -= self.speed * dt
        self.t += dt
        self.trail_t -= dt
        if self.trail_t <= 0 and self.x < W:
            self.trail_t = 0.025
            col = (150, 255, 190) if self.heal else (200, 230, 255)
            w.fx.p.add(self.x + 22, self.y + random.uniform(-2, 2), 40, 0, 0.25, col, 1, "sq")
        if self.x < -60:
            self.alive = False

    def draw(self, surf, art):
        img = art.harpoon[self.heal][int(self.t * 12) % 4]
        surf.blit(img, (int(self.x) - 23, int(self.y) - 6))


class Tornado:
    def __init__(self, x):
        self.x, self.y = float(x), 172.0
        self.t = random.random() * 3
        self.alive = True
        self.passed = False
        self.hit = False

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 14), 112, 28, 124)

    def update(self, dt, w):
        self.x -= w.speed * dt
        self.t += dt
        if random.random() < dt * 20 and -20 < self.x < W + 20:
            a = random.uniform(0, math.tau)
            yy = random.uniform(114, 230)
            w.fx.p.add(self.x + math.cos(a) * (6 + (yy - 112) * .13), yy, w.speed * -0.2, 0, 0.5, (210, 240, 255), 1, "sq")
        if self.x < -60:
            self.alive = False

    def draw(self, surf, art):
        img = art.tornado[int(self.t * 12) % 6]
        surf.blit(img, (int(self.x) - 23, 108))


class Jellyfish:
    """해파리: 위아래로 출렁이며 다가온다"""
    spark = (255, 160, 230)

    def __init__(self, x, base, amp):
        self.x, self.base, self.amp = float(x), float(base), float(amp)
        self.y = self.base
        self.t = random.random() * 6
        self.alive, self.passed, self.hit = True, False, False

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 10), int(self.y - 11), 20, 24)

    def update(self, dt, w):
        self.t += dt
        self.x -= w.speed * 0.9 * dt
        self.y = self.base + math.sin(self.t * 2.2) * self.amp
        if self.x < -40:
            self.alive = False

    def draw(self, surf, art):
        x, y = int(self.x), int(self.y)
        pulse = math.sin(self.t * 6) * 2
        glow = artmod.S(44, 44)
        pygame.draw.circle(glow, (255, 140, 230, 50), (22, 22), 20)
        surf.blit(glow, (x - 22, y - 20))
        for k in range(4):
            pts = [(x - 7 + k * 5 + math.sin(self.t * 5 + k + j) * 2, y + 2 + j * 4) for j in range(5)]
            pygame.draw.lines(surf, (255, 190, 240), False, pts, 1)
        pygame.draw.ellipse(surf, (255, 150, 220), (x - 12, y - 12, 24, int(15 + pulse)))
        pygame.draw.ellipse(surf, (255, 215, 245), (x - 8, y - 10, 9, 5))
        pygame.draw.ellipse(surf, (150, 60, 140), (x - 12, y - 12, 24, int(15 + pulse)), 1)


class Urchin:
    """성게: 바다 바닥에 있어서 잠수하면 맞는다"""
    spark = (200, 120, 255)

    def __init__(self, x):
        self.x, self.y = float(x), 218.0
        self.t = random.random() * 3
        self.alive, self.passed, self.hit = True, False, False

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 12), int(self.y - 12), 24, 24)

    def update(self, dt, w):
        self.t += dt
        self.x -= w.speed * dt
        if self.x < -40:
            self.alive = False

    def draw(self, surf, art):
        x, y = int(self.x), int(self.y)
        for k in range(14):
            a = k / 14 * math.tau + math.sin(self.t * 2) * 0.05
            pygame.draw.line(surf, (190, 120, 255), (x, y), (x + math.cos(a) * 14, y + math.sin(a) * 14), 2)
        pygame.draw.circle(surf, (70, 30, 120), (x, y), 8)
        pygame.draw.circle(surf, (130, 80, 190), (x - 2, y - 2), 3)
        pygame.draw.circle(surf, (255, 90, 120), (x + 3, y + 1), 1)


class Puffer:
    """복어: 가까워지면 몸이 부풀어 오른다"""
    spark = (255, 220, 120)

    def __init__(self, x, y):
        self.x, self.y, self.base = float(x), float(y), float(y)
        self.t = random.random() * 3
        self.k = 0.0
        self.alive, self.passed, self.hit = True, False, False

    @property
    def r(self):
        return 8 + 11 * self.k

    @property
    def rect(self):
        r = int(self.r)
        return pygame.Rect(int(self.x - r), int(self.y - r), r * 2, r * 2)

    def update(self, dt, w):
        self.t += dt
        self.x -= w.speed * 0.95 * dt
        self.y = self.base + math.sin(self.t * 3) * 4
        if self.x < 340:
            self.k = min(1.0, self.k + dt * 3)

    def draw(self, surf, art):
        x, y, r = int(self.x), int(self.y), int(self.r)
        if self.k > 0.3:
            for k in range(12):
                a = k / 12 * math.tau
                pygame.draw.line(surf, (255, 240, 170), (x + math.cos(a) * r, y + math.sin(a) * r), (x + math.cos(a) * (r + 5), y + math.sin(a) * (r + 5)))
        pygame.draw.polygon(surf, (230, 150, 60), [(x + r - 2, y), (x + r + 7, y - 5 - int(math.sin(self.t * 10) * 2)), (x + r + 7, y + 5)])
        pygame.draw.circle(surf, (255, 200, 90), (x, y), r)
        pygame.draw.circle(surf, (255, 240, 190), (x, y + r // 3), max(2, r - 4), 0) if False else None
        pygame.draw.ellipse(surf, (255, 245, 200), (x - r // 2, y + r // 4, r, r // 2))
        pygame.draw.circle(surf, (20, 10, 10), (x - r // 2, y - r // 4), 2)
        pygame.draw.line(surf, (160, 80, 30), (x - r + 2, y + 2), (x - r // 2, y + 4))


class Shark:
    """상어: 경고 표시 후 빠르게 돌진해 온다"""
    spark = (255, 120, 120)

    def __init__(self, y, warn=0.9):
        self.x, self.y = float(W + 70), float(y)
        self.warn, self.t = warn, 0.0
        self.alive, self.passed, self.hit = True, False, False

    @property
    def deadly(self):
        return self.t >= self.warn

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 38), int(self.y - 9), 70, 18)

    def update(self, dt, w):
        self.t += dt
        if self.deadly:
            if self.t - dt < self.warn:
                w.fx.sfx("boss", 0.6)
            self.x -= 560 * dt
            if int(self.t * 30) % 2 == 0:
                w.fx.p.add(self.x + 40, self.y + random.uniform(-6, 6), 40, 0, 0.3, (200, 230, 255), 1, "sq")
        if self.x < -90:
            self.alive = False

    def draw(self, surf, art):
        if not self.deadly:
            if int(self.t * 10) % 2 == 0:
                bar = artmod.S(W, 24)
                bar.fill((255, 50, 50, 60))
                surf.blit(bar, (0, int(self.y) - 12))
                pygame.draw.polygon(surf, (255, 70, 70), [(W - 22, int(self.y) - 12), (W - 6, int(self.y) + 10), (W - 38, int(self.y) + 10)])
                surf.fill((255, 255, 255), (W - 23, int(self.y) - 4, 3, 8))
                surf.fill((255, 255, 255), (W - 23, int(self.y) + 6, 3, 2))
        else:
            surf.blit(art.shark, (int(self.x) - 42, int(self.y) - 20))


class Anchor:
    """닻: 하늘에서 떨어져 바닥에 박힌다. 잠수하면 맞는다"""
    spark = (200, 200, 220)

    def __init__(self, x):
        self.x, self.y, self.vy = float(x), -30.0, 0.0
        self.landed = False
        self.alive, self.passed, self.hit = True, False, False

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 12), int(self.y - 16), 24, 32)

    def update(self, dt, w):
        self.x -= w.speed * dt
        if not self.landed:
            self.vy += 700 * dt
            self.y += self.vy * dt
            if self.y >= 214:
                self.y, self.landed = 214.0, True
                w.fx.p.splash(self.x, self.y + 14, 10, True, (230, 215, 160))
                w.fx.shake(3, 0.2)
        if self.x < -40:
            self.alive = False

    def draw(self, surf, art):
        x, y = int(self.x), int(self.y)
        if not self.landed:
            pygame.draw.line(surf, (110, 114, 130), (x, 0), (x, y - 14), 2)
        c, d = (150, 156, 178), (80, 84, 104)
        pygame.draw.circle(surf, c, (x, y - 12), 4, 2)
        pygame.draw.rect(surf, c, (x - 2, y - 10, 4, 24))
        pygame.draw.rect(surf, c, (x - 8, y - 6, 16, 3))
        pygame.draw.arc(surf, c, (x - 13, y - 4, 26, 22), math.pi, math.tau, 3)
        pygame.draw.polygon(surf, d, [(x - 15, y + 6), (x - 9, y + 4), (x - 12, y - 1)])
        pygame.draw.polygon(surf, d, [(x + 15, y + 6), (x + 9, y + 4), (x + 12, y - 1)])


class Mine:
    """기뢰: 바다 중간에 떠 있다"""
    spark = (255, 180, 90)

    def __init__(self, x, y=150):
        self.x, self.y = float(x), float(y)
        self.t = random.random() * 3
        self.alive, self.passed, self.hit = True, False, False

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 11), int(self.y - 11), 22, 22)

    def update(self, dt, w):
        self.t += dt
        self.x -= w.speed * dt
        if self.x < -40:
            self.alive = False

    def draw(self, surf, art):
        x, y = int(self.x), int(self.y) + int(math.sin(self.t * 2) * 2)
        for cy in range(y + 12, FLOOR_Y + 2, 6):
            surf.fill((92, 98, 112), (x - 1, cy, 2, 3))
        for k in range(8):
            a = k / 8 * math.tau + math.pi / 8
            pygame.draw.line(surf, (150, 156, 176), (x, y), (x + math.cos(a) * 14, y + math.sin(a) * 14), 3)
        pygame.draw.circle(surf, (34, 38, 52), (x, y), 11)
        pygame.draw.circle(surf, (72, 78, 98), (x, y), 9)
        pygame.draw.circle(surf, (130, 138, 160), (x - 3, y - 3), 2)
        if int(self.t * 3) % 2 == 0:
            pygame.draw.circle(surf, (255, 60, 50), (x, y), 3)


class Net:
    """그물: 수면에서 늘어져 바다 중간을 막는다. 아래로 내려가거나 점프로 넘는다"""
    spark = (200, 210, 150)

    def __init__(self, x):
        self.x, self.y = float(x), 140.0
        self.t = random.random() * 3
        self.alive, self.passed, self.hit = True, False, False

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 14), 102, 28, 78)

    def update(self, dt, w):
        self.t += dt
        self.x -= w.speed * dt
        if self.x < -40:
            self.alive = False

    def draw(self, surf, art):
        x = int(self.x)
        sway = int(math.sin(self.t * 2) * 2)
        for gy in range(104, 182, 8):
            pygame.draw.line(surf, (200, 210, 160), (x - 14 + sway * (gy - 100) // 80, gy), (x + 14 + sway * (gy - 100) // 80, gy))
        for gx in (-14, -7, 0, 7, 14):
            pygame.draw.line(surf, (200, 210, 160), (x + gx, 102), (x + gx + sway, 180))
        pygame.draw.line(surf, (120, 80, 50), (x - 15, 101), (x + 15, 101), 2)
        for bx in (-12, 0, 12):
            pygame.draw.circle(surf, (255, 120, 80), (x + bx, 100), 3)


class Gull:
    """갈매기: 수면 위를 낮게 날아서 점프한 돌고래를 노린다"""
    spark = (255, 255, 255)

    def __init__(self, x):
        self.x = float(x)
        self.base = 68 + random.randint(-2, 10)      # 점프 정점(약 y=70) 높이를 항상 지나간다
        self.y = float(self.base)
        self.t = random.random() * 3
        self.alive, self.passed, self.hit = True, False, False

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 13), int(self.y - 7), 26, 14)

    def update(self, dt, w):
        self.t += dt
        self.x -= (w.speed + 70) * dt
        self.y = self.base + math.sin(self.t * 4) * 4
        if self.x < -40:
            self.alive = False

    def draw(self, surf, art):
        x, y = int(self.x), int(self.y)
        wing = int(math.sin(self.t * 14) * 8)
        pygame.draw.ellipse(surf, (245, 245, 250), (x - 9, y - 3, 18, 8))
        pygame.draw.polygon(surf, (225, 228, 240), [(x - 2, y - 2), (x + 3, y - 2), (x, y - 12 - wing)])
        pygame.draw.polygon(surf, (200, 204, 222), [(x - 2, y + 2), (x + 3, y + 2), (x, y + 8 + wing // 2)])
        pygame.draw.polygon(surf, (255, 170, 60), [(x - 9, y - 1), (x - 15, y + 1), (x - 9, y + 2)])
        surf.fill((20, 20, 30), (x - 6, y - 2, 1, 1))


class ElectricEel:
    """전기뱀장어: 화면 끝에서 모습을 드러낸 뒤, 한 레인을 전기를 뿜으며 가로지른다"""
    LANES = {"mid": 150, "low": 208}
    spark = (255, 240, 120)

    def __init__(self, band, warn=1.0):
        self.band = band
        self.x, self.y = float(W - 24), float(self.LANES[band])
        self.warn, self.t = warn, 0.0
        self.alive, self.passed, self.hit = True, False, False
        self.fired = False

    @property
    def deadly(self):
        return self.t >= self.warn

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 72), int(self.y - 15), 144, 30)

    def update(self, dt, w):
        self.t += dt
        if self.deadly:
            if not self.fired:
                self.fired = True
                w.fx.sfx("glitch", 0.8)
                w.fx.shake(3, 0.3)
            self.x -= 950 * dt
            if random.random() < 0.8:
                w.fx.p.add(self.x + random.uniform(-70, 70), self.y + random.uniform(-14, 14), 0, 0, 0.2, (255, 240, 130), 1, "sq")
            if self.x < -100:
                self.alive = False

    def draw(self, surf, art):
        x, y = int(self.x), int(self.y)
        act = self.deadly
        if not act and int(self.t * 8) % 2 == 0:     # 경고: 레인 표시와 느낌표
            for dy in (-17, 17):
                pygame.draw.line(surf, (255, 235, 90), (0, y + dy), (W, y + dy))
            pygame.draw.polygon(surf, (255, 235, 90), [(W - 70, y - 14), (W - 54, y + 10), (W - 86, y + 10)])
            surf.fill((30, 20, 0), (W - 71, y - 6, 3, 8))
            surf.fill((30, 20, 0), (W - 71, y + 4, 3, 3))
        amp = 7 if act else 3
        spd = 16 if act else 7
        if act:
            glow = artmod.S(190, 54)
            pygame.draw.ellipse(glow, (255, 240, 120, 60), (0, 0, 190, 54))
            pygame.draw.ellipse(glow, (255, 255, 200, 70), (25, 12, 140, 30))
            surf.blit(glow, (x - 95, y - 27))
        n = 24
        for i in range(n - 1, -1, -1):          # 꼬리부터 머리까지
            px = x - 66 + i * 5.8
            py = y + math.sin(self.t * spd - i * 0.5) * amp
            r = 8 - i * 0.2
            pygame.draw.circle(surf, (58, 78, 52) if i % 2 else (72, 96, 62), (int(px), int(py)), max(2, int(r)))
            pygame.draw.circle(surf, (225, 205, 100), (int(px), int(py + r * 0.45)), max(1, int(r * 0.4)))
        hx, hy = x - 68, y + math.sin(self.t * spd) * amp
        pygame.draw.circle(surf, (80, 106, 66), (int(hx), int(hy)), 10)
        pygame.draw.circle(surf, (255, 235, 90), (int(hx - 3), int(hy - 3)), 3)
        surf.fill((20, 10, 0), (int(hx - 4), int(hy - 3), 1, 2))
        pygame.draw.line(surf, (30, 20, 20), (int(hx - 9), int(hy + 3)), (int(hx - 3), int(hy + 4)))
        if act:       # 몸 주변에 튀는 전기
            for _ in range(5):
                bx = x + random.randint(-70, 70)
                pts = [(bx, y + random.randint(-12, 12))]
                for _ in range(3):
                    pts.append((pts[-1][0] + random.randint(-8, 8), pts[-1][1] + random.randint(-9, 9)))
                pygame.draw.lines(surf, (255, 255, 210), False, pts, 1)
        elif int(self.t * 12) % 3 == 0:
            surf.fill((255, 240, 130), (x + random.randint(-60, 60), y + random.randint(-14, 14), 2, 2))


class Barrel:
    """화약통: 빨갛게 점멸 → 폭발. 돌진으로 날려 보낼 수 있다."""

    def __init__(self, x, y, vx, t_explode=2.0, blink=1.1, floating=False, fuse=True, target_y=None, bob=False):
        self.x, self.y, self.base_y = float(x), float(y), float(y)
        self.vx, self.floating, self.fuse = vx, floating, fuse
        self.blink_dur = blink
        self.t_blink = max(0.05, t_explode - blink)
        self.target_y = target_y
        self.bob = bob
        self.age = 0.0
        self.state = "drift"       # drift / blink / launched / done
        self.blink_t = 0.0
        self.alive = True
        self.exploded = False

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 11), int(self.y - 13), 22, 26)

    def launch(self, w):
        self.state = "launched"
        w.fx.sfx("dash", 0.6)
        w.fx.p.sparks(self.x, self.y, (255, 240, 200), 10, 120)

    def explode(self, w, harmless=False):
        if self.exploded:
            return
        self.exploded, self.alive = True, False
        fx = w.fx
        fx.p.explosion(self.x, self.y, BOOM_R)
        fx.ring(self.x, self.y, 6, BOOM_R, 0.35, (255, 220, 120), 3)
        fx.ring(self.x, self.y, 4, BOOM_R + 14, 0.5, (255, 255, 255), 1)
        fx.sfx("explosion")
        fx.shake(7, 0.35)
        fx.flash((255, 200, 120), 0.18, 90)
        p = w.player
        if not harmless and not p.dead:
            if math.hypot(p.cx - self.x, p.y - self.y) < BOOM_R + 4:
                p.hurt(1)

    def update(self, dt, w):
        self.age += dt
        if self.state == "launched":
            self.x += 470 * dt
            w.fx.p.add(self.x - 10, self.y, -50, random.uniform(-10, 10), 0.3, (255, 200, 120), 1, "sq")
            if w.boss and w.boss.alive_hit and self.rect.colliderect(w.boss.rect):
                self.explode(w, harmless=True)
                w.boss.hurt(w)
            elif self.x > W + 30:
                self.alive = False
            return
        self.x -= self.vx * dt
        if self.target_y is not None:
            self.y = lerp(self.base_y, self.target_y, ease_out(self.age / 0.8))
        if self.bob:
            self.y = (self.target_y if self.target_y is not None else self.base_y) + math.sin(self.age * 2.4) * 4
        if self.fuse:
            if self.state == "drift" and self.age >= self.t_blink:
                self.state, self.blink_t = "blink", 0.0
                w.fx.sfx("warn")
            elif self.state == "blink":
                self.blink_t += dt
                if self.blink_t >= self.blink_dur:
                    self.explode(w)
        if self.x < -40:
            self.alive = False

    def draw(self, surf, art):
        red = False
        if self.state == "blink":
            k = self.blink_t / self.blink_dur
            period = lerp(0.36, 0.07, k)
            red = (self.blink_t % period) < period / 2
            if red or k > 0.85:
                c = art.danger_circle(BOOM_R)
                surf.blit(c, (int(self.x) - BOOM_R - 1, int(self.y) - BOOM_R - 1))
        surf.blit(art.barrel[1 if red else 0], (int(self.x) - 13, int(self.y) - 15))


class TentacleStrike:
    BANDS = {"high": (48, 108), "mid": (134, 166), "low": (204, 244)}

    def __init__(self, band, warn=0.95):
        self.band = band
        self.y0, self.y1 = self.BANDS[band]
        self.warn = warn
        self.t = 0.0
        self.x = float(W + 30)
        self.alive = True
        self.hit = False
        self.sfx_done = False

    @property
    def sweeping(self):
        return self.t >= self.warn

    @property
    def rect(self):
        return pygame.Rect(int(self.x), self.y0, 150, self.y1 - self.y0)

    def update(self, dt, w):
        self.t += dt
        if self.sweeping:
            if not self.sfx_done:
                self.sfx_done = True
                w.fx.sfx("boss")
                w.fx.shake(5, 0.3)
            self.x -= 820 * dt
            if self.x < -170:
                self.alive = False

    def draw(self, surf, art):
        if not self.sweeping:
            if int(self.t * 12) % 2 == 0:
                ov = artmod.S(W, self.y1 - self.y0)
                ov.fill((255, 40, 40, 70))
                surf.blit(ov, (0, self.y0))
                pygame.draw.line(surf, (255, 90, 90), (0, self.y0), (W, self.y0))
                pygame.draw.line(surf, (255, 90, 90), (0, self.y1), (W, self.y1))
        else:
            mid = (self.y0 + self.y1) // 2
            th = (self.y1 - self.y0) // 2 - 2
            for px in range(int(self.x), min(W + 40, int(self.x) + 400), 5):
                k = (px - self.x) / 400
                r = int(clamp(th * (0.35 + k * 1.6), 3, th))
                yy = mid + math.sin((px - self.x) * 0.07 - self.t * 22) * 5
                col = (176, 118, 80) if (px // 5) % 2 else (126, 80, 54)
                pygame.draw.circle(surf, col, (px, int(yy)), r)
                if (px // 5) % 3 == 0:
                    pygame.draw.circle(surf, (240, 215, 170), (px, int(yy + r * 0.5)), 1)


class ErrorObj:
    """???: 작은 검정 오류 물체"""

    def __init__(self, x, y):
        self.x, self.y = float(x), float(y)
        self.t = 0.0
        self.alive = True

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 9), int(self.y - 9), 18, 18)

    def update(self, dt, w):
        self.t += dt
        self.x -= w.speed * dt
        if random.random() < dt * 3:
            self.x += random.choice((-3, 3))
        if self.x < -30:
            self.alive = False

    def draw(self, surf, art):
        img = art.error[int(self.t * 18) % 6]
        surf.blit(img, (int(self.x) - 8 + random.choice((0, 0, 0, 2, -2)), int(self.y) - 8))
        if int(self.t * 10) % 7 == 0:
            surf.fill((255, 0, 60), (int(self.x) - 14, int(self.y) + random.randint(-6, 6), 28, 1))


class Pearl:
    """진주: 모으면 점수와 Hz 게이지가 찬다. 스테이지마다 색과 의미가 다르다"""

    def __init__(self, x, y, style=None, value=0):
        self.x, self.y = float(x), float(y)
        self.value = value                 # 이 진주를 먹으면 오르는 점수 (스테이지 합계 5200)
        self.style = style or PEARLS[1]
        self.t = random.random() * 6
        self.alive = True

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 7), int(self.y - 7), 14, 14)

    def update(self, dt, w):
        self.t += dt
        self.x -= w.speed * dt
        p = w.player
        dx, dy = p.cx - self.x, p.y - self.y
        d = math.hypot(dx, dy)
        dev = getattr(w.g, "dev", None)
        if dev is not None and dev.on("magnet") and not p.dead:      # 개발자 옵션: 진주 자석
            self.x, self.y = p.cx, p.y
        elif 0 < d < 44 and not p.dead:                      # 가까이 가면 살짝 끌려온다
            self.x += dx / d * 140 * dt
            self.y += dy / d * 140 * dt
        if self.x < -20:
            self.alive = False

    def draw(self, surf, art):
        st = self.style
        x, y = int(self.x), int(self.y + math.sin(self.t * 4) * 2)
        g = artmod.S(26, 26)
        pulse = 0.5 + 0.5 * math.sin(self.t * 3)
        pygame.draw.circle(g, st["glow"] + (int(60 + 50 * pulse),), (13, 13), 12)
        surf.blit(g, (x - 13, y - 13))
        pygame.draw.circle(surf, st["core"], (x, y), 5)
        if "half" in st:                                   # 검정과 회색 사이: 반쪽이 어둡다
            surf.set_clip(pygame.Rect(x - 6, y - 6, 6, 12))
            pygame.draw.circle(surf, st["half"], (x, y), 5)
            surf.set_clip(None)
        pygame.draw.circle(surf, st["rim"], (x, y), 5, 1)
        surf.fill(st["glow"] if st.get("dark") else (255, 255, 255), (x - 2, y - 2, 2, 2))


class ArtifactItem:
    def __init__(self, x, y, idx, mode="incoming", variant=None, with_tentacle=False):
        self.x, self.y, self.idx, self.mode = float(x), float(y), idx, mode
        self.rope = variant == "rope"                    # 동아줄 경로: 아티팩트 대신 끊어진 동아줄 조각
        self.with_tentacle = with_tentacle or variant == "tentacle"
        self.t = 0.0
        self.alive = True
        self.collected = False
        self.vy = 0.0
        self.base_x = float(x)
        self.stop_x = 0.0

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 10), int(self.y - 10), 20, 20)

    def update(self, dt, w):
        self.t += dt
        p = w.player
        if self.mode == "incoming":
            self.x -= 90 * dt
            if abs(self.x - p.cx) < 120:
                self.mode = "home"
        elif self.mode == "sit":                         # 1회차 1스테이지: 집어 들기 전에 앞에서 멈춘다
            self.x = max(self.stop_x, self.x - 90 * dt)
        elif self.mode == "creep":                       # 돌고래가 천천히 다가간다
            self.x -= 26 * dt
        elif self.mode == "fall":
            self.vy = min(self.vy + 200 * dt, 160)
            self.y += self.vy * dt
            if self.y >= LANE_Y + 30:
                self.y = LANE_Y + 30
                self.mode = "hover"
        elif self.mode == "hover":
            self.y = LANE_Y + 30 + math.sin(self.t * 3) * 4
        elif self.mode == "home":
            dx, dy = p.cx - self.x, p.y - self.y
            d = math.hypot(dx, dy) + 1e-6
            sp = 160 + self.t * 80
            self.x += dx / d * sp * dt
            self.y += dy / d * sp * dt
            if d < 18:
                self.collected = True
        if random.random() < dt * 14:
            c = artmod.ARTIFACT_COLORS[self.idx]
            w.fx.p.add(self.x + random.uniform(-8, 8), self.y + random.uniform(-8, 8), 0, -14, 0.7, c, 1, "sq")

    def draw(self, surf, art):
        g = 14 + int(3 * math.sin(self.t * 5))
        c = artmod.ARTIFACT_COLORS[self.idx]
        glow = artmod.S(g * 2 + 4, g * 2 + 4)
        for r, a in ((g, 40), (g - 4, 60), (g - 8, 80)):
            if r > 0:
                pygame.draw.circle(glow, c + (a,), (g + 2, g + 2), r)
        surf.blit(glow, (int(self.x) - g - 2, int(self.y) - g - 2))
        y = int(self.y + math.sin(self.t * 4) * 2)
        if self.with_tentacle:
            artifact = art.artifact[(self.idx, True)]
            tentacle = art.tentacle[True]
            surf.blit(artifact, artifact.get_rect(center=(int(self.x - 8), y)))
            surf.blit(tentacle, tentacle.get_rect(center=(int(self.x + 10), y)))
        else:
            img = art.rope[True] if self.rope else art.artifact[(self.idx, True)]
            surf.blit(img, img.get_rect(center=(int(self.x), y)))


# ------------------------------------------------------------------ 문어 동료
class Companion:
    """동아줄 경로의 문어: 돌고래 옆에서 같이 헤엄친다 (충돌 없음)"""

    def __init__(self, art, player):
        self.art, self.p = art, player
        self.x, self.y = -40.0, float(LANE_Y)
        self.t = random.random() * 5
        self.block_t, self.block_to = 0.0, (0.0, 0.0)
        self.carry = False

    BLOCK_T = 0.85

    def block(self, x, y):
        """작살이 날아오면 돌고래 앞으로 달려가 다리 하나로 막는다 (그 다리는 떨어져 나간다)."""
        self.block_t, self.block_to = self.BLOCK_T, (x, y)

    def update(self, dt, w):
        self.t += dt
        self.block_t = max(0.0, self.block_t - dt)
        if self.carry:                                            # 돌고래를 아래에서 받쳐 물 밖으로 올린다
            tx, ty = self.p.cx - 6, self.p.y + 34
            k = min(1.0, dt * 14)
        elif self.block_t > 0.3:                                    # 돌고래 앞으로 휙 나가서 막는다
            tx, ty = self.p.cx + 40, self.p.y
            k = min(1.0, dt * 20)
        else:                                                     # 막은 뒤에는 원래 자리로 돌아온다
            tx, ty = self.p.cx - 46, self.p.y + 8 + math.sin(self.t * 2.2) * 5
            k = min(1.0, dt * 3.5)
        self.x += (tx - self.x) * k
        self.y += (ty - self.y) * k
        if random.random() < dt * 3:
            w.fx.p.bubbles(self.x, self.y - 14, 1, 3)

    def draw(self, surf, legs=4):
        shown = max(0, min(4, legs + (1 if self.block_t > 0.5 else 0)))    # 막는 순간까지는 그 다리가 붙어 있다
        img = self.art.octopus_legs[shown][int(self.t * 3) % 2]
        if self.block_t > 0.72:                                            # 맞는 순간 하얗게 번쩍
            img = img.copy()
            img.fill((120, 120, 120), special_flags=pygame.BLEND_RGB_ADD)
        surf.blit(img, img.get_rect(center=(int(self.x), int(self.y))))
        if 0 < self.block_t <= 0.5:                                        # 잘려 나간 다리가 튕겨 나가 떨어진다
            k = 0.5 - self.block_t
            lx, ly = self.x + 14 + k * 90, self.y + 8 + k * 40 + k * k * 500
            for i in range(3):
                pygame.draw.rect(surf, (50, 20, 70), (int(lx) - 2 + i * 2, int(ly) - 2 + i * 3, 6, 5))
                pygame.draw.rect(surf, (170, 90, 190), (int(lx) - 1 + i * 2, int(ly) - 1 + i * 3, 4, 3))


# ------------------------------------------------------------------ 크라켄
class Kraken:
    MAX_HP = 8

    def __init__(self, art, fx, max_hp=8, aggr=1.0):
        self.art, self.fx = art, fx
        self.max_hp, self.aggr = max_hp, aggr
        self.x, self.y = 395.0, 120.0
        self.hp = self.max_hp
        self.shown_hp = float(self.max_hp)
        self.state = "hidden"       # hidden / intro / fight / defeated / small
        self.t = 0.0
        self.appear = 0.0
        self.flash = 0.0
        self.atk_cd = 2.0
        self.last_atk = None
        self.volley = 0
        self.volley_t = 0.0
        self.atk_idx, self.atk_k = -1, 0.0
        self.flail = 0.0
        self.scale = 1.0
        self.crystal = True
        self.surf = artmod.S(260, 280)
        self.defeat_t = 0.0
        self.healed = False
        self.no_small = False

    @property
    def alive_hit(self):
        return self.state == "fight"

    @property
    def rect(self):
        return pygame.Rect(int(self.x - 54 + (1 - self.appear) * 160), int(self.y - 52), 108, 100)

    def rage(self):
        return 1 - self.hp / self.max_hp

    def hurt(self, w):
        if self.state != "fight":
            return
        self.hp -= 1
        self.flash = 0.25
        self.flail = 1.0
        self.fx.shake(9, 0.45)
        self.fx.flash((255, 255, 255), 0.15, 140)
        self.fx.sfx("boss")
        self.fx.p.sparks(self.x - 20, self.y, (255, 220, 255), 20, 160)
        w.add_score(150)
        if self.hp <= 0:
            self.hp = 0
            self.state, self.defeat_t = "defeated", 0.0
            self.crystal = False
            self.fx.shake(14, 1.4)

    def update(self, dt, w):
        self.t += dt
        self.flash = max(0.0, self.flash - dt)
        self.flail = max(0.0, self.flail - dt * 1.4)
        self.shown_hp += (self.hp - self.shown_hp) * min(1, dt * 3)
        if self.state == "intro":
            self.appear = min(1.0, self.appear + dt / 2.4)
        elif self.state == "fight":
            self.appear = 1.0
            mult = (1 + self.rage() * 0.9) * self.aggr
            self.atk_cd -= dt * mult
            if self.volley > 0:
                self.volley_t -= dt * mult
                if self.volley_t <= 0:
                    self.volley -= 1
                    self.volley_t = 0.38
                    heal = self.hp <= self.max_hp * 0.5 and not self.healed and random.random() < 0.5
                    self.healed = self.healed or heal
                    w.hazards.append(Harpoon(self.x - 56, LANE_Y + random.randint(-3, 3), 250 + 70 * self.rage(), heal))
                    self.fx.sfx("dodge", 0.6)
            if self.atk_cd <= 0 and self.volley == 0:
                self.start_attack(w)
            if self.atk_k > 0:
                self.atk_k = max(0.0, self.atk_k - dt * 2.2)
                if self.atk_k == 0:
                    self.atk_idx = -1
        elif self.state == "defeated":
            self.defeat_t += dt
            self.flail = 1.0
            if random.random() < dt * 20:
                self.fx.p.sparks(self.x + random.uniform(-40, 40), self.y + random.uniform(-50, 40), (255, 200, 255), 6, 120)
            self.scale = max(0.2, 1 - ease_in_out(clamp((self.defeat_t - 1.4) / 2.0, 0, 1)) * 0.8)
            if self.defeat_t > 3.6:
                self.state = "gone" if self.no_small else "small"
                self.fx.flash((255, 255, 255), 0.4, 200)

    def start_attack(self, w):
        opts = [a for a in ("harpoon", "barrel", "tentacle") if a != self.last_atk]
        atk = random.choice(opts)
        self.last_atk = atk
        self.atk_cd = random.uniform(2.3, 3.2)
        self.atk_idx, self.atk_k = random.choice((5, 6, 7)), 1.0
        self.fx.sfx("boss", 0.7)
        if atk == "harpoon":
            self.volley = 1 + (self.hp < self.max_hp * 0.75) + (self.hp < self.max_hp * 0.375)
            self.volley_t = 0.0
        elif atk == "barrel":
            ty = random.choice((120, 150, 204))
            w.hazards.append(Barrel(self.x - 50, self.y - 30, 150, 1.9, 1.0, target_y=ty))
        else:
            w.hazards.append(TentacleStrike(random.choice(("high", "mid", "mid", "low")), 0.95 - 0.25 * self.rage()))

    def draw(self, surf, t):
        if self.state in ("hidden", "gone"):
            return
        ox = int((1 - self.appear) * 160)
        if self.state == "small":
            img = self.art.octopus_big[int(t * 2) % 2]          # 말풍선 얼굴과 같은 보라색 문어
            surf.blit(img, img.get_rect(center=(int(self.x - 60), 150 + int(math.sin(t * 3) * 3))))
            return
        img = self.art.pkraken.render(self.t, 1 - self.rage(), self.flash, self.atk_idx, ease_in_out(self.atk_k), self.flail, self.crystal)
        if self.scale < 0.999:
            img = pygame.transform.scale(img, (int(img.get_width() * self.scale), int(img.get_height() * self.scale)))
            cx = int(self.x - 40 + ox)
            cy = int(self.y + 40 + (1 - self.scale) * 100)
            surf.blit(img, img.get_rect(center=(cx, cy)))
            return
        jx = random.randint(-2, 2) if self.state == "defeated" else 0
        surf.blit(img, (int(self.x + ox) - 111 + jx, int(self.y) - 81))


# ------------------------------------------------------------------ 월드
class World:
    """한 스테이지의 게임 오브젝트와 충돌 판정을 책임진다."""

    def __init__(self, game, bg, speed, fx):
        self.g, self.fx, self.art = game, fx, game.art
        self.bg, self.speed = bg, speed
        self.player = Player(self.art, fx)
        self.hazards, self.items = [], []
        self.boss = None
        self.tentacle_taken = False
        self.ally = None
        self.ally_shield = False                  # 3회차 4스테이지: 문어가 가끔 다리로 작살을 막아 준다
        self.shield_hits, self.shield_blocks, self.low_guard = 0, 0, False
        self.rescue = None                        # 문어가 숨이 부족한 돌고래를 물 위로 올려 준다
        self.shield_pity = random.randint(1, 4)   # 운이 없어도 이 번째 작살 피격에서는 반드시 한 번 막는다
        self.t = 0.0
        self.score = 0
        self.msg, self.msg_t = "", 0.0
        self.night, self.night_target = 0.0, 0.0
        self.bg_alt, self.alt_on = None, False     # 공포 연출: 잠깐 5스테이지처럼 붉은 바다로 바뀐다
        self.dark = 0.0
        self.error_taken = False
        self.dodges = 0
        self.float_t = 3.0
        self.combo, self.best_combo, self.pops = 0, 0, []
        self.pearl_pts = 0
        self.player.on_hurt = self.reset_combo

    @property
    def mult(self):
        return 1 + min(4, self.combo // 4)

    def add_score(self, n, mult=True):
        self.score += n * (self.mult if mult else 1)

    def reset_combo(self):
        self.combo = 0

    def combo_up(self, n=1):
        old = self.mult
        self.combo += n
        self.best_combo = max(self.best_combo, self.combo)
        if self.mult > old:
            self.pop("COMBO x%d!" % self.mult, self.player.cx, self.player.y - 26, (255, 220, 120))

    def pop(self, text, x, y, col=(255, 255, 255)):
        if len(self.pops) < 12:
            self.pops.append([text, float(x), float(y), 0.0, col])

    def dodge_ok(self, h):
        self.dodges += 1
        self.combo_up()

    def say(self, text, dur=2.2):
        self.msg, self.msg_t = text, dur

    def update(self, dt, jump=False, up=False, down=False, dash=False):
        self.t += dt
        self.bg.update(dt, self.speed)
        self.octo_rescue_tick(dt)
        self.player.update(dt, jump, up, down, dash)
        if self.ally:
            self.ally.update(dt, self)
        for h in self.hazards:
            h.update(dt, self)
        for it in self.items:
            it.update(dt, self)
        if self.boss:
            self.boss.update(dt, self)
        self.resolve()
        self.hazards = [h for h in self.hazards if h.alive]
        self.items = [i for i in self.items if i.alive]
        self.msg_t = max(0.0, self.msg_t - dt)
        for pp in self.pops:
            pp[3] += dt
        self.pops = [pp for pp in self.pops if pp[3] < 1.0]
        self.night += (self.night_target - self.night) * min(1, dt * 0.8)
        self.fx.update(dt)
        # 물속 기포
        if random.random() < dt * 3:
            self.fx.p.add(random.uniform(0, W), FLOOR_Y, 0, -random.uniform(15, 30), 4, (190, 230, 250), 1, "bub")

    def rescue_safe(self):
        p = self.player
        for h in self.hazards:
            if not h.alive or getattr(h, "heal", False) or getattr(h, "state", "") == "launched":
                continue
            if isinstance(h, (Shark, ElectricEel, TentacleStrike)):
                return False
            r = h.rect
            if r.right > p.cx - 40 and r.left < p.cx + 300:
                return False
        return True

    def rescue_lane(self):
        """내려놓을 때 더 안전한(앞쪽 장애물이 먼) 레인을 고른다."""
        p = self.player
        best, best_d = LANE_MID, -1
        for lane in (LANE_MID, LANE_LOW):
            d = 999
            for h in self.hazards:
                if h.alive and not getattr(h, "heal", False) and abs(h.rect.centery - lane) < 44 and h.rect.right > p.cx - 30:
                    d = min(d, h.rect.left - p.cx)
            if d > best_d:
                best, best_d = lane, d
        return best

    def octo_rescue_tick(self, dt):
        p, a = self.player, self.ally
        if not (self.ally_shield and a) or p.dead:
            if self.rescue is not None:
                self.rescue = None
                p.control, p.state = True, "swim"
                if a:
                    a.carry = False
            return
        r = self.rescue
        if r is None:
            if p.state == "swim" and p.control and p.breath < 0.3 and (p.breath < 0.1 or self.rescue_safe()):
                self.rescue = {"t": 0.0, "y0": p.y}
                p.control, p.state, p.vy, p.dx = False, "carried", 0.0, 0.0
                self.fx.sfx("dive", 0.7)
            return
        r["t"] += dt
        t, top = r["t"], SURF_Y - 34
        a.carry = True
        if t < 0.5:
            p.y = lerp(r["y0"], top, ease_out(t / 0.5))
        elif t < 1.3:
            p.y = top + math.sin(t * 6) * 2
        else:                                         # 숨을 쉬었으면 안전한 레인에 내려놓는다
            p.lane = self.rescue_lane()
            p.state, p.control, p.invuln = "swim", True, 1.2
            a.carry = False
            self.rescue = None
            self.say("문어가 숨 쉬게 올려 줬어요!", 2.0)

    def octo_block(self, h):
        """문어 동료의 능력: 작살에 맞을 때 약 10% (스테이지에서 한 번은 반드시) 다리로 막아 주고, 다리가 1개 줄어든다."""
        p, run = self.player, self.g.run
        if not (self.ally_shield and self.ally) or run.ally_legs <= 0 or p.dead or p.invuln > 0 or p.god or p.ignore_hit:
            return False
        self.shield_hits += 1
        if p.hearts > 1:
            self.low_guard = False
        low = p.hearts <= 1 and not self.low_guard                 # 체력이 1일 때는 무조건 한 번은 막아 준다
        if not (low or random.random() < 0.10 or (self.shield_blocks == 0 and self.shield_hits >= self.shield_pity)):
            return False
        if low:
            self.low_guard = True
        self.shield_blocks += 1
        run.ally_legs -= 1
        h.alive = False
        self.ally.block(h.x, h.y)
        self.fx.p.sparks(h.x - 10, h.y, (200, 140, 255), 14, 130)
        self.fx.sfx("dodge", 0.8)
        self.fx.shake(2, 0.15)
        self.say("문어가 다리로 작살을 막았어요!", 2.0)
        return True

    def resolve(self):
        p = self.player
        pr = p.rect
        fx = self.fx
        for h in self.hazards:
            if not h.alive:
                continue
            if isinstance(h, Harpoon):
                hit = pr.colliderect(h.rect)
                if h.heal:      # 회복 작살: 맞아야 체력이 찬다
                    if hit:
                        h.alive = False
                        got = p.heal(1)
                        if got == "heal":
                            self.say("회복 작살! 체력 +1", 1.8)
                        elif got == "shield":
                            self.say("회복 작살! 체력이 가득 차서 방어막 +1", 2.0)
                        else:
                            self.add_score(50, False)
                            self.say("회복 작살! 체력이 가득 차서 점수 +50", 1.8)
                    elif not h.passed and h.x + 20 < p.cx - 16:
                        h.passed = True
                else:
                    if hit and p.state != "dash" and self.octo_block(h):
                        continue
                    if hit and p.state != "dash":
                        if p.hurt(1):
                            h.alive = False
                            fx.p.sparks(h.x - 18, h.y, (230, 240, 255), 12, 140)
                            fx.p.splash(h.x - 18, h.y, 8, True)
                    elif not hit and not h.passed and h.x + 20 < p.cx - 16:
                        h.passed = True
                        self.dodge_ok(h)
                        self.add_score(10)
                        fx.sfx("dodge", 0.6)
            elif isinstance(h, Tornado):
                if pr.colliderect(h.rect) and not h.hit and p.hurt(1):
                    h.hit = True
                    fx.p.splash(h.x, p.y, 20, True)
                    fx.ring(h.x, p.y, 6, 44, 0.45, (200, 235, 255), 3)
                    fx.shake(7, 0.4)
                elif not h.passed and h.x + 14 < p.cx - 16:
                    h.passed = True
                    if not h.hit:
                        self.add_score(10)
                        self.dodge_ok(h)
            elif isinstance(h, Barrel):
                if h.state == "launched":
                    continue
                if pr.colliderect(h.rect):
                    if p.state == "dash":
                        h.launch(self)
                    elif not p.dead:
                        h.explode(self)
            elif isinstance(h, TentacleStrike):
                if h.sweeping and not h.hit and pr.colliderect(h.rect) and p.hurt(1):
                    h.hit = True
            else:       # 해파리 / 성게 / 복어 / 상어 / 닻
                if getattr(h, "deadly", True) and not h.hit and pr.colliderect(h.rect):
                    if p.hurt(1):
                        h.hit = True
                        fx.p.sparks(h.x, h.y, h.spark, 12, 110)
                        fx.shake(4, 0.25)
                elif not h.passed and h.x < p.cx - 44:
                    h.passed = True
                    if not h.hit:
                        self.add_score(10)
                        self.dodge_ok(h)
        for it in self.items:
            if isinstance(it, Pearl):
                if it.alive and not p.dead and pr.inflate(14, 10).colliderect(it.rect):
                    it.alive = False
                    fx.p.sparks(it.x, it.y, it.style["glow"], 5, 60)
                    if it.style.get("dark"):          # 절망의 진주: 소리가 일그러진다
                        fx.sfx("glitch", 0.4)
                        fx.flash((90, 0, 20), 0.2, 80)
                        continue
                    fx.sfx("bubble", 0.7)
                    old = self.pearl_pts
                    self.pearl_pts += it.value        # 능력 선택에 쓰는 진주 점수 (배율 없음)
                    self.score += it.value
                    for lv, goal in enumerate(PEARL_GOALS, 1):
                        if old < goal <= self.pearl_pts:
                            self.say("진주 %d 달성! 아티팩트 능력 %d단계 해금" % (goal, lv), 2.4)
                            fx.sfx("artifact", 0.7)
                            fx.ring(p.cx, p.y, 8, 54, 0.5, it.style["glow"], 2)
            elif isinstance(it, ErrorObj) and pr.colliderect(it.rect):
                it.alive = False
                self.error_taken = True
                fx.sfx("error")
                fx.flash((0, 0, 0), 0.4, 255)
                fx.shake(8, 0.5)
                fx.p.sparks(it.x, it.y, (255, 0, 60), 20, 140)
            elif isinstance(it, ArtifactItem) and it.collected and it.alive:
                it.alive = False
                fx.sfx("artifact")
                fx.flash(artmod.ARTIFACT_COLORS[it.idx], 0.5, 200)
                fx.ring(p.cx, p.y, 8, 70, 0.7, artmod.ARTIFACT_COLORS[it.idx], 3)
                fx.p.sparks(p.cx, p.y, artmod.ARTIFACT_COLORS[it.idx], 30, 180)
                if it.with_tentacle:
                    self.tentacle_taken = True
                    fx.ring(p.cx, p.y, 12, 86, 0.8, (190, 110, 255), 2)
                    fx.p.sparks(p.cx, p.y, (190, 110, 255), 22, 150)
                self.artifact_taken = it.idx

    artifact_taken = None

    def hazards_clear(self):
        return not any(h.alive and getattr(h, "x", 0) > -20 for h in self.hazards)

    def cur_bg(self):
        if self.alt_on and self.bg_alt is not None:
            a = self.bg_alt
            a.t, a.fish_on, a.offs, a.fish, a.motes = self.bg.t, self.bg.fish_on, self.bg.offs, self.bg.fish, self.bg.motes
            return a
        return self.bg

    def draw(self, surf, t):
        bg = self.cur_bg()
        bg.draw_back(surf, self.night)
        if self.boss and self.boss.state != "hidden":
            sh = self.boss.appear
            if sh < 1.0:      # 큰 그림자가 화면을 덮는다
                ov = pygame.Surface((W, H))
                ov.set_alpha(int(150 * math.sin(sh * math.pi)))
                surf.blit(ov, (0, 0))
            self.boss.draw(surf, t)
        for h in self.hazards:
            h.draw(surf, self.art)
        for it in self.items:
            it.draw(surf, self.art)
        if self.ally:
            self.ally.draw(surf, self.g.run.ally_legs)
        self.player.draw(surf, t)
        bg.draw_front(surf)
        self.fx.p.draw(surf)
        self.fx.draw_rings(surf)
        f = self.g.fonts
        for text, x, y, t, col in self.pops:
            img = f.render(f.m, text, col).copy()
            img.set_alpha(int(255 * (1 - t)))
            surf.blit(img, img.get_rect(midbottom=(int(x), int(y - t * 26))))
        if self.night > 0.02:
            ov = pygame.Surface((W, H))
            ov.fill((4, 6, 30))
            ov.set_alpha(int(self.night * 120))
            surf.blit(ov, (0, 0))
        if self.dark > 0.01:
            ov = pygame.Surface((W, H))
            ov.fill((0, 0, 0))
            ov.set_alpha(int(self.dark * 215))
            surf.blit(ov, (0, 0))
            self.player.draw(surf, t)
