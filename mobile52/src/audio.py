"""audio.py - numpy로 음악/효과음을 직접 합성하는 오디오 매니저 (외부 음원 파일 불필요)"""
import math
import random

import pygame

try:
    import numpy as np
except ImportError:      # numpy가 없으면 무음으로 동작
    np = None

SR = 22050


def _t(n):
    return np.arange(n) / SR


def osc(freq, n, kind="sine"):
    f = np.full(n, freq, dtype=float) if np.isscalar(freq) else freq
    ph = np.cumsum(f) / SR
    if kind == "sine":
        return np.sin(2 * np.pi * ph)
    if kind == "tri":
        return 2 * np.abs(2 * (ph % 1) - 1) - 1
    if kind == "saw":
        return 2 * (ph % 1) - 1
    if kind == "square":
        return np.sign(np.sin(2 * np.pi * ph))
    if kind == "soft":      # 부드러운 배음
        return np.sin(2 * np.pi * ph) + 0.35 * np.sin(4 * np.pi * ph) + 0.15 * np.sin(6 * np.pi * ph)
    return np.sin(2 * np.pi * ph)


def env(n, attack=0.01, decay=6.0):
    t = _t(n)
    a = np.minimum(1.0, t / max(attack, 1e-4))
    return a * np.exp(-t * decay)


def lowpass(x, k):
    k = max(1, int(k))
    return np.convolve(x, np.ones(k) / k, mode="same")


def note(freq, dur, kind="sine", amp=0.3, attack=0.01, decay=4.0):
    n = int(dur * SR)
    return osc(freq, n, kind) * env(n, attack, decay) * amp


def add(out, x, start):
    s = int(start * SR)
    e = min(len(out), s + len(x))
    if s < len(out) and e > s:
        out[s:e] += x[:e - s]


def reverb(x, taps=((0.19, 0.38), (0.31, 0.28), (0.47, 0.2))):
    y = x.copy()
    for d, g in taps:
        y += np.roll(x, int(d * SR)) * g
    return y


def mix(*arrs):
    n = max(len(a) for a in arrs)
    out = np.zeros(n)
    for a in arrs:
        out[:len(a)] += a
    return out


def to_sound(mono, vol=0.8, stereo_delay=0.011):
    mono = mono / (np.max(np.abs(mono)) + 1e-9) * vol
    r = np.roll(mono, int(stereo_delay * SR))
    arr = np.stack([mono, r], axis=1)
    arr = np.ascontiguousarray((arr * 32767).astype(np.int16))
    return pygame.sndarray.make_sound(arr)


