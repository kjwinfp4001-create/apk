"""steps.py - 펫이 알려 주는 단계 내용. 정답 코드는 넣지 않고 설명 + 다른 예시만 둔다.
explain: 설명 / example: 다른 예시 / after: 예시 결과 / todo: 할 일 / look: 이렇게 보여야 정상
files: 필요한 파일 / commit: 커밋 메시지 / check: 통과 검사"""
from checker import Issue, dotted

GROUPS = ["창·루프", "캐릭터 이동", "장애물·주파수 생성", "충돌 판정", "체력·점수·게임오버", "배경·스프라이트", "사운드"]


def E(msg, line=None, more="", example=""):
    return Issue("step:" + msg[:24], msg, line, more, example)


# ---------------------------------------------------------------- 자주 쓰는 검사
def top(c, name, num=None, what=""):
    """name이 while 위에 있는지, 값이 맞는지"""
    a = c.assigns(name, "top")
    if not a:
        b = c.assigns(name)
        if b:
            yield E(f"`{name}`은 `while` 위에서 만들어야 함.", b[0].lineno, "`while` 안에 있으면 매번 처음 값으로 돌아감.")
        else:
            yield E(f"`{name}` 변수가 없음.{' ' + what if what else ''}", None, f"`while` 위에 `{name} = ...` 한 줄.")
    elif num is not None:
        v = c.value(name)
        if v is not None and v != num:
            yield E(f"`{name}` 처음 값은 {num}이어야 함. 지금은 {v}.", a[0].lineno, "숫자 다시 확인.")


def changed(c, name, how, where="loop"):
    a = c.assigns(name, where)
    if not a:
        yield E(f"`while` 안에서 `{name}`이 안 바뀜. {how}", None, f"`while` 안에 `{name} = ...` 줄이 필요함.")


def before_flip(c, node, what):
    f = c.call("display.flip", "loop") or c.call("display.update", "loop")
    if f and node.lineno > f[-1].lineno:
        yield E(f"{what}는 `flip()`보다 위에 있어야 함.", node.lineno, "`flip()`은 다 그린 뒤 마지막에 보여 주는 것.")


def outside_event(c, nodes, what):
    if nodes and all(c.in_event(n) for n in nodes):
        yield E(f"{what}가 `for event` 안에 들어가 있음.", nodes[0].lineno, "들여쓰기를 `for`와 같은 위치로 당기기. 안에 있으면 키를 누르거나 마우스를 움직일 때만 실행됨.")


def key(c, name, flag=None):
    k = c.compares(name, "event")
    if not k:
        other = c.attr(name)
        if other:
            yield E(f"`pygame.{name}` 검사가 `for event` 안에 없음.", other[0].lineno, "키를 눌렀는지는 `for event` 안에서 물어야 함.")
        else:
            yield E(f"`pygame.{name}` 키 검사가 없음.", None, f"`event.key`가 `pygame.{name}`인지 `==`로 묻기.")
    elif not c.attr("KEYDOWN", "event"):
        yield E("`pygame.KEYDOWN` 검사가 없음.", k[0].lineno, "`event.key`를 보기 전에 `event.type`이 `pygame.KEYDOWN`인지 먼저 묻기. 안 물으면 마우스를 움직일 때 멈춤.")
    if flag:
        if not c.assigns(flag, "event"):
            yield E(f"키를 눌렀을 때 `{flag}`을 True로 안 바꿈.", k[0].lineno if k else None, f"`if` 안에 `{flag} = True`처럼.")


def loads(c, stems, call="image.load"):
    """파일 이름에 stem이 들어간 불러오기가 while 위에 있는지"""
    for s in stems:
        hit = [n for n in c.call(call) if c.uses_text(n, s)]
        if not hit and not (s[-1:].isdigit() and any(c.uses_text(n, s.rstrip("0123456789")) and c.has_fstring(n) for n in c.call(call))):
            yield E(f"`{s}` 파일을 안 불러옴.", None, f"`pygame.{call}(\"폴더/{s}.확장자\")` 모양.")
        elif hit and c.in_loop(hit[0]) and not c.in_def(hit[0]):
            yield E(f"`{s}` 불러오기는 `while` 위에 있어야 함.", hit[0].lineno, "`while` 안에 있으면 1초에 60번 불러와서 엄청 느려짐.")


def state_if(c, name):
    if not c.ifs("state", name):
        yield E(f"`state`가 `\"{name}\"`인지 묻는 `if`가 없음.", None, f"`while` 안에서 `state`가 `\"{name}\"`과 같은지 `==`로 묻기.")


def state_set(c, name, when):
    hit = [a for a in c.assigns("state", "loop") if c.lit(a.value) == name]
    if not hit:
        yield E(f"`state`를 `\"{name}\"`으로 바꾸는 줄이 없음. {when}", None, f"`if` 안에서 `state`에 `\"{name}\"`을 `=`로 넣기.")


def drew(c, name, what):
    d = [n for n in c.call("draw.rect", "loop") if len(n.args) >= 3 and c.uses(n.args[2], name)] + [n for n in c.blits() if any(c.uses(a, name) for a in n.args)]
    if not d:
        yield E(f"{what}를 안 그림.", None, "`while` 안, `flip()` 위에서 그려야 보임.")
        return
    yield from outside_event(c, d, f"{what} 그리기")
    yield from before_flip(c, d[0], f"{what} 그리기")


# ---------------------------------------------------------------- 단계별 검사
def s_import(c):
    if not any(n.__class__.__name__ in ("Import", "ImportFrom") and "pygame" in [a.name for a in n.names] + [getattr(n, "module", "")] for n in c.nodes):
        yield E("`pygame`을 안 꺼냄.", None, "`import` 뒤에 도구 이름.")
    if not (c.call("pygame.init") or c.call("init")):
        yield E("`pygame`을 안 켬.", None, "`pygame` 뒤에 점(.) 찍고 `init`, 그리고 괄호 `()`.")


def s_window(c):
    m = c.call("set_mode")
    if not m:
        yield E("창을 만드는 `set_mode`가 없음.", None, "`pygame.display` 안에 `set_mode`가 있음.")
        return
    if not c.assigns("screen"):
        yield E("창을 `screen`이라는 이름에 안 담음.", m[0].lineno, "`=` 왼쪽에 `screen`.")
    v = c.lit(m[0].args[0]) if m[0].args else None
    if not m[0].args:
        yield E("창 크기가 빠짐.", m[0].lineno, "괄호 안에 (가로, 세로).")
    elif v is not None and tuple(v) != (1280, 720):
        yield E(f"창 크기는 1280×720이어야 함. 지금은 {'×'.join(map(str, v))}.", m[0].lineno, "가로가 먼저, 세로가 나중.")
    i = c.call("pygame.init")
    if i and i[0].lineno > m[0].lineno:
        yield E("`init()`이 창 만들기보다 아래에 있음.", i[0].lineno, "켜는 게 먼저.")


def s_loop(c):
    if c.main is None:
        yield E("`while` 반복문이 없음.", None, "`while 조건:` 모양.")
        return
    if not c.uses(c.main.test, "running"):
        yield E("`while` 옆 조건이 `running`이 아님.", c.main.lineno, "`running`이 True인 동안 돌게.")
    a = c.assigns("running", "top")
    if not a:
        yield E("`running`을 `while` 위에서 안 만듦.", c.main.lineno, "처음 값은 True.")
    elif c.lit(a[0].value) is not True:
        yield E("`running` 처음 값은 `True`여야 함.", a[0].lineno, "따옴표 없이, 첫 글자만 대문자.")
    if not c.event_for:
        yield E("`while` 안에 `for event in pygame.event.get()`이 없음.", c.main.lineno, "이게 없으면 창이 '응답 없음'이 됨.")
        return
    q = c.compares("QUIT", "event")
    if not q:
        yield E("X 버튼(`pygame.QUIT`) 검사가 없음.", c.event_for.lineno, "`event.type`이 `pygame.QUIT`인지 `==`로 묻기.")
    f = c.assigns("running", "loop")
    if not f:
        yield E("X를 눌러도 `running`이 False로 안 바뀜.", q[0].lineno if q else None, "`if` 안에서 `running`에 False 넣기.")
    elif c.lit(f[0].value) is not False:
        yield E("X를 누르면 `running`은 `False`가 돼야 함.", f[0].lineno)
    elif q and not any(p.__class__.__name__ == "If" for p in c.up(f[0])):
        yield E("`running = ...`이 `if` 밖에 있음. 켜자마자 꺼짐.", f[0].lineno, "`if` 아래로 4칸 들여쓰기.")


def s_tick(c):
    k = c.call("time.Clock")
    if not k:
        yield E("시계(`pygame.time.Clock()`)가 없음.", None, "`while` 위에서 `clock`이라는 이름에 담기.")
    elif c.in_loop(k[0]):
        yield E("시계는 `while` 위에서 한 번만 만들어야 함.", k[0].lineno, "안에서 만들면 매번 새 시계라 속도가 안 맞춰짐.")
    f = c.call("display.flip", "loop") or c.call("display.update", "loop")
    if not f:
        yield E("화면 갱신 `flip()`이 `while` 안에 없음.", None, "`pygame.display.flip()`은 괄호 안이 비어 있음.")
    yield from outside_event(c, f, "`flip()`")
    t = c.call("tick", "loop")
    if not t:
        yield E("`tick`이 `while` 안에 없음.", None, "시계 이름 뒤에 점(.) 찍고 `tick`.")
        return
    yield from outside_event(c, t, "`tick`")
    v = c.lit(t[0].args[0]) if t[0].args else None
    if v != 60:
        yield E("`tick` 괄호 안은 60이어야 함.", t[0].lineno, "1초에 최대 60번이라는 뜻.")


def s_fill(c):
    f = [n for n in c.call("fill", "loop") if dotted(n.func).startswith("screen")]
    if not f:
        yield E("`while` 안에서 화면을 안 칠함.", None, "`screen` 뒤에 점(.) 찍고 `fill`.")
        return
    yield from outside_event(c, f, "`fill`")
    yield from before_flip(c, f[0], "칠하기")


