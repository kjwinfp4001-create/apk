// 이 PC의 CPU가 빠른 계산 명령(AVX2, FMA, F16C, BMI2)을 아는지: 모르는 CPU에서 튕기지 않게 먼저 물어봄
#include <jni.h>
#ifdef _MSC_VER
#include <intrin.h>
static bool fast() {
    int r[4]; __cpuid(r, 0); if (r[0] < 7) return false;
    __cpuid(r, 1); const bool a = (r[2] >> 12 & 1) && (r[2] >> 27 & 1) && (r[2] >> 28 & 1) && (r[2] >> 29 & 1);
    if (!a || (_xgetbv(0) & 6) != 6) return false;
    __cpuidex(r, 7, 0); return (r[1] >> 5 & 1) && (r[1] >> 8 & 1);
}
#else
static bool fast() { return __builtin_cpu_supports("avx2") && __builtin_cpu_supports("fma") && __builtin_cpu_supports("bmi2"); }
#endif
extern "C" JNIEXPORT jboolean JNICALL Java_com_example_secretai_Cpu_fast(JNIEnv *, jobject) { return fast(); }
