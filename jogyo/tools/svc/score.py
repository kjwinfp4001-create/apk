import sys, glob, os, re, json, collections, difflib, numpy as np, librosa, torch, whisper, parselmouth
from resemblyzer import VoiceEncoder, preprocess_wav
N = len(json.load(open('meta.json'))['who']); v = VoiceEncoder('cpu'); w = whisper.load_model('small'); L = lambda p: librosa.load(p, sr=16000)[0]
E = lambda y: v.embed_utterance(preprocess_wav(y, source_sr=16000)); S = [L(f'song{i}.wav') for i in range(N)]; ES = [E(x) for x in S]; ER = [E(np.concatenate([L(f'ref{i}.wav'), L(f'chk{i}.wav')])) for i in range(N)]
tx = lambda y: re.sub(r'[^가-힣a-z]', '', w.transcribe(y, language='ko', fp16=False, temperature=0)['text'].lower()); T = [tx(x) for x in S]
f0 = lambda y: parselmouth.Sound(y.astype(float), 16000).to_pitch(.01, 70, 1000).selected_array['frequency']; F = [f0(x) for x in S]
try: mos = torch.hub.load('South-Twilight/SingMOS:v1.1.2', 'singing_ssl_mos_v1', trust_repo=True)
except Exception as e:
    print('점수 노래 품질 채점 못 씀', repr(e)[:300]); mos = None
M = lambda y: float(mos(torch.tensor(y)[None], torch.tensor([len(y)]))) if mos else 0
for i in range(N): print('점수 원곡 %d: 품질 %.2f, 같은 사람(말) 닮음 %.3f, 가사 %s' % (i, M(S[i]), ES[i] @ ER[i], T[i]))
A = collections.defaultdict(list)
for p in sorted(glob.glob('o/*.wav')):
    n, s, r = re.match(r'(.+)_(\d)_(\d)\.wav', os.path.basename(p)).groups(); s, r = int(s), int(r); y = L(p); f = f0(y); k = min(len(f), len(F[s])); a, b = F[s][:k], f[:k]; q = (a > 0) & (b > 0); c = 12 * np.log2(b[q] / a[q]) if q.any() else np.ones(1) * 9; c = c - 12 * np.round(np.median(c) / 12); e = E(y)
    h = librosa.load(p, sr=None)[0]; m = (e @ ES[r], e @ ER[r], e @ ES[s], difflib.SequenceMatcher(None, T[s], tx(y)).ratio(), (abs(c) < .5).mean(), q.sum() / max(1, (a > 0).sum()), M(y)); A[n].append(m); print('점수 하나 %s %d→%d 닮음(노래) %.3f 닮음(말) %.3f 원가수 %.3f 가사 %.2f 음정 %.2f 소리남 %.2f 품질 %.2f' % (n, s, r, *m))
for n, m in sorted(A.items()): print('점수 평균 %-10s 닮음(노래) %.3f 닮음(말) %.3f 원가수 %.3f 가사 %.2f 음정 %.2f 소리남 %.2f 품질 %.2f' % (n, *np.mean(m, 0)))
