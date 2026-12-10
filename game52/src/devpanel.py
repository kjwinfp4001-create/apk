"""개발자 창 (별도 프로세스의 pygame 창).

게임 창과 완전히 독립적으로 돌아간다. 게임 -> 개발자 창: 상태 스냅샷(state_q),
개발자 창 -> 게임: 명령(cmd_q). 이 모듈은 pygame 화면/폰트만 쓰고 소리는 건드리지 않는다.
"""
import math
import os
import queue
import random

PW, PH = 440, 660

# 어두운 바다 팔레트
BG_TOP, BG_BOT = (4, 12, 30), (8, 38, 66)
PANEL = (10, 30, 56)
EDGE = (40, 105, 150)
ACC = (110, 225, 235)
ACC_DIM = (60, 130, 150)
TXT = (205, 228, 242)
TXT_DIM = (110, 145, 170)
WARN = (255, 170, 120)

TABS = ["스테이지", "플레이어", "상태", "스토리", "회차·아이템", "디버그", "편의"]

ART_NAMES = ["산호 조각", "달빛 진주", "별무늬 조개", "크라켄 수정", "고래의 눈물"]
ROPE_NAMES = [("courage", "용기"), ("hope", "희망"), ("overcome", "극복")]


class Btn:
    def __init__(self, rect, label, cmd, arg=None, toggle=None, wide=False):
        self.rect, self.label, self.cmd, self.arg, self.toggle = rect, label, cmd, arg, toggle


