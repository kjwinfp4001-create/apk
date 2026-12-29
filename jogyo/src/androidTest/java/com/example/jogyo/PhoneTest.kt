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
    private val sp = c.getSharedPreferences("s", 0)
    private fun dir(n: String) = File(c.filesDir, n)
    @Test fun a_move() { // 2.3 에서 올라온 녹음이 모델로 옮겨지는지
        val a = open(); Thread.sleep(1500); dir("voices").listFiles()?.forEach { it.deleteRecursively() }
        put("ref.wav").copyTo(dir("style0.wav"), true); Dsp.writeWav(dir("me.wav"), listOf(Media.mono22(Media.decode(c, Uri.fromFile(put("me.mp3")), 600) {})), Engine.SR); put("ref.wav").copyTo(dir("talk_1700000000000.wav"), true)
        sp.edit().putBoolean("moved", false).putString("style0", "어제 친구랑 밥 먹으러 갔는데, 생각보다 맛있어서 깜짝 놀랐어.").putString("talk_1700000000000", "옛날 말").commit(); a.migrate(); a.migrate()
        val m = a.voices.list(); check(m.size == 1 && a.voices.meta(m[0]).getString("n") == "평소 목소리" && File(m[0], "full.wav").exists() && a.voices.talks(m[0]).size == 1 && !dir("me.wav").exists() && !dir("style0.wav").exists()); log("moved ${a.voices.json().toString().replace(Regex("\\[[0-9,]+\\]"), "[]")}")
        // 옮겨 온 글이 녹음과 달라도 스스로 바로잡는지
        a.makeTalk("이번 주말에 같이 영화 보러 갈래? 재미있는 거 새로 나왔대.", m[0], .8f, dir("talk_test4.wav")) { _, _ -> }; val t = a.voices.meta(m[0]).getString("text"); log("fixed text $t"); check("친구랑" !in t)
    }
    @Test fun b_learn() {
        val a = open(); val (x, sr) = Media.decode(c, Uri.fromFile(put("long.mp3")), 600) {}; a.voices.begin(Dsp.resample(x[0], sr, Talker.SR)); val d = a.voices.draft
        for (n in 0..1) { val t = System.currentTimeMillis(); a.learn { _, _ -> }; val o = a.voices.meta(d); val e = (0..4).map { (File(d, "ex$it.wav").length() - 44) / 48000f }; log("learn $n ${(System.currentTimeMillis() - t) / 1000}s ${o.getInt("sec")}s part ${o.getInt("nth")}/${o.getInt("parts")} ex $e text ${o.getString("text")}"); check(o.getBoolean("ex") && e.all { it in .08f..2.5f }) }
        File(d, "ex.wav").copyTo(dir("talk_test.wav"), true); val m = a.voices.store(" 시험 모델 "); check(a.voices.list()[0] == m && a.voices.meta(m).getString("n") == "시험 모델" && !d.exists() && !a.voices.free("시험 모델"))
        for ((i, s) in listOf("오늘 점심에는 뭐 먹을까요?", "내일 비가 온다고 하니까 우산을 꼭 챙겨서 나가세요.").withIndex()) { val t = System.currentTimeMillis(); val f = File(m, "talk_${t}.wav"); a.makeTalk(s, m, .8f, f) { _, _ -> }; a.voices.addTalk(m, f, s); f.copyTo(dir("talk_test${i + 2}.wav"), true); log("talk $i ${System.currentTimeMillis() - t}ms") }
        check(a.voices.talks(m).size == 2)
    }
    @Test fun c_song() {
        val a = open(); val out = dir("song.wav"); val u = Uri.fromFile(put("song.mp3")); var t = System.currentTimeMillis()
        a.makeSong(u, JSONObject().put("model", a.voices.list()[0].name), out) { _, _ -> }; var m = Dsp.rms(Dsp.readWav(out).first[0], 4410).maxOf { it }; log("AI song took ${(System.currentTimeMillis() - t) / 1000}s rms $m"); check(m > .02f); out.copyTo(dir("song_test.wav"), true)
        val (s, sr) = Media.decode(c, u, 360) {}; val d = sr / 5; val take = File(c.cacheDir, "t.wav"); Dsp.writeWav(take, listOf(FloatArray(s[0].size) { if (it < d) 0f else s[0][it - d] * .5f }), sr)
        t = System.currentTimeMillis(); val lag = a.makeDuet(u, take, JSONObject("{}"), out) { _, _ -> }; m = Dsp.rms(Dsp.readWav(out).first[0], 4410).maxOf { it }; log("duet took ${(System.currentTimeMillis() - t) / 1000}s rms $m lag $lag"); check(m > .02f && lag in .17f..23f / 100)
        // 화면이 진짜 상태를 받아 그리는지
        val l = java.util.concurrent.CountDownLatch(1); var r = ""; a.runOnUiThread { a.web.reload() }; Thread.sleep(3500); a.runOnUiThread { a.web.evaluateJavascript("document.getElementById('lh').textContent+'|'+document.getElementById('mn').textContent+'|'+document.querySelectorAll('.t').length") { r = it; l.countDown() } }; l.await(10, java.util.concurrent.TimeUnit.SECONDS); log("screen $r"); check("2개" in r && ("시험 모델" in r || "평소 목소리" in r))
    }
    @Test fun d_lang() { // 외국어 녹음으로 만든 모델: 자동(영어) / 목소리 색만
        val a = open(); val (x, sr) = Media.decode(c, Uri.fromFile(put("en.mp3")), 600) {}
        for (etc in listOf(false, true)) { a.voices.begin(Dsp.resample(x[0], sr, Talker.SR)); a.learn(etc) { _, _ -> }; val o = a.voices.meta(a.voices.draft); log("lang etc=$etc ${o.getString("lang")} ex ${o.getBoolean("ex")} ${o.getString("text")}"); check(o.getString("lang") == if (etc) "etc" else "en")
            val m = a.voices.store("외국어 $etc"); for ((i, s) in listOf("내일 비가 온다고 하니까 우산을 꼭 챙겨서 나가세요.", "It will rain tomorrow, so please take your umbrella.").withIndex()) { val f = dir("lang_${if (etc) 1 else 0}$i.wav"); a.makeTalk(s, m, .8f, f) { _, _ -> }; log("lang talk $etc $i ${(f.length() - 44) / 48000f}s"); check(f.length() > 48000) } }
    }
    @Test fun e_keep() { // 만든 노래가 목록에 계속 쌓이는지, m4a 가 원래 소리와 같은지, 예전 노래 옮기기, 지우기
        val a = open(); Thread.sleep(8000); check(!dir("song.wav").exists() && a.voices.songs(a.voices.duet).length() == 1); a.voices.duet.deleteRecursively() // 켤 때 스스로 옮겼는지
        val m = a.voices.list()[0]; val w = Dsp.readWav(dir("song_test.wav")).first; dir("song_test.wav").copyTo(dir("song.wav"), true); a.oldSong(); a.oldSong()
        var j = a.voices.songs(a.voices.duet); check(j.length() == 1 && !dir("song.wav").exists() && j.getJSONObject(0).getString("t") == "전에 만든 노래")
        val f = File(a.voices.duet, j.getJSONObject(0).getString("id").substringAfterLast('/') + ".m4a"); val (x, sr) = Media.decode(c, Uri.fromFile(f), 360) {}; fun same(d: Int, from: Int, to: Int, st: Int): Double { var ab = 0.0; var aa = 1e-9; var bb = 1e-9; for (i in from until to step st) { val g = w[0][i]; val h = x[0].getOrElse(i + d) { 0f }; ab += g * h; aa += g * g; bb += h * h }; return ab / kotlin.math.sqrt(aa * bb) }
        val lag = (-2500..2500).maxByOrNull { same(it, 88200, 176400, 7) }!!; val sec = (0 until w[0].size / 44100 - 1).map { same(lag, it * 44100, (it + 1) * 44100, 1) }
        log("m4a ${f.length() / 1000}KB wav ${dir("song_test.wav").length() / 1000}KB len ${x[0].size / sr.toFloat()}/${w[0].size / 44100f} lag $lag same ${sec.minOf { it }} all ${same(lag, 44100, w[0].size - 44100, 1)}"); check(sec.minOf { it } > .97 && kotlin.math.abs(lag) < 2400 && kotlin.math.abs(x[0].size / sr.toFloat() - w[0].size / 44100f) < .15f)
        val u = Uri.fromFile(put("song.mp3")); val t = System.currentTimeMillis(); val s = a.songInto(m, u, "시험 노래", { _, _ -> }) { a.makeSong(u, JSONObject().put("model", m.name), it) { _, _ -> } }; log("song into model ${(System.currentTimeMillis() - t) / 1000}s ${s.name}")
        for (i in 1..24) { val g = a.voices.newSong(m); s.copyTo(g); a.voices.addSong(m, g, "복사 $i", 12); val k = File(m, "talk_${1800000000000L + i}.wav"); dir("talk_test.wav").copyTo(k, true); a.voices.addTalk(m, k, "말 $i") }
        val o = a.voices.json().getJSONObject(0); j = o.getJSONArray("s"); check(j.length() == 25 && j.getJSONObject(24).getString("t") == "시험 노래" && j.getJSONObject(24).getInt("s") in 11..13 && o.getJSONArray("t").length() >= 24); a.voices.drop(s); check(a.voices.songs(m).length() == 24 && !s.exists()); log("keep ok ${o.getInt("mb")}MB talks ${o.getJSONArray("t").length()}")
        val l = java.util.concurrent.CountDownLatch(1); var r = ""; a.runOnUiThread { a.web.reload() }; Thread.sleep(3500); a.runOnUiThread { a.web.evaluateJavascript("document.querySelector('#pick button').click();document.querySelectorAll('#songs .t').length+'|'+document.querySelectorAll('#duets .t').length+'|'+(document.querySelector('#songs [data-more]')||{}).textContent+'|'+document.getElementById('mn').textContent") { r = it; l.countDown() } }; l.await(10, java.util.concurrent.TimeUnit.SECONDS); log("screen $r"); check("8|1|" in r && "24개" in r)
    }
    @Test fun f_pick() { // 3개 만들어서 고르기: 셋 다 말이 되는지, 하나만 남는지, 중간에 멈춰도 만든 건 남는지
        val a = open(); val m = a.voices.list().first { a.voices.meta(it).getString("n") == "시험 모델" }; val s = "내일 비가 온다고 하니까 우산을 꼭 챙겨서 나가세요."; val n0 = a.voices.talks(m).size; val t = System.currentTimeMillis()
        a.talkInto(m, s, .8f, 3) { _, _ -> }; val p = a.voices.picks(m); log("pick 3 in ${(System.currentTimeMillis() - t) / 1000}s ${p.map { (it.length() - 44) / 48000f }}"); check(p.size == 3 && p.all { it.length() > 48000 } && a.voices.talks(m).size == n0 + 3); p.forEachIndexed { i, f -> f.copyTo(dir("pick_$i.wav"), true) }; check(!p[0].readBytes().contentEquals(p[1].readBytes()))
        fun js(q: String): String { val l = java.util.concurrent.CountDownLatch(1); var r = ""; a.runOnUiThread { a.web.evaluateJavascript(q) { r = it; l.countDown() } }; l.await(10, java.util.concurrent.TimeUnit.SECONDS); return r }
        a.runOnUiThread { a.web.reload() }; Thread.sleep(6000); js("[...document.querySelectorAll('#pick button')].find(b=>b.textContent.includes('시험 모델')).click()"); val k = js("document.querySelectorAll('#picks .t').length"); js("document.querySelectorAll('#picks [data-a=keep]')[1].click()"); Thread.sleep(3000)
        val k2 = js("document.querySelectorAll('#picks .t').length"); log("pick screen $k → $k2 left ${a.voices.talks(m).size - n0}"); check(k == "3" && k2 == "0" && a.voices.talks(m).size == n0 + 1 && p[1].exists() && !p[0].exists() && !p[2].exists())
        val h = MainActivity::class.java.getDeclaredField("halt").also { it.isAccessible = true }; try { a.talkInto(m, s, .8f, 3) { _, q -> if (q > .4f) h.setBoolean(a, true) }; check(false) } catch (e: Engine.Stopped) {} finally { h.setBoolean(a, false) }; log("stopped left ${a.voices.talks(m).size - n0 - 1}"); check(a.voices.talks(m).size == n0 + 2 && a.voices.picks(m).isEmpty())
    }
    @Test fun g_key() { // 키 낮추기: 목소리와 반주가 같이 4칸 내려가고 길이는 그대로인지, 자동도 되는지
        val a = open(); val m = a.voices.list().first { a.voices.meta(it).getString("n") == "시험 모델" }; val u = Uri.fromFile(put("song.mp3")); val e = ArrayList<Float>()
        for (k in listOf(0, -4, Engine.AUTO)) { val t = System.currentTimeMillis(); val f = a.songInto(m, u, "키 $k", { _, _ -> }) { a.makeSong(u, JSONObject().put("model", m.name).put("oct", 1).put("key", k), it) { _, _ -> } }; val (x, sr) = Media.decode(c, Uri.fromFile(f), 360) {}
            val y = Dsp.resample(x[0], sr, 44100); val v = a.newEngine().separate(y, y.copyOf()) {}; val p = Dsp.median(Singer.at50(v[0], 44100)); e.add(p); log("key $k ${(System.currentTimeMillis() - t) / 1000}s len ${x[0].size / sr.toFloat()} pitch $p note ${a.note} rms ${Dsp.rms(y, 4410).average()}"); f.copyTo(dir("key_${kotlin.math.abs(k)}.m4a"), true) }
        val d = 12 * kotlin.math.log2(e[1] / e[0]); log("key moved $d"); check(d in -4.7f..-3.3f)
        // 아주 높은 노래(두 배 빨리 돌린 것): 자동이 알아서 낮추는지
        val (s, r) = Media.decode(c, u, 360) {}; val w = File(c.cacheDir, "high.wav"); Dsp.writeWav(w, s.map { Dsp.resample(it, r * 2, 44100) }, 44100); val t = System.currentTimeMillis()
        val f = a.songInto(m, Uri.fromFile(w), "높은 노래", { _, _ -> }) { a.makeSong(Uri.fromFile(w), JSONObject().put("model", m.name).put("oct", 1).put("key", Engine.AUTO), it) { _, _ -> } }; log("high ${(System.currentTimeMillis() - t) / 1000}s note ${a.note}"); f.copyTo(dir("key_high.m4a"), true); check("낮췄어" in a.note)
    }
    @Test fun h_follow() { // 말투 따라 하기: 길이·억양·말이 들려준 것과 같은지, 배경 지우기도 되는지, 긴 글을 이어 말하는지
        val a = open(); val m = a.voices.list().first { a.voices.meta(it).getString("n") == "시험 모델" }; val (r, sr) = Dsp.readWav(put("ref.wav")); val x = Dsp.resample(r[0], sr, Talker.SR); Dsp.writeWav(dir("say.wav"), listOf(x), Talker.SR); val f0 = Singer.at50(x, Talker.SR)
        val l = Listener(File(a.ears.dir, "listen.onnx"), File(a.ears.dir, "listen-tokens.txt"), 4); val want = l.text(x, Talker.SR); val n0 = a.voices.talks(m).size
        for (cl in listOf(false, true)) { val t = System.currentTimeMillis(); a.followInto(m, cl) { _, _ -> }; val o = a.voices.talks(m); val f = m.listFiles()!!.filter { it.name.startsWith("talk_") && it.name.endsWith(".wav") }.maxByOrNull { it.name.filter(Char::isDigit).toLong() }!!; val y = Dsp.readWav(f).first[0]; val g = Singer.at50(y, Talker.SR); val got = l.text(y, Talker.SR); val s = Listener.same(want, got)
            log("follow clean=$cl ${(System.currentTimeMillis() - t) / 1000}s len ${y.size / 24000f}/${x.size / 24000f} pitch ${Dsp.median(f0)} → ${Dsp.median(g)} same $s heard $got n ${o.size}"); check(kotlin.math.abs(y.size - x.size) < 4800 && s > .6f); f.copyTo(dir("follow_$cl.wav"), true) }
        check(a.voices.talks(m).size == n0 + 2); val long = "야, 나 오늘 진짜 웃긴 일 있었어. 아침에 버스를 탔는데 사람이 너무 많은 거야. 그래서 겨우 서 있었는데, 옆에 있던 아저씨가 갑자기 노래를 부르기 시작했어."
        val t = System.currentTimeMillis(); val f = dir("long_talk.wav"); a.makeTalk(long, m, .8f, f) { _, _ -> }; val y = Dsp.readWav(f).first[0]; val got = l.text(y, Talker.SR); l.close(); log("long talk ${(System.currentTimeMillis() - t) / 1000}s len ${y.size / 24000f} same ${Listener.same(long, got)} $got"); check(Listener.same(long, got) > .6f)
    }
    @Test fun i_style() { // 말투 저장: 느린 말투를 저장하면 같은 글도 느려지는지, 다른 사람 목소리도 되는지, 화면에서 고르고 지워지는지
        val a = open(); val m = a.voices.list().first { a.voices.meta(it).getString("n") == "시험 모델" }; val (r, sr) = Dsp.readWav(put("ref.wav")); val x = Dsp.resample(r[0], sr, Talker.SR); Dsp.writeWav(dir("say.wav"), listOf(x), Talker.SR); a.voices.styles(m).let { check(it.length() == 0) }
        val f = a.styleInto(m, "신남", false, false) { _, _ -> }; val g = a.styleInto(m, "남의 말투", false, true) { _, _ -> }; log("styles ${a.voices.styles(m)} text ${a.voices.style(f)?.getString("text")}"); check(a.voices.styles(m).length() == 2)
        try { a.styleInto(m, "신남", false, false) { _, _ -> }; check(false) } catch (e: IllegalArgumentException) { log("same name: ${e.message}") }
        val s = "내일 비가 온다고 하니까 우산을 꼭 챙겨서 나가세요."; val l = Listener(File(a.ears.dir, "listen.onnx"), File(a.ears.dir, "listen-tokens.txt"), 4)
        for (q in listOf(f, g)) { val t = System.currentTimeMillis(); a.talkInto(m, s, .8f, 1, q) { _, _ -> }; val o = a.voices.talks(m).first(); val y = Dsp.readWav(o).first[0]; val w = l.text(y, Talker.SR); log("style talk ${q.name} ${(System.currentTimeMillis() - t) / 1000}s len ${y.size / 24000f} heard $w list ${a.voices.meta(m).getJSONObject("talks").getString(o.name)}"); check(Listener.same(s, w) > .6f) }; l.close()
        fun js(q: String): String { val c = java.util.concurrent.CountDownLatch(1); var z = ""; a.runOnUiThread { a.web.evaluateJavascript(q) { z = it; c.countDown() } }; c.await(10, java.util.concurrent.TimeUnit.SECONDS); return z }
        a.runOnUiThread { a.web.reload() }; Thread.sleep(6000); js("[...document.querySelectorAll('#pick button')].find(b=>b.textContent.includes('시험 모델')).click()"); val k = js("[...document.querySelectorAll('#sty button')].map(b=>b.textContent).join('|')"); js("document.querySelectorAll('#sty button')[1].click();document.getElementById('styd').click();document.getElementById('styd').click()"); Thread.sleep(2000); val k2 = js("[...document.querySelectorAll('#sty button')].map(b=>b.textContent).join('|')")
        log("style screen $k → $k2"); check("신남" in k && "남의 말투" in k && "신남" !in k2 && !f.exists() && g.exists())
    }
}
