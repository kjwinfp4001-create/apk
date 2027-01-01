// 시험용: ARM 컴퓨터에서 진짜 AI 파일로 답과 속도를 확인
#include "engine.h"
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <thread>
static std::string ask(Engine & e, std::vector<Msg> & h, const char * q, int pick, int max_new) {
    h.push_back({"user", q}); auto a = e.generate(h, max_new, 11, nullptr);
    if (a.size() != 2) { printf("실패 답 없음: %s\n", q); exit(1); }
    printf("\n물음: %s\n답1: %s\n답2: %s\n  [읽기 %d개 %.1f개/초, 재사용 %d, 쓰기 %.1f개/초]\n", q, a[0].c_str(), a[1].c_str(), e.prompt_n, e.prompt_n / e.prompt_s, e.reused, e.gen_n / e.gen_s);
    e.choose(pick); h.push_back({"assistant", a[pick]}); fflush(stdout); return a[0] + "\n" + a[1];
}
int main(int c, char ** v) {
    Engine e; e.repack = c > 4; int nt = c > 3 ? atoi(v[3]) : 2;
    if (!e.load(v[1], 2048, nt)) { puts("실패 불러오기"); return 1; }
    int bad = 0; auto ok = [&](const char * n, bool b) { printf("%s %s\n", b ? "통과" : "실패", n); bad += !b; };
    if (!strcmp(v[2], "same")) {                              // 기억 재사용해도 처음부터 읽은 것과 같은 답인지
        e.greedy = true; std::vector<Msg> h{{"system", "짧게 답해."}}; std::string x[3], y[3]; int used = 0; const char * q[] = {"안녕", "물은 몇 도에 끓어?", "하늘은 왜 파래?"};
        for (int i = 0; i < 3; i++) { x[i] = ask(e, h, q[i], i % 2, 24); used += e.reused; }
        std::vector<Msg> g{h[0]}; int same = 0;
        for (int i = 0; i < 3; i++) { e.reset(); g.push_back(h[1 + 2 * i]); auto a = e.generate(g, 24, 1, nullptr); y[i] = a[0] + "\n" + a[1]; g.push_back(h[2 + 2 * i]); same += x[i] == y[i]; if (x[i] != y[i]) printf("  처음부터 읽으면: %s\n", a[0].c_str()); }
        ok("재사용해도 같은 답 (소수점 오차로 하나쯤은 갈릴 수 있음)", same >= 2);
        ok("재사용이 일어남", used > 0);
        {   // 답 1개 쓰기, 그리고 같은 물음에 다른 답 쓰기(읽기 건너뜀)도 처음부터 읽은 것과 같은지
            std::vector<Msg> q1{h[0], h[1], h[2], h[3]}; std::string seen; e.reset(); auto a = e.generate(q1, 24, 1, [&](int, int, int, const std::string & s) { seen = s; }, 1);
            ok("답 1개만 씀", a.size() == 2 && a[1].empty() && !a[0].empty()); ok("쓰는 대로 보여 줌", seen.find(a[0]) != std::string::npos); e.choose(0);
            auto b = e.generate(q1, 24, 1, nullptr, 1, true); ok("다른 답은 다시 안 읽음", e.prompt_n == 1); ok("기억이 안 섞임", a[0] == b[0]); e.choose(0);
            q1.push_back({"assistant", b[0]}); q1.push_back(h[5]); auto x1 = e.generate(q1, 24, 1, nullptr, 1); int r = e.reused; e.reset(); auto y1 = e.generate(q1, 24, 1, nullptr, 1); ok("이어서도 정상", r > 0 && x1[0].substr(0, 9) == y1[0].substr(0, 9));
        }
        {   // 중간에 잘린 답 뒤에 이어 물어도, 다시 안 읽고 제대로 이어지는지
            std::vector<Msg> c1{{"system", "짧게 답해."}, {"user", "1부터 30까지 세면서 숫자마다 마침표를 찍어 줘."}}; e.reset(); auto a = e.generate(c1, 40, 1, nullptr, 1); e.choose(0); c1.push_back({"assistant", a[0]}); c1.push_back({"user", "방금 어디까지 셌어?"});
            auto b = e.generate(c1, 30, 1, nullptr, 1); int r = e.reused; e.reset(); auto d = e.generate(c1, 30, 1, nullptr, 1); printf("  잘린 답: %s\n  이어서: %s / 처음부터: %s\n", a[0].c_str(), b[0].c_str(), d[0].c_str()); ok("잘린 답 뒤에도 기억 재사용", r > 0 && !b[0].empty());
        }
        std::vector<Msg> big{h[0]}; for (int i = 0; i < 60; i++) { big.push_back({"user", "아주 긴 이야기를 계속 늘어놓는 중이야 정말로 길다"}); big.push_back({"assistant", "그래 계속 말해 봐 듣고 있어"}); } big.push_back({"user", "끝"});
        ok("긴 대화도 안 터짐", e.generate(big, 200, 1, nullptr).size() == 2);
        std::string l; for (int i = 0; i < 3000; i++) l += "긴글"; ok("아주 긴 말도 안 터짐", e.generate({{"user", l}}, 40, 1, nullptr).size() == 2);
        const int cores = std::max(2u, std::thread::hardware_concurrency()); double t[2];
        for (int i = 0; i < 2; i++) { e.threads(i ? cores * 2 : cores); e.reset(); e.generate(g, 24, 1, nullptr); t[i] = e.prompt_s + e.gen_s; }
        printf("코어 %d개: 딱 맞게 %.2f초, 두 배로 %.2f초\n", cores, t[0], t[1]); ok("코어가 바빠도 안 멈춤", t[1] < t[0] * 8 + 1);
        return bad;
    }
    if (!strcmp(v[2], "speed")) {                             // 빨라지는 방법 비교
        std::vector<Msg> h{{"system", "한국어 반말로 짧게 답해."}, {"user", "옛날 이야기 하나 길게 해줘"}}; e.threads(nt); e.generate(h, 32, 1, nullptr, 1);
        for (int n : {2, 1}) { e.reset(); e.generate(h, 60, 7, nullptr, n); printf("%s 스레드 %d, 답 %d개: 읽기 %.0f조각/초, 답마다 쓰기 %.1f조각/초\n", e.repack ? "램 더 씀" : "기본", nt, n, e.prompt_n / e.prompt_s, e.gen_n / e.gen_s / n); }
        return 0;
    }
    // 앱이 쓰는 말투 본보기(talk.txt) 그대로 확인. 파일: "# 이름" / 지시 / 말 / 답 / 말 / 답 ...
    FILE * f = fopen(v[2], "r"); if (!f) return 1; char l[4000]; std::vector<std::pair<std::string, std::vector<Msg>>> sets;
    while (fgets(l, sizeof l, f)) { l[strcspn(l, "\n")] = 0; if (l[0] == '#') { sets.push_back({l, {}}); continue; } if (!l[0]) continue; auto & m = sets.back().second; m.push_back({m.empty() ? "system" : m.size() % 2 ? "user" : "assistant", l}); }
    auto has = [](const std::string & s, const char * w) { return s.find(w) != std::string::npos; }; int right = 0, all = 0;
    for (auto & [name, m] : sets) {
        printf("\n\n##### %s %s\n", name.c_str(), e.warm(m) ? "" : "(미리 읽기 실패)");
        for (auto [q, w] : std::vector<std::pair<const char *, const char *>>{{"물은 몇 도에 끓어?", "100"}, {"한국 수도가 어디야?", "서울"}, {"세종대왕이 뭘 만들었어?", "한글"}, {"일주일은 며칠이야?", "7"}, {"심심해", ""}, {"배고픈데 뭐 먹지?", ""}, {"하늘은 왜 파래?", ""}, {"너 누구야?", ""}, {"나 오늘 시험 망쳤어", ""}, {"잠 안 올 때 어떻게 해?", ""}}) {
            auto h = m; auto a = ask(e, h, q, 0, 320); if (*w) { all++; right += has(a, w); } }
        auto h = m; ask(e, h, "안녕! 내 이름은 민수야.", 1, 320); all++; right += has(ask(e, h, "내 이름이 뭐라고 했지?", 0, 320), "민수");
    }
    printf("\n맞힌 문제 %d / %d\n", right, all); ok("쉬운 문제는 거의 맞힘", right * 10 >= all * 8);
    return bad;
}
