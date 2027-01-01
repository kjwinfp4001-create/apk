#include "engine.h"
#include "llama.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <thread>

static double now() { return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count(); }
static std::string rtrim(std::string s) { while (!s.empty() && isspace((unsigned char) s.back())) s.pop_back(); return s; }
static std::string trim(std::string s) { s = rtrim(s); size_t i = 0; while (i < s.size() && isspace((unsigned char) s[i])) i++; return s.substr(i); }
// 글자가 중간에 잘린 꼬리(UTF-8)를 뗌
static std::string whole(std::string s) {
    size_t i = s.size(), back = 0;
    while (i > 0 && back < 4 && ((unsigned char) s[i - 1] & 0xC0) == 0x80) { i--; back++; }
    if (i == 0) return "";
    unsigned char c = s[i - 1]; size_t need = c < 0x80 ? 0 : (c >> 5) == 6 ? 1 : (c >> 4) == 14 ? 2 : (c >> 3) == 30 ? 3 : 9;
    return back == need ? s : s.substr(0, i - 1);
}
static int letters(const std::string & s) { int n = 0; for (unsigned char c : s) n += (c & 0xC0) != 0x80; return n; }

// 작은 AI가 한국어 답에 가끔 섞는 엉뚱한 글자 (아랍·키릴·태국·인도 글자, 점 붙은 알파벳)
static bool odd(const std::string & s) {
    for (size_t i = 0; i < s.size();) {
        unsigned char c = s[i]; int n = c < 0x80 ? 1 : (c >> 5) == 6 ? 2 : (c >> 4) == 14 ? 3 : (c >> 3) == 30 ? 4 : 0;
        if (n == 0 || i + n > s.size()) return false;
        unsigned u = n == 1 ? c : n == 2 ? c & 31 : n == 3 ? c & 15 : c & 7; for (int k = 1; k < n; k++) u = u << 6 | (s[i + k] & 63);
        if ((u >= 0xC0 && u <= 0x10FF && u != 0xD7 && u != 0xF7) || (u >= 0x1200 && u <= 0x1FFF)) return true;
        i += n;
    }
    return false;
}

bool Engine::load(const char * path, int n_ctx, int nt, const std::function<bool(float)> & on) {
    static bool once = false;
    if (!once) { once = true; llama_log_set([](ggml_log_level l, const char * t, void *) { if (l >= GGML_LOG_LEVEL_ERROR) fputs(t, stderr); }, nullptr); llama_backend_init(); }
    auto mp = llama_model_default_params();
    mp.load_mode = LLAMA_LOAD_MODE_MMAP;                      // 램이 모자라면 폰이 잠깐 내려놓을 수 있게
    mp.use_extra_bufts = repack;                              // 램을 두 배로 쓰지 않게 (램 4GB 폰)
    if (on) { mp.progress_callback = [](float p, void * f) { return (*(const std::function<bool(float)> *) f)(p); }; mp.progress_callback_user_data = (void *) &on; }
    model = llama_model_load_from_file(path, mp);
    if (!model) return false;
    vocab = llama_model_get_vocab(model);
    for (int i = 0, n = llama_vocab_n_tokens(vocab); i < n; i++) { char b[256]; int k = llama_token_to_piece(vocab, i, b, sizeof b, 0, false); if (k > 0 && odd(std::string(b, k))) ban.push_back(i); }
    auto cp = llama_context_default_params();
    cp.n_ctx = n_ctx; cp.n_batch = 128; cp.n_ubatch = 128; cp.n_seq_max = 3; cp.kv_unified = true; cp.no_perf = true;
    cp.n_threads = cp.n_threads_batch = nt;
    ctx = llama_init_from_model(model, cp);
    if (!ctx) return false;
    batch = llama_batch_ext_init(ctx);
    return batch != nullptr;
}
Engine::~Engine() { if (batch) llama_batch_ext_free(batch); if (ctx) llama_free(ctx); if (model) llama_model_free(model); }
std::string Engine::name() const { char b[200]; int n = llama_model_meta_val_str(model, "general.name", b, sizeof b); return n > 0 ? whole(std::string(b, std::min(n, 199))) : ""; }
void Engine::threads(int n) { llama_set_n_threads(ctx, n, n); }
void Engine::reset() { llama_memory_clear(llama_get_memory(ctx), true); cached.clear(); base.clear(); snap.clear(); open = false; }

