# CI 시험: 그리기 + MediaPipe 얼굴 추적이 실제로 되는지
import os, sys, time, json
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np, cv2
from rig import Rig
from motion import Motion
from tracker import features

here = os.path.dirname(os.path.abspath(__file__))
J = json.load(open(os.path.join(here, 'assets', 'rig.json'), encoding='utf-8'))
rig = Rig(os.path.join(here, 'assets'))
rig.build(720 / 984, True)
mo = Motion(J['STRANDS'], J['STRAND_GROUP'])
mo.full = True


def pic(name, **kw):
    for k in range(40):
        mo.update(None, False, k / 30, k / 30, 1 / 30)
    mo.p.update(kw)
    rig.set_face_scale(mo.p['full'] > 0.5)
    im = rig.render(mo.p, (0, 255, 0)).copy()
    cv2.imwrite('ci_%s.png' % name, cv2.cvtColor(im, cv2.COLOR_RGBA2BGR))
    body = (np.abs(im[..., :3].astype(int) - (0, 255, 0)).sum(2) > 60).mean()
    print('그리기', name, im.shape, '캐릭터 넓이 %.2f' % body)
    assert 0.15 < body < 0.9, (name, body)
    return im


front = pic('front', yaw=0.0, pitch=0.0, head_roll=0.0, turnW=0.0)
turn = pic('right', yaw=0.6, turnW=1.0, turnS='R', mouth=0.7)
pic('left', yaw=-0.6, turnW=1.0, turnS='L', eye_L=0.0)
bust = pic('bust', yaw=0.0, turnW=0.0, turnS='L', full=0.0)
pic('pad', full=1.0, pad=1.0)
assert np.abs(front.astype(int) - turn).mean() > 1 and np.abs(front.astype(int) - bust).mean() > 10
h, w = front.shape[:2]
hair, shirt = front[int(h * .09), w // 2, :3], front[int(h * .56), w // 2, :3]
print('머리색', hair, '옷색', shirt)
assert hair[2] > hair[1] + 15 and shirt.max() < 60, '색이 이상함'
t0 = time.time()
for k in range(40):
    rig.render(mo.p)
print('한 장 %.1f ms' % ((time.time() - t0) / 40 * 1000))

# 내 얼굴 맞추기: 다섯 표정을 차례로 넣어서 끝까지 가는지, 한쪽 눈만 감기는지
from motion import FaceCal, eye_close, smile_gate
face = lambda **k: dict(dict(yaw=0.0, pitch=0.45, roll=0.0, smile=0.05, stretch=0.02, jaw=0.01, mg=0.005, blinkL=0.05, blinkR=0.05, earL=0.3, earR=0.3, cornerY=0.8, mouthW=0.9), **k)
F = [face(), face(earL=.08, blinkL=.6, earR=.27, blinkR=.35), face(earR=.08, blinkR=.6, earL=.27, blinkL=.35), face(jaw=.5, mg=.12, smile=.2, cornerY=.83),
     face(smile=.8, cornerY=.74, mouthW=1.05, stretch=.1)]
c, res = FaceCal(), None
c.start()
for _ in range(1000):
    res = c.step(dict(F[c.i]), True, 1 / 30) or res
    if not c.on:
        break
prof = res[1]
assert prof['wink'] and prof['smile'], prof['bad']
wL, op = eye_close(F[1], F[0], prof), smile_gate(F[3], F[0], prof)
print('왼쪽 윙크', [round(v, 2) for v in wL], '입 벌릴 때 웃음', round(op[0], 2), '웃을 때', round(smile_gate(F[4], F[0], prof)[0], 2))
assert wL[0] > 0.9 and wL[1] < 0.2 and op[0] < 0.1

import extras
mm = extras.Mic(); print('mic module', mm.start(), mm.error[:80]); mm.stop()
try:
    import pyvirtualcam
    print('pyvirtualcam', pyvirtualcam.__version__)
except Exception as e:
    print('pyvirtualcam import fail', e)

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
    rgb = cv2.cvtColor(im, cv2.COLOR_BGR2RGB)
    h, w = rgb.shape[:2]
    r = lm.detect_for_video(mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb), 10)
    print('faces', len(r.face_landmarks))
    if r.face_landmarks:
        P = np.array([((1 - q.x) * w, q.y * h) for q in r.face_landmarks[0]], np.float32)
        bs = {c.category_name: float(c.score) for c in r.face_blendshapes[0]}
        f = features(P, bs, w, h)
        print(json.dumps({k: round(v, 3) for k, v in f.items()}))
        for k in range(30):
            mo.update(f, True, 10 + k / 30, 10 + k / 30, 1 / 30)
        rig.render(mo.p)
print('ci ok')