# ------------------------------------------------------------------ 음악
TRACKS = {
    "prologue": dict(root=220, bpm=64, steps=64, scale=[0, 3, 5, 7, 10, 12, 15], chords=[[0, 7, 12, 15], [-4, 3, 8, 12], [-2, 5, 10, 14], [-5, 2, 7, 12]],
                     wave="soft", arp=0.5, pad=0.5, bass=0.25, drums=0),
    "s1": dict(root=262, bpm=104, steps=64, scale=[0, 2, 4, 7, 9, 12, 14, 16], chords=[[0, 4, 7], [-3, 0, 4], [-7, -3, 0], [-5, -1, 2]],
               wave="tri", arp=0.85, pad=0.35, bass=0.4, drums=1),
    "s2": dict(root=147, bpm=114, steps=64, scale=[0, 2, 3, 5, 7, 9, 10, 12], chords=[[0, 7, 15], [-2, 5, 10], [3, 10, 15], [-5, 2, 7]],
               wave="soft", arp=0.8, pad=0.4, bass=0.6, drums=1, pulse=True),
    "s3": dict(root=110, bpm=78, steps=64, scale=[0, 1, 3, 6, 7, 10, 12, 13], chords=[[0, 6, 12], [1, 7, 13], [-2, 4, 10], [0, 6, 11]],
               wave="saw", arp=0.3, pad=0.55, bass=0.55, drums=0, drone=True),
    "s4": dict(root=110, bpm=150, steps=64, scale=[0, 2, 3, 5, 7, 8, 10, 12, 14, 15], chords=[[0, 7, 12], [-4, 3, 8], [-2, 5, 10], [-5, 2, 7]],
               wave="saw", arp=0.95, pad=0.3, bass=0.8, drums=2, pulse=True),
    "s5": dict(root=196, bpm=70, steps=64, scale=[0, 2, 5, 7, 9, 12, 14, 17], chords=[[0, 7, 14], [-3, 4, 9], [-5, 2, 7], [-7, 0, 5]],
               wave="sine", arp=0.4, pad=0.6, bass=0.2, drums=0),
    "trueend": dict(root=196, bpm=66, steps=64, scale=[0, 2, 4, 7, 9, 12, 14, 16], chords=[[0, 4, 7, 12], [-5, -1, 2, 7], [-3, 0, 4, 9], [-7, -3, 0, 5]],
                    wave="soft", arp=0.65, pad=0.6, bass=0.3, drums=0),       # 임시 엔딩곡
    "ending": dict(root=175, bpm=76, steps=64, scale=[0, 2, 4, 7, 9, 12, 14, 16], chords=[[0, 4, 7, 12], [-3, 0, 4, 9], [-7, -3, 0, 5], [-5, -1, 2, 7]],
                   wave="soft", arp=0.7, pad=0.55, bass=0.3, drums=0),
}


