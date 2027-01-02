package com.example.infiniteplay

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

/** 재생 중에 앱이 꺼진 뒤 새로 켜면 그 재생목록·곡·위치·바퀴 수에서 이어진다 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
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

    /** 이름 바꾸기: 듣는 중에 바꿔도 안 끊기고, 어디서나 새 이름, 파일은 그대로 */
    @Test
    fun s_rename() {
        val a = open()
        val pid = ui { Store.plists()[0].id }
        val s = ui { Store.ordered().first { it.name == "빗소리.mp3" } }
        ui { a.play(ALL, s.id, 20_000, 7); a.openList() }
        until(10, "재생 시작") { a.ctl!!.isPlaying && Live.laps == 7 }
        Thread.sleep(800)
        d.findObject(By.text("빗소리.mp3")).longClick()
        assertTrue(tap(By.text("이름 바꾸기"), 10))
        Thread.sleep(800)
        d.findObject(By.clazz("android.widget.EditText")).text = "비 오는 밤 Vol.2"
        shot("s1-name")
        assertTrue(tap(By.text("저장"), 10))
        until(5, "새 이름") { Store.find(s.id)!!.name == "비 오는 밤 Vol.2.mp3" && a.ctl!!.mediaMetadata.title.toString() == "비 오는 밤 Vol.2" }
        assertTrue("재생목록에도", ui { Store.list(pid).any { it.name == "비 오는 밤 Vol.2.mp3" } })
        assertTrue("파일은 그대로", File(app.filesDir, "빗소리.mp3").exists())
        assertTrue("안 끊김", ui { a.ctl!!.isPlaying && a.song() == s.id && a.ctl!!.currentPosition > 20_500 && Live.laps == 7 })
        Thread.sleep(1500)
        assertTrue("알림창", sh("dumpsys media_session").contains("비 오는 밤 Vol.2"))

        // 파일 이름에 못 쓰는 글자가 있어도 변환된다
        val film = ui { Store.ordered().first { it.name == "학교 축제 공연.mp4" } }
        val made = Converter.run(app, film.copy(name = "1부/2부: 공연?.mp4"), {}, { false })
        println("못 쓰는 글자 자리: ${made.name}")
        assertTrue(made.name, made.name.startsWith("1부_2부_ 공연_") && Kill.now(app, made))

        // 카세트 이름표 → 원래 이름으로
        ui { a.openPlay() }
        shot("s2-play")
        val b = d.findObject(By.descStartsWith("비 오는 밤")).visibleBounds
        val k = minOf(b.width() / 312f, b.height() / 384f)
        d.click(b.centerX(), (b.top + (b.height() - 384 * k) / 2 + 43 * k).toInt())
        Thread.sleep(800)
        shot("s3-back")
        assertTrue(tap(By.text("원래 이름으로"), 10))
        until(5, "원래 이름") { Store.find(s.id)!!.name == "빗소리.mp3" && a.ctl!!.mediaMetadata.title.toString() == "빗소리" }
        ui { a.resume(pid) }
        until(10, "재생목록") { a.queueKey() == pid && a.ctl!!.isPlaying }
    }

    /** 삭제: 재생목록에서 빼기, 목록에서만 빼기, 폰에서 파일까지 삭제, 재생목록 지우기 */
    @Test
    fun z_delete() {
        val a = open()
        fun size() = ui { Store.ordered().size }
        fun disk(p: String) = sh("ls $p").trim()
        fun item(n: String) = ui { Store.ordered().first { it.name == n } }
        val id = ui { Store.plists()[0].id }

        // 1) 재생목록에서 곡 빼기 (파일은 그대로)
        ui { a.openList(true) }
        assertTrue(tap(By.text("밤에 듣기"), 10) && tap(By.desc("삭제"), 10) && tap(By.text("학교 축제 공연.mp3"), 10))
        shot("z1-one")
        val n = size()
        assertTrue(tap(By.text("1개 빼기"), 10))
        until(5, "곡 빼기") { Store.list(id).map { it.title } == listOf("여름밤", "빗소리") }
        assertEquals(n, size())

        // 2) 목록에서만 빼기: 재생목록에서도 빠지고 파일은 남는다
        ui { a.openList() }
        assertTrue(tap(By.desc("삭제"), 10) && tap(By.text("여름밤.mp3"), 10) && tap(By.text("바다 브이로그.mp4"), 10))
        shot("z2-all")
        assertTrue(tap(By.text("2개 삭제"), 10) && tap(By.text("목록에서만 빼기"), 10))
        until(5, "목록에서 빼기") { Store.ordered().size == n - 2 && Store.list(id).map { it.title } == listOf("빗소리") }
        assertTrue(File(app.filesDir, "여름밤.mp3").exists())

        // 3) 폰에서 삭제: 앱이 만든 mp3 + 파일 창에서 고른 파일
        pick("extra")
        until(15, "고른 파일") { Store.ordered().size == n - 1 }
        assertTrue(disk("/sdcard/Download").contains("extra.mp3") && disk("/sdcard/Music/무한재생").contains("학교 축제 공연.mp3"))
        assertTrue(Kill.direct(app, item("extra.mp3")))
        assertTrue(tap(By.desc("삭제"), 10) && tap(By.text("extra.mp3"), 10) && tap(By.text("학교 축제 공연.mp3"), 10))
        assertTrue(tap(By.text("2개 삭제"), 10) && tap(By.text("폰에서 파일까지 삭제"), 10))
        shot("z3-ask")
        assertTrue(tap(By.text("삭제"), 10))
        until(10, "폰에서 삭제") { Store.ordered().size == n - 3 }
        assertFalse(disk("/sdcard/Download").contains("extra.mp3"))
        assertFalse(disk("/sdcard/Music/무한재생").contains("학교 축제 공연.mp3"))

        // 4) 예전 버전에서 넣은 파일(읽기 권한만): 안드로이드의 삭제 허용 창
        val old = item("picked.mp3")
        app.contentResolver.releasePersistableUriPermission(Uri.parse(old.uri), Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertFalse(Kill.direct(app, old))
        println("삭제 허용 자리: ${old.uri} → ${Kill.media(app, old)}")
        assertTrue(tap(By.desc("삭제"), 10) && tap(By.text("picked.mp3"), 10))
        assertTrue(tap(By.text("1개 삭제"), 10) && tap(By.text("폰에서 파일까지 삭제"), 10))
        Thread.sleep(1500)
        shot("z4-system")
        assertTrue("허용 단추", tap(By.text("Allow"), 15))
        until(15, "예전 파일 삭제") { Store.ordered().size == n - 4 }
        assertFalse(disk("/sdcard/Download").contains("picked.mp3"))

        // 5) 재생목록 지우기, 듣던 파일까지 전부 빼기
        ui { a.openList(true) }
        until(15, "다시 연결") { a.ctl != null }
        ui { if (!a.going()) a.resume(id) } // 앞 시험부터 듣던 중이면 그대로
        until(10, "재생") { a.ctl!!.isPlaying }
        assertTrue(tap(By.desc("삭제"), 10) && tap(By.text("밤에 듣기"), 10) && tap(By.text("1개 삭제"), 10) && tap(By.text("지우기"), 10))
        until(5, "재생목록 지우기") { Store.plists().isEmpty() && a.ctl!!.mediaItemCount == 0 }
        ui { a.openList(); a.play(ALL, Store.ordered()[0].id) }
        until(10, "재생") { a.ctl!!.isPlaying }
        assertTrue(tap(By.desc("삭제"), 10) && tap(By.text("모두 고르기"), 10) && tap(By.text("${n - 4}개 삭제"), 10) && tap(By.text("목록에서만 빼기"), 10))
        until(5, "전부 빼기") { Store.ordered().isEmpty() && a.ctl!!.mediaItemCount == 0 }
        shot("z5-empty")
    }
}