def s_dolphin(c):
    yield from top(c, "dolphin", None, "네모(`Rect`)를 담을 이름.")
    r = [a for a in c.assigns("dolphin") if a.value is not None and c.uses(a.value, "Rect")]
    if not r:
        yield E("`dolphin`에 `pygame.Rect`를 안 담음.", None, "`pygame.Rect(왼쪽, 위, 가로, 세로)` 모양.")
    else:
        v = [c.lit(x) for x in r[0].value.args]
        if len(v) == 4 and None not in v and v != [200, 360, 96, 64]:
            yield E(f"네모 숫자는 200, 360, 96, 64여야 함. 지금은 {', '.join(map(str, v))}.", r[0].lineno, "순서: 왼쪽, 위, 가로, 세로.")
    yield from drew(c, "dolphin", "돌고래 네모")
    d = [n for n in c.call("draw.rect", "loop") if len(n.args) >= 3 and c.uses(n.args[2], "dolphin")]
    f = c.call("fill", "loop")
    if d and f and d[0].lineno < f[0].lineno:
        yield E("돌고래를 먼저 그리고 바다로 덮어 버림.", d[0].lineno, "먼저 그린 게 뒤로 감. `fill` → 돌고래 순서.")


def s_jump(c):
    yield from top(c, "ground_y", 360)
    yield from top(c, "vel_y", 0)
    if not [a for a in c.assigns("do_jump", "after")]:
        yield E("`do_jump`를 `while` 시작에서 False로 안 돌림.", None, "`while` 바로 아래, `for event` 위에 `do_jump = False`. 없으면 한 번 누르고 계속 뜀.")
    yield from key(c, "K_SPACE", "do_jump")
    i = c.ifs("do_jump", None, "after")
    if not i:
        yield E("`for event` 밑에서 `do_jump`를 안 물어봄.", None, "`do_jump`가 True이고 돌고래가 `ground_y`에 있으면 뛰기.")
    else:
        if not c.uses(i[0].test, "ground_y"):
            yield E("공중에서도 또 뛸 수 있음.", i[0].lineno, "`and`로 돌고래 높이가 `ground_y`와 같은지도 묻기.")
        if not any(c.has_num(a, -22) for a in c.assigns("vel_y", "loop")):
            yield E("뛸 때 `vel_y`가 -22가 안 됨.", i[0].lineno, "위로 가려면 마이너스.")
    g = [a for a in c.assigns("vel_y", "after") if c.has_num(a, 1) and not any(p.__class__.__name__ == "If" and c.uses(p.test, "do_jump") for p in c.up(a))]
    if not g:
        yield E("중력이 없음. `vel_y`가 매번 1씩 안 커짐.", None, "`while` 안, `for` 밖에서 1 더하기.")
    if not [a for a in c.assigns("dolphin.y", "after") if c.uses(a.value, "vel_y")]:
        yield E("`dolphin.y`에 `vel_y`를 안 더함.", None, "속도만큼 위치가 바뀌어야 움직임.")
    if not [a for a in c.assigns("dolphin.y", "loop") if c.uses(a.value, "ground_y")]:
        yield E("바닥에 닿아도 안 멈춤.", None, "`dolphin.y`가 `ground_y` 이상이면 `ground_y`로 맞추고 `vel_y`는 0.")


def s_lane(c):
    if not c.assigns("do_move", "after"):
        yield E("`do_move`를 `while` 시작에서 False로 안 돌림.", None, "`do_jump = False` 옆에 하나 더.")
    yield from key(c, "K_DOWN", "do_move")
    a = c.assigns("ground_y", "loop")
    if not any(c.has_num(x, 560) for x in a):
        yield E("`ground_y`가 560(아래)으로 안 바뀜.", a[0].lineno if a else None, "지금 360이면 560으로.")
    if not any(c.has_num(x, 360) for x in a):
        yield E("`ground_y`가 다시 360(중간)으로 안 돌아옴.", a[0].lineno if a else None, "아니면(`else`) 360으로.")
    if not any(c.has_num(x, 20) for x in c.assigns("dolphin.y", "loop")):
        yield E("아래에서 위로 20씩 올라가는 줄이 없음.", None, "`dolphin.y`가 `ground_y`보다 크면 20씩 빼기. 아니면(`else`) 원래 중력 코드.")
    if not any(c.has_num(x, -30) for x in c.assigns("vel_y", "loop")):
        yield E("아래에서 뛸 때 `vel_y`가 -30이 안 됨.", None, "점프하는 `if` 안에서 `ground_y`가 560이면 -30, 아니면 -22.")


def s_cool(c):
    if not [a for a in c.assigns("now", "loop") if a.value is not None and "get_ticks" in dotted(a.value.func if hasattr(a.value, "func") else a.value)]:
        yield E("`now`에 지금 시간을 안 담음.", None, "`while` 바로 아래에서 `pygame.time.get_ticks()`를 `now`에.")
    yield from top(c, "move_time")
    q = [n for n in c.compares("move_time", "loop")]
    if not q:
        yield E("지난 시간을 안 물어봄.", None, "`now - move_time`이 500 이상인지.")
    elif not c.has_num(q[0], 500):
        yield E("이동 쿨타임은 500(0.5초)이어야 함.", q[0].lineno)
    if not c.assigns("move_time", "loop"):
        yield E("이동한 시간을 `move_time`에 안 적음.", q[0].lineno if q else None, "이동할 때 `move_time`에 `now` 넣기.")


def s_dash(c):
    yield from top(c, "speed", 8)
    yield from top(c, "dash_time", -2000)
    if not c.assigns("do_dash", "after"):
        yield E("`do_dash`를 `while` 시작에서 False로 안 돌림.", None, "다른 두 개 옆에 하나 더.")
    yield from key(c, "K_RIGHT", "do_dash")
    q = c.compares("dash_time", "loop")
    if not any(c.has_num(n, 2000) for n in q):
        yield E("돌진 쿨타임 2000(2초) 검사가 없음.", q[0].lineno if q else None, "이동 쿨타임과 같은 방법.")
    if not any(c.has_num(n, 300) for n in q):
        yield E("돌진 시간 300(0.3초) 검사가 없음.", q[0].lineno if q else None, "`now - dash_time`이 300보다 작으면 돌진 중.")
    a = c.assigns("speed", "loop")
    if not any(c.has_num(x, 20) for x in a):
        yield E("돌진 중 `speed`가 20이 안 됨.", None, "돌진 중이면 20, 아니면(`else`) 8.")
    elif len(a) < 2:
        yield E("돌진이 끝나도 `speed`가 안 돌아옴.", a[0].lineno, "`else`에서 8로.")


def s_btn(c):
    for n in ("btn_jump", "btn_move", "btn_dash"):
        yield from top(c, n, None, "버튼 네모.")
    if not c.attr("MOUSEBUTTONDOWN", "event"):
        yield E("마우스 누름(`pygame.MOUSEBUTTONDOWN`) 검사가 없음.", None, "`for event` 안에서 `event.type`과 비교.")
    k = c.call("collidepoint", "event")
    if len(k) < 3:
        yield E(f"버튼 3개 중 {len(k)}개만 검사함.", k[0].lineno if k else None, "버튼마다 `collidepoint(event.pos)`로 묻기.")
    for n, k in (("btn_jump", "점프 버튼"), ("btn_move", "이동 버튼"), ("btn_dash", "돌진 버튼")):
        yield from drew(c, n, k)


def s_spawn(c):
    if not any(n.__class__.__name__ in ("Import", "ImportFrom") and "random" in [a.name for a in n.names] + [getattr(n, "module", "")] for n in c.nodes):
        yield E("`random`을 안 꺼냄.", None, "맨 위에서 `import`.")
    yield from top(c, "obstacles", None, "빈 목록 `[]`.")
    yield from top(c, "spawn_time")
    q = c.compares("spawn_time", "loop")
    if not q:
        yield E("1.5초가 지났는지 안 물어봄.", None, "`now - spawn_time`이 1500 이상인지.")
    if not c.assigns("spawn_time", "loop"):
        yield E("나온 시간을 `spawn_time`에 안 적음. 한꺼번에 쏟아짐.", q[0].lineno if q else None, "나올 때 `spawn_time`에 `now` 넣기.")
    a = [n for n in c.call("append", "loop") if dotted(n.func).startswith("obstacles")]
    if not a:
        yield E("`obstacles`에 안 넣음.", None, "`obstacles` 뒤에 점(.) 찍고 `append`.")
        return
    if not c.text("kind") or not c.text("rect"):
        yield E("장애물 묶음에 `\"kind\"`나 `\"rect\"`가 없음.", a[0].lineno, "`{\"kind\": 종류 이름, \"rect\": 네모}` 모양.")
    if not c.text("harpoon"):
        yield E("작살 종류 이름 `\"harpoon\"`이 없음.", a[0].lineno)
    if q and not any(p.__class__.__name__ == "If" for p in c.up(a[0])):
        yield E("`append`가 `if` 밖에 있음. 1초에 60개씩 나옴.", a[0].lineno, "`if` 아래로 들여쓰기.")


def s_moveobs(c):
    f = c.fors("obstacles")
    if not f:
        yield E("`obstacles`를 하나씩 꺼내는 `for`가 없음.", None, "`for o in obstacles:` 모양.")
        return
    b = [n for x in f for n in c.nodes if n.__class__.__name__ in ("Assign", "AugAssign") and x in list(c.up(n))]
    if not any(c.uses(n, "speed") for n in b):
        yield E("장애물이 `speed`만큼 왼쪽으로 안 감.", f[0].lineno, "`x`에서 `speed` 빼기.")
    if not any(f[0] in list(c.up(n)) or any(x in list(c.up(n)) for x in f) for n in c.call("draw.rect", "loop") + c.blits()):
        yield E("장애물을 안 그림.", f[0].lineno, "`for` 안에서 하나씩 그리기.")
    if not [a for a in c.assigns("obstacles", "loop")] and not [n for n in c.call("remove", "loop") if dotted(n.func).startswith("obstacles")]:
        yield E("화면 밖으로 나간 장애물을 안 지움.", None, "오른쪽 끝이 0보다 큰 것만 남긴 목록으로 바꾸기. 안 지우면 점점 느려짐.")


def s_kinds(c):
    for k, n in (("harpoon", "작살"), ("tornado", "토네이도"), ("net", "그물"), ("rock", "바위")):
        if len([x for x in c.text(k)]) < 1:
            yield E(f"{n} `\"{k}\"`이 없음.", None, "종류 이름을 똑같이 적기.")
    a = [n for n in c.call("append", "loop") if dotted(n.func).startswith("obstacles")]
    if not c.call("random.choice") and not c.call("choice"):
        yield E("종류를 랜덤으로 안 뽑음.", None, "`random.choice([...])`에 종류 이름 4개.")
    if not c.assigns("kind", "loop"):
        yield E("뽑은 종류를 `kind`에 안 담음.", a[0].lineno if a else None)
    if len(c.ifs("kind")) < 3 and len(a) < 4:
        yield E("종류마다 다른 네모를 안 만듦.", a[0].lineno if a else None, "`if`, `elif`, `elif`, `else`로 네모 4가지.")


