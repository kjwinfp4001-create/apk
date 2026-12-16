# 시험용 가짜 바탕화면 (실제 윈도우 바탕화면 아이콘 모양 흉내)
import os, json, random, math
from PIL import Image, ImageDraw, ImageFont, ImageFilter
OUT = os.path.abspath(os.path.dirname(__file__) + "/../../fake2"); os.makedirs(OUT, exist_ok=True)
W, H = 1920, 1080
K = 4; S = 48 * K
def canvas(): return Image.new("RGBA", (S, S), (0, 0, 0, 0))
def fin(im): return im.resize((48, 48), Image.LANCZOS)
def page(d, band=None, lines=True, fill=(250, 250, 252)):
    d.polygon([(40, 12), (128, 12), (164, 48), (164, 182), (40, 182)], fill=fill, outline=(150, 150, 160), width=4)
    d.polygon([(128, 12), (128, 48), (164, 48)], fill=(215, 215, 222), outline=(150, 150, 160))
    if band: d.rectangle((28, 92, 120, 150), fill=band)
    if lines:
        for y in range(66, 172, 16): d.line((56, y, 148, y), fill=(170, 175, 190), width=5)
def folder(col=(255, 202, 60), dark=(228, 165, 30)):
    im = canvas(); d = ImageDraw.Draw(im)
    d.rounded_rectangle((12, 34, 90, 70), 10, fill=dark)
    d.rounded_rectangle((12, 50, 180, 170), 12, fill=dark)
    d.rectangle((24, 44, 168, 150), fill=(255, 255, 255))
    d.rounded_rectangle((12, 70, 180, 172), 12, fill=col)
    return im
def text_doc(): im = canvas(); page(ImageDraw.Draw(im)); return im
def blue_doc():
    im = canvas(); d = ImageDraw.Draw(im); page(d, (40, 90, 190))
    f = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 46); d.text((50, 96), "DOC", fill="white", font=f); return im
def red_doc():
    im = canvas(); d = ImageDraw.Draw(im); page(d, (210, 40, 40))
    f = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 46); d.text((50, 96), "PDF", fill="white", font=f); return im
def green_sheet():
    im = canvas(); d = ImageDraw.Draw(im); page(d, None, False)
    for y in range(60, 176, 22): d.line((52, y, 152, y), fill=(60, 150, 80), width=4)
    for x in range(52, 160, 34): d.line((x, 60, x, 170), fill=(60, 150, 80), width=4)
    return im
def image_file():
    im = canvas(); d = ImageDraw.Draw(im)
    d.rounded_rectangle((16, 34, 178, 162), 10, fill=(255, 255, 255), outline=(150, 150, 160), width=4)
    d.rectangle((28, 46, 166, 150), fill=(120, 190, 250))
    d.polygon([(28, 150), (80, 90), (120, 150)], fill=(60, 150, 70)); d.polygon([(90, 150), (130, 105), (166, 150)], fill=(40, 120, 55))
    d.ellipse((130, 56, 156, 82), fill=(255, 220, 80)); return im
def music():
    im = canvas(); d = ImageDraw.Draw(im); page(d, None, False, (245, 240, 255))
    d.ellipse((60, 130, 96, 160), fill=(120, 60, 200)); d.rectangle((88, 60, 98, 146), fill=(120, 60, 200))
    d.polygon([(98, 60), (140, 74), (140, 92), (98, 78)], fill=(120, 60, 200)); return im
def video():
    im = canvas(); d = ImageDraw.Draw(im)
    d.rounded_rectangle((14, 40, 180, 156), 14, fill=(40, 40, 50))
    for x in range(22, 176, 22): d.rectangle((x, 46, x + 10, 56), fill=(200, 200, 210)); d.rectangle((x, 140, x + 10, 150), fill=(200, 200, 210))
    d.polygon([(80, 72), (80, 124), (124, 98)], fill=(255, 255, 255)); return im
def zipf():
    im = folder((240, 200, 90), (210, 160, 40)); d = ImageDraw.Draw(im)
    for y in range(70, 170, 14): d.rectangle((88, y, 104, y + 7), fill=(90, 90, 100))
    return im
def exe_app(c=(50, 120, 220)):
    im = canvas(); d = ImageDraw.Draw(im)
    d.rounded_rectangle((16, 30, 178, 166), 12, fill=(245, 245, 250), outline=(120, 120, 130), width=4)
    d.rectangle((18, 32, 176, 56), fill=c)
    d.ellipse((66, 76, 128, 138), outline=c, width=14)
    for a in range(0, 360, 45):
        x = 97 + 40 * math.cos(math.radians(a)); y = 107 + 40 * math.sin(math.radians(a)); d.ellipse((x - 9, y - 9, x + 9, y + 9), fill=c)
    return im
def pc():
    im = canvas(); d = ImageDraw.Draw(im)
    d.rounded_rectangle((14, 28, 180, 140), 10, fill=(60, 60, 70)); d.rectangle((24, 38, 170, 130), fill=(70, 150, 230))
    d.rectangle((84, 140, 110, 164), fill=(120, 120, 130)); d.rounded_rectangle((54, 160, 140, 174), 5, fill=(150, 150, 160)); return im
