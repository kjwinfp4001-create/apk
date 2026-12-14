# 보스전 브금 2곡 만들기 (개발용 — 결과 ogg 파일만 exe에 넣음)
import sys, os
import numpy as np
from scipy.signal import lfilter, butter

SR = 44100
rng = np.random.default_rng(1)


def note(n):            # MIDI 번호 → 주파수
    return 440.0 * 2 ** ((n - 69) / 12)


def env(n, a, d, s, r, total):
    """ADSR (초)"""
    A, D, R = int(a * SR), int(d * SR), int(r * SR)
    hold = max(0, n - A - D)
    e = np.concatenate([np.linspace(0, 1, A, endpoint=False) if A else np.zeros(0),
                        np.linspace(1, s, D, endpoint=False) if D else np.zeros(0),
                        np.full(hold, s), np.linspace(s, 0, R)])
    return e[:total] if len(e) >= total else np.pad(e, (0, total - len(e)))


def saw(f, n, det=0.0):
    t = np.arange(n) / SR
    out = np.zeros(n)
    for dd in ([0.0] if det == 0 else [-det, 0.0, det]):
        ph = (t * f * (1 + dd) + rng.random()) % 1
        out += 2 * ph - 1
    return out / (1 if det == 0 else 3)


def square(f, n, pw=0.5):
    t = np.arange(n) / SR
    return np.where((t * f) % 1 < pw, 1.0, -1.0)


def sine(f, n, vib=0.0, vr=5.0):
    t = np.arange(n) / SR
    return np.sin(2 * np.pi * (f * t + vib * f / (2 * np.pi * vr) * np.sin(2 * np.pi * vr * t) / f * f))


def lp(x, fc):
    b, a = butter(2, min(0.99, fc / (SR / 2)), "low")
    return lfilter(b, a, x)


def hp(x, fc):
    b, a = butter(2, fc / (SR / 2), "high")
    return lfilter(b, a, x)


def kick(n=None, punch=1.0):
    n = n or int(0.4 * SR)
    t = np.arange(n) / SR
    f = 45 + 140 * np.exp(-t * 35)
    s = np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-t * 7)
    s += 0.4 * punch * rng.standard_normal(n) * np.exp(-t * 200)
    return np.tanh(s * 2.2) * 0.9


def snare(n=None):
    n = n or int(0.35 * SR)
    t = np.arange(n) / SR
    s = hp(rng.standard_normal(n), 1500) * np.exp(-t * 14) * 0.7
    s += np.sin(2 * np.pi * 190 * t) * np.exp(-t * 25) * 0.5
    return np.tanh(s * 1.8) * 0.7


def hat(open_=False):
    n = int((0.25 if open_ else 0.05) * SR)
    t = np.arange(n) / SR
    return hp(rng.standard_normal(n), 7000) * np.exp(-t * (12 if open_ else 80)) * 0.35


def place(buf, s, start):
    i = int(start * SR)
    j = min(len(buf), i + len(s))
    if j > i:
        buf[i:j] += s[:j - i]


def crush(x, bits=5, down=6):
    y = np.resize(np.repeat(x[::down], down), len(x))
    q = 2 ** bits
    return np.round(y * q) / q


def reverb(x, amt=0.25):
    out = x.copy()
    for d, g in ((0.029, 0.5), (0.037, 0.45), (0.051, 0.4), (0.067, 0.35), (0.083, 0.3), (0.11, 0.25)):
        k = int(d * SR)
        y = np.zeros_like(x); y[k:] = x[:-k] * g
        out += lp(y, 3500) * amt
    return out


def master(L):
    L = L / (np.abs(L).max() + 1e-9)
    L = np.tanh(L * 1.6) / np.tanh(1.6)
    return (L * 0.9)


