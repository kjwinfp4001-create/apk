package com.example.fishmacro

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/** 실제 플레이 영상에서 뽑은 바 화면으로 인식 검사. 파일명: bar_시간_물고기_왼쪽_오른쪽.png */
class VideoFrameTest {
    @Test fun realFrames() {
        val dir = File(javaClass.classLoader!!.getResource("bar_125_285_162_355.png")!!.toURI()).parentFile
        val files = dir.listFiles { f -> f.name.startsWith("bar_") }!!.sortedBy { it.name }
        assertTrue(files.size >= 5)
        for (f in files) {
            val (_, _, ef, el, er) = f.nameWithoutExtension.split("_").let { listOf("", it[1], it[2], it[3], it[4]) }
            val img = ImageIO.read(f)
            val w = img.width; val h = img.height
            val px = IntArray(w * h) { img.getRGB(it % w, it / w) and 0xFFFFFF }
            val b = Detector.detect(px, w, h)
            println("${f.name} → $b")
            assertNotNull("인식 실패: ${f.name}", b)
            assertTrue("물고기 위치 틀림: ${f.name} $b", kotlin.math.abs(b!!.fishX - ef.toInt()) <= 6)
            assertTrue("작은 바 왼쪽 틀림: ${f.name} $b", kotlin.math.abs(b.pillL - el.toInt()) <= 8)
            assertTrue("작은 바 오른쪽 틀림: ${f.name} $b", kotlin.math.abs(b.pillR - er.toInt()) <= 8)
        }
    }
}

/** 실제 영상의 파워 게이지 7장(순서대로 0.2초 간격): 채워진 높이 순서가 맞는지 */
class VideoGaugeTest {
    @Test fun realGauge() {
        val v = (0..6).map { k ->
            val img = ImageIO.read(javaClass.classLoader!!.getResource("gauge_$k.png"))
            val w = img.width; val h = img.height
            val px = IntArray(w * h) { img.getRGB(it % w, it / w) and 0xFFFFFF }
            Detector.gauge(px, w, h) ?: -1.0
        }
        println("게이지: " + v.joinToString { "%.2f".format(it) })
        assertTrue(v[3] > v[2] && v[2] > v[1] && v[1] > v[0])
        assertTrue(v[2] > v[4] && v[4] > v[6] && v[6] > v[5] && v[5] > v[0])
        assertTrue(v[3] > 0.7)
    }
}
