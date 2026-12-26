// 따끔이 그림: 메인 화면과 게임이 같이 쓴다
const K='#12162a',W='#f7f5ee';
// 표정: 0 기본 1 분노 2 울음 3 신남 4 멍
function cactus(mood,item,fl='#ff7fa8',pot=['#d98a5b','#b5694a','#8f4c36'],[c,d]=['#5fae5b','#3f8450'],fx=0,fy=0,face=true){
  const N=32,g=Array.from({length:N},()=>Array(N).fill(null));
  const s=(x,y,c)=>{if(x>=0&&y>=0&&x<N&&y<N)g[y][x]=c};
  const r=(x,y,w,h,c)=>{for(let j=y;j<y+h;j++)for(let i=x;i<x+w;i++)s(i,j,c)};
  const up=mood===1||mood===3;
  if(up){r(3,11,6,3,c);r(3,5,3,8,c);r(23,11,6,3,d);r(26,5,3,8,d)}
  else{const a=mood===2;r(3,14,6,3,c);r(3,a?14:10,3,a?8:5,c);r(23,14,6,3,d);r(26,a?14:10,3,a?8:5,d)}
  for(let y=3;y<17;y++)for(let x=8;x<24;x++)if(((x+.5-16)/8)**2+((y+.5-10)/7)**2<=1)s(x,y,c);
  r(8,10,16,13,c);
  for(let y=0;y<N;y++)for(let x=21;x<24;x++)if(g[y][x]===c)s(x,y,d);
  [[9,7],[22,7],[16,6],[9,20],[22,19],[4,12],[27,12]].forEach(([x,y])=>s(x,y,W));
  const f=mood===2?'#b98aa0':fl;r(14,1,5,3,f);r(15,0,3,5,f);s(16,2,'#ffd95a');
  r(7,22,18,3,pot[0]);r(9,25,14,5,pot[1]);r(20,25,3,5,pot[2]);
  // 얼굴은 고개 방향(fx, fy)만큼 밀리고 몸 밖으로는 안 나간다
  const fr=(x,y,w,h,c)=>{if(!face)return;for(let j=y+fy;j<y+h+fy;j++)for(let i=x+fx;i<x+w+fx;i++)if(i>=8&&i<24&&j>1&&j<22&&g[j][i])g[j][i]=c};
  const a=10,b=19,y=11;
  if(mood===0||mood===4){fr(a,y,3,4,K);fr(b,y,3,4,K);fr(a,y,1,2,W);fr(b,y,1,2,W);fr(15,16,2,1,K)}
  if(mood===4){fr(a,y,3,2,c);fr(b,y,3,2,c);fr(15,16,2,3,K)}
  if(mood===1){fr(a,12,3,3,W);fr(b,12,3,3,W);fr(a+2,13,1,2,K);fr(b,13,1,2,K);fr(a-1,10,2,1,K);fr(a+1,11,2,1,K);fr(b+2,10,2,1,K);fr(b,11,2,1,K);fr(13,16,6,3,K);fr(14,16,4,1,W);fr(15,18,2,1,'#d4263e')}
  if(mood===2){fr(a,12,3,1,K);fr(b,12,3,1,K);fr(a,13,2,7,'#6fbdf0');fr(b+1,13,2,7,'#6fbdf0');fr(a,14,1,4,'#c9ebff');fr(b+1,14,1,4,'#c9ebff');fr(14,15,4,4,K);fr(15,17,2,2,'#d4263e')}
  if(mood===3){[[a,13],[a+1,12],[a+2,13],[b,13],[b+1,12],[b+2,13]].forEach(p=>fr(p[0],p[1],1,1,K));fr(13,15,6,3,K);fr(14,17,4,1,'#ff7fa8')}
  if(item)item(r,s,fr);
  const o=document.createElement('canvas');o.width=o.height=N;const x=o.getContext('2d');
  for(let j=0;j<N;j++)for(let i=0;i<N;i++){
    const v=g[j][i]||([[1,0],[-1,0],[0,1],[0,-1]].some(([p,q])=>g[j+q]&&g[j+q][i+p])?K:null);
    if(v){x.fillStyle=v;x.fillRect(i,j,1,1)}}
  return o;
}

const BD=[['#5fae5b','#3f8450'],['#6fbdf0','#3f86bd'],['#a99be0','#7a6fb0'],['#f0a04b','#c1702c']],FL=['#ffd95a','#ff7fa8','#f7f5ee','#6fbdf0'],HAT=['없음','야구모자','왕관','비니'],GL=['없음','안경','선글라스'];
const wear=m=>(r,s,fr)=>{
  if(m.gl===1){for(const a of [9,18]){fr(a,10,5,1,K);fr(a,15,5,1,K);fr(a,10,1,6,K);fr(a+4,10,1,6,K)}fr(14,12,4,1,K)}
  if(m.gl===2){fr(8,10,16,1,K);fr(9,11,6,4,K);fr(17,11,6,4,K);fr(10,12,2,1,W);fr(18,12,2,1,W)}
  if(m.hat){r(13,0,7,5,null)}
  if(m.hat===1){r(9,3,14,5,'#cf3b3b');r(11,2,10,1,'#cf3b3b');r(20,7,9,2,'#9d2834');r(14,4,3,3,W)}
  if(m.hat===2){r(9,5,14,3,'#ffd95a');for(const a of [9,15,21])r(a,2,2,3,'#ffd95a');r(12,6,2,1,'#e86a5c');r(18,6,2,1,'#6fbdf0')}
  if(m.hat===3){r(9,3,14,3,'#7a6fb0');r(8,6,16,3,'#a99be0');r(14,1,4,2,W)}};

