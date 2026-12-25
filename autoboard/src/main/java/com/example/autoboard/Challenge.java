package com.example.autoboard;

import java.util.HashSet;
import java.util.Set;

/** 체스 챌린지 규칙. 엔진(native/stockfish-challenge.patch)과 같은 규칙이어야 함. 칸 0=a8 … 63=h1 */
public class Challenge {
    public static final String[] NAMES = {"챌린지 끔", "나이트만", "폰만", "비숍만", "룩만", "퀸만", "퀸 없이", "킹 산책", "스피드런"};
    private static final String[] MOVE = {"", "n", "pnbrq", "b", "r", "q", "pnbrk", "pnbrqk", "pnbrqk"}; private static final String T = " pnbrqk";
    /** 스피드런: 세 게임 모두. 가장 적은 수로 이기기 */
    public static final int FAST = 8;
    /** 폰 승급을 같이 켤 수 있는 챌린지 */
    public static boolean plus(int ch) { return ch == 1 || (ch >= 3 && ch <= 5); }
    public static String name(int ch, boolean pawn) { return pawn && plus(ch) ? NAMES[ch].replace("만", "") + " + 폰 승급" : NAMES[ch]; }
    /** 폰만: 처음부터 있던 기물은 못 움직임. 승급한 기물만 움직임 */
    public static Set<Integer> frozen(int ch, String b, boolean white) { Set<Integer> o = new HashSet<>(); if (ch == 2) for (int i = 0; i < 64; i++) if (still(b, i, white)) o.add(i); return o; }
    private static boolean still(String b, int i, boolean white) { char c = b.charAt(i), l = Character.toLowerCase(c); return c != '.' && Character.isUpperCase(c) == white && l != 'p' && l != 'k'; }
    /** 잡힌 것 빼기 */
    public static void sync(Set<Integer> f, String b, boolean white) { f.removeIf(i -> !still(b, i, white)); }
    public static void moved(Set<Integer> f, String m) { if (f.remove(Track.sq(m))) f.add(Track.sq(m.substring(2))); }

    /** 엔진에 줄 설정 */
    public static String option(int ch, boolean pawn, boolean white, Set<Integer> f, boolean walked) {
        if (ch == 0 || (ch == 7 && walked)) return "off"; if (ch == FAST) return white ? "rush w" : "rush b"; boolean p = pawn && plus(ch); int mask = p ? 2 : 0; for (char c : MOVE[ch].toCharArray()) mask |= 1 << T.indexOf(c);
        long z = 0; for (int i : f) z |= 1L << ((7 - (i >> 3)) * 8 + (i & 7));
        return (white ? "w " : "b ") + mask + " " + (p ? T.indexOf(MOVE[ch]) : 0) + " " + (!p && ch >= 3 && ch <= 5 ? 1 : 0) + " " + Long.toHexString(z) + " " + (ch == 7 ? 1 : 0);
    }
    /** 규칙에 맞는 수인지. 아니면 예외로 셈 */
    public static boolean allowed(String b, String m, int ch, boolean pawn, boolean white, Set<Integer> f) {
        if (ch == 0 || ch >= 7) return true; boolean p = pawn && plus(ch); int from = Track.sq(m); char t = Character.toLowerCase(b.charAt(from));
        if ((MOVE[ch].indexOf(t) >= 0 || (p && t == 'p')) && !f.contains(from)) return !(p && m.length() > 4 && m.charAt(4) != MOVE[ch].charAt(0));
        if (p || ch < 3 || ch > 5 || t != 'p' || m.length() > 4) return false;
        int[][] D = Moves.K; for (int i = 0; i < 64; i++) { char c = b.charAt(i); if (Character.toLowerCase(c) != MOVE[ch].charAt(0) || Character.isUpperCase(c) != white) continue; boolean stuck = true, near = false;
            for (int k = 0; k < 8; k++) { if ((ch == 4 && k > 3) || (ch == 3 && k < 4)) continue; int x = (i & 7) + D[k][0], y = (i >> 3) + D[k][1]; if (x < 0 || y < 0 || x > 7 || y > 7) continue; char e = b.charAt(y * 8 + x); if (e == '.' || Character.isUpperCase(e) != white) stuck = false; if (y * 8 + x == from) near = true; }
            if (stuck && near) return true; }
        return false;
    }
    /** 고른 기물을 다 잃었는지. 그 뒤로는 아무거나 두지만 챌린지는 실패 */
    public static boolean lost(int ch, boolean pawn, String b, boolean white, Set<Integer> f) {
        if (ch == 0 || ch > 5) return false; for (int i = 0; i < 64; i++) { char c = b.charAt(i), t = Character.toLowerCase(c); if (c == '.' || Character.isUpperCase(c) != white || f.contains(i)) continue; if (MOVE[ch].indexOf(t) >= 0 || (t == 'p' && pawn && plus(ch))) return false; }
        return true;
    }
    /** 킹이 상대 끝 줄에 닿았는지 */
    public static boolean far(String b, boolean white) { int k = b.indexOf(white ? 'K' : 'k'); return k >= 0 && (k >> 3) == (white ? 0 : 7); }
}
