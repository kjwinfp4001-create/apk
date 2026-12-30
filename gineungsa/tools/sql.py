"""SQL 7일 과정 만들기: python3 gineungsa/tools/sql.py → src/main/assets/sql.js
예시 결과는 손으로 쓰지 않고 진짜 데이터베이스(sqlite)로 돌려서 넣고, 문제의 정답도 돌려서 확인한다."""
import json, os, sqlite3, sys
H = ['학번', '이름', '학과', '점수']
ST = [(1, '가온', '컴퓨터', 90), (2, '나래', '디자인', 75), (3, '다온', '컴퓨터', 60), (4, '라온', '경영', 85), (5, '마루', '디자인', None)]
SU = [(1, 'SQL'), (1, '파이썬'), (3, 'SQL'), (4, '자바')]
def db():
    c = sqlite3.connect(':memory:'); c.execute('create table 학생(학번 int primary key, 이름 text, 학과 text, 점수 int)'); c.execute('create table 수강(학번 int, 과목 text)')
    c.executemany('insert into 학생 values(?,?,?,?)', ST); c.executemany('insert into 수강 values(?,?)', SU); return c
f = lambda v: 'NULL' if v is None else str(int(v)) if isinstance(v, float) and v == int(v) else str(v)
def run(s, after=None):
    c = db(); r = c.execute(s); 
    if after: r = c.execute(after)
    return [d[0] for d in r.description], [[f(v) for v in x] for x in r.fetchall()]
csv = lambda h, r: '|'.join(','.join(x) for x in [h] + r)

