package com.example.applock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test fun fiveTapsInTwoSecondsOpens() {
        val t = TapCounter()
        assertFalse(t.tap(0)); assertFalse(t.tap(300)); assertFalse(t.tap(600)); assertFalse(t.tap(900))
        assertTrue(t.tap(1200))
    }

    @Test fun slowTapsStartOver() {
        val t = TapCounter()
        t.tap(0); t.tap(500); t.tap(1000); t.tap(1500)
        assertFalse(t.tap(2600)) // 2초 넘음 → 1번째로 다시
        assertFalse(t.tap(2700)); assertFalse(t.tap(2800)); assertFalse(t.tap(2900))
        assertTrue(t.tap(3000))
    }

    @Test fun afterOpeningCountsFromZero() {
        val t = TapCounter()
        repeat(4) { t.tap(it * 100L) }
        assertTrue(t.tap(400))
        assertFalse(t.tap(500))
    }

    @Test fun pinHash() {
        assertEquals(Store.hash("1234"), Store.hash("1234"))
        assertNotEquals(Store.hash("1234"), Store.hash("1235"))
        assertEquals(64, Store.hash("0000").length)
    }
}
