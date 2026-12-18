# 마이크 립싱크 + 가상 카메라 (둘 다 없어도 프로그램은 그대로 돌아감)
import math, threading, time

import numpy as np


class Mic:
    """마이크 소리 크기 -> 입 벌림 (0~1), 소리 높낮이 -> 이/오 모양"""

    def __init__(self):
        self.on = False
        self.level = 0.0          # 0~1 입 벌림
        self.round = 0.0          # 오/우 쪽
        self.wide = 0.0           # 이 쪽
        self.error = ''
        self.stream = None
        self.floor = -55.0        # 주변 소음 (자동으로 맞춰짐)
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
                # 소리 높낮이: 낮은 소리 많으면 오/우, 높은 소리 많으면 이
                rnd = wid = 0.0
                if lv > 0.05:
                    sp = np.abs(np.fft.rfft(x * np.hanning(len(x))))
                    f = np.fft.rfftfreq(len(x), 1.0 / sr)
                    lo = sp[(f > 250) & (f < 900)].sum()
                    hi = sp[(f > 1800) & (f < 4000)].sum()
                    r = hi / (lo + 1e-6)
                    rnd = min(max((0.12 - r) / 0.08, 0.0), 1.0)
                    wid = min(max((r - 0.35) / 0.3, 0.0), 1.0)
                with self.lock:
                    self.level = lv
                    self.round += (rnd - self.round) * 0.3
                    self.wide += (wid - self.wide) * 0.3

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
            return self.level, self.round, self.wide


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
