// KeySound: 키보드/클릭 소리를 가상 마이크(VB-CABLE)로 보내는 프로그램
// 키 입력은 소리 재생에만 쓰고 저장하거나 전송하지 않는다.
#define UNICODE
#define _UNICODE
#define NOMINMAX
#include <windows.h>
#include <windowsx.h>
#include <commdlg.h>
#include <shlobj.h>
#include <imm.h>
#include <algorithm>
using std::min; using std::max;
#include <gdiplus.h>
#include <atomic>
#include <cmath>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
#define MA_NO_ENCODING
#define MA_NO_ENGINE
#define MA_NO_NODE_GRAPH
#define MA_NO_RESOURCE_MANAGER
#define MA_NO_GENERATION
#define MA_ENABLE_ONLY_SPECIFIC_BACKENDS
#define MA_ENABLE_WASAPI
#include "miniaudio.h"
using namespace Gdiplus;
using std::wstring;
using std::string;

static const int SR = 48000, W = 720, H = 580, DEF = 0;
static const UINT WM_KEYVIS = WM_APP + 1, WM_TOGGLE = WM_APP + 2, WM_SHOWME = WM_APP + 3;

typedef std::shared_ptr<std::vector<float>> Pcm; // 48k 스테레오
struct Slot { int type = 0; int builtin = 0; wstring path; Pcm pcm; }; // 0 기본, 1 내장, 2 파일, 3 무음

static HWND g_wnd;
static float g_sc = 1;
static std::mutex g_mapMx;
static std::map<int, Slot> g_map;
static std::vector<Pcm> g_built;
static const wchar_t* BN[] = { L"타자기", L"딸깍", L"점프", L"두둥", L"띠링", L"뿅" };
static std::atomic<bool> g_on{ true }, g_monitor{ true };
static std::atomic<int> g_volMic{ 100 }, g_volFx{ 70 };
static std::atomic<bool> g_down[256];
static DWORD g_last[256];
static int g_sel = VK_SPACE;

// ---------- 유틸 ----------
static string u8(const wstring& s) { int n = WideCharToMultiByte(CP_UTF8, 0, s.data(), (int)s.size(), 0, 0, 0, 0); string r(n, 0); WideCharToMultiByte(CP_UTF8, 0, s.data(), (int)s.size(), &r[0], n, 0, 0); return r; }
static wstring u16(const string& s) { int n = MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), 0, 0); wstring r(n, 0); MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), &r[0], n); return r; }
static wstring base(const wstring& p) { size_t i = p.find_last_of(L"\\/"); return i == wstring::npos ? p : p.substr(i + 1); }

// ---------- 내장 소리 ----------
template<class F> static Pcm synth(float sec, F f) {
    int n = int(sec * SR); auto p = std::make_shared<std::vector<float>>(n * 2);
    for (int i = 0; i < n; i++) { float t = float(i) / SR, tail = min(1.f, (n - i) / 480.f), v = f(t) * tail; (*p)[i * 2] = (*p)[i * 2 + 1] = v; }
    return p;
}
static float sq(float ph) { return fmodf(ph, 1.f) < .5f ? 1.f : -1.f; }
static void makeBuiltins() {
    const float T = 6.2831853f; static unsigned r = 1;
    auto noise = [] { r = r * 1664525u + 1013904223u; return float(int(r)) / 2147483648.f; };
    g_built.push_back(synth(.09f, [&](float t) { return .8f * noise() * expf(-t * 160) + .5f * sinf(T * 190 * t) * expf(-t * 60) + (t > .035f ? .3f * noise() * expf(-(t - .035f) * 220) : 0); }));
    g_built.push_back(synth(.05f, [&](float t) { return .7f * noise() * expf(-t * 500) + .5f * sinf(T * 2300 * t) * expf(-t * 180); }));
    g_built.push_back(synth(.24f, [&](float t) { return .35f * sq(300 * t + 1300 * t * t) * expf(-t * 7); }));
    g_built.push_back(synth(.9f, [&](float t) { auto h = [&](float x, float a) { return x < 0 ? 0.f : a * sinf(T * (62 * x + 3.2f * (1 - expf(-x * 28)))) * expf(-x * 6); }; return h(t, .7f) + h(t - .19f, .95f); }));
    g_built.push_back(synth(.7f, [&](float t) { float a = .4f * sinf(T * 1318.5f * t) * expf(-t * 9); if (t > .09f) a += .45f * sinf(T * 1975.5f * t) * expf(-(t - .09f) * 6); return a; }));
    g_built.push_back(synth(.16f, [&](float t) { return .7f * sinf(T * (420 * t + 4200 * t * t)) * expf(-t * 14); }));
}

// ---------- 파일 읽기 ----------
static const ma_uint64 MAXF = (ma_uint64)SR * 300;
static Pcm loadFile(const wstring& path, bool* cut = nullptr) {
    ma_decoder d; ma_decoder_config c = ma_decoder_config_init(ma_format_f32, 2, SR);
    if (ma_decoder_init_file_w(path.c_str(), &c, &d) != MA_SUCCESS) return nullptr;
    auto p = std::make_shared<std::vector<float>>(); float buf[8192]; ma_uint64 got, total = 0;
    while (total < MAXF && ma_decoder_read_pcm_frames(&d, buf, 4096, &got) == MA_SUCCESS && got) { p->insert(p->end(), buf, buf + got * 2); total += got; }
    ma_decoder_uninit(&d);
    if (cut) *cut = total >= MAXF;
    return total ? p : nullptr;
}

