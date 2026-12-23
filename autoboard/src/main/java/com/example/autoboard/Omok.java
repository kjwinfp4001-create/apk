package com.example.autoboard;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** 오목 AI (심해 대국의 오목 AI와 같은 방식) */
public class Omok {
    public final int Z; final int[][] win, at; static final int[] SC = {0, 1, 14, 130, 1100, 1000000};
    static final int[][] DIR = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
    int[] b; int[][] cnt; long[] tot; int[] four; int ns; boolean ban, stop; long end; int nodes;
    public double winRate = .5;

    public Omok(int size) { Z = size; List<int[]> W = new ArrayList<>(); List<List<Integer>> A = new ArrayList<>(); for (int i = 0; i < Z * Z; i++) A.add(new ArrayList<>());
        for (int y = 0; y < Z; y++) for (int x = 0; x < Z; x++) for (int[] d : DIR) { int X = x + d[0] * 4, Y = y + d[1] * 4; if (X < 0 || Y < 0 || X >= Z || Y >= Z) continue;
            int[] w = new int[5]; for (int k = 0; k < 5; k++) { w[k] = (y + d[1] * k) * Z + x + d[0] * k; A.get(w[k]).add(W.size()); } W.add(w); }
        win = W.toArray(new int[0][]); at = new int[Z * Z][]; for (int i = 0; i < Z * Z; i++) at[i] = A.get(i).stream().mapToInt(v -> v).toArray(); }

    void put(int i, int c, int s) { int[] A = cnt[c], B = cnt[3 - c];
        for (int w : at[i]) { if (B[w] == 0) { tot[c] -= SC[A[w]]; if (A[w] == 4) four[c]--; } if (A[w] == 0) { tot[3 - c] -= SC[B[w]]; if (B[w] == 4) four[3 - c]--; }
            A[w] += s; if (B[w] == 0) { tot[c] += SC[A[w]]; if (A[w] == 4) four[c]++; } if (A[w] == 0) { tot[3 - c] += SC[B[w]]; if (B[w] == 4) four[3 - c]++; } }
        b[i] = s > 0 ? c : 0; ns += s; }
    TreeSet<Integer> gap(int c) { TreeSet<Integer> S = new TreeSet<>(); for (int w = 0; w < win.length; w++) if (cnt[c][w] == 4 && cnt[3 - c][w] == 0) for (int i : win[w]) if (b[i] == 0) S.add(i); return S; }
    int g(int x, int y) { return x < 0 || y < 0 || x >= Z || y >= Z ? 9 : b[y * Z + x]; }
    public boolean five2(byte[] bd, int i) { b = new int[Z * Z]; for (int k = 0; k < b.length; k++) b[k] = bd[k]; return five(i); }
    public boolean five(int i) { int c = b[i], x = i % Z, y = i / Z; for (int[] d : DIR) { int n = 1; for (int s = -1; s <= 1; s += 2) for (int k = 1; g(x + d[0] * k * s, y + d[1] * k * s) == c; k++) n++; if (n >= 5) return true; } return false; }
    boolean open3(int i, int[] d) { int c = b[i], x = i % Z, y = i / Z;
        for (int e = -3; e <= 3; e++) { if (e == 0 || g(x + d[0] * e, y + d[1] * e) != 0) continue; int l = 0, r = 0;
            while (l - 1 == e || g(x + d[0] * (l - 1), y + d[1] * (l - 1)) == c) l--; while (r + 1 == e || g(x + d[0] * (r + 1), y + d[1] * (r + 1)) == c) r++;
            if (e < l || e > r) continue; if (r - l == 3 && g(x + d[0] * (l - 1), y + d[1] * (l - 1)) == 0 && g(x + d[0] * (r + 1), y + d[1] * (r + 1)) == 0) return true; } return false; }
    boolean double3(int i, int c) { b[i] = c; int n = 0; if (!five(i)) for (int[] d : DIR) if (open3(i, d)) n++; b[i] = 0; return n >= 2; }

