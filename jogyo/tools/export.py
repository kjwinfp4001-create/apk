# OpenVoice V2(MIT) 음색 변환기를 폰용 ONNX 두 개로 바꿈: se.onnx(목소리 특징), conv.onnx(변환)
import sys, json, math, types, torch, numpy as np
sys.path.insert(0, 'OpenVoice')
from openvoice.models import SynthesizerTrn
from openvoice import modules, commons
h = json.load(open('config.json')); d = h['data']; print(h)
m = SynthesizerTrn(0, d['filter_length'] // 2 + 1, n_speakers=d['n_speakers'], **h['model'])
print(m.load_state_dict(torch.load('checkpoint.pth', map_location='cpu')['model'], strict=False)); m.eval().requires_grad_(False)
m.dec.remove_weight_norm()
for x in m.modules():
    if isinstance(x, modules.WN): x.remove_weight_norm()
N, H = d['filter_length'], d['hop_length']
class Spec(torch.nn.Module):
    def __init__(s):
        super().__init__(); n = torch.arange(N).double(); w = torch.hann_window(N).double(); k = torch.arange(N // 2 + 1).double()[:, None]
        s.register_buffer('f', torch.cat([torch.cos(2 * math.pi * k * n / N) * w, torch.sin(2 * math.pi * k * n / N) * w]).float()[:, None])
    def forward(s, y):  # y [1,T] 양쪽 (N-H)/2 씩 미리 덧댄 소리
        r = torch.nn.functional.conv1d(y[:, None], s.f, stride=H); a, b = r.split(N // 2 + 1, 1); return torch.sqrt(a * a + b * b + 1e-6)
class Se(torch.nn.Module):
    def __init__(s): super().__init__(); s.sp = Spec(); s.r = m.ref_enc
    def forward(s, y): return s.r(s.sp(y).transpose(1, 2)).unsqueeze(-1)
class Conv(torch.nn.Module):
    def __init__(s): super().__init__(); s.sp = Spec(); s.m = m
    def forward(s, y, noise, src, tgt):
        x = s.sp(y); mask = torch.ones_like(x[:, :1]); z0 = torch.zeros_like(src) if m.zero_g else src
        q = m.enc_q; t = q.proj(q.enc(q.pre(x) * mask, mask, g=z0)); mu, lg = torch.split(t, q.out_channels, 1)
        z = mu + noise * torch.exp(lg); zp = m.flow(z, mask, g=src); zh = m.flow(zp, mask, g=tgt, reverse=True)
        return m.dec(zh, g=torch.zeros_like(tgt) if m.zero_g else tgt)[:, 0]
print('zero_g', m.zero_g, 'gin', h['model'].get('gin_channels'))
L = 200; y = torch.randn(1, L * H + N - H) * .1; g = torch.randn(1, 256, 1) * .1; no = torch.randn(1, 192, L) * .3
with torch.no_grad():
    # 원본 코드와 같은 값인지 확인
    from openvoice.mel_processing import spectrogram_torch
    raw = torch.randn(1, 30000) * .1; p = torch.nn.functional.pad(raw[:, None], ((N - H) // 2,) * 2, mode='reflect')[:, 0]
    A = spectrogram_torch(raw, N, d['sampling_rate'], H, d['win_length'], center=False); print('spec diff', (A - Spec()(p)).abs().max().item(), A.shape)
    torch.onnx.export(Se(), (y,), 'se.onnx', input_names=['y'], output_names=['g'], dynamic_axes={'y': {1: 't'}}, opset_version=17, dynamo=False)
    torch.onnx.export(Conv(), (y, no, g, g), 'conv.onnx', input_names=['y', 'noise', 'src', 'tgt'], output_names=['o'], dynamic_axes={'y': {1: 't'}, 'noise': {2: 'f'}, 'o': {1: 's'}}, opset_version=17, dynamo=False)
    import onnxruntime as o
    for L2 in (200, 431):
        y = torch.randn(1, L2 * H + N - H) * .1; no = torch.randn(1, 192, L2) * .3
        r = o.InferenceSession('conv.onnx').run(None, dict(y=y.numpy(), noise=no.numpy(), src=g.numpy(), tgt=g.numpy()))[0]
        print('conv diff', np.abs(r - Conv()(y, no, g, g).numpy()).max(), r.shape)
        print('se diff', np.abs(o.InferenceSession('se.onnx').run(None, dict(y=y.numpy()))[0] - Se()(y).numpy()).max())
