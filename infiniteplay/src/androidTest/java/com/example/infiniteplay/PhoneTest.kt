package com.example.infiniteplay

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.PowerManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/** 진짜 안드로이드에서: 화면 끄고 무한 재생, 영상 소리만, mp3 변환, 꺼짐 예약, 파일 고르기, 재생목록 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PhoneTest : Phone() {
    @Test
    fun a_play() {
        val a = open()
        val song = file("a.mp3", "여름밤.mp3")
        val film = file("v.mp4", "학교 축제 공연.mp4")
        val mute = file("mute.mp4", "바다 브이로그.mp4")
        assertTrue(film.video && mute.video && !song.video)
        ui { Store.add(listOf(song, film, mute)) }

        // 2) 한 곡 무한 + 화면 끄기
        ui { a.openPlay(); a.setOne(true); a.play(ALL, song.id) }
        until(15, "재생 시작") { a.ctl!!.isPlaying }
        sh("input keyevent 223")
        Thread.sleep(16000)
        assertFalse("화면이 꺼져 있어야 함", app.getSystemService(PowerManager::class.java).isInteractive)
        val laps = ui { Live.laps }
        println("화면 끈 채 바퀴: $laps")
        assertTrue("화면 끈 채 3초짜리가 16초 동안 $laps 바퀴", laps in 5..7)
        assertEquals(song.id, ui { Store.place(ALL)?.song })
        assertTrue("알림이 떠 있어야 함", sh("dumpsys activity services ${app.packageName}").contains("isForeground=true"))
        sh("input keyevent 224")
        sh("wm dismiss-keyguard")
        until(15, "다시 연결") { a.ctl != null && a.ctl!!.isPlaying }
        ui { Live.laps = 37; Live.changed() }
        shot("2-play")

        // 3) 영상 소리만
        ui { a.play(ALL, film.id) }
        until(15, "영상 소리 재생") { a.ctl!!.isPlaying && a.song() == film.id }
        assertEquals("영상은 안 풀어야 함", 0, ui { a.ctl!!.videoSize.width })
        until(20, "영상 2바퀴") { Live.laps >= 2 }
        shot("3-film")

        // 4) 변환 (소리 없는 영상은 실패하고 목록은 그대로)
        ui { a.openList(); a.play(ALL, song.id); Conv.start(a, mute) }
        until(20, "소리 없는 영상 끝") { Conv.state.isEmpty() }
        assertEquals(3, ui { Store.ordered().size })
        ui { Conv.start(a, film) }
        until(60, "변환") { Conv.state.isEmpty() && Store.ordered().size == 4 }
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
        ui { a.openPlay(); a.setOne(false); a.play(ALL, mp3.id) }
        until(15, "변환한 mp3 재생") { a.ctl!!.isPlaying && a.song() == mp3.id }
        until(20, "다음 곡으로 넘어감") { a.song() != mp3.id }

        // 6) 꺼짐 예약
        ui { a.setOne(true); a.play(ALL, song.id); PlayService.self!!.sleepIn(1) }
        until(15, "재생") { a.ctl!!.isPlaying }
        shot("5-timer")
        Thread.sleep(61000)
        assertFalse("예약 시간에 멈춰야 함", ui { a.ctl!!.isPlaying })
    }

    /** 파일 창에서 진짜로 골라 넣기 */
    @Test
    fun b_pick() {
        val a = open()
        val before = ui { a.openList(); Store.ordered().size }
        assertTrue(tap(By.text("파일 추가"), 15))
        if (!tap(By.textStartsWith("picked"), 10)) { // '최근'에 없으면 다운로드 폴더로
            tap(By.desc("Show roots"), 8)
            Thread.sleep(1500)
            tap(By.text("Downloads"), 8)
            shot("8-picker")
            assertTrue("파일 창에 파일이 안 보임", tap(By.textStartsWith("picked"), 15))
        }
        until(15, "고른 파일이 목록에") { Store.ordered().size == before + 1 }
        val p = ui { Store.ordered().first { it.name.startsWith("picked") } }
        assertTrue("$p", p.uri.startsWith("content:") && p.dur > 2500 && !p.video)
        assertEquals("다시 켜도 열리는 권한", 1, app.contentResolver.persistedUriPermissions.size)
        until(15, "다시 연결") { a.ctl != null }
        ui { a.play(ALL, p.id) }
        until(20, "고른 파일 반복") { a.song() == p.id && Live.laps >= 2 }
    }

    /** 재생목록 만들기 → 끌어서 순서 바꾸기 → 그 안에서만 반복 → 이어 듣기 */
    @Test
    fun c_list() {
        val a = open()
        val long = file("long.mp3", "빗소리.mp3")
        ui { Store.add(listOf(long)); a.openList() }
        assertTrue(tap(By.text("재생목록"), 10) && tap(By.text("새 재생목록"), 10))
        Thread.sleep(800)
        d.findObject(By.clazz("android.widget.EditText")).text = "밤에 듣기"
        for (n in listOf("학교 축제 공연.mp3", "빗소리.mp3", "여름밤.mp3")) assertTrue(n, tap(By.text(n), 10))
        shot("9a-make")
        assertTrue(tap(By.text("3곡으로 만들기"), 10))
        until(5, "재생목록 저장") { Store.plists().size == 1 }
        val id = ui { Store.plists()[0].id }
        fun names() = ui { Store.list(id).map { it.title } }
        assertEquals(listOf("학교 축제 공연", "빗소리", "여름밤"), names())
        assertEquals("밤에 듣기", ui { Store.plist(id)!!.name })

        Thread.sleep(800)
        val g = d.findObjects(By.desc("끌어서 순서 바꾸기")).map { it.visibleCenter }.sortedBy { it.y }
        assertEquals(3, g.size)
        d.drag(g[2].x, g[2].y, g[0].x, g[0].y, 40)
        until(5, "순서 바꾸기 ${names()}") { Store.list(id).map { it.title } == listOf("여름밤", "학교 축제 공연", "빗소리") }

        // 전체 무한: 재생목록 안에서만 돈다
        ui { a.setOne(false) }
        assertTrue(tap(By.text("처음부터 재생"), 10))
        val first = ui { Store.list(id)[0].id }
        until(10, "첫 곡") { a.going() && a.queueKey() == id && a.song() == first }
        until(25, "셋째 곡") { a.song() == long.id }
        ui { a.ctl!!.seekTo(58_000) }
        until(15, "처음으로 돌아와 2바퀴") { a.song() == first && Live.laps == 2 }

        // 이어 듣기: 5초마다 자리를 적는다
        ui { a.setOne(true) }
        Thread.sleep(500)
        ui { a.play(id, long.id, 20_000, 12) }
        until(10, "빗소리") { a.ctl!!.isPlaying && a.song() == long.id }
        Thread.sleep(6500)
        val kept = ui { Store.place(id)!! }
        println("적어 둔 자리: $kept")
        assertTrue("$kept", kept.song == long.id && kept.pos in 23_000..28_000 && kept.laps == 12)
        shot("9b-one")
        ui { a.openPlay() }
        shot("9c-play")
        val song = ui { Store.ordered().first { it.name == "여름밤.mp3" }.id }
        ui { a.play(ALL, song); a.openList(true) }
        until(10, "다른 목록") { a.queueKey() == ALL && a.ctl!!.isPlaying }
        val left = ui { Store.place(id)!! }
        assertTrue("$left", left.pos >= kept.pos && left.song == long.id && left.laps == 12)
        shot("9d-lists")
        assertTrue(tap(By.text("밤에 듣기"), 10) && tap(By.text("이어서 재생"), 10))
        until(10, "이어서") { a.queueKey() == id && a.ctl!!.isPlaying && a.song() == long.id }
        Thread.sleep(500)
        assertTrue(ui { a.ctl!!.currentPosition } >= left.pos)
        assertEquals(12, ui { Live.laps })
        Thread.sleep(6000) // 이대로 재생 중에 앱이 강제로 꺼진다 → ResumeTest
    }
}
