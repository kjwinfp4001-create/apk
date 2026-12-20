# 카메라 얼굴 추적 (MediaPipe Face Landmarker) - 별도 스레드
import math, os, sys, threading, time
import numpy as np
import cv2


def _dist(a, b):
    return float(math.hypot(a[0] - b[0], a[1] - b[1]))


def features(P, bs, w, h):
    """P: (478,2) 픽셀 좌표(좌우 뒤집은 화면 = 거울), bs: 블렌드쉐입 dict"""
    a, b = P[234], P[454]
    left, right = (a, b) if a[0] < b[0] else (b, a)
    fw = max(right[0] - left[0], 1.0)
    midx = (left[0] + right[0]) / 2
    nose = P[1]
    yaw = (nose[0] - midx) / (fw / 2)
    e1, e2 = P[33], P[263]
    eL, eR = (e1, e2) if e1[0] < e2[0] else (e2, e1)
    eye_y = (eL[1] + eR[1]) / 2
    chin, top = P[152], P[10]
    pitch = (nose[1] - eye_y) / max(chin[1] - eye_y, 1.0)
    roll = math.atan2(eR[1] - eL[1], eR[0] - eL[0])
    cx = midx / w - 0.5
    cy = ((top[1] + chin[1]) / 2) / h - 0.5
    eyes = []
    for c1, c2, u, d in ((33, 133, 159, 145), (263, 362, 386, 374)):
        C1, C2 = P[c1], P[c2]
        ew = max(_dist(C1, C2), 1e-3)
        ear = _dist(P[u], P[d]) / ew
        cen = ((C1[0] + C2[0]) / 2, (C1[1] + C2[1]) / 2)
        ir = P[468] if _dist(P[468], cen) < _dist(P[473], cen) else P[473]
        gx = (ir[0] - cen[0]) / (ew / 2)
        eyes.append((cen[0], ear, gx))
    eyes.sort(key=lambda e: e[0])                    # 화면 왼쪽 눈 먼저
    b1, b2 = bs.get('eyeBlinkLeft', 0.0), bs.get('eyeBlinkRight', 0.0)
    lo, hi = min(b1, b2), max(b1, b2)
    if hi - lo < 0.25:
        bL = bR = (b1 + b2) / 2
    elif eyes[0][1] < eyes[1][1]:                   # 더 많이 감은 눈 = 눈 높이 작은 쪽
        bL, bR = hi, lo
    else:
        bL, bR = lo, hi
    gx = (eyes[0][2] + eyes[1][2]) / 2
    gy = (bs.get('eyeLookDownLeft', 0) + bs.get('eyeLookDownRight', 0)) / 2 - \
         (bs.get('eyeLookUpLeft', 0) + bs.get('eyeLookUpRight', 0)) / 2
    mg = _dist(P[13], P[14]) / max(_dist(P[10], P[152]), 1.0)
    brow = bs.get('browInnerUp', 0) * 0.6 + \
        (bs.get('browOuterUpLeft', 0) + bs.get('browOuterUpRight', 0)) / 2 * 0.4 - \
        (bs.get('browDownLeft', 0) + bs.get('browDownRight', 0)) / 2 * 0.6
    out = dict(yaw=yaw, pitch=pitch, roll=roll, cx=cx, cy=cy, blinkL=bL, blinkR=bR,
               gx=gx, gy=gy, jaw=bs.get('jawOpen', 0.0), mg=mg, brow=brow,
               smile=(bs.get('mouthSmileLeft', 0) + bs.get('mouthSmileRight', 0)) / 2,
               funnel=bs.get('mouthFunnel', 0.0), pucker=bs.get('mouthPucker', 0.0),
               stretch=(bs.get('mouthStretchLeft', 0) + bs.get('mouthStretchRight', 0)) / 2,
               frown=(bs.get('mouthFrownLeft', 0) + bs.get('mouthFrownRight', 0)) / 2,
               mx=bs.get('mouthRight', 0) - bs.get('mouthLeft', 0),
               smL=bs.get('mouthSmileLeft', 0), smR=bs.get('mouthSmileRight', 0),
               up=(bs.get('mouthUpperUpLeft', 0) + bs.get('mouthUpperUpRight', 0)) / 2,
               press=max(bs.get('mouthClose', 0), (bs.get('mouthPressLeft', 0) + bs.get('mouthPressRight', 0)) / 2),
               wide=(bs.get('eyeWideLeft', 0) + bs.get('eyeWideRight', 0)) / 2)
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
    def __init__(self, model_path, cam_index=0):
        super().__init__(daemon=True)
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
            frame = cv2.flip(frame, 1)
            h, w = frame.shape[:2]
            rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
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
                P = np.array([(q.x * w, q.y * h) for q in res.face_landmarks[0]], np.float32)
                bs = {}
                if res.face_blendshapes:
                    bs = {c.category_name: float(c.score) for c in res.face_blendshapes[0]}
                if len(P) >= 478:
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
