# zip 파츠: 두상/목/몸 분리본으로 head·body 다시 만들기 + 핀 앞머리
import json, numpy as np, cv2
from PIL import Image
A = 'vtuber/assets'
meta = json.load(open(f'{A}/meta.json'))

def load(p):
    a = np.array(Image.open(p).convert('RGBA'))
    a[870:945, 870:945] = 0
    a[a[..., 3] <= 3] = 0
    return a

def save(name, rgba, pad=2):
    al = rgba[..., 3]; ys, xs = np.nonzero(al > 0)
    x0, x1 = max(xs.min() - pad, 0), min(xs.max() + pad + 1, 1024)
    y0, y1 = max(ys.min() - pad, 0), min(ys.max() + pad + 1, 1024)
    c = rgba[y0:y1, x0:x1].copy(); c[c[..., 3] == 0, :3] = 0
    Image.fromarray(c).save(f'{A}/{name}.png')
    meta['parts'][name] = [int(x0), int(y0), int(x1 - x0), int(y1 - y0)]

def over(dst, src):
    d = dst.astype(np.float32); s = src.astype(np.float32)
    sa, da = s[..., 3:4] / 255, d[..., 3:4] / 255
    oa = sa + da * (1 - sa)
    oc = (s[..., :3] * sa + d[..., :3] * da * (1 - sa)) / np.maximum(oa, 1e-4)
    return np.dstack([oc, oa * 255]).clip(0, 255).astype(np.uint8)

head = load('pack/02a_head_base_only.png')
neck = load('pack/02b_neck_only.png')
body = load('pack/02c_body_purple_sailor_outfit_only.png')
save('head', head)

# 몸 = 몸 + 목, 그리고 목을 머리 밑(턱 위쪽)까지 늘림
b = over(body, neck)
na = neck[..., 3] > 200
cols = np.nonzero(na.any(0))[0]
nx0, nx1 = int(cols.min()), int(cols.max())
patch = np.zeros(na.shape, bool)
for x in range(nx0, nx1 + 1):
    ys = np.nonzero(neck[:, x, 3] > 0)[0]
    if len(ys) == 0:
        continue
    yt = int(ys.min())
    seg = neck[yt:min(yt + 30, 1024), x].astype(np.float32)
    seg = seg[seg[:, 3] > 200]
    if len(seg) == 0:
        continue
    col = seg[np.argmin(seg[:, :3].sum(1))]          # 턱 밑 그림자 색
    for y in range(560, yt + 2):
        if b[y, x, 3] < 255:
            b[y, x] = over(b[y:y + 1, x:x + 1], np.array([[col]], np.uint8))[0, 0] if b[y, x, 3] > 0 else col.astype(np.uint8)
            patch[y, x] = True
blur = cv2.GaussianBlur(b.astype(np.float32), (31, 1), 0)
inner = patch.copy(); inner[:, :nx0 + 3] = False; inner[:, nx1 - 2:] = False
b[inner, :3] = blur[inner, :3].clip(0, 255).astype(np.uint8)
save('body', b)
meta['neck'] = [nx0, nx1]

# 핀 앞머리
save('hair_pin', load('pack/04b_front_side_hair_with_lollipop_pin.png'))
json.dump(meta, open(f'{A}/meta.json', 'w'))
print({k: meta['parts'][k] for k in ('head', 'body', 'hair', 'hair_pin')}, 'neck', nx0, nx1)
