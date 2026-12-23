// node boardgame/test/rules.test.js
const fs=require('fs'),p=__dirname+'/../src/main/assets/www/';for(const f of['rules.js','engine.js'])(0,eval)(fs.readFileSync(p+f,'utf8'));
const{Chess:C,Go:O,Omok:M}=Rules,as=require('assert');
const perft=(s,d)=>d?C.moves(s).reduce((a,m)=>a+perft(C.make(s,m),d-1),0):1;
as.equal(perft(C.parse(C.START),3),8902);
as.equal(perft(C.parse('r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1'),2),2039);
as.equal(perft(C.parse('r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1'),3),97862);
as.equal(perft(C.parse('8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1'),4),43238);
as.equal(perft(C.parse('r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1'),3),9467);
as.equal(C.fen(C.parse(C.START)),C.START);
let s=C.parse('rnbqkbnr/pppp1ppp/8/4p3/6P1/5P2/PPPPP2P/RNBQKBNR b KQkq - 0 2');as.equal(Engine.think({game:'chess',fen:C.fen(s),level:1}).move,'d8h4');
as.equal(C.over(C.make(s,C.from('d8h4'))).why,'체크메이트');
// 바둑: 패
let g=O.init(9);for(const[x,y]of[[1,0],[2,0],[0,1],[3,1],[1,2],[2,2],[2,1]])g=O.play(g,y*9+x);// 흑이 (2,1), 백이 (1,1)로 따냄
g=O.play(g,1*9+1);as.equal(g.cap[2],1);as.equal(O.play(g,1*9+2),null);as.ok(O.play(g,40));
g=O.init(9);for(const m of[1,80,9])g=O.play(g,m);as.equal(O.play(g,0),null);// 자살수
// 집 계산
g=O.init(9);for(let y=0;y<9;y++){g=O.play(g,y*9+3);g=O.play(g,y*9+5);}let r=O.score(g,[]);as.equal(r.b,27);as.equal(r.w,27+6.5);
// 오목 3·3
let b=new Uint8Array(225),at=(x,y)=>y*15+x;b[at(6,7)]=b[at(5,7)]=b[at(7,6)]=b[at(7,5)]=1;as.ok(M.double3(b,at(7,7),1));b[at(4,7)]=2;as.ok(!M.double3(b,at(7,7),1));
// 열린 3을 막는지, 4를 완성하는지
let mv=[at(7,7),at(0,0),at(8,7),at(14,0),at(9,7)];let k=Engine.think({game:'omok',moves:mv,level:2,ban:true});as.ok([at(6,7),at(10,7),at(5,7),at(11,7)].includes(k.move),k.move);
mv=[at(7,7),at(0,0),at(8,7),at(14,0),at(9,7),at(0,14),at(10,7),at(6,7)];as.equal(Engine.think({game:'omok',moves:mv,level:2}).move,at(11,7));
// 강함끼리: 최강이 쉬움을 이기는지
let w=0;for(let n=0;n<4;n++){const m=[],bd=new Uint8Array(225);for(;m.length<225;){const l=m.length%2===n%2?2:0,i=Engine.think({game:'omok',moves:m,level:l,ban:true}).move;as.ok(!bd[i]);bd[i]=1+m.length%2;m.push(i);if(M.five(bd,i)){if(l)w++;break;}}}console.log('오목 최강 승',w,'/ 4');as.ok(w>=3);
let t=Date.now(),z=Engine.think({game:'go',n:9,moves:[40],level:1});as.ok(z.move>=0);console.log('바둑',z);console.log('통과');
