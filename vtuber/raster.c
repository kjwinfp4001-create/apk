/* 그림 조각(격자)을 휘어서 그리는 작은 그리기 엔진. 그래픽카드 없이 CPU(SSE2)만 씀 → 오래된 컴퓨터에서도 똑같이 나옴
   웹판의 WebGL 셰이더와 같은 계산 (밉맵 + 부드럽게 읽기, 곱하기 그림자, 스텐실) */
#include <emmintrin.h>
#include <math.h>
#include <stdint.h>
#ifdef _WIN32
#define API __declspec(dllexport)
#else
#define API
#endif

typedef struct { int w, h; const uint32_t *px; } Level;
typedef struct { int n; Level lv[13]; } Tex;
typedef struct {
    const Tex *tex;
    const float *pos;           /* nx*ny*2, 화면(원본) 좌표 */
    const float *uv;
    const uint8_t *cell;        /* (nx-1)*(ny-1): 0이면 완전히 투명한 칸 */
    int nx, ny;
    float vx, vy, vw, vh;       /* 보이는 영역 */
    float alpha, mode, bias;
    int blend;                  /* 0 덮기, 1 곱하기 */
    int st_func, st_ref, st_write, color;   /* st_func: 0 끔, 1 항상, 2 같을 때만 */
    float sh[3], dir[4], yr[2];
} Cmd;

static inline int clampi(int v, int a, int b) { return v < a ? a : v > b ? b : v; }

/* X, Y: 16.16 고정소수 (텍셀 단위, 이미 -0.5 됨) → 16비트 네 칸 */
static inline __m128i samp(const Level *L, int32_t X, int32_t Y) {
    int ix = X >> 16, iy = Y >> 16;
    int fx = (X >> 8) & 255, fy = (Y >> 8) & 255;
    int y0 = clampi(iy, 0, L->h - 1), y1 = clampi(iy + 1, 0, L->h - 1);
    const uint32_t *r0 = L->px + (size_t)y0 * L->w, *r1 = L->px + (size_t)y1 * L->w;
    __m128i a, b, z = _mm_setzero_si128();
    if (ix >= 0 && ix < L->w - 1) {
        a = _mm_loadl_epi64((const __m128i *)(r0 + ix));
        b = _mm_loadl_epi64((const __m128i *)(r1 + ix));
    } else {
        int x0 = clampi(ix, 0, L->w - 1), x1 = clampi(ix + 1, 0, L->w - 1);
        a = _mm_set_epi32(0, 0, (int)r0[x1], (int)r0[x0]);
        b = _mm_set_epi32(0, 0, (int)r1[x1], (int)r1[x0]);
    }
    a = _mm_unpacklo_epi8(a, z); b = _mm_unpacklo_epi8(b, z);
    __m128i v = _mm_add_epi16(_mm_mullo_epi16(a, _mm_set1_epi16((short)(256 - fy))), _mm_mullo_epi16(b, _mm_set1_epi16((short)fy)));
    v = _mm_srli_epi16(_mm_add_epi16(v, _mm_set1_epi16(127)), 8);
    __m128i lo = _mm_mullo_epi16(v, _mm_set1_epi16((short)(256 - fx))), hi = _mm_mullo_epi16(_mm_srli_si128(v, 8), _mm_set1_epi16((short)fx));
    return _mm_srli_epi16(_mm_add_epi16(_mm_add_epi16(lo, hi), _mm_set1_epi16(127)), 8);
}

