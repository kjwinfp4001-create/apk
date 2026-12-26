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
sh('am','start','-n','com.example.cactustable/.MainActivity');time.sleep(12);shot('1-home')
ok=tap('방 만들기');time.sleep(3);shot('2-make');ok=tap('새 방 열기') and ok;time.sleep(20);shot('3-room')
rot='mCurrentRotation=ROTATION_90' in sh('dumpsys','window') or 'mCurrentRotation=ROTATION_270' in sh('dumpsys','window')
x=ui();code=re.search(r'방 [A-Z0-9]{6} · \d명',x);print('가로',rot,'방',code and code.group(0));print('열림 알림' , '방 열림' in x)
log=subprocess.run(['adb','logcat','-d','-s','chromium:*','AndroidRuntime:E'],capture_output=True,text=True).stdout;open('phone/log.txt','w').write(log);print(log[-2500:])
sh('input','keyevent','4');time.sleep(3);shot('4-back');ask='정말 나가겠습니까' in ui();print('뒤로 확인창',ask)
sys.exit(0 if ok and rot and code and ask and 'FATAL' not in log else 1)