// ---------- 소리 섞기 ----------
struct Mixer {
    struct V { Pcm p; size_t pos; };
    std::mutex mx; std::vector<V> v;
    void play(const Pcm& p) { std::lock_guard<std::mutex> l(mx); if (v.size() >= 32) v.erase(v.begin()); v.push_back({ p, 0 }); }
    void mix(float* out, ma_uint32 n, float g) {
        std::lock_guard<std::mutex> l(mx);
        for (auto& x : v) { size_t m = min((size_t)n * 2, x.p->size() - x.pos); const float* s = x.p->data() + x.pos; for (size_t i = 0; i < m; i++) out[i] += s[i] * g; x.pos += m; }
        v.erase(std::remove_if(v.begin(), v.end(), [](V& x) { return x.pos >= x.p->size(); }), v.end());
    }
    void clear() { std::lock_guard<std::mutex> l(mx); v.clear(); }
};
static Mixer g_mixCable, g_mixSpk;
static ma_pcm_rb g_rb; static bool g_primed;
static float clip(float x) { float a = fabsf(x); if (a <= .8f) return x; float y = .8f + .2f * tanhf((a - .8f) / .2f); return x < 0 ? -y : y; }

static void cbMic(ma_device*, void*, const void* in, ma_uint32 n) {
    const float* s = (const float*)in;
    while (n) { ma_uint32 k = n; void* p; if (ma_pcm_rb_acquire_write(&g_rb, &k, &p) != MA_SUCCESS || !k) break; memcpy(p, s, k * 4); ma_pcm_rb_commit_write(&g_rb, k); s += k; n -= k; }
}
static void cbCable(ma_device*, void* o, const void*, ma_uint32 n) {
    float* out = (float*)o; memset(out, 0, n * 8);
    const ma_uint32 target = 1440; ma_uint32 av = ma_pcm_rb_available_read(&g_rb);
    if (av > target + 4800 + n) { ma_pcm_rb_seek_read(&g_rb, av - target - n); }
    if (!g_primed && av >= max(target, n)) g_primed = true;
    if (g_primed) {
        float g = g_volMic / 100.f; ma_uint32 done = 0;
        while (done < n) { ma_uint32 k = n - done; void* p; if (ma_pcm_rb_acquire_read(&g_rb, &k, &p) != MA_SUCCESS || !k) break; float* s = (float*)p; for (ma_uint32 i = 0; i < k; i++) { out[(done + i) * 2] = out[(done + i) * 2 + 1] = s[i] * g; } ma_pcm_rb_commit_read(&g_rb, k); done += k; }
        if (done < n) g_primed = false;
    }
    g_mixCable.mix(out, n, g_volFx / 100.f);
    for (ma_uint32 i = 0; i < n * 2; i++) out[i] = clip(out[i]);
}
static void cbSpk(ma_device*, void* o, const void*, ma_uint32 n) {
    float* out = (float*)o; memset(out, 0, n * 8); g_mixSpk.mix(out, n, g_volFx / 100.f);
    for (ma_uint32 i = 0; i < n * 2; i++) out[i] = clip(out[i]);
}

// ---------- 장치 ----------
struct Dev { ma_device_id id; wstring name; bool def, cable; };
static ma_context g_ctx; static bool g_ctxOk;
static ma_device g_dMic, g_dCable, g_dSpk; static bool g_oMic, g_oCable, g_oSpk;
static std::vector<Dev> g_caps, g_plays;
static wstring g_wantMic, g_wantSpk, g_nMic, g_nSpk; // want: 장치 id, 빈칸 = 자동

