# 파츠 리깅 + 그리기 (numpy / OpenCV, 프리멀티플 알파)
import json, math, os
import numpy as np
import cv2

# 1024 기준 화면 영역
CX0, CY0, CW, CH = 100, 40, 824, 984
FX0, FY0, FW, FH = 296, 410, 438, 320          # 얼굴(눈·눈썹·입) 작업 영역
NECK = (512.0, 735.0)                            # (예전) 고개 회전 중심
NECK_BASE = (512.0, 790.0)                       # 목 아래 관절 (옷깃)
NECK_TOP = (512.0, 712.0)                        # 목 위 관절 (머리)
NECK_LEN = 85.0
CHIN, CHIN_Y = 0.12, 600.0                       # 턱 줄이기 비율, 시작 높이


def _load(path):
    im = cv2.imread(path, cv2.IMREAD_UNCHANGED)
    im = cv2.cvtColor(im, cv2.COLOR_BGRA2RGBA)
    return im


def _premul(a):
    a = a.astype(np.float32)
    a[..., :3] *= a[..., 3:4] / 255.0
    return a


def _resize(a, s):
    h, w = a.shape[:2]
    nw, nh = max(1, int(round(w * s))), max(1, int(round(h * s)))
    if (nw, nh) == (w, h):
        return a.copy()
    return cv2.resize(a, (nw, nh), interpolation=cv2.INTER_AREA if s < 1 else cv2.INTER_CUBIC)


def _over(dst, src, x, y):
    """dst/src: float32 프리멀티플 [0..255], src 를 dst 의 (x,y)에 덮기"""
    h, w = src.shape[:2]
    H, W = dst.shape[:2]
    x0, y0 = max(x, 0), max(y, 0)
    x1, y1 = min(x + w, W), min(y + h, H)
    if x1 <= x0 or y1 <= y0:
        return
    s = src[y0 - y:y1 - y, x0 - x:x1 - x]
    d = dst[y0:y1, x0:x1]
    d *= (1.0 - s[..., 3:4] / 255.0)
    d += s


def smoothstep(e0, e1, x):
    t = np.clip((x - e0) / (e1 - e0), 0.0, 1.0)
    return t * t * (3 - 2 * t)


