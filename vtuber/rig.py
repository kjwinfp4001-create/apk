# 버츄얼 그리기: 웹판(vachur/app.js)과 같은 리깅. 점 계산은 numpy, 그림 채우기는 raster.c (그래픽카드 필요 없음)
import ctypes, json, math, os, sys
from concurrent.futures import ThreadPoolExecutor

import cv2
import numpy as np

import hand3d as H3

CW, CH = 824, 984                                 # 화면 비율
VIEW_BUST, VIEW_PAD, VIEW_FULL, VIEW_HAND = (100, 40, 824), (-48, 48, 1120), (-301, 62, 1626), (-148, 26, 1320)
FX0, FY0, FW, FH = 296, 430, 432, 320            # 얼굴(눈·눈썹·입) 작업 영역
NECK_BASE, NECK_TOP, NECK_LEN = (512.0, 790.0), (512.0, 722.0), 85.0      # 목 아래·위 관절
TKEY, SWITCH = 0.52, 0.22                        # 돌린 그림이 그대로 나오는 각도, 정면 그림과 겹치는 각도
TXA = {'L': 825, 'R': 831}
ARM_WRIST, ARM_HOLD = (300.0, 1850.0), (668.0, 1372.0)
A_SH, A_EL, A_WR = (545.0, 1100.0), (478.0, 1482.0), (289.0, 1864.0)
REST_S, REST_E, REST_W = 0.05, 0.2, 0.04         # 편하게 내린 팔 각도 (안쪽으로)
PAD_ART, PAD_Y = 0.95, 1383
SLEEVE = (46, 88, 104, 94, 46)                    # 옆으로 든 위팔 소매의 반 굵기: 어깨(위쪽), 가운데, 팔꿈치, 어깨(겨드랑이 쪽), 어깨 안쪽으로 겹치는 길이
LIFT_UP, LIFT_SIDE, LIFT_FORE, LIFT_LOW = 0.90, 0.30, 0.98, 215.0         # 든 팔: 윗팔 길이 비율(옆으로 들수록 더 짧게), 아랫팔 길이 비율, 팔꿈치가 어깨보다 최소 이만큼 아래
HAND_REACH, HAND_CUFF, HAND_SIZE, HAND_CX, HAND_CY, HAND_KX, HAND_KY = 474.0, 64.0, 2.42, 864.0, 645.0, 232.0, 285.0
B_YAW, B_Z, B_HIP, B_DIST = 0.36, 92.0, 1400.0, 2600.0                    # 몸 돌리기
H_CX, H_CY, H_YAW, H_PITCH, H_DIST = 512.0, 455.0, 0.52, 0.20, 1500.0     # 머리 돌리기
STRAND_WIDE = 2.8
FLICKS = (('h_flickL', 690, 292, 4.0, 3.0), ('h_flickR', 1050, 405, -32.0, 2.0))
HAIR_FRONT = ('h_crown', 'h_sideL', 'h_sideR', 'h_bangL', 'h_bangR', 'h_bangC')
HAIR_KEY = {'h_crown': 'crown', 'h_sideL': 'sideL', 'h_sideR': 'sideR', 'h_bangL': 'bangL', 'h_bangR': 'bangR', 'h_bangC': 'bangC'}
MESH = {'torso': (56, 48), 'neck': (10, 24), 'collar': (24, 4), 'backhair': (36, 36), 'head': (28, 28), 'h_crown': (46, 46), 'h_sideL': (26, 26),
        'h_sideR': (26, 26), 'h_bangL': (34, 34), 'h_bangR': (34, 34), 'h_bangC': (32, 32), 'h_ahoge': (12, 12), 'h_flickL': (12, 12), 'h_flickR': (12, 12),
        't_headL': (26, 26), 't_headR': (26, 26), 't_hairL': (52, 52), 't_hairR': (52, 52), 't_backL': (20, 20), 't_backR': (20, 20), 't_earL': (7, 7), 't_earR': (7, 7), 't_earbL': (7, 7), 't_earbR': (7, 7), 'bird': (30, 32)}
for _s in 'LR':
    MESH.update({'arm' + _s: (14, 34), 'armU' + _s: (10, 18), 'fore' + _s: (10, 10), 'hand' + _s: (8, 10)})

mx_ = lambda X: 0.9 * X - 265.6
my_ = lambda Y: 0.9 * Y - 48.7
tdx = lambda x, xa: 0.9375 * (829 + (x - xa) * 0.682) - 265.6
tdy = lambda y: 0.9375 * (247 + (y - 296) * 0.682) - 48.7
fdx = lambda x: 0.9375 * x - 265.6
fdy = lambda y: 0.9375 * y - 48.7


def clamp(v, a, b):
    return a if v < a else b if v > b else v


def _ss(e0, e1, x):
    t = clamp((x - e0) / (e1 - e0), 0.0, 1.0)
    return t * t * (3 - 2 * t)


def ssv(e0, e1, x):
    t = np.clip((x - e0) / (e1 - e0), 0.0, 1.0)
    return t * t * (3 - 2 * t)


def yaw_angle(yaw):
    return math.tanh(yaw * 0.95) / math.tanh(0.95) * H_YAW


# ------------------------------------------------------------ C 그리기 엔진 연결
class _Level(ctypes.Structure):
    _fields_ = [('w', ctypes.c_int), ('h', ctypes.c_int), ('px', ctypes.c_void_p)]


class _Tex(ctypes.Structure):
    _fields_ = [('n', ctypes.c_int), ('lv', _Level * 13)]


class _Cmd(ctypes.Structure):
    _fields_ = [('tex', ctypes.POINTER(_Tex)), ('pos', ctypes.c_void_p), ('uv', ctypes.c_void_p), ('cell', ctypes.c_void_p),
                ('nx', ctypes.c_int), ('ny', ctypes.c_int),
                ('vx', ctypes.c_float), ('vy', ctypes.c_float), ('vw', ctypes.c_float), ('vh', ctypes.c_float),
                ('alpha', ctypes.c_float), ('mode', ctypes.c_float), ('bias', ctypes.c_float),
                ('blend', ctypes.c_int), ('st_func', ctypes.c_int), ('st_ref', ctypes.c_int), ('st_write', ctypes.c_int), ('color', ctypes.c_int),
                ('sh', ctypes.c_float * 3), ('dir', ctypes.c_float * 4), ('yr', ctypes.c_float * 2)]


def _load_lib():
    base = getattr(sys, '_MEIPASS', os.path.dirname(os.path.abspath(__file__)))
    lib = ctypes.CDLL(os.path.join(base, 'raster.dll' if sys.platform == 'win32' else 'raster.so'))
    lib.render.argtypes = [ctypes.POINTER(_Cmd), ctypes.c_int, ctypes.c_void_p, ctypes.c_void_p] + [ctypes.c_int] * 4 + [ctypes.c_uint32]
    lib.render.restype = None
    return lib


