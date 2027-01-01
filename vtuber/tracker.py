# 카메라 얼굴 추적 (MediaPipe Face Landmarker) - 별도 스레드
import math, os, sys, threading, time
import numpy as np
import cv2


def _dist(a, b):
    return float(math.hypot(a[0] - b[0], a[1] - b[1]))


def features(P, bs, w, h):
    """P: (478,2) 픽셀 좌표(좌우 뒤집은 거울 좌표), bs: 뒤집지 않은 화면에서 잰 표정 점수. 웹판 features 와 같은 계산"""
    b = lambda k: float(bs.get(k, 0.0))
    left, right = (P[234], P[454]) if P[234][0] < P[454][0] else (P[454], P[234])
    fw, midx, nose = max(right[0] - left[0], 1.0), (left[0] + right[0]) / 2, P[1]
    eL, eR = (P[33], P[263]) if P[33][0] < P[263][0] else (P[263], P[33])
    eye_y, chin, top = (eL[1] + eR[1]) / 2, P[152], P[10]
    eyes = []
    for c1, c2, u, d in ((33, 133, 159, 145), (263, 362, 386, 374)):
        ew = max(_dist(P[c1], P[c2]), 1e-3)
        cen = ((P[c1][0] + P[c2][0]) / 2, (P[c1][1] + P[c2][1]) / 2)
        ir = P[468] if _dist(P[468], cen) < _dist(P[473], cen) else P[473]
        eyes.append((cen[0], _dist(P[u], P[d]) / ew, (ir[0] - cen[0]) / (ew / 2), b('eyeBlinkRight' if c1 == 33 else 'eyeBlinkLeft')))   # 33번 = 사람의 오른쪽 눈
    eyes.sort(key=lambda e: e[0])                    # 화면 왼쪽 눈 먼저
    # 입꼬리 높이·입 너비 (얼굴 기울기 빼고, 두 눈 사이 거리로 나눔): 진짜 웃음인지 그냥 벌린 건지 가르는 데 씀
    ed = max(_dist(eL, eR), 1e-3)
    ux, uy = (eR[0] - eL[0]) / ed, (eR[1] - eL[1]) / ed
    down = lambda q: (-(q[0] - nose[0]) * uy + (q[1] - nose[1]) * ux) / ed
    out = dict(yaw=(nose[0] - midx) / (fw / 2), pitch=(nose[1] - eye_y) / max(chin[1] - eye_y, 1.0), roll=math.atan2(eR[1] - eL[1], eR[0] - eL[0]),
               cx=midx / w - 0.5, cy=((top[1] + chin[1]) / 2) / h - 0.5,
               blinkL=eyes[0][3], blinkR=eyes[1][3], earL=eyes[0][1], earR=eyes[1][1],
               cornerY=(down(P[61]) + down(P[291])) / 2, mouthW=_dist(P[61], P[291]) / ed, gx=(eyes[0][2] + eyes[1][2]) / 2,
               gy=(b('eyeLookDownLeft') + b('eyeLookDownRight')) / 2 - (b('eyeLookUpLeft') + b('eyeLookUpRight')) / 2,
               jaw=b('jawOpen'), mg=_dist(P[13], P[14]) / max(_dist(P[10], P[152]), 1.0),
               smile=(b('mouthSmileLeft') + b('mouthSmileRight')) / 2, funnel=b('mouthFunnel'), pucker=b('mouthPucker'),
               stretch=(b('mouthStretchLeft') + b('mouthStretchRight')) / 2, frown=(b('mouthFrownLeft') + b('mouthFrownRight')) / 2,
               mx=b('mouthRight') - b('mouthLeft'), smL=b('mouthSmileLeft'), smR=b('mouthSmileRight'),
               up=(b('mouthUpperUpLeft') + b('mouthUpperUpRight')) / 2,
               press=max(b('mouthClose'), (b('mouthPressLeft') + b('mouthPressRight')) / 2), wide=(b('eyeWideLeft') + b('eyeWideRight')) / 2,
               bd=(b('browDownLeft') + b('browDownRight')) / 2, bi=b('browInnerUp'),
               brow=b('browInnerUp') * 0.6 + (b('browOuterUpLeft') + b('browOuterUpRight')) / 2 * 0.4 - (b('browDownLeft') + b('browDownRight')) / 2 * 0.6)
    return {k: float(v) for k, v in out.items()}


class _ImageCam:
    """시험용: 사진 한 장을 카메라처럼 (좌우로 조금씩 움직여 줌)"""
    def __init__(self, path):
        self.img = cv2.imread(path)
        self.t0 = time.time()

    def isOpened(self):
        return self.img is not None

    def read(self):
        time.sleep(0.033)
        if self.img is None:
            return False, None
        t = time.time() - self.t0
        h, w = self.img.shape[:2]
        M = cv2.getRotationMatrix2D((w / 2, h / 2), 8 * math.sin(t * 1.5), 1.0)
        M[0, 2] += 0.06 * w * math.sin(t * 0.9)
        return True, cv2.warpAffine(self.img, M, (w, h), borderMode=cv2.BORDER_REPLICATE)

    def release(self):
        pass


