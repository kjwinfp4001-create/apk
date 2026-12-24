"""가상 폰에서 가짜 제미나이로 전체 흐름 시험"""
import json, os, subprocess, threading, time
from http.server import BaseHTTPRequestHandler, HTTPServer
PKG = 'com.example.daesinson'
plan, seen = [], []
class H(BaseHTTPRequestHandler):
    def do_POST(s):
        b = json.loads(s.rfile.read(int(s.headers['Content-Length'])))
        seen.append((s.path, b['contents'][0]['parts'][0]['text'][-160:].replace(chr(10), ' | '), 'inlineData' in json.dumps(b)))
        a = plan.pop(0) if plan else {'action': 'done', 'say': '끝', 'risky': False}
        r = json.dumps({'candidates': [{'content': {'parts': [{'text': json.dumps(a)}]}}]}).encode()
        s.send_response(200); s.send_header('Content-Length', str(len(r))); s.end_headers(); s.wfile.write(r)
    def log_message(s, *a): pass
threading.Thread(target=HTTPServer(('0.0.0.0', 8099), H).serve_forever, daemon=True).start()
def adb(*a): return subprocess.run(['adb', *a], capture_output=True, text=True, timeout=60).stdout
def sh(c): return adb('shell', c)
os.makedirs('shots', exist_ok=True)
def shot(n): open(f'shots/{n}.png', 'wb').write(subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout)
def state():
    l = [x for x in adb('logcat', '-d', '-s', 'HANDTEST').splitlines() if 'state=' in x]; return l[-1].split('state=')[1].strip() if l else ''
def say(t): sh(f"am broadcast -a daesinson.SAY -p {PKG} --es t '{t}'"); time.sleep(.4); return state()
def front(): return sh("dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'")
bad = []
def vol():
    # 진짜 버튼처럼 입력 장치로 보내기 (input keyevent 는 접근성 키 필터를 건너뜀)
    adb('root'); time.sleep(3); adb('wait-for-device')
    dev = ''
    for l in sh('getevent -pl').splitlines():
        if l.startswith('add device'): dev = l.split(':')[1].strip()
        if 'KEY_VOLUMEDOWN' in l: break
    print('볼륨 장치', dev, sh(f'sendevent {dev} 1 114 1; sendevent {dev} 0 0 0; sleep 0.1; sendevent {dev} 1 114 0; sendevent {dev} 0 0 0'))
def ok(n, c, more=''):
    print(('통과 ' if c else '실패 ') + n, more, flush=True)
    if not c: bad.append(n)
def T(x, y, r=False): return {'action': 'tap', 'x': x, 'y': y, 'risky': r, 'say': '누르기'}

print(adb('install', '-g', '-r', 'hook.apk'))
sh('settings put global hide_error_dialogs 1; svc power stayon true; input keyevent 82')
sh(f'settings put secure enabled_accessibility_services {PKG}/{PKG}.HandService; settings put secure accessibility_enabled 1')
time.sleep(3); adb('logcat', '-c')
sh(f'am start -n {PKG}/.MainActivity --es key TESTKEY'); time.sleep(4); shot('1-화살')
w, h = map(int, sh('wm size').split()[-1].split('x'))
up = lambda: 'VoiceService' in sh(f'dumpsys activity services {PKG}')
for _ in range(6): # 막 켜진 가상 폰은 느려서 첫 터치가 씹힐 수 있음
    sh(f'input tap {w//2} {h*2//5}'); time.sleep(5)
    if up(): break
    print('다시 누름', front())
ok('서비스 켜짐', up())
ok('화살 누르면 홈으로 나감', PKG not in front(), front())
shot('2-대기')
ok('대기 중엔 명령 무시', say('open settings') == 'WAIT')
ok('부르면 손 나옴', say('스타플레티나') == 'READY'); time.sleep(1); shot('3-손')
plan[:] = [{'action': 'open', 'text': 'Settings', 'risky': False, 'say': '설정 열기'}, T(500, 500, True), {'action': 'swipe', 'x': 500, 'y': 800, 'x2': 500, 'y2': 400, 'risky': False, 'say': '내리기'}]
ok('일 시작', say('설정 열어줘') == 'RUN')
for _ in range(60):
    time.sleep(.5)
    if say('음') == 'ASK': break
ok('위험한 동작 전에 물음표', state() == 'ASK'); ok('설정 앱 열림', 'settings' in front().lower(), front()); shot('4-물음표')
before = front()
say('응'); time.sleep(6); ok('응 하면 누르고 끝남', say('음') in ('READY',), state()); shot('5-누른뒤'); ok('눌렀다고 기록됨', 'tap(500,500) 누르기 → 됨' in (seen or [('', '')])[-1][1], str([x[1] for x in seen])); ok('실제로 눌려서 화면이 바뀜', front() != before, front())
ok('화면 사진이 전송됨', bool(seen) and seen[0][2], str(seen[:2]))
sh(f"am broadcast -a daesinson.SAY -p {PKG} --es t '스타플레티나 더 월드'"); shot('6-더월드'); time.sleep(1.5); shot('7-더월드중'); time.sleep(6); shot('8-더월드끝')
plan[:] = [{'action': 'wait', 'risky': False, 'say': '기다리기'}] * 20
say('기다려줘 봐'); time.sleep(2); ok('일하는 중', state() == 'RUN'); ok('멈춰', say('멈춰') == 'READY'); n = len(seen); time.sleep(4); ok('멈춘 뒤 더 안 함', len(seen) - n == 0, str(len(seen) - n)); shot('9-멈춘뒤손')
say('기다려줘 봐'); time.sleep(2); vol(); time.sleep(.6); ok('볼륨 아래로 멈춤', say('음') == 'READY')
plan[:] = [T(500, 500, True)]; say('뭐 눌러줘'); time.sleep(5); ok('아니라고 하면 안 함', say('아니') and (time.sleep(1.5) or say('음')) == 'READY')
sh(f'am start -n {PKG}/.MainActivity'); time.sleep(2); shot('10-켜짐'); sh(f'input swipe {w//2} {h*2//5} {w//2} {h*2//5} 900'); time.sleep(2)
ok('꾹 누르면 설정', 'SettingsActivity' in front(), front()); shot('11-설정')
ui = sh('uiautomator dump /sdcard/u.xml >/dev/null; cat /sdcard/u.xml'); ok('설정 글자 보임', '제미나이 무료 키' in ui)
crash = adb('logcat', '-d', '-b', 'crash'); ok('튕김 없음', PKG not in crash, crash[-1500:])
import glob, re, io, base64
from PIL import Image
f = sorted(glob.glob('shots/*.png'), key=lambda p: int(re.search(r'/(\d+)-', p)[1]))
o = Image.new('RGB', (6 * 300, 2 * 670))
for i, p in enumerate(f): o.paste(Image.open(p).convert('RGB').resize((296, 658)), (i % 6 * 300, i // 6 * 670))
b = io.BytesIO(); o.save(b, 'JPEG', quality=72); t = base64.b64encode(b.getvalue()).decode()
for i in range(0, len(t), 4000): print('IMG:' + t[i:i + 4000])
print('실패:', bad); raise SystemExit(1 if bad else 0)
