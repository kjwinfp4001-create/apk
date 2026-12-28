package com.example.jogyo

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.FixMethodOrder
import org.junit.runners.MethodSorters
import java.io.File

@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PhoneTest {
    private val ins = InstrumentationRegistry.getInstrumentation(); private val c = ins.targetContext
    private fun log(m: String) { android.util.Log.i("PHONE", m) }
    private fun put(n: String) = File(c.filesDir, n).also { f -> ins.context.assets.open(n).use { i -> f.outputStream().use { i.copyTo(it) } } }
    private fun open() = ins.startActivitySync(android.content.Intent(c, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
    @Test fun a_song() {
        val a = open(); val v = Media.mono22(Media.decode(c, Uri.fromFile(put("me.mp3")), 600) {}); Dsp.writeWav(File(c.filesDir, "me.wav"), listOf(v), Engine.SR); val out = File(c.filesDir, "song.wav"); val t = System.currentTimeMillis()
        a.makeSong(Uri.fromFile(put("song.mp3")), JSONObject("{\"calm\":0.6}"), out) { _, _ -> }; val r = Dsp.readWav(out); val m = Dsp.rms(r.first[0], 4410).maxOf { it }; log("AI song ${r.first[0].size / 44100}s took ${(System.currentTimeMillis() - t) / 1000}s rms $m"); check(m > .02f)
    }
    @Test fun b_duet() {
        val a = open(); val u = Uri.fromFile(put("song.mp3")); val (s, sr) = Media.decode(c, u, 360) {}; val d = sr / 5; val take = File(c.cacheDir, "t.wav"); Dsp.writeWav(take, listOf(FloatArray(s[0].size) { if (it < d) 0f else s[0][it - d] * .5f }), sr)
        val out = File(c.filesDir, "song.wav"); val t = System.currentTimeMillis(); a.makeDuet(u, take, JSONObject("{}"), out) { _, _ -> }; val m = Dsp.rms(Dsp.readWav(out).first[0], 4410).maxOf { it }; log("duet took ${(System.currentTimeMillis() - t) / 1000}s rms $m"); check(m > .02f)
    }
    @Test fun c_talk() {
        val a = open(); put("ref.wav").copyTo(File(c.filesDir, "style0.wav"), true); c.getSharedPreferences("s", 0).edit().putString("style0", ins.context.assets.open("ref.txt").reader().readText()).commit()
        val out = File(c.filesDir, "talk_test.wav"); var t = 0L; var last = ""; a.makeTalk("안녕하세요. 오늘 점심에는 뭐 먹을까요?", 0, .8f, out) { m, p -> if (m != last) { last = m; t = System.currentTimeMillis(); log("step $m $p") } }
        val r = Dsp.readWav(out); val s = r.first[0].size / 24000f; val m = Dsp.rms(r.first[0], 2400).maxOf { it }; log("talk ${s}s took ${(System.currentTimeMillis() - t) / 1000}s rms $m"); check(s in 1.2f..9f && m > .02f)
    }
    @Test fun d_long() {
        val a = open(); val (x, sr) = Media.decode(c, Uri.fromFile(put("long.mp3")), 600) {}; log("long file ${x[0].size / sr}s"); var t = System.currentTimeMillis()
        for (n in 0..1) { a.setStyle(1, x[0], sr, null, n) { _, _ -> }; val f = File(c.filesDir, "style1.wav"); val w = c.getSharedPreferences("s", 0).getString("style1", "")!!; log("part $n ${(f.length() - 44) / 48000f}s took ${(System.currentTimeMillis() - t) / 1000}s text $w"); t = System.currentTimeMillis(); check((f.length() - 44) / 48000 in 4..14 && w.length > 8) }
        fun mem() = android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }.let { "native ${it.nativePss / 1024}MB total ${it.totalPss / 1024}MB" }
        log("before talk ${mem()}"); for (q in 0..1) { t = System.currentTimeMillis(); a.makeTalk("내일 비가 온다고 하니까 우산을 꼭 챙겨서 나가세요.", 0, .8f, File(c.filesDir, "talk_test3.wav")) { _, _ -> }; log("talk again $q ${System.currentTimeMillis() - t}ms ${mem()}") }
        a.makeTalk("오늘 점심에는 뭐 먹을까요?", 1, .8f, File(c.filesDir, "talk_test2.wav")) { _, _ -> }
        // 녹음과 전혀 다른 글이 저장돼 있어도 스스로 바로잡고 쓴 글대로 말하는지
        val sp = c.getSharedPreferences("s", 0); sp.edit().putString("style0", "어제 친구랑 밥 먹으러 갔는데, 생각보다 맛있어서 깜짝 놀랐어. 다음에 또 같이 가자고 했더니 좋대.").commit()
        a.makeTalk("이번 주말에 같이 영화 보러 갈래? 재미있는 거 새로 나왔대.", 0, .8f, File(c.filesDir, "talk_test4.wav")) { _, _ -> }; log("wrong text fixed: ${sp.getString("style0", "")} note ${a.note}"); check("친구랑" !in sp.getString("style0", "")!!)
        a.runOnUiThread { a.web.reload() }; Thread.sleep(2000)
    }
}
