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

/** 해상도 줄이기 (면적 평균) */
fun downscale(px: IntArray, w: Int, h: Int, f: Double): Triple<IntArray, Int, Int> {
    val nw = (w * f).toInt(); val nh = (h * f).toInt()
    val out = IntArray(nw * nh)
    for (y in 0 until nh) for (x in 0 until nw) {
        val sx0 = (x / f).toInt(); val sx1 = maxOf(sx0 + 1, ((x + 1) / f).toInt())
        val sy0 = (y / f).toInt(); val sy1 = maxOf(sy0 + 1, ((y + 1) / f).toInt())
        var r = 0; var g = 0; var b = 0; var n = 0
        for (yy in sy0 until minOf(sy1, h)) for (xx in sx0 until minOf(sx1, w)) {
            val p = px[yy * w + xx]; r += (p shr 16) and 255; g += (p shr 8) and 255; b += p and 255; n++
        }
        out[y * nw + x] = ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
    }
    return Triple(out, nw, nh)
}

/** 실제 플레이 영상에서 뽑은 바 화면으로 인식 검사. 파일명: bar_시간_물고기_왼쪽_오른쪽.png */
class VideoFrameTest {
    @Test fun realFrames() {
        val dir = File(javaClass.classLoader!!.getResource("bar_125_285_162_355.rgb")!!.toURI()).parentFile
        val files = dir.listFiles { f -> f.name.startsWith("bar_") }!!.sortedBy { it.name }
        assertTrue(files.size >= 5)
        for (f in files) {
            val (_, _, ef, el, er) = f.nameWithoutExtension.split("_").let { listOf("", it[1], it[2], it[3], it[4]) }
            val (px0, w0, h0) = f.inputStream().use { loadRgb(it) }
            // 원래 크기, 3/4, 절반(폰에서 절반 해상도로 캡처하는 경우)
            for (sc in listOf(1.0, 0.75, 0.5)) {
                val (px, w, h) = if (sc == 1.0) Triple(px0, w0, h0) else downscale(px0, w0, h0, sc)
                val b = Detector.detect(px, w, h)
                println("${f.name} x$sc → $b")
                assertNotNull("인식 실패: ${f.name} x$sc", b)
                val tol = 8 * sc + 2
                assertTrue("물고기 위치 틀림: ${f.name} x$sc $b", kotlin.math.abs(b!!.fishX - ef.toInt() * sc) <= tol)
                assertTrue("작은 바 왼쪽 틀림: ${f.name} x$sc $b", kotlin.math.abs(b.pillL - el.toInt() * sc) <= tol)
                assertTrue("작은 바 오른쪽 틀림: ${f.name} x$sc $b", kotlin.math.abs(b.pillR - er.toInt() * sc) <= tol)
            }
        }
    }
}

/** 실제 영상의 파워 게이지 7장(순서대로 0.2초 간격): 채워진 높이 순서가 맞는지 */
class VideoGaugeTest {
    @Test fun realGauge() { for (sc in listOf(1.0, 0.75, 0.5)) check(sc) }

    private fun check(sc: Double) {
        val v = (0..6).map { k ->
            val (px0, w0, h0) = javaClass.classLoader!!.getResourceAsStream("gauge_$k.rgb")!!.use { loadRgb(it) }
            val (px, w, h) = if (sc == 1.0) Triple(px0, w0, h0) else downscale(px0, w0, h0, sc)
            Detector.gauge(px, w, h) ?: -1.0
        }
        println("게이지 x$sc: " + v.joinToString { "%.2f".format(it) })
        for (k in 1..6) assertTrue("게이지 못 찾음 x$sc #$k", v[k] >= 0)
        assertTrue(v[3] > v[2] && v[2] > v[1] && v[1] > v[0])
        assertTrue(v[2] > v[4] && v[4] > v[6] && v[6] > v[5] && v[5] > v[0])
        assertTrue(v[3] > 0.7)
    }
}

