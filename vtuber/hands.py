# 두 손 추적 (별도 스레드): 몸(팔꿈치·손목)을 같이 봐서 왼손·오른손을 정하고, 손이 겹쳐서 안 보이면 손목 자리를 잘라서 다시 찾음. 웹판 handtrack.js 와 같은 계산
import io, math, os, threading, time, zipfile

import cv2
import numpy as np

import hand3d as H3
from hand3d import clamp, pose_from

OTHER = {'L': 'R', 'R': 'L'}
BODY = {'L': dict(w=15, e=13, s=11, p=17, i=19), 'R': dict(w=16, e=14, s=12, p=18, i=20)}
Z = 224                                                          # 잘라 보는 그림 크기
SWAP = [0, 1, 2, 3, 4, 17, 18, 19, 20, 13, 14, 15, 16, 9, 10, 11, 12, 5, 6, 7, 8]
TH0 = [[-0.36, 0.82, 0.44], [-0.10, 0.96, 0.26], [0.12, 0.98, 0.15]]
CHAIN = ((0, 1, 2, 3, 4), (0, 5, 6, 7, 8), (0, 9, 10, 11, 12), (0, 13, 14, 15, 16), (0, 17, 18, 19, 20))
hyp = math.hypot


def dist(a, b):
    return hyp(a[0] - b[0], a[1] - b[1])


def palm(P):
    return max(dist(P[9], P[0]), dist(P[5], P[17]), 1.0)


def turn(A, B):
    """두 방향 사이 각도"""
    return math.acos(clamp((sum(a * b for a, b in zip(A, B)) - 1) / 2, -1, 1))


# ---- 손 하트 알아보기
def two_heart(a, b, on=False):
    """두 손: 검지·중지 끝끼리, 엄지 끝끼리 만나고 가운데가 비고, 손가락이 위로 둥글게 굽음. on: 이미 하트 중이면 느슨하게"""
    pal, k, wd = (palm(a) + palm(b)) / 2, 1.5 if on else 1.0, dist(a[0], b[0]) or 1.0
    nx, ny = (b[0][1] - a[0][1]) / wd, -(b[0][0] - a[0][0]) / wd
    if ny > 0:
        nx, ny = -nx, -ny
    mx, my = (a[0][0] + b[0][0]) / 2, (a[0][1] + b[0][1]) / 2
    h = lambda i: (((a[i][0] + b[i][0]) / 2 - mx) * nx + ((a[i][1] + b[i][1]) / 2 - my) * ny) / pal
    dI, dT = min(dist(a[8], b[8]), dist(a[12], b[12])) / pal, dist(a[4], b[4]) / pal
    tip, bend = min(h(8), h(12)), max(h(6) - h(8), h(10) - h(12))
    return dI < 0.7 * k and dT < 0.75 * k and wd / pal > (1.0 if on else 1.25) and tip - h(4) > (0.15 if on else 0.28) and bend > (-0.1 if on else 0.03)


_N = {k: (np.array(v) if k != 'pairs' else v) for k, v in H3.DATA['NET'].items()}


def one_heart(P, w):
    """한 손(엄지·검지) 하트일 확률: 손 점 사이 거리와 마디 굽힘을 보는 작은 판별기"""
    d3 = lambda i, j: math.sqrt(sum((a - b) ** 2 for a, b in zip(w[i], w[j])))
    p3, p2 = max(d3(9, 0), d3(5, 17), 1e-3), palm(P)
    x = [d3(i, j) / p3 for i, j in _N['pairs']] + [min(3.0, dist(P[i], P[j]) / p2) for i, j in _N['pairs']]
    for c in CHAIN:
        for i in range(3):
            a, b = [q - r for q, r in zip(w[c[i + 1]], w[c[i]])], [q - r for q, r in zip(w[c[i + 2]], w[c[i + 1]])]
            x.append(sum(q * r for q, r in zip(a, b)) / max(math.sqrt(sum(q * q for q in a) * sum(q * q for q in b)), 1e-9))
    o = float(_N['B'] @ np.tanh(_N['A'] @ ((np.array(x) - _N['mu']) / _N['sd']) + _N['a']) + _N['b'])
    return 1 / (1 + math.exp(-clamp(o, -40, 40)))