# ---------------------------------------------------------------- 1곡: 응시 (1단계, 어둡고 묵직)
def track1():
    bpm = 128; beat = 60 / bpm; bar = beat * 4
    bars = 16
    n = int(bars * bar * SR) + SR
    drums = np.zeros(n); bass = np.zeros(n); pad = np.zeros(n); lead = np.zeros(n); fx = np.zeros(n)
    K = kick(); S = snare(); Hc = hat(); Ho = hat(True)
    # D 단조: D2=38
    bass_pat = [38, 38, 41, 38, 36, 38, 34, 33]
    chords = [[50, 53, 57], [46, 50, 53], [43, 46, 50], [45, 49, 52]]   # Dm Bb Gm A
    for b in range(bars):
        t0 = b * bar
        # 북
        if b >= 2:
            for k in (0, 2.5, 3.0) if b % 2 else (0, 2.0, 2.75):
                place(drums, K, t0 + k * beat)
            for k in (1, 3):
                place(drums, S, t0 + k * beat)
        for i in range(16):
            if b >= 1 and (i % 2 == 0 or rng.random() < 0.4):
                place(drums, Hc * (0.6 if i % 4 else 1.0), t0 + i * beat / 4)
        if b % 4 == 3:
            place(drums, Ho, t0 + 3.5 * beat)
        # 베이스 (8분음표)
        if b >= 2:
            for i, m in enumerate(bass_pat):
                L = int(beat / 2 * SR)
                s = saw(note(m), L) * env(L, 0.005, 0.1, 0.6, 0.05, L)
                s = lp(s, 380 + 250 * (b % 4 == 3))
                place(bass, np.tanh(s * 2.5) * 0.6, t0 + i * beat / 2)
        # 패드
        ch = chords[(b // 1) % 4]
        L = int(bar * SR)
        s = sum(saw(note(m), L, 0.006) for m in ch) / 3
        s = lp(s, 900) * env(L, 0.6, 0.2, 0.8, 0.6, L)
        place(pad, s * 0.35, t0)
        # 리드 (뒤 절반)
        if b >= 8:
            mel = [62, None, 65, 64, None, 62, 61, None] if b % 2 == 0 else [69, None, 67, None, 65, 64, None, 61]
            for i, m in enumerate(mel):
                if m is None:
                    continue
                L = int(beat / 2 * SR * 1.8)
                s = (square(note(m), L, 0.3) * 0.5 + sine(note(m + 12), L)) * env(L, 0.01, 0.15, 0.5, 0.2, L)
                place(lead, lp(s, 2600) * 0.22, t0 + i * beat / 2)
        # 지지직 (가끔)
        if b in (7, 11, 15):
            seg = int(beat * SR)
            st = int((t0 + 3 * beat) * SR)
            mixseg = (drums + bass)[st - seg:st].copy()
            g = crush(np.resize(mixseg[: seg // 4], seg), 4, 8) * 0.6
            fx[st:st + seg] += g[:len(fx[st:st + seg])]
    mix = drums * 0.75 + bass * 0.85 + reverb(pad, 0.3) * 1.7 + reverb(lead, 0.35) * 2.2 + fx
    return master(mix)


# ---------------------------------------------------------------- 2곡: 분노 (2단계, 빠르고 사나움)
def track2():
    bpm = 168; beat = 60 / bpm; bar = beat * 4
    bars = 24
    n = int(bars * bar * SR) + SR
    drums = np.zeros(n); bass = np.zeros(n); arp = np.zeros(n); pad = np.zeros(n); fx = np.zeros(n)
    K = kick(punch=1.4); S = snare(); Hc = hat(); Ho = hat(True)
    # E 프리지안: E2=40
    bass_pat = [40, 40, 41, 40, 43, 40, 41, 40, 40, 40, 46, 40, 45, 43, 41, 40]
    roots = [52, 53, 50, 48]       # E F D C
    for b in range(bars):
        t0 = b * bar
        for k in range(4):
            place(drums, K, t0 + k * beat)
        for k in (1, 3):
            place(drums, S, t0 + k * beat)
        if b % 4 == 3:
            for k in range(8):
                place(drums, S * (0.4 + 0.08 * k), t0 + 2 * beat + k * beat / 4)
        for i in range(16):
            place(drums, (Ho if i % 4 == 2 else Hc) * 0.8, t0 + i * beat / 4)
        # 베이스 16분
        for i, m in enumerate(bass_pat):
            L = int(beat / 4 * SR)
            s = (saw(note(m), L) + 0.5 * square(note(m - 12), L)) * env(L, 0.002, 0.05, 0.7, 0.02, L)
            s = lp(s, 600 + 500 * ((b // 2) % 2))
            place(bass, np.tanh(s * 3.5) * 0.55, t0 + i * beat / 4)
        # 아르페지오
        if b >= 4:
            r = roots[(b // 2) % 4]
            seq = [r, r + 3, r + 7, r + 12, r + 7, r + 3, r + 13, r + 7]
            for i in range(16):
                m = seq[i % 8] + 12
                L = int(beat / 4 * SR)
                s = square(note(m), L, 0.25) * env(L, 0.002, 0.06, 0.3, 0.03, L)
                place(arp, lp(s, 3200) * 0.18, t0 + i * beat / 4)
        # 합창 느낌 패드
        L = int(bar * SR)
        r = roots[(b // 2) % 4]
        s = sum(saw(note(m), L, 0.01) for m in (r - 12, r - 9, r - 5)) / 3
        s = lp(s, 1200) * env(L, 0.3, 0.2, 0.8, 0.4, L)
        place(pad, s * 0.3, t0)
        # 경보 사이렌
        if b % 8 == 0:
            L = int(bar * 2 * SR)
            t = np.arange(L) / SR
            f = 600 + 300 * np.sin(2 * np.pi * 0.8 * t)
            s = np.sin(2 * np.pi * np.cumsum(f) / SR) * env(L, 0.3, 0.3, 0.7, 0.8, L)
            place(fx, s * 0.12, t0)
        if b in (11, 23):
            seg = int(beat * 2 * SR); st = int((t0 + 2 * beat) * SR)
            src = (drums + bass)[st - seg:st].copy()
            g = crush(np.resize(src[: seg // 8], seg), 3, 10) * 0.6
            fx[st:st + seg] += g[:len(fx[st:st + seg])]
    mix = drums * 0.85 + bass * 0.85 + reverb(arp, 0.25) * 2.3 + reverb(pad, 0.3) * 1.6 + fx
    return master(mix)


def save(x, path):
    import wave
    x16 = (np.stack([x, x], 1) * 32000).astype(np.int16)
    with wave.open(path, "wb") as w:
        w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes(x16.tobytes())


if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else "."
    os.makedirs(out, exist_ok=True)
    save(track1(), os.path.join(out, "boss1.wav"))
    save(track2(), os.path.join(out, "boss2.wav"))
    print("ok")
