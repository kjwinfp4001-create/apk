"""checker.py - main.py를 읽고 틀린 곳을 한국어로 알려 주는 검사기"""
import ast
import builtins
import difflib
import os
import re

from names import API


BATCHIM = set("time game pygame random running playing screen clock dolphin line gap swim frame pic flip tick min len fill return none in timer spawn main init global system button".split())
PAIR = {"이": ("이", "가"), "가": ("이", "가"), "을": ("을", "를"), "를": ("을", "를"), "은": ("은", "는"), "는": ("은", "는"), "과": ("과", "와"), "와": ("과", "와"), "으로": ("으로", "로"), "로": ("으로", "로"), "이라는": ("이라는", "라는"), "라는": ("이라는", "라는")}


def josa(text):
    """`이름` 뒤 조사를 소리에 맞게 고침 (`speed`이 → `speed`가)"""
    def fix(m):
        name, j = m.group(1), m.group(2)
        w = re.sub(r"[^\w가-힣]+$", "", name)
        if not w:
            return m.group(0)
        ch, rieul = w[-1], False
        if "가" <= ch <= "힣":
            k = (ord(ch) - 0xAC00) % 28
            has, rieul = k > 0, k == 8
        elif ch.isdigit():
            has, rieul = ch in "013678", ch in "178"
        else:
            last = re.split(r"[_.]", w)[-1].lower()
            has, rieul = last in BATCHIM, last == "fill"
        if j in ("으로", "로") and rieul:
            has = False
        return "`" + name + "`" + PAIR[j][0 if has else 1]
    return re.sub(r"`([^`]+)`(이라는|라는|으로|이|가|을|를|은|는|과|와|로)(?![가-힣])", fix, text)


class Issue:
    """문제 하나. line은 1부터, 모르면 None"""
    def __init__(self, code, msg, line=None, more="", example=""):
        self.code, self.msg, self.line, self.more, self.example = code, josa(msg), line, josa(more), example


# ------------------------------------------------------------------ 문법 오류
SYNTAX = [
    (r"expected ':'", "줄 끝에 콜론(`:`)이 빠짐.", "`if`, `for`, `while`, `else`, `def` 줄은 끝이 `:`로 끝나야 함.", "if hp < 3:\n    print('아픔')"),
    (r"'(.)' was never closed", "`{0}` 괄호를 열고 안 닫음.", "여는 괄호와 닫는 괄호 개수가 같아야 함. 괄호를 하나씩 짝지어 세어 보기.", "print((1, 2))"),
    (r"unmatched '(.)'", "`{0}` 괄호가 하나 더 많음.", "여는 괄호보다 닫는 괄호가 많음. 줄 끝 괄호부터 세어 보기.", "print((1, 2))"),
    (r"closing parenthesis '(.)' does not match opening parenthesis '(.)'", "`{1}`로 열었는데 `{0}`로 닫음.", "`(`는 `)`로, `[`는 `]`로, `{{`는 `}}`로 닫기.", "cats = [1, 2, 3]"),
    (r"unterminated (triple-quoted )?(f-)?string", "따옴표를 열고 안 닫음.", "글자는 앞뒤에 같은 따옴표가 있어야 함.", "name = \"고래\""),
    (r"expected an indented block after (.+?) on line (\d+)", "{1}번째 줄 아래가 들여쓰기 안 됨.", "`:`로 끝난 줄 다음 줄은 스페이스 4칸 들어가야 함. Tab 한 번 누르기.", "if hp < 3:\n    print('아픔')"),
    (r"unexpected indent", "쓸데없이 들여쓰기 됨.", "바로 윗줄이 `:`로 안 끝났으면 윗줄과 시작 위치가 같아야 함.", "a = 1\nb = 2"),
    (r"unindent does not match", "들여쓰기 칸 수가 위와 안 맞음.", "같은 묶음은 전부 4칸, 8칸처럼 똑같이 맞추기.", "if hp < 3:\n    print('하나')\n    print('둘')"),
    (r"inconsistent use of tabs", "탭과 스페이스가 섞임.", "VS Code 오른쪽 아래 '공백'을 눌러 '들여쓰기를 공백으로 변환' 고르기.", ""),
    (r"Maybe you meant '=='", "비교할 때는 `=`가 아니라 `==`.", "`=`는 넣기, `==`는 같은지 묻기.", "if color == 'red':\n    print('빨강')"),
    (r"cannot assign to (.+?)( here)?\.", "`=` 왼쪽에 넣을 수 없는 게 있음.", "`=` 왼쪽은 변수 이름이어야 함. 같은지 묻는 거면 `==`.", "coins = 10"),
    (r"Perhaps you forgot a comma", "쉼표(`,`)가 빠진 것 같음.", "여러 개를 나열할 때는 사이마다 `,`.", "cats = ['검정', '하양']"),
    (r"invalid character '(.)'", "`{0}`는 못 쓰는 글자임.", "한글 입력 상태의 특수문자일 수 있음. 한/영 키로 영어로 바꾸고 다시 치기.", ""),
    (r"invalid non-printable character", "안 보이는 이상한 글자가 들어 있음.", "복사해 온 줄이면 지우고 직접 다시 치기.", ""),
    (r"'return' outside function", "`return`이 함수 밖에 있음.", "`return`은 `def` 안에서만 씀.", "def double(n):\n    return n * 2"),
    (r"'(break|continue)' (outside|not properly)", "`{0}`가 반복문 밖에 있음.", "`for`나 `while` 안에서만 씀.", ""),
    (r"invalid decimal literal", "숫자 바로 뒤에 글자가 붙음.", "변수 이름은 숫자로 시작하면 안 됨.", "cat1 = 5"),
    (r"leading zeros", "숫자 앞에 0이 붙음.", "`05`가 아니라 `5`.", "coins = 5"),
    (r"expected 'except' or 'finally'", "`try` 다음에 `except`가 없음.", "", ""),
    (r"Missing parentheses in call to 'print'", "`print` 뒤에 괄호가 없음.", "", "print('안녕')"),
]


