"""윈도우 시험: 가짜 프나펑을 띄우고 매크로(exe/py)로 진짜 키를 눌러 결과를 모음."""
import json
import os
import subprocess
import sys
import time

CFGS = [("up", 700, "auto", "exe"), ("down", 1300, "auto", "exe"), ("up", 1000, "dxgi", "exe"), ("up", 900, "auto", "py")]
os.makedirs("wintest", exist_ok=True)
summary = {}
for sc, sp, cap, how in CFGS:
    n = f"{sc}-{sp}-{cap}-{how}"
    box, res, st = f"wintest/box-{n}.json", f"wintest/res-{n}.json", f"wintest/st-{n}.json"
    try:
        for f in (box, res, st):
            if os.path.exists(f):
                os.remove(f)
        g = subprocess.Popen([sys.executable, "fnfmacro/tools/fakefnf.py", "--scroll", sc, "--speed", str(sp),
                              "--seconds", "30", "--win", "960", "--out", res, "--box", box,
                              "--shot", f"wintest/shot-{n}.png"])
        t0 = time.time()
        while not os.path.exists(box) and time.time() - t0 < 40:
            time.sleep(0.2)
        time.sleep(1.0)
        cmd = ["dist/FNFMacro.exe"] if how == "exe" else [sys.executable, "fnfmacro/fnf_macro.py"]
        cmd += ["--auto", box, "--seconds", "25", "--offset", "0", "--cap", cap, "--stats", st]
        m = subprocess.Popen(cmd)
        try:
            m.wait(60)
        except subprocess.TimeoutExpired:
            m.kill()
        try:
            g.wait(60)
        except subprocess.TimeoutExpired:
            g.kill()
        item = {}
        for k, f in (("game", res), ("macro", st)):
            try:
                with open(f, encoding="utf-8") as fh:
                    item[k] = json.load(fh)
            except Exception as e:
                item[k] = repr(e)
        summary[n] = item
    except Exception as e:
        summary[n] = {"exc": repr(e)}
    print(n, json.dumps(summary[n], ensure_ascii=False)[:600], flush=True)
with open("wintest/summary.json", "w", encoding="utf-8") as f:
    json.dump(summary, f, ensure_ascii=False, indent=1)
