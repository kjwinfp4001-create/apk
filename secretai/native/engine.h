// 폰 안에서만 도는 AI 엔진 (llama.cpp 위의 얇은 층). 인터넷을 쓰는 코드는 없음.
#pragma once
#include <atomic>
#include <functional>
#include <string>
#include <vector>

struct llama_model; struct llama_context; struct llama_vocab; struct llama_batch_ext; struct llama_sampler;

struct Msg { std::string role, text; };                       // role: system / user / assistant
using Progress = std::function<void(int read, int total, int letters, const std::string & text)>;   // text = 지금까지 쓴 첫째 답

struct Engine {
    bool load(const char * path, int n_ctx, int threads, const std::function<bool(float)> & on = nullptr);   // on이 false를 주면 그만둠
    ~Engine();
    void threads(int n);
    std::string name() const;                                 // AI 파일 안에 적힌 이름
    // 답을 count개(1이나 2) 씀. 늘 2칸짜리를 돌려주고, 1개면 둘째는 빈 글. 실패하면 빈 목록
    std::vector<std::string> generate(std::vector<Msg> msgs, int max_new, unsigned seed, const Progress & on, int count = 2, bool wild = false);
    bool warm(const std::vector<Msg> & msgs);                 // 말투 본보기를 미리 읽어 둠 (첫 답이 빨라짐)
    void choose(int k);                                       // 고른 답만 기억에 남김 (다음 답이 빨라짐)
    void reset();
    std::atomic<bool> stop{false};                            // 부르는 쪽이 켜고 끔
    bool foreign = false;                                     // true면 아랍 글자 같은 외국 글자도 허락 (번역 물을 때)
    bool repack = false;                                      // 램을 더 쓰고 빨라지는 방식 (시험용 비교)
    bool greedy = false;                                      // 시험용: 항상 같은 답
    int  reused = 0, prompt_n = 0, gen_n = 0; double prompt_s = 0, gen_s = 0;
private:
    llama_model * model = nullptr; llama_context * ctx = nullptr; const llama_vocab * vocab = nullptr; llama_batch_ext * batch = nullptr;
    std::vector<int> ban; std::string base, cached, snap; int last = -1;             // snap = 셋째 칸에 남겨 둔 "답 쓰기 직전" 기억 (다른 답을 바로 쓰려고)
    std::string ans[2]; int pend[2] = {-1, -1}; int keep[2] = {-1, -1}, from = 0; std::vector<size_t> ends[2]; bool open = false;
    std::string format(const std::vector<Msg> & m, bool ask) const;
    std::vector<int> tokens(const std::string & s, bool first) const;
    bool feed(const int * t, int n, int pos, int seq, bool logits);
};
