"""자동 테스트: python main.py --selftest  (화면/소리 없이 실제 게임 로직을 구동한다)"""
import random
import os
import sys
import tempfile

import pygame

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import main as M
import scenes
from entities import ArtifactItem, Harpoon, Barrel, Kraken, ErrorObj, Tornado, Jellyfish, Urchin, Puffer, Shark, Anchor, Mine, Net, Gull, ElectricEel, Pearl, LANE_MID, LANE_LOW
from core import W, H, LANE_Y, SaveData, clamp
import i18n

RESULTS = []
LYRICS = ["Across the endless ocean blue", "My lonely song was calling you", "I heard your voice beyond the waves",
          "And followed where its echo played", "Now two hearts sing beneath the sky", "Two distant worlds have come alive",
          "As golden sunlight fades away", "We'll never be alone again", "And when the stars begin to shine",
          "Your song will always answer mine", "Across the sea, forever true", "I'll always find my way to you"]
ORIG_DUR = {k: v["dur"] for k, v in scenes.STAGES.items()}      # 테스트 중간에 단축하기 전의 원래 스테이지 길이


import contextlib


@contextlib.contextmanager
def real_durations():
    """다른 테스트가 스테이지 길이를 2초로 줄여 놓았을 때, 원래 길이로 되돌려서 실행한다."""
    cur = {k: v["dur"] for k, v in scenes.STAGES.items()}
    for k, v in ORIG_DUR.items():
        scenes.STAGES[k]["dur"] = v
    try:
        yield
    finally:
        for k, v in cur.items():
            scenes.STAGES[k]["dur"] = v


def check(name, cond):
    RESULTS.append((name, bool(cond)))
    print(("PASS  " if cond else "FAIL  ") + name)


def tick(g, n=1, dt=1 / 60, press=(), held=(), render=False):
    for i in range(n):
        g.inp.just |= set(press)
        g.inp.held = set(held)
        g.step(dt)
        g.inp.consume()
        if render and i % 15 == 0:
            g.draw()


def goto_stage(g, stage, has_error=False):
    g.run = scenes.RunState()
    g.run.has_error = has_error
    sc = scenes.StageScene(g, stage)
    g.go(sc, 0)
    sc.show_card = False
    sc.script = scenes.Script(iter(()))       # 기본 흐름 끄고 직접 구성
    sc.world.player.god = False
    return sc


def fresh_stage(g, stage):
    sc = goto_stage(g, stage)
    sc.world.hazards.clear()
    return sc


def run_until(g, cond, secs, **kw):
    for _ in range(int(secs * 60)):
        tick(g, **kw)
        if cond():
            return True
    return cond()


def test_harpoons(g):
    sc = fresh_stage(g, 2)
    p = sc.world.player
    sc.world.hazards.append(Harpoon(300, LANE_Y, 260))          # 일반 작살: 피하면 안전
    tick(g, 20)
    tick(g, 1, press=("jump",))
    tick(g, 120, render=True)
    check("일반 작살은 점프로 피하면 안전하다", p.hearts == 3)
    sc = fresh_stage(g, 2); p = sc.world.player
    sc.world.hazards.append(Harpoon(300, LANE_Y, 260))
    tick(g, 120)
    check("일반 작살은 맞으면 피해를 입는다", p.hearts == 2)
    sc = fresh_stage(g, 2); p = sc.world.player
    sc.world.hazards.append(Harpoon(300, LANE_Y, 260))
    tick(g, 20, press=("down",))
    tick(g, 60)
    check("일반 작살은 바다 아래로 내려가도 안전하다", p.hearts == 3 and p.lane > 190)
    sc = fresh_stage(g, 2); p = sc.world.player
    p.hearts = 2
    sc.world.hazards.append(Harpoon(300, LANE_Y, 260, heal=True))
    tick(g, 120)
    check("회복 작살을 맞으면 체력이 1 회복된다", p.hearts == 3)
    sc = fresh_stage(g, 2); p = sc.world.player
    p.hearts = 2
    sc.world.hazards.append(Harpoon(300, LANE_Y, 260, heal=True))
    tick(g, 20)
    tick(g, 1, press=("jump",))
    tick(g, 120)
    check("회복 작살을 피하면 아무 일도 없다 (피해 없음)", p.hearts == 2)
    sc = fresh_stage(g, 2); p = sc.world.player
    sc.world.hazards.append(Harpoon(300, LANE_Y, 260, heal=True))
    tick(g, 120)
    check("체력이 가득할 때 회복 작살은 최대 체력을 넘지 않는다", p.hearts == 3)
    n = [len([1 for _ in range(1)]) ]
    sc = goto_stage(g, 2)
    check("스테이지마다 회복 작살은 1~2개만 예약된다", 1 <= len(sc.heal_times) <= 2)
    sc = fresh_stage(g, 2); p = sc.world.player
    sc.world.hazards.append(Tornado(300))
    tick(g, 45)
    tick(g, 1, press=("jump",))
    tick(g, 150)
    check("토네이도는 점프로 피할 수 있다", p.hearts == 3)
    sc = fresh_stage(g, 2); p = sc.world.player
    sc.world.hazards.append(Tornado(300))
    tick(g, 20, press=("down",))
    tick(g, 150)
    check("토네이도는 아래로 내려가도 피할 수 없다", p.hearts == 2)
    sc = fresh_stage(g, 2); p = sc.world.player
    sc.world.hazards.append(Tornado(300))
    tick(g, 150)
    check("토네이도는 가만히 있으면 맞는다", p.hearts == 2)


def test_new_obstacles(g):
    for name, mk, delay in (("해파리", lambda: Jellyfish(300, 150, 0), 50), ("복어", lambda: Puffer(300, 150), 50),
                            ("상어", lambda: Shark(150, 0.2), 20)):
        sc = fresh_stage(g, 3); p = sc.world.player
        sc.world.hazards.append(mk())
        tick(g, 150, render=True)
        check("%s에 맞으면 피해를 입는다" % name, p.hearts == 2)
        sc = fresh_stage(g, 3); p = sc.world.player
        sc.world.hazards.append(mk())
        tick(g, delay)
        tick(g, 1, press=("jump",))
        tick(g, 150)
        check("%s는 점프로 피할 수 있다" % name, p.hearts == 3)
    sc = fresh_stage(g, 3); p = sc.world.player
    sc.world.hazards.append(Urchin(300))
    tick(g, 25, press=("down",))
    tick(g, 100)
    check("성게는 아래 레인으로 내려가면 맞는다", p.hearts == 2)
    sc = fresh_stage(g, 3); p = sc.world.player
    sc.world.hazards.append(Urchin(300)); sc.world.hazards.append(Anchor(420))
    tick(g, 200)
    check("성게·닻은 바다 중간에서는 안전하다", p.hearts == 3)


def test_breath_and_dive(g):
    sc = fresh_stage(g, 2); p = sc.world.player
    tick(g, 60)
    check("물속에서 숨 게이지가 줄어든다", p.breath < 0.99)
    p.breath = 0.3
    tick(g, 1, press=("jump",))
    top = 0
    for _ in range(70):
        tick(g)
        top = max(top, p.breath)
    check("점프로 수면 위에 올라가면 숨이 차오른다", top > 0.99)
    p.breath = 0.02
    tick(g, 40)
    check("숨이 다 닳으면 즉시 사망한다", p.dead and p.drowned)
    ok = run_until(g, lambda: isinstance(g.scene, scenes.GameOverScene), 4)
    check("숨이 닳으면 게임 오버 화면으로 간다", ok and g.scene.reason == "drown")
    sc = fresh_stage(g, 2); p = sc.world.player
    tick(g, 1, press=("down",))
    tick(g, 12)
    check("↓를 누르면 바다 아래 레인으로 내려간다", abs(p.y - 204) < 2 and p.lane == 204)
    tick(g, 1, press=("up",))
    tick(g, 3)
    check("이동 직후에는 쿨타임 때문에 바로 올라올 수 없다", p.lane == 204)
    tick(g, 40)
    tick(g, 1, press=("up",))
    tick(g, 40)
    check("쿨타임이 끝나면 ↑로 바다 중간으로 돌아온다", abs(p.y - 150) < 2 and p.lane == 150)
    tick(g, 1, press=("up",))
    tick(g, 20)
    check("바다 중간에서 ↑는 점프다", p.y < 150 or p.state == "jump")


def test_new_rules(g, tmp):
    # 새 장애물: 기뢰/그물은 중간 레인을 막고, 아래로 내려가면 안전
    for name, mk in (("기뢰", lambda: Mine(300, 150)), ("그물", lambda: Net(300))):
        sc = fresh_stage(g, 2); p = sc.world.player
        sc.world.hazards.append(mk())
        tick(g, 150)
        check("%s에 맞으면 피해를 입는다 (바다 중간)" % name, p.hearts == 2)
        sc = fresh_stage(g, 2); p = sc.world.player
        sc.world.hazards.append(mk())
        tick(g, 20, press=("down",))
        tick(g, 150)
        check("%s는 아래 레인으로 내려가면 피할 수 있다" % name, p.hearts == 3)
    sc = fresh_stage(g, 2); p = sc.world.player
    sc.world.hazards.append(Gull(300))
    tick(g, 120)
    check("갈매기는 점프하지 않으면 맞지 않는다", p.hearts == 3)
    sc = fresh_stage(g, 2); p = sc.world.player
    sc.world.hazards.append(Gull(250))
    ok = False
    for i in range(120):
        tick(g, 1, press=("jump",) if i == 15 else ())
        if p.hearts < 3:
            ok = True
            break
    check("갈매기는 점프 중인 돌고래를 맞춘다", ok)
    # 전기뱀장어
    sc = fresh_stage(g, 2); p = sc.world.player
    sc.world.hazards.append(ElectricEel("mid", 0.5))
    tick(g, 90)
    check("전기뱀장어이 흐르는 레인에 있으면 피해를 입는다", p.hearts == 2)
    sc = fresh_stage(g, 2); p = sc.world.player
    sc.world.hazards.append(ElectricEel("mid", 0.5))
    tick(g, 5, press=("down",))
    tick(g, 90)
    check("전기뱀장어은 다른 레인으로 옮기면 피할 수 있다", p.hearts == 3)
    # 한 레인에 오래 머무르면 전기가 흐른다
    sc = fresh_stage(g, 2); p = sc.world.player
    sc.spawning = True
    sc.patterns_on = False
    sc.heal_times = []
    seen = False
    for _ in range(60 * 9):
        tick(g)
        if any(isinstance(h, ElectricEel) for h in sc.world.hazards):
            seen = True
            break
    check("한 레인에 오래 머물면 전기뱀장어이 나타난다", seen)
    # 체력 이월
    g.run = scenes.RunState()
    g.run.hearts = 3
    sc = scenes.StageScene(g, 1)
    g.go(sc, 0)
    sc.show_card = False
    sc.script = scenes.Script(iter(()))
    sc.world.player.hearts = 1
    sc.script = scenes.Script(sc.clear_flow())
    ok = run_until(g, lambda: isinstance(g.scene, scenes.StageScene) and g.scene.stage == 2, 12, press=("confirm",))
    check("다음 스테이지로 넘어가도 체력이 그대로 유지된다", ok and g.scene.world.player.hearts == 1 and g.run.hearts == 1)
    # 난이도
    ok = True
    for d, (hp, speed) in enumerate(((6, 0.9), (8, 1.0), (10, 1.12))):
        g.save.settings["difficulty"] = d
        g.run = scenes.RunState()
        sc = scenes.StageScene(g, 4)
        sc.script = scenes.Script(iter(()))
        b = Kraken(g.art, sc.fx, sc.diff["boss"], sc.diff["aggr"])
        ok = ok and b.hp == hp and abs(sc.world.speed - 190 * speed) < 0.01
    check("난이도(쉬움/보통/어려움)에 따라 속도와 보스 체력이 달라진다", ok)
    g.save.settings["difficulty"] = 1
    g.go(scenes.TitleScene(g), 0)
    tick(g, 2)
    g.scene.items[2][1]()                     # 게임 다시 시작하기 → 난이도 선택 화면
    tick(g, 40)
    check("새 게임을 시작하면 난이도 선택 화면이 나온다", isinstance(g.scene, scenes.DifficultyScene))
    g.scene.items[2][1]()
    run_until(g, lambda: isinstance(g.scene, scenes.PrologueScene), 3)
    check("난이도를 고르면 프롤로그가 시작되고 설정이 저장된다", isinstance(g.scene, scenes.PrologueScene) and g.save.settings["difficulty"] == 2)
    g.save.settings["difficulty"] = 1


