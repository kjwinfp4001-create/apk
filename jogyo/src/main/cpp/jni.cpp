// 폰 안에서 글을 내 목소리·말투로 읽는 엔진 연결 (qwen3-tts.cpp)
#include "qwen3_tts.h"
#include <jni.h>
#include <android/log.h>
#include <cstdlib>
#include <memory>
static std::string str(JNIEnv * e, jbyteArray a) { jsize n = e->GetArrayLength(a); std::string s(n, 0); e->GetByteArrayRegion(a, 0, n, (jbyte *) s.data()); return s; }
static void fail(JNIEnv * e, const std::string & m) { __android_log_print(ANDROID_LOG_ERROR, "talker", "%s", m.c_str()); if (!e->ExceptionCheck()) e->ThrowNew(e->FindClass("java/lang/RuntimeException"), m.c_str()); }
extern "C" JNIEXPORT jlong JNICALL Java_com_example_jogyo_Talker_load(JNIEnv * e, jobject, jbyteArray dir, jint threads) {
    setenv("QWEN3_TTS_BACKEND", "cpu", 1); setenv("QWEN3_TTS_STREAM_CONTEXT_FRAMES", "12", 1); setenv("QW_THREADS", std::to_string(threads).c_str(), 0);
    try { auto t = std::make_unique<qwen3_tts::Qwen3TTS>(); if (!t->load_models(str(e, dir))) { fail(e, t->get_error()); return 0; } return (jlong) t.release(); } catch (const std::exception & x) { fail(e, x.what()); return 0; }
}
extern "C" JNIEXPORT void JNICALL Java_com_example_jogyo_Talker_free(JNIEnv *, jobject, jlong h) { delete (qwen3_tts::Qwen3TTS *) h; }
// cb.made(만든 조각 수, 1초에 12.5개) 가 false 면 멈춤
extern "C" JNIEXPORT jfloatArray JNICALL Java_com_example_jogyo_Talker_speak(JNIEnv * e, jobject, jlong h, jbyteArray text, jbyteArray wav, jbyteArray ref, jint threads, jfloat temp, jint maxTok, jint lang, jobject cb) {
    try {
        auto * t = (qwen3_tts::Qwen3TTS *) h; qwen3_tts::tts_params p; p.language_id = lang; p.n_threads = threads; p.temperature = temp; p.max_audio_tokens = maxTok; p.print_timing = false;
        jmethodID m = e->GetMethodID(e->GetObjectClass(cb), "made", "(I)Z"); bool stopped = false;
        qwen3_tts::qw_progress = [&](int n) { if (!stopped && (!e->CallBooleanMethod(cb, m, (jint) n) || e->ExceptionCheck())) stopped = true; return !stopped; };
        const std::string rt = str(e, ref); auto go = [](const float *, size_t) { return true; };
        // 녹음의 글을 모르면(받아 적을 수 없는 언어) 목소리 색만 씀
        auto r = rt.empty() ? t->synthesize_with_voice(str(e, text), str(e, wav), p, go) : t->synthesize_in_context_streaming(str(e, text), str(e, wav), rt, p, go); qwen3_tts::qw_progress = nullptr;
        if (stopped) return e->ExceptionCheck() ? nullptr : e->NewFloatArray(0);
        if (e->ExceptionCheck()) return nullptr;
        if (!r.success) { fail(e, r.error_msg); return nullptr; }
        jfloatArray a = e->NewFloatArray((jsize) r.audio.size()); e->SetFloatArrayRegion(a, 0, (jsize) r.audio.size(), r.audio.data()); return a;
    } catch (const std::exception & x) { fail(e, x.what()); return nullptr; }
}
