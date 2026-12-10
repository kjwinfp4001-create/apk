"""자동 플레이 봇: 치트 없이 사람처럼 키를 눌러 플레이한다 (점프 / 아래·위 레인 이동 / 돌진 / 숨 쉬러 수면 점프 / 보스 화약통 돌진)."""
import copy
import math

import pygame

from entities import (Barrel, TentacleStrike, ElectricEel, Shark, Harpoon, Pearl, ErrorObj,
                      LANE_MID, LANE_LOW, SURF_Y, BOOM_R)

HORIZON, STEP = 1.4, 1 / 30


class _Null:
    """시뮬레이션용 이펙트: 무엇을 불러도 아무 일도 하지 않는다."""

    def __getattr__(self, _):
        return self

    def __call__(self, *a, **k):
        return self


class Bot:
    def __init__(self):
        self.prev = {}          # id(hazard) -> [(시간, x, y)]
        self.clock, self.seen = 0.0, set()
        self.wait_dash = 0.0

    # ---- 위험물의 미래 사각형
    def _velocity(self, h, dt, speed):
        """최근 0.4초 동안의 이동으로 속도를 구한다 (정수 좌표 떨림을 줄이려고 평균)."""
        r = h.rect
        self.clock += 0 if id(h) in self.seen else 0
        hist = self.prev.setdefault(id(h), [])
        hist.append((self.clock, r.x, r.y))
        while len(hist) > 2 and self.clock - hist[0][0] > 0.4:
            hist.pop(0)
        T = hist[-1][0] - hist[0][0]
        if T < 0.15:
            return -speed, 0.0
        return (hist[-1][1] - hist[0][1]) / T, (hist[-1][2] - hist[0][2]) / T

    def _danger_rects(self, w, dt):
        """[(hazard, fn(τ)->Rect or None)]"""
        out = []
        live = set()
        self.clock += dt
        for h in w.hazards:
            if not h.alive or getattr(h, "hit", False):
                continue
            live.add(id(h))
            vx, vy = self._velocity(h, dt, w.speed)
            r0 = h.rect.copy()
            if isinstance(h, Harpoon) and h.heal:
                continue
            if isinstance(h, Barrel):
                if h.state == "launched":
                    continue
                t_left = (h.t_blink + h.blink_dur - h.age) if h.fuse else 99
                rad = BOOM_R + 4

                def f(t, h=h, r0=r0, vx=vx, vy=vy, t_left=t_left, rad=rad):
                    c = (r0.centerx + vx * t, r0.centery + vy * t)
                    if t < t_left:
                        return pygame.Rect(int(c[0] - 11), int(c[1] - 13), 22, 26)
                    if t < t_left + 0.35:
                        return pygame.Rect(int(c[0] - rad), int(c[1] - rad), rad * 2, rad * 2)
                    return None
                out.append((h, f))
            elif isinstance(h, (Shark, ElectricEel, TentacleStrike)):
                if isinstance(h, TentacleStrike):
                    tw, v = max(0.0, h.warn - h.t), 820
                elif isinstance(h, ElectricEel):
                    tw, v = max(0.0, h.warn - h.t), 950
                else:
                    tw, v = max(0.0, h.warn - h.t) if not h.deadly else 0.0, 560

                def f(t, r0=r0, tw=tw, v=v, h=h):
                    if t < tw:
                        return None
                    x = r0.x - v * (t - tw) if not (isinstance(h, TentacleStrike) and h.sweeping) else r0.x - v * t
                    if h.__class__.__name__ in ("Shark", "ElectricEel") and getattr(h, "deadly", False):
                        x = r0.x - v * t
                    return pygame.Rect(int(x), r0.y, r0.w, r0.h)
                out.append((h, f))
            elif type(h).__name__ == "Jellyfish":
                def f(t, h=h, r0=r0, sp=w.speed):
                    y = h.base + math.sin((h.t + t) * 2.2) * h.amp
                    return pygame.Rect(int(r0.x - sp * 0.9 * t), int(y - 11), r0.w, r0.h)
                out.append((h, f))
            else:
                def f(t, r0=r0, vx=vx, vy=vy):
                    return pygame.Rect(int(r0.x + vx * t), int(r0.y + vy * t), r0.w, r0.h)
                out.append((h, f))
        self.prev = {k: v for k, v in self.prev.items() if k in live}
        return out

    # ---- 한 가지 행동을 했을 때 처음 부딪히는 시간 (없으면 99)
    def _ttc(self, p, rects, action, delay=0):
        sim = copy.copy(p)
        sim.fx = _Null()
        sim.trail = []
        sim.on_hurt = None
        j = action == "jump"
        up, down, dash = action == "up", action == "down", action == "dash"
        t = 0.0
        n = 0
        while t < HORIZON:
            first = n == delay
            sim.update(STEP, j and first, up and first, down and first, dash and first)
            n += 1
            t += STEP
            pr = sim.rect.inflate(4, 2)
            if sim.state != "dash" or True:
                for h, f in rects:
                    r = f(t)
                    if r is not None and pr.colliderect(r):
                        if sim.state == "dash" and not isinstance(h, TentacleStrike):
                            if isinstance(h, Barrel):
                                continue
                            continue       # 돌진 중에는 무적
                        return t
            if sim.y >= SURF_Y - 6 and sim.breath <= 0:
                return t
        return 99.0

    # ---- 목표 (가고 싶은 레인)
    def _goal_lane(self, w):
        p = w.player
        best, best_d = None, 9e9
        for it in w.items:
            if isinstance(it, ErrorObj) and not w.error_taken:
                d = it.x - p.cx
                if -10 < d < 320 and d < best_d:
                    best, best_d = (LANE_MID if abs(it.y - LANE_MID) <= abs(it.y - LANE_LOW) else LANE_LOW), d
            elif isinstance(it, Pearl) and not it.style.get("dark"):
                d = it.x - p.cx
                if 0 < d < 240 and d < best_d:
                    best, best_d = (LANE_MID if abs(it.y - LANE_MID) <= abs(it.y - LANE_LOW) else LANE_LOW), d
        if p.hearts < 3:
            for h in w.hazards:
                if isinstance(h, Harpoon) and h.heal and 0 < h.x - p.cx < 300:
                    return LANE_MID if abs(h.y - LANE_MID) <= abs(h.y - LANE_LOW) else LANE_LOW
        return best

    def decide(self, w, dt):
        """이번 프레임에 누를 키 집합."""
        p = w.player
        if p.dead or not p.control:
            return set()
        rects = self._danger_rects(w, dt)
        boss = w.boss if (w.boss and w.boss.state == "fight") else None

        # 보스전: 화약통을 같은 높이에서 돌진으로 날려 보스에 맞힌다
        if boss is not None and p.state == "swim" and p.dash_cd <= 0:
            for h in w.hazards:
                if isinstance(h, Barrel) and h.state != "launched" and h.alive:
                    d = h.x - p.cx
                    if 0 < d < 80 and abs(h.y - p.y) < 14:
                        if h.y > 175:      # 낮은 레인 통은 보스에 안 닿는다: 피한다
                            continue
                        return {"dash"}

        acts = ["none", "jump", "down", "up", "dash"]
        scores = {a: self._ttc(p, rects, a) for a in acts}
        self.dbg = {a: round(v, 2) for a, v in scores.items()}
        need_air = p.breath < 0.38 and p.state == "swim"
        goal = self._goal_lane(w)
        # 보스 통 쪽으로 레인 맞추기
        if boss is not None:
            for h in sorted((h for h in w.hazards if isinstance(h, Barrel) and h.state != "launched" and h.alive and h.x > p.cx),
                            key=lambda h: h.x):
                if abs(h.y - LANE_MID) < 20:
                    goal = LANE_MID
                    break
        best_safe = [a for a in acts if scores[a] >= 99 and a != "dash"]
        if need_air and "jump" in best_safe and p.lane == LANE_MID:
            return {"jump"}
        if need_air and p.lane == LANE_LOW and "up" in best_safe:
            return {"up"}
        if scores["none"] >= 99:
            # 안전: 목표 레인으로 이동해도 안전하면 이동
            if goal is not None and goal != p.lane and p.lane_cd <= 0 and p.state == "swim":
                a = "down" if goal == LANE_LOW else "up"
                if a == "up" and p.lane == LANE_MID:
                    pass
                elif scores[a] >= 99:
                    return {a}
            return set()
        # 위험: 가장 늦게 맞는(또는 안 맞는) 행동, 같으면 돌진 제외
        safe_now = [a for a in ("jump", "down", "up") if scores[a] >= 99]
        if safe_now:
            if scores["none"] > 0.3:                  # 아직 여유가 있으면 가장 늦게 피한다 (사람처럼 아슬아슬하지 않게 적당히)
                for a in safe_now:
                    if self._ttc(p, rects, a, 4) < 99:
                        return {a}
                return set()
            return {safe_now[0]}
        if scores["none"] > 0.12 and p.state == "swim":      # 지금은 안 되지만 조금 뒤에 뛰면/움직이면 피할 수 있다 → 기다린다
            for strict in (True, False):
                for d in range(2, 22):
                    if d * STEP >= scores["none"] - 0.03:
                        break
                    for a in ("jump", "down", "up"):
                        if self._ttc(p, rects, a, d) >= 99 and (not strict or self._ttc(p, rects, a, d + 2) >= 99):
                            return set()
        order = sorted(acts, key=lambda a: (-scores[a], a == "dash", acts.index(a)))
        a = order[0]
        if scores[a] <= scores["none"] + 0.05:
            a = "none"
        return set() if a == "none" else {a}
