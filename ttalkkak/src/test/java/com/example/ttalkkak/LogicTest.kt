package com.example.ttalkkak

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test fun 누르기세기() {
        val c = PressCounter(450)
        assertEquals(0, c.key(1, 1000)); assertEquals(0, c.tick(1200)); assertEquals(1, c.tick(1450)); assertEquals(0, c.tick(2000))
        c.key(1, 3000); c.key(1, 3200); assertEquals(0, c.tick(3500)); assertEquals(2, c.tick(3650))
        c.key(1, 5000); c.key(1, 5200); assertEquals(3, c.key(1, 5400)); assertEquals(0, c.tick(9000))
        assertEquals(2, c.key(2, 10000)); assertEquals(3, c.key(3, 11000))
        c.key(1, 12000); assertEquals(0, c.key(1, 12600)); assertEquals(1, c.count)   // 늦게 누르면 새로 셈
    }
    @Test fun 신호() { assertEquals(listOf(1, 1, 1, 1, 1, 2, 3, 0), listOf(79, 85, 86, 126, 127, 87, 88, 24).map { Logic.presses(it) }) }
    @Test fun 위치이름() {
        assertEquals("오른쪽 아래", Logic.zone(1000f, 2200f, 1080, 2340)); assertEquals("화면 가운데", Logic.zone(540f, 1170f, 1080, 2340))
        assertEquals("왼쪽 가운데", Logic.zone(10f, 1170f, 1080, 2340)); assertEquals("가운데 위", Logic.zone(540f, 10f, 1080, 2340))
    }
    @Test fun 나서는때() {
        assertEquals(Logic.Claim.NOW, Logic.claim(true, true, false, true)); assertEquals(Logic.Claim.NONE, Logic.claim(false, false, true, true))
        assertEquals(Logic.Claim.CANCEL, Logic.claim(true, true, false, false)); assertEquals(Logic.Claim.LATER, Logic.claim(false, false, true, false))
    }
    private fun p(x: Int, y: Int, t: Int) = floatArrayOf(x.toFloat(), y.toFloat(), t.toFloat())
    @Test fun 동작() {
        val tap = Logic.classify(listOf(p(100, 200, 0), p(103, 201, 80)), 80f, 700, 40f, 20f)
        assertEquals(1, tap.pts.size); assertEquals(80L, tap.ms); assertEquals(700L, tap.wait)
        assertEquals(1200L, Logic.classify(listOf(p(100, 200, 0), p(100, 200, 1200)), 1200f, 0, 40f, 20f).ms)
        val drag = Logic.classify(listOf(p(0, 0, 0), p(100, 0, 100), p(300, 0, 300)), 300f, 0, 40f, 20f)
        assertEquals(0L, drag.hold); assertEquals(3, drag.pts.size)
        val hold = Logic.classify(listOf(p(0, 0, 0), p(300, 0, 300), p(301, 0, 1300)), 1300f, 0, 40f, 20f)
        assertTrue(hold.hold >= 900)
        val r = Act.decode(drag.encode())!!; assertEquals(drag.encode(), r.encode()); assertEquals(300L, Logic.segments(r).sumOf { it.second })
    }
}
