# 폰과 같은 계열(ARM) 칩에서 쓴 글대로 말하는지: 녹음 글이 맞을 때 / 다를 때
import subprocess, json, re, whisper, os
w = whisper.load_model('small'); T = ['안녕하세요. 오늘 점심에는 뭐 먹을까요?', '내일 비가 온다고 하니까 우산을 꼭 챙겨서 나가세요.']; W = '어제 친구랑 밥 먹으러 갔는데, 생각보다 맛있어서 깜짝 놀랐어. 다음에 또 같이 가자고 했더니 좋대.'
tr = lambda f: w.transcribe(f, language='ko', fp16=False)['text'].strip()
for i in ('2', '3', '0'):
    subprocess.run(['ffmpeg', '-loglevel', 'error', '-y', '-i', f'k{i}.wav', '-af', 'apad=pad_dur=0.25', '-ar', '24000', '-c:a', 'pcm_s16le', f'p{i}.wav'], check=True); real = tr(f'p{i}.wav'); print('확인 녹음', i, real)
    for name, rt in (('글 맞음', real), ('글 다름', W)):
        for t in T:
            if os.path.exists(f'p{i}.wav.ctx'): os.remove(f'p{i}.wav.ctx')
            r = subprocess.run(['./new1', 'tm', f'p{i}.wav', rt, t, '4', 'c.wav'], capture_output=True, text=True, env={**os.environ, 'QW_THREADS': '4', 'QWEN3_TTS_STREAM_CONTEXT_FRAMES': '12'}); s = re.findall(r'소리 ([\d.]+)초', r.stdout); print(f'확인 [{name}] 쓴 글: {t} → 들린 말:', tr('c.wav'), s, flush=True)
