"""에뮬레이터에서만 한 번 도는 속도 측정 (진짜 폰에서는 실행 안 됨)."""
import subprocess
import time

import pygame


def is_emulator():
    try:
        return subprocess.run(["getprop", "ro.kernel.qemu"], capture_output=True, text=True,
                              timeout=2).stdout.strip() == "1"
    except Exception:
        return False


def run(fonts=None):
    tp = time.perf_counter
    res = []
    t = tp(); x = 0
    for i in range(300000):
        x += i * 2 % 7
    res.append(("python_loop_300k", tp() - t))
    dst = pygame.Surface((480, 270))
    a = pygame.Surface((480, 170), pygame.SRCALPHA); a.fill((40, 120, 200, 128))
    o = pygame.Surface((480, 270)); o.fill((10, 20, 30))
    for name, fn in [
        ("blit_opaque_480x270_x100", lambda: dst.blit(o, (0, 0))),
        ("blit_alpha_480x170_x100", lambda: dst.blit(a, (0, 0))),
        ("fill_small_x100", lambda: dst.fill((1, 2, 3), (10, 10, 5, 2))),
        ("draw_lines_x100", lambda: pygame.draw.lines(dst, (255, 255, 255), False, [(i * 8, 50 + i % 3) for i in range(61)], 2)),
        ("scale_480x270_to_1920x1080_x100", lambda: pygame.transform.scale(dst, (1920, 1080))),
    ]:
        t = tp()
        for _ in range(100):
            fn()
        res.append((name, tp() - t))
    if fonts is not None:
        t = tp()
        for i in range(100):
            fonts.m.render("테스트 문장 %d 바다" % i, True, (255, 255, 255))
        res.append(("font_render_x100", tp() - t))
    print("[bench] " + "  ".join("%s=%.1fms" % (n, v * 1000) for n, v in res), flush=True)