static bool enumerate() {
    ma_device_info *p, *c; ma_uint32 np, nc; g_caps.clear(); g_plays.clear();
    if (!g_ctxOk || ma_context_get_devices(&g_ctx, &p, &np, &c, &nc) != MA_SUCCESS) return false;
    auto conv = [](ma_device_info& i) { Dev d; d.id = i.id; d.name = u16(i.name); d.def = i.isDefault; d.cable = d.name.find(L"VB-Audio") != wstring::npos || d.name.find(L"CABLE") != wstring::npos; return d; };
    for (ma_uint32 i = 0; i < np; i++) g_plays.push_back(conv(p[i]));
    for (ma_uint32 i = 0; i < nc; i++) g_caps.push_back(conv(c[i]));
    return true;
}
static Dev* pick(std::vector<Dev>& v, const wstring& want) {
    for (auto& d : v) if (!want.empty() && want == (const wchar_t*)d.id.wasapi) return &d;
    for (auto& d : v) if (d.def && !d.cable) return &d;   // CABLE이 기본 장치로 바뀌어 있어도 진짜 장치를 쓴다
    for (auto& d : v) if (!d.cable) return &d;
    return nullptr;
}
static Dev* findCable() {
    for (auto& d : g_plays) if (d.name.find(L"CABLE Input") != wstring::npos) return &d;
    for (auto& d : g_plays) if (d.name.find(L"VB-Audio Virtual Cable") != wstring::npos) return &d;
    return nullptr;
}
static bool openDev(ma_device* dev, Dev* d, bool cap, ma_device_data_proc cb) {
    ma_device_config c = ma_device_config_init(cap ? ma_device_type_capture : ma_device_type_playback);
    if (cap) { c.capture.pDeviceID = &d->id; c.capture.format = ma_format_f32; c.capture.channels = 1; }
    else { c.playback.pDeviceID = &d->id; c.playback.format = ma_format_f32; c.playback.channels = 2; }
    c.sampleRate = SR; c.periodSizeInMilliseconds = 10; c.dataCallback = cb;
    if (ma_device_init(&g_ctx, &c, dev) != MA_SUCCESS) return false;
    if (ma_device_start(dev) != MA_SUCCESS) { ma_device_uninit(dev); return false; }
    return true;
}
static void closeAll() {
    if (g_oMic) ma_device_uninit(&g_dMic);
    if (g_oCable) ma_device_uninit(&g_dCable);
    if (g_oSpk) ma_device_uninit(&g_dSpk);
    g_oMic = g_oCable = g_oSpk = false; g_mixCable.clear(); g_mixSpk.clear();
}
static void openAll() {
    closeAll(); enumerate(); ma_pcm_rb_reset(&g_rb); g_primed = false; g_nMic.clear(); g_nSpk.clear();
    if (Dev* d = findCable()) g_oCable = openDev(&g_dCable, d, false, cbCable);
    if (Dev* d = pick(g_plays, g_wantSpk)) { g_oSpk = openDev(&g_dSpk, d, false, cbSpk); if (g_oSpk) g_nSpk = d->name; }
    if (Dev* d = pick(g_caps, g_wantMic)) { g_oMic = openDev(&g_dMic, d, true, cbMic); if (g_oMic) g_nMic = d->name; }
}
static void watchDevices() { // 뽑힘/새로 설치 감지
    static int tick = 0; tick++;
    bool dead = (g_oMic && !ma_device_is_started(&g_dMic)) || (g_oCable && !ma_device_is_started(&g_dCable)) || (g_oSpk && !ma_device_is_started(&g_dSpk));
    bool re = dead;
    if (!re && (!g_oCable || !g_oMic || !g_oSpk) && enumerate())
        re = (!g_oCable && findCable()) || (!g_oMic && pick(g_caps, g_wantMic)) || (!g_oSpk && pick(g_plays, g_wantSpk));
    if (re && (dead || tick % 2 == 0)) { openAll(); InvalidateRect(g_wnd, 0, 0); }
}

// ---------- 재생 ----------
static Pcm soundOf(int k) { // g_mapMx 잠근 상태에서 호출
    auto it = g_map.find(k);
    if (it == g_map.end() || it->second.type == 0) { if (k == DEF) return nullptr; return soundOf(DEF); }
    Slot& s = it->second;
    return s.type == 1 ? g_built[s.builtin] : s.type == 2 ? s.pcm : nullptr;
}
static void fire(int k, bool preview = false) {
    Pcm p; { std::lock_guard<std::mutex> l(g_mapMx); p = soundOf(k); }
    if (!p) return;
    if (!preview && g_oCable) g_mixCable.play(p);
    if ((preview || g_monitor) && g_oSpk) g_mixSpk.play(p);
}

// ---------- 전역 입력 감지 (전용 스레드) ----------
static int norm(int v) {
    switch (v) { case VK_LSHIFT: case VK_RSHIFT: return VK_SHIFT; case VK_LCONTROL: case VK_RCONTROL: return VK_CONTROL; case VK_LMENU: case VK_RMENU: return VK_MENU; case VK_RWIN: return VK_LWIN; }
    return v;
}
static void vis() { PostMessage(g_wnd, WM_KEYVIS, 0, 0); }
static LRESULT CALLBACK hkKey(int c, WPARAM w, LPARAM l) {
    if (c == HC_ACTION) {
        int k = norm(((KBDLLHOOKSTRUCT*)l)->vkCode & 255); DWORD now = GetTickCount();
        if (w == WM_KEYDOWN || w == WM_SYSKEYDOWN) {
            bool fresh = !g_down[k] || now - g_last[k] > 1500; // 떼는 신호를 놓쳤을 때 복구
            g_last[k] = now;
            if (fresh) { g_down[k] = true; if (k == VK_F8) PostMessage(g_wnd, WM_TOGGLE, 0, 0); else if (g_on) fire(k); vis(); }
        } else { g_down[k] = false; vis(); }
    }
    return CallNextHookEx(0, c, w, l);
}
static LRESULT CALLBACK hkMouse(int c, WPARAM w, LPARAM l) {
    if (c == HC_ACTION && w != WM_MOUSEMOVE) {
        auto* m = (MSLLHOOKSTRUCT*)l; int k = 0; bool dn = false;
        switch (w) {
        case WM_LBUTTONDOWN: dn = true; case WM_LBUTTONUP: k = VK_LBUTTON; break;
        case WM_RBUTTONDOWN: dn = true; case WM_RBUTTONUP: k = VK_RBUTTON; break;
        case WM_MBUTTONDOWN: dn = true; case WM_MBUTTONUP: k = VK_MBUTTON; break;
        case WM_XBUTTONDOWN: dn = true; case WM_XBUTTONUP: k = HIWORD(m->mouseData) == XBUTTON1 ? VK_XBUTTON1 : VK_XBUTTON2; break;
        }
        if (k) { g_down[k] = dn; if (dn && g_on && WindowFromPoint(m->pt) != g_wnd) fire(k); vis(); }
    }
    return CallNextHookEx(0, c, w, l);
}
static DWORD WINAPI hookThread(void*) {
    SetThreadPriority(GetCurrentThread(), THREAD_PRIORITY_HIGHEST);
    HHOOK a = SetWindowsHookEx(WH_KEYBOARD_LL, hkKey, GetModuleHandle(0), 0), b = SetWindowsHookEx(WH_MOUSE_LL, hkMouse, GetModuleHandle(0), 0);
    if (!a || !b) MessageBox(g_wnd, L"키보드·마우스 감지를 시작하지 못했어요.", L"KeySound", MB_ICONERROR);
    MSG m; while (GetMessage(&m, 0, 0, 0) > 0) DispatchMessage(&m);
    return 0;
}

