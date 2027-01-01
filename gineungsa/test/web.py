"""화면(index.html)을 진짜로 눌러 보며 시험. 폰 없이 규칙과 흐름을 확인: python3 gineungsa/test/web.py /tmp/shots"""
import json, os, sys, datetime as dt
from playwright.sync_api import sync_playwright
here = os.path.dirname(os.path.dirname(os.path.abspath(__file__))); url = 'file://' + here + '/src/main/assets/index.html'; out = sys.argv[1] if len(sys.argv) > 1 else '/tmp/shots'
os.makedirs(out, exist_ok=True); bad = []; N = [0]
def ok(n, c, m=''):
    print('통과' if c else '실패', n, '' if c else m)
    if not c: bad.append(n)
with sync_playwright() as p:
    b = p.chromium.launch(); c = b.new_context(viewport={'width': 390, 'height': 780}, device_scale_factor=1, locale='ko-KR', timezone_id='Asia/Seoul'); g = c.new_page()
    err = []; g.on('pageerror', lambda e: err.append(str(e))); g.on('console', lambda m: err.append(m.text) if m.type == 'error' else None)
    T0 = dt.datetime(2026, 12, 30, 1, 0, tzinfo=dt.timezone.utc); g.clock.install(time=T0); g.goto(url)  # 한국 10시
    def shot(n): N[0] += 1; g.screenshot(path=f'{out}/{N[0]:02}-{n}.png')
    def wide(s=''): w = g.evaluate('Math.max(document.documentElement.scrollWidth,...[...document.querySelectorAll("main")].map(m=>m.scrollWidth-m.clientWidth+innerWidth))'); w <= g.viewport_size['width'] or ok('가로로 안 넘침 ' + s, False, w)
    def tap(s): g.locator(s).first.click(); wide(s)
    def T(): return g.locator('#app').inner_text()
    def S(): return json.loads(g.evaluate("localStorage.getItem('gineungsa')"))
    def a(x): tap(f'[data-a="{x}"]')
    def day(d, h=0): g.clock.set_system_time(T0 + dt.timedelta(days=d, hours=h)); g.reload()
    # 날짜 직접 정하기
    shot('시험'); ok('첫 화면', '어떤 시험?' in T() and '객관식 60문제' in T()); a('next'); shot('날짜')
    ok('추천 1회 1월 23일', '1월 23일(토)' in T() and '24일 남음' in T() and '추천★' in T() and '1월 5일(화) ~ 1월 8일(금)' in T(), T()[:300])
    ok('시험 기간 5칸', g.locator('.cal .st').count() == 5); a('date:2027-01-20'); ok('다른 날 고르기', '1월 20일(수)' in T() and '1회 필기' in T())
    a('date:2027-01-30'); shot('기간밖'); ok('시험 없는 날도 고름', '1월 30일(토)' in T() and '이날은 시험이 없음' in T() and '1월 19일(화) ~ 1월 23일(토)' in T())
    a('rd:1'); shot('2회'); ok('2회 고르기', '4월 3일(토)' in T() and '3월 18일은 쉼' in T() and '2027년 4월' in T()); a('mon:1'); a('mon:-1'); a('rd:0'); a('date:2027-01-21'); a('next')
    shot('루틴'); a('hour:19'); ok('시간 칠하기', '오후 7:00' in T()); a('hour:16'); ok('SQL 7일 안내', '처음 7일은' in T()); [a('step:wk:-1') for _ in range(7)]; ok('SQL 기간 끄기', '안 함' in T()); a('goal:gw:60'); a('next'); ok('60문제', S()['gw'] == 60); a('back'); a('goal:gw:30'); a('next')
    shot('알람'); ok('접수 알람 두 개', '1월 5일(화)' in T() and '2월 2일(화)' in T() and '오전 10:00' in T(), T()[:300])
    a('ad:apply:1'); a('al:apply:10'); ok('접수 알람 날짜와 시간 바꾸기', '1월 6일(수)' in T() and '오전 10:10' in T()); g.locator('[data-d=apply]').fill('2027-01-07'); ok('달력으로 바로 고르기', '1월 7일(목)' in T())
    g.locator('[data-t=eve]').fill('21:30'); ok('시계로 바로 고르기', '오후 9:30' in T()); a('next'); shot('잠금규칙'); ok('기준 점수', '50점' in T() and '65점' in T()); a('next'); shot('권한'); a('next')
    s = S(); ok('저장', s['date'] == '2027-01-21' and s['apply']['d'] == '2027-01-07' and s['apply2']['d'] == '2027-02-02' and s['ready'], s)
    shot('홈'); ok('홈', '22일 남음' in T() and '0 / 30' in T() and '폰 잠김' not in T() and '필기 접수 1월 7일(목) 오전 10:10' in T(), T()[:300])
    g.locator('main').evaluate('m=>m.scrollTop=9999'); shot('홈아래'); g.locator('main').evaluate('m=>m.scrollTop=0')
    # 같은 회차에서 날짜를 바꾸면 직접 정한 알람은 그대로, 회차를 바꾸면 따라감
    a('view:set'); a('edit:1'); a('date:2027-01-23'); a('next'); ok('같은 회차면 알람 날짜 유지', S()['apply']['d'] == '2027-01-07' and S()['date'] == '2027-01-23')
    a('edit:1'); a('rd:1'); a('next'); ok('회차 바꾸면 알람 날짜도 바뀜', S()['apply']['d'] == '2027-03-15' and S()['apply2']['d'] == '2027-04-26'); a('edit:1'); a('rd:0'); a('next'); ok('다시 1회', S()['apply']['d'] == '2027-01-05'); a('back')
    # 과목 풀기
    def ans(right):
        q = g.evaluate("(()=>{const z=JSON.parse(localStorage.getItem('gineungsa')).z;return Q[z.ids[z.i]]})()")
        if q.get('x'):
            L = g.locator('.opt span'); t = [L.nth(i).evaluate('e=>e.textContent') for i in range(4)]; i = t.index(q['a']) if right else (t.index(q['a']) + 1) % 4; g.locator('.opt').nth(i).click()
        else: i = 0; g.locator('#ans').fill(q['a'].split('|')[0] if right else 'xx'); wide(q['id'])
        a('grade'); mark = g.locator('.num svg').get_attribute('aria-label'); mark == ('맞음' if right else '틀림') or ok('채점 ' + q['id'], False, mark); return i
    a('do:q'); shot('문제'); k_ = [int(x.split('-')[1]) for x in S()['z']['ids']]; ok('과목 문제 섞임', len(set(k_)) == 30 and k_ != sorted(k_) and max(k_) > 30, k_); ok('1과목 30개씩', '1 / 30' in T() and '1과목, 프로그래밍 언어' in T())
    seen = set()
    for i in range(12):
        seen.add(ans(i % 5 != 4))
        if i == 0: shot('맞음')
        if i == 4: shot('틀림'); ok('틀림 표시', '내 답' in T() and '오답노트에 넣음' in T())
        a('grade')
    ok('보기 순서 섞임', len(seen) > 1, seen); a('back'); ok('진행 바로 움직임', '12 / 30' in T() and '18개 남음' in T(), T()[:300])
    day(0, 6.1); shot('잠긴홈'); ok('4시 지나면 잠김', '18개 더 풀면' in T()); a('view:set'); ok('잠긴 동안 설정 못 바꿈', '못 바꿈' in T()); a('back'); a('do:q'); ok('이어서 풀기', '13 / 30' in T())
    for i in range(18):
        ans(i % 5 != 4)
        if i == 3: shot('코드문제')
        a('grade')
    shot('결과'); ok('30문제 결과', '25' in T() and '30문제 중' in T(), T()[:100]); a('home'); ok('30문제 풀면 풀림', '폰 잠김' not in T() and '30 / 30' in T()); a('do:k'); shot('나온것'); tap('summary'); a('studied')
    n = len(S()['notes']); ok('오답 5개', n == 5, n); a('mode:notes'); shot('오답노트'); ok('내일 나옴', '1일 뒤' in T()); a('tab:3'); ok('과목별 오답', '여기에는' in T()); a('back')
    # 간격 반복 1일 → 3일 → 7일
    day(1); ok('다음 날 할 일에 오답', '오늘 5개' in T(), T()[:300]); shot('다음날'); a('do:r')
    for i in range(5): ans(True); a('grade')
    a('home'); s = S()['notes']; ok('맞히면 3일 뒤', all(v['due'] == '2027-01-03' for v in s.values()), s)
    day(4); a('do:r')
    for i in range(5): ans(i > 0); a('grade')
    a('home'); s = S()['notes']; ok('또 맞히면 7일 뒤, 틀리면 1일 뒤', sorted(v['due'] for v in s.values()) == ['2027-01-04'] + ['2027-01-10'] * 4, s)
    day(11); a('do:r')
    while S()['z']: ans(True); a('grade')
    a('home'); ok('세 번 맞히면 빠짐', len(S()['notes']) == 1, S()['notes'])
    day(6); ok('접수 날에는 접수하기', '필기 접수 중, 1월 8일(금)' in T(), T()[:200]); shot('접수중'); a('view:set'); a('edit:3'); shot('접수중알람'); ok('바로 접수 단추', '지금 접수하러 가기' in T()); a('back'); a('back'); day(12); ok('필기 접수가 끝나면 실기 접수', '실기 접수 2월 2일(화)' in T(), T()[:200])
    # 실기 쓰기 문제 전부: 정답으로 다 맞는지
    for sec, num in (('c', 26), ('q', 14), ('t', 14)):
        a('sec:' + sec); shot('쓰기' + sec)
        for i in range(num):
            ans(True)
            if i == 1: shot('쓰기맞음' + sec)
            a('grade')
        a('home')
    ok('쓰기 문제 54개', all(S()['rd'][k] and all(S()['rd'][k].values()) for k in 'cqt'))
    J = "(id,t)=>{const z=JSON.parse(localStorage.getItem('gineungsa'));z.z={title:'t',ids:[id],i:0,pick:{},log:[],g:0,seed:'1',mode:'learn'};localStorage.setItem('gineungsa',JSON.stringify(z))}"
    for id, t, want in (('p-19', '[1,9,2,3]', 1), ('p-2', '131', 0), ('p-12', 'pc', 0), ('p-29', 'group by;', 1), ('p-29', 'groupby', 0), ('p-43', '회귀테스트', 1), ('p-41', 'stub', 1), ('p-39', 'inner join', 1), ('p-21', '85', 0), ('p-2', ' 13  1 ', 1)):
        g.evaluate(f'({J})({json.dumps(id)},{json.dumps(t)})'); g.reload(); g.evaluate("window.jump('x')"); r = g.evaluate("1"); a('sec:c') if False else None
        S_ = S(); S_['z']['round'] = 'c'; S_['z']['mx'] = 1; g.evaluate("t=>localStorage.setItem('gineungsa',t)", json.dumps(S_)); g.reload(); a('sec:c'); g.locator('#ans').fill(t); g.locator('#ans').press('Enter')
        m = g.locator('.num svg').get_attribute('aria-label'); ok(f'답 맞추기 {id} {t!r}', (m == '맞음') == bool(want), m)
        if (id, t) == ('p-2', '131'): shot('띄어쓰기'); ok('띄어쓰기 알려 줌', '띄어쓰기만 다름' in T())
        a('grade'); a('home')
    # 필기 모의고사
    a('mode:exam'); shot('모의고사'); z = S()['z']; ok('모의고사 과목 섞임', len({i[:2] for i in z['ids'][:20]}) > 1); ok('60문제 20 15 10 15', len(set(z['ids'])) == 60 and [sum(i.startswith(f's{k}-') for i in z['ids']) for k in (1, 2, 3, 4)] == [20, 15, 10, 15])
    g.clock.run_for(3000); ok('시계', '59:5' in T(), T()[:40])
    for i in range(60):
        r = g.evaluate(f"Q[{json.dumps(z['ids'][i])}].a"); L = g.locator('.opt span'); t = [L.nth(k).evaluate('e=>e.textContent') for k in range(4)]
        if i < 59: g.locator('.opt').nth(t.index(r) if i % 2 else (t.index(r) + 1) % 4).click(); a('fwd')
    a('submit'); ok('안 푼 문제 알려 줌', '1문제를 안' in T()); a('finish'); shot('모의결과'); t = T(); ok('48.3점 불합격', '48.3' in t and '불합격' in t and '50점부터' in t, t[:150]); a('home'); shot('점수잠김'); ok('점수로 잠김', '마지막 점수 48.3점, 50점부터' in T())
    P = "s=>{const v=JSON.parse(localStorage.getItem('gineungsa'));v.exams.push(s);localStorage.setItem('gineungsa',JSON.stringify(v))}"
    g.evaluate(P, {'d': 'x', 'p': 'w', 's': 63.3}); g.reload(); ok('63.3점이면 풀림', '폰 잠김' not in T()); day(20); ok('4일 전까지는 풀림', '4일 남음' in T() and '폰 잠김' not in T()); day(21); ok('3일 전에는 65점부터', '65점부터' in T(), T()[:120]); day(24); ok('시험 당일 안 잠김', '폰 잠김' not in T() and '오늘 시험' in T()); day(25); ok('끝나면 실기로', '실기로 바꾸기' in T()); shot('필기끝')
    # 실기
    a('edit:0'); a('kind:p'); shot('실기고르기'); a('next'); shot('실기홈'); ok('실기 3월 14일', '3월 14일(일)' in T() and '실기 접수 2월 2일(화)' in T() and '/ 10' in T(), T()[:250]); a('mode:exam'); z = S()['z']; ok('실기 12문제', len(z['ids']) == 12 and '89:' in T() or '90:00' in T())
    for i in range(12):
        r = g.evaluate(f"Q[{json.dumps(z['ids'][i])}].a").split('|')[0]
        if i < 8: g.locator('#ans').fill(r)
        if i == 0: g.locator('#ans').press('Enter')
        elif i < 11: a('fwd')
    shot('실기모의'); a('submit'); a('finish'); shot('실기결과'); ok('실기 66.7점 합격', '66.7' in T() and '합격' in T() and '불합격' not in T(), T()[:80]); a('home')
    a('view:set'); shot('설정')
    for k in ('ring:apply', 'ring:apply2', 'ring:study', 'ring:eve', 'lock:study', 'lock:score'): a(k); shot(k.replace(':', '')); wide(k); a('back')
    a('back')
    for w in (320, 360, 720, 1200): g.set_viewport_size({'width': w, 'height': 780}); g.reload(); wide(f'너비{w}'); shot(f'너비{w}')
    g.set_viewport_size({'width': 320, 'height': 640}); a('view:set')
    for k in range(5): a(f'edit:{k}'); shot(f'좁은{k}'); a('back')
    # SQL 7일 과정: 새로 시작한 폰
    g.set_viewport_size({'width': 390, 'height': 780}); g.clock.set_system_time(T0); g.evaluate('localStorage.clear()'); g.reload()
    for _ in range(6): a('next')
    shot('SQL홈'); ok('SQL 1일차', 'SQL 1일차' in T() and '0 / 8' in T() and '0 / 16' in T() and '1월 6일(수)부터' in T(), T()[:400]); g.locator('main').evaluate('m=>m.scrollTop=9999'); shot('SQL홈아래')
    for d in range(1, 8):
        day(d - 1); ok(f'{d}일차 시작', f'SQL {d}일차' in T() and '0 / 8' in T(), T()[:200])
        if d == 2: ok('어제 틀린 것이 할 일에', '오답 다시 풀기' in T() and '오늘 2개' in T(), T()[:300])
        a('do:t')
        for i in range(8):
            if d == 1 and i < 3 or i == 7: shot(f'용어{d}-{i+1}')
            if d == 1 and i == 3: a('back'); ok('용어 진행 바로 움직임', '3 / 8' in T(), T()[:200]); a('do:t'); ok('용어 이어서', '4 / 8' in T())
            wide(f'용어{d}-{i}'); a('tnext')
        if d == 1: a('back'); ok('용어 끝나면 문제', '8 / 8' in T() and '0 / 16' in T()); day(0, 6.1); ok('SQL 덜 하면 잠김', '16개 더 풀면' in T(), T()[:200]); shot('SQL잠김'); a('do:e')
        L_ = S()['z']['ids']; k_ = [int(x.split('-')[1]) for x in L_]; ok(f'{d}일차 문제 섞임', sorted(k_) == list(range(1, 17)) and k_ != sorted(k_) and min(k_[:8]) < 9 and max(k_[:8]) > 8, k_)
        for i in range(16):
            if d in (1, 7) and i in (0, 8, 9): shot(f'SQL문제{d}-{i+1}')
            wide(f'SQL문제{d}-{i}'); q = g.evaluate("(()=>{const z=JSON.parse(localStorage.getItem('gineungsa')).z;return Q[z.ids[z.i]]})()"); int(q['id'].split('-')[1]) <= 8 and 'c' in q and ok('용어 문제에 답이 보임', False)
            ans(not (d == 1 and i in (2, 9)))
            if d == 1 and i in (2, 9): shot(f'SQL채점{i}')
            a('grade')
        ok(f'{d}일차 결과', '16문제 중' in T()); a('home'); ok(f'{d}일차 끝, 안 잠김', '폰 잠김' not in T() and '8 / 8' in T() and '16 / 16' in T() and S()['sq']['n'] == d, T()[:200])
        if d == 1: shot('SQL끝'); a('do:t'); ok('끝낸 날 용어 다시', '1 / 8' in T() and 'SQL 1일차' in T()); a('back'); day(0, 8); ok('다시 열어도 끝난 채', '폰 잠김' not in T())
        if d == 7: a('do:t'); a('back'); a('do:e'); ok('마지막 날 다시 풀기', '1 / 16' in T()); a('back')
    day(7); shot('SQL뒤'); ok('8일차부터 문제 풀이', '0 / 30' in T() and '1과목 프로그래밍 언어' in T() and 'SQL 8' not in T(), T()[:300]); day(7, 6.1); ok('8일차는 30문제 잠금', '30개 더 풀면' in T())
    # 하루 빼먹으면 이어짐, 미리 하기
    g.evaluate('localStorage.clear()'); g.clock.set_system_time(T0); g.reload()
    for _ in range(6): a('next')
    a('do:t'); [a('tnext') for _ in range(5)]; day(3); ok('빼먹어도 하던 데부터', '5 / 8' in T() and 'SQL 1일차' in T() and '1월 9일(토)부터' in T(), T()[:900]); a('do:t'); [a('tnext') for _ in range(3)]
    for i in range(16): ans(True); a('grade')
    a('home'); a('les:1'); a('tnext'); a('back'); ok('내일 것 미리 하기', S()['sq'] == {'n': 1, 't': 1, 'e': 0, 'last': '2027-01-02'} and '이어서' in T(), S()['sq'])
    a('view:set'); a('edit:2'); shot('SQL루틴'); [a('step:wk:-1') for _ in range(6)]; a('next'); a('back'); day(4); ok('1일로 줄이면 다음 날 문제 풀이', '/ 30' in T()); a('view:set'); a('ring:study'); shot('공부알람'); a('back')
    # 기출: 오른쪽 위 버튼 → 필기/실기 → 매번 다르게 섞임
    g.evaluate('localStorage.clear()'); g.clock.set_system_time(T0); g.reload()
    for _ in range(6): a('next')
    bx = g.locator('[data-a="view:gi"]').bounding_box(); ok('기출 버튼이 오른쪽 위', bx['x'] + bx['width'] > 360 and bx['y'] < 60, bx); a('view:gi'); shot('기출고르기'); ok('고르는 화면', '필기' in T() and '실기' in T() and '250개 중 0개' in T() and '40개 중 0개' in T() and '60문제' in T() and '12문제' in T(), T())
    sets = []
    for r in range(4):
        a('gk:w'); z = S()['z']; ids = z['ids']; G = [str(g.evaluate(f"Q['{x}'].s")) for x in ids]; sets.append(ids)
        r < 1 and shot('기출필기'); ok(f'필기 {r+1}번째 60문제', len(set(ids)) == 60 and [G.count(k) for k in '1234'] == [20, 15, 10, 15] and all(x != y for x, y in zip(G, G[1:])) and sum(x[:2] == 'gw' for x in ids) >= 16, G)
        for i in range(60): ans(not (r == 0 and i in (3, 11))); a('grade')
        if r == 0: miss = [ids[3], ids[11]]; shot('기출결과'); ok('기출 결과', '한 번 더' in T() and '틀린 것 다시' in T() and '96.7점' in T() and 'SQL 활용' in T())
    ok('안 푼 것부터 나옴', len(set(sets[0]) & set(sets[1])) <= 12 and len(set(sum(sets, []))) >= 150, [len(set(sets[0]) & set(sets[1])), len(set(sum(sets, [])))]); ok('순서가 매번 다름', len({tuple(x) for x in sets}) == 4)
    ok('틀린 것이 다시 나옴', any(any(m in x for x in sets[1:4]) for m in miss), [[m in x for x in sets] for m in miss]); a('home'); a('view:gi'); ok('푼 개수', '250개 중' in T() and '250개 중 0개' not in T()); shot('기출고르기2')
    a('gk:p'); ids = S()['z']['ids']; G = [g.evaluate(f"Q['{x}'].gi") for x in ids]; ok('실기 12문제', [G.count(k) for k in ('py', 'ja', 'sq', 'ux')] == [4, 3, 3, 2], G); shot('기출실기')
    for i in range(5): ans(True); a('grade')
    a('back'); ok('이어서', '6 / 12 이어서' in T(), T()); a('gk:p')
    for i in range(7): ans(i > 0); a('grade')
    shot('기출실기결과'); [(a('gk:p'), [(ans(True), a('grade')) for _ in range(12)]) for _ in range(6)]; a('home'); a('view:gi'); ok('실기 40개 다 나옴', '40개 중 40개' in T() or '40개 중 39개' in T(), T()); a('back')
    ok('SQL 기간 진행에는 안 섞임', S()['sq']['e'] == 0 and '0 / 16' in T()); a('mode:notes'); ok('기출 오답은 보통 오답노트에 안 섞임', len(S()['notes']) == 0, S()['notes']); a('back')
    for id, t, want in (('gp-39', 'GREP', 0), ('gp-39', 'grep', 1), ('gp-40', '-rf', 1), ('gp-5', '3번째 줄', 1), ('gp-29', '바다,이슬', 1), ('gp-33', '/home/kim/photo/a.png', 1)):
        S_ = S(); S_['z'] = dict(title='t', ids=[id], i=0, pick={}, log=[], g=0, seed='1', mode='learn', gk='p'); g.evaluate("t=>localStorage.setItem('gineungsa',t)", json.dumps(S_)); g.reload(); a('view:gi'); a('gk:p'); shot('실기' + id); g.locator('#ans').fill(t); g.locator('#ans').press('Enter'); m = g.locator('.num svg').get_attribute('aria-label'); ok(f'답 맞추기 {id} {t!r}', (m == '맞음') == bool(want), m); a('grade'); a('home')
    for w in (320, 360): g.set_viewport_size({'width': w, 'height': 700}); g.reload(); wide(f'기출 홈 {w}'); shot(f'기출홈{w}'); a('view:gi'); shot(f'기출{w}'); a('back')
    g.set_viewport_size({'width': 390, 'height': 780}); g.clock.set_system_time(T0 + dt.timedelta(hours=7)); g.reload(); a('view:gi'); ok('SQL 기간 안내', 'SQL을 끝내야' in T()); shot('기출잠김')
    # 기출 오답노트: 따로 모이고, 눌러서 바로 풀고, 두 번 맞히면 빠짐
    g.evaluate('localStorage.clear()'); g.clock.set_system_time(T0); g.reload()
    for _ in range(6): a('next')
    a('view:gi'); ok('기출 오답 0개', '기출 오답노트' in T() and '0개' in T()); a('gk:w'); w0 = S()['z']['ids'][:6]
    for i in range(6): ans(i % 2 == 0); i == 1 and ok('기출 오답 글', '기출 오답노트에 넣음' in T()); a('grade')
    a('back'); a('gk:p')
    for i in range(12): ans(i > 2); a('grade')
    shot('기출실기틀림'); ok('결과에서 오답노트로', '기출 오답노트에 넣음, 보러 가기' in T()); a('view:gnote'); shot('기출오답'); s = S(); ok('따로 모임', len(s['gn']) == 6 and len(s['notes']) == 0 and '필기 3' in T() and '실기 3' in T(), s['gn']); wide('기출오답')
    a('gtab:p'); shot('기출오답실기'); wide('기출오답실기'); a('gtab:w'); x = w0[1]; a('g1:' + x); ok('그 문제만 바로', S()['z']['ids'] == [x] and '정답' not in T()); ans(True); shot('기출오답맞음'); ok('한 번 더', '한 번 더 맞히면' in T()); a('grade'); ok('목록으로', '필기 3' in T() and '한 번 더' in T()); a('g1:' + x); ans(True); ok('빠짐', '오답노트에서 빠짐' in T()); a('grade'); ok('두 번 맞히면 빠짐', '필기 2' in T() and x not in S()['gn'])
    a('g1:' + w0[3]); ans(False); a('grade'); ok('또 틀리면 그대로', S()['gn'][w0[3]]['n'] == 2 and '2번 틀림' in T()); a('gall:w'); ok('섞어서 풀기', len(S()['z']['ids']) == 2); [(ans(True), a('grade')) for _ in range(2)]; a('home')
    a('view:gi'); ok('풀던 기출은 그대로 이어짐', '7 / 60 이어서' in T(), T()); a('gk:w'); ok('이어서 7번', '7 / 60' in T() and S()['z']['ids'][:6] == w0); a('back')
    # 예전 버전에서 넘어올 때: 마지막에 틀린 기출만 옮겨짐
    o = S(); o.pop('gn'); o.pop('keep'); o.pop('pp'); o['z'] = None; o['gh'] = {'gw-1': {'ok': 0, 't': 1}, 'gw-2': {'ok': 1, 't': 2}, 's1-3': {'ok': 0, 't': 3}}; o['notes'] = {'gw-1': {'s': 0, 'due': '2026-12-31', 'n': 1}, 's1-3': {'s': 0, 'due': '2026-12-31', 'n': 1}, 's2-4': {'s': 0, 'due': '2026-12-31', 'n': 1}}
    g.evaluate("t=>localStorage.setItem('gineungsa',t)", json.dumps(o)); g.reload(); a('view:gi'); a('view:gnote'); ok('예전 기출 오답 옮김', '필기 2' in T(), T()[:60]); a('g1:gw-1'); ok('예전 것 정리', sorted(S()['gn']) == ['gw-1', 's1-3'] and list(S()['notes']) == ['s2-4'], S()['notes']); a('back'); a('back'); a('back')
    # 내일로 미루기: SQL 기간
    def fresh():
        g.evaluate('localStorage.clear()'); g.clock.set_system_time(T0); g.reload()
        for _ in range(2): a('next')
    fresh(); [a('next') for _ in range(4)]; a('do:t'); [a('tnext') for _ in range(8)]; [(ans(True), a('grade')) for _ in range(2)]; a('back'); day(0, 7); shot('미루기버튼'); ok('미루기 버튼', '14개 더 풀면' in T() and g.locator('[data-a="view:put"]').count() == 1)
    a('view:put'); shot('미루기'); ok('14 + 24 = 38', '남은 14개' in T() and '내일은 38개' in T(), T()); a('back'); ok('아직 잠김', '폰 잠김' in T()); a('view:put'); a('putgo'); shot('미룬홈'); ok('미루면 풀림', '폰 잠김' not in T() and '남은 14개는 내일로 미룸' in T()); a('unput'); ok('취소하면 다시 잠김', '폰 잠김' in T()); a('view:put'); a('putgo')
    a('do:e'); ans(True); a('grade'); a('back'); ok('미룬 뒤 더 풀면 줄어듦', '남은 13개는' in T() and S()['pp']['c'] == 13); day(1, 7); shot('미룬다음날'); ok('다음 날 37개', '37개 더 풀면' in T() and '어제 미룬 13개를 더해 37개, 지금 0개' in T() and 'SQL 1일차' in T() and '또 못 미룬다' in T() and g.locator('[data-a="view:put"]').count() == 0, T()[:400])
    ok('날짜 안 밀림', '문제 풀이는 1월 6일' in T(), T()[-400:]); a('do:e'); [(ans(True), a('grade')) for _ in range(13)]; a('home'); ok('어제 것 끝나면 오늘 것', 'SQL 2일차' in T() and '24개 더 풀면' in T() and '지금 13개' in T() and '0 / 8' in T(), T()[:400]); shot('미룬다음날2')
    a('do:t'); [a('tnext') for _ in range(8)]; [(ans(True), a('grade')) for _ in range(16)]; a('home'); ok('둘 다 끝나면 풀림', '폰 잠김' not in T() and '8 / 8' in T() and S()['sq']['n'] == 2, T()[:300]); day(2, 7); ok('그다음 날은 보통 날, 다시 미룰 수 있음', '24개 더 풀면' in T() and 'SQL 3일차' in T() and g.locator('[data-a="view:put"]').count() == 1, T()[:300])
    # 마지막 SQL 날을 미루면 다음 날 SQL 남은 것 + 문제 30개
    o = S(); o['sq'] = {'n': 6, 't': 8, 'e': 2, 'last': '2027-01-04'}; o['rd'] = {'L7': {'L7-1': 1, 'L7-2': 1}}; o['pp'] = {}; g.evaluate("t=>localStorage.setItem('gineungsa',t)", json.dumps(o)); day(6, 7); a('view:put'); ok('마지막 SQL 날', '내일은 44개' in T(), T()); a('putgo'); day(7, 7); ok('SQL 먼저', 'SQL 7일차' in T() and '44개 더 풀면' in T(), T()[:300])
    a('do:e'); [(ans(True), a('grade')) for _ in range(14)]; a('home'); ok('이어서 문제 30개', '14 / 44' in T() and '30개 더 풀면' in T() and 'SQL 7' not in T(), T()[:300]); a('do:q'); [(ans(True), a('grade')) for _ in range(30)]; a('home'); ok('다 하면 풀림', '폰 잠김' not in T() and '44 / 44' in T(), T()[:300])
    # 문제 풀이 기간: 30개 중 10개 → 50개
    fresh(); [a('step:wk:-1') for _ in range(7)]; [a('next') for _ in range(4)]; a('do:q'); [(ans(True), a('grade')) for _ in range(10)]; a('back'); a('view:put'); ok('20 + 30 = 50', '내일은 50개' in T()); a('putgo'); day(1, 7); ok('다음 날 50개', '0 / 50' in T() and '50개 더 풀면' in T()); a('view:set'); ok('설정은 잠김', '못 바꿈' in T()); a('back'); a('do:q'); ans(True); a('grade'); a('back'); ok('바로 움직임', '1 / 50' in T()); day(2, 7); ok('이틀 뒤는 30개', '0 / 30' in T())
    day(23, 7); ok('시험 전날은 못 미룸', '1일 남음' in T() and g.locator('[data-a="view:put"]').count() == 0, T()[:100])
    g.set_viewport_size({'width': 320, 'height': 640}); day(1, 7); shot('미룬320'); wide('미룬320'); a('view:gi'); shot('기출320'); a('view:gnote'); shot('오답320'); a('back'); a('back'); day(2, 7); a('view:put'); shot('미루기320')
    ok('오류 없음', not err, err[:3]); b.close()
print('실패:', bad); sys.exit(bool(bad))
