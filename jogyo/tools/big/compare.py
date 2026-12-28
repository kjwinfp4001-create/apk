import sys, json, os, re, subprocess, difflib, unicodedata, collections, numpy as np, torch, librosa, whisper
from resemblyzer import VoiceEncoder, preprocess_wav
name, sec = sys.argv[1], sys.argv[2]; M = json.load(open('refs.json')); T = ['안녕하세요. 오늘 점심에는 뭐 먹을까요?', '아 진짜? 나 그거 어제 처음 알았어. 완전 신기하다!', '내일 비가 온다고 하니까 우산을 꼭 챙겨서 나가세요.']; L = []
for n, q in enumerate(M):
    t = q[sec]; t = t if t[-1] in '.!?' else t + '.'
    for k, x in enumerate(T):
        for r in range(3): L.append((n, k, r, f'r{n}_{sec}.wav', t, x, f'o_{n}_{k}_{r}.wav'))
p = subprocess.run(['./clone', 'm'], input=''.join('\t'.join(l[3:]) + '\n' for l in L), capture_output=True, text=True, env={**os.environ, 'QW_THREADS': '4', 'QWEN3_TTS_STREAM_CONTEXT_FRAMES': '12'}); print('\n'.join(l for l in p.stdout.splitlines() if l.startswith('비교'))); D = {l.split('\t')[1]: l.split('\t')[2:] for l in p.stdout.splitlines() if l.startswith('시간')}
if not D: print('비교 실패', p.stderr[-1500:]); sys.exit(1)
w = whisper.load_model('large-v3-turbo'); v = VoiceEncoder('cpu'); mos = torch.hub.load('tarepan/SpeechMOS:v1.2.0', 'utmos22_strong', trust_repo=True); E = lambda f: v.embed_utterance(preprocess_wav(f)); nn = lambda s: unicodedata.normalize('NFD', re.sub(r'\W', '', s)); C = [E(f'c{n}.wav') for n in range(len(M))]; RR = [E(f'r{n}_{sec}.wav') for n in range(len(M))]; A = []
for n, q in enumerate(M): y = librosa.load(f'c{n}.wav', sr=16000)[0]; print('비교 진짜 사람', n, '닮음 %.3f 자연 %.2f' % (RR[n] @ C[n], float(mos(torch.tensor(y)[None], 16000))))
for n, k, r, _, _, x, o in L:
    if not os.path.exists(o): print('비교 말 못함', o, D.get(o)); A.append((n, k, r, 0, 0, 0, 0, float(D[o][0]), 0)); continue
    y = librosa.load(o, sr=16000)[0]; h = w.transcribe(o, language='ko', fp16=False)['text'].strip(); e = E(o); a = (n, k, r, float(e @ C[n]), float(e @ RR[n]), difflib.SequenceMatcher(None, nn(x), nn(h)).ratio(), float(mos(torch.tensor(y)[None], 16000)), float(D[o][0]), float(D[o][1])); A.append(a); print('비교 하나', name, sec, n, k, r, '닮음 %.3f (녹음과 %.3f) 글 %.2f 자연 %.2f %.1f초 걸려 %.1f초' % a[3:], h, flush=True)
A = np.array(A); f = '닮음 %.3f 글 %.3f 자연 %.2f'; g = lambda B: (B[:, 3].mean(), B[:, 5].mean(), B[:, 6].mean())
print('비교 평균', name, sec + '초', '한 번', f % g(A), '| 깨진 비율 %.2f | 소리 1초에 %.2f초' % ((A[:, 5] < .8).mean(), A[:, 7].sum() / A[:, 8].sum()))
G = collections.defaultdict(list)
for a in A: G[(a[0], a[1])].append(a)
B = np.array([max((x for x in q if x[5] > .8), key=lambda x: x[4], default=max(q, key=lambda x: x[5])) for q in G.values()]); W = np.array([min(q, key=lambda x: x[3]) for q in G.values()]); B2 = np.array([max((x for x in q if x[5] > .8), key=lambda x: x[4] + .05 * x[6], default=max(q, key=lambda x: x[5])) for q in G.values()])
print('비교 평균', name, sec + '초', '셋 중 닮은 것', f % g(B)); print('비교 평균', name, sec + '초', '셋 중 닮고 자연스러운 것', f % g(B2)); print('비교 평균', name, sec + '초', '셋 중 최악', f % g(W))
