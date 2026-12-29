# 대역폭 확장: (1) 진짜 48k 녹음을 24k 로 깎았다가 되살려 원본과 비교 (2) 앱이 만든 말·노래에 써 보기
import sys, os, glob, re, time, collections, subprocess, numpy as np, torch, librosa, soundfile as sf, yaml
sys.path.insert(0, 'lava'); torch.set_num_threads(4)
from huggingface_hub import snapshot_download, HfApi, hf_hub_download
from LavaSR.enhancer.enhancer import LavaBWE
from torchmetrics.functional.audio.nisqa import non_intrusive_speech_quality_assessment as nisqa
P = snapshot_download('YatharthS/LavaSR', allow_patterns=['enhancer*', 'config.json']); [print('넓힘 파일', f, os.path.getsize(f) >> 20, 'MB') for f in glob.glob(P + '/enh*/*')]; print('넓힘 설정', open(P + '/enhancer_v2/config.yaml').read().replace('\n', ' / '))
B = LavaBWE(P + '/enhancer_v2'); print('넓힘 층', sum(p.numel() for p in B.bwe_model.parameters()) / 1e6, B.bwe_model.feature_extractor, B.bwe_model.head)
def merge(lo, hi, sr=48000, a=10800, b=11700):  # 원래 있던 소리는 그대로, 없던 높은 소리만 더함
    n = min(len(lo), len(hi)); f = np.fft.rfftfreq(n, 1 / sr); m = np.clip((f - a) / (b - a), 0, 1); m = 3 * m ** 2 - 2 * m ** 3; return np.fft.irfft(np.fft.rfft(lo[:n]) * (1 - m) + np.fft.rfft(hi[:n]) * m, n).astype(np.float32)
def wide(y24):
    lo = librosa.resample(y24, orig_sr=24000, target_sr=48000); t = time.time()
    with torch.no_grad(): m = B.bwe_model; hi = m.head(m.backbone(m.feature_extractor(torch.tensor(lo)[None])))[0].numpy()
    d = time.time() - t; return lo, merge(lo, hi), d / (len(lo) / 48000)
S = lambda y: np.log10(np.abs(librosa.stft(y, n_fft=2048, hop_length=512)) ** 2 + 1e-8)
def lsd(a, b, lo, hi): n = min(len(a), len(b)); x, y = S(a[:n]), S(b[:n]); k = slice(int(lo / 24000 * 1025), int(hi / 24000 * 1025)); e = x[k].mean(0) > -7; return float(np.sqrt(((x[k] - y[k]) ** 2).mean(0))[e].mean())
Q = lambda y: float(nisqa(torch.tensor(y / max(1e-6, abs(y).max()) * .8), 48000)[0])
band = lambda y, a, b: float((lambda P, e: 10 * np.log10(P[int(a / 24000 * 1025):int(b / 24000 * 1025)][:, e].mean() + 1e-12))(np.abs(librosa.stft(y, n_fft=2048, hop_length=512)) ** 2, (lambda r: r > np.percentile(r, 95) * .02)((np.abs(librosa.stft(y, n_fft=2048, hop_length=512)) ** 2).sum(0))))
def tame(lo, hi, want=None, sr=48000):  # 높은 소리를 바로 아래쪽 소리의 기울기에 맞춰 너무 튀지 않게 (조각마다)
    n = min(len(lo), len(hi)); X = librosa.stft(hi[:n], n_fft=2048, hop_length=512); P = np.abs(X) ** 2; k = lambda f: int(f / 24000 * 1025); from scipy.ndimage import uniform_filter1d as u
    L = u(P[k(8000):k(10800)].mean(0), 5) + 1e-12; H = u(P[k(12000):k(16000)].mean(0), 5) + 1e-12; g = np.minimum(1, np.sqrt(L * 10 ** (-.6) / H)); f = np.arange(1025) / 1025 * 24000; m = np.clip((f - 10800) / 900, 0, 1)[:, None]
    return librosa.istft(X * (1 - m + m * g[None]), hop_length=512, n_fft=2048, length=n).astype(np.float32)
