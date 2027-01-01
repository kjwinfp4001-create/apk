"""가상 폰에서 진짜 AI 파일로 처음부터 끝까지: 파일 넣기 → 대화 → +/− → 껐다 켜기 → 전부 지우기 (비행기 모드)"""
import json, os, re, subprocess, time
PKG = 'com.example.secretai'; M = 'gemma-3-1b-it-Q4_K_M.gguf'; bad = []
def adb(*a, t=900): return subprocess.run(['adb', *a], capture_output=True, text=True, errors='replace', timeout=t).stdout
def sh(c): return adb('shell', c)
os.makedirs('shots', exist_ok=True)
def shot(n): open(f'shots/{n}.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
def ok(n, c, more=''):
    print(('통과 ' if c else '실패 ') + n, more, flush=True)
    if not c: bad.append(n)
def ui():
    for _ in range(6):
        sh('rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml'); x = sh('cat /sdcard/u.xml')
        m = "isn't responding" in x.replace('&apos;', "'") and re.search(r'text="(?:Wait|Close app)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
        if m: g = list(map(int, m.groups())); sh(f'input tap {(g[0]+g[2])//2} {(g[1]+g[3])//2}'); time.sleep(2); continue   # 가상 폰의 다른 앱이 멈췄다는 창 닫기
        if '<hierarchy' in x: return x
        time.sleep(1)
    return ''
def find(t, x=None):
    for m in reversed(list(re.finditer(r'<node [^>]*>', x or ui()))):  # 같은 글이면 아래쪽 버튼
        s = m.group(0)
        if f'text="{t}' in s or f'content-desc="{t}"' in s: return list(map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', s).groups()))
def tap(t, need=True):
    for _ in range(4):
        b = find(t)
        if b: sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1.5); return b
        time.sleep(1.5)
    if need: ok('버튼 있음: ' + t, False); shot('없음')
def talk():
    try: return json.loads(sh(f'run-as {PKG} cat files/talk.json'))
    except Exception: return {'c': [], 's': {}}
def answers(): return [l for c in talk()['c'] for l in c['log'] if not l['me']]
def wait(n, sec=420):
    t = time.time()
    while time.time() - t < sec:
        if len(answers()) >= n: time.sleep(1.5); return time.time() - t
        time.sleep(2)
    return None
def until(f, sec):
    t = time.time()
    while time.time() - t < sec:
        if f(): return time.time() - t
        time.sleep(.7)
def pick(name):
    tap('받은 파일 고르기'); time.sleep(3)
    if not find(name):
        tap('Show roots', False); tap('Downloads', False); time.sleep(2)
    tap(name)

print(adb('install', '-r', 'phone.apk'))
open('memo.txt', 'w').write('hello'); adb('push', 'memo.txt', '/sdcard/Download/memo.txt'); print(adb('push', M, f'/sdcard/Download/{M}')[-200:]); time.sleep(20)
sh('settings put global hide_error_dialogs 1; svc power stayon true; input keyevent 82; cmd connectivity airplane-mode enable')
p = sh(f'dumpsys package {PKG}'); ok('인터넷 권한 없음', 'android.permission.INTERNET' not in p); ok('권한 0개', 'requested permissions' not in p, re.findall(r'requested permissions:.*?(?=\n\s*\w+ permissions|\Z)', p, re.S)[:1])
sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(4); shot('1-첫실행'); ok('켜자마자 키보드 안 뜸', 'mInputShown=true' not in sh('dumpsys input_method'))
pick('memo.txt'); time.sleep(3); ok('엉뚱한 파일은 거절', find('AI 파일이 아니에요') is not None); shot('2-엉뚱한파일')
B = [subprocess.Popen(['adb', 'shell', 'while :; do :; done']) for _ in range(6)]   # 코어를 전부 바쁘게: 여기서도 깨어나야 함
pick(M); time.sleep(1); shot('3-옮기는중')
t = time.time(); up = False
time.sleep(5); shot('3.5-깨우는중')
while time.time() - t < 300 and not up: x = ui(); up = '인터넷 권한 없음' in x and '무슨 얘기 할까?' in x; time.sleep(2)
ok('바쁜 폰에서도 AI가 깨어남', up and time.time() - t < 120, f'{time.time()-t:.0f}초'); shot('4-새대화')
if not up: raise SystemExit(1)
for p in B: p.kill()
sh('pkill -f "while :"'); B = [subprocess.Popen(['adb', 'shell', 'while :; do :; done']) for _ in range(2)]   # 답할 땐 코어 절반만 바쁘게
tap('물은 몇 도에 끓어?'); time.sleep(6); shot('5-쓰는중'); s = wait(1, 240); a = answers(); ok('바쁜 폰에서도 답함', s is not None and s < 200, s)
for p in B: p.kill()
sh('pkill -f "while :"'); time.sleep(3)
if not a: shot('답없음'); print(adb('logcat', '-d')[-3000:]); raise SystemExit(1)
ok('답이 나옴', bool(a), f'{s}초 {a}'); ok('맞는 답', bool(a) and '100' in a[0]['t'] + a[0].get('o', '')); ok('답이 한국어', bool(a) and len(re.findall('[가-힣]', a[0]['t'])) > 1); ok('답 1개만 써서 빠름', bool(a) and 'o' not in a[0])
shot('6-답'); w0 = talk()['s']['w']; tap('더하기'); ok('누르면 바로 배움', find('이제 ') is not None); time.sleep(1); ok('배운 게 저장됨', talk()['s']['w'] != w0 and talk()['s']['p'] == 1); shot('7-더하기')
x = answers()[0]['t']; tap('다른 답 쓰기'); s = until(lambda: 'o' in answers()[0], 60); ok('누르면 다른 답을 씀', s is not None and answers()[0]['t'] != x, (s, answers()[0]['t'][:80])); time.sleep(2); tap('빼기'); ok('두 답 따로 배움', talk()['s']['p'] == 1 and talk()['s']['m'] == 1)
tap('비밀 AI에게 말하기'); time.sleep(1); shot('8-키보드'); sh('input text "1+1=?"'); tap('보내기'); s = wait(2); ok('이어서 답함', s is not None, answers()[1:]); shot('9-이어서')

def views():  # 글자가 계속 바뀌면 uiautomator가 못 읽어서, 화면 구조를 직접 읽음
    o = {}; st = []
    for l in sh(f'dumpsys activity {PKG}').split('\n'):
        m = re.match(r'( *)[\w.$]+\{\w+ (\w)\S* \S+ (-?\d+),(-?\d+)-(-?\d+),(-?\d+)(.*)', l)
        if not m: continue
        d = len(m[1]); x0, y0, x1, y1 = map(int, m.groups()[2:6]); st = [s for s in st if s[0] < d]; ox, oy = (st[-1][1], st[-1][2]) if st else (0, 0); vis = m[2] == 'V' and all(s[3] for s in st)
        st.append((d, ox + x0, oy + y0, vis)); i = re.search(r'id/(\w+)', m[7])
        if i: o[i[1]] = (vis, ox + (x0 + x1) // 2, oy + (y0 + y1) // 2)
    return o
tap('대화 목록'); tap('최대 답변 시간'); shot('9.1-시간고르기'); tap('10초'); ok('시간을 고르면 보임', find('10초') is not None); sh('input keyevent 4'); time.sleep(1)
B = [subprocess.Popen(['adb', 'shell', 'while :; do :; done']) for _ in range(6)]; Q = 'Tell%sme%sa%svery%slong%sstory%sabout%sa%sfox%sin%stwenty%ssentences'
def ask_long(): tap('비밀 AI에게 말하기'); sh(f'input text "{Q}"'); time.sleep(1); tap('보내기')
seen = lambda: views().get('slow', (False,))[0]
n = len(answers()); ask_long(); s = until(seen, 90); ok('10초 넘으면 물어봄', s is not None, s); shot('9.2-물어봄'); v = views().get('halt')
if v: sh(f'input tap {v[1]} {v[2]}'); s = until(lambda: len(answers()) > n, 30); ok('멈추면 쓴 데까지 보여 줌', s is not None, (s, answers()[-1]['t'][:90])); time.sleep(1); ok('물음이 사라짐', not seen()); shot('9.3-멈춤')
n = len(answers()); ask_long(); until(seen, 90); v = views().get('more')
if v: sh(f'input tap {v[1]} {v[2]}'); time.sleep(3); ok('계속 누르면 물음이 사라짐', not seen() and len(answers()) == n)
for p in B: p.kill()
sh('pkill -f "while :"'); s = until(lambda: len(answers()) > n, 400); ok('계속하면 끝까지 씀', s is not None, answers()[-1]['t'][-60:]); time.sleep(2)
tap('대화 목록'); tap('답 2개 중 고르기'); ok('2개 고르기 켜짐', find('켜짐') is not None); sh('input keyevent 4'); time.sleep(1); n = len(answers()); tap('비밀 AI에게 말하기'); sh('input text "2+3=?"'); tap('보내기'); s = until(lambda: len(answers()) > n, 120); ok('켜면 2개 써서 고름', s is not None and 'o' in answers()[-1], answers()[-1])
tap('대화 목록'); tap('답 2개 중 고르기'); shot('10-목록'); tap('배운 것'); shot('11-배운것'); tap('뒤로')
n0 = len(answers()); sh(f'am force-stop {PKG}; am start -W -n {PKG}/.MainActivity'); time.sleep(6); ok('껐다 켜도 대화가 남음', len(answers()) == n0 and find('더하기') is not None, n0); shot('12-다시켬')
sh('cmd uimode night yes'); time.sleep(4); shot('13-어두운화면'); sh('cmd uimode night no'); time.sleep(3)
tap('대화 목록'); tap('전부 지우기'); time.sleep(1); shot('14-지우기확인'); b = [m for m in re.finditer(r'text="전부 지우기"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', ui())]
if b: g = list(map(int, b[-1].groups())); sh(f'input tap {(g[0]+g[2])//2} {(g[1]+g[3])//2}'); time.sleep(3)
sh("sh -c 'printf GGUF > /sdcard/Download/big.gguf; truncate -s 1700M /sdcard/Download/big.gguf'")
sh(f'mv /sdcard/Download/{M} /sdcard/Download/second.gguf'); time.sleep(1)
def woke(sec=200):
    t = time.time()
    while time.time() - t < sec:
        x = ui()
        if '인터넷 권한 없음' in x and '비밀 AI에게 말하기' in x: return round(time.time() - t)
        time.sleep(2)
active = lambda: re.findall(r'name="model">([^<]*)', sh(f'run-as {PKG} cat shared_prefs/s.xml'))
tap('대화 목록'); tap('AI 모델'); time.sleep(1); shot('15.1-모델목록'); tap('새 AI 파일 넣기'); pick('second.gguf'); s = woke(); ok('둘째 모델을 넣고 씀', s is not None and active() == ['second.gguf'], (s, active()))
tap('대화 목록'); tap('AI 모델'); time.sleep(1); x = ui(); ok('모델 2개가 목록에', 'second' in x and 'gemma' in x.lower()); shot('15.2-모델둘'); tap('모델 gemma-3-1b-it-Q4_K_M'); time.sleep(1); s = woke(); ok('누르면 바꿔 씀', s is not None and active() == [M], (s, active()))
n = len(answers()); tap('비밀 AI에게 말하기'); sh('input text "3+4=?"'); tap('보내기'); s = until(lambda: len(answers()) > n, 90); ok('바꾼 모델로 답함', s is not None, answers()[-1])
tap('대화 목록'); tap('AI 모델'); time.sleep(1); tap('second 지우기'); tap('지우기'); time.sleep(1); ok('안 쓰는 모델 지우기', 'second' not in sh(f'run-as {PKG} ls files/models')); sh('input keyevent 4'); time.sleep(1)
sh('rm /sdcard/Download/second.gguf'); tap('대화 목록'); tap('AI 모델'); tap('새 AI 파일 넣기'); pick('big.gguf'); time.sleep(1); ok('큰 파일은 물어보고', find('1,7') is not None); shot('16-큰파일'); tap('그래도 넣기')
t = time.time(); x = ''
while time.time() - t < 200 and '되돌렸어요' not in x: x = ui(); time.sleep(2)
ok('못 읽는 파일이면 전에 쓰던 걸로', '되돌렸어요' in x and active() == [M], active()); shot('17-되돌림'); tap('다시 깨우기'); t = time.time(); x = ''
ok('전에 쓰던 파일로 다시 깨어남', woke() is not None); print(sh(f'run-as {PKG} ls -la files files/models'))
r = sh(f'run-as {PKG} sh -c "cat files/talk.json*; ls files"'); ok('전부 지우면 글이 안 남음', '끓' not in r and '"p":0' in r, r[-120:]); shot('15-지운뒤')
ok('튕긴 적 없음', 'FATAL EXCEPTION' not in adb('logcat', '-d') and 'Fatal signal' not in adb('logcat', '-d', '-b', 'crash'), adb('logcat', '-d', '-b', 'crash')[-1500:])
print('실패:', bad); raise SystemExit(len(bad))
