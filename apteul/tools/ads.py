"""광고 목록 만들기: python3 apteul/tools/ads.py (목록을 새로 받아 assets에 넣음)
StevenBlack/hosts (MIT), YousList (CC BY 4.0, https://github.com/yous/YousList) 를 앱에 맞게 바꿔 담음"""
import re, struct, urllib.request
RAW = 'https://raw.githubusercontent.com/'; OUT = 'apteul/src/main/assets/'
get = lambda u: urllib.request.urlopen(RAW + u, timeout=60).read().decode()
D = re.compile(r'^[a-z0-9-]+(\.[a-z0-9-]+)+$')
# 목록에 하위 주소만 있는 광고 회사들
dom = set('veta.naver.com ad.naver.com ad.daum.net mobon.net dable.io criteo.com criteo.net taboola.com outbrain.com doubleclick.net googlesyndication.com googleadservices.com adnxs.com realclick.co.kr adfit.kakao.com'.split())
for u in ('StevenBlack/hosts/master/hosts', 'yous/YousList/master/hosts.txt'):
    dom |= {l.split()[1] for l in get(u).split('\n') if l.startswith('0.0.0.0 ') and D.match(l.split()[1])}
Y = get('yous/YousList/master/youslist.txt').split('\n'); paths = []; hide = []; css = []
for l in Y:
    if m := re.match(r'^\|\|([a-z0-9.-]+)\^(\$third-party)?$', l): dom.add(m[1])
    elif m := re.match(r'^\|\|([a-z0-9.-]+)(/[^$]*)(?:\$domain=([a-z0-9.|-]+))?$', l):
        if D.match(m[1]) and len(m[2]) > 2: paths.append(f'{m[1]}\t{m[2]}\t{m[3] or ""}')
    elif (m := re.match(r'^([^!#]*)##(?!\+js|\^)(.+)$', l)) and not re.search(r':(has-text|matches|upward|style|xpath|remove|contains|min-text|watch|-abp)|\{', m[2]):
        d = [x for x in m[1].split(',') if D.match(x)]
        if d: hide.append(','.join(d) + '\t' + m[2])
        elif not m[1]: css.append(m[2])
css += ['ins.adsbygoogle', '[id^="google_ads_"]', '[id^="div-gpt-ad"]', 'ins.kakao_ad_area', 'iframe[src*="googlesyndication.com"]', 'iframe[src*="doubleclick.net"]', '[id^="taboola-"]', '.OUTBRAIN', '[id^="dablewidget"]']
# 막으면 안 되는 큰 사이트가 섞였나
keep = 'naver.com google.com youtube.com kakao.com daum.net pstatic.net daumcdn.net gstatic.com googleapis.com cloudflare.com jsdelivr.net facebook.com instagram.com x.com coupang.com tistory.com namu.wiki github.com proton.me'.split()
assert not dom & set(keep), dom & set(keep)
par = lambda d: any('.'.join(d.split('.')[i:]) in dom for i in range(1, d.count('.')))
dom = {d for d in dom if not par(d)}
def h(s):
    v = 0xcbf29ce484222325
    for c in s.encode(): v = ((v ^ c) * 0x100000001b3) & (2**64 - 1)
    return v - 2**64 if v >> 63 else v
L = sorted(map(h, dom)); open(OUT + 'ads.bin', 'wb').write(struct.pack(f'>{len(L)}q', *L))
open(OUT + 'ads-path.txt', 'w').write('\n'.join(sorted(set(paths)))); open(OUT + 'ads-hide.txt', 'w').write('\n'.join(hide)); open(OUT + 'ads.css', 'w').write('\n'.join(f'{c}{{display:none!important}}' for c in dict.fromkeys(css)))
open(OUT + 'ads-license.txt', 'w').write('광고 목록\n\nYousList - https://github.com/yous/YousList - CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/) - 앱에 맞게 바꿔 담음\n\nStevenBlack/hosts - https://github.com/StevenBlack/hosts\n' + get('StevenBlack/hosts/master/license.txt'))
print(len(L), len(paths), len(hide), len(css))
