package com.example.fishmacro

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 테스트용 이미지 (.rgb = 가로·세로 4바이트씩 + RGB 바이트) */
fun loadRgb(stream: java.io.InputStream): Triple<IntArray, Int, Int> {
    val d = java.io.DataInputStream(stream.buffered())
    val w = d.readInt(); val h = d.readInt()
    val b = ByteArray(w * h * 3); d.readFully(b)
    val px = IntArray(w * h) { i -> ((b[i * 3].toInt() and 255) shl 16) or ((b[i * 3 + 1].toInt() and 255) shl 8) or (b[i * 3 + 2].toInt() and 255) }
    return Triple(px, w, h)
}

/** 실제 플레이 영상에서 뽑은 바 화면으로 인식 검사. 파일명: bar_시간_물고기_왼쪽_오른쪽.png */
class VideoFrameTest {
    @Test fun realFrames() {
        val dir = File(javaClass.classLoader!!.getResource("bar_125_285_162_355.rgb")!!.toURI()).parentFile
        val files = dir.listFiles { f -> f.name.startsWith("bar_") }!!.sortedBy { it.name }
        assertTrue(files.size >= 5)
        for (f in files) {
            val (_, _, ef, el, er) = f.nameWithoutExtension.split("_").let { listOf("", it[1], it[2], it[3], it[4]) }
            val (px, w, h) = f.inputStream().use { loadRgb(it) }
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
            val (px, w, h) = javaClass.classLoader!!.getResourceAsStream("gauge_$k.rgb")!!.use { loadRgb(it) }
            Detector.gauge(px, w, h) ?: -1.0
        }
        println("게이지: " + v.joinToString { "%.2f".format(it) })
        assertTrue(v[3] > v[2] && v[2] > v[1] && v[1] > v[0])
        assertTrue(v[2] > v[4] && v[4] > v[6] && v[6] > v[5] && v[5] > v[0])
        assertTrue(v[3] > 0.7)
    }
}
