# 움직임: 카메라 얼굴 값 → 캐릭터 움직임 (웹판 vachur/app.js 의 Motion 과 같은 계산)
import math, random

import hand3d as H3
from rig import HAND_CX, HAND_CY, HAND_KX, HAND_KY, HAND_SIZE, REST_E, REST_S, REST_W, SWITCH, TKEY, clamp, rest_params, yaw_angle, _ss as sstep

YAW_MAX = 0.64                                   # 고개를 좌우로 돌리는 한계 (1 = 그림이 다 돌아간 30도, 0.64면 약 21도)
SWITCH_ON, SWITCH_OFF = 0.25, 0.19               # 돌린 그림으로 바꾸는/돌아오는 각도
STRAND_MIX, STRAND_OWN = 110.0, 0.6
NKEYS = ('yaw', 'pitch', 'roll', 'cx', 'cy', 'gx', 'gy', 'brow', 'earL', 'earR', 'smile', 'cornerY', 'mouthW', 'bd', 'bi')
TAUS = dict(yaw=0.05, pitch=0.05, head_roll=0.055, head_x=0.07, head_y=0.07, gaze_x=0.035, gaze_y=0.045, brow=0.08, brow_a=0.1, mouth=0.05,
            m_round=0.07, m_wide=0.07, m_smile=0.1, m_frown=0.12, m_x=0.1, m_sa=0.1, m_up=0.08, m_press=0.04)
# 떨림 거르기 [가만히 있을 때 세기(Hz), 움직일수록 풀어 주는 정도, 이보다 빠를 때만 앞질러 봄]
CAM_CUT = dict(yaw=(1.3, 5, 0.5), pitch=(1.1, 5, 0.5), head_roll=(1.3, 26, 0.12), head_x=(1.2, 0.16, 18), head_y=(1.2, 0.16, 18), gaze_x=(2.2, 5, 9), gaze_y=(2.0, 5, 9), brow=(1.6, 4, 9))
CAM_FAST = ('eye_L', 'eye_R', 'mouth', 'm_press', 'm_round', 'm_wide', 'm_up')      # 깜빡임·입은 늦으면 안 되니 빨리
LEAD = 0.75                                      # 늦음 줄이기: 다음 추적값을 이만큼 앞질러 봄
CALM = dict(yaw=0.07, pitch=0.09, head_roll=0.022, head_x=3.0, head_y=3.0, gaze_x=0.12, gaze_y=0.14, brow=0.12)   # 이보다 작은 움직임은 떨림으로 봄


# ------------------------------------------------------------ 내 얼굴 맞추기 (표정 재기)
EKEYS, SKEYS = ('earL', 'earR', 'blinkL', 'blinkR'), ('smile', 'cornerY', 'mouthW', 'stretch', 'jaw', 'mg')
SCALE = dict(blinkL=0.6, blinkR=0.6, smile=0.45, cornerY=0.06, mouthW=0.09, stretch=0.5, jaw=0.4, mg=0.09)


def mix2(x, u, v):
    """x를 두 표정(u, v)의 섞임으로 풀기: x ≈ a·u + b·v → (a, b, 두 표정이 닮은 정도)"""
    dot = lambda p, q: sum(i * j for i, j in zip(p, q))
    uu, vv, uv, xu, xv = (1e-6 + dot(u, u)) * 1.02, (1e-6 + dot(v, v)) * 1.02, dot(u, v), dot(x, u), dot(x, v)
    D = uu * vv - uv * uv
    return (xu * vv - xv * uv) / D, (xv * uu - xu * uv) / D, uv / math.sqrt(uu * vv)


def eye_vec(r, o):
    return [(o['earL'] - r['earL']) / o['earL'], (o['earR'] - r['earR']) / o['earR'],
            (r['blinkL'] - o['blinkL']) * SCALE['blinkL'], (r['blinkR'] - o['blinkR']) * SCALE['blinkR']]


def sm_vec(r, o):
    return [(r.get(k, 0) - o[k]) / SCALE[k] for k in SKEYS]


def make_profile(m):
    """잰 값 5개(무표정·한쪽 윙크·반대쪽 윙크·아·웃음) → 내 얼굴 기준. 못 쓰는 값이면 bad에 이유"""
    o = m[0]
    L, R, bad = eye_vec(m[1], o), eye_vec(m[2], o), []
    if (L[0] - L[1]) < (R[0] - R[1]):                           # 어느 쪽을 먼저 감았든 알아서 맞춤
        L, R = R, L
    dl, dr = L[0] - L[1], R[1] - R[0]
    wink = dl > 0.06 and dr > 0.06 and dl + dr > 0.2 and mix2(L, L, R)[2] < 0.96
    if not wink:
        bad.append('윙크')
    A, S = sm_vec(m[3], o), sm_vec(m[4], o)
    ln = lambda v: math.sqrt(sum(z * z for z in v))
    smile = ln(S) > 0.6 and ln(A) > 0.6 and mix2(S, A, S)[2] < 0.93
    if not smile:
        bad.append('아·웃음')
    return dict(v=1, o=o, L=L, R=R, A=A, S=S, wink=wink, smile=smile, bad=bad, m3st=m[3]['stretch'] - o['stretch'])


