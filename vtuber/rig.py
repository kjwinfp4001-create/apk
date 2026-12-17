# 파츠 리깅 + 그리기 (numpy / OpenCV, 프리멀티플 알파)
import json, math, os
import numpy as np
import cv2

# 1024 기준 화면 영역
CX0, CY0, CW, CH = 100, 40, 824, 984
FX0, FY0, FW, FH = 296, 410, 438, 290          # 얼굴(눈·눈썹·입) 작업 영역
NECK = (512.0, 735.0)                            # 고개 회전 중심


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
        for n in ('body', 'head', 'hair', 'headband', 'bird', 'brows', 'mouth_line', 'face_static'):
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
        for n in ('body', 'head', 'hair', 'headband', 'bird'):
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
        self.mouth_frames = [self._draw_mouth(k / 15.0) for k in range(16)]
        # 머리 레이어 깊이·구 형태 (1024 기준)
        self.head_layers = {
            # name: (중심x, 중심y, 반경x, 반경y, 좌우 이동량, 상하 이동량)
            'head':     (507, 450, 250, 300, 13, 7),
            'face':     (512, 520, 245, 270, 30, 17),
            'hair':     (518, 360, 360, 400, 34, 13),
            'headband': (515, 330, 360, 380, 22, 5),
        }

    def _draw_mouth(self, o):
        """o: 0..1 벌림 정도 -> (img 프리멀티플 float32, ox, oy) (얼굴 영역 좌표)"""
        s = self.s
        SS = 4
        w = self.mouth_w * (0.62 + 0.30 * o)
        h = (3.0 + 30.0 * o) * s
        pad = 6 * s
        W = int((w + 2 * pad) * SS) + 2
        H = int((h + 2 * pad + 6 * s) * SS) + 2
        cx = W / 2
        ty = (pad + 2 * s) * SS
        img = np.zeros((H, W, 4), np.uint8)
        n = 40
        pts_top, pts_bot = [], []
        for i in range(n + 1):
            t = i / n
            x = (t - 0.5) * w * SS
            # 윗선: 양끝이 살짝 올라간 미소 곡선
            yt = ty + (1 - (2 * t - 1) ** 2) * 2.2 * s * SS * (1 - 0.4 * o)
            # 아랫선: 둥근 반타원
            yb = ty + math.sin(math.pi * t) ** 0.9 * h * SS
            pts_top.append((cx + x, yt))
            pts_bot.append((cx + x, max(yb, yt)))
        poly = np.array(pts_top + pts_bot[::-1], np.float32)
        poly_i = np.round(poly * 16).astype(np.int32)
        cv2.fillPoly(img, [poly_i], (120, 38, 58, 255), cv2.LINE_AA, shift=4)
        # 혀
        tongue = img.copy() * 0
        tw, th = w * 0.34 * SS, h * 0.38 * SS
        cv2.ellipse(tongue, (int(cx * 16), int((ty + h * SS * 0.98) * 16)), (int(tw * 16), int(th * 16)), 0, 0, 360,
                    (236, 120, 132, 255), -1, cv2.LINE_AA, shift=4)
        inside = img[..., 3:4].astype(np.float32) / 255.0
        ta = tongue[..., 3:4].astype(np.float32) / 255.0 * inside
        rgb = img[..., :3].astype(np.float32) * (1 - ta) + tongue[..., :3].astype(np.float32) * ta
        # 윗니 살짝
        if o > 0.35:
            teeth = np.zeros_like(img)
            cv2.ellipse(teeth, (int(cx * 16), int(ty * 16)), (int(w * 0.30 * SS * 16), int(h * 0.16 * SS * 16)), 0, 0, 180,
                        (255, 250, 250, 255), -1, cv2.LINE_AA, shift=4)
            ka = teeth[..., 3:4].astype(np.float32) / 255.0 * inside * min(1, (o - 0.35) * 4)
            rgb = rgb * (1 - ka) + teeth[..., :3].astype(np.float32) * ka
        out = np.dstack([rgb, img[..., 3:4].astype(np.float32)])
        # 테두리
        line = np.zeros_like(img)
        cv2.polylines(line, [poly_i], True, (92, 30, 48, 255), int(1.6 * s * SS) + 1, cv2.LINE_AA, shift=4)
        la = line[..., 3:4].astype(np.float32) / 255.0 * 0.9
        out[..., :3] = out[..., :3] * (1 - la) + line[..., :3].astype(np.float32) * la
        out[..., 3:4] = np.maximum(out[..., 3:4], line[..., 3:4].astype(np.float32) * 0.9)
        small = cv2.resize(out, (W // SS, H // SS), interpolation=cv2.INTER_AREA)
        small = _premul(np.clip(small, 0, 255))
        ox = self.mouth_c[0] - (W // SS) / 2
        oy = self.mouth_c[1] - ty / SS
        return small, int(round(ox)), int(round(oy))

    # ------------------------------------------------------------ 얼굴 합성
    def compose_face(self, p):
        s = self.s
        out = np.zeros((self.fh, self.fw, 4), np.float32)
        for side in 'LR':
            e = self.eyes[side]
            o = float(np.clip(p['eye_' + side], 0.0, 1.0))
            c = 1.0 - o
            lid = e['top'] + c * e['D'] + c * 2.5 * s            # 위 눈꺼풀 위치(열마다)
            yy = e['yy']
            m_lid = np.clip(yy - lid[None, :].astype(np.float32) + 0.5, 0, 1).astype(np.float32)
            m_bot = np.clip(e['bot'][None, :] - yy + 0.5, 0, 1).astype(np.float32)
            # 흰자
            wl = e['white'] * m_lid[..., None]
            # 홍채 (시선 이동)
            gx = p['gaze_x'] * 11.0 * s
            gy = p['gaze_y'] * 5.0 * s
            M = np.float32([[1, 0, gx], [0, 1, gy]])
            ir = cv2.warpAffine(e['iris'], M, (e['w'], e['h']), flags=cv2.INTER_LINEAR,
                                borderMode=cv2.BORDER_CONSTANT, borderValue=0)
            clip = m_lid * m_bot * e['inr'][None, :]
            ir *= clip[..., None]
            eye = wl
            eye *= (1.0 - ir[..., 3:4] / 255.0)
            eye += ir
            _over(out, eye, e['x'], e['y'])
        st, sx, sy = self.f_static
        _over(out, st, sx, sy)
        for side in 'LR':
            e = self.eyes[side]
            c = 1.0 - float(np.clip(p['eye_' + side], 0.0, 1.0))
            if c > 0.003:
                my = (e['yy'] - (np.float32(c) * e['D'])[None, :]).astype(np.float32)
                lash = cv2.remap(e['lash'], e['xx'], my, cv2.INTER_LINEAR,
                                 borderMode=cv2.BORDER_CONSTANT, borderValue=0)
            else:
                lash = e['lash']
            _over(out, lash, e['x'], e['y'])
        b, bx, by = self.f_brows
        _over(out, b, bx, int(round(by - p['brow'] * 7 * s)))
        mo = float(np.clip(p['mouth'], 0, 1))
        if mo < 0.10:
            m, mx, my = self.f_mouth
            _over(out, m, mx, my)
        else:
            k = int(round(min(1.0, (mo - 0.10) / 0.9) * 15))
            m, mx, my = self.mouth_frames[max(k, 1)]
            _over(out, m, mx, my)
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
        f = 1.0 - ((qx - cxs) / rxs) ** 2 - ((qy - cys) / rys) ** 2
        f = np.clip(f, 0, 1)
        f = f * (2 - f)
        sx = qx - f * (st['yaw'] * ax * s)
        sy = qy - f * (st['pitch'] * ay * s)
        if extra is not None:
            ex, ey = extra(qx, qy)
            sx -= ex
            sy -= ey
        mx = cv2.resize((sx - ox).astype(np.float32), (OW, OH), interpolation=cv2.INTER_LINEAR)
        my = cv2.resize((sy - oy).astype(np.float32), (OW, OH), interpolation=cv2.INTER_LINEAR)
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
        # 목 위치 (몸 따라 이동)
        nk = np.array([(NECK[0] - CX0) * s, (NECK[1] - CY0) * s, 1], np.float32)
        nk2 = BM @ nk
        st = dict(pivot=(float(nk[0]), float(nk[1])),
                  t=(float(nk2[0] - nk[0] + (p['head_x'] + p['yaw'] * 9) * s),
                     float(nk2[1] - nk[1] + (p['head_y'] + p['pitch'] * 5) * s)),
                  roll=p['head_roll'] + broll, yaw=p['yaw'], pitch=p['pitch'])
        # ---- 머리(살)
        img, ox, oy = self.L['head']
        r = self._warp_head(img, ox, oy, 'head', st)
        if r:
            layers.append(r)
        # ---- 얼굴
        face = self.compose_face(p)
        r = self._warp_head(np.clip(face, 0, 255).astype(np.uint8), (FX0 - CX0) * s, (FY0 - CY0) * s, 'face', st)
        if r:
            layers.append(r)
        # ---- 머리카락 (흔들림)
        hx, hy = p['hair_dx'] * s, p['hair_dy'] * s
        roll_h = p['head_roll'] + broll
        sway = math.sin(t * 1.25) * 1.3 * s

        def hair_extra(qx, qy):
            wy = smoothstep((260 - CY0) * s, (650 - CY0) * s, qy)
            root = (250 - CY0) * s
            gx = roll_h * (qy - root) * 0.30
            return (hx + sway + gx) * wy, hy * wy * 0.4
        img, ox, oy = self.L['hair']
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


def rest_params():
    return dict(yaw=0.0, pitch=0.0, head_roll=0.0, head_x=0.0, head_y=0.0,
                body_x=0.0, body_roll=0.0, breath=0.0,
                eye_L=1.0, eye_R=1.0, gaze_x=0.0, gaze_y=0.0, brow=0.0, mouth=0.0,
                hair_dx=0.0, hair_dy=0.0, rib_dx=0.0, rib_dy=0.0,
                bird_hop=0.0, bird_sq=0.0, bird_rot=0.0)