// ---------- 설정 ----------
static wstring cfgPath() { wchar_t p[MAX_PATH]; SHGetFolderPathW(0, CSIDL_APPDATA, 0, 0, p); wstring d = wstring(p) + L"\\KeySound"; CreateDirectoryW(d.c_str(), 0); return d + L"\\settings.txt"; }
static void save() {
    string s = "mic=" + std::to_string(g_volMic) + "\nfx=" + std::to_string(g_volFx) + "\nmonitor=" + std::to_string((int)g_monitor) + "\ncapdev=" + u8(g_wantMic) + "\nspkdev=" + u8(g_wantSpk) + "\n";
    for (auto& e : g_map) { auto& v = e.second; s += "key" + std::to_string(e.first) + "=" + (v.type == 1 ? "b:" + std::to_string(v.builtin) : v.type == 2 ? "f:" + u8(v.path) : v.type == 3 ? string("n") : string("d")) + "\n"; }
    HANDLE f = CreateFileW(cfgPath().c_str(), GENERIC_WRITE, 0, 0, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, 0); if (f == INVALID_HANDLE_VALUE) return;
    DWORD n; WriteFile(f, s.data(), (DWORD)s.size(), &n, 0); CloseHandle(f);
}
static void setB(int k, int b) { Slot s; s.type = 1; s.builtin = b; g_map[k] = s; }
static void load() {
    setB(DEF, 0); setB(VK_LBUTTON, 1); setB(VK_RBUTTON, 1); setB(VK_MBUTTON, 1); setB(VK_SPACE, 2); setB(VK_RETURN, 3);
    HANDLE f = CreateFileW(cfgPath().c_str(), GENERIC_READ, FILE_SHARE_READ, 0, OPEN_EXISTING, 0, 0); if (f == INVALID_HANDLE_VALUE) return;
    string s(GetFileSize(f, 0), 0); DWORD n = 0; ReadFile(f, &s[0], (DWORD)s.size(), &n, 0); CloseHandle(f); s.resize(n);
    if (s.find("key0=") == string::npos) return;
    g_map.clear(); size_t i = 0;
    while (i < s.size()) {
        size_t e = s.find('\n', i); if (e == string::npos) e = s.size(); string ln = s.substr(i, e - i); i = e + 1;
        size_t q = ln.find('='); if (q == string::npos) continue; string k = ln.substr(0, q), v = ln.substr(q + 1);
        auto pct = [&] { return max(0, min(100, atoi(v.c_str()))); };
        if (k == "mic") g_volMic = pct(); else if (k == "fx") g_volFx = pct(); else if (k == "monitor") g_monitor = v == "1";
        else if (k == "capdev") g_wantMic = u16(v); else if (k == "spkdev") g_wantSpk = u16(v);
        else if (k.compare(0, 3, "key") == 0) {
            int id = atoi(k.c_str() + 3); if (id < 0 || id > 255 || v.empty()) continue; Slot t;
            if (v[0] == 'b') { t.type = 1; t.builtin = max(0, min(5, atoi(v.c_str() + 2))); }
            else if (v[0] == 'f' && v.size() > 2) { t.type = 2; t.path = u16(v.substr(2)); t.pcm = loadFile(t.path); }
            else if (v[0] == 'n') t.type = 3; else continue;
            g_map[id] = t;
        }
    }
}

// ---------- 화면 ----------
struct Key { const wchar_t* t; int vk; float w; };
static const std::vector<std::vector<Key>> ROWS = {
    {{L"1",'1',1},{L"2",'2',1},{L"3",'3',1},{L"4",'4',1},{L"5",'5',1},{L"6",'6',1},{L"7",'7',1},{L"8",'8',1},{L"9",'9',1},{L"0",'0',1},{L"지움",VK_BACK,1.5f}},
    {{L"Tab",VK_TAB,1.3f},{L"Q",'Q',1},{L"W",'W',1},{L"E",'E',1},{L"R",'R',1},{L"T",'T',1},{L"Y",'Y',1},{L"U",'U',1},{L"I",'I',1},{L"O",'O',1},{L"P",'P',1}},
    {{L"Caps",VK_CAPITAL,1.4f},{L"A",'A',1},{L"S",'S',1},{L"D",'D',1},{L"F",'F',1},{L"G",'G',1},{L"H",'H',1},{L"J",'J',1},{L"K",'K',1},{L"L",'L',1},{L"엔터",VK_RETURN,1.7f}},
    {{L"Shift",VK_SHIFT,1.8f},{L"Z",'Z',1},{L"X",'X',1},{L"C",'C',1},{L"V",'V',1},{L"B",'B',1},{L"N",'N',1},{L"M",'M',1},{L",",VK_OEM_COMMA,1},{L".",VK_OEM_PERIOD,1},{L"↑",VK_UP,1}},
    {{L"Ctrl",VK_CONTROL,1.3f},{L"Alt",VK_MENU,1.3f},{L"스페이스",VK_SPACE,4.6f},{L"한영",VK_HANGUL,1.3f},{L"←",VK_LEFT,1},{L"↓",VK_DOWN,1},{L"→",VK_RIGHT,1}},
};
enum { B_KEY = 1, B_ON, B_DEF, B_PICK, B_TEST, B_VMIC, B_VFX, B_MON, B_MIC, B_SPK };
struct Hit { RectF r; int id, vk; const wchar_t* t; };
static std::vector<Hit> g_hits; static int g_hot = -1, g_drag = 0;
static const Color BG(201, 209, 211), INK(29, 38, 41), DARK(56, 69, 74), CAP(238, 241, 241), ORG(242, 118, 46), WHITE(255, 255, 255);
static const RectF R_MOUSE(578, 120, 118, 200), R_VM(448, 392, 190, 28), R_VF(448, 424, 190, 28);

