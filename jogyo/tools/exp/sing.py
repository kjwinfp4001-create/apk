import sys, glob, difflib, collections, numpy as np, torch, librosa, soundfile as sf, whisper, parselmouth
from parselmouth.praat import call
from resemblyzer import VoiceEncoder, preprocess_wav
sys.path.insert(0, 'knn-vc'); torch.set_num_threads(4)
_l = torch.load; torch.load = lambda *a, **k: _l(*a, **{**k, 'weights_only': False})
from hubconf import knn_vc
M = knn_vc(device='cpu'); F = lambda y: M.get_features(torch.tensor(y, dtype=torch.float32)[None])
def f0(y): return parselmouth.Sound(y.astype(float), 16000).to_pitch(.005, 70, 900)
def vals(y): p = f0(y); return p.xs(), p.selected_array['frequency']
def retune(y, fn):  # fn(t, f)->새 음높이
    s = parselmouth.Sound(y.astype(float), 16000); m = call(s, 'To Manipulation', .005, 70, 900); t, f = vals(y); p = call('Create PitchTier', 'p', 0, len(y) / 16000)
    for a, b in zip(t, f):
        if b > 0: call(p, 'Add point', a, float(fn(a, b)))
    if not (f > 0).any(): return y
    call([m, p], 'Replace pitch tier'); return call(m, 'Get resynthesis (overlap-add)').values[0]
v = VoiceEncoder('cpu'); w = whisper.load_model('small'); E = lambda y, sr=16000: v.embed_utterance(preprocess_wav(np.asarray(y, dtype=np.float32), source_sr=sr))
load = lambda p, d=None: librosa.load(p, sr=16000, duration=d)[0]
S = {k: load(f'{k}.wav', 14) for k in ('s1', 's2')}; R = {k: load(f'long{k}.wav') for k in '0123'}; ER = {k: E(x) for k, x in R.items()}; ES = {k: E(x) for k, x in S.items()}
tx = lambda y, l: ''.join(c for c in w.transcribe(y.astype(np.float32), language=l, fp16=False)['text'].lower() if c.isalnum()); L = {'s1': w.transcribe(S['s1'], fp16=False)['language'], 's2': 'en'}; T = {k: tx(x, L[k]) for k, x in S.items()}
A = collections.defaultdict(list)
def rep(n, s, r, y):
    x = E(y); q = (x @ ER[r], x @ ES[s], max(x @ ER[k] for k in ER if k != r), difflib.SequenceMatcher(None, T[s], tx(y, L[s])).ratio()); A[n].append(q); sf.write(f'sing_{n}_{s}{r}.wav', y, 16000)
import subprocess, os
B = '../jogyo/tools/enginetest/build/install/t/bin/t'
def eng(src, k, name, grid): subprocess.run([B, src, f'long{k}.wav', '0', name], env={**os.environ, 'GRID': grid}, check=True, capture_output=True)
for r in '0123':
    base = F(R[r]); me = np.median(vals(R[r])[1][vals(R[r])[1] > 0])
    for s, y in S.items():
        t, f = vals(y); md = np.median(f[f > 0]); up = 2. ** np.clip(round((12 * np.log2(me / md) + 4) / 12), -1, 1); tg = f * up; fix = lambda o: retune(o, lambda a, b: np.interp(a, t[f > 0], tg[f > 0]))
        eng(f'{s}.wav', r, f'_{s}k{r}', '2')
        for n, i in (('A2_지금앱', 0), ('A3_세번', 1), ('A4_네번', 2), ('A3세게', 3), ('A3약', 4), ('A4약', 5)): rep(n, s, r, load(f'out/acap_{s}k{r}_{i}.wav', 14))
        b = fix(M.match(F(y), base, topk=4).numpy()); sf.write('tmp.wav', np.repeat(b[:, None], 1, 1) / max(1, abs(b).max()), 16000, 'PCM_16'); eng('tmp.wav', r, f'_x{s}{r}', '1'); rep('G_knn뒤지금앱', s, r, load(f'out/acap_x{s}{r}_0.wav', 14))
        a = load(f'out/acap_{s}k{r}_0.wav', 14); rep('H_지금앱뒤knn', s, r, fix(M.match(F(a), base, topk=4).numpy())); print('진행', r, s, flush=True)
for n, q in sorted(A.items()): print('노래 결과 평균 %s: 목표 %.3f 원곡 %.3f 다른사람 %.3f 발음 %.2f' % (n, *np.mean(q, 0)), [round(float(z[0]), 2) for z in q])
for k in ER: print('노래 결과 참고: 같은 사람 실제 녹음끼리', k, round(float(E(R[k][:16000 * 14]) @ E(R[k][16000 * 30:16000 * 44])), 3))