def roi_of(P):
    mx, my = ((P[6][0] + P[14][0]) / 2 + P[10][0]) / 2 - P[0][0], ((P[6][1] + P[14][1]) / 2 + P[10][1]) / 2 - P[0][1]
    n = hyp(mx, my) or 1.0
    ux, uy = mx / n, my / n
    A = [P[i][0] * ux + P[i][1] * uy for i in (0, 1, 2, 3, 5, 6, 9, 10, 13, 14, 17, 18)]
    B = [-P[i][0] * uy + P[i][1] * ux for i in (0, 1, 2, 3, 5, 6, 9, 10, 13, 14, 17, 18)]
    a, b = (min(A) + max(A)) / 2 + 0.1 * (max(A) - min(A)), (min(B) + max(B)) / 2
    return ux * a - uy * b, uy * a + ux * b, 2 * max(max(A) - min(A), max(B) - min(B)), ux, uy


class FaceBox:
    """얼굴 자리 (거울 화면, 너비 기준 비율): 손 자리를 얼굴 크기로 재는 데 씀"""
    def __init__(self):
        self.x, self.y, self.w, self.t = 0.5, 0.42, 0.26, -1e9

    def update(self, P, W, now):
        l, r, u, d = P[234], P[454], P[10], P[152]
        fw, k = max(dist(l, r), dist(u, d) * 0.72) / W, 1.0 if now - self.t > 1.5 else 0.35
        self.x += ((l[0] + r[0]) / 2 / W - self.x) * k
        self.y += ((u[1] + d[1]) / 2 / W - self.y) * k
        self.w += (fw - self.w) * k * 0.6
        self.t = now


