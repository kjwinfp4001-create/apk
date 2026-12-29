# 글로 적기 + 말투 녹음: 말투 녹음을 참고로 주면 만든 말이 그 말투(빠르기·높이·억양 폭)를 닮는지. 남의 말투는 노래 AI로 내 목소리로 바꾼 뒤 참고로 씀
import sys, os, re, json, subprocess, difflib, unicodedata, collections, numpy as np, torch, librosa, soundfile as sf, whisper, parselmouth
from parselmouth.praat import call
from resemblyzer import VoiceEncoder, preprocess_wav
B = int(sys.argv[1]); M = json.load(open('refs.json')); N = len(M); O = (B + 1) % N; ST = {'평소': (1, 1, 1), '신남': (1 / 1.25, 1.12, 1.7), '차분': (1.25, .94, .5)}; dot = lambda t: t if t[-1] in '.!?' else t + '.'
def mk(src, st, out):
    y = librosa.load(src, sr=24000)[0]; d, p, r = ST[st]
    if st != '평소':
        s = parselmouth.Sound(y.astype(float), 24000); a = call(s, 'To Manipulation', .01, 65, 500); t = call(a, 'Extract pitch tier'); q = s.to_pitch(.01, 65, 500).selected_array['frequency']; m = float(np.median(q[q > 0])); call(t, 'Formula', f'{m * p} * (self / {m}) ^ {r}'); call([t, a], 'Replace pitch tier'); u = call(a, 'Extract duration tier'); call(u, 'Add point', 0, d); call([u, a], 'Replace duration tier'); y = call(a, 'Get resynthesis (overlap-add)').values[0]
    sf.write(out, y / abs(y).max() * .8, 24000, 'PCM_16')
R = {}
for st in ST: mk(f'r{B}_6.wav', st, f'own_{st}.wav'); R['내 ' + st] = (f'own_{st}.wav', dot(M[B]['6']))
for st in ('신남', '차분'):
    mk(f'r{O}_6.wav', st, f'raw_{st}.wav'); R['남 그대로 ' + st] = (f'raw_{st}.wav', dot(M[O]['6']))
    q = subprocess.run(['../jogyo/tools/enginetest/build/install/t/bin/t', f'raw_{st}.wav', f'r{B}_6.wav', f'conv_{st}.wav'], env={**os.environ, 'SPEAK': '1', 'M': os.getcwd() + '/m'}, capture_output=True, text=True); print(q.stdout[-200:], q.stderr[-300:]); R['남 바꿔서 ' + st] = (f'conv_{st}.wav', dot(M[O]['6']))
T = ['있잖아, 내일 시간 괜찮아? 나 진짜 가고 싶은 데가 생겼거든. 같이 갈래?', '오늘 학교에서 선생님이 갑자기 시험을 본다고 해서 깜짝 놀랐어.']; L = [(f, t, x, f'o_{i}_{k}_{r}.wav', '.8', n, x) for i, (n, (f, t)) in enumerate(R.items()) for k, x in enumerate(T) for r in range(3)]
p = subprocess.run(['./clone', 'm'], input=''.join('\t'.join(l[:5]) + '\n' for l in L), capture_output=True, text=True, env={**os.environ, 'QW_THREADS': '4', 'QWEN3_TTS_STREAM_CONTEXT_FRAMES': '12'}); print(p.stderr[-200:])
w = whisper.load_model('large-v3-turbo'); v = VoiceEncoder('cpu'); mos = torch.hub.load('tarepan/SpeechMOS:v1.2.0', 'utmos22_strong', trust_repo=True); nn = lambda s: unicodedata.normalize('NFD', re.sub(r'\W', '', s)); ld = lambda f: librosa.load(f, sr=16000)[0] if os.path.exists(f) and os.path.getsize(f) > 9000 else np.zeros(0, np.float32); E = lambda y: v.embed_utterance(preprocess_wav(y, source_sr=16000)); C, D = E(ld(f'c{B}.wav')), E(ld(f'c{O}.wav'))
def look(y, t): y = librosa.effects.trim(y, top_db=35)[0]; f = parselmouth.Sound(y.astype(float), 16000).to_pitch(.01, 65, 500).selected_array['frequency']; f = f[f > 0]; return len(re.sub(r'\W', '', t)) / (len(y) / 16000), float(np.median(f)), float(np.std(12 * np.log2(f / np.median(f))))
for n, (f, t) in R.items(): print('말투 참고', B, n, '| 1초 %.1f자 높이 %.0f 억양 폭 %.2f' % look(ld(f), t), '닮음 %.3f' % (E(ld(f)) @ C))
A = collections.defaultdict(list)
for l in L:
    y = ld(l[3])
    if len(y) < 16000: A[l[5]].append((np.nan,) * 7 + (1,)); continue
    o = difflib.SequenceMatcher(None, nn(l[6]), nn(w.transcribe(y, language='ko', fp16=False)['text'])).ratio(); e = E(y); A[l[5]].append((*look(y, l[6]), e @ C, e @ D, o, float(mos(torch.tensor(y)[None], 16000)), float(o < .85)))
for n, q in A.items(): print('말투 만든말', B, n, '| 1초 %.1f자 높이 %.0f 억양 폭 %.2f 닮음 %.3f 남닮음 %.3f 글 %.2f 자연 %.2f 깨짐 %.2f' % tuple(np.nanmean(q, 0)), flush=True)