static void buildHits() {
    auto add = [](float x, float y, float w, float h, int id, int vk = 0, const wchar_t* t = L"") { g_hits.push_back({ RectF(x, y, w, h), id, vk, t }); };
    float y = 98;
    for (auto& r : ROWS) { float u = 0; for (auto& k : r) u += k.w; float per = (514 - 6.f * (r.size() - 1)) / u, x = 36; for (auto& k : r) { add(x, y, k.w * per, 44, B_KEY, k.vk, k.t); x += k.w * per + 6; } y += 50; }
    add(588, 130, 36, 84, B_KEY, VK_LBUTTON, L"좌"); add(628, 130, 18, 84, B_KEY, VK_MBUTTON, L"휠"); add(650, 130, 36, 84, B_KEY, VK_RBUTTON, L"우");
    add(566, 22, 130, 46, B_ON); add(424, 22, 130, 46, B_DEF);
    add(42, 446, 176, 46, B_PICK); add(226, 446, 74, 46, B_TEST);
    add(R_VM.X - 8, R_VM.Y, R_VM.Width + 16, 28, B_VMIC); add(R_VF.X - 8, R_VF.Y, R_VF.Width + 16, 28, B_VFX); add(368, 460, 110, 32, B_MON);
    add(24, 522, 210, 40, B_MIC); add(242, 522, 210, 40, B_SPK);
}
static wstring keyName(int k) {
    if (k == DEF) return L"기본 소리"; if (k == VK_LBUTTON) return L"왼쪽 클릭"; if (k == VK_RBUTTON) return L"오른쪽 클릭"; if (k == VK_MBUTTON) return L"휠 클릭"; if (k == VK_XBUTTON1) return L"옆 버튼 1"; if (k == VK_XBUTTON2) return L"옆 버튼 2";
    for (auto& r : ROWS) for (auto& x : r) if (x.vk == k) return x.t;
    if (k == VK_ESCAPE) return L"Esc"; if (k == VK_LWIN) return L"Win"; if (k == VK_HANJA) return L"한자";
    UINT sc = MapVirtualKey(k, MAPVK_VK_TO_VSC); bool ext = (k >= VK_PRIOR && k <= VK_DOWN) || k == VK_INSERT || k == VK_DELETE || k == VK_DIVIDE || k == VK_NUMLOCK;
    wchar_t b[64]; if (GetKeyNameTextW((sc << 16) | (ext ? 1 << 24 : 0), b, 64) > 0) return b;
    return L"키 " + std::to_wstring(k);
}
static wstring soundName(int k) {
    auto it = g_map.find(k);
    if (it == g_map.end() || it->second.type == 0) return L"기본: " + soundName(DEF);
    Slot& s = it->second; if (s.type == 1) return BN[s.builtin]; if (s.type == 3) return L"소리 없음";
    return s.pcm ? base(s.path) : L"파일 없음: " + base(s.path);
}
static void rr(GraphicsPath& p, RectF r, float a, float b, float c, float d) { // 모서리: 좌상 우상 우하 좌하
    p.AddArc(r.X, r.Y, a * 2, a * 2, 180, 90); p.AddArc(r.GetRight() - b * 2, r.Y, b * 2, b * 2, 270, 90);
    p.AddArc(r.GetRight() - c * 2, r.GetBottom() - c * 2, c * 2, c * 2, 0, 90); p.AddArc(r.X, r.GetBottom() - d * 2, d * 2, d * 2, 90, 90); p.CloseFigure();
}
static void box(Graphics& g, RectF r, float rad, Color c) { GraphicsPath p; rr(p, r, rad, rad, rad, rad); SolidBrush b(c); g.FillPath(&b, &p); }
static void ring(Graphics& g, RectF r, float rad, Color c, float w) { r.Inflate(-w / 2, -w / 2); GraphicsPath p; rr(p, r, rad, rad, rad, rad); Pen n(c, w); g.DrawPath(&n, &p); }
static void text(Graphics& g, const wstring& s, RectF r, float px, bool bold, Color c, int al = 0) {
    static FontFamily mg(L"Malgun Gothic"); static const FontFamily* ff = mg.IsAvailable() ? &mg : FontFamily::GenericSansSerif();
    Font f(ff, px, bold ? FontStyleBold : FontStyleRegular, UnitPixel); SolidBrush b(c);
    StringFormat sf(StringFormatFlagsNoWrap); sf.SetAlignment(al == 1 ? StringAlignmentCenter : al == 2 ? StringAlignmentFar : StringAlignmentNear); sf.SetLineAlignment(StringAlignmentCenter); sf.SetTrimming(StringTrimmingEllipsisCharacter);
    g.DrawString(s.c_str(), -1, &f, r, &sf, &b);
}
static Color shade(Color c, float k) { return Color(BYTE(c.GetR() * k), BYTE(c.GetG() * k), BYTE(c.GetB() * k)); }
static void slider(Graphics& g, RectF r, int v) {
    float y = r.Y + r.Height / 2, x = r.X + r.Width * v / 100; box(g, RectF(r.X, y - 3, r.Width, 6), 3, Color(183, 193, 196)); if (v > 2) box(g, RectF(r.X, y - 3, x - r.X, 6), 3, INK); SolidBrush b(INK); g.FillEllipse(&b, x - 8, y - 8, 16.f, 16.f);
}
static void paint(Graphics& g) {
    g.SetSmoothingMode(SmoothingModeAntiAlias); g.SetTextRenderingHint(TextRenderingHintAntiAliasGridFit); g.Clear(BG); g.ScaleTransform(g_sc, g_sc);
    text(g, L"KeySound", RectF(20, 18, 300, 32), 24, true, INK); text(g, L"소리를 넣을 키를 누르세요", RectF(20, 48, 330, 24), 15, false, INK);
    box(g, RectF(24, 86, 538, 268), 12, DARK); box(g, R_MOUSE, 58, DARK); box(g, RectF(24, 372, 672, 136), 12, CAP);
    for (size_t i = 0; i < g_hits.size(); i++) {
        auto& h = g_hits[i]; bool hot = (int)i == g_hot; float hk = hot ? .93f : 1;
        if (h.id == B_KEY) {
            auto it = g_map.find(h.vk); bool set = it != g_map.end() && it->second.type != 0, mute = set && it->second.type == 3, dn = g_down[h.vk & 255];
            Color c = shade(mute ? Color(150, 162, 166) : set ? ORG : CAP, hk); RectF r = h.r; GraphicsPath p; bool ms = h.vk < 8;
            if (ms) { float L = h.vk == VK_LBUTTON ? 34.f : 6.f, R = h.vk == VK_RBUTTON ? 34.f : 6.f; rr(p, r, L, R, 6, 6); } else rr(p, r, 6, 6, 6, 6);
            SolidBrush lo(shade(c, dn ? .8f : .84f)); g.FillPath(&lo, &p);
            if (!dn) { GraphicsPath q; RectF t = r; t.Height -= 5; if (ms) { float L = h.vk == VK_LBUTTON ? 34.f : 6.f, R = h.vk == VK_RBUTTON ? 34.f : 6.f; rr(q, t, L, R, 6, 6); } else rr(q, t, 6, 6, 6, 6); SolidBrush hi(c); g.FillPath(&hi, &q); }
            if (g_sel == h.vk) { Pen w(WHITE, 3); g.DrawPath(&w, &p); }
            RectF t = r; t.Inflate(6, 0); if (!dn) t.Height -= 5; text(g, h.t, t, h.vk == VK_MBUTTON ? 11.f : 13.f, true, INK, 1);
        }
        else if (h.id == B_ON) { bool on = g_on; box(g, h.r, 8, on ? shade(INK, hot ? 1.5f : 1) : shade(Color(150, 162, 166), hk)); text(g, on ? L"켜짐 (F8)" : L"꺼짐 (F8)", h.r, 16, true, on ? WHITE : INK, 1); }
        else if (h.id == B_DEF) { box(g, h.r, 8, shade(CAP, hk)); if (g_sel == DEF) ring(g, h.r, 8, ORG, 3); text(g, L"기본 소리", h.r, 16, true, INK, 1); }
        else if (h.id == B_PICK) { box(g, h.r, 8, shade(ORG, hk)); text(g, L"소리 고르기", h.r, 15, true, INK, 1); }
        else if (h.id == B_TEST) { box(g, h.r, 8, shade(CAP, hk)); ring(g, h.r, 8, INK, 2); text(g, L"듣기", h.r, 15, false, INK, 1); }
        else if (h.id == B_MIC || h.id == B_SPK) { bool m = h.id == B_MIC; box(g, h.r, 8, shade(CAP, hk)); wstring n = m ? g_nMic : g_nSpk; RectF t = h.r; t.X += 6; t.Width -= 12; text(g, wstring(m ? L"마이크: " : L"스피커: ") + (n.empty() ? L"없음" : n), t, 13, false, n.empty() ? Color(163, 40, 12) : INK); }
    }
    text(g, keyName(g_sel), RectF(38, 384, 262, 32), 21, true, INK); text(g, soundName(g_sel), RectF(38, 414, 300, 26), 14, false, INK);
    text(g, L"내 목소리", RectF(364, 392, 84, 28), 14, false, INK); text(g, L"효과음", RectF(364, 424, 84, 28), 14, false, INK);
    slider(g, R_VM, g_volMic); slider(g, R_VF, g_volFx); text(g, std::to_wstring(g_volMic), RectF(640, 392, 48, 28), 14, true, INK, 2); text(g, std::to_wstring(g_volFx), RectF(640, 424, 48, 28), 14, true, INK, 2);
    text(g, L"나도 듣기", RectF(364, 460, 84, 32), 14, false, INK); RectF cb(448, 466, 20, 20);
    if (g_monitor) { box(g, cb, 4, INK); Pen p(WHITE, 2.5f); PointF pt[] = { {452.5f,476}, {456.5f,480}, {463.5f,471} }; g.DrawLines(&p, pt, 3); } else ring(g, cb, 4, INK, 2);
    if (g_oCable) { text(g, L"CABLE 연결됨", RectF(458, 521, 240, 21), 13, true, INK); text(g, L"디코·게임 마이크: CABLE Output", RectF(458, 541, 244, 21), 13, false, INK); }
    else { text(g, L"CABLE을 못 찾았어요", RectF(458, 521, 240, 21), 13, true, Color(150, 34, 8)); text(g, L"설치 후 재부팅하세요", RectF(458, 541, 240, 21), 13, false, INK); }
}
static void redraw() { InvalidateRect(g_wnd, 0, 0); }

