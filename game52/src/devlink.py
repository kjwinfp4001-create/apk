"""게임 쪽 개발자 도구: 별도 프로세스의 개발자 창과 메시지를 주고받고, 명령을 실행한다.

- 개발자 창을 한 번이라도 열면 '테스트 세이브'(save_dev.json)로 전환되어 정식 클리어 기록은 건드리지 않는다.
- 개발자 창과 게임 창은 서로 다른 프로세스라 어느 쪽을 닫아도 다른 쪽은 계속 돌아간다.
"""
import copy
import json
import socket
import subprocess
import sys
import os
import queue

import pygame

import scenes
from core import find_font, new_progress
from data import MAX_SHIELD
from entities import LANE_MID

CHEATS = ("god", "magnet", "inf_breath", "inf_hp", "ignore_hit", "inf_shield")
DBG = ("fps", "pos", "enemies", "boxes", "info")


def current_round(sv):
    if sv.get("rope_route"):
        return 3
    if sv.get("normal_clear"):
        return 2
    return 1


class DevLink:
    def __init__(self, game):
        self.g = game
        self.proc = None
        self.cmd_q = self.state_q = None
        self.cheat = {k: False for k in CHEATS}
        self.dbg = {k: False for k in DBG}
        self.speed = 1.0
        self.paused = False
        self.lyric_off = 0.0
        self.test_save = False
        from bot import Bot
        self.bot = Bot()
        self.auto = False                          # 자동 플레이: 대사·메뉴·스테이지를 알아서 진행해 진엔딩까지 간다
        self._auto_sc, self._auto_t, self._read, self._press_t, self._boss_t = None, 0.0, 0.0, -9.0, 0.0
        self.fps = 60.0
        self.t_state = 0.0
        self.log = []
        self._on = set()

    # ------------------------------------------------------------ 열고 닫기
    @property
    def alive(self):
        return self.proc is not None and self.proc.is_alive()

    def enter_test_save(self):
        """정식 세이브를 안전하게 저장한 뒤, 이후의 모든 저장을 테스트용 파일로 돌린다."""
        if self.test_save:
            return
        sv = self.g.save
        sv.save()                                  # 정식 기록은 여기까지
        sv.path = os.path.join(os.path.dirname(os.path.abspath(sv.path)), "save_dev.json")
        sv.data = copy.deepcopy(sv.data)
        sv.test = True
        self.test_save = True
        self.g.run = scenes.RunState.from_progress(sv.progress) if sv.progress.get("stage") else self.g.run
        sv.save()

    def open(self):
        if self.alive:
            self.focus_panel()
            return True
        self.enter_test_save()
        try:
            chan = Chan()
            if getattr(sys, "frozen", False):
                cmd = [sys.executable]
            else:
                cmd = [sys.executable, os.path.join(os.path.dirname(os.path.abspath(__file__)), "main.py")]
            cmd += ["--devpanel", str(chan.port), find_font() or "-"]
            self.proc = PanelProc(subprocess.Popen(cmd, close_fds=True))
            self.cmd_q = self.state_q = chan
        except Exception as e:                      # 창을 못 열어도 게임은 계속된다
            print("[dev] 개발자 창을 열지 못했어요:", e)
            self.proc = None
            return False
        return True

    def focus_panel(self):
        pass

    def close(self):
        if self.proc is not None:
            try:
                if self.proc.is_alive():
                    self.state_q.put({"_cmd": "close"})
                    self.proc.join(0.6)
                if self.proc.is_alive():
                    self.proc.terminate()
            except Exception:
                pass
        self.proc = None

    # ------------------------------------------------------------ 매 프레임
    def auto_tick(self, dt):
        """자동 플레이: 사람이 하듯 대사를 읽을 시간만큼 기다렸다가 넘기고, 메뉴에서 알맞은 선택을 한다."""
        if not self.auto:
            return
        g, sc, inp = self.g, self.g.scene, self.g.inp
        if sc is not self._auto_sc:
            self._auto_sc, self._auto_t, self._read, self._press_t, self._boss_t = sc, 0.0, 0.0, -9.0, 0.0
        self._auto_t += dt
        press = lambda: inp.just.add("confirm")
        if isinstance(sc, scenes.TrueEndingScene) and sc.end_ready:
            self.auto = False                      # 진엔딩 끝: 종료/타이틀 선택은 직접
            return
        dlg = getattr(sc, "dlg", None)
        if dlg is not None and dlg.visible:
            if dlg.typed and not dlg.finished:
                self._read += dt
                if self._read >= 0.7 + len(dlg.text) * 0.035:          # 글자 수에 맞춰 읽는 시간
                    press()
                    self._read = 0.0
            else:
                self._read = 0.0
        if isinstance(sc, scenes.StageScene):
            w = self.world()
            if w is not None and sc.control and not sc.finished:
                for k in self.bot.decide(w, dt):                          # 진짜 플레이: 점프·레인 이동·돌진
                    inp.just.add(k)
            return
        if isinstance(sc, scenes.AfterHiddenScene):
            if sc.state == "ask" and sc.ts >= sc.T_BTN + 0.8:
                press()
            return
        if isinstance(sc, scenes.MenuScene) and self._auto_t >= 1.2 and self._auto_t - self._press_t >= 0.7:
            if isinstance(sc, scenes.RopeChoiceScene):
                sc.sel = sc.keys.index(scenes.ROPE_ORDER[min(len(g.run.rope_choices), 2)])
            elif isinstance(sc, scenes.TitleScene):
                sc.sel = 0
            elif isinstance(sc, scenes.LanguageScene):
                pass
            self._press_t = self._auto_t
            press()

    def poll(self, dt):
        if dt > 0:
            self.fps = self.fps * 0.9 + (1.0 / dt) * 0.1
        if self.cmd_q is not None:
            try:
                for _ in range(40):
                    self.execute(self.cmd_q.get_nowait())
            except queue.Empty:
                pass
            except Exception:
                import traceback
                traceback.print_exc()
        if self.alive:
            self.t_state += dt
            if self.t_state > 0.2:
                self.t_state = 0.0
                try:
                    self.state_q.put_nowait(self.snapshot())
                except Exception:
                    pass

    def on(self, k):
        """치트가 실제로 켜져 있는가 (자동 플레이가 켜 주는 무적·자석·무한 호흡 포함)."""
        if self.cheat.get(k):
            return True
        return False

    def world(self):
        """지금 장면의 게임 월드 (스테이지 장면이 아니면 None; 컷신의 world는 그림 표면이라 걸러낸다)."""
        w = getattr(self.g.scene, "world", None)
        return w if hasattr(w, "player") else None

    def apply(self):
        """치트 설정을 플레이어에 반영한다 (스테이지 장면이 있을 때)."""
        w = self.world()
        if w is None:
            return
        p = w.player
        for attr, key in (("god", "god"), ("ignore_hit", "ignore_hit")):
            if self.on(key):
                setattr(p, attr, True)
                self._on.add(key)
            elif key in self._on:                  # 껐을 때만 되돌린다 (다른 코드가 켜 둔 값은 건드리지 않는다)
                setattr(p, attr, False)
                self._on.discard(key)
        if p.dead:
            return
        if self.cheat["inf_hp"]:
            p.hearts = 3
        if self.on("inf_breath"):
            p.breath, p.drowned = 1.0, False
        if self.cheat["inf_shield"]:
            p.shield = MAX_SHIELD

    # ------------------------------------------------------------ 상태
    def snapshot(self):
        g = self.g
        sv = g.save.data
        sc = g.scene
        w = self.world()
        d = {"round": current_round(sv), "stage": getattr(sc, "stage", None), "scene": type(sc).__name__,
             "fps": round(self.fps), "speed": self.speed, "paused": self.paused, "cheat": dict(self.cheat), "dbg": dict(self.dbg),
             "test_save": self.test_save, "rope_route": bool(sv.get("rope_route")), "lyric_off": self.lyric_off,
             "auto": self.auto, "artifacts": list(g.run.artifacts), "rope_choices": list(g.run.rope_choices), "ally": bool(g.run.ally)}
        if w is not None:
            p = w.player
            d.update(hearts=p.hearts, breath=int(p.breath * 100), shield=p.shield, pearls=w.pearl_pts,
                     pos=(int(p.cx), int(p.y)), combo=w.combo)
        return d

    # ------------------------------------------------------------ 명령
    def execute(self, m):
        g = self.g
        cmd, arg = m.get("cmd"), m.get("arg")
        fn = getattr(self, "c_" + str(cmd), None)
        if fn is None:
            return
        fn(arg)

    def stage_scene(self):
        sc = self.g.scene
        return sc if isinstance(sc, scenes.StageScene) else None

    def go_stage(self, n, boss=False):
        g = self.g
        n = max(1, min(5, int(n)))
        sv = g.save.data
        run = scenes.RunState.from_progress(g.save.progress) if not isinstance(g.scene, scenes.StageScene) else g.run
        if not isinstance(g.scene, scenes.StageScene):
            run = scenes.RunState()
            run.rope = bool(sv.get("rope_route"))
            if sv.get("normal_clear") and not run.rope and n >= 3:
                pass
        g.run = run
        run.stage = n
        if n == 5 and sv.get("error_unlocked") and not run.rope and sv.get("normal_clear") and not sv.get("hidden_clear"):
            pass
        sc = scenes.StageScene(g, n)
        sc.show_card = False
        g.go(sc, 0.2)
        if boss:
            sc.skip_to_end = True

    def c_stage(self, n):
        self.go_stage(n)

    def c_stage_prev(self, _):
        sc = self.stage_scene()
        self.go_stage((sc.stage if sc else 1) - 1)

    def c_stage_next(self, _):
        sc = self.stage_scene()
        self.go_stage((sc.stage if sc else 0) + 1)

    def c_boss(self, _):
        self.go_stage(4, boss=True)

    def c_restart(self, _):
        sc = self.stage_scene()
        self.go_stage(sc.stage if sc else 1)

    def c_speed(self, v):
        self.speed = float(v)

    def c_cheat(self, k):
        if k in self.cheat:
            self.cheat[k] = not self.cheat[k]
            self.apply()

    def c_heal_hp(self, _):
        sc = self.stage_scene()
        if sc and not sc.world.player.dead:
            sc.world.player.hearts = 3

    def c_heal_breath(self, _):
        sc = self.stage_scene()
        if sc:
            sc.world.player.breath, sc.world.player.drowned = 1.0, False

    def c_shield(self, _):
        sc = self.stage_scene()
        if sc:
            sc.world.player.shield = min(MAX_SHIELD, sc.world.player.shield + 1)

    def c_combo_max(self, _):
        sc = self.stage_scene()
        if sc:
            sc.world.combo = max(sc.world.combo, 16)
            sc.world.best_combo = max(sc.world.best_combo, sc.world.combo)

    def c_reset_pos(self, _):
        sc = self.stage_scene()
        if sc:
            p = sc.world.player
            p.x, p.y, p.vy, p.dx = p.X, float(LANE_MID), 0.0, 0.0
            p.lane = LANE_MID
            if not p.dead:
                p.state = "swim"

    def c_pearls_add(self, n):
        sc = self.stage_scene()
        if sc:
            sc.world.pearl_pts = max(0, min(5200, sc.world.pearl_pts + int(n)))

    def c_pearls_set(self, n):
        sc = self.stage_scene()
        if sc:
            sc.world.pearl_pts = int(n)

    # ---- 스토리
    def c_story(self, which):
        g = self.g
        sv = g.save.data
        if which == "ending1":
            g.go(scenes.EndingScene(g, "hope"), 0.3)
        elif which == "scare2":
            g.run = scenes.RunState()
            g.run.has_error = True
            sc = scenes.StageScene(g, 5)
            sc.show_card = False
            sc.fast_scare = True
            g.go(sc, 0.2)
        elif which == "true3":
            g.run = scenes.RunState()
            g.run.rope = True
            g.go(scenes.TrueEndingScene(g), 0.3)

    def c_rope_route(self, _):
        sv = self.g.save.data
        sv["rope_route"] = not sv.get("rope_route", False)
        if sv["rope_route"]:
            sv["hidden_clear"] = sv["normal_clear"] = sv["error_unlocked"] = True
        self.g.run.rope = bool(sv["rope_route"])
        self.g.save.save()

    def c_skip(self, _):
        g = self.g
        sc = g.scene
        if isinstance(sc, scenes.Cutscene):
            sc.finish()
            return
        dlg = getattr(sc, "dlg", None)
        if dlg is not None and dlg.visible:
            dlg.shown = len(dlg.text)
            g.inp.just.add("confirm")

    def c_lyric_off(self, v):
        self.lyric_off = 0.0 if abs(float(v)) < 1e-9 else round(self.lyric_off + float(v), 2)
        self.g.lyric_offset = self.lyric_off

    # ---- 회차 / 아이템
    def c_round(self, n):
        g = self.g
        sv = g.save.data
        n = int(n)
        sv["normal_clear"] = n >= 2
        sv["error_unlocked"] = n >= 2
        sv["hidden_clear"] = n >= 3
        sv["rope_route"] = n >= 3
        sv["true_clear"] = False
        sv["exit_glitched"] = sv["menu_glitched"] = False
        sv["progress"] = new_progress()
        g.run = scenes.RunState()
        g.run.rope = n >= 3
        g.save.save()
        g.go(scenes.TitleScene(g), 0.3)

    def c_artifact(self, i):
        a = self.g.run.artifacts
        i = int(i)
        if i in a:
            a.remove(i)
        else:
            a.append(i)

    def c_artifacts_reset(self, _):
        self.g.run.artifacts.clear()
        self.g.run.upgrades = [0] * 5
        self.g.run.shields = 0

    def c_rope_pick(self, k):
        rc = self.g.run.rope_choices
        if k in rc:
            rc.remove(k)
        else:
            rc.append(k)

    def c_rope_reset(self, _):
        self.g.run.rope_choices.clear()

    def c_ally(self, _):
        self.g.run.ally = not self.g.run.ally

    # ---- 디버그 / 편의
    def c_dbg(self, k):
        if k in self.dbg:
            self.dbg[k] = not self.dbg[k]

    def c_auto(self, _):
        self.auto = not self.auto
        self._auto_sc = None

    def c_pause(self, _):
        self.paused = not self.paused

    def c_focus(self, _):
        try:
            from pygame._sdl2.video import Window
            Window.from_display_module().focus()
        except Exception:
            try:
                pygame.display.set_mode(self.g.display.screen.get_size())
            except Exception:
                pass

    def c_quit_game(self, _):
        self.g.running = False

    def c_panel_closed(self, _):
        self.proc = None

    # ------------------------------------------------------------ 디버그 그리기
    def draw_overlay(self, surf):
        g = self.g
        f = g.fonts
        d = self.dbg
        sc = g.scene
        w = self.world()
        y = 20
        if d["fps"]:
            f.text(surf, f.s, "FPS %d" % round(self.fps), (6, y), (140, 255, 160))
            y += 11
        if d["info"]:
            f.text(surf, f.s, "%d회차 · %s%s" % (current_round(g.save.data), type(sc).__name__,
                                               (" · 스테이지 %d" % sc.stage) if hasattr(sc, "stage") else ""), (6, y), (255, 240, 140))
            y += 11
        if w is not None and d["pos"]:
            p = w.player
            f.text(surf, f.s, "PLAYER (%d, %d)" % (p.cx, p.y), (6, y), (150, 220, 255))
            y += 11
        if w is None:
            return
        if d["boxes"]:
            pygame.draw.rect(surf, (80, 255, 120), w.player.rect, 1)
        for h in list(w.hazards):
            r = getattr(h, "rect", None)
            if d["boxes"] and isinstance(r, pygame.Rect):
                pygame.draw.rect(surf, (255, 90, 90), r, 1)
            if d["enemies"]:
                f.text(surf, f.s, "%s %d,%d" % (type(h).__name__[:5], getattr(h, "x", 0), getattr(h, "y", 0)),
                       (int(getattr(h, "x", 0)) - 14, int(getattr(h, "y", 0)) - 16), (255, 200, 160), shadow=None)