class Tex:
    """프리멀티플 RGBA 그림 + 밉맵"""
    def __init__(self, rgba, levels=13):
        self.c = _Tex()
        self.set(rgba, levels)

    def set(self, rgba, levels=13):
        self.im = [np.ascontiguousarray(rgba)]
        while len(self.im) < levels and max(self.im[-1].shape[:2]) > 1:
            a = self.im[-1]
            self.im.append(np.ascontiguousarray(cv2.resize(a, (max(1, a.shape[1] // 2), max(1, a.shape[0] // 2)), interpolation=cv2.INTER_AREA)))
        self.c.n = len(self.im)
        for i, a in enumerate(self.im):
            self.c.lv[i].w, self.c.lv[i].h, self.c.lv[i].px = a.shape[1], a.shape[0], a.ctypes.data


class Mesh:
    def __init__(self, x, y, w, h, nx, ny, alpha=None):
        self.nx, self.ny = nx, ny
        u, v = np.meshgrid(np.linspace(0, 1, nx), np.linspace(0, 1, ny))
        self.qx, self.qy = (x + w * u).ravel(), (y + h * v).ravel()
        self.uv = np.stack([u.ravel(), v.ravel()], 1).astype(np.float32)
        self.pos = np.zeros((nx * ny, 2), np.float32)
        self.cell = None
        self.z = None
        if alpha is not None:                                    # 완전히 투명한 칸은 건너뛰기
            H, W = alpha.shape
            m = cv2.dilate(alpha, np.ones((25, 25), np.uint8))
            c = np.zeros((ny - 1, nx - 1), np.uint8)
            for j in range(ny - 1):
                y0, y1 = int(j * H / (ny - 1)), int(math.ceil((j + 1) * H / (ny - 1)))
                row = m[y0:y1].max(0)
                for i in range(nx - 1):
                    c[j, i] = row[int(i * W / (nx - 1)):int(math.ceil((i + 1) * W / (nx - 1)))].max() > 0
            self.cell = np.ascontiguousarray(c)

    def put(self, x, y):
        self.pos[:, 0], self.pos[:, 1] = x, y


# ------------------------------------------------------------ 머리 입체
def _arc(d, r):
    return np.sqrt(np.maximum(0.0, 1 - (d / r) ** 2))


def depth_of(name, qx, qy):
    dx, dy = qx - H_CX, qy - H_CY
    if name == 'backhair':
        low = ssv(60, 200, dy) * (1 - ssv(90, 215, np.abs(dx)))
        return depth_of('hair', qx, qy) * (1 - 0.85 * low)
    if name == 'hair':
        v = np.where(dy < 0, np.maximum(0.3, _arc(dy, 365)), 1 - 0.3 * ssv(120, 350, dy))
        return 168 * _arc(dx, 318) * v
    v = np.where(dy < 0, np.maximum(0.3, _arc(dy, 380)), 1 - 0.16 * ssv(120, 285, dy))
    face = 150 * _arc(dx, 238) * v
    if name == 'head':
        return face
    return face + 24 * np.exp(-(dx / 20) ** 2 - ((qy - 618) / 26) ** 2) + 7 * np.exp(-(dx / 40) ** 2 - ((qy - 672) / 26) ** 2)


def project(name, A, B, qx, qy, z):
    cA, sA, cB, sB = math.cos(A), math.sin(A), math.cos(B), math.sin(B)
    shell = 1.0 if name in ('hair', 'backhair') else 0.6
    dx, dy = qx - H_CX, qy - H_CY
    u = np.minimum(1.0, np.abs(dx) / 300)
    X = dx * (cA + (1 - cA) * u * shell) + z * sA
    Z1 = z * cA - dx * sA
    Y = dy * (cB + (1 - cB) * 0.7) + Z1 * sB
    Z = Z1 * cB - dy * sB
    p3 = (H_DIST - z) / (H_DIST - Z)
    return H_CX + X * p3, H_CY + Y * p3, p3


class Rig:
    def __init__(self, assets):
        self.dir = assets
        self.lib = _load_lib()
        with open(os.path.join(assets, 'meta.json'), encoding='utf-8') as f:
            self.meta = json.load(f)
        with open(os.path.join(assets, 'rig.json'), encoding='utf-8') as f:
            d = json.load(f)
        self.strands, self.pair_hair, self.pair_head = d['STRANDS'], d['PAIR_HAIR'], d['PAIR_HEAD']
        P = self.P = self.meta['parts']
        self.tex, self.m = {}, {}
        for n in MESH:
            im = self._load(n)
            self.tex[n] = Tex(im)
            x, y, w, h = P[n]
            self.m[n] = Mesh(x, y, w, h, *MESH[n], alpha=im[..., 3])
        self.tex['bird_blink'] = Tex(self._load('bird_blink'))
        for n in ('head', 't_headL', 't_headR'):                     # 얼굴 자리: 테두리 선 안쪽으로 살짝 좁힌 모양
            im = self.tex[n].im[0].copy()
            a = im[..., 3]
            rx, ry = int(round(3.6 / P[n][2] * a.shape[1])), int(round(3.6 / P[n][3] * a.shape[0]))
            k = np.zeros((2 * ry + 1, 2 * rx + 1), np.uint8)
            k[ry, :], k[:, rx] = 1, 1
            im[..., 3] = cv2.erode(a, k)
            self.tex[n + '_in'] = Tex(im)
        # 든 팔: 소매 그림과 입체 손
        self.sleeve = {}
        dl = math.hypot(A_EL[0] - A_SH[0], A_EL[1] - A_SH[1])
        ax, ay = (A_EL[0] - A_SH[0]) / dl, (A_EL[1] - A_SH[1]) / dl
        for s in 'LR':
            for n in ('foreH' + s, 'armUH' + s):
                self.tex[n] = Tex(self._load(n))
            px, py = P['armU' + s][:2]                                # 위팔 소매의 테두리: 어깨→팔꿈치 줄을 따라 [가운데 치우침, 반 굵기]
            yy, xx = np.nonzero(self.tex['armUH' + s].im[0][..., 3] > 128)
            X, Y = xx + (px + 265.6) / 0.9, yy + (py + 48.7) / 0.9
            X = (1727 - X if s == 'R' else X) - A_SH[0]
            Y = Y - A_SH[1]
            k, q = np.floor((X * ax + Y * ay) / 388 * 40 + 0.5).astype(int), -X * ay + Y * ax
            T = [(q[k == i].min(), q[k == i].max()) if (k == i).any() else (0.0, 0.0) for i in range(41)]
            for i in range(39, -1, -1):
                if T[i][1] - T[i][0] < 80:
                    T[i] = T[i + 1]
            self.sleeve[s] = (np.array([(a + b) / 2 for a, b in T]), np.array([max(30.0, (b - a) / 2) for a, b in T]))
            self.m['paste' + s] = Mesh(0, 0, 1, 1, 2, 2)
            self.tex['paste' + s] = Tex(np.zeros((8, 8, 4), np.uint8))
        self.hand = H3.HandArt(self.lib, os.path.join(assets, 'hand.bin'))
        im = self._load('hands')
        self.tex['hands'] = Tex(im)
        k = PAD_ART * 0.9
        w, h = 773 * k, 234 * k
        self.m['hands'] = Mesh(512 - (388 / 773) * w, my_(PAD_Y) - h, w, h, 14, 6, alpha=im[..., 3])
        self.m['face'] = Mesh(FX0, FY0, FW, FH, 24, 18)
        self.tex_face = None
        self.face_src = {n: self._load(n).astype(np.float32) for n in ('face_static', 'lowerlash', 'brows')}
        for s in 'LR':
            for k_ in ('white', 'iris', 'lash', 'hl'):
                self.face_src[f'eye{s}_{k_}'] = self._load(f'eye{s}_{k_}').astype(np.float32)
        e = self.meta['eyes']
        self.eye_c = {s: (e[s]['x'] + e[s]['iris'][0], e[s]['y'] + e[s]['iris'][1]) for s in 'LR'}
        for n in ('backhair', 'head') + HAIR_FRONT + ('h_ahoge', 'h_flickL', 'h_flickR'):
            self.m[n].z = depth_of('backhair' if n == 'backhair' else 'head' if n == 'head' else 'hair', self.m[n].qx, self.m[n].qy)
        self.m['face'].z = depth_of('face', self.m['face'].qx, self.m['face'].qy)
        for s in 'LR':
            self._prep_turn(self.m['t_head' + s], 'head', s)
            self._prep_turn(self.m['t_hair' + s], 'hair', s)
            for n in ('t_back', 't_ear', 't_earb'):
                self._prep_turn(self.m[n + s], 'hair', s)
        # 가닥 흔들림 비율은 미리 계산 (점마다 가닥 영향)
        sf = self._strand_prep
        for n in HAIR_FRONT:
            sf(self.m[n], HAIR_KEY[n])
        for n in ('h_ahoge', 'h_flickL', 'h_flickR'):
            sf(self.m[n], 'crown')
        sf(self.m['backhair'], 'backhair')
        sf(self.m['bird'], 'fox')
        for s in 'LR':
            sf(self.m['t_hair' + s], 'turn' + s)
            for n in ('t_back', 't_ear', 't_earb'):
                sf(self.m[n + s], 'turn' + s)
        # 볼·턱 변형도 미리
        for n in ('head', 'face'):
            m = self.m[n]
            dx = dy = 0.0
            for s in 'LR':
                ex = self.eye_c[s][0]
                sg = -1 if ex < 512 else 1
                rx, ry = m.qx - (ex + sg * 6), m.qy - 655
                g = np.exp(-(rx * rx + ry * ry) / (2 * 40 * 40))
                dx, dy = dx + (rx * 0.6 + sg * 18) * g, dy + ry * 0.45 * g
            m.puff = (dx, dy)
        for n in ('head', 'face', 't_headL', 't_headR'):
            self.m[n].jaw = ssv(682, 733, self.m[n].qy)
        f = self.m['face']
        g = lambda c, a, b: np.exp(-((f.qx - c[0]) / a) ** 2 - ((f.qy - c[1]) / b) ** 2)
        L, R = self.eye_c['L'], self.eye_c['R']
        f.sq = ((f.qx - L[0]) * g(L, 75, 60), g(L, 70, 70), (f.qx - R[0]) * g(R, 75, 60), g(R, 70, 70))
        near = lambda m, x, y: int(np.argmin((m.qx - x) ** 2 + (m.qy - y) ** 2))
        self.root = {}
        for s, tx in (('L', 781), ('R', 879)):
            T = self.m['t_hair' + s]
            x, y = tdx(tx, TXA[s]), tdy(300)
            k_ = near(T, x, y)
            self.root[s] = (k_, T.qx[k_] - x, T.qy[k_] - y)
        a = self.m['h_ahoge']
        k_ = near(a, fdx(858), fdy(252))
        self.root['a'] = (k_, a.qx[k_] - fdx(858), a.qy[k_] - fdy(252))
        T = self.m['t_hairR']
        self.flick_near = {n: int(np.argmin((T.bx - fdx(ax)) ** 2 + (T.by - fdy(ay)) ** 2)) for n, ax, ay, _, _ in FLICKS}
        self.pool = None
        self.threads = clamp(max((os.cpu_count() or 2) - 1, 2), 1, 4) if (os.cpu_count() or 1) > 1 else 1
        if self.threads > 1:
            self.pool = ThreadPoolExecutor(self.threads)
        self.fs = None
        self.W = self.H = 0

    def _load(self, n):
        with open(os.path.join(self.dir, n + '.png'), 'rb') as f:                 # 한글 경로에서도 열리게
            im = cv2.imdecode(np.frombuffer(f.read(), np.uint8), cv2.IMREAD_UNCHANGED)
        im = cv2.cvtColor(im, cv2.COLOR_BGRA2RGBA).astype(np.uint16)
        im[..., :3] = (im[..., :3] * im[..., 3:4] + 127) // 255
        return np.ascontiguousarray(im.astype(np.uint8))

    # ---- 준비
    def _prep_turn(self, m, name, turn):
        """돌린 그림의 점이 '정면이었다면 어디였을지'를 거꾸로 찾아 둠"""
        sg = -1 if turn == 'L' else 1
        ds = np.arange(-330, 331, 6, dtype=np.float64)

        def inv(x, y):
            x, y = np.atleast_1d(np.asarray(x, np.float64)), np.atleast_1d(np.asarray(y, np.float64))
            by = y.copy()
            n = len(x)
            for _ in range(3):
                qx = H_CX + ds[None, :].repeat(n, 0)
                qy = by[:, None].repeat(len(ds), 1)
                X, _, _ = project(name, sg * TKEY, 0.0, qx, qy, depth_of(name, qx, qy))
                bd, be = np.zeros(n), np.zeros(n)
                for i in range(n):                                   # 웹판과 같은 순서로 찾기
                    lo = hi = best = None
                    px, pd = -1e9, 0.0
                    xi, Xi = x[i], X[i]
                    for k, d in enumerate(ds):
                        Xk = Xi[k]
                        if Xk < px:
                            if d > 0:
                                break
                            px, pd, lo = Xk, d, None
                            continue
                        if lo is None:
                            lo = (Xk, d)
                            if xi <= Xk:
                                best = (d, xi - Xk)
                        elif best is None and xi <= Xk and Xk > px:
                            best = (pd + (d - pd) * (xi - px) / (Xk - px), 0.0)
                        px, pd, hi = Xk, d, (Xk, d)
                    if best is None:
                        best = (hi[1], xi - hi[0])
                    bd[i], be[i] = best
                _, _, p3 = project(name, sg * TKEY, 0.0, H_CX + bd, by, depth_of(name, H_CX + bd, by))
                by = H_CY + (y - H_CY) / p3
            return H_CX + bd, by, be

        pts = []
        for p in (self.pair_hair if name == 'hair' else self.pair_head):
            tp = p[1 if sg < 0 else 2]
            if not tp:
                continue
            fx, fy = fdx(p[0][0]), fdy(p[0][1])
            Tx, Ty = tdx(tp[0], TXA[turn]), tdy(tp[1])
            Fx, Fy, _ = project(name, sg * SWITCH, 0.0, np.float64(fx), np.float64(fy), depth_of(name, np.float64(fx), np.float64(fy)))
            v = [float(q[0]) for q in inv(Tx, Ty)]
            Gx, Gy, _ = project(name, sg * SWITCH, 0.0, np.float64(v[0]), np.float64(v[1]), depth_of(name, np.float64(v[0]), np.float64(v[1])))
            pts.append((Tx, Ty, clamp(float(Fx - Gx) - v[2], -45, 45), clamp(float(Fy - Gy), -40, 40)))
        m.bx, m.by, m.ex = inv(m.qx, m.qy)
        m.z = depth_of(name, m.bx, m.by)
        sw, sx, sy = np.full(len(m.qx), 0.02), 0.0, 0.0
        for Tx, Ty, rx, ry in pts:
            w = 1 / (1 + ((m.qx - Tx) ** 2 + (m.qy - Ty) ** 2) / 1400) ** 1.5
            sw, sx, sy = sw + w, sx + w * rx, sy + w * ry
        m.rx, m.ry = sx / sw, sy / sw
        if name == 'hair':                                            # 바뀌는 순간 돌린 머리 윤곽을 정면 머리 윤곽에 맞춤
            x, y, _ = project(name, sg * SWITCH, 0.0, m.bx, m.by, m.z)
            X, Y = x + m.ex + m.rx - H_CX, y + m.ry - H_CY
            r, a = np.maximum(np.hypot(X, Y), 1e-6), np.mod(np.arctan2(Y, X) / (math.pi / 36) + 72, 72)
            i = np.floor(a).astype(int) % 72
            j, t = (i + 1) % 72, a - np.floor(a)
            D, Q = (np.array(v, np.float64) for v in H3.DATA['OUTLINE'][turn])
            d = (D[i] * (1 - t) + D[j] * t) * ssv(0.62, 1, r / (Q[i] * (1 - t) + Q[j] * t))
            m.rx, m.ry = m.rx + X / r * d, m.ry + Y / r * d

    def _strand_prep(self, m, key):
        L = self.strands[key]
        W = np.zeros((len(m.qx), len(L)))
        roll = np.zeros(len(m.qx))
        for i, (tip, root, wd, _) in enumerate(L):
            vx, vy = tip[0] - root[0], tip[1] - root[1]
            t = ((m.qx - root[0]) * vx + (m.qy - root[1]) * vy) / (vx * vx + vy * vy)
            d = ((m.qx - root[0] - t * vx) ** 2 + (m.qy - root[1] - t * vy) ** 2) / (wd * wd * STRAND_WIDE)
            w = np.where((t > 0) & (d <= 9), np.exp(-np.minimum(d, 50)) * np.clip(t, 0, 1) ** 1.6, 0.0)
            W[:, i] = w
            roll += w * (m.qy - root[1]) * 0.15
        n = np.maximum(1.0, W.sum(1))
        m.sw, m.sroll, m.skey = W / n[:, None], roll / n, key

    def _strand(self, m, offs, roll_h):
        if not offs:
            return 0.0, 0.0
        o = np.asarray(offs[m.skey])
        d = m.sw @ o
        return d[:, 0] + rollmul(m.sroll, roll_h), d[:, 1]

    # ------------------------------------------------------------ 크기 맞춤
    def build(self, s, full=True):
        """s: 창 높이 / 984. 창 크기와 얼굴 작업 해상도를 정함"""
        self.s = s
        self.W, self.H = int(round(CW * s)), int(round(CH * s))
        self.fb = np.zeros((self.H, self.W, 4), np.uint8)
        self.st = np.zeros((self.H, self.W), np.uint8)
        self.set_face_scale(full)

    def set_face_scale(self, full):
        fs = clamp(round((self.s * CW / (VIEW_FULL[2] if full else VIEW_BUST[2])) * (1.6 if full else 1.25) * 20) / 20, 0.45, 1.8)
        if fs == self.fs:
            return
        self.fs = fs
        S, P = self.face_src, self.P
        self.fw, self.fh = int(round(FW * fs)), int(round(FH * fs))

        def place(name, x, y, w, h):                            # 얼굴 캔버스의 정확한(소수점) 자리에 맞춰 줄이기
            a = S[name]
            kx, ky = w * fs / a.shape[1], h * fs / a.shape[0]
            X, Y = (x - FX0) * fs, (y - FY0) * fs
            x0, y0 = int(math.floor(X)), int(math.floor(Y))
            nw, nh = int(math.ceil(X + w * fs)) - x0 + 1, int(math.ceil(Y + h * fs)) - y0 + 1
            q = 1
            while kx * q < 0.75:                                # 많이 줄일 땐 먼저 절반으로
                q *= 2
            b = cv2.resize(a, (max(1, a.shape[1] // q), max(1, a.shape[0] // q)), interpolation=cv2.INTER_AREA) if q > 1 else a
            kx, ky = w * fs / b.shape[1], h * fs / b.shape[0]
            M = np.float32([[kx, 0, X - x0 + 0.5 * kx - 0.5], [0, ky, Y - y0 + 0.5 * ky - 0.5]])
            return np.clip(cv2.warpAffine(b, M, (nw, nh), flags=cv2.INTER_LINEAR), 0, 255), x0, y0
        self.f_base = np.zeros((self.fh, self.fw, 4), np.float32)
        _over(self.f_base, *place('face_static', *P['face_static']))
        self.f_lowerlash = place('lowerlash', *P['lowerlash'])
        self.f_brows = place('brows', *P['brows'])
        self.eyes = {}
        for s in 'LR':
            e = self.meta['eyes'][s]
            top, bot, D = (np.array(e[k], np.float64) for k in ('top', 'bot', 'D'))
            xl, xr = e['xl'], e['xr']
            top[:xl], top[xr + 1:] = top[xl], top[xr]
            bot[:xl], bot[xr + 1:] = bot[xl], bot[xr]
            lay = {}
            for k in ('white', 'iris', 'lash', 'hl'):
                lay[k], x0, y0 = place(f'eye{s}_{k}', e['x'], e['y'], e['w'], e['h'])
            h, w = lay['white'].shape[:2]
            yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
            cols = (np.arange(w) + 0.5 + x0) / fs + FX0 - e['x'] - 0.5                   # 이 칸이 눈 그림의 몇 번째 열인지
            xs = np.arange(e['w'])
            oy = (e['y'] - FY0) * fs - y0
            f = lambda a: (np.interp(cols, xs, a) * fs).astype(np.float32)
            lay.update(x=x0, y=y0, w=w, h=h, top=f(top) + np.float32(oy), bot=f(bot) + np.float32(oy), D=f(D), xx=xx, yy=yy,
                       inr=np.clip(np.minimum(cols - (xl - 1) + 1, (xr + 1) - cols + 1), 0, 1).astype(np.float32))
            self.eyes[s] = lay

    # ------------------------------------------------------------ 얼굴 합성
    def compose_face(self, p):
        s = self.fs
        out = self.f_base.copy()
        ups = self.meta.get('eye_up', 9) * 0.85 * s
        cls, wids = {}, {}
        for sd in 'LR':
            raw = clamp(p['eye_' + sd], 0, 1.3)
            o = min(raw, 1.0)
            wids[sd] = min((max(0.0, raw - 1) / 0.3 + max(0.0, -p['gaze_y']) * 0.35) * _ss(0.85, 1, o), 1.2) * ups
            cls[sd] = clamp(1 - o + max(0.0, p['gaze_y']) * 0.12, 0, 1)
        shift = lambda a, dx, dy, e: cv2.warpAffine(a, np.float32([[1, 0, dx], [0, 1, dy]]), (e['w'], e['h']), flags=cv2.INTER_LINEAR)
        for sd in 'LR':
            e, c, up = self.eyes[sd], cls[sd], wids[sd]
            fade = 1 - _ss(0.8, 1, c)
            if fade < 0.003:
                continue
            lid = e['top'] + np.float32(c) * e['D'] + np.float32(c * 2.5 * s - up)
            m_lid = np.clip(e['yy'] + 0.5 - lid[None] + 0.5, 0, 1)
            clip = (m_lid * np.clip(e['bot'][None] + 0.5 * s - e['yy'], 0, 1) * e['inr'][None])[..., None]
            gx, gy = p['gaze_x'] * 11 * s, p['gaze_y'] * 9 * s
            eye = e['white'] * m_lid[..., None]
            for im in (shift(e['iris'], gx, gy, e), shift(e['hl'], gx + p.get('hl_x', 0) * s, gy + p.get('hl_y', 0) * s, e)):
                im *= clip
                eye *= 1 - im[..., 3:4] / 255
                eye += im
            _over(out, eye * np.float32(fade) if fade < 0.997 else eye, e['x'], e['y'])
        _over(out, *self.f_lowerlash)
        for sd in 'LR':
            e, c, up = self.eyes[sd], cls[sd], wids[sd]
            lash = e['lash']
            if c >= 0.003 or up >= 0.05 * s:
                my = e['yy'] - (np.float32(c) * (e['D'] + np.float32(4 * s)) - np.float32(up))[None]
                lash = cv2.remap(lash, e['xx'], my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
            _over(out, lash, e['x'], e['y'])
        # 눈썹: 양쪽 따로 기울기
        b, bx, by = self.f_brows
        X, Y, w, h = self.P['brows']
        ba, up = p.get('brow_a', 0.0), p['brow'] * 7
        mid = int(round((X - FX0 + w / 2) * s)) - bx
        for k in (0, 1):
            part = b.copy()
            if k:
                part[:, :mid] = 0
            else:
                part[:, mid:] = 0
            cx, cy = (X - FX0 + w * (0.74 if k else 0.26)) * s - bx, (Y - FY0 + h / 2) * s - by
            a = (-1 if k else 1) * ba * 0.16
            ca, sa = math.cos(a), math.sin(a)
            M = np.float32([[ca, -sa, cx - ca * cx + sa * cy], [sa, ca, cy - sa * cx - ca * cy + (max(0.0, ba) * 3 - up) * s]])
            _over(out, cv2.warpAffine(part, M, (b.shape[1], b.shape[0] + int(12 * s)), flags=cv2.INTER_LINEAR), bx, by)
        self._mouth(p, out)
        return out

    def _mouth(self, p, out):
        """입을 코드로 그리기 (벌림·너비·오므림·입꼬리 좌우·윗입술·치우침·입 다묾)"""
        s = self.fs
        g = lambda k, a=0.0, b=1.0: clamp(float(p.get(k, 0.0)), a, b)
        o, rnd, wd, sm, fr, sa = g('mouth'), g('m_round'), g('m_wide'), g('m_smile'), g('m_frown'), g('m_sa', -1)
        up, pr, mx = g('m_up'), g('m_press'), g('m_x', -1)
        cx, yc, SC = 512 + 7 * mx, 669.5, 0.6
        hw = SC * max(14.0, ((30 - 11 * rnd) + 12 * o * (1 - rnd) + 20 * wd * (1 - rnd) + 5 * sm * (1 - rnd)) * (1 - 0.1 * pr))
        H = 1.2 if pr > 0.5 else SC * o * 56 * (1 + 0.1 * rnd) + 1.6
        uf = 0.28 + 0.12 * rnd
        hu, hl = H * uf + 5 * up * (1 - pr), H * (1 - uf)
        Ht = hu + hl
        sL, sR = clamp(sm - sa * 0.5, 0, 1), clamp(sm + sa * 0.5, 0, 1)
        lift = lambda v: (-10 * v - 3 * wd) * (1 - 0.4 * o) + 9 * fr * (1 - 0.3 * o)
        shut = 1 - 0.3 * (1 - _ss(2.4, 8, Ht))
        cL, cR = yc + lift(sL) * shut, yc + lift(sR) * shut
        Lx, Rx, Ty, By, k = cx - hw, cx + hw, yc - hu, yc + hl, 0.5523
        px0, px1 = int(math.floor((Lx - 14 - FX0) * s)), int(math.ceil((Rx + 14 - FX0) * s))
        py0, py1 = int(math.floor((min(Ty, cL, cR) - 12 - FY0) * s)), int(math.ceil((max(By, cL, cR) + 16 - FY0) * s))
        SS = 3 if s < 1.2 else 2
        u = s * SS
        Wd, Hd = (px1 - px0) * SS, (py1 - py0) * SS
        T = lambda pts: (np.asarray(pts, np.float64) - (FX0, FY0)) * u - (px0 * SS, py0 * SS)

        def path(dy=0.0):
            return T(np.concatenate([
                _bez((Lx, cL + dy), (Lx, cL + (Ty - cL) * k + dy), (cx - hw * k, Ty + dy), (cx, Ty + dy)),
                _bez((cx, Ty + dy), (cx + hw * k, Ty + dy), (Rx, cR + (Ty - cR) * k + dy), (Rx, cR + dy)),
                _bez((Rx, cR + dy), (Rx, cR + (By - cR) * k + dy), (cx + hw * k, By + dy), (cx, By + dy)),
                _bez((cx, By + dy), (cx - hw * k, By + dy), (Lx, cL + (By - cL) * k + dy), (Lx, cL + dy))]))

        def fill(pts):
            m = np.zeros((Hd, Wd), np.uint8)
            cv2.fillPoly(m, [np.round((pts - 0.5) * 16).astype(np.int32)], 255, cv2.LINE_AA, 4)
            return m.astype(np.float32) / 255

        def stroke(pts, w, closed=False):
            m = np.zeros((Hd, Wd), np.uint8)
            cv2.polylines(m, [np.round((pts - 0.5) * 16).astype(np.int32)], closed, 255, max(1, int(round(w * u))), cv2.LINE_AA, 4)
            return m.astype(np.float32) / 255

        def ell(x, y, ax, ay):
            t = np.linspace(0, 2 * math.pi, 40, endpoint=False)
            return fill(T(np.stack([x + ax * np.cos(t), y + ay * np.sin(t)], 1)))
        buf = np.zeros((Hd, Wd, 4), np.float32)
        oa = _ss(2.4, 4.6, Ht)
        ca = 1 - oa
        if ca > 0.003:
            gap, cm, t = 3.2 * (1 - pr), yc + 0.9 + ((cL + cR) / 2 - yc) * 0.12, np.linspace(0, 1, 14)[:, None]
            m = np.zeros((Hd, Wd), np.float32)
            for a, b, c in (((Lx, cL), (Lx + (cx - Lx) * 0.46, cm + (cL - cm) * 0.04 + 0.9), (cx - gap, cm)),
                            ((cx + gap, cm), (Rx + (cx - Rx) * 0.46, cm + (cR - cm) * 0.04 + 0.9), (Rx, cR))):
                a, b, c = map(np.array, (a, b, c))
                m = np.maximum(m, stroke(T((1 - t) ** 2 * a + 2 * (1 - t) * t * b + t ** 2 * c), 1.7 + 1.1 * pr))
            _paint(buf, m, (196, 62, 74), 0.9 * ca)
        if oa > 0.003:
            body = fill(path())
            if Ht > 5:
                _paint(buf, cv2.GaussianBlur(fill(path(3.5)), (0, 0), 2.5 * SS * min(1.0, s)), (150, 90, 95), 0.28 * oa)
                _paint(buf, fill(path(2.2)), (214, 150, 155), 0.9 * oa)
            y0, y1 = (Ty - FY0) * u - py0 * SS, (By - FY0) * u - py0 * SS
            tt = np.clip((np.arange(Hd, dtype=np.float32) + 0.5 - y0) / max(y1 - y0, 1.0), 0, 1)
            c0, c1 = np.array((116, 52, 74), np.float32), np.array((168, 86, 106), np.float32)
            _paint(buf, body, np.broadcast_to(c0 + (c1 - c0) * tt[:, None, None], (Hd, Wd, 3)), oa)
            if Ht > 7:
                th = min(Ht * 0.22, 13) * (1 - 0.55 * rnd)
                _paint(buf, ell(cx, Ty - 1, hw * 0.96, th + 1) * body, (240, 232, 234), oa)
                if wd > 0.5 and Ht > 11:
                    _paint(buf, ell(cx, By + 1, hw * 0.86, min(hl * 0.3, 8)) * body, (240, 232, 234), oa)
                if Ht > 14:
                    tw, tcy, thh = hw * (0.66 - 0.28 * rnd), By - hl * (0.30 + 0.12 * wd - 0.06 * o), hl * (0.55 + 0.2 * wd - 0.15 * rnd)
                    _paint(buf, ell(cx, tcy + thh * 0.35, tw, thh) * body, (217, 138, 150), oa)
                    _paint(buf, stroke(T([(cx, tcy - thh * 0.45), (cx, tcy + thh * 0.25)]), 1.2) * body, (160, 70, 85), 0.5 * oa)
                al = np.where(tt < 0.35, 0.45 * (1 - tt / 0.35), 0.12 * (tt - 0.35) / 0.65)[:, None].astype(np.float32)
                _paint(buf, body * al, (40, 10, 25), oa)
            _paint(buf, stroke(path(), 1.5, True), (96, 40, 58), 0.8 * oa)
        _over(out, cv2.resize(buf, (px1 - px0, py1 - py0), interpolation=cv2.INTER_AREA), px0, py0)

    # ------------------------------------------------------------ 변형
    def _warp_head(self, m, name, st, dx=0.0, dy=0.0, turn=False):
        A = yaw_angle(st['yaw'])
        B = math.tanh(st['pitch'] * 0.9) / math.tanh(0.9) * H_PITCH
        if turn:
            res = st['res']
            x, y, _ = project(name, A, B, m.bx, m.by, m.z)
            x, y = x + m.ex + m.rx * res, y + m.ry * res
        else:
            x, y, _ = project(name, A, B, m.qx, m.qy, m.z)
        ca, sa = math.cos(st['roll']), math.sin(st['roll'])
        (px, py), (tx, ty) = NECK_TOP, st['t']
        rx, ry = x + dx - px, y + dy - py
        m.put(ca * rx - sa * ry + px + tx, sa * rx + ca * ry + py + ty)

    def _body(self, p):
        A, ro, br, bp = clamp(p['body_yaw'], -1, 1) * B_YAW, p['body_roll'], p['breath'], p['body_pitch']
        hx, lag, bodyx = p['hip_x'], p['cloth'], p['body_x']

        def F(qx, qy):
            qx, qy = np.asarray(qx, np.float64), np.asarray(qy, np.float64)
            dx, up = qx - 512, 1 - ssv(840, 1230, qy)
            Ay = A * (1 - 0.6 * ssv(1080, 1480, qy)) * (1 - ssv(1650, 2010, qy))
            sA, cA = np.sin(Ay), np.cos(Ay)
            v, a = 0.72 + 0.28 * np.exp(-((qy - 980) / 190) ** 2), np.minimum(np.abs(dx) / 340, 1)
            z = B_Z * v * np.sqrt(1 - a * a)
            X, dz = dx * (1 - (1 - cA) * 0.8) + z * sA, z * (cA - 1) - dx * sA
            pz = B_DIST / (B_DIST - dz)
            x = 512 + X * pz * (1 + 0.007 * br * np.exp(-((qy - 960) / 170) ** 2) + 0.010 * bp * up)
            y = 1000 + (qy - 1000) * pz + (-5.5 * br + 7 * bp) * up
            c = ssv(1120, 1540, qy) * ssv(85, 160, np.abs(dx)) * (1 - ssv(1645, 1730, qy))
            x, y = x + lag * c, y - abs(lag) * 0.12 * c
            w = 1 - ssv(1040, 1500, qy)
            c1, s1, rx, ry = np.cos(ro * w), np.sin(ro * w), x - 512, y - B_HIP
            x, y = 512 + c1 * rx - s1 * ry, B_HIP + s1 * rx + c1 * ry
            return x + bodyx * (1 - ssv(1180, 1900, qy)) + hx * np.exp(-((qy - 1430) / 260) ** 2) * (1 - ssv(1650, 2000, qy)), y
        cr, sr = math.cos(ro), math.sin(ro)

        def at(qx, qy, ax, ay):
            fx, fy = F(ax, ay)
            dx, dy = qx - ax, qy - ay
            return fx + cr * dx - sr * dy, fy + sr * dx + cr * dy

        def arm(qx, qy, right, w):
            x, y = at(qx, qy, mx_(1727 - A_SH[0]) if right else mx_(A_SH[0]), my_(A_SH[1]))
            if np.min(w) >= 1:
                return x, y
            bx, by = F(qx, qy)
            return bx + (x - bx) * w, by + (y - by) * w
        return F, at, arm

    def _arms(self, p, at, arm, draw, late):
        k = p.get('pad', 0.0)
        e = _ss(0, 1, k)
        ang = p.get('arm') or {s: (REST_S, REST_E, REST_W) for s in 'LR'}
        dl = math.hypot(A_WR[0] - A_EL[0], A_WR[1] - A_EL[1])
        dux, duy = (A_WR[0] - A_EL[0]) / dl, (A_WR[1] - A_EL[1]) / dl

        def run(m, right, pose):
            X, Y = (m.qx + 265.6) / 0.9, (m.qy + 48.7) / 0.9
            x, y = pose(1727 - X if right else X, Y)
            m.put(*arm(mx_(1727 - x if right else x), my_(y), right, ssv(1120, 1310, Y)))
        for s in 'LR':
            right = s == 'R'
            as_, ae, aw = ang[s]
            sh = lambda P, w, a=as_: _rot(P[0], P[1], A_SH, -a * (1 - e) * w)
            hd = (p.get('hands') or {}).get(s)
            if k <= 0.001 and hd and hd['u'] > 0.001:
                self._raise(p, at, arm, draw, run, s, hd, as_, ae, late)
                continue
            if k <= 0.001:
                run(self.m['hand' + s], right, lambda X, Y: sh(_rot(*_rot(X, Y, A_WR, -aw), A_EL, -ae), 1.0))
                draw('hand' + s)
                run(self.m['arm' + s], right, lambda X, Y: sh(_rot(X, Y, A_EL, -ae * ssv(-150, 150, (X - A_EL[0]) * dux + (Y - A_EL[1]) * duy)), ssv(1140, 1340, Y)))
                draw('arm' + s)
            else:
                run(self.m['armU' + s], right, lambda X, Y: sh((X, Y), ssv(1140, 1340, Y)))
                draw('armU' + s)
        if k <= 0.001:
            return
        E, W0, W1 = A_EL, ARM_WRIST, ARM_HOLD
        A0, A1 = math.atan2(W0[1] - E[1], W0[0] - E[0]), math.atan2(W1[1] - E[1], W1[0] - E[0])
        l0, l1 = math.hypot(W0[0] - E[0], W0[1] - E[1]), math.hypot(W1[0] - E[0], W1[1] - E[1])
        sL, sC, ux, uy = 1 + (l1 / l0 - 1) * e, 1 - 0.2 * e, math.cos(A0), math.sin(A0)
        hand_a, pad_a, tuck, wyl = 1 - _ss(0.385, 0.415, e), _ss(0.5, 0.54, e), _ss(0.06, 0.42, e) * 120, 0.0
        for s in 'LR':
            right = s == 'R'
            as_, ae, aw = ang[s]
            E2 = _rot(E[0], E[1], A_SH, -as_ * (1 - e))
            th = A0 - (as_ + ae) * (1 - e) + (A1 - A0) * e
            vx, vy = math.cos(th), math.sin(th)

            def put(X, Y, E2=E2, vx=vx, vy=vy):
                dx, dy = X - E[0], Y - E[1]
                u, v = (dx * ux + dy * uy) * sL, (-dx * uy + dy * ux) * sC
                return E2[0] + u * vx - v * vy, E2[1] + u * vy + v * vx
            if hand_a > 0.01:                                       # 편 손은 소매 안으로 쏙
                run(self.m['hand' + s], right, lambda X, Y: put(*_rot(X - dux * tuck, Y - duy * tuck, A_WR, -aw)))
                draw('hand' + s, alpha=hand_a)
            run(self.m['fore' + s], right, put)
            if not right:
                wyl = E2[1] + vy * l0 * sL
        if pad_a > 0.01:
            m = self.m['hands']
            m.put(*at(m.qx, m.qy + (wyl - W1[1]) * 0.9, 512.0, 1010.0))
            draw('hands', alpha=pad_a)
        draw('foreL')
        draw('foreR')

    def _raise(self, p, at, arm, draw, run, s, hd, as_, ae, late):
        """손 들기: 카메라 속 손 자리를 따라 팔꿈치가 접히고, 소매 끝에서 손가락이 따로 움직이는 손이 나옴"""
        right, S, E, e = s == 'R', A_SH, A_EL, _ss(0, 1, hd['u'])
        A0 = math.atan2(ARM_WRIST[1] - E[1], ARM_WRIST[0] - E[0])
        l0 = math.hypot(ARM_WRIST[0] - E[0], ARM_WRIST[1] - E[1])
        L2, L1 = l0 + HAND_CUFF, math.hypot(E[0] - S[0], E[1] - S[1])
        Er, ar = _rot(E[0], E[1], S, -as_), A0 - as_ - ae             # 내린 팔의 팔꿈치·손목
        Wr = (Er[0] + math.cos(ar) * L2, Er[1] + math.sin(ar) * L2)
        RE, T2, fo = HAND_REACH * (1 - (1 - LIFT_FORE) * e), hd.get('two', 0.0), hd.get('fore')

        def ik(W):                                                    # 손목 자리 → 팔꿈치, 팔뚝 방향, 팔뚝 길이. 팔꿈치는 몸 옆에 낮게
            hx = S[0] - 52 + 0.30 * clamp(W[0] - S[0], -260, 60)
            hy = S[1] + L1 * LIFT_UP - 0.22 * clamp(1050 - W[1], 0, 300)
            ex, ey = Er[0] + (hx - Er[0]) * e, Er[1] + (hy - Er[1]) * e
            if fo and fo[3] > 0.01:                                   # 카메라에서 본 팔뚝 방향 쪽으로 팔꿈치를 옮김
                fl = math.hypot(fo[0], fo[1]) or 1.0
                c, r = 0.62 * fo[3] * e * clamp((fo[2] - 0.35) / 0.4, 0.15, 1), RE * clamp(fo[2], 0.6, 1)
                ex += (W[0] - fo[0] / fl * r - ex) * c
                ey += (W[1] - fo[1] / fl * r - ey) * c
                ex = min(ex, S[0] + 60)
            d = math.hypot(W[0] - ex, W[1] - ey)
            if d > RE:
                ex, ey = ex + (W[0] - ex) / d * (d - RE), ey + (W[1] - ey) / d * (d - RE)
            ey += (max(ey, S[1] + LIFT_LOW) - ey) * e
            r = math.hypot(ex - S[0], ey - S[1])
            m = L1 * (1 + (LIFT_UP - LIFT_SIDE * abs(ex - S[0]) / max(r, 1) - 1) * e)
            if r > m:
                ex, ey = S[0] + (ex - S[0]) * m / r, S[1] + (ey - S[1]) * m / r
            d = math.hypot(W[0] - ex, W[1] - ey)
            return (ex, ey), math.atan2(W[1] - ey, W[0] - ex), clamp(d, L2 * (0.62 - 0.2 * T2), L2 * (1.04 - (1.04 - LIFT_FORE * 1.06) * e * (1 - T2) + 0.3 * T2))
        T, bow = hd['pos'], math.sin(math.pi * e) * 150
        W = (Wr[0] + (T[0] - Wr[0]) * e - bow, Wr[1] + (T[1] - Wr[1]) * e)
        (E2, th, ln), fin = ik(W), ik(T)[1]
        # 위팔: 어깨에서 팔꿈치 쪽으로 돌고, 앞으로 뻗으면 짧아 보임. 옆으로 들면 굵기를 정해 둔 통으로 다시 폄
        ax, ay, rr = (E[0] - S[0]) / L1, (E[1] - S[1]) / L1, math.hypot(E2[0] - S[0], E2[1] - S[1]) / L1
        al = math.atan2(E2[1] - S[1], E2[0] - S[0]) - math.atan2(ay, ax)
        hi, (edc, edh) = _ss(0.12, 0.36, e), self.sleeve[s]
        lift, shr = _ss(0.30, 0.85, abs(al)) * e, 1 - 0.17 * hi
        bx0, by0 = math.cos(al) * ax - math.sin(al) * ay, math.sin(al) * ax + math.cos(al) * ay

        def up(X, Y):
            dx, dy = X - S[0], Y - S[1]
            u, p0 = dx * ax + dy * ay, -dx * ay + dy * ax
            v, u1 = p0 * (1 - 0.24 * hi * ssv(90, 380, u)), np.where(u > 0, u * rr * shr, u)
            x, y = _rot(S[0] + u1 * ax - v * ay, S[1] + u1 * ay + v * ax, S, al * ssv(1130, 1330, Y))
            if lift > 0:
                k = np.clip(u / 388, 0.07, 0.97)
                q, h = p0 - np.interp(k * 40, np.arange(41), edc), np.interp(k * 40, np.arange(41), edh)
                b0 = np.where(q > 0, SLEEVE[0], SLEEVE[3])
                w = q * (b0 + (SLEEVE[1] - b0) * np.where(q > 0, ssv(0.02, 0.6, k), ssv(0.02, 0.42, k)) + (SLEEVE[2] - SLEEVE[1]) * ssv(0.45, 1, k)) * (1 - 0.42 * ssv(0.62, 0.97, k)) / h
                u2 = -SLEEVE[4] + (u - 27) * (rr * 388 * (1 - 0.32 * hi) + SLEEVE[4]) / 361
                x, y = x + (S[0] + 8 + u2 * bx0 - w * by0 - x) * lift, y + (S[1] + 6 + u2 * by0 + w * bx0 - y) * lift
            return x, y
        run(self.m['armU' + s], right, up)
        if hi < 1:
            draw('armU' + s)
        if hi > 0:
            draw('armU' + s, tex=self.tex['armUH' + s], alpha=hi)

        def later():                                                  # 팔뚝과 손은 맨 앞에
            vx, vy, ux, uy = math.cos(th), math.sin(th), math.cos(A0), math.sin(A0)
            sL, sC, nw = (ln - HAND_CUFF) / l0, 1 - 0.08 * e, _ss(0.10, 0.42, e)

            def put(X, Y, g=1.0):
                dx, dy = X - E[0], Y - E[1]
                u, v = (dx * ux + dy * uy) * sL, (-dx * uy + dy * ux) * sC * g
                return E2[0] + u * vx - v * vy, E2[1] + u * vy + v * vx
            flip = lambda X, Y: put(X, Y, -1.0)
            fore, paste = 'fore' + s, 'paste' + s
            if e < 0.13:                                              # 내린 손 그림은 소매 안으로
                tuck = _ss(0, 0.13, e) * 270
                run(self.m['hand' + s], right, lambda X, Y: put(X - ux * tuck, Y - uy * tuck))
                draw('hand' + s)
            hand = nw > 0
            if hand:
                one = np.ones(1)
                spot = lambda wx, wy: [float(v[0]) for v in arm(one * mx_(1727 - wx if right else wx), one * my_(wy), right, one)]
                l = ln - (1 - nw) * 235
                wx, wy = E2[0] + vx * l, E2[1] + vy * l
                r, r1 = spot(wx, wy), spot(wx + vx * 10, wy + vy * 10)
                if T2 > 0:                                            # 두 손 하트는 몸 한가운데에 같이 붙여서 안 벌어지게
                    g = at(mx_(1727 - wx if right else wx), my_(wy), 512.0, 1010.0)
                    for i in (0, 1):
                        d = (float(g[i]) - r[i]) * T2
                        r[i] += d
                        r1[i] += d
                roll = th - fin + (-1 if right else 1) * p['body_roll'] * T2          # 팔이 올라오는 동안 손도 팔뚝을 따라 돎
                HR = hd['pose']['R']
                hl = math.hypot(HR[1], HR[4])
                if hl > 0.35:                                         # 손목이 꺾일 수 있는 만큼만
                    d = math.atan2(-HR[4], -HR[1]) - fin
                    d = math.atan2(math.sin(d), math.cos(d))
                    over = abs(d) - (1.15 + 0.7 * (fo[3] * clamp((0.95 - fo[2]) / 0.35, 0, 1) if fo else 0.3)) - 3 * T2 - (3 if hd.get('one') else 0)
                    if over > 0:
                        HR = H3.spin_z(HR, -math.copysign(1, d) * over * _ss(0.35, 0.7, hl))
                pose = dict(R=H3.spin_z(HR, roll), f=hd['pose']['f'], th=hd['pose']['th'])
                x, y, w, h = self._hand(s, pose, r, HAND_SIZE * hd['size'], (r1[0] - r[0], r1[1] - r[1]))
                m = self.m[paste]
                m.put(x + w * m.qx, y + h * m.qy)
            run(self.m[fore], right, put if hi < 1 else flip)
            tH, tP = self.tex['foreH' + s], self.tex[paste]
            if hi > 0:                                                # 몸에 드리우는 그림자 (캐릭터 위에만)
                draw(fore, tex=tH, alpha=hi, mode=2.0, bias=2.6, blend=1, st=(2, 1, 0), sh=(0.80, 0.72, 0.86), ox=-4, oy=-15)
                if hand:
                    draw(paste, tex=tP, mode=2.0, bias=2.4, blend=1, st=(2, 1, 0), sh=(0.80, 0.70, 0.80), ox=-4, oy=-12)
            if hand:
                draw(paste, tex=tP, bias=-0.6)
            if hi < 1:
                draw(fore)
            if hi > 0:
                if hi < 1:
                    run(self.m[fore], right, flip)
                draw(fore, tex=tH, alpha=hi)
            draw(fore, tex=tH, mode=1.0, st=(1, 1, 1), color=0)       # 다른 팔 그림자가 이 팔 위에도 지게 표시
            if hand:
                draw(paste, tex=tP, mode=1.0, st=(1, 1, 1), color=0)
        late.append((s, later))

    def _hand(self, s, pose, root, size, stub):
        px = self.W / self.vw

        def go():
            im, _ = self.hand.render(s, pose, root, size, stub, 2.1, px)
            self.tex['paste' + s].set(im, 7)
        self.jobs.append(self.pool.submit(go) if self.pool else go())
        return self.hand.rect(s, pose, root, size)

    # ------------------------------------------------------------ 한 장 그리기
    def render(self, p, bg=(0, 255, 0)):
        k, f = _ss(0, 1, p.get('pad', 0.0)), _ss(0, 1, p.get('full', 1.0))
        view = []
        hk = _ss(0, 1, p.get('handK', 0.0)) * (1 - k)
        for i in range(3):
            u = VIEW_BUST[i] + (VIEW_PAD[i] - VIEW_BUST[i]) * k + (VIEW_HAND[i] - VIEW_BUST[i]) * hk
            view.append(u + (VIEW_FULL[i] - u) * f)
        vx, vy, vw = view
        vh = vw * CH / CW
        self.vw, self.jobs = vw, []
        cmds, keep = [], []

        def draw(name, tex=None, alpha=1.0, mode=0.0, bias=0.0, blend=0, st=(0, 0, 0), color=1, sh=None, dir_=None, yr=None, ox=0.0, oy=0.0):
            m, t = self.m[name], tex or self.tex[name]
            pos = m.pos.copy()
            keep.append(pos)
            c = _Cmd(tex=ctypes.pointer(t.c), pos=pos.ctypes.data, uv=m.uv.ctypes.data, cell=m.cell.ctypes.data if m.cell is not None else None,
                     nx=m.nx, ny=m.ny, vx=vx + ox, vy=vy + oy, vw=vw, vh=vh, alpha=alpha, mode=mode, bias=bias, blend=blend,
                     st_func=st[0], st_ref=st[1], st_write=st[2], color=color)
            if sh:
                c.sh[:] = sh
            if dir_:
                c.dir[:] = dir_
            if yr:
                c.yr[:] = yr
            cmds.append(c)

        F, at, arm = self._body(p)
        broll = p['body_roll']

        def body(name):
            m = self.m[name]
            m.put(*F(m.qx, m.qy))
        phi = clamp(0.35 * p['head_roll'] + 0.3 * (p['head_x'] - p['body_x']) / NECK_LEN + 0.03 * (p['yaw'] - p['body_yaw']), -0.22, 0.22)
        nbx, nby = (float(v) for v in F(*NECK_BASE))
        neck = lambda x, y: tuple(a + b for a, b in zip(_rot(x, y, NECK_BASE, broll + phi), (nbx - NECK_BASE[0], nby - NECK_BASE[1])))
        ntx, nty = neck(*NECK_TOP)
        dip, tm = p.get('dip', 0.0), p.get('turnM')
        roll = p['head_roll'] + broll + p.get('drag', 0.0)
        st = dict(t=(ntx - NECK_TOP[0] + p['yaw'] * 3, nty - NECK_TOP[1] + p['pitch'] * 5 + p['head_y'] * 0.3 + dip * 26), roll=roll, yaw=p['yaw'], pitch=p['pitch'] + dip,
                  res=1 - (_ss(SWITCH, TKEY, abs(yaw_angle(p['yaw']))) if tm is None else tm))
        S = p.get('strands')
        hair = lambda n, name='hair', turn=False, ex=0.0, ey=0.0: (lambda d: self._warp_head(self.m[n], name, st, d[0] + ex, d[1] + ey, turn))(self._strand(self.m[n], S, roll))
        hair('backhair', 'backhair')
        draw('backhair')
        tw, sd = p.get('turnW', 0.0), p.get('turnS', 'L')
        tA, fA = clamp(tw * 2, 0, 1), clamp(2 - tw * 2, 0, 1)
        dA = lambda n, a: draw(n, alpha=a) if a > 0.004 else None
        if tA > 0:
            hair('t_back' + sd, 'hair', True)
            dA('t_back' + sd, tA)
        body('torso')
        draw('torso')
        m = self.m['neck']
        bx, by = F(m.qx, m.qy)
        nx, ny = neck(m.qx, m.qy)
        w = ssv(790, 762, m.qy)
        m.put(bx + (nx - bx) * w, by + (ny - by) * w)
        draw('neck')
        body('collar')
        draw('collar')
        jaw = clamp(p['mouth'], 0, 1) * 7
        cheek = 0.16 * max(clamp(p.get('m_smile', 0), 0, 1), clamp(p.get('m_wide', 0), 0, 1) * clamp(p['mouth'] * 3, 0, 1))
        hm = 't_head' + sd if tw > 0.5 else 'head'
        if fA > 0:
            m = self.m['head']
            self._warp_head(m, 'head', st, m.puff[0] * cheek, m.puff[1] * cheek + jaw * m.jaw)
        if tA > 0:
            m = self.m['t_head' + sd]
            self._warp_head(m, 'head', st, 0.0, jaw * m.jaw, True)
        # 턱이 목에 드리우는 그림자 (목 안에만)
        draw('neck', mode=1.0, st=(1, 2, 1), color=0)
        draw('collar', mode=1.0, st=(1, 0, 1), color=0)
        draw(hm, mode=2.0, bias=-1.0, blend=1, st=(2, 2, 0), sh=(0.949, 0.806, 0.876), ox=p['yaw'] * 7, oy=-22 + p['pitch'] * 8)
        if fA > 0:
            dA('head', fA)
        if tA > 0:
            dA('t_head' + sd, tA)
        pt = self.P[hm]
        draw(hm, tex=self.tex[hm + '_in'], mode=1.0, st=(1, 1, 1), color=0)
        face = np.clip(self.compose_face(p) + 0.5, 0, 255).astype(np.uint8)
        if self.tex_face is None:
            self.tex_face = Tex(face, 4)
        else:
            self.tex_face.set(face, 4)
        A = yaw_angle(p['yaw'])
        ya = A / TKEY
        ql, qr = 0.20 * max(0.0, -ya), 0.20 * max(0.0, ya)
        m = self.m['face']
        dx = -ql * m.sq[0] + ql * 40 * m.sq[1] - qr * 40 * m.sq[3] - qr * m.sq[2]
        self._warp_head(m, 'face', st, dx + m.puff[0] * cheek, m.puff[1] * cheek + jaw * m.jaw)
        draw('face', tex=self.tex_face, st=(2, 1, 0))
        # 턱 밑면 띠
        t, up = clamp(ya, -1.1, 1.1), clamp(-p['pitch'], -0.7, 1)
        wr, wl, h = max(0.0, 6 - 11 * t), max(0.0, 6 + 11 * t), 5.5 + 3 * abs(t) + 6 * up
        draw(hm, mode=3.0, blend=1, sh=(0.95, 0.815, 0.79), dir_=(wr / pt[2], h * min(1, wr / 6) / pt[3], -wl / pt[2], h * min(1, wl / 6) / pt[3]),
             yr=((598 - pt[1]) / pt[3], (650 - pt[1]) / pt[3]))
        if fA > 0:
            for n in HAIR_FRONT:
                hair(n)
        if tA > 0:
            hair('t_hair' + sd, 'hair', True)
        hair('h_ahoge')
        if tA > 0:                                                    # 정수리 삐죽 머리는 돌린 그림의 가르마로 따라감
            T, a = self.m['t_hair' + sd], self.m['h_ahoge']
            (kt, dtx, dty), (ka, dax, day) = self.root[sd], self.root['a']
            w = _ss(0, 1, tw)
            a.pos[:, 0] += (T.pos[kt, 0] - dtx - a.pos[ka, 0] + dax) * w
            a.pos[:, 1] += (T.pos[kt, 1] - dty - a.pos[ka, 1] + day) * w
        for n in (('t_hair' + sd,) if tw > 0.5 else ('h_bangL', 'h_bangR', 'h_bangC')):                  # 앞머리 그림자
            draw(n, alpha=0.8, mode=2.0, bias=1.5, blend=1, st=(2, 1, 0), sh=(0.965, 0.80, 0.80), ox=-3 - p['yaw'] * 4, oy=-12 - p['pitch'] * 4)
        if fA > 0:
            for n in HAIR_FRONT:
                dA(n, fA)
        if tA > 0:
            k_ = _ss(0.004, 0.33, 1 - st['res'])                      # 귀: 고개를 돌릴수록 옆머리 뒤에서 조금씩 나옴
            hair('t_earb' + sd, 'hair', True)
            dA('t_earb' + sd, tA)
            hair('t_ear' + sd, 'hair', True, ex=(-44 if sd == 'L' else 44) * (1 - k_))
            dA('t_ear' + sd, tA * _ss(0.03, 0.12, k_))
            dA('t_hair' + sd, tA)
            if sd == 'R':
                res = st['res']
                for n, _, _, ddx, ddy in FLICKS:
                    hair(n, ex=(self.m['t_hairR'].ex[self.flick_near[n]] + ddx) * (1 - res), ey=ddy * (1 - res))
                    dA(n, tA)
        draw('h_ahoge')
        late = []
        self._arms(p, at, arm, draw, late)
        if p.get('fox', 1.0) > 0.5:                                    # 여우: 발은 어깨에 붙이고 윗몸만 살짝 늦게
            x, y, w, h = self.P['bird']
            fx, fy, sq, lean = x + w * 0.42, y + h * 0.86, p.get('bird_sq', 0.0), p.get('fox_lean', 0.0)
            m = self.m['bird']
            dx, dy = self._strand(m, S, 0.0)
            ux, uy = m.qx + dx, m.qy + dy
            hh = np.clip((fy - uy) / (h * 0.86), 0, 1.2)
            m.put(*at(fx + (ux - fx) * (1 + sq * 0.5) + lean * hh * hh * h, fy + (uy - fy) * (1 - sq), fx, fy))
            draw('bird', tex=self.tex['bird_blink'] if p.get('fox_blink') else None)
        if late:                                                      # 든 팔과 손은 맨 앞 (겹치면 앞 손이 나중에)
            draw('torso', mode=9.0)                                   # 표시 지우고, 캐릭터 자리를 다시 표시
            mark = lambda n, tex=None: draw(n, tex=tex, mode=1.0, st=(1, 1, 1), color=0)
            for n in ('torso', 'neck', hm) + (('bird',) if p.get('fox', 1.0) > 0.5 else ()):
                mark(n)
            for s, _ in late:
                mark('armU' + s, self.tex['armUH' + s])
            for n in (('t_hair' + sd, 't_back' + sd) if tw > 0.5 else HAIR_FRONT):
                mark(n)
            for _, f_ in sorted(late, key=lambda a: a[0] == p.get('handFront', 'R')):
                f_()
            for j in self.jobs:
                if j is not None:
                    j.result()
        arr = (_Cmd * len(cmds))(*cmds)
        c = bg[0] | (bg[1] << 8) | (bg[2] << 16) | (255 << 24)
        go = lambda y0, y1: self.lib.render(arr, len(cmds), self.fb.ctypes.data, self.st.ctypes.data, self.W, self.H, y0, y1, c)
        if self.pool:
            n = self.threads * 2
            ys = [self.H * i // n for i in range(n + 1)]
            list(self.pool.map(go, ys[:-1], ys[1:]))
        else:
            go(0, self.H)
        return self.fb


def rollmul(a, r):
    return a * r


def _rot(x, y, c, a):
    ca, sa = np.cos(a), np.sin(a)
    dx, dy = x - c[0], y - c[1]
    return c[0] + ca * dx - sa * dy, c[1] + sa * dx + ca * dy


def _over(dst, src, x, y):
    """dst/src: float32 프리멀티플 [0..255], src 를 dst 의 (x,y)에 덮기"""
    h, w = src.shape[:2]
    H, W = dst.shape[:2]
    x0, y0, x1, y1 = max(x, 0), max(y, 0), min(x + w, W), min(y + h, H)
    if x1 <= x0 or y1 <= y0:
        return
    s, d = src[y0 - y:y1 - y, x0 - x:x1 - x], dst[y0:y1, x0:x1]
    d *= 1.0 - s[..., 3:4] / 255.0
    d += s


def _bez(p0, p1, p2, p3, n=16):
    t = np.linspace(0.0, 1.0, n, endpoint=False)[:, None]
    p0, p1, p2, p3 = (np.asarray(q, np.float64) for q in (p0, p1, p2, p3))
    return (1 - t) ** 3 * p0 + 3 * (1 - t) ** 2 * t * p1 + 3 * (1 - t) * t ** 2 * p2 + t ** 3 * p3


def _paint(buf, mask, rgb, alpha=1.0):
    a = (mask * alpha).astype(np.float32)[..., None]
    buf[..., :3] = buf[..., :3] * (1 - a) + np.asarray(rgb, np.float32) * a
    buf[..., 3:4] = buf[..., 3:4] * (1 - a) + 255.0 * a


def rest_params():
    return dict(hands=None, handFront='R', handK=0.0, turnM=0.0, dip=0.0, drag=0.0, pad=0.0, full=1.0, fox=1.0, turnW=0.0, turnS='L', m_smile=0.0, m_frown=0.0, m_x=0.0, m_sa=0.0, m_up=0.0, m_press=0.0, m_round=0.0, m_wide=0.0,
                hl_x=0.0, hl_y=0.0, body_yaw=0.0, body_pitch=0.0, hip_x=0.0, cloth=0.0, fox_lean=0.0, fox_blink=0, arm=None, strands=None,
                yaw=0.0, pitch=0.0, head_roll=0.0, head_x=0.0, head_y=0.0, body_x=0.0, body_roll=0.0, breath=0.0,
                eye_L=1.0, eye_R=1.0, gaze_x=0.0, gaze_y=0.0, brow=0.0, brow_a=0.0, mouth=0.0, bird_sq=0.0)