def trash():
    im = canvas(); d = ImageDraw.Draw(im)
    d.polygon([(46, 50), (148, 50), (136, 176), (58, 176)], fill=(225, 235, 245), outline=(110, 130, 150), width=4)
    d.rounded_rectangle((36, 34, 158, 52), 6, fill=(170, 190, 210))
    for x in (74, 97, 120): d.line((x, 64, x - (x - 97) * 0.1, 166), fill=(130, 150, 170), width=5)
    return im
def game():
    im = canvas(); d = ImageDraw.Draw(im)
    d.rounded_rectangle((14, 60, 180, 146), 40, fill=(50, 50, 60))
    d.rectangle((44, 94, 80, 106), fill="white"); d.rectangle((56, 82, 68, 118), fill="white")
    for (x, y, c) in ((132, 88, (230, 70, 70)), (150, 106, (70, 170, 230)), (114, 106, (90, 200, 90))): d.ellipse((x - 9, y - 9, x + 9, y + 9), fill=c)
    return im
def shortcut(im):
    d = ImageDraw.Draw(im); d.rectangle((6, 140, 52, 186), fill="white", outline=(120, 120, 120), width=3)
    d.line((16, 176, 40, 152), fill=(30, 100, 220), width=8); d.polygon([(26, 150), (44, 148), (42, 166)], fill=(30, 100, 220)); return im

items = [("내 PC", pc()), ("휴지통", trash()), ("새 폴더", folder()), ("과제", folder()), ("사진", image_file()),
         ("메모.txt", text_doc()), ("보고서.docx", blue_doc()), ("자료.pdf", red_doc()), ("성적.xlsx", green_sheet()),
         ("노래.mp3", music()), ("영상.mp4", video()), ("압축.zip", zipf()), ("게임", shortcut(game())),
         ("설치.exe", exe_app()), ("Peel", shortcut(exe_app((200, 40, 40)))), ("배경.png", image_file()),
         ("다운로드", folder()), ("일기.txt", text_doc())]
wall = Image.new("RGB", (W, H))
dw = ImageDraw.Draw(wall)
for y in range(H): dw.line((0, y, W, y), fill=(int(20 + 40 * y / H), int(60 + 90 * y / H), int(140 + 80 * y / H)))
dw.ellipse((1300, 140, 1700, 540), fill=(80, 140, 230)); wall = wall.filter(ImageFilter.GaussianBlur(60))
wall.save(f"{OUT}/wall.png")
desk = wall.copy().convert("RGBA")
font = ImageFont.truetype("/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc", 12, index=1)
icons = []
for i, (name, im) in enumerate(items):
    x = 4 + (i // 9) * 78; y = 4 + (i % 9) * 92
    ic = fin(im); desk.alpha_composite(ic, (x + 15, y + 4))
    d = ImageDraw.Draw(desk); tw = d.textlength(name, font=font)
    for ox, oy in ((1, 1), (1, 0)): d.text((x + 39 - tw / 2 + ox, y + 58 + oy), name, font=font, fill=(0, 0, 0, 160))
    d.text((x + 39 - tw / 2, y + 58), name, font=font, fill="white")
    icons.append([x, y, 78, 80])
desk_icons = desk.convert("RGB"); desk_icons.save(f"{OUT}/desk_icons.png")
shot = desk.copy()
wins = []
for i, (r, col) in enumerate([((420, 140, 900, 600), (243, 243, 246)), ((820, 330, 820, 520), (32, 34, 40))]):
    w = Image.new("RGB", r[2:], col); d = ImageDraw.Draw(w)
    d.rectangle((0, 0, r[2], 34), fill=(225, 228, 235) if i == 0 else (24, 24, 28))
    for k, c in enumerate(((230, 80, 80), (200, 200, 200), (200, 200, 200))): d.rectangle((r[2] - 46 * (k + 1), 0, r[2] - 46 * k, 34), fill=col if k else (200, 60, 60) if False else None)
    for k in range(13): d.line((24, 64 + k * 30, 24 + random.Random(i * 50 + k).randint(200, r[2] - 80), 64 + k * 30), fill=(150, 150, 165) if i == 0 else (110, 200, 140), width=7)
    w.save(f"{OUT}/w{i}.png"); shot.paste(w, r[:2]); wins.append({"img": f"{OUT}/w{i}.png", "rect": list(r)})
d = ImageDraw.Draw(shot); d.rectangle((0, H - 48, W, H), fill=(28, 30, 38))
for k in range(9): d.rounded_rectangle((720 + k * 54, H - 42, 756 + k * 54, H - 6), 6, fill=(70, 80, 105))
shot.convert("RGB").save(f"{OUT}/shot.png")
json.dump({"desktop": f"{OUT}/desk_icons.png", "shot": f"{OUT}/shot.png", "wallpaper": f"{OUT}/wall.png", "style": 2,
           "windows": wins, "icons": icons, "taskbar": [[0, H - 48, W, 48]]}, open(f"{OUT}/layout.json", "w"))
print("ok")
