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
    private val ears by lazy { Pack(File(filesDir, "ears"), true) }
    private fun long(k: Int) = File(filesDir, "long$k.wav")
    private fun style(k: Int) = File(filesDir, "style$k.wav")
    private val prefs by lazy { getSharedPreferences("s", 0) }
    private val me get() = File(filesDir, "me.wav")

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        web = WebView(this); setContentView(web); web.settings.javaScriptEnabled = true; web.settings.domStorageEnabled = true
        web.setOnApplyWindowInsetsListener { v, i -> if (Build.VERSION.SDK_INT >= 30) { val q = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime()); (v.layoutParams as android.view.ViewGroup.MarginLayoutParams).let { m -> m.setMargins(q.left, q.top, q.right, q.bottom); v.layoutParams = m }; WindowInsets.CONSUMED } else i }
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        web.addJavascriptInterface(Js(), "A"); web.loadUrl("file:///android_asset/index.html")
    }
    override fun onDestroy() { recording = false; taking = false; halt = true; engine?.stop = true; stopPlay(); ui.removeCallbacks(rest); job.execute { talker?.close(); talker = null }; job.shutdown(); super.onDestroy() }
    fun ev(n: String, vararg p: Pair<String, Any?>) { val o = JSONObject(); o.put("n", n); p.forEach { o.put(it.first, it.second) }; runOnUiThread { if (!isDestroyed) web.evaluateJavascript("ev($o)", null) } }
    private fun name(u: Uri) = try { contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } } catch (_: Exception) { null } ?: "고른 파일"
    private fun state() { ev("state", "me" to if (me.exists()) prefs.getString("me", "저장된 내 목소리") else null, "song" to song?.let { name(it) }, "hasSong" to File(filesDir, "song.wav").exists(), "take" to if (take.exists()) (take.length() - 44) / 88200 else 0, "takeSong" to prefs.getString("takeSong", ""), "busy" to busy, "pack" to pack.ready(), "packMb" to pack.leftMb(),
        "styles" to JSONArray((0..2).map { if (style(it).exists()) (style(it).length() - 44) / 48000 else 0 }), "texts" to JSONArray((0..2).map { prefs.getString("style$it", "") }), "parts" to JSONArray((0..2).map { if (long(it).exists()) prefs.getInt("parts$it", 0) else 0 }), "nths" to JSONArray((0..2).map { prefs.getInt("nth$it", 0) }), "earsMb" to if (ears.ready()) 0 else ears.leftMb(), "talks" to JSONArray(talks().map { JSONObject().put("id", it.nameWithoutExtension).put("t", prefs.getString(it.nameWithoutExtension, "")) })) }

    private fun talks() = (filesDir.listFiles { f -> f.name.startsWith("talk_") } ?: emptyArray()).sortedByDescending { it.name }

    fun newEngine() = Engine({ n -> assets.openFd(n).use { f -> f.createInputStream().channel.use { it.map(FileChannel.MapMode.READ_ONLY, f.startOffset, f.length) } } }, threads)
    private fun work(kind: String, f: ((String, Float) -> Unit) -> Unit) {
        if (busy || recording || taking) return; busy = true; halt = false
        runOnUiThread { stopPlay(); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); try { startForegroundService(Intent(this, WorkService::class.java)) } catch (_: Exception) {} }
        job.execute {
            android.os.Process.setThreadPriority(6) // 화면이 먼저 움직이게 양보
            if (kind != "talk") { talker?.close(); talker = null }
            var last = 0L; var lm = ""; val t0 = SystemClock.elapsedRealtime()
            val say = { m: String, p: Float -> val t = SystemClock.elapsedRealtime(); if (m != lm || t - last > 150) { last = t; lm = m; ev("prog", "m" to m, "p" to p) } }
            val err = try { f(say); null } catch (e: Engine.Stopped) { "멈췄어." } catch (e: OutOfMemoryError) { "메모리가 모자라. 더 짧은 노래로 해 줘." } catch (e: Throwable) { android.util.Log.e("jogyo", "실패", e); if (e is IllegalArgumentException || e is IllegalStateException) e.message ?: "실패했어." else "실패: ${e.javaClass.simpleName} ${e.message}" }
            engine = null; busy = false
            runOnUiThread { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); stopService(Intent(this, WorkService::class.java)) }
            ev("done", "k" to kind, "err" to err, "note" to if (kind == "talk") note else "", "s" to (SystemClock.elapsedRealtime() - t0) / 1000); state()
        }
    }
    private fun setMe(x: FloatArray, sr: Int, label: String) { val y = Dsp.resample(x, sr, Engine.SR).let { if (it.size > Engine.SR * 60) Dsp.voicedOnly(it, Engine.SR, 60) else it }; require(Dsp.voicedOnly(y, Engine.SR, 60).size > Engine.SR * 3) { "목소리가 3초보다 짧아. 더 길게 해 줘." }; Dsp.writeWav(me, listOf(y), Engine.SR); prefs.edit().putString("me", "$label · ${y.size / Engine.SR}초").apply() }
    /** 노래용 내 목소리. 말투 녹음도 있으면 같이 배움 */
    private fun myVoice(): FloatArray { val f = (listOf(me) + (0..2).map { style(it) }).filter { it.exists() }; check(f.isNotEmpty()) { "먼저 내 목소리를 넣어 줘." }; val x = f.map { val (c, sr) = Dsp.readWav(it); val y = Dsp.resample(c[0], sr, Engine.SR); val p = y.maxOf { v -> kotlin.math.abs(v) }.coerceAtLeast(1e-3f); FloatArray(y.size) { i -> y[i] * .8f / p } }; val z = FloatArray(x.sumOf { it.size }); var n = 0; for (y in x) { y.copyInto(z, n); n += y.size }; return z }
    /** 말투 녹음 저장. text 가 null 이면 앱이 받아 적음. 길면 제일 또렷한 10초쯤만 씀. nth = 몇 번째로 좋은 부분 */
    fun setStyle(k: Int, x: FloatArray, sr: Int, text: String?, nth: Int, say: (String, Float) -> Unit) {
        val y = if (sr == Talker.SR) x else Dsp.resample(x, sr, Talker.SR); say("좋은 부분 찾는 중", .5f); val c = Listener.pick(y, Talker.SR); require(c.isNotEmpty()) { "말소리를 못 찾았어. 더 크고 또렷한 걸로 해 줘." }
        fun cut(r: IntArray): FloatArray { val z = y.copyOfRange(r[0], r[1]); val p = z.maxOf { kotlin.math.abs(it) }.coerceAtLeast(1e-3f); val f = Talker.SR / 200; for (i in z.indices) z[i] *= .8f / p * minOf(1f, i / f.toFloat(), (z.size - 1 - i) / f.toFloat()); return z + FloatArray(Talker.SR / 4) }
        var best: FloatArray; var t: String; var at = nth.mod(c.size)
        if (text != null) { best = cut(intArrayOf(c.minOf { it[0] }, c.maxOf { it[1] })); t = text; require(t.count(Char::isLetterOrDigit) >= 5) { "읽을 글을 적어 줘." } }
        else {
            ears.fetch({ halt }, say); say("뭐라고 했는지 받아 적는 중", 0f); best = FloatArray(0); t = ""
            Listener(File(ears.dir, "listen.onnx"), File(ears.dir, "listen-tokens.txt"), 4).use { l -> for (q in c.indices) { if (halt) throw Engine.Stopped(); val i = (nth + q).mod(c.size); val z = cut(c[i]); val w = l.text(z, Talker.SR); val n = w.count { it in '가'..'힣' }; android.util.Log.i("jogyo", "받아쓰기 $i ${z.size / Talker.SR}초 글자 $n"); if (n >= z.size / Talker.SR * 2) { best = z; t = w; at = i; break }; say("뭐라고 했는지 받아 적는 중", (q + 1f) / c.size) } }
            require(best.isNotEmpty()) { "한국말이 또렷하게 들리는 부분이 없어. 반주나 잡음이 없는 파일로 해 줘." }
        }
        require(best.size > Talker.SR * 3) { "3초 넘게 또렷하게 말해 줘." }; File(filesDir, "style$k.wav.ctx").delete(); Dsp.writeWav(style(k), listOf(best), Talker.SR); prefs.edit().putString("style$k", t.trim()).putInt("nth$k", at).putInt("parts$k", if (text != null) 0 else c.size).apply()
        if (text == null && c.size > 1) { if (nth == 0) Dsp.writeWav(long(k), listOf(y), Talker.SR) } else long(k).delete()
    }
    private fun song44(u: Uri, say: (String, Float) -> Unit): List<FloatArray> = Media.decode(this, u, 360) { say("노래 읽는 중", it) }.let { (c, s) -> if (s == 44100) c else c.map { x -> Dsp.resample(x, s, 44100) } }
    fun makeSong(u: Uri, o: JSONObject, out: File, say: (String, Float) -> Unit) {
        val v = myVoice(); val c = song44(u, say)
        val e = newEngine().also { engine = it; it.push = o.optDouble("push", 0.6).toFloat(); it.passes = o.optInt("passes", 2); it.calm = o.optDouble("calm", 0.0).toFloat() }
        Dsp.writeWav(out, e.song(c[0], c[1], v, o.optBoolean("acap"), o.optInt("oct"), .3f, say), 44100)
    }
    fun makeDuet(u: Uri, take: File, o: JSONObject, out: File, say: (String, Float) -> Unit) {
        check(take.exists()) { "먼저 노래를 따라 불러 줘." }; val c = song44(u, say); val e = newEngine().also { engine = it }
        val lag = e.duet(c[0], c[1], Dsp.readWav(take).first[0], o.optDouble("fix", .8).toFloat(), o.optDouble("rev", .2).toFloat(), say); android.util.Log.i("jogyo", "녹음 늦은 시간 $lag 초"); Dsp.writeWav(out, c, 44100)
    }
    fun makeTalk(text: String, k: Int, temp: Float, out: File, say: (String, Float) -> Unit) {
check(style(k).exists()) { "먼저 이 말투로 녹음해 줘." }; require(text.any(Char::isLetterOrDigit)) { "할 말을 적어 줘." }; note = ""; pack.fetch({ halt }, say); ears.fetch({ halt }, say)
        val g = SystemClock.elapsedRealtime()
        Listener(File(ears.dir, "listen.onnx"), File(ears.dir, "listen-tokens.txt"), threads).use { l ->
            checkStyle(k, l, say); if (halt) throw Engine.Stopped(); if (talker == null) say("AI 켜는 중", 0f)
            val t = talker ?: Talker(pack.dir, threads).also { talker = it }
            try { Dsp.writeWav(out, listOf(t.talk(text, style(k), prefs.getString("style$k", "")!!, temp, { halt }, { l.text(it, Talker.SR) }, say)), Talker.SR) } finally { ui.removeCallbacks(rest); ui.postDelayed(rest, 180_000) }
            if (t.unsure > 0) note += " 쓴 글과 조금 다르게 들리는 문장이 ${t.unsure}개 있어. 들어 보고 이상하면 다시 만들어 줘."
        }
        android.util.Log.i("jogyo", "말하기 ${SystemClock.elapsedRealtime() - g}ms")
    }
    @Volatile var note = ""
    /** 녹음에서 진짜로 한 말과 저장된 글이 다르면 말이 통째로 깨지므로, 말하기 전에 들어 보고 바로잡음. 한 번 맞다고 본 짝은 다시 안 봄 */
    private fun checkStyle(k: Int, l: Listener, say: (String, Float) -> Unit) {
        val f = style(k); val now = prefs.getString("style$k", "")!!; val key = "${f.length()}/${f.lastModified()}/${now.hashCode()}"; if (prefs.getString("checked$k", "") == key) return
        say("내 말투 녹음 확인하는 중", 0f); val (c, sr) = Dsp.readWav(f); val w = l.text(c[0], sr); val n = w.count { it.isLetterOrDigit() }
        check(n >= c[0].size / sr * 1.5f) { "이 말투 녹음에서 말이 또렷하게 안 들려. 반주나 잡음 없는 곳에서 다시 녹음해 줘." }
        val m = Listener.same(now, w); android.util.Log.i("jogyo", "녹음 글 같음 $m"); val t = if (m < .75f) w else now
        if (t != now) note = " 내 말투 녹음과 글이 달라서 들리는 대로 바로잡았어."
        prefs.edit().putString("style$k", t).putString("checked$k", "${f.length()}/${f.lastModified()}/${t.hashCode()}").apply()
    }
    private fun stopPlay() { player?.release(); player = null; ev("play", "on" to false) }
    /** 마이크 → 44100Hz. more() 가 false 거나 maxSec 이 되면 끝 */
    @SuppressLint("MissingPermission") private fun mic(maxSec: Int, more: () -> Boolean, sink: (ShortArray, Int) -> Unit, tick: (Int) -> Unit) {
        val sr = 44100; val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, sr * 2)
        try { check(r.state == AudioRecord.STATE_INITIALIZED) { "마이크를 켤 수 없어." }; val b = ShortArray(2205); var n = 0; var s = -1; r.startRecording(); while (more() && n < sr * maxSec) { val k = r.read(b, 0, b.size); if (k <= 0) break; sink(b, k); n += k; if (n / sr != s) { s = n / sr; tick(s) } }; r.stop() } finally { r.release() }
    }
    /** k = -1 노래용 목소리, 0~2 말투 */
    private fun record(k: Int, text: String) {
        if (busy || recording || taking) return; recording = true; stopPlay(); ev("rec", "on" to true, "k" to k, "s" to 0)
        Thread {
            var err: String? = null; var longRec: FloatArray? = null
            try { var x = FloatArray(44100 * 15); var n = 0; mic(if (k < 0) 60 else 120, { recording }, { b, c -> if (n + c > x.size) x = x.copyOf(x.size * 2); for (i in 0 until c) x[n + i] = b[i] / 32768f; n += c }, { ev("rec", "on" to true, "k" to k, "s" to it) }); if (k < 0) setMe(x.copyOf(n), 44100, "직접 녹음") else if (n > 44100 * 20) longRec = x.copyOf(n) else setStyle(k, x.copyOf(n), 44100, text, 0) { _, _ -> } } catch (e: Exception) { err = e.message ?: "녹음 실패" }
            recording = false; ev("rec", "on" to false, "k" to k, "err" to err); state(); longRec?.let { z -> work("style") { say -> setStyle(k, z, 44100, null, 0, say) } }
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
        if (q == 2) { song = u; state() } else work(if (q == 1) "me" else "style") { say -> val (c, s) = Media.decode(this, u, 600) { say("목소리 읽는 중", it) }; val x = FloatArray(c[0].size) { (c[0][it] + c[1][it]) / 2 }; if (q == 1) setMe(x, s, name(u)) else setStyle(q - 10, x, s, null, 0, say) }
    }

    inner class Js {
        @JavascriptInterface fun ready() = state()
        @JavascriptInterface fun pick(k: Int) = runOnUiThread { try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"), k) } catch (_: Exception) { ev("msg", "t" to "파일 고르기를 열 수 없어.") } }
        @JavascriptInterface fun pickStyle(k: Int) = pick(10 + k)
        @JavascriptInterface fun styleText(k: Int, text: String) { if (style(k).exists()) prefs.edit().putString("style$k", text.trim()).apply(); state() }
        @JavascriptInterface fun nextPart(k: Int) = work("style") { say -> check(long(k).exists()) { "긴 파일을 먼저 골라 줘." }; setStyle(k, Dsp.readWav(long(k)).first[0], Talker.SR, null, prefs.getInt("nth$k", 0) + 1, say) }
        @JavascriptInterface fun rec(k: Int, text: String) = runOnUiThread { if (recording) recording = false else withMic { record(k, text) } }
        @JavascriptInterface fun sing() = runOnUiThread { if (taking) taking = false else withMic { this@MainActivity.sing() } }
        @JavascriptInterface fun song(o: String) { val u = song ?: return; work("song") { makeSong(u, JSONObject(o), File(filesDir, "song.wav"), it) } }
        @JavascriptInterface fun duet(o: String) { val u = song ?: return; work("song") { makeDuet(u, take, JSONObject(o), File(filesDir, "song.wav"), it) } }
        @JavascriptInterface fun talk(text: String, k: Int, temp: Float) = work("talk") { say ->
            val f = File(filesDir, "talk_${System.currentTimeMillis()}.wav"); makeTalk(text, k, temp, f, say); prefs.edit().putString(f.nameWithoutExtension, text.take(60)).apply(); talks().drop(8).forEach { prefs.edit().remove(it.nameWithoutExtension).apply(); it.delete() }
        }
        @JavascriptInterface fun drop(k: String) { if (k.startsWith("talk_")) File(filesDir, "$k.wav").delete(); state() }
        @JavascriptInterface fun cancel() { halt = true; engine?.stop = true }
        @JavascriptInterface fun play(k: String) = runOnUiThread { if (player != null) stopPlay() else try { player = MediaPlayer().apply { setDataSource(File(filesDir, "$k.wav").path); prepare(); setOnCompletionListener { stopPlay() }; start() }; ev("play", "on" to true, "k" to k) } catch (_: Exception) { stopPlay(); ev("msg", "t" to "들을 소리가 없어.") } }
        @JavascriptInterface fun save(k: String) {
            val n = (if (k == "song") "내목소리_노래_" else "내목소리_말_") + java.text.SimpleDateFormat("MMdd_HHmmss", Locale.KOREA).format(java.util.Date()) + ".wav"
            try {
                val c = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, n); put(MediaStore.Downloads.MIME_TYPE, "audio/wav"); put(MediaStore.Downloads.RELATIVE_PATH, "Download/자동조교") }
                val u = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c)!!; contentResolver.openOutputStream(u)!!.use { o -> File(filesDir, "$k.wav").inputStream().use { it.copyTo(o) } }; ev("msg", "t" to "저장됨: 다운로드/자동조교/$n")
            } catch (e: Exception) { ev("msg", "t" to "저장 실패: ${e.message}") }
        }
    }
}
