package com.example.fishmacro

import org.junit.Assert.assertTrue
import org.junit.Test

/** 전설 이상 기준 사진(작은 칸 / 큰 칸 ≈ 35%)이 "낚음"으로 판단되는지 */
class LegendTest {
    @Test fun legendPhoto() {
        val (px, w, h) = javaClass.classLoader!!.getResourceAsStream("legend_35.rgb")!!.use { loadRgb(it) }
        Detector.forgetBand()
        val b = Detector.detect(px, w, h)
        println("전설 사진: $b 비율 ${b?.let { it.pillW.toDouble() / it.trackW }}")
        assertTrue("인식 안 됨", b != null && b.trackW > 0)
        val r = b!!.pillW.toDouble() / b.trackW
        assertTrue("비율이 이상함: $r", r in 0.30..0.37)
    }
}
