"""시험용 사진 묶음 만들기: 윈도우식 한글 이름 ZIP + 카메라 대신 넣을 장면들 (저장소엔 안 올림)"""
import io, os, zipfile, urllib.request
from PIL import Image, ImageEnhance, ImageOps
U = 'https://raw.githubusercontent.com/CMU-Perceptual-Computing-Lab/openpose/master/examples/media/COCO_val2014_000000000%d.jpg'
P = {294: '옆으로 팔', 395: '전화', 415: '숙이기', 474: '공 받기', 564: '뛰기', 589: '던지기', 428: None}
O = 'posematch/src/androidTest/assets'; os.makedirs(O, exist_ok=True)
im = {k: Image.open(io.BytesIO(urllib.request.urlopen(U % k, timeout=60).read())).convert('RGB') for k in P}
def jpg(i, **k): b = io.BytesIO(); i.save(b, 'JPEG', quality=92, **k); return b.getvalue()
class Cp949(zipfile.ZipInfo):  # 윈도우 탐색기가 만드는 방식
    def _encodeFilenameFlags(self): return self.filename.encode('cp949'), self.flag_bits & ~0x800
def add(z, n, d): i = Cp949(n); i.compress_type = zipfile.ZIP_DEFLATED; z.writestr(i, d)
with zipfile.ZipFile(f'{O}/photos.zip', 'w') as z:
    for k, n in P.items():
        if not n: continue
        if k == 564: # 옆으로 누운 채 저장되고 방향 정보만 있는 폰 사진
            e = Image.Exif(); e[0x0112] = 6; add(z, f'포즈/{n}.jpg', jpg(im[k].transpose(Image.Transpose.ROTATE_90), exif=e))
        else: add(z, f'포즈/{n}.jpg', jpg(im[k]))
    add(z, '포즈/하늘.png', (lambda b: (Image.linear_gradient('L').convert('RGB').resize((600, 400)).save(b, 'PNG'), b.getvalue())[1])(io.BytesIO()))
    add(z, '포즈/깨짐.jpg', b'\xff\xd8 not a photo'); add(z, '__MACOSX/포즈/._공 받기.jpg', b'x'); add(z, '메모.txt', b'hi')
open(f'{O}/broken.zip', 'wb').write(b'PK\x03\x04 nope')
def frame(i): return ImageOps.pad(i, (480, 640), color=(120, 120, 120)) # 폰 카메라와 같은 3:4
def small(i): w, h = i.size; c = Image.new('RGB', (w * 3 // 2, h * 3 // 2), (110, 120, 110)); c.paste(i, (w // 2, h // 4)); return c
for k, i in im.items():
    v = dict(o=i, dark=ImageEnhance.Brightness(i).enhance(.5), far=small(i), tiltl=i.rotate(8, fillcolor=(120, 120, 120)), tiltr=i.rotate(-8, fillcolor=(120, 120, 120)), flip=ImageOps.mirror(i))
    for n, x in v.items(): open(f'{O}/f_{k}_{n}.jpg', 'wb').write(jpg(frame(x)))
open(f'{O}/f_none.jpg', 'wb').write(jpg(Image.linear_gradient('L').convert('RGB').resize((480, 640))))
print(sorted(os.listdir(O)))