typedef struct { const Level *a, *b; int f; } Lod;
static Lod pick(const Tex *t, float lod) {
    Lod r; if (lod < 0) lod = 0; if (lod > t->n - 1) lod = (float)(t->n - 1);
    int i = (int)lod; r.a = &t->lv[i]; r.f = (int)((lod - i) * 256.0f + 0.5f);
    if (r.f < 3 || i + 1 >= t->n) { r.f = 0; r.b = r.a; }
    else if (r.f > 253) { r.a = r.b = &t->lv[i + 1]; r.f = 0; }
    else r.b = &t->lv[i + 1];
    return r;
}
static inline float alpha_at(const Tex *t, const Lod *l, float u, float v) {
    __m128i c = samp(l->a, (int32_t)((u * l->a->w - 0.5f) * 65536.0f), (int32_t)((v * l->a->h - 0.5f) * 65536.0f));
    int a = _mm_extract_epi16(c, 3);
    if (l->f) {
        __m128i d = samp(l->b, (int32_t)((u * l->b->w - 0.5f) * 65536.0f), (int32_t)((v * l->b->h - 0.5f) * 65536.0f));
        a = (a * (256 - l->f) + _mm_extract_epi16(d, 3) * l->f) >> 8;
    }
    (void)t; return a / 255.0f;
}
static inline float ss(float e0, float e1, float x) { float t = (x - e0) / (e1 - e0); t = t < 0 ? 0 : t > 1 ? 1 : t; return t * t * (3 - 2 * t); }
static inline uint8_t mulf(uint8_t c, float f) { float v = c * f + 0.5f; return (uint8_t)(v > 255 ? 255 : v); }