class DevPanel:
    """화면 그리기 + 클릭 처리 (pygame 창과 분리해 테스트할 수 있게 만든 클래스)."""

    def __init__(self, send, font_path=None):
        import pygame
        self.pg = pygame
        self.send = send
        self.state = {}
        self.tab = 0
        self.t = 0.0
        self.hover = None
        self.flash = {}
        self.buttons = []
        try:
            self.f = pygame.font.Font(font_path, 14) if font_path else pygame.font.Font(None, 20)
            self.fs = pygame.font.Font(font_path, 12) if font_path else pygame.font.Font(None, 17)
            self.fl = pygame.font.Font(font_path, 18) if font_path else pygame.font.Font(None, 26)
        except Exception:
            self.f = pygame.font.Font(None, 20)
            self.fs = pygame.font.Font(None, 17)
            self.fl = pygame.font.Font(None, 26)
        rnd = random.Random(7)
        self.bubbles = [[rnd.uniform(0, PW), rnd.uniform(0, PH), rnd.uniform(6, 22), rnd.uniform(1.5, 4.5)] for _ in range(26)]
        self.bg = self._make_bg()
        self.layout()

    # ------------------------------------------------------------ 배경
    def _make_bg(self):
        pg = self.pg
        s = pg.Surface((PW, PH))
        for y in range(PH):
            k = y / PH
            s.fill(tuple(int(BG_TOP[i] + (BG_BOT[i] - BG_TOP[i]) * k) for i in range(3)), (0, y, PW, 1))
        return s

    # ------------------------------------------------------------ 레이아웃
    def layout(self):
        """현재 탭의 버튼을 만든다. 상태(토글 값)는 draw에서 읽는다."""
        pg = self.pg
        B = []
        x0, y0 = 20, 118
        cw, ch, gap = 120, 30, 8

        def grid(items, cols=3, start=None, w=None):
            nonlocal y0
            ww = w or cw
            y = start if start is not None else y0
            for i, it in enumerate(items):
                r, c = divmod(i, cols)
                rect = pg.Rect(x0 + c * (ww + gap), y + r * (ch + gap), ww, ch)
                B.append(Btn(rect, *it))
            rows = (len(items) + cols - 1) // cols
            y0 = y + rows * (ch + gap) + 6

        def head(text):
            nonlocal y0
            B.append(("head", text, y0))
            y0 += 22

        t = self.tab
        if t == 0:
            head("스테이지 이동")
            grid([("1스테이지", "stage", 1), ("2스테이지", "stage", 2), ("3스테이지", "stage", 3),
                  ("4스테이지", "stage", 4), ("5스테이지", "stage", 5)], 3)
            head("이동")
            grid([("◀ 이전 스테이지", "stage_prev"), ("다음 스테이지 ▶", "stage_next"),
                  ("보스로 이동", "boss"), ("현재 스테이지 재시작", "restart")], 2, w=186)
        elif t == 1:
            head("게임 속도")
            grid([("0.5배", "speed", 0.5, "speed:0.5"), ("1배", "speed", 1.0, "speed:1.0"), ("2배", "speed", 2.0, "speed:2.0"),
                  ("3배", "speed", 3.0, "speed:3.0"), ("5배", "speed", 5.0, "speed:5.0")], 3)
            head("플레이어 설정 (켜기/끄기)")
            grid([("무적", "cheat", "god", "cheat:god"), ("진주 자석", "cheat", "magnet", "cheat:magnet"),
                  ("무한 호흡", "cheat", "inf_breath", "cheat:inf_breath"), ("무한 체력", "cheat", "inf_hp", "cheat:inf_hp"),
                  ("충돌 피해 무시", "cheat", "ignore_hit", "cheat:ignore_hit"), ("무한 보호막", "cheat", "inf_shield", "cheat:inf_shield")], 3)
        elif t == 2:
            head("상태 조작")
            grid([("체력 회복", "heal_hp"), ("호흡 회복", "heal_breath"), ("보호막 활성화", "shield"),
                  ("콤보 최대화", "combo_max"), ("위치 초기화", "reset_pos")], 3)
            head("진주 수 변경 (현재 스테이지)")
            grid([("-500", "pearls_add", -500), ("-100", "pearls_add", -100), ("+100", "pearls_add", 100),
                  ("+500", "pearls_add", 500), ("0으로", "pearls_set", 0), ("5200 (최대)", "pearls_set", 5200)], 3)
        elif t == 3:
            head("스토리 실행")
            grid([("1회차 엔딩", "story", "ending1"), ("2회차 점프스케어", "story", "scare2"),
                  ("3회차 진엔딩", "story", "true3")], 3)
            head("동아줄 / 건너뛰기")
            grid([("동아줄 루트 활성화", "rope_route", None, "rope_route"), ("대화·컷신 건너뛰기", "skip")], 2, w=186)
            head("진엔딩 가사 타이밍 (초)")
            grid([("-0.5", "lyric_off", -0.5), ("-0.1", "lyric_off", -0.1), ("0 (기본)", "lyric_off", 0.0),
                  ("+0.1", "lyric_off", 0.1), ("+0.5", "lyric_off", 0.5)], 3)
        elif t == 4:
            head("회차 변경 (타이틀로 돌아갑니다)")
            grid([("1회차", "round", 1, "round:1"), ("2회차", "round", 2, "round:2"), ("3회차", "round", 3, "round:3")], 3)
            head("아티팩트 상태 (눌러서 획득/해제)")
            grid([(n, "artifact", i, "art:%d" % i) for i, n in enumerate(ART_NAMES)], 3)
            grid([("일반 아티팩트 초기화", "artifacts_reset")], 1, w=186)
            head("동아줄 상태 (눌러서 획득/해제)")
            grid([(n, "rope_pick", k, "rope:" + k) for k, n in ROPE_NAMES], 3)
            grid([("동아줄 초기화", "rope_reset"), ("문어 동료 켜기/끄기", "ally", None, "ally")], 2, w=186)
        elif t == 5:
            head("디버그 표시 (게임 화면 위)")
            grid([("FPS", "dbg", "fps", "dbg:fps"), ("플레이어 좌표", "dbg", "pos", "dbg:pos"),
                  ("적 위치", "dbg", "enemies", "dbg:enemies"), ("충돌 범위", "dbg", "boxes", "dbg:boxes"),
                  ("회차·스테이지", "dbg", "info", "dbg:info")], 3)
        else:
            head("자동 플레이 (대사·선택·스테이지를 알아서)")
            grid([("자동 클리어 → 3회차 진엔딩까지", "auto", None, "auto")], 1, w=380)
            head("편의 기능")
            grid([("일시정지 / 재개", "pause", None, "paused"), ("게임 창으로 포커스", "focus"),
                  ("게임 종료", "quit_game")], 2, w=186)
        self.items = B

    # ------------------------------------------------------------ 상태
    def is_on(self, key):
        if not key:
            return False
        s = self.state
        kind, _, val = key.partition(":")
        if kind == "cheat":
            return bool(s.get("cheat", {}).get(val))
        if kind == "dbg":
            return bool(s.get("dbg", {}).get(val))
        if kind == "speed":
            return abs(float(s.get("speed", 1.0)) - float(val)) < 1e-6
        if kind == "round":
            return int(s.get("round", 1)) == int(val)
        if kind == "art":
            return int(val) in s.get("artifacts", [])
        if kind == "rope":
            return val in s.get("rope_choices", [])
        if key == "paused":
            return bool(s.get("paused"))
        if key == "rope_route":
            return bool(s.get("rope_route"))
        if key == "auto":
            return bool(s.get("auto"))
        if key == "ally":
            return bool(s.get("ally"))
        return False

    def update_state(self, st):
        self.state = st

    # ------------------------------------------------------------ 입력
    def click(self, pos):
        pg = self.pg
        x, y = pos
        if y < 84:                                    # 탭 바
            tw = PW // 4
            for i in range(len(TABS)):
                r = self.tab_rect(i)
                if r.collidepoint(pos):
                    self.tab = i
                    self.layout()
                    return "tab"
            return None
        for it in self.items:
            if isinstance(it, tuple):
                continue
            if it.rect.collidepoint(pos):
                self.flash[(self.tab, it.label)] = 0.25
                arg = it.arg
                self.send({"cmd": it.cmd, "arg": arg})
                return it.cmd
        return None

    def tab_rect(self, i):
        pg = self.pg
        per = 4
        row, col = divmod(i, per)
        w = (PW - 40 - 6 * (per - 1)) // per
        return pg.Rect(20 + col * (w + 6), 42 + row * 22, w, 20)

    # ------------------------------------------------------------ 그리기
    def update(self, dt):
        self.t += dt
        for b in self.bubbles:
            b[1] -= b[3] * dt * 10
            if b[1] < -10:
                b[0], b[1] = random.uniform(0, PW), PH + 10
        for k in list(self.flash):
            self.flash[k] -= dt
            if self.flash[k] <= 0:
                del self.flash[k]

    def text(self, surf, font, s, pos, col=TXT, anchor="topleft"):
        img = font.render(s, True, col)
        r = img.get_rect(**{anchor: pos})
        surf.blit(img, r)
        return r

    def draw(self, surf, mouse=(0, 0)):
        pg = self.pg
        surf.blit(self.bg, (0, 0))
        for x, y, r, sp in self.bubbles:                       # 떠오르는 기포
            pg.draw.circle(surf, (40, 90, 125), (int(x + math.sin(self.t * 0.8 + y * 0.03) * 6), int(y)), int(r * 0.25) + 1, 1)
        for k in range(3):                                      # 물결 선
            pts = [(x, 30 + k * 2 + math.sin(x * 0.04 + self.t * (1.1 + k * .3)) * 3) for x in range(0, PW + 8, 8)]
            pg.draw.lines(surf, (30 + k * 12, 80 + k * 15, 120 + k * 12), False, pts, 1)
        self.text(surf, self.fl, "52Hz · 개발자 창", (20, 6), ACC)
        tag = "TEST SAVE" if self.state.get("test_save") else "…"
        self.text(surf, self.fs, tag, (PW - 20, 12), WARN if self.state.get("test_save") else TXT_DIM, "topright")
        for i, name in enumerate(TABS):
            r = self.tab_rect(i)
            on = i == self.tab
            pg.draw.rect(surf, (20, 70, 105) if on else (12, 36, 62), r, border_radius=4)
            pg.draw.rect(surf, ACC if on else EDGE, r, 1, border_radius=4)
            self.text(surf, self.fs, name, r.center, ACC if on else TXT_DIM, "center")
        # 상태 막대
        s = self.state
        bar = pg.Rect(20, 90, PW - 40, 22)
        pg.draw.rect(surf, PANEL, bar, border_radius=4)
        pg.draw.rect(surf, EDGE, bar, 1, border_radius=4)
        info = "%s회차 · 스테이지 %s · %s · %.0ffps · x%s%s" % (
            s.get("round", "?"), s.get("stage", "-"), s.get("scene", "-"), s.get("fps", 0), s.get("speed", 1),
            " · 일시정지" if s.get("paused") else "")
        self.text(surf, self.fs, info, (bar.x + 8, bar.centery), TXT, "midleft")
        # 본문
        for it in self.items:
            if isinstance(it, tuple):
                _, text, y = it
                self.text(surf, self.f, text, (22, y), ACC_DIM)
                pg.draw.line(surf, (30, 70, 100), (22, y + 18), (PW - 22, y + 18), 1)
                continue
            on = self.is_on(it.toggle)
            hov = it.rect.collidepoint(mouse)
            fl = self.flash.get((self.tab, it.label), 0) > 0
            col = (30, 110, 130) if on else ((24, 66, 96) if hov else (14, 40, 68))
            if fl:
                col = (60, 150, 170)
            pg.draw.rect(surf, col, it.rect, border_radius=5)
            pg.draw.rect(surf, ACC if on else (EDGE if not hov else ACC_DIM), it.rect, 1, border_radius=5)
            self.text(surf, self.fs, it.label, it.rect.center, (255, 255, 255) if on else TXT, "center")
        self.extra_info(surf)

    def extra_info(self, surf):
        s = self.state
        y = PH - 78
        pg = self.pg
        box = pg.Rect(20, y, PW - 40, 60)
        pg.draw.rect(surf, PANEL, box, border_radius=4)
        pg.draw.rect(surf, EDGE, box, 1, border_radius=4)
        pos = s.get("pos") or (0, 0)
        lines = ["체력 %s · 호흡 %s%% · 방어막 %s · 진주 %s" % (s.get("hearts", "-"), s.get("breath", "-"), s.get("shield", "-"), s.get("pearls", "-")),
                 "좌표 (%d, %d) · 콤보 %s · 가사 오프셋 %+.1f초" % (pos[0], pos[1], s.get("combo", "-"), s.get("lyric_off", 0.0))]
        for i, ln in enumerate(lines):
            self.text(surf, self.fs, ln, (box.x + 8, box.y + 8 + i * 20), TXT_DIM)


