"""오프라인 시험: 가짜 화면을 60fps 로 그리고, 매크로 엔진이 ~4ms 마다 찍어서 판정."""
import os, sys, json, random
os.environ.setdefault("SDL_VIDEODRIVER", "dummy")
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(__file__))
import numpy as np, pygame
from fakefnf import FakeFNF, W, H
from fnf_engine import Engine, geometry

def run(scroll="up", speed=900, seconds=30, seed=1, offset=0.0, fps=60, cap_dt=0.004, lag=0.0, jitter=4,
        auto_offset=-0.025, in_lag=0.0):
    pygame.init()
    g = FakeFNF(scroll, speed, seconds, seed)
    surf = pygame.Surface((W, H))
    reg, lw, pa, s0, s1 = geometry(g.box(jitter=jitter, seed=seed), scroll, (0, 0, W, H))
    eng = Engine(lw, pa, s0, s1, offset=offset, auto_offset=auto_offset)
    frame_dt = 1.0 / fps
    t = 0.0
    next_frame = 0.0
    shown = []   # (화면에 보이기 시작하는 시각, 프레임)
    arr = None
    rnd = random.Random(seed)
    pending = []  # (apply_time, lane, down)
    while t < seconds:
        if t >= next_frame:
            # 대기 중인 입력을 다음 프레임 시작에 처리 (게임 이벤트 루프처럼)
            for ev in sorted(pending):
                if ev[0] <= t:
                    g.key(ev[1], ev[2], t)
            pending = [e for e in pending if e[0] > t]
            g.update(t)
            g.render(surf, t)
            px = pygame.surfarray.array3d(surf)       # (W,H,3)
            shown.append((t + lag, np.ascontiguousarray(px.transpose(1, 0, 2))))
            next_frame += frame_dt
        while len(shown) > 1 and shown[1][0] <= t:
            shown.pop(0)
        tc = t
        if shown and shown[0][0] <= tc:
            arr = shown[0][1]
            strip = arr[reg["top"]:reg["top"] + reg["height"], reg["left"]:reg["left"] + reg["width"]]
            if scroll == "down":
                strip = strip[::-1]
            eng.process(strip, tc)
        for ln, down in eng.due_events(tc):
            pending.append((tc + in_lag, ln, down))
        t += cap_dt * (0.7 + 0.6 * rnd.random())
    r = g.results()
    r.update(scroll=scroll, speed=speed, v_est=round(eng.v or 0), frames=eng.frames,
             auto_ms=round(eng.auto_offset * 1000), err_ms=eng.timing_ms(), ncal=len(eng.cal))
    hits = [n["hit"] for n in g.notes if n["hit"] is not None]
    if len(hits) > 20:
        late = hits[len(hits) // 2:]
        r["mean_2nd_half_ms"] = round(sum(late) / len(late) * 1000, 1)
    return r

if __name__ == "__main__":
    for sc in ("up", "down"):
        for sp in (500, 900, 1400):
            print(json.dumps(run(sc, sp, seconds=float(os.environ.get("SECS", 30)))))
