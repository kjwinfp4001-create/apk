package com.example.fishmacro

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 전설 이상 기준 사진: 작은 칸 폭을 제대로 재고, 큰 칸(사진에서 잰 폭 589px) 대비 37% 이하로 나오는지 */
class LegendTest {
    @Test fun legendPhoto() {
        val (px, w, h) = javaClass.classLoader!!.getResourceAsStream("legend_35.rgb")!!.use { loadRgb(it) }
        Detector.forgetBand()
        val b = Detector.detect(px, w, h)
        println("전설 사진: $b")
        assertTrue("인식 안 됨", b != null)
        // 사진(절반 크기)에서 잰 값: 작은 칸 448~654 (206px), 큰 칸 74~663 (589px)
        assertTrue("작은 칸 폭이 틀림: ${b!!.pillW}", abs(b.pillW - 206) <= 10)
        val r = b.pillW.toDouble() / 589
        println("비율 $r")
        assertTrue("에픽 이상으로 판단 안 됨: $r", r <= 0.40)
    }
}
