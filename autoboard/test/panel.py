"""창이 뜨고 아이콘이 눌리는지만 봄"""
import subprocess,io,time,base64
from PIL import Image
def sh(*a): return subprocess.run(['adb',*a],capture_output=True,timeout=120).stdout
def shot(): return Image.open(io.BytesIO(sh('exec-out','screencap','-p'))).convert('RGB')
def red(im,lo=0):
    px=im.load(); P=[(x,y) for y in range(lo,im.height,4) for x in range(0,im.width,4) if abs(px[x,y][0]-163)<8 and abs(px[x,y][1]-35)<8 and abs(px[x,y][2]-27)<8]
    from collections import Counter
    c=Counter((x//60,y//60) for x,y in P); b=c.most_common(1)[0][0]; Q=[p for p in P if abs(p[0]//60-b[0])<=2 and abs(p[1]//60-b[1])<=1]
    return sum(p[0] for p in Q)//len(Q),sum(p[1] for p in Q)//len(Q)
def tap(x,y): sh('shell','input','tap',str(int(x)),str(int(y))); time.sleep(1.2)
sh('install','-r','x86/AutoBoard.apk'); sh('shell','settings','put','global','hide_error_dialogs','1'); time.sleep(40)
S=[]
def out():
    T=Image.new('RGB',(len(S)*411,914))
    for i,s in enumerate(S): T.paste(s.resize((411,914)),(i*411,0))
    b=io.BytesIO(); T.save(b,'JPEG',quality=70); print('IMG'+base64.b64encode(b.getvalue()).decode()+'END',flush=True)
    print(sh('logcat','-d','-s','autoboard:*','boardengine:*','AndroidRuntime:E').decode(errors='replace')[-16000:],flush=True)
import atexit; atexit.register(out)
def find(text):
    for _ in range(30):
        sh('shell','uiautomator','dump','/sdcard/u.xml'); x=sh('exec-out','cat','/sdcard/u.xml').decode()
        for m in re.finditer(r'<node[^>]*?>',x):
            t=re.search(r' text="([^"]*)"',m[0])[1] or re.search(r'content-desc="([^"]*)"',m[0])[1]
            if t==text or (text.endswith('*') and t.startswith(text[:-1])):
                a=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',m[0])[1]))); return (a[0]+a[2])/2,(a[1]+a[3])/2
        w=re.search(r'text="Wait"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]',x)   # "응답 없음" 창 닫기
        if w: a=list(map(int,w.groups())); tap((a[0]+a[2])/2,(a[1]+a[3])/2)
        if 'com.example.boardgame' not in x: sh('shell','am','start','-n','com.example.boardgame/.MainActivity'); time.sleep(3)   # 가상 폰이 홈으로 튕기면 다시
        time.sleep(1.5)
    S.append(shot()); print(x[:1500]); raise SystemExit('못 찾음: '+text)
import re
import glob; print(glob.glob('**/*.apk',recursive=True),flush=True); print(sh('install','-r',[f for f in glob.glob('**/SeaBoard.apk',recursive=True)][0])); time.sleep(5); sh('shell','am','force-stop','com.example.autoboard')
def prefs(**k):
    x="<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map>"+''.join(f'<boolean name="{a}" value="{str(v).lower()}" />' if isinstance(v,bool) else f'<string name="{a}">{v}</string>' if isinstance(v,str) else f'<int name="{a}" value="{v}" />' for a,v in k.items())+'</map>'
    subprocess.run(['adb','shell','run-as com.example.autoboard sh -c "mkdir -p shared_prefs; cat > shared_prefs/auto.xml"'],input=x.encode(),timeout=60)
def begin():
    sh('shell','settings','put','secure','enabled_accessibility_services','com.example.autoboard/com.example.autoboard.AutoService'); sh('shell','settings','put','secure','accessibility_enabled','1'); time.sleep(3)
    sh('shell','am','start','-n','com.example.autoboard/.MainActivity'); time.sleep(4); im=shot(); tap(*red(im,im.height//2)); time.sleep(2); sh('shell','am','start','-n','com.example.boardgame/.MainActivity'); time.sleep(3)
def log(): return sh('logcat','-d','-s','autoboard:*','boardengine:*').decode(errors='replace')
sh('logcat','-G','4M'); sh('logcat','-c')
# 판이 사라졌을 때: 두다가 홈·설정으로 나갔다 오기, 앱이 꺼졌다 켜지기
def cnt(): return log().count(' 둠\n')
def wait(n,t):
    z=cnt()
    for k in range(t//4):
        time.sleep(4)
        if cnt()>=z+n: break
B='120,900,700,1480'
def leave(t): sh('shell','input','keyevent','3'); time.sleep(t)
def back(): sh('shell','am','start','-n','com.example.boardgame/.MainActivity')
def turn(): 
    im=shot(); S.append(im); d=im.width/411; q=red(im); return im,d,q
for nm,g,pr,rk in (('체스*',0,{},'rect0'),('바둑*',1,{'goSize':9},'rect1_9'),('오목*',2,{},'rect2_15')):
    sh('shell','am','force-stop','com.example.autoboard'); sh('shell','am','force-stop','com.example.boardgame'); prefs(sec=5,game=g,level=2,askColor=False,**pr,**{rk:B}); time.sleep(2)
    back(); time.sleep(7); tap(*find(nm))
    if g==1: tap(*find('9줄'))
    tap(*find('쉬움')); tap(*find('대국 시작')); time.sleep(5); print('== 틀린 자리로 시작',nm,cnt(),flush=True); begin(); im=shot(); tap(*red(im)); wait(2,70); S.append(shot())
    print('== 돌 적을 때 나갔다 오기',cnt(),flush=True); leave(12); back(); wait(2,45); S.append(shot())
    print('== 무르기 하고 나갔다 오기',cnt(),flush=True); im=shot(); tap(im.width*.128,im.height*.93); time.sleep(.6); leave(8); back(); time.sleep(8); S.append(shot())
    print('== 도중에 새로 시작 (기록 없음, 틀린 자리)',cnt(),flush=True); sh('shell','am','force-stop','com.example.autoboard'); sh('shell','run-as','com.example.autoboard','rm','-f','files/now.json'); prefs(sec=5,game=g,level=2,askColor=False,mini=False,**pr,**{rk:B}); time.sleep(2); begin(); im=shot(); tap(*red(im)); time.sleep(25); S.append(shot()); print('== 끝',cnt(),flush=True)
