"""qwen3-tts.cpp 고치기 (사용: patch.py 폴더)
1. 첫 글자가 잘리지 않게: 녹음 뒤 여유분을 버리지 않음 (녹음 끝은 앱이 조용한 0.25초로 채움)
2. 목소리 복제에서도 한국어라고 알려 줌 (공식 코드의 language 와 같음)
3. 글 전체를 먼저 읽고 나서 말함 (공식 코드의 non_streaming_mode 와 같음) - 녹음 내용을 따라 읽거나 말을 빼먹는 일을 줄임
4. AI 파일을 통째로 메모리에 읽지 않고 필요한 곳만 펼쳐 봄(mmap) - 켤 때 렉과 강제 종료를 막음
5. 계산 일꾼을 매번 새로 만들지 않고 계속 씀 (QW_THREADS 개)
6. 내 녹음 분석 결과를 파일(.ctx)로 남겨 다음부터 건너뛰고, 분석용 AI 는 바로 내려놓음
7. 소리는 말을 다 만든 뒤 한 번에 뽑고, 진행 정도는 qw_progress 로 알림(거짓이면 멈춤)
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
open(p, 'w', encoding='utf-8').write(a + b); 
def f(name): return sys.argv[1] + '/src/' + name
def rd(name): return open(f(name), encoding='utf-8').read()
def wr(name, x): open(f(name), 'w', encoding='utf-8').write(x)
g = rd('gguf_loader.h'); g = g.replace('// Helper function to allocate and load', 'ggml_backend_t qw_cpu_backend(); // 일꾼을 같이 쓰는 CPU 계산기\n\n// Helper function to allocate and load', 1); assert 'qw_cpu_backend' in g; wr('gguf_loader.h', g)
import glob, os
for q in glob.glob(f('*.cpp')):
    n = os.path.basename(q); x = rd(n); y = x.replace('ggml_backend_init_by_type(GGML_BACKEND_DEVICE_TYPE_CPU, nullptr)', 'qwen3_tts::qw_cpu_backend()')
    if x != y: wr(n, y)
g = rd('gguf_loader.cpp')
g = g.replace('#include <fstream>\n', '#include <fstream>\n#include <mutex>\n#include <sys/mman.h>\n#include <sys/stat.h>\n#include <fcntl.h>\n#include <unistd.h>\n#include "ggml-cpu.h"\n#include "ggml-alloc.h"\n', 1)
g = g.replace('namespace qwen3_tts {\n', '''namespace qwen3_tts {

ggml_backend_t qw_cpu_backend() {
    static ggml_threadpool_t pool = nullptr; static int n = 4; static std::once_flag once;
    std::call_once(once, [] {
        if (const char * e = std::getenv("QW_THREADS")) n = atoi(e) > 0 ? atoi(e) : 4;
        ggml_threadpool_params p = ggml_threadpool_params_default(n); p.poll = 10; p.prio = GGML_SCHED_PRIO_NORMAL; pool = ggml_threadpool_new(&p);
    });
    ggml_backend_t b = ggml_backend_init_by_type(GGML_BACKEND_DEVICE_TYPE_CPU, nullptr);
    if (b) { ggml_backend_cpu_set_n_threads(b, n); if (pool) ggml_backend_cpu_set_threadpool(b, pool); }
    return b;
}

// 파일을 메모리에 펼쳐 봄. 쓰면 그 부분만 따로 복사됨(MAP_PRIVATE)
static void * map_file(const std::string & path, size_t & size) {
    int fd = open(path.c_str(), O_RDONLY); if (fd < 0) return nullptr; struct stat st; void * p = nullptr;
    if (fstat(fd, &st) == 0) { size = (size_t) st.st_size; p = mmap(nullptr, size, PROT_READ | PROT_WRITE, MAP_PRIVATE, fd, 0); if (p == MAP_FAILED) p = nullptr; }
    close(fd); return p;
}
''', 1)
a = g.index('    // Allocate buffer for all tensors\n'); b = g.index('    // Open file for reading tensor data\n')
g = g[:a] + '''    ggml_backend_free(backend); backend = nullptr;
    {
        static std::mutex m; static std::map<std::string, std::pair<char *, size_t>> maps; std::lock_guard<std::mutex> l(m); auto & e = maps[path];
        if (!e.first) e.first = (char *) map_file(path, e.second);
        if (!e.first) { maps.erase(path); error_msg = "Failed to map file: " + path; return false; }
        buffer = ggml_backend_cpu_buffer_from_ptr(e.first, e.second); if (!buffer) { error_msg = "Failed to wrap mapped file"; return false; }
        const size_t base = gguf_get_data_offset(ctx);
        for (int64_t i = 0; i < gguf_get_n_tensors(ctx); ++i) {
            auto it = tensors.find(gguf_get_tensor_name(ctx, i)); if (it == tensors.end()) continue;
            const size_t at = base + gguf_get_tensor_offset(ctx, i);
            if (at + ggml_nbytes(it->second) > e.second) { error_msg = "Tensor outside file"; return false; }
            if (ggml_backend_tensor_alloc(buffer, it->second, e.first + at) != GGML_STATUS_SUCCESS) { error_msg = "Failed to place tensor"; return false; }
        }
        return true;
    }
}
''' + g[g.index('\nvoid free_ggml_resources('):]
wr('gguf_loader.cpp', g)
h = rd('qwen3_tts.h'); h = h.replace('namespace qwen3_tts {\n', 'namespace qwen3_tts {\nextern std::function<bool(int)> qw_progress; // 만든 조각 수(1초에 12.5개)\n', 1); wr('qwen3_tts.h', h)
q = rd('qwen3_tts.cpp')
def r2(x, y):
    global q
    assert x in q, x; q = q.replace(x, y, 1)
r2('namespace qwen3_tts {\n', 'namespace qwen3_tts {\nstd::function<bool(int)> qw_progress;\n')
r2('        if (n_frames - emitted < stream_chunk_frames()) return true;', '        if (qw_progress) { if (!qw_progress(n_frames - deliver_from)) { aborted = true; return false; } return true; }\n        if (n_frames - emitted < stream_chunk_frames()) return true;')
r2('        if (total > driver.emitted && total > driver.deliver_from) {', '        if (!driver.aborted && total > driver.emitted && total > driver.deliver_from) {')
r2('''    // Load reference audio
    std::vector<float> ref_samples;
    int ref_sample_rate;''', '''    // 전에 분석해 둔 게 있으면 그대로 씀
    const std::string ctx_path = reference_audio + ".ctx";
    if (FILE * c = fopen(ctx_path.c_str(), "rb")) {
        int32_t h[3] = {0, 0, 0}; bool ok = fread(h, 4, 3, c) == 3 && h[0] == 0x31585451 && h[1] > 0 && h[1] < 4000 && h[2] > 0 && h[2] < 10000;
        if (ok) { ref_codec_tokens.resize((size_t) h[1] * 16); speaker_embedding.resize(h[2]); ok = fread(ref_codec_tokens.data(), 4, ref_codec_tokens.size(), c) == ref_codec_tokens.size() && fread(speaker_embedding.data(), 4, h[2], c) == (size_t) h[2]; }
        fclose(c); if (ok) { n_ref_frames = h[1]; return true; }
        ref_codec_tokens.clear(); speaker_embedding.clear();
    }

    // Load reference audio
    std::vector<float> ref_samples;
    int ref_sample_rate;''')
i = q.index('bool Qwen3TTS::prepare_icl_context('); j = q.index('tts_result Qwen3TTS::synthesize_in_context(', i); body = q[i:j]; k = body.rindex('    return true;')
body = body[:k] + '''    if (FILE * c = fopen((ctx_path + ".tmp").c_str(), "wb")) {
        const int32_t h[3] = {0x31585451, n_ref_frames, (int32_t) speaker_embedding.size()};
        const bool ok = fwrite(h, 4, 3, c) == 3 && fwrite(ref_codec_tokens.data(), 4, ref_codec_tokens.size(), c) == ref_codec_tokens.size() && fwrite(speaker_embedding.data(), 4, speaker_embedding.size(), c) == speaker_embedding.size();
        if (fclose(c) == 0 && ok) rename((ctx_path + ".tmp").c_str(), ctx_path.c_str());
    }
    audio_encoder_.unload_model(); encoder_loaded_ = false; codec_encoder_.unload(); codec_encoder_loaded_ = false;
''' + body[k:]; q = q[:i] + body + q[j:]
wr('qwen3_tts.cpp', q)
x = rd('tts_transformer.cpp'); i = x.index('bool TTSTransformer::load_tensor_data('); j = x.index('\n}\n', i) + 3
wr('tts_transformer.cpp', x[:i] + '''bool TTSTransformer::load_tensor_data(const std::string & path, struct gguf_context * ctx) {
    return load_tensor_data_from_file(path, ctx, model_.ctx, model_.tensors, model_.buffer, error_msg_);
}
''' + x[j:])
x = rd('audio_tokenizer_encoder.cpp'); d = 'AudioTokenizerEncoder::~AudioTokenizerEncoder() {\n'; assert d in x; wr('audio_tokenizer_encoder.cpp', x.replace(d, 'AudioTokenizerEncoder::~AudioTokenizerEncoder() { unload_model(); }\n\nvoid AudioTokenizerEncoder::unload_model() {\n', 1))
x = rd('audio_tokenizer_encoder.h'); d = '    bool load_model(const std::string & model_path);'; assert d in x; wr('audio_tokenizer_encoder.h', x.replace(d, d + '\n    void unload_model();', 1)); print('고침')
