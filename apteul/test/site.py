"""시험용 사이트: 들어온 주소를 화면에 보여 줌"""
import io, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from PIL import Image, ImageDraw
im = Image.new('RGB', (192, 192), '#C2410C'); ImageDraw.Draw(im).rectangle((60, 60, 132, 132), fill='white'); o = io.BytesIO(); im.save(o, 'PNG'); PNG = o.getvalue()
class H(BaseHTTPRequestHandler):
    def do_GET(self):
        ip = self.client_address[0]; ck = 'login=1' in (self.headers.get('Cookie') or ''); print(ip, self.path, flush=True)
        if self.path.endswith('.png'): t, b = 'image/png', PNG
        else: t, b = 'text/html; charset=utf-8', f'''<!doctype html><meta name=viewport content="width=device-width"><meta name="theme-color" content="#5A1D06"><title>시험 가게 | 첫 화면</title><link rel="apple-touch-icon" sizes="192x192" href="/i.png"><body style="margin:0;background:#FFE0D1;font:22px sans-serif"><h1>시험 가게</h1><p>IP {ip}</p><p><a href="/two">둘째 쪽</a></p><p>쪽 {self.path}</p><p>쿠키 {'있음' if ck else '없음'}</p><p id=s></p><script>s.textContent='저장 '+(localStorage.v?'있음':'없음');localStorage.v=1</script><p id=a>광고 ?</p><script src="http://ad.doubleclick.net/x.js" onload="a.textContent='광고 막힘'" onerror="a.textContent='광고 안막힘'"></script><iframe id=f src="http://ad.doubleclick.net/f.html" height=60></iframe><ins class=adsbygoogle id=g style="display:block;height:60px;background:red"></ins><p id=c></p><script>setTimeout(()=>c.textContent='칸 '+[f,g].map(e=>getComputedStyle(e).display=='none'?'숨김':'보임').join(' '),1500)</script><p>크기 <b id=z></b><script>z.textContent=innerHeight</script></p>'''.encode()
        self.send_response(200); self.send_header('Content-Type', t); self.send_header('Cache-Control', 'no-store'); self.send_header('Set-Cookie', 'login=1; Max-Age=999999; Path=/; HttpOnly'); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)
    def log_message(self, *a): pass
ThreadingHTTPServer(('0.0.0.0', 8080), H).serve_forever()