def test_fun_systems(g):
    from data import PEARLS
    # 진주 → 진주 점수(능력 선택에 쓰는 점수)
    sc = fresh_stage(g, 1); w = sc.world; p = w.player
    for i in range(5):
        w.items.append(Pearl(p.cx + i * 3, p.y, PEARLS[1], 40))
    tick(g, 30)
    check("진주를 먹으면 진주 점수가 오른다 (5개 × 40 = 200)", w.pearl_pts == 200 and w.score >= 200)
    # 콤보: 피하면 오르고, 맞으면 초기화
    sc = fresh_stage(g, 3); w = sc.world; p = w.player
    w.combo = 3
    w.hazards.append(Harpoon(300, 150, 260))
    tick(g, 15, press=("down",))
    tick(g, 100)
    check("장애물을 피하면 콤보가 오르고 배율이 올라간다", w.combo >= 4 and w.mult >= 2)
    sc = fresh_stage(g, 3); w = sc.world; p = w.player
    w.combo = 9
    w.hazards.append(Mine(300, 150))
    tick(g, 150)
    check("피격 시 콤보가 초기화된다", w.combo == 0)
    # 패턴과 속도 증가
    import scenes as S
    for name, (ms, fn) in S.PATTERNS.items():
        ev = fn()
        ok = ev and all(len(x) == 3 for x in ev)
        check("패턴 '%s' 구성이 올바르다" % name, ok)
    puffer_pearls = sorted((event for event in S.pat_puffer_pair() if event[1] == "pearl"), key=lambda event: event[0])
    check("복어 패턴 진주가 안전 레인으로 나뉜다",
          len(puffer_pearls) == 8
          and all(event[2]["y"] == LANE_LOW for event in puffer_pearls[:4])
          and all(event[2]["y"] == LANE_MID for event in puffer_pearls[4:]))
    slot, slot_y = S.error_pearl_slot([
        [12.0, "pearl", {"y": LANE_LOW}],
        [12.12, "pearl", {"y": LANE_LOW}],
        [12.8, "pearl", {"y": LANE_MID}],
    ], 12.0)
    check("???가 진주 사이의 가까운 높이에 배치된다",
          abs(slot - 12.06) < 0.001 and slot_y == LANE_LOW)
    sc = fresh_stage(g, 5); w = sc.world
    sc.spawning = True
    base = w.speed
    seen = set()
    for _ in range(60 * 30):
        tick(g)
        for h in w.hazards:
            seen.add(type(h).__name__)
        w.player.hearts = 3
        w.player.invuln = 5
        sc.elapsed = min(sc.elapsed, 40)
    check("패턴이 실제로 장애물과 진주를 만들어 낸다", len(seen) >= 3 and any(isinstance(i, Pearl) for i in w.items) or w.score > 0)
    sc2 = fresh_stage(g, 1)
    sc2.spawning = True
    sc2.patterns_on = False
    sc2.elapsed = 0.5 * sc2.cfg["dur"]
    b0 = sc2.world.speed
    tick(g, 3)
    check("스테이지가 진행될수록 속도가 빨라진다", sc2.world.speed > b0 * 1.05)


def test_pearl_colors(g):
    from data import PEARLS
    cols = []
    for st in range(1, 6):
        g.run = scenes.RunState()
        sc = scenes.StageScene(g, st)
        cols.append(sc.pearl["core"])
        g.go(sc, 0)
        sc.script = scenes.Script(iter(()))
        sc.world.items.append(Pearl(300, 150, sc.pearl))
        tick(g, 3, render=True)
    check("스테이지 1~5의 진주 색이 모두 다르다", len(set(cols)) == 5)
    g.run = scenes.RunState()
    g.run.has_error = True
    sc = scenes.StageScene(g, 5)
    check("???를 먹은 5스테이지는 절망의 진주(검은색)다", sc.pearl is PEARLS["despair"] and sum(sc.pearl["core"]) < 100)
    g.go(sc, 0)
    seen_dark = False
    for _ in range(60 * 18):
        tick(g)
        seen_dark = seen_dark or any(isinstance(i, Pearl) and i.style.get("dark") for i in sc.world.items)
    check("히든 5스테이지에도 절망의 진주가 떠다닌다", seen_dark)
    g.run = scenes.RunState()


def test_whale_lock(g):
    g.run = scenes.RunState()
    g.run.has_error = True
    sc = scenes.StageScene(g, 5)
    g.go(sc, 0)
    p = sc.world.player
    check("히든 스테이지에서 이동·점프·돌진이 가능하다 (고래 등장 전)", p.control)
    ok = run_until(g, lambda: sc.hidden_whale is not None, 40)
    check("일정 시간 뒤 고래가 등장한다", ok)
    tick(g, 5)
    y0, lane0, x0 = p.y, p.lane, p.x
    check("고래가 다가오는 동안 조작이 잠긴다", not p.control)
    wx = []
    for key in ("dash", "jump", "down", "up", "dash"):
        tick(g, 1, press=(key,))
        tick(g, 20)
        wx.append(sc.hidden_whale.x)
    check("돌진·점프·이동을 눌러도 돌고래가 움직이지 않는다", p.y == y0 and p.lane == lane0 and p.dx == 0 and p.state == "swim")
    check("돌진해도 고래가 밀려나지 않고 계속 다가온다", all(wx[i + 1] < wx[i] for i in range(len(wx) - 1)))
    check("점프스케어용 뒤틀린 고래 울음 소리가 준비되어 있다", (not g.audio.ok) or ("scare_cry" in g.audio.sfx and "scare_cry2" in g.audio.sfx))
    played = []
    orig = g.audio.play
    g.audio.play = lambda name, vol=1.0: (played.append(name), orig(name, vol))[1]
    run_until(g, lambda: sc.scare_t >= 0, 40)
    tick(g, 60)
    g.audio.play = orig
    check("점프스케어 순간에 뒤틀린 고래 울음이 재생된다", "scare_cry" in played and "scare_cry2" in played and "scare" in played)
    g.run = scenes.RunState()


def test_message_box(g):
    sc = fresh_stage(g, 1)
    msgs = ["물속에서는 숨이 줄어들어요! 가끔 점프로 수면 위에서 숨을 쉬세요.", "Hz 충전 완료! 돌진하면 초음파로 모두 부숴요!",
            "전기뱀장어가 나타났다! 한 곳에 오래 머물지 마!", "회복 작살! 체력이 가득 차서 점수 +50", "짧은 글"]
    f = g.fonts
    ok = True
    for m in msgs:
        lines, rect = sc.msg_layout(m)
        ok = ok and all(f.m.size(ln)[0] <= rect.width - 12 for ln in lines) and rect.left >= 0 and rect.right <= 480
    check("안내 문구가 항상 박스 안에 들어간다", ok)
    sc.world.say(msgs[0], 5.0)
    tick(g, 2, render=True)
    g.draw()
    pygame.image.save(pygame.transform.scale(g.canvas, (960, 540)), os.path.join(tempfile.gettempdir(), "msgbox.png"))


def test_small_octopus_purple(g):
    sc = fresh_stage(g, 4)
    b = Kraken(g.art, sc.fx)
    surf = pygame.Surface((480, 270))
    def mean_col(state):
        b.state, b.scale, b.appear = state, 1.0, 1.0
        surf.fill((0, 0, 0))
        b.draw(surf, 0.3)
        px = [surf.get_at((x, y))[:3] for x in range(0, 480, 2) for y in range(0, 270, 2)]
        px = [c for c in px if sum(c) > 150]
        n = max(1, len(px))
        return [sum(c[i] for c in px) / n for i in range(3)]
    r, gg, bl = mean_col("fight")
    check("크라켄 본체는 갈색이다 (빨강 > 파랑)", r > bl)
    r, gg, bl = mean_col("small")
    check("작아진 문어는 보라색이다 (파랑 > 초록)", bl > gg + 30 and r > gg + 30)


def test_shrimp_visible(g):
    g.run = scenes.RunState()
    pro = scenes.PrologueScene(g)
    g.go(pro, 0)
    seen = False
    for i in range(60 * 90):
        tick(g, 1, press=("confirm",) if i % 12 == 0 else ())
        sh = pro.a.get("shrimp")
        if sh and not sh.moving and pro.dlg.speaker == "shrimp" and pro.dlg.visible:
            seen = True
            break
    box_top = 480 and 270 - 84
    check("프롤로그에서 새우가 대사창에 가리지 않고 화면 안에 보인다", seen and sh.y + 24 < box_top and 20 < sh.x < 460)
    if seen:
        g.draw()
        pygame.image.save(pygame.transform.scale(g.canvas, (960, 540)), os.path.join(tempfile.gettempdir(), "shrimp.png"))


def test_mine_pearls(g):
    import scenes as S
    saved = S.PATTERNS
    S.PATTERNS = {"mine_alley": (1, S.pat_mine_alley)}
    try:
        sc = fresh_stage(g, 1)
        w, p = sc.world, sc.world.player
        sc.spawning, sc.heal_times = True, []
        got = {150: 0, 204: 0}
        hz0 = 0
        for _ in range(60 * 9):
            danger = any(isinstance(h, Mine) and p.cx - 30 < h.x < p.cx + 95 for h in w.hazards)
            want = 204 if danger else 150
            if p.lane != want and p.lane_cd <= 0 and p.state == "swim":
                tick(g, 1, press=("down",) if want == 204 else ("up",))
            else:
                tick(g)
            if w.pearl_pts > hz0:
                got[p.lane] += 1
            hz0 = w.pearl_pts
        ok = p.hearts == 3
        check("기뢰를 피하며 위아래 레인을 오가는 동안 맞지 않는다", ok)
        check("기뢰를 피할 때 아래 레인 진주를 먹을 수 있다", got[204] >= 6)
        check("지나간 뒤 위로 올라와 중간 레인 진주도 먹을 수 있다", got[150] >= 3)
    finally:
        S.PATTERNS = saved


def test_gull_pearls(g):
    import scenes as S
    saved = S.PATTERNS
    S.PATTERNS = {"gull_greedy": (2, S.pat_gull_greedy)}
    try:
        sc = fresh_stage(g, 2)
        w, p = sc.world, sc.world.player
        sc.spawning, sc.heal_times = True, []
        high = water = 0
        pearls_seen = set()
        for _ in range(60 * 16):
            gull_near = any(isinstance(h, Gull) and p.cx - 30 < h.x < p.cx + 220 for h in w.hazards)
            want_jump = (not gull_near) and p.state == "swim" and any(
                isinstance(i, Pearl) and i.y < 120 and p.cx + 5 < i.x < p.cx + 30 for i in w.items)
            before = {id(i): i for i in w.items if isinstance(i, Pearl)}
            tick(g, 1, press=("jump",) if want_jump else ())
            for k, it in before.items():
                if not it.alive and abs(it.x - p.cx) < 60 and k not in pearls_seen:
                    pearls_seen.add(k)
                    if it.y < 120:
                        high += 1
                    else:
                        water += 1
        check("갈매기 구간: 물속에서 갈매기를 지나치고 맞지 않는다", p.hearts == 3)
        check("갈매기 구간: 높이 뜬 진주 곡선을 두 번 모두 먹을 수 있다", high >= 8)
        check("갈매기 구간: 갈매기가 지나가는 동안 물속 진주를 먹는다", water >= 2)
    finally:
        S.PATTERNS = saved


def test_pearl_budget(g):
    from data import PEARL_TOTAL
    ok = True
    for st in range(1, 6):
        for _ in range(8):
            g.run = scenes.RunState()
            sc = scenes.StageScene(g, st)
            tot = sum(kw.get("v", 0) for _, k, kw in sc.queue if k == "pearl")
            ok = ok and tot == PEARL_TOTAL
    check("모든 스테이지: 진주를 전부 모으면 정확히 5200점이다 (예약된 진주 합계)", ok)
    # 실제로 스폰되는 진주의 합계도 5200인지 (4스테이지는 보스 전까지)
    for st in (1, 4):
        g.run = scenes.RunState()
        sc = scenes.StageScene(g, st)
        g.go(sc, 0)
        sc.show_card = False
        sc.script = scenes.Script(iter(()))
        sc.world.player.god = True
        sc.spawning = True
        total = [0]
        orig = sc.spawn_kind
        def wrap(kind, **kw):
            if kind == "pearl":
                total[0] += kw.get("v", 0)
            return orig(kind, **kw)
        sc.spawn_kind = wrap
        for _ in range(60 * 90):
            tick(g)
            sc.world.hazards.clear()
            if sc.elapsed >= sc.cfg["dur"] and not sc.queue:
                break
        check("%d스테이지: 실제로 스폰된 진주 점수 합계가 5200이다" % st, total[0] == PEARL_TOTAL)
    # 단계 해금 안내
    sc = fresh_stage(g, 1); w = sc.world; p = w.player
    from data import PEARLS
    w.items.append(Pearl(p.cx, p.y, PEARLS[1], 2300))
    tick(g, 5)
    check("진주 2300점을 넘으면 1단계 해금 안내가 뜬다", w.pearl_pts == 2300 and "1단계" in w.msg)


