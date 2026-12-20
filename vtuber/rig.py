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
HEAD_DROP = 13.0                                 # 목 25% 짧게: 머리 전체를 아래로
BACK_BEHIND_BODY = True                          # 뒷머리를 맨 뒤(몸·목 뒤)에 그림
SHOW_BACKHAIR = True                             # 뒷머리·밑머리 레이어 (몸·목 뒤에 그림)
RIBBON_STRAND = 9                                # 리본이 따라 흔들릴 옆머리 가닥 (오른쪽 옆머리)
BOW_KNOT = (701.0, 207.0)                        # 리본 매듭 (고리 흔들림 중심)
BODY_TURN = 16.0                                 # 몸 돌리기 최대 이동(px)

# 머리카락 가닥 (끝 좌표, 뿌리 좌표, 굵기, 무리) - 1024 기준
#  무리: side 옆머리(크고 느리게) / bang 앞머리(작고 빠르게) / flick 옆으로 뻗은 가닥 / ahoge 더듬이 / back 뒷머리
STRANDS = {
    'hair': [
        ((224, 505), (300, 300), 30, 'side'), ((293, 608), (330, 330), 28, 'side'), ((324, 653), (360, 340), 28, 'side'),
        ((400, 445), (430, 270), 30, 'bang'), ((535, 564), (470, 280), 32, 'bang'), ((585, 556), (560, 280), 28, 'bang'),
        ((645, 635), (650, 330), 26, 'side'), ((704, 642), (690, 320), 28, 'side'), ((742, 568), (720, 330), 26, 'side'),
        ((799, 484), (730, 300), 30, 'side'),
        ((275, 205), (380, 215), 18, 'flick'), ((840, 345), (760, 300), 18, 'flick'),
        ((583, 105), (565, 190), 14, 'ahoge'),
    ],
    # 여우 (귀·꼬리) — 새 여우 그림 기준 좌표
    'fox': [
        ((177, 667), (231, 739), 24, 'ear'), ((343, 614), (336, 729), 24, 'ear'),
        ((146, 789), (246, 824), 36, 'tail'), ((160, 852), (251, 834), 36, 'tail'), ((181, 884), (261, 842), 34, 'tail'),
    ],
    'backhair': [
        ((250, 547), (300, 420), 30, 'back'), ((324, 653), (350, 430), 28, 'back'), ((366, 705), (380, 450), 28, 'back'),
        ((404, 739), (410, 470), 26, 'back'), ((440, 745), (440, 480), 26, 'back'),
        ((590, 754), (590, 480), 26, 'back'), ((617, 729), (615, 470), 26, 'back'), ((665, 690), (650, 450), 28, 'back'),
        ((704, 641), (690, 430), 28, 'back'), ((724, 545), (710, 420), 30, 'back'),
    ],
}
# 무리별 (스프링 세기, 감쇠, 따라가는 정도, 최대 이동, 혼자 살랑 크기, 살랑 빠르기)
STRAND_GROUP = {
    'side':  (38.0, 3.2, 2.25, 39.0, 2.4, 1.05),
    'bang':  (45.0, 3.8, 1.8, 31.0, 1.9, 1.15),
    'flick': (60.0, 2.5, 0.65, 9.0, 0.6, 1.4),
    'ahoge': (55.0, 1.8, 1.6, 22.0, 2.0, 1.9),
    'back':  (30.0, 3.0, 1.0, 16.0, 1.0, 0.85),
    'ear':   (45.0, 3.8, 1.8, 13.0, 1.1, 1.15),
    'tail':  (36.0, 3.0, 2.3, 22.0, 2.0, 1.0),
}
STRAND_OWN = 0.6                                 # 가닥 자기 움직임 비율 (나머지는 이웃 가닥 따라감)
STRAND_MIX = 110.0                               # 이 거리 안의 가닥끼리 움직임 섞기
STRAND_WIDE = 2.8                                # 가닥 영향 넓이(제곱 배율)
EYE_K, EYE_IN = 1.0, 0.0                          # 눈 크기 비율, 미간 좁힘(px)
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
    # 키울 때 INTER_CUBIC은 값이 튀어서(음수) 하얀 테두리가 생김 -> 선형으로 + 범위 자르기
    r = cv2.resize(a, (nw, nh), interpolation=cv2.INTER_AREA if s < 1 else cv2.INTER_LINEAR)
    return np.clip(r, 0, 255)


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


