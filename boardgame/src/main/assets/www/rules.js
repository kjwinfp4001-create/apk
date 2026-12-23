// 체스 · 바둑 · 오목 규칙 (화면과 AI가 같이 씀)
(function(G){'use strict';
// ───── 체스 ───── 칸 0=a8 … 63=h1
const KN=[[1,2],[2,1],[-1,2],[-2,1],[1,-2],[2,-1],[-1,-2],[-2,-1]],KG=[[1,0],[-1,0],[0,1],[0,-1],[1,1],[1,-1],[-1,1],[-1,-1]],RK=KG.slice(0,4),BS=KG.slice(4);
const START='rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1';
const sq=i=>'abcdefgh'[i&7]+(8-(i>>3)),un=s=>(8-+s[1])*8+'abcdefgh'.indexOf(s[0]);
const isW=p=>p!=='.'&&p<'a';
const C={START,sq,un,
 parse(f){const[a,t,c,e,h,m]=f.split(' ');const b=[];for(const ch of a){if(ch==='/')continue;if(ch>'0'&&ch<'9')for(let i=0;i<+ch;i++)b.push('.');else b.push(ch);}return{b,w:t==='w',c:c==='-'?'':c,e:e==='-'?-1:un(e),h:+h||0,m:+m||1};},
 fen(s){let o='';for(let r=0;r<8;r++){let n=0;for(let c=0;c<8;c++){const p=s.b[r*8+c];if(p==='.')n++;else{if(n)o+=n;n=0;o+=p;}}if(n)o+=n;if(r<7)o+='/';}return`${o} ${s.w?'w':'b'} ${s.c||'-'} ${s.e<0?'-':sq(s.e)} ${s.h} ${s.m}`;},
 key(s){return s.b.join('')+s.w+s.c+s.e;},
 attacked(b,i,byW){const x=i&7,y=i>>3,on=(X,Y)=>X>=0&&Y>=0&&X<8&&Y<8,P=byW?'P':'p',N=byW?'N':'n',K=byW?'K':'k',Q=byW?'Q':'q',R=byW?'R':'r',B=byW?'B':'b';
  const d=byW?1:-1;for(const dx of[-1,1])if(on(x+dx,y+d)&&b[(y+d)*8+x+dx]===P)return true;
  for(const[a,c]of KN)if(on(x+a,y+c)&&b[(y+c)*8+x+a]===N)return true;
  for(const[a,c]of KG)if(on(x+a,y+c)&&b[(y+c)*8+x+a]===K)return true;
  for(let k=0;k<8;k++){const[a,c]=KG[k],S=k<4?R:B;let X=x+a,Y=y+c;while(on(X,Y)){const p=b[Y*8+X];if(p!=='.'){if(p===S||p===Q)return true;break;}X+=a;Y+=c;}}
  return false;},
 check(s,w=s.w){return C.attacked(s.b,s.b.indexOf(w?'K':'k'),!w);},
 make(s,m){const b=s.b.slice(),p=b[m.f],t=b[m.t];let c=s.c,e=-1;b[m.f]='.';b[m.t]=m.p?(s.w?m.p.toUpperCase():m.p):p;
  const P=p.toLowerCase();if(P==='p'){if(m.t===s.e)b[m.t+(s.w?8:-8)]='.';if(Math.abs(m.t-m.f)===16)e=(m.t+m.f)/2;}
  if(P==='k'&&Math.abs(m.t-m.f)===2){const r=m.t>m.f?m.f+3:m.f-4;b[(m.t+m.f)/2]=b[r];b[r]='.';}
  if(c)for(const[i,x]of[[60,'KQ'],[4,'kq'],[63,'K'],[56,'Q'],[7,'k'],[0,'q']])if(m.f===i||m.t===i)for(const z of x)c=c.replace(z,'');
  return{b,w:!s.w,c,e,h:P==='p'||t!=='.'?0:s.h+1,m:s.m+(s.w?0:1)};},
 pseudo(s,cap){const o=[],b=s.b;for(let i=0;i<64;i++){const p=b[i];if(p==='.'||isW(p)!==s.w)continue;const x=i&7,y=i>>3,P=p.toLowerCase();
   const add=t=>{const q=b[t];if(q!=='.'&&isW(q)===s.w)return false;if(!cap||q!=='.')o.push({f:i,t});return q==='.';};
   if(P==='p'){const d=s.w?-1:1,pr=y+d===0||y+d===7,put=t=>{if(pr)for(const z of'qrbn')o.push({f:i,t,p:z});else o.push({f:i,t});};
     if(b[i+8*d]==='.'){if(!cap||pr)put(i+8*d);if(!cap&&y===(s.w?6:1)&&b[i+16*d]==='.')o.push({f:i,t:i+16*d});}
     for(const dx of[-1,1])if(x+dx>=0&&x+dx<8){const t=i+8*d+dx,q=b[t];if(t===s.e||(q!=='.'&&isW(q)!==s.w))put(t);}}
   else if(P==='n'||P==='k'){for(const[a,c]of P==='n'?KN:KG)if(x+a>=0&&x+a<8&&y+c>=0&&y+c<8)add((y+c)*8+x+a);
     if(P==='k'&&!cap&&i===(s.w?60:4)&&!C.attacked(b,i,!s.w)){
       if(s.c.includes(s.w?'K':'k')&&b[i+3]===(s.w?'R':'r')&&b[i+1]==='.'&&b[i+2]==='.'&&!C.attacked(b,i+1,!s.w))o.push({f:i,t:i+2});
       if(s.c.includes(s.w?'Q':'q')&&b[i-4]===(s.w?'R':'r')&&b[i-1]==='.'&&b[i-2]==='.'&&b[i-3]==='.'&&!C.attacked(b,i-1,!s.w))o.push({f:i,t:i-2});}}
   else for(const[a,c]of P==='r'?RK:P==='b'?BS:KG){let X=x+a,Y=y+c;while(X>=0&&Y>=0&&X<8&&Y<8&&add(Y*8+X)){X+=a;Y+=c;}}}
  return o;},
 moves(s,cap){return C.pseudo(s,cap).filter(m=>!C.check(C.make(s,m),s.w));},
 uci:m=>sq(m.f)+sq(m.t)+(m.p||''),from:u=>({f:un(u),t:un(u.slice(2)),p:u[4]}),
 // 끝났는지: null | {win:'w'|'b'|null, why}
 over(s,keys){if(!C.moves(s).length)return C.check(s)?{win:s.w?'b':'w',why:'체크메이트'}:{win:null,why:'스테일메이트'};
  if(s.h>=100)return{win:null,why:'50수 규칙'};
  if(keys&&keys.filter(k=>k===C.key(s)).length>=3)return{win:null,why:'같은 모양 3번'};
  const L=[];s.b.forEach((p,i)=>{if(p!=='.'&&p.toLowerCase()!=='k')L.push([p.toLowerCase(),((i>>3)+i)&1]);});
  if(!L.length||(L.length===1&&'bn'.includes(L[0][0]))||L.every(l=>l[0]==='b'&&l[1]===L[0][1]))return{win:null,why:'기물 부족'};
  return null;}};
// ───── 바둑 ───── 1=흑 2=백, 통과 = -1
const NB={};const nb=n=>NB[n]||(NB[n]=Array.from({length:n*n},(_,i)=>{const o=[],x=i%n,y=i/n|0;if(x)o.push(i-1);if(x<n-1)o.push(i+1);if(y)o.push(i-n);if(y<n-1)o.push(i+n);return o;}));
const O={nb,
 init:n=>({n,b:new Uint8Array(n*n),t:1,ko:-1,cap:[0,0,0],pass:0}),
 group(b,n,i){const N=nb(n),c=b[i],g=[i],seen=new Set(g),L=new Set();for(let k=0;k<g.length;k++)for(const j of N[g[k]]){if(!b[j])L.add(j);else if(b[j]===c&&!seen.has(j)){seen.add(j);g.push(j);}}return{g,l:L.size};},
 play(s,i){if(i<0)return{...s,t:3-s.t,ko:-1,pass:s.pass+1};if(s.b[i]||i===s.ko)return null;
  const b=s.b.slice(),me=s.t,op=3-me,dead=[];b[i]=me;for(const j of nb(s.n)[i])if(b[j]===op){const{g,l}=O.group(b,s.n,j);if(!l)for(const k of g){b[k]=0;dead.push(k);}}
  const own=O.group(b,s.n,i);if(!own.l)return null;const cap=s.cap.slice();cap[me]+=dead.length;
  return{n:s.n,b,t:op,ko:dead.length===1&&own.g.length===1&&own.l===1?dead[0]:-1,cap,pass:0};},
 // 집 계산(한국식): 집 + 따낸 돌 + 죽은 돌
 score(s,dead,komi=6.5){const n=s.n,b=s.b.slice(),cap=s.cap.slice(),own=new Uint8Array(n*n);for(const i of dead){cap[3-s.b[i]]++;b[i]=0;}
  const seen=new Uint8Array(n*n),pt=[0,0,0];for(let i=0;i<n*n;i++){if(b[i]||seen[i])continue;const g=[i];seen[i]=1;let t=0;for(let k=0;k<g.length;k++)for(const j of nb(n)[g[k]]){if(b[j])t|=b[j];else if(!seen[j]){seen[j]=1;g.push(j);}}
   if(t===1||t===2){pt[t]+=g.length;for(const k of g)own[k]=t;}}
  return{own,b:pt[1]+cap[1],w:pt[2]+cap[2]+komi};}};
// ───── 오목 15줄 ─────
const N=15,DIR=[[1,0],[0,1],[1,1],[1,-1]];
const M={N,
 five(b,i){const c=b[i],x=i%N,y=i/N|0;for(const[a,d]of DIR){const l=[i];for(const s of[1,-1])for(let k=1;;k++){const X=x+a*k*s,Y=y+d*k*s;if(X<0||Y<0||X>=N||Y>=N||b[Y*N+X]!==c)break;l.push(Y*N+X);}if(l.length>=5)return l;}return null;},
 openThree(b,i,a,d){const c=b[i],x=i%N,y=i/N|0,at=k=>{const X=x+a*k,Y=y+d*k;return X<0||Y<0||X>=N||Y>=N?9:b[Y*N+X];};
  for(let e=-3;e<=3;e++){if(!e||at(e)!==0)continue;let l=0,r=0;const ok=k=>k===e||at(k)===c;while(ok(l-1))l--;while(ok(r+1))r++;if(e<l||e>r)continue;if(r-l===3&&at(l-1)===0&&at(r+1)===0)return true;}return false;},
 double3(b,i,c){if(b[i])return false;b[i]=c;let n=0;if(!M.five(b,i))for(const[a,d]of DIR)if(M.openThree(b,i,a,d))n++;b[i]=0;return n>=2;}};
G.Rules={Chess:C,Go:O,Omok:M};
})(typeof self!=='undefined'?self:globalThis);
