package com.example.autoboard;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** 오목 AI: 다섯 칸 창 점수 + 알파베타(치환표) + 연속 4로 끝내기(VCF) */
public class Omok {
    public final int Z; final int[][] win, at; static final int[] SC = {0, 1, 14, 130, 1100, 1000000};
    static final int[][] DIR = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
    int[] b; int[][] cnt; long[] tot; int[] four; int ns; boolean ban, stop; long end; int nodes;
    public double winRate = .5;
    // 치환표: 이미 본 모양은 다시 계산 안 함
    static final int TB = 1 << 18; final long[] zob, tk = new long[TB]; final double[] tv = new double[TB]; final byte[] td = new byte[TB], tf = new byte[TB]; final short[] tm = new short[TB]; long key; boolean useTT;

    public Omok(int size) { Z = size; zob = new long[Z * Z * 3]; java.util.Random rn = new java.util.Random(7); for (int i = 0; i < zob.length; i++) zob[i] = rn.nextLong(); List<int[]> W = new ArrayList<>(); List<List<Integer>> A = new ArrayList<>(); for (int i = 0; i < Z * Z; i++) A.add(new ArrayList<>());
        for (int y = 0; y < Z; y++) for (int x = 0; x < Z; x++) for (int[] d : DIR) { int X = x + d[0] * 4, Y = y + d[1] * 4; if (X < 0 || Y < 0 || X >= Z || Y >= Z) continue;
            int[] w = new int[5]; for (int k = 0; k < 5; k++) { w[k] = (y + d[1] * k) * Z + x + d[0] * k; A.get(w[k]).add(W.size()); } W.add(w); }
        win = W.toArray(new int[0][]); at = new int[Z * Z][]; for (int i = 0; i < Z * Z; i++) at[i] = A.get(i).stream().mapToInt(v -> v).toArray(); }

    void put(int i, int c, int s) { int[] A = cnt[c], B = cnt[3 - c];
        for (int w : at[i]) { if (B[w] == 0) { tot[c] -= SC[A[w]]; if (A[w] == 4) four[c]--; } if (A[w] == 0) { tot[3 - c] -= SC[B[w]]; if (B[w] == 4) four[3 - c]--; }
            A[w] += s; if (B[w] == 0) { tot[c] += SC[A[w]]; if (A[w] == 4) four[c]++; } if (A[w] == 0) { tot[3 - c] += SC[B[w]]; if (B[w] == 4) four[3 - c]++; } }
        b[i] = s > 0 ? c : 0; ns += s; key ^= zob[i * 3 + c]; }
    TreeSet<Integer> gap(int c) { TreeSet<Integer> S = new TreeSet<>(); for (int w = 0; w < win.length; w++) if (cnt[c][w] == 4 && cnt[3 - c][w] == 0) for (int i : win[w]) if (b[i] == 0) S.add(i); return S; }
    int g(int x, int y) { return x < 0 || y < 0 || x >= Z || y >= Z ? 9 : b[y * Z + x]; }
    public boolean five2(byte[] bd, int i) { b = new int[Z * Z]; for (int k = 0; k < b.length; k++) b[k] = bd[k]; return five(i); }
    public boolean five(int i) { int c = b[i], x = i % Z, y = i / Z; for (int[] d : DIR) { int n = 1; for (int s = -1; s <= 1; s += 2) for (int k = 1; g(x + d[0] * k * s, y + d[1] * k * s) == c; k++) n++; if (n >= 5) return true; } return false; }
    boolean open3(int i, int[] d) { int c = b[i], x = i % Z, y = i / Z;
        for (int e = -3; e <= 3; e++) { if (e == 0 || g(x + d[0] * e, y + d[1] * e) != 0) continue; int l = 0, r = 0;
            while (l - 1 == e || g(x + d[0] * (l - 1), y + d[1] * (l - 1)) == c) l--; while (r + 1 == e || g(x + d[0] * (r + 1), y + d[1] * (r + 1)) == c) r++;
            if (e < l || e > r) continue; if (r - l == 3 && g(x + d[0] * (l - 1), y + d[1] * (l - 1)) == 0 && g(x + d[0] * (r + 1), y + d[1] * (r + 1)) == 0) return true; } return false; }
    boolean double3(int i, int c) { b[i] = c; int n = 0; if (!five(i)) for (int[] d : DIR) if (open3(i, d)) n++; b[i] = 0; return n >= 2; }

