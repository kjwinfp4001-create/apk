"""가상 폰에서 진짜로 위치가 바뀌고 돌아오는지 시험"""
import os, re, subprocess, time, math
PKG = 'com.example.mockloc'; bad = []
def adb(*a): return subprocess.run(['adb', *a], capture_output=True, text=True, timeout=90).stdout
def sh(c): return adb('shell', c)
os.makedirs('shots', exist_ok=True)
def shot(n): open(f'shots/{n}.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
def ok(n, c, more=''):
    print(('통과 ' if c else '실패 ') + n, more, flush=True)
    if not c: bad.append(n)
def ui():
    for _ in range(5):
        sh('uiautomator dump /sdcard/u.xml'); x = sh('cat /sdcard/u.xml')
        if '<hierarchy' in x: return x
        time.sleep(1)
    return ''
def find(t):
    for m in reversed(list(re.finditer(r'<node [^>]*>', ui()))):  # 십자 가운데 글자 말고 아래 버튼
        s = m.group(0)
        if f'text="{t}"' in s or f'content-desc="{t}"' in s: return list(map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', s).groups()))
def tap(t):
    b = find(t)
    if not b: ok('버튼 있음: ' + t, False); shot('없음-' + t); return
    sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1.5); return b
def loc():
    o = sh('dumpsys location'); i = o.find('gps provider'); m = re.search(r'last location=Location\[gps ([-\d.]+),([-\d.]+)', o[i:]); return (float(m[1]), float(m[2])) if m else None
def far(a, b): return math.hypot((a[0]-b[0])*111000, (a[1]-b[1])*89300) if a and b else 9e9
def shown():
    m = re.search(r'text="(\d+\.\d{7}), (\d+\.\d{7})"', ui()); return (float(m[1]), float(m[2])) if m else None

print(adb('install', '-g', '-r', 'MockLocation.apk'))
sh('settings put global hide_error_dialogs 1; svc power stayon true; input keyevent 82; cmd location set-location-enabled true')
adb('emu', 'geo', 'fix', '126.9245', '37.5572'); time.sleep(2); adb('logcat', '-c')
sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(10); adb('emu', 'geo', 'fix', '126.9245', '37.5572'); time.sleep(4); shot('1-지도')
tap('이 위치로 바꾸기'); ok('허락 전엔 설정으로', find('처음 한 번만 하면 돼요') is not None); shot('2-설정'); tap('뒤로')
sh(f'appops set {PKG} android:mock_location allow; appops set {PKG} SYSTEM_ALERT_WINDOW allow')
tap('이 위치로 바꾸기'); time.sleep(2); ok('폰 위치가 청주로', far(loc(), (36.6424, 127.489)) < 5, loc()); shot('3-켜짐')
g = adb('logcat', '-d', '-s', 'MockLoc'); ok('구글 위치에도 적용', 'mock=true ok' in g, g[-400:])
w = []
for _ in range(12): adb('emu', 'geo', 'fix', '126.9245', '37.5572'); time.sleep(.7); w.append(far(loc(), (36.6424, 127.489)))
ok('진짜 GPS가 들어와도 안 튐', max(w) < 1, f'최대 {max(w):.2f}m')
def fused(): return re.findall(r'last location=Location\[fused ([-\d.]+),([-\d.]+)', sh('dumpsys location'))
f = fused(); ok('fused 위치도 청주', bool(f) and all(far((float(a), float(b)), (36.6424, 127.489)) < 5 for a, b in f), f)
tap('조이스틱'); time.sleep(4); tap('1cm'); a = shown(); tap('동쪽'); b = shown(); d = far(a, b)
ok('십자 한 칸 = 1cm', .005 < d < .016, f'{d*100:.2f}cm'); shot('4-조이스틱')
tap('1m'); s = find('조이스틱'); cx, cy = (s[0]+s[2])//2, (s[1]+s[3])//2
def push(cx, cy, r, ms): # 위로 밀고 ms 동안 유지
    sh(f'input motionevent DOWN {cx} {cy}; input motionevent MOVE {cx} {cy-r}; sleep {ms/1000}; input motionevent UP {cx} {cy-r}'); time.sleep(1)
r = (s[3]-s[1])//2 - 20
a = shown(); push(cx, cy, r, 0); b = shown(); d = far(a, b); ok('1m 고르고 톡 밀면 1m씩', d > .9 and abs(d-round(d)) < .03 and d < 3.1 and b[0] > a[0], f'{d:.2f}m')
a = b; push(cx, cy, r, 3000); b = shown(); d = far(a, b); ok('누르고 있으면 계속', 9 < d < 15 and abs(d-round(d)) < .05, f'{d:.2f}m'); ok('폰 위치도 따라옴', far(loc(), b) < 1, loc()); shot('5-1m씩')
tap('10m'); a = shown(); push(cx, cy, r, 0); b = shown(); d = far(a, b); ok('10m 고르면 10m씩', 9.9 < d < 31, f'{d:.2f}m')
w = find('걷기\n5km/h') or find('걷기&#10;5km/h'); sh(f'input tap {(w[0]+w[2])//2} {(w[1]+w[3])//2}'); time.sleep(1)
a = shown(); push(cx, cy, r, 5000); b = shown(); d = far(a, b); ok('걷기 5초 = 약 7m', 5 < d < 9, f'{d:.2f}m'); tap('10m')
sh('input keyevent 3'); time.sleep(3); shot('6-떠있는조이스틱'); ok('홈에서도 유지', far(loc(), b) < 1)
def frame():
    f = [x for x in re.split(r'Window #\d+ ', sh('dumpsys window windows')) if x.startswith('Window{') and 'MockStick' in x.split(':')[0]]
    return tuple(map(int, re.search(r'[ m]frame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', f[0]).groups())) if f else None
def at(x, y): # 떠 있는 창 안 위치(dp)를 화면 좌표로
    f = frame(); dp = (f[2]-f[0])/196; return int(f[0]+x*dp), int(f[1]+y*dp), dp
def on(): return 'MockService' in sh(f'dumpsys activity services {PKG}')
def front(): return PKG in sh("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'")
ok('떠 있는 창', bool(frame()))
x, y, dp = at(98, 136); a = loc(); push(x, y, int(60*dp), 0); d = far(a, loc()); ok('떠 있는 조이스틱도 10m씩', 9.5 < d < 31, f'{d:.2f}m'); shot('6-떠있는조이스틱')
x, y, _ = at(32, 28); sh(f'input tap {x} {y}'); time.sleep(2); f = frame(); ok('최소화하면 작아짐', f and f[2]-f[0] < 70*dp and on(), f); shot('6b-최소화')
sh(f'input swipe {(f[0]+f[2])//2} {(f[1]+f[3])//2} 900 900 600'); time.sleep(1); g = frame(); ok('최소화한 채 끌기', g[0] > f[0]+200 and g[2]-g[0] < 70*dp, g)
sh(f'input tap {(g[0]+g[2])//2} {(g[1]+g[3])//2}'); time.sleep(2); f = frame(); w = int(sh('wm size').split()[-1].split('x')[0]); ok('누르면 펼쳐지고 화면 안에', f[2]-f[0] > 180*dp and f[2] <= w+2, f)
b = loc()
sh(f'am start -n {PKG}/.MainActivity'); time.sleep(2); tap('지도'); tap('저장한 위치'); shot('7-저장'); tap('대전역'); tap('대전역 지도에서 보기'); time.sleep(3)
ok('켜진 채 다른 곳 고르기', find('이 위치로 바꾸기') is not None); shot('8-대전'); tap('이 위치로 바꾸기'); time.sleep(1); ok('대전역으로 이동', far(loc(), (36.3324, 127.4346)) < 5, loc())
tap('원래 위치로 이동'); time.sleep(2)
ok('앱은 안 닫힘', front()); ok('모의 위치 꺼짐', not on()); ok('돌아왔다고 나옴', find('원래 위치로 돌아왔어요') is not None)
for _ in range(3): adb('emu', 'geo', 'fix', '126.9245', '37.5572'); time.sleep(2)
ok('끄면 원래 위치로', far(loc(), (37.5572, 126.9245)) < 50, loc()); shot('9-원래위치')
b = find('대전광역시 정동 다시 고르기') or find('아까 위치 다시 고르기'); ok('다시 고르기 버튼', b is not None)
if b: sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(2)
tap('이 위치로 바꾸기'); time.sleep(2); ok('다시 켜짐', on() and far(loc(), (36.3324, 127.4346)) < 5, loc())
sh('input keyevent 3'); time.sleep(3); x, y, _ = at(164, 28); sh(f'input tap {x} {y}'); time.sleep(3)
ok('닫기 = 창 사라짐', frame() is None); ok('닫기 = 모의 위치 꺼짐', not on()); ok('닫기 = 앱 종료', PKG not in sh('dumpsys activity activities | grep -E "Hist +#|ActivityRecord"')); l = loc(); ok('가짜 위치 안 남음', far(l, (36.3324, 127.4346)) > 1000, l)
def main(): return sh(f'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER {PKG}').strip().split('.')[-1]
def swipe(): sh('input swipe 500 1700 500 700 300'); time.sleep(1)
ok('처음엔 계산기 B', main() == 'IconB', main())
sh(f'am start -n {PKG}/.MainActivity'); time.sleep(3); tap('설정'); swipe(); shot('A1-설정'); tap('이름과 아이콘'); shot('A2-이름과아이콘')
tap('이름·아이콘 바꾸기'); tap('적용하기'); time.sleep(3); ok('끄면 원래 아이콘', main() == 'IconOwn', main()); ok('앱 안 꺼짐', front())
if not front(): sh(f'am start -n {PKG}/.MainActivity'); time.sleep(2); tap('설정')
swipe(); tap('이름과 아이콘'); tap('계산기 아이콘 C'); tap('적용하기'); time.sleep(3); ok('초록 계산기로', main() == 'IconC', main())
if not front(): sh(f'am start -n {PKG}/.MainActivity'); time.sleep(2); tap('설정')
swipe(); tap('이름과 아이콘'); tap('계산기 아이콘 B')
b = find('앱 이름') or find('계산기'); sh(f'input tap {b[2]-40} {(b[1]+b[3])//2}; input keyevent KEYCODE_MOVE_END; input text Pro'); time.sleep(1); sh('input keyevent 4'); time.sleep(1); shot('A3-직접쓴이름')
tap('적용하기'); time.sleep(3); shot('A4-홈에추가'); ok('다시 계산기 B', main() == 'IconB', main())
b = find('Add to home screen') or find('Add automatically') or find('ADD AUTOMATICALLY'); ok('홈 화면에 추가 창', b is not None)
if b: sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(3)
d = sh('dumpsys shortcut'); ok('바로가기 이름', 'Pro' in d and 'id=look' in d); sh('input keyevent 3'); time.sleep(3); shot('A5-홈')
g = adb('logcat', '-d', '-s', 'MockLoc'); ok('끄면 구글 위치도 복귀', 'mock=false ok' in g.strip().split('\n')[-1], g[-300:])
c = adb('logcat', '-d', '-b', 'crash'); ok('튕김 없음', PKG not in c, c[-3000:] if PKG in c else '')
raise SystemExit(1 if bad else 0)