# 날마다: (제목, 용어 8개 [말, 읽기, 뜻, 예시, 예시를 읽는 법], 예시 문제 8개 [문제, 정답, 오답 3개, 외울 것, 설명, {c: 코드, v: 확인 방법, t: 보여 줄 표}])
# v: col 첫 열을 쉼표로 / n줄 줄 수 / one 값 하나 / (단위, 뒤에 돌릴 문장)
DAYS = [
('표 읽기', [
 ['테이블', 'Table, 표', '데이터를 가로줄과 세로줄로 모아 둔 것', 'SELECT * FROM 학생;', '학생 표를 전부 보여 줘'],
 ['튜플', 'Tuple, 행', '표의 가로 한 줄', 'SELECT * FROM 학생\nWHERE 학번 = 1;', '학번이 1인 한 줄을 보여 줘'],
 ['속성', 'Attribute, 열', '표의 세로 한 줄', 'SELECT 이름 FROM 학생;', '이름 열만 보여 줘'],
 ['기본키', 'Primary Key', '한 줄 한 줄을 구별하는 열. 겹치거나 비면 안 됨', 'SELECT 학번 FROM 학생;', '학번은 사람마다 달라서 기본키가 된다'],
 ['외래키', 'Foreign Key', '다른 표의 기본키를 가리키는 열', 'SELECT * FROM 수강;', '수강 표의 학번이 학생 표의 학번을 가리킨다'],
 ['NULL', '널', '값이 아직 없다는 표시. 0과 다름', 'SELECT 이름, 점수 FROM 학생\nWHERE 점수 IS NULL;', '점수가 아직 없는 사람을 보여 줘'],
 ['SQL', '에스큐엘', '데이터베이스에 일을 시키는 언어', 'SELECT 이름, 학과 FROM 학생;', '학생 표에서 이름과 학과를 보여 줘'],
 ['쿼리', 'Query, 질의', '데이터베이스에 보내는 요청 한 문장', "SELECT 이름 FROM 학생\nWHERE 학과 = '경영';", '경영과 학생의 이름을 물어보는 쿼리'],
], [
 ['이 표의 튜플(행)은 몇 개일까?', '5개', ['4개', '6개', '20개'], '튜플 = 가로 한 줄', '맨 위 제목 줄은 세지 않는다.', {'t': 1}],
 ['이 표의 속성(열)은 몇 개일까?', '4개', ['5개', '3개', '20개'], '속성 = 세로 한 줄', '학번, 이름, 학과, 점수.', {'t': 1}],
 ['학생 표의 기본키로 알맞은 열은?', '학번', ['이름', '학과', '점수'], '기본키 = 겹침 X, 빈칸 X', '이름은 같은 사람이 있을 수 있고, 점수에는 NULL이 있다.', {'t': 1}],
 ['수강 표에서 학생 표를 가리키는 외래키는?', '학번', ['과목', '이름', '점수'], '외래키 = 남의 기본키', '수강 표의 학번을 보면 누가 듣는지 학생 표에서 찾을 수 있다.', {'t': 2}],
 ['점수가 NULL인 학생은?', '마루', ['가온', '나래', '다온'], 'NULL = 아직 없음', '0점이라는 뜻이 아니다.', {'t': 1}],
 ['몇 줄이 나올까?', '5줄', ['4줄', '1줄', '20줄'], '조건이 없으면 전부', '학생 5명이 모두 나온다.', {'c': 'SELECT * FROM 학생;', 'v': 'n줄', 't': 1}],
 ["학생 표에 (3, '바다', '경영', 70)을 넣을 수 없는 까닭은?", '학번 3이 이미 있어서', ['경영과 학생이 이미 있어서', '점수가 70점이라서', '이름이 두 글자라서'], '기본키는 겹치면 X', '학번을 6으로 바꾸면 들어간다.', {'t': 1}],
 ['SQL 문장 끝에 붙이는 기호는?', '세미콜론( ; )', ['마침표( . )', '쉼표( , )', '콜론( : )'], 'SQL 끝 = 세미콜론', '여기까지가 한 문장이라는 표시다.', {}],
]),
('SELECT로 꺼내기', [
 ['SELECT', '셀렉트', '보고 싶은 열을 고른다', 'SELECT 이름, 점수 FROM 학생;', '이름과 점수를 보여 줘'],
 ['FROM', '프럼', '어느 표에서 가져올지 정한다', 'SELECT 과목 FROM 수강;', '수강 표에서 과목을 가져와 줘'],
 ['*', '별표', '모든 열', 'SELECT * FROM 수강;', '수강 표의 모든 열을 보여 줘'],
 ['WHERE', '웨어', '조건에 맞는 줄만 고른다', "SELECT 이름 FROM 학생\nWHERE 학과 = '디자인';", '디자인과인 사람만 보여 줘'],
 ['AND', '앤드', '두 조건이 모두 맞아야 함', "SELECT 이름 FROM 학생\nWHERE 학과 = '컴퓨터'\nAND 점수 >= 80;", '컴퓨터과이면서 80점 이상인 사람'],
 ['OR', '오어', '두 조건 가운데 하나만 맞아도 됨', "SELECT 이름 FROM 학생\nWHERE 학과 = '경영'\nOR 학과 = '디자인';", '경영과이거나 디자인과인 사람'],
 ['DISTINCT', '디스팅트', '겹치는 값은 한 번만 보여 준다', 'SELECT DISTINCT 학과 FROM 학생;', '어떤 학과가 있는지 한 번씩만 보여 줘'],
 ['AS', '애즈', '열에 다른 이름을 붙인다', 'SELECT 이름 AS 학생이름\nFROM 학생;', '이름 열의 제목을 학생이름으로 바꿔서 보여 줘'],
], [
 ['나오는 이름은?', '가온, 다온', ['가온', '나래, 마루', '다온, 라온'], 'WHERE = 줄 고르기', '학과가 컴퓨터인 줄은 둘이다.', {'c': "SELECT 이름 FROM 학생\nWHERE 학과 = '컴퓨터';", 'v': 'col', 't': 1}],
 ['나오는 이름은?', '가온, 라온', ['가온', '가온, 나래, 라온', '가온, 라온, 마루'], '>= 는 같거나 크다', 'NULL인 마루는 어떤 비교에도 걸리지 않는다.', {'c': 'SELECT 이름 FROM 학생\nWHERE 점수 >= 80;', 'v': 'col', 't': 1}],
 ['나오는 이름은?', '나래', ['나래, 마루', '마루', '가온, 나래'], 'AND = 둘 다 맞아야 O', '마루는 디자인과지만 점수가 없어서 빠진다.', {'c': "SELECT 이름 FROM 학생\nWHERE 학과 = '디자인'\nAND 점수 >= 70;", 'v': 'col', 't': 1}],
 ['나오는 이름은?', '다온, 라온', ['라온', '다온', '나래, 라온'], 'OR = 하나만 맞아도 O', '라온은 경영과라서, 다온은 60점이라서 나온다.', {'c': "SELECT 이름 FROM 학생\nWHERE 학과 = '경영'\nOR 점수 < 70;", 'v': 'col', 't': 1}],
 ['몇 줄이 나올까?', '3줄', ['5줄', '4줄', '2줄'], 'DISTINCT = 겹치면 한 번만', '컴퓨터, 디자인, 경영 세 가지다.', {'c': 'SELECT DISTINCT 학과 FROM 학생;', 'v': 'n줄', 't': 1}],
 ['이름과 점수만 보는 문장은?', 'SELECT 이름, 점수 FROM 학생;', ['SELECT 이름 점수 FROM 학생;', 'SELECT 학생 FROM 이름, 점수;', 'FROM 학생 SELECT 이름, 점수;'], 'SELECT 열, 열 FROM 표', '쉼표를 빼면 이름 열에 점수라는 제목을 붙인 것이 되어 버린다.', {'chk': ['SELECT 이름, 점수 FROM 학생;', 5, 2]}],
 ['결과의 열 제목은?', '합격자', ['이름', '점수', '학생'], 'AS 뒤 = 새 제목', '표의 진짜 열 이름은 바뀌지 않고 보여 줄 때만 바뀐다.', {'c': 'SELECT 이름 AS 합격자 FROM 학생\nWHERE 점수 >= 60;', 'v': 'head', 't': 1}],
 ['나오는 이름은?', '나래, 라온, 마루', ['가온, 다온', '나래, 마루', '라온'], '<> 는 같지 않다', '컴퓨터과가 아닌 사람 셋이다.', {'c': "SELECT 이름 FROM 학생\nWHERE 학과 <> '컴퓨터';", 'v': 'col', 't': 1}],
]),
('조건과 순서', [
 ['BETWEEN', '비트윈', '얼마부터 얼마까지. 양 끝도 들어감', 'SELECT 이름, 점수 FROM 학생\nWHERE 점수 BETWEEN 75 AND 85;', '75점부터 85점까지인 사람'],
 ['IN', '인', '괄호 안에 적은 값 가운데 하나', "SELECT 이름, 학과 FROM 학생\nWHERE 학과 IN ('컴퓨터', '경영');", '컴퓨터과나 경영과인 사람'],
 ['LIKE', '라이크', '글자의 모양으로 찾는다', "SELECT 이름 FROM 학생\nWHERE 이름 LIKE '가%';", '가로 시작하는 이름을 찾아 줘'],
 ['%', '퍼센트', 'LIKE에서 글자가 몇 개든 좋다는 기호', "SELECT 이름 FROM 학생\nWHERE 이름 LIKE '%온';", '온으로 끝나는 이름을 찾아 줘'],
 ['_', '밑줄', 'LIKE에서 딱 한 글자를 나타내는 기호', "SELECT 이름 FROM 학생\nWHERE 이름 LIKE '마_';", '마 뒤에 한 글자가 더 있는 이름'],
 ['IS NULL', '이즈 널', '값이 비어 있는지 본다', 'SELECT 이름 FROM 학생\nWHERE 점수 IS NULL;', '점수가 비어 있는 사람'],
 ['ORDER BY', '오더 바이', '줄 세우는 기준을 정한다', 'SELECT 이름, 점수 FROM 학생\nWHERE 점수 >= 60\nORDER BY 점수;', '점수가 낮은 사람부터 세워 줘'],
 ['DESC', '데스크', '큰 것부터 작은 것으로 내려온다', 'SELECT 이름, 점수 FROM 학생\nWHERE 점수 >= 60\nORDER BY 점수 DESC;', '점수가 높은 사람부터 세워 줘'],
], [
 ['나오는 이름은?', '가온, 나래, 라온', ['라온', '가온, 라온', '나래, 라온'], 'BETWEEN = 양 끝도 포함', '75점 나래와 90점 가온도 들어간다.', {'c': 'SELECT 이름 FROM 학생\nWHERE 점수 BETWEEN 75 AND 90;', 'v': 'col', 't': 1}],
 ['나오는 이름은?', '나래, 라온, 마루', ['나래, 마루', '라온', '가온, 다온'], 'IN = 여럿 가운데 하나', '디자인과 둘에 경영과 하나.', {'c': "SELECT 이름 FROM 학생\nWHERE 학과 IN ('디자인', '경영');", 'v': 'col', 't': 1}],
 ['나오는 이름은?', '가온, 다온, 라온', ['가온', '나래, 마루', '가온, 나래'], '%온 = 온으로 끝남', '%가 앞에 있으면 앞 글자는 무엇이든 된다.', {'c': "SELECT 이름 FROM 학생\nWHERE 이름 LIKE '%온';", 'v': 'col', 't': 1}],
 ['나오는 이름은?', '나래', ['나래, 마루', '마루', '가온, 나래'], '_ = 딱 한 글자', '앞이 한 글자고 뒤가 래인 이름.', {'c': "SELECT 이름 FROM 학생\nWHERE 이름 LIKE '_래';", 'v': 'col', 't': 1}],
 ['몇 줄이 나올까?', '4줄', ['5줄', '1줄', '0줄'], 'IS NOT NULL = 비어 있지 않음', '마루만 빠진다.', {'c': 'SELECT 이름 FROM 학생\nWHERE 점수 IS NOT NULL;', 'v': 'n줄', 't': 1}],
 ['나오는 순서는?', '나래, 다온', ['다온, 나래', '나래, 다온, 마루', '가온, 라온'], 'DESC = 큰 것부터', '80점 아래는 75점 나래와 60점 다온.', {'c': 'SELECT 이름 FROM 학생\nWHERE 점수 < 80\nORDER BY 점수 DESC;', 'v': 'col', 't': 1}],
 ['나오는 순서는?', '다온, 라온, 가온', ['가온, 라온, 다온', '가온, 다온, 라온', '다온, 가온, 라온'], '안 쓰면 ASC, 작은 것부터', '60, 85, 90 순서.', {'c': "SELECT 이름 FROM 학생\nWHERE 학과 <> '디자인'\nORDER BY 점수;", 'v': 'col', 't': 1}],
 ['점수가 없는 마루를 찾으려고 했다. 결과는?', '아무도 안 나온다', ['마루가 나온다', '모두 나온다', '0점인 사람이 나온다'], 'NULL은 = 로 못 찾음', 'IS NULL이라고 써야 마루가 나온다.', {'c': 'SELECT 이름 FROM 학생\nWHERE 점수 = NULL;', 'v': 'none', 't': 1}],
]),
('묶어서 계산하기', [
 ['집계 함수', 'COUNT, SUM, AVG …', '여러 줄을 값 하나로 계산하는 함수들', 'SELECT COUNT(*), MAX(점수)\nFROM 학생;', '모두 몇 명이고 가장 높은 점수는 몇 점인지'],
 ['COUNT', '카운트', '몇 개인지 센다', "SELECT COUNT(*) FROM 학생\nWHERE 학과 = '컴퓨터';", '컴퓨터과는 몇 명이야?'],
 ['SUM', '섬', '모두 더한다', "SELECT SUM(점수) FROM 학생\nWHERE 학과 = '컴퓨터';", '컴퓨터과 점수를 모두 더해 줘'],
 ['AVG', '애버리지', '평균을 낸다', "SELECT AVG(점수) FROM 학생\nWHERE 학과 = '컴퓨터';", '컴퓨터과 평균은 몇 점이야?'],
 ['MAX', '맥스', '가장 큰 값을 찾는다', 'SELECT MAX(점수) FROM 학생;', '가장 높은 점수는?'],
 ['MIN', '민', '가장 작은 값을 찾는다', 'SELECT MIN(점수) FROM 학생;', '가장 낮은 점수는? NULL은 빼고 본다'],
 ['GROUP BY', '그룹 바이', '같은 값끼리 묶는다', 'SELECT 학과, COUNT(*) FROM 학생\nGROUP BY 학과;', '학과별로 묶어서 몇 명인지 세어 줘'],
 ['HAVING', '해빙', '묶은 결과에 조건을 건다', 'SELECT 학과, COUNT(*) FROM 학생\nGROUP BY 학과\nHAVING COUNT(*) >= 2;', '두 명 이상인 학과만 보여 줘'],
], [
 ['결과는?', '5', ['4', '1', '310'], 'COUNT(*) = 줄 세기', 'NULL이 있는 줄도 한 줄로 센다.', {'c': 'SELECT COUNT(*) FROM 학생;', 'v': 'one', 't': 1}],
 ['결과는?', '75', ['150', '90', '60'], 'AVG = 평균', '(90 + 60) ÷ 2 = 75.', {'c': "SELECT AVG(점수) FROM 학생\nWHERE 학과 = '컴퓨터';", 'v': 'one', 't': 1}],
 ['결과는?', '175', ['2', '90', '310'], 'SUM = 더하기, COUNT = 세기', '90 + 85 = 175.', {'c': 'SELECT SUM(점수) FROM 학생\nWHERE 점수 >= 80;', 'v': 'one', 't': 1}],
 ['학과별 학생 수를 보는 문장은?', 'SELECT 학과, COUNT(*) FROM 학생 GROUP BY 학과;', ['SELECT 학과, COUNT(*) FROM 학생 ORDER BY 학과;', 'SELECT COUNT(학과) FROM 학생;', 'SELECT 학과, SUM(*) FROM 학생 GROUP BY 학과;'], '~별로 = GROUP BY', 'ORDER BY는 줄만 세우고, SUM에는 * 를 못 쓴다.', {'chk': ['SELECT 학과, COUNT(*) FROM 학생 GROUP BY 학과;', 3, 2]}],
 ['몇 줄이 나올까?', '3줄', ['5줄', '2줄', '1줄'], '묶음 수만큼 줄이 나옴', '학과가 세 가지라서 세 줄.', {'c': 'SELECT 학과, COUNT(*) FROM 학생\nGROUP BY 학과;', 'v': 'n줄', 't': 1}],
 ['나오는 학과는?', '경영', ['컴퓨터', '디자인', '컴퓨터, 경영'], 'HAVING = 묶은 뒤 조건', '평균은 컴퓨터 75, 디자인 75, 경영 85.', {'c': 'SELECT 학과 FROM 학생\nGROUP BY 학과\nHAVING AVG(점수) >= 80;', 'v': 'col', 't': 1}],
 ['결과는?', '77.5', ['62', '310', 'NULL'], 'NULL은 평균에서 빠짐', '마루를 빼고 310 ÷ 4 = 77.5. 5로 나누지 않는다.', {'c': 'SELECT AVG(점수) FROM 학생;', 'v': 'one', 't': 1}],
 ['60점 이상인 사람만 골라서 학과별로 세려고 한다. 60점 조건은 어디에 쓸까?', 'WHERE', ['HAVING', 'GROUP BY', 'ORDER BY'], '묶기 전 WHERE, 묶은 뒤 HAVING', '한 사람씩 보는 조건이라서 묶기 전에 건다.', {}],
]),
('넣고 고치고 지우기', [
 ['DML', '데이터 조작어', '데이터를 보고 넣고 고치고 지우는 말들', "UPDATE 학생 SET 학과 = '경영'\nWHERE 학번 = 5;", 'SELECT, INSERT, UPDATE, DELETE가 DML이다'],
 ['INSERT INTO', '인서트 인투', '표에 새 줄을 넣는다', "INSERT INTO 학생\nVALUES (6, '바다', '경영', 70);", '학생 표에 바다를 넣어 줘'],
 ['VALUES', '밸류즈', '새 줄에 들어갈 값을 적는 곳', "INSERT INTO 학생(학번, 이름)\nVALUES (6, '바다');", '학번과 이름만 넣어 줘. 나머지는 NULL이 된다'],
 ['UPDATE', '업데이트', '이미 있는 줄의 값을 고친다', 'UPDATE 학생 SET 점수 = 80\nWHERE 학번 = 5;', '학번 5의 점수를 80으로 고쳐 줘'],
 ['SET', '셋', '바꿀 열과 새 값을 적는 곳', "UPDATE 학생\nSET 학과 = '컴퓨터', 점수 = 70\nWHERE 학번 = 2;", '나래의 학과와 점수를 한 번에 고쳐 줘'],
 ['DELETE', '딜리트', '줄을 지운다. 표는 남음', 'DELETE FROM 학생\nWHERE 학번 = 3;', '학번 3인 줄을 지워 줘'],
 ['COMMIT', '커밋', '바꾼 것을 확정한다', 'UPDATE 학생 SET 점수 = 80\nWHERE 학번 = 5;\nCOMMIT;', '점수를 고친 것을 확정해 줘. 이제 못 되돌린다'],
 ['ROLLBACK', '롤백', '바꾼 것을 확정하기 전으로 되돌린다', 'DELETE FROM 학생;\nROLLBACK;', '다 지웠지만 없던 일로 해 줘'],
], [
 ['이 문장을 돌린 뒤 학생 표는 몇 줄일까?', '6줄', ['5줄', '7줄', '1줄'], 'INSERT = 한 줄 늘어남', '원래 5줄에 바다가 들어온다.', {'c': "INSERT INTO 학생\nVALUES (6, '바다', '경영', 70);", 'v': ('줄', 'SELECT COUNT(*) FROM 학생'), 't': 1}],
 ['학번과 이름만 넣는 문장은?', "INSERT INTO 학생(학번, 이름) VALUES (6, '바다');", ["INSERT INTO 학생 VALUES 학번 = 6, 이름 = '바다';", "UPDATE 학생(학번, 이름) VALUES (6, '바다');", "INSERT INTO (6, '바다') VALUES 학생;"], 'INSERT INTO 표(열) VALUES (값)', '안 적은 학과와 점수에는 NULL이 들어간다.', {}],
 ['이 문장을 돌린 뒤 가온의 점수는?', '95', ['90', '5', '100'], 'SET 점수 = 점수 + 5', '원래 점수 90에 5를 더한다.', {'c': "UPDATE 학생\nSET 점수 = 점수 + 5\nWHERE 학과 = '컴퓨터';", 'v': ('', "SELECT 점수 FROM 학생 WHERE 이름 = '가온'"), 't': 1}],
 ['점수가 0이 되는 사람은 몇 명일까?', '5명', ['0명', '1명', '4명'], 'WHERE가 없으면 모두 바뀜', '마루의 NULL도 0으로 바뀐다. 그래서 WHERE를 꼭 확인한다.', {'c': 'UPDATE 학생 SET 점수 = 0;', 'v': ('명', 'SELECT COUNT(*) FROM 학생 WHERE 점수 = 0'), 't': 1}],
 ['지운 뒤 남는 사람은 몇 명일까?', '3명', ['2명', '4명', '5명'], 'NULL은 비교에 안 걸림', '나래와 다온만 지워지고, 점수가 없는 마루는 남는다.', {'c': 'DELETE FROM 학생\nWHERE 점수 < 80;', 'v': ('명', 'SELECT COUNT(*) FROM 학생'), 't': 1}],
 ['이 문장을 돌리면 학생 표는?', '빈 표가 남는다', ['표까지 사라진다', '아무 일도 없다', '첫 줄만 지워진다'], 'DELETE = 줄만 지움', '표까지 없애려면 DROP TABLE을 쓴다.', {'c': 'DELETE FROM 학생;', 'v': ('zero', 'SELECT COUNT(*) FROM 학생'), 't': 1}],
 ['COMMIT을 아직 안 했다. 가온은 어떻게 될까?', '다시 돌아온다', ['영영 사라진다', '점수만 사라진다', '두 명이 된다'], 'ROLLBACK = 없던 일로', 'COMMIT을 먼저 했다면 되돌릴 수 없다.', {'c': 'DELETE FROM 학생\nWHERE 학번 = 1;\nROLLBACK;', 't': 1}],
 ['DML끼리만 모인 것은?', 'SELECT, INSERT, UPDATE, DELETE', ['CREATE, ALTER, DROP', 'GRANT, REVOKE', 'SELECT, CREATE, DROP, GRANT'], 'DML = 보고 넣고 고치고 지우기', 'CREATE 쪽은 DDL, GRANT 쪽은 DCL.', {}],
]),
('표 만들기와 권한', [
 ['DDL', '데이터 정의어', '표 같은 틀을 만들고 바꾸고 없애는 말들', 'CREATE TABLE 책(\n  번호 INT,\n  제목 VARCHAR(50)\n);', 'CREATE, ALTER, DROP이 DDL이다'],
 ['CREATE TABLE', '크리에이트 테이블', '새 표를 만든다', 'CREATE TABLE 학과(\n  번호 INT PRIMARY KEY,\n  이름 VARCHAR(20)\n);', '번호와 이름이 있는 학과 표를 만들어 줘'],
 ['ALTER TABLE', '얼터 테이블', '이미 있는 표의 열을 더하거나 바꾼다', 'ALTER TABLE 학생\nADD 전화 VARCHAR(20);', '학생 표에 전화 열을 더해 줘'],
 ['DROP TABLE', '드롭 테이블', '표를 통째로 없앤다', 'DROP TABLE 수강;', '수강 표를 없애 줘'],
 ['CASCADE', '캐스케이드', '이어져 있는 것까지 줄줄이 함께 없앤다', 'DROP TABLE 학생 CASCADE;', '학생 표와, 학생 표를 가리키는 것까지 없애 줘'],
 ['NOT NULL', '낫 널', '이 열은 비워 두면 안 된다는 규칙', 'CREATE TABLE 책(\n  번호 INT PRIMARY KEY,\n  제목 VARCHAR(50) NOT NULL\n);', '제목은 꼭 적어야 한다'],
 ['GRANT', '그랜트', '권한을 준다', 'GRANT SELECT ON 학생 TO 가온;', '가온에게 학생 표를 볼 권한을 줘'],
 ['REVOKE', '리보크', '권한을 뺏는다', 'REVOKE SELECT ON 학생\nFROM 가온;', '가온에게서 학생 표를 볼 권한을 뺏어 줘'],
], [
 ['학과 표를 새로 만드는 문장은?', 'CREATE TABLE 학과(번호 INT, 이름 VARCHAR(20));', ['INSERT TABLE 학과(번호 INT, 이름 VARCHAR(20));', 'ALTER TABLE 학과(번호 INT, 이름 VARCHAR(20));', 'MAKE TABLE 학과(번호 INT, 이름 VARCHAR(20));'], '새 표 = CREATE TABLE', '괄호 안에 열 이름과 자료형을 적는다.', {}],
 ['비워 두어도 되는 열은?', '값', ['번호', '제목', '번호와 제목'], '기본키와 NOT NULL은 꼭 채움', '값에는 아무 규칙이 없어서 NULL이 될 수 있다.', {'c': 'CREATE TABLE 책(\n  번호 INT PRIMARY KEY,\n  제목 VARCHAR(50) NOT NULL,\n  값 INT\n);'}],
 ['제목 VARCHAR(50)의 뜻은?', '제목은 50글자까지 쓸 수 있다', ['제목은 꼭 50글자여야 한다', '제목은 50까지의 숫자다', '제목은 50개까지 넣을 수 있다'], 'VARCHAR = 길이가 바뀌는 글자', 'CHAR(50)은 늘 50칸을 차지한다. 숫자는 INT.', {}],
 ['학생 표에서 점수 열을 없애는 문장은?', 'ALTER TABLE 학생 DROP COLUMN 점수;', ['DELETE 점수 FROM 학생;', 'DROP TABLE 점수;', 'UPDATE 학생 DROP 점수;'], '열을 다루는 것 = ALTER TABLE', '더할 때는 ADD, 없앨 때는 DROP COLUMN.', {}],
 ['DROP TABLE 학생; 과 DELETE FROM 학생; 의 다른 점은?', 'DROP은 표까지 없앤다', ['DELETE는 표까지 없앤다', 'DROP은 한 줄만 지운다', '다른 점이 없다'], 'DROP 표째로, DELETE 줄만', 'DELETE를 하면 빈 표가 남아서 다시 넣을 수 있다.', {}],
 ['가온에게 학생 표를 볼 권한을 주는 문장은?', 'GRANT SELECT ON 학생 TO 가온;', ['GRANT SELECT TO 학생 ON 가온;', 'REVOKE SELECT ON 학생 FROM 가온;', 'GRANT 학생 ON SELECT TO 가온;'], 'GRANT 권한 ON 표 TO 사람', '뺏을 때는 REVOKE 권한 ON 표 FROM 사람.', {}],
 ['이 문장을 돌리면 나래는?', '학생 표를 고칠 수 없게 된다', ['학생 표를 볼 수 없게 된다', '학생 표를 고칠 수 있게 된다', '학생 표에서 지워진다'], 'REVOKE = 뺏기', 'UPDATE 권한만 뺏어서, 보는 권한은 그대로다.', {'c': 'REVOKE UPDATE ON 학생\nFROM 나래;'}],
 ['권한을 다루는 GRANT와 REVOKE를 부르는 말은?', 'DCL', ['DDL', 'DML', 'DBMS'], 'DCL = 데이터 제어어', 'DDL은 표의 틀, DML은 안에 든 데이터를 다룬다.', {}],
]),
('표 잇기', [
 ['JOIN', '조인', '두 표를 옆으로 이어서 함께 본다', 'SELECT 이름, 과목\nFROM 학생 JOIN 수강\nON 학생.학번 = 수강.학번;', '누가 무슨 과목을 듣는지 보여 줘'],
 ['ON', '온', '어느 열이 같을 때 이을지 적는 곳', "SELECT 이름, 과목\nFROM 학생 JOIN 수강\nON 학생.학번 = 수강.학번\nWHERE 과목 = 'SQL';", '두 표의 학번이 같은 줄끼리 이어 줘'],
 ['INNER JOIN', '이너 조인', '양쪽에 다 있는 짝만 보여 준다', 'SELECT 이름, 과목\nFROM 학생 INNER JOIN 수강\nON 학생.학번 = 수강.학번;', '과목을 안 듣는 나래와 마루는 빠진다'],
 ['LEFT OUTER JOIN', '레프트 아우터 조인', '왼쪽 표는 짝이 없어도 다 보여 준다', 'SELECT 이름, 과목\nFROM 학생\nLEFT OUTER JOIN 수강\nON 학생.학번 = 수강.학번;', '과목을 안 듣는 사람도 보여 주고 빈 곳은 NULL'],
 ['UNION', '유니언', '두 결과를 위아래로 합친다. 겹치면 한 번만', "SELECT 학번 FROM 학생\nWHERE 학과 = '컴퓨터'\nUNION\nSELECT 학번 FROM 수강;", '컴퓨터과이거나 과목을 듣는 사람의 학번'],
 ['서브쿼리', '하위 질의', '쿼리 안에 괄호로 들어 있는 쿼리', 'SELECT 이름 FROM 학생\nWHERE 점수 = (\n  SELECT MIN(점수) FROM 학생\n);', '괄호 안에서 가장 낮은 점수를 먼저 구한다'],
 ['뷰', 'View', '쿼리 결과에 이름을 붙여 둔 가상의 표', 'CREATE VIEW 우등생 AS\nSELECT 이름, 점수 FROM 학생\nWHERE 점수 >= 80;', '80점 이상만 보이는 우등생 뷰를 만들어 줘'],
 ['인덱스', 'Index', '빨리 찾으려고 만들어 두는 찾아보기', 'CREATE INDEX 이름찾기\nON 학생(이름);', '이름으로 찾는 속도를 빠르게 해 줘'],
], [
 ['몇 줄이 나올까?', '4줄', ['5줄', '3줄', '20줄'], 'JOIN = 짝이 맞는 만큼', '가온은 과목이 둘이라서 두 줄, 다온과 라온이 한 줄씩.', {'c': 'SELECT 이름, 과목\nFROM 학생 JOIN 수강\nON 학생.학번 = 수강.학번;', 'v': 'n줄', 't': 2}],
 ['나오는 이름은?', '가온, 다온', ['가온', '가온, 라온', '다온, 라온'], '이은 다음 WHERE로 고름', 'SQL을 듣는 학번은 1과 3.', {'c': "SELECT 이름\nFROM 학생 JOIN 수강\nON 학생.학번 = 수강.학번\nWHERE 과목 = 'SQL';", 'v': 'col', 't': 2}],
 ['몇 줄이 나올까?', '6줄', ['4줄', '5줄', '9줄'], 'LEFT = 왼쪽은 모두 나옴', '짝이 있는 4줄에, 짝이 없는 나래와 마루까지.', {'c': 'SELECT 이름, 과목\nFROM 학생\nLEFT OUTER JOIN 수강\nON 학생.학번 = 수강.학번;', 'v': 'n줄', 't': 2}],
 ['학생 표를 왼쪽에 두고 LEFT OUTER JOIN을 했다. 나래의 과목 칸에는?', 'NULL', ['SQL', '자바', '파이썬'], '짝이 없으면 NULL', '나래의 학번 2가 수강 표에 없다.', {'t': 2}],
 ['나오는 이름은?', '라온', ['가온', '다온', '가온, 다온'], '괄호 안이 먼저', '자바를 듣는 학번 4를 먼저 찾고, 그 사람의 이름을 본다.', {'c': "SELECT 이름 FROM 학생\nWHERE 학번 IN (\n  SELECT 학번 FROM 수강\n  WHERE 과목 = '자바'\n);", 'v': 'col', 't': 2}],
 ['몇 줄이 나올까?', '3줄', ['6줄', '4줄', '2줄'], 'UNION = 겹치면 한 번만', '위는 1과 4, 아래는 1, 1, 3, 4. 합치면 1, 3, 4. UNION ALL이면 6줄.', {'c': 'SELECT 학번 FROM 학생\nWHERE 점수 >= 85\nUNION\nSELECT 학번 FROM 수강;', 'v': 'n줄', 't': 2}],
 ['나오는 이름은?', '가온, 라온', ['가온', '라온', '가온, 나래, 라온'], '평균을 먼저 구하고 비교', '평균 77.5보다 높은 사람은 둘.', {'c': 'SELECT 이름 FROM 학생\nWHERE 점수 > (\n  SELECT AVG(점수) FROM 학생\n);', 'v': 'col', 't': 1}],
 ['두 표를 이을 때 ON 뒤에 적는 것은?', '어느 열끼리 같은지', ['어느 열을 볼지', '새 표의 이름', '어떤 순서로 세울지'], 'ON 표1.열 = 표2.열', '보통 외래키와 기본키를 적는다.', {}],
]),
]

