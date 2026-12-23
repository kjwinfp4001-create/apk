'use strict';
const{Chess:C,Go:O,Omok:M}=Rules,S=Sprites,$=s=>document.querySelector(s),app=$('#app');
const NAME={chess:'체스',go:'바둑',omok:'오목'},LV=['쉬움','보통','최강'],BOT=['easy','normal','hard'];
const db={get(k,d){try{return JSON.parse(localStorage.getItem(k))??d;}catch(e){return d;}},set(k,v){try{localStorage.setItem(k,JSON.stringify(v));}catch(e){}}};
let opt=Object.assign({game:'chess',level:1,side:0,size:19,ban:true,twice:true},db.get('opt',{})),G=null,screen='home',H=844;

// ───── AI 부르기: apk면 진짜 엔진, 아니면 웹 AI ─────
let worker=null,seq=0;const wait={};
try{worker=new Worker('worker.js');worker.onmessage=e=>done(e.data.id,e.data.r);worker.onerror=e=>{e.preventDefault&&e.preventDefault();worker=null;for(const id in wait){const w=wait[id];if(!w.native)local(id,w.q);}};}catch(e){worker=null;}
function done(id,r){const w=wait[id];if(!w)return;delete wait[id];w.ok(r);}
function local(id,q){if(worker)worker.postMessage({id,q});else setTimeout(()=>{let r;try{r=Engine.think(q);}catch(e){r={error:String(e)};}done(id,r);},40);}
window.onNative=(id,r)=>{const w=wait[id];if(!w)return;if(r.error){w.native=false;local(id,w.q);}else done(id,r);};
const ask=q=>new Promise(ok=>{const id=++seq,nat=!!window.Native&&(q.game==='chess'||(q.game==='go'&&q.level>0)||q.game==='dead');wait[id]={ok,q,native:nat};if(nat)window.Native.ask(id,JSON.stringify(q));else local(id,q);});

// ───── 대국 상태: 둔 수 목록에서 다시 만듦 ─────
function build(g){const m=g.moves;if(g.game==='chess'){let s=C.parse(C.START);g.keys=[C.key(s)];for(const u of m){s=C.make(s,C.from(u));g.keys.push(C.key(s));}g.s=s;g.turn=s.w?0:1;}
 else if(g.game==='go'){let s=O.init(g.size);for(const i of m)s=O.play(s,i)||s;g.s=s;g.turn=s.t-1;}
 else{const b=new Uint8Array(225);m.forEach((i,k)=>b[i]=1+k%2);g.s={b,n:15};g.turn=m.length%2;}
 g.sel=-1;g.ghost=-1;g.hint=null;return g;}
const save=()=>G&&!G.end&&db.set('save',{game:G.game,level:G.level,me:G.me,size:G.size,ban:G.ban,moves:G.moves,undo:G.undo,t:G.t});
function start(o){let me=opt.side;if(me===2)me=Math.random()<.5?0:1;G=build(Object.assign({game:opt.game,level:opt.level,me,size:opt.game==='go'?opt.size:15,ban:opt.ban,moves:[],undo:0,t:0},o||{}));G.id=Math.random();G.tick=Date.now();G.show=false;G.ev=null;save();go('play');next();}
const mine=()=>G&&!G.end&&!G.count&&!G.busy&&!G.rev&&G.turn===G.me;
function legal(i){if(G.game==='go')return !!O.play(G.s,i);return !G.s.b[i]&&!(G.ban&&M.double3(G.s.b,i,G.turn+1));}
function move(m){G.moves.push(m);const p=G.show;build(G);G.t+=Math.min(600,(Date.now()-G.tick)/1000);G.tick=Date.now();G.show=p;save();draw();ends()||next();}
function ends(){let r=null;if(G.game==='chess'){const o=C.over(G.s,G.keys);if(o)r={win:o.win?(o.win==='w'?0:1):-1,why:o.why};}
 else if(G.game==='omok'){const l=G.moves[G.moves.length-1],f=l!=null&&M.five(G.s.b,l);if(f)r={win:1-G.turn,why:'다섯 줄 완성',line:f};else if(G.moves.length>=225)r={win:-1,why:'빈칸 없음'};}
 else if(G.s.pass>=2){count();return true;}
 if(r)finish(r);return !!r;}
