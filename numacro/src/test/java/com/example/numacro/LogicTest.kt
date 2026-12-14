package com.example.numacro

import org.junit.Assert.assertEquals
import org.junit.Test

class LogicTest {
    @Test fun parse() {
        assertEquals(1234L, Logic.parseNumber("1,234"))
        assertEquals(500L, Logic.parseNumber("코인 500"))
        assertEquals(1200L, Logic.parseNumber("Lv 5  12O0"))
        assertEquals(1000000L, Logic.parseNumber("1,000,000"))
        assertEquals(null, Logic.parseNumber("abc"))
        assertEquals(10L, Logic.parseNumber("1O"))
    }
    @Test fun hit() {
        assertEquals(true, Logic.hit(500, 500, 0))
        assertEquals(true, Logic.hit(600, 500, 1))
        assertEquals(false, Logic.hit(400, 500, 1))
        assertEquals(true, Logic.hit(400, 500, 2))
    }
}

class GestureTest {
    private fun line(x0: Float, x1: Float, t1: Float, n: Int) = (0..n).map { floatArrayOf(x0 + (x1 - x0) * it / n, 100f, t1 * it / n) }
    @Test fun tap() { assertEquals(0, Logic.classify(listOf(floatArrayOf(10f, 10f, 0f)), 80f, 30f, 15f).type) }
    @Test fun hold() { assertEquals(2, Logic.classify(listOf(floatArrayOf(10f, 10f, 0f), floatArrayOf(12f, 11f, 400f)), 900f, 30f, 15f).type) }
    @Test fun drag() {
        val a = Logic.classify(line(0f, 500f, 300f, 30), 320f, 30f, 15f)
        assertEquals(1, a.type)
    }
    @Test fun dragHold() {
        val p = line(0f, 500f, 300f, 30) + (1..20).map { floatArrayOf(500f + (it % 3), 100f, 300f + it * 50f) }
        val a = Logic.classify(p, 1300f, 30f, 15f)
        assertEquals(3, a.type)
        assertEquals(1000L, a.hold)
        assertEquals(300L, a.ms)
        val segs = Logic.segments(a)
        assertEquals(true, segs.size >= 2)
        assertEquals(300L, segs.sumOf { it.second })
        val back = Act.decode(a.encode())!!
        assertEquals(3, back.type); assertEquals(a.pts.size, back.pts.size); assertEquals(1000L, back.hold)
    }
    @Test fun oldFormat() { assertEquals(1, Act.decode("1,1.0,2.0,3.0,4.0,200")!!.type) }
}