bad = []; out = []
for d, (title, terms, qs) in enumerate(DAYS, 1):
    assert len(terms) == 8 and len(qs) == 8, d
    T = []
    for w, rd, mean, sql, say in terms:
        e = {'w': w, 'r': rd, 'm': mean, 'c': sql, 'y': say}; k = sql.split()[0]
        try:
            if k == 'SELECT': e['o'] = ['결과', csv(*run(sql))]
            elif w == 'ROLLBACK': e['o'] = ['돌린 뒤 학생 표', csv(H, [[f(v) for v in x] for x in ST])]
            elif k in ('INSERT', 'UPDATE', 'DELETE', 'ALTER'): e['o'] = ['돌린 뒤 학생 표', csv(*run(sql.replace('\nCOMMIT;', ''), 'SELECT * FROM 학생'))]
            elif k == 'CREATE' and 'TABLE' in sql: n = sql.split()[2].split('(')[0]; e['o'] = [f'새로 생긴 {n} 표', csv(*run(sql, f'SELECT * FROM {n}'))]
            elif 'VIEW' in sql: e['o'] = ['우등생 뷰', csv(*run(sql, 'SELECT * FROM 우등생'))]
            elif 'INDEX' in sql: run(sql, 'SELECT 1')
        except Exception as x: bad.append((d, w, str(x)))
        if '수강' in sql: e['t'] = 2
        T.append(e)
    E = []
    for q, a, x, k, w, o in qs:
        if len({a, *x}) != 4: bad.append((d, q, '보기 중복'))
        v, c = o.pop('v', None), o.get('c'); chk = o.pop('chk', None)
        try:
            if v == 'none': r = '아무도 안 나온다' if not run(c)[1] else '나옴'
            elif v == 'head': r = run(c)[0][0]
            elif v == 'col': r = ', '.join(z[0] for z in run(c)[1])
            elif v == 'n줄': r = f'{len(run(c)[1])}줄'
            elif v == 'one': r = run(c)[1][0][0]
            elif v and v[0] == 'zero': r = a if run(c, v[1])[1] == [['0']] else '안 비었음'
            elif v: r = run(c, v[1])[1][0][0] + v[0]
            elif chk: h, z = run(chk[0]); r = a if (len(z), len(h)) == tuple(chk[1:]) and chk[0] == a else '다름'
            else: r = a
            if r != a: bad.append((d, q, '정답', a, '실제', r))
        except Exception as x_: bad.append((d, q, str(x_)))
        E.append([q, a, x, k, w, o])
    out.append([title, T, E])
