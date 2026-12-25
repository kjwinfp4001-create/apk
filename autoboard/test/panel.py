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
    print(sh('logcat','-d','-s','autoboard:*','boardengine:*','AndroidRuntime:E').decode(errors='replace')[-9000:],flush=True)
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
    x="<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map>"+''.join(f'<boolean name="{a}" value="{str(v).lower()}" />' if isinstance(v,bool) else f'<int name="{a}" value="{v}" />' for a,v in k.items())+'</map>'
    subprocess.run(['adb','shell','run-as com.example.autoboard sh -c "mkdir -p shared_prefs; cat > shared_prefs/auto.xml"'],input=x.encode(),timeout=60)
def begin():
    sh('shell','settings','put','secure','enabled_accessibility_services','com.example.autoboard/com.example.autoboard.AutoService'); sh('shell','settings','put','secure','accessibility_enabled','1'); time.sleep(3)
    sh('shell','am','start','-n','com.example.autoboard/.MainActivity'); time.sleep(4); im=shot(); tap(*red(im,im.height//2)); time.sleep(2); sh('shell','am','start','-n','com.example.boardgame/.MainActivity'); time.sleep(3)
def log(): return sh('logcat','-d','-s','autoboard:*','boardengine:*').decode(errors='replace')
sh('logcat','-G','4M'); sh('logcat','-c')
# 체스: 화면에서 스피드런 고르고 끝까지
prefs(sec=5); sh('shell','am','start','-n','com.example.boardgame/.MainActivity'); time.sleep(8); tap(*find('체스*')); tap(*find('쉬움')); tap(*find('대국 시작')); time.sleep(5); begin()
im=shot(); d=im.width/411; p=red(im); L=p[0]-18.4*d; T0=p[1]-20*d; tap(p[0]+41.8*d,p[1]+45*d); S.append(shot())      # 깃발
im=shot(); tap(L+102*d,T0+44*d+5*d+44*d+5*d+22*d); im=shot(); S.append(im); q=red(im,int(p[1]+90*d)); tap(*q); im=shot(); S.append(im); q=red(im); tap(q[0]+133*d,q[1]-48*d)
for k in range(24):
    time.sleep(15)
    if k in (2,10): S.append(shot())
    if '챌린지 성공' in log() or '챌린지 실패' in log(): break
S.append(shot())
# 바둑 9줄
sh('shell','am','force-stop','com.example.autoboard'); sh('shell','am','force-stop','com.example.boardgame'); prefs(sec=5,game=1,goSize=9,fast1=True,askColor=False); time.sleep(2)
sh('shell','am','start','-n','com.example.boardgame/.MainActivity'); time.sleep(6); tap(*find('바둑*')); tap(*find('9줄')); tap(*find('쉬움')); tap(*find('대국 시작')); time.sleep(5); begin()
im=shot(); S.append(im); tap(*red(im)); n=0
for k in range(30):
    time.sleep(12); t=log()
    if k==4: S.append(shot())
    m=t.count('통과 누르기')
    if m>n: n=m; S.append(shot()); tap(*find('통과*')); time.sleep(1); x=shot(); tap(x.width*.29,x.height*.537)
    if t.count('챌린지 성공')+t.count('챌린지 실패')>=2: break
S.append(shot())