static void span(const Cmd *c, uint32_t *fb, uint8_t *st, int x0, int x1, double u, double v, double dudx, double dvdx, const Lod *l) {
    int over = c->blend == 0 && c->mode < 0.5f && c->color;
    if (over) {
        const Level *A = l->a, *B = l->b; int f = l->f;
        int32_t X = (int32_t)((u * A->w - 0.5) * 65536.0), Y = (int32_t)((v * A->h - 0.5) * 65536.0);
        int32_t dX = (int32_t)(dudx * A->w * 65536.0), dY = (int32_t)(dvdx * A->h * 65536.0);
        int32_t X2 = 0, Y2 = 0, dX2 = 0, dY2 = 0;
        if (f) {
            X2 = (int32_t)((u * B->w - 0.5) * 65536.0); Y2 = (int32_t)((v * B->h - 0.5) * 65536.0);
            dX2 = (int32_t)(dudx * B->w * 65536.0); dY2 = (int32_t)(dvdx * B->h * 65536.0);
        }
        int al = (int)(c->alpha * 256.0f + 0.5f);
        __m128i wa = _mm_set1_epi16((short)(256 - f)), wb = _mm_set1_epi16((short)f), h = _mm_set1_epi16(127), z = _mm_setzero_si128(), va = _mm_set1_epi16((short)al);
        for (int x = x0; x < x1; x++, X += dX, Y += dY, X2 += dX2, Y2 += dY2) {
            if (c->st_func == 2 && st[x] != c->st_ref) continue;
            __m128i s = samp(A, X, Y);
            if (f) s = _mm_srli_epi16(_mm_add_epi16(_mm_add_epi16(_mm_mullo_epi16(s, wa), _mm_mullo_epi16(samp(B, X2, Y2), wb)), h), 8);
            if (al < 256) s = _mm_srli_epi16(_mm_add_epi16(_mm_mullo_epi16(s, va), h), 8);
            int a = _mm_extract_epi16(s, 3);
            if (a == 0) continue;
            if (a >= 255) { fb[x] = (uint32_t)_mm_cvtsi128_si32(_mm_packus_epi16(s, z)); continue; }
            __m128i d = _mm_unpacklo_epi8(_mm_cvtsi32_si128((int)fb[x]), z);
            d = _mm_add_epi16(_mm_mullo_epi16(d, _mm_set1_epi16((short)(255 - a))), _mm_set1_epi16(128));
            d = _mm_srli_epi16(_mm_add_epi16(d, _mm_srli_epi16(d, 8)), 8);
            fb[x] = (uint32_t)_mm_cvtsi128_si32(_mm_packus_epi16(_mm_add_epi16(d, s), z));
        }
        return;
    }
    const Level *A = l->a;
    int32_t X = (int32_t)((u * A->w - 0.5) * 65536.0), Y = (int32_t)((v * A->h - 0.5) * 65536.0), dX = (int32_t)(dudx * A->w * 65536.0), dY = (int32_t)(dvdx * A->h * 65536.0);
    if (c->mode < 1.5f && !c->color) {                       /* 자리 표시만: 가장 가까운 점의 진하기만 봄 */
        if (!c->st_write) return;
        for (int x = x0; x < x1; x++, X += dX, Y += dY) {
            if (st[x] == c->st_ref || (c->st_func == 2 && st[x] != c->st_ref)) continue;
            if ((A->px[(size_t)clampi((Y + 32768) >> 16, 0, A->h - 1) * A->w + clampi((X + 32768) >> 16, 0, A->w - 1)] >> 24) >= 153) st[x] = (uint8_t)c->st_ref;
        }
        return;
    }
    if (c->mode < 2.5f && c->bias > 1.0f) {                  /* 번진 그림자: 작은 그림을 부드럽게 늘려 읽으니 한 단계면 충분 */
        int f = l->f, al = (int)(c->alpha * 256.0f + 0.5f), k0 = (int)((1 - c->sh[0]) * 256 + .5f), k1 = (int)((1 - c->sh[1]) * 256 + .5f), k2 = (int)((1 - c->sh[2]) * 256 + .5f);
        const Level *B = l->b; int32_t X2 = (int32_t)((u * B->w - 0.5) * 65536.0), Y2 = (int32_t)((v * B->h - 0.5) * 65536.0), dX2 = (int32_t)(dudx * B->w * 65536.0), dY2 = (int32_t)(dvdx * B->h * 65536.0);
        for (int x = x0; x < x1; x++, X += dX, Y += dY, X2 += dX2, Y2 += dY2) {
            if (c->st_func == 2 && st[x] != c->st_ref) continue;
            int a = _mm_extract_epi16(samp(A, X, Y), 3);
            if (f) a = (a * (256 - f) + _mm_extract_epi16(samp(B, X2, Y2), 3) * f) >> 8;
            a = a * al >> 8; if (a <= 0) continue;
            a += a >> 7;
            uint8_t *d = (uint8_t *)(fb + x); d[0] = (uint8_t)(d[0] * (65536 - a * k0) >> 16); d[1] = (uint8_t)(d[1] * (65536 - a * k1) >> 16); d[2] = (uint8_t)(d[2] * (65536 - a * k2) >> 16);
        }
        return;
    }
    for (int x = x0; x < x1; x++, u += dudx, v += dvdx) {
        if (c->st_func == 2 && st[x] != c->st_ref) continue;
        float fu = (float)u, fv = (float)v;
        if (c->mode > 2.5f && fv <= c->yr[0]) continue;
        float a = alpha_at(c->tex, l, fu, fv);
        if (c->mode < 1.5f) {                                /* 자리 표시만 */
            if (a < 0.6f) continue;
            if (c->st_write) st[x] = (uint8_t)c->st_ref;
            continue;
        }
        float k;
        if (c->mode > 2.5f) {                                /* 턱 밑면 띠 */
            if (a <= 0) continue;
            float a1 = alpha_at(c->tex, l, fu + c->dir[0], fv + c->dir[1]), a2 = alpha_at(c->tex, l, fu + c->dir[2], fv + c->dir[3]);
            k = a * (1 - (a1 < a2 ? a1 : a2)) * ss(c->yr[0], c->yr[1], fv);
        } else k = a * c->alpha;
        if (k <= 0.002f) continue;
        uint8_t *d = (uint8_t *)(fb + x);
        for (int i = 0; i < 3; i++) d[i] = mulf(d[i], 1 - k + c->sh[i] * k);
    }
}

