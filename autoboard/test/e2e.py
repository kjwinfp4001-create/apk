"""가상 폰: 심해 대국(쉬움)을 켜 놓고 자동 대국이 스스로 두는지 본다."""
import io, os, re, subprocess, sys, time
from PIL import Image
OUT='e2e-out'; os.makedirs(OUT,exist_ok=True); N=[0]
def sh(*a,inp=None): return subprocess.run(['adb',*a],input=inp,capture_output=True,timeout=120).stdout
def shot(tag):
    im=Image.open(io.BytesIO(sh('exec-out','screencap','-p'))).convert('RGB'); N[0]+=1; im.resize((im.width//2,im.height//2)).save(f'{OUT}/{N[0]:02d}_{tag}.png'); return im
def sheet():
    import base64,glob
    fs=sorted(glob.glob(OUT+'/*.png')); W=8; T=Image.new('RGB',(W*150,((len(fs)-1)//W+1)*334))
    for i,f in enumerate(fs): T.paste(Image.open(f).resize((150,334)),(i%W*150,i//W*334))
    bio=io.BytesIO(); T.save(bio,'JPEG',quality=70); d=base64.b64encode(bio.getvalue()).decode()
    for i in range(0,len(d),4000): print('IMG:'+d[i:i+4000])
def tap(x,y): sh('shell','input','tap',str(int(x)),str(int(y))); time.sleep(1)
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
    shot('못찾음'); sheet(); print(x[:1500]); raise SystemExit('못 찾음: '+text)
def box(im,cols,tol=6):
    """그 색들이 있는 네모"""
    px=im.load(); xs=[];ys=[]
    for y in range(0,im.height,2):
        k=[x for x in range(0,im.width,2) if any(all(abs(px[x,y][c]-q[c])<=tol for c in range(3)) for q in cols)]
        if len(k)>im.width*.12: ys.append(y); xs+=[min(k),max(k)]
    return (min(xs),min(ys),max(xs)+2,max(ys)+2) if ys else None
def seal(im,part=None):
    """빨간 단추 가운데 (가장 큰 덩어리의 줄 묶음)"""
    px=im.load(); rows={}
    for y in range(0,im.height,3):
        k=[x for x in range(0,im.width,3) if all(abs(px[x,y][c]-(163,35,27)[c])<=8 for c in range(3))]
        if len(k)>25: rows[y]=(min(k),max(k))
    if not rows: return None
    ys=sorted(rows); g=[[ys[0]]]
    for y in ys[1:]: (g[-1].append(y) if y-g[-1][-1]<=60 else g.append([y]))
    b=max(g,key=len); m=b[len(b)//2]; return (rows[b[1]][0]+rows[b[1]][1])/2,(b[0]+b[-1])/2
sh('install','-r','SeaBoard.apk'); sh('install','-r','AutoBoard.apk'); sh('shell','settings','put','global','hide_error_dialogs','1'); sh('shell','settings','put','global','window_animation_scale','0'); sh('shell','settings','put','global','transition_animation_scale','0')
time.sleep(30)
def boom(t,v,tb):
    import traceback; traceback.print_exception(t,v,tb); shot('오류'); sheet(); print(sh('logcat','-d','-s','autoboard:*','AndroidRuntime:E','boardengine:*').decode(errors='replace')[-3000:],flush=True)
sys.excepthook=boom
SVC='com.example.autoboard/com.example.autoboard.AutoService'; res={}
for game,name,gi in(('chess','체스',0),('black','체스',0),('go','바둑',1),('pass','바둑',1),('omok','오목',2),('lose','오목',2)):
    sh('shell','settings','put','secure','enabled_accessibility_services','""'); sh('shell','am','force-stop','com.example.autoboard'); sh('shell','am','force-stop','com.example.boardgame')
    sh('shell','am','start','-n','com.example.boardgame/.MainActivity'); time.sleep(6); shot(game+'_home')
    tap(*find(name+'*')); tap(*find('최강' if game=='lose' else '쉬움')); 
    if game=='black': tap(*find('흑'))
    if gi==1: tap(*find('9줄'))
    tap(*find('대국 시작'))
    COL=[(0xa4,0xdc,0xd8),(0x3d,0x7f,0xa8)] if gi==0 else [(0xc9,0x9f,0x6b)] if gi==1 else [(0x5a,0xb3,0xad)]
    for _ in range(12):
        time.sleep(3); im=shot(game+'_new')
        if box(im,COL): break
        if _%3==2: sh('shell','am','start','-n','com.example.boardgame/.MainActivity'); time.sleep(4); tap(*find('이어하기'))   # 홈으로 튕겼으면 이어서
    if gi==0:
        b=box(im,[(0xa4,0xdc,0xd8),(0x3d,0x7f,0xa8)]); c=(b[2]-b[0])/8; r=[b[0],b[1],b[2],b[1]+c*8]
    else:
        b=box(im,[(0xc9,0x9f,0x6b)] if gi==1 else [(0x5a,0xb3,0xad)]); u=(b[2]-b[0])/384; n,U=(9,40) if gi==1 else (15,25); o=192-(n-1)*U/2; c=U*u; r=[b[0]+o*u,b[1]+o*u,b[2]-o*u,b[1]+(384-o)*u]
    print(name,'판',r,flush=True); q=[r[0]+c*.2,r[1]-c*.25,r[2]-c*.2,r[3]+c*.2]
    xml=f'''<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><int name="game" value="{gi}" /><int name="level" value="{1 if game=='pass' else 0 if game=='lose' else 2}" /><int name="goSize" value="9" /><string name="rect{gi}{'' if gi==0 else '_9' if gi==1 else '_15'}">{','.join(f'{v:.1f}' for v in q)}</string></map>'''
    sh('shell','run-as com.example.autoboard sh -c "mkdir -p shared_prefs; cat > shared_prefs/auto.xml"',inp=xml.encode())
    sh('shell','settings','put','secure','enabled_accessibility_services',SVC); sh('shell','settings','put','secure','accessibility_enabled','1'); time.sleep(3); sh('logcat','-c')
    sh('shell','am','start','-n','com.example.autoboard/.MainActivity'); time.sleep(3); p=seal(shot(game+'_auto')); tap(*p); time.sleep(1); sh('shell','am','start','-n','com.example.boardgame/.MainActivity'); time.sleep(2)
    im=shot(game+'_panel'); p=seal(im); d=im.width/411*1.0; tap(p[0]+95*d,p[1]); time.sleep(1); im=shot(game+'_edit'); 
    px=im.load(); band=im.crop((0,0,im.width,im.height)); p=seal(im)
    # 맞춤 단추: 종이색 막대 안의 빨간 단추
    best=None
    for y in range(0,im.height,4):
        k=[x for x in range(0,im.width,4) if all(abs(px[x,y][c]-(163,35,27)[c])<=8 for c in range(3))]
        if len(k)>30 and sum(1 for x in range(0,im.width,4) if all(abs(px[x,y][c]-(238,241,239)[c])<=6 for c in range(3)))>60: best=(sum(k)/len(k),y+20) if best is None else best
    print('맞춤',best,flush=True); tap(*best); time.sleep(4); im=shot(game+'_snap'); p=seal(im); tap(*p)
    if game=='black':   # 최소화 → 다시 크게 → 실력 바꾸기(최강→쉬움→보통)
        time.sleep(3); tap(p[0]+182*d,p[1]-52*d); shot('mini'); time.sleep(6); shot('mini2'); tap(p[0]+182*d,p[1]-52*d); shot('big'); tap(p[0]+141*d,p[1]+50*d); tap(p[0]+141*d,p[1]+50*d); shot('level')
    for i in range({'chess':2,'go':3,'pass':13,'omok':3,'lose':6,'black':3}.get(game,6)):
        time.sleep(14); shot(f'{game}_{i}')
        if game=='pass':
            g=sh('logcat','-d','-s','autoboard:*').decode(errors='replace')
            if '할 일: 통과' in g: break
            if '할 일: 상대가' in g and not g.rstrip().endswith('상대 통과'): tap(p[0]+60*d,p[1]-52*d); time.sleep(4); shot('pass_tap')
    if game=='omok':    # 이긴 뒤 '다시 두기'를 녹화 → 다음 판부터 스스로
        GOLD=[(0xff,0xc9,0x4d)]
        for _ in range(12):
            if '기록 저장' in sh('logcat','-d','-s','autoboard:*').decode(errors='replace') and box(shot('끝'),GOLD): break
            time.sleep(4)
        tap(p[0]+141*d,p[1]+100*d); time.sleep(1); im=shot('녹화'); b=box(im,GOLD); print('다시 두기',b,flush=True); tap((b[0]+b[2])/2,(b[1]+b[3])/2); time.sleep(2); im=shot('녹화2'); tap(*seal(im)); time.sleep(2); im=shot('녹화3'); tap(*seal(im))
        for i in range(24):
            time.sleep(6); g=sh('logcat','-d','-s','autoboard:*').decode(errors='replace')
            if i%5==0: shot('반복')
            if '새 판 보임' in g and g.count('기록 저장')>=3: break
    if game=='lose':
        for _ in range(25):
            if '분석 끝' in sh('logcat','-d','-s','autoboard:*').decode(errors='replace'): break
            time.sleep(5)
        shot('이유'); sh('shell','am','start','-n','com.example.autoboard/.MainActivity'); time.sleep(3); im=shot('앱'); tap(im.width-58*d,(24+16+22+6)*d); time.sleep(3); im=shot('기록'); tap(im.width/2,(24+14+44+14+30+60+40)*d); time.sleep(3); shot('판')
        sh('shell','input','swipe','540','1900','540','500'); time.sleep(1); shot('판2')
    if game=='chess':   # 승진: 폰이 a7에 있는 판을 띄움
        tap(*p); time.sleep(1); sh('shell','am','force-stop','com.example.boardgame'); sh('shell',"am start -n com.example.boardgame/.MainActivity --es moves 'a2a4 b7b5 a4b5 a7a6 b5a6 h7h6 a6a7 h6h5'"); time.sleep(6); im=shot('promo0')
        tap(p[0]+182*d,p[1]-52*d); tap(p[0]+182*d,p[1]-52*d); tap(*p); time.sleep(2); tap(p[0]+182*d,p[1]-52*d); time.sleep(9); im=shot('promo1')
        time.sleep(8); shot('promo3')
    log=sh('logcat','-d','-s','autoboard:*','AndroidRuntime:E','boardgame:*').decode(errors='replace'); open(f'{OUT}/{game}.log','w').write(log); print(log[-9000:],flush=True)
    k=[int(v) for v in re.findall(r'played (\d+)',log)]; res[game]=(max(k) if k else 0,'대국 끝' in log or '이겼다' in log)
sheet()
print('결과',res); bad=[n for n,(k,e) in res.items() if k<4]
C=open(OUT+'/chess.log').read(); bad+=[] if re.search('자동 승진 누름.*played',C,re.S) else ['승진']; bad+=[] if '할 일: 통과' in open(OUT+'/pass.log').read() else ['통과']
Z=open(OUT+'/lose.log').read(); bad+=[] if '기록 저장 패' in Z and '분석 끝' in Z else ['기록']
O=open(OUT+'/omok.log').read(); bad+=[] if '자동으로 다시 시작' in O and '새 판 보임' in O and O.count('기록 저장')>=2 else ['반복']
L=open(OUT+'/black.log').read(); bad+=[] if '최소화' in L and '실력 보통' in L else ['창']
sys.exit('부족: '+str(bad) if bad else 0)
