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
num = lambda s: sum(c.isalnum() for c in s)
def once(q, t, i, rt, o):
    if os.path.exists(o): os.remove(o)
    r = subprocess.run(['./cli', '-m', 'm_' + q, '-t', t, '-r', f'k{i}.wav', '--ref-text', rt, '-o', o, '-j', '4', '-l', 'ko', '--stream', '--temperature', '0.8'], capture_output=True, text=True)
    if not os.path.exists(o): return 0
    y, sr = librosa.load(o, sr=None); y = librosa.effects.trim(y, top_db=30)[0] if len(y) else y; return len(y) / sr
A = []; F = []
for i in list(meta):
    x = w.transcribe(f'k{i}.wav', language='ko', fp16=False)['text'].strip(); print('말하기 결과 녹음 확인', i, '글:', meta[i], '| 실제로 들린 말:', x); meta[i] = x
for i, rt in meta.items():
    rt = rt.strip() + '.'; ref = librosa.effects.trim(librosa.load(f'k{i}.wav', sr=None)[0], top_db=30)[0].size / 24000; pc = np.clip(ref / num(rt), .08, .35)
    for k, t in enumerate(T):
        for rep in range(3):
            want = num(t) * pc + .3; o = f'talk_{i}_{k}_{rep}.wav'; ds = []; t0 = time.time()
            for z in range(1):
                d = once('q8', t, i, rt, f'try{z}.wav'); ds.append(d)
                if want * .5 < d < want * 1.6: break
            b = min(range(len(ds)), key=lambda j: abs(np.log(max(ds[j], .05) / want))); dt = time.time() - t0
            if not os.path.exists(f'try{b}.wav') or ds[b] < .02: print('말하기 결과 실패', i, k, ds, want); F.append(1); continue
            os.rename(f'try{b}.wav', o); tx = w.transcribe(o, language='ko', fp16=False)['text']; m = [e(o) @ e(f'long{i}.wav'), max(e(o) @ e(f'long{x}.wav') for x in meta if x != i), cer(n(t), n(tx)), dt, len(ds)]; A.append(m)
            print('말하기 결과', i, k, '닮음 %.3f 다른사람 %.3f 오류 %.2f 걸림 %.0f초 시도 %d' % tuple(m), '예상 %.1f' % want, [round(x, 1) for x in ds], tx)
print('말하기 결과 평균 방식', os.environ.get('QW_MODE'), np.round(np.mean(A, 0), 3), '실패', len(F), '/', len(A) + len(F), '정확히 말함', sum(m[2] < .15 for m in A))
