package com.example.autoboard;

import java.util.Arrays;

/** 화면 픽셀에서 판을 읽음 (안드로이드 없이 시험 가능) */
public class Vision {
    public final int[] px; public final int w, h;
    public Vision(int[] px, int w, int h) { this.px = px; this.w = w; this.h = h; }

    /** (x0,y0)-(x1,y1) 네모 평균색 */
    private void avg(float x0, float y0, float x1, float y1, float[] o) {
        int a = clamp((int) x0, 0, w - 1), b = clamp((int) y0, 0, h - 1);
        int c = clamp((int) Math.ceil(x1), a + 1, w), d = clamp((int) Math.ceil(y1), b + 1, h);
        long r = 0, g = 0, l = 0; int n = 0;
        for (int y = b; y < d; y++) for (int x = a; x < c; x++) { int p = px[y * w + x]; r += p >> 16 & 255; g += p >> 8 & 255; l += p & 255; n++; }
        o[0] = (float) r / n; o[1] = (float) g / n; o[2] = (float) l / n;
    }
    Vision shrink(int k) { int a = w / k, b = h / k; int[] o = new int[a * b]; int n = k * k; for (int y = 0; y < b; y++) for (int x = 0; x < a; x++) { int r = 0, g = 0, l = 0; for (int j = 0; j < k; j++) { int i = (y * k + j) * w + x * k; for (int e = i + k; i < e; i++) { int p = px[i]; r += p >> 16 & 255; g += p >> 8 & 255; l += p & 255; } } o[y * a + x] = (r / n) << 16 | (g / n) << 8 | l / n; } return new Vision(o, a, b); }
    static int clamp(int v, int a, int b) { return v < a ? a : Math.min(v, b); }
    static float lum(float[] c) { return c[0] * .3f + c[1] * .59f + c[2] * .11f; }
    private float lumAt(float x, float y, float r) { float[] c = new float[3]; avg(x - r, y - r, x + r, y + r, c); return lum(c); }

    // ───── 대충 잡은 네모를 판 선에 딱 맞춤 ─────
    /** r = {왼,위,오,아래}. n: 선 개수(체스는 9). edge: true면 색 경계(체스), false면 가는 선(바둑·오목) */
    public float[] snap(float[] r, int n, boolean edge) {
        float[] x = snap1(r[0], r[2], r[1], r[3], n, edge, true), y = snap1(r[1], r[3], r[0], r[2], n, edge, false);
        return new float[]{x[0], y[0], x[1], y[1]};
    }
    private float[] snap1(float a, float b, float c, float d, int n, boolean edge, boolean hor) {
        int len = hor ? w : h, oth = hor ? h : w; float cell = (b - a) / (n - 1), m = cell * .45f;
        int lo = clamp((int) (a - m - 4), 2, len - 3), hi = clamp((int) (b + m + 4), 2, len - 3);
        int c0 = clamp((int) c, 0, oth - 1), c1 = clamp((int) d, c0 + 1, oth);
        float[] f = new float[len]; int step = Math.max(1, (c1 - c0) / 300);
        for (int i = lo; i <= hi; i++) { float s = 0; int k = 0;
            for (int j = c0; j < c1; j += step, k++) {
                if (edge) s += Math.min(60, Math.abs(g(i - 1, j, hor) - g(i, j, hor)));
                else { float v = (g(i - 3, j, hor) + g(i + 3, j, hor)) / 2 - Math.min(g(i, j, hor), Math.min(g(i - 1, j, hor), g(i + 1, j, hor))); s += clamp((int) Math.abs(v), 0, 60); }
            }
            f[i] = s / k; }
        // 선에서 조금 어긋나도 점수가 이어지게 부드럽게
        float[] q = new float[len]; for (int i = lo; i <= hi; i++) { float s = 0; for (int k = -2; k <= 2; k++) if (i + k >= lo && i + k <= hi) s += f[i + k] * (3 - Math.abs(k)); q[i] = s; }
        float best = -1, ba = a, bb = b; float st = Math.max(1, cell / 40);
        for (float s = a - m; s <= a + m; s += st) for (float e = b - m; e <= b + m; e += st) {
            float v = 0; for (int i = 0; i < n; i++) { int p = Math.round(s + (e - s) * i / (n - 1)); if (p >= lo && p <= hi) v += q[p]; }
            v -= (Math.abs(s - a) + Math.abs(e - b)) / cell * .02f * v;
            if (v > best) { best = v; ba = s; bb = e; } }
        return new float[]{ba, bb};
    }
    private float g(int i, int j, boolean hor) { int p = px[hor ? j * w + i : i * w + j]; return (p >> 16 & 255) * .3f + (p >> 8 & 255) * .59f + (p & 255) * .11f; }

    // ───── 화면에서 판을 스스로 찾기 ─────
    /** n: 선 개수(체스 9). 못 찾으면 null */
    public float[] detect(int n, boolean chess) { float[] r = chess ? checker() : grid(n); return r == null ? null : chess ? snap(r, n, true) : settle(r, n); }

