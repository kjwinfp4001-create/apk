# Seed-VC / YingMusic: 원래 제작자 코드를 그대로 부름
import sys, os, json, glob, shutil, subprocess, time
from huggingface_hub import hf_hub_download
k, steps = sys.argv[1], sys.argv[2].split(','); N = len(json.load(open('meta.json'))['who']); os.makedirs('o', exist_ok=True); D = os.getcwd()
for n in steps:
    for r in range(N):
        for s in range(N):
            if s == r: continue
            t = time.time(); shutil.rmtree('tmp', ignore_errors=True)
            if k == 'seed': c = ['python', 'inference.py', '--source', f'{D}/song{s}.wav', '--target', f'{D}/ref{r}.wav', '--output', f'{D}/tmp', '--diffusion-steps', n, '--f0-condition', 'True', '--fp16', 'False']; d = 'seed-vc'
            else: c = ['python', 'my_inference.py', '--source', f'{D}/song{s}.wav', '--target', f'{D}/ref{r}.wav', '--expname', f'{D}/tmp', '--diffusion-steps', n, '--checkpoint', hf_hub_download('GiantAILab/YingMusic-SVC', 'YingMusic-SVC-full.pt'), '--config', 'configs/YingMusic-SVC.yml', '--cuda', '0', '--fp16', 'False']; d = 'ying'
            q = subprocess.run(c, cwd=d, capture_output=True, text=True); f = glob.glob('tmp/*.wav')
            if not f: print('노래AI 실패', q.stderr[-1500:]); sys.exit(1)
            os.rename(f[0], f'o/{k}{n}_{s}_{r}.wav'); print('노래AI', k, n, s, r, round(time.time() - t), '초', [l for l in q.stdout.splitlines() if 'RTF' in l], flush=True)
