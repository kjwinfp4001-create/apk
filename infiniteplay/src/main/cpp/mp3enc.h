#ifndef MP3ENC_H
#define MP3ENC_H
typedef struct Enc Enc;
Enc *enc_open(int rate, int ch, int kbps);
int enc_write(Enc *e, const void *pcm, int bytes, int ch, int isFloat, unsigned char *out, int outSize);
int enc_flush(Enc *e, unsigned char *out, int outSize);
int enc_tag(Enc *e, unsigned char *out, int outSize);
void enc_close(Enc *e);
#endif