// 꾸민 따끔이를 s×s로 그린다. im: 불러온 가면 사진
function avatar(x,s,m,im,mood=0,fx=0,fy=0,face=true){
  x.clearRect(0,0,s,s);x.imageSmoothingEnabled=false;x.drawImage(cactus(mood,wear(m),m.flc||FL[m.fl]||FL[1],m.pot,BD[m.bd]||BD[0],fx,fy,face),0,0,s,s);
  if(im&&face){const u=s/32,q=1-Math.abs(fx)*.09,k=Math.min(16*u/im.width,18*u/im.height),a=im.width*k*q,b=im.height*k,X=(16+fx*.8)*u-a/2,Y=(12+fy)*u-b/2;
    x.fillStyle=K;x.fillRect(X-u/2,Y-u/2,a+u,b+u);x.imageSmoothingEnabled=true;x.drawImage(im,X,Y,a,b)}}
// 프로필 값 검사 (다른 사람이 보낸 것도 여기를 거친다)
function cleanMe(m){m=m&&typeof m==='object'?m:{};const n=(v,k)=>Number.isInteger(v)&&v>=0&&v<k?v:0;
  return {bd:n(m.bd,BD.length),fl:n(m.fl,FL.length),hat:n(m.hat,HAT.length),gl:n(m.gl,GL.length),nick:String(m.nick||'').slice(0,10),
    photo:typeof m.photo==='string'&&/^data:image\/jpeg;base64,[A-Za-z0-9+/=]+$/.test(m.photo)&&m.photo.length<250000?m.photo:''}}

// 사각형 목록으로 그리는 픽셀 그림 (외곽선 자동)
function pixArt(n,rects){const g=Array.from({length:n},()=>Array(n).fill(null));for(const [x,y,w,h,c] of rects)for(let j=y;j<y+h;j++)for(let i=x;i<x+w;i++)if(g[j]&&i>=0&&i<n)g[j][i]=c;
  const c=document.createElement('canvas');c.width=c.height=n;const x=c.getContext('2d');for(let j=0;j<n;j++)for(let i=0;i<n;i++){const v=g[j][i]||([[1,0],[-1,0],[0,1],[0,-1]].some(([p,q])=>g[j+q]&&g[j+q][i+p])?K:null);if(v){x.fillStyle=v;x.fillRect(i,j,1,1)}}return c}
// 가위 바위 보 손
const HANDS=((G,D,L,cuff)=>[
  [[6,12,12,7,G],[7,9,4,4,L],[6,6,4,4,L],[5,3,4,4,L],[4,1,4,3,L],[13,9,4,4,G],[14,6,4,4,G],[15,3,4,4,G],[16,1,4,3,G],[17,13,2,6,D],[5,14,8,3,D],[13,13,1,3,K],[16,13,1,2,K],...cuff],
  [[5,8,14,11,G],[5,8,3,6,L],[9,8,3,6,L],[13,8,3,6,L],[17,8,2,6,D],[8,8,1,5,K],[12,8,1,5,K],[16,8,1,5,K],[4,13,9,3,D],[17,14,2,5,D],...cuff],
  [[5,10,14,9,G],[5,2,3,9,L],[9,1,3,10,G],[13,2,3,9,G],[17,4,2,8,D],[7,3,1,7,D],[11,2,1,8,D],[15,3,1,7,D],[1,10,4,3,L],[2,12,4,3,G],[17,12,2,7,D],...cuff]])('#5fae5b','#3f8450','#7cc47a',[[7,19,10,3,'#ff7fa8']]);
const handArt=v=>pixArt(24,HANDS[v]);
// 동전 앞: 금색 따끔이 / 뒤: 은색 꽃
function coinArt(f){const G='#5fae5b',D='#3f8450';const c=document.createElement('canvas');c.width=c.height=32;const x=c.getContext('2d'),p=f?['#8a5f12','#d99a1f','#ffd95a','#fff3bf']:['#4d5678','#8f9bbd','#cdd2e0','#ffffff'];
 for(let j=0;j<32;j++)for(let i=0;i<32;i++){const d=Math.hypot(i-15.5,j-15.5);if(d>15.6)continue;x.fillStyle=d>14.4?K:d>12.6?p[1]:d>11.6?p[0]:p[2];x.fillRect(i,j,1,1)}
 x.fillStyle=p[3];x.fillRect(8,8,2,5);x.fillRect(10,7,3,1);
 const r=(a,b,w,h,q)=>{x.fillStyle=q;x.fillRect(a,b,w,h)};
 if(f){r(13,8,6,12,D);r(9,12,4,2,D);r(9,10,2,3,D);r(19,13,4,2,D);r(21,11,2,3,D);r(14,9,2,10,G);r(14,12,1,2,K);r(17,12,1,2,K);r(15,16,2,1,K);r(14,6,4,2,'#e8697a');r(12,20,8,2,'#b5694a');r(13,22,6,3,'#8f4c36')}
 else{const q='#e8697a';r(13,7,6,5,q);r(13,20,6,5,q);r(7,13,5,6,q);r(20,13,5,6,q);r(10,10,4,4,'#c24a6a');r(18,10,4,4,'#c24a6a');r(10,18,4,4,'#c24a6a');r(18,18,4,4,'#c24a6a');r(12,12,8,8,'#ffd95a');r(14,14,4,4,'#d99a1f')}
 return c}
