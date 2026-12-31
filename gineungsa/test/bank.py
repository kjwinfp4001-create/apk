"""문제 은행 검사: 코드와 SQL 문제를 진짜로 돌려서 정답이 맞는지, 보기가 겹치지 않는지 확인. python3 gineungsa/test/bank.py (gcc, java, node 필요)"""
import json, os, re, sqlite3, subprocess, sys, tempfile
A = os.path.dirname(os.path.dirname(os.path.abspath(__file__))) + '/src/main/assets/'
src = ''.join(open(A + f, encoding='utf8').read() + '\n' for f in ('q.js', 'sql.js', 'g.js'))
Q = json.loads(subprocess.run(['node', '-e', src.replace("typeof module !== 'undefined'", 'false') + ';console.log(JSON.stringify(Q))'], capture_output=True, text=True, check=True).stdout)
bad, ran, seen = [], 0, {}
def sh(*a, **k): return subprocess.run(a, capture_output=True, text=True, timeout=60, **k)
def table(c, n, t):
    h, *r = [x.split(',') for x in t.split('|')]; c.execute(f'create table {n}({",".join(h)})')
    for x in r: c.execute(f'insert into {n} values({",".join("?" * len(x))})', [None if v == 'NULL' else int(v) if v.isdigit() else v for v in x])
for i, q in Q.items():
    if q.get('x') and len({q['a'], *q['x']}) != 4: bad.append((i, '보기 중복'))
    key = (q['q'], q.get('c'), 'x' in q); seen.setdefault(key, []).append(i)
    c, l, a = q.get('c'), q.get('l'), q['a'].split('|')[0]
    if not c or i[0] == 'L': continue
    want = str(q['f']) if 'f' in q else a; full = re.sub(r'\( {4}\)', lambda m: a, c)
    with tempfile.TemporaryDirectory() as d:
        if 'e' in q:
            try: compile(c, 'x', 'exec'); out = '오류 없음'
            except SyntaxError as e: out = str(e.lineno)
        elif l == 'Python': out = sh('python3', '-c', full).stdout.strip()
        elif l == 'Java':
            open(d + '/Main.java', 'w').write(full if 'class Main' in full else 'public class Main { public static void main(String[] args) {\n' + full + '\n} }'); r = sh('javac', '-d', d, d + '/Main.java'); out = sh('java', '-cp', d, 'Main').stdout.strip() or r.stderr
        elif l == 'C':
            open(d + '/a.c', 'w').write(full if 'main' in full else '#include <stdio.h>\n#include <string.h>\nint main() {\n' + full + '\nreturn 0; }'); sh('gcc', '-w', '-o', d + '/a', d + '/a.c'); out = sh(d + '/a').stdout.strip()
        elif l == 'JavaScript': out = sh('node', '-e', full).stdout.strip()
        elif l == 'SQL' and q.get('t'):
            k = sqlite3.connect(':memory:'); [table(k, *t) for t in ([['학생', q['t']]] if isinstance(q['t'], str) else q['t'])]
            r = k.execute(full); rows = r.fetchall() if r.description else r.rowcount
            f = lambda v: 'NULL' if v is None else str(int(v)) if isinstance(v, float) and v == int(v) else str(v)
            if 'f' in q: out = str(len(rows))
            elif not r.description: out = f'{rows}명'
            elif re.fullmatch(r'\d+(줄|개)', a): out = f'{len(rows)}{a[-1]}'
            else: out = ', '.join(f(x[0]) for x in rows)
        else: continue
    ran += 1
    if out != want: bad.append((i, '정답', want, '실제', out))
for k, v in seen.items():
    if len(v) > 1: bad.append((v, '똑같은 문제', k[0]))
long = [(i, x) for i, q in Q.items() for x in (q.get('c') or '').split('\n') if sum(1.67 if ch > '~' else 1 for ch in x) > 45]
print('문제', len(Q), '돌려 본 코드', ran, '긴 줄', long); print('이상:', *bad, sep='\n'); sys.exit(bool(bad))