def syntax_issue(e):
    msg = e.msg or ""
    line = e.lineno
    for pat, ko, more, ex in SYNTAX:
        m = re.search(pat, msg)
        if m:
            g = [x or "" for x in m.groups()]
            code = "syn:" + pat[:18]
            return Issue(code, ko.format(*g), line, more.format(*g) if "{" in more else more, ex)
    text = (e.text or "").strip()
    if re.match(r"(els|elseif|esle|eles|elif\s*:)", text) and not text.startswith("else:"):
        return Issue("syn:else", "`else`나 `elif` 모양이 이상함.", line, "`else:`는 조건 없이, `elif 조건:`은 조건과 함께.", "if a == 1:\n    b = 1\nelif a == 2:\n    b = 2\nelse:\n    b = 3")
    if re.match(r"(else|elif)\b", text):
        return Issue("syn:else2", "짝이 되는 `if`가 없음.", line, "`else`, `elif`는 `if`와 시작 위치가 같아야 하고, 사이에 다른 줄이 끼면 안 됨.", "if a == 1:\n    b = 1\nelse:\n    b = 2")
    return Issue("syn:etc", "문법이 틀림. 괄호, 쉼표, 따옴표, 오타 확인.", line, "이 줄이 멀쩡하면 바로 윗줄에 안 닫은 괄호가 있을 수 있음.")


# ------------------------------------------------------------------ 코드 읽기 도우미
def dotted(n):
    if isinstance(n, ast.Name):
        return n.id
    if isinstance(n, ast.Attribute):
        return dotted(n.value) + "." + n.attr
    if isinstance(n, ast.Call):
        return dotted(n.func) + "()"
    return "?"


