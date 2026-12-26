# 가상 폰: 앱을 켜고 방을 열어 가로로 도는지, 연결 서버에 붙는지 본다
import subprocess,time,re,sys,os
os.makedirs('phone',exist_ok=True)
sh=lambda *a:subprocess.run(['adb','shell',*a],capture_output=True,text=True).stdout
def shot(n):open(f'phone/{n}.png','wb').write(subprocess.run(['adb','exec-out','screencap','-p'],capture_output=True).stdout)
def ui():
    for _ in range(3):
        sh('uiautomator','dump','/sdcard/u.xml');x=sh('cat','/sdcard/u.xml')
        if '<node' in x:return x
        time.sleep(2)
    return ''
def find(t):
    for m in re.finditer(r'<node [^>]*>',ui()):
        n=m.group(0);a=re.search(r'text="([^"]*)"',n).group(1)+'|'+re.search(r'content-desc="([^"]*)"',n).group(1)
        if t in a:
            b=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n).group(1))));return (b[0]+b[2])//2,(b[1]+b[3])//2
def tap(t,tries=12):
    for _ in range(tries):
        p=find(t)
        if p:sh('input','tap',*map(str,p));return True
        time.sleep(3)
    print('못 찾음',t);return False
subprocess.run(['adb','install','-r','CactusTable.apk'],check=True)
subprocess.run(['adb','logcat','-c'])
sh('settings','put','secure','immersive_mode_confirmations','confirmed')
sh('am','start','-n','com.example.cactustable/.MainActivity');time.sleep(12);shot('1-home')
ok=tap('방 만들기');time.sleep(3);shot('2-make');ok=tap('새 방 열기') and ok;time.sleep(20);shot('3-room')
rot='mCurrentRotation=ROTATION_90' in sh('dumpsys','window') or 'mCurrentRotation=ROTATION_270' in sh('dumpsys','window')
# 게임은 계속 움직여서 화면 글자를 못 읽으므로 웹 화면에 직접 물어본다
import json,urllib.request,websocket
pid=sh('pidof','com.example.cactustable').strip();subprocess.run(['adb','forward','tcp:9333',f'localabstract:webview_devtools_remote_{pid}'])
page=json.load(urllib.request.urlopen('http://127.0.0.1:9333/json'))[0]
ws=websocket.create_connection(page['webSocketDebuggerUrl'],suppress_origin=True,timeout=20)
def js(e):
    ws.send(json.dumps({'id':1,'method':'Runtime.evaluate','params':{'expression':e,'returnByValue':True}}))
    while True:
        m=json.loads(ws.recv())
        if m.get('id')==1:return m['result']['result'].get('value')
F="document.querySelector('iframe').contentDocument"
code=js(F+".getElementById('rt').textContent");toast=js(F+".getElementById('toast').textContent");size=js("innerWidth+'x'+innerHeight")
print('가로',rot,size,'|',code,'|',toast,'| 카드',js("document.querySelector('iframe').contentWindow.demo.cards.length"))
sh('input','keyevent','4');time.sleep(3);shot('4-back');ask=js(F+".getElementById('ask').hidden")is False;print('뒤로 확인창',ask)
js(F+".getElementById('yes').click()");time.sleep(4);shot('5-out');back='mCurrentRotation=ROTATION_0' in sh('dumpsys','window');print('나오면 세로',back)
log=subprocess.run(['adb','logcat','-d','-s','chromium:*','AndroidRuntime:E'],capture_output=True,text=True).stdout;print(log[-2000:])
import base64,io
from PIL import Image
for n in ('1-home','3-room','4-back'):
    m=Image.open(f'phone/{n}.png').convert('RGB');m.thumbnail((620,620));o=io.BytesIO();m.save(o,'JPEG',quality=45);print('IMG',n,base64.b64encode(o.getvalue()).decode())
sys.exit(0 if ok and rot and code and '방 열림' in (toast or '') and ask and back and 'FATAL' not in log else 1)
