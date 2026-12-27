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
# 오목 스피드런 + 33 버튼 (창에서 껐다 켜기, 두는 중에도)
prefs(sec=5,game=2,fast2=True,askColor=False); sh('shell','am','start','-n','com.example.boardgame/.MainActivity'); time.sleep(8); tap(*find('오목*')); tap(*find('쉬움')); tap(*find('대국 시작')); time.sleep(5); begin()
im=shot(); d=im.width/411; p=red(im); S.append(im); bx=p[0]+41.8*4*d; by=p[1]+45*d      # 둘째 줄: 색·시간·두기·깃발·33
tap(bx,by); im=shot(); S.append(im); tap(p[0]+41.8*2*d,by); time.sleep(1); im=shot(); S.append(im)      # 33 허용, 두기 버튼 켬 → 줄이 넘침
tap(im.width*.78,im.height*.152); time.sleep(1); im=shot(); S.append(im); q=red(im); tap(q[0]+41.8*2*d,q[1]+45*d); im=shot(); S.append(im)      # 저장 → 33이 셋째 줄로, 두기 버튼 끔 → 돌아옴
q=red(im); tap(*q); time.sleep(14); im=shot(); S.append(im); w=im.width
px=im.load(); dots=[(x,y) for y in range(int(im.height*.03),int(im.height*.18),4) for x in range(0,w,4) if px[x,y]==(24,33,30)]; print('점',len(dots),flush=True)
if dots: tap(sum(a for a,_ in dots)/len(dots),sum(b for _,b in dots)/len(dots))
im=shot(); S.append(im); q=red(im); tap(q[0]+41.8*4*d,q[1]+45*d); time.sleep(1); S.append(shot())      # 두는 중에 33 금지
for k in range(16):
    time.sleep(8)
    if k==1: S.append(shot())
    if '챌린지 성공' in log() or '챌린지 실패' in log(): break
S.append(shot())
