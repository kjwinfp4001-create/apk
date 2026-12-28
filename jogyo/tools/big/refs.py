# 한국어 화자: 공개 낭독(zeroth) 4명 + 가수가 말한 녹음(GTSinger, 고음질) 2명. 각각 6초쯤/12초쯤 녹음과, 닮음을 잴 다른 녹음
import collections, io, os, json, numpy as np, soundfile as sf, librosa, whisper
from datasets import load_dataset, Audio
from huggingface_hub import HfApi, hf_hub_download
S = collections.OrderedDict(); d = load_dataset('kresnik/zeroth_korean', split='test', streaming=True).cast_column('audio', Audio(decode=False))
for r in d:
    k = str(r['speaker_id']); S.setdefault(k, [])
    if sum(map(len, S[k])) < 24000 * 60: a, sr = sf.read(io.BytesIO(r['audio']['bytes'])); S[k].append(librosa.resample(a.astype(np.float32), orig_sr=sr, target_sr=24000))
    if sum(sum(map(len, v)) > 24000 * 50 for v in S.values()) >= 4: break
P = [v for v in S.values() if sum(map(len, v)) > 24000 * 50][:4]
R = 'GTSinger/GTSinger'; G = collections.defaultdict(list)
for f in HfApi().list_repo_files(R, repo_type='dataset'):
    if f.startswith('Korean/') and 'Paired_Speech' in f and f.endswith('.wav'): G[f.split('/')[1]].append(f)
for w in sorted(G)[:2]: P.append([librosa.load(hf_hub_download(R, f, repo_type='dataset'), sr=24000)[0].astype(np.float32) for f in sorted(G[w])[:24]])
m = whisper.load_model('large-v3-turbo'); M = []
def grab(v, i, sec):
    o = []
    while i < len(v) and sum(map(len, o)) < sec * 24000: o += [librosa.effects.trim(v[i], top_db=35)[0], np.zeros(4800, np.float32)]; i += 1
    return np.concatenate(o[:-1]), i
for n, v in enumerate(P):
    a, i = grab(v, 0, 9.5); b, i = grab(v, i, 20); q = {}
    y6 = min((librosa.effects.trim(x, top_db=35)[0] for x in v[:6]), key=lambda x: abs(len(x) / 24000 - 6)) if n < 4 else grab(v, 0, 4.5)[0]
    for s, y in (('6', y6), ('12', a[:24000 * 14])): f = f'r{n}_{s}.wav'; sf.write(f, np.concatenate([y / abs(y).max() * .8, np.zeros(6000)]), 24000, 'PCM_16'); q[s] = m.transcribe(f, language='ko', fp16=False)['text'].strip(); q['초' + s] = round(len(y) / 24000, 1)
    sf.write(f'c{n}.wav', b, 24000, 'PCM_16'); M.append(q); print('비교 녹음', n, q, flush=True)
json.dump(M, open('refs.json', 'w'), ensure_ascii=False)
