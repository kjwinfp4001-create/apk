# 폰용 파일로 앱과 같은 순서대로 노래를 바꿔 보고 시간을 잼
import sys, os, json, time, numpy as np, onnxruntime as ort, librosa, soundfile as sf
def ola(f):
    T = f.shape[0]; y = np.zeros(T * 480 + 1440); e = y.copy(); w = np.hanning(1921)[:-1] ** 2
    for t in range(T): y[t * 480:t * 480 + 1920] += f[t]; e[t * 480:t * 480 + 1920] += w
    return (y / np.maximum(e, 1e-8))[720:-720]
def S(p): o = ort.SessionOptions(); o.intra_op_num_threads = 4; t = time.time(); s = ort.InferenceSession(p, o, providers=['CPUExecutionProvider']); print('폰용 여는 시간', p, round(time.time() - t, 1), flush=True); return s
def f0bins(f, up): c = np.clip(np.rint(1200 * np.log2(np.maximum(f, 32.7031956625) / 32.7031956625) / 20 + 1) + (f > 0) * up * 60, 1, 360).astype(np.int64); c[f <= 0] = 0; return c
fit = lambda a, n: np.pad(a, [(0, max(0, n - len(a)))] + [(0, 0)] * (a.ndim - 1))[:n]
if __name__ == '__main__':
    F = json.load(open('f0.json')); N = len(json.load(open('meta.json'))['who']); os.makedirs('o', exist_ok=True); hear, mel, cond = S(sys.argv[1]), S('raw_mel/mel.onnx'), S('raw_cond/cond.onnx'); flows = {}; vocs = {}
    H = lambda y: hear.run(None, {'y': fit(librosa.resample(y, orig_sr=24000, target_sr=16000), 480000)[None].astype(np.float32)})[0][0]; L = lambda p: librosa.load(p, sr=24000)[0]
    for a in sys.argv[2:]:
        n, fl, vo, st = a.split(':'); fl = flows.setdefault(fl, None) or S(fl); vo = S(vo)
        for r in range(N):
            y = L(f'ref{r}.wav')[:24000 * 12]; fr = np.array(F[f'ref{r}']); P = mel.run(None, {'y': y[None]})[0]; k = P.shape[1]; hr = H(y)[:len(y) // 480 + 1]
            for s in range(N):
                if s == r: continue
                x = L(f'song{s}.wav')[:24000 * 16]; fs = np.array(F[f'song{s}']); up = int(np.clip(np.round((12 * np.log2(np.median(fr[fr > 0]) / np.median(fs[fs > 0])) + 4) / 12), -1, 1)); T = len(x) // 480
                t0 = time.time(); h = np.concatenate([fit(hr, k), fit(H(x)[:T + 1], T)])[None]; f = np.concatenate([f0bins(fit(fr, k), 0), f0bins(fit(fs, T), up)])[None]; c = cond.run(None, {'h': h, 'f': f})[0]; z = np.random.default_rng(0).standard_normal((1, T, 128)).astype(np.float32); t1 = time.time(); m = int(st)
                for i in range(m): z = z + fl.run(None, {'x': np.concatenate([P, z], 1), 'c': c, 't': np.array([[i / m, 1 / m]], np.float32)})[0][:, k:] / m
                t2 = time.time(); w = ola(vo.run(None, {'m': z})[0][0]); t3 = time.time(); sf.write(f'o/{n}_{s}_{r}.wav', w, 24000); print('폰용', n, s, r, '노래 %.0f초: 듣기 %.1f 만들기 %.1f 소리 %.1f' % (len(x) / 24000, t1 - t0, t2 - t1, t3 - t2), flush=True)
