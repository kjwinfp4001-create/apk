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
    val hasModel get() = active.isNotEmpty() && model.exists()
    /** 이 폰 램으로 무리 없는 파일 크기. 넘어도 넣을 수는 있음 */
    private val room get() = android.app.ActivityManager.MemoryInfo().also { app.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }.totalMem * 35 / 100
    fun sizeOf(u: Uri): Long = try { app.contentResolver.query(u, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L } ?: 0L } catch (e: Exception) { 0L }
    private fun nameOf(u: Uri): String = try { app.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } } catch (e: Exception) { null } ?: "AI.gguf"
    /** 겹치지 않는 파일 이름 */
    private fun free(n: String): String { val b = n.removeSuffix(".gguf").replace(Regex("[/\\\\:*?\"<>|\\s]+"), " ").trim().take(60).ifEmpty { "AI" }; var k = 1; var f = "$b.gguf"; while (File(shelf, f).exists()) f = "$b (${++k}).gguf"; return f }
    fun heavy(n: Long) = n > room
    /** 최대 답변 시간(초), 0이면 제한 없음 */
    var limit: Int
        get() = prefs.getInt("limit", 30)
        set(v) { prefs.edit().putInt("limit", v).apply() }
    /** 답 2개를 써서 채점 AI가 고르기. 끄면 1개만 써서 빠름 */
    var two: Boolean
        get() = prefs.getBoolean("two", false)
        set(v) { prefs.edit().putBoolean("two", v).apply() }
    var draft = ""; private set                                 // 쓰는 중인 답
    var asking = false; private set                             // "그래도 계속?" 묻는 중
    @Volatile private var halted = false
    // ---- AI 파일 여러 개: 한 번에 하나만 깨어 있음 ----
    private val shelf get() = File(dir, "models").apply { mkdirs() }
    var active: String
        get() = prefs.getString("model", "") ?: ""
        private set(v) { prefs.edit().putString("model", v).commit() }
    private var before: String                                  // 바로 전에 잘 되던 파일: 새 파일이 안 되면 돌아갈 곳
        get() = prefs.getString("before", "") ?: ""
        set(v) { prefs.edit().putString("before", v).commit() }
    private val model get() = File(shelf, active)
    fun models(): List<File> = (shelf.listFiles() ?: emptyArray()).filter { it.name.endsWith(".gguf") }.sortedBy { it.lastModified() }
    fun label(f: String) = prefs.getString("label/$f", null) ?: f.removeSuffix(".gguf")
    /** 다른 파일로 바꿔 씀 */
    fun use(f: String) { if (busy != null || state == State.COPYING || (f == active && state != State.BAD) || !File(shelf, f).exists()) return; if (state == State.READY) before = active; active = f; wake() }
    fun drop(f: String) { if (busy != null || f == active) return; File(shelf, f).delete(); if (before == f) before = ""; on?.invoke() }
    private val prefs get() = app.getSharedPreferences("s", 0)

    fun start(c: Context) {
        if (ready) return; ready = true; app = c.applicationContext; dir = app.filesDir
        File(shelf, "새파일.part").delete(); talk = Talk(app.assets.open("talk.txt").readBytes().decodeToString())
        store = try { Store.of(String(AtomicFile(File(dir, "talk.json")).readFully())) } catch (e: Exception) { Store() }
        runs = Native.supported(); if (!runs) { state = State.BAD; why = "이 폰은 너무 오래돼서 AI를 못 돌려요"; return }
        File(dir, "model.gguf").let { if (it.exists()) { it.renameTo(File(shelf, "model.gguf")); active = "model.gguf" } }   // 파일이 하나뿐이던 예전 앱에서 옮겨 옴
        if (!hasModel) active = models().firstOrNull()?.name ?: ""
        if (!hasModel) return
        val died = prefs.getBoolean("waking", false)
        if (died) { state = State.BAD; why = back("${label(active)}: 깨우다가 꺼졌어요.") } else wake()
    }
    private fun say() { ui.post { on?.invoke() } }
    fun save() { val s = store.json().toByteArray(); io.execute { val f = AtomicFile(File(dir, "talk.json")); val o = f.startWrite(); try { o.write(s); f.finishWrite(o) } catch (e: Exception) { f.failWrite(o) } } }

    /** 안 되는 파일이면 전에 잘 되던 파일로 되돌림 */
    private fun back(s: String): String {
        prefs.edit().putBoolean("waking", false).apply(); val b = before
        if (b.isEmpty() || b == active || !File(shelf, b).exists()) return "$s\n다시 깨우거나 다른 파일을 넣어 주세요"
        active = b; return "$s 전에 쓰던 ${label(b)}(으)로 되돌렸어요.\n\"다시 깨우기\"를 눌러 주세요"
    }

    fun wake() {
        val f = active; if (f.isEmpty()) return; pace = Pace.of(Runtime.getRuntime().availableProcessors(), prefs.getString("pace/$f", null))
        state = State.LOADING; why = ""; since = System.nanoTime(); val my = ++turn; prefs.edit().putBoolean("waking", true).commit()
        ui.post(object : Runnable { override fun run() { if (state == State.LOADING && my == turn) { tick?.invoke(); ui.postDelayed(this, 500) } } })
        on?.invoke()
        work.execute {
            if (h != 0L) { Native.free(h); h = 0 }
            val x = if (my == turn) Native.load(File(shelf, f).path.toByteArray(), pace.next()) else 0L
            ui.post { prefs.edit().putBoolean("waking", false).apply(); if (my != turn) { if (x != 0L) work.execute { Native.free(x) }; return@post }
                h = x; if (x == 0L) { state = State.BAD; why = back("${label(f)}: 못 읽는 파일이에요.") } else { state = State.READY; before = f; if (f == "model.gguf") String(Native.name(x)).trim().let { n -> if (n.isNotEmpty()) prefs.edit().putString("label/$f", n).apply() }; warm() }; on?.invoke() }
        }
    }

    /** 받은 파일을 앱 안으로 옮기고, 진짜 AI 파일인지 확인 */
    fun bring(u: Uri) {
        if (busy != null || state == State.COPYING) return
        if (state == State.LOADING) { turn++; Native.quitLoad() }   // 깨우던 건 그만두고 새 파일로
        state = State.COPYING; part = 0f; why = "파일 확인 중"; say()
        work.execute {
            val p = File(shelf, "새파일.part"); var err = ""
            try {
                val size = sizeOf(u)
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
            ui.post { if (err.isEmpty()) { val f = free(nameOf(u)); p.renameTo(File(shelf, f)); File(shelf, f).setLastModified(System.currentTimeMillis()); active = f; wake() }
                      else { p.delete(); state = if (h != 0L) State.READY else State.BAD; why = err }; on?.invoke() }
        }
    }

    private fun pack(m: List<Pair<String, String>>) = m.map { it.first.toByteArray() }.toTypedArray() to m.map { it.second.toByteArray() }.toTypedArray()
    /** 빈 대화면 말투 본보기를 미리 읽어 둠 → 첫 답이 빨리 나옴 */
    fun warm() { if (state == State.READY && busy == null && store.chat.log.isEmpty()) { Native.stop(h, false); val (r, t) = pack(talk.lead(store.scorer.style())); work.execute { Native.warm(h, r, t) } } }

    fun send(text: String) {
        if (busy != null || state != State.READY) return
        val c = store.chat; if (c.log.isEmpty()) c.style = store.scorer.style()
        c.log.add(Line(true, text))
        Talk.plain(text, c.style.startsWith("존댓말"))?.let { c.log.add(Line(false, it)); save(); on?.invoke(); return }
        write(c, null)
    }
    /** 마지막 답에만: 다른 답을 그때 써 줌 */
    fun canRedo(l: Line): Boolean { val g = store.chat.log; return l.o == null && g.size > 1 && g.last() === l && g[g.size - 2].me && Talk.plain(g[g.size - 2].t, false) == null }
    fun redo(l: Line) { if (busy == null && state == State.READY && canRedo(l)) write(store.chat, l) }

    private fun write(c: Chat, redo: Line?) {
        val text = c.log.last { it.me }.t; val count = if (redo == null && two) 2 else 1
        busy = c; draft = ""; doing = "읽는 중"; asking = false; halted = false; Native.stop(h, false); save(); on?.invoke()
        val t0 = System.nanoTime(); val lim = Limit(limit); var wait = 0.0; var read = 0; var total = 0; var wrote = 0
        fun passed() = (System.nanoTime() - t0) / 1e9
        fun beat() {   // 글자가 안 늘어도 초는 계속 흐르고, 시간이 되면 물어봄
            val s = passed().toInt(); doing = if (wrote == 0) "읽는 중 ${if (total > 0) "${read * 100 / total}% " else ""}· ${s}초" else "${if (count == 2) "답 2개 쓰는 중" else "쓰는 중"} · ${wrote}자 · ${s}초"
            if (lim.over(passed(), wait, read, total, wrote > 0)) asking = true
            tick?.invoke()
        }
        ui.postDelayed(object : Runnable { override fun run() { if (busy === c) { beat(); ui.postDelayed(this, 1000) } } }, 1000)
        val (roles, texts) = pack(talk.lead(c.style) + c.log.filter { it !== redo }.map { (if (it.me) "user" else "assistant") to it.t })
        work.execute {
            val n = pace.next(); Native.threads(h, n)
            val w = passed(); ui.post { wait = w }
            val a = if (halted) null else Native.generate(h, roles, texts, 320, Random.nextInt(), Talk.foreign(text), count, redo != null) { r, n, l, t ->
                val d = t?.let { String(it) }; ui.post { if (busy === c) { read = r; total = n; wrote = l; if (d != null) draft = d; beat() } } }?.map { String(it).trim() }
            pace.saw(n, Native.speed(h)); prefs.edit().putString("pace/$active", pace.text()).apply()
            ui.post {
                busy = null; asking = false; draft = ""
                if (store.chats.none { it === c }) { work.execute { Native.reset(h) }; on?.invoke(); return@post }   // 그새 지운 대화
                if (redo != null) { if (a == null || a[0].isEmpty() || a[0] == redo.t) { work.execute { Native.reset(h) } } else { redo.o = a[0]; redo.swap(); work.execute { Native.choose(h, 0) } } }
                else if (a == null || a.all { it.isEmpty() }) { if (c.log.lastOrNull()?.me == true) c.log.add(Line(false, if (halted) "멈췄어요. 다시 물어봐도 돼요." else "답을 못 만들었어요. 한 번 더 말해 주세요.")); work.execute { Native.reset(h) } }
                else {
                    val k = if (a[1].isEmpty() || (a[0].isNotEmpty() && store.scorer.score(a[0]) >= store.scorer.score(a[1]))) 0 else 1
                    c.log.add(Line(false, a[k], a[1 - k].takeIf { it.isNotEmpty() && it != a[k] })); work.execute { Native.choose(h, k) }
                }
                save(); on?.invoke()
            }
        }
    }
    fun halt() { if (busy != null && h != 0L) { halted = true; asking = false; Native.stop(h, true); tick?.invoke() } }
    fun goOn() { asking = false; tick?.invoke() }

    fun vote(l: Line, y: Int): String {
        val s = store.scorer; val same = l.v == y; l.v?.let { s.undo(l.t, it, l.ve); l.v = null }
        if (!same) { l.ve = s.teach(l.t, y); l.v = y }; save(); return if (same) "되돌렸어요" else s.said(l.t, y)
    }
    fun forget() { store.scorer = Scorer(); store.chats.forEach { c -> c.style = ""; c.log.forEach { it.v = null; it.u = null } }; save() }
    fun wipe() { halt(); store = Store(); save(); if (busy == null && h != 0L) work.execute { Native.reset(h) }; warm() }
}