    /** 한 칸씩 밀려 잡혔는지 확인: 칸 사이마다 선이 있고 바깥에는 없는 자리로 */
    private float[] settle(float[] r, int n) {
        float s = (r[2] - r[0]) / (n - 1), best = -9; float[] out = null;
        // 나뭇결 같은 무늬에 안 속게, 이 판의 선 진하기에 맞춘 기준
        float[] t = new float[(n - 1) * (n - 1)]; int c = 0; for (int i = 0; i < n - 1; i++) for (int j = 0; j < n - 1; j++) t[c++] = line(r[0] + (j + .5f) * s, r[1] + i * s, s, false); Arrays.sort(t); thr = Math.max(12, t[t.length * 7 / 10] * .5f);
        for (float dy = -2; dy <= 2; dy += .5f) for (float dx = -2; dx <= 2; dx += .5f) { if ((dx % 1 != 0 && dy % 1 != 0)) continue; float x = r[0] + dx * s, y = r[1] + dy * s; if (x < 0 || y < 0 || x + s * (n - 1) >= w || y + s * (n - 1) >= h) continue;
            float v = fit(x, y, s, n); if (v > best) { best = v; out = new float[]{x, y, x + s * (n - 1), y + s * (n - 1)}; } }
        if (out == null || best < .55f) return null; float[] q = snap(out, n, false); return Math.abs(q[0] - out[0]) + Math.abs(q[1] - out[1]) > s * .5f ? out : q;
    }
    /** 이 자리에 줄 n개짜리 판이 얼마나 맞는지 (detect 뒤에만) */
    public float fit(float[] r, int n) { return fit(r[0], r[1], (r[2] - r[0]) / (n - 1), n); }
    private float fit(float x, float y, float s, int n) {
        float in = 0, ot = 0; int a = 0, b = 0;
        for (int i = 0; i < n; i++) for (int j = -1; j < n; j++) { float o = j < 0 ? -.3f : j == n - 1 ? j + .3f : j + .5f, v = cross(x + o * s, y + i * s, s, false), u = cross(x + i * s, y + o * s, s, true); if (j < 0 || j == n - 1) { ot += v + u; b += 2; } else { in += v + u; a += 2; } }
        return in / a * 1.5f - ot / b;
    }
    /** (x,y)를 지나는 선이 있으면 1. ver: 세로선 */
    private int cross(float x, float y, float s, boolean ver) { return line(x, y, s, ver) > thr ? 1 : 0; }
    private float thr = 14;
    private float line(float x, float y, float s, boolean ver) {
        if (x < 0 || y < 0 || x >= w || y >= h) return 0; float a = .22f * s; float l = ver ? lumAt(x - a, y, s * .05f) : lumAt(x, y - a, s * .05f), q = ver ? lumAt(x + a, y, s * .05f) : lumAt(x, y + a, s * .05f); if (Math.abs(l - q) > 30) return 0;
        int R = Math.max(2, Math.round(s * .1f)); float m = 0; for (int o = -R; o <= R; o++) m = Math.max(m, Math.abs((ver ? lumAt(x + o, y, .5f) : lumAt(x, y + o, .5f)) - (l + q) / 2)); return m;
    }

    /** 두 색이 번갈아 나오는 8×8 */
    private float[] checker() {
        int k = Math.max(1, w / 270), dw = w / k, dh = h / k; float[] g = new float[dw * dh], c = new float[3];
        for (int y = 0; y < dh; y++) for (int x = 0; x < dw; x++) { avg(x * k, y * k, x * k + k, y * k + k, c); g[y * dw + x] = lum(c); }
        float best = 0; float[] r = null; float[] a = new float[128], b = new float[128];
        for (float s = dw / 8f; s > dw / 13f; s -= .125f) for (int y0 = 0; y0 + 8 * s <= dh; y0++) for (float x0 = 0; x0 + 8 * s <= dw + .01f; x0 += 1.5f) {
            // 먼저 몇 칸만: 가운데 줄에서 밝기가 번갈아 바뀌는지
            float o = .13f * s; int row = (int) (y0 + 3 * s + o) * dw, row2 = (int) (y0 + 4 * s + o) * dw; boolean ok = false;
            for (int t = 0; t < 8 && !ok; t += 6) { float p = g[row + (int) (x0 + t * s + o)], q = g[row + (int) (x0 + (t + 1) * s + o)]; if (Math.abs(p - q) < 12) continue; int miss = 0;      // 강조된 칸 몇 개는 봐줌
                for (int i = 0; i < 8 && miss < 4; i++) { float u = g[row + (int) (x0 + i * s + o)], v = g[row2 + (int) (x0 + i * s + o)]; boolean even = (i & 1) == 0; if (Math.abs(u - (even ? p : q)) > Math.abs(u - (even ? q : p))) miss++; if (Math.abs(v - (even ? q : p)) > Math.abs(v - (even ? p : q))) miss++; }
                ok = miss < 4; }
            if (!ok) continue;
            int m = 0, z = 0; for (int i = 0; i < 64; i++) for (int e = 0; e < 4; e++) { float v = g[(int) (y0 + (i >> 3) * s + ((e & 2) == 0 ? o : s - o)) * dw + Math.min(dw - 1, (int) (x0 + (i & 7) * s + ((e & 1) == 0 ? o : s - o)))]; if ((((i >> 3) + i) & 1) == 0) a[m++] = v; else b[z++] = v; }
            Arrays.sort(a); Arrays.sort(b); float d = Math.abs(a[64] - b[64]); if (d < 12) continue; float mid = (a[64] + b[64]) / 2; int good = 0; for (float v : a) if (v > mid == a[64] > b[64]) good++; for (float v : b) if (v > mid == b[64] > a[64]) good++;
            float sc = good / 256f; if (sc < .86f) continue; float tight = 1 / (1 + (a[96] - a[32] + b[96] - b[32]) / d); sc = sc * 4 + tight * .1f + s / dw; if (sc > best) { best = sc; r = new float[]{x0 * k, y0 * k, (x0 + 8 * s) * k, (y0 + 8 * s) * k}; } }
        return r;
    }