    int[] cand(int c, int k) { int o = 3 - c; boolean[] near = new boolean[Z * Z]; for (int i = 0; i < Z * Z; i++) if (b[i] != 0) { int x = i % Z, y = i / Z; for (int a = -2; a <= 2; a++) for (int d = -2; d <= 2; d++) if (g(x + a, y + d) != 9) near[(y + d) * Z + x + a] = true; }
        List<double[]> L = new ArrayList<>(); for (int i = 0; i < Z * Z; i++) { if (b[i] != 0 || !near[i]) continue; double v = 0; for (int w : at[i]) { int A = cnt[c][w], B = cnt[o][w]; if (B == 0) v += (SC[A + 1] - SC[A]) * 1.1; if (A == 0) v += SC[B + 1] - SC[B]; } L.add(new double[]{v, i}); }
        L.sort((p, q) -> Double.compare(q[0], p[0])); int[] R = new int[k]; int n = 0; for (double[] v : L) { if (n >= k) break; int i = (int) v[1]; if (ban && double3(i, c)) continue; R[n++] = i; } return java.util.Arrays.copyOf(R, n); }
    double ev(int c) { return tot[c] * 1.25 - tot[3 - c] * 1.05; }
    double search(int c, int d, double a, double z, int p) { if ((++nodes & 255) == 0 && System.currentTimeMillis() > end) stop = true; if (stop) return 0; int o = 3 - c; if (four[c] > 0) return 1e7 - p; if (ns >= Z * Z) return 0;
        int[] L; if (four[o] > 0) { TreeSet<Integer> G = gap(o); if (G.size() > 1) return -1e7 + p + 1; int i = G.first(); if (ban && double3(i, c)) return -1e7 + p + 1; if (p > 22) return ev(c); L = new int[]{i}; d++; } else { if (d <= 0) return ev(c); L = cand(c, d > 3 ? 9 : 7); }
        double best = -1e9; for (int i : L) { put(i, c, 1); double v = -search(o, d - 1, -z, -a, p + 1); put(i, c, -1); if (stop) return 0; if (v > best) best = v; if (v > a) a = v; if (a >= z) break; } return best == -1e9 ? 0 : best; }

    /** bd: 0 빈칸 1 흑 2 백, t: 둘 차례 색, level 0~2. 둘 곳 없으면 -1 */
    public int think(byte[] bd, int t, int level, boolean ban) { this.ban = ban; b = new int[Z * Z]; cnt = new int[3][win.length]; tot = new long[3]; four = new int[3]; ns = 0; stop = false; nodes = 0;
        for (int i = 0; i < Z * Z; i++) if (bd[i] != 0) put(i, bd[i], 1); if (ns == 0) return Z * Z / 2; if (ns >= Z * Z) return -1;
        end = System.currentTimeMillis() + new int[]{200, 600, 1800}[level]; int MD = new int[]{1, 4, 10}[level];
        List<Integer> L = new ArrayList<>(); if (four[t] > 0) { winRate = 1; return gap(t).first(); }
        if (four[3 - t] > 0) for (int i : gap(3 - t)) if (!ban || !double3(i, t)) L.add(i); if (L.isEmpty()) for (int i : cand(t, level > 0 ? 14 : 8)) L.add(i); if (L.isEmpty()) for (int i = 0; i < Z * Z; i++) if (b[i] == 0) { L.add(i); break; }
        int best = L.get(0); double bv = 0;
        for (int d = 1; d <= MD && !stop; d++) { double a = -1e9; int cur = -1; List<double[]> S = new ArrayList<>();
            for (int i : L) { put(i, t, 1); double v = -search(3 - t, d - 1, -1e9, -a + (level > 0 ? 0 : 400), 1); put(i, t, -1); if (stop) break; if (level == 0) v += (Math.random() - .5) * 350; S.add(new double[]{v, i}); if (v > a) { a = v; cur = i; } }
            if (cur >= 0 && (!stop || S.size() > 1)) { best = cur; bv = a; } if (!stop) { S.sort((p, q) -> Double.compare(q[0], p[0])); L.clear(); for (double[] s : S) L.add((int) s[1]); } if (Math.abs(bv) > 9e6) break; }
        winRate = 1 / (1 + Math.exp(-bv / 900)); return best; }
}
