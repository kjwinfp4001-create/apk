/* PCM(16비트 또는 float, 채널 1~8) → mp3 */
#include <stdint.h>
#include <stdlib.h>
#include "lame.h"
#include "mp3enc.h"

struct Enc { lame_t g; int out; float *l, *r; int cap; };

Enc *enc_open(int rate, int ch, int kbps) {
    Enc *e = calloc(1, sizeof(Enc));
    if (!e) return NULL;
    e->g = lame_init();
    if (!e->g) { free(e); return NULL; }
    e->out = ch > 1 ? 2 : 1;
    lame_set_in_samplerate(e->g, rate);
    lame_set_num_channels(e->g, e->out);
    lame_set_mode(e->g, e->out == 1 ? MONO : JOINT_STEREO);
    lame_set_brate(e->g, kbps);
    lame_set_quality(e->g, 4);
    lame_set_bWriteVbrTag(e->g, 1); /* 이어 듣기(갭리스) 정보 */
    if (lame_init_params(e->g) < 0) { lame_close(e->g); free(e); return NULL; }
    return e;
}

static int side(int ch, int i) { /* 0 양쪽, 1 왼쪽, 2 오른쪽, 3 버림 */
    if (i == 0) return 1;
    if (i == 1) return 2;
    if (ch == 4) return i == 2 ? 1 : 2;
    if (i == 2) return 0;
    if (ch == 5) return i == 3 ? 1 : 2;
    if (i == 3) return 3;
    return i % 2 == 0 ? 1 : 2;
}

int enc_write(Enc *e, const void *pcm, int bytes, int ch, int isFloat, unsigned char *out, int outSize) {
    int n = bytes / (ch * (isFloat ? 4 : 2)), i, c;
    if (n <= 0) return 0;
    if (n > e->cap) {
        float *l = realloc(e->l, n * sizeof(float));
        if (l) e->l = l;
        float *r = realloc(e->r, n * sizeof(float));
        if (r) e->r = r;
        if (!l || !r) return -2;
        e->cap = n;
    }
    const int16_t *s = pcm;
    const float *f = pcm;
#define V(k) (isFloat ? f[k] : s[k] / 32768.0f)
    if (ch == 1) {
        for (i = 0; i < n; i++) e->l[i] = e->r[i] = V(i);
    } else {
        float gl = 0, gr = 0;
        for (c = 0; c < ch; c++) {
            float w = c < 2 ? 1.0f : 0.707f;
            int k = side(ch, c);
            if (k == 0 || k == 1) gl += w;
            if (k == 0 || k == 2) gr += w;
        }
        for (i = 0; i < n; i++) {
            float l = 0, r = 0;
            for (c = 0; c < ch; c++) {
                float v = V(i * ch + c) * (c < 2 ? 1.0f : 0.707f);
                int k = side(ch, c);
                if (k == 0 || k == 1) l += v;
                if (k == 0 || k == 2) r += v;
            }
            e->l[i] = l / gl;
            e->r[i] = r / gr;
        }
        if (e->out == 1) for (i = 0; i < n; i++) e->l[i] = (e->l[i] + e->r[i]) / 2;
    }
#undef V
    return lame_encode_buffer_ieee_float(e->g, e->l, e->r, n, out, outSize);
}

int enc_flush(Enc *e, unsigned char *out, int outSize) { return lame_encode_flush(e->g, out, outSize); }

int enc_tag(Enc *e, unsigned char *out, int outSize) {
    size_t n = lame_get_lametag_frame(e->g, out, outSize);
    return n > (size_t) outSize ? 0 : (int) n;
}

void enc_close(Enc *e) {
    if (!e) return;
    lame_close(e->g);
    free(e->l);
    free(e->r);
    free(e);
}