def s_notes(c):
    yield from top(c, "notes", None, "주파수를 담을 빈 목록.")
    r = [n for n in c.call("range") if c.has_num(n, 52)]
    if not r:
        yield E("52번 반복하는 `for`가 없음.", None, "`for i in range(횟수):` 모양.")
    a = [n for n in c.call("append") if dotted(n.func).startswith("notes")]
    if not a:
        yield E("`notes`에 안 넣음.", r[0].lineno if r else None)
    elif c.main and c.main in list(c.up(a[0])):
        yield E("주파수는 `while` 위에서 한 번만 놓아야 함.", a[0].lineno, "`while` 안이면 끝없이 늘어남.")
    f = c.fors("notes")
    if not f:
        yield E("`while` 안에서 `notes`를 하나씩 안 꺼냄.", None, "장애물과 같은 방법. 움직이고 그리기.")
    elif not any(c.uses(n, "speed") and f[0] in list(c.up(n)) for n in c.nodes if n.__class__.__name__ in ("Assign", "AugAssign")):
        yield E("주파수가 왼쪽으로 안 감.", f[0].lineno, "`speed`만큼 빼기.")


def s_heals(c):
    yield from top(c, "heals", None, "회복 작살을 담을 목록.")
    if not c.call("randint"):
        yield E("개수를 랜덤으로 안 정함.", None, "`random.randint(1, 2)`는 1 또는 2.")
    if not [n for n in c.call("append") if dotted(n.func).startswith("heals")]:
        yield E("`heals`에 안 넣음.")
    if not c.fors("heals"):
        yield E("`while` 안에서 `heals`를 하나씩 안 꺼냄.", None, "주파수와 같은 방법.")


def s_hit(c):
    yield from top(c, "hp", 3)
    k = [n for n in c.call("colliderect", "loop") + c.call("overlap", "loop") if any(x in list(c.up(n)) for x in c.fors("obstacles"))]
    if not k:
        yield E("장애물과 부딪혔는지 안 물어봄.", None, "`for o in obstacles` 안에서 `dolphin.colliderect(네모)`.")
        return
    if not c.assigns("hp", "loop"):
        yield E("부딪혀도 `hp`가 안 줄어듦.", k[0].lineno, "`if` 안에서 1 빼기.")
    if not c.call("print", "loop") and not c.compares("hit_time", "loop"):
        yield E("확인용 `print`가 없음.", k[0].lineno, "부딪히면 `hp`를 `print`로 찍어 보기.")


def s_inv(c):
    yield from top(c, "hit_time", -1000)
    q = c.compares("hit_time", "loop")
    if not any(c.has_num(n, 1000) for n in q):
        yield E("1000(1초) 무적 검사가 없음.", q[0].lineno if q else None, "부딪힘 `if`에 `and`로 `now - hit_time`이 1000 이상인지 붙이기.")
    if not c.assigns("hit_time", "loop"):
        yield E("맞은 시간을 `hit_time`에 안 적음.", q[0].lineno if q else None, "맞을 때 `hit_time`에 `now` 넣기.")


def s_collect(c):
    yield from top(c, "score", 0)
    f = c.fors("notes")
    if not f or not any(f[0] in list(c.up(n)) for n in c.call("colliderect", "loop")):
        yield E("주파수와 닿았는지 안 물어봄.", f[0].lineno if f else None, "`for` 안에서 `dolphin.colliderect(...)`.")
    r = [n for n in c.call("remove", "loop") if dotted(n.func).startswith("notes")]
    if not r:
        yield E("먹은 주파수를 안 지움.", None, "`notes` 뒤에 점(.) 찍고 `remove`.")
    elif f and f[0].iter.__class__.__name__ == "Name":
        yield E("지우면서 돌 때는 복사본을 써야 함.", f[0].lineno, "`for` 줄의 목록 뒤에 `[:]` 붙이기. 안 붙이면 하나씩 건너뜀.", "for c in coins[:]:\n    coins.remove(c)")
    a = c.assigns("score", "loop")
    if not any(c.has_num(x, 100) for x in a):
        yield E("먹어도 `score`가 100 안 오름.", a[0].lineno if a else None)


def s_heal(c):
    f = c.fors("heals")
    if not f or not any(f[0] in list(c.up(n)) for n in c.call("colliderect", "loop")):
        yield E("회복 작살과 닿았는지 안 물어봄.", f[0].lineno if f else None)
    if not [n for n in c.call("remove", "loop") if dotted(n.func).startswith("heals")]:
        yield E("먹은 회복 작살을 안 지움.")
    a = c.assigns("hp", "loop")
    if len(a) < 2:
        yield E("먹어도 `hp`가 안 오름.", None, "`min(hp + 1, 3)`이면 3을 안 넘음.")
    if not c.call("min", "loop") and not [n for n in c.compares("hp", "loop") if c.has_num(n, 3)]:
        yield E("`hp`가 3을 넘을 수 있음.", a[-1].lineno if a else None, "`min(둘 중, 작은 값)`을 쓰기.")


def s_score(c):
    if not (c.call("SysFont", "top") or c.call("font.Font", "top")):
        yield E("글꼴 `font`가 없음.", None, "`while` 위에서 `pygame.font.SysFont(\"글꼴\", 크기)`.")
    r = [n for n in c.call("render", "loop") if c.uses(n, "score")]
    if not r:
        yield E("`score`를 글자 그림으로 안 만듦.", None, "`font.render(f\"점수 {변수}\", True, 색)` 모양.")
    elif not c.blits():
        yield E("글자 그림을 화면에 안 붙임.", r[0].lineno, "`screen.blit(글자 그림, (왼쪽, 위))`.")
    else:
        b = [n for n in c.blits() if n.lineno >= r[0].lineno]
        yield from before_flip(c, b[-1] if b else c.blits()[-1], "글자 붙이기")


def s_hearts(c):
    f = [n for n in c.fors("range") if c.has_num(n.iter, 3)]
    if not f:
        yield E("3번 반복하는 `for`가 `while` 안에 없음.", None, "`for i in range(3):` 모양.")
        return
    if not any(f[0] in list(c.up(n)) or any(x in list(c.up(n)) for x in f) for n in c.compares("hp", "loop")):
        yield E("`i`가 `hp`보다 작은지 안 물어봄.", f[0].lineno, "작으면 찬 하트, 아니면 빈 하트.")


def s_breath(c):
    yield from top(c, "breath", 100)
    a = c.assigns("breath", "loop")
    if not any(c.has_num(x, 0.1) for x in a):
        yield E("숨이 매번 0.1씩 안 줄어듦.", a[0].lineno if a else None)
    if not any(c.has_num(x, 100) for x in a):
        yield E("물 위에서 숨이 100으로 안 차오름.", None, "`dolphin.y`가 160보다 작으면 물 위.")
    if not [n for n in c.compares("dolphin.y", "loop") if c.has_num(n, 160)]:
        yield E("물 위(160보다 작음)인지 안 물어봄.", None)
    if not [n for n in c.call("draw.rect", "loop") if any(c.uses(x, "breath") for x in n.args)]:
        yield E("숨 막대를 안 그림.", None, "네모의 가로 길이에 `breath`를 쓰기.")


def s_over(c):
    a = c.assigns("state", "top")
    if not a:
        yield E("`state` 변수가 없음.", None, "`while` 위에서 처음 값 `\"play\"`.")
        return
    yield from state_if(c, "play")
    p = c.ifs("state", "play")
    if p:
        ob = c.fors("obstacles")
        if ob and not any(x in list(c.up(ob[0])) for x in p):
            yield E("움직이는 코드가 `if state == \"play\":` 안에 없음.", ob[0].lineno, "`for event`가 끝난 다음 줄부터 `flip()` 바로 위까지 전부 선택하고 Tab 한 번.")
        f = c.call("display.flip", "loop")
        if f and any(x in list(c.up(f[0])) for x in p):
            yield E("`flip()`은 `if state` 밖에 있어야 함.", f[0].lineno, "`flip`, `tick`은 항상 실행돼야 함. Shift+Tab으로 당기기.")
        if c.event_for and any(x in list(c.up(c.event_for)) for x in p):
            yield E("`for event`는 `if state` 밖에 있어야 함.", c.event_for.lineno, "안에 있으면 게임 오버 때 창을 못 닫음.")
    yield from state_set(c, "over", "`hp`나 `breath`가 0 이하일 때.")
    if not [n for n in c.compares("hp", "loop") if c.has_num(n, 0, 1)]:
        yield E("`hp`가 0 이하인지 안 물어봄.")
    if not [n for n in c.compares("breath", "loop") if c.has_num(n, 0)]:
        yield E("`breath`가 0 이하인지 안 물어봄.", None, "`or`로 같이 묻기.")


def s_overtext(c):
    yield from state_if(c, "over")
    i = c.ifs("state", "over")
    inside = [n for n in c.call("render", "loop") if any(x in list(c.up(n)) for x in i)]
    if i and not inside:
        yield E("게임 오버 글씨가 없음.", i[0].lineno, "`if` 안에서 `font.render` 하고 `blit`.")
    if i and not any(any(x in list(c.up(n)) for x in i) for n in c.call("fill", "loop")):
        yield E("화면을 검게 안 칠함.", i[0].lineno, "검정은 (0, 0, 0).")
    if inside and not any(c.uses(n, "score") for n in inside):
        yield E("게임 오버 화면에 점수가 없음.", inside[0].lineno)


def s_func(c):
    names = [n for n in c.nodes if n.__class__.__name__ == "FunctionDef"]
    for want, lst in (("make_notes", "notes"), ("make_heals", "heals")):
        d = [n for n in names if n.name == want]
        if not d:
            yield E(f"`{want}` 함수가 없음.", None, f"`def {want}():` 모양. 안에 원래 코드를 넣기.")
            continue
        if not any(x.__class__.__name__ == "Return" and x.value is not None for x in c.walk(d[0])):
            yield E(f"`{want}`가 결과를 안 돌려줌.", d[0].lineno, "마지막 줄에 `return 목록`.")
        k = [n for n in c.call(want)]
        if not k:
            yield E(f"`{want}()`를 안 부름.", d[0].lineno, f"`{lst}`에 `{want}()` 결과를 담기.")


