# 고음 시험 자료(GTSinger, 비상업 연구용): 바꿀 노래 = 제일 높은 노래 3개, 목소리 = 말 녹음(ref0~2) / 같은 사람의 고음 노래(ref3~5)
import collections, json, numpy as np, librosa, soundfile as sf, parselmouth
from concurrent.futures import ThreadPoolExecutor
from huggingface_hub import HfApi, hf_hub_download
R = 'GTSinger/GTSinger'; G = collections.defaultdict(list)
for f in HfApi().list_repo_files(R, repo_type='dataset'):
    p = f.split('/')
    if f.endswith('.wav') and p[0] in ('Korean', 'Japanese', 'English') and len(p) == 6: G[tuple(p[:5])].append(f)
get = lambda f: librosa.load(hf_hub_download(R, f, repo_type='dataset'), sr=44100)[0]
def top(k):
    try:
        o = []
        for f in sorted(G[k])[1:9:3]: q = parselmouth.Sound(get(f).astype(float), 44100).to_pitch(.01, 100, 1300).selected_array['frequency']; o.append(q[q > 0])
        o = np.concatenate(o); return k, float(np.percentile(o, 50)), float(np.percentile(o, 90))
    except Exception as e: return k, 0, 0
K = [k for k in sorted(G) if 'peech' not in k[4] and len(G[k]) >= 6]; rng = np.random.default_rng(0); by = collections.defaultdict(list); [by[k[:2]].append(k) for k in K]; pick = [k for s in by.values() for k in [s[i] for i in rng.permutation(len(s))[:14]]]; print('고음 자료', len(K), len(pick), [ '/'.join(s) for s in by])
with ThreadPoolExecutor(12) as x: T = sorted(x.map(top, pick), key=lambda t: -t[2])
for t in T[:12]: print('고음 높은 노래', '/'.join(t[0]), round(t[1]), round(t[2]))
def cat(k, sec):
    o = []; t = 0
    for f in sorted(G[k]):
        y = librosa.effects.trim(get(f), top_db=40)[0]; o += [y, np.zeros(6000, np.float32)]; t += len(y) / 44100
        if t >= sec: break
    y = np.concatenate(o)[:int(44100 * (sec + 2))]; return y / abs(y).max() * .7
songs = []; used = set()
for t in T:
    if t[0][1] in used: continue
    songs.append(t); used.add(t[0][1])
    if len(songs) == 3: break
who = [s for s in by if s[1] not in used and any(k[:2] == s and 'peech' in k[4] for k in G)]; who = sorted(who, key=lambda s: (s[0] != 'Korean', 'Tenor' not in s[1]))[:3]; M = {'songs': ['/'.join(s[0]) for s in songs], 'who': ['/'.join(w) for w in who]}
from parselmouth.praat import call
def lift(y, hz):  # 목소리 색은 두고 음만 올려서, 높은 음(위 10%)이 hz 가 되게
    s = parselmouth.Sound(y.astype(float), 44100); q = s.to_pitch(.01, 100, 1300).selected_array['frequency']; k = hz / np.percentile(q[q > 0], 90); a = call(s, 'To Manipulation', .01, 100, 1300); t = call(a, 'Extract pitch tier'); call(t, 'Multiply frequencies', s.xmin, s.xmax, k); call([t, a], 'Replace pitch tier'); z = call(a, 'Get resynthesis (overlap-add)').values[0]; print('고음 올림', round(12 * np.log2(k), 1), '반음, 가운데', round(float(np.percentile(q[q > 0], 50) * k))); return z / abs(z).max() * .7
for i, s in enumerate(songs): sf.write(f'song{i}.wav', lift(cat(s[0], 11), 850), 44100, 'PCM_16')
for i, w in enumerate(who):
    sp = [k for k in sorted(G) if k[:2] == w and 'peech' in k[4] and len(G[k]) > 3]; hi = [t for t in T if t[0][:2] == w]; sf.write(f'ref{i}.wav', cat(sp[0], 9), 44100, 'PCM_16'); sf.write(f'ref{i + 3}.wav', cat(hi[0][0], 9), 44100, 'PCM_16'); sf.write(f'chk{i}.wav', np.concatenate([cat(hi[1][0], 9), cat(sp[-1], 6)]), 44100, 'PCM_16'); print('고음 목소리', i, w, '고음 노래', '/'.join(hi[0][0]), round(hi[0][1]), round(hi[0][2]))
json.dump(M, open('meta.json', 'w')); print('고음', M)