typedef struct { double x, y, u, v; } V;
static inline double edge_x(const V *a, const V *b, double y) {   /* 이웃 조각끼리 틈이 없게 끝점 순서를 고정 */
    if (a->y > b->y || (a->y == b->y && a->x > b->x)) { const V *t = a; a = b; b = t; }
    return a->x + (b->x - a->x) * ((y - a->y) / (b->y - a->y));
}
static void tri(const Cmd *c, uint32_t *fb, uint8_t *st, int W, int by0, int by1, const V *a, const V *b, const V *d) {
    double ymin = a->y < b->y ? a->y : b->y, ymax = a->y > b->y ? a->y : b->y;
    if (d->y < ymin) ymin = d->y;
    if (d->y > ymax) ymax = d->y;
    if (ymax <= by0 || ymin >= by1) return;
    double xmin = a->x < b->x ? a->x : b->x, xmax = a->x > b->x ? a->x : b->x;
    if (d->x < xmin) xmin = d->x;
    if (d->x > xmax) xmax = d->x;
    if (xmax <= 0 || xmin >= W) return;
    double e1x = b->x - a->x, e1y = b->y - a->y, e2x = d->x - a->x, e2y = d->y - a->y, det = e1x * e2y - e2x * e1y;
    if (fabs(det) < 1e-9) return;
    double du1 = b->u - a->u, du2 = d->u - a->u, dv1 = b->v - a->v, dv2 = d->v - a->v;
    double dudx = (du1 * e2y - du2 * e1y) / det, dudy = (du2 * e1x - du1 * e2x) / det;
    double dvdx = (dv1 * e2y - dv2 * e1y) / det, dvdy = (dv2 * e1x - dv1 * e2x) / det;
    double tw = c->tex->lv[0].w, th = c->tex->lv[0].h;
    double r1 = (dudx * tw) * (dudx * tw) + (dvdx * th) * (dvdx * th), r2 = (dudy * tw) * (dudy * tw) + (dvdy * th) * (dvdy * th);
    double r = r1 > r2 ? r1 : r2;
    float lod = (float)(0.5 * log2(r > 1e-12 ? r : 1e-12));
    if (c->mode < 0.5f) lod = (float)floor(lod + 0.3);           /* 색 그림은 한 단계만 읽음: 2배 빠르고 더 또렷함 */
    Lod l = pick(c->tex, lod + c->bias);
    int y0 = (int)ceil(ymin - 0.5), y1 = (int)ceil(ymax - 0.5);
    if (y0 < by0) y0 = by0;
    if (y1 > by1) y1 = by1;
    const V *P[3] = {a, b, d};
    for (int y = y0; y < y1; y++) {
        double yc = y + 0.5, xl = 1e30, xr = -1e30;
        for (int i = 0; i < 3; i++) {
            const V *p = P[i], *q = P[(i + 1) % 3];
            if ((p->y <= yc) == (q->y <= yc)) continue;
            double x = edge_x(p, q, yc); if (x < xl) xl = x; if (x > xr) xr = x;
        }
        if (xr < xl) continue;
        int x0 = (int)ceil(xl - 0.5), x1 = (int)ceil(xr - 0.5);
        if (x0 < 0) x0 = 0;
        if (x1 > W) x1 = W;
        if (x0 >= x1) continue;
        double ox = x0 + 0.5 - a->x, oy = yc - a->y;
        span(c, fb + (size_t)y * W, st + (size_t)y * W, x0, x1, a->u + ox * dudx + oy * dudy, a->v + ox * dvdx + oy * dvdy, dudx, dvdx, &l);
    }
}

/* by0..by1 줄만 그림 (여러 스레드가 나눠 그릴 수 있게) */
API void render(const Cmd *cmds, int n, uint32_t *fb, uint8_t *st, int W, int H, int by0, int by1, uint32_t bg) {
    for (size_t i = (size_t)by0 * W; i < (size_t)by1 * W; i++) { fb[i] = bg; st[i] = 0; }
    for (int k = 0; k < n; k++) {
        const Cmd *c = &cmds[k];
        if (c->mode > 8.5f) { for (size_t i = (size_t)by0 * W; i < (size_t)by1 * W; i++) st[i] = 0; continue; }      /* 표시 지우기 */
        double sx = W / (double)c->vw, sy = H / (double)c->vh;
        for (int j = 0; j < c->ny - 1; j++) for (int i = 0; i < c->nx - 1; i++) {
            if (c->cell && !c->cell[j * (c->nx - 1) + i]) continue;
            V v[4];
            int id[4] = {j * c->nx + i, j * c->nx + i + 1, (j + 1) * c->nx + i, (j + 1) * c->nx + i + 1};
            for (int q = 0; q < 4; q++) {
                v[q].x = (c->pos[2 * id[q]] - c->vx) * sx; v[q].y = (c->pos[2 * id[q] + 1] - c->vy) * sy;
                v[q].u = c->uv[2 * id[q]]; v[q].v = c->uv[2 * id[q] + 1];
            }
            tri(c, fb, st, W, by0, by1, &v[0], &v[1], &v[2]);
            tri(c, fb, st, W, by0, by1, &v[1], &v[3], &v[2]);
        }
    }
}

