import json, subprocess, time, glob, difflib, os, re, numpy as np, whisper, librosa
from resemblyzer import VoiceEncoder, preprocess_wav
meta = json.load(open('meta.json')); T = ['안녕하세요. 오늘 점심에는 뭐 먹을까요?', '아 진짜? 나 그거 어제 처음 알았어. 완전 신기하다!', '내일 비가 온다고 하니까 우산을 꼭 챙겨서 나가세요.']
v = VoiceEncoder('cpu'); w = whisper.load_model('medium'); n = lambda s: re.sub(r'[^가-힣0-9]', '', s); e = lambda f: v.embed_utterance(preprocess_wav(f))
def cer(a, b): 
    d = np.arange(len(b) + 1)
    for i, x in enumerate(a, 1):
        p = d.copy(); d[0] = i
        for j, y in enumerate(b, 1): d[j] = min(p[j] + 1, d[j - 1] + 1, p[j - 1] + (x != y))
    return d[-1] / len(a)
import soundfile as sf
for i in meta: a, sr = sf.read(f'k{i}.wav'); sf.write(f'k{i}.wav', np.concatenate([a, np.zeros(sr // 4)]), sr, 'PCM_16')  # 앱과 같게 끝을 조용하게
for q in ('q8',):
    A = []
    for i, rt in meta.items():
        for k, t in enumerate(T):
            o = f'talk_{q}_{i}_{k}.wav'; t0 = time.time(); r = subprocess.run(['./cli', '-m', 'm_' + q, '-t', t, '-r', f'k{i}.wav', '--ref-text', rt, '-o', o, '-j', '4', '-l', 'ko', '--stream', '--temperature', '0.8'], capture_output=True, text=True); dt = time.time() - t0
            if not os.path.exists(o): print('실패', (r.stdout + r.stderr)[-600:]); continue
            y, sr = librosa.load(o, sr=None); L = len(y) / sr; tx = w.transcribe(o, language='ko', fp16=False)['text']; m = [e(o) @ e(f'long{i}.wav'), max(e(o) @ e(f'long{x}.wav') for x in meta if x != i), cer(n(t), n(tx)), dt / max(L, .1), L]; A.append(m); print('말하기 결과', q, i, k, '닮음 %.3f 다른사람 %.3f 오류 %.2f 배속시간 %.1f 길이 %.1f' % tuple(m), tx)
    if A: print('말하기 결과 평균', q, np.round(np.mean(A, 0), 3)); print((r.stdout + r.stderr)[-1500:])