class Tracker(threading.Thread):
    def __init__(self, model_path, cam_index=0, hands=None):
        super().__init__(daemon=True)
        self.hands = hands               # 손 스레드 (같은 카메라 그림을 나눠 줌)
        self.model_path = model_path
        self.cam_index = cam_index
        self.enabled = True
        self.running = True
        self.lock = threading.Lock()
        self.latest = None
        self.latest_t = 0.0
        self.status = 'loading'          # loading / nocam / noface / ok / off / error
        self.error = ''
        self.fps = 0.0
        self._reopen = False
        self.trying = ''
        self.tried = []
        self.cam_name = ''
        self.dark = False
        self.dark_since = None
        self.skip = set()

    def set_camera(self, idx):
        self.skip.discard(idx)
        self.cam_index = idx
        self._reopen = True

    def get(self):
        with self.lock:
            return self.latest, self.latest_t

    def _try(self, idx, backend, set_res):
        try:
            cap = cv2.VideoCapture(idx, backend)
        except Exception:
            return None
        if cap is None or not cap.isOpened():
            try:
                cap.release()
            except Exception:
                pass
            return 'closed'
        if set_res:
            cap.set(cv2.CAP_PROP_FRAME_WIDTH, 640)
            cap.set(cv2.CAP_PROP_FRAME_HEIGHT, 480)
        # 켜진 직후엔 몇 장 비어 나오는 카메라가 많아서 잠깐 기다림
        t = time.time()
        while time.time() - t < 3.0 and self.running and not self._reopen:
            ok, fr = cap.read()
            if ok and fr is not None and fr.size > 0:
                return cap
            time.sleep(0.05)
        cap.release()
        return None

    def _open(self):
        test = os.environ.get('VTUBER_TESTIMG')
        if test:
            return _ImageCam(test)
        if sys.platform == 'win32':
            backs = [('DSHOW', cv2.CAP_DSHOW), ('MSMF', cv2.CAP_MSMF), ('ANY', cv2.CAP_ANY)]
        else:
            backs = [('ANY', cv2.CAP_ANY)]
        order = [self.cam_index] + [i for i in range(5) if i != self.cam_index]
        order = [i for i in order if i not in self.skip] + [i for i in order if i in self.skip]
        self.tried = []
        for idx in order:
            for name, b in backs:
                for set_res in (True, False):
                    if not self.running or self._reopen:
                        return None
                    self.status = 'opening'
                    self.trying = '%d번 %s' % (idx, name)
                    cap = self._try(idx, b, set_res)
                    if cap == 'closed':
                        self.tried.append(self.trying)
                        break
                    if cap is not None:
                        self.cam_index = idx
                        self.cam_name = '%d번' % idx
                        return cap
                    self.tried.append(self.trying)
                    if not set_res:
                        break
        return None

    def run(self):
        if sys.platform == 'win32':
            try:
                import ctypes
                ctypes.windll.ole32.CoInitializeEx(None, 0)
            except Exception:
                pass
        try:
            import mediapipe as mp
            from mediapipe.tasks.python import vision
            from mediapipe.tasks.python.core.base_options import BaseOptions
            with open(self.model_path, 'rb') as f:
                buf = f.read()
            opts = vision.FaceLandmarkerOptions(
                base_options=BaseOptions(model_asset_buffer=buf),
                running_mode=vision.RunningMode.VIDEO, num_faces=1,
                min_face_detection_confidence=0.5, min_face_presence_confidence=0.5,
                min_tracking_confidence=0.5, output_face_blendshapes=True)
            lm = vision.FaceLandmarker.create_from_options(opts)
        except Exception as e:
            self.status = 'error'
            self.error = repr(e)
            return
        cap = None
        t0 = time.time()
        last_ts = -1
        fails = 0
        n, tf = 0, time.time()
        while self.running:
            if not self.enabled:
                if cap is not None:
                    cap.release(); cap = None
                self.status = 'off'
                time.sleep(0.2)
                continue
            if self._reopen and cap is not None:
                cap.release(); cap = None
            self._reopen = False
            if cap is None:
                cap = self._open()
                if cap is None:
                    if self._reopen:
                        continue
                    self.status = 'nocam'
                    for _ in range(30):
                        if not self.running or self._reopen:
                            break
                        time.sleep(0.1)
                    continue
                fails = 0
            ok, frame = cap.read()
            if not ok or frame is None:
                fails += 1
                if fails > 30:
                    cap.release(); cap = None
                time.sleep(0.02)
                continue
            fails = 0
            self.dark = float(frame[::8, ::8].mean()) < 8.0
            if self.dark:
                if self.dark_since is None:
                    self.dark_since = time.time()
                elif time.time() - self.dark_since > 4.0 and self.cam_index not in self.skip:
                    # 까만 화면만 나오는 카메라(가상 카메라 등)면 다른 카메라 찾아보기
                    self.skip.add(self.cam_index)
                    self.dark_since = None
                    cap.release(); cap = None
                    continue
            else:
                self.dark_since = None
            h, w = frame.shape[:2]
            rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
            if self.hands is not None:
                self.hands.push(rgb)
            img = mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb)
            ts = int((time.time() - t0) * 1000)
            if ts <= last_ts:
                ts = last_ts + 1
            last_ts = ts
            try:
                res = lm.detect_for_video(img, ts)
            except Exception as e:
                self.error = repr(e)
                time.sleep(0.05)
                continue
            n += 1
            if time.time() - tf > 1.0:
                self.fps = n / (time.time() - tf)
                n, tf = 0, time.time()
            if res.face_landmarks:
                P = np.array([((1 - q.x) * w, q.y * h) for q in res.face_landmarks[0]], np.float32)      # 거울로 뒤집기
                bs = {}
                if res.face_blendshapes:
                    bs = {c.category_name: float(c.score) for c in res.face_blendshapes[0]}
                if len(P) >= 478:
                    if self.hands is not None:
                        self.hands.face.update(P, w, time.time())
                    f = features(P, bs, w, h)
                    with self.lock:
                        self.latest = f
                        self.latest_t = time.time()
                    self.status = 'ok'
            else:
                self.status = 'dark' if self.dark else 'noface'
        if cap is not None:
            cap.release()
        try:
            lm.close()
        except Exception:
            pass