def eye_close(raw, n, prof=None):
    """눈 한쪽씩: (왼쪽 감김, 오른쪽 감김). 얼굴 인식 점수는 한쪽만 감아도 양쪽이 같이 올라가서 눈꺼풀 벌어진 정도의 좌우 차이로 가려냄"""
    if prof and prof.get('wink') and 'earL' in raw:
        f, turn = prof, min(1.0, abs(raw['yaw'] - n['yaw']) / 0.5)
        a, b, _ = mix2(eye_vec(raw, f['o']), f['L'], f['R'])
        x, y = max(a, 0.0), max(b, 0.0)
        tot = x + y + 1e-6
        q = (x - y) / tot
        r = clamp((f['L'][1] / max(f['L'][0], 0.05) + f['R'][0] / max(f['R'][1], 0.05)) / 2, 0, 0.9)      # 한쪽 감을 때 반대쪽이 따라 감기는 정도
        wink = sstep(0.24 + 0.2 * turn, 0.55 + 0.2 * turn, abs(q)) * sstep(0.25, 0.5, max(x, y))
        both = clamp(tot * (1 + r) / 2, 0, 1.2)
        top, low = both * (1 - wink) + max(x, y) * wink, both * (1 - wink)
        c = lambda z: sstep(0.32, 0.74, z)
        return (c(top), c(low)) if x > y else (c(low), c(top))
    cL, cR = sstep(0.30, 0.66, raw['blinkL']), sstep(0.30, 0.66, raw['blinkR'])
    if 'earL' not in raw or not n.get('earL', 0) > 0.05 or not n.get('earR', 0) > 0.05:
        return cL, cR
    rL, rR = raw['earL'] / n['earL'], raw['earR'] / n['earR']
    cL, cR = max(cL, 1 - sstep(0.42, 0.72, rL)), max(cR, 1 - sstep(0.42, 0.72, rR))
    d = (rL - rR) + 0.5 * (raw['blinkR'] - raw['blinkL'])         # +면 오른쪽이 더 감김
    turn = abs(raw['yaw'] - n['yaw']) / 0.5                       # 고개를 많이 돌리면 먼 눈이 작아 보여서 덜 믿음
    wink = sstep(0.16, 0.34, abs(d) - 0.18 * turn)
    if wink > 0:
        shut, opn = (lambda r: 1 - sstep(0.60, 0.86, r)), (lambda r: 1 - sstep(0.26, 0.48, r))
        if d > 0:
            cR = max(cR, wink * shut(rR))
            cL += (min(cL, opn(rL)) - cL) * wink
        else:
            cL = max(cL, wink * shut(rL))
            cR += (min(cR, opn(rR)) - cR) * wink
    return cL, cR


def smile_gate(raw, n, prof=None):
    """입을 벌리면 웃음 점수가 같이 올라가는 것 막기 → (웃음, 옆으로 벌림, 믿는 정도)"""
    if prof and prof.get('smile') and 'cornerY' in raw:
        a, b, _ = mix2(sm_vec(raw, prof['o']), prof['A'], prof['S'])
        st = max(0.0, raw.get('stretch', 0) - prof['o']['stretch'] - max(a, 0) * max(0.0, prof.get('m3st', 0)))
        q = clamp(b, 0, 1.2)
        return clamp((q - 0.14) / 0.76, 0, 1) * 0.8, st, sstep(0.2, 0.6, q)
    base, rs = min(n.get('smile', 0), 0.35), raw.get('smile', 0)
    s0 = clamp((rs - base) / (1 - base), 0, 1)                    # 평소 표정에서 얼마나 더 웃는지
    jo = max(sstep(0.05, 0.25, raw.get('jaw', 0)), sstep(0.015, 0.06, raw.get('mg', 0)))
    if 'cornerY' not in raw or 'cornerY' not in n:
        return s0, raw.get('stretch', 0), 1.0
    lift, wide = sstep(0.015, 0.06, n['cornerY'] - raw['cornerY']), sstep(0.03, 0.12, raw['mouthW'] / n['mouthW'] - 1)
    k = 1 - jo * (1 - max(lift, wide * 0.8))
    return s0 * k, raw.get('stretch', 0) * (1 - jo * (1 - wide)), k


FC_STEPS = [('무표정으로 정면 보기', '눈 뜨고 입 다물기'), ('한쪽 눈만 감기', '한쪽만 감은 채로 그대로'), ('이번엔 반대쪽 눈만 감기', '그대로 유지'),
            ('웃지 말고 "아" 벌리기', '크게 벌린 채로 그대로'), ('입 다물고 활짝 웃기', '그대로 유지')]


