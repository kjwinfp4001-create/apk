package com.example.secretai

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.Executors
import kotlin.random.Random

/** 대화·학습·엔진을 쥐고 있는 곳. 화면이 다시 그려져도 살아 있음 */
object Brain {
    enum class State { NONE, COPYING, LOADING, READY, BAD }
    var state = State.NONE; private set
    var why = ""; private set                                   // BAD 이유, COPYING 진행 글
    var part = 0f; private set
    var runs = true; private set
    lateinit var store: Store; private set
    var busy: Chat? = null; private set
    var doing = ""; private set                                 // "읽는 중 40%" 같은 실시간 글
    var on: (() -> Unit)? = null                                // 전체 다시 그리기
    var tick: (() -> Unit)? = null                              // 진행 글만 갱신

    private val ui = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var dir: File
    private lateinit var app: Context
    @Volatile private var h = 0L
    private var ready = false
    private lateinit var talk: Talk
    private lateinit var pace: Pace
    @Volatile private var turn = 0                                        // 파일을 바꾸면 올라감: 예전 깨우기 결과는 버림
    private var since = 0L
    val seconds get() = (System.nanoTime() - since) / 1_000_000_000
    val hasModel get() = model.exists()
    /** 이 폰 램으로 무리 없는 파일 크기 */
    private val limit get() = android.app.ActivityManager.MemoryInfo().also { app.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }.totalMem * 35 / 100
    private fun tooBig(n: Long) = "이 폰 램에는 너무 큰 파일이에요 (${n / 1_000_000}MB).\n${limit / 1_000_000}MB보다 작은 걸로 넣어 주세요"
    private val model get() = File(dir, "model.gguf")
    private val prefs get() = app.getSharedPreferences("s", 0)

    fun start(c: Context) {
        if (ready) return; ready = true; app = c.applicationContext; dir = app.filesDir
        File(dir, "model.part").delete(); talk = Talk(app.assets.open("talk.txt").readBytes().decodeToString())
        store = try { Store.of(String(AtomicFile(File(dir, "talk.json")).readFully())) } catch (e: Exception) { Store() }
        runs = Native.supported(); if (!runs) { state = State.BAD; why = "이 폰은 너무 오래돼서 AI를 못 돌려요"; return }
        pace = Pace.of(Runtime.getRuntime().availableProcessors(), prefs.getString("pace", null))
        if (!model.exists()) return
        if (prefs.getBoolean("waking", false)) { state = State.BAD; why = "지난번에 깨우다가 멈췄어요.\n다시 깨우거나 더 작은 파일을 넣어 주세요" }
        else if (model.length() > limit) { state = State.BAD; why = tooBig(model.length()) } else wake()
    }
    private fun say() { ui.post { on?.invoke() } }
    fun save() { val s = store.json().toByteArray(); io.execute { val f = AtomicFile(File(dir, "talk.json")); val o = f.startWrite(); try { o.write(s); f.finishWrite(o) } catch (e: Exception) { f.failWrite(o) } } }

    fun wake() {
        state = State.LOADING; why = ""; since = System.nanoTime(); val my = ++turn; prefs.edit().putBoolean("waking", true).commit()
        ui.post(object : Runnable { override fun run() { if (state == State.LOADING && my == turn) { tick?.invoke(); ui.postDelayed(this, 500) } } })
        on?.invoke()
        work.execute {
            if (h != 0L) { Native.free(h); h = 0 }
            val x = if (my == turn) Native.load(model.path.toByteArray(), pace.next()) else 0L
            ui.post { prefs.edit().putBoolean("waking", false).apply(); if (my != turn) { if (x != 0L) work.execute { Native.free(x) }; return@post }
                h = x; if (x == 0L) { state = State.BAD; why = "이 파일은 못 읽어요.\n다른 AI 파일을 넣어 주세요" } else { state = State.READY; warm() }; on?.invoke() }
        }
    }

