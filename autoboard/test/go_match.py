"""무적(18블록 30초) vs 최강(10블록 8초). 시간 1/4"""
import subprocess, sys, re
exe,new,old,n,i=sys.argv[1],sys.argv[2],sys.argv[3],int(sys.argv[4]),int(sys.argv[5])
open('m.cfg','w').write("""logAllGTPCommunication=false
logSearchInfo=false
logToStderr=false
rules=japanese
allowResignation=true
resignThreshold=-0.97
resignConsecTurns=5
maxVisits=1000000
maxTime=5
ponderingEnabled=false
lagBuffer=0.1
numSearchThreads=4
numNNServerThreadsPerModel=1
numEigenThreadsPerModel=4
""")
class E:
    def __init__(s,net,t): s.p=subprocess.Popen([exe,'gtp','-model',net,'-config','m.cfg'],stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True); s.c('name'); s.c(f'boardsize {n}'); s.c('komi 6.5'); s.c(f'kata-set-param maxTime {t}')
    def c(s,x):
        s.p.stdin.write(x+'\n'); s.p.stdin.flush(); o=[]; on=False
        while True:
            l=s.p.stdout.readline()
            if not l: raise SystemExit('엔진 꺼짐 '+x)
            l=l.rstrip()
            if not on:
                if l[:1] in '=?' and l: on=True; o.append(l)
                continue
            if not l: return '\n'.join(o)[1:].strip()
            o.append(l)
A=E(new,7.5); B=E(old,2); B.c('kata-set-param maxVisits 3000'); me='bw'[i%2]
# 판마다 다르게: 첫 두 수
L=['D4','Q16','D16','Q4','C4','R16'] if n==19 else ['E5','D5','F6','C3','G7','E3']
hist=[('b',L[i//2]),('w',L[(i//2+1+i%2)%6])]
for e in (A,B):
    for c,m in hist: e.c(f'play {c} {m}')
c='b'; ps=0; win=None
for k in range(n*n*2):
    e,o=(A,B) if c==me else (B,A); m=e.c('genmove '+c).lower()
    if m=='resign': win=o is A; break
    o.c(f'play {c} {m}'); ps=ps+1 if m=='pass' else 0; c='w' if c=='b' else 'b'
    if ps==2: break
if win is None: s=A.c('final_score').lower(); print('집', s); win=s.startswith(me)
v=A.c('kata-search_analyze b 100000'); print('방문 수', re.findall(r'info move \S+ visits (\d+)',v)[:5])
print(f'결과 {n}줄 {i}판 무적({me}) {"승" if win else "패"} {k}수')
