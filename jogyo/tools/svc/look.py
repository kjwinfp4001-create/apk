from huggingface_hub import HfApi
a = HfApi()
for r in ('Soul-AILab/SoulX-Singer', 'Soul-AILab/SoulX-Singer-Preprocess', 'Mauznemo/SoulX-Singer-SVC-ONNX', 'pacoloco71/SoulX-Singer-ONNX', 'GiantAILab/YingMusic-SVC', 'Plachta/Seed-VC'):
    try:
        i = a.model_info(r, files_metadata=True); print('살핌', r, i.sha, i.card_data.get('license') if i.card_data else None)
        for f in i.siblings: print('살핌   ', f.rfilename, f.size)
    except Exception as e: print('살핌', r, repr(e)[:200])
for q in ('GTSinger', 'korean singing', 'korean song vocal', 'CSD singing', 'children song dataset'):
    for d in list(a.list_datasets(search=q, limit=15)): print('살핌 자료', q, '|', d.id, d.gated, d.downloads)
for r in ('GTSinger/GTSinger', 'AaronZ345/GTSinger'):
    try:
        n = [f for f in a.list_repo_files(r, repo_type='dataset') if 'orean' in f]; print('살핌 한국어', r, len(n), n[:12], n[-5:])
    except Exception as e: print('살핌', r, repr(e)[:200])