/* ------------------------------------------------------------ 입체 손: 웹판 hand.js 의 셰이더와 같은 계산 (뼈 17개, 만화 색칠, 테두리) */
typedef struct { float x, y, z, n[3], rx, ry, ex[4], rn; } HV;
static inline float mixf(float a, float b, float t) { return a + (b - a) * t; }
static inline float cl01(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
static const float INK[3] = {0.500f, 0.137f, 0.184f};
static inline uint32_t pack3(const float *c) {
    int r = (int)(cl01(c[0]) * 255 + .5f), g = (int)(cl01(c[1]) * 255 + .5f), b = (int)(cl01(c[2]) * 255 + .5f);
    return (uint32_t)r | ((uint32_t)g << 8) | ((uint32_t)b << 16) | 0xff000000u;
}
static inline float arcl(float d, float w) { return 1 - ss(w * 0.55f, w, fabsf(d)); }
static inline float nz_of(const float *v) { return fabsf(v[2]) / sqrtf(v[0] * v[0] + v[1] * v[1] + v[2] * v[2] + 1e-12f); }
static uint32_t shade(const float *vn, const float *ddx, const float *ddy, float rx, float ry, const float *ex, float rn, float upx) {
    static const float base[3] = {1.0f, 0.950f, 0.905f}, mid[3] = {1.0f, 0.878f, 0.822f}, low[3] = {0.945f, 0.715f, 0.680f}, L[3] = {-0.4204f, 0.6206f, 0.6606f};
    float l = 1 / sqrtf(vn[0] * vn[0] + vn[1] * vn[1] + vn[2] * vn[2] + 1e-12f), n[3] = {vn[0] * l, vn[1] * l, vn[2] * l}, c[3];
    if (n[2] < 0) { n[0] = -n[0]; n[1] = -n[1]; n[2] = -n[2]; }
    float d = n[0] * L[0] + n[1] * L[1] + n[2] * L[2], tip = cl01(ex[1]), ao = cl01(ex[3]);
    float e1 = ss(0.24f, 0.40f, d - 0.10f * tip - 0.55f * ao), e2 = ss(-0.20f, 0.06f, d - 0.16f * tip - 0.75f * ao), k1 = 0.42f * tip * tip, k2 = 0.35f * ss(0.35f, 0.9f, ao);
    static const float TC[3] = {0.985f, 0.770f, 0.735f}, AC[3] = {0.96f, 0.76f, 0.72f}, K0[3] = {0.985f, 0.765f, 0.745f}, K1[3] = {1.0f, 0.90f, 0.88f}, KE[3] = {0.83f, 0.50f, 0.50f}, PL[3] = {0.90f, 0.62f, 0.60f};
    for (int i = 0; i < 3; i++) { c[i] = mixf(low[i], mixf(mid[i], base[i], e1), e2); c[i] = mixf(c[i], TC[i], k1); c[i] = mixf(c[i], AC[i], k2); }
    if (ex[0] > 0) { float a = ss(0.30f, 0.55f, d), b = ss(0.08f, 0.17f, ex[0]); for (int i = 0; i < 3; i++) c[i] = mixf(KE[i], mixf(K0[i], K1[i], a), b); }      /* 손톱 */
    if (rn > 0.25f) {                                             /* 손금 */
        float a = 0, b = 0;
        if (rx >= -17) a = arcl(sqrtf((rx + 22) * (rx + 22) + (ry - 12) * (ry - 12)) - 20, 0.62f) * ss(6, 13, ry) * (1 - ss(28, 32, ry));
        b = arcl(ry - 34 - 0.0159f * (15 - rx) * (15 - rx), 0.55f) * ss(-8, -3, rx) * (1 - ss(9, 14, rx));
        float k = 0.75f * (a > b ? a : b); if (k > 0) for (int i = 0; i < 3; i++) c[i] = mixf(c[i], PL[i], k);
    }
    if (n[2] < 0.5f && ex[2] < 0.42f) {                           /* 옆으로 돌아간 면의 얇은 선 */
        float a[3] = {vn[0] + ddx[0], vn[1] + ddx[1], vn[2] + ddx[2]}, b[3] = {vn[0] + ddy[0], vn[1] + ddy[1], vn[2] + ddy[2]};
        float gx = nz_of(a) - n[2], gy = nz_of(b) - n[2], g = sqrtf(gx * gx + gy * gy); if (g < 0.004f) g = 0.004f;
        float e = n[2] / g, k = ss(upx * 0.35f, upx * 0.8f, e), k3 = ss(0.42f, 0.5f, n[2]), k4 = ss(0.30f, 0.42f, ex[2]);
        if (k3 > k) k = k3;
        if (k4 > k) k = k4;
        for (int i = 0; i < 3; i++) c[i] = mixf(INK[i], c[i], k);
    }
    return pack3(c);
}
static void htri(const HV *A, const HV *B, const HV *C, int line, float upx, int S, uint32_t *out, float *zb) {
    float ymin = A->y < B->y ? A->y : B->y, ymax = A->y > B->y ? A->y : B->y, xmin = A->x < B->x ? A->x : B->x, xmax = A->x > B->x ? A->x : B->x;
    if (C->y < ymin) ymin = C->y;
    if (C->y > ymax) ymax = C->y;
    if (C->x < xmin) xmin = C->x;
    if (C->x > xmax) xmax = C->x;
    if (ymax <= 0 || ymin >= S || xmax <= 0 || xmin >= S) return;
    int y0 = (int)(ymin + 1.5f) - 1, y1 = (int)(ymax + 1.5f) - 1;                         /* 점이 하나도 안 들어가는 작은 조각은 바로 버림 */
    if (y0 + 0.5f < ymin) y0++;
    if (y1 + 0.5f < ymax) y1++;
    if (y0 < 0) y0 = 0;
    if (y1 > S) y1 = S;
    if (y0 >= y1 || (int)(xmin + 0.5f) == (int)(xmax + 0.5f)) return;
    double e1x = B->x - A->x, e1y = B->y - A->y, e2x = C->x - A->x, e2y = C->y - A->y, det = e1x * e2y - e2x * e1y;
    if (fabs(det) < 1e-9) return;
    float dx[12], dy[12]; const float *a = &A->z, *b = &B->z, *c = &C->z;                   /* z, n3, rx, ry, ex4, rn = 11칸 */
    int nk = line ? 1 : 11;
    for (int k = 0; k < nk; k++) { double d1 = b[k] - a[k], d2 = c[k] - a[k]; dx[k] = (float)((d1 * e2y - d2 * e1y) / det); dy[k] = (float)((d2 * e1x - d1 * e2x) / det); }
    V P[3] = {{A->x, A->y, 0, 0}, {B->x, B->y, 0, 0}, {C->x, C->y, 0, 0}}; uint32_t ink = pack3(INK);
    for (int y = y0; y < y1; y++) {
        double yc = y + 0.5, xl = 1e30, xr = -1e30;
        for (int i = 0; i < 3; i++) { const V *p = &P[i], *q = &P[(i + 1) % 3]; if ((p->y <= yc) == (q->y <= yc)) continue; double x = edge_x(p, q, yc); if (x < xl) xl = x; if (x > xr) xr = x; }
        if (xr < xl) continue;
        int x0 = (int)ceil(xl - 0.5), x1 = (int)ceil(xr - 0.5); if (x0 < 0) x0 = 0; if (x1 > S) x1 = S;
        for (int x = x0; x < x1; x++) {
            float ox = (float)(x + 0.5 - A->x), oy = (float)(yc - A->y), z = a[0] + ox * dx[0] + oy * dy[0], *zp = zb + (size_t)y * S + x;
            if (z <= *zp) continue;                               /* z 가 클수록 앞 */
            *zp = z;
            if (line) { out[(size_t)y * S + x] = ink; continue; }
            float v[11]; for (int k = 1; k < 11; k++) v[k] = a[k] + ox * dx[k] + oy * dy[k];
            out[(size_t)y * S + x] = shade(v + 1, dx + 1, dy + 1, v[4], v[5], v + 6, v[10], upx);
        }
    }
}
/* p: 점 자리, n: 방향, bi/bw: 뼈 번호·무게(4개씩), ex: 손톱·손끝·손바닥·틈, bones: 뼈 17개 x 3줄 x 4, view: 그릴 자리, root: 손목 x, y, 배율, 좌우 */
API void hand(const float *p, const float *n, const uint8_t *bi, const float *bw, const float *ex, int nv, const uint16_t *idx, int nf,
              const float *bones, const float *view, const float *root, float line, float upx, int S, uint32_t *out, float *zb, void *tmp) {
    HV *v = (HV *)tmp; float fl = root[3], kx = S / view[2], ky = S / view[3];
    for (size_t i = 0; i < (size_t)S * S; i++) { out[i] = 0; zb[i] = -1e9f; }
    for (int pass = 0; pass < 2; pass++) {
        for (int i = 0; i < nv; i++) {
            if (pass) {                                           /* 테두리: 바깥으로 살짝 밀고 뒤로 */
                HV *o = v + i; const float *E = o->ex; float h = sqrtf(o->n[0] * o->n[0] + o->n[1] * o->n[1]); if (h < 0.25f) h = 0.25f;
                o->x += o->n[0] / h * line * root[2] * kx; o->y -= o->n[1] / h * line * root[2] * ky; o->z -= 1.1f + fmaxf(0, E[2] * 21 - 5) * 0.28f + 3 * fmaxf(0, E[3]);
                continue;
            }
            const float *P = p + 3 * i, *N = n + 3 * i, *E = ex + 4 * i; float q[3] = {0, 0, 0}, m[3] = {0, 0, 0};
            for (int j = 0; j < 4; j++) {
                float w = bw[4 * i + j]; if (w <= 0) continue;
                const float *r = bones + 12 * bi[4 * i + j];
                for (int t = 0; t < 3; t++, r += 4) { q[t] += w * (r[0] * P[0] + r[1] * P[1] + r[2] * P[2] + r[3]); m[t] += w * (r[0] * N[0] + r[1] * N[1] + r[2] * N[2]); }
            }
            float l = 1 / sqrtf(m[0] * m[0] + m[1] * m[1] + m[2] * m[2] + 1e-12f), pk = 1 + q[2] * 0.0016f; m[0] *= l; m[1] *= l; m[2] *= l; q[0] *= pk; q[1] *= pk;
            HV *o = v + i; o->x = (root[0] + fl * q[0] * root[2] - view[0]) * kx; o->y = (root[1] - q[1] * root[2] - view[1]) * ky; o->z = q[2];
            o->n[0] = m[0] * fl; o->n[1] = m[1]; o->n[2] = m[2]; o->rx = P[0]; o->ry = P[1]; for (int t = 0; t < 4; t++) o->ex[t] = E[t]; o->rn = N[2];
        }
        for (int i = 0; i < nf; i++) {
            const HV *a = v + idx[3 * i], *b = v + idx[3 * i + 1], *c = v + idx[3 * i + 2];
            float ar = -((b->x - a->x) * (c->y - a->y) - (c->x - a->x) * (b->y - a->y)) * fl; if (pass ? ar >= 0 : ar <= 0) continue;      /* 살은 앞면만, 테두리는 뒷면만 */
            htri(a, b, c, pass, upx, S, out, zb);
        }
    }
}