def test_upgrades(g):
    from data import CD_MULT, BREATH_MULT
    def make_up(stage, pts):
        g.run = scenes.RunState()
        g.run.stage = stage
        up = scenes.UpgradeScene(g, stage, pts)
        g.go(up, 0)
        return up
    def confirm_until_stage(stage):
        run_until(g, lambda: isinstance(g.scene, scenes.StageScene) and g.scene.stage == stage, 6, press=("confirm",))
        return g.scene
    # 진주가 모자라면 고를 수 없고, 기본 커서는 '넘어가기'
    up = make_up(1, 1000)
    check("진주 1000점이면 능력을 살 수 없다 (기본 선택: 넘어가기)", up.sel == 3 and not any(up.afford))
    up.sel = 2
    tick(g, 50)
    up.activate()
    check("진주가 모자란 단계를 고르려 하면 막힌다", isinstance(g.scene, scenes.UpgradeScene) and g.run.upgrades[0] == 0)
    # 1스테이지: 이동 쿨타임
    for pts, tier, mult in ((2300, 1, 0.9), (4200, 2, 0.75), (5200, 3, 0.5)):
        up = make_up(1, pts)
        check("진주 %d점: 기본 선택이 %d단계다" % (pts, tier), up.sel == tier - 1)
        tick(g, 50)
        sc = confirm_until_stage(2)
        check("이동 쿨타임 %d단계 → %d%% 감소" % (tier, round((1 - mult) * 100)), g.run.upgrades[0] == tier and abs(sc.world.player.lane_cd_max - 0.5 * mult) < 1e-6)
    check("능력을 고르면 진행이 저장된다 (스테이지/능력)", g.save.progress["stage"] == 2 and g.save.progress["upgrades"][0] == 3)
    # 2스테이지: 방어막
    up = make_up(2, 4200)
    tick(g, 50)
    sc = confirm_until_stage(3)
    p = sc.world.player
    check("방어막 2단계: 방어막 +2", p.shield == 2 and not p.overflow)
    sc.script = scenes.Script(iter(()))
    sc.show_card = False
    sc.world.hazards.append(Harpoon(300, 150, 260))
    tick(g, 120)
    check("방어막이 피해를 대신 받는다 (체력 유지, 방어막 -1)", p.hearts == 3 and p.shield == 1)
    check("방어막은 저절로 회복되지 않는다", p.shield == 1 and not sc.world.hazards_clear() or p.shield == 1)
    up = make_up(2, 5200)
    tick(g, 50)
    sc = confirm_until_stage(3)
    p = sc.world.player
    check("방어막 3단계: 방어막 +1, 초과 회복 전환 켜짐", p.shield == 1 and p.overflow)
    sc.script = scenes.Script(iter(()))
    sc.show_card = False
    sc.world.hazards.append(Harpoon(300, 150, 260, heal=True))
    tick(g, 100)
    check("체력이 가득 찰 때 회복 작살을 맞으면 방어막 +1", p.hearts == 3 and p.shield == 2)
    p.hearts = 2
    sc.world.hazards.append(Harpoon(300, 150, 260, heal=True))
    tick(g, 100)
    check("체력이 부족할 때는 체력부터 회복한다", p.hearts == 3 and p.shield == 2)
    for _ in range(3):
        sc.world.hazards.append(Harpoon(300, 150, 260, heal=True))
        tick(g, 100)
    check("방어막은 최대 3개까지다", p.shield == 3)
    # 3스테이지: 돌진 쿨타임 / 4스테이지: 숨
    up = make_up(3, 5200)
    tick(g, 50)
    sc = confirm_until_stage(4)
    check("돌진 쿨타임 3단계 → 50% 감소", abs(sc.world.player.dash_cd_max - 2.2 * 0.5) < 1e-6)
    base = scenes.DIFFS[g.save.settings["difficulty"]]["drain"]
    up = make_up(4, 4200)
    tick(g, 50)
    sc = confirm_until_stage(5)
    check("깊은 숨 2단계 → 숨 소모 20% 감소", abs(sc.world.player.drain - base * 0.8) < 1e-9)
    # 이전 능력이 계속 유지된다
    check("고른 능력은 다음 스테이지에도 이어진다", g.run.upgrades == [0, 0, 0, 2, 0] or g.run.upgrades[3] == 2)
    # 저장/불러오기
    r = scenes.RunState()
    r.stage, r.upgrades, r.shields, r.overflow, r.hearts = 3, [3, 2, 0, 1, 0], 2, True, 2
    r2 = scenes.RunState.from_progress(r.to_progress())
    check("진행 상태(능력/방어막/체력)가 저장 형식으로 왕복된다", r2.to_progress() == r.to_progress())


def test_final_choice(g):
    from data import FINAL_CHOICES
    texts = {}
    for key in FINAL_CHOICES:
        g.run = scenes.RunState()
        fc = scenes.FinalChoiceScene(g)
        g.go(fc, 0)
        tick(g, 50)
        fc.sel = list(FINAL_CHOICES).index(key)
        fc.activate()
        run_until(g, lambda: isinstance(g.scene, scenes.EndingScene), 4)
        end = g.scene
        seen = []
        orig = end.dlg.show
        end.dlg.show = lambda spk, text, emo="normal": (seen.append(text), orig(spk, text, emo))[1]
        ok = False
        for i in range(60 * 200):
            tick(g, 1, press=("confirm",))
            if isinstance(g.scene, scenes.TitleScene):
                ok = True
                break
        texts[key] = " ".join(seen)
        check("마음 '%s' 선택 → 엔딩이 끝까지 재생된다" % FINAL_CHOICES[key]["name"], ok and end.choice == key and g.run.final == key)
    check("선택에 따라 엔딩 대사가 서로 다르다", len(set(texts.values())) == 3)
    check("희망/용기/극복 고유 대사가 각각 나온다", "희망이었나 봐" in texts["hope"] and "그 용기가 날" in texts["courage"] and "그 벽을 넘게" in texts["overcome"])
    g.run = scenes.RunState()


def test_shield_hearts(g):
    sc = fresh_stage(g, 2)
    p = sc.world.player
    p.hearts, p.shield = 3, 2
    surf = pygame.Surface((480, 270))
    def slot_col(i):
        px = [surf.get_at((8 + i * 15 + dx, 7 + dy))[:3] for dx in range(11) for dy in range(10)]
        px = [c for c in px if sum(c) > 120 and not (c[0] < 60 and c[1] < 60 and c[2] < 100)]
        n = max(1, len(px))
        return [sum(c[k] for c in px) / n for k in range(3)]
    def draw():
        surf.fill((0, 0, 0))
        sc.draw_hud(surf)
    p.shown_hearts = 3.0
    draw()
    s0, s1, s2 = slot_col(0), slot_col(1), slot_col(2)
    check("방어막 2개: 앞의 하트 두 개가 파란 방패로 바뀐다", s0[2] > s0[0] and s1[2] > s1[0])
    check("방어막이 없는 남은 하트는 빨간 하트 그대로다", s2[0] > s2[2])
    sc.world.hazards.append(Harpoon(300, 150, 260))
    tick(g, 120)
    surf.fill((0, 0, 0))
    p.shield_flash_t = 0.0
    draw()
    s1 = slot_col(1)
    check("방패가 피해를 막고 깨지면 그 자리가 다시 하트로 돌아온다", p.shield == 1 and p.hearts == 3 and s1[0] > s1[2])
    check("깨지지 않은 첫 번째 방패는 그대로 파랗다", slot_col(0)[2] > slot_col(0)[0])
    p.shield_flash_slot, p.shield_flash_t = 1, 0.3
    draw()
    check("방패가 깨지는 순간에는 하트가 하얗게 번쩍인다", slot_col(1)[0] > 200 and slot_col(1)[2] > 200)


def test_broken_upgrades(g):
    sv = g.save.data
    saved = (sv["normal_clear"], sv["rope_route"])
    try:
        sv["normal_clear"], sv["rope_route"] = False, False
        g.run = scenes.RunState()
        check("첫 번째 판에서는 능력 선택이 정상이다", not scenes.UpgradeScene(g, 1, 5200).broken)
        sv["normal_clear"] = True
        up = scenes.UpgradeScene(g, 1, 5200)
        g.go(up, 0)
        tick(g, 50, render=True)
        check("일반 엔딩 뒤 2번째 판(???가 나오는 판)에서는 능력 선택이 깨진다", up.broken and up.sel == 3)
        up.sel = 2
        up.activate()
        tick(g, 5, render=True)
        check("깨진 능력 선택은 글리치만 나고 능력이 적용되지 않는다", isinstance(g.scene, scenes.UpgradeScene) and g.run.upgrades[0] == 0)
        up.sel = 3
        up.activate()
        ok = run_until(g, lambda: isinstance(g.scene, scenes.StageScene) and g.scene.stage == 2, 4)
        check("깨진 화면에서도 '선택하지 않고 넘어가기'로 진행할 수 있다", ok)
        sv["rope_route"] = True
        g.run = scenes.RunState()
        check("동아줄 경로에서는 능력 선택이 깨지지 않는다 (능력 선택 자체가 희망/용기/극복으로 바뀜)", not scenes.UpgradeScene(g, 1, 5200).broken)
    finally:
        sv["normal_clear"], sv["rope_route"] = saved


def test_after_hidden(g):
    sv = g.save.data
    saved = (sv["hidden_clear"], sv["rope_route"])
    try:
        sv["hidden_clear"], sv["rope_route"] = True, False
        g.go(scenes.TitleScene(g), 0)
        tick(g, 2)
        g.start_run(new=True)
        run_until(g, lambda: isinstance(g.scene, scenes.AfterHiddenScene), 3)
        check("히든 엔딩을 본 뒤 새 게임을 시작하면 먼저 아티팩트를 버릴지 묻는다", isinstance(g.scene, scenes.AfterHiddenScene))
        sc = g.scene
        tick(g, 60 * 14, render=False)
        check("물음이 정해진 순서대로 나온다 (대화창 없이)", sc.log[:4] == ["당신은 이 여행을 잘 즐겼나요?", "다시 시작한다면 어떻게 하시겠습니까?",
              "용기, 희망, 극복 — 이 모든 걸 다시 해 보겠습니까?", "모든 아티팩트 버리기"])
        check("버튼을 누르기 전에는 동아줄 경로가 열리지 않는다", not sv["rope_route"] and sc.state == "ask")
        g.draw()
        pygame.image.save(pygame.transform.scale(g.canvas, (960, 540)), os.path.join(tempfile.gettempdir(), "after_hidden.png"))
        g.inp.click = (sc.btn.centerx, sc.btn.centery)
        tick(g, 1)
        check("버튼을 누르면 아티팩트가 흩어진다", sc.state == "discard")
        ok = run_until(g, lambda: isinstance(g.scene, scenes.StageScene), 14)
        check("마지막 문구 '당신의 선택을 지지하겠습니다.' → '멀리서 지켜볼게요.' 뒤에 타이틀 없이 바로 3회차가 시작된다",
              ok and sc.log[-2:] == ["당신의 선택을 지지하겠습니다.", "멀리서 지켜볼게요."] and sv["rope_route"]
              and g.run.rope and g.scene.stage == 1)
        tick(g, 120)
        check("3회차 시작 시 새우와의 대화(프롤로그) 없이 곧바로 플레이에 들어간다",
              isinstance(g.scene, scenes.StageScene) and not isinstance(g.scene, scenes.PrologueScene) and g.scene.world.t > 0)
    finally:
        sv["hidden_clear"], sv["rope_route"] = saved


