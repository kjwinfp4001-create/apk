package com.example.fishmacro

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 전설 사진: 작은 칸이 큰 칸 오른쪽 끝을 가리고 있는 화면.
 * 큰 칸 폭을 작은 칸 끝까지 합쳐서 재야 함 (사진 절반 크기: 큰 칸 약 589px, 작은 칸 약 206px → 약 35%)
 */
class LegendTest {
    @Test fun legendPhoto() {
        val (px, w, h) = javaClass.classLoader!!.getResourceAsStream("legend_35.rgb")!!.use { loadRgb(it) }
        Detector.forgetBand()
        val b = Detector.detect(px, w, h)
        println("전설 사진: $b 비율 ${b?.let { it.pillW.toDouble() / it.trackW }}")
        assertTrue("인식 안 됨", b != null)
        assertTrue("작은 칸 폭이 틀림: ${b!!.pillW}", abs(b.pillW - 206) <= 10)
        assertTrue("큰 칸 폭을 짧게 잼: ${b.trackW}", b.trackW in 560..620)
        val r = b.pillW.toDouble() / b.trackW
        assertTrue("전설인데 기준(40%)보다 크게 나옴: $r", r <= 0.38)
    }
}
