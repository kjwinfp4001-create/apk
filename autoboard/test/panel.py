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
sh('shell','settings','put','secure','enabled_accessibility_services','com.example.autoboard/com.example.autoboard.AutoService'); sh('shell','settings','put','secure','accessibility_enabled','1'); time.sleep(3); sh('logcat','-c')
sh('shell','am','start','-n','com.example.autoboard/.MainActivity'); time.sleep(12)
S=[]
def out():
    T=Image.new('RGB',(len(S)*411,914))
    for i,s in enumerate(S): T.paste(s.resize((411,914)),(i*411,0))
    b=io.BytesIO(); T.save(b,'JPEG',quality=70); print('IMG'+base64.b64encode(b.getvalue()).decode()+'END',flush=True)
    print(sh('logcat','-d','-s','autoboard:*','AndroidRuntime:E').decode(errors='replace')[-2500:],flush=True)
import atexit; atexit.register(out)
im=shot(); S.append(im); d=im.width/411; tap(*red(im,im.height//2)); time.sleep(3); im=shot(); S.append(im); p=red(im); u=42*d
tap(p[0]+3*u,p[1]); tap(p[0]+4*u,p[1]); S.append(shot())          # 게임, 실력
tap(p[0]+3*u,p[1]); S.append(shot())
tap(*p); S.append(shot())                                          # 색 고르기