R = 'GTSinger/GTSinger'; F = [f for f in HfApi().list_repo_files(R, repo_type='dataset') if f.startswith('Korean/') and f.endswith('.wav')]; A = collections.defaultdict(list); C = collections.defaultdict(list); os.makedirs('wide', exist_ok=True)
for kind in ('Paired_Speech', 'Control_Group'):
    G = collections.defaultdict(list); [G[f.split('/')[1]].append(f) for f in F if kind in f]
    for w in sorted(G):
        for f in sorted(G[w])[::max(1, len(G[w]) // 8)][:8]:
            p = hf_hub_download(R, f, repo_type='dataset'); y, sr = sf.read(p, dtype='float32'); y = y if y.ndim == 1 else y.mean(1); y = librosa.resample(y, orig_sr=sr, target_sr=48000) if sr != 48000 else y; y = y / abs(y).max() * .7
            if len(y) < 48000 * 1.5: continue
            lo, hi, rt = wide(librosa.resample(y, orig_sr=48000, target_sr=24000)); n = min(len(y), len(hi)); A[kind].append((lsd(y, lo, 12000, 20000), lsd(y, hi, 12000, 20000), lsd(y, hi, 0, 10000), Q(y[:n]), Q(lo[:n]), Q(hi[:n]), rt, sr)); C[kind].append((band(y, 12000, 16000) - band(y, 8000, 10800), band(hi, 12000, 16000) - band(hi, 8000, 10800), band(y, 16000, 20000) - band(y, 8000, 10800), band(hi, 16000, 20000) - band(hi, 8000, 10800), Q(tame(lo, hi)), lsd(y, tame(lo, hi), 12000, 20000)))
for k, q in C.items(): print('넓힘 크기', k, '12~16k 원본 %.1f 넓힘 %.1f | 16~20k 원본 %.1f 넓힘 %.1f dB | 누른 것 품질 %.2f 차이 %.2f' % tuple(np.mean(q, 0)))
for k, q in A.items(): print('넓힘 진짜 녹음', '말' if 'Speech' in k else '노래', len(q), '개: 높은 소리 원본과 차이 안 함 %.2f → 함 %.2f (아래쪽 변화 %.3f), 품질 원본 %.2f, 24k %.2f, 넓힘 %.2f, 소리 1초에 %.3f초, 원래 %dHz' % tuple(np.mean(q, 0)))
for k, g in (('말(좁은 녹음)', 'talk/o_[0-3]_*.wav'), ('말(고음질 녹음)', 'talk/o_[45]_*.wav'), ('노래', 'sing/o/앱_*.wav')):
    q = []
    for f in sorted(glob.glob(g)):
        y = librosa.load(f, sr=24000)[0]
        if len(y) < 24000 or abs(y).max() < .01: continue
        lo, hi, rt = wide(y); t = tame(lo, hi); q.append((Q(lo), Q(hi), Q(t), Q(lo[:len(hi)] + (hi - lo[:len(hi)]) * .5), band(hi, 8000, 10800) - band(hi, 2000, 6000), band(hi, 12000, 16000) - band(hi, 8000, 10800), band(t, 12000, 16000) - band(t, 8000, 10800))); [sf.write(f'wide/{k}_{os.path.basename(f)[:-4]}_{m}.wav', z, 48000) for m, z in (('0', lo), ('1', hi), ('2', t))]
    if q: print('넓힘 앱', k, len(q), '개: 품질 24k %.2f, 넓힘 %.2f, 누름 %.2f, 반만 %.2f | 8~10.8k 크기 %.0f, 12~16k 넓힘 %.0f 누름 %.0f dB' % tuple(np.mean(q, 0)), '누름이 나은 비율 %.2f' % np.mean([a[2] > a[0] for a in q]))
