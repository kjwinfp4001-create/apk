from playwright.sync_api import sync_playwright as P
import glob,http.server,threading,subprocess,json,time,os,sys
SITE=os.environ.get('SITE');LIVE=os.environ.get('LIVE') or SITE;ROOT=os.environ.get('WWW','cactus/src/main/assets/www')
class H(http.server.SimpleHTTPRequestHandler):
    def __init__(s,*a):super().__init__(*a,directory=ROOT)
    def log_message(s,*a):pass
sv=http.server.ThreadingHTTPServer(('127.0.0.1',8124),H);threading.Thread(target=sv.serve_forever,daemon=True).start()
if not LIVE: ps=subprocess.Popen(['node','srv.js'],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL);time.sleep(4)
bad=[]
def ok(n,c,x=''):
    print('OK ' if c else 'BAD',n,x,flush=True)
    if not c:bad.append(n)
try:
  with P() as p:
    ex=(glob.glob('/opt/pw-browsers/chromium-*/chrome-linux*/chrome')+[None])[0]
    b=p.chromium.launch(executable_path=ex,args=['--use-gl=swiftshader','--enable-webgl','--ignore-gpu-blocklist','--enable-unsafe-swiftshader','--disable-features=WebRtcHideLocalIpsWithMdns'])
    def mk(nick,extra={}):
        x=b.new_context(viewport={'width':700,'height':330});g=x.new_page();g.on('pageerror',lambda e:(print('ERR',nick,e,flush=True),bad.append('err')));g.on('console',lambda m:print('LOG',nick,m.text[:300],flush=True) if m.type=='error' else 0)
        opt="" if LIVE else "localStorage.setItem('peerOpts',JSON.stringify({host:'127.0.0.1',port:9000,path:'/',config:{iceServers:[]}}));"
        x.add_init_script("if(!localStorage.me){localStorage.setItem('me',JSON.stringify(%s))};%s"%(json.dumps({'bd':0,'fl':1,'hat':0,'gl':0,'nick':nick,**extra}),opt))
        g.goto(SITE or 'http://localhost:8124/');return g
    fr=lambda g:g.frames[1]
    S="()=>demo.cards.map(c=>[c.st==='hand'?demo.ME:c.st==='npc'?c.o.w:c.st==='head'?10+c.o.w:-1,+c.p.x.toFixed(2),+c.p.z.toFixed(2),c.up&&c.st==='rest'?1:0])"
    def same(gs,t=12):
        for _ in range(t*2):
            v=[]
            for g in gs:
                l=fr(g).evaluate(S);v.append([[a[0]]+(a[1:] if a[0]<0 else []) for a in l])
            if all(x==v[0] for x in v):return True
            time.sleep(.5)
        d=[(i,[x[i] for x in v]) for i in range(len(v[0])) if any(x[i]!=v[0][i] for x in v)];print('diff',d[:6]);return False
    def order(gs):
        q="()=>demo.cards.filter(c=>c.st==='rest').sort((a,b)=>a.ord-b.ord).map(c=>c.i).join()"
        return len({fr(g).evaluate(q) for g in gs})==1
    A=mk('방장',{'hat':2});A.click('[data-go=make]');A.click('#start');A.wait_for_timeout(5000)
    code=A.evaluate("JSON.parse(localStorage.rooms)[0]");print('code',code)
    def enter(g):g.click('[data-go=join]');g.fill('#code',code);g.click('#jf button')
    def ready(g):
        for _ in range(80):
            if len(g.frames)>1 and fr(g).evaluate("()=>!!(window.demo&&demo.ready)"):return True
            time.sleep(.5)
        print('wait',fr(g).inner_text('#wm'));return False
    vis=lambda g:fr(g).evaluate("()=>[demo.btns.filter(b=>b.visible).length,demo.npcs.filter(p=>p.m.visible).length]")
    where=lambda g:fr(g).evaluate("()=>demo.btns.filter(b=>b.visible).map(b=>[+b.position.x.toFixed(1),+b.position.z.toFixed(1)]).join('/')")
    ok('혼자면 버튼 1개, 인형 없음',vis(A)==[1,0],vis(A));A.screenshot(path='n1.png')
    B=mk('지원',{'gl':2,'bd':2});enter(B);ok('참가1',ready(B));A.wait_for_timeout(1500);ok('둘이면 버튼 2개',vis(A)==[2,1] and vis(B)==[2,1]);A.screenshot(path='n2.png');C=mk('민수',{'bd':1});enter(C);ok('참가2',ready(C))
    G=[A,B,C];A.wait_for_timeout(1500);ok('셋이면 버튼 3개, 위치 같음',all(vis(g)==[3,2] for g in G) and len({where(g) for g in G})==1,[where(g) for g in G]);A.screenshot(path='n3.png');ok('처음 상태 같음',same(G));ok('번호',[fr(g).evaluate("demo.ME") for g in G]==[0,1,2])
    ok('방장 버튼 숨김',fr(B).is_hidden('#edit') and fr(B).is_hidden('#reset') and fr(B).is_hidden('#seat'))
    fr(A).click('#cog');fr(A).click('#reset');A.wait_for_timeout(1500);ok('다시 놓기 후 3장씩',[fr(g).evaluate("demo.my.length") for g in G]==[3,3,3]);ok('같음',same(G))
    at=lambda g,s:fr(g).evaluate("s=>{const c=eval(s);const v=c.p.clone().project(demo.cam);return [(v.x+1)/2*innerWidth,(1-v.y)/2*innerHeight]}",s)
    top="demo.cards.filter(c=>c.st=='rest').sort((a,b)=>b.ord-a.ord)[0]"
    at2=lambda g,s:fr(g).evaluate("s=>{const v=eval(s).clone().project(demo.cam);return [(v.x+1)/2*innerWidth,(1-v.y)/2*innerHeight]}",s)
    def drag(g,a,t,mid=None,hold=500):
        g.mouse.move(*a);g.mouse.down();g.mouse.move((a[0]+t[0])/2,(a[1]+t[1])/2,steps=6);g.wait_for_timeout(200);g.mouse.move(*t,steps=8);g.wait_for_timeout(hold)
        if mid:mid()
        g.mouse.up();g.wait_for_timeout(1500)
    def look():
        ok('들고 있는 카드가 남에게 보임',fr(A).evaluate("demo.cards.filter(c=>c.st==='far').length")==1 and fr(C).evaluate("demo.cards.filter(c=>c.st==='far'&&c.own===1).length")==1)
        A.screenshot(path='mA.png');C.screenshot(path='mC.png')
    h=at(B,"demo.my[1]");drag(B,(h[0],h[1]-30),(370,150),look);ok('손패 내기 같음',same(G) and order(G));ok('B 손패 2장',fr(B).evaluate("demo.my.length")==2)
    h=at(C,"demo.my[0]");drag(C,(h[0],h[1]-30),(350,160));h=at(A,"demo.my[0]");drag(A,(h[0],h[1]-30),(360,155));ok('겹쳐 내기 같음',same(G) and order(G))
    # B가 자기 버튼 → 더미 이동
    q=lambda g,w:fr(g).evaluate("w=>{demo.ask(demo.seats.indexOf(w))}",w)
    q(B,1);B.wait_for_timeout(2500);ok('더미 이동 같음',same(G) and order(G))
    # B가 더미에서 뽑기
    B.wait_for_timeout(500);a=at(B,top);drag(B,a,(350,315));ok('뽑기',fr(B).evaluate("demo.my.length")==3,fr(B).evaluate("demo.my.length"));ok('뽑기 같음',same(G))
    # 꾹 눌러 섞기
    Q="()=>demo.cards.filter(c=>c.st==='rest'&&!c.up).sort((a,b)=>a.ord-b.ord).map(c=>c.i).join()"
    for g,n in ((A,'방장'),(C,'참가자')):
        fr(A).evaluate("demo.ask(demo.seats.indexOf(0))") if g is A else fr(C).evaluate("demo.ask(demo.seats.indexOf(2))");g.wait_for_timeout(2500)
        b0=fr(g).evaluate(Q);a=at(g,top);g.mouse.move(*a);g.mouse.down();g.wait_for_timeout(1300);still=fr(g).evaluate(Q)==b0;g.wait_for_timeout(2600);g.screenshot(path='mix'+n[0]+'.png');mv=max(fr(g).evaluate("demo.cards.filter(c=>c.st==='move').length") for _ in range(12));ok(n+' 글자 안 뜸','섞는' not in fr(g).inner_text('body'));g.wait_for_timeout(700);g.mouse.up();g.wait_for_timeout(2000)
        b1=fr(g).evaluate(Q);g.wait_for_timeout(1500);b2=fr(g).evaluate(Q)
        ok(n+' 2초 전에는 안 섞임',still);ok(n+' 꾹 누르면 섞임',b0!=b1 and sorted(b0.split(','))==sorted(b1.split(',')) and mv>0,mv);ok(n+' 떼면 멈춤',b1==b2);ok(n+' 섞은 뒤 같음',same(G) and order(G))
    # 머리에 붙이기 (참가자 B)
    U="demo.cards.filter(c=>c.st==='rest'&&c.up).sort((a,b)=>b.ord-a.ord)[0]";n0=fr(B).evaluate("demo.my.length");B.mouse.click(*at(B,U),button='right');B.wait_for_timeout(500);B.screenshot(path='h1.png')
    fr(B).click('#stick');B.wait_for_timeout(2000);ok('머리에 붙음',all(fr(g).evaluate("demo.npcs[1].head.length")==1 for g in G) and same(G))
    ok('내 화면 오른쪽 위에 보임',fr(B).evaluate("document.querySelectorAll('#heads button').length")==1 and fr(A).evaluate("document.querySelectorAll('#heads button').length")==0)
    B.mouse.click(*at(B,U),button='right');B.wait_for_timeout(400);fr(B).click('#stick');B.wait_for_timeout(1000);fr(B).evaluate("demo.send({t:'h',i:demo.cards.find(c=>c.st==='rest'&&c.up).i})");B.wait_for_timeout(1000);ok('머리에 한 장만',all(fr(g).evaluate("demo.npcs[1].head.length")==1 for g in G) and same(G))
    A.screenshot(path='h2.png');B.screenshot(path='h3.png');fr(B).click('#heads button');B.wait_for_timeout(400);B.screenshot(path='h4.png');ok('떼기 버튼',fr(B).is_visible('#peel') and fr(B).is_hidden('#stick'))
    a=at(A,"demo.npcs[1].head[0]");A.mouse.click(*a);A.wait_for_timeout(400);ok('남의 이마 카드는 뒷면, 눌러도 안 열림',fr(A).is_hidden('#zoom') and fr(A).evaluate("(c=>!c.f||!c.f.visible)(demo.npcs[1].head[0])"))
    fr(B).click('#peel');B.wait_for_timeout(1500);ok('떼면 손패로',fr(B).evaluate("demo.my.length")==n0+1 and fr(A).evaluate("demo.npcs[1].cards.length")==n0+1 and same(G))
    # 손패 자세히 보기: 우클릭, 꾹 누르기, 손패에서 바로 붙이기
    h=at(B,"demo.my[0]");B.mouse.click(h[0],h[1]-30,button='right');B.wait_for_timeout(300);ok('손패 우클릭 자세히',fr(B).is_visible('#zoom'));B.mouse.click(20,200);B.wait_for_timeout(400);ok('닫힘',fr(B).is_hidden('#zoom'))
    B.mouse.move(h[0],h[1]-30);B.mouse.down();B.wait_for_timeout(1000);B.mouse.up();B.wait_for_timeout(300);ok('손패 꾹 누르기 자세히',fr(B).is_visible('#zoom'));k=fr(B).evaluate("demo.my.length");B.screenshot(path='h5.png')
    fr(B).click('#stick');B.wait_for_timeout(1500);ok('손패에서 붙이기',fr(B).evaluate("demo.my.length")==k-1 and fr(A).evaluate("demo.npcs[1].head.length")==1 and same(G))
    fr(B).click('#heads button');fr(B).click('#peel');B.wait_for_timeout(1500);ok('다시 떼기',fr(B).evaluate("demo.my.length")==k and same(G))
    B.mouse.click(h[0],h[1]-30);B.wait_for_timeout(700);ok('짧게 누르면 안 뜸',fr(B).is_hidden('#zoom'));B.mouse.click(h[0],h[1]-60)
    fr(B).click('#cnt');B.wait_for_timeout(300);n=fr(B).evaluate("demo.my.length");ok('손패 목록',fr(B).evaluate("document.querySelectorAll('#hg canvas').length")==n and fr(B).inner_text('#cn')==f'손패 {n}장',fr(B).inner_text('#cn'))
    c0=fr(B).evaluate("demo.my[0].i");fr(B).click('#hg button',button='right');B.wait_for_timeout(300);ok('목록 우클릭 자세히',fr(B).is_visible('#zoom'));B.mouse.click(15,200);B.wait_for_timeout(400);ok('목록은 그대로',fr(B).is_visible('#hl') and fr(B).is_hidden('#zoom'))
    bb=fr(B).locator('#hg button').first.bounding_box();B.mouse.move(bb['x']+20,bb['y']+20);B.mouse.down();B.wait_for_timeout(700);B.mouse.up();B.wait_for_timeout(200);ok('목록 꾹 누르기 자세히',fr(B).is_visible('#zoom') and fr(B).is_visible('#hl'));B.mouse.click(15,200);B.wait_for_timeout(400)
    fr(B).click('#hg button:last-child');B.wait_for_timeout(900);m=fr(B).evaluate("[demo.my.length,demo.my.findIndex(c=>c.look),demo.my.filter(c=>c.look).length]");ok('목록에서 고르면 가운데로 올라옴',fr(B).is_hidden('#hl') and m==[n,(n-1)//2 if n%2 else m[1],1] and abs(m[1]-(n-1)/2)<=.5,m);B.screenshot(path='l9.png');ok('꺼낸 뒤 같음',same(G))
    B.mouse.click(*at(B,"demo.my.find(c=>c.look)"));B.wait_for_timeout(500);ok('누르면 다시 내려감',fr(B).evaluate("demo.my.filter(c=>c.look).length")==0)
    # 하나 더 붙여 두고 재접속·저장까지 본다
    C.mouse.click(*at(C,U),button='right');C.wait_for_timeout(300);fr(C).click('#stick');C.wait_for_timeout(1500);ok('민수도 붙임',fr(A).evaluate("demo.npcs[2].head.length")==1 and same(G))
    h=at(C,"demo.my[0]");drag(C,(h[0],h[1]-30),(350,160))
    # 동전
    for g in G:g.mouse.move(350,20)
    seen=set()
    for k in range(5):
        g=G[k%3];p=at2(g,"demo.coin.position");g.mouse.click(*p);g.wait_for_timeout(500);fly=fr(A).evaluate("!!demo.cn.g")
        if not fly:fr(g).evaluate("demo.HOST?demo.hostCoin(demo.ME):demo.send({t:'c'})");g.wait_for_timeout(500)
        if k==0:ok('동전 누르면 던져짐',fly)
        g.wait_for_timeout(2200);v=[fr(q).evaluate("[demo.cn.x,demo.cn.z,demo.cn.f]") for q in G];seen.add(v[0][2]);ok('동전 결과 같음',v[0]==v[1]==v[2],v[0])
    ok('동전 글자',all('던진 동전' in fr(q).inner_text('#toast') for q in G),[fr(q).inner_text('#toast') for q in G])
    # 동전 옮기기: 끌면 이동만, 누르면 그 자리에서 돈다
    CN="[demo.cn.tx,demo.cn.tz,demo.cn.f]"
    for g,(dx,dy) in ((B,(70,-20)),(A,(-60,10))):
        b0=fr(g).evaluate(CN);p=at2(g,"demo.coin.position");g.mouse.move(*p);g.mouse.down();g.mouse.move(p[0]+dx,p[1]+dy,steps=10);g.wait_for_timeout(300);mid=fr(C).evaluate("demo.cn.by");g.mouse.up();g.wait_for_timeout(1200)
        v=[fr(q).evaluate(CN) for q in G];ok('동전 옮김',v[0]==v[1]==v[2] and abs(v[0][0]-b0[0])+abs(v[0][1]-b0[1])>.2 and v[0][2]==b0[2] and mid==fr(g).evaluate("demo.ME") and not fr(A).evaluate("!!demo.cn.g"),(b0,v))
    b0=fr(C).evaluate(CN);C.mouse.click(*at2(C,"demo.coin.position"));C.wait_for_timeout(500);fly=fr(B).evaluate("!!demo.cn.g");C.wait_for_timeout(2000);v=[fr(q).evaluate(CN) for q in G];ok('누르면 제자리에서 돎',fly and v[0]==v[1]==v[2] and v[0][:2]==b0[:2],v[0])
    # 동전 던지기: 끌다가 휙 놓기
    for g,(dx,dy) in ((B,(70,-25)),(A,(-80,-15)),(C,(60,20))):
        for tr in range(4): # 시험 컴퓨터가 느리면 던진 속도가 낮게 잡혀서 몇 번 해 본다
            fr(A).evaluate("demo.hostSlide(0,{x:0,z:-1.4,e:1})");g.wait_for_timeout(900)
            b0=fr(g).evaluate(CN);p=at2(g,"demo.coin.position")
            fr(g).evaluate("([x,y,dx,dy])=>new Promise(r=>{const c=document.getElementById('c'),f=(t,k)=>c.dispatchEvent(new PointerEvent(t,{pointerId:77,pointerType:'mouse',button:0,buttons:1,clientX:x+dx*k,clientY:y+dy*k,bubbles:true}));f('pointerdown',0);let i=0;const s=()=>{i++;f('pointermove',i/3);i<3?setTimeout(s,16):(f('pointerup',1),r())};setTimeout(s,16)})",[*p,dx,dy])
            g.wait_for_timeout(400);fly=all(fr(q).evaluate("!!demo.cn.g") for q in G);g.screenshot(path='th.png');g.wait_for_timeout(2200);v=[fr(q).evaluate(CN) for q in G];d=abs(v[0][0]-b0[0])+abs(v[0][1]-b0[1])
            if fly:break
        ok('동전 던지기',fly and v[0]==v[1]==v[2] and d>.8 and v[0][:2]!=[0,-1.4] and ((v[0][0])**2+(v[0][1]+1.4)**2)**.5<3.2,(b0,v[0],round(d,2),fly))
    # 사람 2초 누르기
    def person(g,w,ms):
        g.mouse.move(*at2(g,f"demo.npcs[{w}].home"));g.mouse.down();g.wait_for_timeout(ms);g.mouse.up();g.wait_for_timeout(300)
    person(A,1,900);ok('짧게 누르면 메뉴 안 뜸',fr(A).is_hidden('#pm'));person(A,1,2400);ok('2초 누르면 메뉴',fr(A).is_visible('#pm') and fr(A).inner_text('#pn')=='지원');A.screenshot(path='p1.png')
    # 가위바위보: 방장 보, 지원 바위
    fr(A).click('#prps');B.wait_for_timeout(700);ok('둘에게만 창',fr(A).is_visible('#du') and fr(B).is_visible('#du') and fr(C).is_hidden('#du'));fr(A).click('.rps button:nth-child(3)');A.wait_for_timeout(500);ok('먼저 고른 건 안 보임','고르는 중' in fr(A).inner_text('#dub') and 'show' not in fr(B).inner_text('#dub') and fr(B).evaluate("document.querySelectorAll('.vs').length")==0)
    A.screenshot(path='p2.png');fr(B).click('.rps button:nth-child(2)');C.wait_for_timeout(700);T=[fr(g).inner_text('#dub p') for g in G];ok('승부 모두에게',T==['내가 이겼어!','방장이 이겼어!','방장이 이겼어!'],T);C.screenshot(path='p3.png');C.wait_for_timeout(3200);ok('3초 뒤 닫힘',all(fr(g).is_hidden('#du') for g in G))
    # 참가자끼리 비기기, 그만두기
    person(B,2,2400);fr(B).click('#prps');C.wait_for_timeout(600);fr(B).click('.rps button:nth-child(1)');fr(C).click('.rps button:nth-child(1)');C.wait_for_timeout(600);ok('비김',fr(A).inner_text('#dub p')=='비겼어!');A.wait_for_timeout(3200)
    person(B,2,2400);fr(B).click('#prps');C.wait_for_timeout(600);fr(C).click('#dub .tag');C.wait_for_timeout(600);ok('안 할래',fr(B).is_hidden('#du') and fr(C).is_hidden('#du'))
    # 카드 뺏기: 거절, 허용
    n=lambda g:fr(g).evaluate("demo.my.length");nb,nc=n(B),n(C);person(C,1,2400);fr(C).click('#psteal');B.wait_for_timeout(600);ok('허용 거절 창',fr(B).is_visible('#du') and '민수' in fr(B).inner_text('#dub') and fr(A).is_hidden('#du'),fr(B).inner_text('#dub'));B.screenshot(path='p4.png')
    fr(B).click('#dub .two button:nth-child(2)');C.wait_for_timeout(500);ok('거절',(n(B),n(C))==(nb,nc) and '거절' in fr(C).inner_text('#toast') and fr(A).evaluate("document.querySelectorAll('.say').length")==1);A.screenshot(path='p5.png')
    C.wait_for_timeout(2000);person(C,1,2400);fr(C).click('#psteal');B.wait_for_timeout(600);fr(B).click('#dub .two button:nth-child(1)');C.wait_for_timeout(600);ok('뒷면 고르기',fr(C).evaluate("document.querySelectorAll('.pickr button').length")==nb);C.screenshot(path='p6.png')
    fr(C).click('.pickr button:nth-child(1)');C.wait_for_timeout(1500);ok('뺏음',(n(B),n(C))==(nb-1,nc+1),(n(B),n(C)));ok('뺏은 뒤 같음',same(G) and order(G))
    person(A,1,2400);fr(A).click('#psteal');A.wait_for_timeout(11800);ok('답 없으면 거절',fr(B).is_hidden('#du') and n(B)==nb-1 and fr(A).evaluate("demo.duels.size")==0)
    # 시야각 (참가자도 되고, 내 화면만 바뀐다)
    f0=[fr(g).evaluate("demo.cam.fov") for g in G];fr(B).click('#cog');fr(B).fill('#fov','60') if False else fr(B).evaluate("()=>{const e=document.getElementById('fov');e.value=60;e.dispatchEvent(new Event('input'));e.dispatchEvent(new Event('change'))}");B.wait_for_timeout(400);B.screenshot(path='fv.png')
    ok('시야각 조절',fr(B).evaluate("demo.cam.fov")==60 and fr(A).evaluate("demo.cam.fov")==f0[0] and fr(B).evaluate("localStorage.fov")=='60',fr(B).inner_text('#fn'));fr(B).click('#f0');ok('시야각 기본',fr(B).evaluate("demo.cam.fov")==42);fr(B).click('#shut')
    # 가운데 원 꾹 눌러 정리
    MID="demo.cards.filter(c=>c.st==='rest'&&Math.hypot(c.p.x,c.p.z+1.4)<1.1)"
    def empty(g): # 원 안에서 카드·동전이 없는 화면 자리
        return fr(g).evaluate("()=>{const V=demo.cam.position.constructor;let b=null,bd=-1;for(let r=.15;r<1;r+=.17)for(let a=0;a<6.28;a+=.35){const x=Math.sin(a)*r,z=-1.4+Math.cos(a)*r,p=new V(x,0,z).project(demo.cam),X=(p.x+1)/2*innerWidth,Y=(1-p.y)/2*innerHeight;let d=9e9;for(const c of [...demo.cards.filter(c=>c.st!=='head').map(c=>c.p),demo.coin.position]){const q=c.clone().project(demo.cam);d=Math.min(d,Math.hypot((q.x+1)/2*innerWidth-X,(1-q.y)/2*innerHeight-Y))}if(d>bd&&Y<innerHeight*.62){bd=d;b=[X,Y]}}return b}")
    fr(A).evaluate("demo.hostSlide(0,{x:2,z:-2.6,e:1})")
    for g,w in ((C,2),(A,0)):
        while fr(g).evaluate("demo.my.length")>1 and fr(A).evaluate(MID+".length")<3:
            h=at(g,"demo.my[0]");drag(g,(h[0],h[1]-30),(370+fr(A).evaluate(MID+".length")*22,140))
        k=fr(A).evaluate(MID+".length");ids=fr(A).evaluate(MID+".sort((a,b)=>a.ord-b.ord).map(c=>c.i)");e=empty(g);g.mouse.move(*e);g.mouse.down();g.wait_for_timeout(400);early=fr(A).evaluate("demo.cards.filter(c=>c.st==='move').length");g.wait_for_timeout(1000);g.mouse.up();g.wait_for_timeout(2000)
        v=fr(A).evaluate("i=>i.map(i=>{const c=demo.cards[i];return [c.st,c.up,Math.hypot(c.p.x,c.p.z+1.4)<.03]})",ids);o=fr(A).evaluate(MID+".sort((a,b)=>a.ord-b.ord).map(c=>c.i)")
        ok('원 정리',k>1 and early==0 and all(x==['rest',True,True] for x in v) and o==ids,(k,v));ok('정리 뒤 같음',same(G) and order(G) and fr(g).is_hidden('#zoom'));g.screenshot(path=f'ty{w}.png')
        fr(A).evaluate("demo.cards.length")
    # 동시에 같은 카드
    i=fr(A).evaluate("demo.cards.filter(c=>c.st=='rest'&&c.up).sort((a,b)=>b.ord-a.ord)[0].i") # 맨 위 한 장을 떼어 혼자 놓는다
    h=at(A,f"demo.cards[{i}]");drag(A,h,(h[0]+130,h[1]+30));A.wait_for_timeout(1500)
    near=fr(A).evaluate("i=>Math.min(...demo.cards.filter(c=>c.i!==i&&c.st==='rest').map(c=>Math.hypot(c.p.x-demo.cards[i].p.x,c.p.z-demo.cards[i].p.z)))",i);ok('한 장 떼어 놓기',near>.35,near)
    ps2=[at(g,f"demo.cards[{i}]") for g in G]
    for g,a in zip(G,ps2):g.mouse.move(*a);g.mouse.down();g.mouse.move(a[0]+20,a[1]-14)
    A.wait_for_timeout(1000);hs=[fr(g).evaluate("demo.cards.filter(c=>c.st==='held').map(c=>c.i)") for g in G]
    ok('동시에 잡아도 한 명만',sum(map(len,hs))==1 and [i] in hs,(i,hs))
    for g in G:g.mouse.up()
    A.wait_for_timeout(2000);ok('동시 잡기 후 같음',same(G) and order(G))
    for g in G:
        if fr(g).is_visible('#zoom'):g.mouse.click(12,200);g.wait_for_timeout(400)
    # 고개
    B.mouse.move(350,30);B.mouse.down();B.mouse.move(550,20,steps=8);B.mouse.up();B.wait_for_timeout(800);l=fr(A).evaluate("demo.npcs[1].lt");ok('고개 전달',abs(l[0])>.2,l)
    y0=fr(C).evaluate("demo.yaw");p=at2(C,"demo.npcs[0].home");C.mouse.move(*p);C.mouse.down();C.mouse.move(p[0]+120,p[1],steps=8);C.mouse.up();C.wait_for_timeout(800);ok('사람 위에서 밀어도 둘러보기',abs(fr(C).evaluate("demo.yaw")-y0)>.1)
    # 자리
    fr(A).click('#cog');fr(A).click('#seat');fr(A).click('#spin');A.wait_for_timeout(6500);fr(A).click('#sx');ok('랜덤 자리 같음',len({str(fr(g).evaluate("demo.seats")) for g in G})==1,fr(C).evaluate("demo.seats"));A.wait_for_timeout(1500)
    for g,n in zip(G,'ABC'):g.screenshot(path=f's{n}.png')
    # 카드 만들기
    fr(A).click('#cog');fr(A).click('#edit');fr(A).fill('#txt','새 카드:효과 테스트');fr(A).click('#add');fr(A).click('#done');A.wait_for_timeout(2000);ok('추가 카드 전달',fr(C).evaluate("demo.cards.length")==37);ok('추가 후 같음',same(G))
    fr(A).click('#cog');fr(A).click('#edit');fr(A).fill('#txt','\n'.join(f'카드 {i}:효과 설명 {i}' for i in range(305)));fr(A).click('#add');m=fr(A).inner_text('#msg');fr(A).click('#done');A.wait_for_timeout(4000)
    ok('300장까지',fr(A).evaluate("demo.cards.length")==336 and fr(C).evaluate("demo.cards.length")==336 and '6장 초과' in m,m);ok('300장 같음',same(G,25))
    # 재접속
    hb=fr(B).evaluate("demo.my.map(c=>c.i).join()");B.reload();A.wait_for_timeout(1500);ok('나감 표시',vis(A)==[2,1] and vis(C)==[2,1]);enter(B);ok('재접속',ready(B));ok('손패 복구',fr(B).evaluate("demo.my.map(c=>c.i).join()")==hb and fr(B).evaluate("demo.ME")==1);ok('재접속 같음',same(G))
    # 방장 껐다 켜기
    before=fr(A).evaluate(S);se=fr(A).evaluate("demo.seats");A.wait_for_timeout(2000);A.reload();A.click('[data-go=make]');A.wait_for_timeout(300);A.screenshot(path='rooms.png');A.click('#rooms .y');A.wait_for_timeout(4000)
    ok('방 저장 복구',[a[0] for a in fr(A).evaluate(S)]==[a[0] for a in before] and fr(A).evaluate("demo.seats")==se)
    ok('참가자 자동 재접속',ready(B) and ready(C));A.wait_for_timeout(9000 if LIVE else 4000);ok('재접속 후 모두 같음',fr(A).evaluate("demo.links.size")==2 and same(G),fr(A).evaluate("demo.links.size"))
    # 방 삭제
    fr(A).click('#cog');fr(A).click('#kill');fr(A).click('#yes');B.wait_for_timeout(2500);ok('방 삭제 알림',B.is_visible('#home') and '삭제' in B.inner_text('#hm'),B.inner_text('#hm'));ok('목록에서 삭제',A.evaluate("localStorage.rooms")=='[]')
    b.close()
finally:
    if not LIVE:ps.kill()
print('실패',bad);sys.exit(1 if bad else 0)
