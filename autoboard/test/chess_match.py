"""새 엔진(3초) vs 지금 엔진(1.5초)을 시간 1/10로 줄여 대결"""
import chess, chess.engine, random, sys
from concurrent.futures import ThreadPoolExecutor
def game(i):
    r=random.Random(i//2); b=chess.Board()
    for _ in range(6): b.push(r.choice(list(b.legal_moves)))
    if b.is_game_over(): return .5
    n=chess.engine.SimpleEngine.popen_uci(sys.argv[1]); o=chess.engine.SimpleEngine.popen_uci(sys.argv[2]); me=i%2==0
    while not b.is_game_over(claim_draw=True) and b.ply()<240:
        x=b.turn==me; b.push((n if x else o).play(b,chess.engine.Limit(time=.3 if x else .15)).move)
    n.quit(); o.quit(); q=b.result(claim_draw=True); return .5 if q in('1/2-1/2','*') else float((q=='1-0')==me)
with ThreadPoolExecutor(3) as p: R=list(p.map(game,range(20)))
print('새 체스', sum(R),'/',len(R),R); sys.exit(sum(R)<12)