function finish(r){G.end=r;db.set('save',null);const L=db.get('log',[]);L.unshift({game:G.game,level:G.level,me:G.me,size:G.size,moves:G.moves,undo:G.undo,t:Math.round(G.t),end:r,at:Date.now()});db.set('log',L.slice(0,50));draw();const g=G;setTimeout(()=>{if(G===g&&screen==='play')go('result');},r.why==='기권'?200:1500);}
const req=(lv,hint)=>G.game==='chess'?{game:'chess',fen:C.fen(G.s),keys:G.keys,moves:G.moves,level:lv}:{game:G.game,n:G.size,moves:G.moves,level:lv,ban:G.ban,hint:!!hint};
async function next(){if(!G||G.end||G.count)return;if(G.turn===G.me){draw();if(G.show)judge();return;}const g=G,n=G.moves.length;G.busy=true;draw();const t=Date.now();let r=await ask(req(G.level));await new Promise(f=>setTimeout(f,Math.max(0,450-Date.now()+t)));
 if(G!==g||g.moves.length!==n||g.end)return;g.busy=false;let m=r.move;
 if(g.game==='chess'){if(!C.moves(g.s).some(x=>C.uci(x)===m))m=Engine.think(req(0)).move;}else if(m==null||m>=0&&!legal(m)){const q=req(0);q.level=0;m=Engine.think(q).move;if(m>=0&&!legal(m))m=g.game==='go'?-1:g.s.b.findIndex((v,i)=>!v&&legal(i));}
 if(m===-1&&g.game==='go')toast('AI가 통과했어');move(m);}
async function judge(){const g=G,n=G.moves.length;const r=await ask(req(Math.max(1,G.level)));if(G!==g||g.moves.length!==n)return;g.ev={win:g.turn===g.me?r.win:1-r.win,lead:r.lead==null?null:(g.turn===g.me?r.lead:-r.lead)};mid();}
async function hint(){if(!mine())return;const g=G,n=G.moves.length;G.busy=true;strips();const r=await ask(req(2,true));if(G!==g||g.moves.length!==n)return;g.busy=false;g.hint=r.move;if(r.move===-1)toast('힌트: 통과');draw();}
function undo(){if(!mine()||G.moves.length<2-(G.me===0?0:-1))return;G.moves.splice(-2);G.undo++;build(G);G.ev=null;save();draw();if(G.show)judge();}
async function count(){const g=G;G.count={dead:null};draw();const r=await ask({game:'dead',n:G.size,moves:G.moves});if(G!==g)return;g.count.dead=new Set((r.dead||[]).filter(i=>g.s.b[i]));draw();}
function countEnd(){const r=O.score(G.s,[...G.count.dead]),d=r.b-r.w;G.count=null;finish({win:d>0?0:1,why:`${d>0?'흑':'백'} ${Math.abs(d)}집 승`});}