class Code:
    def __init__(self, src, folder):
        self.src, self.folder = src, folder
        self.tree = ast.parse(src)
        self.parent = {}
        for n in ast.walk(self.tree):
            for ch in ast.iter_child_nodes(n):
                self.parent[ch] = n
        self.nodes = list(ast.walk(self.tree))
        whiles = [n for n in self.nodes if isinstance(n, ast.While)]
        self.main = None
        for w in whiles:
            if any(isinstance(x, ast.Attribute) and x.attr == "get" and dotted(x).endswith("event.get") for x in ast.walk(w)):
                self.main = w
                break
        if self.main is None and whiles:
            self.main = whiles[0]
        self.event_for = None
        if self.main:
            for n in ast.walk(self.main):
                if isinstance(n, ast.For) and dotted(n.iter).endswith("event.get()"):
                    self.event_for = n
                    break

    # --- 위치
    def up(self, n):
        while n in self.parent:
            n = self.parent[n]
            yield n

    def in_def(self, n):
        return any(isinstance(p, (ast.FunctionDef, ast.Lambda)) for p in self.up(n))

    def in_loop(self, n):
        return self.main is not None and (self.main in self.up(n) or self.in_def(n))

    def is_top(self, n):
        return not self.in_loop(n) or self.in_def(n)

    def in_event(self, n):
        return self.event_for is not None and self.event_for in self.up(n)

    def ok(self, n, where):
        return {None: True, "top": self.is_top(n), "loop": self.in_loop(n), "event": self.in_event(n),
                "after": self.in_loop(n) and not self.in_event(n)}[where]

    # --- 찾기
    def call(self, suffix, where=None):
        out = []
        for n in self.nodes:
            if isinstance(n, ast.Call):
                d = dotted(n.func)
                if (d == suffix or d.endswith("." + suffix)) and self.ok(n, where):
                    out.append(n)
        return sorted(out, key=lambda n: (n.lineno, n.col_offset))

    def assigns(self, name, where=None):
        """name(또는 name.y)에 값을 넣는 문장들"""
        out = []
        for n in self.nodes:
            t = n.targets if isinstance(n, ast.Assign) else [n.target] if isinstance(n, (ast.AugAssign, ast.AnnAssign)) else []
            flat = []
            for x in t:
                flat += x.elts if isinstance(x, (ast.Tuple, ast.List)) else [x]
            if any(dotted(x) == name for x in flat) and self.ok(n, where):
                out.append(n)
        return sorted(out, key=lambda n: n.lineno)

    def attr(self, name, where=None):
        return [n for n in self.nodes if ((isinstance(n, ast.Attribute) and n.attr == name) or (isinstance(n, ast.Name) and n.id == name)) and self.ok(n, where)]

    def uses(self, node, name):
        return any((isinstance(x, ast.Name) and x.id == name) or (isinstance(x, ast.Attribute) and (x.attr == name or dotted(x) == name)) for x in ast.walk(node))

    def text(self, frag, where=None):
        return [n for n in self.nodes if isinstance(n, ast.Constant) and isinstance(n.value, str) and frag in n.value and self.ok(n, where)]

    def walk(self, n):
        return ast.walk(n)

    def uses_const(self, node, v):
        return any(isinstance(x, ast.Constant) and x.value == v for x in ast.walk(node))

    def has_fstring(self, n):
        return any(isinstance(x, ast.JoinedStr) for x in ast.walk(n))

    def uses_text(self, node, stem):
        """불러오는 파일 이름이 stem인지. f"images/{n}.png"처럼 쓰면 stem 글자가 파일 어딘가에 있으면 인정"""
        for x in ast.walk(node):
            if isinstance(x, ast.Constant) and isinstance(x.value, str):
                b = os.path.splitext(os.path.basename(x.value.replace("\\", "/")))[0]
                if b == stem or (stem == "bgm" and x.value) or (stem and not any(ch.isdigit() for ch in stem) and self.has_fstring(node) and b == stem):
                    return True
        if self.has_fstring(node):
            return any(isinstance(x, ast.Constant) and x.value == stem for x in self.nodes)
        return False

    def lit(self, node):
        try:
            return ast.literal_eval(node)
        except Exception:
            return None

    def value(self, name):
        for a in self.assigns(name, "top"):
            v = self.lit(a.value) if a.value is not None else None
            if v is not None:
                return v
        return None

    def compares(self, name, where=None):
        return [n for n in self.nodes if isinstance(n, ast.Compare) and self.uses(n, name) and self.ok(n, where)]

    def blits(self, name=None, where="loop"):
        out = self.call("blit", where)
        return [b for b in out if b.args and (name is None or self.uses(b.args[0], name))]

    def ifs(self, name, const=None, where="loop"):
        """name을 쓰는 if (const가 있으면 그 글자도 쓰는 if)"""
        out = []
        for n in self.nodes:
            if isinstance(n, ast.If) and self.uses(n.test, name) and self.ok(n, where):
                if const is None or any(isinstance(x, ast.Constant) and x.value == const for x in ast.walk(n.test)):
                    out.append(n)
        return sorted(out, key=lambda n: n.lineno)

    def fors(self, name, where="loop"):
        return sorted([n for n in self.nodes if isinstance(n, ast.For) and self.uses(n.iter, name) and self.ok(n, where)], key=lambda n: n.lineno)

    def has_num(self, node, *nums):
        for x in ast.walk(node):
            v = self.lit(x) if isinstance(x, (ast.Constant, ast.UnaryOp)) else None
            if isinstance(v, (int, float)) and not isinstance(v, bool) and v in nums:
                return True
        return False