    public static float DB;
    /** 같은 간격의 가는 선 n개가 가로세로로 */
    private float[] grid(int n) {
        int k = Math.max(1, Math.round(w / 480f)), dw = w / k, dh = h / k; float[] g = new float[dw * dh], c = new float[3];
        for (int y = 0; y < dh; y++) for (int x = 0; x < dw; x++) { avg(x * k, y * k, x * k + k, y * k + k, c); g[y * dw + x] = lum(c); }
        // 세로선·가로선 점수
        float[] V = new float[dw * dh], H = new float[dw * dh];
        for (int y = 3; y < dh - 3; y++) for (int x = 3; x < dw - 3; x++) { int i = y * dw + x; float m = g[i]; float l = g[i - 3], r = g[i + 3], u = g[i - 3 * dw], d = g[i + 3 * dw];
            if (Math.abs(l - r) < 14) V[i] = Math.min(40, Math.abs((l + r) / 2 - m)); if (Math.abs(u - d) < 14) H[i] = Math.min(40, Math.abs((u + d) / 2 - m)); }
        float best = 0; float[] out = null; int band = Math.max(20, dw / 3);
        // 판 높이만큼의 띠마다 세로선을 찾고, 거기 맞는 가로선을 찾음
        DB = 0;
        for (int y0 = 0; y0 + band <= dh; y0 += band / 3) { float[] f = new float[dw]; for (int x = 0; x < dw; x++) { float s = 0; for (int y = y0; y < y0 + band; y++) s += V[y * dw + x]; f[x] = s / band; } f = fat(f);
            float bs = 0, bx = 0, bc = 0; for (float s = (dw - 1f) / (n - 1); s > dw * .5f / (n - 1); s -= 1f / (n - 1)) for (float x0 = 0; x0 + s * (n - 1) < dw; x0++) { float v = comb(f, x0, s, n); if (v > bs) { bs = v; bx = x0; bc = s; } }
            if (bs < 2.5f) continue; int a = (int) bx, b = (int) (bx + bc * (n - 1)); float[] q = new float[dh]; for (int y = 0; y < dh; y++) { float s = 0; for (int x = a; x <= b; x++) s += H[y * dw + x]; q[y] = s / (b - a + 1); } q = fat(q);
            float hs = 0, hy = 0, hc = 0; for (float s = bc * .97f; s <= bc * 1.03f; s += bc * .006f) for (float y = 0; y + s * (n - 1) < dh; y++) { float v = comb(q, y, s, n); if (v > hs) { hs = v; hy = y; hc = s; } }
            if (hs < 2.5f) continue; if (bs + hs > best) { best = bs + hs; DB = Math.min(bs, hs); out = new float[]{bx * k, hy * k, (bx + bc * (n - 1)) * k, (hy + hc * (n - 1)) * k}; } }
        return DB < 9 ? null : out;      // 선이 너무 약하면 판이 아님
    }
    private static float[] fat(float[] f) { float[] o = new float[f.length]; for (int i = 0; i < f.length; i++) o[i] = Math.max(f[i], Math.max(i > 0 ? f[i - 1] : 0, i + 1 < f.length ? f[i + 1] : 0)); return o; }
    /** n개 선이 다 있고(약한 1/4도), 선 사이와 바깥 다음 자리엔 없을수록 큼 */
    private static float comb(float[] f, float x0, float s, int n) {
        float[] v = new float[n]; float mid = 0; for (int i = 0; i < n; i++) { v[i] = f[Math.min(f.length - 1, Math.round(x0 + i * s))]; if (i == 3 && v[0] + v[1] + v[2] + v[3] < 6) return 0; if (i < n - 1) mid += f[Math.min(f.length - 1, Math.round(x0 + (i + .5f) * s))]; }
        float sum = 0; for (float a : v) sum += a; float first = v[0], end = v[n - 1]; Arrays.sort(v); float lo = Math.round(x0 - s) >= 0 ? f[Math.round(x0 - s)] : 0, hi = Math.round(x0 + n * s) < f.length ? f[Math.round(x0 + n * s)] : 0;
        return v[n / 4] * .5f + sum / n * .5f + Math.min(first, end) * .3f - mid / (n - 1) - (lo + hi) * .3f;
    }

