package com.example.autoboard;

import static org.junit.Assert.*;
import org.junit.Test;

public class LogicTest {
    @Test public void 앙파상과_캐슬링() {
        char[] b = Track.START.toCharArray(); Track t = new Track(b);
        assertEquals("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1", t.fen(true));
        for (String s : new String[]{"e2e4", "a7a6", "e4e5", "d7d5"}) { b = Track.apply(b, s); t.see(b); }
        assertEquals("rnbqkbnr/1pp1pppp/p7/3pP3/8/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 1", t.fen(true));
        for (String s : new String[]{"e5d6", "a6a5", "g1f3", "a5a4", "f1e2", "a4a3", "e1g1"}) { b = Track.apply(b, s); t.see(b); }
        assertEquals("rnbqkbnr/1pp1pppp/3P4/8/8/p4N2/PPPPBPPP/RNBQ1RK1 b kq - 0 1", t.fen(false));
    }
    @Test public void 오목_넷이면_완성() {
        byte[] b = new byte[225]; for (int x = 7; x < 11; x++) b[7 * 15 + x] = 1; b[7 * 15 + 6] = 2; b[0] = b[14] = b[210] = 2;
        assertEquals(7 * 15 + 11, new Omok(15).think(b, 1, 2, true)); assertEquals(7 * 15 + 11, new Omok(15).think(b, 2, 1, true));
    }
    @Test public void 바둑_따내기와_오목_끝() {
        StringBuilder b = new StringBuilder("0".repeat(81)); b.setCharAt(0, '2'); b.setCharAt(1, '1'); String r = Track.goPlay(b.toString(), 9, 9, '1');
        assertEquals('0', r.charAt(0)); assertEquals('1', r.charAt(9));
        StringBuilder o = new StringBuilder("0".repeat(225)); for (int k = 0; k < 4; k++) o.setCharAt(4 + k * 14, '2'); assertEquals('0', Track.five(o.toString(), 15)); o.setCharAt(4 + 4 * 14, '2'); assertEquals('2', Track.five(o.toString(), 15));
    }
    @Test public void 상대_수_알아내기() {
        String a = Track.START; for (String m : new String[]{"e2e4", "g8f6", "e4e5", "d7d5"}) { String b = new String(Track.apply(a.toCharArray(), m)); assertEquals(m, Learn.chessMove(a, b, Character.isUpperCase(a.charAt(Track.sq(m))))); a = b; }
        String e = new String(Track.apply(a.toCharArray(), "e5d6")); assertEquals("e5d6", Learn.chessMove(a, e, true));                  // 앙파상
        String k = "r...k..r........................................R...K..R"; k = "r...k..r" + ".".repeat(48) + "R...K..R";
        for (String m : new String[]{"e1g1", "e1c1"}) assertEquals(m, Learn.chessMove(k, new String(Track.apply(k.toCharArray(), m)), true));
        for (String m : new String[]{"e8g8", "e8c8"}) assertEquals(m, Learn.chessMove(k, new String(Track.apply(k.toCharArray(), m)), false));
        String p = ".n......P" + ".".repeat(55); assertEquals("a7b8n", Learn.chessMove(p, new String(Track.apply(p.toCharArray(), "a7b8n")), true));
        assertNull(Learn.chessMove(Track.START, a, true));
    }
    @Test public void 돌려도_같은_모양() {
        java.util.Random r = new java.util.Random(5);
        for (int z = 0; z < 50; z++) { int n = 9; StringBuilder s = new StringBuilder(); for (int i = 0; i < 81; i++) s.append(r.nextInt(5) == 0 ? "12".charAt(r.nextInt(2)) : '0'); String b = s.toString(); int m = r.nextInt(81), k = Learn.toKey(b, n, m);
            assertEquals(m, Learn.fromKey(b, n, k));
            for (int t = 0; t < 8; t++) { String c = Learn.turn(b, n, t); assertEquals(Learn.key(1, n, b, 1, "9"), Learn.key(1, n, c, 1, "9")); int x = Learn.fromKey(c, n, k); assertEquals(k, Learn.toKey(c, n, x)); } }
    }
    @Test public void 바둑판_읽기() {
        int w = 800, n = 9, s = 80; int[] px = new int[w * w]; java.util.Arrays.fill(px, 0xFFDCB35C);
        for (int i = 0; i < n; i++) for (int k = 80; k <= 720; k++) for (int d = -1; d <= 1; d++) { px[(80 + i * s + d) * w + k] = 0xFF000000; px[k * w + 80 + i * s + d] = 0xFF000000; }
        byte[] want = new byte[81]; want[20] = 1; want[40] = 2; want[80] = 1; want[0] = 2;
        for (int i = 0; i < 81; i++) if (want[i] > 0) for (int y = -37; y <= 37; y++) for (int x = -37; x <= 37; x++) if (x * x + y * y < 37 * 37) px[(80 + i / 9 * s + y) * w + 80 + i % 9 * s + x] = want[i] == 1 ? 0xFF111111 : 0xFFF5F5F5;
        Vision v = new Vision(px, w, w); float[] r = v.snap(new float[]{95, 62, 735, 700}, 9, false);
        assertEquals(80, r[0], 3); assertEquals(720, r[3], 3); assertArrayEquals(want, v.stones(r, 9));
    }
}
