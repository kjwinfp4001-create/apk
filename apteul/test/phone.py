"""가상 폰에서 자르기 → 홈 화면 아이콘 → 틀 없이 열기 → VPN 켜고 끄기까지 진짜로 시험"""
import os, re, subprocess, time, html
PKG = 'com.example.apteul'; bad = []
def adb(*a): return subprocess.run(['adb', *a], capture_output=True, text=True, timeout=90).stdout
def sh(c): return adb('shell', c)
os.makedirs('shots', exist_ok=True); N = [0]
def shot(n): N[0] += 1; open(f'shots/{N[0]:02}-{n}.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
def ok(n, c, more=''):
    print(('통과 ' if c else '실패 ') + n, more, flush=True)
    if not c: bad.append(n)
def ui():
    for _ in range(5):
        sh('rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml'); x = sh('cat /sdcard/u.xml')
        if 'aerr_wait' in x: # 가상 폰이 느려서 뜨는 창 (앱틀이면 실패)
            print('응답 없음 창:', re.findall(r'text="([^"]*responding)', html.unescape(x))); b = re.search(r'aerr_wait"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)', x); b = list(map(int, b.groups())); sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(3); continue
        if '<hierarchy' in x: return html.unescape(x)
        time.sleep(1)
    return ''
def find(t, wait=8):
    end = time.time() + wait
    while True:
        l = [m.group(0) for m in re.finditer(r'<node [^>]*>', ui())]
        if t.startswith('edit:'): l = [s for s in l if 'class="android.widget.EditText"' in s][int(t[5:]):][:1]; t2 = None
        else: t2 = t
        for s in (l if t2 is None else []) + [s for s in l if any(f'{k}="{t}"' in s for k in ('text', 'content-desc', 'hint'))] + [s for s in l if len(t) > 5 and re.search(f'text="[^"]*{re.escape(t)}', s) or t[:3] == 're:' and re.search(f'(text|content-desc)="[^"]*{t[3:]}"', s)]:
            return list(map(int, re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', s).groups()))
        if time.time() > end: return None
def tap(t, wait=8):
    b = find(t, wait)
    if not b: ok('버튼 있음: ' + t, False); shot('없음'); return
    sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1.2); return b
def tun(): return 'inet ' in sh('ip -4 addr show tun0 2>/dev/null')
def hits(): return open('site.log').read().split('\n')
def top(): return sh("dumpsys activity activities | grep -E 'topResumedActivity'")
def put(u): tap('edit:0') or print([m[:300] for m in re.findall(r'<node [^>]*>', ui())][-12:]); sh(f"input text '{u}'"); time.sleep(.5); sh('input keyevent 66'); time.sleep(3)
def pin():
    for t in ('Add to home screen', 'Add automatically', 'Add to Home screen', 'ADD TO HOME SCREEN'):
        if find(t, 3): tap(t); return True
    return False

print(adb('install', '-r', 'Apteul.apk'))
sh('settings put global hide_error_dialogs 1; svc power stayon true; input keyevent 82; settings put secure immersive_mode_confirmations confirmed'); adb('logcat', '-c')
time.sleep(25); sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(8); ui(); shot('처음'); ok('빈 첫 화면', find('아직 자른 앱 없음') is not None)
put('http://10.0.2.2:8080/'); shot('만들기')
x = ui(); ok('사이트 이름 자동', 'text="시험 가게"' in x); ok('사이트 아이콘 가져옴', any('/i.png' in h for h in hits()))
k = find('왼쪽으로 밀어서 자르는 칼'); ok('칼 있음', bool(k))
if k: y = (k[1]+k[3])//2; sh(f'input swipe {k[2]-80} {y} 40 {y} 600')
time.sleep(2); shot('홈화면추가창'); ok('홈 화면 추가 창', pin()); time.sleep(2)
ok('아이콘 고정됨', 'Pinned' in (d := sh(f'dumpsys shortcut {PKG}')) or 'pinned' in d.lower())
sh('input keyevent 3'); time.sleep(3); shot('폰홈')
if not find('시험 가게', 4): sh('input swipe 900 1200 100 1200 200'); time.sleep(2); shot('폰홈2')
tap('시험 가게'); time.sleep(5); shot('열림'); x = ui()
ok('아이콘 누르면 사이트', 'RunActivity' in top(), top().strip()); ok('화면에 사이트', '쪽 /' in x); ok('VPN 안 켬', not tun())
v = sh('dumpsys window | grep -E "statusBars|navigationBars" | head -40'); ok('폰 막대 숨음', bool(re.search(r'type=statusBars[^\n]*visible=false', v)) or 'visible=false' in v, v[:300])
ok('광고 막힘', '광고 막힘' in x); ok('빈 광고 칸 숨김', '칸 숨김 숨김' in x, re.findall('칸 [^"]*', x)); tap('둘째 쪽'); time.sleep(2); ok('링크는 안에서', '쪽 /two' in ui()); sh('input keyevent 4'); time.sleep(2); ok('뒤로 = 앞쪽', '쪽 /' in ui() and '쪽 /two' not in ui())
def openapp(n):
    sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(2); tap(n); tap('열기'); time.sleep(4); return ui()
def state(x): return re.findall(r'(쿠키|저장) (있음|없음)', x)
sh('input keyevent 4'); time.sleep(2); x = openapp('시험 가게'); ok('로그인만 남김: 닫아도 로그인 그대로', state(x) == [('쿠키', '있음'), ('저장', '있음')], state(x))
# VPN 앱: 터널로만 닿는 주소
sh('input keyevent 3'); adb('push', 'wg.conf', '/sdcard/Download/wg.conf'); sh('content call --uri content://media --method scan_volume --arg external_primary'); time.sleep(2)
sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(3); tap('설정'); tap('파일 넣기'); time.sleep(3); shot('파일고르기'); tap('wg.conf'); time.sleep(3); shot('VPN허락')
tap('OK'); ok('설정 파일 들어감', find('빼기') is not None and find('wg.conf') is not None); shot('VPN설정'); tap('뒤로')
n = len(hits()); put('http://10.66.0.1:8080/'); time.sleep(4); h = [i for i in hits()[n-1:] if i]; ok('아이콘도 VPN으로', bool(h) and all(i.startswith('10.66.0.2 ') for i in h), h); ok('아이콘 뒤 VPN 꺼짐', not tun())
for i in range(4): tap('뒤로'); n = len(hits()); put(f'http://10.66.0.1:8080/?{i}'); time.sleep(3 + i); h = [i for i in hits()[n-1:] if i]; ok(f'아이콘 VPN 다시 {i}', bool(h) and all(i.startswith('10.66.0.2 ') for i in h), h)
tap('뒤로'); put('http://10.66.0.1:8080/'); time.sleep(3); tap('열면 VPN 켜기'); tap('re:글자'); tap('edit:1'); sh('input keyevent KEYCODE_MOVE_END; input text X'); sh('input keyevent 4'); time.sleep(1); shot('VPN앱만들기'); tap('자르기'); time.sleep(2); ok('추가 창 2', pin()); time.sleep(1)
sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(2); shot('목록'); n = len(hits()); tap('시험 가게X'); shot('앱메뉴'); tap('열기'); find('IP 10.66.0.2', 25); shot('VPN열림'); x = ui(); ok('VPN 켜짐', tun()); ok('VPN 주소로 접속', 'IP 10.66.0.2' in x, [h for h in hits()[n-1:]]); ok('쪽 뜸', '시험 가게' in x)
if 'IP 10.66.0.2' not in x:
    print(subprocess.run('sudo wg show; sudo ss -lun; ip -br a; sudo dmesg | grep -i wireguard | tail -5', shell=True, capture_output=True, text=True).stdout)
    print(sh('ip rule; ip route show table all | grep tun; dumpsys connectivity | grep -i "vpn" | head -8')); print('\n'.join(l for l in adb('logcat', '-d').split('\n') if re.search('WireGuard|Apteul|GoBackend', l))[-5000:])
sh('input keyevent 3'); time.sleep(4); ok('닫으면 VPN 꺼짐', not tun())
sh('input keyevent 187'); time.sleep(3); shot('최근앱'); sh('input keyevent 3'); time.sleep(1)
# 전부 지움: 닫으면 그 앱만 깨끗, 다른 앱은 그대로
sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(2); tap('시험 가게'); tap('고치기'); time.sleep(1); tap('광고 막기'); tap('전부 지움'); shot('전부지움'); tap('저장'); time.sleep(1)
x = openapp('시험 가게'); ok('광고 막기 끄면 안 막음', '칸 보임 보임' in x, re.findall('(?:칸|광고) [^"]*', x)); sh('input keyevent 4'); time.sleep(3)
x = openapp('시험 가게'); ok('전부 지움: 뒤로 닫으면 지워짐', state(x) == [('쿠키', '없음'), ('저장', '없음')], state(x))
sh('input keyevent 3'); time.sleep(1); x = openapp('시험 가게'); ok('홈 버튼은 안 닫힘', 'RunActivity' in top())
sh('input keyevent 3'); time.sleep(1); sh('input keyevent 187'); time.sleep(3); sh('input swipe 540 1300 540 200 150'); time.sleep(3); shot('밀어서닫기'); sh('input keyevent 3'); print('밀어 닫은 뒤:', sh(f'pidof {PKG}').strip() or '꺼짐', sh(f'run-as {PKG} ls app_webview'))
sh(f'am force-stop {PKG}'); x = openapp('시험 가게'); ok('전부 지움: 강제로 꺼져도 지워짐', state(x) == [('쿠키', '없음'), ('저장', '없음')], state(x))
x = openapp('시험 가게X'); find('쿠키 있음', 20); x = ui(); ok('다른 앱 로그인은 그대로', state(x) == [('쿠키', '있음'), ('저장', '있음')], state(x)); sh('input keyevent 3'); time.sleep(3)
print('\n'.join(re.findall('(?:통 따로|아이콘 길|vpn).*', adb('logcat', '-d', '-s', 'Apteul'))))
# 서버가 죽었을 때 진짜 IP로 새면 안 됨
subprocess.run('sudo wg set wg0 peer "$(cat cp)" remove', shell=True); n = len(hits())
sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(2); tap('시험 가게X'); tap('열기'); ok('서버 죽으면 알림', find('VPN 서버가 답이 없음', 40) is not None); shot('VPN실패'); ok('VPN 없이 안 새어 나감', len(hits()) == n, hits()[n-1:]); ok('실패 뒤 VPN 꺼짐', not tun())
sh(f'am start -W -n {PKG}/.MainActivity'); time.sleep(2); put('http://10.66.0.1:8080/two'); time.sleep(16); ok('아이콘도 안 새어 나감', len(hits()) == n, hits()[n-1:]); ok('뒤에 VPN 꺼짐', not tun())
g = adb('logcat', '-d', '-s', 'AndroidRuntime:E', 'Apteul:E', 'chromium:E'); print('다른 꺼짐 기록:', [l[-150:] for l in g.split('\n') if 'FATAL' in l or 'Process:' in l or 'PID:' in l or 'uiautomator' in l][:8]); ok('안 꺼짐', f'Process: {PKG}' not in g, g[-3000:] if PKG in g else '')
print('---', '실패:' if bad else '모두 통과', bad); raise SystemExit(bool(bad))
