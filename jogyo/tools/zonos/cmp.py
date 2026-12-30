# 말하기 AI 비교: 지금(Qwen3-TTS 0.6B Q8, 앱과 같은 설정) / ZONOS3-Mini. 같은 목소리, 같은 한국어 글
import sys, os, re, json, time, base64, subprocess, difflib, unicodedata, collections, urllib.request, numpy as np, librosa, soundfile as sf
B = int(sys.argv[1]); M = json.load(open('refs.json')); dot = lambda t: t if t[-1] in '.!?' else t + '.'
T = ['안녕! 오늘 뭐 먹을까? 나는 떡볶이가 먹고 싶은데.', '내일 비가 온다고 하니까 우산을 꼭 챙겨서 나가세요.', '야, 나 오늘 진짜 웃긴 일 있었어. 아침에 버스를 탔는데 사람이 너무 많은 거야. 그래서 겨우 서 있었는데, 옆에 있던 아저씨가 갑자기 노래를 부르기 시작했어.', '괜찮아, 너무 걱정하지 마. 천천히 하나씩 하다 보면 언젠가는 다 잘될 거야.', '솔직히 말하면 그 영화 끝부분이 좀 이해가 안 됐어. 너는 어땠어?']; R = 2; J = []; QUICK = len(sys.argv) > 2
import parselmouth; from parselmouth.praat import call
for st, (d, p, r) in {'신남': (1 / 1.25, 1.12, 1.7), '차분': (1.25, .94, .5)}.items():
    y = librosa.load(f'r{B}_6.wav', sr=24000)[0]; s = parselmouth.Sound(y.astype(float), 24000); a = call(s, 'To Manipulation', .01, 65, 500); t = call(a, 'Extract pitch tier'); q = s.to_pitch(.01, 65, 500).selected_array['frequency']; m = float(np.median(q[q > 0])); call(t, 'Formula', f'{m * p} * (self / {m}) ^ {r}'); call([t, a], 'Replace pitch tier'); u = call(a, 'Extract duration tier'); call(u, 'Add point', 0, d); call([u, a], 'Replace duration tier'); y = call(a, 'Get resynthesis (overlap-add)').values[0]; sf.write(f'own_{st}.wav', y / abs(y).max() * .8, 24000, 'PCM_16')
rt = dot(M[B]['6']); W = {'지금': f'r{B}_6.wav', '지금 신남녹음': 'own_신남.wav', '지금 차분녹음': 'own_차분.wav'}; W = {'지금': W['지금']} if QUICK else W; L = [(n, k, r, f'q{i}_{k}_{r}.wav', f) for i, (n, f) in enumerate(W.items()) for k in range(len(T)) for r in range(R)]
p = subprocess.run(['./clone', 'm'], input=''.join(f'{f}\t{rt}\t{T[k]}\t{o}\t.8\n' for n, k, r, o, f in L), capture_output=True, text=True, env={**os.environ, 'QW_THREADS': '4', 'QWEN3_TTS_STREAM_CONTEXT_FRAMES': '12'}); D = {l.split('\t')[1]: float(l.split('\t')[2]) for l in p.stdout.splitlines() if l.startswith('시간')}; J += [(n, k, o, D.get(o, 0)) for n, k, r, o, f in L]
S = '../z/servers/ggml/build/zonos3-server'; print(subprocess.run([S, '--help'], capture_output=True, text=True).stdout[:200]); log = open('srv.txt', 'w'); srv = subprocess.Popen([S, 'g/backbone-ptq.gguf', '--cpu', '--port', '1919'], stdout=log, stderr=log)
def get(u, d=None):
    q = urllib.request.Request('http://127.0.0.1:1919' + u, data=json.dumps(d).encode() if d else None, headers={'Content-Type': 'application/json'})
    try: return urllib.request.urlopen(q, timeout=900).read()
    except urllib.error.HTTPError as e: raise RuntimeError(f'{e.code} {e.read()[:400]}')
for _ in range(120):
    try: cap = json.loads(get('/v2/capabilities')); break
    except Exception: time.sleep(2)