    // ───── 바둑·오목: 교차점마다 0 빈칸 / 1 흑 / 2 백 ─────
    /** 잘 읽혔을 때의 선 진하기 (꽉 찬 판에서 씀) */
    public static float lastRef = 0;
    public byte[] stones(float[] r, int n) {
        float sx = (r[2] - r[0]) / (n - 1), sy = (r[3] - r[1]) / (n - 1), rad = Math.max(1, sx * .06f);
        int N = n * n; float[] D = new float[N], B = new float[N], L = new float[N], Q = new float[N];
        for (int i = 0; i < N; i++) { int gx = i % n, gy = i / n; float x = r[0] + gx * sx, y = r[1] + gy * sy;
            float d = 0, bl = 0, bb = 0; float[] cc = new float[4], z = new float[3]; int k = 0;
            for (int a = -1; a <= 1; a += 2) for (int b = -1; b <= 1; b += 2) {
                float u = x + a * .22f * sx, e = y + b * .22f * sy; avg(u - rad, e - rad, u + rad, e + rad, z); d += lum(z) / 4; bl += z[2] / 4;
                if (gx + a >= 0 && gx + a < n && gy + b >= 0 && gy + b < n) { u = x + a * .5f * sx; e = y + b * .5f * sy; avg(u - rad, e - rad, u + rad, e + rad, z); cc[k++] = lum(z); bb += z[2]; }
            }
            float[] t = Arrays.copyOf(cc, k); Arrays.sort(t); D[i] = d; B[i] = t[k / 2]; Q[i] = Math.abs(bl - bb / k);
            float s = 0; int m = 0;
            for (int[] v : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                if (gx + v[0] < 0 || gx + v[0] >= n || gy + v[1] < 0 || gy + v[1] >= n) continue;
                float px0 = x + v[0] * .27f * sx, py0 = y + v[1] * .27f * sy, best = 0;
                float side = (lumAt(px0 + v[1] * .14f * sx, py0 + v[0] * .14f * sy, rad) + lumAt(px0 - v[1] * .14f * sx, py0 - v[0] * .14f * sy, rad)) / 2;
                int R = Math.max(2, Math.round(sx * .1f));
                for (int o = -R; o <= R; o++) best = Math.max(best, Math.abs(lumAt(px0 + v[1] * o, py0 + v[0] * o, .5f) - side));
                s += best; m++; }
            L[i] = s / m; }
        float[] t = new float[N]; int k = 0; for (int i = 0; i < N; i++) if (Math.abs(D[i] - B[i]) < 15) t[k++] = L[i];
        float ref = 0; if (k > n) { t = Arrays.copyOf(t, k); Arrays.sort(t); ref = t[k * 2 / 3]; }
        if (k > N / 3 && ref >= 4) lastRef = ref; else if (k < N / 6) {
            // 빈 자리가 적음: 돌로 거의 꽉 찬 판인지, 판이 아닌 화면인지
            int far = 0; for (int i = 0; i < N; i++) if (D[i] < 105 || L[i] < lastRef * .5f || Q[i] > 60) far++;
            float[] bs = B.clone(); Arrays.sort(bs); if (far < N * 2 / 3 || lastRef < 4 || bs[N * 3 / 4] - bs[N / 4] > 30) return null; ref = lastRef; }
        if (lastRef >= 4 && ref < lastRef * .5f) {      // 흰 판에 흰 돌이 많으면 빈칸처럼 세어짐: 흑돌과 선이 보이는 빈칸이 있어야 진짜 판
            int bk = 0, em = 0; for (int i = 0; i < N; i++) if (D[i] < 105) bk++; else if (L[i] > lastRef * .6f && Math.abs(D[i] - B[i]) < 15) em++;
            if (bk < N / 5 || em < 1) return null; ref = lastRef; }
        if (ref < 4) ref = 0;      // 선이 원래 안 보이는 판이면 색으로만
        byte[] o = new byte[N];
        for (int i = 0; i < N; i++) { float df = D[i] - B[i];
            boolean on = Math.abs(df) > 35 || Q[i] > 60 || L[i] < ref * .35f || (ref == 0 && (Math.abs(df) > 22 || Q[i] > 35)) || (Math.abs(df) > 18 && L[i] < ref * .7f);
            if (on) o[i] = (byte) (D[i] < 105 ? 1 : D[i] > 150 ? 2 : df < 0 ? 1 : 2); }
        return o;
    }

    /** 판 바닥색 (칸 한가운데들의 가운데값). 다른 화면과 구별할 때 */
    public float[] tone(float[] r, int n) {
        float sx = (r[2] - r[0]) / (n - 1), sy = (r[3] - r[1]) / (n - 1), q = Math.max(1, sx * .05f); int m = (n - 1) * (n - 1); float[][] t = new float[3][m]; float[] c = new float[3];
        for (int i = 0; i < m; i++) { float x = r[0] + (i % (n - 1) + .5f) * sx, y = r[1] + (i / (n - 1) + .5f) * sy; avg(x - q, y - q, x + q, y + q, c); for (int k = 0; k < 3; k++) t[k][i] = c[k]; }
        for (int k = 0; k < 3; k++) { Arrays.sort(t[k]); c[k] = t[k][m / 2]; } return c;
    }

    /** 바둑·오목판이 밀렸을 때: 전 판과 돌 2개까지만 다른 자리 */
    public float[] relocate(float[] r, int n, String base) {
        float c = (r[3] - r[1]) / (n - 1);
        for (float d = 0; d <= 4; d += .5f) for (int g = -1; g <= 1; g += 2) { if (d == 0 && g > 0) continue; float[] q = snap(new float[]{r[0], r[1] + g * d * c, r[2], r[3] + g * d * c}, n, false); if (q[1] < 0 || q[3] > h) continue;
            byte[] b = stones(q, n); if (b == null) continue; int k = 0; for (int i = 0; i < b.length; i++) if (b[i] + '0' != base.charAt(i)) k++; if (k <= 2) return q; }
        return null;
    }

    // ───── 체스 ─────
    static final int S = 28;
    /** 한 칸을 28×28로 줄임 */
    private float[] cell(float[] r, int i) {
        float cw = (r[2] - r[0]) / 8, ch = (r[3] - r[1]) / 8, x = r[0] + (i & 7) * cw, y = r[1] + (i >> 3) * ch;
        float[] o = new float[S * S * 3], c = new float[3]; float in = .05f, k = (1 - 2 * in) / S;
        for (int b = 0; b < S; b++) for (int a = 0; a < S; a++) {
            avg(x + cw * (in + a * k), y + ch * (in + b * k), x + cw * (in + (a + 1) * k), y + ch * (in + (b + 1) * k), c);
            System.arraycopy(c, 0, o, (b * S + a) * 3, 3); }
        return o;
    }

    /** 시작 배치에서 기물 모양을 외워 두고, 그 뒤로는 모양으로 구분 */
    public static class Chess {
        private final float[][] bg = new float[2][];
        private float T = 26;
        private final float[][] tp = new float[32][]; private final boolean[][] tm = new boolean[32][]; private final char[] tc = new char[32];
        public boolean ready, whiteBottom; public String error = "";

        private static float dist(float[] a, int i, float[] b, int j, float[] d) {
            return Math.max(Math.abs(a[i] - b[j] - d[0]), Math.max(Math.abs(a[i + 1] - b[j + 1] - d[1]), Math.abs(a[i + 2] - b[j + 2] - d[2]))); }
        private static final float[] Z = new float[3];
        private static float[] corner(float[] p) { float[] o = new float[3], t = new float[36];
            for (int c = 0; c < 3; c++) { int k = 0; for (int a : new int[]{0, 1, 2, S - 3, S - 2, S - 1}) for (int b : new int[]{0, 1, 2, S - 3, S - 2, S - 1}) t[k++] = p[(b * S + a) * 3 + c]; Arrays.sort(t); o[c] = t[18]; }
            return o; }

