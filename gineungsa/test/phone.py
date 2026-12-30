"""가상 폰에서 진짜로 시험: 알람이 화면을 덮고 울리는지, 안 풀면 잠기는지, 전화는 되는지, 풀면 풀리는지"""
import os, re, subprocess, time, html, json, sys
PKG = 'com.example.gineungsa'; bad = []; N = [0]
def adb(*a): return subprocess.run(['adb', *a], capture_output=True, text=True, timeout=90).stdout
def sh(c): return adb('shell', c)
os.makedirs('shots', exist_ok=True)
def shot(n): N[0] += 1; open(f'shots/{N[0]:02}-{n}.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
def ok(n, c, more=''):
    print(('통과 ' if c else '실패 ') + n, more, flush=True)
    if not c: bad.append(n); shot('실패')
def ui():
    for _ in range(6):
        sh('rm -f /sdcard/u.xml; uiautomator dump --windows /sdcard/u.xml'); x = sh('cat /sdcard/u.xml')
        if '<hierarchy' not in x and '<displays' not in x: sh('uiautomator dump /sdcard/u.xml'); x = sh('cat /sdcard/u.xml')
        if 'aerr_wait' in x: # 가상 폰이 느려서 뜨는 '응답 없음' 창 (우리 앱이면 실패)
            w = re.findall(r'text="([^"]*responding)', html.unescape(x)); print('응답 없음 창:', w)
            if any('컴활' in v for v in w): bad.append('앱이 멈춤')
            b = list(map(int, re.search(r'aerr_wait"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)', x).groups())); sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(4); continue
        if '<node' in x: return html.unescape(x)
        time.sleep(1)
    return ''
def find(t, wait=10):
    end = time.time() + wait
    while True:
        l = re.findall(r'<node [^>]*>', ui())
        for s in [s for s in l if f'="{t}"' in s] + [s for s in l if re.search(f'(text|content-desc)="[^"]*{re.escape(t)}', s)]: # 똑같은 글자 먼저
            return list(map(int, re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', s).groups()))
        if time.time() > end: return None
def tap(t, wait=10):
    b = find(t, wait)
    if not b: return ok('버튼 있음: ' + t, False)
    sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1.5); return b
def lockbtn(n):
    """잠금 화면 버튼 누르기. uiautomator는 접근성 서비스를 잠깐 꺼서 덮개를 못 보니, 찍은 화면에서 분홍 버튼을 찾음"""
    from PIL import Image; import io
    im = Image.open(io.BytesIO(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)).convert('RGB'); w, h = im.size; k = 420 / 160
    y = [i for i in range(h // 3, h) if all(abs(a - b) < 6 for a, b in zip(im.getpixel((w // 6, i)), (0xFB, 0xDD, 0xE4)))]
    if not y: return ok('잠금 화면 버튼 보임', False)
    x, y = {'main': (w // 2, (y[0] + y[-1]) // 2), 'call': (w // 4, y[-1] + int(40 * k)), 'help': (w * 3 // 4, y[-1] + int(40 * k))}[n]; sh(f'input tap {x} {y}'); time.sleep(2)
def top(): return sh("dumpsys activity activities | grep -E 'topResumedActivity'").strip()
def covered(): return '컴활 잠금' in sh('dumpsys window windows | grep -E "Window #|title"')
def ringing(): return 'RingService' in sh(f'dumpsys activity services {PKG}')
def setdate(s): sh(f'su 0 date {s}'); sh('su 0 am broadcast -a android.intent.action.TIME_SET >/dev/null'); time.sleep(2)
def put(**k):
    """설정이 끝난 상태를 바로 넣음 (디버그 빌드라 가능)"""
    st = dict(kind='w', date='2027-01-16', wake=480, study=960, len=60, plan=[['q', 'k'], ['r', 'q', 'k']], apply=dict(on=1, min=540), stOn=1, eve=dict(on=1, min=1200), ready=1798592400000, first='2026-12-30', rd={'1': {}, '2': {}, '3': {}}, notes={}, exams=[], day={}, fn={}, z=None); st.update(k)
    t = json.dumps(st).replace('&', '&amp;').replace('<', '&lt;').replace('"', '&quot;'); sh(f'am force-stop {PKG}')
    open('c.xml', 'w').write(f"<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n<string name=\"state\">{t}</string>\n</map>\n"); adb('push', 'c.xml', '/data/local/tmp/c.xml')
    sh(f'run-as {PKG} mkdir -p shared_prefs; run-as {PKG} cp /data/local/tmp/c.xml shared_prefs/c.xml'); acc(); sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(5)
def acc(): sh('settings delete secure enabled_accessibility_services'); time.sleep(1); sh(f'settings put secure enabled_accessibility_services {PKG}/{PKG}.LockService; settings put secure accessibility_enabled 1'); time.sleep(3)

adb('root'); time.sleep(3); adb('wait-for-device')
print(adb('install', '-r', 'Comhwal.apk')); sh('settings put global hide_error_dialogs 1; svc power stayon true; input keyevent 82; settings put secure immersive_mode_confirmations confirmed; settings put global auto_time 0; su 0 setprop persist.sys.timezone Asia/Seoul; cmd alarm set-timezone Asia/Seoul; settings put system time_12_24 12')
time.sleep(45); ui(); setdate('123010002026.00'); print(sh('date'))
sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(8); shot('첫화면'); ok('첫 화면', find('어떤 시험') is not None)
tap('다음'); shot('날짜'); ok('추천 날짜', find('추천') is not None); tap('이날로'); shot('루틴'); tap('다음'); shot('알람'); tap('다음'); tap('다음'); shot('권한'); ok('권한 화면', find('다른 앱 위에 표시') is not None); tap('시작하기'); shot('홈'); ok('홈', find('오늘 할 일') is not None)
al = sh(f'dumpsys alarm'); w = set(re.findall(r'gineungsa[^\n]*?(study|apply|eve)\b', al)); ok('알람 걸림', len(re.findall(r'(?m)^\s*RTC_WAKEUP[^\n]*' + PKG, al)) >= 3, [x[:160] for x in re.findall(r'[^\n]*' + PKG + r'[^\n]*', al)][:8])

# 허락
sh(f'pm grant {PKG} android.permission.POST_NOTIFICATIONS; appops set {PKG} SYSTEM_ALERT_WINDOW allow; appops set {PKG} USE_FULL_SCREEN_INTENT allow')
put(); ok('접근성 켜짐', 'LockService' in sh('dumpsys accessibility | grep -A4 "Bound services"'), sh('dumpsys accessibility | grep -A3 "Bound services"')[:200])
sh('am start -a android.settings.SETTINGS'); time.sleep(3); ok('공부 시간 전에는 안 잠김', not covered()); shot('설정앱')

# 1) 다른 앱을 쓰는 중에 공부 알람
setdate('123115592026.50'); sh('am start -a android.settings.SETTINGS'); time.sleep(14); ui(); time.sleep(3); shot('공부알람'); ok('4시에 울림', ringing()); ok('화면을 덮음', 'RingActivity' in top(), top()); ok('알림 띠가 안 가림', not re.search(r'channel=ring\b', sh('dumpsys notification --noredact | grep -A40 "NotificationRecord" | grep -o "channel=[a-z]*"')))
x = ui(); ok('남은 문제 수', '40문제' in x); ok('소리 나는 중', bool(re.search(r'usage=USAGE_ALARM[^\n]*state:started|state:started[^\n]*USAGE_ALARM', sh('dumpsys audio'))), re.findall(r'[^\n]*USAGE_ALARM[^\n]*', sh('dumpsys audio'))[-2:])
sh('input keyevent 4'); time.sleep(1); ok('뒤로 눌러도 안 꺼짐', 'RingActivity' in top())
tap('풀러 가기'); time.sleep(4); shot('풀기'); ok('누르면 문제', 'MainActivity' in top() and find('2026 상시 1회') is not None, top()); ok('소리 멈춤', not ringing())
# 2) 안 풀고 나가면 잠김
sh('input keyevent 3'); time.sleep(4); shot('홈버튼잠김'); ok('홈으로 나가면 잠김', covered()); sh('am start -a android.settings.SETTINGS'); time.sleep(3); ok('설정도 잠김', covered()); shot('설정잠김')
lockbtn('call'); time.sleep(4); shot('전화'); ok('전화는 됨', not covered() and 'dialer' in top().lower(), top())
sh('am start -a android.settings.SETTINGS'); time.sleep(3); ok('전화에서 나오면 다시 잠김', covered()); lockbtn('main'); time.sleep(3); ok('이어서 풀기', 'MainActivity' in top() and not covered())
sh('am start -a android.settings.SETTINGS'); time.sleep(3); lockbtn('help'); time.sleep(2); ok('긴급 해제', not covered()); shot('긴급'); setdate('123116152026.00'); time.sleep(7); ok('10분 지나면 다시 잠김', covered()); shot('다시잠김'); lockbtn('help'); time.sleep(6); ok('하루 한 번만 됨', covered())
# 3) 다 풀면 풀림
put(day=dict(d='2026-12-31', n=40, f=0, ids=[], k=0)); sh('am start -a android.settings.SETTINGS'); time.sleep(4); ok('40문제 풀면 풀림', not covered())
# 4) 점수
put(day=dict(d='2026-12-31', n=40, f=0, ids=[], k=0), exams=[dict(d='2026-12-31', p='w', s=42.5)]); sh('am start -a android.settings.SETTINGS'); time.sleep(4); ok('42.5점이면 잠김', covered()); shot('점수잠김')
put(day=dict(d='2026-12-31', n=40, f=0, ids=[], k=0), exams=[dict(d='2026-12-31', p='w', s=50)]); sh('am start -a android.settings.SETTINGS'); time.sleep(4); ok('50점이면 안 잠김', not covered())
# 5) 화면이 꺼져 있을 때 접수 알람
put(); setdate('010408592027.45'); sh('svc power stayon false; input keyevent 223'); time.sleep(20); shot('접수알람'); ok('꺼진 화면이 켜지며 접수 알람', 'RingActivity' in top() and 'Awake' in sh('dumpsys power | grep mWakefulness='), top() + sh('dumpsys power | grep mWakefulness=')); ok('접수 글', find('컴활 접수 시작') is not None)
tap('10분 뒤 다시'); time.sleep(2); ok('미루면 멈춤', not ringing()); setdate('010409102027.05'); time.sleep(12); ok('미룬 알람 다시 울림', ringing() or 'RingActivity' in top(), top()); sh('input keyevent 224'); tap('접수하러 가기'); time.sleep(3); shot('접수하러')
# 6) 껐다 켜도 알람이 남는지, 시험 전날
put(); sh('input keyevent 224; input keyevent 82; svc power stayon true'); sh(f'am broadcast -a android.intent.action.BOOT_COMPLETED -p {PKG}'); setdate('011519592027.50'); time.sleep(16); shot('전날알람'); ok('시험 전날 알람', find('내일이 시험') is not None); tap('확인했음'); ok('확인하면 끝', not ringing())
setdate('011617002027.00'); put(date='2027-01-16', exams=[dict(d='x', p='w', s=10)]); sh('am start -a android.settings.SETTINGS'); time.sleep(4); ok('시험 당일은 안 잠김', not covered())
c = sh(f'logcat -d -b crash | grep -A12 {PKG}'); ok('앱이 죽은 적 없음', PKG not in c, c[:1500])
print('실패:', bad); sys.exit(bool(bad))