// ---------- 동작 ----------
static void setSlot(int k, const Slot& s) { { std::lock_guard<std::mutex> l(g_mapMx); if (s.type == 0) g_map.erase(k); else g_map[k] = s; } save(); redraw(); }
static POINT below(int id) { POINT p = { 0,0 }; for (auto& h : g_hits) if (h.id == id) p = { LONG(h.r.X * g_sc), LONG(h.r.GetBottom() * g_sc) }; ClientToScreen(g_wnd, &p); return p; }
static void pickSound() {
    int k = g_sel; HMENU m = CreatePopupMenu(); AppendMenu(m, 0, 1, L"내 파일 고르기 (mp3, wav, flac)..."); AppendMenu(m, MF_SEPARATOR, 0, 0);
    for (int i = 0; i < 6; i++) AppendMenu(m, 0, 10 + i, BN[i]);
    AppendMenu(m, MF_SEPARATOR, 0, 0); if (k != DEF) AppendMenu(m, 0, 2, L"기본 소리 쓰기"); AppendMenu(m, 0, 3, L"소리 없음");
    POINT p = below(B_PICK); int c = TrackPopupMenu(m, TPM_RETURNCMD | TPM_LEFTALIGN | TPM_BOTTOMALIGN, p.x, p.y - int(46 * g_sc), 0, g_wnd, 0); DestroyMenu(m);
    Slot s; if (!c) return;
    if (c >= 10) { s.type = 1; s.builtin = c - 10; } else if (c == 3) s.type = 3;
    else if (c == 1) {
        wchar_t f[2048] = L""; OPENFILENAMEW o = { sizeof o }; o.hwndOwner = g_wnd; o.lpstrFilter = L"소리 파일 (mp3, wav, flac)\0*.mp3;*.wav;*.flac\0"; o.lpstrFile = f; o.nMaxFile = 2048; o.Flags = OFN_FILEMUSTEXIST | OFN_NOCHANGEDIR | OFN_EXPLORER;
        if (!GetOpenFileNameW(&o)) return;
        bool cut = false; SetCursor(LoadCursor(0, IDC_WAIT)); s.type = 2; s.path = f; s.pcm = loadFile(f, &cut);
        if (!s.pcm) { MessageBox(g_wnd, L"이 파일은 읽을 수 없어요. mp3, wav, flac 파일을 골라 주세요.", L"KeySound", MB_ICONWARNING); return; }
        if (cut) MessageBox(g_wnd, L"소리가 길어서 앞 5분만 사용해요.", L"KeySound", MB_ICONINFORMATION);
    }
    setSlot(k, s); fire(k, true);
}
static void pickDevice(bool mic) {
    enumerate(); auto& v = mic ? g_caps : g_plays; wstring& want = mic ? g_wantMic : g_wantSpk; HMENU m = CreatePopupMenu(); AppendMenu(m, want.empty() ? MF_CHECKED : 0, 1, L"자동");
    std::vector<Dev> list; for (auto& d : v) if (!d.cable) list.push_back(d); // CABLE을 고르면 소리가 돌고 돌아서 제외
    for (size_t i = 0; i < list.size(); i++) AppendMenu(m, want == (const wchar_t*)list[i].id.wasapi ? MF_CHECKED : 0, 10 + i, list[i].name.c_str());
    POINT p = below(mic ? B_MIC : B_SPK); int c = TrackPopupMenu(m, TPM_RETURNCMD | TPM_BOTTOMALIGN, p.x, p.y - int(40 * g_sc), 0, g_wnd, 0); DestroyMenu(m); if (!c) return;
    want = c == 1 ? L"" : (const wchar_t*)list[c - 10].id.wasapi; openAll(); save(); redraw();
}
static int hitAt(float x, float y) { for (int i = (int)g_hits.size() - 1; i >= 0; i--) if (g_hits[i].r.Contains(x, y)) return i; return -1; }
static void drag(float x) { const RectF& r = g_drag == B_VMIC ? R_VM : R_VF; int v = max(0, min(100, int((x - r.X) / r.Width * 100 + .5f))); (g_drag == B_VMIC ? g_volMic : g_volFx) = v; redraw(); }
static void select(int k) { g_sel = k; redraw(); }