else: print('비교 서버 안 켜짐', open('srv.txt').read()[-1500:]); sys.exit(1)
print('비교 기능', {k: cap.get(k) for k in ('speaker_modes', 'speaker_mode_default', 'text_norm_languages', 'laci_languages', 'decoder')}); b64 = lambda f: base64.b64encode(open(f, 'rb').read()).decode()
Z = {'조노스 색만6': (f'r{B}_6.wav', 'embedding', {}), '조노스 색만12': (f'r{B}_12.wav', 'embedding', {}), '조노스 통째6': (f'r{B}_6.wav', 'reference', {}), '조노스 통째12': (f'r{B}_12.wav', 'reference', {}), '조노스 통째 신남녹음': ('own_신남.wav', 'reference', {}), '조노스 통째 차분녹음': ('own_차분.wav', 'reference', {}), '조노스 색만 신남조절': (f'r{B}_12.wav', 'embedding', {'mood.valence': 3, 'mood.arousal': 3}), '조노스 색만 차분조절': (f'r{B}_12.wav', 'embedding', {'mood.arousal': -3, 'delivery.tempo': -2})}
if QUICK: Z = {n: z for n, z in Z.items() if n in ('조노스 색만6', '조노스 색만12')}
for i, (n, (f, mode, c)) in enumerate(Z.items()):
    for k in range(len(T)):
        for r in range(R):
            o = f'z{i}_{k}_{r}.wav'; t = time.time()
            try: open(o, 'wb').write(get('/v2/generate', {'text': T[k], 'language': 'ko', 'stream': False, 'format': 'wav', 'seed': 11 + r, 'speaker_audio_base64': b64(f), 'speaker_mode': mode, **({'controls': c} if c else {})}))
            except Exception as e: print('비교 오류', n, k, str(e)[:500], flush=True); 
            J.append((n, k, o, time.time() - t))
            if k == 0 and r == 0: print('비교 첫 번째', n, '%.1f초 걸림' % (time.time() - t), flush=True)
print('비교 메모리', [l.strip() for l in open(f'/proc/{srv.pid}/status') if 'VmHWM' in l], open('srv.txt').read()[-300:]); srv.kill()
import torch, whisper; from resemblyzer import VoiceEncoder, preprocess_wav
w = whisper.load_model('large-v3-turbo'); v = VoiceEncoder('cpu'); mos = torch.hub.load('tarepan/SpeechMOS:v1.2.0', 'utmos22_strong', trust_repo=True); nn = lambda s: unicodedata.normalize('NFD', re.sub(r'\W', '', s))
def ld(f): return librosa.load(f, sr=16000)[0] if os.path.exists(f) and os.path.getsize(f) > 9000 else np.zeros(0, np.float32)
E = lambda y: v.embed_utterance(preprocess_wav(y, source_sr=16000)); C = E(ld(f'c{B}.wav'))
try:
    from speechbrain.inference.speaker import EncoderClassifier; ec = EncoderClassifier.from_hparams('speechbrain/spkrec-ecapa-voxceleb', savedir='ec'); e2 = lambda y: (lambda q: q / q.norm())(ec.encode_batch(torch.tensor(y)[None]).squeeze())
    c2 = e2(ld(f'c{B}.wav')); sim2 = lambda y: float(e2(y) @ c2)
except Exception as e: print('비교 둘째 귀 없음', str(e)[:200]); sim2 = lambda y: 0
def look(y, t): y = librosa.effects.trim(y, top_db=35)[0]; f = parselmouth.Sound(y.astype(float), 16000).to_pitch(.01, 65, 500).selected_array['frequency']; f = f[f > 0]; return len(re.sub(r'\W', '', t)) / (len(y) / 16000), float(np.median(f)) if len(f) else 0, float(np.std(12 * np.log2(f / np.median(f)))) if len(f) else 0
y = ld(f'c{B}.wav'); print('비교 진짜', B, '자연 %.2f 닮음 %.3f/%.3f' % (float(mos(torch.tensor(y)[None], 16000)), E(ld(f'r{B}_6.wav')) @ C, sim2(ld(f'r{B}_6.wav'))), '1초 %.1f자 높이 %.0f 억양 %.2f' % look(ld(f'r{B}_6.wav'), M[B]['6'])); A = collections.defaultdict(list)
for n, k, o, s in J:
    y = ld(o)
    if len(y) < 12000 or abs(y).max() < .01: A[n].append((1,) + (np.nan,) * 9); print('비교 하나', B, n, k, '안 나옴'); continue
    h = w.transcribe(y, language='ko', fp16=False)['text']; q = difflib.SequenceMatcher(None, nn(T[k]), nn(h)).ratio(); A[n].append((float(q < .85), q, E(y) @ C, sim2(y), float(mos(torch.tensor(y)[None], 16000)), *look(y, T[k]), s / (len(y) / 16000), len(y) / 16000))
    if q < .95: print('비교 하나', B, n, k, '%.2f' % q, h[:90], flush=True)
for n, q in A.items(): print('비교 평균', B, n, '| 깨짐 %.2f 글 %.3f 닮음 %.3f/%.3f 자연 %.2f | 1초 %.1f자 높이 %.0f 억양 %.2f | 1초에 %.2f초' % tuple(np.nanmean(np.array(q), 0)[:9]), flush=True)