        private int N = 0;
        /** 바탕과 다른 픽셀 표시. 마지막 수 강조색이 깔린 칸은 색을 빼고 봄 */
        private int mask(float[] p, float[] b, boolean[] m) {
            float[] x = corner(p), y = corner(b), d = {x[0] - y[0], x[1] - y[1], x[2] - y[2]}; int n1 = 0, n2 = 0;
            for (int k = 0; k < S * S; k++) { if (dist(p, k * 3, b, k * 3, Z) > T) n1++; if (dist(p, k * 3, b, k * 3, d) > T) n2++; }
            float[] u = n2 < n1 ? d : Z; for (int k = 0; k < S * S; k++) m[k] = dist(p, k * 3, b, k * 3, u) > T; return Math.min(n1, n2);
        }

        public boolean learn(Vision v, float[] r) {
            ready = false; float[][] p = new float[64][]; for (int i = 0; i < 64; i++) p[i] = v.cell(r, i);
            for (int q = 0; q < 2; q++) { bg[q] = new float[S * S * 3]; float[] t = new float[16];
                for (int k = 0; k < S * S * 3; k++) { int m = 0; for (int i = 16; i < 48; i++) if ((((i >> 3) + i) & 1) == q) t[m++] = p[i][k]; Arrays.sort(t); bg[q][k] = (t[7] + t[8]) / 2; } }
            // 상대가 첫 수를 이미 뒀어도 됨: 가운데 기물 1개 + 위쪽 빈칸 1개까지
            int bad = 0; for (int i = 16; i < 48; i++) { boolean[] m = new boolean[S * S]; if (mask(p[i], bg[((i >> 3) + i) & 1], m) > S * S * .06f) bad++; }
            if (bad > 1) { error = "가운데 네 줄이 비어 있어야 해 (새 판에서 시작)"; return false; }
            float[] ll = new float[2]; int[] cnt = new int[2]; int n = 0, miss = 0;
            for (int i = 0; i < 64; i++) { if (i >= 16 && i < 48) continue; boolean[] m = new boolean[S * S]; int c = mask(p[i], bg[((i >> 3) + i) & 1], m);
                if (c < S * S * .06f) { if (i < 16 && bad == 1 && miss++ == 0) continue; error = "시작 배치가 아니거나 판 위치가 안 맞아"; return false; }
                float l = 0; for (int k = 0; k < S * S; k++) if (m[k]) l += p[i][k * 3] * .3f + p[i][k * 3 + 1] * .59f + p[i][k * 3 + 2] * .11f;
                if (i >= 8 && i < 16) { ll[0] += l / c; cnt[0]++; } if (i >= 48 && i < 56) { ll[1] += l / c; cnt[1]++; }
                tp[n] = p[i]; tm[n] = m; tc[n++] = (char) i; }
            if (miss != bad) { error = "시작 배치가 아니야 (새 판에서 시작)"; return false; }
            N = n; ll[0] /= cnt[0]; ll[1] /= cnt[1];
            if (Math.abs(ll[0] - ll[1]) < 15) { error = "흑백 구분이 안 돼 (판 위치 확인)"; return false; }
            whiteBottom = ll[1] > ll[0];
            for (int k = 0; k < N; k++) { int i = tc[k], row = i >> 3, col = i & 7; char c = row == 1 || row == 6 ? 'p' : (whiteBottom ? "rnbqkbnr" : "rnbkqbnr").charAt(col); tc[k] = row > 3 == whiteBottom ? Character.toUpperCase(c) : c; }
            ready = true; return true;
        }

