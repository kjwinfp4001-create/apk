package com.example.fishmacro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** U버전(새 낚시 화면): 떡밥 사진 인식 + 가짜 화면으로 매크로 돌리기 */
class UVersionTest {
    private fun png(name: String, scale: Int): Triple<IntArray, Int, Int> {
        val (src, sw, sh) = javaClass.classLoader!!.getResourceAsStream(name.replace(".png", ".rgb.gz"))!!.use { loadRgb(java.util.zip.GZIPInputStream(it)) }
        val w = sw / scale; val h = sh / scale
        return Triple(IntArray(w * h) { src[((it / w) * scale) * sw + (it % w) * scale] }, w, h)
    }

    @Test fun photoBar() {
        for (sc in 1..3) {
            val (px, w, h) = png("u_bar.png", sc)
            val b = UDetector.detect(px, w, h)
            assertNotNull("1/$sc 바 못 찾음", b); b!!
            println("U 사진 1/$sc: 물고기=${b.fishX * sc} 작은 칸=${b.pillL * sc}..${b.pillR * sc}")
            assertEquals(1085 - 540.0, b.fishX * sc.toDouble(), 15.0)
            assertEquals(884 - 540.0, b.pillL * sc.toDouble(), 10.0)
            assertEquals(1300 - 540.0, b.pillR * sc.toDouble(), 10.0)
        }
    }

    @Test fun photoGauge() {
        for (sc in 1..2) {
            val (px, w, h) = png("u_gauge.png", sc)
            UDetector.forget()
            val g = UDetector.gauge(px, w, h)
            println("U 게이지 1/$sc: $g")
            assertNotNull(g); assertTrue(g!! > 0.95)
        }
    }

    @Test fun simU() {
        Detector.uMode = true
        try {
            for (seed in 1..6) {
                val game = FakeGame(seed); game.uStyle = true
                val brain = Brain(); brain.reset(0); brain.hardRescue = true
                var bad = 0
                while (game.caught < 5 && game.now < 6 * 60 * 1000L) {
                    game.advance(33)
                    val b = Detector.detect(game.barFrame(), game.barW, game.barH)
                    if (game.phase == FakeGame.P.FIGHT && b == null) bad++
                    brain.step(game.now, b, Detector.gauge(game.gaugeFrame(), game.gW, game.gH), game)
                }
                println("U 시뮬 seed=$seed 잡음=${game.caught} 놓침=${game.lost} 인식실패=$bad 파워=${game.powers.joinToString(",") { "%.2f".format(it) }}")
                assertEquals(5, game.caught)
                assertTrue("인식 실패 $bad", bad <= 5)
                assertTrue("놓침 ${game.lost}", game.lost <= 12)
                assertTrue(game.powers.drop(2).average() > 0.9)
            }
        } finally { Detector.uMode = false }
    }
}