def s_retry(c):
    yield from key(c, "K_r")
    i = [n for n in c.ifs("state", "over", "event")]
    if not i:
        yield E("게임 오버일 때만 되게 안 함.", None, "`state`가 `\"over\"`이고 `event.key`가 `pygame.K_r`일 때.")
    for v in ("hp", "breath", "score", "obstacles", "notes", "heals"):
        if not c.assigns(v, "event"):
            yield E(f"다시 시작할 때 `{v}`이 처음으로 안 돌아감.", i[0].lineno if i else None, "`while` 위에서 정한 처음 값을 다시 넣기.")
    if not [a for a in c.assigns("state", "event") if c.lit(a.value) == "play"]:
        yield E("`state`가 다시 `\"play\"`로 안 바뀜.", i[0].lineno if i else None)


def s_distance(c):
    yield from top(c, "distance", 0)
    if not [a for a in c.assigns("distance", "loop") if c.uses(a, "speed")]:
        yield E("`distance`에 `speed`를 안 더함.", None, "`if state == \"play\":` 안에서 매번 더하기.")
    if not [n for n in c.compares("distance", "loop") if c.has_num(n, 27500)]:
        yield E("27500만큼 갔는지 안 물어봄.")
    yield from state_set(c, "artifact", "27500 이상 갔을 때.")
    if not c.assigns("distance", "event"):
        yield E("다시 시작할 때 `distance`가 0으로 안 돌아감.", None, "R 키 코드에 한 줄 추가.")


def s_fade(c):
    yield from top(c, "cover", None, "화면을 덮을 검은 판.")
    yield from top(c, "fade", 255)
    yield from state_if(c, "artifact")
    if not [a for a in c.assigns("fade", "loop") if c.has_num(a, 4)]:
        yield E("`fade`가 매번 4씩 안 줄어듦.", None, "`max(fade - 4, 0)`이면 0 밑으로 안 감.")
    if not c.call("set_alpha", "loop"):
        yield E("검은 판의 진하기를 안 바꿈.", None, "`cover.set_alpha(fade)`.")
    if not c.blits("cover"):
        yield E("검은 판을 화면에 안 덮음.", None, "맨 마지막에 붙이기.")


def s_clear(c):
    yield from top(c, "wait", 0)
    if not c.compares("fade", "loop") :
        yield E("다 밝아졌는지(`fade`가 0) 안 물어봄.")
    if not [n for n in c.compares("wait", "loop") if c.has_num(n, 120)]:
        yield E("120번(2초) 기다렸는지 안 물어봄.")
    yield from state_set(c, "clear", "2초 기다린 뒤.")
    yield from state_if(c, "clear")


def s_title(c):
    a = c.assigns("state", "top")
    if a and c.lit(a[0].value) != "title":
        yield E("`state` 처음 값이 `\"title\"`이 아님.", a[0].lineno)
    yield from key(c, "K_RETURN")
    yield from state_if(c, "title")
    yield from state_set(c, "select", "타이틀에서 엔터를 누르면.")


def s_level(c):
    yield from top(c, "base_speed", 8)
    yield from top(c, "spawn_gap", 1500)
    for k in ("K_1", "K_2", "K_3"):
        yield from key(c, k)
    yield from state_if(c, "select")
    for v in ("base_speed", "spawn_gap"):
        if len(c.assigns(v, "event")) < 2:
            yield E(f"난이도마다 `{v}`이 안 바뀜.")
    if not [x for x in c.assigns("speed", "loop") if c.uses(x.value, "base_speed")]:
        yield E("평소 속도가 아직 8로 고정됨.", None, "돌진 `else`의 8을 `base_speed`로.")
    if not [x for x in c.compares("spawn_time", "loop") if c.uses(x, "spawn_gap")]:
        yield E("장애물 간격이 아직 1500으로 고정됨.", None, "1500을 `spawn_gap`으로.")
    yield from state_set(c, "story", "1, 2, 3 중 하나를 누르면.")


def s_story(c):
    yield from top(c, "lines", None, "대사 목록.")
    yield from top(c, "line", 0)
    v = c.value("lines")
    if v is not None and len(v) < 2:
        yield E("대사가 2줄은 있어야 함.", c.assigns("lines")[0].lineno)
    yield from state_if(c, "story")
    if not c.assigns("line", "event"):
        yield E("엔터를 눌러도 다음 대사로 안 넘어감.", None, "`line`에 1 더하기.")
    if not [n for n in c.compares("line", "event") if c.call("len", "event")]:
        yield E("대사가 끝났는지 안 물어봄.", None, "`line`이 `len(lines)` 이상이면 끝.")
    if not [a for a in c.assigns("state", "event") if c.lit(a.value) == "play"]:
        yield E("대사가 끝나도 `\"play\"`로 안 바뀜.")


def s_bg(c):
    yield from loads(c, ["bg"])
    yield from top(c, "bg")
    b = c.blits("bg")
    if not b:
        yield E("배경을 화면에 안 붙임.", None, "`screen.fill` 자리에 `blit`.")
        return
    d = [n for n in c.call("draw.rect", "loop") if len(n.args) >= 3 and c.uses(n.args[2], "dolphin")] + [n for n in c.blits() if len(n.args) > 1 and c.uses(n.args[1], "dolphin")]
    p = [n for n in b if any(x in list(c.up(n)) for x in c.ifs("state", "play"))]
    if d and p and min(n.lineno for n in p) > max(n.lineno for n in d):
        yield E("배경이 돌고래를 덮어 버림.", p[0].lineno, "배경을 제일 먼저 그리기.")


def s_scroll(c):
    yield from top(c, "bg_x", 0)
    a = c.assigns("bg_x", "loop")
    if not any(c.uses(x, "speed") for x in a):
        yield E("`bg_x`에서 `speed`를 안 뺌.", None, "매번 왼쪽으로.")
    if not [n for n in c.compares("bg_x", "loop") if c.has_num(n, -1280)]:
        yield E("`bg_x`가 -1280까지 갔는지 안 물어봄.", None, "다 지나갔으면 다시 앞으로.")
    b = [n for n in c.blits("bg") if len(n.args) > 1 and c.uses(n.args[1], "bg_x")]
    if len(b) < 2:
        yield E(f"배경은 2장 이어 붙여야 함. 지금 {len(b)}장.", b[0].lineno if b else None, "한 장은 `bg_x`에, 한 장은 `bg_x + 1280`에.")


def s_swim(c):
    yield from loads(c, ["swim1", "swim2", "swim3", "swim4"])
    yield from top(c, "swim", None, "그림 4장 목록.")
    if not c.blits("swim"):
        yield E("돌고래 그림을 안 붙임.", None, "`swim[0]`을 `dolphin` 자리에 `blit`.")
    d = [n for n in c.call("draw.rect", "loop") if len(n.args) >= 3 and dotted(n.args[2]) == "dolphin"]
    if d:
        yield E("돌고래 네모가 아직 남아 있음.", d[0].lineno, "`draw.rect` 줄은 지우기. `dolphin` 변수는 남기기.")


def s_anim(c):
    yield from top(c, "frame", 0)
    if not [a for a in c.assigns("frame", "loop") if c.has_num(a, 0.15)]:
        yield E("`frame`이 매번 0.15씩 안 커짐.")
    s = [n for n in c.nodes if n.__class__.__name__ == "Subscript" and dotted(n.value) == "swim" and c.uses(n.slice, "frame")]
    if not s:
        yield E("그림 번호에 `frame`을 안 씀.", None, "`swim[...]` 안을 `frame`으로 계산하기.")
        return
    if not c.uses(s[0].slice, "int"):
        yield E("그림 번호가 소수가 됨.", s[0].lineno, "`int()`로 소수점 버리기.")
    if not c.has_num(s[0].slice, 4):
        yield E("4장이 끝나면 처음으로 안 돌아감.", s[0].lineno, "`% 4`는 4로 나눈 나머지라 0~3만 나옴.")


def s_img(c):
    yield from loads(c, ["jump", "dash", "hit"])
    a = c.assigns("img", "loop")
    if len(a) < 4:
        yield E(f"`img`에 담는 그림은 4가지여야 함. 지금 {len(a)}가지.", a[0].lineno if a else None, "먼저 헤엄 그림, 그다음 `if`로 점프, 돌진, 맞음.")
    b = [n for n in c.blits() if n.args and dotted(n.args[0]) == "img"]
    if not b:
        yield E("`img`를 화면에 안 붙임.", None, "`swim[...]` 자리에 `img`.")
    f = c.fors("obstacles")
    if a and f and a[0].lineno > f[0].lineno:
        yield E("그림 고르는 코드는 장애물 `for`보다 위에 있어야 함.", a[0].lineno, "나중에 충돌 판정에서 `img`를 씀.")


def s_obsimg(c):
    yield from loads(c, ["harpoon", "tornado1", "net", "rock"])
    yield from top(c, "imgs", None, "`{\"이름\": 그림}` 묶음.")
    f = c.fors("obstacles")
    if not [n for n in c.assigns("pic", "loop") if c.uses(n.value, "imgs")]:
        yield E("장애물 종류에 맞는 그림을 `pic`에 안 담음.", f[0].lineno if f else None, "`imgs[종류]`로 꺼내기.")
    if not c.blits("pic"):
        yield E("`pic`을 화면에 안 붙임.", f[0].lineno if f else None, "`draw.rect` 자리에 `blit`. 위치는 장애물의 네모.")


def s_tornado(c):
    yield from loads(c, ["tornado1", "tornado2", "tornado3"])
    yield from top(c, "tornado", None, "그림 3장 목록.")
    if not [n for n in c.assigns("pic", "loop") if c.uses(n.value, "tornado") and c.uses(n.value, "frame")]:
        yield E("토네이도 그림이 안 바뀜.", None, "종류가 `\"tornado\"`면 `pic`에 `tornado[...]`. 번호는 헤엄과 같은 방법, 3장.")


def s_items(c):
    yield from loads(c, ["note", "heal", "artifact", "heart", "heart_empty"])
    for n, k in (("note_img", "주파수"), ("heal_img", "회복 작살"), ("artifact_img", "아티팩트"), ("heart", "하트"), ("heart_empty", "빈 하트")):
        yield from top(c, n)
        if not c.blits(n):
            yield E(f"{k} 그림을 화면에 안 붙임.", None, f"네모 그리던 자리에 `{n}`을 `blit`.")


