# 말투 따라 하기: 다른 사람 말의 억양을 살려 목표 목소리로. 앱과 같은 코드로 만든 결과를 채점
import json, os, re, subprocess, difflib, unicodedata, numpy as np, torch, librosa, soundfile as sf, whisper, parselmouth
from resemblyzer import VoiceEncoder, preprocess_wav
N = len(json.load(open('refs.json'))); S = []
for n in range(N): y = librosa.load(f'c{n}.wav', sr=24000)[0]; sf.write(f's{n}.wav', y[:24000 * 9], 24000, 'PCM_16')
P = [(s, r) for s in range(N) for r in range(N)]; a = sum([[f's{s}.wav', f'r{r}_6.wav', f'f_{s}_{r}.wav'] for s, r in P], []); q = subprocess.run(['../jogyo/tools/enginetest/build/install/t/bin/t', *a], env={**os.environ, 'SPEAK': '1', 'M': os.getcwd() + '/m'}, capture_output=True, text=True); print(q.stdout[-300:], q.stderr[-600:])
w = whisper.load_model('large-v3-turbo'); v = VoiceEncoder('cpu'); mos = torch.hub.load('tarepan/SpeechMOS:v1.2.0', 'utmos22_strong', trust_repo=True); nn = lambda s: unicodedata.normalize('NFD', re.sub(r'\W', '', s)); L = lambda f: librosa.load(f, sr=16000)[0]; E = lambda y: v.embed_utterance(preprocess_wav(y, source_sr=16000)); C = [E(L(f'c{n}.wav')) for n in range(N)]; X = [w.transcribe(f's{n}.wav', language='ko', fp16=False)['text'] for n in range(N)]; F0 = lambda y: parselmouth.Sound(y.astype(float), 16000).to_pitch(.01, 65, 500).selected_array['frequency']; Q = lambda y: float(mos(torch.tensor(y)[None], 16000)); A = []
for n in range(N): print('말투 원래 말', n, '자연 %.2f' % Q(L(f's{n}.wav')), X[n])
for s, r in P:
    o = L(f'f_{s}_{r}.wav'); i = L(f's{s}.wav'); a, b = F0(i), F0(o); k = min(len(a), len(b)); m = (a[:k] > 0) & (b[:k] > 0); c = np.corrcoef(np.log(a[:k][m]), np.log(b[:k][m]))[0, 1]; e = E(o); z = (s == r, e @ C[r], e @ C[s], difflib.SequenceMatcher(None, nn(X[s]), nn(w.transcribe(o, language='ko', fp16=False)['text'])).ratio(), c, Q(o) - Q(i), Q(o)); A.append(z); print('말투 하나', s, r, '닮음 %.3f 원래사람 %.3f 글 %.2f 억양 일치 %.2f 자연 변화 %+.2f (%.2f)' % z[1:], flush=True)
A = np.array(A, float)
for t, B in (('남의 말 → 모델', A[A[:, 0] == 0]), ('내 말 → 내 모델', A[A[:, 0] == 1])): print('말투 평균', t, '닮음 %.3f 원래사람 %.3f 글 %.3f 억양 일치 %.2f 자연 변화 %+.2f (%.2f)' % tuple(B[:, 1:].mean(0)))
