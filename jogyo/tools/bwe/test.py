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
R = 'GTSinger/GTSinger'; F = [f for f in HfApi().list_repo_files(R, repo_type='dataset') if f.startswith('Korean/') and f.endswith('.wav')]; A = collections.defaultdict(list); os.makedirs('wide', exist_ok=True)
for kind in ('Paired_Speech', 'Control_Group'):
    G = collections.defaultdict(list); [G[f.split('/')[1]].append(f) for f in F if kind in f]
    for w in sorted(G):
        for f in sorted(G[w])[::max(1, len(G[w]) // 8)][:8]:
            p = hf_hub_download(R, f, repo_type='dataset'); y, sr = sf.read(p, dtype='float32'); y = y if y.ndim == 1 else y.mean(1); y = librosa.resample(y, orig_sr=sr, target_sr=48000) if sr != 48000 else y; y = y / abs(y).max() * .7
            if len(y) < 48000 * 1.5: continue
            lo, hi, rt = wide(librosa.resample(y, orig_sr=48000, target_sr=24000)); n = min(len(y), len(hi)); A[kind].append((lsd(y, lo, 12000, 20000), lsd(y, hi, 12000, 20000), lsd(y, hi, 0, 10000), Q(y[:n]), Q(lo[:n]), Q(hi[:n]), rt, sr))
for k, q in A.items(): print('넓힘 진짜 녹음', '말' if 'Speech' in k else '노래', len(q), '개: 높은 소리 원본과 차이 안 함 %.2f → 함 %.2f (아래쪽 변화 %.3f), 품질 원본 %.2f, 24k %.2f, 넓힘 %.2f, 소리 1초에 %.3f초, 원래 %dHz' % tuple(np.mean(q, 0)))
for k, g in (('말', 'talk/*.wav'), ('노래', 'sing/o/앱_*.wav')):
    q = []
    for f in sorted(glob.glob(g))[:54]:
        y = librosa.load(f, sr=24000)[0]
        if len(y) < 24000 or abs(y).max() < .01: continue
        lo, hi, rt = wide(y); q.append((Q(lo), Q(hi), float((S(hi)[512:900].mean() - S(hi)[300:500].mean()) * 10), rt)); sf.write(f'wide/{k}_{os.path.basename(f)}', hi, 48000)
    if q: print('넓힘 앱', k, len(q), '개: 품질 24k %.2f → 넓힘 %.2f, 높은 소리 크기 %.0fdB, 1초에 %.3f초' % tuple(np.mean(q, 0)), '좋아진 비율 %.2f' % np.mean([a[1] > a[0] for a in q]))
