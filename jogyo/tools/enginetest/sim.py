# 다른 AI로 닮은 정도(resemblyzer)와 발음 유지(whisper, 비율만) 확인
import glob, difflib, collections, numpy as np, whisper
from resemblyzer import VoiceEncoder, preprocess_wav
v = VoiceEncoder('cpu'); w = whisper.load_model('small'); e = lambda f: v.embed_utterance(preprocess_wav(f))
tx = lambda f, l: ''.join(c for c in w.transcribe(f, language=l, fp16=False)['text'].lower() if c.isalnum())
R = {k: e(f'r{k}.wav') for k in '1234'}; S = {k: e(f'{k}.wav') for k in ('s1', 's2')}; L = {'s1': None, 's2': 'en'}; L['s1'] = w.transcribe('s1.wav', fp16=False)['language']
T = {k: tx(f'{k}.wav', L[k]) for k in S}; A = collections.defaultdict(list)
for o in sorted(glob.glob('out/acap*.wav')):
    s, r = o.split('_')[1].split('.')[0].split('r'); c = o.split('_')[2].split('.')[0] if o.count('_') > 1 else '-'
    x = e(o); q = (x @ R[r], x @ S[s], difflib.SequenceMatcher(None, T[s], tx(o, L[s])).ratio()); A[c].append(q); print(o, '결과-목표 %.3f 결과-원곡 %.3f 발음 %.2f' % q)
for c, q in A.items(): print('결과 평균', c, '목표 %.3f 원곡 %.3f 발음 %.2f' % tuple(np.mean(q, 0)))