class PanelProc:
    """개발자 창 프로세스(별도 실행). 게임을 다시 켜지 않고 '--devpanel' 로만 실행한다."""
    def __init__(self, p):
        self.p = p
        self.pid = p.pid

    def is_alive(self):
        return self.p.poll() is None

    def join(self, t=None):
        try:
            self.p.wait(t)
        except Exception:
            pass

    def terminate(self):
        try:
            self.p.terminate()
        except Exception:
            pass


class Chan:
    """게임↔개발자 창 통신: 내 PC(127.0.0.1) 소켓, 한 줄에 JSON 하나. 큐처럼 put / get_nowait 를 쓴다."""
    def __init__(self, port=None):
        self.buf, self.out, self.srv, self.conn = b"", [], None, None
        if port is None:                            # 게임 쪽: 듣고 있다가 개발자 창이 붙으면 연결
            self.srv = socket.socket()
            self.srv.bind(("127.0.0.1", 0))
            self.srv.listen(1)
            self.srv.setblocking(False)
            self.port = self.srv.getsockname()[1]
        else:                                       # 개발자 창 쪽: 게임에 접속
            self.port = port
            c = socket.create_connection(("127.0.0.1", port), 10)
            c.setblocking(False)
            self.conn = c

    def _link(self):
        if self.conn is None and self.srv is not None:
            try:
                self.conn, _ = self.srv.accept()
                self.conn.setblocking(False)
            except (BlockingIOError, OSError):
                return False
        return self.conn is not None

    def _flush(self):
        if not self._link():
            return
        while self.out:
            data = self.out[0]
            try:
                n = self.conn.send(data)
            except (BlockingIOError, InterruptedError):
                return
            except OSError:
                self.conn, self.out = None, []
                return
            if n < len(data):
                self.out[0] = data[n:]
                return
            self.out.pop(0)

    def put(self, m):
        if len(self.out) < 200:
            self.out.append((json.dumps(m) + "\n").encode("utf-8"))
        self._flush()

    put_nowait = put

    def get_nowait(self):
        self._flush()
        if self._link():
            try:
                d = self.conn.recv(65536)
                if d:
                    self.buf += d
                elif d == b"":
                    self.conn = None
            except (BlockingIOError, InterruptedError):
                pass
            except OSError:
                self.conn = None
        if b"\n" in self.buf:
            line, self.buf = self.buf.split(b"\n", 1)
            return json.loads(line.decode("utf-8"))
        raise queue.Empty

    def close(self):
        for x in (self.conn, self.srv):
            try:
                x.close()
            except Exception:
                pass
