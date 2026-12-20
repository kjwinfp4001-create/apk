# 마이크 립싱크 + 가상 카메라 (둘 다 없어도 프로그램은 그대로 돌아감)
import math, threading, time

import numpy as np


def formants(x, sr):
    """소리에서 모음 소리 높낮이(F1, F2)를 찾음 (LPC). 못 찾으면 None"""
    x = np.asarray(x, np.float64)
    x = x - x.mean()
    if len(x) < 256 or np.max(np.abs(x)) < 1e-5:
        return None
    x = np.append(x[0], x[1:] - 0.97 * x[:-1]) * np.hamming(len(x))
    order = int(sr / 1000) + 2
    r = np.correlate(x, x, 'full')[len(x) - 1:len(x) + order]
    if r[0] <= 0:
        return None
    r[0] *= 1.0001
    try:
        R = np.array([[r[abs(i - j)] for j in range(order)] for i in range(order)])
        a = np.linalg.solve(R, r[1:order + 1])
    except Exception:
        return None
    roots = np.roots(np.concatenate(([1.0], -a)))
    roots = roots[np.imag(roots) > 0.01]
    ang = np.arctan2(np.imag(roots), np.real(roots))
    fr = ang * sr / (2 * np.pi)
    bw = -sr / np.pi * np.log(np.abs(roots) + 1e-9)
    ok = (fr > 220) & (fr < 3600) & (bw < 450)
    fr = np.sort(fr[ok])
    if len(fr) < 2:
        return None
    return float(fr[0]), float(fr[1])


def vowel_shape(f1, f2):
    """(F1, F2) -> (입 크기 곱, 우/오 쪽, 이 쪽)"""
    cl = lambda v: min(max(v, 0.0), 1.0)
    openness = 0.4 + 0.6 * cl((f1 - 320.0) / 450.0)           # 아는 크게, 이·우는 작게
    rnd = cl((1250.0 - f2) / 450.0) * cl((700.0 - f1) / 250.0 + 0.4)    # 우·오: F2 낮음
    wid = cl((f2 - 1750.0) / 650.0) * cl((650.0 - f1) / 250.0 + 0.3)    # 이·에: F2 높음
    return openness, rnd, wid


class Mic:
    """마이크 소리 크기 -> 입 벌림 (0~1), 소리 높낮이 -> 이/오 모양"""

    def __init__(self):
        self.on = False
        self.level = 0.0          # 0~1 입 벌림
        self.round = 0.0          # 오/우 쪽
        self.wide = 0.0           # 이 쪽
        self.error = ''
        self.press = 0.0
        self.last_high = -9.0
        self.stream = None
        self.floor = -55.0        # 주변 소음 (자동으로 맞춰짐)
        self.buf = np.zeros(0, np.float32)
        self.fhist = []
        self.lock = threading.Lock()

    def start(self):
        if self.stream:
            return True
        try:
            import sounddevice as sd
            sr = 16000
            self.sr = sr

            def cb(indata, frames, ti, status):
                x = indata[:, 0].astype(np.float32)
                rms = float(np.sqrt(np.mean(x * x)) + 1e-9)
                db = 20 * math.log10(rms)
                # 소음 바닥: 조용하면 빨리 내려가고, 시끄러우면 아주 천천히 올라감
                if db < self.floor:
                    self.floor += (db - self.floor) * 0.2
                else:
                    self.floor += (db - self.floor) * 0.002
                self.floor = min(max(self.floor, -75.0), -25.0)
                t = (db - (self.floor + 6.0)) / 26.0
                t = min(max(t, 0.0), 1.0)
                lv = t * t * (3 - 2 * t)
                # 모음 구분: 소리에서 F1·F2를 찾아 입 모양 결정 (못 찾으면 예전 방식)
                self.buf = np.concatenate((self.buf, x))[-1024:]
                rnd = wid = 0.0
                opn = 1.0
                if lv > 0.05 and len(self.buf) >= 768:
                    ff = formants(self.buf, sr)
                    if ff is not None:
                        self.fhist.append(ff)
                        self.fhist = self.fhist[-3:]
                        f1 = float(np.median([a for a, _ in self.fhist]))
                        f2 = float(np.median([b for _, b in self.fhist]))
                        opn, rnd, wid = vowel_shape(f1, f2)
                    else:
                        sp = np.abs(np.fft.rfft(x * np.hanning(len(x))))
                        f = np.fft.rfftfreq(len(x), 1.0 / sr)
                        lo = sp[(f > 250) & (f < 900)].sum()
                        hi = sp[(f > 1800) & (f < 4000)].sum()
                        r = hi / (lo + 1e-6)
                        rnd = min(max((0.12 - r) / 0.08, 0.0), 1.0)
                        wid = min(max((r - 0.35) / 0.3, 0.0), 1.0)
                        opn = 0.6
                else:
                    self.fhist = []
                lv *= opn
                # 입 벌림: 열 때는 빠르게, 닫을 때는 살짝 천천히 (말할 때 자연스럽게)
                a_ = 0.75 if lv > self.level else 0.35
                with self.lock:
                    self.level += (lv - self.level) * a_
                    self.round += (rnd - self.round) * 0.4
                    self.wide += (wid - self.wide) * 0.4

            self.stream = sd.InputStream(channels=1, samplerate=sr, blocksize=512, dtype='float32', callback=cb)
            self.stream.start()
            self.on = True
            self.error = ''
            return True
        except Exception as e:
            self.stream = None
            self.on = False
            self.error = str(e)
            return False

    def stop(self):
        try:
            if self.stream:
                self.stream.stop()
                self.stream.close()
        except Exception:
            pass
        self.stream = None
        self.on = False
        self.level = self.round = self.wide = 0.0

    def get(self):
        with self.lock:
            now = time.time()
            if self.level > 0.35:
                self.last_high = now
            gap = (now - self.last_high) < 0.16 and self.level < 0.1       # ㅁㅂㅍ: 소리 사이 입술 딱 붙임
            self.press += ((1.0 if gap else 0.0) - self.press) * (0.6 if gap else 0.3)
            return self.level, self.round, self.wide, self.press


class VirtualCam:
    """창 그림을 가상 카메라로 보내기 (OBS Virtual Camera 필요)"""

    def __init__(self):
        self.cam = None
        self.size = None
        self.error = ''
        self.name = ''

    @property
    def on(self):
        return self.cam is not None

    def start(self, w, h):
        self.stop()
        try:
            import pyvirtualcam
            w2, h2 = w - (w % 2), h - (h % 2)
            self.cam = pyvirtualcam.Camera(width=w2, height=h2, fps=30, fmt=pyvirtualcam.PixelFormat.RGB)
            self.size = (w2, h2)
            self.name = self.cam.device
            self.error = ''
            self.last = 0.0
            return True
        except Exception as e:
            self.cam = None
            self.error = str(e)
            return False

    def stop(self):
        try:
            if self.cam:
                self.cam.close()
        except Exception:
            pass
        self.cam = None

    def send(self, surface):
        if not self.cam:
            return
        now = time.time()
        if now - self.last < 1.0 / 31:
            return
        self.last = now
        import pygame
        w, h = surface.get_size()
        if (w - (w % 2), h - (h % 2)) != self.size:
            if not self.start(w, h):
                return
        w2, h2 = self.size
        buf = pygame.image.tobytes(surface, 'RGB')
        fr = np.frombuffer(buf, np.uint8).reshape(h, w, 3)[:h2, :w2]
        try:
            self.cam.send(np.ascontiguousarray(fr))
        except Exception as e:
            self.error = str(e)
            self.stop()
