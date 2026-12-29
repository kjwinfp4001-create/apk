# 목소리마다 어디까지 높이 부를 수 있나: 앱 코드로 만든 노래의 거친 비율을 "나온 음(Hz)" 과 "내 평소 말 높이보다 몇 반음 위" 로 재기
import sys, os, re, subprocess, collections, numpy as np, librosa, torch, parselmouth
I = sys.argv[1]; os.makedirs('o', exist_ok=True); V = [f'ref{i}.wav' for i in range(3)] + [f'../b/r{i}_6.wav' for i in range(6)]
for i, p in enumerate(V):
    import soundfile as sf; sf.write(f'v{i}.wav', librosa.load(p, sr=24000)[0][:24000 * 9], 24000, 'PCM_16')
q = subprocess.run(['../jogyo/tools/enginetest/build/install/t/bin/t', f'song{I}.wav', I] + [f'v{i}.wav' for i in range(9)], env={**os.environ, 'HIGH': '1', 'M': os.getcwd() + '/m'}, capture_output=True, text=True); print(q.stderr[-500:], q.stdout, flush=True); D = [l.split() for l in q.stdout.splitlines() if l.startswith('고음 앱')]
try: mos = torch.hub.load('singmos', 'singmos_pro', source='local')
except Exception as e: print('품질 못 잼', e); mos = lambda *a: 0
ld = lambda p, sr: librosa.load(p, sr=sr)[0]
@torch.no_grad()
def Q(y): return float(mos(torch.tensor(y[:256000])[None], torch.tensor([min(len(y), 256000)])))
def P(y):
    s = parselmouth.Sound(y.astype(float), 24000); p = s.to_pitch_ac(.01, 75, 14, True, .03, .45, .01, .5, .14, 1300); h = s.to_harmonicity_cc(.01, 75, .1, 1.); return p.selected_array['frequency'], np.array([h.get_value(t) for t in p.xs()])
f, h = P(ld(f'song{I}.wav', 24000)); hz = [0, 350, 400, 450, 500, 550, 600, 650, 700, 750, 800, 900, 1300]; A = []; B = []
print('고음 원곡', I, [round(float(z)) for z in np.percentile(f[f > 0], [5, 50, 90, 97])], 'HNR10 아래 %.2f' % np.mean(h[f > 0] < 10), '품질 %.2f' % Q(ld(f'song{I}.wav', 16000)))
for l in D:
    s, v, k, sd = l[2].split('_'); med, app = float(l[3]), float(l[4]); g, h2 = P(ld(f'o/{l[2]}.wav', 24000)); n = min(len(f), len(g)); ok = (f[:n] > 0) & (h[:n] > 12); t = f[:n] * 2 ** (-int(k) / 12); bad = np.where(g[:n] > 0, h2[:n], 0) < 10; z = Q(ld(f'o/{l[2]}.wav', 16000)); B.append((app, bad[ok].mean()))
    print('고음 하나', s, v, '말높이 %d 키 -%s 시드%s' % (med, k, sd), '품질 %.2f 거침 %.2f 앱이 잰 거침 %.2f' % (z, bad[ok].mean(), app), l[5] + '초', '|', ' '.join('%d:%s' % (a, '%.2f' % bad[q].mean() if (q := ok & (t >= a) & (t < b)).sum() > 15 else '-') for a, b in zip(hz, hz[1:])), flush=True)
print('고음 앱 재기와 맞는 정도 %.2f' % np.corrcoef(np.array(B).T)[0, 1])
#