static LRESULT CALLBACK proc(HWND h, UINT m, WPARAM w, LPARAM l) {
    float mx = GET_X_LPARAM(l) / g_sc, my = GET_Y_LPARAM(l) / g_sc;
    switch (m) {
    case WM_PAINT: { PAINTSTRUCT ps; HDC dc = BeginPaint(h, &ps); RECT r; GetClientRect(h, &r); if (r.right > 0 && r.bottom > 0) { Bitmap b(r.right, r.bottom, PixelFormat32bppPARGB); { Graphics g(&b); paint(g); } Graphics o(dc); o.DrawImage(&b, 0, 0, r.right, r.bottom); } EndPaint(h, &ps); return 0; }
    case WM_ERASEBKGND: return 1;
    case WM_MOUSEMOVE: { if (g_drag) { drag(mx); return 0; } int i = hitAt(mx, my); if (i != g_hot) { g_hot = i; redraw(); TRACKMOUSEEVENT t = { sizeof t, TME_LEAVE, h, 0 }; TrackMouseEvent(&t); } return 0; }
    case WM_MOUSELEAVE: g_hot = -1; redraw(); return 0;
    case WM_SETCURSOR: if (LOWORD(l) == HTCLIENT) { SetCursor(LoadCursor(0, g_hot >= 0 ? IDC_HAND : IDC_ARROW)); return 1; } break;
    case WM_LBUTTONDOWN: { int i = hitAt(mx, my); if (i < 0) return 0; Hit q = g_hits[i];
        switch (q.id) {
        case B_KEY: select(q.vk); fire(q.vk, true); break; case B_DEF: select(DEF); fire(DEF, true); break;
        case B_ON: g_on = !g_on; redraw(); break; case B_TEST: fire(g_sel, true); break;
        case B_VMIC: case B_VFX: g_drag = q.id; SetCapture(h); drag(mx); break;
        case B_MON: g_monitor = !g_monitor; save(); redraw(); break;
        } return 0; }
    case WM_LBUTTONUP: { if (g_drag) { g_drag = 0; ReleaseCapture(); save(); return 0; } int i = hitAt(mx, my); if (i < 0) return 0; int id = g_hits[i].id; if (id == B_PICK) pickSound(); else if (id == B_MIC || id == B_SPK) pickDevice(id == B_MIC); return 0; }
    case WM_CAPTURECHANGED: g_drag = 0; return 0;
    case WM_XBUTTONDOWN: select(HIWORD(w) == XBUTTON1 ? VK_XBUTTON1 : VK_XBUTTON2); return 1;
    case WM_SYSKEYDOWN: if (w == VK_F4) break; // fall through
    case WM_KEYDOWN: if (!(l & (1 << 30)) && w != VK_F8 && w != VK_PROCESSKEY) select((int)w & 255); return 0;
    case WM_SYSKEYUP: case WM_SYSCHAR: return 0;
    case WM_KEYVIS: redraw(); return 0;
    case WM_TOGGLE: g_on = !g_on; redraw(); return 0;
    case WM_SHOWME: ShowWindow(h, SW_RESTORE); SetForegroundWindow(h); return 0;
    case WM_TIMER: watchDevices(); return 0;
    case WM_DPICHANGED: { g_sc = LOWORD(w) / 96.f; RECT* r = (RECT*)l; SetWindowPos(h, 0, r->left, r->top, r->right - r->left, r->bottom - r->top, SWP_NOZORDER); redraw(); return 0; }
    case WM_DESTROY: KillTimer(h, 1); PostQuitMessage(0); return 0;
    }
    return DefWindowProc(h, m, w, l);
}

