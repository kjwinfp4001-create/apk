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
o = sh('dumpsys window windows'); f = [x for x in re.split(r'Window #\d+ ', o) if x.startswith('Window{') and f'{PKG}}}' in x.split(':')[0]]
ok('떠 있는 창', bool(f))
if f:
    x1, y1, x2, y2 = map(int, re.search(r'[ m]frame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', f[0]).groups()); dp = (x2-x1)/164
    a = loc(); push((x1+x2)//2, int(y1+104*dp), int(55*dp), 0); d = far(a, loc()); ok('떠 있는 조이스틱도 10m씩', 9.5 < d < 31, f'{d:.2f}m')
    b = loc(); shot('6-떠있는조이스틱')
sh(f'am start -n {PKG}/.MainActivity'); time.sleep(2); tap('지도'); tap('저장한 위치'); shot('7-저장'); tap('대전역'); tap('대전역 지도에서 보기'); time.sleep(3)
ok('켜진 채 다른 곳 고르기', find('이 위치로 바꾸기') is not None); shot('8-대전'); tap('이 위치로 바꾸기'); time.sleep(1); ok('대전역으로 이동', far(loc(), (36.3324, 127.4346)) < 5, loc())
tap('원래 위치로 돌아가기')
ok('누르면 앱 바로 닫힘', PKG not in sh("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'"))
ok('모의 위치 바로 꺼짐', 'MockService' not in sh(f'dumpsys activity services {PKG}'))
l = loc(); ok('가짜 위치 안 남음', far(l, (36.3324, 127.4346)) > 1000, l)
sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(4)
for _ in range(3): adb('emu', 'geo', 'fix', '126.9245', '37.5572'); time.sleep(2)
ok('끄면 원래 위치로', far(loc(), (37.5572, 126.9245)) < 50, loc()); shot('9-꺼짐')
c = adb('logcat', '-d', '-b', 'crash'); ok('튕김 없음', PKG not in c, c[-3000:] if PKG in c else '')
raise SystemExit(1 if bad else 0)
