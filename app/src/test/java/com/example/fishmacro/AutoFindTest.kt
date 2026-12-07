package com.example.fishmacro

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 범위 자동 맞추기: 실제 게임 화면(절반 해상도 1170×540)으로 확인 */
class AutoFindTest {
    private fun load(n: String) = javaClass.classLoader!!.getResourceAsStream("af_$n.rgb.gz")!!.use { loadRgb(java.util.zip.GZIPInputStream(it)) }
    private fun near(b: AutoFind.Box?, l: Int, t: Int, r: Int, bo: Int, tol: Int = 15): Boolean =
        b != null && abs(b.left - l) <= tol && abs(b.top - t) <= tol && abs(b.right - r) <= tol && abs(b.bottom - bo) <= tol

    @Test fun barScreenshots() {
        // 물고기 칸이 보이는 화면들: 찾은 범위로 실제 인식도 돼야 함
        for ((n, e) in listOf("bar_a" to intArrayOf(410, 374, 758, 417), "bar_b" to intArrayOf(414, 366, 764, 438),
                "b10" to intArrayOf(409, 362, 760, 442), "b62" to intArrayOf(410, 364, 760, 439))) {
            val (px, w, h) = load(n)
            val b = AutoFind.findBar(px, w, h)
            println("물고기 칸 자동 $n → $b")
            assertTrue("물고기 칸 위치 틀림 $n: $b", near(b, e[0], e[1], e[2], e[3]))
            Detector.forgetBand()
            val d = Detector.detect(AutoFind.crop(px, w, b!!.left, b.top, b.right, b.bottom), b.right - b.left + 1, b.bottom - b.top + 1)
            assertNotNull("찾은 범위로 인식 안 됨 $n", d)
        }
    }

    @Test fun barNotThere() {
        // 던지기 힘만 있는 화면
        val (px, w, h) = load("gauge_still")
        assertNull("물고기 칸이 없는데 찾음", AutoFind.findBar(px, w, h))
        // 물고기 칸 없음 + 내 패널: 앱은 찾는 동안 패널을 접고 그 자리를 가리므로 똑같이 가림
        val (p2, w2, h2) = load("none_a")
        for (y in 20 until 480) for (x in 25 until 415) p2[y * w2 + x] = 0x404040
        assertNull("물고기 칸이 없는데 찾음 (패널 화면)", AutoFind.findBar(p2, w2, h2))
    }

    @Test fun gaugeVideo() {
        val frames = (3..12).map { load("g%02d".format(it)) }
        val gf = AutoFind.GaugeFinder(frames[0].second, frames[0].third)
        for (f in frames) gf.feed(f.first)
        val b = gf.result()
        println("던지기 힘 자동 → $b")
        assertTrue("던지기 힘 위치 틀림: $b", near(b, 636, 274, 651, 382, 10))
        // 찾은 범위로 읽은 값이 영상 숫자(16·52·88·78·41·8·29·64·85)처럼 오르내려야 함
        val v = frames.map { (px, w, _) -> Detector.gauge(AutoFind.crop(px, w, b!!.left, b.top, b.right, b.bottom), b.right - b.left + 1, b.bottom - b.top + 1) }
        println("읽은 값 $v")
        val ok = v.drop(1).filterNotNull()
        assertTrue("값을 거의 못 읽음: $v", ok.size >= 8)
        assertTrue("최고점이 낮음: $v", ok.max() >= 0.8)
        assertTrue("최저점이 높음: $v", ok.min() <= 0.15)
    }

    @Test fun gaugeNotInFishing() {
        // 낚시 중(물고기 칸의 색 진행도가 움직임)에는 던지기 힘으로 착각하면 안 됨
        val frames = (10..15).map { load("b$it") }
        val gf = AutoFind.GaugeFinder(frames[0].second, frames[0].third)
        for (f in frames) gf.feed(f.first)
        assertNull("낚시 화면에서 던지기 힘을 찾았다고 함", gf.result())
    }
}
