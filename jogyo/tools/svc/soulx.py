import sys, os, time, json, numpy as np, torch, torch.nn as nn, librosa, soundfile as sf
sys.path.insert(0, 'soulx'); sys.path.insert(0, 'seed-vc'); torch.set_num_threads(4)
from huggingface_hub import hf_hub_download
import soulxsinger.models.modules.llama as LL
from soulxsinger.utils.file_utils import load_config
from soulxsinger.models.soulxsinger_svc import SoulXSingerSVC
# 빠른 판(MeanFlow): 시간 말고 한 걸음 길이도 받는 층 하나가 더 있음
def load(f):
    m = SoulXSingerSVC(load_config('soulx/soulxsinger/config/soulxsinger.yaml')); s = torch.load(hf_hub_download('Soul-AILab/SoulX-Singer', f), map_location='cpu', weights_only=False)['state_dict']; d = m.cfm_decoder.model.diff_estimator
    mf = 'cfm_decoder.model.diff_estimator.interval.weight' in s
    if mf:
        d.interval = nn.Linear(1024, 1024, bias=False); pe, mlp = d.diff_step_embedding, d.diff_step_mlp
        class Id(nn.Module):
            def forward(self, x): return x
        class Both(nn.Module):
            def __init__(self): super().__init__(); self.mlp = mlp; self.interval = d.interval
            def forward(self, x): t, h = x.unbind(-1); return self.mlp(pe(t)) + self.interval(pe(h) - pe(torch.zeros_like(h)))
    m.load_state_dict(s, strict=True)
    if mf: d.diff_step_mlp = Both(); d.diff_step_embedding = Id()
    return m.eval(), mf
def gen(m, mf, c, p, n, cfg, z):
    f = m.cfm_decoder.model; c = f.cond_emb(c); k = p.shape[1]; x = z.clone(); h = 1 / n
    if not mf: torch.manual_seed(0); return f.reverse_diffusion(c, p, n_timesteps=n, cfg=cfg)
    for i in range(n): x = x + h * f.diff_estimator(torch.cat([p, x], 1), torch.tensor([[i * h, h]]), c, torch.ones(1, c.shape[1]))[:, k:]
    return x
if __name__ == '__main__' and sys.argv[1] == 'f0':
    from modules.rmvpe import RMVPE
    R = RMVPE(hf_hub_download('lj1995/VoiceConversionWebUI', 'rmvpe.pt'), is_half=False, device='cpu'); N = len(json.load(open('meta.json'))['who'])
    json.dump({k: [float(v) for v in R.infer_from_audio(torch.tensor(librosa.load(k + '.wav', sr=16000)[0]), thred=.03)[::2]] for i in range(N) for k in (f'ref{i}', f'song{i}')}, open('f0.json', 'w'))
elif __name__ == '__main__':
    from modules.rmvpe import RMVPE
    R = RMVPE(hf_hub_download('lj1995/VoiceConversionWebUI', 'rmvpe.pt'), is_half=False, device='cpu'); f0 = lambda y: R.infer_from_audio(torch.tensor(librosa.resample(y, orig_sr=24000, target_sr=16000)), thred=.03)[::2].copy()
    m, mf = load(sys.argv[1]); N = len(json.load(open('meta.json'))['who']); L = lambda p: librosa.load(p, sr=24000)[0]; os.makedirs('o', exist_ok=True)
    print('노래AI', sys.argv[1], '크기', {k: round(sum(p.numel() for p in x.parameters()) / 1e6, 1) for k, x in m.named_children()}, 'whisper', sum(p.numel() for p in m.whisper_encoder.model.encoder.parameters()) / 1e6)
    with torch.no_grad():
        for r in range(N):
            y = L(f'ref{r}.wav')[:24000 * 12]; fr = f0(y); p = m.mel(torch.tensor(y)[None])
            for s in range(N):
                if s == r: continue
                x = L(f'song{s}.wav'); fs = f0(x); up = float(np.clip(np.round((12 * np.log2(np.median(fr[fr > 0]) / np.median(fs[fs > 0])) + 4) / 12), -1, 1)) * 12
                T = m.mel(torch.tensor(x)[None]).shape[1]; k = p.shape[1]; fit = lambda a, n: np.pad(a, (0, max(0, n - len(a))))[:n]
                fc = torch.cat([m.f0_to_coarse(torch.tensor(fit(fr, k))[None]), m.f0_to_coarse(torch.tensor(fit(fs, T))[None], f0_shift=int(up * 5))], 1)
                W = lambda a, n: nn.functional.pad(q := m.whisper_encoder.encode(torch.tensor(a)[None], 24000), (0, 0, 0, max(0, n - q.shape[1])))[:, :n]
                c = torch.cat([W(y, k), W(x, T)], 1) + m.f0_encoder(fc); z = torch.randn(1, T, 128, generator=torch.Generator().manual_seed(0))
                for a in sys.argv[2:]:
                    n, g = map(float, a.split(':')); t = time.time(); o = gen(m, mf, c, p, int(n), g, z); d = time.time() - t; w = m.vocoder(o.transpose(1, 2)).squeeze().numpy(); print('노래AI', a, s, r, '올림', up, '%.0f초 + 소리 %.0f초 / 노래 %.0f초' % (d, time.time() - t - d, len(x) / 24000), flush=True); sf.write(f'o/soulx{"빠름" if mf else ""}{int(n)}_{s}_{r}.wav', w, 24000)