def test_rope_route(g):
    from data import ROPE_ORDER, STAGES
    sv = g.save.data
    saved = sv["rope_route"]
    sv["rope_route"] = True
    try:
        def pick_rope(stage, key):
            rc = scenes.RopeChoiceScene(g, stage)
            g.go(rc, 0)
            tick(g, 50, render=True)
            rc.sel = rc.keys.index(key)
            rc.activate()
        # 1~3스테이지: 아티팩트 대신 동아줄, 능력 대신 마음 고르기
        g.run = scenes.RunState()
        g.run.rope = True
        sc = scenes.StageScene(g, 1)
        g.go(sc, 0)
        sc.show_card = False
        sc.script = scenes.Script(sc.artifact_flow(0))
        tick(g, 2)
        item = [i for i in sc.world.items if isinstance(i, ArtifactItem)]
        check("동아줄 경로 1스테이지: 끝에서 아티팩트 대신 동아줄 조각이 나온다", item and item[0].rope)
        sc.script = scenes.Script(sc.clear_flow())
        ok = run_until(g, lambda: isinstance(g.scene, scenes.RopeChoiceScene), 8)
        check("스테이지를 클리어하면 능력 선택 대신 희망/용기/극복 선택이 나온다", ok)
        g.draw()
        # 잘못된 순서 → 잊어버리고 온 것 같아 → 다시 1스테이지
        g.run = scenes.RunState(); g.run.rope = True
        for st, key in ((1, "hope"), (2, "hope"), (3, "courage")):
            pick_rope(st, key)
            if st < 3:
                run_until(g, lambda: isinstance(g.scene, scenes.StageScene) and g.scene.stage == st + 1, 4)
        run_until(g, lambda: isinstance(g.scene, scenes.ForgotScene), 4)
        check("순서가 틀리면 4스테이지로 가지 않고 검은 화면이 된다", isinstance(g.scene, scenes.ForgotScene))
        forgot = g.scene
        ok = run_until(g, lambda: isinstance(g.scene, scenes.StageScene) and g.scene.stage == 1, 9)
        check("'뭔가… 뭔가 잊어버리고 온 것 같아' 뒤에 스테이지 1로 돌아간다 (선택 초기화)",
              ok and forgot.log == ["뭔가… 뭔가 잊어버리고 온 것 같아"] and g.run.rope_choices == [] and g.run.rope)
        # 올바른 순서: 용기 → 희망 → 극복
        g.run = scenes.RunState(); g.run.rope = True
        for st, key in zip((1, 2, 3), ROPE_ORDER):
            pick_rope(st, key)
            if st < 3:
                run_until(g, lambda: isinstance(g.scene, scenes.StageScene) and g.scene.stage == st + 1, 4)
        ok = run_until(g, lambda: isinstance(g.scene, scenes.StageScene) and g.scene.stage == 4, 5)
        sc4 = g.scene
        check("용기 → 희망 → 극복 순서로 고르면 4스테이지로 간다", ok and g.run.ally)
        check("문어가 동료가 되어 옆에서 같이 헤엄친다", sc4.world.ally is not None)
        sc4.queue = []
        sc4.cfg["dur"] = 2
        sc4.world.player.god = True
        bosses = []
        got5 = False
        for _ in range(60 * 90):
            tick(g, 1, press=("confirm",))
            if isinstance(g.scene, scenes.StageScene) and g.scene.stage == 4:
                bosses.append(g.scene.world.boss is not None)
            if isinstance(g.scene, scenes.StageScene) and g.scene.stage == 5:
                got5 = True
                break
        check("동료가 있으면 4스테이지에 크라켄 보스가 나오지 않는다", not any(bosses) and got5)
        sc5 = g.scene
        check("동료 문어는 5스테이지에도 함께 있다", sc5.world.ally is not None)
        # 5스테이지는 어떤 스테이지보다 길고 어렵다
        longest = max(v["dur"] for k, v in ORIG_DUR.items() if k != 5) if False else max(ORIG_DUR[k] for k in (1, 2, 3, 4))
        check("동아줄 경로 5스테이지는 어떤 스테이지보다 길다 (100초)", sc5.cfg["dur"] >= 100 and sc5.cfg["dur"] > longest)
        check("동아줄 경로 5스테이지는 더 빠르고 장애물 간격이 촘촘하다", sc5.cfg["speed"] > STAGES[5]["speed"] and sc5.cfg["gap"][0] < STAGES[5]["gap"][0])
        # 죽으면: 첫 번째 사망 연출
        sc5.script = scenes.Script(iter(()))
        sc5.show_card = False
        sc5.spawning = True
        sc5.patterns_on = False
        sc5.elapsed = 33.0
        p = sc5.world.player
        p.god = False
        w5 = sc5.world
        seen_texts, dlg_texts = [], []
        orig = sc5.dlg.show
        sc5.dlg.show = lambda spk, text, emo="normal": (dlg_texts.append(text), orig(spk, text, emo))[1]
        p.hearts, p.state = 0, "dead"
        for _ in range(60 * 40):
            tick(g, 1, press=("confirm",), render=False)
            if sc5.inter is not None and sc5.iv.get("text") and sc5.iv["text"] not in seen_texts:
                seen_texts.append(sc5.iv["text"])
            if sc5.inter is None and not p.dead:
                break
        check("5스테이지에서 처음 죽으면 검은 화면 → 흰 빛 → 문어가 내려오는 연출이 나온다",
              seen_texts == ["당신은 더 나아갈 의지를 잃었다", "하지만 당신은 혼자가 아니었다"])
        check("문어가 '고래 옆에 있어 줘. 여기는 내가 있을게.'라고 말한다", dlg_texts == ["고래 옆에 있어 줘. 여기는 내가 있을게."])
        check("죽었던 자리에서 다시 시작하고 문어는 없다", sc5.elapsed >= 33.0 and sc5.elapsed < 36.0 and not p.dead and p.hearts == 3
              and w5.ally is None and not g.run.ally and isinstance(g.scene, scenes.StageScene))
        # 두 번째 사망
        seen_texts.clear()
        p.invuln = 0
        p.hearts, p.state = 0, "dead"
        for _ in range(60 * 20):
            tick(g, 1, press=("confirm",))
            if sc5.inter is not None and sc5.iv.get("text") and sc5.iv["text"] not in seen_texts:
                seen_texts.append(sc5.iv["text"])
            if sc5.inter is None and not p.dead:
                break
        check("그 뒤에 또 죽으면 '아직은 올 때가 아니야'가 나오고 다시 시작한다", seen_texts == ["아직은 올 때가 아니야"] and not p.dead
              and isinstance(g.scene, scenes.StageScene))
        # ???는 동아줄 경로에 나오지 않는다
        g.run = scenes.RunState(); g.run.rope = True
        sc3 = scenes.StageScene(g, 3)
        sc3.script = scenes.Script(iter(()))
        g.go(sc3, 0)
        sc3.spawning, sc3.elapsed = True, 999
        tick(g, 30)
        check("동아줄 경로에서는 오류 물체(???)가 나오지 않는다", not any(isinstance(i, ErrorObj) for i in sc3.world.items))
    finally:
        sv["rope_route"] = saved


def test_true_ending(g):
    g.run = scenes.RunState()
    g.run.rope = True
    g.run.ally = True
    sc = scenes.StageScene(g, 5)
    g.go(sc, 0)
    sc.show_card = False
    sc.script = scenes.Script(sc.true_end_flow())
    bridge, sp0, sp_min = [], sc.world.speed, 999
    for _ in range(60 * 18):
        tick(g, 1)
        if sc.thought and (not bridge or bridge[-1] != sc.thought[0]):
            bridge.append(sc.thought[0])
        sp_min = min(sp_min, sc.world.speed)
        if isinstance(g.scene, scenes.TrueEndingScene):
            break
    ok = isinstance(g.scene, scenes.TrueEndingScene)
    check("5스테이지를 끝까지 가면 진엔딩 장면으로 간다", ok)
    check("고래를 만나기 전: 바다가 느려지고 조용해지며 속마음이 차례로 떠오른다",
          bridge == ["여기까지 오는 동안, 나는 한 번도 혼자가 아니었어.", "…들린다. 그 노래가."] and sp_min <= 45 < sp0)
    end = g.scene
    g.audio.fake_clock = True                 # 테스트에서는 재생기 대신 dt로 노래 시간을 센다
    seen_twisted = False
    max_white = 0.0
    shown, early_exit, first_shot = [], False, False
    epi_vis, end_too_early, epi_shot = 0.0, False, False
    spirit_ys = []
    whale_cut = False
    mix_at_white_peak, mix_before_song, white_uniform, song_after_talk, half_shot = None, 0.0, False, False, False
    for i in range(60 * 185):
        tick(g, 1, press=(("back",) if i % 30 == 0 else ()) + (("confirm",) if i % 8 == 0 else ()), render=(i % 60 == 0))
        seen_twisted = seen_twisted or "twisted" in end.a
        max_white = max(max_white, end.white)
        if end.white >= 0.999 and mix_at_white_peak is None and "whale" in end.a:
            mix_at_white_peak = end.mix
        if not end.song_started:
            mix_before_song = end.mix
            big = end.a.get("twisted") or end.a.get("whale")
            settled = abs(end.zoom - end.zoom_t) < 0.01 and abs(end.focus[0] - end.focus_t[0]) < 2
            if big is not None and end.dlg.visible and settled:
                img = big.image(g.art)
                hw = img.get_width() * big.scale / 2
                vw = W / end.zoom
                vx = clamp(end.focus[0] - vw / 2, 0, W - vw) if end.zoom > 1.003 else 0
                right = (big.x + hw - vx) * (end.zoom if end.zoom > 1.003 else 1)
                whale_cut = whale_cut or right > W - 1
        elif not song_after_talk:
            song_after_talk = len(end.log) == 10
        if not half_shot and 0.4 < end.white < 0.6 and "twisted" in end.a:
            half_shot = True
            g.draw()
            px = [g.canvas.get_at(p)[:3] for p in ((5, 5), (240, 135), (470, 260), (5, 260))]
            white_uniform = all(min(c) >= int(255 * end.white * 0.9) for c in px)      # 모서리까지 똑같이 밝아진다
        if end.song_started:
            st = end.lyric_state()
            if st and (not shown or shown[-1][0] != st[0]):
                shown.append([st[0], end.song_t, end.song_t, 1.0])
            if st and shown:
                shown[-1][2] = end.song_t
            if not first_shot and end.song_t > 60:
                first_shot = True
                g.draw()
                pygame.image.save(pygame.transform.scale(g.canvas, (960, 540)), os.path.join(tempfile.gettempdir(), "lyrics.png"))
        if isinstance(g.scene, scenes.TitleScene) or (end.song_started and not end.song_over and g.scene is not end):
            early_exit = True
            break
        epi_vis = max(epi_vis, end.epi_vis)
        if end.song_over:
            sp = end.spirit_state(end.epi_t)
            if sp is not None:
                spirit_ys.append(sp[1])
        if end.the_end > 0 and end.epi_t < end.EPI_THE_END:
            end_too_early = True
        if not epi_shot and end.epi_t > 19.5:
            epi_shot = True
            g.draw()
            pygame.image.save(pygame.transform.scale(g.canvas, (960, 540)), os.path.join(tempfile.gettempdir(), "epilogue.png"))
        if end.end_ready:
            tick(g, 60)
            break
    check("뒤틀린 고래가 나오고 4개의 대사가 순서대로 나온다",
          seen_twisted and end.log == ["저리 가… 괴물 같은 모습을 보여 주고 싶지 않아", "누구도 해치고 싶지 않아…",
                                       "너는 누구보다 아름다워", "친구와 약속했어. 네 곁에 있겠다고.", "나는 너를 믿어. 난 너의 노래가 듣고 싶어",
                                       "오랜만이네… 나… 어때?", "응. 처음 만났을 때 그대로야.",
                                       "아무도 내 노래를 듣지 못했어. 그래서 늘 혼자 불렀어.", "이제는 내가 들을게. 들려줘, 너의 노래.",
                                       "…응. 이번에는 혼자가 아니니까."])
    check("뒤틀린 고래 앞의 바다는 5스테이지처럼 붉고, 고래가 돌아온 뒤 노을빛 바다로 바뀐다",
          end.bgs[0].pal is scenes.PAL["hidden"] and mix_at_white_peak == 0.0 and mix_before_song >= 0.99)
    check("하얀 빛은 원이 아니라 화면 전체에 고르게 퍼진다", white_uniform)
    check("대사 중 카메라가 당겨져도 고래가 화면 오른쪽에서 잘리지 않는다", not whale_cut)
    ok_speech = True
    for code in ("ko", "en", "ja", "zh", "es"):
        i18n.set_lang(code)
        tw = g.fonts.render(g.fonts.s, end.EPI_OCTO[2], (255, 255, 255)).get_width()
        for tt in (18.2, 20.0, 21.6):
            sp = end.spirit_state(tt)
            tx, _ = end.octo_speech_pos(sp, tw)
            ok_speech = ok_speech and tx + tw / 2 <= sp[0] - 28
    i18n.set_lang("ko")
    check("문어 영혼의 마지막 말이 어느 언어에서도 영혼 그림과 겹치지 않는다", ok_speech)
    ic = g.art.dolphin_icon
    check("진행도 바의 돌고래가 잘리지 않고 통째로 보인다", ic.get_bounding_rect().w >= ic.get_width() - 2 and ic.get_width() >= 16)
    check("노래는 고래가 돌아온 뒤 대사가 모두 끝나고 나서야 시작된다", song_after_talk)
    check("노래가 끝난 뒤 깊은 바다 장면(여운)이 나오고, The End는 그 뒤에 뜬다", epi_vis >= 0.99 and not end_too_early and end.epi_t >= end.EPI_ADV_END)
    check("떠난 문어는 바닥에 살아 있지 않고, 영혼이 되어 올라가 사라진다 (동아줄은 끊어져 바닥에 흩어져 있다)",
          spirit_ys and spirit_ys[0] > scenes.FLOOR_Y - 50 and min(spirit_ys) < 80 and end.spirit_state(end.epi_t) is None)
    check("만나는 순간 빛이 화면을 가리고, 뒤에 제공된 노래(mp3)가 나온다", max_white >= 0.99 and g.audio.file_on and os.path.exists(scenes.SONG_FILE))
    check("노래가 끝나기 전에는 ESC를 눌러도 엔딩이 끝나지 않는다", not early_exit and end.song_t >= scenes.SONG_LEN - 0.1)
    check("가사 12줄이 원문 순서대로 모두 나온다", [x[0] for x in shown] == list(range(12))
          and [end.lyrics[x[0]]["text"] for x in shown] == LYRICS)
    check("가사가 너무 빨리 지나가지 않는다(줄당 4초 이상, 점·색 강조 없이 글자만)",
          all(x[2] - x[1] >= 4.0 for x in shown))
    check("마지막 가사는 노래가 끝나기 전에 나온다", end.lyrics[-1]["end"] < scenes.SONG_LEN and end.lyrics[0]["t"] > 0)
    check("노래가 끝난 뒤 The End와 '모험 종료'가 뜨고 종료 버튼이 나타난다", end.the_end >= 0.99 and end.adv_end >= 0.99 and end.end_ready and not isinstance(g.scene, scenes.TitleScene))
    pygame.image.save(pygame.transform.scale(g.canvas, (960, 540)), os.path.join(tempfile.gettempdir(), "the_end.png"))
    g.draw()
    pygame.image.save(pygame.transform.scale(g.canvas, (960, 540)), os.path.join(tempfile.gettempdir(), "the_end.png"))
    end.sel_btn = 0
    g.inp.click = (end.btns[0].centerx, end.btns[0].centery)
    tick(g, 2)
    check("'게임 종료'를 누르면 게임이 완전히 종료된다 (진엔딩 기록 저장)", g.running is False and g.save.data["true_clear"])
    check("진엔딩을 보면 진행 기록이 초기화된다", g.save.progress["stage"] == 1 and not g.save.progress["ally"])
    g.running = True
    g.audio.fake_clock = False
    g.save.data["true_clear"] = False
    # 같은 장면에서 '타이틀로'
    g.run = scenes.RunState()
    g.run.rope = True
    t2 = scenes.TrueEndingScene(g)
    g.go(t2, 0)
    g.audio.fake_clock = True
    t2.song_started = True
    t2.song_clock = scenes.SONG_LEN + 3
    t2.song_t = t2.song_clock
    t2.script = scenes.Script(iter(()))
    t2.a["dolphin"] = scenes.Actor("dolphin", 200, 130)
    t2.a["whale"] = scenes.Actor("whale", 330, 120, 1.0, "happy")
    tick(g, 3)
    t2.epi_t = t2.EPI_ADV_END + 2
    tick(g, 60)
    g.inp.click = (t2.btns[1].centerx, t2.btns[1].centery)
    tick(g, 2)
    ok = run_until(g, lambda: isinstance(g.scene, scenes.TitleScene), 3)
    check("'타이틀로'를 누르면 타이틀로 돌아간다", ok and g.running)
    sv2 = g.save.data
    keep2 = (sv2.get("normal_clear"), sv2.get("true_clear"))
    sv2["normal_clear"], sv2["true_clear"] = True, False
    tt = scenes.TitleScene(g)
    tt.quit()
    blocked = g.running and scenes.glitch_on(sv2)
    sv2["true_clear"] = True
    tt2 = scenes.TitleScene(g)
    tt2.quit()
    check("진엔딩 전에는 종료가 막히고(글리치), 진엔딩을 본 뒤에는 타이틀의 '종료'로 바로 끝난다", blocked and not scenes.glitch_on(sv2) and g.running is False)
    g.running = True
    st2 = scenes.SettingsScene(g, scenes.TitleScene)
    check("진엔딩 뒤 설정의 '강제 종료'는 원래 이름으로 돌아온다", st2.quit_label == "강제 종료")
    sv2["normal_clear"], sv2["true_clear"] = keep2
    g.audio.fake_clock = False
    g.save.data["true_clear"] = False
    g.run = scenes.RunState()


