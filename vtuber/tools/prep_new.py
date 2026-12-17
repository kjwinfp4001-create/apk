import json, numpy as np
from PIL import Image
A='vtuber/assets'
meta=json.load(open(f'{A}/meta.json'))
def load(p):
    a=np.array(Image.open(p).convert('RGBA')); a[a[...,3]<=3]=0; a[870:945,870:945]=0; return a
def save(name, rgba, pad=2):
    al=rgba[...,3]; ys,xs=np.nonzero(al>0)
    x0,x1=max(xs.min()-pad,0),min(xs.max()+pad+1,1024); y0,y1=max(ys.min()-pad,0),min(ys.max()+pad+1,1024)
    c=rgba[y0:y1,x0:x1].copy(); c[c[...,3]==0,:3]=0
    Image.fromarray(c).save(f'{A}/{name}.png'); meta['parts'][name]=[int(x0),int(y0),int(x1-x0),int(y1-y0)]
# 뒷머리
save('backhair', load('new/backhair.png'))
# 눈웃음: 눈 부분 / 볼터치 부분
e=load('new/eyesmile.png')
yy,xx=np.mgrid[0:1024,0:1024]
eyes=((yy>=488)&(yy<574)&(((xx>=310)&(xx<480))|((xx>=540)&(xx<720))))
brow=yy<480
nose=(abs(xx-517)<14)&(abs(yy-613)<14)
from scipy import ndimage as ndi
core=eyes&(e[...,1]<175)&(e[...,3]>60)
arc=ndi.binary_dilation(core,iterations=2)&eyes
se=e.copy(); se[~arc]=0
sb=e.copy(); sb[arc|brow|nose]=0
save('smile_eyes', se); save('smile_blush', sb)
# 입 모양 이·우·오 (같은 상자)
mx,my,mw,mh=meta['mouth_sprites']
for i,n in ((3,'mI'),(4,'mU'),(5,'mO')):
    a=load(f'new/{n}.png')[my:my+mh, mx:mx+mw]
    Image.fromarray(a).save(f'{A}/mouth{i}.png')
boxes=[]
for i in range(6):
    a=np.array(Image.open(f'{A}/mouth{i}.png'))[...,3]
    ys,xs=np.nonzero(a>90)
    boxes.append([int(mx+xs.min()),int(my+ys.min()),int(mx+xs.max()+1),int(my+ys.max()+1)])
meta['mouth_boxes']=boxes
json.dump(meta,open(f'{A}/meta.json','w'))
print(boxes); print({k:meta['parts'][k] for k in ('backhair','smile_eyes','smile_blush')})

# ---- 아랫속눈썹 분리 (눈웃음 때 사라지게)
fs_full=np.zeros((1024,1024,4),np.uint8)
x,y,w,h=json.load(open('/tmp/prepout/meta.json'))['parts']['face_static']
fs_full[y:y+h,x:x+w]=np.array(Image.open('/tmp/prepout/face_static.png'))
mask=np.zeros((1024,1024),bool)
for side in 'LR':
    E=meta['eyes'][side]; bot=np.array(E['bot'],float); xl,xr=E['xl'],E['xr']
    bot[:xl]=bot[xl]; bot[xr+1:]=bot[xr]
    for cx in range(E['w']):
        X=E['x']+cx
        if cx<xl-14 or cx>xr+14: continue
        b=int(E['y']+bot[cx])
        band=fs_full[b-2:b+16, X]
        m=(band[:,3]>30)&(band[:,1]<190)
        mask[b-2:b+16, X]|=m
mask=ndi.binary_dilation(mask,iterations=1)&(fs_full[...,3]>0)
ll=fs_full.copy(); ll[~mask]=0
rest=fs_full.copy(); rest[mask]=0
save('lowerlash', ll)
x0,y0,w0,h0=meta['parts']['face_static']=[x,y,w,h]
Image.fromarray(rest[y:y+h,x:x+w]).save(f'{A}/face_static.png')
json.dump(meta,open(f'{A}/meta.json','w'))
print('lowerlash', meta['parts']['lowerlash'], int(mask.sum()))

# ---- 눈 자리(흰자·윗속눈썹 밑) 볼터치 메우기: 눈 감을 때 구멍 안 보이게
import cv2
hole=np.zeros((1024,1024),bool)
for side in 'LR':
    E=meta['eyes'][side]
    for k in ('white','lash'):
        a=np.array(Image.open(f'{A}/eye{side}_{k}.png'))[...,3]>0
        hole[E['y']:E['y']+E['h'], E['x']:E['x']+E['w']]|=a
