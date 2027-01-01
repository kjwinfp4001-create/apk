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
    private val model get() = File(dir, "model.gguf")
    private val prefs get() = app.getSharedPreferences("s", 0)

    fun start(c: Context) {
        if (ready) return; ready = true; app = c.applicationContext; dir = app.filesDir
        File(dir, "model.part").delete(); talk = Talk(app.assets.open("talk.txt").readBytes().decodeToString())
        store = try { Store.of(String(AtomicFile(File(dir, "talk.json")).readFully())) } catch (e: Exception) { Store() }
        if (!Native.supported()) { state = State.BAD; why = "이 폰은 너무 오래돼서 AI를 못 돌려요"; return }
        if (model.exists()) wake()
    }
    private fun say() { ui.post { on?.invoke() } }
    fun save() { val s = store.json().toByteArray(); io.execute { val f = AtomicFile(File(dir, "talk.json")); val o = f.startWrite(); try { o.write(s); f.finishWrite(o) } catch (e: Exception) { f.failWrite(o) } } }

    private fun wake() {
        state = State.LOADING
        work.execute {
            if (h != 0L) { Native.free(h); h = 0 }
            val n = prefs.getInt("threads", 0); val x = Native.load(model.path.toByteArray(), n)
            if (x != 0L && n == 0) prefs.edit().putInt("threads", Native.tune(x)).apply()   // 처음 한 번만 이 폰에 맞춤
            ui.post { h = x; if (x == 0L) { model.delete(); state = State.BAD; why = "이 파일은 못 읽어요.\n다시 받아서 넣어 주세요" } else { state = State.READY; warm() }; on?.invoke() }
        }
    }

    /** 받은 파일을 앱 안으로 옮기고, 진짜 AI 파일인지 확인 */
    fun bring(u: Uri) {
        if (busy != null || state == State.COPYING || state == State.LOADING) return
        state = State.COPYING; part = 0f; why = "파일 확인 중"; say()
        work.execute {
            val p = File(dir, "model.part"); var err = ""
            try {
                val size = app.contentResolver.query(u, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L } ?: 0L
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
            ui.post { if (err.isEmpty()) { if (h != 0L) { Native.free(h); h = 0 }; model.delete(); p.renameTo(model); prefs.edit().remove("threads").apply(); wake() }
                      else { p.delete(); if (h != 0L) { state = State.READY } else state = State.BAD; why = err }; on?.invoke() }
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
            val a = Native.generate(h, roles, texts, 320, Random.nextInt(), Talk.foreign(text)) { r, n, l ->
                ui.post { doing = if (l == 0) "읽는 중 ${r * 100 / maxOf(1, n)}%" else "답 2개 쓰는 중 · ${l}자"; tick?.invoke() } }?.map { String(it).trim() }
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