class HandFinder:
    """한 장씩 넣으면(step) seen 에 두 손 자리·자세를 채움. 시간은 초"""
    def __init__(self, base):
        import mediapipe as mp
        from mediapipe.tasks.python import vision
        from mediapipe.tasks.python.core.base_options import BaseOptions
        self.mp = mp
        rd = lambda n: open(os.path.join(base, n), 'rb').read()
        V, I = vision.RunningMode.VIDEO, vision.RunningMode.IMAGE
        hb = rd('hand_landmarker.task')
        self.full = vision.HandLandmarker.create_from_options(vision.HandLandmarkerOptions(base_options=BaseOptions(model_asset_buffer=hb), running_mode=V, num_hands=2,
                    min_hand_detection_confidence=0.45, min_hand_presence_confidence=0.45, min_tracking_confidence=0.45))
        self.pose = self.crop = None
        self.err = ''
        try:                                                      # 여기부터는 없어도 돌아감 (있으면 왼손·오른손 구분과 겹친 손이 좋아짐)
            self.pose = vision.PoseLandmarker.create_from_options(vision.PoseLandmarkerOptions(base_options=BaseOptions(model_asset_buffer=rd('pose_landmarker_lite.task')), running_mode=V,
                        num_poses=1, min_pose_detection_confidence=0.5, min_pose_presence_confidence=0.5, min_tracking_confidence=0.5))
        except Exception as e:
            self.err = '몸: ' + repr(e)
        try:                                                      # '가운데에 손이 있다'고 답하는 찾기 모델 + 손 점 모델
            o = io.BytesIO()
            with zipfile.ZipFile(io.BytesIO(hb)) as z, zipfile.ZipFile(o, 'w', zipfile.ZIP_STORED) as q:
                q.writestr('hand_detector.tflite', rd('roi_detector.tflite'))
                q.writestr('hand_landmarks_detector.tflite', z.read('hand_landmarks_detector.tflite'))
            self.crop = vision.HandLandmarker.create_from_options(vision.HandLandmarkerOptions(base_options=BaseOptions(model_asset_buffer=o.getvalue()), running_mode=I, num_hands=1,
                        min_hand_detection_confidence=0.5, min_hand_presence_confidence=0.5))
        except Exception as e:
            self.err += ' 겹친 손: ' + repr(e)
        self.ms, self.n, self.skip, self.stat = 0.0, 0, 0, dict(full=0, crop=0, hold=0)
        self.clear()

    def clear(self):
        both = lambda: {'L': None, 'R': None}
        self.seen = self.body = self.two_t = self.hc = self.gt = None
        self.prev, self.back, self.acc, self.cand, self.was, self.last = both(), both(), both(), both(), both(), both()
        self.two, self.one, self.one_on, self.one_t, self.fz, self.front, self.active = 0.0, {'L': 0.0, 'R': 0.0}, {'L': False, 'R': False}, -9.0, 0.0, 'R', False

    def _img(self, rgb):
        return self.mp.Image(image_format=self.mp.ImageFormat.SRGB, data=rgb)

    @staticmethod
    def _read(res, i, put, ip=None):
        c, w = res.handedness[i][0], [(q.x, q.y, q.z) for q in res.hand_world_landmarks[i]]
        if ip:                                                    # 돌려서 잘라 본 손은 입체 점도 같은 각도로 되돌림
            w = [(ip[0] * x - ip[1] * y, ip[1] * x + ip[0] * y, z) for x, y, z in w]
        return dict(P=[put(q) for q in res.hand_landmarks[i]], w=w, side='R' if c.category_name == 'Right' else 'L', sc=c.score)

    def _crop(self, rgb, roi):
        cx, cy, sz, ux, uy = roi
        k, cs, sn = Z / max(sz, 1e-3), -uy, ux                     # (ux, uy)가 위로 가게 돌려서 자름
        M = np.float32([[k * cs, k * sn, Z / 2 - k * (cs * cx + sn * cy)], [-k * sn, k * cs, Z / 2 - k * (-sn * cx + cs * cy)]])
        im = cv2.warpAffine(rgb, M, (Z, Z), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=(110, 110, 110))
        self.stat['crop'] += 1
        res = self.crop.detect(self._img(im))
        if not res.hand_landmarks:
            return None

        def put(q):
            x, y = (q.x - 0.5) * sz, (q.y - 0.5) * sz
            return cx + cs * x - sn * y, cy + sn * x + cs * y
        return self._read(res, 0, put, (cs, sn))

    def _hearts(self, out, seen, now, W, H, face, fw):
        dt = clamp(now - (now if self.gt is None else self.gt), 0, 0.2)
        self.gt = now
        a, b = out['L'], out['R']
        sx, sy = (lambda x: (1 - x / W - face.x) / face.w), (lambda y: (y / W - face.y) / face.w)
        hit = two_heart(a['P'], b['P'], self.two > 0.5) if a and b else None
        if hit:
            self.two, self.two_t = min(1.0, self.two + dt / 0.13), now
            A, B = a['P'], b['P']
            c = [((A[i][0] + B[i][0]) / 2, (A[i][1] + B[i][1]) / 2) for i in (4, 8, 12)]
            ty = c[1] if c[1][1] <= c[2][1] else c[2]
            self.hc = dict(x=(c[0][0] + ty[0]) / 2, y=(c[0][1] + ty[1]) / 2, tilt=math.atan2(B[0][1] - A[0][1], A[0][0] - B[0][0]), L=A[0], R=B[0])
        elif hit is False or now - (self.two_t or -9) > 0.9:
            self.two = max(0.0, self.two - dt / 0.22)
        elif self.hc:                                             # 한 손이 잠깐 가려져도 하트는 유지
            for s in 'LR':
                if out[s]:
                    q = out[s]['P'][0]
                    self.hc['x'] += q[0] - self.hc[s][0]
                    self.hc['y'] += q[1] - self.hc[s][1]
                    self.hc[s] = q
                    break
        if self.two > 0.5 and self.hc:
            seen['two'] = dict(x=sx(self.hc['x']), y=sy(self.hc['y']), tilt=clamp(self.hc['tilt'], -0.6, 0.6))
            for s in 'LR':
                if s not in seen:
                    seen[s] = dict(held=True, sure=1.0, out=0.0, down=0.0)
                    self.was[s] = now
        for s in 'LR':
            h = out[s]
            if not h:
                if s not in seen or now - self.one_t > 0.7:
                    self.one[s], self.one_on[s] = 0.0, False
                continue
            P = h['P']
            inside = all(0 < P[i][0] < W and 0 < P[i][1] < H * 0.98 for i in (0, 4, 8, 12))      # 화면에 잘린 손, 아래로 늘어진 손은 빼고
            up = P[0][1] - (P[4][1] + P[8][1]) / 2 > -0.1 * palm(P)
            self.one[s] += ((one_heart(P, h['w']) if inside and up else 0.0) - self.one[s]) * (1 - math.exp(-dt / 0.11))
            self.one_on[s], self.one_t = 'two' not in seen and self.one[s] > (0.4 if self.one_on[s] else 0.74), now
            if not self.one_on[s] or s not in seen:
                continue
            sg, mx, my = 1 if s == 'R' else -1, (P[4][0] + P[8][0]) / 2, (P[4][1] + P[8][1]) / 2
            vx, vy = -(mx - P[0][0]) * sg, -(my - P[0][1])
            seen[s]['heart'] = dict(out=sx(mx) * sg, down=sy(my), roll=clamp(math.atan2(vy, vx) - math.pi / 2 - 0.33, -0.6, 0.6) if hyp(vx, vy) > 0.35 * palm(P) else 0.0)

    def update(self, rgb, now, face):
        if self.skip > 0:
            self.skip -= 1
            return False
        t0 = time.perf_counter()
        self.n += 1
        self.step(rgb, now, face)
        self.ms += ((time.perf_counter() - t0) * 1000 - self.ms) * 0.15
        self.skip = 0 if self.active else 2                       # 손이 없을 때는 띄엄띄엄
        return True

    def step(self, rgb, now, face):
        H, W = rgb.shape[:2]
        img, ts = self._img(rgb), int(now * 1000)
        # 1) 몸: 어깨·팔꿈치·손목
        if self.pose and (self.n % (3 if self.ms > 24 else 2) == 0 or not self.body):
            r = self.pose.detect_for_video(img, ts)
            if r.pose_landmarks:
                L, o, b = r.pose_landmarks[0], dict(t=now), self.body if self.body and now - self.body['t'] < 0.4 else None
                for s in 'LR':
                    o[s] = {}
                    for k, i in BODY[s].items():
                        a = [L[i].x * W, L[i].y * H, 1.0 if L[i].visibility is None else L[i].visibility, L[i].z * W]
                        o[s][k] = [u + (v - u) * 0.65 for u, v in zip(b[s][k], a)] if b else a
                o['S'] = max(dist(o['L']['s'], o['R']['s']), face.w * W * 1.3)
                self.body = o
            elif self.body and now - self.body['t'] > 0.6:
                self.body = None
        B = self.body
        S, fx = B['S'] if B else face.w * W * 2.1, (1 - face.x) * W
        # 2) 손 두 개 한꺼번에 찾기
        res = self.full.detect_for_video(img, ts)
        Hs = [self._read(res, i, lambda q: (q.x * W, q.y * H)) for i in range(len(res.hand_landmarks))]
        gap = lambda a, b: sum(dist(p, q) for p, q in zip(a, b)) / 21
        same = lambda a, b: gap(a['P'], b['P']) < 0.35 * palm(a['P'])
        if len(Hs) == 2 and same(Hs[0], Hs[1]):
            Hs.pop(1 if Hs[0]['sc'] > Hs[1]['sc'] else 0)

        def wrist_d(h, s):
            P, w = h['P'], B[s]['w']
            return min(dist(P[0], w), dist(((P[0][0] + P[5][0] + P[17][0]) / 3, (P[0][1] + P[5][1] + P[17][1]) / 3), w)) / S

        def cost(h, s):
            c = 0.45 * (2 * h['sc'] - 1) if h['side'] != s else 0.0
            if B:
                c += 1.3 * min(1.0, wrist_d(h, s)) * clamp(B[s]['w'][2] * 1.6, 0.25, 1)
            else:
                c += 0.25 * clamp((1 if s == 'R' else -1) * (h['P'][0][0] - fx) / (face.w * W) + 0.5, 0, 1)
            if self.prev[s]:                                      # 방금 전 그 손과 가까우면 같은 손
                c += min(0.6, gap(h['P'], self.prev[s]['P']) / S) - 0.3
            return c
        out = {'L': None, 'R': None}
        opt = {0: [()], 1: [('L',), ('R',)], 2: [('L', 'R'), ('R', 'L')]}[min(len(Hs), 2)]
        for h, s in zip(Hs, min(opt, key=lambda o: sum(cost(h, s) for h, s in zip(Hs, o)))):
            if not B or wrist_d(h, s) < 0.8 or B[s]['w'][2] < 0.5:
                out[s] = h
                self.stat['full'] += 1
        # 3) 못 찾은 손: 방금 전 자리 → 몸에서 본 손목 자리를 똑바로 돌려 잘라서 다시
        for s in 'LR' if self.crop else '':
            if out[s]:
                continue
            w = B[s]['w'] if B else None
            inside = w and w[2] > 0.55 and -0.02 * W < w[0] < 1.02 * W and w[1] < H

            def ok(h):
                if not h or (h['side'] != s and h['sc'] > 0.9) or (out[OTHER[s]] and same(h, out[OTHER[s]])):
                    return False
                return 0.08 < palm(h['P']) / S < 0.7 and (not inside or wrist_d(h, s) < 0.32)
            h, p = None, self.prev[s]
            if p and now - p['t'] < 0.25:
                h = self._crop(rgb, roi_of(p['P']))
                h = h if ok(h) else None
            if not h and inside and (self.n + (0 if s == 'L' else 1)) % 2 == 0:
                m = B[s]
                hx, hy, gx, gy = (m['p'][0] + m['i'][0]) / 2 - w[0], (m['p'][1] + m['i'][1]) / 2 - w[1], w[0] - m['e'][0], w[1] - m['e'][1]
                hl, gl = hyp(hx, hy) or 1.0, hyp(gx, gy) or 1.0
                ux, uy = hx / hl * 0.75 + gx / gl * 0.25, hy / hl * 0.75 + gy / gl * 0.25
                ul = hyp(ux, uy) or 1.0
                ux, uy, k, ln = ux / ul, uy / ul, 1.45 if (self.n >> 1) % 2 else 1.0, 0.52 * S
                h = self._crop(rgb, (w[0] + ux * ln * 0.42, w[1] + uy * ln * 0.42, ln * 2 * k, ux, uy))
                if ok(h):
                    h = self._crop(rgb, roi_of(h['P']))
                h = h if ok(h) else None
            out[s] = h
        # 4) 결과: 손목 자리 + 손가락 자세. 손가락은 안 보여도 손목이 보이면 자리만이라도 따라감
        seen, fw, n = {}, face.w * W, 0
        for s in 'LR':
            h, sg, b, q = out[s], 1 if s == 'R' else -1, B[s] if B else None, {}
            ang = math.atan2((b['p'][1] + b['i'][1]) / 2 - b['w'][1], (b['p'][0] + b['i'][0]) / 2 - b['w'][0]) if b else 0.0
            if h:
                # 왼손·오른손을 반대로 본 장면: 겉모양은 맞고 손가락 순서와 앞뒤만 뒤집힌 것 → 검지↔새끼 바꾸고 깊이 뒤집기
                bad, hw, A = h['side'] != s, h['w'], self.acc[s]
                zf = -1 if bad else 1
                ps = pose_from([(-v[0] * sg, -v[1], -v[2] * zf) for v in ([hw[k] for k in SWAP] if bad else hw)])
                if bad:
                    ps['th'] = A['th'] if A else TH0
                # 한 장 사이에 손이 휙 뒤집히는 건 잘못 본 것 → 몇 장 이어질 때만 받아들임
                if A and now - A['t'] < 0.5 and turn(ps['R'], A['R']) > 1.15:
                    c = self.cand[s]
                    self.cand[s] = c = dict(R=ps['R'], n=c['n'] + (0.5 if bad else 1) if c and now - c['t'] < 0.2 and turn(c['R'], ps['R']) < 0.8 else 1, t=now)
                    A['no'] = A.get('no') or now
                    if c['n'] < 4 and (now - A['no'] < 0.42 or bad) and now - A['no'] < 0.9:
                        ps, A['t'] = None, max(A['t'], now - 0.3)
                else:
                    self.cand[s] = None
                if ps:
                    self.acc[s] = dict(R=ps['R'], th=ps['th'], t=now)
                    q['pose'] = ps
                else:
                    q.update(held=True, sure=1.0)
                P = h['P']
                l9, w9 = dist(P[9], P[0]), hyp(hw[9][0] - hw[0][0], hw[9][1] - hw[0][1]) or 1e-3
                q['size'] = clamp(1 + 0.35 * (l9 / w9 * 0.145 / fw - 1), 0.92, 1.14)
                w = P[0]
                self.last[s], self.prev[s] = (w[0], w[1], now), dict(P=P, t=now)
                self.back[s] = dict(dx=w[0] - b['w'][0], dy=w[1] - b['w'][1], ang=ang, t=now) if b else None
                n += 1
            else:
                if self.prev[s] and now - self.prev[s]['t'] > 0.25:
                    self.prev[s] = None
                was = self.was[s] is not None and now - self.was[s] < 1.2                       # 한 번 든 손은 쉽게 안 놓침
                if not (b and b['w'][2] > (0.35 if was else 0.6) and 0 < b['w'][0] < W and b['w'][1] < H * (1.0 if was else 0.96)):
                    self.back[s] = None
                    continue
                # 다른 손을 이 손으로 잘못 본 경우: 방금까지 그 근처에 있던 손일 때만 인정
                oh, L0 = out[OTHER[s]], self.last[s]
                if oh and min(dist(b['w'], oh['P'][0]), dist(b['w'], B[OTHER[s]]['w'])) < 0.25 * S and not (L0 and now - L0[2] < 4 and dist(L0, b['w']) < 0.55 * S):
                    self.back[s] = None
                    continue
                k = self.back[s]
                f = math.exp(-(now - k['t']) / 0.9) if k else 0.0
                w = (b['w'][0] + (k['dx'] * f if k else 0), b['w'][1] + (k['dy'] * f if k else 0))
                q.update(held=True, sure=b['w'][2], dir=(math.cos(ang) * -sg, -math.sin(ang)))
                if k:
                    d = ang - k['ang']
                    q['turn'] = math.atan2(math.sin(d), math.cos(d)) * sg
                self.stat['hold'] += 1
            q['out'], q['down'] = (w[0] / W - (1 - face.x)) / face.w * -sg, (w[1] / W - face.y) / face.w
            if b:
                gx, gy = b['w'][0] - b['e'][0], b['w'][1] - b['e'][1]
                gl = hyp(gx, gy) or 1.0
                q.update(fore=(gx / gl * sg, gy / gl), foreK=clamp(gl / (0.78 * S), 0.45, 1.05), foreC=clamp((b['e'][2] - 0.25) / 0.45, 0, 1), z=b['w'][3])
            seen[s] = q
            self.was[s] = now
        self._hearts(out, seen, now, W, H, face, fw)
        self.active = n > 0 or bool(seen)
        if 'L' in seen and 'R' in seen:                            # 겹쳤을 때 앞에 있는 손: 안 보이는 쪽이 뒤, 둘 다 보이면 몸에서 본 깊이
            L, R = seen['L'], seen['R']
            a = 1 if L.get('held') and not R.get('held') else -1 if R.get('held') and not L.get('held') else clamp((L['z'] - R['z']) / S * 4, -1, 1) if 'z' in L and 'z' in R else 0
            self.fz = self.fz * 0.85 + a * 0.15
            if abs(self.fz) > 0.25:
                self.front = 'R' if self.fz > 0 else 'L'
        self.seen = seen if 'L' in seen or 'R' in seen else None


