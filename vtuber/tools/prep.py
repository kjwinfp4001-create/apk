# 파츠 정리: 원본 5장 -> 움직이는 파츠 + meta.json
import json, os
import numpy as np, cv2
from PIL import Image

SRC = 'src'
import os as _os
OUT = _os.environ.get('PREP_OUT', 'vtuber/assets')
os.makedirs(OUT, exist_ok=True)
meta = {'canvas': [1024, 1024], 'parts': {}}


def load(n):
    a = np.array(Image.open(f'{SRC}/{n}.png').convert('RGBA'))
    a[870:945, 870:945] = 0          # 오른쪽 아래 구석 반짝이 표시 제거
    a[a[..., 3] <= 3] = 0            # 바깥 잡티(거의 투명) 제거
    return a


def save(name, rgba, pad=2):
    al = rgba[..., 3]
    ys, xs = np.nonzero(al > 0)
    x0, x1 = max(xs.min() - pad, 0), min(xs.max() + pad + 1, rgba.shape[1])
    y0, y1 = max(ys.min() - pad, 0), min(ys.max() + pad + 1, rgba.shape[0])
    crop = rgba[y0:y1, x0:x1].copy()
    crop[crop[..., 3] == 0, :3] = 0
    Image.fromarray(crop).save(f'{OUT}/{name}.png')
    meta['parts'][name] = [int(x0), int(y0), int(x1 - x0), int(y1 - y0)]
    return x0, y0


def hsv_of(a):
    return cv2.cvtColor(np.ascontiguousarray(a[..., :3]), cv2.COLOR_RGB2HSV).astype(int)


# ---------------- 몸 / 머리 분리 ----------------
body = load('body')
al = body[..., 3]
rgb = np.ascontiguousarray(body[..., :3]).copy()
rgb[al < 128] = 0
mask = np.zeros((1026, 1026), np.uint8)
cv2.floodFill(rgb, mask, (512, 400), (0, 0, 0), (8, 8, 8), (8, 8, 8),
              4 | cv2.FLOODFILL_MASK_ONLY | (255 << 8))
face_fill = mask[1:-1, 1:-1] > 0
head = cv2.dilate(face_fill.astype(np.uint8), np.ones((7, 7), np.uint8)) > 0   # 테두리 포함
# 귀
ears = np.zeros_like(head)
ears[480:640, 255:360] = True
ears[480:640, 665:770] = True
ears &= al > 0
head = (head | ears) & (al > 0)
head[745:] = False

head_rgba = body.copy()
head_rgba[~head] = 0
save('head', head_rgba)

body_rgba = body.copy()
body_rgba[head] = 0
# 목을 머리 밑으로 길게 이어 붙이기 (고개 돌릴 때 빈틈 방지)
ref_y = 770
cols = [x for x in range(420, 605) if body[ref_y, x, 3] > 0 and
        abs(int(body[ref_y, x, 0]) - 240) < 40 and body[ref_y, x, 2] > 150]
nx0, nx1 = min(cols), max(cols)
patch = np.zeros(head.shape, bool)
for x in range(nx0 - 2, nx1 + 3):
    # 이 열에서 머리 아래 처음 나오는 목 픽셀
    yf = None
    for y in range(600, 800):
        if not head[y, x] and body[y, x, 3] > 0:
            yf = y; break
    if yf is None:
        continue
    # 턱 밑 그림자 중 가장 어두운 색으로 (갸웃할 때 밝은 띠 안 생기게)
    seg = body[yf + 2:min(yf + 45, 1024), x].astype(np.float32)
    seg = seg[seg[:, 3] > 200]
    if len(seg):
        col = seg[np.argmin(seg[:, :3].sum(1))].copy()
    else:
        col = body[min(yf + 3, 1023), x].astype(np.float32)
    for y in range(560, yf):
        if head[y, x] or body_rgba[y, x, 3] == 0:
            body_rgba[y, x] = col.clip(0, 255).astype(np.uint8)
            patch[y, x] = True
# 열마다 색이 달라 생기는 세로 줄무늬 없애기 (가로로 부드럽게)
blur = cv2.GaussianBlur(body_rgba.astype(np.float32), (31, 1), 0)
inner = patch.copy()
inner[:, :nx0 + 3] = False
inner[:, nx1 - 2:] = False
body_rgba[inner, :3] = blur[inner, :3].clip(0, 255).astype(np.uint8)
save('body', body_rgba)
meta['neck'] = [int(nx0), int(nx1)]

# ---------------- 머리카락 / 머리띠 / 새 ----------------
save('hair', load('hair'))
save('headband', load('headband'))
save('bird', load('bird'))

# ---------------- 얼굴 (눈썹·눈·입) ----------------
face = load('face')
fal = face[..., 3]
H, S, V = [c for c in np.moveaxis(hsv_of(face), -1, 0)]

used = np.zeros(fal.shape, bool)

