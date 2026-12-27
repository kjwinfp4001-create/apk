# 다른 AI(resemblyzer)로 닮은 정도 확인 + 소리 그림
import sys, glob, numpy as np, librosa, matplotlib; matplotlib.use('Agg'); import matplotlib.pyplot as p
from resemblyzer import VoiceEncoder, preprocess_wav
v = VoiceEncoder('cpu'); e = lambda f: v.embed_utterance(preprocess_wav(f)); R = {k: e(f'r{k}.wav') for k in '1234'}
fs = sorted(glob.glob('out/acap*.wav')); S = {k: e(f'{k}.wav') for k in ('s1', 's2')}
f, a = p.subplots(len(fs), 2, figsize=(18, 4 * len(fs)), squeeze=False)
for i, o in enumerate(fs):
    s, r = o[8:].split('.')[0].split('r'); s = s.strip('_'); x = e(o); print(o, '결과-목표 %.3f' % (x @ R[r]), '원곡-목표 %.3f' % (S[s] @ R[r]), '결과-원곡 %.3f' % (x @ S[s]), '결과-다른사람', ['%.2f' % (x @ R[k]) for k in R if k != r])
    for j, q in enumerate((f'{s}.wav', o)): y, sr = librosa.load(q, sr=22050, duration=8); a[i][j].specgram(y + 1e-9, NFFT=1024, Fs=sr, noverlap=768, vmin=-120); a[i][j].set_ylim(0, 8000); a[i][j].set_title(q)
p.tight_layout(); p.savefig('spec.png', dpi=70)
