#include <jni.h>
#include <sys/auxv.h>
#include "engine.h"
#define F(r, n) extern "C" JNIEXPORT r JNICALL Java_com_example_secretai_Native_##n
static std::string str(JNIEnv * e, jbyteArray a) { std::string s(e->GetArrayLength(a), 0); e->GetByteArrayRegion(a, 0, s.size(), (jbyte *) &s[0]); return s; }
static jbyteArray arr(JNIEnv * e, const std::string & s) { jbyteArray a = e->NewByteArray(s.size()); e->SetByteArrayRegion(a, 0, s.size(), (const jbyte *) s.data()); return a; }
static std::vector<Msg> msgs(JNIEnv * e, jobjectArray roles, jobjectArray texts) {
    std::vector<Msg> m; int n = e->GetArrayLength(roles);
    for (int i = 0; i < n; i++) {
        auto r = (jbyteArray) e->GetObjectArrayElement(roles, i); auto t = (jbyteArray) e->GetObjectArrayElement(texts, i);
        m.push_back({str(e, r), str(e, t)}); e->DeleteLocalRef(r); e->DeleteLocalRef(t);
    }
    return m;
}
// 계산 명령(dotprod, fp16)이 없는 오래된 폰이면 튕기지 않고 안내하려고 먼저 물어봄
F(jboolean, supported)(JNIEnv *, jobject) {
#ifdef __aarch64__
    unsigned long h = getauxval(AT_HWCAP); return (h & (1ul << 20)) && (h & (1ul << 10));
#else
    return true;
#endif
}
static std::atomic<bool> quit{false};
F(jlong, load)(JNIEnv * e, jobject, jbyteArray path, jint nt) {
    quit = false; auto * g = new Engine(); if (!g->load(str(e, path).c_str(), 2048, nt, [](float) { return !quit; })) { delete g; return 0; } return (jlong) g;
}
F(void, quitLoad)(JNIEnv *, jobject) { quit = true; }
F(void, threads)(JNIEnv *, jobject, jlong h, jint n) { ((Engine *) h)->threads(n); }
F(jdouble, speed)(JNIEnv *, jobject, jlong h) { auto * g = (Engine *) h; return g->gen_n >= 16 && g->gen_s > 0 ? g->gen_n / g->gen_s : 0; }
F(void, stop)(JNIEnv *, jobject, jlong h, jboolean on) { ((Engine *) h)->stop = on; }
F(jboolean, warm)(JNIEnv * e, jobject, jlong h, jobjectArray r, jobjectArray t) { return ((Engine *) h)->warm(msgs(e, r, t)); }
F(void, choose)(JNIEnv *, jobject, jlong h, jint k) { ((Engine *) h)->choose(k); }
F(void, reset)(JNIEnv *, jobject, jlong h) { ((Engine *) h)->reset(); }
F(jbyteArray, name)(JNIEnv * e, jobject, jlong h) { return arr(e, ((Engine *) h)->name()); }
F(void, free)(JNIEnv *, jobject, jlong h) { delete (Engine *) h; }
F(jobjectArray, generate)(JNIEnv * e, jobject, jlong h, jobjectArray roles, jobjectArray texts, jint max, jint seed, jboolean foreign, jint count, jboolean wild, jobject cb) {
    auto m = msgs(e, roles, texts); ((Engine *) h)->foreign = foreign;
    jmethodID on = e->GetMethodID(e->GetObjectClass(cb), "on", "(III[B)V");
    auto a = ((Engine *) h)->generate(m, max, (unsigned) seed, [&](int x, int y, int z, const std::string & s) { auto b = s.empty() ? nullptr : arr(e, s); e->CallVoidMethod(cb, on, x, y, z, b); if (b) e->DeleteLocalRef(b); }, count, wild);
    if (a.size() != 2 || e->ExceptionCheck()) return nullptr;
    jobjectArray o = e->NewObjectArray(2, e->FindClass("[B"), nullptr);
    for (int i = 0; i < 2; i++) { auto b = arr(e, a[i]); e->SetObjectArrayElement(o, i, b); e->DeleteLocalRef(b); }
    return o;
}