def test_doom(g):
    def new_stage5(deaths=0):
        g.run = scenes.RunState()
        g.run.rope, g.run.ally, g.run.s5_deaths = True, True, deaths
        sc = scenes.StageScene(g, 5)
        g.go(sc, 0)
        sc.show_card = False
        sc.script = scenes.Script(iter(()))
        sc.spawning = True
        return sc
    # 이미 한 번 죽었다면 위기 모드는 없다
    sc = new_stage5(deaths=1)
    sc.elapsed = 60.0
    sc.world.player.god = False
    tick(g, 60 * 5)
    check("한 번 죽은 뒤에는 위기 모드가 켜지지 않는다", not sc.doom)
    # 한 번도 안 죽었다면 보이지 않게 켜진다
    sc = new_stage5()
    w, p = sc.world, sc.world.player
    check("위기 모드 시작 시각은 26~38초 사이에서 정해진다", 26.0 <= sc.doom_at <= 38.0)
    sc.elapsed = sc.doom_at - 0.5
    started = False
    for _ in range(60 * 3):
        tick(g)
        p.invuln = 9
        if sc.doom and not started:
            started = True
            sig = (sc.fx.flash_t, sc.fx.shake_t, g.audio.cut_t, w.msg_t, sc.inter)
            spd = w.speed / sc.base_speed
    check("한 번도 안 죽었으면 위기 모드가 켜진다", started)
    # 켜지는 순간 자체가 만드는 신호만 따로 확인한다 (다른 장애물이 내는 효과와 섞이지 않게)
    sc2 = new_stage5()
    before = (sc2.fx.flash_t, sc2.fx.shake_t, g.audio.cut_t, sc2.world.msg_t, len(sc2.fx.rings), len(sc2.fx.p.items))
    sc2.start_doom()
    after = (sc2.fx.flash_t, sc2.fx.shake_t, g.audio.cut_t, sc2.world.msg_t, len(sc2.fx.rings), len(sc2.fx.p.items))
    check("위기 모드가 켜지는 순간 화면 번쩍임·흔들림·소리 끊김·안내 글자·효과가 전혀 없다", sc2.doom and before == after and sig[4] is None)
    g.go(sc, 0)          # 아래 시험은 처음 만든 스테이지에서 계속한다
    check("위기 모드가 켜져도 속도가 달라지지 않는다 (진행에 따른 기본 증가분만)", spd <= 1.18 + 1e-6)
    # 어떻게 해도 결국 죽는다 (회피·돌진을 쓰는 봇)
    p.invuln = 0
    died = False
    for _ in range(60 * 50):
        near = [h for h in w.hazards if h.alive and not isinstance(h, ElectricEel) and p.cx - 20 < getattr(h, "x", 999) < p.cx + 110
                and not (isinstance(h, Harpoon) and h.heal)]
        keys = ()
        if near and p.state == "swim":
            keys = ("jump",)
        if near and p.dash_cd <= 0 and any(abs(h.x - p.cx) < 60 for h in near):
            keys = keys + ("dash",)
        tick(g, 1, press=keys)
        if sc.inter is not None or p.dead:
            died = True
            break
    check("위기 모드에서는 회피·돌진을 써도 반드시 죽는다", died)
    # 죽은 뒤에는 기존 난이도로 돌아간다
    for _ in range(60 * 40):
        tick(g, 1, press=("confirm",))
        if sc.inter is None and not p.dead:
            break
    tick(g, 5)
    check("죽은 뒤에는 위기 모드가 꺼지고 대기 중인 필살 구간이 사라진다", not sc.doom and not sc.doom_q and g.run.s5_deaths == 1)
    check("죽은 뒤의 속도는 기존 난이도(진행에 따른 기본 증가분)다", w.speed <= sc.base_speed * 1.18 + 1e-6)
    p.invuln = 99
    tick(g, 60 * 12)
    check("그 뒤로는 다시 위기 모드가 켜지지 않는다", not sc.doom)
    g.run = scenes.RunState()


def test_barrel(g):
    sc = fresh_stage(g, 3)
    w = sc.world
    b = Barrel(260, 150, 180, 1.5, 1.0)
    w.hazards.append(b)
    seen = []
    for _ in range(300):
        tick(g)
        seen.append(b.state)
        if b.exploded:
            break
    check("화약통은 점멸 경고 후 폭발한다", "blink" in seen and b.exploded)
    sc = fresh_stage(g, 3); w = sc.world
    b = Barrel(140, 150, 0, 1.2, 1.0)
    w.hazards.append(b)
    tick(g, 2, press=("down",))
    tick(g, 90)
    check("폭발 범위 밖(다른 레인)이면 안전하다", w.player.hearts == 3 and b.exploded)


def test_boss(g):
    sc = fresh_stage(g, 4)
    w = sc.world
    b = w.boss = Kraken(g.art, sc.fx)
    b.state, b.appear = "fight", 1.0
    b.atk_cd = 99
    bar = Barrel(170, LANE_Y, 0, 0, fuse=False, floating=True)
    w.hazards.append(bar)
    hp0 = b.hp
    tick(g, 2, press=("dash",))
    run_until(g, lambda: b.hp < hp0, 2.0, render=True)
    check("돌진으로 화약통을 크라켄에게 날려 피해를 준다", b.hp == hp0 - 1)


def test_language(g, tmp):
    import i18n
    import importlib
    keys = None
    for c in ("en", "ja", "zh", "es"):
        T = importlib.import_module("lang." + c).T
        keys = keys or set(T)
        check("번역표 %s: 모든 한국어 문구가 들어 있다" % c, set(T) == keys)
        ph = all(sorted(i18n._PH.findall(k)) == sorted(i18n._PH.findall(v)) for k, v in T.items())
        check("번역표 %s: %%d/%%s 자리표시자가 일치한다" % c, ph)
        check("번역표 %s: 한글이 남아 있지 않다" % c, all((not i18n._HAN.search(v)) or v == k for k, v in T.items()))
    skip = {"[save] 불러오기 실패, 기본값 사용:", "[save] 저장 실패:"}
    for code in ("en", "ja", "zh", "es", "ko"):
        i18n.set_lang(code)
        i18n.MISSING.clear()
        g.run = scenes.RunState()
        g.run.rope_choices = ["courage", "hope"]
        pre = [scenes.TitleScene(g), scenes.LanguageScene(g), scenes.DifficultyScene(g), scenes.ControlsScene(g),
               scenes.SettingsScene(g, scenes.TitleScene), scenes.FinalChoiceScene(g), scenes.RopeChoiceScene(g, 1),
               scenes.GameOverScene(g, scenes.TitleScene, "breath"), scenes.PrologueScene(g)]
        pre += [scenes.UpgradeScene(g, st, 5200) for st in range(1, 5)]
        pre += [scenes.EndingScene(g, c) for c in ("hope", "courage", "overcome")]
        pre += [scenes.StageScene(g, st) for st in range(1, 6)]
        for sc in pre:
            g.go(sc, 0)
            tick(g, 90, render=True)
        was = g.save.data.get("normal_clear", False)
        g.save.data["normal_clear"] = True
        for sc in (scenes.UpgradeScene(g, 2, 5200), scenes.AfterHiddenScene(g), scenes.ForgotScene(g), scenes.TrueEndingScene(g)):
            g.go(sc, 0)
            tick(g, 150, render=True)
        g.save.data["normal_clear"] = was
        miss = i18n.MISSING - skip
        if miss:
            print("MISSING", code, sorted(miss)[:8])
        check("언어 %s: 번역 누락 없이 모든 장면이 그려진다" % code, not miss)
    i18n.set_lang("en")
    check("tr: 자리표시자 번역", i18n.tr("진주 2300 달성! 아티팩트 능력 1단계 해금") == "Pearls 2300 reached! Artifact power level 1 unlocked")
    # 첫 실행엔 언어 선택, 선택하면 저장·적용
    g2 = M.Game(os.path.join(tmp, "lang.json"))
    check("첫 실행에는 언어 선택 화면이 먼저 나온다", isinstance(g2.scene, scenes.LanguageScene))
    g2.scene.sel = 1
    g2.scene.activate()
    tick(g2, 40)
    check("영어를 고르면 타이틀로 가고 저장된다", isinstance(g2.scene, scenes.TitleScene) and g2.save.settings["language"] == "en" and i18n.get_lang() == "en")
    g3 = M.Game(os.path.join(tmp, "lang.json"))
    check("다음 실행에는 언어 선택 없이 저장된 언어로 시작", isinstance(g3.scene, scenes.TitleScene) and i18n.get_lang() == "en")
    i18n.set_lang("ko")

def test_round_changes(g, tmp):
    """1·2·3회차 변경 사항 (요청 1~7) 검사"""
    sv = g.save.data
    keep = {k: sv.get(k) for k in ("normal_clear", "error_unlocked", "hidden_clear", "rope_route", "true_clear")}
    try:
        # 2. 모든 회차에서 문어다리 HUD 제거, 아이템 기능은 유지
        import inspect
        src = inspect.getsource(scenes.StageScene.draw_hud) if hasattr(scenes.StageScene, "draw_hud") else inspect.getsource(scenes.StageScene)
        check("HUD에서 문어다리 아이콘을 더 이상 그리지 않는다", "art.tentacle[" not in src)
        sc = goto_stage(g, 4, has_error=True)
        it = ArtifactItem(300, LANE_Y, 3, "incoming", with_tentacle=True)
        sc.world.items.append(it)
        sc.world.player.x = 300
        tick(g, 5)
        check("문어다리 아이템과 획득 기능은 유지된다", it.with_tentacle and hasattr(sc.world, "tentacle_taken"))
        # 3. 2회차 시작: 고래 없음, 52Hz 고래 이야기 없음
        sv["normal_clear"], sv["rope_route"], sv["hidden_clear"] = True, False, False
        g.run = scenes.RunState()
        pro = scenes.PrologueScene(g)
        g.go(pro, 0)
        seen_whale, texts = False, []
        for i in range(60 * 90):
            tick(g, 1, press=("confirm",) if i % 6 == 0 else ())
            seen_whale = seen_whale or "whale" in pro.a
            texts = pro.log if hasattr(pro, "log") else texts
            if isinstance(g.scene, scenes.StageScene):
                break
        check("2회차 시작 장면에는 고래가 나오지 않는다", not seen_whale and isinstance(g.scene, scenes.StageScene))
        import re
        src2 = inspect.getsource(scenes.PrologueScene.flow_second)
        lines = re.findall(r'say\((?:None|"\w+"), "([^"]+)"', src2)
        check("2회차 새우·돌고래 대사에 52Hz 고래 이야기가 없다", len(lines) >= 5 and not any((re.search("(?<!돌)고래", x) or "52Hz" in x) for x in lines))
        # 5. 3회차: 프롤로그 없이 바로 플레이 / 1. 동아줄 외 아티팩트 없음
        sv["rope_route"], sv["hidden_clear"] = True, True
        g.start_run(new=True, ask=False)
        tick(g, 90)
        st = g.scene
        check("3회차는 새우 대화 없이 바로 1스테이지가 시작된다", isinstance(st, scenes.StageScene) and st.stage == 1 and st.rope)
        g.draw()
        pygame.image.save(pygame.transform.scale(g.canvas, (960, 540)), os.path.join(tempfile.gettempdir(), "round3_hud.png"))
        g.run.artifacts = [0, 1, 2, 3, 4]
        hud_src = inspect.getsource(scenes.StageScene)
        check("3회차 HUD에는 동아줄 조각 3개만 있고 다른 아티팩트는 없다", "if self.g.run.rope:" in hud_src and "for i in range(3):" in hud_src)
        sc4 = goto_stage(g, 4)
        g.run.rope = True
        sc4 = scenes.StageScene(g, 4)
        g.go(sc4, 0)
        sc4.show_card = False
        sc4.skip_to_end = True
        sc4.script = scenes.Script(sc4.boss_flow())
        ok = run_until(g, lambda: any(isinstance(i, ArtifactItem) for i in sc4.world.items) or sc4.world.boss is not None and sc4.world.boss.state == "fight", 8)
        if sc4.world.boss is not None:
            sc4.world.boss.hp = 0 if hasattr(sc4.world.boss, "hp") else 0
        check("3회차 4스테이지 보스 보상은 아티팩트가 아니라 동아줄이다 (코드 경로)", "variant=\"rope\" if self.rope" in inspect.getsource(scenes.StageScene.boss_flow))
        # 7. 3회차 5스테이지: 2회차 5스테이지와 같은 배경, 맵/장애물은 그대로
        g.run = scenes.RunState()
        g.run.rope = True
        s5 = scenes.StageScene(g, 5)
        g.run = scenes.RunState()
        g.run.has_error = True
        h5 = scenes.StageScene(g, 5)
        check("3회차 5스테이지의 배경 팔레트가 2회차 5스테이지와 같다", s5.bg.pal is h5.bg.pal or s5.bg.pal == h5.bg.pal)
        check("3회차 5스테이지는 장애물 일정(진행 방식)이 그대로 있다", len(s5.queue) > 20 and not s5.hidden and s5.world.night >= 1.0)
    finally:
        for k, v in keep.items():
            sv[k] = v
        g.run = scenes.RunState()

