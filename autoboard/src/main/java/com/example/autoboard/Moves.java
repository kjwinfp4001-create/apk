package com.example.autoboard;

import java.util.LinkedHashSet;
import java.util.Set;

/** 한 수 뒤에 나올 수 있는 판들 (못 알아본 칸을 채울 때 씀) */
public class Moves {
    static final int[][] N = {{1, 2}, {2, 1}, {-1, 2}, {-2, 1}, {1, -2}, {2, -1}, {-1, -2}, {-2, -1}}, K = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
    /** b에서 white 쪽이 한 수 둔 판 전부 */
    public static Set<String> next(String s, boolean white) {
        Set<String> o = new LinkedHashSet<>(); char[] b = s.toCharArray();
        for (int i = 0; i < 64; i++) { char p = b[i]; if (p == '.' || Character.isUpperCase(p) != white) continue; int x = i & 7, y = i >> 3; char q = Character.toLowerCase(p);
            if (q == 'p') { int d = white ? -1 : 1, z = i + 8 * d; if (z < 0 || z > 63) continue; if (b[z] == '.') { add(o, b, i, z); if (y == (white ? 6 : 1) && b[z + 8 * d] == '.') add(o, b, i, z + 8 * d); }
                for (int e : new int[]{-1, 1}) if (x + e >= 0 && x + e < 8) { char t = b[z + e]; if (t != '.' ? Character.isUpperCase(t) != white : y == (white ? 3 : 4) && b[i + e] == (white ? 'p' : 'P')) add(o, b, i, z + e); } }
            else { int[][] D = q == 'n' ? N : K; for (int k = 0; k < 8; k++) { if ((q == 'r' && k > 3) || (q == 'b' && k < 4)) continue; int X = x + D[k][0], Y = y + D[k][1];
                    while (X >= 0 && Y >= 0 && X < 8 && Y < 8) { char t = b[Y * 8 + X]; if (t != '.' && Character.isUpperCase(t) == white) break; add(o, b, i, Y * 8 + X); if (t != '.' || q == 'n' || q == 'k') break; X += D[k][0]; Y += D[k][1]; } }
                if (q == 'k' && i == (white ? 60 : 4)) { char R = white ? 'R' : 'r'; if (b[i + 1] == '.' && b[i + 2] == '.' && b[i + 3] == R) add(o, b, i, i + 2); if (b[i - 1] == '.' && b[i - 2] == '.' && b[i - 3] == '.' && b[i - 4] == R) add(o, b, i, i - 2); } } }
        return o;
    }
    private static void add(Set<String> o, char[] b, int f, int t) { String m = Track.nm(f) + Track.nm(t); if (Character.toLowerCase(b[f]) == 'p' && (t < 8 || t > 55)) for (char c : "qrbn".toCharArray()) o.add(new String(Track.apply(b, m + c))); else o.add(new String(Track.apply(b, m))); }
}
