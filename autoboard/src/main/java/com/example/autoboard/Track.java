package com.example.autoboard;

/** 체스 판 모양에서 캐슬링·앙파상 권리를 따라가며 FEN을 만듦. 칸 0=a8 … 63=h1 */
public class Track {
    public static final String START = "rnbqkbnrpppppppp................................PPPPPPPPRNBQKBNR";
    private boolean K, Q, k, q; private char[] last; private String ep = "-";
    public Track(char[] b) { K = Q = k = q = true; see(b); }
    public static int sq(String s) { return (8 - (s.charAt(1) - '0')) * 8 + s.charAt(0) - 'a'; }
    public static String nm(int i) { return "" + (char) ('a' + (i & 7)) + (8 - (i >> 3)); }

    /** 멈춘 판을 볼 때마다 부름 */
    public void see(char[] b) {
        if (b[60] != 'K') K = Q = false; if (b[63] != 'R') K = false; if (b[56] != 'R') Q = false;
        if (b[4] != 'k') k = q = false; if (b[7] != 'r') k = false; if (b[0] != 'r') q = false;
        if (last != null) { ep = "-";
            for (int c = 0; c < 8; c++) {
                if (last[8 + c] == 'p' && b[8 + c] == '.' && last[24 + c] == '.' && b[24 + c] == 'p' && b[16 + c] == '.' && ((c > 0 && b[23 + c] == 'P') || (c < 7 && b[25 + c] == 'P'))) ep = nm(16 + c);
                if (last[48 + c] == 'P' && b[48 + c] == '.' && last[32 + c] == '.' && b[32 + c] == 'P' && b[40 + c] == '.' && ((c > 0 && b[31 + c] == 'p') || (c < 7 && b[33 + c] == 'p'))) ep = nm(40 + c); } }
        last = b.clone();
    }
    public String fen(boolean white) {
        StringBuilder o = new StringBuilder(); for (int r = 0; r < 8; r++) { int n = 0; for (int c = 0; c < 8; c++) { char p = last[r * 8 + c]; if (p == '.') n++; else { if (n > 0) o.append(n); n = 0; o.append(p); } } if (n > 0) o.append(n); if (r < 7) o.append('/'); }
        String c = (K ? "K" : "") + (Q ? "Q" : "") + (k ? "k" : "") + (q ? "q" : "");
        boolean ok = !ep.equals("-") && (ep.charAt(1) == '6') == white;
        return o + (white ? " w " : " b ") + (c.isEmpty() ? "-" : c) + " " + (ok ? ep : "-") + " 0 1";
    }
    /** 수를 둔 뒤 모양 */
    public static char[] apply(char[] b, String m) {
        char[] o = b.clone(); int f = sq(m), t = sq(m.substring(2)); char p = o[f];
        if (Character.toLowerCase(p) == 'p' && (f & 7) != (t & 7) && o[t] == '.') o[(f & 56) | (t & 7)] = '.';
        if (Character.toLowerCase(p) == 'k' && Math.abs(f - t) == 2) { int r = t > f ? f + 3 : f - 4; o[(f + t) / 2] = o[r]; o[r] = '.'; }
        o[f] = '.'; o[t] = m.length() > 4 ? (Character.isUpperCase(p) ? Character.toUpperCase(m.charAt(4)) : m.charAt(4)) : p; return o;
    }
    /** 체스에서 한 수로 바뀔 수 있는 만큼만 바뀌었는지 (애니메이션 중간 거르기) */
    public static int diff(char[] a, char[] b) { int n = 0; for (int i = 0; i < 64; i++) if (a[i] != b[i]) n++; return n; }
    /** 바둑: i에 c('1' 흑,'2' 백)를 두고 따낸 돌을 뺀 모양 */
    public static String goPlay(String b, int n, int i, char c) {
        StringBuilder o = new StringBuilder(b); o.setCharAt(i, c); int[][] D = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] d : D) { int x = i % n + d[0], y = i / n + d[1]; if (x < 0 || y < 0 || x >= n || y >= n) continue; int s = y * n + x; char e = o.charAt(s); if (e == '0' || e == c) continue;
            java.util.ArrayList<Integer> g = new java.util.ArrayList<>(); g.add(s); boolean[] v = new boolean[n * n]; v[s] = true; boolean lib = false;
            for (int k = 0; k < g.size() && !lib; k++) for (int[] f : D) { int X = g.get(k) % n + f[0], Y = g.get(k) / n + f[1]; if (X < 0 || Y < 0 || X >= n || Y >= n) continue; int q = Y * n + X; if (o.charAt(q) == '0') lib = true; else if (o.charAt(q) == e && !v[q]) { v[q] = true; g.add(q); } }
            if (!lib) for (int k : g) o.setCharAt(k, '0'); }
        return o.toString();
    }
    /** 오목: 다섯이 완성된 돌 색 ('0'이면 없음) */
    public static char five(String b, int n) {
        for (int i = 0; i < n * n; i++) { char c = b.charAt(i); if (c == '0') continue;
            for (int[] d : new int[][]{{1, 0}, {0, 1}, {1, 1}, {-1, 1}}) { int k = 1; while (k < 5) { int x = i % n + d[0] * k, y = i / n + d[1] * k; if (x < 0 || x >= n || y >= n || b.charAt(y * n + x) != c) break; k++; } if (k == 5) return c; } }
        return '0';
    }
}
