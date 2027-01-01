# 입체 손: 손가락 하나하나 따로 굽히는 손 (웹판 hand.js 와 같은 계산). 좌표: x=새끼 쪽, y=손끝 쪽, z=손바닥 쪽, 손 길이 약 100
import ctypes, json, math, os, struct

import numpy as np

def clamp(v, a, b):
    return a if v < a else b if v > b else v


def _ss(e0, e1, x):
    t = clamp((x - e0) / (e1 - e0), 0.0, 1.0)
    return t * t * (3 - 2 * t)


def dot(a, b):
    return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]


def sub(a, b):
    return [a[0] - b[0], a[1] - b[1], a[2] - b[2]]


def cross(a, b):
    return [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]


def norm(a):
    n = math.sqrt(dot(a, a)) or 1.0
    return [a[0] / n, a[1] / n, a[2] / n]


def lin(a, s, b, t):
    return [a[0] * s + b[0] * t, a[1] * s + b[1] * t, a[2] * s + b[2] * t]


def mul(A, B):                                                  # 3x3 행렬 (줄 먼저)
    return [A[i * 3] * B[j] + A[i * 3 + 1] * B[3 + j] + A[i * 3 + 2] * B[6 + j] for i in range(3) for j in range(3)]


def mv(A, v):
    return [A[0] * v[0] + A[1] * v[1] + A[2] * v[2], A[3] * v[0] + A[4] * v[1] + A[5] * v[2], A[6] * v[0] + A[7] * v[1] + A[8] * v[2]]


def tr(A):
    return [A[0], A[3], A[6], A[1], A[4], A[7], A[2], A[5], A[8]]


def cols(x, y, z):
    return [x[0], y[0], z[0], x[1], y[1], z[1], x[2], y[2], z[2]]


def rot_x(a):
    c, s = math.cos(a), math.sin(a)
    return [1, 0, 0, 0, c, -s, 0, s, c]


def rot_y(a):
    c, s = math.cos(a), math.sin(a)
    return [c, 0, s, 0, 1, 0, -s, 0, c]


def rot_z(a):
    c, s = math.cos(a), math.sin(a)
    return [c, -s, 0, s, c, 0, 0, 0, 1]


def swing(a, b):
    """a 방향을 b 방향으로 돌리는 가장 짧은 회전"""
    v, c = cross(a, b), dot(a, b)
    k = 1 / max(1 + c, 1e-3)
    return [1 - k * (v[1] * v[1] + v[2] * v[2]), k * v[0] * v[1] - v[2], k * v[0] * v[2] + v[1],
            k * v[0] * v[1] + v[2], 1 - k * (v[0] * v[0] + v[2] * v[2]), k * v[1] * v[2] - v[0],
            k * v[0] * v[2] - v[1], k * v[1] * v[2] + v[0], 1 - k * (v[0] * v[0] + v[1] * v[1])]


# 자세: R=손바닥 방향, f=손가락 4개 [벌림, 첫·둘째·셋째 마디 굽힘](라디안), th=엄지 마디 방향 3개(손바닥 기준)
TH = dict(open=[[-0.52, 0.76, 0.24], [-0.48, 0.86, 0.1], [-0.36, 0.93, 0.02]], fold=[[-0.30, 0.56, 0.77], [0.16, 0.62, 0.77], [0.95, 0.30, 0.02]],
          up=[[-0.66, 0.66, 0.30], [-0.62, 0.78, 0.02], [-0.42, 0.90, -0.1]], side=[[-0.36, 0.82, 0.44], [-0.10, 0.96, 0.26], [0.12, 0.98, 0.15]])
_O, _F, SP = [0.10, 0.10, 0.06], [1.35, 1.65, 0.85], [0.08, 0.01, -0.07, -0.19]
POSES = dict(open=([[s] + _O for s in SP], TH['open']),
             relax=([[s, 0.22 + 0.07 * i, 0.34 + 0.05 * i, 0.2] for i, s in enumerate([0.05, 0, -0.05, -0.13])], TH['side']),
             fist=([[s] + _F for s in [0.02, 0, -0.02, -0.05]], TH['fold']), one=([[0.02] + _O, [0.0] + _F, [-0.02] + _F, [-0.05] + _F], TH['fold']),
             two=([[0.17] + _O, [-0.13] + _O, [-0.02] + _F, [-0.05] + _F], TH['fold']), up=([[s] + _F for s in [0.02, 0, -0.02, -0.05]], TH['up']))


def make_pose(n, R=None):
    f, th = POSES[n]
    return dict(R=R or rot_x(0), f=[list(v) for v in f], th=[norm(v) for v in th])


def copy_pose(p):
    return dict(R=list(p['R']), f=[list(v) for v in p['f']], th=[list(v) for v in p['th']])