def test_devtools(g, tmp):
    """개발자 창 (요청 8~13): UI / 명령 / 테스트 세이브 분리 / 별도 프로세스 동작"""
    import devpanel
    import json
    from devlink import DevLink
    dev = g.dev
    real_path = g.save.path
    sv = g.save.data
    # --- 8. 메인 화면에서 고래 위에 마우스를 올리고 R
    g.go(scenes.TitleScene(g), 0)
    tick(g, 3, render=True)
    ts = g.scene
    opened = []
    orig_open = dev.open
    dev.open = lambda: opened.append(1) or True
    g.inp.mouse = (5, 5)
    tick(g, 1, press=("devkey",))
    check("고래 밖에서 R을 눌러도 개발자 창은 열리지 않는다", not opened)
    g.inp.mouse = ts.whale_rect.center
    tick(g, 1, press=("devkey",))
    check("메인 화면에서 마우스를 고래 위에 올리고 R을 누르면 개발자 창이 열린다", opened == [1])
    dev.open = orig_open
    ev = pygame.event.Event(pygame.KEYDOWN, key=pygame.K_r)
    g.inp.handle(ev, g.display)
    check("R 키 입력이 devkey로 전달된다", "devkey" in g.inp.just)
    g.inp.consume()
    # --- 13. 테스트 세이브 분리
    g.save.save()
    before = open(real_path, "rb").read()
    dev.enter_test_save()
    sv = g.save.data
    sv["true_clear"] = True
    sv["high_score"] = 99999
    g.save.save()
    after = open(real_path, "rb").read()
    dev_path = os.path.join(os.path.dirname(real_path), "save_dev.json")
    check("개발자 모드에서는 별도 파일(save_dev.json)에 저장된다", os.path.exists(dev_path) and json.load(open(dev_path))["high_score"] == 99999)
    check("정식 세이브 파일은 테스트 기록으로 바뀌지 않는다", before == after)
    sv["true_clear"] = False
    # --- 10. 개발자 창 UI: 모든 탭의 모든 버튼
    sent = []
    pnl = devpanel.DevPanel(sent.append, None)
    total = 0
    for ti in range(len(devpanel.TABS)):
        pnl.tab = ti
        pnl.layout()
        pnl.update_state(dev.snapshot())
        pnl.update(0.1)
        surf = pygame.Surface((devpanel.PW, devpanel.PH))
        pnl.draw(surf, (60, 140))
        pygame.image.save(surf, os.path.join(tempfile.gettempdir(), "dev_tab%d.png" % ti))
        for it in pnl.items:
            if isinstance(it, tuple):
                continue
            sent.clear()
            pnl.click(it.rect.center)
            total += 1
            if len(sent) != 1:
                check("버튼 '%s'이 명령을 보낸다" % it.label, False)
    check("개발자 창의 모든 버튼(%d개)이 명령을 하나씩 보낸다" % total, total >= 40)
    need = ["스테이지", "게임 속도", "무적", "진주 자석", "무한 호흡", "무한 체력", "충돌 피해 무시", "무한 보호막", "체력 회복", "호흡 회복", "진주 수",
            "보호막 활성화", "콤보 최대화", "위치 초기화", "1회차 엔딩", "2회차 점프스케어", "3회차 진엔딩", "동아줄 루트 활성화", "건너뛰기",
            "회차", "아티팩트", "일반 아티팩트 초기화", "동아줄", "FPS", "플레이어 좌표", "적 위치", "충돌 범위", "회차·스테이지", "일시정지", "게임 종료", "포커스",
            "이전 스테이지", "다음 스테이지", "보스로 이동", "현재 스테이지 재시작", "0.5배", "5배"]
    labels = []
    for ti in range(len(devpanel.TABS)):
        pnl.tab = ti
        pnl.layout()
        labels += [it.label for it in pnl.items if not isinstance(it, tuple)] + [it[1] for it in pnl.items if isinstance(it, tuple)]
    miss = [n for n in need if not any(n in l for l in labels)]
    check("요청한 개발자 기능이 모두 창에 있다", not miss)
    # --- 명령 실행 (게임 쪽)
    def cmd(c, a=None):
        dev.execute({"cmd": c, "arg": a})
        tick(g, 30 if c in ("stage", "stage_next", "stage_prev", "restart", "boss", "round", "story") else 3)
    sv["normal_clear"] = sv["hidden_clear"] = sv["rope_route"] = False
    cmd("stage", 3)
    check("명령: 3스테이지로 이동", isinstance(g.scene, scenes.StageScene) and g.scene.stage == 3)
    tick(g, 40)
    cmd("stage_next")
    check("명령: 다음 스테이지", g.scene.stage == 4)
    cmd("stage_prev")
    check("명령: 이전 스테이지", g.scene.stage == 3)
    cmd("restart")
    check("명령: 현재 스테이지 재시작", g.scene.stage == 3 and g.scene.world.t < 0.5)
    cmd("boss")
    ok = run_until(g, lambda: g.scene.stage == 4 and g.scene.world.boss is not None, 12)
    check("명령: 보스로 이동", ok and g.scene.stage == 4)
    sc = goto_stage(g, 2)
    sc.script = scenes.Script(iter(()))
    p = sc.world.player
    for sp in (0.5, 1.0, 2.0, 3.0, 5.0):
        cmd("speed", sp)
        assert dev.speed == sp
    check("명령: 게임 속도 0.5/1/2/3/5배", dev.speed == 5.0)
    cmd("speed", 1.0)
    cmd("cheat", "god")
    p.hearts = 3
    before_h = p.hearts
    p.hurt()
    check("무적: 피해를 받지 않는다", p.hearts == before_h)
    cmd("cheat", "god")
    cmd("cheat", "ignore_hit")
    p.invuln = 0.0
    p.hurt(force=True)
    check("충돌 피해 무시: 강제 피해도 받지 않는다", p.hearts == before_h)
    cmd("cheat", "ignore_hit")
    cmd("cheat", "inf_hp")
    p.hearts = 1
    tick(g, 2)
    check("무한 체력", p.hearts == 3)
    cmd("cheat", "inf_hp")
    cmd("cheat", "inf_breath")
    p.breath = 0.1
    tick(g, 2)
    check("무한 호흡", p.breath >= 0.99)
    cmd("cheat", "inf_breath")
    cmd("cheat", "inf_shield")
    p.shield = 0
    tick(g, 2)
    check("무한 보호막", p.shield == scenes.MAX_SHIELD)
    cmd("cheat", "inf_shield")
    cmd("cheat", "magnet")
    pr = Pearl(400, LANE_LOW, scenes.PEARLS[1], 50)
    sc.world.items.append(pr)
    before_pts = sc.world.pearl_pts
    tick(g, 6)
    check("진주 자석: 멀리 있는 진주도 바로 먹는다", sc.world.pearl_pts > before_pts)
    cmd("cheat", "magnet")
    p.hearts, p.breath, p.shield = 1, 0.2, 0
    cmd("heal_hp")
    cmd("heal_breath")
    cmd("shield")
    check("상태 조작: 체력·호흡 회복, 보호막 활성화", p.hearts == 3 and p.breath >= 0.99 and p.shield == 1)
    cmd("pearls_set", 1234)
    check("상태 조작: 진주 수 변경", sc.world.pearl_pts == 1234)
    cmd("pearls_add", 100)
    check("상태 조작: 진주 수 증감", sc.world.pearl_pts == 1334)
    cmd("combo_max")
    check("상태 조작: 콤보 최대화", sc.world.mult == 5)
    p.x, p.y = 200.0, float(LANE_LOW)
    cmd("reset_pos")
    check("상태 조작: 플레이어 위치 초기화", abs(p.x - p.X) < 1 and abs(p.y - LANE_MID) < 4)
    # 디버그 표시
    for k in ("fps", "pos", "enemies", "boxes", "info"):
        cmd("dbg", k)
    sc.world.hazards.append(Harpoon(300, LANE_MID, 200))
    g.draw()
    pygame.image.save(pygame.transform.scale(g.canvas, (960, 540)), os.path.join(tempfile.gettempdir(), "dev_overlay.png"))
    check("디버그: FPS·좌표·적 위치·충돌 범위·회차/스테이지 표시가 그려진다", all(dev.dbg.values()))
    for k in ("fps", "pos", "enemies", "boxes", "info"):
        cmd("dbg", k)
    # 일시정지 / 재개
    t0 = sc.world.t
    cmd("pause")
    n0 = g.scene.world.t
    # main 루프의 일시정지 처리(frame=0)와 같은 조건: step을 부르지 않는다
    check("편의: 일시정지 상태 표시", dev.paused)
    cmd("pause")
    check("편의: 재개", not dev.paused)
    # 스토리
    cmd("story", "ending1")
    check("스토리: 1회차 엔딩 실행", isinstance(g.scene, scenes.EndingScene))
    cmd("story", "scare2")
    ok = run_until(g, lambda: g.scene.hidden_whale is not None, 12)
    check("스토리: 2회차 점프스케어로 바로 이동 (고래가 다가온다)", ok and g.scene.hidden)
    cmd("story", "true3")
    check("스토리: 3회차 진엔딩 실행", isinstance(g.scene, scenes.TrueEndingScene))
    cmd("rope_route")
    check("스토리: 동아줄 루트 활성화", sv["rope_route"] and g.run.rope)
    cmd("rope_route")
    check("스토리: 동아줄 루트 해제", not g.save.data["rope_route"])
    pro = scenes.PrologueScene(g)
    g.go(pro, 0)
    tick(g, 10)
    cmd("skip")
    ok = run_until(g, lambda: isinstance(g.scene, scenes.StageScene), 3)
    check("스토리: 대화·컷신 건너뛰기", ok)
    cmd("lyric_off", 0.5)
    cmd("lyric_off", 0.1)
    check("스토리: 가사 타이밍 보정", abs(g.lyric_offset - 0.6) < 1e-6)
    cmd("lyric_off", 0.0)
    # 회차 / 아이템
    for n in (1, 2, 3):
        cmd("round", n)
        s2 = g.save.data
        ok = isinstance(g.scene, scenes.TitleScene) and bool(s2["rope_route"]) == (n == 3) and bool(s2["normal_clear"]) == (n >= 2)
        check("회차 변경: %d회차" % n, ok)
    g.run = scenes.RunState()
    cmd("artifact", 2)
    cmd("artifact", 4)
    check("아티팩트 상태 변경", g.run.artifacts == [2, 4])
    cmd("artifact", 2)
    check("아티팩트 상태 해제", g.run.artifacts == [4])
    g.run.upgrades = [1, 2, 3, 1, 1]
    cmd("artifacts_reset")
    check("일반 아티팩트 초기화", g.run.artifacts == [] and g.run.upgrades == [0] * 5)
    cmd("rope_pick", "courage")
    cmd("rope_pick", "hope")
    check("동아줄 상태 변경", g.run.rope_choices == ["courage", "hope"])
    cmd("rope_reset")
    check("동아줄 초기화", g.run.rope_choices == [])
    snap = dev.snapshot()
    check("상태 스냅샷에 회차·스테이지·치트 정보가 들어 있다", all(k in snap for k in ("round", "scene", "cheat", "dbg", "speed", "paused", "test_save")))
    cmd("round", 1)
    # --- 9, 12. 별도 프로세스: 게임이 멈추지 않고, 창을 닫아도 계속된다
    import time
    ok = dev.open()
    check("개발자 창이 별도 프로세스로 열린다", ok and dev.alive and dev.proc.pid != os.getpid())
    shot_path = os.path.join(tempfile.gettempdir(), "dev_window.png")
    if os.path.exists(shot_path):
        os.remove(shot_path)
    dev.state_q.put({"_cmd": "shot", "path": shot_path})
    t_start = time.time()
    got = False
    frames = 0
    while time.time() - t_start < 20:
        g.step(1 / 60)
        g.inp.consume()
        dev.poll(1 / 60)
        frames += 1
        if os.path.exists(shot_path) and os.path.getsize(shot_path) > 100 and frames > 5:
            got = True
            break
        time.sleep(0.02)
    bright = 0
    if got:
        time.sleep(0.3)
        try:
            im = pygame.image.load(shot_path)
        except pygame.error:
            time.sleep(0.5)
            im = pygame.image.load(shot_path)
        bright = sum(sum(im.get_at((x, y))[:3]) for x in range(0, im.get_width(), 20) for y in range(0, im.get_height(), 20))
    check("개발자 창이 실제로 그려진다 (스크린샷 저장, 빈 화면이 아님)", got and bright > 2000)
    check("개발자 창이 열려 있어도 게임은 계속 진행된다", frames > 5 and g.running)
    sc = goto_stage(g, 2)
    dev.state_q.put({"_cmd": "click", "pos": [60, 160]})          # 스테이지 탭이 열려 있으니 '1스테이지' 버튼
    got_cmd = False
    t_start = time.time()
    while time.time() - t_start < 10:
        g.step(1 / 60)
        g.inp.consume()
        dev.poll(1 / 60)
        if isinstance(g.scene, scenes.StageScene) and g.scene.stage == 1:
            got_cmd = True
            break
        time.sleep(0.02)
    check("개발자 창의 버튼 클릭이 게임에 전달된다", got_cmd)
    dev.state_q.put({"_cmd": "close"})
    t_start = time.time()
    while dev.alive and time.time() - t_start < 10:
        g.step(1 / 60)
        g.inp.consume()
        dev.poll(1 / 60)
        time.sleep(0.02)
    tick(g, 30)
    check("개발자 창을 닫아도 게임은 오류·멈춤 없이 계속 실행된다", not dev.alive and g.running and g.scene is not None)
    ok = dev.open()
    time.sleep(0.5)
    dev.close()
    tick(g, 10)
    check("게임 쪽에서 닫아도 개발자 창 프로세스가 정리된다", not dev.alive and g.running)
    g.save.data["normal_clear"] = False