/** 사용자 폰 스크린샷: 게이지 범위를 넓게 잡은 경우(40%쯤 찬 게이지)와 바가 없는 바 범위 */
class ScreenshotTest {
    private fun load(n: String) = javaClass.classLoader!!.getResourceAsStream(n)!!.use { loadRgb(it) }
    @Test fun wideGaugeRange() {
        val (px0, w0, h0) = load("shot_gauge.rgb")
        for (sc in listOf(1.0, 0.5)) {
            val (px, w, h) = if (sc == 1.0) Triple(px0, w0, h0) else downscale(px0, w0, h0, sc)
            val v = Detector.gauge(px, w, h)
            println("스크린샷 게이지 x$sc → $v")
            assertNotNull("넓은 범위에서 게이지 못 찾음 x$sc", v)
            assertTrue("게이지 값 이상 x$sc: $v", v!! in 0.25..0.5)
        }
    }
    /** 뒤 바닥이 밝아서 큰 바 안쪽이 회색, 작은 바는 왼쪽 끝, 물고기 선은 멀리 오른쪽 */
    @Test fun lightBackgroundEdge() {
        val (px0, w0, h0) = load("shot_edge.rgb")
        for (sc in listOf(1.0, 0.5)) {
            val (px, w, h) = if (sc == 1.0) Triple(px0, w0, h0) else downscale(px0, w0, h0, sc)
            val b = Detector.detect(px, w, h)
            println("스크린샷 끝쪽 x$sc → $b")
            assertNotNull("밝은 배경에서 바 못 찾음 x$sc", b)
            val tol = 12 * sc + 2
            assertTrue("물고기 위치 틀림 x$sc $b", kotlin.math.abs(b!!.fishX - 380 * sc) <= tol)
            assertTrue("작은 바 왼쪽 틀림 x$sc $b", b.pillL <= 15 * sc + 2)
            assertTrue("작은 바 오른쪽 틀림 x$sc $b", kotlin.math.abs(b.pillR - 212 * sc) <= tol)
        }
    }
    /** 앱이 그리는 노란 테두리(바 바깥 4px, 2px 두께)가 화면에 찍혀도 인식이 그대로인지 */
    @Test fun yellowOutlineDoesNotBreak() {
        for (name in listOf("shot_edge.rgb", "bar_368_268_176_328.rgb", "bar_440_159_233_387.rgb")) {
            val res = javaClass.classLoader!!.getResource(name) ?: continue
            val (px0, w, h) = res.openStream().use { loadRgb(it) }
            val b0 = Detector.detect(px0, w, h)
            val bd = Detector.lastBand
            assertNotNull("기준 인식 실패 $name", b0); assertNotNull(bd)
            val px = px0.copyOf()
            val yel = (255 shl 16) or (212 shl 8)
            val l = bd!!.left - 6; val r = bd.right + 6; val t = bd.top - 6; val btm = bd.bot + 6
            for (th in 0..1) {
                for (x in l..r) { if (x in 0 until w) { if (t + th in 0 until h) px[(t + th) * w + x] = yel; if (btm - th in 0 until h) px[(btm - th) * w + x] = yel } }
                for (y in t..btm) { if (y in 0 until h) { if (l + th in 0 until w) px[y * w + l + th] = yel; if (r - th in 0 until w) px[y * w + r - th] = yel } }
            }
            val b1 = Detector.detect(px, w, h)
            println("노란 테두리 $name: 전 $b0 → 후 $b1")
            assertNotNull("노란 테두리 때문에 인식 실패 $name", b1)
            assertTrue(kotlin.math.abs(b1!!.fishX - b0!!.fishX) <= 3 && kotlin.math.abs(b1.pillL - b0.pillL) <= 4 && kotlin.math.abs(b1.pillR - b0.pillR) <= 4)
        }
    }
    @Test fun noBar() {
        val (px0, w0, h0) = load("shot_nobar.rgb")
        for (sc in listOf(1.0, 0.5)) {
            val (px, w, h) = if (sc == 1.0) Triple(px0, w0, h0) else downscale(px0, w0, h0, sc)
            val b = Detector.detect(px, w, h)
            println("스크린샷 바 없음 x$sc → $b")
            assertTrue("바가 없는데 찾았다고 함 x$sc", b == null)
        }
    }
}