def spin_z(R, a):
    """화면에서 도는 만큼 손 전체를 돌리기"""
    c, s = math.cos(a), math.sin(a)
    return [c * R[0] - s * R[3], c * R[1] - s * R[4], c * R[2] - s * R[5], s * R[0] + c * R[3], s * R[1] + c * R[4], s * R[2] + c * R[5], R[6], R[7], R[8]]


def orient(yaw, pitch, roll):
    return mul(rot_z(roll), mul(rot_x(pitch), rot_y(yaw)))


def facing(d):
    """손끝이 d(손 좌표) 쪽을 보고 손등이 비스듬히 보이는 방향"""
    return spin_z(orient(2.2, 0, 0), math.atan2(d[1], d[0]) - math.pi / 2)


_FID = ((5, 6, 7, 8), (9, 10, 11, 12), (13, 14, 15, 16), (17, 18, 19, 20))


def pose_from(P):
    """손 점 21개(x 오른쪽, y 위, z 앞, 새끼가 +x 쪽인 손) → 자세"""
    y0 = norm(lin(sub(P[9], P[0]), 0.6, sub(P[13], P[0]), 0.4))
    x = sub(P[17], P[5])
    x = norm(lin(x, 1, y0, -dot(x, y0)))
    R = cols(x, y0, cross(x, y0))
    Ri, f = tr(R), []
    wrap = lambda a: a + 2 * math.pi if a < -2.2 else a
    for k, ids in enumerate(_FID):
        d = [mv(Ri, norm(sub(P[ids[i + 1]], P[ids[i]]))) for i in range(3)]
        f1, flat = math.atan2(d[0][2], d[0][1]), math.hypot(d[0][1], d[0][2])
        sp = -math.atan2(d[0][0], max(flat, 0.2)) * clamp(math.cos(f1) * 1.6, 0, 1)            # 굽히면 벌림은 거의 안 보임
        ang = [math.atan2(v[2], v[1]) for v in d]
        bend = lambda i: wrap(math.fmod(ang[i + 1] - ang[i] + 3 * math.pi, 2 * math.pi) - math.pi)
        f.append([clamp(sp, SP[k] - 0.32, SP[k] + 0.32), clamp(f1, -0.35, 1.65), clamp(bend(0), -0.05, 1.95), clamp(bend(1), -0.08, 1.3)])
    for k in range(3):                                            # 손가락끼리 꼬이지 않게
        m = f[k][0] - (f[k + 1][0] - 0.005)
        if m < 0:
            f[k][0] -= m / 2
            f[k + 1][0] += m / 2
    th = [norm(mv(Ri, norm(sub(P[b], P[a])))) for a, b in ((1, 2), (2, 3), (3, 4))]
    w = clamp((f[0][2] + f[1][2] - 1.6) / 1.2, 0, 1) * clamp((th[2][0] + 0.05) / 0.4, 0, 1)        # 주먹 위로 엄지를 접으면 손가락 앞으로
    if w > 0:
        th = [norm(lin(th[i], 1 - w, norm(TH['fold'][i]), w)) for i in range(3)]
    return dict(R=R, f=f, th=th)


def _ortho(R):
    y = norm([R[1], R[4], R[7]])
    x = [R[0], R[3], R[6]]
    x = norm(lin(x, 1, y, -dot(x, y)))
    return cols(x, y, cross(x, y))


def mix_pose(p, q, k):
    """p를 q 쪽으로 k만큼 (0~1)"""
    if k <= 0:
        return
    p['R'] = _ortho([v + (w - v) * k for v, w in zip(p['R'], q['R'])])
    for a, b in zip(p['f'], q['f']):
        for j in range(4):
            a[j] += (b[j] - a[j]) * k
    p['th'] = [norm(lin(a, 1 - k, b, k)) for a, b in zip(p['th'], q['th'])]


def filter_pose(p, q, gap):
    """새로 본 자세(q)를 받아들이되 작은 흔들림은 덜 믿음. gap: 지난번부터 지난 시간(초)"""
    def trust(d, w):
        s = min(d / w, 1.0)
        return 1 - math.exp(-gap * (9 + 60 * s * s))
    k = trust(math.sqrt(sum((w - v) ** 2 for v, w in zip(p['R'], q['R']))), 0.34)
    p['R'] = _ortho([v + (w - v) * k for v, w in zip(p['R'], q['R'])])
    for a, b in zip(p['f'], q['f']):
        for j in range(4):
            d = b[j] - a[j]
            a[j] += d * trust(abs(d), 0.24)
    for i in range(3):
        a, b = p['th'][i], q['th'][i]
        m = trust(math.sqrt(sum((w - v) ** 2 for v, w in zip(a, b))), 0.24)
        p['th'][i] = norm(lin(a, 1 - m, b, m))


with open(os.path.join(os.path.dirname(os.path.abspath(__file__)) if not hasattr(__import__('sys'), '_MEIPASS') else __import__('sys')._MEIPASS, 'assets', 'hand.json'), encoding='utf-8') as _f:
    DATA = json.load(_f)