class FaceCal:
    """내 얼굴 맞추기: 5단계, 단계마다 1.6초 준비 + 1.4초 재기. 얼굴이 안 보이면 기다림"""
    def __init__(self):
        self.on = False
        self.note, self.bar, self.i = '', 0.0, 0

    def start(self):
        self.on, self.i, self.t, self.buf, self.out, self.last, self.tries, self.note, self.bar = True, 0, 0.0, [], [], None, 0, FC_STEPS[0][1], 0.0

    def stop(self):
        self.on = False

    def step(self, raw, have, dt):
        """→ None(진행 중) / 'next'(다음 단계) / 'retry' / ('done', 기준) / 'fail'"""
        if not self.on:
            return None
        if not have or not raw or 'earL' not in raw:
            self.note = '얼굴이 안 보여요. 화면을 봐 주세요'
            return None
        if self.note.startswith('얼굴이'):
            self.note = FC_STEPS[self.i][1]
        self.t += dt
        self.bar = clamp((self.t - 1.6) / 1.4, 0, 1)
        if self.t > 1.6 and raw is not self.last:
            self.buf.append(raw)
            self.last = raw
        if self.t < 3.0 or len(self.buf) < 5:
            return None
        med = {}
        for k in EKEYS + SKEYS + ('yaw', 'pitch'):
            q = sorted(c.get(k, 0) for c in self.buf)
            med[k] = q[len(q) >> 1]
        self.t, self.buf, self.bar = 0.0, [], 0.0
        ok, o = True, self.out[0] if self.out else None           # 표정이 거의 안 바뀌었으면 한 번 더
        if self.i in (1, 2):
            v = eye_vec(med, o)
            ok = max(v[0], v[1]) > 0.15
            if self.i == 2 and ok:
                w = eye_vec(self.out[1], o)
                ok = (v[0] - v[1]) * (w[0] - w[1]) < 0
        elif self.i == 3:
            ok = med['jaw'] - o['jaw'] > 0.12 or med['mg'] - o['mg'] > 0.03
        elif self.i == 4:
            ok = med['smile'] - o['smile'] > 0.12 or med['mouthW'] / o['mouthW'] > 1.05
        if not ok and self.tries < 2:
            self.tries += 1
            self.note = '아까랑 다른 쪽 눈으로 다시 한 번' if self.i == 2 else '잘 안 보였어요. 조금 더 크게 다시'
            return 'retry'
        self.out.append(med)
        self.tries = 0
        self.i += 1
        if self.i < 5:
            self.note = FC_STEPS[self.i][1]
            return 'next'
        self.on, self.i = False, 4
        f = make_profile(self.out)
        return ('done', f) if f['wink'] or f['smile'] else 'fail'


# ------------------------------------------------------------ 움직임
def hand_soft(T):
    """손목이 갈 수 있는 자리: 얼굴 높이·옆 끝으로 갈수록 덜 따라가서 팔이 늘어나지 않음"""
    if T[1] < 1040:
        T[1] = 1040 - 235 * math.tanh((1040 - T[1]) / 300)
    if T[0] < 470:
        T[0] = 470 - 250 * math.tanh((470 - T[0]) / 330)
    T[0], T[1] = min(T[0], 1010.0), min(T[1], 1640.0)


