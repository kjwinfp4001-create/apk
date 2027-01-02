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
    private fun file(n: String) = File(app.cacheDir, n).also { f -> ins.context.assets.open(n).use { i -> f.outputStream().use { i.copyTo(it) } } }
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
    private fun load() { if (Library.photos.size >= 6) return; ui { a.bring(listOf(Uri.fromFile(file("photos.zip"))), true) }; till("등록", 180_000) { Importer.state?.running == false } }

    @Test fun a_처음화면과_ZIP등록() {
        start(); shot("01-home")
        tap("카메라 시작"); assertTrue("사진 없이 카메라로 가면 안 됨", has("ZIP 파일 넣기"))
        ui { a.bring(listOf(Uri.fromFile(file("broken.zip"))), true) }; till("깨진 ZIP") { Importer.state?.running == false }; till("깨진 ZIP 안내") { has("ZIP을 못 엶") }
        val t = SystemClock.elapsedRealtime(); load(); val s = Importer.state!!
        say("등록 ${s.added} 포즈없음 ${s.noPose} 깨짐 ${s.broken} 오류 ${s.error}, ${SystemClock.elapsedRealtime() - t}ms, 이름 ${Library.photos.map { it.name }}")
        assertEquals(6, s.added); assertEquals(1, s.noPose); assertEquals(1, s.broken); assertNull(s.error)
        assertTrue(Library.photos.any { it.name == "공 받기.jpg" })
        val e = BitmapFactory.decodeFile(Library.full(Library.photos.first { it.name == "뛰기.jpg" }.id).path); say("방향 바로잡은 크기 ${e.width}x${e.height}")
        till("안내") { has("6장 등록") }; shot("02-photos")
        ui { a.bring(listOf(Uri.fromFile(file("photos.zip"))), true) }; till("다시 등록") { Importer.state?.running == false }; assertEquals(6, Library.photos.size)
    }

    @Test fun b_장면마다_맞는사진을찾는지() {
        start(); load(); val keys = Library.photos.map { it.key }; var ok = 0; var n = 0; var wrong = 0
        val name = mapOf("294" to "옆으로 팔", "395" to "전화", "415" to "숙이기", "474" to "공 받기", "564" to "뛰기", "589" to "던지기", "428" to "")
        for ((k, want) in name) for (v in listOf("o", "dark", "far", "tiltl", "tiltr", "flip")) Tracker(app, true).use { t ->
            val b = bmp("${k}_$v"); var p: Pose? = null; val t0 = SystemClock.elapsedRealtime(); for (i in 0..4) p = t.track(b, i * 50L); val ms = (SystemClock.elapsedRealtime() - t0) / 5
            val m = p?.mirror(); val best = keys.map { q -> q.id to (p?.let { x -> q.poses.maxOf { Matcher.score(it, x, m) } } ?: 0f) }.maxBy { it.second }; val got = Library.find(best.first)!!.name.removeSuffix(".jpg")
            say("$k $v → $got ${best.second.toInt()}% (한 장 ${ms}ms)")
            if (want == "") { if (best.second >= 60) wrong++ } else { n++; if (got == want && best.second >= 60) ok++ else if (got != want && best.second >= 60) wrong++ }
            Unit
        }
        say("맞음 $ok/$n, 엉뚱한 사진 $wrong"); assertTrue("맞음 $ok/$n", ok >= n * .8); assertTrue("엉뚱 $wrong", wrong <= 2)
    }

    /** 어떤 모델·기준이 제일 잘 맞는지 비교 (실험용) */
    @Test fun g_모델비교() {
        start(); load()
        val name = mapOf("294" to "옆으로 팔", "395" to "전화", "415" to "숙이기", "474" to "공 받기", "564" to "뛰기", "589" to "던지기", "428" to "")
        for (model in listOf("lite", "full")) for (sure in listOf(.5f, .3f)) { var ok = 0; var n = 0; var wrong = 0; var time = 0L; val bad = ArrayList<String>()
            for ((k, want) in name) for (v in listOf("o", "dark", "far", "tiltl", "tiltr", "flip", "half")) { if (v == "half" && k in listOf("415", "428")) continue
                Tracker(app, true, model, sure).use { t ->
                    val b = bmp("${k}_$v"); var p: Pose? = null; val t0 = SystemClock.elapsedRealtime(); for (i in 0..4) p = t.track(b, i * 50L); time += (SystemClock.elapsedRealtime() - t0) / 5
                    val m = p?.mirror(); val all = Library.photos.map { q -> q.name.removeSuffix(".jpg") to (p?.let { x -> q.poses.maxOf { Matcher.score(it, x, m) } } ?: 0f) }; val best = all.maxBy { it.second }; n++
                    val good = if (want == "") best.second < 60 else best.first == want && best.second >= 60
                    if (good) ok++ else { if (best.second >= 60) wrong++; bad += "${k}_$v:" + (if (p == null) "사람없음" else "${best.first}${best.second.toInt()} 정답${all.firstOrNull { it.first == want }?.second?.toInt()} 팔다리${Matcher.LIMBS.count { it.on(p!!) }} 키${"%.2f".format(p!!.size())}") }
                    Unit
                } }
            say("비교 $model $sure 맞음 $ok/$n 엉뚱 $wrong 평균 ${time / n}ms | " + bad.joinToString(" / ")) }
        for (q in Library.photos) say("등록 ${q.name} 사람 ${q.poses.size} 키 ${q.poses.map { "%.2f".format(it.size()) }} 팔다리 ${q.poses.map { x -> Matcher.LIMBS.count { it.on(x) } }}")
    }

    @Test fun c_이초뒤에_사진이뜬다() {
        start(); load(); ui { if (a.top !is PhotosScreen) a.open(PhotosScreen(a)) }; tap("카메라 시작")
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
        start(); load(); ui { if (a.top !is PhotosScreen) a.open(PhotosScreen(a)) }; tap("카메라 시작"); tap("설정"); shot("08-settings")
        tap("1초 늘리기"); tap("1초 늘리기"); assertEquals(4, Prefs.wait); tap("좌우 반대도 인정"); assertFalse(Prefs.flip); tap("후면"); assertFalse(Prefs.front)
        ui { Prefs.need = 95; a.goBack() }; now = bmp("428_o"); till("기준 95") { has("95%부터 일치") }
        ui { Prefs.need = 60 }; now = bmp("564_o"); till("일치") { has("초 후 사진") }; val t0 = SystemClock.elapsedRealtime(); till("4초 뒤", 20_000) { opened() != null }
        val ms = SystemClock.elapsedRealtime() - t0; say("4초 설정 → ${ms}ms"); assertTrue("$ms", ms in 3500..5500)
    }

    @Test fun e_진짜카메라가_켜진다() {
        start(false); load(); ui { if (a.top !is PhotosScreen) a.open(PhotosScreen(a)) }; tap("카메라 시작")
        till("카메라 인식", 60_000) { has("안 보임") || has("가장 비슷한") }; Thread.sleep(1500); shot("09-real")
        for (s in listOf("후면", "전면")) { tap("설정"); tap(s); ui { a.goBack() }; till("$s 카메라", 60_000) { has("안 보임") || has("가장 비슷한") }; assertFalse(has("못 켬")) }
    }

    @Test fun f_사진보기와삭제() {
        start(); load(); ui { if (a.top !is PhotosScreen) a.open(PhotosScreen(a)) }; val n = Library.photos.size
        ui { a.open(PhotoScreen(a, Library.photos.first())) }; shot("10-view"); tap("삭제"); assertEquals(n - 1, Library.photos.size); till("장수") { has("사진 ${n - 1}장") }
        ui { Library.delete(Library.photos.map { it.id }.toSet()) }
    }
}
