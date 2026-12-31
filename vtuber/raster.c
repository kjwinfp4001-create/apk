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