HEART, BONES = DATA['HEART'], DATA['BONES']


def solve(p, stub):
    """뼈마다 [방향, 자리]"""
    R, out = p['R'], [None] * 17
    out[1] = (R, [0.0, 0.0, 0.0])
    x = [R[0], R[3], R[6]]
    xx = norm(lin(x, 1, stub, -dot(x, stub)))
    out[0] = (cols(xx, stub, cross(xx, stub)), [0.0, 0.0, 0.0])
    o = mv(R, BONES[2]['p'])
    for i in range(3):
        b = BONES[2 + i]
        br = b['R']
        M = mul(R, mul(swing([br[1], br[4], br[7]], p['th'][i]), br))
        out[2 + i] = (M, o)
        o = lin(o, 1, [M[1], M[4], M[7]], b['L'])
    for k in range(4):
        q, a, fl = mv(R, BONES[5 + 3 * k]['p']), 0.0, p['f'][k]
        for i in range(3):
            a += fl[i + 1]
            M = mul(R, mul(rot_z(fl[0]), rot_x(a)))
            out[5 + 3 * k + i] = (M, q)
            q = lin(q, 1, [M[1], M[4], M[7]], BONES[5 + 3 * k + i]['L'])
    return out


class HandArt:
    """손 하나를 따로 크게 그려 두기 (줄여서 붙이면 테두리가 매끈하고, 그림자로도 씀)"""
    def __init__(self, lib, path):
        with open(path, 'rb') as f:
            b = f.read()
        nv, nf = struct.unpack('<II', b[:8])
        o = 8

        def take(n, t, size):
            nonlocal o
            a = np.frombuffer(b, t, nv * n, o).reshape(nv, n)
            o = (o + nv * n * size + 3) & ~3
            return a
        c = np.ascontiguousarray
        self.p = c(np.maximum(take(3, '<i2', 2) / 32767.0, -1) * 131.068).astype(np.float32)
        self.n = c(np.maximum(take(3, 'i1', 1) / 127.0, -1)).astype(np.float32)
        self.bi = c(take(4, 'u1', 1)).astype(np.uint8)
        self.bw = c(take(4, 'u1', 1) / 255.0).astype(np.float32)
        self.ex = c(np.maximum(take(4, 'i1', 1) / 127.0, -1)).astype(np.float32)
        self.idx = c(np.frombuffer(b, '<u2', nf * 3, o)).astype(np.uint16)
        self.nv, self.nf = nv, nf
        self.inv = [(tr(q['R']), q['p']) for q in BONES]
        self.lib = lib
        V, I, F = ctypes.c_void_p, ctypes.c_int, ctypes.c_float
        lib.hand.argtypes = [V, V, V, V, V, I, V, I, V, V, V, F, F, I, V, V, V]
        lib.hand.restype = None
        self.buf = {s: dict(S=0, tmp=np.zeros(nv * 13, np.float32)) for s in 'LR'}

    @staticmethod
    def rect(side, pose, root, s):
        R, half = pose['R'], 86 * s
        return root[0] + R[1] * (1.0 if side == 'R' else -1.0) * 44 * s - half, root[1] - R[4] * 44 * s - half, half * 2, half * 2

    def render(self, side, pose, root, s, stub, line, px):
        """side 'R' = 화면 오른쪽 손. root=손목 자리(화면 좌표), s=배율, stub=팔뚝에서 손목으로 오는 방향(화면, y 아래), px=화면 1칸의 픽셀 수 → (그림, 자리)"""
        fl, T = 1.0 if side == 'R' else -1.0, self.buf[side]
        B, half = solve(pose, norm([stub[0] * fl, -stub[1], 0.0])), 86 * s
        view = self.rect(side, pose, root, s)
        S = int(clamp(math.ceil(px * half * 2 * 2 / 32) * 32, 160, 1024))
        m = np.empty((17, 12), np.float32)
        for i, (M, o) in enumerate(B):
            Ri, bp = self.inv[i]
            A = mul(M, Ri)
            t = sub(o, mv(A, bp))
            m[i] = (A[0], A[1], A[2], t[0], A[3], A[4], A[5], t[1], A[6], A[7], A[8], t[2])
        if T['S'] != S:
            T.update(S=S, out=np.zeros((S, S, 4), np.uint8), z=np.zeros(S * S, np.float32))
        v, r = np.float32(view), np.float32([root[0], root[1], s, fl])
        d = lambda a: a.ctypes.data
        self.lib.hand(d(self.p), d(self.n), d(self.bi), d(self.bw), d(self.ex), self.nv, d(self.idx), self.nf, d(m), d(v), d(r), line / s, line * S / view[2], S,
                      d(T['out']), d(T['z']), d(T['tmp']))
        return T['out'], view