    /** 3·3 금지로 못 두는 빈칸들 */
    public List<Integer> banned(byte[] bd, int t) { b = new int[Z * Z]; for (int i = 0; i < Z * Z; i++) b[i] = bd[i]; List<Integer> o = new ArrayList<>(); for (int i = 0; i < Z * Z; i++) if (b[i] == 0 && double3(i, t)) o.add(i); return o; }

    int[] cand(int c, int k) { int o = 3 - c; boolean[] near = new boolean[Z * Z]; for (int i = 0; i < Z * Z; i++) if (b[i] != 0) { int x = i % Z, y = i / Z; for (int a = -2; a <= 2; a++) for (int d = -2; d <= 2; d++) if (g(x + a, y + d) != 9) near[(y + d) * Z + x + a] = true; }
        List<double[]> L = new ArrayList<>(); for (int i = 0; i < Z * Z; i++) { if (b[i] != 0 || !near[i]) continue; double v = 0; for (int w : at[i]) { int A = cnt[c][w], B = cnt[o][w]; if (B == 0) v += (SC[A + 1] - SC[A]) * 1.1; if (A == 0) v += SC[B + 1] - SC[B]; } L.add(new double[]{v, i}); }
        L.sort((p, q) -> Double.compare(q[0], p[0])); int[] R = new int[k]; int n = 0; for (double[] v : L) { if (n >= k) break; int i = (int) v[1]; if (ban && double3(i, c)) continue; R[n++] = i; } return java.util.Arrays.copyOf(R, n); }
    double ev(int c) { return tot[c] * 1.25 - tot[3 - c] * 1.05; }
    double search(int c, int d, double a, double z, int p) { if ((++nodes & 255) == 0 && System.currentTimeMillis() > end) stop = true; if (stop) return 0; int o = 3 - c; if (four[c] > 0) return 1e7 - p; if (ns >= Z * Z) return 0;
        int[] L; if (four[o] > 0) { TreeSet<Integer> G = gap(o); if (G.size() > 1) return -1e7 + p + 1; int i = G.first(); if (ban && double3(i, c)) return -1e7 + p + 1; if (p > 22) return ev(c); L = new int[]{i}; d++; } else { if (d <= 0) return ev(c); L = cand(c, d > 3 ? 9 : 7); }
        int h = 0; double a0 = a; long ky = key ^ (c == 1 ? 0x9E3779B97F4A7C15L : 0);
        if (useTT) { h = (int) (ky >>> 40) & (TB - 1); if (tk[h] == ky) {
            if (td[h] >= d && Math.abs(tv[h]) < 9e6) { double v = tv[h]; if (tf[h] == 0 || (tf[h] == 1 && v >= z) || (tf[h] == 2 && v <= a)) return v; }
            for (int k = 1; k < L.length; k++) if (L[k] == tm[h]) { int t = L[k]; System.arraycopy(L, 0, L, 1, k); L[0] = t; break; } } }
        int bm = -1;
        double best = -1e9; for (int i : L) { put(i, c, 1); double v = -search(o, d - 1, -z, -a, p + 1); put(i, c, -1); if (stop) return 0; if (v > best) { best = v; bm = i; } if (v > a) a = v; if (a >= z) break; }
        if (useTT && bm >= 0) { tk[h] = ky; tv[h] = best; td[h] = (byte) Math.max(0, d); tf[h] = (byte) (best >= z ? 1 : best <= a0 ? 2 : 0); tm[h] = (short) bm; }
        return best == -1e9 ? 0 : best; }