class Motion:
    def __init__(self, strands, groups):
        self.strands, self.groups = strands, groups
        self.p = rest_params()
        self.rand = random.random
        self.neutral, self.calib, self.prof = None, [], None
        self.idle_gaze, self.next_gaze, self.next_blink, self.blink_t = (0.0, 0.0), 0.0, 2.0, -1.0
        self.track_w = 0.0
        self.eye_v, self.hl = dict(eye_L=0.0, eye_R=0.0), [0.0] * 4
        self.voice = None                                          # (크기, 오, 이, 입술 붙임) 마이크
        self.pad = self.full = False
        self.ip = self.bs = self.arm = self.fl = self.fox_t = self.sp = self.pa = None
        self.va, self.turn_on = 0.0, False
        self.rs = self.tw = None                                   # 추적값 사이 잇기
        self.tn, self.tn2 = [0.0, 0.0], [0.0, 0.0]                  # 고개 돌릴 때 숙임·정수리 늦음
        self.hand_in, self.hand_front = None, 'R'                   # 카메라에서 본 손
        self.hd = {s: dict(u=0.0, pos=None, pose=None, size=1.0, gone=9.0, two=0.0, one=False, fore=None, wait=0.0, last=None, c=None) for s in 'LR'}
        self.bird_next, self.bird_t, self.bird_hops = 3.0, -1.0, 0
        self.near = {}
        for k, L in strands.items():                               # 이웃 가닥끼리 묶이는 정도는 미리
            W = [[0.0 if i == j else math.exp(-((a[0][0] - b[0][0]) ** 2 + (a[0][1] - b[0][1]) ** 2) / STRAND_MIX ** 2) for j, b in enumerate(L)] for i, a in enumerate(L)]
            self.near[k] = [(w, sum(w)) for w in W]

    def recalibrate(self):
        self.neutral, self.calib = None, []

    @staticmethod
    def _spring(s, ax, ay, k, c, dt, n=2):
        h = dt / n
        for _ in range(n):
            s[2] += (k * (ax - s[0]) - c * s[2]) * h
            s[3] += (k * (ay - s[1]) - c * s[3]) * h
            s[0] += s[2] * h
            s[1] += s[3] * h

    @staticmethod
    def _spring1(b, g, k, c, dt, n=3):
        h = dt / n
        for _ in range(n):
            b[1] += (k * (g - b[0]) - c * b[1]) * h
            b[0] += b[1] * h
        return b[0]

    # ---- 가만히 있을 때: 가끔 자세를 바꾸고, 눈이 먼저 움직이고, 고개 돌릴 때 깜빡임
    def _idle(self, have, now, t, dt):
        rnd = lambda a, b: a + self.rand() * (b - a)
        if self.ip is None:
            self.ip = dict(yaw=[0.0] * 3, pitch=[0.0] * 3, head_roll=[0.0] * 3, head_x=[0.0] * 3, next=now + 1.2, at=0.0, pend=None, look=(0.0, 0.0))
        ip = self.ip
        if now > ip['next']:
            r = self.rand()
            sd = -1 if self.rand() < 0.5 else 1
            if r < 0.42:
                pend = [rnd(-0.1, 0.1), rnd(-0.08, 0.1), rnd(-0.03, 0.03), rnd(-4, 4)]
            elif r < 0.78:
                pend = [sd * rnd(0.22, 0.6), rnd(-0.16, 0.2), sd * rnd(-0.02, 0.05), sd * rnd(0, 8)]
            else:
                pend = [sd * rnd(0, 0.16), rnd(-0.05, 0.16), sd * rnd(0.05, 0.12), sd * rnd(2, 9)]
            ip['pend'], ip['look'] = pend, (clamp(pend[0] * 1.5, -0.8, 0.8), clamp(pend[1] * 1.6, -0.4, 0.4))
            ip['at'], ip['next'] = now + 0.16, now + rnd(2.2, 5.6)
            if not have and self.blink_t < 0 and abs(pend[0] - ip['yaw'][0]) > 0.25 and self.rand() < 0.6:
                self.blink_t = now
        if ip['pend'] and now > ip['at']:
            for k, v in zip(('yaw', 'pitch', 'head_roll', 'head_x'), ip['pend']):
                ip[k][2] = v
            ip['pend'] = None
        for k in ('yaw', 'pitch', 'head_roll', 'head_x'):
            a, h = ip[k], dt / 2
            for _ in range(2):
                a[1] += (16 * (a[2] - a[0]) - 6.6 * a[1]) * h
                a[0] += a[1] * h
        if now > self.next_gaze:
            self.idle_gaze = (0.0, 0.0) if self.rand() < 0.55 else (rnd(-0.28, 0.28), rnd(-0.18, 0.14))
            self.next_gaze = now + rnd(0.7, 2.6)
        lk = max(0.0, 1 - max(0.0, now - ip['at']) / 1.6)          # 고개가 다 돌면 눈은 다시 가운데로
        idle = dict.fromkeys(('head_y', 'brow', 'brow_a', 'mouth', 'm_round', 'm_wide', 'm_smile', 'm_frown', 'm_x', 'm_sa', 'm_up', 'm_press'), 0.0)
        idle.update(yaw=ip['yaw'][0] + 0.02 * math.sin(t * 0.6), pitch=ip['pitch'][0] + 0.018 * math.sin(t * 0.47 + 1),
                    head_roll=ip['head_roll'][0] + 0.006 * math.sin(t * 0.4 + 0.5), head_x=ip['head_x'][0] + 1.2 * math.sin(t * 0.33),
                    gaze_x=clamp(ip['look'][0] * lk + self.idle_gaze[0], -0.9, 0.9), gaze_y=clamp(ip['look'][1] * lk + self.idle_gaze[1], -0.5, 0.5))
        if now > self.next_blink and self.blink_t < 0:
            self.blink_t = now
        bo = 1.0
        if self.blink_t >= 0:
            e = now - self.blink_t
            if e < 0.07:
                bo = 1 - e / 0.07
            elif e < 0.13:
                bo = 0.0
            elif e < 0.26:
                bo = (e - 0.13) / 0.13
            else:
                self.blink_t, self.next_blink = -1.0, now + 1.8 + self.rand() * 3.7
                if self.rand() < 0.15:
                    self.next_blink = now + 0.25
        idle['eye_L'] = idle['eye_R'] = bo
        return idle

    # ---- 카메라 값
    def _camera(self, raw, mirror):
        if self.neutral is None:
            self.calib.append(raw)
            if len(self.calib) >= 20:
                self.neutral = {}
                for k in NKEYS:
                    if all(k in c for c in self.calib):
                        a = sorted(c[k] for c in self.calib)
                        self.neutral[k] = a[len(a) >> 1]
        n, sg = self.neutral or raw, 1 if mirror else -1
        r = lambda k: raw.get(k, 0.0)
        wide = 0.3 * sstep(0.15, 0.5, r('wide'))                   # 놀라면 눈 크게
        cL, cR = eye_close(raw, n, self.prof)
        smile, stretch, k = smile_gate(raw, n, self.prof)
        oL, oR = 1 - cL, 1 - cR
        oL, oR = oL + wide * sstep(0.9, 1, oL), oR + wide * sstep(0.9, 1, oR)
        if not mirror:
            oL, oR = oR, oL
        d = lambda key: raw.get(key, 0.0) - n.get(key, 0.0)
        return dict(yaw=clamp(d('yaw') / 0.5, -1.2, 1.2) * sg, pitch=clamp(d('pitch') / 0.16, -1.2, 1.2), head_roll=clamp(d('roll'), -0.3, 0.3) * 0.85 * sg,
                    head_x=clamp(d('cx') * 170, -32, 32) * sg, head_y=clamp(d('cy') * 110, -22, 22),
                    gaze_x=clamp(d('gx') / 0.30, -1, 1) * sg, gaze_y=clamp(d('gy') * 2.2, -1, 1),
                    brow=clamp(d('brow') * 2.2, -0.6, 1), brow_a=clamp(d('bd') * 1.5 - d('bi') * 1.2, -1, 1),
                    mouth=max(sstep(0.04, 0.42, raw['jaw']), sstep(0.012, 0.11, raw['mg'])), eye_L=oL, eye_R=oR,
                    m_smile=sstep(0.15, 0.7, smile), m_frown=sstep(0.15, 0.6, r('frown')), m_x=clamp(r('mx') * 2.2, -1, 1) * sg,
                    m_sa=clamp((sstep(0.1, 0.7, r('smR')) - sstep(0.1, 0.7, r('smL'))) * k, -1, 1) * sg, m_up=sstep(0.1, 0.5, r('up')),
                    m_press=sstep(0.2, 0.7, r('press')) * (1 - sstep(0.1, 0.3, r('jaw'))), m_round=sstep(0.15, 0.5, max(r('funnel'), r('pucker'))),
                    m_wide=sstep(0.25, 0.6, max(smile, stretch * 1.3)))

    # ---- 추적값 사이 잇기: 새 값이 오면 떨림만 거르고, 다음 값이 올 때까지 남은 시간에 고르게 나눠 감 (추적이 1초에 10번이어도 안 끊겨 보임)
    def _smooth(self, raw, cam, now, dt):
        if self.rs is None:
            self.rs = dict(raw=None, t=now, iv=0.05, end=0.0, f={})
        c = self.rs
        if raw is not c['raw'] or self.tw is None:
            gap = now - c['t']
            fresh = self.tw is None or gap > 0.5
            if not fresh and c['raw'] is not None:
                c['iv'] += (min(gap, 0.25) - c['iv']) * (0.35 if gap > c['iv'] else 0.2)
            gap = max(gap, 1e-3)
            for k, (lo, up, _) in CAM_CUT.items():
                o, x = c['f'].get(k), cam[k]
                if fresh or o is None:
                    c['f'][k] = [x, 0.0]
                    continue
                o[1] += ((x - o[0]) / gap - o[1]) * (1 - math.exp(-gap * 14))
                o[0] += (x - o[0]) * (1 - math.exp(-gap * 6.283 * (lo + up * abs(o[1]))))
            c['raw'], c['t'], c['end'] = raw, now, now + min(c['iv'], 0.16) * 1.06
            if fresh:
                self.tw = dict(cam)
        left = c['end'] - now
        slow, fast = min(1.0, dt / max(left, dt, 1e-4)), min(1.0, dt / max(left - max(0.0, c['iv'] - 0.045), dt, 1e-4))
        for k, v in cam.items():
            o = c['f'].get(k)
            if o is not None:
                v = o[0] + o[1] * LEAD * min(c['iv'], 0.16) * (1 - math.exp(-(o[1] / CAM_CUT[k][2]) ** 2))
            self.tw[k] += (v - self.tw[k]) * (fast if k in CAM_FAST else slow)
        return self.tw

    def _hand_sample(self, h, q, T, tg, size, now, dt):
        if h['c'] is None:
            h['c'] = dict(q=None, t=now, iv=0.07, end=0.0, v=[0.0, 0.0], g=None, now=None)
        c = h['c']
        if q is not c['q'] or c['g'] is None:
            gap = max(now - c['t'], 1e-3)
            fresh = c['g'] is None or gap > 0.5
            if fresh:
                c['g'], c['v'] = dict(T=list(T), pose=H3.copy_pose(tg), size=size), [0.0, 0.0]
                if c['now'] is None or h['u'] <= 0:
                    c['now'] = dict(T=list(T), pose=H3.copy_pose(tg), size=size)
            else:
                c['iv'] += (min(gap, 0.25) - c['iv']) * (0.35 if gap > c['iv'] else 0.2)
                g, v = c['g'], c['v']
                a = 1 - math.exp(-gap * 6.283 * (1.5 + 0.011 * math.hypot(*v)))
                for i in (0, 1):
                    v[i] += ((T[i] - g['T'][i]) / gap - v[i]) * (1 - math.exp(-gap * 14))
                    g['T'][i] += (T[i] - g['T'][i]) * a
                H3.filter_pose(g['pose'], tg, gap)
                g['size'] += (size - g['size']) * (1 - math.exp(-gap / 0.3))
            c['q'], c['t'], c['end'] = q, now, now + min(c['iv'], 0.2) * 1.06
        g, n, v = c['g'], c['now'], c['v']
        k = min(1.0, dt / max(c['end'] - now, dt, 1e-4))
        ld = LEAD * min(c['iv'], 0.18) * (1 - math.exp(-(math.hypot(*v) / 120) ** 2))
        for i in (0, 1):
            n['T'][i] += (g['T'][i] + v[i] * ld - n['T'][i]) * k
        n['size'] += (g['size'] - n['size']) * k
        H3.mix_pose(n['pose'], g['pose'], k)
        return n

    def _hands(self, p, now, dt, mirror):
        """손: 보이면 팔이 올라오고, 안 보이면 잠깐 기다렸다 내려감"""
        show = self.hand_in if p['pad'] < 0.01 and not self.pad else None
        top, low = 0.0, lambda d: d if d < 1.5 else 1.5 + (d - 1.5) * 0.66
        for s in 'LR':
            h = self.hd[s]
            q = show.get(s if mirror else ('R' if s == 'L' else 'L')) if show else None
            two = show.get('two') if show else None
            pose = q.get('pose') if q else None
            if q and pose is None and (two or q.get('heart')):
                pose = H3.HEART['two' if two else 'one']
            if q and pose is None and not (h['pose'] and h['u'] > 0):           # 손가락은 못 봤지만 손목이 확실히 보이면 편한 손 모양으로 올림
                h['wait'] += dt
                if h['wait'] > 0.5 and q.get('sure', 0) > 0.85 and q['down'] < 2.3 and q.get('dir'):
                    pose = H3.make_pose('relax', H3.facing(q['dir']))
            else:
                h['wait'] = 0.0
            if q and (pose or (h['pose'] and h['u'] > 0)):
                h['gone'] = 0.0
                T = [HAND_CX - HAND_KX * q['out'], HAND_CY + HAND_KY * low(q['down'])]
                hand_soft(T)
                if pose:
                    tg = h['last'] = pose
                else:                                                # 가려진 손: 손가락은 그대로, 자리와 각도만 몸을 따라감
                    b = h['last'] or h['pose']
                    tg = dict(R=H3.spin_z(b['R'], clamp(q.get('turn', 0.0), -1.2, 1.2)), f=b['f'], th=b['th'])
                hk, ht = HAND_SIZE * 1.12 / 0.9, q.get('heart')
                h['one'] = bool(ht) and not two
                if two:                                              # 손 하트: 모양은 정해 둔 하트로, 자리와 기울기는 카메라대로
                    H = H3.HEART['two']
                    D, yc, ml, sg = -H['tip'][0] * hk, (H['tip'][1] + H['thumb'][1]) / 2 * hk, 1 if mirror else -1, 1 if s == 'R' else -1
                    tl = two['tilt'] * ml
                    c, sn = math.cos(tl), math.sin(tl)
                    X = 864 + HAND_KX * clamp(two['x'] * ml, -1.1, 1.1) + c * D * sg - sn * yc
                    Y = clamp(HAND_CY + HAND_KY * low(two['y']), 560, 1330) + sn * D * sg + c * yc
                    T = [1727 - X if s == 'R' else X, Y]
                    tg = dict(R=H3.spin_z(H['R'], -tl * sg), f=H['f'], th=H['th'])
                elif ht:
                    H = H3.HEART['one']
                    T = [HAND_CX - HAND_KX * ht['out'] + (H['tip'][0] + H['thumb'][0]) / 2 * hk, min(HAND_CY + HAND_KY * low(ht['down']) + (H['tip'][1] + H['thumb'][1]) / 2 * hk, 1500.0)]
                    hand_soft(T)
                    tg = dict(R=H3.spin_z(H['R'], ht['roll']), f=H['f'], th=H['th'])
                h['two'] = clamp(h['two'] + (dt if two else -dt) / 0.2, 0, 1)
                if h['u'] <= 0 or not h['pose']:
                    h.update(pos=list(T), pose=H3.copy_pose(tg), size=q.get('size') or 1.0, fore=None)
                n = self._hand_sample(h, show, T, tg, 1.12 if two or h['one'] else q.get('size') or h['size'], now, dt)
                a = 1 - math.exp(-dt / (0.08 if q.get('held') else 0.045))
                for i in (0, 1):
                    h['pos'][i] += (n['T'][i] - h['pos'][i]) * a
                h['size'] += (n['size'] - h['size']) * a
                if q.get('fore'):
                    v = [q['fore'][0], q['fore'][1], q['foreK'], q['foreC']]
                    if h['fore'] is None:
                        h['fore'] = v
                    else:
                        k = 1 - math.exp(-dt / 0.11)
                        h['fore'] = [x + (y - x) * k for x, y in zip(h['fore'], v)]
                elif h['fore']:
                    h['fore'][3] *= math.exp(-dt / 0.3)
                H3.mix_pose(h['pose'], n['pose'], 1 - math.exp(-dt / 0.04))
            else:
                h['gone'] += dt
            up = h['pose'] and h['gone'] < 0.35 and not self.pad
            h['u'] = clamp(h['u'] + (dt / 0.42 if up else -dt / (0.3 if self.pad else 0.5)), 0, 1)
            top = max(top, h['u'])
        p['hands'], p['handFront'] = self.hd, self.hand_front
        p['handK'] += clamp((1 if top > 0 and (self.hand_in or top > 0.5) else 0) - p['handK'], -dt / 0.7, dt / 0.5)
        if top > 0 and self.pad:
            p['pad'] = 0.0                                           # 손을 다 내린 다음에 패드를 듦

    def update(self, raw, have, now, t, dt, mirror=True):
        p = self.p
        idle = self._idle(have, now, t, dt)
        cam = self._smooth(raw, self._camera(raw, mirror), now, dt) if have else None
        if not have:
            self.tw = None
        self.track_w += ((1 if have else 0) - self.track_w) * (1 - math.exp(-dt / (0.25 if have else 0.8)))
        w = self.track_w
        tgt = {k: v * (1 - w) + cam[k] * w for k, v in idle.items()} if have else dict(idle)
        if have and w > 0.6:
            tgt['eye_L'], tgt['eye_R'] = cam['eye_L'], cam['eye_R']
        tgt['yaw'] = YAW_MAX * math.tanh(tgt['yaw'] / YAW_MAX)      # 끝에서 딱 막히지 않고 서서히 멈춤
        if self.voice is not None:                                  # 마이크: 카메라 입과 목소리 입 중 큰 쪽
            lv, vr, vw, vp = self.voice
            tgt['m_press'] = max(tgt['m_press'], vp)
            if lv > tgt['mouth']:
                tgt['mouth'] = lv * 0.9
                g = sstep(0.05, 0.3, lv)
                tgt['m_round'], tgt['m_wide'] = max(tgt['m_round'], vr * g), max(tgt['m_wide'], vw * g * (1 - vr))
        for k, tau in TAUS.items():
            e = (tgt[k] - p[k]) / CALM[k] if k in CALM else 9.0
            p[k] += (tgt[k] - p[k]) * (1 - math.exp(-dt / (tau * (1 + 1.3 * math.exp(-e * e)))))
        for k in ('eye_L', 'eye_R'):                                # 눈 뜨고 감기: 살짝 튕기는 스프링
            b = [p[k], self.eye_v[k]]
            self._spring1(b, tgt[k], 1400, 42, dt)
            p[k], self.eye_v[k] = clamp(b[0], 0, 1.3), b[1]
        hx, hy = p['gaze_x'] * 11 + p['yaw'] * 6, p['gaze_y'] * 9 + p['pitch'] * 3
        self._spring(self.hl, hx, hy, 140, 9, dt)                   # 눈 반짝임: 눈동자보다 살짝 늦게
        p['hl_x'] = clamp((self.hl[0] - hx) * 0.6, -4, 4) + 0.35 * math.sin(t * 2.7)
        p['hl_y'] = clamp((self.hl[1] - hy) * 0.6, -3, 3) + 0.25 * math.sin(t * 2.1 + 1)
        # 상체: 고개보다 한 박자 늦게 따라오고, 멈출 때 살짝 지나쳤다 돌아옴
        def hv(s):                                                   # 손을 들면 그쪽 어깨가 살짝 올라가고 몸이 손을 따라 조금 움직임
            h = self.hd[s]
            return (sstep(0, 1, h['u']), clamp((564 - h['pos'][0]) / 300, -1, 1), clamp((1040 - h['pos'][1]) / 235, 0, 1)) if h['pos'] and h['u'] > 0 else (0.0, 0.0, 0.0)
        hL, hR = hv('L'), hv('R')
        hx2, hup = hR[0] * hR[1] - hL[0] * hL[1], hL[0] * (0.6 + 0.4 * hL[2]) - hR[0] * (0.6 + 0.4 * hR[2])
        if self.bs is None:
            self.bs = {k: [0.0, 0.0] for k in ('body_x', 'body_roll', 'body_yaw', 'body_pitch', 'hip_x')}
        for k, g, kk, cc in (('body_x', p['head_x'] * 0.85 + p['yaw'] * 8 + hx2 * 5, 95, 13),
                             ('body_roll', p['head_roll'] * 0.30 + p['yaw'] * 0.022 + p['head_x'] * 0.0016 + hup * 0.017, 62, 9.5),
                             ('body_yaw', clamp(p['yaw'] * 0.95 + p['head_x'] * 0.004 + hx2 * 0.07, -0.9, 0.9), 52, 8.8), ('body_pitch', p['pitch'] * 0.55, 60, 10),
                             ('hip_x', -p['head_roll'] * 26 - p['yaw'] * 5 - p['head_x'] * 0.18, 34, 8)):
            p[k] = self._spring1(self.bs[k], g, kk, cc, dt)
        # 돌린 그림으로 바꾸기: 빨리 돌리면 미리·빠르게
        a = yaw_angle(p['yaw'])
        va = 0.0 if self.pa is None or dt <= 0 else clamp((a - self.pa) / dt, -6, 6)
        self.pa = a
        self.va += (va - self.va) * min(1.0, dt * 25)
        side, ahead = 'L' if a < 0 else 'R', abs(a) + ((a > 0) - (a < 0)) * self.va * 0.05
        if p['turnW'] <= 0:
            p['turnS'] = side
        self.turn_on = side == p['turnS'] and ahead > (SWITCH_OFF if self.turn_on else SWITCH_ON)
        p['turnW'] = clamp(p['turnW'] + (dt if self.turn_on else -dt) / 0.42 * (1 + 2.3 * abs(self.va)), 0, 1)      # 천천히 돌리면 천천히 바뀜
        # 바뀌는 동안은 정면 그림과 같은 모양으로 있다가, 다 바뀐 다음에 옆모습으로 서서히 변함
        m = sstep(SWITCH, TKEY, abs(a)) if self.turn_on and p['turnW'] >= 1 else 0.0
        p['turnM'] += (m - p['turnM']) * (1 - math.exp(-dt / (0.03 if m < p['turnM'] else 0.10)))
        # 고개는 살짝 숙이며 아래로 둥글게 돌고, 정수리는 턱보다 조금 늦게 따라옴
        p['dip'] = self._spring1(self.tn, 0.115 * math.tanh(abs(self.va) * 0.55), 170, 21, dt)
        p['drag'] = self._spring1(self.tn2, clamp(-0.050 * self.va, -0.075, 0.075), 120, 13, dt)
        p['full'] += clamp((1 if self.full else 0) - p['full'], -dt / 0.5, dt / 0.5)
        p['pad'] += clamp((1 if self.pad else 0) - p['pad'], -dt / 0.6, dt / 0.6)
        self._hands(p, now, dt, mirror)
        u = (t / 3.9) % 1                                            # 들이쉬기는 빠르게, 내쉬기는 천천히
        p['breath'] = -math.cos(math.pi * u / 0.42) if u < 0.42 else math.cos(math.pi * (u - 0.42) / 0.58)
        self._arms(p, now, t, dt)
        self._hair(p, t, dt)
        sq = 0.0                                                     # 여우가 가끔 살짝 웅크림
        if self.bird_t < 0 and now > self.bird_next:
            self.bird_t, self.bird_hops = now, 2 if self.rand() < 0.35 else 1
            self.rand()
        if self.bird_t >= 0:
            e = now - self.bird_t
            if e < 0.10:
                sq = 0.10 * math.sin(e / 0.10 * math.pi / 2)
            elif e < 0.48:
                sq = -0.07 * math.sin((e - 0.10) / 0.38 * math.pi)
            elif e < 0.66:
                ph = (e - 0.48) / 0.18
                sq = 0.11 * math.sin(ph * math.pi) * (1 - ph * 0.3)
            else:
                self.bird_hops -= 1
                self.bird_t = now if self.bird_hops > 0 else -1.0
                if self.bird_hops <= 0:
                    self.bird_next = now + 3.5 + self.rand() * 5
        p['bird_sq'] = sq

    def _arms(self, p, now, t, dt):
        """팔: 어깨 → 팔꿈치 → 손목 순서로 늦게 따라오는 추. 옷자락·여우도 같이"""
        S = p['body_x'] + p['body_yaw'] * 26 - p['body_roll'] * 520
        if self.arm is None:
            self.arm = [[S, 0.0] for _ in range(4)]
        frm, lag = S, []
        for n, (kk, cc) in enumerate(((46, 5.2), (30, 4.0), (26, 3.2), (40, 4.6))):
            tg = S if n == 3 else frm
            v = self._spring1(self.arm[n], tg, kk, cc, dt)
            lag.append(v - tg)
            if n < 2:
                frm = v
        ro, by, br = p['body_roll'], p['body_yaw'], p['breath']
        q = lambda k, f, h: math.sin(t * f + h) * k

        def mk(g):                                                    # g: 왼팔 +1, 오른팔 -1 (안쪽으로 접는 각도가 +)
            return (clamp(REST_S + g * (lag[0] * 0.0042 + ro * 0.62 + by * 0.02) - 0.010 * br + q(0.004, 0.7, g), -0.02, 0.24),
                    clamp(REST_E + g * (lag[1] * 0.0055 + ro * 0.25) - 0.014 * br + q(0.010, 0.83, 2 + g), 0.0, 0.5),
                    clamp(REST_W + g * lag[2] * 0.0085 + q(0.02, 0.95, 4 + g), -0.35, 0.4))
        p['arm'] = dict(L=mk(1), R=mk(-1))
        p['cloth'] = clamp(lag[3] * 0.55, -13, 13)
        if self.fl is None:
            self.fl, self.fox_t = [0.0, 0.0], now + 2.5
        fx = p['body_x'] + by * 20 - ro * 560
        self._spring1(self.fl, fx, 70, 7, dt)
        p['fox_blink'] = 1 if self.fox_t < now < self.fox_t + 0.14 else 0
        if now > self.fox_t + 0.14:
            self.fox_t = now + (0.16 if self.rand() < 0.2 else 2.4 + self.rand() * 4.5)
        p['fox_lean'] = clamp((self.fl[0] - fx) * 0.006, -0.12, 0.12) + 0.008 * math.sin(t * 0.9)

    def _hair(self, p, t, dt):
        """머리카락 가닥마다 스프링: 머리가 움직이면 시간차로 따라옴"""
        ax, ay = p['head_x'] + p['yaw'] * 30 + p['body_x'], p['head_y'] + p['pitch'] * 9
        if self.sp is None:
            self.sp = {k: [[ax, ay, 0.0, 0.0] for _ in L] for k, L in self.strands.items()}
        offs = {}
        for k, L in self.strands.items():
            back, o = k == 'backhair', []
            for i, (_, _, _, grp) in enumerate(L):
                kk, cc, gain, mx, amp, fq = self.groups[grp]
                vr = ((i * 37 + (5 if back else len(k))) % 10) / 10
                s = self.sp[k][i]
                self._spring(s, ax, ay, kk * (0.7 + 0.6 * vr), cc * (0.85 + 0.3 * (1 - vr)), dt, 3)      # 가닥마다 반동 속도 다르게
                ph = i * 1.7 + (3 if back else len(k))
                dy = clamp((s[1] - ay) * gain * 0.6, -mx, mx)
                if grp in ('ahoge', 'flick'):
                    dy += amp * 0.6 * math.sin(t * fq * 1.3 + ph)
                o.append((clamp((s[0] - ax) * gain, -mx, mx) + amp * math.sin(t * fq + ph), dy))
            r = []
            for i, (ws, sw) in enumerate(self.near[k]):              # 자기 움직임 + 이웃 가닥에 살짝 묶임
                if sw < 1e-6:
                    r.append(o[i])
                    continue
                r.append(tuple(STRAND_OWN * o[i][c] + (1 - STRAND_OWN) * sum(w * q[c] for w, q in zip(ws, o)) / sw for c in (0, 1)))
            offs[k] = r
        p['strands'] = offs
