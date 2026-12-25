package com.example.mockloc

import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    @Test fun `1cm 이동이 1cm`() {
        for ((e, n) in listOf(0.01 to 0.0, 0.0 to 0.01, 1.0 to 0.0, 0.0 to 10.0)) {
            val (a, b) = Geo.move(36.6424, 127.489, e, n); val want = Math.hypot(e, n)
            assertEquals(want, Geo.distance(36.6424, 127.489, a, b), want * 0.005 + 1e-6)
        }
    }
    @Test fun `갔다가 돌아오면 제자리`() {
        var p = 36.6424 to 127.489
        repeat(1000) { p = Geo.move(p.first, p.second, 0.01, 0.0) }; repeat(1000) { p = Geo.move(p.first, p.second, -0.01, 0.0) }
        assertTrue(Geo.distance(36.6424, 127.489, p.first, p.second) < 0.001)
    }
    @Test fun `홍대에서 청주 약 113km`() = assertEquals("113km", Geo.meters(Geo.distance(37.5572, 126.9245, 36.6424, 127.489)))
    @Test fun `지도 좌표 왕복`() { assertEquals(36.6424, Geo.lat(Geo.wy(36.6424)), 1e-9); assertEquals(127.489, Geo.lng(Geo.wx(127.489)), 1e-9) }
    @Test fun `좌표 글자 읽기`() {
        assertEquals(36.6 to 127.4, Geo.parse("36.6, 127.4")); assertEquals(36.6 to 127.4, Geo.parse(" 36.6 127.4 "))
        assertNull(Geo.parse("청주시청")); assertNull(Geo.parse("99, 10"))
    }
}
