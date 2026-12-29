# 긴 글: 문장마다 따로 말해 붙이기(지금) / 한 번에 이어 말하기. 글자 정확도, 억양 폭, 쉬는 길이, 자연스러움
import json, os, re, subprocess, difflib, unicodedata, collections, sys, numpy as np, torch, librosa, soundfile as sf, whisper, parselmouth
from resemblyzer import VoiceEncoder, preprocess_wav
M = json.load(open('refs.json')); T = [['야, 나 오늘 진짜 웃긴 일 있었어. 아침에 버스를 탔는데 사람이 너무 많은 거야.', '그래서 겨우 서 있었는데, 옆에 있던 아저씨가 갑자기 노래를 부르기 시작했어.', '근데 있잖아, 생각보다 너무 잘 부르는 거야! 결국 다 같이 박수까지 쳤다니까?'],
     ['있잖아, 내일 시간 괜찮아? 나 진짜 가고 싶은 데가 생겼거든.', '저번에 말했던 그 식당인데, 드디어 문을 열었대!', '음, 근데 줄이 좀 길 것 같아서 일찍 가야 할 것 같아. 같이 갈래?']]
L = []; I = int(sys.argv[1]); R = range(I, I + 1)
for n in R:
    q = M[n]
    t = q['6']; t = t if t[-1] in '.!?' else t + '.'
    for k, x in enumerate(T):
        for r in range(2):
            for tm in ('.8', '.95'):
                L += [(f'r{n}_6.wav', t, y, f'p_{n}_{k}_{r}_{tm}_{i}.wav', tm) for i, y in enumerate(x)]; L.append((f'r{n}_6.wav', t, ' '.join(x), f'j_{n}_{k}_{r}_{tm}.wav', tm))
p = subprocess.run(['./clone', 'm'], input=''.join('\t'.join(l) + '\n' for l in L), capture_output=True, text=True, env={**os.environ, 'QW_THREADS': '4', 'QWEN3_TTS_STREAM_CONTEXT_FRAMES': '12'}); D = {l.split('\t')[1]: float(l.split('\t')[2]) for l in p.stdout.splitlines() if l.startswith('시간')}
w = whisper.load_model('large-v3-turbo'); v = VoiceEncoder('cpu'); mos = torch.hub.load('tarepan/SpeechMOS:v1.2.0', 'utmos22_strong', trust_repo=True); nn = lambda s: unicodedata.normalize('NFD', re.sub(r'\W', '', s)); E = lambda y: v.embed_utterance(preprocess_wav(y, source_sr=16000)); C = {n: E(librosa.load(f'c{n}.wav', sr=16000)[0]) for n in R}
def ld(f): return librosa.load(f, sr=16000)[0] if os.path.exists(f) and os.path.getsize(f) > 9000 else np.zeros(0, np.float32)
def look(y):
    f = parselmouth.Sound(y.astype(float), 16000).to_pitch(.01, 65, 500).selected_array['frequency']; f = f[f > 0]; e = librosa.feature.rms(y=y, frame_length=400, hop_length=160)[0]; q = e < np.percentile(e, 95) * .04; g = []; c = 0
    for z in q:
        if z: c += 1
        else:
            if c >= 12: g.append(c / 100)
            c = 0
    return float(np.std(12 * np.log2(f / np.median(f)))) if len(f) > 50 else 0, g[1:] if q[0] else g
A = collections.defaultdict(list); G = collections.defaultdict(list)
for n in R: y = ld(f'c{n}.wav'); print('이어 진짜 사람', n, '억양 폭 %.2f' % look(y)[0], '자연 %.2f' % float(mos(torch.tensor(y)[None], 16000)))
for n in R:
    for k, x in enumerate(T):
        for r in range(2):
            for tm in ('.8', '.95'):
                P = [ld(f'p_{n}_{k}_{r}_{tm}_{i}.wav') for i in range(3)]; tr = lambda y: librosa.effects.trim(y, top_db=35)[0] if len(y) else y
                for kind, y, s in (('따로', np.concatenate([np.concatenate([tr(q), np.zeros(3520, np.float32)]) for q in P]), sum(D[f'p_{n}_{k}_{r}_{tm}_{i}.wav'] for i in range(3))), ('이어', tr(ld(f'j_{n}_{k}_{r}_{tm}.wav')), D[f'j_{n}_{k}_{r}_{tm}.wav'])):
                    if len(y) < 16000: A[kind, tm].append((0, 0, 0, 0, 1, s, 1)); continue
                    h = w.transcribe(y, language='ko', fp16=False)['text']; o = difflib.SequenceMatcher(None, nn(' '.join(x)), nn(h)).ratio(); sd, g = look(y); G[kind, tm] += g; A[kind, tm].append((o, E(y) @ C[n], float(mos(torch.tensor(y)[None], 16000)), sd, o < .85, s, len(y) / 16000)); print('이어 하나', kind, tm, n, k, r, '글 %.2f 닮음 %.2f 자연 %.2f 억양 %.2f' % A[kind, tm][-1][:4], '%.1f초 %.1f걸림' % (len(y) / 16000, s), '쉼', ' '.join('%.2f' % z for z in g), flush=True)
for k, q in sorted(A.items()): q = np.array(q); ok = q[q[:, 4] == 0]; print('이어 평균', *k, '깨짐 %.2f | 맞은 것: 글 %.3f 닮음 %.3f 자연 %.2f 억양 폭 %.2f' % (q[:, 4].mean(), *ok[:, :4].mean(0)), '| 1초에 %.2f초' % (q[:, 5].sum() / q[:, 6].sum()), '쉬는 길이 %.2f±%.2f초' % (np.mean(G[k]), np.std(G[k])))