int WINAPI wWinMain(HINSTANCE hi, HINSTANCE, LPWSTR, int show) {
    CreateMutex(0, 0, L"KeySound_single"); if (GetLastError() == ERROR_ALREADY_EXISTS) { if (HWND o = FindWindow(L"KeySoundWnd", 0)) PostMessage(o, WM_SHOWME, 0, 0); return 0; }
    CoInitializeEx(0, COINIT_APARTMENTTHREADED); GdiplusStartupInput gi; ULONG_PTR tok; GdiplusStartup(&tok, &gi, 0);
    makeBuiltins(); load(); buildHits(); ma_pcm_rb_init(ma_format_f32, 1, SR / 2, 0, 0, &g_rb);
    WNDCLASSEX wc = { sizeof wc }; wc.lpfnWndProc = proc; wc.hInstance = hi; wc.lpszClassName = L"KeySoundWnd"; wc.hIcon = wc.hIconSm = LoadIcon(hi, MAKEINTRESOURCE(1)); wc.hCursor = LoadCursor(0, IDC_ARROW); RegisterClassEx(&wc);
    HDC s = GetDC(0); g_sc = GetDeviceCaps(s, LOGPIXELSX) / 96.f; ReleaseDC(0, s);
    DWORD st = WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_MINIMIZEBOX; RECT r = { 0,0,LONG(W * g_sc),LONG(H * g_sc) }; AdjustWindowRect(&r, st, 0);
    g_wnd = CreateWindow(wc.lpszClassName, L"KeySound", st, CW_USEDEFAULT, CW_USEDEFAULT, r.right - r.left, r.bottom - r.top, 0, 0, hi, 0);
    ImmAssociateContext(g_wnd, 0); // 한글 상태에서도 키를 그대로 받기
    ma_context_config cc = ma_context_config_init(); ma_backend be = ma_backend_wasapi; g_ctxOk = ma_context_init(&be, 1, &cc, &g_ctx) == MA_SUCCESS; openAll();
    DWORD tid; CreateThread(0, 0, hookThread, 0, 0, &tid); SetTimer(g_wnd, 1, 2000, 0); ShowWindow(g_wnd, show);
    MSG m; while (GetMessage(&m, 0, 0, 0) > 0) { TranslateMessage(&m); DispatchMessage(&m); }
    PostThreadMessage(tid, WM_QUIT, 0, 0); save(); closeAll(); if (g_ctxOk) ma_context_uninit(&g_ctx); ExitProcess(0);
}