// ───── 화면 ─────
const BG={home:'home',result:'result'};
function go(s,arg){screen=s;app.innerHTML=`<img id="bg" class="${s==='home'||s==='result'?'':'low'}" src="img/sea-${BG[s]||'calm'}.png" alt=""><div class="s" id="s"></div>`;V[s](arg);}
const back=to=>`<button class="bare" aria-label="뒤로" data-a="${to}">${S.icon('back','#e8f4ff')}</button>`;
const mix=(...L)=>{const c=document.createElement('canvas');c.width=c.height=16;const g=c.getContext('2d');for(const[s,x,y]of L)g.drawImage(s,x,y);return c;};
const V={
home(){const sv=db.get('save');const I={chess:S.piece('n','w'),go:mix([S.stone(9,'b'),0,1],[S.stone(9,'w'),5,5]),omok:mix([S.stone(5,'w'),0,9],[S.stone(5,'w'),4,5],[S.stone(5,'y'),9,0])},T={chess:'기물 32개',go:'9 · 13 · 19줄',omok:'15줄'};
 $('#s').innerHTML=`<h1 class="big" style="margin-top:${Math.max(20,64-(844-H)/2)}px">심해 대국</h1><div style="margin:auto 24px 30px;display:flex;flex-direction:column;gap:15px">${Object.keys(NAME).map(k=>`<button class="pan" data-a="setup:${k}" style="height:66px;display:flex;align-items:center;gap:16px;padding:0 16px;text-align:left">${S.img(I[k],48)}<span style="flex:1;font-size:24px;font-weight:700">${NAME[k]}</span><span class="dim">${T[k]}</span></button>`).join('')}
 <div class="row" style="gap:15px"><button class="${sv?'gold':''}" data-a="resume" ${sv?'':'disabled'}>${sv?'이어하기':'이어할 판 없음'}</button><button data-a="log" style="font-weight:400">기록</button></div></div>`;},
setup(){const seg=(l,k,vals,names)=>`<div class="g"><div class="dim">${l}</div><div class="row">${names.map((n,i)=>`<button data-o="${k}" data-v='${JSON.stringify(vals[i])}' class="${opt[k]===vals[i]?'on':''}" aria-pressed="${opt[k]===vals[i]}">${n}</button>`).join('')}</div></div>`;
 const g=opt.game;$('#s').innerHTML=`<div class="top" style="margin-top:12px">${back('home')}<h1>대국 설정</h1></div><div style="flex:1;display:flex;flex-direction:column;gap:20px;padding:8px 24px 30px">
 ${seg('게임','game',['chess','go','omok'],['체스','바둑','오목'])}
 <div class="g"><div class="dim">상대 AI</div><div class="row">${LV.map((n,i)=>`<button data-o="level" data-v="${i}" class="${opt.level===i?'on':''}" aria-pressed="${opt.level===i}" style="height:${H<760?104:132}px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:8px"><img class="px" alt="" width="${H<760?48:72}" src="img/bot-${BOT[i]}.png">${n}</button>`).join('')}</div></div>
 ${seg('내 색','side',[0,1,2],g==='chess'?['백','흑','무작위']:['흑','백','무작위'])}
 ${g==='go'?seg('판 크기','size',[9,13,19],['9줄','13줄','19줄']):''}${g==='omok'?seg('3·3 금지','ban',[true,false],['켜기','끄기']):''}
 <button class="gold" data-a="start" style="margin-top:auto;height:62px;flex:none;font-size:24px">대국 시작</button></div>`;},
play(){const g=G.game;$('#s').innerHTML=`<div class="top" style="margin-top:${H<800?0:12}px">${back(G.rev?'result':'home')}<h1>${NAME[g]}</h1><span id="inf" style="margin-left:auto;padding-right:8px;color:#d9e6ff"></span></div><div class="strip" id="s1"></div><canvas id="bd" width="1170" height="1170" aria-label="${NAME[g]}판"></canvas><div class="strip" id="s2"></div><div class="mid" id="mid"></div><div class="act" id="act" style="margin-bottom:${H<800?14:30}px"></div>`;
 const b=$('#bd');b.onpointerdown=e=>touch(e);acts();draw();},
result(){const r=G.end,w=r.win===-1?'무승부':r.win===G.me?'승리!':'패배';const t=Math.round(G.t);
 $('#s').innerHTML=`<h1 class="big win" style="margin-top:${Math.max(16,60-(844-H)/2)}px;${w==='패배'?'color:#c6d4ff':''}">${w}</h1><div style="margin-top:8px;text-align:center;font-size:24px;text-shadow:2px 2px #1b2a6b">${r.why}</div><div style="margin:auto 24px 30px;display:flex;flex-direction:column;gap:15px">
 <div class="pan" style="display:flex;align-items:center;gap:16px;padding:14px 16px"><img class="px" alt="" width="72" src="img/bot-${BOT[G.level]}.png"><div style="line-height:26px"><b>${NAME[G.game]} · AI ${LV[G.level]}</b><br><span class="dim">${G.moves.length}수 · ${t/60|0}분 ${String(t%60).padStart(2,'0')}초</span><br><span class="mint">무르기 ${G.undo}번</span></div></div>
 <button class="gold" data-a="again" style="height:62px;font-size:24px">다시 두기</button><div class="row" style="gap:15px"><button data-a="review" style="font-weight:400">복기</button><button data-a="home" style="font-weight:400">처음으로</button></div></div>`;},
log(){const L=db.get('log',[]);const c=L.reduce((a,l)=>{a[l.end.win===-1?2:l.end.win===l.me?0:1]++;return a;},[0,0,0]);
 $('#s').innerHTML=`<div class="top" style="margin-top:12px">${back('home')}<h1>기록</h1><span style="margin-left:auto;padding-right:8px">${c[0]}승 ${c[1]}패${c[2]?` ${c[2]}무`:''}</span></div><div class="list" style="margin:12px 21px 24px">${L.length?L.map((l,i)=>`<button class="pan" data-a="open:${i}" style="text-align:left"><img class="px" alt="" width="48" src="img/bot-${BOT[l.level]}.png"><span style="flex:1;line-height:24px"><b>${NAME[l.game]} · ${LV[l.level]}</b><br><span class="dim">${l.end.why} · ${l.moves.length}수</span></span><b class="${l.end.win===l.me?'mint':'dim'}">${l.end.win===-1?'무':l.end.win===l.me?'승':'패'}</b></button>`).join(''):'<div class="dim" style="text-align:center;margin-top:60px">아직 둔 판이 없어</div>'}</div>`;}};
