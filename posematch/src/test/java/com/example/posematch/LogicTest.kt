package com.example.posematch

import org.junit.Assert.*
import org.junit.Test
import java.nio.charset.Charset
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** 각도(도, 0=아래 90=화면 오른쪽 180=위)로 만든 사람 */
fun man(la: Double, lf: Double, ra: Double, rf: Double, ll: Double = 5.0, rl: Double = -5.0, size: Float = 1f, at: Float = .5f, legs: Boolean = true): Pose {
    val w = FloatArray(99); val v = FloatArray(33) { 1f }
    fun set(i: Int, x: Float, y: Float) { w[i * 3] = x; w[i * 3 + 1] = y }
    fun go(a: Int, b: Int, d: Double, l: Float) { val r = Math.toRadians(d); set(b, w[a * 3] + (sin(r) * l).toFloat(), w[a * 3 + 1] + (cos(r) * l).toFloat()) }
    set(11, .18f, -.5f); set(12, -.18f, -.5f); set(23, .1f, 0f); set(24, -.1f, 0f); set(0, 0f, -.7f); set(7, .08f, -.72f); set(8, -.08f, -.72f)
    go(11, 13, la, .28f); go(13, 15, lf, .25f); go(12, 14, ra, .28f); go(14, 16, rf, .25f)
    go(23, 25, ll, .4f); go(25, 27, ll, .4f); go(24, 26, rl, .4f); go(26, 28, rl, .4f)
    if (!legs) for (i in 23..32) v[i] = 0f
    return Pose(w, v, FloatArray(66) { i -> if (i % 2 == 0) at + w[i / 2 * 3] * .3f * size else .5f + w[i / 2 * 3 + 1] * .3f * size })
}

class LogicTest {
    private val up = man(160.0, 180.0, -160.0, -180.0)      // 만세
    private val down = man(10.0, 5.0, -10.0, -5.0)          // 차렷
    private val tee = man(90.0, 90.0, -90.0, -90.0)         // 양팔 벌리기
    private val hip = man(45.0, -60.0, -45.0, 60.0)         // 허리에 손
    private val one = man(10.0, 5.0, -160.0, -180.0)        // 한 손 들기
    private val all = mapOf("up" to up, "down" to down, "tee" to tee, "hip" to hip, "one" to one)
    private val lib = all.map { Session.Photo(it.key, listOf(it.value)) }
    private fun sc(a: Pose, b: Pose, flip: Boolean = true) = Matcher.score(a, b, if (flip) b.mirror() else null)

    @Test fun 같은포즈는높고_다른포즈는낮다() {
        for ((n, a) in all) for ((m, b) in all) { val s = sc(a, b); println("$n-$m ${s.toInt()}"); if (n == m) assertTrue(s > 99) else assertTrue("$n-$m $s", s < 50) }
    }
    @Test fun 거리와위치가달라도같다() { assertTrue(sc(up, man(160.0, 180.0, -160.0, -180.0, size = .4f, at = .7f)) > 99) }
    @Test fun 대충따라해도기본값에서된다() {
        val r = Random(7); var ok = 0; var wrong = 0; val n = 2000
        repeat(n) {
            fun j() = (r.nextDouble() + r.nextDouble() - 1) * 40 // 팔다리마다 최대 40도까지 어긋남
            val me = man(160 + j(), 180 + j(), -160 + j(), -180 + j(), 5 + j() / 2, -5 + j() / 2)
            if (sc(up, me) >= 60) ok++
            if (listOf(down, tee, hip, one).any { sc(it, me) >= 60 }) wrong++
        }
        println("대충 따라 하기: 맞음 $ok/$n, 엉뚱한 사진 $wrong/$n"); assertTrue(ok > n * .93); assertTrue(wrong < n * .01)
    }
    @Test fun 좌우반대설정() {
        val left = man(160.0, 180.0, -10.0, -5.0)
        assertTrue(sc(one, left, true) > 99); assertTrue(sc(one, left, false) < 50)
    }
    @Test fun 다리가화면밖이어도팔로비교() { assertTrue(sc(up, man(160.0, 180.0, -160.0, -180.0, legs = false)) > 85); assertTrue(sc(down, man(160.0, 180.0, -160.0, -180.0, legs = false)) < 40) }

    private fun run(s: Session, from: Long, to: Long, p: Pose?, open: Boolean = false, need: Int = 60, wait: Long = 2000): Pair<Long, String>? {
        var t = from; while (t < to) { s.step(t, p, lib, need, wait, true, open)?.let { return t - from to it }; t += 66 }; return null
    }
    @Test fun 이초뒤에뜬다() { val h = run(Session(), 0, 5000, up)!!; assertEquals("up", h.second); assertTrue("${h.first}", h.first in 2000..2070) }
    @Test fun 잠깐흔들려도계속센다_오래풀면취소() {
        val s = Session(); assertNull(run(s, 0, 1000, up)); assertNull(run(s, 1000, 1300, null)); assertNotNull(run(s, 1300, 2200, up))
        val q = Session(); assertNull(run(q, 0, 1000, up)); assertNull(run(q, 1000, 1700, null)); assertNull(run(q, 1700, 3600, up)); assertNotNull(run(q, 3600, 4000, up))
    }
    @Test fun 띄운뒤같은자세로는다시안뜨고_다른자세면바뀐다() {
        val s = Session(); assertEquals("up", run(s, 0, 3000, up)!!.second)
        assertNull(run(s, 3000, 9000, up, open = true)); assertNull(run(s, 9000, 15000, up))      // 닫았는데 아직 그 자세
        assertEquals("tee", run(s, 15000, 18000, tee, open = true)!!.second)
        assertNull(run(s, 18000, 19000, null)); assertEquals("tee", run(s, 19000, 22000, tee)!!.second) // 풀었다 다시 하면 또 뜸
    }
    @Test fun 기준을올리면까다로워진다() {
        val me = man(140.0, 165.0, -135.0, -170.0); val x = sc(up, me); println("어긋난 만세 $x"); assertTrue(x in 60f..94f)
        assertNotNull(run(Session(), 0, 3000, me)); assertNull(run(Session(), 0, 6000, me, need = 95))
    }
    @Test fun 기다림0초는바로() { assertEquals(0L, run(Session(), 0, 1000, up, wait = 0)!!.first) }

    @Test fun 집이름() {
        fun raw(s: String, cs: String) = String(s.toByteArray(Charset.forName(cs)), Charsets.ISO_8859_1)
        assertEquals("포즈/만세.jpg", Names.fix(raw("포즈/만세.jpg", "x-windows-949"))); assertEquals("만세.jpg", Names.fix(raw("만세.jpg", "UTF-8")))
        assertEquals("만세.jpg", Names.fix("만세.jpg")); assertEquals("a b.jpg", Names.fix("a b.jpg"))
        assertTrue(Names.isPhoto("a/b/만세.JPG")); assertFalse(Names.isPhoto("__MACOSX/._a.jpg")); assertFalse(Names.isPhoto("a/._b.jpg")); assertFalse(Names.isPhoto("메모.txt")); assertTrue(Names.isPhoto("x.heic"))
    }
}
