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
import android.speech.tts.*
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.*
import org.json.JSONObject
import java.io.File
import java.nio.channels.FileChannel
import java.util.Locale
import java.util.concurrent.*

class MainActivity : Activity() {
    lateinit var web: WebView
    private val job = Executors.newSingleThreadExecutor()
    @Volatile private var engine: Engine? = null
    @Volatile private var busy = false
    @Volatile private var recording = false
    private var song: Uri? = null
    private var player: MediaPlayer? = null
    private var tts: TextToSpeech? = null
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
    override fun onDestroy() { recording = false; engine?.stop = true; stopPlay(); tts?.shutdown(); job.shutdown(); super.onDestroy() }
    fun ev(n: String, vararg p: Pair<String, Any?>) { val o = JSONObject(); o.put("n", n); p.forEach { o.put(it.first, it.second) }; runOnUiThread { if (!isDestroyed) web.evaluateJavascript("ev($o)", null) } }
    private fun name(u: Uri) = try { contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } } catch (_: Exception) { null } ?: "고른 파일"
    private fun state() { ev("state", "me" to if (me.exists()) prefs.getString("me", "저장된 내 목소리") else null, "song" to song?.let { name(it) }, "hasSong" to File(filesDir, "song.wav").exists(), "hasTalk" to File(filesDir, "talk.wav").exists(), "busy" to busy) }

    fun newEngine() = Engine({ n -> assets.openFd(n).use { f -> f.createInputStream().channel.use { it.map(FileChannel.MapMode.READ_ONLY, f.startOffset, f.length) } } }, Runtime.getRuntime().availableProcessors().coerceIn(2, 5))
    private fun work(kind: String, f: ((String, Float) -> Unit) -> Unit) {
        if (busy) return; busy = true
        runOnUiThread { stopPlay(); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); try { startForegroundService(Intent(this, WorkService::class.java)) } catch (_: Exception) {} }
        job.execute {
            var last = 0L; var lm = ""; val t0 = SystemClock.elapsedRealtime()
            val say = { m: String, p: Float -> val t = SystemClock.elapsedRealtime(); if (m != lm || t - last > 150) { last = t; lm = m; ev("prog", "m" to m, "p" to p) } }
            val err = try { f(say); null } catch (e: Engine.Stopped) { "멈췄어." } catch (e: OutOfMemoryError) { "메모리가 모자라. 더 짧은 노래로 해 줘." } catch (e: Throwable) { android.util.Log.e("jogyo", "실패", e); if (e is IllegalArgumentException || e is IllegalStateException) e.message ?: "실패했어." else "실패: ${e.javaClass.simpleName} ${e.message}" }
            engine = null; busy = false
            runOnUiThread { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); stopService(Intent(this, WorkService::class.java)) }
            ev("done", "k" to kind, "err" to err, "s" to (SystemClock.elapsedRealtime() - t0) / 1000); state()
        }
    }
    private fun setMe(x: FloatArray, sr: Int, label: String) { val y = Dsp.resample(x, sr, Engine.SR); require(Dsp.voicedOnly(y, Engine.SR, 60).size > Engine.SR * 3) { "목소리가 3초보다 짧아. 더 길게 해 줘." }; Dsp.writeWav(me, listOf(y), Engine.SR); prefs.edit().putString("me", "$label · ${y.size / Engine.SR}초").apply() }
    private fun myVoice(): FloatArray { check(me.exists()) { "먼저 내 목소리를 넣어 줘." }; return Dsp.readWav(me).first[0] }

    fun makeSong(u: Uri, o: JSONObject, out: File, say: (String, Float) -> Unit) {
        val v = myVoice(); val (c, sr) = Media.decode(this, u, 360) { say("노래 읽는 중", it) }.let { (c, s) -> if (s == 44100) c to s else c.map { x -> Dsp.resample(x, s, 44100) } to 44100 }
        val e = newEngine().also { engine = it; it.push = o.optDouble("push", 0.6).toFloat(); it.passes = o.optInt("passes", 2) }
        Dsp.writeWav(out, e.song(c[0], c[1], v, o.optBoolean("acap"), o.optInt("oct"), .3f, say), sr)
    }
    private fun speak(text: String, rate: Float, f: File) {
        val ok = CountDownLatch(1); var st = -1; if (tts == null) { runOnUiThread { tts = TextToSpeech(this) { st = it; ok.countDown() } }; ok.await(15, TimeUnit.SECONDS); if (st != TextToSpeech.SUCCESS) { tts = null; error("폰의 음성 합성(TTS)을 켤 수 없어.") } }
        val t = tts!!; if (t.setLanguage(Locale.KOREAN) < 0) error("폰에 한국어 음성이 없어. 설정에서 텍스트 음성 변환의 한국어를 받아 줘."); t.setSpeechRate(rate)
        val done = CountDownLatch(1); var good = false
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() { override fun onStart(i: String?) {}; override fun onDone(i: String?) { good = true; done.countDown() }; @Deprecated("") override fun onError(i: String?) { done.countDown() }; override fun onError(i: String?, c: Int) { done.countDown() } })
        if (t.synthesizeToFile(text, Bundle(), f, "a") != TextToSpeech.SUCCESS || !done.await(90, TimeUnit.SECONDS) || !good) error("폰이 글을 읽지 못했어.")
    }
    private fun stopPlay() { player?.release(); player = null; ev("play", "on" to false) }
    @SuppressLint("MissingPermission") private fun record() {
        if (busy || recording) return; recording = true; stopPlay(); ev("rec", "on" to true, "s" to 0)
        Thread {
            var err: String? = null
            try {
                val sr = 44100; val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, sr * 2); check(r.state == AudioRecord.STATE_INITIALIZED) { "마이크를 켤 수 없어." }
                val b = ShortArray(4410); val x = FloatArray(sr * 60); var n = 0; r.startRecording(); while (recording && n < x.size) { val k = r.read(b, 0, b.size); if (k <= 0) break; for (i in 0 until minOf(k, x.size - n)) x[n + i] = b[i] / 32768f; n = minOf(x.size, n + k); if (n % (4410 * 5) < 4410) ev("rec", "on" to true, "s" to n / sr) }
                r.stop(); r.release(); setMe(x.copyOf(n), sr, "직접 녹음")
            } catch (e: Exception) { err = e.message ?: "녹음 실패" }
            recording = false; ev("rec", "on" to false, "err" to err); state()
        }.start()
    }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, g: IntArray) { if (c == 7) { if (g.firstOrNull() == PackageManager.PERMISSION_GRANTED) record() else ev("rec", "on" to false, "err" to "마이크 권한이 필요해.") } }
    @Deprecated("") override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        val u = d?.data ?: return; if (r != RESULT_OK) return
        if (q == 2) { song = u; state() } else if (q == 1) work("me") { say -> val (c, s) = Media.decode(this, u, 600) { say("목소리 읽는 중", it) }; setMe(FloatArray(c[0].size) { (c[0][it] + c[1][it]) / 2 }, s, name(u)) }
    }

    inner class Js {
        @JavascriptInterface fun ready() = state()
        @JavascriptInterface fun pick(k: Int) = runOnUiThread { try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"), k) } catch (_: Exception) { ev("msg", "t" to "파일 고르기를 열 수 없어.") } }
        @JavascriptInterface fun rec() = runOnUiThread { if (recording) recording = false else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record() else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7) }
        @JavascriptInterface fun song(o: String) { val u = song ?: return; work("song") { makeSong(u, JSONObject(o), File(filesDir, "song.wav"), it) } }
        @JavascriptInterface fun talk(text: String, rate: Float, o: String) = work("talk") { say ->
            val v = myVoice(); say("글 읽는 중", 0f); val f = File(cacheDir, "tts.wav"); speak(text, rate, f); val x = Media.mono22(Dsp.readWav(f)); require(x.size > Engine.SR / 2) { "글이 너무 짧아." }
            // 특징을 뽑으려면 3초쯤 필요해서 짧은 말은 이어 붙여 배움
            val e = newEngine().also { engine = it; val q = JSONObject(o); it.push = q.optDouble("push", 0.6).toFloat(); it.passes = q.optInt("passes", 2) }; Dsp.writeWav(File(filesDir, "talk.wav"), listOf(e.talk(x, v, .3f, say)), Engine.SR)
        }
        @JavascriptInterface fun cancel() { engine?.stop = true }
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
