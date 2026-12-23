// 웹에서도 도는 AI (apk에서는 체스=Stockfish, 바둑=KataGo가 대신함)
(function(G){'use strict';const{Chess:C,Go:O,Omok:M}=G.Rules;
const now=()=>Date.now();
// ───── 체스: 알파베타 ─────
const V={p:100,n:320,b:330,r:500,q:900,k:0};
const cen=i=>{const x=i&7,y=i>>3;return 3.5-Math.max(Math.abs(x-3.5),Math.abs(y-3.5));};
function evalC(s){let v=0,mat=0;for(let i=0;i<64;i++){const p=s.b[i];if(p==='.')continue;const w=p<'a',P=p.toLowerCase(),r=w?7-(i>>3):i>>3;let z=V[P];mat+=P==='p'?0:z;
  if(P==='p')z+=r*r*1.6+(r>=2?cen(i)*6:0);else if(P==='n'||P==='b')z+=cen(i)*9+(r>0?10:0);else if(P==='q')z+=cen(i)*2;else if(P==='r')z+=r===6?20:0;else z+=0;v+=w?z:-z;}
 for(const w of[1,0]){const k=s.b.indexOf(w?'K':'k'),r=w?7-(k>>3):k>>3,x=k&7;const z=mat>2600?-r*25+(x>5||x<3?25:0):cen(k)*14;v+=w?z:-z;}
 return s.w?v:-v;}
function chess(q){const end=now()+[150,500,1500][q.level],D=[1,2,5][q.level],S=q.keys||[];let s=C.parse(q.fen),stop=false;
 const ord=(s,L)=>{for(const m of L){const t=s.b[m.t];m.o=(t!=='.'?10*V[t.toLowerCase()]-V[s.b[m.f].toLowerCase()]:0)+(m.p==='q'?900:0);}return L.sort((a,b)=>b.o-a.o);};
 const qs=(s,a,b,d)=>{const e=evalC(s);if(e>=b||!d)return e;if(e>a)a=e;for(const m of ord(s,C.moves(s,true))){const v=-qs(C.make(s,m),-b,-a,d-1);if(v>=b)return v;if(v>a)a=v;if(stop)break;}return a;};
 const go=(s,d,a,b,p)=>{if(now()>end)stop=true;if(stop)return 0;const L=C.moves(s);if(!L.length)return C.check(s)?-99999+p:0;if(s.h>=100)return 0;if(d<=0)return qs(s,a,b,4);
  let best=-1e9;for(const m of ord(s,L)){const v=-go(C.make(s,m),d-1,-b,-a,p+1);if(v>best)best=v;if(v>a)a=v;if(a>=b)break;}return best;};
 let L=ord(s,C.moves(s)),best=L[0],bv=0;
 for(let d=1;d<=D&&!stop;d++){let a=-1e9,cur=null;for(const m of L){const t=C.make(s,m);let v=-go(t,d-1,-1e9,-a+(q.level?0:200),1);if(stop)break;if(S.includes(C.key(t)))v=v>0?v*.3:v;
   m.v=v+(q.level===0?(Math.random()-.5)*160:Math.random()*4);if(m.v>a){a=m.v;cur=m;}}
  if(cur&&(!stop||cur===L[0])){best=cur;bv=a;}if(!stop)L.sort((a,b)=>b.v-a.v);if(Math.abs(bv)>90000)break;}
 return{move:C.uci(best),win:1/(1+Math.exp(-bv/280))};}
// ───── 바둑: 몬테카를로 ─────
function playout(n,b0,t,ko){const N=O.nb(n),b=b0.slice(),E=[];for(let i=0;i<n*n;i++)if(!b[i])E.push(i);let pass=0,mv=n*n*2;const mark=new Int32Array(n*n);let id=0;
 const lib=(i,lim)=>{id++;const c=b[i],g=[i];mark[i]=id;let l=0;for(let k=0;k<g.length;k++)for(const j of N[g[k]]){if(mark[j]===id)continue;mark[j]=id;if(!b[j]){if(++l>=lim)return null;}else if(b[j]===c)g.push(j);}return l?null:g;};
 while(pass<2&&mv-->0){let done=false;for(let tr=0,k=E.length;tr<k;k--){const r=Math.random()*k|0,i=E[r];E[r]=E[k-1];E[k-1]=i;if(b[i]||i===ko)continue;
   let eye=true;for(const j of N[i])if(b[j]!==t){eye=false;break;}
   if(eye){const x=i%n,y=i/n|0;let bad=0,ed=0;for(const[a,c]of[[1,1],[1,-1],[-1,1],[-1,-1]]){const X=x+a,Y=y+c;if(X<0||Y<0||X>=n||Y>=n)ed=1;else if(b[Y*n+X]===3-t)bad++;}if(bad+ed<2)continue;}
   b[i]=t;let cap=0,last=-1;for(const j of N[i])if(b[j]===3-t){const g=lib(j,1);if(g)for(const z of g){b[z]=0;E.push(z);cap++;last=z;}}
   if(!cap&&lib(i,1)){b[i]=0;continue;}ko=cap===1?last:-1;E[k-1]=E[E.length-1];E.pop();done=true;break;}
  if(done)pass=0;else{pass++;ko=-1;}t=3-t;}
 return b;}
function own(n,b,out){const N=O.nb(n);let v=0;for(let i=0;i<n*n;i++){let c=b[i];if(!c){let m=0;for(const j of N[i])m|=b[j];c=m===1||m===2?m:0;}if(c===1){out[i]++;v++;}else if(c===2){out[i]--;v--;}}return v;}
function go(q){let s=O.init(q.n);for(const m of q.moves)s=O.play(s,m)||s;const n=q.n,me=s.t,end=now()+[500,900,1800][q.level||0],komi=6.5,L=[];const N=O.nb(n),emp=s.b.every(v=>!v);
 for(let i=0;i<n*n;i++){if(s.b[i])continue;let eye=N[i].every(j=>s.b[j]===me);if(eye){const x=i%n,y=i/n|0;let bad=0,ed=0;for(const[a,c]of[[1,1],[1,-1],[-1,1],[-1,-1]]){const X=x+a,Y=y+c;if(X<0||Y<0||X>=n||Y>=n)ed=1;else if(s.b[Y*n+X]===3-me)bad++;}if(bad+ed<2)continue;}
  const x=i%n,y=i/n|0,e=Math.min(x,y,n-1-x,n-1-y);let near=9;for(let a=-3;a<=3;a++)for(let c=-3;c<=3;c++){const X=x+a,Y=y+c;if(X>=0&&Y>=0&&X<n&&Y<n&&s.b[Y*n+X])near=Math.min(near,Math.abs(a)+Math.abs(c));}
  const t=O.play(s,i);if(!t)continue;let pr=near<=2?1.5:near<=4?1:0;if(e===2||e===3)pr+=1;if(e===0&&near>1)pr-=2;if(e===1&&near>2)pr-=1;pr+=(t.cap[me]-s.cap[me])*1.5;const g=O.group(t.b,n,i);if(g.l===1)pr-=3;
  for(const j of N[i])if(s.b[j]===me&&O.group(s.b,n,j).l===1&&g.l>1)pr+=2.5;else if(s.b[j]===3-me&&t.b[j]&&O.group(t.b,n,j).l===1)pr+=1;
  L.push({i,t,pr,v:2,w:1+Math.max(-1,Math.min(.9,pr*.12))});}
 L.sort((a,b)=>b.pr-a.pr);if(L.length>70)L.length=70;let T=0,W=0;const buf=new Int32Array(n*n);
 const val=(t,ko,b)=>{const f=playout(n,b,t,ko),v=own(n,f,buf)-komi;return me===1?v:-v;};
 if(!L.length)return{move:-1,win:.5};
 while(now()<end){let b=null,bs=-1;const lg=Math.log(T+2);for(const c of L){const u=c.w/c.v+Math.sqrt(.25*lg/c.v);if(u>bs){bs=u;b=c;}}const r=val(b.t.t,b.t.ko,b.t.b);b.v++;T++;if(r>0){b.w++;W++;}b.s=(b.s||0)+r;}
 let best=L.reduce((a,c)=>c.v>a.v?c:a);const win=best.w/best.v,lead=best.s/Math.max(1,best.v-2);
 if(s.pass&&!emp){const f=O.score(s,dead(q).dead,komi),me1=me===1?f.b-f.w:f.w-f.b;if(me1>0)return{move:-1,win:1,lead:me1};}
 if(q.moves.length>n*n*.9&&(win<.02||win>.98)&&s.pass)return{move:-1,win,lead};
 return{move:best.i,win,lead};}
function dead(q){let s=O.init(q.n);for(const m of q.moves)s=O.play(s,m)||s;const n=q.n,o=new Int32Array(n*n),K=n>13?120:300;for(let k=0;k<K;k++)own(n,playout(n,s.b,1+k%2,-1),o);
 const D=[],seen=new Uint8Array(n*n);for(let i=0;i<n*n;i++)if(s.b[i]&&!seen[i]){const{g}=O.group(s.b,n,i);let v=0;for(const j of g){seen[j]=1;v+=o[j];}v/=g.length*K;if(s.b[i]===1?v<-.35:v>.35)D.push(...g);}return{dead:D};}
// ───── 오목: 다섯 칸 창 점수 + 알파베타 ─────
const Z=M.N,WIN=[],AT=Array.from({length:Z*Z},()=>[]);
for(let y=0;y<Z;y++)for(let x=0;x<Z;x++)for(const[a,d]of[[1,0],[0,1],[1,1],[1,-1]]){const X=x+a*4,Y=y+d*4;if(X<0||Y<0||X>=Z||Y>=Z)continue;const w=[];for(let k=0;k<5;k++)w.push((y+d*k)*Z+x+a*k);for(const c of w)AT[c].push(WIN.length);WIN.push(w);}
const SC=[0,1,14,130,1100,1e6];
function omok(q){const b=new Uint8Array(Z*Z),cnt=[null,new Uint8Array(WIN.length),new Uint8Array(WIN.length)],tot=[0,0,0],four=[0,0,0];let t=1,ns=0;
 const put=(i,c,s)=>{for(const w of AT[i]){const A=cnt[c],B=cnt[3-c];if(!B[w]){tot[c]-=SC[A[w]];if(A[w]===4)four[c]--;}if(!A[w]){tot[3-c]-=SC[B[w]];if(B[w]===4)four[3-c]--;}A[w]+=s;if(!B[w]){tot[c]+=SC[A[w]];if(A[w]===4)four[c]++;}if(!A[w]){tot[3-c]+=SC[B[w]];if(B[w]===4)four[3-c]++;}}b[i]=s>0?c:0;ns+=s;};
 for(const m of q.moves){put(m,t,1);t=3-t;}
 if(!ns)return{move:112,win:.5};
 const end=now()+[200,600,1800][q.level],MD=[1,4,10][q.level],ban=q.ban;let stop=false,nodes=0;
 const gap=c=>{const S=new Set();for(let w=0;w<WIN.length;w++)if(cnt[c][w]===4&&!cnt[3-c][w])for(const i of WIN[w])if(!b[i])S.add(i);return[...S];};
 const near=new Uint8Array(Z*Z);
 const cand=(c,k)=>{const o=3-c,L=[];near.fill(0);for(let i=0;i<Z*Z;i++)if(b[i]){const x=i%Z,y=i/Z|0;for(let a=-2;a<=2;a++)for(let d=-2;d<=2;d++){const X=x+a,Y=y+d;if(X>=0&&Y>=0&&X<Z&&Y<Z)near[Y*Z+X]=1;}}
  for(let i=0;i<Z*Z;i++){if(b[i]||!near[i])continue;let v=0;for(const w of AT[i]){const A=cnt[c][w],B=cnt[o][w];if(!B)v+=(SC[A+1]-SC[A])*1.1;if(!A)v+=SC[B+1]-SC[B];}L.push([v,i]);}
  L.sort((x,y)=>y[0]-x[0]);const R=[];for(const[v,i]of L){if(ban&&M.double3(b,i,c))continue;R.push(i);if(R.length>=k)break;}return R;};
 const ev=c=>tot[c]*1.25-tot[3-c]*1.05;
 const search=(c,d,a,z,p)=>{if((++nodes&255)===0&&now()>end)stop=true;if(stop)return 0;const o=3-c;if(four[c])return 1e7-p;if(ns>=Z*Z)return 0;
  let L;if(four[o]){L=gap(o);if(L.length>1)return-1e7+p+1;if(ban&&M.double3(b,L[0],c))return-1e7+p+1;if(p>22)return ev(c);d++;}else{if(d<=0)return ev(c);L=cand(c,d>3?9:7);}
  let best=-1e9;for(const i of L){put(i,c,1);const v=-search(o,d-1,-z,-a,p+1);put(i,c,-1);if(stop)return 0;if(v>best)best=v;if(v>a)a=v;if(a>=z)break;}return best===-1e9?0:best;};
 let L=four[t]?gap(t):four[3-t]?gap(3-t).filter(i=>!(ban&&M.double3(b,i,t))):cand(t,q.level?14:8);if(!L.length)L=cand(t,14);if(!L.length)L=[b.indexOf(0)];let best=L[0],bv=0;
 if(four[t])return{move:best,win:1};
 for(let d=1;d<=MD&&!stop;d++){let a=-1e9,cur=-1;const S=[];for(const i of L){put(i,t,1);let v=-search(3-t,d-1,-1e9,-a+(q.level?0:400),1);put(i,t,-1);if(stop)break;if(!q.level)v+=(Math.random()-.5)*350;S.push([v,i]);if(v>a){a=v;cur=i;}}
  if(cur>=0&&(!stop||S.length>1)){best=cur;bv=a;}if(!stop)L=S.sort((x,y)=>y[0]-x[0]).map(x=>x[1]);if(Math.abs(bv)>9e6)break;}
 return{move:best,win:1/(1+Math.exp(-bv/900))};}
G.Engine={think:q=>q.game==='chess'?chess(q):q.game==='go'?go(q):q.game==='dead'?dead(q):omok(q)};
})(typeof self!=='undefined'?self:globalThis);
