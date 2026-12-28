#include <jni.h>
#include <stdint.h>
#include "mp3enc.h"

#define F(name) JNICALL Java_com_example_infiniteplay_Lame_##name
#define E(h) ((Enc *) (intptr_t) (h))

JNIEXPORT jlong F(open)(JNIEnv *env, jobject t, jint rate, jint ch, jint kbps) {
    return (jlong) (intptr_t) enc_open(rate, ch, kbps);
}

JNIEXPORT jint F(write)(JNIEnv *env, jobject t, jlong h, jobject buf, jint off, jint size, jint ch, jboolean flt, jbyteArray out) {
    char *p = (*env)->GetDirectBufferAddress(env, buf);
    if (!p) return -10;
    jint cap = (*env)->GetArrayLength(env, out);
    jbyte *o = (*env)->GetByteArrayElements(env, out, NULL);
    if (!o) return -11;
    jint n = enc_write(E(h), p + off, size, ch, flt, (unsigned char *) o, cap);
    (*env)->ReleaseByteArrayElements(env, out, o, 0);
    return n;
}

JNIEXPORT jint F(flush)(JNIEnv *env, jobject t, jlong h, jbyteArray out) {
    jint cap = (*env)->GetArrayLength(env, out);
    jbyte *o = (*env)->GetByteArrayElements(env, out, NULL);
    if (!o) return -11;
    jint n = enc_flush(E(h), (unsigned char *) o, cap);
    (*env)->ReleaseByteArrayElements(env, out, o, 0);
    return n;
}

JNIEXPORT jint F(tag)(JNIEnv *env, jobject t, jlong h, jbyteArray out) {
    jint cap = (*env)->GetArrayLength(env, out);
    jbyte *o = (*env)->GetByteArrayElements(env, out, NULL);
    if (!o) return -11;
    jint n = enc_tag(E(h), (unsigned char *) o, cap);
    (*env)->ReleaseByteArrayElements(env, out, o, 0);
    return n;
}

JNIEXPORT void F(close)(JNIEnv *env, jobject t, jlong h) { enc_close(E(h)); }
