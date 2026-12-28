package com.example.infiniteplay

import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** 진짜 안드로이드에서: 고르기 → 화면 끄고 무한 재생 → 영상 소리만 → mp3 변환 → 꺼짐 예약 */
@RunWith(AndroidJUnit4::class)
class PhoneTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app = ins.targetContext

    private fun <T> ui(f: () -> T): T {
        var r: Result<T>? = null
        ins.runOnMainSync { r = runCatching(f) }
        return r!!.getOrThrow()
    }

    private fun sh(c: String) = ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(c)).use { it.readBytes().decodeToString() }

    private fun shot(n: String) {
        Thread.sleep(900)
        File(app.filesDir, "shot-$n.png").outputStream().use {
            ins.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun until(sec: Int, what: String, f: () -> Boolean) {
        val end = System.currentTimeMillis() + sec * 1000
        while (System.currentTimeMillis() < end) {
            if (ui(f)) return
            Thread.sleep(100)
        }
        throw AssertionError("시간 초과: $what")
    }

    private fun file(asset: String, name: String): Item {
        val f = File(app.filesDir, name)
        ins.context.assets.open(asset).use { i -> f.outputStream().use { i.copyTo(it) } }
        return Store.read(app, Uri.fromFile(f))!!
    }

    @Test
    fun all() {
        sh("pm grant ${app.packageName} android.permission.POST_NOTIFICATIONS")
        val a = ins.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        until(15, "서비스 연결") { a.ctl != null }
        shot("0-empty")

        // 1) 파일 창에서 진짜로 골라 넣기
        val d = UiDevice.getInstance(ins)
        d.findObject(By.text("Wait"))?.click() // 에뮬레이터가 느릴 때 뜨는 창
        d.wait(Until.findObject(By.text("파일 추가")), 15000).click()
        var f = d.wait(Until.findObject(By.textStartsWith("picked")), 12000)
        if (f == null) { // '최근'에 없으면 다운로드 폴더로
            d.findObject(By.desc("Show roots")).click()
            d.wait(Until.findObject(By.text("Downloads")), 8000).click()
            f = d.wait(Until.findObject(By.textStartsWith("picked")), 12000)
        }
        shot("1-picker")
        assertTrue("파일 창에 파일이 안 보임", f != null)
        f.click()
        until(15, "고른 파일이 목록에") { Store.ordered().size == 1 }
        val picked = ui { Store.ordered()[0] }
        assertTrue(picked.uri.startsWith("content:") && picked.dur > 2500 && !picked.video)
        assertTrue("다시 켜도 열리는 권한", app.contentResolver.persistedUriPermissions.size == 1)

        val song = file("a.mp3", "여름밤.mp3")
        val film = file("v.mp4", "학교 축제 공연.mp4")
        val mute = file("mute.mp4", "바다 브이로그.mp4")
        assertTrue(film.video && mute.video && !song.video)
        ui { Store.add(listOf(song, film, mute)) }

        // 2) 한 곡 무한 + 화면 끄기
        ui { a.openPlay(); a.setOne(true); a.playFrom(song.id) }
        until(15, "재생 시작") { a.ctl!!.isPlaying }
        sh("input keyevent 223")
        Thread.sleep(16000)
        assertFalse("화면이 꺼져 있어야 함", app.getSystemService(PowerManager::class.java).isInteractive)
        val laps = ui { Live.laps }
        println("화면 끈 채 바퀴: $laps")
        assertTrue("화면 끈 채 3초짜리가 16초 동안 $laps 바퀴", laps in 5..7)
        assertEquals(song.id, ui { Store.last })
        assertTrue("알림이 떠 있어야 함", sh("dumpsys activity services ${app.packageName}").contains("isForeground=true"))
        sh("input keyevent 224")
        sh("wm dismiss-keyguard")
        until(15, "다시 연결") { a.ctl != null && a.ctl!!.isPlaying }
        ui { Live.laps = 37; Live.changed() }
        shot("2-play")

        // 3) 영상 소리만
        ui { a.playFrom(film.id) }
        until(15, "영상 소리 재생") { a.ctl!!.isPlaying && a.ctl!!.currentMediaItem?.mediaId == film.id }
        assertEquals("영상은 안 풀어야 함", 0, ui { a.ctl!!.videoSize.width })
        until(20, "영상 2바퀴") { Live.laps >= 2 }
        shot("3-film")

        // 4) 변환 (소리 없는 영상은 실패하고 목록은 그대로)
        ui { a.openList(); a.playFrom(song.id); Conv.start(a, mute) }
        until(20, "소리 없는 영상 끝") { Conv.state.isEmpty() }
        assertEquals(4, ui { Store.ordered().size })
        ui { Conv.start(a, film) }
        until(60, "변환") { Conv.state.isEmpty() && Store.ordered().size == 5 }
        val mp3 = ui { Store.ordered().first { it.name.startsWith("학교") && it.mp3 } }
        println("변환 결과: $mp3")
        val ex = MediaExtractor()
        ex.setDataSource(app, Uri.parse(mp3.uri), null)
        assertEquals("audio/mpeg", ex.getTrackFormat(0).getString(MediaFormat.KEY_MIME))
        assertTrue(ex.getTrackFormat(0).getLong(MediaFormat.KEY_DURATION) in 5_800_000..6_300_000)
        ex.release()
        ui { Conv.state[mute.id] = 62; Conv.changed() }
        shot("4-list")
        ui { Conv.state.clear(); Conv.changed() }

        // 5) 전체 무한 + 변환한 파일 재생
        ui { a.openPlay(); a.setOne(false); a.playFrom(mp3.id) }
        until(15, "변환한 mp3 재생") { a.ctl!!.isPlaying && a.ctl!!.currentMediaItem?.mediaId == mp3.id }
        until(20, "다음 곡으로 넘어감") { a.ctl!!.currentMediaItem?.mediaId != mp3.id }

        // 6) 꺼짐 예약
        ui { a.setOne(true); a.playFrom(song.id); PlayService.self!!.sleepIn(1) }
        until(15, "재생") { a.ctl!!.isPlaying }
        shot("5-timer")
        Thread.sleep(61000)
        assertFalse("예약 시간에 멈춰야 함", ui { a.ctl!!.isPlaying })
        shot("6-home")
        d.pressHome()
        d.swipe(d.displayWidth / 2, d.displayHeight * 3 / 4, d.displayWidth / 2, d.displayHeight / 5, 20)
        shot("7-icon")
    }
}
