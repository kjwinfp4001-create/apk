package com.example.fishmacro

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 밤: 배경·검은 테두리가 전부 비슷하게 어두워져도 작은 칸(흰색·진행도 색)으로 찾는지 */
class NightTest {
    private fun load(n: String) = javaClass.classLoader!!.getResourceAsStream(n)!!.use { loadRgb(it) }

    /** 흰색·진행도 색이 아닌 픽셀을 전부 어둡게 (mode 0: 30% 밝기, mode 1: 거의 같은 검정 = 테두리 구분 불가) */
    private fun night(px: IntArray, mode: Int) = IntArray(px.size) { i ->
        val p = px[i]
        if (Detector.cls(p) and (Detector.W or Detector.C) != 0) p
        else if (mode == 1) ((20 + (i * 7) % 9) shl 16) or ((20 + (i * 13) % 9) shl 8) or (26 + (i * 5) % 9)
        else ((((p shr 16) and 255) * 3 / 10) shl 16) or ((((p shr 8) and 255) * 3 / 10) shl 8) or ((p and 255) * 3 / 10)
    }

    @Test fun nightBars() {
        val files = listOf("bar_125_285_162_355.rgb", "bar_150_53_33_226.rgb", "bar_335_308_173_327.rgb", "bar_368_268_176_328.rgb",
            "bar_415_358_228_381.rgb", "bar_440_159_233_387.rgb", "bar_450_175_92_246.rgb", "bar_465_249_136_289.rgb", "shot_edge.rgb")
        for (mode in 0..1) for (f in files) {
            val (px, w, h) = load(f)
            Detector.forgetBand()
            val d = Detector.detect(px, w, h)!!
            Detector.forgetBand()
            val n = Detector.detect(night(px, mode), w, h)
            println("밤$mode $f 낮=$d 밤=$n")
            assertTrue("밤$mode 인식 틀림 $f: 낮=$d 밤=$n", n != null && abs(n.fishX - d.fishX) <= 3 && abs(n.pillL - d.pillL) <= 4 && abs(n.pillR - d.pillR) <= 4)
        }
    }

    @Test fun nightNoBar() {
        val (px, w, h) = load("shot_nobar.rgb")
        for (mode in 0..1) { Detector.forgetBand(); assertNull("밤$mode 바가 없는데 찾음", Detector.detect(night(px, mode), w, h)) }
    }
}