HANDS_POS = (126, 790)                                          # 게임패드 든 팔 위치 (1024 캔버스 좌표)


class Rig:
    def __init__(self, assets):
        self.dir = assets
        with open(os.path.join(assets, 'meta.json'), encoding='utf-8') as f:
            self.meta = json.load(f)
        self.src = {}
        for n in ('body', 'head', 'hair', 'headband', 'bird', 'brows', 'mouth_line', 'face_static',
                  'backhair', 'smile_eyes', 'smile_blush', 'lowerlash', 'hair_pin', 'neck', 'collar', 'hair_under',
                  'mouth0', 'mouth1', 'mouth2', 'mouth3', 'mouth4', 'mouth5', 'hands'):
            self.src[n] = _premul(_load(os.path.join(assets, n + '.png')))
        for side in 'LR':
            for k in ('white', 'iris', 'lash', 'hl'):
                self.src[f'eye{side}_{k}'] = _premul(_load(os.path.join(assets, f'eye{side}_{k}.png')))
        # 몸 아래쪽을 늘려 붙여서 기울여도 바닥이 안 비게
        b = self.src['body']
        ext = np.repeat(b[-1:], 80, axis=0)
        self.src['body'] = np.concatenate([b, ext], 0)
        hd = self.src['hands']                                       # 게임패드 든 팔 (밑은 늘려서 기울여도 안 비게)
        self.src['hands'] = np.concatenate([hd, np.repeat(hd[-1:], 80, axis=0)], 0)
        self.s = None

    # ------------------------------------------------------------ 크기 맞춤
    def build(self, s):
        self.s = s
        self.W, self.H = int(round(CW * s)), int(round(CH * s))
        P = self.meta['parts']
        self.L = {}
        for n in ('body', 'neck', 'collar', 'hair_under', 'backhair', 'head', 'hair', 'hair_pin', 'headband', 'bird'):
            x, y, w, h = P[n]
            self.L[n] = (_resize(self.src[n], s).astype(np.uint8), (x - CX0) * s, (y - CY0) * s)
        hx0, hy0 = HANDS_POS
        self.L['hands'] = (_resize(self.src['hands'], s).astype(np.uint8), (hx0 - CX0) * s, (hy0 - CY0) * s)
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
            hlimg = _resize(self.src[f'eye{side}_hl'], s)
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
            self.eyes[side] = dict(x=ex, y=ey, w=w, h=h, white=white, iris=iris, lash=lash, hl=hlimg,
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
        UPs = self.meta.get('eye_up', 9) * 0.85 * s
        opens, cls, wids = {}, {}, {}
        for sd in 'LR':
            o_raw = float(np.clip(p['eye_' + sd], 0, 1.3))
            o = min(min(o_raw, 1.0), close_by_smile)
            # 크게 뜨기(1 넘음) + 위를 보면 윗눈꺼풀 살짝 올라감
            wid = (max(0.0, o_raw - 1.0) / 0.3 + max(0.0, -p['gaze_y']) * 0.35) * _ss(0.85, 1.0, o)
            wids[sd] = min(wid, 1.2)
            # 아래를 보면 윗눈꺼풀 살짝 내려옴
            cls[sd] = float(np.clip(1.0 - o * 0.88 + max(0.0, p['gaze_y']) * 0.12, 0, 1))   # 평소 눈꺼풀 살짝 내려옴
            opens[sd] = 1.0 - cls[sd]
        for side in 'LR':
            e = self.eyes[side]
            c = cls[side]
            up = wids[side] * UPs
            lid = e['top'] + c * e['D'] + c * 2.5 * s - up         # 위 눈꺼풀 위치(열마다)
            yy = e['yy']
            m_lid = np.clip(yy - lid[None, :].astype(np.float32) + 0.5, 0, 1).astype(np.float32)
            m_bot = np.clip(e['bot'][None, :] - yy + 0.5, 0, 1).astype(np.float32)
            wl = e['white'] * m_lid[..., None]
            gx = p['gaze_x'] * 11.0 * s
            gy = p['gaze_y'] * 9.0 * s
            clip = m_lid * m_bot * e['inr'][None, :]
            M = np.float32([[1, 0, gx], [0, 1, gy]])
            ir = cv2.warpAffine(e['iris'], M, (e['w'], e['h']), flags=cv2.INTER_LINEAR,
                                borderMode=cv2.BORDER_CONSTANT, borderValue=0)
            ir *= clip[..., None]
            # 하이라이트: 눈동자보다 살짝 늦게 따라오며 반짝
            Mh = np.float32([[1, 0, gx + p.get('hl_x', 0.0) * s], [0, 1, gy + p.get('hl_y', 0.0) * s]])
            hl = cv2.warpAffine(e['hl'], Mh, (e['w'], e['h']), flags=cv2.INTER_LINEAR,
                                borderMode=cv2.BORDER_CONSTANT, borderValue=0)
            hl *= clip[..., None]
            eye = wl
            eye *= (1.0 - ir[..., 3:4] / 255.0)
            eye += ir
            eye *= (1.0 - hl[..., 3:4] / 255.0)
            eye += hl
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
                c = cls[side]
                up = wids[side] * UPs
                if c > 0.003 or up > 0.05:
                    my = (e['yy'] - (np.float32(c) * (e['D'] + 3.0 * s) - np.float32(up))[None, :]).astype(np.float32)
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
        # 입: 코드로 그리기
        self.draw_mouth(p, out)
        return out

    def draw_mouth(self, p, out):
        """입을 코드로 그리기 (벌림·너비·오므림·입꼬리 좌우·윗입술·치우침·입 다묾)"""
        s = self.s
        cl = lambda v, a, b: min(max(float(v), a), b)
        o = cl(p['mouth'], 0, 1)
        rnd, wd = cl(p.get('m_round', 0), 0, 1), cl(p.get('m_wide', 0), 0, 1)
        sm, fr = cl(p.get('m_smile', 0), 0, 1), cl(p.get('m_frown', 0), 0, 1)
        sa, up = cl(p.get('m_sa', 0), -1, 1), cl(p.get('m_up', 0), 0, 1)
        pr, mx = cl(p.get('m_press', 0), 0, 1), cl(p.get('m_x', 0), -1, 1)
        SC = MOUTH_SC
        cx, yc = 512.0 + 7 * mx, 664.0
        hw = SC * max(14.0, ((30 - 11 * rnd) + 12 * o * (1 - rnd) + 20 * wd * (1 - rnd) + 5 * sm * (1 - rnd)) * (1 - 0.1 * pr))
        H = 1.2 if pr > 0.5 else SC * o * 56 * (1 + 0.1 * rnd) + 1.6
        uf = 0.28 + 0.12 * rnd
        hu = H * uf + 5 * up * (1 - pr)
        hl = H * (1 - uf)
        Ht = hu + hl
        sL, sR = cl(sm - sa * 0.5, 0, 1), cl(sm + sa * 0.5, 0, 1)
        liftOf = lambda sv: (-10 * sv - 3 * wd) * (1 - 0.4 * o) + 9 * fr * (1 - 0.3 * o)
        cL, cR = yc + liftOf(sL), yc + liftOf(sR)
        Lx, Rx, Ty, By, k = cx - hw, cx + hw, yc - hu, yc + hl, 0.5523
        # 작업 영역 (얼굴 캔버스 픽셀)
        px0 = int(math.floor((Lx - 24 - FX0) * s)); px1 = int(math.ceil((Rx + 24 - FX0) * s))
        py0 = int(math.floor((min(Ty, cL, cR) - 22 - FY0) * s)); py1 = int(math.ceil((By + 26 - FY0) * s))
        px0, py0 = max(px0, 0), max(py0, 0)
        px1, py1 = min(px1, self.fw), min(py1, self.fh)
        if px1 <= px0 or py1 <= py0:
            return
        SS = _SS
        u = s * SS
        Wd, Hd = (px1 - px0) * SS, (py1 - py0) * SS

        def T(pts):
            pts = np.asarray(pts, np.float32)
            return np.stack([(pts[:, 0] - FX0) * u - px0 * SS, (pts[:, 1] - FY0) * u - py0 * SS], 1)

        def path(dy=0.0):
            segs = [
                _bez((Lx, cL + dy), (Lx, cL + (Ty - cL) * k + dy), (cx - hw * k, Ty + dy), (cx, Ty + dy)),
                _bez((cx, Ty + dy), (cx + hw * k, Ty + dy), (Rx, cR + (Ty - cR) * k + dy), (Rx, cR + dy)),
                _bez((Rx, cR + dy), (Rx, cR + (By - cR) * k + dy), (cx + hw * k, By + dy), (cx, By + dy)),
                _bez((cx, By + dy), (cx - hw * k, By + dy), (Lx, cL + (By - cL) * k + dy), (Lx, cL + dy)),
            ]
            return T(np.concatenate(segs, 0))

        def fill(pts):
            m = np.zeros((Hd, Wd), np.uint8)
            cv2.fillPoly(m, [np.round(pts * 16).astype(np.int32)], 255, cv2.LINE_AA, 4)
            return m.astype(np.float32) / 255.0

        def stroke(pts, w, closed=False):
            m = np.zeros((Hd, Wd), np.uint8)
            cv2.polylines(m, [np.round(pts * 16).astype(np.int32)], closed, 255,
                          max(1, int(round(w * u))), cv2.LINE_AA, 4)
            return m.astype(np.float32) / 255.0

        def ell(cxx, cyy, ax, ay):
            m = np.zeros((Hd, Wd), np.uint8)
            c = T([(cxx, cyy)])[0]
            cv2.ellipse(m, (int(round(c[0])), int(round(c[1]))), (max(1, int(round(ax * u))), max(1, int(round(ay * u)))),
                        0, 0, 360, 255, -1, cv2.LINE_AA)
            return m.astype(np.float32) / 255.0

        buf = np.zeros((Hd, Wd, 4), np.float32)
        closedA = 1.0 - _ss(2.4, 4.6, Ht)
        openA = _ss(2.4, 4.6, Ht)
        if closedA > 0.003:
            lw = 1.7 + 1.1 * pr
            gap = 3.2 * (1 - pr)
            cm = (cL + cR) / 2 + 0.9
            ql = [(Lx, cL), ((Lx + 2 * cx) / 3, cm + (cL - cm) * 0.08 + 0.9), (cx - gap, cm)]
            qr = [(cx + gap, cm), ((Rx + 2 * cx) / 3, cm + (cR - cm) * 0.08 + 0.9), (Rx, cR)]
            m = np.zeros((Hd, Wd), np.float32)
            for q in (ql, qr):
                t = np.linspace(0, 1, 14)[:, None]
                q = np.asarray(q, np.float32)
                pts = (1 - t) ** 2 * q[0] + 2 * (1 - t) * t * q[1] + t ** 2 * q[2]
                P = T(pts)
                m = np.maximum(m, stroke(P, lw))
                for e in (P[0], P[-1]):
                    cc = np.zeros((Hd, Wd), np.uint8)
                    cv2.circle(cc, (int(round(e[0])), int(round(e[1]))), max(1, int(round(lw * u / 2))), 255, -1, cv2.LINE_AA)
                    m = np.maximum(m, cc.astype(np.float32) / 255.0)
            _paint(buf, m, (150, 80, 90), 0.75 * closedA)
        if openA > 0.003:
            if Ht > 5:
                sh = fill(path(3.5))
                sh = cv2.GaussianBlur(sh, (0, 0), 2.5 * u)
                _paint(buf, sh, (150, 90, 95), 0.28 * openA)
                _paint(buf, fill(path(2.2)), (214, 150, 155), 0.9 * openA)
            body = fill(path())
            ys = np.linspace(0.0, 1.0, Hd, dtype=np.float32)
            y0l, y1l = (Ty - FY0) * u - py0 * SS, (By - FY0) * u - py0 * SS
            tt = np.clip((np.arange(Hd, dtype=np.float32) - y0l) / max(y1l - y0l, 1.0), 0, 1)[:, None, None]
            c0, c1 = np.array((116, 52, 74), np.float32), np.array((168, 86, 106), np.float32)
            grad = np.broadcast_to(c0 + (c1 - c0) * tt, (Hd, Wd, 3))
            _paint(buf, body, grad, openA)
            if Ht > 7:
                th = min(Ht * 0.22, 13) * (1 - 0.55 * rnd)
                _paint(buf, ell(cx, Ty - 1, hw * 0.96, th + 1) * body, (240, 232, 234), openA)
                if wd > 0.5 and Ht > 11:
                    _paint(buf, ell(cx, By + 1, hw * 0.86, min(hl * 0.3, 8)) * body, (240, 232, 234), openA)
                if Ht > 14:
                    tw = hw * (0.66 - 0.28 * rnd)
                    tcy = By - hl * (0.30 + 0.12 * wd - 0.06 * o)
                    thh = hl * (0.55 + 0.2 * wd - 0.15 * rnd)
                    _paint(buf, ell(cx, tcy + thh * 0.35, tw, thh) * body, (217, 138, 150), openA)
                    ln = stroke(T([(cx, tcy - thh * 0.45), (cx, tcy + thh * 0.25)]), 1.2)
                    _paint(buf, ln * body, (160, 70, 85), 0.5 * openA)
                # 안쪽 그림자 (위가 어둡게)
                tt2 = np.clip((np.arange(Hd, dtype=np.float32) - y0l) / max(y1l - y0l, 1.0), 0, 1)
                al = np.where(tt2 < 0.35, 0.45 * (1 - tt2 / 0.35), 0.12 * (tt2 - 0.35) / 0.65)[:, None].astype(np.float32)
                _paint(buf, body * al, (40, 10, 25), openA)
            _paint(buf, stroke(path(), 1.5, True), (96, 40, 58), 0.8 * openA)
        lay = cv2.resize(buf, (px1 - px0, py1 - py0), interpolation=cv2.INTER_AREA)
        _over(out, lay, px0, py0)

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
        if name == 'face' and (EYE_K != 1.0 or EYE_IN != 0.0):
            # 눈 조금 작게 + 미간 좁히기 (눈 중심 기준 축소, 가운데로 이동)
            mxc = (self.eye_c['L'][0] + self.eye_c['R'][0]) / 2
            for sd, sg in (('L', 1), ('R', -1)):
                ecx, ecy = self.eye_c[sd]
                cxs0, cys0 = (ecx - CX0) * s, (ecy - CY0) * s          # 원본 눈 중심
                cxo = cxs0 + sg * EYE_IN * s                            # 옮긴 눈 중심
                rr = np.sqrt(((qx - cxo) / (105 * s)) ** 2 + ((qy - cys0) / (80 * s)) ** 2)
                wgt = 1.0 - smoothstep(1.0, 1.6, rr)
                nx = cxs0 + (qx - cxo) / EYE_K
                ny = cys0 + (qy - cys0) / EYE_K
                qx = qx + (nx - qx) * wgt
                qy = qy + (ny - qy) * wgt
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

    def _strand_update(self, p, t):
        """가닥마다 스프링: 머리가 움직이면 시간차로 따라옴"""
        if not hasattr(self, '_sp'):
            self._sp = {k: [[0.0, 0.0, 0.0, 0.0] for _ in v] for k, v in STRANDS.items()}
            self._sp_t = t
            self._sp_anchor = None
        dt = min(max(t - self._sp_t, 0.0), 0.1)
        self._sp_t = t
        ax = p['head_x'] + p['yaw'] * 18 + p['body_x']
        ay = p['head_y'] + p['pitch'] * 9
        if self._sp_anchor is None:
            for k in self._sp:
                for st_ in self._sp[k]:
                    st_[0], st_[1] = ax, ay
        self._sp_anchor = (ax, ay)
        offs = {}
        for k, lst in STRANDS.items():
            o = []
            for i, (tip, root, wd, grp) in enumerate(lst):
                kk, cc, gain, mx, amp, fq = STRAND_GROUP[grp]
                vr = ((i * 37 + (0 if k == 'hair' else 5)) % 10) / 10
                kk *= 0.7 + 0.6 * vr                                # 가닥마다 반동 속도 다르게
                cc *= 0.85 + 0.3 * (1 - vr)
                st_ = self._sp[k][i]
                for _ in range(3):
                    h = dt / 3
                    st_[2] += (kk * (ax - st_[0]) - cc * st_[2]) * h
                    st_[3] += (kk * (ay - st_[1]) - cc * st_[3]) * h
                    st_[0] += st_[2] * h
                    st_[1] += st_[3] * h
                ph = i * 1.7 + (0.0 if k == 'hair' else 3.0)
                dx = float(np.clip((st_[0] - ax) * gain, -mx, mx)) + amp * math.sin(t * fq + ph)
                dy = float(np.clip((st_[1] - ay) * gain * 0.6, -mx, mx)) + (amp * 0.6 * math.sin(t * fq * 1.3 + ph)
                                                                             if grp in ('ahoge', 'flick') else 0.0)
                o.append((dx, dy))
            # 옆 가닥끼리 너무 따로 놀면 머리카락이 접혀 보여서, 가까운 가닥끼리 움직임을 섞음
            tips = [st[0] for st in lst]
            sm = []
            for i, ti in enumerate(tips):
                sx = sy = sw = 0.0
                for j, tj in enumerate(tips):
                    if j == i:
                        continue
                    w = math.exp(-((ti[0] - tj[0]) ** 2 + (ti[1] - tj[1]) ** 2) / (STRAND_MIX ** 2))
                    sx += w * o[j][0]; sy += w * o[j][1]; sw += w
                if sw < 1e-6:
                    sm.append(o[i]); continue
                # 자기 움직임 + 이웃 가닥에 살짝 묶임
                sm.append((STRAND_OWN * o[i][0] + (1 - STRAND_OWN) * sx / sw,
                           STRAND_OWN * o[i][1] + (1 - STRAND_OWN) * sy / sw))
            offs[k] = sm
        self._sp_off = offs

    def _strand_field(self, key, qx, qy, roll_h):
        """가닥별 변형을 부드럽게 합친 이동량 (캔버스 좌표 입력/출력)"""
        s = self.s
        X = qx / s + CX0
        Y = qy / s + CY0
        sx = np.zeros_like(X); sy = np.zeros_like(Y); sw = np.zeros_like(X)
        for (tip, root, wd, grp), (ox_, oy_) in zip(STRANDS[key], self._sp_off[key]):
            vx, vy = tip[0] - root[0], tip[1] - root[1]
            L2 = vx * vx + vy * vy
            tt = ((X - root[0]) * vx + (Y - root[1]) * vy) / L2
            tc = np.clip(tt, 0, 1)
            te = np.maximum(tt, 0)                                 # 끝 너머로는 계속 이어지게 (끝에서 접히지 않게)
            px, py = root[0] + te * vx, root[1] + te * vy
            d2 = (X - px) ** 2 + (Y - py) ** 2
            w = np.exp(-d2 / (wd * wd * STRAND_WIDE)) * np.clip(tt, 0, 1) ** 1.6
            # 갸웃하면 끝이 아래로 처짐 (가닥 길이만큼)
            gx = roll_h * (Y - root[1]) * 0.3
            sx += w * (ox_ + gx); sy += w * oy_; sw += w
        n = np.maximum(1.0, sw)
        return sx / n * s, sy / n * s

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
        # 몸 돌리기: 원통처럼 가운데는 많이, 어깨 끝은 덜 움직임 (먼 쪽은 좁아짐)
        byaw = float(p.get('body_yaw', 0.0))
        BCX, BR = (512 - CX0) * s, 300.0 * s
        bamp = byaw * BODY_TURN * s

        def body_dx(qx):
            u = np.clip((qx - BCX) / BR, -1.0, 1.0)
            return bamp * np.sqrt(1.0 - u * u)

        def body_F(qx, qy):
            qx2 = qx + body_dx(qx)
            return (BM[0, 0] * qx2 + BM[0, 1] * qy + BM[0, 2],
                    BM[1, 0] * qx2 + BM[1, 1] * qy + BM[1, 2])
        turn = abs(bamp) > 0.25
        if turn:
            r = self._warp_forward(self.L['body'][0], bx, by, body_F)
        else:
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
        TB = np.array([[1, 0, bamp], [0, 1, 0], [0, 0, 1]], np.float32)   # 목은 몸 가운데라 통째로 따라감
        MN = (BM3_ @ TB @ RN)[:2]                                         # 목(곧은 막대)의 변환
        ntp = MN @ np.array([NTx, NTy, 1], np.float32)                # 목 위 관절의 새 위치
        st = dict(pivot=(NTx, NTy),
                  t=(float(ntp[0] - NTx + p['yaw'] * 3 * s),
                     float(ntp[1] - NTy + (p['pitch'] * 5 + p['head_y'] * 0.3 + HEAD_DROP) * s)),
                  roll=p['head_roll'] + broll, yaw=p['yaw'], pitch=p['pitch'])
        # ---- 목: 곧게 기울고, 맨 아래 옷깃 근처만 살처럼 살짝 이어짐
        T0 = lambda v: (v - CY0) * s

        def neck_F(qx, qy):
            bxp, byp = body_F(qx, qy)
            nxp = MN[0, 0] * qx + MN[0, 1] * qy + MN[0, 2]
            nyp = MN[1, 0] * qx + MN[1, 1] * qy + MN[1, 2]
            wgt = smoothstep(T0(800), T0(772), qy)                   # 772 위는 곧은 목, 아래는 몸
            return bxp + (nxp - bxp) * wgt, byp + (nyp - byp) * wgt
        img, ox, oy = self.L['neck']
        r = self._warp_forward(img, ox, oy, neck_F)
        if r:
            layers.append(r)
        img, ox, oy = self.L['collar']
        r = self._warp_forward(img, ox, oy, body_F) if turn else self._warp_affine(img, ox, oy, BM)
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
        self._strand_update(p, t)

        def back_extra(qx, qy):
            return self._strand_field('backhair', qx, qy, roll_h)

        # 밑머리: 가닥이 벌어지거나 반동으로 흔들려도 빈틈이 안 보이게 (머리 따라 같이 움직임)
        def under_extra(qx, qy):
            dx, dy = self._strand_field('backhair', qx, qy, roll_h)
            return dx * 0.5, dy * 0.5
        n_back0 = len(layers)
        if SHOW_BACKHAIR:
            img, ox, oy = self.L['hair_under']
            r = self._warp_head(img, ox, oy, 'backhair', st, under_extra)
            if r:
                layers.append(r)
        if SHOW_BACKHAIR:
            img, ox, oy = self.L['backhair']
            r = self._warp_head(img, ox, oy, 'backhair', st, back_extra)
            if r:
                layers.append(r)
            if BACK_BEHIND_BODY:                                     # 뒷머리는 몸·목보다 뒤
                back = layers[n_back0:]
                del layers[n_back0:]
                layers[0:0] = back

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
            return self._strand_field('hair', qx, qy, roll_h)
        acc = int(p.get('acc', 0))                                  # 0 머리띠, 1 핀, 2 둘 다
        img, ox, oy = self.L['hair_pin' if acc in (1, 2) else 'hair']
        r = self._warp_head(img, ox, oy, 'hair', st, hair_extra)
        if r:
            layers.append(r)
        # ---- 머리띠 (리본 꼬리 흔들림)
        # 리본은 옆머리(오른쪽 옆머리 가닥)와 똑같이 흔들림
        sdx, sdy = self._sp_off['hair'][RIBBON_STRAND]
        rx_, ry_ = sdx * s, sdy * s
        rsway = 0.0

        # 리본 고리(튀어나온 부분): 매듭을 중심으로 살짝 돌며 흔들림 (머리 움직임에 늦게 따라옴)
        bth = float(np.clip(sdx / 90.0 * 0.22, -0.08, 0.08)) - roll_h * 0.1   # 고리는 살짝만
        bth2 = 0.0   
        KX, KY = (BOW_KNOT[0] - CX0) * s, (BOW_KNOT[1] - CY0) * s

        def band_extra(qx, qy):
            X = qx / s + CX0; Y = qy / s + CY0
            # 꼬리: 옆머리 가닥처럼 매듭 쪽은 거의 그대로, 끝으로 갈수록 크게 흔들림
            tw = np.clip((Y - 230) / 380.0, 0, 1) ** 1.3 * smoothstep(712, 745, X)
            gx = roll_h * (qy - (230 - CY0) * s) * 0.45 * tw              # 갸웃하면 꼬리 처짐
            dx = (rx_ * tw + gx); dy = ry_ * tw * 0.4
            # 고리: 매듭을 중심으로 아주 살짝만 돎 (리본은 빳빳해서)
            d = np.sqrt((X - BOW_KNOT[0]) ** 2 + (Y - BOW_KNOT[1]) ** 2)
            yc = 0.001975 * (X - 525) ** 2 + 147                    # 머리띠 띠 가운데 선 (왼쪽)
            not_band = np.where(X < 700, smoothstep(26, 40, np.abs(Y - yc)), 1.0)
            wb = smoothstep(22, 95, d) * not_band * smoothstep(585, 615, X) * (1 - smoothstep(260, 310, Y))
            ux, uy = qx - KX, qy - KY
            ct, st_ = math.cos(bth), math.sin(bth)
            dx = dx + wb * (ct * ux - st_ * uy - ux)
            dy = dy + wb * (st_ * ux + ct * uy - uy)
            return dx, dy
        if acc in (0, 2):
            img, ox, oy = self.L['headband']
            r = self._warp_head(img, ox, oy, 'headband', st, band_extra)
            if r:
                layers.append(r)
        # ---- 게임패드 든 팔 (몸 앞, 여우 뒤)
        if p.get('pad', 0.0) > 0.5:
            img, ox, oy = self.L['hands']
            r = self._warp_forward(img, ox, oy, body_F) if turn else self._warp_affine(img, ox, oy, BM)
            if r:
                layers.append(r)
        # ---- 여우 (몸 따라 + 콩콩, 귀·꼬리는 앞머리처럼 흔들림)
        if p.get('fox', 1.0) > 0.5:
            img, ox, oy = self.L['bird']
            h, w = img.shape[:2]
            fx, fy = ox + w * 0.48, oy + h * 0.92                 # 발 위치
            sq = p['bird_sq']
            ang = p['bird_rot']
            ca2, sa2 = math.cos(ang), math.sin(ang)
            S2 = np.array([[1 + sq * 0.5, 0, fx * (-sq * 0.5)], [0, 1 - sq, fy * sq], [0, 0, 1]], np.float32)
            R2 = np.array([[ca2, -sa2, fx - ca2 * fx + sa2 * fy], [sa2, ca2, fy - sa2 * fx - ca2 * fy], [0, 0, 1]], np.float32)
            T2 = np.array([[1, 0, 0], [0, 1, -p['bird_hop'] * s], [0, 0, 1]], np.float32)
            BM3 = np.vstack([BM, [0, 0, 1]]).astype(np.float32)
            TB2 = np.array([[1, 0, float(body_dx(np.float32(fx)))], [0, 1, 0], [0, 0, 1]], np.float32)
            M2 = BM3 @ TB2                                         # 몸에 딱 붙음 (콩콩·기울임 없음)

            def fox_F(qx, qy):
                dx_, dy_ = self._strand_field('fox', qx, qy, 0.0)
                ux, uy = qx + dx_, qy + dy_
                return (M2[0, 0] * ux + M2[0, 1] * uy + M2[0, 2],
                        M2[1, 0] * ux + M2[1, 1] * uy + M2[1, 2])
            r = self._warp_forward(img, ox, oy, fox_F)
            if r:
                layers.append(r)
        return layers


MOUTH_SC = 0.55            # 입 전체 크기 (웹과 같게)
_SS = 3                    # 입 그릴 때 확대 배율(부드럽게)


def _bez(p0, p1, p2, p3, n=16):
    t = np.linspace(0.0, 1.0, n, endpoint=False)[:, None]
    p0, p1, p2, p3 = [np.asarray(q, np.float32) for q in (p0, p1, p2, p3)]
    return (1 - t) ** 3 * p0 + 3 * (1 - t) ** 2 * t * p1 + 3 * (1 - t) * t ** 2 * p2 + t ** 3 * p3


def _paint(buf, mask, rgb, alpha=1.0):
    """buf: 프리멀티플 RGBA float [0..255], mask: 0..1 (H,W), rgb: 3개 값 또는 (H,W,3)"""
    a = (mask * alpha).astype(np.float32)[..., None]
    rgb = np.asarray(rgb, np.float32)
    buf[..., :3] = buf[..., :3] * (1 - a) + rgb * a
    buf[..., 3:4] = buf[..., 3:4] * (1 - a) + 255.0 * a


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
    return dict(acc=0, smile_eye=0.0, m_round=0.0, m_wide=0.0, m_smile=0.0, m_frown=0.0, m_x=0.0, m_sa=0.0, m_up=0.0, m_press=0.0, hl_x=0.0, hl_y=0.0, body_yaw=0.0,
                yaw=0.0, pitch=0.0, head_roll=0.0, head_x=0.0, head_y=0.0,
                body_x=0.0, body_roll=0.0, breath=0.0,
                eye_L=1.0, eye_R=1.0, gaze_x=0.0, gaze_y=0.0, brow=0.0, mouth=0.0,
                hair_dx=0.0, hair_dy=0.0, rib_dx=0.0, rib_dy=0.0,
                bird_hop=0.0, bird_sq=0.0, bird_rot=0.0, fox=1.0, pad=0.0)