if bad: print(*bad, sep='\n'); sys.exit('틀린 것 있음')
p = os.path.dirname(os.path.dirname(os.path.abspath(__file__))) + '/src/main/assets/sql.js'
J = lambda v: json.dumps(v, ensure_ascii=False, separators=(',', ':'))
with open(p, 'w', encoding='utf8') as fo:
    fo.write('// tools/sql.py가 만든 파일. 여기를 고치지 말고 tools/sql.py를 고친 뒤 다시 만들기\n')
    fo.write(f"const TB = {J({'학생': csv(H, [[f(v) for v in x] for x in ST]), '수강': csv(['학번', '과목'], [[f(v) for v in x] for x in SU])})};\n")
    fo.write('const DAYS = [\n' + ',\n'.join(J(x) for x in out) + '\n];\n')
    fo.write("""// 용어 맞히기 8개(L1-1 ~ L1-8)와 예시 문제 8개(L1-9 ~ L1-16)를 문제 은행에 넣음
const LES = DAYS.map(([, terms, qs], d) => {
  const ids = [], put = o => { const id = `L${d + 1}-${ids.length + 1}`; ids.push(id); Q[id] = { id, s: 3, day: d + 1, ...o }; };
  terms.forEach((t, i) => { const near = t.w === 'JOIN' ? ['INNER JOIN', 'LEFT OUTER JOIN'] : [], x = [1, 3, 5, 6, 2, 4, 7].map(n => terms[(i + n) % 8].w).filter(w => !near.includes(w)).slice(0, 3); put({ q: `뜻이 '${t.m}'인 말은?`, a: t.w, x, k: `${t.w} = ${t.m}`, w: t.y + '.', ec: t.c }); });
  qs.forEach(([q, a, x, k, w, o]) => put({ q, a, x, k, w, c: o.c, t: o.t && ['학생', '수강'].slice(0, o.t).map(n => [n, TB[n]]) }));
  return ids;
});
if (typeof module !== 'undefined') module.exports = { DAYS, LES, TB };
""")
print('용어', sum(len(x[1]) for x in out), '예시 문제', sum(len(x[2]) for x in out), os.path.getsize(p) // 1024, 'KB')
