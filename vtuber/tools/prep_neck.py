# 목을 따로 떼어 휘어지게: body(목 자리는 부드러운 살색으로 채움) / neck / collar(목 앞 옷깃)
import json, numpy as np, cv2
from PIL import Image
A = 'vtuber/assets'
meta = json.load(open(f'{A}/meta.json'))
x, y, w, h = meta['parts']['body']
src = 'pack/body_full.png'                          # 목 떼기 전 몸 (원본)
B = np.zeros((1024, 1024, 4), np.uint8); B[y:y + h, x:x + w] = np.array(Image.open(src))
nx0, nx1 = meta['neck']
Bf = B.astype(np.int32)
R, G, Bl, Al = Bf[..., 0], Bf[..., 1], Bf[..., 2], Bf[..., 3]
yy, xx = np.mgrid[0:1024, 0:1024]
purple = (Bl > R + 10) | ((Bl > 100) & (R < 150))
white = (R > 243) & (G > 243) & (Bl > 243)
region = (xx >= nx0 - 4) & (xx <= nx1 + 5) & (yy >= 555) & (yy <= 800) & (Al > 0)
from scipy import ndimage as ndi
purple_d = ndi.binary_dilation(purple, iterations=2)
neck = region & ~purple_d & ~white
collar = (xx >= nx0 - 50) & (xx <= nx1 + 50) & (yy >= 735) & (yy <= 830) & (Al > 0) & (purple | white)

def save(name, rgba, pad=2):
    al = rgba[..., 3]; ys, xs = np.nonzero(al > 0)
    x0, x1 = max(xs.min() - pad, 0), min(xs.max() + pad + 1, 1024)
    y0, y1 = max(ys.min() - pad, 0), min(ys.max() + pad + 1, 1024)
    c = rgba[y0:y1, x0:x1].copy(); c[c[..., 3] == 0, :3] = 0
    Image.fromarray(c).save(f'{A}/{name}.png')
    meta['parts'][name] = [int(x0), int(y0), int(x1 - x0), int(y1 - y0)]

N = B.copy(); N[~neck] = 0
C = B.copy(); C[~collar] = 0
# 몸: 목 자리를 흐린 살색으로 (목이 움직여도 뒤가 안 비게)
body = B.copy()
rowc = np.zeros((1024, 3), np.float32); have = np.zeros(1024, bool)
for r in range(555, 801):
    px = B[r][neck[r]]
    px = px[px[:, 3] > 200]
    if len(px) > 10:
        rowc[r] = np.median(px[:, :3], axis=0); have[r] = True
rs = np.nonzero(have)[0]
for c in range(3):
    rowc[:, c] = np.interp(np.arange(1024), rs, rowc[rs, c])
rowc = cv2.GaussianBlur(rowc.reshape(1024, 1, 3), (1, 0), sigmaX=0.1, sigmaY=8).reshape(1024, 3)
body[neck, :3] = (rowc[yy[neck]] * 0.97).clip(0, 255).astype(np.uint8)
body[neck, 3] = 255
body[neck & (yy < 768)] = 0           # 목 자리는 비움 (옷깃 근처 아래 줄은 남겨 두어 관절 이음새 안 보이게)
save('body', body); save('neck', N); save('collar', C)
json.dump(meta, open(f'{A}/meta.json', 'w'))
print({k: meta['parts'][k] for k in ('body', 'neck', 'collar')}, int(neck.sum()), int(collar.sum()))
im = Image.new('RGBA', (1024, 1024), (0, 180, 0, 255))
for n in ('body',):
    im.alpha_composite(Image.fromarray(body))
o = Image.new('RGB', (690, 340))
o.paste(im.convert('RGB').crop((400, 540, 630, 880)), (0, 0))
z = Image.new('RGBA', (1024, 1024), (0, 180, 0, 255)); z.alpha_composite(Image.fromarray(N)); o.paste(z.convert('RGB').crop((400, 540, 630, 880)), (230, 0))
z = Image.new('RGBA', (1024, 1024), (0, 180, 0, 255)); z.alpha_composite(Image.fromarray(C)); o.paste(z.convert('RGB').crop((400, 540, 630, 880)), (460, 0))
o.save('/tmp/necksplit.png')
