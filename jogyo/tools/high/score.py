import glob, os, re, json, collections, difflib, numpy as np, librosa, torch, whisper, parselmouth
from resemblyzer import VoiceEncoder, preprocess_wav
v = VoiceEncoder('cpu'); w = whisper.load_model('large-v3-turbo'); L = lambda p, sr=16000: librosa.load(p, sr=sr)[0]; E = lambda y: v.embed_utterance(preprocess_wav(y, source_sr=16000)); mos = torch.hub.load('singmos', 'singmos_pro', source='local'); json.load(open('meta.json'))
@torch.no_grad()
def Q(y): return float(mos(torch.tensor(y[:256000])[None], torch.tensor([min(len(y), 256000)])))
def P(y):
    s = parselmouth.Sound(y.astype(float), 24000); p = s.to_pitch_ac(.01, 75, 14, True, .03, .45, .01, .5, .14, 1300); h = s.to_harmonicity_cc(.01, 75, .1, 1.); return p.selected_array['frequency'], np.array([h.get_value(t) for t in p.xs()])
tx = lambda y: re.sub(r'\W', '', w.transcribe(y, fp16=False, temperature=0)['text'].lower()); S = [L(f'song{i}.wav', 24000) for i in range(3)]; F = [P(x) for x in S]; X = [tx(L(f'song{i}.wav')) for i in range(3)]; C = [E(L(f'chk{i}.wav')) for i in range(3)]; O = [E(L(f'song{i}.wav')) for i in range(3)]
B = ((0, 600), (600, 750), (750, 1300)); r3 = lambda ft, h, st=1: [float(np.mean(h[(ft * st >= a) & (ft * st < b)] < 10)) if ((ft * st >= a) & (ft * st < b)).sum() > 15 else np.nan for a, b in B]
for i in range(3): f, h = F[i]; print('고음 원곡', i, '가운데 %.0f 높은 곳 %.0fHz' % tuple(np.percentile(f[f > 0], [50, 90])), '품질 %.2f' % Q(L(f'song{i}.wav')), '거친 비율(600 아래/600~750/750 위)', np.round(r3(f, h), 2), X[i])
A = collections.defaultdict(list)
for p in sorted(glob.glob('o/*.wav')):
    n, s, r = re.match(r'(.+)_(\d)_(\d)\.wav', os.path.basename(p)).groups(); s, r = int(s), int(r); y = L(p, 24000); y1 = L(p); f, h = P(y); k = min(len(f), len(F[s][0])); a, b = F[s][0][:k], f[:k]; m = re.search(r'키(-?\d+)$', n); st = 2 ** (int(m[1]) / 12) if m else 1; h2 = np.where(b > 0, h[:k], 0); q = (a > 0) & (b > 0); c = 12 * np.log2(np.maximum(b[q], 1) / a[q] / st) if q.any() else np.ones(1) * 9; e = E(y1); R = r3(a, h2)
    M = [Q(y1), e @ C[r % 3], e @ O[s], difflib.SequenceMatcher(None, X[s], tx(y1)).ratio(), (abs(c) < .6).mean(), *R]; A[n, '고음 들려줌' if r > 2 else '말만 들려줌'].append(M); print('고음 하나', n, s, r, '품질 %.2f 닮음 %.3f 원가수 %.3f 가사 %.2f 음정 %.2f 거침 %.2f/%.2f/%.2f' % tuple(M), flush=True)
for n, q in sorted(A.items()): print('고음 평균', *n, len(q), '품질 %.2f 닮음 %.3f 원가수 %.3f 가사 %.2f 음정 %.2f | 거친 비율 600↓ %.2f, 600~750 %.2f, 750↑ %.2f' % tuple(np.nanmean(q, 0)))