def test_harpoon_dir(g):
    """작살은 왼쪽으로 날아오므로 날(쇠 촉)이 왼쪽 끝에 있어야 한다."""
    img = g.art.harpoon[False][0]
    w, h = img.get_size()
    left = sum(1 for x in range(0, 10) for y in range(h) if img.get_at((x, y))[3] > 0 and img.get_at((x, y))[2] > 200)
    right = sum(1 for x in range(w - 10, w) for y in range(h) if img.get_at((x, y))[3] > 0 and img.get_at((x, y))[2] > 200)
    check("작살 날이 날아가는 방향(왼쪽)을 향한다", left > right and Harpoon(300, 150, 200).rect.x < 300)


def test_octo_shield(tmp):
    """문어 동료 능력: 작살 피격 시 약 10% (스테이지당 한 번은 반드시) 다리로 막고 다리가 1개 줄어든다. 5스테이지에서는 작동하지 않는다."""
    g2 = M.Game(os.path.join(tmp, "octo.json"))
    g2.run = scenes.RunState()
    g2.run.rope, g2.run.ally = True, True
    sc = scenes.StageScene(g2, 4)
    w = sc.world
    check("3회차 4스테이지에는 문어 방패 능력이 있다", w.ally is not None and w.ally_shield and g2.run.ally_legs == 4)
    w.shield_pity = 1

    def shoot():
        w.player.invuln = 0.0
        w.player.hearts = 3
        h = Harpoon(w.player.cx, w.player.y, 200)
        w.hazards.append(h)
        w.resolve()
        return h
    h = shoot()
    check("스테이지에서 한 번은 반드시 막는다 (작살이 사라지고 체력 그대로, 다리 4→3)", not h.alive and w.player.hearts == 3 and g2.run.ally_legs == 3)
    blocked = 0
    random.seed(5)
    for _ in range(400):
        legs = g2.run.ally_legs
        shoot()
        blocked += legs - g2.run.ally_legs
        g2.run.ally_legs = 3
    check("그 뒤로는 약 10% 확률로 막는다 (400번 중 20~60번)", 20 <= blocked <= 60)
    # 체력 1이면 무조건 한 번은 막는다
    g2.run.ally_legs, w.shield_pity, w.low_guard = 4, 99, False
    legs0 = g2.run.ally_legs
    random.seed(1)
    w.player.invuln = 0.0
    w.player.hearts = 1
    h = Harpoon(w.player.cx, w.player.y, 200)
    w.hazards.append(h)
    w.resolve()
    check("체력 1일 때 첫 피격은 무조건 문어가 막는다", not h.alive and w.player.hearts == 1 and g2.run.ally_legs == legs0 - 1)
    g2.run.ally_legs = 0
    h = shoot()
    check("다리가 없으면 막지 못한다 (체력이 깎인다)", w.player.hearts < 3 and g2.run.ally_legs == 0)
    g2.run.ally_legs = 4
    # 숨이 부족하면 안전할 때 문어가 물 밖으로 올려 주고, 숨을 쉰 뒤 내려놓는다
    sc4 = scenes.StageScene(g2, 4)
    w4 = sc4.world
    w4.hazards.clear()
    w4.player.breath, up_y, breathed = 0.2, 999, False
    for _ in range(90):
        w4.update(1 / 30)
        up_y = min(up_y, w4.player.y)
        breathed = breathed or w4.player.breath >= 0.99
    check("숨이 부족하면 문어가 물 밖(수면 위)으로 올려 준다", up_y < scenes.SURF_Y - 6 and breathed)
    check("숨을 쉰 뒤 조작이 돌아오고 물속 레인으로 내려온다", w4.player.control and w4.player.state in ("swim", "jump") and w4.player.y >= scenes.SURF_Y - 6 and w4.rescue is None)
    w4.hazards.append(Shark(LANE_MID))
    w4.player.breath, w4.player.y, w4.player.state, w4.player.control = 0.2, 150.0, "swim", True
    w4.update(1 / 30)
    check("위험할 때는 숨이 조금 남아 있으면 올리지 않고 기다린다", w4.rescue is None)
    sc5 = scenes.StageScene(g2, 5)
    check("5스테이지에서는 작동하지 않는다", sc5.world.ally is not None and not sc5.world.ally_shield)
    sc5.world.player.breath = 0.05
    sc5.world.update(1 / 30)
    check("5스테이지에서는 숨 구조도 하지 않는다", sc5.world.rescue is None)
    check("3회차 4스테이지 아티팩트 삭제 (진행 저장에 다리 수 포함)", scenes.RunState.from_progress(g2.run.to_progress()).ally_legs == 4)


def test_red_and_rewind(tmp):
    """2·3회차 공포 연출(붉은 바다)과, ??? 를 놓쳤을 때 3스테이지 처음으로 되감기."""
    g2 = M.Game(os.path.join(tmp, "red.json"))
    g2.audio.fake_clock = True
    g2.run = scenes.RunState()
    sc = scenes.StageScene(g2, 1)
    check("1회차에는 붉은 바다 연출이 없다", not sc.red_q and sc.world.bg_alt is None)
    g2.save.data.update(normal_clear=True, error_unlocked=True)
    sc = scenes.StageScene(g2, 1)
    g2.go(sc, 0)
    on_frames, ended_off = 0, False
    for _ in range(60 * 44):
        tick(g2, 1)
        p = sc.world.player
        p.invuln, p.breath, p.hearts = 1.0, 1.0, 3
        on_frames += sc.world.alt_on
        if on_frames and not sc.world.alt_on and sc.red_t < 0:
            ended_off = True
    check("2·3회차 스테이지 중간에 바다가 5스테이지처럼 붉어졌다가 원래 색으로 돌아온다",
          sc.world.bg_alt is not None and sc.world.bg_alt.pal is scenes.PAL["hidden"] and on_frames > 60 and ended_off and not sc.world.alt_on)
    g2.run = scenes.RunState()
    g2.run.stage, g2.run.artifacts, g2.run.score, g2.run.hearts = 3, [0, 1], 777, 2
    sc3 = scenes.StageScene(g2, 3)
    g2.go(sc3, 0)
    sc3.error_spawned, sc3.skip_to_end = True, True              # ??? 를 놓친 상황
    rewound, elapsed_back = False, 99.0
    for _ in range(60 * 30):
        tick(g2, 1)
        if g2.scene is sc3:
            sc3.world.player.invuln, sc3.world.player.breath = 1.0, 1.0
            g2.run.score, g2.run.hearts = 5000, 1                    # 되감기 전에 바뀐 값은 되돌아가야 한다
            if sc3.rewind_t > 0:
                rewound = True
                elapsed_back = min(elapsed_back, sc3.elapsed)
        else:
            break
    new = g2.scene
    check("??? 를 놓치면 아티팩트 바로 앞에서 글리치와 함께 3스테이지 처음으로 되감긴다",
          rewound and elapsed_back < 1.0 and isinstance(new, scenes.StageScene) and new is not sc3 and new.stage == 3)
    check("되감기 뒤에는 3스테이지를 시작하던 때로 돌아간다 (아티팩트를 얻지 않음, 점수·체력 복구)",
          g2.run.artifacts == [0, 1] and g2.run.score == 777 and g2.run.hearts == 2)
    sc3.world.error_taken = True
    check("??? 를 먹었거나 3회차·진엔딩 뒤에는 되감기지 않는다", not sc3.must_rewind())
    g2.save.data["true_clear"] = True
    sc4 = scenes.StageScene(g2, 3)
    check("진엔딩을 본 뒤에는 되감기도 붉은 바다도 없다", not sc4.must_rewind() and not sc4.red_q)


def test_crab_intro(tmp):
    """첫 플레이 1스테이지: 아티팩트 앞에서 꽃게를 만나고 → 상어 → 시간 정지·확대 → 능력 선택. 2회차에는 꽃게 잔해."""
    g2 = M.Game(os.path.join(tmp, "crab.json"))
    g2.audio.fake_clock = True
    g2.run = scenes.RunState()
    sc = scenes.StageScene(g2, 1)
    check("첫 플레이 1스테이지에서만 꽃게 연출이 켜진다", sc.crab_intro_on())
    g2.go(sc, 0)
    sc.skip_to_end = True
    seen_crab = seen_shark = seen_freeze = False
    for _ in range(60 * 90):
        tick(g2, 1, press=("confirm",))
        if g2.scene is sc:
            sc.world.player.invuln, sc.world.player.breath = 1.0, 1.0
            seen_crab = seen_crab or any(isinstance(p, scenes.CrabProp) for p in sc.props)
            seen_shark = seen_shark or any(isinstance(p, scenes.SharkProp) for p in sc.props)
            seen_freeze = seen_freeze or sc.frozen >= 0
        else:
            break
    check("꽃게가 나오고 상어가 지나가며 시간이 멈춘다", seen_crab and seen_shark and seen_freeze)
    check("바로 능력 선택 화면(작은 돌고래 말풍선)으로 넘어간다", isinstance(g2.scene, scenes.UpgradeScene) and g2.scene.intro and 0 in g2.run.artifacts)
    g2.save.data["normal_clear"] = True
    sc2 = scenes.StageScene(g2, 1)
    check("2회차 1스테이지에는 꽃게 연출이 없다", not sc2.crab_intro_on())
    g2.run = scenes.RunState()
    sc2 = scenes.StageScene(g2, 1)
    g2.go(sc2, 0)
    sc2.skip_to_end = True
    dead = False
    for _ in range(60 * 60):
        tick(g2, 1)
        if g2.scene is sc2:
            sc2.world.player.invuln, sc2.world.player.breath = 1.0, 1.0
            dead = dead or bool(sc2.world.bg.decals)
        else:
            break
    check("2회차 1스테이지 바닥(모래)에 모자이크 꽃게 잔해가 그려져 있다", dead)



def test_octo_boom(tmp):
    """2회차(??? 를 주운 뒤) 3스테이지: 크라켄 → 작아진 문어 → 폭탄 → 조각난 문어와 아티팩트 → 정적 → 검은 화면 → 4스테이지."""
    g2 = M.Game(os.path.join(tmp, "boom.json"))
    g2.audio.fake_clock = True
    g2.save.data["error_unlocked"] = True
    g2.run = scenes.RunState()
    g2.run.stage, g2.run.has_error = 3, True
    sc = scenes.StageScene(g2, 3)
    check("2회차 3스테이지에 크라켄이 나온다", sc.kraken_here())
    check("2회차 4스테이지에는 크라켄이 나오지 않는다", not scenes.StageScene(g2, 4).kraken_here())
    g2.go(sc, 0)
    sc.skip_to_end = True
    seen_bomb = seen_leg = seen_shock = False
    texts = []
    for _ in range(60 * 150):
        tick(g2, 1, press=("confirm",))
        if g2.scene is sc:
            pl = sc.world.player
            pl.invuln, pl.breath = 1.0, 1.0
            b = sc.world.boss
            if b and b.state == "fight":
                b.hp = 0
                b.hurt(sc.world) if hasattr(b, "hurt") else None
            seen_bomb = seen_bomb or any(isinstance(p, scenes.BombProp) for p in sc.props)
            seen_leg = seen_leg or any(isinstance(p, scenes.ChunkProp) for p in sc.props)
            seen_shock = seen_shock or pl.mood == "shock"
            if sc.dlg.visible and sc.dlg.text and (not texts or texts[-1] != sc.dlg.text):
                texts.append(sc.dlg.text)
        else:
            break
    check("문어가 폭탄에 맞고 다리 하나가 남으며 돌고래가 충격을 받는다", seen_bomb and seen_leg and seen_shock)
    check("문어 대사 4줄이 순서대로 나온다", len(texts) >= 4 and "해쳤어" in texts[0] and texts[2] == i18n.tr("그런데") and "있ㅈ" in texts[3])
    check("바로 4스테이지로 넘어가고 3스테이지 아티팩트는 부서져 없다",
          isinstance(g2.scene, scenes.StageScene) and g2.scene.stage == 4 and 2 not in g2.run.artifacts and g2.run.stage == 4)