# 눈썹
brow = np.zeros_like(used)
brow[415:478, 300:730] = True
brow &= fal > 0
b = face.copy(); b[~brow] = 0
save('brows', b)
used |= brow

# 입 선
mouth = np.zeros_like(used)
mouth[645:685, 470:555] = True
mouth &= fal > 0
m = face.copy(); m[~mouth] = 0
mx, my = save('mouth_line', m)
ys, xs = np.nonzero(mouth & (fal > 60))
meta['mouth'] = {'cx': float(xs.mean()), 'cy': float(ys.mean()),
                 'w': float(xs.max() - xs.min()), 'top': int(ys.min())}
used |= mouth


def smooth1d(v, k=7):
    v = np.asarray(v, np.float32)
    pad = np.pad(v, k, mode='edge')
    ker = np.ones(2 * k + 1, np.float32) / (2 * k + 1)
    return np.convolve(pad, ker, mode='same')[k:-k]


eyes_meta = {}
for side, (bx0, bx1) in (('L', (300, 486)), ('R', (540, 726))):
    by0, by1 = 470, 612
    sub = face[by0:by1, bx0:bx1]
    sa = sub[..., 3].astype(int)
    sH, sS, sV = H[by0:by1, bx0:bx1], S[by0:by1, bx0:bx1], V[by0:by1, bx0:bx1]
    bright = (sa > 200) & (sV > 195) & (sS < 80)
    purple = (sa > 200) & (sH >= 120) & (sH <= 152) & (sS > 60)
    irisish = (purple & (sV >= 92)) | bright
    redish = (sa > 120) & ((sH >= 155) | (sH <= 15)) & (sS > 80)
    dark = (sa > 120) & (sV < 90)
    # 큰 흰자 조각 (1차)
    n, lab, st, cen = cv2.connectedComponentsWithStats(bright.astype(np.uint8), 8)
    sclera = np.zeros_like(bright)
    for i in range(1, n):
        if st[i, cv2.CC_STAT_AREA] > 250:
            sclera |= lab == i
    hh, ww = sa.shape
    yy, xx = np.mgrid[0:hh, 0:ww]
    # 홍채 원 맞추기: 행마다 보라색 구간의 양 끝 + 열마다 아래 끝
    pur = purple | (bright & ~sclera)          # 하이라이트 포함
    pts = []
    sc_cols = np.nonzero(sclera.any(0))[0]
    for y in range(hh):
        row = pur[y]
        xs_ = np.nonzero(row)[0]
        if len(xs_) < 20:
            continue
        # 흰자와 맞닿는 끝만
        l, r_ = xs_.min(), xs_.max()
        if l > 0 and sclera[y, max(l - 3, 0):l].any():
            pts.append((l, y))
        if r_ < ww - 1 and sclera[y, r_ + 1:r_ + 4].any():
            pts.append((r_, y))
    for x in range(ww):
        col = np.nonzero(pur[:, x])[0]
        if len(col) and sclera[col.max() + 1:col.max() + 4, x].any():
            pts.append((x, col.max()))
    pts = np.array(pts, float)
    xs_, ys_ = pts[:, 0], pts[:, 1]
    for it in range(3):
        A = np.c_[2 * xs_, 2 * ys_, np.ones_like(xs_)]
        bb = xs_ ** 2 + ys_ ** 2
        (cx, cy, c0), *_ = np.linalg.lstsq(A, bb, rcond=None)
        r = np.sqrt(c0 + cx ** 2 + cy ** 2)
        res = np.abs(np.hypot(xs_ - cx, ys_ - cy) - r)
        keep = res < max(1.5, np.percentile(res, 80))
        xs_, ys_ = xs_[keep], ys_[keep]
    r += 0.5
    dist = np.hypot(xx - cx, yy - cy)
    disk = dist <= r + 0.5
    inner = dist <= r - 2.0
    # 흰자 (2차): 원 안쪽 하이라이트 제외한 밝은 조각 전부
    sclera = np.zeros_like(bright)
    for i in range(1, n):
        comp = lab == i
        if st[i, cv2.CC_STAT_AREA] < 6:
            continue
        if (comp & inner).sum() > 0.5 * comp.sum():
            continue
        sclera |= comp

    # 열마다 위/아래 경계
    tops, bots = {}, {}
    for x in range(ww):
        okI = (disk[:, x] & ((purple[:, x] & (sV[:, x] >= 92)) | bright[:, x]))
        ok = okI | sclera[:, x]
        idx = np.nonzero(ok)[0]
        if len(idx) == 0:
            continue
        t = None
        for y in idx:
            if y + 2 < hh and ok[y + 1] and ok[y + 2]:
                t = y; break
            if not disk[y, x] and sclera[y, x] and (y + 1 < hh and ok[y + 1]):
                t = y; break
        if t is None:
            continue
        bt = t
        for y in range(t, hh):
            if ok[y] or (disk[y, x] and not redish[y, x] and sa[y, x] > 200):
                bt = y
            elif redish[y, x] or sa[y, x] < 100:
                break
        if bt - t >= 1:
            tops[x], bots[x] = t, bt
    xsr = np.array(sorted(tops))
    runs, cur = [], [xsr[0]]
    for x in xsr[1:]:
        if x <= cur[-1] + 2:
            cur.append(x)
        else:
            runs.append(cur); cur = [x]
    runs.append(cur)
    run = max(runs, key=len)
    xl, xr = run[0], run[-1]
    xs_run = np.arange(xl, xr + 1)
    kx = np.array(run)
    T = np.interp(xs_run, kx, [tops[x] for x in run]).astype(np.float32)
    B = np.interp(xs_run, kx, [bots[x] for x in run]).astype(np.float32)
    T = cv2.medianBlur(T.reshape(1, -1).astype(np.uint8), 5).ravel().astype(np.float32)
    B = cv2.medianBlur(B.reshape(1, -1).astype(np.uint8), 5).ravel().astype(np.float32)
    T = smooth1d(T, 1); B = smooth1d(B, 1)
    top = np.full(ww, 1e9, np.float32); bot = np.full(ww, -1e9, np.float32)
    top[xl:xr + 1] = T; bot[xl:xr + 1] = B
    opening = (yy >= np.round(top)[None, :]) & (yy <= np.round(bot)[None, :]) & (sa > 0)

    rgbS = np.ascontiguousarray(sub[..., :3]).copy()
    # 흰자 레이어: 흰자 픽셀만 재료로 홍채 자리 메우기
    known = opening & sclera & ~disk
    inp = cv2.inpaint(rgbS, (~known).astype(np.uint8) * 255, 9, cv2.INPAINT_TELEA)
    openD = cv2.dilate(opening.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0
    white = np.zeros_like(sub)
    keepOrig = opening & ~(cv2.dilate(disk.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0)
    white[..., :3] = np.where(keepOrig[..., None], rgbS, inp)
    white[..., 3] = np.where(openD, 255, 0)

    # 홍채 레이어: 원 전체 (안 보이던 부분은 홍채 색으로 메움)
    vis = disk & opening & (sa > 200) & ~(sclera & ~inner) & ~(bright & ~inner)
    hl = bright & inner
    src_noHL = vis & ~hl
    fillA = cv2.inpaint(rgbS, (~src_noHL).astype(np.uint8) * 255, 9, cv2.INPAINT_TELEA)
    iris = np.zeros_like(sub)
    iris[..., :3] = np.where(vis[..., None], rgbS, fillA)
    edge = np.clip((r + 0.5) - dist, 0, 1)
    iris[..., 3] = (255 * edge).astype(np.uint8)
    iris[~disk] = 0

    # 윗속눈썹 레이어
    mid = np.full(ww, 0, np.float32)
    mid[xl:xr + 1] = (top[xl:xr + 1] + bot[xl:xr + 1]) / 2
    cy_l = (top[xl] + bot[xl]) / 2
    cy_r = (top[xr] + bot[xr]) / 2
    mid[:xl] = cy_l; mid[xr + 1:] = cy_r
    upper = (sa > 0) & ~opening & (yy < mid[None, :])
    n, lab, st, _ = cv2.connectedComponentsWithStats((upper & (sa > 40)).astype(np.uint8), 8)
    big = 1 + np.argmax(st[1:, cv2.CC_STAT_AREA])
    main = lab == big
    mainD = cv2.dilate(main.astype(np.uint8), np.ones((5, 5), np.uint8)) > 0
    upper &= mainD
    lash = np.zeros_like(sub)
    lash[upper] = sub[upper]

    # 감은 눈 이동량
    D = np.zeros(ww, np.float32)
    D[xl:xr + 1] = bot[xl:xr + 1] - top[xl:xr + 1]
    D = smooth1d(D, 3)

    gx0, gy0 = bx0, by0
    for nm, img in (('white', white), ('iris', iris), ('lash', lash)):
        Image.fromarray(img).save(f'{OUT}/eye{side}_{nm}.png')
    eyes_meta[side] = {
        'x': gx0, 'y': gy0, 'w': ww, 'h': hh,
        'top': [float(v) if v < 1e8 else -1 for v in top],
        'bot': [float(v) if v > -1e8 else -1 for v in bot],
        'D': [float(v) for v in D],
        'xl': int(xl), 'xr': int(xr),
        'iris': [float(cx), float(cy), float(r)],
    }
    full_used = np.zeros_like(used)
    full_used[by0:by1, bx0:bx1] = opening | upper
    used |= full_used
    print(side, 'iris', round(cx + bx0, 1), round(cy + by0, 1), round(r, 1), 'x range', xl + bx0, xr + bx0)

meta['eyes'] = eyes_meta
static = face.copy()
static[used] = 0
save('face_static', static)

with open(f'{OUT}/meta.json', 'w') as f:
    json.dump(meta, f)
print(json.dumps(meta['parts']))