class Rig:
    def __init__(self, assets):
        self.dir = assets
        with open(os.path.join(assets, 'meta.json'), encoding='utf-8') as f:
            self.meta = json.load(f)
        self.src = {}
        for n in ('body', 'head', 'hair', 'headband', 'bird', 'brows', 'mouth_line', 'face_static',
                  'backhair', 'smile_eyes', 'smile_blush', 'lowerlash', 'hair_pin', 'neck', 'collar',
                  'mouth0', 'mouth1', 'mouth2', 'mouth3', 'mouth4', 'mouth5'):
            self.src[n] = _premul(_load(os.path.join(assets, n + '.png')))
        for side in 'LR':
            for k in ('white', 'iris', 'lash'):
                self.src[f'eye{side}_{k}'] = _premul(_load(os.path.join(assets, f'eye{side}_{k}.png')))
        # 몸 아래쪽을 늘려 붙여서 기울여도 바닥이 안 비게
        b = self.src['body']
        ext = np.repeat(b[-1:], 80, axis=0)
        self.src['body'] = np.concatenate([b, ext], 0)
        self.s = None

    # ------------------------------------------------------------ 크기 맞춤
    def build(self, s):
        self.s = s
        self.W, self.H = int(round(CW * s)), int(round(CH * s))
        P = self.meta['parts']
        self.L = {}
        for n in ('body', 'neck', 'collar', 'backhair', 'head', 'hair', 'hair_pin', 'headband', 'bird'):
            x, y, w, h = P[n]
            self.L[n] = (_resize(self.src[n], s).astype(np.uint8), (x - CX0) * s, (y - CY0) * s)
        # 얼굴 작업 영역 (크기 s)
        self.fw, self.fh = int(round(FW * s)), int(round(FH * s))

        def place(name):
            x, y, w, h = P[name]
            return _resize(self.src[name], s), int(round((x - FX0) * s)), int(round((y - FY0) * s))
        self.f_static = place('face_static')
        self.f_brows = place('brows')
        self.f_mouth = place('mouth_line')
        self.f_smile_eyes = place('smile_eyes')
        self.f_smile_blush = place('smile_blush')
        self.f_lowerlash = place('lowerlash')
        # 눈 중심 (먼 쪽 눈 좁히기용, 1024 좌표)
        self.eye_c = {sd: (self.meta['eyes'][sd]['x'] + self.meta['eyes'][sd]['iris'][0],
                           self.meta['eyes'][sd]['y'] + self.meta['eyes'][sd]['iris'][1]) for sd in 'LR'}
        self.eyes = {}
        for side in 'LR':
            e = self.meta['eyes'][side]
            ex, ey = int(round((e['x'] - FX0) * s)), int(round((e['y'] - FY0) * s))
            white = _resize(self.src[f'eye{side}_white'], s)
            iris = _resize(self.src[f'eye{side}_iris'], s)
            lash = _resize(self.src[f'eye{side}_lash'], s)
            h, w = white.shape[:2]
            ww = e['w']
            top = np.array(e['top'], np.float32)
            bot = np.array(e['bot'], np.float32)
            D = np.array(e['D'], np.float32)
            xl, xr = e['xl'], e['xr']
            top[:xl] = top[xl]; top[xr + 1:] = top[xr]
            bot[:xl] = bot[xl]; bot[xr + 1:] = bot[xr]
            cols = (np.arange(w) + 0.5) / s - 0.5
            xs = np.arange(ww)
            topS = (np.interp(cols, xs, top) * s).astype(np.float32)
            botS = (np.interp(cols, xs, bot) * s).astype(np.float32)
            DS = (np.interp(cols, xs, D) * s).astype(np.float32)
            inr = ((cols >= xl - 1) & (cols <= xr + 1)).astype(np.float32)
            yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
            self.eyes[side] = dict(x=ex, y=ey, w=w, h=h, white=white, iris=iris, lash=lash,
                                   top=topS, bot=botS, D=DS, inr=inr, yy=yy, xx=xx,
                                   lx=xx.copy(), ly=yy.copy())
        # 입 (벌린 모양 미리 그리기)
        m = self.meta['mouth']
        self.mouth_c = ((m['cx'] - FX0) * s, (m['top'] - FY0) * s + 1.0 * s)
        self.mouth_w = m['w'] * s
        mx, my, mw, mh = self.meta['mouth_sprites']
        self.f_mouths = [(_resize(self.src['mouth%d' % i], s), int(round((mx - FX0) * s)), int(round((my - FY0) * s)))
                         for i in range(6)]
        # 머리 레이어 깊이·구 형태 (1024 기준)
        self.head_layers = {
            # name: (중심x, 중심y, 반경x, 반경y, 좌우 이동량, 상하 이동량)
            'backhair': (507, 450, 250, 300, 20, 7),
            'head':     (507, 450, 250, 300, 24, 8),
            'face':     (507, 450, 250, 300, 29, 19),
            'hair':     (518, 360, 330, 400, 33, 14),
            'headband': (515, 330, 340, 380, 24, 6),
        }

    # ------------------------------------------------------------ 얼굴 합성
    def compose_face(self, p):
        s = self.s
        out = np.zeros((self.fh, self.fw, 4), np.float32)
        es = float(np.clip(p.get('smile_eye', 0.0), 0, 1))
        close_by_smile = 1.0 - _ss(0.0, 0.5, es)                 # 눈웃음이면 원래 눈은 감김
        lash_a = 1.0 - _ss(0.38, 0.62, es)                        # 감긴 속눈썹은 눈웃음 눈으로 바뀌며 사라짐
        opens = {sd: min(float(np.clip(p['eye_' + sd], 0, 1)), close_by_smile) for sd in 'LR'}
        for side in 'LR':
            e = self.eyes[side]
            c = 1.0 - opens[side]
            lid = e['top'] + c * e['D'] + c * 2.5 * s            # 위 눈꺼풀 위치(열마다)
            yy = e['yy']
            m_lid = np.clip(yy - lid[None, :].astype(np.float32) + 0.5, 0, 1).astype(np.float32)
            m_bot = np.clip(e['bot'][None, :] - yy + 0.5, 0, 1).astype(np.float32)
            wl = e['white'] * m_lid[..., None]
            gx = p['gaze_x'] * 11.0 * s
            gy = p['gaze_y'] * 6.5 * s
            M = np.float32([[1, 0, gx], [0, 1, gy]])
            ir = cv2.warpAffine(e['iris'], M, (e['w'], e['h']), flags=cv2.INTER_LINEAR,
                                borderMode=cv2.BORDER_CONSTANT, borderValue=0)
            clip = m_lid * m_bot * e['inr'][None, :]
            ir *= clip[..., None]
            eye = wl
            eye *= (1.0 - ir[..., 3:4] / 255.0)
            eye += ir
            fade = 1.0 - _ss(0.8, 1.0, c)                         # 다 감으면 흰자 가장자리도 안 보이게
            if fade < 0.997:
                eye *= fade
            _over(out, eye, e['x'], e['y'])
        st, sx, sy = self.f_static
        _over(out, st, sx, sy)
        ab = _ss(0.15, 0.9, es)
        if ab > 0.003:
            b, bx, by = self.f_smile_blush
            _over(out, b * ab, bx, by)
        if lash_a > 0.003:
            ll, lx, ly = self.f_lowerlash
            _over(out, ll * lash_a if lash_a < 0.997 else ll, lx, ly)
            for side in 'LR':
                e = self.eyes[side]
                c = 1.0 - opens[side]
                if c > 0.003:
                    my = (e['yy'] - (np.float32(c) * (e['D'] + 3.0 * s))[None, :]).astype(np.float32)
                    lash = cv2.remap(e['lash'], e['xx'], my, cv2.INTER_LINEAR,
                                     borderMode=cv2.BORDER_CONSTANT, borderValue=0)
                else:
                    lash = e['lash']
                _over(out, lash * lash_a if lash_a < 0.997 else lash, e['x'], e['y'])
        a_s = _ss(0.3, 0.65, es)
        if a_s > 0.003:
            img, ex, ey = self.f_smile_eyes
            hh = img.shape[0]
            k = _ss(0.3, 0.9, es)
            syy = 0.4 + 0.6 * k
            c = ey + hh / 2
            dy = (1 - k) * 12 * s
            # 위아래로 납작했다가 펴지며 나타남 (그림 가운데 기준)
            Mx = np.float32([[1, 0, ex], [0, syy, (ey - c) * syy + c + dy]])
            w = cv2.warpAffine(img, Mx, (self.fw, self.fh), flags=cv2.INTER_LINEAR,
                               borderMode=cv2.BORDER_CONSTANT, borderValue=0)
            _over(out, w * a_s if a_s < 0.997 else w, 0, 0)
        b, bx, by = self.f_brows
        _over(out, b, bx, int(round(by - (p['brow'] + 0.35 * es) * 7 * s)))
        # 입: 그림 6장(다문·조금·크게·이·우·오)을 크기까지 이어 주며 섞기
        W6 = mouth_weights(p['mouth'], p.get('m_round', 0.0), p.get('m_wide', 0.0))
        boxes = self.meta['mouth_boxes']
        tot = sum(W6)
        tb = [sum(W6[k] * boxes[k][j] for k in range(6)) / tot for j in range(4)]
        wc = W6[0]
        S = 1.0 - wc
        a_line = 1.0 - _ss(0.15, 0.6, S)
        if a_line > 0.003:
            m, mx, my = self.f_mouths[0]
            _over(out, m * a_line if a_line < 0.997 else m, mx, my)
        if S > 0.003:
            grp = np.zeros_like(out)
            order = sorted([k for k in range(1, 6) if W6[k] > 0.003], key=lambda k: -W6[k])
            acc = 0.0
            tcx, tty = (tb[0] + tb[2]) / 2, tb[1]
            tw, th = max(tb[2] - tb[0], 1.0), max(tb[3] - tb[1], 1.0)
            for k in order:
                acc += W6[k]
                al = W6[k] / acc
                m, mx, my = self.f_mouths[k]
                bx0, by0, bx1, by1 = boxes[k]
                sxk, syk = tw / (bx1 - bx0), th / (by1 - by0)
                # 그림의 위 가운데 -> 목표 상자의 위 가운데
                acx, acy = ((bx0 + bx1) / 2 - FX0) * s, (by0 - FY0) * s
                dcx, dcy = (tcx - FX0) * s, (tty - FY0) * s
                Mm = np.float32([[sxk, 0, dcx + sxk * (mx - acx)], [0, syk, dcy + syk * (my - acy)]])
                w = cv2.warpAffine(m, Mm, (self.fw, self.fh), flags=cv2.INTER_LINEAR,
                                   borderMode=cv2.BORDER_CONSTANT, borderValue=0)
                _over(grp, w * al if al < 0.997 else w, 0, 0)
            ga = _ss(0.0, 0.3, S)
            _over(out, grp * ga if ga < 0.997 else grp, 0, 0)
        return out

    # ------------------------------------------------------------ 변형 그리기
    def _warp_head(self, img, ox, oy, name, st, extra=None):
        """img: 프리멀티플 uint8/float, (ox,oy): 캔버스 위치(크기 s). st: 상태"""
        s = self.s
        h, w = img.shape[:2]
        cx, cy, rx, ry, ax, ay = self.head_layers[name]
        cxs, cys = (cx - CX0) * s, (cy - CY0) * s
        rxs, rys = rx * s, ry * s
        px, py = st['pivot']
        tx, ty = st['t']
        ca, sa = math.cos(st['roll']), math.sin(st['roll'])
        # 출력 영역: 원래 사각형을 회전·이동한 범위 + 여유
        pad = 60 * s
        cs = np.array([[ox, oy], [ox + w, oy], [ox, oy + h], [ox + w, oy + h]], np.float32)
        dx, dy = cs[:, 0] - px, cs[:, 1] - py
        fx = ca * dx - sa * dy + px + tx
        fy = sa * dx + ca * dy + py + ty
        x0 = int(max(0, math.floor(fx.min() - pad)))
        y0 = int(max(0, math.floor(fy.min() - pad)))
        x1 = int(min(self.W, math.ceil(fx.max() + pad)))
        y1 = int(min(self.H, math.ceil(fy.max() + pad)))
        if x1 <= x0 or y1 <= y0:
            return None
        OW, OH = x1 - x0, y1 - y0
        g = 6
        nw, nh = max(2, OW // g + 1), max(2, OH // g + 1)
        gxs = x0 + (np.arange(nw, dtype=np.float32) + 0.5) * (OW / nw) - 0.5
        gys = y0 + (np.arange(nh, dtype=np.float32) + 0.5) * (OH / nh) - 0.5
        X, Y = np.meshgrid(gxs, gys)
        # 역회전
        dx, dy = X - px - tx, Y - py - ty
        qx = ca * dx + sa * dy + px
        qy = -sa * dx + ca * dy + py
        # 구 모양 돌리기
        # 좌우 돌리기: 원기둥처럼 (같은 세로줄은 위아래 상관없이 같이 움직임 -> 턱·볼선도 이목구비와 같이 돎)
        fx = np.clip(1.0 - ((qx - cxs) / rxs) ** 2, 0, 1)
        fx = fx * (2 - fx)
        fx = fx * smoothstep(cys - rys - 40 * s, cys - rys + 90 * s, qy) * (1 - smoothstep(cys + rys, cys + rys + 70 * s, qy))
        # 위아래 끄덕: 공처럼
        f = 1.0 - ((qx - cxs) / rxs) ** 2 - ((qy - cys) / rys) ** 2
        f = np.clip(f, 0, 1)
        f = f * (2 - f)
        sx = qx - fx * (st['yaw'] * ax * s)
        sy = qy - f * (st['pitch'] * ay * s)
        if extra is not None:
            ex, ey = extra(qx, qy)
            sx -= ex
            sy -= ey
        if name in ('head', 'face'):
            # 턱 12% 짧게 (입 아래쪽을 위로 당김)
            yc = (CHIN_Y - CY0) * s
            sy += CHIN * np.clip(qy - yc, 0, None) * smoothstep(yc, yc + 40 * s, qy)
        mx = cv2.resize((sx - ox).astype(np.float32), (OW, OH), interpolation=cv2.INTER_LINEAR)
        my = cv2.resize((sy - oy).astype(np.float32), (OW, OH), interpolation=cv2.INTER_LINEAR)
        out = cv2.remap(img, mx, my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
        return out, x0, y0

    def _warp_forward(self, img, ox, oy, F):
        """F(qx,qy)->(px,py): 원본 위치 -> 화면 위치 (캔버스 좌표). 거꾸로 찾아서 그림"""
        h, w = img.shape[:2]
        ex = np.array([ox, ox + w, ox, ox + w, ox + w / 2, ox, ox + w], np.float32)
        ey = np.array([oy, oy, oy + h, oy + h, oy, oy + h / 2, oy + h / 2], np.float32)
        fx, fy = F(ex, ey)
        pad = 6
        x0 = int(max(0, math.floor(fx.min() - pad))); y0 = int(max(0, math.floor(fy.min() - pad)))
        x1 = int(min(self.W, math.ceil(fx.max() + pad))); y1 = int(min(self.H, math.ceil(fy.max() + pad)))
        if x1 <= x0 or y1 <= y0:
            return None
        OW, OH = x1 - x0, y1 - y0
        g = 6
        nw, nh = max(2, OW // g + 1), max(2, OH // g + 1)
        gxs = x0 + (np.arange(nw, dtype=np.float32) + 0.5) * (OW / nw) - 0.5
        gys = y0 + (np.arange(nh, dtype=np.float32) + 0.5) * (OH / nh) - 0.5
        X, Y = np.meshgrid(gxs, gys)
        qx, qy = X.copy(), Y.copy()
        for _ in range(5):
            px, py = F(qx, qy)
            qx -= (px - X)
            qy -= (py - Y)
        mx = cv2.resize((qx - ox).astype(np.float32), (OW, OH), interpolation=cv2.INTER_LINEAR)
        my = cv2.resize((qy - oy).astype(np.float32), (OW, OH), interpolation=cv2.INTER_LINEAR)
        out = cv2.remap(img, mx, my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
        return out, x0, y0

    def _warp_affine(self, img, ox, oy, M):
        """M: 2x3 정방향(캔버스 좌표) 행렬"""
        h, w = img.shape[:2]
        cs = np.array([[ox, oy, 1], [ox + w, oy, 1], [ox, oy + h, 1], [ox + w, oy + h, 1]], np.float32)
        f = cs @ M.T
        x0 = int(max(0, math.floor(f[:, 0].min()) - 2))
        y0 = int(max(0, math.floor(f[:, 1].min()) - 2))
        x1 = int(min(self.W, math.ceil(f[:, 0].max()) + 2))
        y1 = int(min(self.H, math.ceil(f[:, 1].max()) + 2))
        if x1 <= x0 or y1 <= y0:
            return None
        # 원본 픽셀 (u,v) -> 캔버스 (ox+u, oy+v) -> M -> 출력(-x0,-y0)
        T = np.array([[1, 0, ox], [0, 1, oy], [0, 0, 1]], np.float32)
        Mf = np.vstack([M, [0, 0, 1]]).astype(np.float32) @ T
        Mf[0, 2] -= x0
        Mf[1, 2] -= y0
        out = cv2.warpAffine(img, Mf[:2], (x1 - x0, y1 - y0), flags=cv2.INTER_LINEAR,
                             borderMode=cv2.BORDER_CONSTANT, borderValue=0)
        return out, x0, y0

    def render(self, p, t):
        """p: 파라미터 dict -> [(img uint8 프리멀티플, x, y), ...] 아래에서 위 순서"""
        s = self.s
        layers = []
        # ---- 몸
        bx, by = self.L['body'][1], self.L['body'][2]
        piv = ((512 - CX0) * s, (1150 - CY0) * s)
        broll = p['body_roll']
        sc_y = 1.0 + 0.0045 * p['breath']
        ca, sa = math.cos(broll), math.sin(broll)
        # 정방향: 바닥 기준 세로 늘림 -> 회전 -> 이동
        bottom = (1024 - CY0) * s
        S = np.array([[1, 0, 0], [0, sc_y, bottom * (1 - sc_y)], [0, 0, 1]], np.float32)
        R = np.array([[ca, -sa, piv[0] - ca * piv[0] + sa * piv[1]],
                      [sa, ca, piv[1] - sa * piv[0] - ca * piv[1]], [0, 0, 1]], np.float32)
        Tm = np.array([[1, 0, p['body_x'] * s], [0, 1, 0], [0, 0, 1]], np.float32)
        BM = (Tm @ R @ S)[:2]
        r = self._warp_affine(self.L['body'][0], bx, by, BM)
        if r:
            layers.append(r)
        # ---- 관절: 목 아래(어깨) 관절에서 목이 곧게 기울고, 목 위 관절에서 머리가 돎
        NBx, NBy = (NECK_BASE[0] - CX0) * s, (NECK_BASE[1] - CY0) * s
        NTx, NTy = (NECK_TOP[0] - CX0) * s, (NECK_TOP[1] - CY0) * s
        # 옆으로 옮기기는 대부분 상체가 기울어서 하고, 목은 나머지만 살짝 기움
        phi = float(np.clip(0.35 * p['head_roll'] + 0.3 * (p['head_x'] - p['body_x']) / NECK_LEN, -0.22, 0.22))
        cphi, sphi = math.cos(phi), math.sin(phi)
        RN = np.array([[cphi, -sphi, NBx - cphi * NBx + sphi * NBy],
                       [sphi, cphi, NBy - sphi * NBx - cphi * NBy], [0, 0, 1]], np.float32)
        BM3_ = np.vstack([BM, [0, 0, 1]]).astype(np.float32)
        MN = (BM3_ @ RN)[:2]                                         # 목(곧은 막대)의 변환
        ntp = MN @ np.array([NTx, NTy, 1], np.float32)                # 목 위 관절의 새 위치
        st = dict(pivot=(NTx, NTy),
                  t=(float(ntp[0] - NTx + p['yaw'] * 3 * s),
                     float(ntp[1] - NTy + (p['pitch'] * 5 + p['head_y'] * 0.3) * s)),
                  roll=p['head_roll'] + broll, yaw=p['yaw'], pitch=p['pitch'])
        # ---- 목: 곧게 기울고, 맨 아래 옷깃 근처만 살처럼 살짝 이어짐
        T0 = lambda v: (v - CY0) * s

        def neck_F(qx, qy):
            bxp = BM[0, 0] * qx + BM[0, 1] * qy + BM[0, 2]
            byp = BM[1, 0] * qx + BM[1, 1] * qy + BM[1, 2]
            nxp = MN[0, 0] * qx + MN[0, 1] * qy + MN[0, 2]
            nyp = MN[1, 0] * qx + MN[1, 1] * qy + MN[1, 2]
            wgt = smoothstep(T0(800), T0(772), qy)                   # 772 위는 곧은 목, 아래는 몸
            return bxp + (nxp - bxp) * wgt, byp + (nyp - byp) * wgt
        img, ox, oy = self.L['neck']
        r = self._warp_forward(img, ox, oy, neck_F)
        if r:
            layers.append(r)
        img, ox, oy = self.L['collar']
        r = self._warp_affine(img, ox, oy, BM)
        if r:
            layers.append(r)

        roll_h = p['head_roll'] + broll
        hx, hy = p['hair_dx'] * s, p['hair_dy'] * s
        jaw = float(np.clip(p['mouth'], 0, 1)) * 7.0 * s           # 입 벌리면 턱 내려감
        yaw = p['yaw']
        T = lambda v: (v - CY0) * s                                 # 1024 y -> 캔버스
        X = lambda v: (v - CX0) * s
        eL, eR = self.eye_c['L'], self.eye_c['R']
        qL, qR = 0.22 * max(0.0, yaw), 0.22 * max(0.0, -yaw)        # 먼 쪽 눈 좁히기

        def strand(qx, amp):
            # 가닥마다 조금씩 다르게 (옆 가닥끼리 흔들림이 어긋나게)
            return 0.65 + 0.35 * np.sin(qx / s * 0.045 + 1.3), \
                   amp * s * (np.sin(t * 1.25 + qx / s * 0.025) + 0.45 * np.sin(t * 2.1 + qx / s * 0.06))

        # ---- 뒷머리 (머리 뒤, 반대쪽으로 살짝 + 끝 흔들림)
        def back_extra(qx, qy):
            wy = smoothstep(T(420), T(750), qy)
            var, sw = strand(qx, 1.0)
            gx = roll_h * (qy - T(300)) * 0.35
            return (hx * 0.35 * var + sw * 0.6 + gx) * wy, hy * wy * 0.2

        img, ox, oy = self.L['backhair']
        r = self._warp_head(img, ox, oy, 'backhair', st, back_extra)
        if r:
            layers.append(r)

        # ---- 머리(살): 턱
        def head_extra(qx, qy):
            return 0.0 * qx, jaw * smoothstep(T(675), T(730), qy)
        img, ox, oy = self.L['head']
        r = self._warp_head(img, ox, oy, 'head', st, head_extra)
        if r:
            layers.append(r)

        # ---- 얼굴: 먼 쪽 눈 좁히기 + 코 더 움직이기 + 턱
        def face_extra(qx, qy):
            dx = 0.0 * qx
            for (cx_, cy_), q in ((eL, qL), (eR, qR)):
                if q > 0:
                    b = np.exp(-((qx - X(cx_)) / (75 * s)) ** 2 - ((qy - T(cy_)) / (60 * s)) ** 2)
                    dx = dx - q * (qx - X(cx_)) * b
            bn = np.exp(-((qx - X(517)) / (45 * s)) ** 2 - ((qy - T(615)) / (40 * s)) ** 2)
            dx = dx + yaw * 7 * s * bn
            return dx, jaw * smoothstep(T(675), T(730), qy)
        face = self.compose_face(p)
        r = self._warp_head(np.clip(face, 0, 255).astype(np.uint8), (FX0 - CX0) * s, (FY0 - CY0) * s, 'face', st, face_extra)
        if r:
            layers.append(r)

        # ---- 앞머리 (가닥마다 따로, 눈 위 가운데는 덜 움직이게)
        def hair_extra(qx, qy):
            wy = smoothstep(T(260), T(650), qy)
            cd = 0.5 + 0.5 * np.minimum(1.0, np.abs(qx - X(515)) / (220 * s))
            var, sw = strand(qx, 1.3)
            gx = roll_h * (qy - T(250)) * 0.30
            return (hx * var * cd + sw * cd + gx) * wy, hy * wy * 0.4 * var
        acc = int(p.get('acc', 0))                                  # 0 머리띠, 1 핀, 2 둘 다
        img, ox, oy = self.L['hair_pin' if acc in (1, 2) else 'hair']
        r = self._warp_head(img, ox, oy, 'hair', st, hair_extra)
        if r:
            layers.append(r)
        # ---- 머리띠 (리본 꼬리 흔들림)
        rx_, ry_ = p['rib_dx'] * s, p['rib_dy'] * s
        rsway = math.sin(t * 1.7 + 1.0) * 2.0 * s

        def band_extra(qx, qy):
            w = smoothstep((300 - CY0) * s, (630 - CY0) * s, qy) * smoothstep((735 - CX0) * s, (790 - CX0) * s, qx)
            root = (300 - CY0) * s
            gx = roll_h * (qy - root) * 0.45
            return (rx_ + rsway + gx) * w, ry_ * w * 0.4
        if acc in (0, 2):
            img, ox, oy = self.L['headband']
            r = self._warp_head(img, ox, oy, 'headband', st, band_extra)
            if r:
                layers.append(r)
        # ---- 새 (몸 따라 + 콩콩)
        img, ox, oy = self.L['bird']
        h, w = img.shape[:2]
        fx, fy = ox + w * 0.48, oy + h * 0.92                 # 발 위치
        sq = p['bird_sq']
        ang = p['bird_rot']
        ca2, sa2 = math.cos(ang), math.sin(ang)
        # 발 기준: 납작/늘림 -> 회전 -> 들썩
        S2 = np.array([[1 + sq * 0.5, 0, fx * (-sq * 0.5)], [0, 1 - sq, fy * sq], [0, 0, 1]], np.float32)
        R2 = np.array([[ca2, -sa2, fx - ca2 * fx + sa2 * fy], [sa2, ca2, fy - sa2 * fx - ca2 * fy], [0, 0, 1]], np.float32)
        T2 = np.array([[1, 0, 0], [0, 1, -p['bird_hop'] * s], [0, 0, 1]], np.float32)
        BM3 = np.vstack([BM, [0, 0, 1]]).astype(np.float32)
        M2 = (BM3 @ T2 @ R2 @ S2)[:2]
        r = self._warp_affine(img, ox, oy, M2)
        if r:
            layers.append(r)
        return layers


def _ss(e0, e1, x):
    t = min(max((x - e0) / (e1 - e0), 0.0), 1.0)
    return t * t * (3 - 2 * t)


def mouth_weights(mo, rnd, wide):
    """입 그림 6장 비율: [다문, 조금, 크게, 이, 우, 오]"""
    o = min(max(float(mo), 0.0), 1.0)
    if o <= 0.5:
        u = o / 0.5
        wc, wh, wo = 1 - u, u, 0.0
    else:
        u = (o - 0.5) / 0.5
        wc, wh, wo = 0.0, 1 - u, u
    g = _ss(0.05, 0.25, o)
    rr = min(max(float(rnd), 0.0), 1.0) * g
    ii = min(max(float(wide), 0.0), 1.0) * g * (1 - _ss(0.5, 0.8, o)) * (1 - rr)
    aa = 1.0 - rr - ii
    uo = _ss(0.2, 0.55, o)
    return [wc * aa, wh * aa, wo * aa, ii, rr * (1 - uo), rr * uo]


def rest_params():
    return dict(acc=0, smile_eye=0.0, m_round=0.0, m_wide=0.0,
                yaw=0.0, pitch=0.0, head_roll=0.0, head_x=0.0, head_y=0.0,
                body_x=0.0, body_roll=0.0, breath=0.0,
                eye_L=1.0, eye_R=1.0, gaze_x=0.0, gaze_y=0.0, brow=0.0, mouth=0.0,
                hair_dx=0.0, hair_dy=0.0, rib_dx=0.0, rib_dy=0.0,
                bird_hop=0.0, bird_sq=0.0, bird_rot=0.0)
