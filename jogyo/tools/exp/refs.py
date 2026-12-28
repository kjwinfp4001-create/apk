# 시험용 한국어 화자(공개 데이터 zeroth_korean): 말하기용 짧은 녹음+글, 노래용 1분 녹음
import collections, io, json, numpy as np, soundfile as sf, librosa
from datasets import load_dataset, Audio
d = load_dataset('kresnik/zeroth_korean', split='test', streaming=True).cast_column('audio', Audio(decode=False)); S = collections.OrderedDict()
for r in d:
    k = str(r['speaker_id']); S.setdefault(k, [])
    if sum(len(x[0]) for x in S[k]) < 16000 * 75: a, sr = sf.read(io.BytesIO(r['audio']['bytes'])); S[k].append((librosa.resample(a, orig_sr=sr, target_sr=16000) if sr != 16000 else a, r['text']))
    if sum(sum(len(x[0]) for x in v) > 16000 * 60 for v in S.values()) >= 4: break
meta = {}
for i, (k, v) in enumerate([q for q in S.items() if sum(len(x[0]) for x in q[1]) > 16000 * 60][:4]):
    j = min(range(len(v)), key=lambda j: abs(len(v[j][0]) / 16000 - 8)); sf.write(f'k{i}.wav', librosa.resample(v[j][0], orig_sr=16000, target_sr=24000), 24000, 'PCM_16'); meta[i] = v[j][1]
    sf.write(f'long{i}.wav', np.concatenate([x[0] for n, x in enumerate(v) if n != j]), 16000, 'PCM_16'); print(i, k, len(v), len(v[j][0]) / 16000, v[j][1])
json.dump(meta, open('meta.json', 'w'))
