package com.example.autoboard;

import java.util.ArrayList;
import java.util.List;

/** 기록·배우기에 쓰는 계산 (안드로이드 없이 시험 가능) */
public class Learn {
    /** 두 판을 비교해서 white 쪽이 둔 수를 알아냄. 모르면 null */
    public static String chessMove(String a, String b, boolean white) {
        List<Integer> f = new ArrayList<>(), t = new ArrayList<>();
        for (int i = 0; i < 64; i++) { char x = a.charAt(i), y = b.charAt(i); if (x == y) continue;
            if (x != '.' && Character.isUpperCase(x) == white) f.add(i); if (y != '.' && Character.isUpperCase(y) == white) t.add(i); }
        // 다른 쪽 기물은 잡힌 것(도착 칸·앙파상 칸) 말고는 그대로여야 함
        for (int i = 0; i < 64; i++) { char x = a.charAt(i), y = b.charAt(i); if (x == y) continue;
            if (y != '.' && Character.isUpperCase(y) != white) return null;
            if (x != '.' && Character.isUpperCase(x) != white && !t.contains(i) && !(t.size() == 1 && f.size() == 1 && Character.toLowerCase(x) == 'p' && Character.toLowerCase(a.charAt(f.get(0))) == 'p' && i == ((f.get(0) & 56) | (t.get(0) & 7)))) return null; }
        int k = white ? 60 : 4; char K = white ? 'K' : 'k';
        if (a.charAt(k) == K && b.charAt(k) != K && f.size() == 2) { if (b.charAt(k + 2) == K && f.contains(k + 3)) return Track.nm(k) + Track.nm(k + 2); if (b.charAt(k - 2) == K && f.contains(k - 4)) return Track.nm(k) + Track.nm(k - 2); }
        if (f.size() != 1 || t.size() != 1) return null;
        char p = Character.toLowerCase(a.charAt(f.get(0))), q = Character.toLowerCase(b.charAt(t.get(0))); String m = Track.nm(f.get(0)) + Track.nm(t.get(0));
        if (p == q) return m; int row = t.get(0) >> 3; return p == 'p' && (row == 0 || row == 7) ? m + q : null;
    }
    /** 새로 생긴 c 돌 하나. 없으면 -1, 여러 개면 -2 */
    public static int stoneMove(String a, String b, char c) { int r = -1; for (int i = 0; i < b.length(); i++) if (b.charAt(i) == c && a.charAt(i) != c) { if (r >= 0) return -2; r = i; } return r; }

    /** game 0 체스 1 바둑 2 오목. m을 둔 뒤 판. side 1/2 (체스는 1 백, 바둑·오목은 1 흑) */
    public static String play(int game, int n, String b, String m, int side) {
        if (m.equals("pass") || m.equals("?")) return b;
        if (game == 0) return new String(Track.apply(b.toCharArray(), m));
        int i = Integer.parseInt(m); if (game == 1) return Track.goPlay(b, n, i, (char) ('0' + side)); StringBuilder o = new StringBuilder(b); o.setCharAt(i, (char) ('0' + side)); return o.toString();
    }

    // ───── 돌리거나 뒤집어도 같은 모양 (바둑·오목 8가지) ─────
    static int map(int i, int n, int t) { int x = i % n, y = i / n; if ((t & 1) != 0) x = n - 1 - x; if ((t & 2) != 0) y = n - 1 - y; if ((t & 4) != 0) { int z = x; x = y; y = z; } return y * n + x; }
    static String turn(String b, int n, int t) { char[] o = new char[n * n]; for (int i = 0; i < n * n; i++) o[map(i, n, t)] = b.charAt(i); return new String(o); }
    /** 가장 앞서는 모양이 되는 방향 */
    public static int dir(String b, int n) { int r = 0; String s = null; for (int t = 0; t < 8; t++) { String x = turn(b, n, t); if (s == null || x.compareTo(s) < 0) { s = x; r = t; } } return r; }
    public static String key(int game, int n, String b, int side, String castle) { return game + "|" + side + "|" + (game == 0 ? b + castle : pack(turn(b, n, dir(b, n)))); }
    static String pack(String s) { StringBuilder o = new StringBuilder(); for (int i = 0; i < s.length(); ) { int j = i; while (j < s.length() && s.charAt(j) == s.charAt(i)) j++; o.append((char) (s.charAt(i) + ('a' - '0'))); if (j - i > 1) o.append(j - i); i = j; } return o.toString(); }
    public static int toKey(String b, int n, int i) { return map(i, n, dir(b, n)); }
    public static int fromKey(String b, int n, int k) { int t = dir(b, n); for (int i = 0; i < n * n; i++) if (map(i, n, t) == k) return i; return -1; }

    static final String[] KO = {"킹", "퀸", "룩", "비숍", "나이트", "폰"};
    /** 사람이 읽는 이름 */
    public static String name(int game, int n, String b, String m) {
        if (m == null || m.equals("?")) return "못 본 수"; if (m.equals("pass")) return "통과";
        if (game == 0) { int k = "kqrbnp".indexOf(Character.toLowerCase(b.charAt(Track.sq(m)))); return (k < 0 ? "" : KO[k] + " ") + m.substring(0, 2) + " → " + m.substring(2, 4) + (m.length() > 4 ? " (" + KO["kqrbnp".indexOf(m.charAt(4))] + ")" : ""); }
        int i = Integer.parseInt(m); return game == 1 ? "ABCDEFGHJKLMNOPQRST".charAt(i % n) + "" + (n - i / n) : (i % n + 1) + "열 " + (i / n + 1) + "줄";
    }
}