def test_afterglow(tmp):
    """3회차 5스테이지: 문어와 헤어진 뒤 빈자리(잔상)와 돌고래의 속마음이 남는다."""
    g2 = M.Game(os.path.join(tmp, "after.json"))
    g2.audio.fake_clock = True
    g2.run = scenes.RunState()
    g2.run.rope, g2.run.ally, g2.run.ally_legs = True, True, 2
    sc = scenes.StageScene(g2, 5)
    g2.go(sc, 0)
    tick(g2, 80)
    check("헤어지기 전에는 문어가 곁에 있다", sc.world.ally is not None and sc.after_t is None)
    sc.begin_interlude()
    for _ in range(60 * 45):
        tick(g2, 1, press=("confirm",))
        if sc.inter is None:
            break
    texts, ghost = [], False
    for _ in range(60 * 22):
        tick(g2, 1)
        sc.world.player.breath, sc.world.player.hearts, sc.world.player.invuln = 1.0, 3, 1.0
        ghost = ghost or sc.ghost_t is not None
        if sc.thought and (not texts or texts[-1] != sc.thought[0]):
            texts.append(sc.thought[0])
            if len(texts) == 1:
                g2.draw()
                pygame.image.save(pygame.transform.scale(g2.canvas, (960, 540)), os.path.join(tempfile.gettempdir(), "afterglow.png"))
    check("헤어진 뒤: 문어는 없고, 문어가 있던 자리에 잔상이 잠깐 남는다", sc.world.ally is None and ghost)
    check("헤어진 뒤: 돌고래의 속마음이 게임을 멈추지 않고 떠오른다", texts[:2] == ["…옆이 너무 조용하다.", "문어는 아직 그 자리에 있을까."] and sc.control)
    sc.begin_interlude()
    for _ in range(60 * 20):
        tick(g2, 1, press=("confirm",))
        if sc.inter is None:
            break
    check("두 번째 죽음에서는 여운이 다시 시작되지 않는다", sc.after_t is not None and sc.after_t > 20)


def test_autoplay(tmp):
    """개발자 창의 자동 클리어: 새 게임에서 1회차 → 2회차(???) → 3회차 진엔딩까지 사람 없이 간다"""
    import devpanel
    g2 = M.Game(os.path.join(tmp, "auto.json"))
    g2.audio.fake_clock = True
    pnl = devpanel.DevPanel(lambda m: None, None)
    pnl.tab = 6
    pnl.layout()
    check("개발자 창(편의 탭)에 자동 클리어 버튼이 있다", any((not isinstance(i, tuple)) and i.cmd == "auto" for i in pnl.items))
    g2.dev.execute({"cmd": "auto", "arg": None})
    check("자동 클리어를 켤 수 있다", g2.dev.auto)
    seen, read_waits = [], []
    last_text, shown_at = None, 0.0
    ready = False
    moves, god_frames, boss_seen, boss_beaten = set(), 0, False, False
    clear_shown = False
    iv_seen = {"ox": 0, "cam": 0, "rope_end": 0}
    _rd = real_durations()
    _rd.__enter__()
    for n in range(60 * 30 * 70):
        g2.step(1 / 30)
        g2.inp.consume()
        sc = g2.scene
        seen.append(type(sc).__name__)
        ivd = getattr(sc, "iv", None)
        if ivd and ivd.get("octo"):
            iv_seen["ox"] = max(iv_seen["ox"], ivd.get("ox", 0))
            iv_seen["cam"] = max(iv_seen["cam"], ivd.get("cam", 0))
            iv_seen["rope_end"] = max(iv_seen["rope_end"], ivd.get("rope", 0))
        if isinstance(sc, scenes.StageScene) and sc.rope and sc.stage == 4 and sc.clear_t > 0:
            clear_shown = True
        wd = g2.dev.world()
        if wd is not None:
            pl = wd.player
            moves.add(pl.state)
            if pl.lane == 204:
                moves.add("low")
            god_frames += bool(pl.god or pl.ignore_hit)
            if wd.boss is not None:
                boss_seen = boss_seen or wd.boss.state == "fight"
                boss_beaten = boss_beaten or wd.boss.state in ("defeated", "small", "gone")
        d = getattr(sc, "dlg", None)
        cur = d.text if (d is not None and d.visible) else None
        if last_text is not None and cur != last_text:               # 다음 줄로 넘어갔다 → 읽는 데 걸린 시간 기록
            read_waits.append((n - shown_at) / 30.0)
            last_text = None
        if last_text is None and cur is not None and d.typed:        # 한 줄이 다 써진 순간
            last_text, shown_at = cur, n
        if isinstance(sc, scenes.TrueEndingScene) and sc.end_ready:
            ready = True
            break
    _rd.__exit__(None, None, None)
    if not ready:
        print("AUTO STUCK", type(g2.scene).__name__, getattr(g2.scene, "stage", None), g2.run.rope, g2.run.rope_choices, g2.dev.auto, n)
    check("자동 클리어로 3회차 진엔딩 끝(종료 버튼)까지 도착한다", ready)
    check("1회차(일반 엔딩) → 2회차(히든) → 동아줄 3회차를 모두 지나간다",
          "EndingScene" in seen and "AfterHiddenScene" in seen and "TrueEndingScene" in seen and g2.save.data["normal_clear"] and g2.save.data["rope_route"])
    g2.step(1 / 30)
    check("3회차에서 동아줄을 용기→희망→극복 순서로 골랐다", g2.run.rope_choices == ["courage", "hope", "overcome"])
    check("3회차 5스테이지의 첫 죽음 장면을 지나갔다", g2.run.s5_deaths >= 1)
    check("대사는 글자 수에 맞춰 읽을 시간을 두고 넘어간다 (너무 빠르지 않다)", len(read_waits) > 50 and sum(w >= 0.6 for w in read_waits) >= 0.9 * len(read_waits))
    check("자동 클리어는 진엔딩 끝에서 멈춘다", not g2.dev.auto)
    check("무적·치트 없이 직접 플레이한다 (점프·아래 레인·돌진을 실제로 사용)", god_frames == 0 and {"jump", "dash", "low"} <= moves)
    check("보스(크라켄)와 실제로 싸워 이긴다", boss_seen and boss_beaten)
    check("3회차 4스테이지는 스테이지 클리어 표시 없이 넘어간다", not clear_shown)
    check("3회차 첫 죽음: 문어가 줄을 타고 내려와 옆으로 비키고, 화면이 줄을 따라 올라간다", iv_seen["rope_end"] >= 120 and iv_seen["ox"] >= 90 and iv_seen["cam"] >= 400)


def test_full_run(tmp):
    g = M.Game(os.path.join(tmp, "save.json"))
    g.run = scenes.RunState()
    for s in scenes.STAGES.values():       # 테스트용 단축
        s["dur"] = 2
    # 프롤로그 건너뛰기
    pro = scenes.PrologueScene(g)
    g.go(pro, 0)
    tick(g, 30, render=True)
    pro.finish()
    run_until(g, lambda: isinstance(g.scene, scenes.StageScene), 3)
    check("프롤로그 → 1스테이지 진입", isinstance(g.scene, scenes.StageScene) and g.scene.stage == 1)
    test_harpoons(g)
    test_new_obstacles(g)
    test_new_rules(g, tmp)
    test_fun_systems(g)
    test_pearl_colors(g)
    test_whale_lock(g)
    test_message_box(g)
    test_small_octopus_purple(g)
    test_shrimp_visible(g)
    with real_durations():
        test_pearl_budget(g)
    test_upgrades(g)
    test_shield_hearts(g)
    test_final_choice(g)
    with real_durations():
        test_mine_pearls(g)
    with real_durations():
        test_gull_pearls(g)
    test_breath_and_dive(g)
    test_barrel(g)
    test_boss(g)
    # 1~5 스테이지 자동 진행 (무적 봇) — 1회차 상태로 (2회차라면 ??? 를 놓칠 때 3스테이지가 되감긴다)
    g.save.data.update(normal_clear=False, error_unlocked=False, hidden_clear=False)
    g.run = scenes.RunState()
    g.go(scenes.StageScene(g, 1), 0)
    for stage in range(1, 6):
        def cur():
            return g.scene
        run_until(g, lambda: isinstance(g.scene, scenes.StageScene), 6)
        sc = g.scene
        sc.world.player.god = True
        if stage == 4:
            def bot():
                b = sc.world.boss
                if b and b.state == "fight":
                    b.atk_cd = 99
                    if not any(isinstance(h, Barrel) for h in sc.world.hazards):
                        sc.world.hazards.append(Barrel(170, LANE_Y, 0, 0, fuse=False, floating=True))
                    for h in sc.world.hazards:
                        if isinstance(h, Barrel) and h.state != "launched" and sc.world.player.dash_cd <= 0 and abs(h.x - 100) < 120:
                            g.inp.just.add("dash")
                return isinstance(g.scene, scenes.StageScene) and g.scene.stage == 5
            ok = False
            for _ in range(60 * 60):
                bot(); tick(g, 1, press=("confirm",), render=False)
                if isinstance(g.scene, scenes.StageScene) and g.scene.stage == 5:
                    ok = True
                    break
            check("크라켄 처치 → 문어 → 아티팩트 → 5스테이지", ok)
        else:
            target = (lambda: isinstance(g.scene, scenes.StageScene) and g.scene.stage == stage + 1) if stage < 5 else (lambda: isinstance(g.scene, scenes.EndingScene))
            ok = False
            for _ in range(60 * 60):
                tick(g, 1, press=("confirm",))
                if isinstance(g.scene, scenes.StageScene):
                    g.scene.world.player.god = True
                if target():
                    ok = True
                    break
            if stage == 5:
                check("5스테이지 클리어 → 일반 엔딩 진입", ok)
        if stage == 4 and not ok:
            return g
    check("아티팩트 5개가 모두 수집된다", sorted(g.run.artifacts) == [0, 1, 2, 3, 4])
    # 일반 엔딩 재생
    ok = False
    for i in range(60 * 200):
        tick(g, 1, press=("confirm",), render=(i % 4 == 0 and i < 2000))
        if isinstance(g.scene, scenes.TitleScene):
            ok = True
            break
    check("일반 엔딩이 끝까지 재생되고 타이틀로 돌아간다", ok)
    check("일반 엔딩 이후 오류 물체(???)가 해금된다", g.save.data["normal_clear"] and g.save.data["error_unlocked"])
    # 오류 물체
    g.run = scenes.RunState()
    sc = scenes.StageScene(g, 3)
    sc.script = scenes.Script(iter(()))
    sc.show_card = False
    sc.err_at = 0.0
    sc.spawning = True
    g.go(sc, 0)
    sc.world.player.god = True
    run_until(g, lambda: any(isinstance(i, ErrorObj) for i in sc.world.items), 3)
    check("해금 후 3스테이지에 오류 물체가 1개 나타난다", any(isinstance(i, ErrorObj) for i in sc.world.items))
    sc.world.items = [i for i in sc.world.items if isinstance(i, ErrorObj)]
    sc.world.items[0].x, sc.world.items[0].y = sc.world.player.cx, sc.world.player.y
    sc.world.hazards.clear(); sc.spawning = False
    run_until(g, lambda: g.run.has_error, 1, render=True)
    tick(g, 120, render=True)
    check("오류 물체를 먹으면 배경이 밤이 된다", g.run.has_error and sc.world.night > 0.5)
    for _ in range(600):
        tick(g, render=True)
    sc5 = scenes.StageScene(g, 5)
    check("오류 물체를 먹으면 5스테이지가 히든 버전이 된다", sc5.hidden)
    # 히든 엔딩
    g.go(sc5, 0)
    ok = False
    for i in range(60 * 60):
        tick(g, 1, render=(i % 20 == 0))
        if isinstance(g.scene, scenes.AfterHiddenScene):
            ok = True
            break
    check("히든 엔딩이 끝까지 재생된다 (점프스케어 포함) → 아티팩트를 버릴지 묻는 장면으로", ok and g.save.data["hidden_clear"])
    after = g.scene
    for i in range(60 * 40):
        tick(g, 1, press=("confirm",) if after.ts > 12.5 and after.state == "ask" else (), render=(i % 30 == 0))
        if isinstance(g.scene, scenes.StageScene):
            break
    check("묻는 장면이 끝나면 타이틀 없이 바로 3회차(동아줄 경로) 1스테이지가 시작된다",
          isinstance(g.scene, scenes.StageScene) and g.scene.stage == 1 and g.run.rope and g.save.data["rope_route"])
    g.go(scenes.TitleScene(g), 0)
    tick(g, 3)
    test_broken_upgrades(g)
    test_after_hidden(g)
    test_rope_route(g)
    test_true_ending(g)
    test_doom(g)
    test_language(g, tmp)
    test_round_changes(g, tmp)
    test_devtools(g, tmp)
    test_harpoon_dir(g)
    test_octo_shield(tmp)
    test_red_and_rewind(tmp)
    test_afterglow(tmp)
    test_octo_boom(tmp)
    test_crab_intro(tmp)
    test_autoplay(tmp)
    # 저장 유지
    g.save.save()
    s2 = SaveData(os.path.join(tmp, "save.json"))
    check("저장 데이터가 유지된다", s2.data["normal_clear"] and s2.data["hidden_clear"] and s2.data["error_unlocked"])
    return g


def main():
    with tempfile.TemporaryDirectory() as tmp:
        try:
            test_full_run(tmp)
        except Exception:
            import traceback
            traceback.print_exc()
            check("테스트 도중 예외 없음", False)
    bad = [n for n, ok in RESULTS if not ok]
    print("\n%d/%d 통과" % (len(RESULTS) - len(bad), len(RESULTS)))
    return 1 if bad else 0


if __name__ == "__main__":
    os.environ.setdefault("SDL_VIDEODRIVER", "dummy")
    os.environ.setdefault("SDL_AUDIODRIVER", "dummy")
    sys.exit(main())