    /** 받은 파일을 앱 안으로 옮기고, 진짜 AI 파일인지 확인 */
    fun bring(u: Uri) {
        if (busy != null || state == State.COPYING) return
        if (state == State.LOADING) { turn++; Native.quitLoad() }   // 깨우던 건 그만두고 새 파일로
        state = State.COPYING; part = 0f; why = "파일 확인 중"; say()
        work.execute {
            val p = File(dir, "model.part"); var err = ""
            try {
                val size = app.contentResolver.query(u, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L } ?: 0L
                if (size > limit) throw Exception(tooBig(size))
                val free = dir.usableSpace
                if (size > 0 && free < size + 200_000_000) throw Exception("저장 공간이 ${(size + 200_000_000 - free) / 1_000_000 + 1}MB 모자라요")
                app.contentResolver.openInputStream(u)!!.use { i -> p.outputStream().use { o ->
                    val b = ByteArray(1 shl 20); var n = 0L; var first = true; var t = 0L
                    while (true) { val k = i.read(b); if (k < 0) break
                        if (first) { first = false; if (k < 4 || String(b, 0, 4, Charsets.US_ASCII) != "GGUF") throw Exception("AI 파일이 아니에요.\n이름이 .gguf로 끝나는 파일을 골라 주세요") }
                        o.write(b, 0, k); n += k
                        if (System.nanoTime() - t > 60_000_000) { t = System.nanoTime(); val now = n; ui.post { part = if (size > 0) now.toFloat() / size else 0f; why = "앱 안으로 옮기는 중 ${now / 1_000_000}" + (if (size > 0) " / ${size / 1_000_000}MB" else "MB"); tick?.invoke() } } }
                    if (size > 0 && n != size) throw Exception("파일이 끝까지 안 왔어요. 다시 골라 주세요") } }
            } catch (e: Exception) { err = e.message ?: "옮기다가 멈췄어요" }
            ui.post { if (err.isEmpty()) { if (h != 0L) { Native.free(h); h = 0 }; model.delete(); p.renameTo(model); prefs.edit().remove("pace").apply(); pace = Pace(Runtime.getRuntime().availableProcessors()); wake() }
                      else { p.delete(); state = if (h != 0L) State.READY else State.BAD; why = err }; on?.invoke() }
        }
    }

    private fun pack(m: List<Pair<String, String>>) = m.map { it.first.toByteArray() }.toTypedArray() to m.map { it.second.toByteArray() }.toTypedArray()
    /** 빈 대화면 말투 본보기를 미리 읽어 둠 → 첫 답이 빨리 나옴 */
    fun warm() { if (state == State.READY && busy == null && store.chat.log.isEmpty()) { val (r, t) = pack(talk.lead(store.scorer.style())); work.execute { Native.warm(h, r, t) } } }

    fun send(text: String) {
        if (busy != null || state != State.READY) return
        val c = store.chat; if (c.log.isEmpty()) c.style = store.scorer.style()
        c.log.add(Line(true, text))
        Talk.plain(text, c.style.startsWith("존댓말"))?.let { c.log.add(Line(false, it)); save(); on?.invoke(); return }
        busy = c; doing = "읽는 중"; save(); on?.invoke()
        val (roles, texts) = pack(talk.lead(c.style) + c.log.map { (if (it.me) "user" else "assistant") to it.t })
        work.execute {
            val n = pace.next(); Native.threads(h, n)
            val a = Native.generate(h, roles, texts, 320, Random.nextInt(), Talk.foreign(text)) { r, n, l ->
                ui.post { doing = if (l == 0) "읽는 중 ${r * 100 / maxOf(1, n)}%" else "답 2개 쓰는 중 · ${l}자"; tick?.invoke() } }?.map { String(it).trim() }
            pace.saw(n, Native.speed(h)); prefs.edit().putString("pace", pace.text()).apply()
            ui.post {
                busy = null
                if (store.chats.none { it === c }) { work.execute { Native.reset(h) }; on?.invoke(); return@post }   // 그새 지운 대화
                if (a == null || a.all { it.isEmpty() }) { if (c.log.lastOrNull()?.me == true) c.log.add(Line(false, "답을 못 만들었어요. 한 번 더 말해 주세요.")); work.execute { Native.reset(h) } }
                else {
                    val k = if (a[1].isEmpty() || (a[0].isNotEmpty() && store.scorer.score(a[0]) >= store.scorer.score(a[1]))) 0 else 1
                    c.log.add(Line(false, a[k], a[1 - k].takeIf { it.isNotEmpty() && it != a[k] })); work.execute { Native.choose(h, k) }
                }
                save(); on?.invoke()
            }
        }
    }
    fun halt() { if (h != 0L) Native.stop(h) }

    fun vote(l: Line, y: Int): String {
        val s = store.scorer; val same = l.v == y; l.v?.let { s.undo(l.t, it, l.ve); l.v = null }
        if (!same) { l.ve = s.teach(l.t, y); l.v = y }; save(); return if (same) "되돌렸어요" else s.said(l.t, y)
    }
    fun forget() { store.scorer = Scorer(); store.chats.forEach { c -> c.style = ""; c.log.forEach { it.v = null; it.u = null } }; save() }
    fun wipe() { halt(); store = Store(); save(); if (busy == null && h != 0L) work.execute { Native.reset(h) }; warm() }
}
