"""화면(index.html)을 진짜로 눌러 보며 시험. 폰 없이 규칙과 흐름을 확인"""
import json, os, sys, datetime as dt
from playwright.sync_api import sync_playwright
here = os.path.dirname(os.path.dirname(os.path.abspath(__file__))); url = 'file://' + here + '/src/main/assets/index.html'; out = sys.argv[1] if len(sys.argv) > 1 else '/tmp/shots'
os.makedirs(out, exist_ok=True); bad = []; N = [0]
def ok(n, c, m=''):
    print('통과' if c else '실패', n, m)
    if not c: bad.append(n)
with sync_playwright() as p:
    b = p.chromium.launch(); c = b.new_context(viewport={'width': 390, 'height': 780}, device_scale_factor=1, locale='ko-KR', timezone_id='Asia/Seoul'); g = c.new_page()
    err = []; g.on('pageerror', lambda e: err.append(str(e))); g.on('console', lambda m: err.append(m.text) if m.type == 'error' else None)
    g.clock.install(time=dt.datetime(2026, 12, 30, 1, 0, tzinfo=dt.timezone.utc)); g.goto(url)  # 한국 10시
    def shot(n): N[0] += 1; g.screenshot(path=f'{out}/{N[0]:02}-{n}.png')
    def tap(s): g.locator(s).first.click(); w = g.evaluate('document.documentElement.scrollWidth'); w <= 390 or ok('가로로 안 넘침 ' + s, False, w)
    def T(): return g.locator('#app').inner_text()
    def S(): return json.loads(g.evaluate("localStorage.getItem('comhwal')"))
    def a(x): tap(f'[data-a="{x}"]')
    shot('시험'); ok('첫 화면 2급만', '2급, 어떤 시험?' in T() and '1급' not in T())
    a('next'); shot('날짜'); ok('추천 1월 16일', '1월 16일(토)' in T() and '17일 남음' in T() and '1월 12일(화)까지' in T() and '추천★' in T())
    a('next'); shot('루틴'); a('hour:19'); ok('시간 칠하기', '오후 7:00' in T()); a('hour:16'); a('next'); shot('알람'); a('al:apply:10'); ok('알람 시간', '오전 9:10' in T()); a('next'); shot('잠금규칙'); ok('기준 점수', '50점' in T() and '65점' in T()); a('next'); shot('권한'); a('next')
    shot('홈'); ok('홈', '오늘 할 일' in T() and '0 / 40' in T() and '폰 잠김' not in T())
    # 1회 풀기: 홀수 번째는 맞히고 5의 배수는 틀림
    def ans(right):
        r = g.evaluate("(()=>{const z=JSON.parse(localStorage.getItem('comhwal')).z,q=Q[z.ids[z.i]];return q.a})()"); L = g.locator('.opt span'); t = [L.nth(i).inner_text() for i in range(4)]
        i = t.index(r) if right else (t.index(r) + 1) % 4; g.locator('.opt').nth(i).click(); a('grade'); return i
    a('do:q'); shot('문제')
    seen = set()
    for i in range(12):
        seen.add(ans(i % 5 != 4))
        if i == 0: shot('맞음'); ok('맞음 표시', '정답' in T())
        if i == 4: shot('틀림'); ok('틀림 표시', '내 답' in T() and '오답노트에 넣음' in T())
        a('grade')
    ok('보기 순서 섞임', len(seen) > 1, seen); a('back'); shot('홈2'); ok('진행 바로 움직임', '12 / 40' in T() and '13번째부터' in T(), T()[:200])
    g.clock.set_system_time(dt.datetime(2026, 12, 30, 7, 5, tzinfo=dt.timezone.utc)); g.reload(); shot('잠긴홈'); ok('4시 지나면 잠김', '28개 더 풀면' in T()); a('view:set'); ok('잠긴 동안 설정 못 바꿈', '못 바꿈' in T()); a('back')
    a('do:q'); ok('이어서 풀기', '13 / 40' in T() or '13' in T())
    for i in range(28): ans(i % 5 != 4); a('grade')
    shot('1회결과'); t = T(); ok('1회 결과', '80' in t and '합격' in t, t[:120]); a('home'); ok('40문제 풀면 풀림', '폰 잠김' not in T() and '40 / 40' in T())
    a('do:k'); shot('나온것'); g.locator('summary').first.click(); a('studied')
    n = len(S()['notes']); ok('오답 7개', n == 7, n); a('mode:notes'); shot('오답노트'); ok('내일 나옴', '1일 뒤' in T()); a('back')
    # 간격 반복 1일 → 3일 → 7일
    def day(d): g.clock.set_system_time(dt.datetime(2026, 12, 30, 1, 0, tzinfo=dt.timezone.utc) + dt.timedelta(days=d)); g.reload()
    first = S()['notes']
    day(1); ok('다음 날 할 일에 오답', '오늘 7개' in T(), T()[:200]); shot('다음날'); a('do:r')
    for i in range(7): ans(True); a('grade')
    a('home'); s = S()['notes']; ok('맞히면 3일 뒤', all(v['due'] == '2027-01-03' for v in s.values()), list(s.values())[:1])
    day(4); a('do:r')
    for i in range(7): ans(i > 0); a('grade')
    a('home'); s = S()['notes']; ok('또 맞히면 7일 뒤, 틀리면 1일 뒤', sorted(v['due'] for v in s.values()) == ['2027-01-04'] + ['2027-01-10'] * 6, sorted(v['due'] for v in s.values()))
    day(11); a('do:r')
    while 'grade' in g.content() and S()['z']: ans(True); a('grade')
    a('home'); ok('세 번 맞히면 빠짐', len(S()['notes']) == 1, S()['notes'])
    # 실전 모의고사
    day(12); a('mode:exam'); shot('모의고사'); z = S()['z']; ok('컴퓨터 20 + 엑셀 20, AI 3', len(z['ids']) == 40 == len(set(z['ids'])) and sum(i.startswith('ai-') for i in z['ids']) == 3)
    for i in range(40):
        r = g.evaluate("(()=>{const z=JSON.parse(localStorage.getItem('comhwal')).z;return Q[z.ids[z.i]].a})()") if i == 0 else g.evaluate(f"Q[{json.dumps(z['ids'][i])}].a"); L = g.locator('.opt span'); t = [L.nth(k).inner_text() for k in range(4)]
        if i < 39: g.locator('.opt').nth(t.index(r) if i % 2 else (t.index(r) + 1) % 4).click()
        if i < 39: a('fwd')
    a('submit'); shot('내기'); ok('안 푼 문제 알려 줌', '1문제를 안' in T()); a('finish'); shot('모의결과'); t = T(); ok('47.5점 불합격', '47.5' in t and '불합격' in t and '50점부터' in t, t[:150]); a('home'); shot('점수잠김'); ok('점수로 잠김', '마지막 점수 47.5점, 50점부터' in T())
    g.evaluate("(()=>{const s=JSON.parse(localStorage.getItem('comhwal'));s.exams.push({d:'x',p:'w',s:62.5});localStorage.setItem('comhwal',JSON.stringify(s))})()"); g.reload(); ok('62.5점이면 풀림', '폰 잠김' not in T()); day(14); ok('3일 전에는 65점부터', '65점부터' in T(), T()[:80]); day(17); ok('시험 당일 안 잠김', '폰 잠김' not in T() and '오늘 시험' in T())
    day(1); a('mode:ai'); shot('AI'); ok('AI 20개', '1 / 20' in T()); a('back'); a('mode:twice'); ok('겹친 13개', '1 / 13' in T()); a('back')
    # 함수 20개: 정답 조각을 순서대로 넣기
    a('mode:fn'); shot('함수')
    for i in range(20):
        i = int(g.locator('header .bar span').last.inner_text().split('/')[0]) - 1
        for x in g.evaluate(f'FN[{i}][3]'): g.locator('.chips button').nth(g.locator('.chips button').all_inner_texts().index(x)).click()
        a('fnok'); '맞음' in T() or ok(f'함수 {i+1}', False)
        if i == 1: shot('함수맞음')
        a('fnok')
    ok('함수 20개', all(v == 1 for v in S()['fn'].values()) and len(S()['fn']) == 20); a('back')
    a('view:set'); shot('설정')
    for k in ('ring:apply', 'ring:study', 'ring:eve', 'lock:study', 'lock:score'): a(k); shot(k.replace(':', '')); a('back')
    a('edit:0'); a('kind:p'); a('next'); a('back'); shot('실기홈'); ok('실기', '2월 4일(목)' in T() and '20 / 20' in T(), T()[:150]); a('mode:score'); shot('실기점수'); a('sc:-5'); a('scok'); ok('실기 점수 저장', '55점' in T())
    for w in (320, 720, 1200): g.set_viewport_size({'width': w, 'height': 780}); g.reload(); ok(f'너비 {w}', g.evaluate('document.documentElement.scrollWidth') <= w); shot(f'너비{w}')
    ok('오류 없음', not err, err[:3]); b.close()
print('실패:', bad); sys.exit(bool(bad))
