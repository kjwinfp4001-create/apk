# CI 시험: 그리기 + MediaPipe 얼굴 추적이 실제로 되는지
import os, sys, time, json
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np, cv2
from rig import Rig, rest_params
from tracker import features

here = os.path.dirname(os.path.abspath(__file__))
rig = Rig(os.path.join(here, 'assets')); rig.build(0.7)
L = rig.render(rest_params(), 0.0)
assert len(L) == 6, len(L)
print('render ok', [l[0].shape for l in L])

import mediapipe as mp
from mediapipe.tasks.python import vision
from mediapipe.tasks.python.core.base_options import BaseOptions
buf = open(os.path.join(here, 'face_landmarker.task'), 'rb').read()
opts = vision.FaceLandmarkerOptions(base_options=BaseOptions(model_asset_buffer=buf),
                                    running_mode=vision.RunningMode.VIDEO, num_faces=1,
                                    output_face_blendshapes=True)
lm = vision.FaceLandmarker.create_from_options(opts)
blank = np.zeros((480, 640, 3), np.uint8)
r = lm.detect_for_video(mp.Image(image_format=mp.ImageFormat.SRGB, data=blank), 1)
print('blank faces', len(r.face_landmarks))
img_path = os.environ.get('VTUBER_TESTIMG')
if img_path and os.path.exists(img_path):
    im = cv2.imread(img_path)
    for flip in (0, 1):
        fr = cv2.flip(im, 1) if flip else im
        rgb = cv2.cvtColor(fr, cv2.COLOR_BGR2RGB)
        r = lm.detect_for_video(mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb), 10 + flip * 10)
        print('faces', len(r.face_landmarks))
        if r.face_landmarks:
            h, w = rgb.shape[:2]
            P = np.array([(q.x * w, q.y * h) for q in r.face_landmarks[0]], np.float32)
            bs = {c.category_name: float(c.score) for c in r.face_blendshapes[0]}
            print('flip', flip, json.dumps({k: round(v, 3) for k, v in features(P, bs, w, h).items()}))
            print('blendshape names sample', sorted(bs)[:6])
print('ci ok')