function acts(){const a=G.rev?[['first','처음'],['prev','이전'],['next','다음'],['last','끝']]:[['undo','무르기'],['hint','힌트'],['eval','형세'],['flag','기권']];$('#act').innerHTML=a.map(([k,n])=>`<button class="pan ${k==='eval'&&G.show?'on':''}" data-a="${k}">${S.icon(k)}${n}</button>`).join('');}
function strips(){if(screen!=='play')return;const g=G.game,sp=c=>S.img(g==='chess'?S.piece('k',c?'b':'w'):S.stone(9,c?'w':'b'),36),cap=c=>g==='go'?`따낸 돌 ${G.s.cap[c+1]}`:'',ai=1-G.me,L=G.moves[G.moves.length-1];
 const last=!G.moves.length||(G.moves.length-1)%2!==ai?'':g==='chess'?`${L.slice(0,2)} → ${L.slice(2,4)}`:L===-1?'통과':'';const chk=g==='chess'&&!G.end&&C.check(G.s)?' · 체크!':'';
 const at=!G.end&&!G.count&&!G.rev,j=(...x)=>x.filter(Boolean).join(' · ');
 $('#s1').innerHTML=`<img class="px" alt="" width="48" src="img/bot-${BOT[G.level]}.png"><div><b>AI · ${LV[G.level]}</b><br><span class="${at&&G.turn===ai?'mint':'dim'}" style="${at&&G.turn===ai?'':'color:#d5cdf8'}">${at&&G.turn===ai?j('생각 중…'+(G.turn===ai?chk:''),cap(ai)):j(last,cap(ai))||(G.moves.length?'방금 둠':'기다리는 중')}</span></div>${sp(ai)}`;
 $('#s2').innerHTML=`${S.me}<div><b>나</b><br><span class="${at&&G.turn===G.me?'mint':'dim'}">${at&&G.turn===G.me?j((G.busy?'힌트 찾는 중…':'내 차례')+chk,cap(G.me)):j(cap(G.me))||(G.end?G.end.why:'방금 둠')}</span></div>${sp(G.me)}`;
 $('#inf').textContent=j(g==='go'?`${G.size}줄 · 덤 6.5`:g==='omok'&&G.ban?'3·3 금지':'',`${G.rev?G.rev.at+'/'+G.rev.all.length:G.moves.length}수`);}
