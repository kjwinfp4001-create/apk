package com.example.infiniteplay

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 재생 중에 앱이 꺼진 뒤 새로 켜면 그 재생목록·곡·위치·바퀴 수에서 이어진다 */
@RunWith(AndroidJUnit4::class)
class ResumeTest : Phone() {
    @Test
    fun resume() {
        val a = open()
        val id = ui { Store.plists()[0].id }
        val p = ui { Store.place(id)!! }
        println("다시 켠 자리: $p")
        assertEquals(id, ui { Store.cur })
        assertEquals("빗소리.mp3", ui { Store.find(p.song)!!.name })
        assertTrue("$p", p.pos in 30_000..50_000 && p.laps == 12)
        shot("9e-resume")
        assertTrue(tap(By.desc("재생"), 10))
        until(15, "이어서 재생") { a.ctl!!.isPlaying && a.queueKey() == id && a.song() == p.song }
        assertTrue(ui { a.ctl!!.currentPosition } >= p.pos)
        assertEquals(12, ui { Live.laps })
    }
}