def s_uiimg(c):
    yield from loads(c, ["shrimp", "btn_jump", "btn_move", "btn_dash"])
    if len(c.blits()) < 4 or not c.blits("shrimp"):
        yield E("새우 그림을 화면에 안 붙임.", None, "`shrimp`를 새우 대사 화면에 `blit`.")
    for n, k in (("btn_jump", "점프"), ("btn_move", "이동"), ("btn_dash", "돌진")):
        if not [b for b in c.blits() if len(b.args) > 1 and c.uses(b.args[1], n)]:
            yield E(f"{k} 버튼 그림을 안 붙임.", None, f"위치는 `{n}` 네모 그대로.")


def s_mask(c):
    m = c.call("mask.from_surface")
    if len(m) < 2:
        yield E(f"mask는 돌고래와 장애물 2개가 필요함. 지금 {len(m)}개.", m[0].lineno if m else None, "`pygame.mask.from_surface(그림)`.")
    o = c.call("overlap", "loop")
    if not o:
        yield E("`overlap`으로 안 물어봄.", None, "`colliderect` 자리에 `돌고래 mask.overlap(장애물 mask, 거리)`.")
    elif len(o[0].args) < 2:
        yield E("`overlap`에 거리가 빠짐.", o[0].lineno, "거리는 (가로 차이, 세로 차이).")


def s_bgm(c):
    if not [n for n in c.call("music.load") if c.uses_text(n, "bgm")]:
        yield E("배경음을 안 불러옴.", None, "`pygame.mixer.music.load(\"sounds/bgm.mp3\")`처럼.")
    p = c.call("music.play")
    if not p:
        yield E("배경음을 안 틂.")
    elif c.main and c.main in list(c.up(p[0])) and not any(x.__class__.__name__ == "If" for x in c.up(p[0])):
        yield E("배경음은 `while` 위에서 한 번만 틀기.", p[0].lineno, "`while` 안이면 계속 처음부터 다시 나옴.")
    elif not c.has_num(p[0], -1):
        yield E("노래가 한 번만 나오고 끝남.", p[0].lineno, "`play(-1)`은 끝없이 반복.")


def s_sfx(c):
    names = ["jump", "dash", "hit", "note", "heal", "clear", "over"]
    yield from loads(c, names, "mixer.Sound")
    p = [n for n in c.call("play", "loop") if "music" not in dotted(n.func)]
    if len(p) < 7:
        yield E(f"소리 7개 중 {len(p)}개만 틂.", p[-1].lineno if p else None, "점프, 돌진, 맞음, 주파수, 회복, 클리어, 게임 오버. 각각 일이 생기는 `if` 안에서 `.play()`.")


# ---------------------------------------------------------------- 단계 내용
def S(group, title, explain, example, after, todo, look, commit, check, files=()):
    return dict(group=group, title=title, explain=explain, example=example, after=after, todo=todo, look=look, commit=commit, check=check, files=list(files))