function mid(){if(screen!=='play')return;let h='';if(G.count){h=G.count.dead?(()=>{const r=O.score(G.s,[...G.count.dead]);return`<div style="text-align:center">흑 ${r.b} : 백 ${r.w}<br><span class="dim">죽은 돌은 눌러서 바꿔</span></div><div class="row"><button class="gold" data-a="cend">확정</button><button data-a="cback" style="font-weight:400">계속 두기</button></div>`;})():'<div style="text-align:center">집 세는 중…</div>';}
 else if(!G.rev&&!G.end){if(G.show)h+=G.ev?`<div><div style="display:flex;justify-content:space-between;margin-bottom:8px"><span>내 승률 ${Math.round(G.ev.win*100)}%</span><span class="dim">${G.ev.lead==null?'':`${Math.abs(G.ev.lead).toFixed(1)}집 ${G.ev.lead>=0?'앞섬':'뒤짐'}`}</span></div><div class="bar"><i style="width:${G.ev.win*100}%"></i></div></div>`:'<div class="dim">형세 보는 중…</div>';
  if(G.game!=='chess'){const b=[];if(twice())b.push(`<button class="${G.ghost>=0?'gold':''}" data-a="put" ${G.ghost>=0?'':'disabled'}>${G.ghost>=0?'여기에 두기':'둘 곳을 눌러'}</button>`);if(G.game==='go')b.push(`<button data-a="pass" ${mine()?'':'disabled'} style="font-weight:400;${twice()?'flex:.5':''}">통과</button>`);if(b.length)h+=`<div class="row">${b.join('')}</div>`;}}
 $('#mid').innerHTML=h;}
const twice=()=>G.game==='go'&&G.size===19;
const geo=()=>G.game==='chess'?null:{n:G.s.n,u:{9:40,13:28,15:25,19:20}[G.s.n],d:{9:17,13:11,15:11,19:9}[G.s.n]};
function draw(){if(screen!=='play')return;strips();mid();const c=$('#bd'),x=c.getContext('2d');x.setTransform(3,0,0,3,0,0);x.imageSmoothingEnabled=false;const R=(a,b,w,h,f)=>{x.fillStyle=f;x.fillRect(a,b,w,h);};
 const L=G.moves[G.moves.length-1];
 if(G.game==='chess'){R(0,0,390,390,'#1b1240');const s=G.s,f=G.me===1,at=i=>{const k=f?63-i:i;return[3+(k&7)*48,3+(k>>3)*48];},lm=L?C.from(L):{},hm=G.hint?C.from(G.hint):{},ms=G.sel>=0?C.moves(s).filter(m=>m.f===G.sel):[],ck=C.check(s)?s.b.indexOf(s.w?'K':'k'):-1;
  for(let i=0;i<64;i++){const[a,b]=at(i),d=((i&7)+(i>>3))%2;R(a,b,48,48,i===G.sel?'#ffc94d':i===hm.f||i===hm.t?'#ff9d6b':i===ck?'#ff5c7c':i===lm.f||i===lm.t?(d?'#8a6fd0':'#b9a4f0'):d?'#3d7fa8':'#a4dcd8');
   const p=s.b[i];if(p!=='.')x.drawImage(S.piece(p.toLowerCase(),p<'a'?'w':'b'),a,b,48,48);
   if(ms.some(m=>m.t===i)){if(p==='.')R(a+18,b+18,12,12,'#1b1240');else for(const[X,Y,w,h]of[[0,0,15,6],[0,0,6,15],[33,0,15,6],[42,0,6,15],[0,42,15,6],[0,33,6,15],[33,42,15,6],[42,33,6,15]])R(a+X,b+Y,w,h,'#ff5c7c');}}
  return;}
 const go=G.game==='go',{n,u,d}=geo(),o=195-(n-1)*u/2,ln=go?'#5b3a4a':'#1c4a66';R(0,0,390,390,go?'#5b3a4a':'#123450');R(3,3,384,384,go?'#c99f6b':'#5ab3ad');let q=7;const rnd=()=>(q=(q*1103515245+12345)%2147483648)/2147483648;
 for(let i=0;i<150;i++)R(3+Math.floor(rnd()*127)*3,3+Math.floor(rnd()*127)*3,rnd()<.5?6:3,3,rnd()<.5?(go?'#d9b47c':'#6fc7bd'):(go?'#b98a5c':'#469a9c'));
 for(let i=0;i<n;i++){R(o-1,o-1+i*u,(n-1)*u+2,2,ln);R(o-1+i*u,o-1,2,(n-1)*u+2,ln);}
 const st=n===9?[2,4,6]:n===13?[3,6,9]:n===19?[3,9,15]:[3,7,11];for(const y of st)for(const z of st)R(o-3+z*u,o-3+y*u,6,6,ln);
 const w=(d+2)*2,put=(i,p,al=1)=>{x.globalAlpha=al;x.drawImage(S.stone(d,p),o+(i%n)*u-w/2,o+(i/n|0)*u-w/2,w,w);x.globalAlpha=1;},D=G.count&&G.count.dead;
 G.s.b.forEach((v,i)=>{if(v)put(i,v===1?'b':'w',D&&D.has(i)?.4:1);});
 if(D){const r=O.score(G.s,[...D]);r.own.forEach((v,i)=>{if(v)R(o+(i%n)*u-5,o+(i/n|0)*u-5,10,10,v===1?'#2c1c66':'#ffffff');});}
 const dot=(i,z,f)=>R(o+(i%n)*u-z/2,o+(i/n|0)*u-z/2,z,z,f);
 if(G.end&&G.end.line&&!G.rev)for(const i of G.end.line)dot(i,8,'#ffc94d');else if(L>=0&&!D)dot(L,8,'#ff5c7c');
 if(G.hint>=0&&G.hint!=null)put(G.hint,'y');
 if(G.ghost>=0){put(G.ghost,G.me===0?'b':'w',.65);const X=o+(G.ghost%n)*u,Y=o+(G.ghost/n|0)*u;for(const[a,b]of[[-1,-1],[1,-1],[-1,1],[1,1]]){R(X+a*u*.7-(a>0?6:0),Y+b*u*.7-(b>0?2:0),6,2,'#ff5c7c');R(X+a*u*.7-(a>0?2:0),Y+b*u*.7-(b>0?6:0),2,6,'#ff5c7c');}}}