# ------------------------------------------------------------------ 오타, 순서, 괄호 검사
SURF = "Surface"
FACTORY = [("display.set_mode", SURF), ("image.load", SURF), ("convert_alpha", SURF), ("convert", SURF), ("font.render", SURF),
           ("pygame.Surface", SURF), ("transform.scale", SURF), ("time.Clock", "Clock"), ("pygame.Rect", "Rect"), ("get_rect", "Rect"),
           ("font.SysFont", "Font"), ("font.Font", "Font"), ("mixer.Sound", "Sound"), ("mask.from_surface", "Mask")]
STATES = ["title", "select", "story", "play", "over", "artifact", "clear"]
KINDS = ["harpoon", "tornado", "net", "rock"]
MODULES = ["pygame", "random", "math", "sys", "os", "time", "json"]


def near(name, pool):
    same = sorted(p for p in pool if p.lower() == name.lower())    # 대소문자만 다른 것
    if same:
        up = [p for p in same if p.isupper()]
        return up[0] if up and name[0].isupper() else same[-1]
    m = difflib.get_close_matches(name, pool, 1, 0.72)
    return m[0] if m else None


def is_num(c, n):
    if isinstance(n, ast.BinOp):
        return True
    v = c.lit(n)
    if isinstance(v, (int, float)):
        return True
    if isinstance(n, ast.Name):
        a = c.assigns(n.id)
        return bool(a) and any(isinstance(c.lit(x.value), (int, float)) for x in a if x.value is not None)
    return False


