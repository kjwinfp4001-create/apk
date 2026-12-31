"""가상 폰에서: 표준시 맞추기 → 시계가 틀려도 정확한지 → 꺼진 화면에서 23:59에 저절로 켜지기 → 0시"""
import os, re, subprocess, time
PKG = 'com.example.newyear'; bad = []; N = [0]
def adb(*a): return subprocess.run(['adb', *a], capture_output=True, text=True, timeout=120).stdout
def sh(c): return adb('shell', c)
os.makedirs('shots', exist_ok=True)
def shot(n): N[0] += 1; open(f'shots/{N[0]:02}-{n}.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
def ok(n, c, more=''):
    print(('통과 ' if c else '실패 ') + n, more, flush=True)
    if not c: bad.append(n)
def log(): return adb('logcat', '-d', '-s', 'newyear')
def top(): return sh("dumpsys activity activities | grep topResumedActivity")
def start(): sh(f'am start -W -n {PKG}/.MainActivity')
def setclock(ms): sh(f'date @{ms // 1000}; am broadcast -a android.intent.action.TIME_SET -p {PKG} --include-stopped-packages')

print(adb('install', '-r', 'NewYear.apk')); adb('root'); time.sleep(4); adb('wait-for-device')
sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS; settings put global hide_error_dialogs 1; settings put global auto_time 0; settings put secure immersive_mode_confirmations confirmed; input keyevent 82'); time.sleep(15)
# 1. 폰 시계를 일부러 3분 틀리게 → 표준시로 바로잡는지
sh(f'date @{int(time.time()) + 180}'); adb('logcat', '-c'); start(); time.sleep(12); shot('처음')
m = re.findall(r'표준시 (\d+) 폰과 차이 (-?\d+)ms', log()); print(log()[-1500:])
ok('표준시 맞춤', bool(m)); 
if m: ok('3분 틀린 시계를 바로잡음', abs(int(m[-1][1]) + 180000) < 3000, m[-1])
ok('자동 켜기 예약됨', 'com.example.newyear.GO' in sh('dumpsys alarm') and '2026-12-31T1' in log())
ok('전체 화면 알림 허용', 'USE_FULL_SCREEN_INTENT: granted=true' in sh(f'dumpsys package {PKG}'))
# 2. 인터넷 끊고 23:58:15로 → 앱 끄고 화면 끄기 → 23:59에 저절로
sh(f'am force-stop {PKG}; svc wifi disable; svc data disable'); time.sleep(3)
T = 1798729200000; adb('logcat', '-c'); setclock(T - 225000); start(); time.sleep(5); shot('2356')
ok('인터넷 없어도 예약', '2026-12-31T14:56:57' in log(), log()[-400:])
sh('input keyevent 3'); time.sleep(1); sh(f'am kill {PKG}'); sh('input keyevent 26'); time.sleep(2)
ok('화면 꺼짐', 'mWakefulness=Asleep' in (w := sh('dumpsys power | grep mWakefulness=')) or 'Dozing' in w, w.strip())
def now(): return int(sh('date +%s') or 0) * 1000
def until(s):
    while now() < T + s * 1000: time.sleep(.3)
until(-172); ok('23:57에 저절로 켜짐', PKG in top() and 'Awake' in sh('dumpsys power | grep mWakefulness='), top().strip()); shot('저절로켜짐')
until(-140); shot('밈'); until(-83); shot('밈2'); until(-63); shot('밈3'); until(-24); shot('24초'); until(-6); shot('6초')
for q in (1, 3, 5.5, 8, 11.5, 20, 25.5, 30, 34, 44): until(q); shot(f'{q}초뒤')
ok('불꽃 그림판', '불꽃 그림판 true' in log()); ok('곡 준비', '곡 준비됨' in log())
ok('앱 안 죽음', PKG in top() and 'FATAL' not in adb('logcat', '-d', '-s', 'AndroidRuntime')); ok('화면 오류 없음', 'Error' not in log(), [l for l in log().split('\n') if 'Error' in l])
sh(f'am force-stop {PKG}'); start(); time.sleep(6); shot('나중에다시열기'); ok('다시 열어도 새해 화면', PKG in top())
sh('input keyevent 4'); time.sleep(2); print('예약:', re.findall('예약 (.*)', log()))
ok('내년 것 다시 예약', '2027-12-31T14:56:57' in log())
print('결과:', '모두 통과' if not bad else bad); raise SystemExit(bool(bad))
