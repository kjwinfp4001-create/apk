# 밑머리: 가닥이 벌어져도 빈틈이 안 보이게, 머리 덩어리 안쪽을 그늘색 머리로 채운 레이어
import json, sys, numpy as np, cv2
A = sys.argv[1]
meta = json.load(open(f'{A}/meta.json'))
P = meta['parts']
def full(n):
    im = cv2.imread(f'{A}/{n}.png', cv2.IMREAD_UNCHANGED).astype(np.float32)
    f = np.zeros((1024, 1024, 4), np.float32); x, y, w, h = P[n]; f[y:y + h, x:x + w] = im; return f
hr, bh, hd = full('hair'), full('backhair'), full('head')
a = np.maximum(hr[..., 3], bh[..., 3]) / 255
cover = np.maximum(a, hd[..., 3] / 255)                     # 가만히 있을 때 덮인 곳
m = (a > 0.5).astype(np.uint8)
# 구멍 메우기 (얼굴 자리 포함) -> 얇은 끝 가닥 빼고 덩어리만
ff = m.copy(); cv2.floodFill(ff, None, (0, 0), 1); m = m | (1 - ff)
# 위쪽: 덩어리만 (더듬이·뻗친 가닥은 빼기)
mu = cv2.morphologyEx(m, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (25, 25)))
mu = cv2.erode(mu, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (7, 7))) & (cover > 0.9)
# 아래쪽(옆머리·뒷머리 끝): 가닥 모양 그대로 + 얼굴과 머리 사이 좁은 틈까지
hd_a = (hd[..., 3] > 128).astype(np.uint8)
ml = ((a > 0.5).astype(np.uint8) | hd_a)
ml = cv2.morphologyEx(ml, cv2.MORPH_CLOSE, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (15, 15)))
Y = np.arange(1024)[:, None]
ml = cv2.erode(ml, np.ones((5, 5), np.uint8))
# 턱 쪽(머리는 턱이 줄고 입 벌리면 내려가서)은 얼굴 자리 빼기
ml = ml & (1 - (cv2.dilate(hd_a, np.ones((5, 5), np.uint8)) * (Y >= 540)).astype(np.uint8))
ml = ml & (1 - cv2.erode(hd_a, np.ones((15, 15), np.uint8)))
m = np.where(Y < 360, mu > 0, (mu > 0) | (ml > 0))
ma = cv2.GaussianBlur(m.astype(np.float32), (0, 0), 1.5)
# 색: 머리카락 색을 넓게 번지게 한 뒤 그늘색으로
pm = np.zeros((1024, 1024, 3), np.float32); wa = np.zeros((1024, 1024), np.float32)
for L in (bh, hr):
    al = L[..., 3] / 255
    pm += L[..., :3] * al[..., None]; wa += al
num = cv2.GaussianBlur(pm, (0, 0), 14); den = cv2.GaussianBlur(wa, (0, 0), 14)[..., None]
col = num / np.maximum(den, 1e-3)
# 결(세로 줄무늬) 살짝
tex = cv2.GaussianBlur(np.random.default_rng(1).normal(0, 1, (1024, 1024)).astype(np.float32), (0, 0), sigmaX=1.5, sigmaY=12)
col = col * (0.72 + 0.05 * np.clip(tex, -2, 2)[..., None])
out = np.zeros((1024, 1024, 4), np.float32); out[..., :3] = col; out[..., 3] = ma * 255
ys, xs = np.where(ma > 0.01)
x0, y0, x1, y1 = xs.min(), ys.min(), xs.max() + 1, ys.max() + 1
cv2.imwrite(f'{A}/hair_under.png', np.clip(out[y0:y1, x0:x1], 0, 255).astype(np.uint8))
meta['parts']['hair_under'] = [int(x0), int(y0), int(x1 - x0), int(y1 - y0)]
json.dump(meta, open(f'{A}/meta.json', 'w'))
print('hair_under', meta['parts']['hair_under'])
vis = np.full((1024, 1024, 3), (0, 255, 0), np.float32); al = out[..., 3:4] / 255
vis = vis * (1 - al) + out[..., :3] * al
cv2.imwrite('/tmp/under.jpg', vis[60:760, 150:900].astype(np.uint8))
# 머리(살) 레이어의 정수리 쪽(앞머리에 늘 덮이는 곳)을 그늘 머리색으로: 고개를 숙여 머리띠와 머리 사이가 벌어져도 살이 안 비치게
import os
src = f'{A}/head_orig.png' if os.path.exists(f'{A}/head_orig.png') else None
if src is None:
    import shutil; shutil.copy(f'{A}/head.png', f'{A}/head_orig.png'); src = f'{A}/head_orig.png'
H0 = cv2.imread(src, cv2.IMREAD_UNCHANGED).astype(np.float32)
x, y, w, h = P['head']
hairA = (hr[..., 3] / 255)[y:y + h, x:x + w]
yy = np.arange(y, y + h)[:, None].astype(np.float32)
k = np.clip((345 - yy) / 40, 0, 1) * np.clip((hairA - 0.6) / 0.3, 0, 1)
k = cv2.GaussianBlur(k.astype(np.float32), (0, 0), 3)
H1 = H0.copy()
H1[..., :3] = H0[..., :3] * (1 - k[..., None]) + col[y:y + h, x:x + w] * k[..., None]
cv2.imwrite(f'{A}/head.png', np.clip(H1, 0, 255).astype(np.uint8))
