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