eyehole=ndi.binary_dilation(hole,iterations=1)
hole=mask&~eyehole
pm=rest.astype(np.float32); al=pm[...,3:4]/255.0; pm[...,:3]*=al
m8=(hole&(rest[...,3]==0)).astype(np.uint8)*255
# 눈 바로 옆의 하얀 빛은 재료로 안 쓰고 조금 떨어진 볼터치 색으로 메움
far=m8
rgbp=cv2.inpaint(np.clip(pm[...,:3],0,255).astype(np.uint8), far, 10, cv2.INPAINT_TELEA).astype(np.float32)
alp=cv2.inpaint(rest[...,3].copy(), far, 10, cv2.INPAINT_TELEA).astype(np.float32)
fill=rest.astype(np.float32).copy()
hm=m8>0
fill[hm,3]=alp[hm]
fill[hm,:3]=np.where(alp[hm][:,None]>0, rgbp[hm]*255.0/np.maximum(alp[hm][:,None],1), 0)
rest2=fill.clip(0,255).astype(np.uint8)
def clean_band(img):
    img=img.astype(np.float32)
    for side in 'LR':
        E=meta['eyes'][side]; bot=np.array(E['bot'],float); xl,xr=E['xl'],E['xr']
        for cx in range(xl-3, xr+4):
            if cx<0 or cx>=E['w']: continue
            b=int(round(E['y']+bot[min(max(cx,xl),xr)])); X=E['x']+cx
            seg=img[b-2:b+5, X]
            lum=seg[:,:3]@np.array([0.299,0.587,0.114],np.float32)
            seg[:,3]*=np.clip((228-lum)/55,0,1)
            img[b-2:b+5, X]=seg
    img[img[...,3]<1]=0
    return img.clip(0,255).astype(np.uint8)
rest2=clean_band(rest2)
ll2=clean_band(ll)
x2,y2,w2,h2=meta['parts']['lowerlash']
Image.fromarray(ll2[y2:y2+h2,x2:x2+w2]).save(f'{A}/lowerlash.png')
Image.fromarray(rest2[y:y+h,x:x+w]).save(f'{A}/face_static.png')
print('filled', int(hm.sum()))

# ---- 윗속눈썹 가장자리의 하얀 테두리 빼기 (감을 때 흰 점 안 보이게)
for side in 'LR':
    pth=f'{A}/eye{side}_lash.png'
    src=f'/tmp/prepout/eye{side}_lash.png'
    L=np.array(Image.open(src)).astype(np.float32)
    lum=L[...,:3]@np.array([0.299,0.587,0.114],np.float32)
    L[...,3]*=np.clip((228-lum)/55,0,1)
    L[L[...,3]<1]=0
    Image.fromarray(L.clip(0,255).astype(np.uint8)).save(pth)
print('lash cleaned')

# ---- 눈 둘레 하얀 빛(테두리)을 아랫속눈썹 레이어로 옮김: 눈웃음 때 같이 사라져서 하얀 눈 모양 잔상이 안 남게
def full(name):
    z=np.zeros((1024,1024,4),np.uint8); x,y,w,h=meta['parts'][name]
    z[y:y+h,x:x+w]=np.array(Image.open(f'{A}/{name}.png')); return z
FS=full('face_static'); LL=full('lowerlash')
lumF=FS[...,:3].astype(np.float32)@np.array([0.299,0.587,0.114],np.float32)
ring=((ndi.binary_dilation(eyehole,iterations=10)&(lumF>225))|ndi.binary_dilation(eyehole,iterations=4))&(FS[...,3]>0)
LL2=LL.astype(np.float32); F2=FS.astype(np.float32)
# 겹치는 곳은 프리멀티플로 합치기
a1=F2[...,3:4]/255; a2=LL2[...,3:4]/255
rm=ring[...,None]
outA=np.where(rm, a2+a1*(1-a2), a2)
outC=np.where(rm, (LL2[...,:3]*a2+F2[...,:3]*a1*(1-a2))/np.maximum(outA,1e-4), LL2[...,:3])
LLn=np.dstack([outC,outA*255]).clip(0,255).astype(np.uint8)
FS[ring]=0
save('lowerlash', LLn)
x,y,w,h=meta['parts']['face_static']
Image.fromarray(FS[y:y+h,x:x+w]).save(f'{A}/face_static.png')
json.dump(meta,open(f'{A}/meta.json','w'))
print('ring moved', int(ring.sum()), meta['parts']['lowerlash'])