def lint(c):
    out = []
    # 1) import 오타
    mods = set()
    for n in c.nodes:
        if isinstance(n, ast.Import):
            for a in n.names:
                root = a.name.split(".")[0]
                mods.add(a.asname or root)
                if root not in MODULES and not os.path.exists(os.path.join(c.folder, root + ".py")):
                    g = near(root, MODULES)
                    if g:
                        out.append(Issue("typo:" + root, f"`{root}` 오타 같음. 혹시 `{g}`?", n.lineno, "글자 순서를 한 글자씩 비교해 보기."))
                        mods.add(g)
        if isinstance(n, ast.ImportFrom) and any(a.name == "*" for a in n.names):
            mods.add("*")

    # 2) 없는 이름, 쓰기 전에 쓴 이름
    stores, loads, comp = {}, [], set()
    funcs = set()
    for n in c.nodes:
        if isinstance(n, (ast.ListComp, ast.SetComp, ast.DictComp, ast.GeneratorExp)):
            for g in n.generators:
                comp |= {x.id for x in ast.walk(g.target) if isinstance(x, ast.Name)}
        if isinstance(n, (ast.FunctionDef, ast.ClassDef)):
            stores.setdefault(n.name, n.lineno)
            funcs.add(n.name)
        if isinstance(n, ast.FunctionDef):
            for a in n.args.args + n.args.kwonlyargs:
                comp.add(a.arg)
        if isinstance(n, ast.Lambda):
            for a in n.args.args:
                comp.add(a.arg)
        if isinstance(n, (ast.Import, ast.ImportFrom)):
            for a in n.names:
                stores.setdefault((a.asname or a.name).split(".")[0], n.lineno)
        if isinstance(n, ast.ExceptHandler) and n.name:
            stores.setdefault(n.name, n.lineno)
        if isinstance(n, ast.Name):
            if isinstance(n.ctx, ast.Store):
                p = c.parent.get(n)
                if isinstance(p, ast.AugAssign):
                    loads.append(n)
                else:
                    stores[n.id] = min(stores.get(n.id, 10 ** 9), n.lineno)
            elif isinstance(n.ctx, ast.Load):
                loads.append(n)
    known = set(stores) | comp | set(dir(builtins)) | {"__file__", "__name__"}
    if "*" not in mods:
        seen = set()
        for n in sorted(loads, key=lambda n: (n.lineno, n.col_offset)):
            if n.id in seen:
                continue
            if n.id not in known:
                seen.add(n.id)
                if any(i.code.startswith("typo:") and f"`{n.id}`?" in i.msg for i in out):
                    continue
                g = near(n.id, [k for k in list(stores) + list(comp) + ["True", "False", "None", "print", "range", "len", "int", "str", "min", "max"] + MODULES])
                if n.id in MODULES:
                    out.append(Issue("imp:" + n.id, f"`{n.id}`을 안 꺼냄.", n.lineno, f"맨 위에서 `import`로 `{n.id}`을 꺼내야 함.", "import math"))
                elif g:
                    out.append(Issue("typo:" + n.id, f"`{n.id}` 오타 같음. 혹시 `{g}`?", n.lineno, "대문자, 소문자도 구분함. 한 글자씩 비교해 보기."))
                else:
                    out.append(Issue("undef:" + n.id, f"`{n.id}`라는 이름을 만든 적이 없음.", n.lineno, "글자로 쓰려던 거면 따옴표로 감싸기. 변수면 `while` 위에서 먼저 만들기.", "coins = 0"))
            elif n.id in stores and n.id not in comp and not c.in_def(n) and n.lineno < stores[n.id] and n.id not in dir(builtins):
                seen.add(n.id)
                used = {x.id for x in loads}
                g = near(n.id, [k for k in stores if k != n.id and k not in used and stores[k] < n.lineno])
                if g:
                    out.append(Issue("typo:" + g, f"`{g}` 오타 같음. 혹시 `{n.id}`?", stores[g], f"{n.lineno}번째 줄에서는 `{n.id}`로 씀. 이름이 똑같아야 함."))
                    continue
                out.append(Issue("early:" + n.id, f"`{n.id}`을 만들기 전에 씀.", n.lineno, f"`{n.id}`은 {stores[n.id]}번째 줄에서 처음 만들어짐. 만드는 줄을 이 줄보다 위로 옮기기.", "coins = 0\ncoins = coins + 1"))

    # 3) pygame 점(.) 뒤 오타
    kinds = {}
    for n in c.nodes:
        if isinstance(n, ast.Assign) and isinstance(n.value, ast.Call):
            d = dotted(n.value.func)
            for suf, k in FACTORY:
                if d.endswith(suf):
                    for t in n.targets:
                        if isinstance(t, ast.Name):
                            kinds.setdefault(t.id, k)
                    break
    for n in c.nodes:
        if not isinstance(n, ast.Attribute):
            continue
        d = dotted(n.value)
        pool = API.get(d) if d.split(".")[0] == "pygame" else API.get("#" + kinds.get(d, "")) if d in kinds else None
        if pool and n.attr not in pool and not n.attr.startswith("_"):
            if d == "pygame" and (n.attr in API.get("pygame.locals", ())):
                continue
            g = near(n.attr, pool)
            if d == "pygame" and n.attr.lower() in ("k_enter",):
                g = "K_RETURN"
            tip = f"혹시 `{g}`?" if g else "철자 확인."
            if isinstance(n.ctx, ast.Store) and d in kinds:
                continue
            out.append(Issue("attr:" + n.attr, f"`{d}` 안에 `{n.attr}`은 없음. {tip}", n.lineno, "대문자, 소문자도 구분함. 한 글자씩 비교해 보기."))

        if d == "pygame" and n.attr == "quit" and isinstance(c.parent.get(n), ast.Compare):
            out.append(Issue("quit", "`pygame.quit`이 아니라 `pygame.QUIT`.", n.lineno, "대문자 QUIT은 X 버튼 소식, 소문자 quit은 pygame 끄기."))
        if d == "pygame" and n.attr in ("rect", "surface") and isinstance(c.parent.get(n), ast.Call) and c.parent[n].func is n:
            out.append(Issue("cap", f"`pygame.{n.attr}`가 아니라 `pygame.{n.attr.capitalize()}`.", n.lineno, "첫 글자가 대문자."))

    # 4) 괄호 () 빠짐
    for n in c.nodes:
        if isinstance(n, ast.Expr) and isinstance(n.value, ast.Attribute):
            out.append(Issue("nocall", f"`{dotted(n.value)}` 뒤에 `()`가 빠짐.", n.lineno, "괄호가 있어야 실행됨.", "random.seed()"))
        if isinstance(n, ast.Assign) and isinstance(n.value, ast.Attribute) and dotted(n.value) in ("pygame.time.Clock", "pygame.time.get_ticks", "pygame.mouse.get_pos"):
            out.append(Issue("nocall", f"`{dotted(n.value)}` 뒤에 `()`가 빠짐.", n.lineno, "괄호가 있어야 실행됨.", "random.seed()"))
        if isinstance(n, ast.For) and dotted(n.iter).endswith("event.get"):
            out.append(Issue("nocall", "`event.get` 뒤에 `()`가 빠짐.", n.lineno, "괄호가 있어야 실행됨."))

    # 5) 괄호 두 겹, 개수
    for n in c.call("set_mode"):
        if n.args and is_num(c, n.args[0]):
            out.append(Issue("setmode", "가로, 세로는 괄호로 한 번 더 묶어야 함.", n.lineno, "괄호가 두 겹. 바깥은 실행, 안쪽은 (가로, 세로) 한 묶음.", "screen = pygame.display.set_mode((400, 300))"))
    for n in c.call("blit"):
        if len(n.args) + len(n.keywords) < 2:
            out.append(Issue("blit1", "`blit`에 위치가 빠짐.", n.lineno, "`blit(그림, (왼쪽, 위))` 모양.", "screen.blit(cat, (100, 50))"))
        elif len(n.args) >= 3 and is_num(c, n.args[1]):
            out.append(Issue("blit2", "`blit` 위치는 괄호로 한 번 더 묶어야 함.", n.lineno, "`blit(그림, (왼쪽, 위))` 모양. 숫자 두 개가 한 묶음.", "screen.blit(cat, (100, 50))"))
    for n in c.call("fill"):
        if len(n.args) >= 3:
            out.append(Issue("fill", "색은 괄호로 한 번 더 묶어야 함.", n.lineno, "`(빨강, 초록, 파랑)`이 한 묶음.", "screen.fill((255, 200, 0))"))
    for n in c.call("draw.rect"):
        if len(n.args) < 3:
            out.append(Issue("drect", "`draw.rect`에는 화면, 색, 네모 3개가 필요함.", n.lineno, "순서: 어디에, 무슨 색, 어떤 네모.", "pygame.draw.rect(screen, (255, 200, 0), (50, 50, 100, 30))"))
        elif len(n.args) > 5 or is_num(c, n.args[1]) or is_num(c, n.args[2]):
            out.append(Issue("drect2", "색이나 네모 숫자를 괄호로 안 묶음.", n.lineno, "색 (빨강, 초록, 파랑) 한 묶음, 네모 (왼쪽, 위, 가로, 세로) 한 묶음.", "pygame.draw.rect(screen, (255, 200, 0), (50, 50, 100, 30))"))
    for n in c.call("pygame.Rect"):
        if len(n.args) not in (1, 2, 4):
            out.append(Issue("rect4", "`Rect`에는 숫자 4개가 필요함.", n.lineno, "순서: 왼쪽, 위, 가로, 세로.", "box = pygame.Rect(50, 80, 100, 30)"))
    for n in c.call("render"):
        if len(n.args) < 3:
            out.append(Issue("render", "`render`에는 글자, True, 색 3개가 필요함.", n.lineno, "가운데 True는 글자를 매끄럽게 하라는 뜻.", "text = font.render('안녕', True, (255, 255, 0))"))

    # 6) 파일
    for suf in ("image.load", "mixer.Sound", "music.load", "font.Font"):
        for n in c.call(suf):
            v = c.lit(n.args[0]) if n.args else None
            if not isinstance(v, str):
                continue
            if any(ord(ch) < 32 for ch in v) or "\\" in v:
                out.append(Issue("slash", "파일 위치에 `\\` 말고 `/`를 써야 함.", n.lineno, "`\\`는 특별한 글자로 바뀌어 버림.", "cat = pygame.image.load('images/cat.png')"))
                continue
            if not os.path.exists(os.path.join(c.folder, v)):
                d, b = os.path.split(v)
                full = os.path.join(c.folder, d)
                g = near(b, os.listdir(full)) if os.path.isdir(full) else None
                more = f"`main.py` 옆 `{d or '같은'}` 폴더에 `{b}`가 있어야 함."
                out.append(Issue("file:" + v, f"`{v}` 파일이 없음." + (f" 혹시 `{g}`?" if g else ""), n.lineno, more))
    # 7) 정해 둔 이름표 오타
    for var, words in (("state", STATES), ("kind", KINDS)):
        for n in c.nodes:
            if isinstance(n, ast.Compare) and (c.uses(n.left, var) or c.uses_const(n.left, var)):
                vals = n.comparators
            elif isinstance(n, ast.Assign) and any(isinstance(t, ast.Name) and t.id == var for t in n.targets):
                vals = [n.value]
            else:
                continue
            for x in vals:
                v = c.lit(x)
                if isinstance(v, str) and v not in words:
                    g = near(v, words)
                    if g:
                        out.append(Issue("word:" + v, f"`\"{v}\"` 오타 같음. 혹시 `\"{g}\"`?", n.lineno, "넣을 때와 물을 때 글자가 똑같아야 함."))
    # 8) 못 잡기 쉬운 실수
    for n in c.nodes:
        if isinstance(n, ast.Expr) and isinstance(n.value, ast.Compare):
            out.append(Issue("eqeq", "`==`는 묻기만 함. 값을 넣으려면 `=`.", n.lineno, "`==`는 같은지 묻기, `=`는 넣기.", "coins = 10"))
        if isinstance(n, ast.BoolOp) and isinstance(n.op, ast.Or) and any(isinstance(v, ast.Constant) or (isinstance(v, ast.Attribute) and v.attr.startswith("K_")) for v in n.values):
            out.append(Issue("or", "`or` 양쪽에 비교를 다 써야 함.", n.lineno, "`a == 1 or 2`는 항상 참이 됨.", "if color == 'red' or color == 'blue':\n    print('좋음')"))
    out.sort(key=lambda i: (i.code.startswith("file:"), i.line or 0))
    return out