        /** 익힌 기물 모양을 파일로 (앱이 꺼졌다 켜져도 두던 판을 읽게) */
        public void save(java.io.File f) throws java.io.IOException {
            try (java.io.DataOutputStream o = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream(f)))) {
                o.writeInt(S); o.writeInt(N); o.writeBoolean(whiteBottom); for (float[] b : bg) for (float x : b) o.writeFloat(x);
                for (int t = 0; t < N; t++) { o.writeChar(tc[t]); for (float x : tp[t]) o.writeFloat(x); for (boolean x : tm[t]) o.writeBoolean(x); } }
        }
        public boolean load(java.io.File f) {
            try (java.io.DataInputStream i = new java.io.DataInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(f)))) {
                if (i.readInt() != S) return false; int n = i.readInt(); if (n < 1 || n > 32) return false; whiteBottom = i.readBoolean();
                for (int q = 0; q < 2; q++) { bg[q] = new float[S * S * 3]; for (int k = 0; k < bg[q].length; k++) bg[q][k] = i.readFloat(); }
                for (int t = 0; t < n; t++) { tc[t] = i.readChar(); tp[t] = new float[S * S * 3]; for (int k = 0; k < tp[t].length; k++) tp[t][k] = i.readFloat(); tm[t] = new boolean[S * S]; for (int k = 0; k < S * S; k++) tm[t][k] = i.readBoolean(); }
                N = n; ready = true; return true;
            } catch (java.io.IOException e) { return false; }
        }

        static final String KIND = ".KQRBNPkqrbnp";
        /** 한 칸을 바탕색 후보마다 재 봄. cost[종류]에 가장 좋은 점수 */
        private char one(float[] p, int q, float[] cost) {
            java.util.Arrays.fill(cost, 1); float[] cb = corner(bg[q]), cp = corner(p), eb = edge(bg[q]), ep = edge(p), ib = inner(bg[q]), ip = inner(p);
            float[][] ds = {Z, {cp[0] - cb[0], cp[1] - cb[1], cp[2] - cb[2]}, {ep[0] - eb[0], ep[1] - eb[1], ep[2] - eb[2]}, {ip[0] - ib[0], ip[1] - ib[1], ip[2] - ib[2]}}; int small = S * S;
            for (int z = 0; z < 4; z++) { float[] d = ds[z]; if (z > 0 && Math.abs(d[0]) < 5 && Math.abs(d[1]) < 5 && Math.abs(d[2]) < 5) continue;
                boolean[] m = new boolean[S * S]; int n = 0; for (int k = 0; k < S * S; k++) if (dist(p, k * 3, bg[q], k * 3, d) > T) { m[k] = true; n++; }
                small = Math.min(small, n); if (n < S * S * .035f) { cost[0] = 0; continue; } if (n > S * S * .96f) continue; match(p, m, 0, cost);
                // 테두리·모서리 표시(선택·힌트)는 가운데만 보고 다시
                int in = 0; boolean[] c = m.clone(); for (int y = 0; y < S; y++) for (int x = 0; x < S; x++) if (x < 3 || y < 3 || x >= S - 3 || y >= S - 3) { if (c[y * S + x]) in++; c[y * S + x] = false; } if (in > 40) match(p, c, 3, cost); }
            if (cost[0] == 0) return '.'; cost[0] = Math.min(1, small * 1.7f / (S * S));
            float best = 9; int bi = 0; for (int i = 1; i < 13; i++) if (cost[i] < best) { best = cost[i]; bi = i; }
            if (best < .45f) return KIND.charAt(bi);
            if (small < S * S * .17f) { cost[0] = .1f; return '.'; }
            return '?';
        }
        private void match(float[] p, boolean[] m, int pad, float[] cost) {
            for (int t = 0; t < N; t++) { int kd = KIND.indexOf(tc[t]); for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) { float c = 0; int u = 0, e = Math.max(1, pad);
                for (int y = e; y < S - e; y++) for (int x = e; x < S - e; x++) { int a = y * S + x, b = (y + dy) * S + x + dx; if (m[a] && tm[t][b]) { u++; c += Math.min(110, dist(p, a * 3, tp[t], b * 3, Z)) / 110 * .9f; } else if (m[a] || tm[t][b]) { u++; c++; } }
                c = c / Math.max(1, u) + (pad > 1 ? .03f : 0); if (c < cost[kd]) cost[kd] = c; } }
        }
        /** 테두리 안쪽 모서리 색 (칸 둘레에 선이 그어졌을 때) */
        private static float[] inner(float[] p) { float[] o = new float[3], t = new float[16]; for (int c = 0; c < 3; c++) { int k = 0; for (int a : new int[]{4, 5, S - 6, S - 5}) for (int b : new int[]{4, 5, S - 6, S - 5}) t[k++] = p[(b * S + a) * 3 + c]; Arrays.sort(t); o[c] = (t[7] + t[8]) / 2; } return o; }
        /** 네 변 가운데 색 (모서리에 표시가 있어도 되게) */
        private static float[] edge(float[] p) { float[] o = new float[3], t = new float[32]; for (int c = 0; c < 3; c++) { int k = 0; for (int a = S / 2 - 7; a < S / 2 + 9; a += 4) for (int b : new int[]{0, 1}) { t[k++] = p[(b * S + a) * 3 + c]; t[k++] = p[((S - 1 - b) * S + a) * 3 + c]; t[k++] = p[(a * S + b) * 3 + c]; t[k++] = p[(a * S + S - 1 - b) * 3 + c]; } Arrays.sort(t); o[c] = t[16]; } return o; }

        /** 못 알아본 칸 (화면 순서, 없으면 -1)과 개수 */
        public int badCell = -1, badCount = 0;
        /** 화면 순서 64칸. 못 읽으면 null */
        public char[] read(Vision v, float[] r) { return read(v, r, null); }
        /** can: 지금 나올 수 있는 판들(a8부터 순서). 못 알아본 칸이 있으면 이 중에서 딱 맞는 걸 찾음 */
        public char[] read(Vision v, float[] r, java.util.Collection<String> can) {
            char[] o = new char[64]; float[][] cost = new float[64][13]; badCell = -1; badCount = 0;
            for (int i = 0; i < 64; i++) { o[i] = one(v.cell(r, i), ((i >> 3) + i) & 1, cost[i]); if (o[i] == '?') { badCount++; badCell = i; } }
            if (badCount == 0 && kings(o)) return o;
            char[] x = badCount > 10 ? null : pick(o, cost, can); return x != null ? x : guess(o, cost);
        }
        /** 못 알아본 칸이 한두 개뿐이고 가장 닮은 기물이 뚜렷하면 그걸로 봄 */
        private char[] guess(char[] o, float[][] cost) {
            if (badCount < 1 || badCount > 2) return null; char[] q = o.clone();
            for (int i = 0; i < 64; i++) if (o[i] == '?') { int a = 0; float x = 9, y = 9; for (int k = 1; k < 13; k++) if (cost[i][k] < x) { y = x; x = cost[i][k]; a = k; } else y = Math.min(y, cost[i][k]); if (x > .72f || y - x < .07f) return null; q[i] = KIND.charAt(a); }
            return kings(q) ? q : null;
        }
        /** 화면에서 흰 기물이 아래쪽인지 (게임 도중에 시작할 때). 애매하면 그대로 */
        public void turnBy(char[] o) { float a = 0, b = 0; int n = 0, m = 0; for (int i = 0; i < 64; i++) if (o[i] != '.') { if (Character.isUpperCase(o[i])) { a += i >> 3; n++; } else { b += i >> 3; m++; } } if (n > 0 && m > 0 && Math.abs(a / n - b / m) > 1) whiteBottom = a / n > b / m; }
        private char[] pick(char[] o, float[][] cost, java.util.Collection<String> can) {
            if (can == null) return null;
            float b1 = 9e9f, b2 = 9e9f; char[] best = null;
            for (String s : can) { char[] c = norm(s.toCharArray()); float t = 0; int miss = 0;
                for (int i = 0; i < 64 && t < b2; i++) { if (o[i] == c[i]) continue; float x = cost[i][KIND.indexOf(c[i])]; if (o[i] == '?') t += x; else { float y = cost[i][KIND.indexOf(o[i])]; miss++; t += y > .3f && x < .6f ? x - y + .2f : 9; } }
                if (t < b1) { b2 = b1; b1 = t; best = c; } else if (t < b2) b2 = t; }
            return best != null && b1 < Math.max(1, badCount) * .85f && b2 - b1 > .12f ? best : null;
        }
        private static boolean kings(char[] o) { int K = 0, k = 0; for (char c : o) { if (c == 'K') K++; if (c == 'k') k++; } return K == 1 && k == 1; }

        /** 판이 위아래로 밀렸을 때 새 자리 찾기. 나올 수 있는 판이 읽히는 자리만 인정 */
        public float[] relocate(Vision v, float[] r, java.util.Collection<String> can) {
            float c = (r[3] - r[1]) / 8;
            for (float d : new float[]{0, .5f, -.5f, 1, -1, 1.5f, -1.5f, 2, -2}) { float[] q = v.snap(new float[]{r[0], r[1] + d * c, r[2], r[3] + d * c}, 9, true);
                if (q[1] < 0 || q[3] > v.h) continue; char[] b = read(v, q, can); if (b != null && can.contains(new String(norm(b)))) return q; }
            return null;
        }

        // ───── 승진 고르는 창에서 기물 찾기 ─────
        /** 화면에서 want(예 'Q') 그림을 찾음 → {x, y}. dest: 폰이 간 칸(화면 순서) — 퀸이 거기 뜨는 앱이 많음. 판 위에 원래 있던 같은 기물은 뺌. 없으면 null. board: 화면 순서 */
        public float[] find(Vision v, float[] r, char want, char[] board, int dest, int skip) {
            int sm = (int) ((r[2] - r[0]) / 8 * .63f / (S / 2) / 2); if (sm > 1) {      // 작게 줄여서 빠르게
                float[] q = find(v.shrink(sm), new float[]{r[0] / sm, r[1] / sm, r[2] / sm, r[3] / sm}, want, board, dest, skip); return q == null ? null : new float[]{q[0] * sm, q[1] * sm, q[2]}; }
            float cw = (r[2] - r[0]) / 8, ch = (r[3] - r[1]) / 8; boolean up = Character.isUpperCase(want); int G = S / 2;
            java.util.List<Integer> kinds = new java.util.ArrayList<>(); int wi = -1;
            for (int t = 0; t < N; t++) if (Character.isUpperCase(tc[t]) == up && "qrbn".indexOf(Character.toLowerCase(tc[t])) >= 0) { boolean seen = false; for (int k : kinds) if (tc[k] == tc[t]) seen = true; if (!seen) { if (tc[t] == want) wi = kinds.size(); kinds.add(t); } }
            if (wi < 0) return null;
            // 본보기를 14×14로
            int K = kinds.size(); float[][] q = new float[K][G * G * 3]; boolean[][] qm = new boolean[K][G * G];
            for (int k = 0; k < K; k++) for (int y = 0; y < G; y++) for (int x = 0; x < G; x++) { int c = 0; for (int j = 0; j < 4; j++) { int i = (y * 2 + j / 2) * S + x * 2 + j % 2; if (tm[kinds.get(k)][i]) c++; for (int z = 0; z < 3; z++) q[k][(y * G + x) * 3 + z] += tp[kinds.get(k)][i * 3 + z] / 4; } qm[k][y * G + x] = c >= 2; }
            float y0 = Math.max(0, r[1] - ch * 2), y1 = Math.min(v.h, r[3] + ch * 4); float[] SC = {1f, .9f, .8f, .7f, 1.1f, 1.2f, 1.32f, 1.45f}; float[][] D = new float[SC.length][];
            java.util.List<float[]> hit = search(v, SC, D, cw, y0, y1, q[wi], qm[wi], r, ch, board, up, .56f);
            for (float[] a : hit) if (Math.hypot(a[0] - r[0] - ((dest & 7) + .5f) * cw, a[1] - r[1] - ((dest >> 3) + .5f) * ch) < cw * .3f) a[3] = .12f;
            hit.sort((a, b) -> Float.compare(a[2] - a[3], b[2] - b[3])); java.util.List<float[]> ok = new java.util.ArrayList<>();
            for (float[] a : hit) { boolean dup = false; for (float[] b : ok) if (Math.hypot(a[0] - b[0], a[1] - b[1]) < cw * .5f) dup = true; if (!dup && ok.size() < 10) ok.add(a); }
            // 후보마다 자리를 잘게 옮겨 가며 네 종류를 다시 재고, 찾는 기물이 가장 닮은 데만 인정
            java.util.List<float[]> good = new java.util.ArrayList<>();
            for (float[] a : ok) { float[] m = new float[K]; Arrays.fill(m, 9); float bx = a[0], by = a[1];
                for (float sc : SC) { float f = cw * sc * .9f / G; for (int dy = -4; dy <= 4; dy++) for (int dx = -4; dx <= 4; dx++) { float X = a[0] + dx * cw * .03f, Y = a[1] + dy * cw * .03f, x0 = X - G * f / 2, yy = Y - G * f / 2; if (x0 < 0 || yy < 0 || x0 + G * f >= v.w || yy + G * f >= v.h) continue; float[] g = new float[G * G * 3], c3 = new float[3];
                    for (int i = 0; i < G * G; i++) { float px = x0 + i % G * f, py = yy + i / G * f; v.avg(px, py, px + f, py + f, c3); System.arraycopy(c3, 0, g, i * 3, 3); }
                    for (int in = 0; in < 3; in += 2) { if (!flatBg(g, G, in, in, G - in * 2, c3)) continue; for (int k = 0; k < K; k++) { float t = same(g, c3, q[k], qm[k], G, m[k]); if (t < m[k]) { m[k] = t; if (k == wi) { bx = X; by = Y; } } } } } }
                boolean mine = m[wi] < .5f; for (int k = 0; k < K; k++) if (k != wi && m[k] <= m[wi]) mine = false; if (mine) good.add(new float[]{bx, by, m[wi] - a[3]}); }
            good.sort((a, b) -> Float.compare(a[2], b[2])); if (good.size() > skip) return good.get(skip);
            return null;
        }
        /** 여러 크기로 본보기 하나를 찾음 → {x, y, 점수, 0}. */
        private java.util.List<float[]> search(Vision v, float[] SC, float[][] D, float cw, float y0, float y1, float[] q, boolean[] qm, float[] r, float ch, char[] board, boolean up, float lim) {
            int G = S / 2; java.util.List<float[]> hit = new java.util.ArrayList<>(); float[] g = new float[G * G * 3], c3 = new float[3];
            for (int z = 0; z < SC.length; z++) { float f = cw * SC[z] * .9f / G; int dw = (int) (v.w / f), dh = (int) ((y1 - y0) / f);
                if (D[z] == null) { D[z] = new float[dw * dh * 3]; for (int y = 0; y < dh; y++) for (int x = 0; x < dw; x++) { v.avg(x * f, y0 + y * f, (x + 1) * f, y0 + (y + 1) * f, c3); System.arraycopy(c3, 0, D[z], (y * dw + x) * 3, 3); } }
                float[] d = D[z]; int xa = 0, xb = dw - G, ya = 0, yb = dh - G;
                // 넓게 볼 때는 두 칸씩 건너뛰며 대충 → 비슷한 데만 자세히
                boolean[] near = new boolean[dw * dh]; for (int y = ya; y <= yb; y += 2) for (int x = xa; x <= xb; x += 2) for (int in = 0; in < 3; in += 2) { if (!flatBg(d, dw, x + in, y + in, G - in * 2, c3)) continue; for (int j = 0; j < G; j++) System.arraycopy(d, ((y + j) * dw + x) * 3, g, j * G * 3, G * 3); if (same(g, c3, q, qm, G, .74f) < .73f) for (int b = -1; b < 2; b++) for (int a = -1; a < 2; a++) if (y + b >= 0 && x + a >= 0) near[Math.min(dw * dh - 1, (y + b) * dw + x + a)] = true; }
                for (int y = ya; y <= yb; y++) for (int x = xa; x <= xb; x++) { if (!near[y * dw + x]) continue;
                    float cx = (x + G / 2f) * f, cy = y0 + (y + G / 2f) * f; int gx = Math.round((cx - r[0]) / cw - .5f), gy = Math.round((cy - r[1]) / ch - .5f);
                    if (gx >= 0 && gy >= 0 && gx < 8 && gy < 8 && board[gy * 8 + gx] != '.' && Character.isUpperCase(board[gy * 8 + gx]) == up && Math.hypot(cx - r[0] - (gx + .5f) * cw, cy - r[1] - (gy + .5f) * ch) < cw * .35f) continue;
                    for (int in = 0; in < 3; in += 2) { if (!flatBg(d, dw, x + in, y + in, G - in * 2, c3)) continue;      // 네모 바탕 / 동그란 바탕
                        for (int j = 0; j < G; j++) System.arraycopy(d, ((y + j) * dw + x) * 3, g, j * G * 3, G * 3);
                        float s = same(g, c3, q, qm, G, lim + .01f); if (s < lim) hit.add(new float[]{cx, cy, s, 0}); } } }
            return hit;
        }
        /** 네 모서리 중 둘 이상이 같은 색이면 그 색을 e에 (기물 받침이 모서리에 닿아도 되게) */
        private static boolean flatBg(float[] d, int w, int x, int y, int G, float[] e) {
            int a = (y * w + x) * 3, c = a + (G - 1) * w * 3; int[] k = {a, a + (G - 1) * 3, c, c + (G - 1) * 3}; int best = 1;
            for (int i = 0; i < 4; i++) { int n = 0; for (int j = 0; j < 4; j++) if (Math.abs(d[k[i]] - d[k[j]]) < 14 && Math.abs(d[k[i] + 1] - d[k[j] + 1]) < 14 && Math.abs(d[k[i] + 2] - d[k[j] + 2]) < 14) n++; if (n > best) { best = n; e[0] = d[k[i]]; e[1] = d[k[i] + 1]; e[2] = d[k[i] + 2]; } }
            return best > 1;
        }
        /** 한 가지 색 바탕 위의 그림과 본보기 비교 (0 같음 ~ 1 다름). lim을 넘으면 그만 */
        private float same(float[] g, float[] e, float[] q, boolean[] qm, int G, float lim) {
            float o = 0; int u = 0, n = 0; for (int i = 0; i < G * G; i++) { int X = i % G * 2 - G + 1, Y = i / G * 2 - G + 1; if (X * X + Y * Y > 200) continue; boolean m = dist(g, i * 3, e, 0, Z) > T; if (m) n++; if (m && qm[i]) { u++; o += Math.min(110, dist(g, i * 3, q, i * 3, Z)) / 110 * .9f; } else if (qm[i]) { if (dist(q, i * 3, e, 0, Z) > T * 1.4f) { u++; o++; } }      // 테두리 색이 바탕색과 같아서 안 보이는 건 봐줌
                else if (m) { u++; o++; } if (o > lim * G * G) return 1; }
            return n < G * G / 10 ? 1 : o / u;
        }
        /** 화면 순서 ↔ a8부터 순서 */
        public char[] norm(char[] s) { if (whiteBottom) return s; char[] o = new char[64]; for (int i = 0; i < 64; i++) o[i] = s[63 - i]; return o; }
        public int screen(int sq) { return whiteBottom ? sq : 63 - sq; }
    }
}