    // ───── VCF: 4를 계속 만들어(상대는 막을 수밖에 없음) 끝내기 ─────
    private final java.util.HashSet<Long> seenVcf = new java.util.HashSet<>(); private int vn; private long vend;
    /** c가 연속 4로 이기는 첫 수. 없으면 -1 */
    int vcf(int c, int depth, long ms) { seenVcf.clear(); vn = 0; vend = System.currentTimeMillis() + ms; return vcf1(c, depth); }
    private int vcf1(int c, int d) {
        int o = 3 - c; if (four[c] > 0) return gap(c).first(); if (d <= 0 || ((++vn & 63) == 0 && System.currentTimeMillis() > vend)) return -1;
        int must = -1; if (four[o] > 0) { TreeSet<Integer> G = gap(o); if (G.size() > 1) return -1; must = G.first(); }
        if (!seenVcf.add(key)) return -1;
        TreeSet<Integer> S = new TreeSet<>(); for (int w = 0; w < win.length; w++) if (cnt[c][w] == 3 && cnt[o][w] == 0) for (int i : win[w]) if (b[i] == 0) S.add(i);
        if (must >= 0) { if (!S.contains(must)) return -1; S.clear(); S.add(must); }
        for (int i : S) { if (ban && double3(i, c)) continue; put(i, c, 1); int r = -1;
            if (four[c] > 0) { TreeSet<Integer> G = gap(c); if (four[o] == 0) { if (G.size() > 1) r = i; else { int j = G.first(); if (ban && double3(j, o)) r = i; else { put(j, o, 1); if (vcf1(c, d - 1) >= 0) r = i; put(j, o, -1); } } } }
            put(i, c, -1); if (r >= 0) return r; }
        return -1; }

    /** bd: 0 빈칸 1 흑 2 백, t: 둘 차례 색, level 0~2. 둘 곳 없으면 -1 */
    public int think(byte[] bd, int t, int level, boolean ban) { return think(bd, t, level, ban, new int[]{200, 600, 4000}[level]); }
    public int think(byte[] bd, int t, int level, boolean ban, int ms) { this.ban = ban; b = new int[Z * Z]; cnt = new int[3][win.length]; tot = new long[3]; four = new int[3]; ns = 0; key = 0; stop = false; nodes = 0; useTT = level == 2; java.util.Arrays.fill(tk, 0);
        for (int i = 0; i < Z * Z; i++) if (bd[i] != 0) put(i, bd[i], 1); if (ns == 0) return Z * Z / 2; if (ns >= Z * Z) return -1; if (ns == 1 && bd[Z * Z / 2] != 0) return Z * Z / 2 - Z - 1;
        long t0 = System.currentTimeMillis(); end = t0 + ms; int MD = new int[]{1, 4, 16}[level], o = 3 - t;
        List<Integer> L = new ArrayList<>(); if (four[t] > 0) { winRate = 1; return gap(t).first(); }
        if (level == 2) { int v = vcf(t, 14, ms / 5); if (v >= 0) { winRate = 1; return v; } }
        if (four[o] > 0) for (int i : gap(o)) if (!ban || !double3(i, t)) L.add(i); if (L.isEmpty()) for (int i : cand(t, level > 0 ? 14 : 8)) L.add(i); if (L.isEmpty()) for (int i = 0; i < Z * Z; i++) if (b[i] == 0) { L.add(i); break; }
        // 두고 나서 상대가 연속 4로 끝낼 수 있는 자리는 뺌
        if (level == 2 && L.size() > 1 && ns > 5) { put(L.get(0), t, 1); boolean dan = vcf(o, 10, ms / 20) >= 0; put(L.get(0), t, -1);
            if (dan) { List<Integer> ok = new ArrayList<>(), M = new ArrayList<>(); for (int i : cand(t, 30)) M.add(i);
                for (int i : M) { if (System.currentTimeMillis() - t0 > ms * .45) break; put(i, t, 1); boolean lose = vcf(o, 10, ms / 60) >= 0; put(i, t, -1); if (!lose) ok.add(i); }
                if (!ok.isEmpty()) L = new ArrayList<>(ok.subList(0, Math.min(14, ok.size()))); } }
        int best = L.get(0); double bv = 0;
        for (int d = 1; d <= MD && !stop; d++) { double a = -1e9; int cur = -1; List<double[]> S = new ArrayList<>();
            for (int i : L) { put(i, t, 1); double v = -search(o, d - 1, -1e9, -a + (level > 0 ? 0 : 400), 1); put(i, t, -1); if (stop) break; if (level == 0) v += (Math.random() - .5) * 350; S.add(new double[]{v, i}); if (v > a) { a = v; cur = i; } }
            if (cur >= 0 && (!stop || S.size() > 1)) { best = cur; bv = a; } if (!stop) { S.sort((p, q) -> Double.compare(q[0], p[0])); L.clear(); for (double[] s : S) L.add((int) s[1]); } lastDepth = d; if (Math.abs(bv) > 9e6 || L.size() < 2) break; }
        winRate = 1 / (1 + Math.exp(-bv / 900)); return best; }
    public int lastDepth;
}
