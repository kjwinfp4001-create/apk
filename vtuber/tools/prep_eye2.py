# 눈: 흰자를 위로 늘리기(크게 뜨기·위 보기용) + 홍채 하이라이트 따로 떼기
import json, numpy as np, cv2
from PIL import Image
A = 'vtuber/assets'
meta = json.load(open(f'{A}/meta.json'))
UP = 9
for side in 'LR':
    e = meta['eyes'][side]
    W = np.array(Image.open(f'/tmp/prepout/eye{side}_white.png')).astype(np.float32)
    I = np.array(Image.open(f'/tmp/prepout/eye{side}_iris.png')).astype(np.float32)
    top = np.array(e['top'], np.float32); xl, xr = e['xl'], e['xr']
    h, w = W.shape[:2]
    # 흰자 위로 늘리기: 열마다 맨 윗줄 흰자 색을 위로 UP 줄 채움
    for x in range(max(0, xl - 1), min(w, xr + 2)):
        t = int(round(top[min(max(x, xl), xr)]))
        ref = W[min(t + 2, h - 1), x].copy()
        if ref[3] < 200:
            continue
        for y in range(max(0, t - UP), t):
            if W[y, x, 3] < 255:
                W[y, x] = ref
    Image.fromarray(W.clip(0, 255).astype(np.uint8)).save(f'{A}/eye{side}_white.png')
    # 하이라이트: 홍채 안 밝은 점
    cx, cy, r = e['iris']
    yy, xx = np.mgrid[0:h, 0:w]
    inner = (xx - cx) ** 2 + (yy - cy) ** 2 <= (r - 3) ** 2
    hsv = cv2.cvtColor(I[..., :3].clip(0, 255).astype(np.uint8), cv2.COLOR_RGB2HSV).astype(int)
    hl = inner & (I[..., 3] > 200) & (hsv[..., 2] > 215) & (hsv[..., 1] < 90)
    hl = cv2.dilate(hl.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0
    hl &= inner
    H = np.zeros_like(I)
    # 하이라이트 레이어: 밝기 기준 부드러운 알파
    lum = I[..., :3] @ np.array([0.299, 0.587, 0.114], np.float32)
    a = np.clip((lum - 150) / 90, 0, 1) * hl
    H[..., :3] = 255; H[..., 3] = a * 255
    # 홍채에서 하이라이트 지우기 (주변 홍채 색으로 메움)
    m8 = (hl).astype(np.uint8) * 255
    fill = cv2.inpaint(I[..., :3].clip(0, 255).astype(np.uint8), m8, 5, cv2.INPAINT_TELEA).astype(np.float32)
    I2 = I.copy()
    I2[hl, :3] = fill[hl]
    Image.fromarray(I2.clip(0, 255).astype(np.uint8)).save(f'{A}/eye{side}_iris.png')
    Image.fromarray(H.clip(0, 255).astype(np.uint8)).save(f'{A}/eye{side}_hl.png')
    print(side, 'highlight px', int(hl.sum()))
meta['eye_up'] = UP
json.dump(meta, open(f'{A}/meta.json', 'w'))
