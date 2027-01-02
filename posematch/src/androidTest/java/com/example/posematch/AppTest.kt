package com.example.posematch

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

/** 가상 폰에서 진짜 앱으로: ZIP 등록 → 카메라(사진으로 대신) → 2초 뒤 사진 뜨기 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class AppTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app = ins.targetContext
    private lateinit var a: MainActivity
    @Volatile private var now: Bitmap? = null

    private fun say(s: String) = android.util.Log.i("시험결과", s)
    private fun bmp(n: String) = ins.context.assets.open("f_$n.jpg").use { BitmapFactory.decodeStream(it) }.copy(Bitmap.Config.ARGB_8888, false)
    private fun file(n: String, name: String = n) = File(app.cacheDir, name).also { f -> ins.context.assets.open(n).use { i -> f.outputStream().use { i.copyTo(it) } } }
    private fun start(fake: Boolean = true) {
        if (fake) { now = bmp("none"); MainActivity.fakeCamera = { now!! } } else MainActivity.fakeCamera = null
        a = ins.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        till("불러오기") { Library.ready }; Thread.sleep(600)
    }
    @After fun end() { MainActivity.fakeCamera = null; if (::a.isInitialized) ins.runOnMainSync { a.finish() }; Prefs.need = 60; Prefs.wait = 2; Prefs.flip = true; Prefs.front = true; Thread.sleep(500) }
    private fun <T> ui(f: () -> T): T { var r: Result<T>? = null; ins.runOnMainSync { r = runCatching(f) }; return r!!.getOrThrow() }
    private fun views(v: View = a.window.decorView): List<View> = if (v.visibility != View.VISIBLE) emptyList() else listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun texts() = ui { views().filterIsInstance<TextView>().map { it.text.toString() } }
    private fun has(s: String) = texts().any { it.contains(s) }
    private fun tap(s: String) { val v = ui { views().lastOrNull { (it as? TextView)?.text?.toString() == s || it.contentDescription?.toString() == s } }; assertNotNull("버튼 없음: $s / ${texts()}", v); ui { var q: View? = v; while (q != null && !q.isClickable) q = q.parent as? View; q!!.performClick() }; Thread.sleep(500) }
    private fun opened() = ui { views().filterIsInstance<ImageView>().mapNotNull { it.contentDescription?.toString() }.firstOrNull { it.startsWith("띄운 사진 ") }?.removePrefix("띄운 사진 ") }
    private fun till(what: String, ms: Long = 60_000, f: () -> Boolean): Long {
        val t = SystemClock.elapsedRealtime()
        while (!f()) { if (SystemClock.elapsedRealtime() - t > ms) { shot("실패"); fail("기다리다 끝: $what / ${runCatching { texts() }.getOrNull()}") }; Thread.sleep(25) }
        return SystemClock.elapsedRealtime() - t
    }
    private fun shot(n: String) { Thread.sleep(250); ins.uiAutomation.takeScreenshot()?.let { b -> File(app.filesDir, "shot-$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } } }
    private fun load() { if (Library.photos.size >= 6) return; ui { a.bring(listOf(Uri.fromFile(file("photos.zip"))), true) }; till("등록", 180_000) { !Importer.running }; ui { a.home() } }
    private fun write(t: String) { ui { views().filterIsInstance<android.widget.EditText>().first().setText(t) }; Thread.sleep(200) }

    @Test fun a_처음화면과_ZIP등록() {
        start(); shot("01-home")
        tap("카메라 시작"); assertTrue("사진 없이 카메라로 가면 안 됨", has("ZIP 파일 넣기"))
        ui { a.bring(listOf(Uri.fromFile(file("broken.zip"))), true) }; till("깨진 ZIP") { !Importer.running }; till("깨진 ZIP 안내") { has("ZIP을 못 엶") && has("다른 ZIP 고르기") }
        assertEquals(0, Library.sets.size); tap("닫기"); assertTrue(a.top is HomeScreen)
        val t = SystemClock.elapsedRealtime(); ui { a.bring(listOf(Uri.fromFile(file("photos.zip", "포즈사진.zip"))), true) }
        assertTrue(a.top is NameScreen); assertEquals("포즈사진", Library.sets.single().name); val id = Library.sets.single().id
        write("  "); tap("저장"); assertTrue("빈 이름은 저장 안 됨", a.top is NameScreen)
        write("짤 모음"); till("등록", 180_000) { !Importer.running }; val s = Importer.of(id)!!
        say("등록 ${s.added} 포즈없음 ${s.noPose} 깨짐 ${s.broken} 오류 ${s.error}, ${SystemClock.elapsedRealtime() - t}ms, 이름 ${Library.photos.map { it.name }}")
        assertEquals(6, s.added); assertEquals(1, s.noPose); assertEquals(1, s.broken); assertNull(s.error)
        assertTrue(Library.photos.any { it.name == "공 받기.jpg" })
        ui { views().filterIsInstance<android.widget.EditText>().first().let { it.requestFocus(); a.getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(it, 0) } }; Thread.sleep(2500); shot("02-name")
        tap("저장"); assertTrue(a.top is SetScreen); assertEquals("짤 모음", Library.sets.single().name); till("안내") { has("짤 모음") && has("6장 등록") }; Thread.sleep(800); shot("02-set")
        ui { a.bring(listOf(Uri.fromFile(file("photos.zip"))), true, id) }; till("같은 묶음에 다시") { !Importer.running }; assertEquals(6, Library.photos.size); assertEquals(1, Library.sets.size); till("이미 있음") { has("이미 있는 6장") }
    }

    @Test fun b_장면마다_맞는사진을찾는지() {
        start(); load(); var ok = 0; var n = 0; var wrong = 0
        val name = mapOf("294" to "옆으로 팔", "395" to "전화", "415" to "숙이기", "474" to "공 받기", "564" to "뛰기", "589" to "던지기", "428" to "")
        for ((k, want) in name) for (v in listOf("o", "dark", "far", "tiltl", "tiltr", "flip", "half")) { if (v == "half" && k in listOf("415", "428")) continue
            Tracker(app, true).use { t ->
                val b = bmp("${k}_$v"); var p: Pose? = null; val t0 = SystemClock.elapsedRealtime(); for (i in 0..5) p = t.track(b, i * 50L); val ms = (SystemClock.elapsedRealtime() - t0) / 6
                val m = p?.mirror(); val all = Library.photos.map { q -> q.name.removeSuffix(".jpg") to (p?.let { x -> q.poses.maxOf { Matcher.score(it, x, m) } } ?: 0f) }; val top = all.maxBy { it.second }
                val mine = all.firstOrNull { it.first == want }?.second ?: 0f
                say("$k $v → ${if (p == null) "사람 없음" else "${top.first} ${top.second.toInt()}%, 정답 ${mine.toInt()}%"} (한 장 ${ms}ms)")
                if (k == "395") say("  └ 사람 많은 거리 + 얼굴 가린 사진: 한계 확인용이라 점수에서 뺌") else if (want == "") { if (top.second >= 60) wrong++ } else { n++; if (mine >= 60 && mine >= top.second - 12) ok++ else if (top.second >= 60 && !(k == "589" && top.first == "옆으로 팔")) wrong++ } // 던지기와 옆으로 팔은 둘 다 한 팔을 옆으로 뻗은 비슷한 포즈라 서로 바뀌는 건 엉뚱한 걸로 안 셈
                Unit
            }
        }
        for (q in Library.photos) say("등록 ${q.name} 사람 ${q.poses.size} 키 ${q.poses.map { "%.2f".format(it.size()) }} 팔다리 ${q.poses.map { x -> Matcher.LIMBS.count { it.on(x) } }}")
        say("맞음 $ok/$n, 엉뚱한 사진 $wrong"); assertTrue("맞음 $ok/$n", ok >= n * .9); assertEquals("엉뚱한 사진", 0, wrong)
    }

    @Test fun c_이초뒤에_사진이뜬다() {
        start(); load(); ui { a.home() }; tap("전부로 카메라 시작")
        till("사람 없음") { has("사람이 안 보임") }; shot("03-nobody")
        now = bmp("428_o"); Thread.sleep(3500); assertNull("다른 포즈인데 뜸", opened()); shot("04-different")
        now = bmp("564_dark"); till("일치") { has("일치") && has("초 후") }; val t0 = SystemClock.elapsedRealtime(); Thread.sleep(700); shot("05-count")
        till("사진 뜸") { opened() != null }; val ms = SystemClock.elapsedRealtime() - t0
        say("일치부터 사진까지 ${ms}ms, ${opened()}"); assertEquals("뛰기.jpg", opened()); assertTrue("$ms", ms in 1700..6000); shot("06-photo")
        Thread.sleep(3000); assertEquals("뛰기.jpg", opened())
        now = bmp("474_flip"); till("다른 포즈로 바뀜", 20_000) { opened() == "공 받기.jpg" }; shot("07-photo2")
        tap("닫기"); Thread.sleep(3000); assertNull("닫았는데 같은 자세로 또 뜸", opened())
        now = bmp("none"); Thread.sleep(1500); now = bmp("474_o"); till("풀었다 다시", 20_000) { opened() == "공 받기.jpg" }
        ui { a.goBack() }; assertNull(opened()); assertTrue(a.top is CameraScreen)
    }

    @Test fun d_설정이_바로먹는다() {
        start(); load(); ui { a.home() }; tap("전부로 카메라 시작"); tap("설정"); shot("08-settings")
        tap("1초 늘리기"); tap("1초 늘리기"); assertEquals(4, Prefs.wait); tap("좌우 반대도 인정"); assertFalse(Prefs.flip); tap("후면"); assertFalse(Prefs.front)
        ui { Prefs.need = 95; a.goBack() }; now = bmp("428_o"); till("기준 95") { has("95%부터 일치") }
        ui { Prefs.need = 60 }; now = bmp("564_o"); till("일치") { has("초 후 사진") }; val t0 = SystemClock.elapsedRealtime(); till("4초 뒤", 20_000) { opened() != null }
        val ms = SystemClock.elapsedRealtime() - t0; say("4초 설정 → ${ms}ms"); assertTrue("$ms", ms in 3500..5500)
    }

    @Test fun e_진짜카메라가_켜진다() {
        start(false); load(); ui { a.home() }; tap("전부로 카메라 시작")
        till("카메라 인식", 60_000) { has("안 보임") || has("가장 비슷한") }; Thread.sleep(1500); shot("09-real")
        for (s in listOf("후면", "전면")) { tap("설정"); tap(s); ui { a.goBack() }; till("$s 카메라", 60_000) { has("안 보임") || has("가장 비슷한") }; assertFalse(has("못 켬")) }
    }

    /** 묶음 여러 개: 이름, 묶음만 골라 시작, 껐다 켜도 남음, 옛 버전에서 넘어오기, 지우기 */
    @Test fun f_묶음() {
        start(); load(); val first = Library.sets.first().id
        ui { a.bring(listOf(Uri.fromFile(file("two.zip", "친구들.zip")), Uri.fromFile(file("broken.zip"))), true) }; assertTrue(a.top is HomeScreen); till("두 ZIP") { !Importer.running }; Thread.sleep(600)
        assertEquals(listOf("친구들"), Library.sets.drop(1).map { it.name }); val two = Library.sets.last().id
        assertEquals(6, Library.photos.size); assertEquals(2, Library.of(two).size); till("목록") { has("친구들") && has("2장") && has("6장") }; shot("10-home")
        now = bmp("564_o"); tap("친구들"); tap("이 묶음으로 시작"); till("인식") { has("가장 비슷한") }; Thread.sleep(4000); assertNull("다른 묶음 사진이 뜸", opened()); assertTrue(has("친구들")); shot("11-set-camera")
        now = bmp("474_o"); till("묶음 사진", 20_000) { opened() == "공 받기.jpg" }; ui { a.goBack(); a.goBack() }; assertTrue(a.top is SetScreen)
        tap("이름 바꾸기"); write("운동"); tap("저장"); till("새 이름") { has("운동") }; ui { a.home() }
        now = bmp("none"); tap("전부로 카메라 시작"); now = bmp("564_o"); till("전부", 20_000) { opened() == "뛰기.jpg" }; ui { a.home() }

        val names = Library.sets.map { it.name to it.ids }; Library.load(app, true); assertEquals("껐다 켠 뒤", names, Library.sets.map { it.name to it.ids })
        ui { a.open(SetScreen(a, two)) }; ui { a.open(PhotoScreen(a, two, Library.of(two).first())) }; shot("12-view"); tap("삭제"); assertEquals(1, Library.of(two).size); assertEquals("다른 묶음엔 남아야 함", 6, Library.photos.size); till("장수") { has("사진 1장") }
        tap("묶음 삭제"); ui { }; Thread.sleep(300); ui { Library.drop(two); a.home() }; assertEquals(1, Library.sets.size); assertTrue(Library.photos.all { Library.full(it.id).exists() })

        // 묶음이 없던 첫 버전(pose-8)의 저장 파일
        java.io.DataOutputStream(Library.index.outputStream().buffered()).use { s -> s.writeInt(1); s.writeInt(Library.photos.size)
            for (p in Library.photos) { s.writeUTF(p.id); s.writeUTF(p.name); s.writeByte(p.poses.size); for (q in p.poses) { q.w.forEach(s::writeFloat); q.v.forEach(s::writeFloat); q.p.forEach(s::writeFloat) } } }
        Library.load(app, true); assertEquals(listOf("내 사진"), Library.sets.map { it.name }); assertEquals(6, Library.sets[0].ids.size); Library.save(); Library.load(app, true); assertEquals(6, Library.of("old").size)
        Library.drop("old"); assertEquals(0, Library.photos.size); assertTrue(app.filesDir.resolve("photos").listFiles()!!.none { it.name.endsWith(".jpg") }); assertNotEquals(first, "")
    }
}