std::string Engine::format(const std::vector<Msg> & m, bool ask) const {
    std::vector<llama_chat_message> c; size_t len = 256;
    for (auto & x : m) { c.push_back({x.role.c_str(), x.text.c_str()}); len += x.text.size() + 64; }
    const char * t = llama_model_chat_template(model, nullptr); std::string b(len, 0);
    int n = llama_chat_apply_template(t ? t : "gemma", c.data(), c.size(), ask, &b[0], b.size());
    if (n < 0) n = llama_chat_apply_template("gemma", c.data(), c.size(), ask, &b[0], b.size());
    if (n > (int) b.size()) { b.resize(n); n = llama_chat_apply_template(t ? t : "gemma", c.data(), c.size(), ask, &b[0], b.size()); }
    b.resize(std::max(0, n)); return b;
}
std::vector<int> Engine::tokens(const std::string & s, bool first) const {
    std::vector<int> v(s.size() + 8); int n = llama_tokenize(vocab, s.data(), s.size(), v.data(), v.size(), first, true);
    v.resize(std::max(0, n)); return v;
}
bool Engine::feed(const int * t, int n, int pos, int seq, bool logits) {
    llama_batch_ext_clear(batch);
    for (int i = 0; i < n; i++) { int k = llama_batch_ext_add_token(batch, seq, t[i]); if (k < 0) return false; llama_pos p = pos + i; llama_batch_ext_set_pos(batch, k, &p); if (logits && i == n - 1) llama_batch_ext_set_output_logits(batch, k, true); }
    return llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) == 0;
}

std::vector<std::string> Engine::generate(std::vector<Msg> m, int max_new, unsigned seed, const Progress & on, int count, bool wild) {
    reused = prompt_n = gen_n = 0; prompt_s = gen_s = 0;
    auto mem = llama_get_memory(ctx);
    const int room = (int) llama_n_ctx(ctx) - 2 * max_new - 16;
    // 기억 칸을 넘으면 오래된 대화부터 뺌
    while (true) {
        int n = tokens(format(m, true), true).size(); if (n <= room) break;
        size_t s = !m.empty() && m[0].role == "system";
        if (m.size() > s + 2) m.erase(m.begin() + s, m.begin() + s + 2);
        else { auto & t = m.back().text; if (t.size() < 32) return {}; t = whole(t.substr(0, t.size() * 3 / 4)); }
    }
    const std::string all = format(m, true);
    const bool again = !snap.empty() && snap == all;          // 같은 물음에 다른 답: 읽기를 건너뜀
    std::vector<int> tk;
    if (again) { llama_memory_seq_rm(mem, 0, -1, -1); llama_memory_seq_rm(mem, 1, -1, -1); llama_memory_seq_cp(mem, 2, 0, -1, -1); tk = {last}; open = false; cached.clear(); base = all; }
    else {
        llama_memory_seq_rm(mem, 2, -1, -1); snap.clear();
        if (open || cached.empty() || all.compare(0, cached.size(), cached) != 0) reset();
        const bool first = cached.empty(); base = all;
        tk = tokens(first ? all : all.substr(cached.size()), first);
    }
    int pos = llama_memory_seq_pos_max(mem, 0) + 1; reused = pos;
    if (tk.empty() || pos + (int) tk.size() > room + max_new) { reset(); return {}; }
    double a = now(); const int N = tk.size(); prompt_n = N;
    for (int i = 0; i < N;) {
        int k = i + 1 == N ? 1 : std::min(64, N - 1 - i);     // 마지막 한 조각은 따로: 그 직전을 남겨 두려고
        if (i + 1 == N && !again) { llama_memory_seq_cp(mem, 0, 2, -1, -1); snap = all; last = tk[i]; }
        if (stop || !feed(&tk[i], k, pos, 0, i + k == N)) { reset(); return {}; }
        i += k; pos += k; if (on) on(i, N, 0, "");
    }
    llama_synchronize(ctx); prompt_s = now() - a; a = now();
    if (count > 1) llama_memory_seq_cp(mem, 0, 1, -1, -1);
    open = true;
    llama_sampler * sm[2]; int at[2] = {-1, -1}, p[2] = {pos, pos}; bool live[2] = {true, count > 1};
    for (int k = 0; k < 2; k++) {
        ans[k].clear(); pend[k] = -1; sm[k] = llama_sampler_chain_init(llama_sampler_chain_default_params());
        if (!foreign && !ban.empty()) { std::vector<llama_logit_bias> x; for (int t : ban) x.push_back({t, -INFINITY}); llama_sampler_chain_add(sm[k], llama_sampler_init_logit_bias(llama_vocab_n_tokens(vocab), x.size(), x.data())); }
        if (greedy) { llama_sampler_chain_add(sm[k], llama_sampler_init_greedy()); continue; }
        llama_sampler_chain_add(sm[k], llama_sampler_init_top_k(40));
        llama_sampler_chain_add(sm[k], llama_sampler_init_top_p(.92f, 1));
        llama_sampler_chain_add(sm[k], llama_sampler_init_temp(k || wild ? .8f : .35f));   // 하나는 얌전하게, 하나는 자유롭게
        llama_sampler_chain_add(sm[k], llama_sampler_init_dist(seed + k * 7919));
    }
    bool good = true; llama_token head = -1; from = pos; int until = max_new; ends[0].clear(); ends[1].clear();
    for (int i = 0; i < until && (live[0] || live[1]) && !stop; i++) {
        if (count > 1 && live[0] != live[1] && until == max_new) until = std::min(max_new, i + std::max(40, i));   // 한쪽이 끝났으면 다른 쪽도 오래 끌지 않음
        llama_batch_ext_clear(batch); int nx[2] = {-1, -1};
        for (int k = 0; k < 2; k++) if (live[k]) {
            llama_token t = llama_sampler_sample(sm[k], ctx, at[k]);
            if (i == 0) { if (k == 0) head = t; else for (int r = 0; r < 12 && t == head && !greedy; r++) t = llama_sampler_sample(sm[k], ctx, at[k]); }   // 두 답이 똑같아지지 않게 첫마디를 다르게
            if (llama_vocab_is_eog(vocab, t)) { live[k] = false; continue; }
            char b[256]; int n = llama_token_to_piece(vocab, t, b, sizeof b, 0, false); if (n > 0) ans[k].append(b, n);
            ends[k].push_back(ans[k].size());
            pend[k] = t; gen_n++;
            int j = llama_batch_ext_add_token(batch, k, t); llama_pos q = p[k]; llama_batch_ext_set_pos(batch, j, &q); llama_batch_ext_set_output_logits(batch, j, true); nx[k] = j;
        }
        if (on) on(N, N, letters(ans[0]) + letters(ans[1]), count > 1 ? "" : whole(ans[0]));
        if (nx[0] < 0 && nx[1] < 0) break;
        if (i + 1 >= until) break;
        if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) { good = false; break; }
        for (int k = 0; k < 2; k++) if (nx[k] >= 0) { at[k] = nx[k]; p[k]++; pend[k] = -1; }
    }
    llama_synchronize(ctx); gen_s = now() - a;
    for (auto s : sm) llama_sampler_free(s);
    if (!good) { reset(); return {}; }
    std::vector<std::string> out;
    for (int k = 0; k < 2; k++) {
        std::string s = trim(whole(ans[k])); keep[k] = -1;
        if (live[k]) { size_t e = s.find_last_of(".!?\n"); if (e != std::string::npos && (stop || e > s.size() / 3)) {
            s = rtrim(s.substr(0, e + 1)); const size_t end = ans[k].find(s) + s.size(); size_t j = 0; while (j < ends[k].size() && ends[k][j] < end) j++;
            keep[k] = j + 1; } }   // 길거나 멈춰서 끊긴 답은 마지막 문장까지만
        out.push_back(s);
    }
    return out;
}

