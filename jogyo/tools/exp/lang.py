# 외국어 녹음으로 배운 목소리가 한국어·외국어를 제대로 말하는지. 글=녹음 글까지 배움, 색=목소리 색만
import collections, os, re, subprocess, difflib, unicodedata, numpy as np, librosa, soundfile as sf, whisper
from huggingface_hub import HfApi, hf_hub_download
from resemblyzer import VoiceEncoder, preprocess_wav
R = 'GTSinger/GTSinger'; F = [f for f in HfApi().list_repo_files(R, repo_type='dataset') if f.endswith('.wav') and 'Paired_Speech' in f]; w = whisper.load_model('large-v3-turbo'); v = VoiceEncoder('cpu'); E = lambda p: v.embed_utterance(preprocess_wav(p))
T = {'ko': '안녕하세요. 오늘 점심에는 뭐 먹을까요?', 'en': 'Hello everyone, what should we have for lunch today?', 'ja': 'こんにちは。今日のお昼は何を食べましょうか。', 'zh': '大家好，我们今天中午吃什么呢？'}
n = lambda s: unicodedata.normalize('NFD', re.sub(r'\W', '', s.lower())); A = collections.defaultdict(list)
for L, l in (('Korean', 'ko'), ('English', 'en'), ('Japanese', 'ja'), ('Chinese', 'zh'), ('German', 'de')):
    G = collections.defaultdict(list)
    for f in F:
        if f.startswith(L + '/'): G[os.path.dirname(f)].append(f)
    S = {}
    for k in sorted(G): S.setdefault(k.split('/')[1], k)
    for who, k in list(S.items())[:2]:
        o = []; t = 0
        for f in sorted(G[k]):
            y = librosa.load(hf_hub_download(R, f, repo_type='dataset'), sr=24000)[0]; o += [y, np.zeros(2400)]; t += len(y) / 24000
            if t > 9: break
        y = np.concatenate(o); sf.write('r.wav', np.concatenate([y / abs(y).max() * .8, np.zeros(6000)]), 24000, 'PCM_16'); rt = w.transcribe('r.wav', language=l, fp16=False)['text'].strip(); e = E('r.wav'); print('외국어 녹음', who, round(t, 1), rt, flush=True)
        for m in ('글', '색'):
            for tl, tx in T.items():
                for _ in range(2):
                    if os.path.exists('o.wav'): os.remove('o.wav')
                    subprocess.run(['./cli', '-m', 'm_q8', '-t', tx, '-r', 'r.wav', '-o', 'o.wav', '-j', '4', '-l', tl, '--temperature', '0.8', '--max-tokens', '200'] + (['--ref-text', rt, '--stream'] if m == '글' else []), capture_output=True)
                    if not os.path.exists('o.wav') or os.path.getsize('o.wav') < 9000: A[(L, m, tl)].append((0, 0)); print('외국어 실패', who, m, tl); continue
                    x = w.transcribe('o.wav', language=tl, fp16=False)['text'].strip(); q = (difflib.SequenceMatcher(None, n(tx), n(x)).ratio(), float(e @ E('o.wav'))); A[(L, m, tl)].append(q); print('외국어 하나', who, m, tl, '글 %.2f 닮음 %.2f' % q, x, flush=True)
for k, q in A.items(): print('외국어 평균', *k, '글 %.2f 닮음 %.2f' % tuple(np.mean(q, 0)))