function touch(e){const r=$('#bd').getBoundingClientRect(),px=(e.clientX-r.left)/r.width*390,py=(e.clientY-r.top)/r.height*390;
 if(G.count&&G.count.dead){const{n,u}=geo(),o=195-(n-1)*u/2,a=Math.round((px-o)/u),b=Math.round((py-o)/u),i=b*n+a;if(a>=0&&b>=0&&a<n&&b<n&&G.s.b[i]){const D=G.count.dead,on=!D.has(i);for(const k of O.group(G.s.b,n,i).g)on?D.add(k):D.delete(k);draw();}return;}
 if(!mine())return;
 if(G.game==='chess'){let a=Math.floor((px-3)/48),b=Math.floor((py-3)/48);if(a<0||b<0||a>7||b>7)return;let i=b*8+a;if(G.me===1)i=63-i;const s=G.s,ms=G.sel>=0?C.moves(s).filter(m=>m.f===G.sel&&m.t===i):[];
  if(ms.length>1){promo(ms);return;}if(ms.length){move(C.uci(ms[0]));return;}const p=s.b[i];G.sel=p!=='.'&&(p<'a')===s.w&&i!==G.sel?i:-1;draw();return;}
 const{n,u}=geo(),o=195-(n-1)*u/2,a=Math.round((px-o)/u),b=Math.round((py-o)/u);if(a<0||b<0||a>=n||b>=n)return;const i=b*n+a;
 if(!legal(i)){if(!G.s.b[i])toast(G.game==='omok'?'3·3 금지 자리야':G.s.ko===i?'패: 바로 못 따':'둘 수 없는 자리야');return;}
 if(twice()&&G.ghost!==i){G.ghost=i;draw();return;}move(i);}
