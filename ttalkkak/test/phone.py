"""가상 폰에서 이어폰 버튼이 진짜로 앱 열기·위치 누르기·행동 실행으로 바뀌는지 시험.
이어폰 신호는 블루투스가 쓰는 것과 같은 길(미디어 버튼)로 보냄"""
import os, re, subprocess, time
PKG = 'com.example.ttalkkak'; PL = 'com.example.ttalkkakplayer'; bad = []
def adb(*a): return subprocess.run(['adb', *a], capture_output=True, text=True, timeout=90).stdout
def sh(c): return adb('shell', c)
os.makedirs('shots', exist_ok=True)
def shot(n): open(f'shots/{n}.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
def ok(n, c, more=''):
    print(('통과 ' if c else '실패 ') + n, more, flush=True)
    if not c: bad.append(n); shot('실패-' + re.sub(r'\W', '', n))
def ui():
    for _ in range(5):
        sh('uiautomator dump /sdcard/u.xml'); x = sh('cat /sdcard/u.xml')
        if '<hierarchy' in x: time.sleep(2.5); return x   # 화면 읽기 도구가 접근성을 잠깐 끊어서 다시 붙을 시간
        time.sleep(1)
    return ''
def find(t, i=-1):  # 겹치면 맨 위에 뜬 창 것
    r = [list(map(int, re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', m.group(0)).groups())) for m in re.finditer(r'<node [^>]*>', ui()) if f'text="{t}"' in m.group(0) or f'content-desc="{t}"' in m.group(0)]
    return r[i] if r and len(r) > i else None
def at(x, y, w=1.2): sh(f'input tap {int(x)} {int(y)}'); time.sleep(w)
def tap(t, i=-1):
    b = find(t, i)
    if not b: ok('버튼 있음: ' + t, False); return
    at((b[0]+b[2])/2, (b[1]+b[3])/2)
def spot(t):  # 다른 앱 위에 뜬 버튼 자리 (화면 읽기 도구를 쓰면 창이 사라져서 기록으로 찾음)
    time.sleep(1); m = re.findall(rf'{t} (\d+) (\d+)', log('TtalkkakChip')); return tuple(map(int, m[-1])) if m else None
def chip(t, p=None):
    p = p or spot(t); ok('뜬 버튼: ' + t, p is not None)
    if p: at(*p)
def top(): return sh("dumpsys activity activities | grep -E 'topResumedActivity|ResumedActivity:' | head -1")
def log(tag): return adb('logcat', '-d', '-s', tag)
def clear(): adb('logcat', '-c'); time.sleep(.3)
def bud(k='play-pause', times=1, w=2.5): sh('; '.join([f'cmd media_session dispatch {k}'] * times)); time.sleep(w)
def home(): sh('input keyevent 3'); time.sleep(1.5)
def player(c=''): sh(f'am start -n {PL}/.PlayerActivity' + (f' --es cmd {c}' if c else '')); time.sleep(2.5)
def app(): sh(f'am start -n {PKG}/.MainActivity'); time.sleep(2)
def owner():
    m = re.search(r'Media button session is (.*)', sh('dumpsys media_session')); return m[1] if m else ''

print(adb('install', '-g', '-r', 'Ttalkkak.apk'), adb('install', '-g', '-r', 'player.apk'))
W, H = map(int, sh('wm size').split()[-1].split('x'))
sh('settings put global hide_error_dialogs 1; svc power stayon false; settings put system screen_off_timeout 1800000; input keyevent 82; locksettings set-disabled true')
app(); time.sleep(3); shot('1-처음'); ok('처음엔 꺼짐', find('꺼짐') is not None)
at(W*.86, H*.075); ok('허락 안내', find('접근성 설정 열기') is not None); shot('2-허락'); sh('input keyevent 4')
home()
sh(f'settings put secure enabled_accessibility_services {PKG}/{PKG}.BudService; settings put secure accessibility_enabled 1'); time.sleep(4)
app(); shot('3-홈'); ok('켜짐으로 바뀜', find('켜짐') is not None); ok('버튼을 이 앱이 받음', PKG + '/' in owner(), owner())
print(log('Ttalkkak')); ok('켜 두는 알림', 'isForeground=true' in sh(f'dumpsys activity services {PKG}'))

b = find('이어폰을 눌러 시험하기'); at((b[0]+b[2])/2, (b[1]+b[3])/2, .7); shot('4-눌러보기')
home(); clear(); bud(); ok('1번 → 카메라', 'amera' in top(), top()); shot('5-카메라')
ok('실행 기록', 'fire 1 app' in log('Ttalkkak'))

# 2번: 앱 고르기
app(); tap('정하기', 0); shot('6-2번'); tap('앱 열기'); tap('앱 고르기'); time.sleep(2); shot('7-앱목록')
b = find('앱 이름 찾기'); at((b[0]+b[2])/2, (b[1]+b[3])/2); sh('input text Settings'); time.sleep(1.5); shot('7b-찾기'); tap('Settings'); ok('2번 정해짐', find('Settings 열기') is not None); shot('8-정한뒤')
home(); clear(); bud('next'); ok('2번(다음 곡 신호) → 설정 앱', 'com.android.settings' in top(), top())
home(); clear(); bud('play-pause', 2); ok('빠르게 두 번 → 2번', 'fire 2' in log('Ttalkkak'), log('Ttalkkak')[-200:])

# 3번: 위치 누르기
app(); tap('정하기'); tap('위치 누르기'); tap('위치 정하기'); player(); shot('9-위치안내'); chip('여기서 고르기')
at(W*.8, H*.8); shot('10-과녁'); chip('저장'); time.sleep(1.5); ok('3번 이름', find('오른쪽 아래 누르기') is not None); shot('11-위치정함')
player(); clear(); bud('previous'); m = re.findall(r'down (\d+) (\d+)', log('TestPlayer'))
ok('3번 → 정한 곳이 눌림', len(m) == 1 and abs(int(m[0][0])-W*.8) < 4 and abs(int(m[0][1])-H*.8) < 4, m)

# 영상 재생 중
player('play'); time.sleep(2); ok('영상 중에도 버튼은 이 앱', PKG + '/' in owner(), owner()); clear(); bud()
l = log('TestPlayer'); ok('영상 중 1번 → 카메라', 'amera' in top(), top()); ok('영상은 안 멈춤', 'key' not in l and 'paused' not in l, l[-300:])
player('pause'); player('play'); time.sleep(1.5); clear(); bud('previous'); m = re.findall(r'down (\d+) (\d+)', log('TestPlayer')); ok('멈췄다 다시 틀어도 3번 됨', len(m) == 1, m)
clear(); bud('next'); ok('영상 중 2번', 'com.android.settings' in top(), top()); ok('영상은 계속', 'key' not in log('TestPlayer'))

# 영상 볼 때도 쓰기 끄기
player('pause'); app(); tap('영상 볼 때도 쓰기'); shot('12-영상끔'); player('play'); time.sleep(2); clear(); bud(w=1.5); l = log('TestPlayer')
ok('끄면 원래대로 멈춤', 'state paused' in l and 'fire' not in log('Ttalkkak'), l[-300:]); bud(w=1.5); ok('다시 누르면 재생', 'state playing' in log('TestPlayer')); bud(w=1.5)
time.sleep(24); clear(); home(); bud(); ok('영상 끝나면 다시 이 앱', 'amera' in top(), top()); app(); tap('영상 볼 때도 쓰기')

# 행동 녹화
app(); tap('오른쪽 아래 누르기'); tap('행동 실행'); shot('13-행동고르기'); tap('행동 녹화하기'); player(); shot('14-녹화안내'); chip('녹화 시작'); sv = spot('저장'); clear()
at(W*.3, H*.4, 2); sh(f'input swipe {int(W*.5)} {int(H*.8)} {int(W*.5)} {int(H*.5)} 500'); time.sleep(2.5); sh(f'input swipe {int(W*.7)} {int(H*.6)} {int(W*.7)} {int(H*.6)} 900'); time.sleep(3); shot('15-녹화중')
ok('녹화하면서 바로 눌림', len(re.findall('down', log('TestPlayer'))) == 3, log('TestPlayer')[-400:]); chip('저장', sv); time.sleep(1.5); ok('3단계로 저장', find('행동 3단계 실행') is not None); shot('16-행동정함')
player(); clear(); bud('previous', w=10); l = log('TestPlayer'); d = re.findall(r'down (\d+) (\d+)', l); u = re.findall(r'up (\d+) (\d+) (\d+)', l)
ok('행동 그대로 실행', len(d) == 3 and len(u) == 3 and abs(int(d[0][0])-W*.3) < 6 and abs(int(u[1][1])-H*.5) < 40 and int(u[2][2]) > 750, (d, u))
clear(); bud('previous', w=.6); bud('previous', w=6); ok('실행 중 다시 누르면 멈춤', len(re.findall('down', log('TestPlayer'))) < 3)

# 화면 꺼짐
home(); sh('input keyevent 223'); time.sleep(3); clear(); bud(w=4); ok('화면 꺼져도 켜지면서 카메라', 'amera' in top() and 'Awake' in sh('dumpsys power | grep mWakefulness='), top())
home(); player('play'); sh('input keyevent 223'); time.sleep(5); clear(); bud(w=4); ok('화면 끄고 음악 중에도', 'fire 1' in log('Ttalkkak') and 'key' not in log('TestPlayer')); player('pause')

# 끄기
app(); at(W*.86, H*.075); ok('끄면 꺼짐', find('꺼짐') is not None); shot('17-끔'); player('play'); clear(); bud(w=1.5); ok('끄면 이어폰이 원래대로', 'key pause' in log('TestPlayer'), log('TestPlayer')[-200:])
app(); at(W*.86, H*.075); home(); clear(); bud(); ok('다시 켜면 됨', 'amera' in top(), top())
print(log('Ttalkkak')[-1500:]); c = adb('logcat', '-d', '-b', 'crash'); ok('튕김 없음', PKG not in c, c[-3000:] if PKG in c else '')
print('실패:', bad); raise SystemExit(1 if bad else 0)
