package com.example.jogyo

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.media.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.*
import org.json.JSONObject
import java.io.File
import java.nio.channels.FileChannel
import java.util.Locale
import java.util.concurrent.*
import org.json.JSONArray

class MainActivity : Activity() {
    lateinit var web: WebView
    private val job = Executors.newSingleThreadExecutor()
    @Volatile private var engine: Engine? = null
    @Volatile private var busy = false
    @Volatile private var recording = false
    private var song: Uri? = null
    private var player: MediaPlayer? = null
    @Volatile private var halt = false
    /** 말하기 AI 는 한 번 켜면 3분 동안 켜 두고, 안 쓰거나 메모리가 모자라면 내려놓음 (job 줄에서만 만짐) */
    private var talker: Talker? = null
    private val ui = Handler(Looper.getMainLooper())
    private val rest = Runnable { dropTalker() }
    private fun dropTalker() { if (!job.isShutdown) job.execute { talker?.close(); talker = null } }
    private val threads get() = Runtime.getRuntime().availableProcessors().let { if (it >= 6) 4 else (it - 1).coerceAtLeast(2) }
    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); @Suppress("DEPRECATION") if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE) dropTalker() }
    @Volatile private var taking = false
    private val take get() = File(filesDir, "take.wav")
    private val pack by lazy { Pack(File(filesDir, "talk")) }
    val ears by lazy { Pack(File(filesDir, "ears"), "ears") }
    private val sings by lazy { Pack(File(filesDir, "sing"), "sing") }
    val voices by lazy { Voices(File(filesDir, "voices")) }
    @Volatile private var kind = ""
    private val prefs by lazy { getSharedPreferences("s", 0) }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        web = WebView(this); setContentView(web); web.settings.javaScriptEnabled = true; web.settings.domStorageEnabled = true
        web.setOnApplyWindowInsetsListener { v, i -> if (Build.VERSION.SDK_INT >= 30) { val q = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime()); (v.layoutParams as android.view.ViewGroup.MarginLayoutParams).let { m -> m.setMargins(q.left, q.top, q.right, q.bottom); v.layoutParams = m }; WindowInsets.CONSUMED } else i }
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        job.execute { try { migrate(); oldSong() } catch (e: Exception) { android.util.Log.e("jogyo", "옮기기 실패", e) }; state() }; web.addJavascriptInterface(Js(), "A"); web.loadUrl("file:///android_asset/index.html")
    }
    override fun onDestroy() { recording = false; taking = false; halt = true; engine?.stop = true; stopPlay(); ui.removeCallbacks(rest); job.execute { talker?.close(); talker = null }; job.shutdown(); super.onDestroy() }
    fun ev(n: String, vararg p: Pair<String, Any?>) { val o = JSONObject(); o.put("n", n); p.forEach { o.put(it.first, it.second) }; runOnUiThread { if (!isDestroyed) web.evaluateJavascript("ev($o)", null) } }
    private fun name(u: Uri) = try { contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } } catch (_: Exception) { null } ?: "고른 파일"
    private fun title(u: Uri) = name(u).substringBeforeLast('.').ifBlank { "노래" }
    private fun state() { val d = voices.meta(voices.draft); val on = File(voices.draft, "src.wav").exists()
        ev("state", "busy" to busy, "kind" to kind, "models" to voices.json(), "draft" to if (on) JSONObject().put("ok", d.optBoolean("ok")).put("ex", d.optBoolean("ex")).put("sec", d.optInt("sec")).put("w", d.optJSONArray("w")).put("parts", d.optInt("parts")).put("nth", d.optInt("nth")).put("l", d.optString("lang")) else null,
            "needMb" to (if (pack.ready()) 0 else pack.leftMb()) + (if (ears.ready()) 0 else ears.leftMb()), "singMb" to (if (sings.ready()) 0 else sings.leftMb()), "song" to song?.let { name(it) }, "say" to (if (sayWav.exists()) ((sayWav.length() - 44) / 48000).toInt().coerceAtLeast(1) else 0), "sayName" to prefs.getString("sayName", ""), "duets" to voices.songs(voices.duet), "duetMb" to voices.mb(voices.duet), "take" to if (take.exists()) (take.length() - 44) / 88200 else 0, "takeSong" to prefs.getString("takeSong", "")) }

    /** 2.3 까지의 말투 녹음·만든 말·노래용 목소리를 모델로 옮김 (한 번만) */
    fun migrate() {
        if (prefs.getBoolean("moved", false)) return; val me = File(filesDir, "me.wav"); var first: File? = null
        for ((k, n) in listOf("차분한 목소리", "신난 목소리", "평소 목소리").withIndex()) {
            val i = 2 - k; val f = File(filesDir, "style$i.wav"); val t = prefs.getString("style$i", "")!!; if (!f.exists() || t.isBlank()) continue
            val x = Dsp.readWav(f).first[0]; val d = voices.make(n); voices.put(d, JSONObject().put("n", n).put("text", t).put("sec", x.size / Talker.SR).put("w", Voices.wave(x)).put("ok", true)); File(filesDir, "style$i.wav.ctx").delete(); f.renameTo(File(d, "voice.wav")); if (me.exists()) me.copyTo(File(d, "full.wav"), true); first = d
        }
        val old = (filesDir.listFiles { f -> f.name.startsWith("talk_") && f.name.endsWith(".wav") } ?: emptyArray()).sortedBy { it.name }
        first?.let { d -> for (f in old) { val g = File(d, f.name); val t = prefs.getString(f.nameWithoutExtension, "")!!; if (f.renameTo(g)) voices.addTalk(d, g, t) } }
        if (first == null && me.exists()) { val (c, sr) = Dsp.readWav(me); voices.begin(Dsp.resample(c[0], sr, Talker.SR)) }
        for (i in 0..2) File(filesDir, "long$i.wav").delete(); me.delete(); prefs.edit().putBoolean("moved", true).apply()
    }

    /** 3.3 까지는 마지막 노래 하나만 song.wav 로 남았음 → 노래 목록으로 옮김 */
    fun oldSong() { val w = File(filesDir, "song.wav"); if (!w.exists()) return; val (c, sr) = Dsp.readWav(w); val f = voices.newSong(voices.duet); Media.encode(f, c, sr); voices.addSong(voices.duet, f, "전에 만든 노래", c[0].size / sr); w.delete() }

    fun newEngine() = Engine({ n -> assets.openFd(n).use { f -> f.createInputStream().channel.use { it.map(FileChannel.MapMode.READ_ONLY, f.startOffset, f.length) } } }, threads)
    private fun work(kind: String, f: ((String, Float) -> Unit) -> Unit) {
        if (busy || recording || taking) return; busy = true; halt = false; this.kind = kind
        runOnUiThread { stopPlay(); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); try { startForegroundService(Intent(this, WorkService::class.java)) } catch (_: Exception) {} }
        job.execute {
            android.os.Process.setThreadPriority(6) // 화면이 먼저 움직이게 양보
            if (kind == "song") { talker?.close(); talker = null }
            var last = 0L; var lm = ""; val t0 = SystemClock.elapsedRealtime()
            val say = { m: String, p: Float -> val t = SystemClock.elapsedRealtime(); if (m != lm || t - last > 150) { last = t; lm = m; ev("prog", "k" to kind, "m" to m, "p" to p) } }
            val err = try { f(say); null } catch (e: Engine.Stopped) { "멈췄어." } catch (e: OutOfMemoryError) { "메모리가 모자라. 더 짧은 노래로 해 줘." } catch (e: Throwable) { android.util.Log.e("jogyo", "실패", e); if (e is IllegalArgumentException || e is IllegalStateException) e.message ?: "실패했어." else "실패: ${e.javaClass.simpleName} ${e.message}" }
            engine = null; busy = false
            runOnUiThread { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); stopService(Intent(this, WorkService::class.java)) }
            ev("done", "k" to kind, "err" to err, "note" to if (kind != "file") note else "", "s" to (SystemClock.elapsedRealtime() - t0) / 1000); state()
        }
    }
    /** 소리 한 부분을 잘라 크기를 맞추고 양 끝을 부드럽게 */
    private fun cut(y: FloatArray, r: IntArray): FloatArray { val z = y.copyOfRange(r[0], r[1]); val p = z.maxOf { kotlin.math.abs(it) }.coerceAtLeast(1e-3f); val f = Talker.SR / 200; for (i in z.indices) z[i] *= .8f / p * minOf(1f, i / f.toFloat(), (z.size - 1 - i) / f.toFloat()); return z + FloatArray(Talker.SR / 4) }
    /** 넣은 목소리로 모델 만들기: 또렷한 10초 고르기 → 받아 적기 → 가나다라마 말해 보기. 다시 부르면 다음으로 좋은 부분으로 */
    fun learn(etc: Boolean = false, say: (String, Float) -> Unit) {
        val d = voices.draft; check(File(d, "src.wav").exists()) { "먼저 목소리를 넣어 줘." }; val o = voices.meta(d); note = ""; pack.fetch({ halt }, say); ears.fetch({ halt }, say); val m = "학습하는 중"; say(m, .02f)
        val y = Dsp.readWav(File(d, "src.wav")).first[0]; val c = Listener.pick(y, Talker.SR); require(c.isNotEmpty()) { "말소리를 못 찾았어. 더 크고 또렷한 걸로 해 줘." }; val nth = o.optInt("nth", -1) + 1
        Listener(File(ears.dir, "listen.onnx"), File(ears.dir, "listen-tokens.txt"), threads).use { l ->
            var best = FloatArray(0); var t = ""; var at = 0; var lg = "etc"
            if (etc) { at = nth.mod(c.size); best = cut(y, c[at]) } else for (q in c.indices) { if (halt) throw Engine.Stopped(); say(m, .08f + .2f * q / c.size); val i = (nth + q).mod(c.size); val z = cut(y, c[i]); val (w, g) = l.hear(z, Talker.SR, "auto"); android.util.Log.i("jogyo", "받아쓰기 $i ${z.size / Talker.SR}초 $g $w"); if (Listener.clear(w, g, z.size / Talker.SR.toFloat())) { best = z; t = w; at = i; lg = g; break } }
            require(best.isNotEmpty()) { "말이 또렷하게 들리는 부분이 없어. 반주나 잡음이 없는 걸로 하고, 한국어·영어·일본어·중국어가 아니면 \"그 밖의 언어\"를 골라 줘." }; require(best.size > Talker.SR * 3) { "3초 넘게 또렷하게 말해 줘." }; if (halt) throw Engine.Stopped()
            val v = File(d, "new.wav"); File(d, "new.wav.ctx").delete(); Dsp.writeWav(v, listOf(best), Talker.SR); say(m, .3f)
            fun ex() = withTalker { it.example(v, t, { halt }, { q -> l.text(q, Talker.SR) }) { p -> say(m, .35f + .6f * p) } }
            var x = ex()
            if (x == null && lg != "ko" && t.isNotEmpty()) { t = ""; lg = "etc"; x = ex() } // 언어를 잘못 알아들었을 수 있음 → 목소리 색만으로
            // 다 된 다음에 한꺼번에 바꿔 끼움
            File(d, "voice.wav.ctx").delete(); v.renameTo(File(d, "voice.wav")); File(d, "new.wav.ctx").renameTo(File(d, "voice.wav.ctx")); val y5 = x; if (y5 != null) { Dsp.writeWav(File(d, "ex.wav"), listOf(y5), Talker.SR); Voices.five(y5, Talker.SR).first.forEachIndexed { i, r -> Dsp.writeWav(File(d, "ex$i.wav"), listOf(y5.copyOfRange(r[0], maxOf(r[1], r[0] + 240))), Talker.SR) } } else note = " 가나다라마 예시는 또렷하게 못 만들었어. 저장해서 써도 되고, 다시 녹음하면 더 좋아질 수 있어."
            voices.put(d, o.put("ok", true).put("ex", x != null).put("text", t).put("lang", lg).put("sec", (best.size + Talker.SR / 4) / Talker.SR).put("w", Voices.wave(best)).put("nth", at).put("parts", c.size)); say(m, 1f)
        }
    }
    private fun <T> withTalker(f: (Talker) -> T): T { val t = talker ?: Talker(pack.dir, threads).also { talker = it }; try { return f(t) } finally { ui.removeCallbacks(rest); ui.postDelayed(rest, 180_000) } }
    private fun song44(u: Uri, say: (String, Float) -> Unit): List<FloatArray> = Media.decode(this, u, 360) { say("노래 읽는 중", it) }.let { (c, s) -> if (s == 44100) c else c.map { x -> Dsp.resample(x, s, 44100) } }
    /** 노래마다 하나씩: 나눠 둔 목소리와 만들던 부분. 다른 노래를 하면 예전 것은 지움 */
    private fun keep(c: List<FloatArray>): File { var h = 17L; for (x in c) for (i in x.indices step 7) h = h * 31 + x[i].toRawBits(); val r = File(cacheDir, "sing"); val d = File(r, java.lang.Long.toHexString(h) + "_" + c[0].size); r.listFiles()?.forEach { if (it != d) it.deleteRecursively() }; d.mkdirs(); return d }
    private fun write(out: File, c: List<FloatArray>, say: (String, Float) -> Unit) { say("저장하는 중", 1f); if (out.name.endsWith(".m4a")) Media.encode(out, c, 44100) else Dsp.writeWav(out, c, 44100) }
    private fun room() = check(filesDir.usableSpace > 400_000_000) { "저장 공간이 모자라. 안 듣는 노래를 지우거나 400MB 넘게 비워 줘." }
    /** 노래를 만들어 d(모델 또는 직접 부르기)의 목록에 넣음 */
    fun songInto(d: File, u: Uri, title: String, say: (String, Float) -> Unit, make: (File) -> Unit): File { room(); val f = voices.newSong(d); try { make(f) } catch (e: Throwable) { f.delete(); throw e }; val p = MediaPlayer(); val s = try { p.setDataSource(f.path); p.prepare(); p.duration / 1000 } finally { p.release() }; voices.addSong(d, f, title, s); return f }
    fun makeSong(u: Uri, o: JSONObject, out: File, say: (String, Float) -> Unit) {
        val f = File(voices.get(o.optString("model")), "voice.wav"); sings.fetch({ halt }, say); val v = Dsp.readWav(f).let { (x, sr) -> Dsp.resample(x[0], sr, Singer.SR) }; val c = song44(u, say); val calm = o.optDouble("calm", 0.0).toFloat(); val g = SystemClock.elapsedRealtime()
        val e = newEngine().also { engine = it }; val tag = Integer.toHexString("${f.path}/${f.length()}/${f.lastModified()}/$calm/${o.optBoolean("acap")}".hashCode())
        write(out, e.song(c[0], c[1], v, o.optBoolean("acap"), o.optInt("oct"), calm, Singer(sings.dir, threads) { halt || e.stop }, keep(c), tag, o.optInt("key", Engine.AUTO), say), say); android.util.Log.i("jogyo", "고음 거침 ${e.rough} 다시 ${e.again}"); note = (if (e.usedKey < 0) " 키를 ${-e.usedKey}칸 낮췄어." else "") + (if (e.again) " 고음이 갈라져서 더 낮춰 다시 불렀어." else "") + (if (e.usedUp < 0) " 목소리는 한 옥타브 내렸어." else if (e.usedUp > 0) " 목소리는 한 옥타브 올렸어." else ""); android.util.Log.i("jogyo", "노래 ${c[0].size / 44100}초를 ${(SystemClock.elapsedRealtime() - g) / 1000}초에 만듦")
    }
    fun makeDuet(u: Uri, take: File, o: JSONObject, out: File, say: (String, Float) -> Unit): Float {
        note = ""; check(take.exists()) { "먼저 노래를 따라 불러 줘." }; val c = song44(u, say); val e = newEngine().also { engine = it }
        val lag = e.duet(c[0], c[1], Dsp.readWav(take).let { (x, sr) -> Dsp.resample(x[0], sr, 44100) }, o.optDouble("fix", .8).toFloat(), o.optDouble("rev", .2).toFloat(), keep(c), say); android.util.Log.i("jogyo", "녹음 늦은 시간 $lag 초"); write(out, c, say); return lag
    }
    /** 같은 글을 n 번 말해서 고르게 함. 하나 될 때마다 목록에 넣어서 중간에 멈춰도 만든 건 남음 */
    fun talkInto(d: File, text: String, temp: Float, n: Int, style: File? = null, say: (String, Float) -> Unit) { val t = System.currentTimeMillis(); voices.newPicks(d); val label = style?.let { voices.style(it) }?.let { "[${it.optString("n")}] " } ?: ""; makeTalk(text, d, temp, List(n) { File(d, "talk_${t + it}.wav") }, style, say) { voices.addTalk(d, it, label + text); voices.addPick(d, it) } }
    /** 말투를 들려준 소리. clean = 뒤에 깔린 음악·소음 지우기 */
    private fun said(e: Engine, clean: Boolean, say: (String, Float) -> Unit): FloatArray { val x = Dsp.readWav(sayWav).first[0]; if (!clean) return x; val y = Dsp.resample(x, Talker.SR, 44100); val v = e.separate(y, y) { say("배경 소리 지우는 중", it) }; return Dsp.resample(FloatArray(y.size) { (v[0][it] + v[1][it]) / 2 }, 44100, Talker.SR) }
    /** 억양은 그대로 두고 모델 d 의 목소리로 */
    private fun mine(e: Engine, d: File, x: FloatArray, seed: Long = 0, say: (String, Float) -> Unit) = e.speak(x, Dsp.readWav(File(d, "voice.wav")).let { (v, sr) -> Dsp.resample(v[0], sr, Singer.SR) }, Singer(sings.dir, threads) { halt || e.stop }, File(cacheDir, "say"), seed, say)
    /** 들려준 말을 이 모델의 말투로 저장: 또렷한 부분 고르기 → 받아 적기 → 다른 사람 목소리면(other) 모델 목소리로 바꾸기 */
    fun styleInto(d: File, name: String, clean: Boolean, other: Boolean, say: (String, Float) -> Unit): File {
        check(sayWav.exists()) { "먼저 말투를 들려줘." }; val n = name.trim().take(10); require(n.isNotEmpty()) { "말투 이름을 적어 줘." }; require(voices.freeStyle(d, n)) { "같은 이름의 말투가 있어. 다른 이름으로 적어 줘." }
        note = ""; ears.fetch({ halt }, say); if (other) sings.fetch({ halt }, say); talker?.close(); talker = null; val e = newEngine().also { engine = it }; val x = said(e, clean, say); val m = "말투 듣는 중"; say(m, 0f)
        Listener(File(ears.dir, "listen.onnx"), File(ears.dir, "listen-tokens.txt"), threads).use { l ->
            val c = Listener.pick(x, Talker.SR); var best: FloatArray? = null; var t = ""; var lg = ""
            for ((i, q) in c.withIndex()) { if (halt) throw Engine.Stopped(); say(m, i / c.size.toFloat()); val z = cut(x, q); val (w, g) = l.hear(z, Talker.SR, "auto"); if (Listener.clear(w, g, z.size / Talker.SR.toFloat())) { best = z; t = w; lg = g; break } }
            var z = checkNotNull(best) { "말이 또렷하게 들리는 부분이 없어. 조용한 데서 다시 녹음해 줘." }; require(z.size > Talker.SR * 3) { "3초 넘게 말해 줘. 6초쯤이 제일 좋아." }
            if (other) { val src = z; var same = -1f; for (k in 0L..2L) { val y = mine(e, d, src, k, say); val w = l.text(y, Talker.SR, lg); val q = Listener.same(t, w); android.util.Log.i("jogyo", "바꾼 말투 ${k + 1}번째 글 같음 $q: $t / $w"); if (q > same) { same = q; z = y }; if (q >= .85f) break } // 세 번까지 해 보고 제일 또렷한 것
                check(same >= .55f) { "목소리를 바꿨더니 말이 뭉개졌어. 더 또렷한 녹음으로 해 줘." } }
            if (halt) throw Engine.Stopped(); return voices.addStyle(d, z, n, t, lg)
        }
    }
    /** 들려준 말의 억양·빠르기 그대로 모델 목소리로. clean = 뒤에 깔린 음악·소음 지우기 */
    fun followInto(d: File, clean: Boolean, say: (String, Float) -> Unit) {
        check(sayWav.exists()) { "먼저 말투를 들려줘." }; note = ""; sings.fetch({ halt }, say); talker?.close(); talker = null; val e = newEngine().also { engine = it }
        val x = said(e, clean, say); val y = mine(e, d, x, 0, say)
        var t = ""; if (ears.ready()) try { Listener(File(ears.dir, "listen.onnx"), File(ears.dir, "listen-tokens.txt"), threads).use { t = it.hear(x.copyOf(minOf(x.size, Talker.SR * 14)), Talker.SR, "auto").first } } catch (_: Exception) {} // 목록에 보일 글
        val f = File(d, "talk_${System.currentTimeMillis()}.wav"); Dsp.writeWav(f, listOf(y), Singer.SR); voices.addTalk(d, f, t.ifEmpty { prefs.getString("sayName", "")!!.ifEmpty { "말투 따라 한 말" } })
    }
    fun makeTalk(text: String, d: File, temp: Float, out: File, say: (String, Float) -> Unit) = makeTalk(text, d, temp, listOf(out), null, say) {}
    fun makeTalk(text: String, d: File, temp: Float, outs: List<File>, style: File?, say: (String, Float) -> Unit, done: (File) -> Unit) {
        require(text.any(Char::isLetterOrDigit)) { "할 말을 적어 줘." }; note = ""; pack.fetch({ halt }, say); ears.fetch({ halt }, say); val g = SystemClock.elapsedRealtime()
        Listener(File(ears.dir, "listen.onnx"), File(ears.dir, "listen-tokens.txt"), threads).use { l ->
            val q = style?.let { checkNotNull(voices.style(it)) { "그 말투가 없어. 다시 골라 줘." } }; val ref = if (q != null) style else File(d, "voice.wav"); val lg = (q ?: voices.meta(d)).optString("lang", "ko"); val t = q?.optString("text") ?: checkVoice(d, l, say); if (halt) throw Engine.Stopped(); if (talker == null) say("AI 켜는 중", 0f)
            val n = outs.size; var ok = 0; var bad: IllegalStateException? = null; var odd = false
            withTalker { k -> for ((i, f) in outs.withIndex()) try {
                val x = k.talk(text, ref!!, t, lg, temp, { halt }, { x, g -> l.text(x, Talker.SR, g) }) { m, p -> say(if (n > 1) "$n 개 중 ${i + 1}번째 말하는 중" else m, (i + p) / n) }
                Dsp.writeWav(f, listOf(x), Talker.SR); if (k.unsure > 0) odd = true; ok++; done(f)
            } catch (e: IllegalStateException) { bad = e } } // 하나가 안 돼도 나머지는 만듦
            val e = bad; if (ok == 0 && e != null) throw e; if (ok < n) note += " $n 개 중 ${ok}개만 됐어."; if (odd) note += " 쓴 글과 조금 다르게 들리는 게 있으니 들어 보고 골라 줘."
        }
        android.util.Log.i("jogyo", "말하기 ${SystemClock.elapsedRealtime() - g}ms")
    }
    @Volatile var note = ""
    /** 모델의 녹음과 저장된 글이 다르면 말이 통째로 깨지므로, 처음 쓸 때 들어 보고 바로잡음 */
    private fun checkVoice(d: File, l: Listener, say: (String, Float) -> Unit): String {
        val f = File(d, "voice.wav"); val o = voices.meta(d); val lg = o.optString("lang", "ko"); if (lg == "etc") return ""; val now = o.optString("text"); val key = "${f.length()}/${now.hashCode()}"; if (o.optString("checked") == key) return now
        say("모델 확인하는 중", 0f); val (c, sr) = Dsp.readWav(f); val w = l.text(c[0], sr, lg)
        check(w.count { it.isLetterOrDigit() } >= c[0].size / sr * 1.5f) { "이 모델 녹음에서 말이 또렷하게 안 들려. 조용한 곳에서 새로 학습해 줘." }
        val m = Listener.same(now, w); android.util.Log.i("jogyo", "녹음 글 같음 $m"); val t = if (m < .75f) w else now; if (t != now) note = " 모델의 녹음과 글이 달라서 바로잡았어."
        voices.put(d, o.put("text", t).put("checked", "${f.length()}/${t.hashCode()}")); return t
    }
    private var playing = ""
    private fun stopPlay() { player?.release(); player = null; playing = ""; ev("play", "on" to false) }
    /** 마이크 → 44100Hz. more() 가 false 거나 maxSec 이 되면 끝 */
    @SuppressLint("MissingPermission") private fun mic(maxSec: Int, more: () -> Boolean, sink: (ShortArray, Int) -> Unit, tick: (Int) -> Unit) {
        val sr = 44100; val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, sr * 2)
        try { check(r.state == AudioRecord.STATE_INITIALIZED) { "마이크를 켤 수 없어." }; val b = ShortArray(2205); var n = 0; var s = -1; r.startRecording(); while (more() && n < sr * maxSec) { val k = r.read(b, 0, b.size); if (k <= 0) break; sink(b, k); n += k; if (n / sr != s) { s = n / sr; tick(s) } }; r.stop() } finally { r.release() }
    }
    /** 말투를 따라 할 말 (24000Hz) */
    private val sayWav by lazy { File(filesDir, "say.wav") }
    private fun keepSay(x: FloatArray, name: String) { val t = File(filesDir, "say.tmp"); Dsp.writeWav(t, listOf(x), Talker.SR); t.renameTo(sayWav); prefs.edit().putString("sayName", name).apply() }
    /** forSay = 모델 녹음이 아니라 말투를 들려주는 녹음 */
    private fun record(forSay: Boolean = false) {
        val tag = if (forSay) "rec2" else "rec"
        if (busy || recording || taking) return; recording = true; stopPlay(); ev(tag, "on" to true, "s" to 0)
        Thread {
            var err: String? = null
            try { var x = FloatArray(44100 * 15); var n = 0; mic(if (forSay) 60 else 120, { recording }, { b, c -> if (n + c > x.size) x = x.copyOf(x.size * 2); for (i in 0 until c) x[n + i] = b[i] / 32768f; n += c }, { ev(tag, "on" to true, "s" to it) }); check(n > if (forSay) 44100 else 44100 * 3) { if (forSay) "1초 넘게 말해 줘." else "3초 넘게 말해 줘." }; val y = Dsp.resample(x.copyOf(n), 44100, Talker.SR); if (forSay) keepSay(y, "") else voices.begin(y) } catch (e: Exception) { err = e.message ?: "녹음 실패" }
            recording = false; ev(tag, "on" to false, "err" to err); state()
        }.start()
    }
    /** 이어폰으로 노래를 들으며 따라 부르기 */
    private fun sing() {
        val u = song ?: return; if (busy || recording || taking) return; stopPlay(); taking = true
        val p = try { MediaPlayer().apply { setDataSource(this@MainActivity, u); prepare() } } catch (_: Exception) { taking = false; ev("take", "on" to false, "err" to "노래를 틀 수 없어."); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); val dur = p.duration / 1000; var done = false; p.setOnCompletionListener { done = true }; ev("take", "on" to true, "s" to 0, "d" to dur)
        Thread {
            var err: String? = null; val tmp = File(cacheDir, "take.pcm"); var n = 0L
            try { java.io.BufferedOutputStream(java.io.FileOutputStream(tmp), 1 shl 16).use { o -> var on = false; var peak = 0
                mic(365, { taking && !done }, { b, c -> if (!on) { on = true; runOnUiThread { try { p.start() } catch (_: Exception) {} } }; val q = ByteArray(c * 2); for (i in 0 until c) { q[2 * i] = b[i].toByte(); q[2 * i + 1] = (b[i].toInt() shr 8).toByte(); peak = maxOf(peak, kotlin.math.abs(b[i].toInt())) }; o.write(q); n += c }, { ev("take", "on" to true, "s" to it, "d" to dur) }); check(n > 44100 * 5) { "5초 넘게 불러 줘." }; check(peak > 300) { "소리가 안 들어왔어." } }
                val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt((36 + n * 2).toInt()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(44100).putInt(88200).putShort(2).putShort(16).put("data".toByteArray()).putInt((n * 2).toInt()).array()
                java.io.FileOutputStream(take).use { o -> o.write(h); tmp.inputStream().use { it.copyTo(o) } }; prefs.edit().putString("takeSong", name(u)).apply()
            } catch (e: Exception) { err = e.message ?: "녹음 실패" }
            tmp.delete(); taking = false; runOnUiThread { p.release(); window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }; ev("take", "on" to false, "err" to err); state()
        }.start()
    }
    private var after: (() -> Unit)? = null
    private fun withMic(f: () -> Unit) { if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) f() else { after = f; requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7) } }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, g: IntArray) { if (c == 7) { if (g.firstOrNull() == PackageManager.PERMISSION_GRANTED) after?.invoke() else ev("msg", "t" to "마이크 권한이 필요해."); after = null } }
    @Deprecated("") override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        val u = d?.data ?: return; if (r != RESULT_OK) return
        if (q == 2) { song = u; state() } else if (q == 3) work("say") { say -> val (c, s) = Media.decode(this, u, 120) { say("파일 읽는 중", it) }; check(c[0].size > s) { "1초 넘는 파일로 해 줘." }; keepSay(Dsp.resample(FloatArray(c[0].size) { (c[0][it] + c[1][it]) / 2 }, s, Talker.SR), title(u)) } else work("file") { say -> val (c, s) = Media.decode(this, u, 600) { say("파일 읽는 중", it) }; voices.begin(Dsp.resample(FloatArray(c[0].size) { (c[0][it] + c[1][it]) / 2 }, s, Talker.SR)) }
    }

    inner class Js {
        @JavascriptInterface fun ready() = state()
        @JavascriptInterface fun pick(k: Int) = runOnUiThread { try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if (k == 3) "*/*" else "audio/*").apply { if (k == 3) putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/*")) }, k) } catch (_: Exception) { ev("msg", "t" to "파일 고르기를 열 수 없어.") } }
        @JavascriptInterface fun rec() = runOnUiThread { if (recording) recording = false else withMic { record() } }
        @JavascriptInterface fun recSay() = runOnUiThread { if (recording) recording = false else withMic { record(true) } }
        @JavascriptInterface fun follow(id: String, clean: Boolean) = work("talk") { say -> followInto(voices.get(id), clean, say) }
        @JavascriptInterface fun learn(etc: Boolean) = work("learn") { this@MainActivity.learn(etc, it) }
        private fun safe(f: () -> Unit) { if (busy) { ev("msg", "t" to "지금 하는 일이 끝나면 해 줘."); return }; try { f() } catch (e: Exception) { ev("msg", "t" to (e.message ?: "실패했어.")) }; state() }
        @JavascriptInterface fun saveModel(n: String) = safe { val d = voices.store(n); ev("saved", "id" to d.name, "t" to voices.meta(d).optString("n")) }
        @JavascriptInterface fun renModel(id: String, n: String) = safe { val d = voices.get(id); val t = n.trim().take(16); require(t.isNotEmpty()) { "이름을 적어 줘." }; require(voices.free(t, d)) { "같은 이름의 모델이 있어." }; voices.put(d, voices.meta(d).put("n", t)) }
        @JavascriptInterface fun delModel(id: String) = safe { runOnUiThread { stopPlay() }; voices.get(id).deleteRecursively() }
        @JavascriptInterface fun sing() = runOnUiThread { if (taking) taking = false else withMic { this@MainActivity.sing() } }
        @JavascriptInterface fun song(o: String) { val u = song ?: return; work("song") { say -> val q = JSONObject(o); songInto(voices.get(q.optString("model")), u, title(u), say) { makeSong(u, q, it, say) } } }
        @JavascriptInterface fun duet(o: String) { val u = song ?: return; work("song") { say -> songInto(voices.duet, u, title(u), say) { makeDuet(u, take, JSONObject(o), it, say) } } }
        @JavascriptInterface fun talk(id: String, text: String, temp: Float, style: String) = work("talk") { say -> val d = voices.get(id); talkInto(d, text, temp, 3, if (style.isEmpty()) null else wav(style).also { require(it.parentFile == d) { "그 말투가 없어." } }, say) }
        @JavascriptInterface fun addStyle(id: String, n: String, clean: Boolean, other: Boolean) = work("style") { say -> val d = voices.get(id); val f = styleInto(d, n, clean, other, say); ev("styled", "m" to id, "id" to "voices/$id/${f.nameWithoutExtension}") }
        @JavascriptInterface fun keep(k: String) = safe { require("/talk_" in k) { "없는 소리야." }; if (playing.startsWith(k.substringBeforeLast('/') + "/talk_") && playing != k) runOnUiThread { stopPlay() }; voices.keep(wav(k)) }
        private fun wav(k: String): File { require(k == "say" || k.matches(Regex("voices/(m_\\d+|draft|duet)/(talk_\\d+|style_\\d+|song_\\d+|ex\\d?)"))) { "없는 소리야." }; return File(filesDir, k + if ("/song_" in k) ".m4a" else ".wav") }
        @JavascriptInterface fun drop(k: String) = safe { if ("/talk_" in k || "/song_" in k || "/style_" in k) { if (playing == k) runOnUiThread { stopPlay() }; voices.drop(wav(k)) } }
        @JavascriptInterface fun cancel() { halt = true; engine?.stop = true }
        @JavascriptInterface fun play(k: String) = runOnUiThread { try { val same = playing == k; stopPlay(); if (same) return@runOnUiThread; playing = k; player = MediaPlayer().apply { setDataSource(wav(k).path); prepare(); setOnCompletionListener { stopPlay() }; start() }; ev("play", "on" to true, "k" to k) } catch (_: Exception) { stopPlay(); ev("msg", "t" to "들을 소리가 없어.") } }
        @JavascriptInterface fun save(k: String) {
            val m = "/song_" in k; val f = wav(k); val o = voices.meta(f.parentFile!!); fun ok(t: String) = t.replace(Regex("[^\\p{L}\\p{N}]+"), "_").trim('_').take(40)
            val who = ok(o.optString("n")).ifEmpty { "직접부르기" }; val what = if (m) ok(o.optJSONObject("songs")?.optJSONObject(f.name)?.optString("t") ?: "노래") else "말"
            val n = "${who}_${what}_" + java.text.SimpleDateFormat("MMdd_HHmmss", Locale.KOREA).format(java.util.Date()) + if (m) ".m4a" else ".wav"
            try {
                val c = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, n); put(MediaStore.Downloads.MIME_TYPE, if (m) "audio/mp4" else "audio/wav"); put(MediaStore.Downloads.RELATIVE_PATH, "Download/자동조교") }
                val u = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c)!!; contentResolver.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }; ev("msg", "t" to "저장됨: 다운로드/자동조교/$n")
            } catch (e: Exception) { ev("msg", "t" to "저장 실패: ${e.message}") }
        }
    }
}