function promo(ms){const d=document.createElement('div');d.className='pop';d.innerHTML=`<div class="pan"><b>무엇으로 바꿀까</b><div class="row">${ms.map((m,k)=>`<button aria-label="${{q:'퀸',r:'룩',b:'비숍',n:'나이트'}[m.p]}" data-k="${k}" style="height:66px;display:grid;place-items:center">${S.img(S.piece(m.p,G.me?'b':'w'),48)}</button>`).join('')}</div></div>`;const t0=Date.now();d.onclick=e=>{e.stopPropagation();if(Date.now()-t0<350)return;const b=e.target.closest('[data-k]');d.remove();if(b)move(C.uci(ms[+b.dataset.k]));};app.append(d);}
function confirmBox(t,yes,fn){const d=document.createElement('div');d.className='pop';d.innerHTML=`<div class="pan"><b>${t}</b><div class="row"><button class="gold" data-y="1">${yes}</button><button style="font-weight:400">아니</button></div></div>`;d.onclick=e=>{e.stopPropagation();const b=e.target.closest('button');if(!b&&e.target!==d)return;d.remove();if(b&&b.dataset.y)fn();};app.append(d);}
let tt;function toast(m){clearTimeout(tt);let d=$('#toast');if(!d){d=document.createElement('div');d.id='toast';d.className='pan';d.style.cssText='position:absolute;left:50%;transform:translateX(-50%);bottom:130px;padding:10px 16px;white-space:nowrap;z-index:6';app.append(d);}d.textContent=m;tt=setTimeout(()=>d.remove(),1600);}
function review(){const all=G.moves;G.rev={all,at:all.length};go('play');}
function step(k){const r=G.rev;r.at=Math.max(0,Math.min(r.all.length,k));G.moves=r.all.slice(0,r.at);build(G);draw();}
const A={home(){go('home');},setup(k){opt.game=k;db.set('opt',opt);go('setup');},start(){start();},log(){go('log');},
 resume(){const s=db.get('save');if(s)start(s);},again(){start({game:G.game,level:G.level,me:G.me,size:G.size,ban:G.ban});},review(){review();},
 result(){if(G.rev){G.moves=G.rev.all;G.rev=null;build(G);}go('result');},
 open(i){const l=db.get('log',[])[+i];if(!l)return;G=build({...l});G.end=l.end;go('result');},
 undo,hint,eval(){G.show=!G.show;G.ev=null;acts();mid();if(G.show&&!G.busy)judge();},flag(){if(!G.end)confirmBox('기권할까?','기권',()=>{G.count=null;finish({win:1-G.me,why:'기권'});});},
 put(){if(mine()&&G.ghost>=0)move(G.ghost);},pass(){if(mine())confirmBox('통과할까?','통과',()=>mine()&&move(-1));},cend(){countEnd();},cback(){G.count=null;G.moves.splice(-2);build(G);save();draw();next();},
 first(){step(0);},prev(){step(G.rev.at-1);},next(){step(G.rev.at+1);},last(){step(G.rev.all.length);}};
app.addEventListener('click',e=>{const o=e.target.closest('[data-o]');if(o){opt[o.dataset.o]=JSON.parse(o.dataset.v);db.set('opt',opt);go('setup');return;}const b=e.target.closest('[data-a]');if(!b||b.disabled)return;const[a,v]=b.dataset.a.split(':');A[a](v);});
window.goBack=()=>{const p=$('.pop');if(p){p.remove();return'ok';}if(screen==='home')return'exit';if(screen==='play'&&G.rev)A.result();else go('home');return'ok';};
function fit(){const w=innerWidth,h=innerHeight,k=Math.min(w/390,h/760);H=Math.min(960,h/k);app.style.height=H+'px';app.style.transform=`scale(${k})`;app.style.left=(w-390*k)/2+'px';app.style.top=(h-H*k)/2+'px';if($('#s')){if(screen==='play'){const v=$('.pop');if(!v)go('play');}else go(screen);}}
addEventListener('resize',fit);fit();go('home');