class HandTracker(threading.Thread):
    """얼굴 추적과 따로 도는 손 스레드: 가장 새 카메라 그림만 보고, 느린 컴퓨터에서도 얼굴은 안 느려짐"""
    def __init__(self, base):
        super().__init__(daemon=True)
        self.base, self.enabled, self.running, self.status, self.error = base, True, True, 'off', ''
        self.face, self.lock, self.cond = FaceBox(), threading.Lock(), threading.Condition()
        self.frame, self.out, self.out_t, self.front, self.fps, self.stat = None, None, 0.0, 'R', 0.0, {}

    def push(self, rgb):
        if self.enabled:
            with self.cond:
                self.frame = rgb
                self.cond.notify()

    def get(self):
        with self.lock:
            return (self.out, self.front) if self.enabled and time.time() - self.out_t < 0.5 else (None, self.front)

    def run(self):
        f, t0, last, n, tf = None, time.time(), -1.0, 0, time.time()
        while self.running:
            with self.cond:
                if self.frame is None:
                    self.cond.wait(0.2)
                rgb, self.frame = self.frame, None
            if not self.enabled:
                if f is not None:
                    f.clear()
                self.status, self.out = 'off', None
                continue
            if rgb is None:
                continue
            if f is None:
                try:
                    self.status = 'loading'
                    f = HandFinder(self.base)
                    self.error = f.err
                except Exception as e:
                    self.status, self.error = 'error', repr(e)
                    return
            now = max(time.time() - t0, last + 0.001)
            last = now
            try:
                did = f.update(rgb, now, self.face)
            except Exception as e:
                self.error = repr(e)
                time.sleep(0.05)
                continue
            self.status, self.stat = 'ok', dict(f.stat)
            if did:
                n += 1
                with self.lock:
                    self.out, self.out_t, self.front = f.seen, time.time(), f.front
            if time.time() - tf > 1:
                self.fps, n, tf = n / (time.time() - tf), 0, time.time()
