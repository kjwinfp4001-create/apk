"""qwen3-tts.cpp 고치기 (사용: patch.py 폴더)
1. 첫 글자가 잘리지 않게: 녹음 뒤 여유분을 버리지 않음 (녹음 끝은 앱이 조용한 0.25초로 채움)
2. 목소리 복제에서도 한국어라고 알려 줌 (공식 코드의 language 와 같음)
3. 글 전체를 먼저 읽고 나서 말함 (공식 코드의 non_streaming_mode 와 같음) - 녹음 내용을 따라 읽거나 말을 빼먹는 일을 줄임
QW_MODE 로 끄고 켤 수 있음: 1 = 2번만, 2 = 3번만, 3 = 둘 다(기본)"""
import sys
def sub(f, pairs):
    p = sys.argv[1] + '/src/' + f; s = open(p, encoding='utf-8').read()
    for a, b in pairs: assert s.count(a) == 1, (f, s.count(a), a); s = s.replace(a, b)
    open(p, 'w', encoding='utf-8').write(s)
sub('qwen3_tts.cpp', [('(n_ref_frames * 80 + 3600 + 1919) / 1920', '0')])
p = sys.argv[1] + '/src/tts_transformer.cpp'; s = open(p, encoding='utf-8').read(); i = s.index('bool TTSTransformer::build_prefill_graph_icl('); a, b = s[:i], s[i:]
def r(x, y):
    global b
    assert x in b, x; b = b.replace(x, y, 1)
r('int32_t /*language_id*/,', 'int32_t language_id,')
r('''    std::vector<float> codec_prefill_embed;''', '''    const char * qw_env = getenv("QW_MODE"); const int qw = qw_env ? atoi(qw_env) : 3;
    if ((qw & 1) && language_id >= 0) codec_prefill_tokens = { cfg.codec_think_id, cfg.codec_think_bos_id, language_id, cfg.codec_think_eos_id };
    std::vector<float> codec_prefill_embed;''')
r('''    // Append ICL context to the base prefix''', '''    if (qw & 2) { // 글 전체 + 빈 소리, 그다음 녹음 소리
        icl_len = n_text + n_codec; icl_embed.assign((size_t)icl_len * hidden_size, 0.0f);
        for (int32_t i = 0; i < icl_len; i++) {
            const float * x = i < n_text ? text_proj_all.data() + (size_t)i * hidden_size : tts_pad_embed.data();
            const float * y = i < n_text ? codec_tail_embed.data() : codec_frame_embeds.data() + (size_t)(i - n_text) * hidden_size;
            for (int32_t h = 0; h < hidden_size; h++) icl_embed[(size_t)i * hidden_size + h] = x[h] + y[h];
        }
    }

    // Append ICL context to the base prefix''')
r('    if (n_text > n_codec) {\n        const int32_t trailing_rows', '    if (!(qw & 2) && n_text > n_codec) {\n        const int32_t trailing_rows')
if '#include <cstdlib>' not in a: a = '#include <cstdlib>\n' + a
open(p, 'w', encoding='utf-8').write(a + b); print('고침')
