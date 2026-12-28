# 폰과 같은 계열(ARM) 칩에서 쓴 글대로 말하는지: 녹음 글이 맞을 때 / 다를 때
import difflib, unicodedata, subprocess, json, re, whisper, os
w = whisper.load_model('small'); T = ['안녕하세요. 오늘 점심에는 뭐 먹을까요?', '내일 비가 온다고 하니까 우산을 꼭 챙겨서 나가세요.']; W = '어제 친구랑 밥 먹으러 갔는데, 생각보다 맛있어서 깜짝 놀랐어. 다음에 또 같이 가자고 했더니 좋대.'
tr = lambda f: w.transcribe(f, language='ko', fp16=False)['text'].strip()
for i in ('2', '3', '0'):
    subprocess.run(['ffmpeg', '-loglevel', 'error', '-y', '-i', f'k{i}.wav', '-af', 'apad=pad_dur=0.25', '-ar', '24000', '-c:a', 'pcm_s16le', f'p{i}.wav'], check=True); real = tr(f'p{i}.wav')
    for t in ['가, 나, 다, 라, 마.', '가. 나. 다. 라. 마.', '가나다라마.', '가~ 나~ 다~ 라~ 마~', '가 나 다 라 마!']:
        q = []
        for _ in range(3):
            r = subprocess.run(['./new1', 'tm', f'p{i}.wav', real, t, '4', 'c.wav'], capture_output=True, text=True, env={**os.environ, 'QW_THREADS': '4', 'QWEN3_TTS_STREAM_CONTEXT_FRAMES': '12'}); x = re.sub(r'[^가-힣]', '', tr('c.wav')); n = lambda z: unicodedata.normalize('NFD', z)
            q.append((round(difflib.SequenceMatcher(None, n('가나다라마'), n(x)).ratio(), 2), x, re.findall(r'소리 ([\d.]+)초', r.stdout)[-1:]))
        print('확인', i, t, '→', q, flush=True)
