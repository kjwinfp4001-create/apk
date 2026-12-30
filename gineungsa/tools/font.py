"""앱에 나오는 글자만 남긴 글꼴 만들기: python3 gineungsa/tools/font.py <IBM Plex Sans KR woff2 폴더>"""
import sys, glob, os
from fontTools import subset
here = os.path.dirname(os.path.dirname(os.path.abspath(__file__))); src = sys.argv[1]
t = ''.join(open(f, encoding='utf8').read() for f in glob.glob(here + '/src/main/assets/*.html') + glob.glob(here + '/src/main/assets/*.js') + glob.glob(here + '/src/main/java/**/*.kt', recursive=True))
t = ''.join(sorted({c for c in t if c >= ' '} | {chr(c) for c in range(32, 127)} | set('일월화수목금토요년분초시오전후점개번회')))
for name, out, fl in [('Regular', 'f4.woff2', 'woff2'), ('Bold', 'f7.woff2', 'woff2'), ('Bold', 'f7.ttf', None)]:
    o = subset.Options(); o.flavor = fl; o.layout_features = ['kern', 'mark']; o.hinting = False; o.name_IDs = [0, 1, 2, 13, 14]
    f = subset.load_font(f'{src}/IBMPlexSansKR-{name}.woff2', o); cm = f.getBestCmap(); s = subset.Subsetter(o); s.populate(text=t); s.subset(f)
    p = f'{here}/src/main/assets/{out}'; subset.save_font(f, p, o); print(out, os.path.getsize(p) // 1024, 'KB', '없는 글자:', [c for c in t if ord(c) not in cm])
