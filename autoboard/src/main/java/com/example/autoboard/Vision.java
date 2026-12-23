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

    // ───── 바둑·오목: 교차점마다 0 빈칸 / 1 흑 / 2 백 ─────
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
        if (k < N / 6) return null;                       // 판이 아님
        if (ref < 4) return null;                         // 선이 안 보임
        byte[] o = new byte[N];
        for (int i = 0; i < N; i++) { float df = D[i] - B[i];
            boolean on = Math.abs(df) > 35 || Q[i] > 60 || L[i] < ref * .35f || (Math.abs(df) > 18 && L[i] < ref * .7f);
            if (on) o[i] = (byte) (D[i] < 105 ? 1 : D[i] > 150 ? 2 : df < 0 ? 1 : 2); }
        return o;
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

        private char one(float[] p, int q, boolean adj, float[] cost) {
            float[] d = Z; if (adj) { float[] a = corner(p), b = corner(bg[q]); d = new float[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]}; }
            boolean[] m = new boolean[S * S]; int n = 0; for (int k = 0; k < S * S; k++) if (dist(p, k * 3, bg[q], k * 3, d) > T) { m[k] = true; n++; }
            cost[0] = 0; if (n < S * S * .035f) return '.';
            float best = 9; char bc = '?';
            for (int t = 0; t < N; t++) for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) { float c = 0; int u = 0;
                for (int y = 1; y < S - 1; y++) for (int x = 1; x < S - 1; x++) { int a = y * S + x, b = (y + dy) * S + x + dx; if (m[a] && tm[t][b]) { u++; c += Math.min(110, dist(p, a * 3, tp[t], b * 3, Z)) / 110 * .9f; } else if (m[a] || tm[t][b]) { u++; c++; } }
                c /= Math.max(1, u); if (c < best) { best = c; bc = tc[t]; } }
            cost[0] = best; if (best < .45f) return bc;
            return n < S * S * .17f ? '.' : '?';
        }

        /** 화면 순서(왼쪽 위부터) 64칸. 못 읽으면 null */
        public char[] read(Vision v, float[] r) {
            char[] o = new char[64]; float[] c1 = new float[1], c2 = new float[1]; int K = 0, k = 0;
            for (int i = 0; i < 64; i++) { float[] p = v.cell(r, i); int q = ((i >> 3) + i) & 1; char a = one(p, q, false, c1);
                if (a == '?' || c1[0] > .3f) { char b = one(p, q, true, c2); if (a == '?' || (b != '?' && c2[0] < c1[0] && b != '.')) a = b; }
                if (a == '?') return null; o[i] = a; if (a == 'K') K++; if (a == 'k') k++; }
            return K == 1 && k == 1 ? o : null;
        }
        /** 화면 순서 ↔ a8부터 순서 */
        public char[] norm(char[] s) { if (whiteBottom) return s; char[] o = new char[64]; for (int i = 0; i < 64; i++) o[i] = s[63 - i]; return o; }
        public int screen(int sq) { return whiteBottom ? sq : 63 - sq; }
    }
}