# ------------------------------------------------------------------ 실행 오류
def runtime_issue(err, path):
    """파이썬이 뱉은 오류 글을 한국어 문제 하나로"""
    lines = [x for x in err.replace("\r", "").split("\n") if x.strip()]
    last = next((x for x in reversed(lines) if re.match(r"^[\w.]+(Error|Exception|error|Exit|Interrupt|Iteration)\b", x)), "")
    if not last:
        return None
    line = None
    base = os.path.basename(path)
    for x in lines:
        m = re.search(r'File "(.+?)", line (\d+)', x)
        if m and os.path.basename(m.group(1)) == base:
            line = int(m.group(2))
    kind, _, msg = last.partition(":")
    msg = msg.strip()
    kind = kind.split(".")[-1]
    if kind in ("SystemExit", "KeyboardInterrupt"):
        return None

    def I(m, more="", ex=""):
        return Issue("run:" + kind, m, line, more, ex)
    q = re.findall(r"'([^']*)'", msg)
    if kind == "NameError" and q:
        return I(f"`{q[0]}`라는 이름이 아직 없음.", "만드는 줄이 이 줄보다 먼저 실행돼야 함. 보통 `while` 위에서 만들기.", "coins = 0")
    if kind == "UnboundLocalError" and q:
        return I(f"함수 안에서 `{q[0]}`을 만들기 전에 씀.", "함수 밖 변수를 함수 안에서 바꾸려면 `global`이 필요함.", "def add():\n    global coins\n    coins = coins + 1")
    if kind == "ModuleNotFoundError" and q:
        if q[0] == "pygame":
            return I("pygame이 설치 안 됨.", "VS Code 터미널에서 `python -m pip install pygame-ce` 치기.")
        return I(f"`{q[0]}` 도구가 없음.", "이름 오타거나 설치가 안 된 것.")
    if kind == "FileNotFoundError" or (kind == "error" and "No such file" in msg) or "No file" in msg:
        f = q[0] if q else "파일"
        return I(f"`{f}` 파일을 못 찾음.", "`main.py` 옆 폴더에 그 이름 그대로 있어야 함. VS Code에서는 '폴더 열기'로 `main.py`가 있는 폴더를 열어야 함.")
    if kind == "AttributeError":
        if len(q) >= 2 and q[0] == "NoneType":
            return I(f"비어 있는 것(None)에서 `{q[-1]}`을 부름.", "`append`, `remove`, `sort`는 결과를 안 돌려줌. `a = a.append(1)`처럼 쓰면 `a`가 비어 버림.", "cats = []\ncats.append('검정')")
        if len(q) >= 2:
            g = re.search(r"Did you mean: '(\w+)'", msg)
            return I(f"`{q[0]}` 안에 `{q[1]}`은 없음." + (f" 혹시 `{g.group(1)}`?" if g else ""), "점(.) 뒤 이름 철자 확인.")
    if kind == "IndexError":
        return I("목록에 없는 번호를 꺼냄.", "번호는 0부터. 4개짜리면 0~3까지만 됨. `% 4`로 나머지를 쓰면 안 넘어감.", "cats = ['검정', '하양']\nprint(cats[1])")
    if kind == "KeyError":
        return I(f"묶음에 {msg} 이름표가 없음.", "넣을 때 쓴 이름표와 꺼낼 때 쓴 이름표가 똑같아야 함.", "cat = {'name': '나비'}\nprint(cat['name'])")
    if kind == "ZeroDivisionError":
        return I("0으로 나눔.", "나누는 수가 0이 되는 순간이 있음.")
    if kind == "RecursionError":
        return I("함수가 자기 자신을 끝없이 부름.")
    if kind == "TypeError":
        if "not callable" in msg:
            return I("함수가 아닌 것 뒤에 `()`를 붙임.", "목록에서 꺼낼 때는 `[]`. 또는 함수와 같은 이름의 변수를 만든 것.", "print(cats[0])")
        if "missing" in msg and "argument" in msg:
            return I("괄호 안에 넣어야 할 것이 빠짐.", "예시와 괄호 안 개수를 비교해 보기.")
        if "takes" in msg and "argument" in msg:
            return I("괄호 안에 넣은 개수가 안 맞음.", "예시와 괄호 안 개수를 비교해 보기.")
        if "unsupported operand" in msg or "can only concatenate" in msg:
            return I("서로 다른 종류끼리 계산함 (글자와 숫자 등).", "숫자를 글자와 붙이려면 `f\"...{숫자}\"`.", "print(f'동전 {coins}개')")
        if "subscriptable" in msg:
            return I("`[]`로 꺼낼 수 없는 것에서 꺼냄.", "목록이나 묶음이 맞는지 확인.")
        if "indices must be integers" in msg:
            return I("목록 번호가 정수가 아님.", "소수면 `int()`로 바꾸기.", "print(cats[int(1.7)])")
        return I("괄호 안에 넣은 종류가 안 맞음.", "숫자, 글자, 괄호 묶음 중 무엇을 넣어야 하는지 예시와 비교.")
    if kind == "ValueError":
        return I("값의 모양이 안 맞음.", "개수나 범위를 예시와 비교." + (" 목록에 없는 것을 지우려 했을 수도 있음." if "remove" in msg else ""))
    if kind == "error":
        if "not initialized" in msg:
            return I("도구를 켜기 전에 씀.", "`pygame.init()`이 맨 위쪽에 있어야 함.")
        if "No video mode" in msg or "display Surface quit" in msg:
            return I("창을 만들기 전에 썼거나 창을 닫은 뒤에 씀.", "`set_mode`보다 아래, `pygame.quit()`보다 위에 있어야 함.")
        return I("pygame이 거부함: " + msg)
    if kind in ("SyntaxError", "IndentationError", "TabError"):
        return I("문법이 틀림.")
    return I(f"실행하다 멈춤: {kind}", msg)


def read_source(path):
    raw = open(path, "rb").read()
    try:
        return raw.decode("utf-8-sig"), None
    except UnicodeDecodeError:
        return None, Issue("utf8", "파일이 UTF-8로 저장 안 됨.", None, "VS Code 오른쪽 아래 글자 방식을 눌러 '인코딩하여 저장' → 'UTF-8'.")


def check(path, step):
    """(문제 목록, Code 또는 None). 문제가 없으면 이번 단계 통과"""
    try:
        src, bad = read_source(path)
    except OSError:
        return [Issue("nofile", "`main.py`를 못 읽음.", None, "펫을 오른쪽 클릭 → main.py 고르기.")], None
    if bad:
        return [bad], None
    try:
        c = Code(src, os.path.dirname(os.path.abspath(path)))
        compile(src, path, "exec")
    except SyntaxError as e:
        return [syntax_issue(e)], None
    except ValueError:
        return [Issue("null", "파일에 이상한 글자가 들어 있음.")], None
    out = lint(c)
    if out:
        return out, c
    fn = step.get("check")
    if fn:
        out = list(fn(c))
    return out, c
