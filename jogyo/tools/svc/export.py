# 노래 AI(SoulX-Singer SVC MeanFlow, Apache 2.0) → 폰용 ONNX 네 개
#  sing_hear: 16k 소리 30초 → 발음 특징(Whisper base) / sing_cond: 발음+음높이 → 조건, 24k 소리 → 멜
#  sing_flow: 한 걸음 / sing_voc: 멜 → 소리 조각(겹쳐 더하기는 앱에서)
import sys, os, math, numpy as np, torch, torch.nn as nn, torch.nn.functional as F
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import soulx as X
class Flow(nn.Module):
    def __init__(self, d):
        super().__init__(); self.mel, self.out, self.time, self.L, self.norm, self.pe = d.mel_mlp, d.mel_out_mlp, d.diff_step_mlp, d.layers, d.norm, None
        f = 1 / (10000 ** (torch.arange(0, 64, 2).float() / 64)); self.register_buffer('f', f, persistent=False)
    def n(self, m, x, t): return m.to_weight(t)[:, None] * (x * torch.rsqrt(x.pow(2).mean(-1, keepdim=True) + 1e-6))
    def forward(self, x, c, t):  # x [1,T,128], c [1,T,1024], t [1,2]=(지금 시각, 걸음 길이)
        t = self.time(t); x = self.mel(x) + c; T = x.shape[1]; p = torch.arange(T, device=x.device).float()[:, None] * self.f[None]; p = torch.cat([p, p], -1)[None, None]; co, si = p.cos(), p.sin()
        r = lambda q: q * co + torch.cat([-q[..., 32:], q[..., :32]], -1) * si
        for l in self.L:
            y = self.n(l.input_layernorm, x, t); a = l.self_attn; q, k, v = [m(y).view(1, -1, 16, 64).transpose(1, 2) for m in (a.q_proj, a.k_proj, a.v_proj)]
            w = torch.softmax(r(q) @ (r(k).transpose(2, 3) * .125), -1) @ v; x = x + a.o_proj(w.transpose(1, 2).reshape(1, -1, 1024))
            y = self.n(l.post_attention_layernorm, x, t); m = l.mlp; x = x + m.down_proj(F.silu(m.gate_proj(y)) * m.up_proj(y))
        return self.out(self.n(self.norm, x, t))
def dft(n, bins, w):  # 창을 곱한 실수 푸리에 변환을 합성곱으로
    k = torch.arange(bins)[:, None].double() * torch.arange(n)[None].double() * 2 * math.pi / n; return torch.cat([k.cos(), -k.sin()])[:, None].mul(w.double()).float()
class Hear(nn.Module):
    def __init__(self, wh):
        super().__init__(); self.e = wh.model.encoder; self.register_buffer('b', dft(400, 201, torch.hann_window(400))); self.register_buffer('m', torch.tensor(np.asarray(wh.fe.mel_filters), dtype=torch.float32).T)
    def forward(self, y):  # [1, 480000]
        y = F.pad(y[:, None], (200, 200), mode='reflect'); s = F.conv1d(y, self.b, stride=160)[..., :3000]; s = s[:, :201] ** 2 + s[:, 201:] ** 2; s = torch.log10((self.m @ s).clamp(min=1e-10)); s = torch.maximum(s, s.amax() - 8); s = (s + 4) / 4
        return self.e(s).last_hidden_state
class Cond(nn.Module):
    def __init__(self, m): super().__init__(); self.f0, self.c, self.g = m.f0_encoder, m.cfm_decoder.model.cond_emb, m.cfm_decoder.model.diff_estimator.cond_mlp
    def forward(self, h, f): return self.g(self.c(h + self.f0(f)))
class Mel(nn.Module):
    def __init__(self, m): super().__init__(); q = m.mel.model; self.register_buffer('b', dft(1920, 961, q.hann_window)); self.register_buffer('m', q.mel_basis)
    def forward(self, y):
        y = F.pad(y[:, None], (720, 720), mode='reflect'); s = F.conv1d(y, self.b, stride=480); s = torch.sqrt(s[:, :961] ** 2 + s[:, 961:] ** 2 + 1e-9); return ((torch.log((self.m @ s).clamp(min=1e-5)) + 4.92) / math.sqrt(8.14)).transpose(1, 2)
class Voc(nn.Module):
    def __init__(self, m):
        super().__init__(); v = m.vocoder.model; self.v = v; self.h = v.head; n = 1920; k = torch.arange(961)[:, None].double() * torch.arange(n)[None].double() * 2 * math.pi / n; z = torch.full((961, 1), 2.).double(); z[0] = z[-1] = 1
        w = torch.hann_window(n).double(); self.register_buffer('c', (k.cos() * z / n * w).float()); self.register_buffer('s', (-k.sin() * z / n * w).float())
    def forward(self, x):  # [1,T,128] → [1,T,1920] (창을 이미 곱함)
        x = self.v.backbone(x.transpose(1, 2)); x = self.h.out(x); a, p = x.chunk(2, -1); a = torch.exp(a).clamp(max=1e2); return (a * p.cos()) @ self.c + (a * p.sin()) @ self.s
