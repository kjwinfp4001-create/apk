import sys, os, time, glob, shutil, subprocess, numpy as np, librosa, soundfile as sf
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'svc')); os.makedirs('o', exist_ok=True); kind, cfg, few = sys.argv[1], sys.argv[2:-1], sys.argv[-1] == '적게'
P = [(s, r) for r in ((0, 3, 1, 4) if few else range(6)) for s in range(2 if few else 3)]; D = os.getcwd(); L = lambda p: librosa.load(p, sr=24000)[0]
if kind in ('seed', 'ying'):
    from huggingface_hub import hf_hub_download
    for s, r in P:
        t = time.time(); shutil.rmtree('tmp', ignore_errors=True)
        if kind == 'seed': c, d = ['python', 'inference.py', '--source', f'{D}/song{s}.wav', '--target', f'{D}/ref{r}.wav', '--output', f'{D}/tmp', '--diffusion-steps', cfg[0], '--f0-condition', 'True', '--fp16', 'False'], 'seed-vc'
        else: c, d = ['python', 'my_inference.py', '--source', f'{D}/song{s}.wav', '--target', f'{D}/ref{r}.wav', '--expname', f'{D}/tmp', '--diffusion-steps', cfg[0], '--checkpoint', hf_hub_download('GiantAILab/YingMusic-SVC', 'YingMusic-SVC-full.pt'), '--config', 'configs/YingMusic-SVC.yml', '--cuda', '0', '--fp16', 'False'], 'ying'
        q = subprocess.run(c, cwd=d, capture_output=True, text=True); f = glob.glob('tmp/*.wav')
        if not f: print('고음 실패', q.stderr[-1500:]); sys.exit(1)
        os.rename(f[0], f'o/{kind}{cfg[0]}_{s}_{r}.wav'); print('고음 만듦', kind, s, r, round(time.time() - t), '초', flush=True)
    sys.exit()
import torch, torch.nn as nn, parselmouth, soulx as X
from parselmouth.praat import call
from huggingface_hub import hf_hub_download
from modules.rmvpe import RMVPE
R = RMVPE(hf_hub_download('lj1995/VoiceConversionWebUI', 'rmvpe.pt'), is_half=False, device='cpu'); f0 = lambda y: R.infer_from_audio(torch.tensor(librosa.resample(y, orig_sr=24000, target_sr=16000)), thred=.03)[::2].copy(); m, mf = X.load(kind); fit = lambda a, n: np.pad(a, (0, max(0, n - len(a))))[:n]
def up(y, st):  # 낮게 부르게 한 다음 음높이만 다시 올림(목소리 색은 그대로)
    s = parselmouth.Sound(y.astype(float), 24000); a = call(s, 'To Manipulation', .01, 75, 1100); t = call(a, 'Extract pitch tier'); call(t, 'Multiply frequencies', s.xmin, s.xmax, 2 ** (st / 12)); call([t, a], 'Replace pitch tier'); return call(a, 'Get resynthesis (overlap-add)').values[0]
with torch.no_grad():
    W = lambda a, n: nn.functional.pad(q := m.whisper_encoder.encode(torch.tensor(a)[None], 24000), (0, 0, 0, max(0, n - q.shape[1])))[:, :n]
    for s, r in P:
        y = L(f'ref{r}.wav')[:24000 * 10]; x = L(f'song{s}.wav'); fr, fs = f0(y), f0(x); p = m.mel(torch.tensor(y)[None]); k = p.shape[1]; T = m.mel(torch.tensor(x)[None]).shape[1]; h = torch.cat([W(y, k), W(x, T)], 1); z = torch.randn(1, T, 128, generator=torch.Generator().manual_seed(0))
        for a in cfg:
            n, g, st, back = (a.split(':') + ['0', '0'])[:4]; n = int(n); st = int(st); fc = torch.cat([m.f0_to_coarse(torch.tensor(fit(fr, k))[None]), m.f0_to_coarse(torch.tensor(fit(fs * 2 ** (st / 12), T))[None])], 1); t = time.time(); w = m.vocoder(X.gen(m, mf, h + m.f0_encoder(fc), p, n, float(g), z).transpose(1, 2)).squeeze().numpy(); d = time.time() - t
            if back == '1': w = up(w, -st)
            sf.write(f"o/{'빠름' if mf else '꼼꼼'}{n}{'키%d' % st if st else ''}{'되올림' if back == '1' else ''}_{s}_{r}.wav", w, 24000); print('고음 만듦', a, s, r, round(d), '초', flush=True)
