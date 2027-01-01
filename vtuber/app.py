# 52Hz VTuber - 카메라를 따라 움직이는 버츄얼 아바타
import json, os, sys, threading, time

os.environ.setdefault('PYGAME_HIDE_SUPPORT_PROMPT', '1')
os.environ.setdefault('OPENCV_VIDEOIO_MSMF_ENABLE_HW_TRANSFORMS', '0')   # MSMF 카메라 빨리 열기
import pygame

from motion import FC_STEPS, FaceCal, Motion
from rig import CH, Rig
from tracker import Tracker
from hands import HandTracker
from extras import Mic, VirtualCam

IS_WIN = sys.platform == 'win32'
KEY = (31, 24, 48)                                   # 투명 모드 색 (테두리색 비슷하게)
BGS = [('초록', (0, 255, 0)), ('파랑', (0, 0, 255)), ('흰색', (255, 255, 255)), ('투명', KEY)]
HEIGHTS = [420, 520, 620, 720, 820, 920, 1020]


def resource(p):
    base = getattr(sys, '_MEIPASS', os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(base, p)


def settings_path():
    root = os.environ.get('APPDATA') or os.path.expanduser('~')
    d = os.path.join(root, 'VTuber52')
    os.makedirs(d, exist_ok=True)
    return os.path.join(d, 'settings.json')


def load_settings():
    s = dict(bg=0, height=None, mirror=True, cam=0, camera=True, top=False, help=True, pos=None,
             mic=False, vcam=False, hand=True, fox=True, pad=False, full=True, face=None, keys={})
    try:
        with open(settings_path(), encoding='utf-8') as f:
            s.update(json.load(f))
    except Exception:
        pass
    return s


def save_settings(s):
    try:
        with open(settings_path(), 'w', encoding='utf-8') as f:
            json.dump(s, f)
    except Exception:
        pass


# 키 설정: 동작 이름 -> 기본 키 (pygame 키 이름, Ctrl 누르면 'ctrl+' 붙음)
ACTIONS = [
    ('fox', '여우 빼기/끼기', ['ctrl+1']), ('pad', '게임패드 들기/내리기', ['ctrl+2']),
    ('bg', '배경 바꾸기', ['ctrl+3']), ('recenter', '지금 자세를 정면으로', ['ctrl+4']),
    ('mirror', '좌우 반전', ['ctrl+5']), ('full', '전신/상반신 바꾸기', ['ctrl+6']),
    ('camera', '카메라 켜기/끄기', ['ctrl+7']), ('top', '항상 위', ['ctrl+8']),
    ('mic', '마이크 립싱크', ['ctrl+9']), ('face', '내 얼굴 맞추기', ['ctrl+-']),
    ('hand', '손 인식 켜기/끄기', ['ctrl+=']),
    ('vcam', '가상 카메라·숨기기 (잘 안쓰는 키로 하세요)', ['ctrl+0']),
]
MOD_KEYS = (pygame.K_LCTRL, pygame.K_RCTRL, pygame.K_LSHIFT, pygame.K_RSHIFT, pygame.K_LALT, pygame.K_RALT,
            pygame.K_LMETA, pygame.K_RMETA, pygame.K_CAPSLOCK, pygame.K_NUMLOCK)


def key_token(k, mod):
    name = pygame.key.name(k)
    return ('ctrl+' if mod & pygame.KMOD_CTRL else '') + name


def pretty_key(tok):
    return '+'.join(w.capitalize() if len(w) > 1 else w.upper() for w in tok.split('+')) if tok != '+' else '+'


def clamp(v, a, b):
    return a if v < a else b if v > b else v


def beep(hz):
    if IS_WIN:
        def go():
            try:
                import winsound
                winsound.Beep(hz, 130)
            except Exception:
                pass
        threading.Thread(target=go, daemon=True).start()


# ------------------------------------------------------------ 윈도우 API
class Win:
    def __init__(self):
        self.ok = IS_WIN
        if self.ok:
            import ctypes
            from ctypes import wintypes
            self.ct = ctypes
            self.wt = wintypes
            self.u = ctypes.windll.user32

    def hwnd(self):
        try:
            return pygame.display.get_wm_info()['window']
        except Exception:
            return None

    def set_colorkey(self, on, color):
        if not self.ok:
            return
        h = self.hwnd()
        if not h:
            return
        GWL_EXSTYLE, WS_EX_LAYERED, LWA_COLORKEY = -20, 0x80000, 0x1
        st = self.u.GetWindowLongW(h, GWL_EXSTYLE)
        if on:
            self.u.SetWindowLongW(h, GWL_EXSTYLE, st | WS_EX_LAYERED)
            cref = color[0] | (color[1] << 8) | (color[2] << 16)
            self.u.SetLayeredWindowAttributes(h, cref, 0, LWA_COLORKEY)
        else:
            self.u.SetWindowLongW(h, GWL_EXSTYLE, st & ~WS_EX_LAYERED)

    def set_topmost(self, on):
        if not self.ok:
            return
        h = self.hwnd()
        if h:
            self.u.SetWindowPos(h, -1 if on else -2, 0, 0, 0, 0, 0x0001 | 0x0002 | 0x0010)

    def show(self, on):
        if not self.ok:
            return
        h = self.hwnd()
        if h:
            self.u.ShowWindow(h, 8 if on else 0)                      # 8 = 안 뺏고 보이기, 0 = 숨기기

    def key_down(self, tok):
        """다른 창을 보고 있어도 이 키(예: 'ctrl+0')가 눌렸는지 (창이 숨어도 동작)"""
        if not self.ok:
            return False
        parts = tok.split('+')
        key = parts[-1]
        if len(key) == 1 and key.isalnum():
            vk = ord(key.upper())
        elif key == 'space':
            vk = 0x20
        elif key.startswith('f') and key[1:].isdigit() and 1 <= int(key[1:]) <= 12:
            vk = 0x6F + int(key[1:])
        else:
            return False
        dn = lambda v: bool(self.u.GetAsyncKeyState(v) & 0x8000)
        if ('ctrl' in parts[:-1]) != dn(0x11) or dn(0x10) or dn(0x12):
            return False
        return dn(vk)

    def cursor(self):
        pt = self.wt.POINT()
        self.u.GetCursorPos(self.ct.byref(pt))
        return pt.x, pt.y

    def rect(self):
        r = self.wt.RECT()
        self.u.GetWindowRect(self.hwnd(), self.ct.byref(r))
        return r.left, r.top

    def move(self, x, y):
        h = self.hwnd()
        if h:
            self.u.SetWindowPos(h, 0, int(x), int(y), 0, 0, 0x0001 | 0x0004 | 0x0010)


# ------------------------------------------------------------ 앱
class App:
    def __init__(self):
        if IS_WIN:
            try:
                import ctypes
                ctypes.windll.shcore.SetProcessDpiAwareness(1)
            except Exception:
                pass
        pygame.init()
        self.S = load_settings()
        info = pygame.display.Info()
        self.screen_h = info.current_h or 900
        if not self.S.get('height'):
            hh = int(self.screen_h * 0.72)
            self.S['height'] = min(HEIGHTS, key=lambda v: abs(v - hh))
        self.rig = Rig(resource('assets'))
        self.win = Win()
        with open(resource(os.path.join('assets', 'rig.json')), encoding='utf-8') as f:
            d = json.load(f)
        self.motion = Motion(d['STRANDS'], d['STRAND_GROUP'])
        self.motion.prof = self.S.get('face') if isinstance(self.S.get('face'), dict) and self.S['face'].get('v') == 1 else None
        self.motion.p['full'] = 1.0 if self.S.get('full', True) else 0.0
        self.cal = FaceCal()
        self.hands = HandTracker(resource('.'))
        self.hands.enabled = bool(self.S.get('hand', True))
        self.hands.start()
        self.tracker = Tracker(resource('face_landmarker.task'), self.S.get('cam', 0), self.hands)
        self.tracker.enabled = bool(self.S.get('camera', True))
        self.tracker.start()
        self.font = None
        self.font_small = None
        self.korean = False
        self.drag = None
        self.help_until = 0
        self.rb = None
        self.build_keymap()
        self.toast = ('', 0.0)
        self.mic = Mic()
        self.vcam = VirtualCam()
        self.hidden = False
        self.hot_prev = False
        self.make_window()
        if self.S.get('mic') and not os.environ.get('VTUBER_SELFTEST'):
            self.mic.start()
        if self.S.get('vcam') and not os.environ.get('VTUBER_SELFTEST'):
            self.vcam.start(self.rig.W, self.rig.H)

    # ---- 창
    def make_window(self):
        H = int(self.S['height'])
        s = H / CH
        self.rig.build(s, bool(self.S.get('full', True)))
        transparent = BGS[self.S['bg']][0] == '투명'
        flags = pygame.NOFRAME if transparent else 0
        if self.S.get('pos') and IS_WIN:
            os.environ['SDL_VIDEO_WINDOW_POS'] = '%d,%d' % tuple(self.S['pos'])
        self.screen = pygame.display.set_mode((self.rig.W, self.rig.H), flags)
        pygame.display.set_caption('52Hz VTuber')
        try:
            pygame.display.set_icon(pygame.image.load(resource('icon.png')))
        except Exception:
            pass
        self.win.set_colorkey(transparent, KEY)
        self.win.set_topmost(bool(self.S.get('top')))
        self._fonts()

    def _fonts(self):
        size = max(13, int(self.rig.H * 0.022))
        path = None
        for name in ('malgungothic', 'malgun gothic', 'applegothic', 'nanumgothic', 'notosanscjkkr', 'gulim'):
            try:
                path = pygame.font.match_font(name)
            except Exception:
                path = None
            if path:
                break
        self.korean = bool(path)
        self.font = pygame.font.Font(path, size) if path else pygame.font.Font(None, size + 4)
        self.font_small = pygame.font.Font(path, int(size * 0.85)) if path else pygame.font.Font(None, size + 1)

    def remember_pos(self):
        if IS_WIN:
            try:
                self.S['pos'] = list(self.win.rect())
            except Exception:
                pass

    def say(self, msg, sec=1.8):
        self.toast = (msg, time.time() + sec)

    # ---- 글자
    def T(self, ko, en):
        return ko if self.korean else en

    def wrap(self, text, font, maxw):
        out, cur = [], ''
        for w in text.split(' '):
            t = (cur + ' ' + w) if cur else w
            if font.size(t)[0] <= maxw or not cur:
                cur = t
            else:
                out.append(cur)
                cur = w
        out.append(cur)
        return out

    def draw_text_box(self, lines, x, y, font, alpha=170, bottom=False):
        maxw = self.rig.W - x * 2 - 20
        ll = []
        for l in lines:
            ll += self.wrap(l, font, maxw) if l else ['']
        surfs = [font.render(l, True, (255, 255, 255)) for l in ll]
        w = max(s.get_width() for s in surfs) + 20
        h = sum(s.get_height() + 3 for s in surfs) + 14
        box = pygame.Surface((w, h), pygame.SRCALPHA)
        box.fill((20, 16, 36, alpha))
        if bottom:
            y = self.rig.H - h - 8
        self.screen.blit(box, (x, y))
        yy = y + 7
        for s in surfs:
            self.screen.blit(s, (x + 10, yy))
            yy += s.get_height() + 3
        return w, h

    def status_text(self):
        st = self.tracker.status
        if not self.tracker.enabled:
            return self.T('카메라 꺼짐', 'camera off')
        return {
            'loading': self.T('얼굴 추적 준비 중…', 'loading tracker…'),
            'opening': self.T('카메라 여는 중… (' + self.tracker.trying + ')', 'opening camera… ' + self.tracker.trying),
            'nocam': self.T('카메라를 못 찾음 — 다른 앱(줌·OBS 등)이 쓰는 중인지, 윈도우 설정 > 개인 정보 > 카메라 > 데스크톱 앱 허용 확인',
                            'no camera - close other camera apps / allow camera for desktop apps'),
            'dark': self.T('카메라 화면이 까매요 — 렌즈 가림/카메라 꺼짐 확인', 'camera image is black'),
            'noface': self.T('얼굴이 안 보여요 (카메라 ' + self.tracker.cam_name + ')', 'no face'),
            'ok': self.T('추적 중 (카메라 ' + self.tracker.cam_name + ')', 'tracking') + ' %.0f fps' % self.tracker.fps,
            'error': self.T('추적 오류: ', 'tracker error: ') + self.tracker.error[:60],
        }.get(st, st)

    def draw_help(self):
        L = [self.T('── 52Hz VTuber ──', '-- 52Hz VTuber --')]
        for name, ko, _ in ACTIONS:
            keys = self.keymap.get(name) or []
            L.append((' / '.join(pretty_key(x) for x in keys[:2]) if keys else '-') + '   ' + ko)
        L += [self.T('Ctrl+Shift+S  키 바꾸기', 'Ctrl+Shift+S  change keys'),
              self.T('Esc  끄기   (투명 모드: 끌어서 창 이동)', 'Esc  quit'), '',
              self.status_text()]
        self.draw_text_box(L, 10, 10, self.font_small)

    # ---- 키
    def on_key(self, k, mod):
        S = self.S
        if (mod & pygame.KMOD_CTRL) and (mod & pygame.KMOD_SHIFT) and k == pygame.K_s:
            self.rb = None if self.rb else dict(sel=0, wait=False)          # 키 바꾸기 창
            return True
        if self.rb is not None:
            return self.on_key_rebind(k, mod)
        if k == pygame.K_ESCAPE:
            if self.cal.on:                                      # 얼굴 맞추는 중이면 그것만 그만두기
                self.cal.stop()
                return True
            return False
        act = self.action_for(k, mod)
        if act == 'bg':
            self.remember_pos()
            S['bg'] = (S['bg'] + 1) % len(BGS)
            self.make_window()
            self.say(self.T('배경: ' + BGS[S['bg']][0],
                            'background: ' + ['green', 'blue', 'white', 'transparent'][S['bg']]))
        elif act == 'full':
            S['full'] = not S.get('full', True)
            self.say(self.T('전신', 'full body') if S['full'] else self.T('상반신', 'upper body'))
        elif act == 'face':
            if self.cal.on:
                self.cal.stop()
                self.say(self.T('얼굴 맞추기 그만둠', 'calibration stopped'))
            elif not self.tracker.enabled or self.tracker.status in ('off', 'loading', 'opening', 'nocam', 'error'):
                self.say(self.T('먼저 카메라를 켜 주세요', 'turn on the camera first'), 3.0)
            else:
                self.cal.start()
                beep(660)
        elif act == 'recenter':
            self.motion.recalibrate()
            self.say(self.T('정면 다시 맞춤', 'recentered'))
        elif act == 'mirror':
            S['mirror'] = not S['mirror']
            self.say(self.T('좌우 반전 ', 'mirror ') + ('ON' if not S['mirror'] else 'OFF'))
        elif act == 'camera':
            S['camera'] = not S.get('camera', True)
            self.tracker.enabled = S['camera']
            self.say(self.T('카메라 켜짐', 'camera on') if S['camera'] else self.T('카메라 꺼짐', 'camera off'))
        elif act == 'top':
            S['top'] = not S.get('top', False)
            self.win.set_topmost(S['top'])
            self.say(self.T('항상 위 ', 'always on top ') + ('ON' if S['top'] else 'OFF'))
        elif act == 'mic':
            if self.mic.on:
                self.mic.stop()
                S['mic'] = False
                self.say(self.T('마이크 립싱크 OFF', 'mic OFF'))
            elif self.mic.start():
                S['mic'] = True
                self.say(self.T('마이크 립싱크 ON — 말하면 입이 움직여요', 'mic ON'))
            else:
                S['mic'] = False
                self.say(self.T('마이크를 못 열었어요', 'mic failed'), 4.0)
        elif act == 'vcam':
            self.vcam_key()
        elif act == 'hand':
            S['hand'] = not S.get('hand', True)
            self.say(self.T('손 인식 켜짐 — 손을 들어 보세요', 'hand tracking ON') if S['hand'] else self.T('손 인식 꺼짐', 'hand tracking OFF'))
        elif act == 'pad':
            S['pad'] = not S.get('pad', False)
            self.say(self.T('게임패드 듦', 'gamepad up') if S['pad'] else self.T('게임패드 내림', 'gamepad down'))
        elif act == 'fox':
            S['fox'] = not S.get('fox', True)
            self.say(self.T('여우 끼움', 'fox on') if S['fox'] else self.T('여우 뺌', 'fox off'))
        elif act == 'help':
            self.help_until = 0 if self.help_until > time.time() else time.time() + 1e9
            S['help'] = self.help_until > time.time()
        return True

    def vcam_key(self):
        S = self.S
        if not self.vcam.on:
            if self.vcam.start(self.rig.W, self.rig.H):
                S['vcam'] = True
                self.say(self.T('가상 카메라 ON — 같은 키를 또 누르면 내 화면에서 숨겨요', 'virtual camera ON'), 5.0)
            else:
                S['vcam'] = False
                self.say(self.T('가상 카메라 안 됨 — OBS Studio를 설치하면 돼요', 'install OBS Studio for virtual camera'), 5.0)
            return
        self.hidden = not self.hidden                      # 가상 카메라는 계속 켜진 채, 내 화면에서만 숨기기/보이기
        self.win.show(not self.hidden)
        if not self.hidden:
            self.say(self.T('내 화면에도 보임', 'window shown'))

    def action_for(self, k, mod):
        tok = key_token(k, mod)
        for name, keys in self.keymap.items():
            if tok in keys:
                return name
        return None

    def build_keymap(self):
        ov = self.S.get('keys') or {}
        used = {t for n, _, _ in ACTIONS for t in ov.get(n, [])}
        # 새로 생긴 동작의 처음 키를 이미 다른 데 쓰고 있으면 겹치지 않게 비움
        self.keymap = {n: list(ov[n]) if n in ov else [t for t in d if t not in used] for n, _, d in ACTIONS}

    def on_key_rebind(self, k, mod):
        rb = self.rb
        if k == pygame.K_ESCAPE:
            if rb['wait']:
                rb['wait'] = False
            else:
                self.rb = None
            return True
        n = len(ACTIONS)
        if not rb['wait']:
            if k == pygame.K_UP:
                rb['sel'] = (rb['sel'] - 1) % n
            elif k == pygame.K_DOWN:
                rb['sel'] = (rb['sel'] + 1) % n
            elif k in (pygame.K_RETURN, pygame.K_KP_ENTER):
                rb['wait'] = True
            elif k in (pygame.K_BACKSPACE, pygame.K_DELETE):
                name, _, d = ACTIONS[rb['sel']]
                (self.S.setdefault('keys', {})).pop(name, None)
                self.build_keymap()
                self.say(self.T('처음 키로 되돌림', 'reset'))
            return True
        if k in MOD_KEYS:
            return True
        tok = key_token(k, mod)
        name = ACTIONS[rb['sel']][0]
        keys = self.S.setdefault('keys', {})
        for other in self.keymap:                         # 같은 키를 쓰던 다른 동작은 비움
            if other != name and tok in self.keymap[other]:
                keys[other] = [x for x in self.keymap[other] if x != tok]
        keys[name] = [tok]
        self.build_keymap()
        rb['wait'] = False
        self.say(self.T('키 바뀜: ', 'key set: ') + pretty_key(tok))
        return True

    def draw_rebind(self):
        rb = self.rb
        f = self.font_small
        head = [self.T('── 키 바꾸기 ──', '-- key bindings --'),
                self.T('↑↓ 고르기   Enter 바꾸기   Backspace 처음 키로', 'Up/Down select  Enter change  Backspace reset'),
                self.T('Ctrl+Shift+S 또는 Esc 닫기', 'Ctrl+Shift+S / Esc close')]
        lh = f.get_height()
        capH = lh + 8
        rowH = capH + (8 if len(ACTIONS) * (capH + 8) + 5 * lh + 50 < self.rig.H else 3)
        W = self.rig.W - 20
        rows = []
        for i, (name, ko, _) in enumerate(ACTIONS):
            if rb['sel'] == i and rb['wait']:
                groups = [['', '']]                                   # 바꾸는 중: 빈 네모 □ + □
            else:
                groups = [x.split('+') for x in self.keymap[name]]
            rows.append(groups)
        H = len(head) * (lh + 3) + 12 + len(ACTIONS) * rowH + 16
        box = pygame.Surface((W, H), pygame.SRCALPHA)
        box.fill((20, 16, 36, 215))
        self.screen.blit(box, (10, 10))
        y = 10 + 8
        for l in head:
            self.screen.blit(f.render(l, True, (255, 255, 255)), (20, y))
            y += lh + 3
        y += 12
        for i, groups in enumerate(rows):
            sel = rb['sel'] == i
            if sel:
                pygame.draw.rect(self.screen, (70, 56, 120), (14, y - 3, W - 8, rowH), border_radius=6)
            self.screen.blit(f.render('▶' if sel else '', True, (255, 220, 120)), (18, y + 4))
            x = 38
            if not groups:
                self.screen.blit(f.render(self.T('(없음)', '(none)'), True, (190, 190, 200)), (x, y + 4))
                x += 70
            for gi, parts in enumerate(groups):
                if gi:
                    t = f.render('/', True, (200, 200, 210)); self.screen.blit(t, (x, y + 4)); x += t.get_width() + 8
                for pi, w in enumerate(parts):
                    if pi:
                        t = f.render('+', True, (255, 255, 255)); self.screen.blit(t, (x, y + 4)); x += t.get_width() + 6
                    txt = (w.capitalize() if len(w) > 1 else w.upper()) if w else ''
                    tw = max(f.size(txt)[0] + 16, capH)
                    r = pygame.Rect(x, y, tw, capH)
                    pygame.draw.rect(self.screen, (235, 235, 245) if txt else (60, 52, 90), r, border_radius=6)
                    pygame.draw.rect(self.screen, (255, 220, 120) if (sel and rb['wait']) else (150, 140, 190), r, 2, border_radius=6)
                    if txt:
                        t = f.render(txt, True, (30, 24, 50)); self.screen.blit(t, (x + (tw - t.get_width()) // 2, y + 4))
                    x += tw + 6
            self.screen.blit(f.render(ACTIONS[i][1], True, (255, 255, 255)), (x + 14, y + 4))
            y += rowH

    def draw_cal(self):
        c = self.cal
        w, h = self.draw_text_box([self.T('내 얼굴 맞추기  %d / 5' % (c.i + 1), 'face calibration %d / 5' % (c.i + 1)), FC_STEPS[c.i][0], c.note,
                                   self.T('Esc 그만두기', 'Esc stop')], 10, 10, self.font, alpha=215)
        pygame.draw.rect(self.screen, (60, 52, 90), (10, 12 + h, w, 8), border_radius=4)
        if c.bar > 0:
            pygame.draw.rect(self.screen, (255, 220, 120), (10, 12 + h, max(8, int(w * c.bar)), 8), border_radius=4)

    def cal_step(self, raw, have, dt):
        r = self.cal.step(raw, have, dt)
        if r in ('next', 'retry'):
            beep(660 if r == 'next' else 330)
        elif r == 'fail':
            self.say(self.T('표정 차이가 잘 안 보였어요. 밝은 곳에서 다시 해 주세요', 'calibration failed'), 5.0)
        elif r:
            beep(990)
            f = r[1]
            self.S['face'] = self.motion.prof = f
            save_settings(self.S)
            self.motion.recalibrate()
            bad = ', '.join(f['bad'])
            self.say(self.T('맞춤 완료 (%s은 차이가 작아서 기본 방식으로)' % bad if bad else '내 얼굴 맞춤 완료', 'calibrated'), 5.0)

    # ---- 반복
    def run(self):
        clock = pygame.time.Clock()
        t0 = time.time()
        running = True
        selftest = os.environ.get('VTUBER_SELFTEST')
        tracked_frames = hand_frames = 0
        frames = 0
        while running:
            dt = clock.tick(60) / 1000.0
            dt = min(dt, 0.1)
            now = time.time()
            t = now - t0
            for ev in pygame.event.get():
                if ev.type == pygame.QUIT:
                    running = False
                elif ev.type == pygame.KEYDOWN:
                    if not self.on_key(ev.key, ev.mod):
                        running = False
                elif ev.type == pygame.MOUSEBUTTONDOWN and ev.button == 1:
                    if IS_WIN and BGS[self.S['bg']][0] == '투명':
                        try:
                            self.drag = (self.win.cursor(), self.win.rect())
                        except Exception:
                            self.drag = None
                elif ev.type == pygame.MOUSEBUTTONUP and ev.button == 1:
                    if self.drag:
                        self.remember_pos()
                    self.drag = None
            if self.drag:
                try:
                    (cx0, cy0), (wx0, wy0) = self.drag
                    cx, cy = self.win.cursor()
                    self.win.move(wx0 + cx - cx0, wy0 + cy - cy0)
                except Exception:
                    self.drag = None
            if self.hidden:                                          # 창이 숨어 있으면 키를 직접 확인 (다른 창에서도 동작)
                toks = self.keymap.get('vcam', [])
                dn = any(self.win.key_down(x) for x in toks)
                if dn and not self.hot_prev:
                    self.vcam_key()
                self.hot_prev = dn
            raw, rt = self.tracker.get()
            have = raw is not None and (now - rt) < 0.6 and self.tracker.enabled
            self.cal_step(raw, have, dt)
            mo = self.motion
            mo.pad, mo.full = bool(self.S.get('pad', False)), bool(self.S.get('full', True))
            self.hands.enabled = bool(self.S.get('hand', True)) and not mo.pad                 # 패드를 들 땐 손을 안 찾음
            mo.hand_in, mo.hand_front = self.hands.get()
            hand_frames += 1 if mo.hand_in else 0
            mo.voice = self.mic.get() if self.mic.on else None
            mo.update(raw, have, t, t, dt, self.S['mirror'])
            mo.p['fox'] = 1.0 if self.S.get('fox', True) else 0.0
            self.rig.set_face_scale(mo.p['full'] >= 0.999)
            # 그리기
            bg = BGS[self.S['bg']][1]
            fb = self.rig.render(mo.p, bg)
            self.screen.blit(pygame.image.frombuffer(fb, (self.rig.W, self.rig.H), 'RGBX'), (0, 0))
            if self.vcam.on:
                self.vcam.send(self.screen)                     # 글자(도움말) 넣기 전에 보냄
            if self.rb is not None:
                self.draw_rebind()
            elif self.cal.on:
                self.draw_cal()
            elif self.help_until > now:
                self.draw_help()
            elif self.S.get('help', True) and self.tracker.enabled and self.tracker.status != 'ok':
                self.draw_text_box([self.status_text()], 8, 0, self.font_small, bottom=True)
            msg, until = self.toast
            if msg and until > now:
                fs = self.font.render(msg, True, (255, 255, 255))
                box = pygame.Surface((fs.get_width() + 24, fs.get_height() + 12), pygame.SRCALPHA)
                box.fill((20, 16, 36, 190))
                bx = (self.rig.W - box.get_width()) // 2
                by = self.rig.H - box.get_height() - 16
                self.screen.blit(box, (bx, by))
                self.screen.blit(fs, (bx + 12, by + 6))
            pygame.display.flip()
            frames += 1
            tracked_frames += 1 if have else 0
            if selftest and t > 12.0:
                pygame.image.save(self.screen, selftest + '.png')
                rep = dict(status=self.tracker.status, error=self.tracker.error, cam_fps=self.tracker.fps,
                           frames=frames, draw_fps=frames / t, tracked_frames=tracked_frames, hand_status=self.hands.status, hand_error=self.hands.error,
                           hand_fps=self.hands.fps, hand_frames=hand_frames, hand_stat=self.hands.stat,
                           params={k: round(float(v), 3) for k, v in self.motion.p.items() if isinstance(v, (int, float))}, raw=raw)
                with open(selftest + '.json', 'w', encoding='utf-8') as f:
                    json.dump(rep, f, ensure_ascii=False, indent=1, default=str)
                running = False
        if selftest:
            self.tracker.running = self.hands.running = False
            pygame.quit()
            return
        if self.hidden:
            self.win.show(True)
        self.remember_pos()
        save_settings(self.S)
        self.tracker.running = self.hands.running = False
        self.mic.stop()
        self.vcam.stop()
        pygame.quit()


def main():
    App().run()


if __name__ == '__main__':
    main()