def ola(f):  # 앱과 같은 겹쳐 더하기
    T = f.shape[0]; y = np.zeros(T * 480 + 1440); e = y.copy(); w = np.hanning(1921)[:-1] ** 2
    for t in range(T): y[t * 480:t * 480 + 1920] += f[t]; e[t * 480:t * 480 + 1920] += w
    return (y / np.maximum(e, 1e-8))[720:-720]
if __name__ == '__main__':
    import onnx, onnxruntime as ort, soundfile as sf, librosa
    from onnxruntime.quantization import quantize_dynamic, QuantType
    m, mf = X.load('model-svc-mf.pt'); assert mf; torch.set_grad_enabled(False); wh = m.whisper_encoder
    print('내보내기 보코더 머리', m.vocoder.model.head)
    mods = {'hear': (Hear(wh), (torch.randn(1, 480000) * .1,), ['y'], ['h'], {}), 'cond': (Cond(m), (torch.randn(1, 50, 512), torch.randint(0, 361, (1, 50))), ['h', 'f'], ['c'], {'h': {1: 'T'}, 'f': {1: 'T'}, 'c': {1: 'T'}}), 'mel': (Mel(m), (torch.randn(1, 48000) * .1,), ['y'], ['m'], {'y': {1: 'n'}, 'm': {1: 'T'}}),
            'flow': (Flow(m.cfm_decoder.model.diff_estimator), (torch.randn(1, 60, 128), torch.randn(1, 60, 1024), torch.tensor([[.25, .25]])), ['x', 'c', 't'], ['v'], {'x': {1: 'T'}, 'c': {1: 'T'}, 'v': {1: 'T'}}), 'voc': (Voc(m), (torch.randn(1, 60, 128),), ['m'], ['f'], {'m': {1: 'T'}, 'f': {1: 'T'}})}
    # 원래 코드와 같은지
    x = torch.randn(1, 90, 128); c = torch.randn(1, 90, 1024); t = torch.tensor([[.5, .25]]); d = m.cfm_decoder.model.diff_estimator; a = d(x, t, c, torch.ones(1, 90)); b = mods['flow'][0](x, d.cond_mlp(c), t); print('내보내기 흐름 차이', float((a - b).abs().max()), float(a.abs().max()))
    y = torch.tensor(librosa.load('song0.wav', sr=24000)[0][:24000 * 10])[None]; a = m.mel(y); b = mods['mel'][0](y); print('내보내기 멜 차이', float((a - b).abs().max())); v = m.vocoder(a.transpose(1, 2)).squeeze().numpy(); u = ola(mods['voc'][0](a)[0].numpy()); k = min(len(u), len(v)); print('내보내기 소리 차이', float(abs(v[:k] - u[:k]).max()), len(v), len(u), float(abs(v).max()))
    y16 = librosa.load('song0.wav', sr=16000)[0][:160000]; a = wh.encode(torch.tensor(y16)[None], 16000); b = mods['hear'][0](torch.tensor(np.pad(y16, (0, 320000)))[None])[:, :a.shape[1]]; print('내보내기 발음 차이', float((a - b).abs().max()), float(a.abs().max()))
    for k, (g, i, a, b, dy) in mods.items():
        g.eval(); os.makedirs('raw_' + k, exist_ok=True); p = f'raw_{k}/{k}.onnx'; torch.onnx.export(g, i, p, input_names=a, output_names=b, dynamic_axes=dy, opset_version=17, do_constant_folding=True); q = onnx.load(p); [os.remove(f'raw_{k}/{f}') for f in os.listdir(f'raw_{k}')]; onnx.save(q, p, save_as_external_data=k == 'flow', location='flow.data'); print('내보내기', k, sum(os.path.getsize(f'raw_{k}/{f}') for f in os.listdir(f'raw_{k}')) >> 20, 'MB')
    if '--quant' in sys.argv:
        from onnxruntime.quantization.matmul_4bits_quantizer import MatMul4BitsQuantizer
        for k in ('hear', 'flow', 'voc'):
            for n, kw in {'q8': dict(per_channel=True)}.items():
                quantize_dynamic(f'raw_{k}/{k}.onnx', f'{k}_{n}.onnx', op_types_to_quantize=['MatMul', 'Gemm'], weight_type=QuantType.QInt8, use_external_data_format=False, **kw); print('내보내기', k, n, os.path.getsize(f'{k}_{n}.onnx') >> 20, 'MB', flush=True)
        for b in (32,):
            q = MatMul4BitsQuantizer(onnx.load('raw_flow/flow.onnx'), block_size=b, is_symmetric=True, accuracy_level=4); q.process(); q.model.save_model_to_file(f'flow_q4.onnx', False); print('내보내기 flow q4', os.path.getsize('flow_q4.onnx') >> 20, 'MB')
