"""52Hz - LOST FREQUENCY : 실행 파일.  python main.py   (테스트: python main.py --selftest)"""
import os
import sys

import time

import pygame

from core import W, H, SaveData, Display, Fonts, Input, FX, new_progress
from audio import Audio
from art import Art
import scenes
import i18n
from touch import MOBILE, TouchPad


class NoDev:
    """모바일판: 개발자 창 없음 (DevLink 자리를 채우는 빈 껍데기)."""
    paused, speed, test_save, auto = False, 1.0, False, False
    dbg = {}

    def poll(self, dt): pass
    def on(self, k): return False
    def auto_tick(self, dt): pass
    def apply(self): pass
    def open(self): pass
    def close(self): pass
    def draw_overlay(self, surf): pass


def make_dev(game):
    if MOBILE:
        return NoDev()
    from devlink import DevLink
    return DevLink(game)


class Game:
    def __init__(self, save_path=None):
        pygame.init()
        self.save = SaveData(save_path) if save_path else SaveData()
        i18n.set_lang(self.save.settings.get("language", "ko"))
        self.display = Display(self.save)
        self.fonts = Fonts()
        self.canvas = pygame.Surface((W, H))
        self.loading()
        self.audio = Audio(self.save)
        self.audio.apply_volumes()
        self.art = Art()
        self.inp = Input()
        self.pad = TouchPad()
        self.inp.pad = self.pad
        self.run = scenes.RunState()
        self.running = True
        self.dev = make_dev(self)
        self.lyric_offset = 0.0
        self.scene = None
        self.pending = None
        self.fade_v = 0.0
        self.fade_dir = 0
        self.fade_t = 0.35
        if self.save.data.get("lang_chosen"):
            self.go(scenes.TitleScene(self), 0)
        else:
            self.go(scenes.LanguageScene(self, first=True), 0)

    def loading(self):
        self.canvas.fill((6, 16, 40))
        self.fonts.text(self.canvas, self.fonts.l, "LOADING...", (W // 2, H // 2 - 8), (150, 230, 255), "midtop")
        self.fonts.text(self.canvas, self.fonts.s, "Tip:종료가 안될 때는 설정에 들어가 강제 종료를 할 수 있습니다",
                        (W // 2, H - 22), (190, 205, 225), "midtop")
        self.display.present(self.canvas)

    def apply_settings(self):
        self.audio.apply_volumes()
        if self.scene is not None and hasattr(self.scene, "fx"):
            self.scene.fx.apply_settings()

    # ----------------------------------------------------------- 장면 전환
    def go(self, scene, fade=0.35):
        if fade <= 0:
            self.pending = None
            self.fade_dir, self.fade_v = 0, 0.0
            self._swap(scene)
        else:
            self.pending, self.fade_dir, self.fade_t = scene, 1, fade

    def _swap(self, scene):
        self.scene = scene
        scene.enter()
        if hasattr(scene, "fx"):
            scene.fx.apply_settings()

    def start_run(self, new, ask=True):
        pg = self.save.progress
        sv = self.save.data
        self.run = scenes.RunState()
        if sv.get("hidden_clear") and not sv.get("rope_route"):      # 히든 엔딩 뒤의 물음이 아직 끝나지 않았다
            self.go(scenes.AfterHiddenScene(self), 0.5)
            return
        self.run.rope = bool(sv.get("rope_route"))
        if new and ask:
            self.go(scenes.DifficultyScene(self), 0.3)
            return
        if new:
            self.save.data["progress"] = new_progress()
            self.save.save()
            if self.run.rope:                          # 3회차: 새우와의 대화 없이 곧바로 플레이
                self.begin_stage(1)
            else:
                self.go(scenes.PrologueScene(self), 0.5)
        else:
            self.run = scenes.RunState.from_progress(pg)
            self.run.rope = bool(sv.get("rope_route"))
            self.go(scenes.StageScene(self, self.run.stage), 0.5)

    def begin_stage(self, n):
        self.run.stage = n
        self.go(scenes.StageScene(self, n), 0.6)

    # ----------------------------------------------------------- 루프
    def step(self, dt):
        self.audio.update(dt)
        if self.pending is not None:
            self.fade_v += dt / self.fade_t
            if self.fade_v >= 1.0:
                sc, self.pending = self.pending, None
                self._swap(sc)
                self.fade_dir, self.fade_v = -1, 1.0
            return
        if self.fade_dir == -1:
            self.fade_v -= dt / self.fade_t
            if self.fade_v <= 0:
                self.fade_dir, self.fade_v = 0, 0.0
        self.dev.auto_tick(dt)
        self.scene.update(dt)
        self.dev.apply()                      # 개발자 옵션(무적·무한 체력 등)은 매 틱 적용

    def draw(self):
        self.scene.draw(self.canvas)
        if any(self.dev.dbg.values()):
            self.dev.draw_overlay(self.canvas)
        self.pad.draw(self.canvas, self.fonts)
        if self.dev.test_save:
            self.fonts.text(self.canvas, self.fonts.s, "TEST SAVE", (W - 6, H - 12), (255, 170, 120), "topright")
        if self.fade_v > 0.001:
            ov = pygame.Surface((W, H))
            ov.set_alpha(int(255 * min(1.0, self.fade_v)))
            self.canvas.blit(ov, (0, 0))

    def main(self):
        if MOBILE:
            try:
                import emubench
                if emubench.is_emulator():
                    emubench.run(self.fonts)
            except Exception as ex:
                print("[bench] fail", ex, flush=True)
        clock = pygame.time.Clock()
        perf = [0.0, 0.0, 0.0, 0.0, 0, 0.0]       # 모바일 로그용: 업데이트/그리기/화면표시/전체, 프레임 수, 최대
        tp = time.perf_counter
        while self.running:
            t0 = tp()
            frame = min(clock.tick(60) / 1000.0, 0.1)
            t_wait = tp()
            self.dev.poll(frame)
            if self.dev.paused:
                frame = 0.0
            else:
                frame *= self.dev.speed
            self.pad.update_scene(self)
            self.pad.tick(frame)
            for e in pygame.event.get():
                if e.type == pygame.QUIT:
                    if not scenes.glitch_on(self.save.data):
                        self.running = False
                    elif self.scene is not None and hasattr(self.scene, "glitch"):
                        self.scene.glitch()
                elif e.type == pygame.KEYDOWN and e.key == pygame.K_F11:
                    st = self.save.settings
                    st["fullscreen"] = not st["fullscreen"]
                    self.display.apply()
                    self.save.save()
                else:
                    self.inp.handle(e, self.display)
            self.inp.poll_held()
            rem, n = frame, 0
            while rem > 1e-6 and n < 6 + int(self.dev.speed * 4):       # 프레임이 느려져도 게임 속도는 일정
                dt = min(rem, 1 / 60)
                try:
                    self.step(dt)
                except Exception:
                    import traceback
                    traceback.print_exc()
                    self.go(scenes.TitleScene(self), 0)
                    break
                self.inp.consume()
                rem -= dt
                n += 1
            if frame <= 0:
                self.inp.consume()
            t1 = tp()
            self.draw()
            t2 = tp()
            self.display.present(self.canvas)
            t3 = tp()
            if MOBILE:
                perf[0] += t1 - t_wait; perf[1] += t2 - t1; perf[2] += t3 - t2; perf[3] += t3 - t0
                perf[4] += 1; perf[5] = max(perf[5], t3 - t0)
                if perf[3] >= 3.0:
                    n = perf[4]
                    print("[perf] fps %.1f  update %.1fms draw %.1fms present %.1fms  worst %.0fms  scene %s" % (
                        n / perf[3], perf[0] / n * 1000, perf[1] / n * 1000, perf[2] / n * 1000, perf[5] * 1000,
                        type(self.scene).__name__), flush=True)
                    perf[:] = [0.0, 0.0, 0.0, 0.0, 0, 0.0]
        self.dev.close()
        self.save.save()
        pygame.quit()


if __name__ == "__main__":
    if not MOBILE:
        import multiprocessing
        multiprocessing.freeze_support()          # exe에서 개발자 창(별도 프로세스)이 열리도록
    if "--selftest" in sys.argv:
        os.environ.setdefault("SDL_VIDEODRIVER", "dummy")
        os.environ.setdefault("SDL_AUDIODRIVER", "dummy")
        sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "tests"))
        import selftest
        sys.exit(selftest.main())
    Game().main()