bool Engine::warm(const std::vector<Msg> & m) {
    const std::string s = format(m, false); if (!open && cached == s) return true;
    reset(); auto tk = tokens(s, true);
    for (int i = 0, N = tk.size(); i < N;) { int k = std::min(64, N - i); if (stop || N > (int) llama_n_ctx(ctx) / 2 || !feed(&tk[i], k, i, 0, i + k == N)) { reset(); return false; } i += k; }
    cached = s; return true;
}

void Engine::choose(int k) {
    if (!open) return;
    auto mem = llama_get_memory(ctx);
    if (k == 1) { llama_memory_seq_rm(mem, 0, -1, -1); llama_memory_seq_cp(mem, 1, 0, -1, -1); }
    llama_memory_seq_rm(mem, 1, -1, -1); open = false;
    if (keep[k] >= 0 && keep[k] < (int) ends[k].size()) {     // 잘라 낸 꼬리만 기억에서 지움 (다음 물음 때 처음부터 다시 안 읽게)
        if (!llama_memory_seq_rm(mem, 0, from + keep[k], -1)) { reset(); return; }
        ans[k].resize(ends[k][keep[k] - 1]); pend[k] = -1;
    }
    if (pend[k] >= 0 && !feed(&pend[k], 1, llama_memory_seq_pos_max(mem, 0) + 1, 0, true)) { reset(); return; }
    std::string t = trim(ans[k]);
    if (whole(ans[k]) != ans[k] || t.empty()) { reset(); return; }   // 글자가 중간에 잘렸으면 처음부터 다시 읽음
    cached = base + t;
}