# -------------------------------------------------------------------- 프로세스 진입점
def run_panel(cmd_q, state_q, font_path=None, shot_dir=None):
    """자식 프로세스에서 실행된다. 창을 닫으면 게임에 {'cmd':'panel_closed'}를 알리고 끝난다."""
    import pygame
    os.environ.setdefault("SDL_AUDIODRIVER", "dummy")
    pygame.display.init()
    pygame.font.init()
    screen = pygame.display.set_mode((PW, PH))
    pygame.display.set_caption("52Hz · 개발자 창")
    panel = DevPanel(lambda m: cmd_q.put(m), font_path)
    clock = pygame.time.Clock()
    running = True
    shots = []
    while running:
        dt = clock.tick(30) / 1000.0
        for e in pygame.event.get():
            if e.type == pygame.QUIT:
                running = False
            elif e.type == pygame.MOUSEBUTTONDOWN and e.button == 1:
                panel.click(e.pos)
        try:
            while True:
                m = state_q.get_nowait()
                if m.get("_cmd") == "close":
                    running = False
                elif m.get("_cmd") == "shot":
                    shots.append(m["path"])
                elif m.get("_cmd") == "click":
                    panel.click(tuple(m["pos"]))
                elif m.get("_cmd") == "tab":
                    panel.tab = int(m["i"])
                    panel.layout()
                else:
                    panel.update_state(m)
        except queue.Empty:
            pass
        panel.update(dt)
        panel.draw(screen, pygame.mouse.get_pos())
        pygame.display.flip()
        while shots:                                   # 그린 다음에 저장해야 빈 화면이 찍히지 않는다
            pygame.image.save(screen, shots.pop())
    try:
        cmd_q.put({"cmd": "panel_closed"})
    except Exception:
        pass
    pygame.quit()