def build_track(name, spec, seed=1):
    rnd = random.Random(seed)
    step = 60.0 / spec["bpm"] / 2
    n = int(spec["steps"] * step * SR)
    out = np.zeros(n)
    f = lambda semi: spec["root"] * 2 ** (semi / 12.0)
    for c in range(spec["steps"] // 8):
        ch = spec["chords"][c % len(spec["chords"])]
        for semi in ch:
            pd = note(f(semi), step * 8.5, "soft" if spec["wave"] != "saw" else "tri", 0.10 * spec["pad"], 0.4, 0.5)
            add(out, pd, c * 8 * step)
        add(out, note(f(ch[0] - 12), step * 7.5, "sine", 0.35 * spec["bass"], 0.02, 1.2), c * 8 * step)
    for i in range(spec["steps"]):
        if rnd.random() < spec["arp"]:
            semi = spec["scale"][rnd.randrange(len(spec["scale"]))] + 12 * rnd.choice((0, 0, 1))
            add(out, note(f(semi), step * 2.5, spec["wave"], 0.13, 0.005, 5), i * step)
        if spec.get("pulse") and i % 2 == 0:
            ch = spec["chords"][(i // 8) % len(spec["chords"])]
            add(out, note(f(ch[0] - 12), step * 0.9, "saw", 0.16 * spec["bass"], 0.005, 9), i * step)
        if spec["drums"] and i % 4 == 0:
            kick = osc(np.linspace(130, 45, int(0.16 * SR)), int(0.16 * SR)) * env(int(0.16 * SR), 0.002, 14) * 0.5
            add(out, kick, i * step)
        if spec["drums"] == 2 and i % 8 == 4:
            sn = np.random.RandomState(i).randn(int(0.12 * SR)) * env(int(0.12 * SR), 0.001, 22) * 0.25
            add(out, sn, i * step)
        if spec["drums"] and i % 2 == 1:
            hh = np.random.RandomState(i + 7).randn(int(0.03 * SR)) * env(int(0.03 * SR), 0.0005, 80) * 0.06
            add(out, hh, i * step)
    if spec.get("drone"):
        d = osc(spec["root"] / 2, n, "saw") * 0.06 * (0.6 + 0.4 * np.sin(2 * np.pi * _t(n) * 0.25))
        out += lowpass(d, 40)
    out = reverb(out)
    return to_sound(out, 0.7)


def build_hidden():
    n = int(24 * SR)
    t = _t(n)
    rnd = np.random.RandomState(5)
    out = np.zeros(n)
    for fr, a in ((41.2, 0.5), (43.7, 0.4), (58.3, 0.25), (61.7, 0.2), (87.3, 0.12)):
        trem = 0.65 + 0.35 * np.sin(2 * np.pi * t * (0.13 + fr / 900))
        out += osc(fr + 2 * np.sin(2 * np.pi * t * 0.07), n, "saw") * a * 0.25 * trem
    out = lowpass(out, 14)
    for _ in range(10):                      # 불규칙한 저음 충격과 유령 같은 고음
        s = rnd.uniform(0, 22)
        add(out, osc(np.linspace(90, 30, int(0.7 * SR)), int(0.7 * SR)) * env(int(0.7 * SR), 0.005, 4) * 0.6, s)
    for _ in range(7):
        s = rnd.uniform(0, 22)
        add(out, note(rnd.choice((1760, 2093, 1397)) * (1 + rnd.uniform(-0.03, 0.03)), 0.5, "sine", 0.05, 0.1, 3), s)
    for _ in range(14):                      # 갑작스러운 무음
        s = int(rnd.uniform(0, 23.7) * SR)
        out[s:s + int(rnd.uniform(0.04, 0.18) * SR)] *= 0.03
    return to_sound(out, 0.75)


# ------------------------------------------------------------------ 효과음
def noise(dur, decay=8, k=1, amp=1.0):
    n = int(dur * SR)
    x = np.random.RandomState(int(dur * 1000) + k).randn(n)
    x = lowpass(x, k) if k > 1 else x
    return x * env(n, 0.002, decay) * amp


def sweep(f0, f1, dur, kind="sine", decay=5, amp=0.5):
    n = int(dur * SR)
    return osc(np.linspace(f0, f1, n), n, kind) * env(n, 0.005, decay) * amp


def twisted_cry(seed=11, dur=1.9, reverse=False):
    """기괴하게 뒤틀린 고래 울음: 고래의 음 이동 + 제멋대로 튀는 음높이 + 링 변조 + 비트 크러시 + 끊기는 반복"""
    rnd = np.random.RandomState(seed)
    n = int(dur * SR)
    t = _t(n)
    base = np.interp(t, [0, 0.25, 0.8, 1.2, dur], [95, 520, 140, 880, 55])
    steps = np.repeat(rnd.uniform(0.55, 1.8, 28), n // 28 + 1)[:n]
    f = base * steps * (1 + 0.09 * np.sin(2 * np.pi * t * 7.3) + 0.05 * np.sin(2 * np.pi * t * 31))
    v = (osc(f, n, "soft") + 0.7 * osc(f * 1.5 + 40 * np.sin(2 * np.pi * t * 3), n, "saw")
         + 0.6 * osc(f * 0.5, n, "sine") + 0.4 * osc(f * 2.37, n, "square"))
    v = v * (0.55 + 0.45 * np.sin(2 * np.pi * t * (70 + 55 * np.sin(2 * np.pi * t * 2.3))))
    v = np.round(v / (np.max(np.abs(v)) + 1e-9) * 7) / 7
    ch, parts = int(0.07 * SR), []
    for i in range(0, n, ch):
        seg = v[i:i + ch]
        parts.append(seg)
        if rnd.random() < 0.25:
            parts.append(seg)
    v = np.concatenate(parts)
    v = np.pad(v, (0, max(0, n - len(v))))[:n]
    v = np.tanh(v * env(n, 0.02, 1.1) * 2.4)
    return v[::-1].copy() if reverse else v


def build_sfx():
    S = {}
    S["jump"] = sweep(280, 720, 0.2, "tri", 5)
    S["splash"] = mix(noise(0.28, 9, 6, 0.8), sweep(500, 200, 0.2, "sine", 8, 0.2))
    d = sweep(520, 140, 0.32, "sine", 4, 0.45)
    for i in range(5):
        add(d, note(900 + i * 150, 0.05, "sine", 0.25, 0.002, 40), 0.05 + i * 0.05)
    S["dive"] = d
    S["dash"] = mix(noise(0.3, 6, 18, 1.4), sweep(180, 1000, 0.3, "saw", 7, 0.35))
    S["hit"] = mix(sweep(150, 45, 0.3, "sine", 7, 0.9), noise(0.25, 12, 3, 0.7))
    S["dodge"] = sweep(1200, 1900, 0.07, "sine", 25, 0.35)
    ar = np.zeros(int(1.1 * SR))
    for i, fr in enumerate((660, 880, 1100, 1320, 1760)):
        add(ar, note(fr, 0.6, "soft", 0.3, 0.003, 4), i * 0.1)
    S["artifact"] = reverb(ar, ((0.12, 0.4), (0.23, 0.25)))
    boss = osc(70 + 8 * np.sin(2 * np.pi * _t(int(0.6 * SR)) * 9), int(0.6 * SR), "saw") * env(int(0.6 * SR), 0.05, 3) * 0.6
    S["boss"] = mix(lowpass(boss, 6), noise(0.5, 5, 10, 0.5))
    S["explosion"] = mix(noise(0.7, 5, 14, 1.4), sweep(80, 30, 0.6, "sine", 4, 0.9))
    S["warn"] = np.concatenate([sweep(900, 900, 0.07, "square", 12, 0.25), np.zeros(int(0.04 * SR)), sweep(900, 900, 0.07, "square", 12, 0.25)])
    S["talk_dolphin"] = sweep(620, 760, 0.05, "tri", 14, 0.4)
    S["talk_whale"] = sweep(150, 120, 0.1, "soft", 10, 0.5)
    S["talk_shrimp"] = sweep(900, 700, 0.04, "square", 20, 0.22)
    S["talk_crab"] = sweep(480, 340, 0.05, "square", 16, 0.25)
    S["talk_octopus"] = sweep(330, 260, 0.06, "tri", 14, 0.4)
    S["talk_none"] = sweep(440, 440, 0.03, "sine", 20, 0.18)
    wn = int(2.2 * SR)
    S["whale"] = reverb(osc(np.linspace(110, 78, wn) * (1 + 0.02 * np.sin(2 * np.pi * _t(wn) * 5)), wn, "soft") * env(wn, 0.4, 1.2) * 0.6)
    S["scare"] = mix(noise(1.0, 2.0, 1, 1.0), sweep(1500, 1560, 1.0, "saw", 2.0, 0.6), sweep(90, 70, 1.0, "square", 1.5, 0.7), sweep(2300, 400, 1.0, "saw", 1.5, 0.3))
    S["scare_cry"] = twisted_cry(11, 1.9)
    S["scare_cry2"] = twisted_cry(23, 2.2, True)
    ln = int(1.8 * SR)
    S["light"] = reverb(osc(np.linspace(300, 2400, ln), ln, "sine") * (0.6 + 0.4 * np.sin(2 * np.pi * _t(ln) * 9))
                        * env(ln, 0.3, 1.4) * 0.5)
    S["select"] = sweep(800, 800, 0.04, "tri", 30, 0.35)
    S["confirm"] = sweep(560, 940, 0.12, "tri", 12, 0.4)
    S["glitch"] = np.repeat(np.random.RandomState(3).randn(40), 70) * 0.5
    S["heal"] = sweep(500, 1000, 0.2, "sine", 6, 0.3)
    S["bubble"] = sweep(700, 1200, 0.06, "sine", 25, 0.2)
    S["error"] = mix(sweep(60, 90, 0.4, "saw", 4, 0.4), np.repeat(np.random.RandomState(8).randn(30), 150) * 0.25)
    return {k: v for k, v in S.items()}


class Audio:
    def __init__(self, save):
        self.save = save
        self.ok = False
        self.music_name = None
        self.duck = 1.0
        self.cut_t = 0.0
        self.file_on = False                  # 진엔딩 등: 파일 음악(mp3)을 그대로 재생 중
        self.file_clock = 0.0                 # 음악 파일 재생 시간(초) — 재생기 시계를 못 쓸 때의 대체 시계
        self.fake_clock = False               # 테스트용: 실제 재생 위치 대신 dt로만 센다
        self.tracks = {}
        self.sfx = {}
        self.mch = None
        if np is None:
            print("[audio] numpy가 없어 소리가 꺼집니다. (pip install numpy)")
            return
        try:
            from touch import MOBILE
            if MOBILE and pygame.mixer.get_init():
                pygame.mixer.quit()     # 큰 버퍼로 다시 열어 소리 끊김을 줄인다
            pygame.mixer.pre_init(SR, -16, 2, 2048 if MOBILE else 512)
            if not pygame.mixer.get_init():
                pygame.mixer.init()
            freq = pygame.mixer.get_init()[0]
            globals()["SR"] = freq
            pygame.mixer.set_num_channels(16)
            self.mch = pygame.mixer.Channel(0)
            for k, spec in TRACKS.items():
                self.tracks[k] = build_track(k, spec, seed=len(k) * 7 + 3)
            self.tracks["hidden"] = build_hidden()
            for k, arr in build_sfx().items():
                self.sfx[k] = to_sound(arr, 0.9, 0.0)
            self.ok = True
        except Exception as e:
            print("[audio] 초기화 실패, 소리 없이 실행합니다:", e)

    def vol(self):
        st = self.save.settings
        return st["master"] * st["music"] * self.duck

    def apply_volumes(self):
        if self.ok and self.mch:
            self.mch.set_volume(self.vol())
            if self.file_on:
                pygame.mixer.music.set_volume(self.vol())

    # ---- 음악 파일(mp3) 재생: 합성 곡 대신 제공된 파일을 그대로 쓴다
    def play_file(self, path):
        self.stop_music()
        self.file_on, self.file_clock = True, 0.0
        if not self.ok:
            return False
        try:
            pygame.mixer.music.load(path)
            pygame.mixer.music.set_volume(self.vol())
            pygame.mixer.music.play()
            return True
        except Exception as e:
            print("[audio] 음악 파일을 재생하지 못했어요:", e)
            return False

    def file_time(self):
        """재생 중인 음악 파일의 현재 위치(초). 재생 중이 아니면 None."""
        if not self.file_on:
            return None
        if self.ok and not self.fake_clock:
            try:
                pos = pygame.mixer.music.get_pos()
                if pos >= 0 and pygame.mixer.music.get_busy():
                    return pos / 1000.0
            except Exception:
                pass
        return self.file_clock

    def play(self, name, vol=1.0):
        if not self.ok:
            return
        s = self.sfx.get(name)
        if s is None:
            return
        ch = pygame.mixer.find_channel()
        if ch:
            ch.set_volume(self.save.settings["master"] * self.save.settings["sfx"] * vol)
            ch.play(s)

    def music(self, name, fade=0.5):
        if not self.ok or name == self.music_name:
            return
        self.music_name = name
        self.file_on = False
        if self.ok:
            pygame.mixer.music.stop()
        self.mch.stop()
        if name and name in self.tracks:
            self.mch.set_volume(self.vol())
            self.mch.play(self.tracks[name], loops=-1, fade_ms=int(fade * 1000))

    def fade_music(self, secs=2.0):
        """배경 음악을 천천히 줄이며 끈다."""
        self.music_name = None
        if self.ok:
            self.mch.fadeout(int(secs * 1000))

    def stop_music(self):
        self.music_name = None
        self.file_on = False
        if self.ok:
            self.mch.stop()
            try:
                pygame.mixer.music.stop()
            except Exception:
                pass

    def cut(self, dur=0.15):
        self.cut_t = dur
        self.duck = 0.0
        self.apply_volumes()

    def update(self, dt):
        if self.file_on:
            self.file_clock += dt
        if self.cut_t > 0:
            self.cut_t -= dt
            if self.cut_t <= 0:
                self.duck = 1.0
                self.apply_volumes()