STEPS = [
    # ===== 1. 창·루프
    S(0, "도구 꺼내기",
      ["`import`는 도구 상자를 꺼냄.", "점(.)은 '그 안의', 괄호 `()`는 '실행'이라는 뜻.", "pygame은 꺼낸 다음 `init`으로 켜야 함."],
      "import random\nrandom.seed()", "random 상자를 꺼내고, 그 안의 seed를 실행함.",
      ["`pygame`을 꺼내기", "그 안의 `init`을 실행하기"],
      ["실행해도 오류 글이 없음"], "pygame 불러오기", s_import),
    S(0, "창 만들기",
      ["`set_mode`는 게임 창을 만듦.", "크기는 (가로, 세로). 괄호가 두 겹인 것 조심.", "만든 창은 이름에 담아 둬야 나중에 그릴 수 있음."],
      "import pygame\npygame.init()\nroom = pygame.display.set_mode((400, 300))", "가로 400, 세로 300 창이 생기고 이름은 room.",
      ["1280×720 창을 만들어 `screen`에 담기"],
      ["창이 번쩍 떴다 바로 꺼짐 (지금은 이게 정상)"], "게임 창 만들기 1280x720", s_window),
    S(0, "게임 루프",
      ["`while`은 조건이 True인 동안 계속 반복함. 게임은 이 반복으로 살아 있음.", "`pygame.event.get()`은 키보드, 마우스, X 버튼 소식 목록.", "`for`로 하나씩 꺼내 봄. X 버튼 소식은 `pygame.QUIT`."],
      "playing = True\nwhile playing:\n    for fruit in [\"사과\", \"배\"]:\n        if fruit == \"배\":\n            playing = False", "과일을 하나씩 꺼내다가 배가 나오면 반복이 끝남.",
      ["`running`을 True로 만들기", "`running`인 동안 반복하기", "안에서 `event`를 하나씩 꺼내기 (`for event in ...`)", "`event.type`이 `pygame.QUIT`이면 `running`을 False로"],
      ["검은 창이 계속 떠 있음", "X를 누르면 꺼짐"], "게임 루프와 창 닫기 추가", s_loop),
    S(0, "화면 갱신, 60FPS",
      ["`pygame.display.flip()`은 그린 것을 화면에 보여 줌. 괄호 안은 비움.", "`Clock`은 시계. `tick(숫자)`는 1초에 최대 그만큼만 반복하게 맞춤.", "둘 다 `while` 안 맨 아래, `for`와 같은 줄 맞춤."],
      "timer = pygame.time.Clock()   # while 위\ntimer.tick(30)                # while 안 맨 아래", "1초에 최대 30번 반복함.",
      ["시계 `clock`을 `while` 위에서 만들기", "`while` 안 맨 아래에서 화면 갱신하기", "그다음 줄에서 60으로 맞추기"],
      ["겉모습은 그대로", "컴퓨터 팬이 조용함"], "화면 갱신과 60FPS 고정", s_tick),
    S(0, "바다색 칠하기",
      ["`fill`은 화면 전체를 한 색으로 칠함.", "색은 (빨강, 초록, 파랑). 0~255.", "매번 새로 칠해야 앞에 그린 게 지워짐."],
      "screen.fill((255, 200, 0))   # while 안, flip 위", "화면이 노란색이 됨.",
      ["바다색 (10, 40, 90)으로 칠하기", "`flip()`보다 위에"],
      ["창이 짙은 파란색"], "바다색 배경 칠하기", s_fill),

    # ===== 2. 캐릭터 이동
    S(1, "돌고래 네모",
      ["그림은 나중에. 지금은 네모로 만듦.", "`pygame.Rect(왼쪽, 위, 가로, 세로)`는 네모 자리를 기억함.", "`draw.rect(화면, 색, 네모)`로 그림. 나중에 그린 게 앞에 보임."],
      "box = pygame.Rect(50, 80, 30, 30)                 # while 위\npygame.draw.rect(screen, (255, 0, 0), box)        # while 안", "왼쪽 50, 위 80 자리에 빨간 네모.",
      ["`dolphin` 네모 만들기: 200, 360, 96, 64", "하늘색 (100, 180, 230)으로 그리기", "`fill` 아래, `flip` 위에"],
      ["왼쪽 가운데에 하늘색 네모"], "돌고래 네모 그리기", s_dolphin),
    S(1, "점프",
      ["위로 갈수록 y가 작아짐. 그래서 위로 뛰려면 속도가 마이너스.", "매번 속도에 1을 더하면 저절로 다시 떨어짐. 이게 중력.", "키를 누르면 바로 뛰지 말고 '눌렀음' 표시만 켜 둠. 나중에 버튼도 같은 표시를 씀."],
      "floor = 500                                  # while 위\nball_v = 0\n\ndo_kick = False                              # while 바로 아래\nfor event in pygame.event.get():\n    if event.type == pygame.KEYDOWN:\n        if event.key == pygame.K_k:\n            do_kick = True\n\nif do_kick and ball.y == floor:              # for 밖\n    ball_v = -15\nball_v = ball_v + 1\nball.y = ball.y + ball_v\nif ball.y >= floor:\n    ball.y = floor\n    ball_v = 0",
      "K를 누르면 공이 튀었다가 바닥에 멈춤.",
      ["`ground_y`는 360, `vel_y`는 0으로 만들기", "스페이스(`pygame.K_SPACE`)를 누르면 `do_jump`를 True로", "`ground_y`에 있을 때만 `vel_y`를 -22로", "중력 1, 떨어지면 `ground_y`에서 멈추기"],
      ["스페이스를 누르면 네모가 뜀", "공중에서 또 눌러도 안 뜀", "원래 자리로 돌아옴"], "점프와 중력 추가", s_jump),
    S(1, "중간↔아래 이동",
      ["`ground_y`를 바꾸면 돌고래가 쉬는 높이가 바뀜.", "내려갈 때는 중력이 알아서 떨어뜨림.", "올라갈 때는 조금씩 빼야 부드럽게 올라감."],
      "if do_switch:                    # 불 켜기/끄기\n    if light == 0:\n        light = 100\n    else:\n        light = 0\n\nif ball.y > floor:               # 바닥보다 아래면\n    ball.y = ball.y - 5\nelse:\n    ball_v = ball_v + 1          # 원래 중력 코드는 여기로", "누를 때마다 0과 100을 오가고, 공은 5씩 올라옴.",
      ["아래 방향키(`pygame.K_DOWN`)를 누르면 `do_move`를 True로", "누를 때마다 `ground_y`가 360 ↔ 560", "`ground_y`보다 아래에 있으면 20씩 올라가기, 아니면 원래 중력", "560에서 뛸 때는 `vel_y`를 -30으로"],
      ["아래 방향키로 내려갔다 올라왔다 함", "아래에서 뛰면 더 높이 뜀"], "중간과 아래 이동 추가", s_lane),
    S(1, "이동 쿨타임",
      ["`pygame.time.get_ticks()`는 게임 켠 뒤 지난 시간. 1000이 1초.", "마지막으로 쓴 시간을 적어 두고, 지금 시간에서 빼면 얼마나 지났는지 나옴."],
      "shoot_time = 0                               # while 위\nnow = pygame.time.get_ticks()                # while 바로 아래\nif do_shoot and now - shoot_time >= 3000:\n    shoot_time = now\n    print(\"발사\")", "3초에 한 번만 발사됨.",
      ["`now`에 지금 시간 담기", "`move_time`을 0으로 만들기", "이동은 500(0.5초)이 지나야 되게"],
      ["아래 방향키를 마구 눌러도 0.5초에 한 번만 움직임"], "이동 쿨타임 0.5초 추가", s_cool),
    S(1, "돌진",
      ["돌진은 잠깐 빨라졌다 돌아오는 것.", "시작한 시간을 적고, 조금만 지났으면 빠르게, 아니면 평소대로.", "`speed`는 세상이 왼쪽으로 흐르는 속도. 곧 장애물이 이 값을 씀."],
      "boost_time = -5000                           # while 위\nif do_boost and now - boost_time >= 5000:\n    boost_time = now\nif now - boost_time < 1000:\n    power = 3\nelse:\n    power = 1", "누르면 1초 동안 힘이 3, 그 뒤 1. 5초에 한 번.",
      ["`speed`는 8, `dash_time`은 -2000으로 만들기", "오른쪽 방향키(`pygame.K_RIGHT`)로 `do_dash`를 True로", "쿨타임 2000, 돌진 시간 300", "돌진 중 `speed`는 20, 아니면 8"],
      ["아직 눈에는 안 보임", "`print(speed)`를 넣어 보면 8 → 20 → 8"], "돌진과 쿨타임 추가", s_dash),
    S(1, "화면 버튼",
      ["마우스를 누르면 `pygame.MOUSEBUTTONDOWN` 소식이 옴. 누른 자리는 `event.pos`.", "`네모.collidepoint(자리)`는 그 자리가 네모 안인지 알려 줌."],
      "shop = pygame.Rect(50, 50, 120, 60)               # while 위\n\nif event.type == pygame.MOUSEBUTTONDOWN:          # for event 안\n    if shop.collidepoint(event.pos):\n        do_open = True", "상점 네모를 누르면 do_open이 켜짐.",
      ["`btn_move` 40, 650, 120, 60", "`btn_dash` 980, 650, 120, 60", "`btn_jump` 1120, 650, 120, 60", "누르면 각각 `do_move`, `do_dash`, `do_jump` 켜기", "세 개 다 그리기 (색은 마음대로)"],
      ["아래쪽에 버튼 3개", "눌러도 키보드와 똑같이 움직임"], "점프·이동·돌진 버튼 추가", s_btn),

    # ===== 3. 장애물·주파수 생성
    S(2, "장애물 나오게",
      ["`[]`는 목록. `append`로 뒤에 하나씩 넣음.", "`{}`는 이름표 붙은 묶음. 종류와 자리를 같이 담기 좋음.", "`random.choice([...])`는 하나를 랜덤으로 뽑음."],
      "import random                                # 맨 위\nstars = []                                   # while 위\nstar_time = 0\n\nif now - star_time >= 4000:                  # while 안\n    star_time = now\n    y = random.choice([100, 200])\n    rect = pygame.Rect(900, y, 20, 20)\n    stars.append({\"kind\": \"gold\", \"rect\": rect})", "4초마다 별이 하나씩 목록에 들어감.",
      ["`obstacles` 빈 목록, `spawn_time` 0 만들기", "1500마다 작살 하나 넣기", "`\"kind\"`는 `\"harpoon\"`", "`\"rect\"`는 왼쪽 1280, 위 380 또는 580, 가로 120, 세로 30"],
      ["아직 안 보임", "`print(len(obstacles))`를 넣어 보면 숫자가 늘어남"], "장애물 랜덤 생성", s_spawn),
    S(2, "장애물 움직이기",
      ["목록은 `for`로 하나씩 꺼내 움직이고 그림.", "묶음에서 꺼낼 때는 `[\"이름표\"]`.", "화면 밖으로 나간 건 빼고 새 목록을 만듦."],
      "for s in stars:\n    s[\"rect\"].x = s[\"rect\"].x - 3\n    pygame.draw.rect(screen, (255, 255, 0), s[\"rect\"])\nstars = [s for s in stars if s[\"rect\"].x > -50]", "별이 왼쪽으로 3씩 가고, 멀리 나가면 사라짐.",
      ["장애물을 `speed`만큼 왼쪽으로 옮기기", "빨간색 (220, 70, 70)으로 그리기", "`right`(오른쪽 끝)가 0보다 큰 것만 남기기"],
      ["오른쪽에서 빨간 네모가 날아옴", "돌진하면 더 빨리 옴"], "장애물 이동과 삭제", s_moveobs),
    S(2, "장애물 종류",
      ["종류를 먼저 뽑고, 종류마다 다른 네모를 만듦.", "`if` → `elif` → `else` 순서로 물음. 하나만 실행됨."],
      "kind = random.choice([\"apple\", \"bomb\", \"gift\"])\nif kind == \"apple\":\n    rect = pygame.Rect(900, 100, 30, 30)\nelif kind == \"bomb\":\n    rect = pygame.Rect(900, 300, 50, 50)\nelse:\n    rect = pygame.Rect(900, 200, 40, 40)\nitems.append({\"kind\": kind, \"rect\": rect})", "사과, 폭탄, 선물 중 하나가 자기 자리에 나옴.",
      ["`\"harpoon\"` 작살: 1280, 380 또는 580, 120, 30", "`\"tornado\"` 토네이도: 1280, 380, 100, 340 (점프로만 피함)", "`\"net\"` 그물: 1280, 320, 90, 130 (중간을 막음)", "`\"rock\"` 바위: 1280, 560, 120, 100 (아래를 막음)"],
      ["4가지 모양이 섞여 나옴", "긴 네모(토네이도)는 뛰어야만 넘음"], "장애물 4종류 추가", s_kinds),
    S(2, "주파수 놓기",
      ["`for i in range(10)`은 10번 반복. `i`는 0, 1, 2… 로 커짐.", "`i`에 간격을 곱하면 줄줄이 놓임.", "시작할 때 한 번에 다 놓고, `while` 안에서는 움직이기만 함."],
      "coins = []                                   # while 위\nfor i in range(10):\n    coins.append(pygame.Rect(600 + i * 200, 100, 20, 20))\n\nfor c in coins:                              # while 안\n    c.x = c.x - 3", "동전 10개가 200 간격으로 놓이고 왼쪽으로 감.",
      ["`notes` 목록에 52개 놓기", "왼쪽은 1400부터 500 간격", "위는 200, 380, 580 중 랜덤, 크기 32×32", "`speed`만큼 움직이고 청록색 (80, 230, 220)으로 그리기"],
      ["청록 네모가 줄줄이 지나감"], "주파수 52개 배치", s_notes),
    S(2, "회복 작살 놓기",
      ["`random.randint(1, 6)`은 1부터 6 중 하나. 주사위.", "반복 횟수에 넣으면 개수도 랜덤이 됨."],
      "for i in range(random.randint(3, 5)):\n    x = random.randint(1000, 9000)\n    potions.append(pygame.Rect(x, 100, 20, 40))", "물약이 3~5개, 자리는 랜덤.",
      ["`heals` 목록에 1~2개 놓기", "왼쪽은 5000~20000 랜덤, 위는 380 또는 580, 크기 100×30", "주파수처럼 움직이고 초록색 (90, 220, 110)으로 그리기"],
      ["한참 달리면 초록 네모가 1~2번 나옴", "빨리 보려면 5000을 잠깐 1500으로"], "회복 작살 배치", s_heals),

    # ===== 4. 충돌 판정
    S(3, "피격",
      ["`네모A.colliderect(네모B)`는 두 네모가 겹치면 True.", "장애물 `for` 안에서 하나씩 물어봄.", "먼저 `print`로 되는지만 확인."],
      "for m in monsters:\n    if cat.colliderect(m[\"rect\"]):\n        my_life = my_life - 10\n        print(my_life)", "고양이가 몬스터에 닿으면 10씩 줄고 숫자가 찍힘.",
      ["`hp`를 3으로 만들기", "장애물에 닿으면 `hp` 1 줄이기", "`print(hp)`로 찍어 보기"],
      ["닿으면 터미널에 숫자가 찍힘", "한 번에 여러 번 줄어듦 (다음 단계에서 고침)"], "장애물 피격 판정", s_hit),
    S(3, "1초 무적",
      ["닿아 있는 동안 1초에 60번 맞음. 그래서 맞은 뒤 잠깐 안 맞게 함.", "쿨타임과 같은 방법. `and`는 둘 다 맞아야 True."],
      "sting_time = -3000                           # while 위\nif cat.colliderect(bee) and now - sting_time >= 3000:\n    sting_time = now\n    my_life = my_life - 10", "벌에 쏘이면 3초 동안은 안 쏘임.",
      ["`hit_time`을 -1000으로 만들기", "맞은 지 1000이 지났을 때만 맞기", "맞으면 `hit_time`에 `now` 적기", "`print`는 지워도 됨"],
      ["한 번 닿으면 딱 1만 줄어듦"], "피격 후 1초 무적", s_inv),
    S(3, "주파수 수집",
      ["닿으면 목록에서 지우고 점수를 올림.", "`remove`는 목록에서 하나 뺌.", "돌면서 지울 때는 `[:]`로 복사본을 돌아야 안 건너뜀."],
      "for c in coins[:]:\n    c.x = c.x - 3\n    if cat.colliderect(c):\n        coins.remove(c)\n        money = money + 5", "동전에 닿으면 사라지고 돈이 5 오름.",
      ["`score`를 0으로 만들기", "주파수에 닿으면 지우고 `score` 100 올리기", "`for` 줄에 `[:]` 붙이기"],
      ["닿은 청록 네모가 사라짐", "52개 다 먹으면 5200점"], "주파수 수집과 점수", s_collect),
    S(3, "회복",
      ["`min(a, b)`는 둘 중 작은 것. 최대치를 안 넘게 할 때 씀."],
      "my_life = min(my_life + 20, 100)", "20 회복하지만 100은 안 넘음.",
      ["회복 작살에 닿으면 지우기", "`hp` 1 올리기, 3은 안 넘게"],
      ["닿은 초록 네모가 사라짐", "3칸이면 그대로 3"], "회복 작살 효과", s_heal),

    # ===== 5. 체력·점수·게임오버
    S(4, "점수 글씨",
      ["글씨는 그림으로 바꿔서 붙임.", "`render(글자, True, 색)`이 글자 그림을 만듦.", "`f\"...{변수}\"`는 글자 사이에 변수 값을 끼움.", "`\"malgungothic\"`은 한글이 되는 글꼴(맑은 고딕)."],
      "# while 위\nfont = pygame.font.SysFont(\"malgungothic\", 20)\n\n# while 안\ntext = font.render(f\"돈 {money}원\", True, (255, 255, 0))\nscreen.blit(text, (300, 10))", "노란 글씨로 돈이 보임.",
      ["`font` 만들기, 크기 40", "`점수 ...` 글씨를 흰색으로", "오른쪽 위 (1040, 20)에 붙이기"],
      ["오른쪽 위에 점수가 보이고 먹을 때마다 오름"], "점수 표시", s_score),
    S(4, "체력 표시",
      ["3칸을 그리는데, 남은 체력만큼만 빨갛게.", "`i`가 0, 1, 2로 커지니 `i`가 체력보다 작으면 찬 칸."],
      "for i in range(5):\n    if i < ammo:\n        color = (255, 255, 0)\n    else:\n        color = (60, 60, 60)\n    pygame.draw.rect(screen, color, (300 + i * 30, 80, 20, 20))", "총알 5칸 중 남은 만큼만 노랑.",
      ["왼쪽 위 (20, 20)부터 50 간격으로 3칸, 크기 40×40", "찬 칸은 빨강 (230, 60, 80), 빈 칸은 회색 (70, 70, 80)"],
      ["맞으면 빨간 칸이 하나 꺼짐"], "체력 3칸 표시", s_hearts),
    S(4, "숨 게이지",
      ["매번 조금씩 줄고, 물 위로 뛰면 가득 참.", "막대는 네모의 가로 길이에 변수를 넣으면 됨."],
      "fuel = fuel - 0.5\nif car.x > 900:\n    fuel = 200\npygame.draw.rect(screen, (255, 200, 0), (300, 50, fuel, 15))", "기름이 줄수록 막대가 짧아지고, 900을 넘으면 가득 참.",
      ["`breath`를 100으로 만들기", "매번 0.1씩 줄이기", "`dolphin.y`가 160보다 작으면 100으로", "(20, 75)에 하얀 막대, 가로는 `breath * 2`, 세로 16"],
      ["하얀 막대가 줄어듦", "뛰면 다시 가득 참"], "숨 게이지 추가", s_breath),
    S(4, "게임 상태",
      ["`state`는 지금 어떤 화면인지 적어 둔 이름표.", "움직이고 그리는 코드는 `\"play\"`일 때만 실행되게 묶음.", "여러 줄 들여쓰기: 줄들을 선택하고 Tab. 당기기는 Shift+Tab."],
      "mode = \"fight\"                    # while 위\n\nif mode == \"fight\":               # while 안\n    monster.x = monster.x - 3\n    if my_life <= 0 or time_left <= 0:\n        mode = \"lose\"", "체력이나 시간이 0이면 lose로 바뀌고 몬스터가 멈춤.",
      ["`state`를 `\"play\"`로 만들기", "`for event` 다음부터 `flip()` 위까지 전부 `if state == \"play\":` 안으로", "`hp`나 `breath`가 0 이하면 `\"over\"`로"],
      ["3번 맞으면 화면이 멈춤", "X는 여전히 눌림"], "게임 상태 play/over 나누기", s_over),
    S(4, "게임 오버 화면",
      ["상태마다 `if`를 하나씩 만들면 화면이 나뉨."],
      "if mode == \"lose\":\n    screen.fill((80, 0, 0))\n    text = font.render(f\"졌다. 돈 {money}원\", True, (255, 255, 0))\n    screen.blit(text, (150, 200))", "지면 검붉은 화면에 글씨가 뜸.",
      ["`state`가 `\"over\"`면 검은 화면", "`게임 오버` 글씨와 점수 띄우기", "`R 다시 시작` 글씨도 넣기"],
      ["죽으면 검은 화면에 글씨"], "게임 오버 화면", s_overtext),
    S(4, "함수로 묶기",
      ["`def`는 코드 묶음에 이름을 붙임. 부를 때마다 실행됨.", "`return`은 결과를 돌려줌.", "다시 시작하려면 주파수를 새로 놓아야 하니 묶어 둠."],
      "def make_coins():\n    coins = []\n    for i in range(10):\n        coins.append(pygame.Rect(600 + i * 200, 100, 20, 20))\n    return coins\n\ncoins = make_coins()", "make_coins()를 부를 때마다 새 동전 10개.",
      ["주파수 놓는 코드를 `make_notes` 함수로", "회복 작살 놓는 코드를 `make_heals` 함수로", "`notes`, `heals`에 결과 담기"],
      ["겉모습은 그대로"], "주파수·회복 배치를 함수로 분리", s_func),
    S(4, "다시 시작",
      ["다시 시작은 변수를 전부 처음 값으로 되돌리는 것.", "하나라도 빠지면 바로 다시 죽거나 점수가 남음."],
      "if mode == \"lose\" and event.key == pygame.K_c:   # KEYDOWN 안\n    my_life = 100\n    money = 0\n    coins = make_coins()\n    mode = \"fight\"", "진 뒤 C를 누르면 처음부터.",
      ["`\"over\"`일 때 R(`pygame.K_r`)을 누르면", "`hp`, `breath`, `score`, `obstacles`, `notes`, `heals` 되돌리기", "돌고래 자리도 되돌리기: `dolphin.y`, `ground_y`, `vel_y`", "`state`를 `\"play\"`로"],
      ["R을 누르면 체력 3, 점수 0으로 다시 시작"], "R 키로 다시 시작", s_retry),
    S(4, "스테이지 끝",
      ["지나온 거리를 더하다가 정한 만큼 가면 끝."],
      "walked = walked + step\nif walked >= 1000:\n    mode = \"arrive\"", "1000만큼 걸으면 도착.",
      ["`distance`를 0으로 만들기", "매번 `speed`만큼 더하기", "27500 이상이면 `state`를 `\"artifact\"`로", "다시 시작 코드에도 `distance` 넣기"],
      ["약 1분 달리면 멈춤", "빨리 보려면 27500을 잠깐 2000으로"], "스테이지 길이 추가", s_distance),
    S(4, "밝아지기",
      ["`Surface`는 빈 판. 검은 판을 화면에 덮고 점점 투명하게 하면 밝아짐.", "`set_alpha(255)`는 안 비침, `0`은 완전 투명.", "`max(a, b)`는 둘 중 큰 것. 0 밑으로 안 가게."],
      "paper = pygame.Surface((400, 300))      # while 위\npaper.fill((255, 255, 255))\nlight = 255\n\nlight = max(light - 10, 0)               # while 안\npaper.set_alpha(light)\nscreen.blit(paper, (0, 0))", "하얀 화면이 스르륵 걷힘.",
      ["1280×720 검은 판 `cover`, `fade` 255 만들기", "`state`가 `\"artifact\"`면 바다, 돌고래, 아티팩트 네모(900, 340, 80, 80) 그리기", "`fade`를 4씩 줄이며 `cover`를 맨 위에 덮기", "다시 시작 코드에 `fade`도 넣기"],
      ["검은 화면에서 천천히 밝아지며 아티팩트가 보임"], "아티팩트 앞 밝아지는 연출", s_fade),
    S(4, "1스테이지 클리어",
      ["다 밝아진 뒤 잠깐 기다렸다 넘어감.", "1초에 60번 도니까 120번이면 2초."],
      "if light == 0:\n    count = count + 1\n    if count >= 300:\n        mode = \"end\"", "다 걷히고 5초 뒤 끝 화면.",
      ["`wait`를 0으로 만들기", "`fade`가 0이면 `wait` 1씩 올리기", "120 이상이면 `state`를 `\"clear\"`로", "`\"clear\"`면 `1스테이지 클리어`와 점수 띄우기"],
      ["밝아지고 2초 뒤 클리어 글씨"], "1스테이지 클리어 화면", s_clear),
    S(4, "타이틀",
      ["처음 상태를 타이틀로 바꾸면 됨.", "엔터 키는 `pygame.K_RETURN`."],
      "mode = \"menu\"                                    # while 위\n\nif mode == \"menu\" and event.key == pygame.K_m:   # KEYDOWN 안\n    mode = \"shop\"\n\nif mode == \"menu\":                               # while 안\n    text = font.render(\"M을 눌러\", True, (255, 255, 0))\n    screen.blit(text, (100, 100))", "켜면 메뉴가 먼저 나오고 M을 누르면 상점.",
      ["`state` 처음 값을 `\"title\"`로", "타이틀 화면에 게임 이름과 `엔터` 글씨", "엔터를 누르면 `\"select\"`로"],
      ["켜면 게임 이름이 나옴", "엔터를 누르면 아직 멈춘 화면 (다음 단계에서 만듦)"], "타이틀 화면", s_title),
    S(4, "난이도 선택",
      ["숫자 키는 `pygame.K_1`, `K_2`, `K_3`.", "앞에서 엔터로 넘어온 `if`에 `elif`로 이어 붙여야 한 번에 두 칸 안 넘어감.", "고정된 숫자를 변수로 바꾸면 난이도마다 다르게 할 수 있음."],
      "if mode == \"menu\" and event.key == pygame.K_m:\n    mode = \"shop\"\nelif mode == \"shop\":\n    if event.key == pygame.K_7:\n        price = 100\n        mode = \"buy\"\n    if event.key == pygame.K_8:\n        price = 300\n        mode = \"buy\"", "7을 누르면 100원, 8을 누르면 300원.",
      ["`base_speed` 8, `spawn_gap` 1500 만들기", "1 쉬움: 6, 2000 / 2 보통: 8, 1500 / 3 어려움: 10, 1100", "돌진 `else`의 8은 `base_speed`로, 장애물의 1500은 `spawn_gap`으로 바꾸기", "고르면 `state`를 `\"story\"`로", "`\"select\"` 화면 글씨 넣기"],
      ["1, 2, 3을 고르는 화면", "어려움은 확실히 빠름"], "난이도 3단계 선택", s_level),
    S(4, "새우 대사",
      ["대사를 목록에 담고 번호를 하나씩 올림.", "`len(목록)`은 몇 개인지.", "번호가 개수 이상이면 대사가 끝난 것."],
      "words = [\"안녕\", \"잘 가\"]              # while 위\npage = 0\n\npage = page + 1                        # 키를 눌렀을 때\nif page >= len(words):\n    mode = \"fight\"\n\nif mode == \"talk\":                     # while 안\n    text = font.render(words[page], True, (255, 255, 0))\n    screen.blit(text, (50, 200))", "누를 때마다 다음 말, 끝나면 싸움 시작.",
      ["`lines`에 52Hz 고래 이야기 3줄 정도, `line`은 0", "`\"story\"`에서 엔터를 누르면 다음 대사 (`elif`로 잇기)", "끝나면 `\"play\"`로", "`\"story\"` 화면에 새우 네모와 대사 그리기"],
      ["엔터로 대사가 넘어가고 끝나면 게임 시작"], "새우 대사 화면", s_story),

    # ===== 6. 배경·스프라이트
    S(5, "배경 그림",
      ["`image.load`는 그림을 불러옴. 한 번만 하면 되니 `while` 위.", "`.convert()`를 붙이면 빨리 그려짐. 투명한 그림은 `.convert_alpha()`.", "`blit(그림, (왼쪽, 위))`로 붙임."],
      "# while 위\ncat = pygame.image.load(\"images/cat.png\").convert_alpha()\n\n# while 안\nscreen.blit(cat, (100, 50))", "고양이가 왼쪽 100, 위 50에 나옴.",
      ["`images/bg.png`를 `bg`에 불러오기", "`\"play\"`의 `screen.fill` 자리에 배경을 (0, 0)에 붙이기", "다른 화면도 바꾸고 싶으면 똑같이"],
      ["바다 그림이 보임", "네모들이 그림 앞에 있음"], "배경 그림 적용", s_bg, [("images/bg.png", "1280×720, 양 끝이 이어지게")]),
    S(5, "배경 스크롤",
      ["배경을 조금씩 왼쪽으로 옮기면 헤엄치는 것처럼 보임.", "2장을 이어 붙이면 빈틈이 없음.", "한 장이 다 지나가면 한 장 너비만큼 더해서 되돌림."],
      "cloud_x = cloud_x - 2\nif cloud_x <= -300:\n    cloud_x = cloud_x + 300\nscreen.blit(cloud, (cloud_x, 50))\nscreen.blit(cloud, (cloud_x + 300, 50))", "너비 300인 구름이 끝없이 흘러감.",
      ["`bg_x`를 0으로 만들기", "`speed`만큼 왼쪽으로, -1280 이하면 1280 더하기", "배경 2장 이어 붙이기 (원래 (0, 0) 줄은 바꾸기)"],
      ["배경이 끊김 없이 흐름", "돌진하면 빨라짐"], "배경 스크롤", s_scroll),
    S(5, "돌고래 스프라이트",
      ["움직이는 캐릭터 그림을 스프라이트라고 함.", "여러 장은 목록에 담음. 번호는 0부터.", "`dolphin` 네모는 자리와 충돌에 계속 쓰니 지우지 않음."],
      "cats = [\n    pygame.image.load(\"images/cat1.png\").convert_alpha(),\n    pygame.image.load(\"images/cat2.png\").convert_alpha(),\n]\nscreen.blit(cats[0], cat_box)", "첫 번째 고양이 그림이 cat_box 자리에 나옴.",
      ["`swim1`~`swim4` 그림을 `swim` 목록에", "네모 대신 `swim[0]`을 `dolphin` 자리에 붙이기", "`\"artifact\"` 화면의 돌고래도 바꾸기"],
      ["네모가 돌고래 그림으로 바뀜"], "돌고래 스프라이트 적용", s_swim, [(f"images/swim{i}.png", "96×64, 투명 배경") for i in range(1, 5)]),
    S(5, "헤엄 동작",
      ["그림을 빠르게 번갈아 보여 주면 움직여 보임. 이걸 애니메이션이라고 함.", "`int()`는 소수점을 버림.", "`%`는 나머지. `% 2`면 0, 1만 반복됨."],
      "step = 0                                      # while 위\nstep = step + 0.1                             # while 안\nscreen.blit(cats[int(step) % 2], cat_box)", "고양이 그림 2장이 번갈아 나옴.",
      ["`frame`을 0으로 만들기", "매번 0.15씩 올리기", "4장을 번갈아 보여 주기"],
      ["꼬리가 움직임"], "돌고래 헤엄 애니메이션", s_anim),
    S(5, "상태별 그림",
      ["보여 줄 그림을 변수에 담아 두고 마지막에 한 번만 붙임.", "아래쪽 `if`가 위를 덮어씀. 그래서 제일 중요한 걸 맨 아래에."],
      "face = smile\nif cat.y < 500:\n    face = surprise\nif my_life < 20:\n    face = cry\nscreen.blit(face, cat_box)", "평소엔 웃고, 공중이면 놀라고, 체력이 적으면 움.",
      ["`jump`, `dash`, `hit` 그림을 `jump_img`, `dash_img`, `hit_img`로 불러오기", "`img`에 헤엄 그림 담기", "`ground_y`보다 위면 점프, 돌진 중이면 돌진, 맞은 지 300 안이면 맞음", "그림 고르기는 장애물 `for`보다 위에", "`img`를 돌고래 자리에 붙이기"],
      ["뛰면, 돌진하면, 맞으면 그림이 바뀜"], "점프·돌진·피격 그림", s_img, [("images/jump.png", "96×64"), ("images/dash.png", "96×64"), ("images/hit.png", "96×64")]),
    S(5, "장애물 그림",
      ["묶음 `{}`에 그림을 이름표와 함께 담으면, 종류 이름으로 바로 꺼냄."],
      "pics = {\n    \"apple\": pygame.image.load(\"images/apple.png\").convert_alpha(),\n    \"bomb\": pygame.image.load(\"images/bomb.png\").convert_alpha(),\n}\n\nfor t in items:\n    p = pics[t[\"kind\"]]\n    screen.blit(p, t[\"rect\"])", "사과면 사과 그림, 폭탄이면 폭탄 그림.",
      ["`imgs`에 `harpoon`, `tornado`(tornado1.png), `net`, `rock` 담기", "장애물 `for` 안에서 종류에 맞는 그림을 `pic`에", "네모 대신 `pic` 붙이기"],
      ["빨간 네모가 전부 그림으로 바뀜"], "장애물 스프라이트", s_obsimg, [("images/harpoon.png", "120×30"), ("images/tornado1.png", "100×340"), ("images/net.png", "90×130"), ("images/rock.png", "120×100")]),
    S(5, "토네이도 돌리기",
      ["헤엄과 같은 방법. 종류가 토네이도일 때만 그림을 바꿔치기."],
      "p = pics[t[\"kind\"]]\nif t[\"kind\"] == \"bomb\":\n    p = bombs[int(step) % 2]", "폭탄만 깜빡거림.",
      ["`tornado1`~`tornado3`을 `tornado` 목록에", "종류가 `\"tornado\"`면 `pic`을 3장 중 하나로"],
      ["토네이도가 빙글빙글"], "토네이도 애니메이션", s_tornado, [("images/tornado1.png", "100×340"), ("images/tornado2.png", "100×340"), ("images/tornado3.png", "100×340")]),
    S(5, "아이템 그림",
      ["네모를 그리던 줄만 `blit`으로 바꾸면 됨. 자리는 그대로.", "`blit` 위치에 네모(Rect)를 그대로 넣어도 됨."],
      "for c in coins[:]:\n    screen.blit(coin_img, c)", "동전 자리에 동전 그림.",
      ["`note_img` 주파수, `heal_img` 회복 작살, `artifact_img` 아티팩트", "`heart` 찬 하트, `heart_empty` 빈 하트", "각각 네모 자리에 붙이기"],
      ["하트, 주파수, 회복 작살이 전부 그림"], "아이템·하트 스프라이트", s_items, [("images/note.png", "32×32 주파수"), ("images/heal.png", "100×30"), ("images/artifact.png", "80×80"), ("images/heart.png", "40×40"), ("images/heart_empty.png", "40×40")]),
    S(5, "새우·버튼 그림",
      ["버튼 네모는 누르는 자리로 계속 씀. 그림은 다른 이름으로 불러오기."],
      "shop_img = pygame.image.load(\"images/shop.png\").convert_alpha()\nscreen.blit(shop_img, shop)", "shop 네모 자리에 상점 그림.",
      ["`shrimp`를 새우 대사 화면에", "`btn_jump_img`, `btn_move_img`, `btn_dash_img`를 버튼 자리에"],
      ["남은 네모가 없음"], "새우·버튼 스프라이트", s_uiimg, [("images/shrimp.png", "자유"), ("images/btn_jump.png", "120×60"), ("images/btn_move.png", "120×60"), ("images/btn_dash.png", "120×60")]),
    S(5, "정확한 충돌",
      ["네모로 물으면 투명한 구석에 닿아도 맞음. 억울함.", "mask는 그림에서 색칠된 부분만 남긴 것.", "`overlap`은 겹치면 자리를, 안 겹치면 None을 줌. 두 그림이 떨어진 거리도 알려 줘야 함."],
      "cat_mask = pygame.mask.from_surface(cat)\nbee_mask = pygame.mask.from_surface(bee)\ngap = (bee_box.x - cat_box.x, bee_box.y - cat_box.y)\nif cat_mask.overlap(bee_mask, gap):\n    print(\"닿음\")", "그림끼리 진짜 닿았을 때만 찍힘.",
      ["돌고래 mask는 `img`로, 장애물 mask는 `pic`으로", "거리는 장애물 자리 - 돌고래 자리", "피격의 `colliderect`를 `overlap`으로 바꾸기 (무적 시간은 그대로)"],
      ["아슬아슬하게 스치면 안 맞음"], "mask로 정확한 충돌 판정", s_mask),

    # ===== 7. 사운드
    S(6, "배경음",
      ["긴 노래는 `pygame.mixer.music`으로 틂.", "`play(-1)`은 끝없이 반복."],
      "pygame.mixer.music.load(\"sounds/rain.mp3\")\npygame.mixer.music.set_volume(0.3)\npygame.mixer.music.play(2)", "빗소리를 작게 틀고 2번 더 반복.",
      ["`sounds`에 넣은 배경음(bgm)을 불러와 끝없이 틀기", "`while` 위에서 한 번만"],
      ["켜자마자 노래가 나오고 안 끊김"], "배경음 추가", s_bgm, [("sounds/bgm.mp3", "mp3, ogg, wav 가능")]),
    S(6, "효과음",
      ["짧은 소리는 `mixer.Sound`로 미리 불러 두고, 일이 생길 때 `.play()`.", "한 번만 일어나는 `if` 안에 넣어야 소리가 안 겹침."],
      "meow = pygame.mixer.Sound(\"sounds/meow.wav\")   # while 위\n\nif cat.colliderect(fish):                       # while 안\n    meow.play()", "생선에 닿으면 야옹.",
      ["`jump` 뛸 때, `dash` 돌진할 때, `hit` 맞을 때", "`note` 주파수, `heal` 회복", "`clear` 클리어로 바뀔 때, `over` 게임 오버로 바뀔 때"],
      ["7가지 소리가 다 남", "게임 오버 소리가 한 번만 남"], "효과음 7종 추가", s_sfx, [(f"sounds/{n}.wav", k) for n, k in (("jump", "점프"), ("dash", "돌진"), ("hit", "맞음"), ("note", "주파수"), ("heal", "회복"), ("clear", "클리어"), ("over", "게임 오버"))]),
]
