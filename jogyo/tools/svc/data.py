# 시험 자료: 한국어 가수(GTSinger, 비상업 연구용). 목표 목소리 = 그 가수가 '말한' 녹음, 바꿀 노래 = 다른 가수 노래
import collections, json, re, numpy as np, librosa, soundfile as sf
from huggingface_hub import HfApi, hf_hub_download
R = 'GTSinger/GTSinger'; n = [f for f in HfApi().list_repo_files(R, repo_type='dataset') if f.startswith('Korean/') and f.endswith('.wav')]
G = collections.defaultdict(list)
for f in n: p = f.split('/'); G[(p[1], p[2], p[3], p[4])].append(f)
who = sorted({k[0] for k in G}); print('자료 가수', who, sorted({k[3] for k in G}))
def cat(k, sec, gap=.15):
    o = []; t = 0
    for f in sorted(G[k]):
        y = librosa.load(hf_hub_download(R, f, repo_type='dataset'), sr=44100)[0]; o += [y, np.zeros(int(44100 * gap), np.float32)]; t += len(y) / 44100
        if t >= sec: break
    return np.concatenate(o)
meta = {'songs': [], 'who': who}
for i, w in enumerate(who):
    s = [k for k in sorted(G) if k[0] == w and 'peech' in k[3] and sum(1 for _ in G[k]) > 5]; c = [k for k in sorted(G) if k[0] == w and k[3] == 'Control_Group' and len(G[k]) > 5]
    y = cat(s[0], 12, .1); sf.write(f'ref{i}.wav', y / abs(y).max() * .7, 44100); y = cat(s[-1], 14); sf.write(f'chk{i}.wav', y, 44100)  # 목표 녹음 / 비교용 다른 말
    y = cat(c[len(c) // 2], 14); sf.write(f'song{i}.wav', y / abs(y).max() * .7, 44100); meta['songs'].append('/'.join(c[len(c) // 2])); print('자료', i, w, s[0], c[len(c) // 2], len(y) / 44100)
json.dump(meta, open('meta.json', 'w'))
