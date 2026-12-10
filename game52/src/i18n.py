"""Runtime translation. Korean source strings stay in code; tr() translates at render time."""
import re, importlib

LANGS = [("ko", "한국어"), ("en", "English"), ("ja", "日本語"), ("zh", "简体中文"), ("es", "Español")]
CODES = [c for c, _ in LANGS]
NATIVE = dict(LANGS)
_NATIVE_SET = set(NATIVE.values())
MISSING = set()
_HAN = re.compile(r"[가-힣]")
_PH = re.compile(r"%[ds]")
_cur = "ko"
_tables = {}
_cache = {}


class _Table:
    def __init__(self, d):
        self.exact = d
        pats = []
        for k, v in d.items():
            if _PH.search(k):
                rx = "".join((r"(\d+)" if t == "%d" else r"(.+?)") if _PH.fullmatch(t) else re.escape(t)
                             for t in re.split(r"(%[ds])", k))
                pats.append((len(k), re.compile("^" + rx + "$"), v))
        pats.sort(key=lambda p: -p[0])
        self.patterns = [(r, v) for _, r, v in pats]
        plain = sorted((k for k in d if not _PH.search(k)), key=len, reverse=True)
        self.sub = re.compile("|".join(re.escape(k) for k in plain)) if plain else None


def _table(code):
    if code not in _tables:
        _tables[code] = _Table(importlib.import_module("lang." + code).T)
    return _tables[code]


def set_lang(code):
    global _cur
    _cur = code if code in CODES else "ko"


def get_lang():
    return _cur


def _fill(tmpl, vals):
    out = []
    it = iter(vals)
    for t in re.split(r"(%[ds])", tmpl):
        out.append(next(it) if _PH.fullmatch(t) else t)
    return "".join(out)


def _part(g):
    if " → " in g:
        return " → ".join(_part(x) for x in g.split(" → "))
    return tr(g) if _HAN.search(g) else g


def _translate(s):
    t = _table(_cur)
    if s in t.exact:
        return t.exact[s]
    for rx, v in t.patterns:
        m = rx.match(s)
        if m:
            return _fill(v, [_part(g) for g in m.groups()])
    if t.sub:
        r = t.sub.sub(lambda m: t.exact[m.group(0)], s)
        if not _HAN.search(r):
            return r
    MISSING.add(s)
    return s


def tr(s):
    if _cur == "ko" or not s or not _HAN.search(s) or s in _NATIVE_SET:
        return s
    k = (_cur, s)
    r = _cache.get(k)
    if r is None:
        r = _cache[k] = _translate(s)
    return r
