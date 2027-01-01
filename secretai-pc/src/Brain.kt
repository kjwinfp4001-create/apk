package com.example.secretai

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.util.concurrent.Executors
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.random.Random

/** PC에서 빠른 스레드 수 찾기: 대화하면서 번갈아 써 보고 빠른 쪽에 머묾 */
class Speed(cores: Int, private val seen: MutableMap<Int, Double>) {
    private val tries = listOf(cores / 2, cores * 3 / 4, cores / 3).map { it.coerceIn(1, 16) }.distinct()
    fun next() = tries.firstOrNull { it !in seen } ?: tries.maxByOrNull { seen[it]!! }!!
    fun saw(n: Int, v: Double) { if (v > 0) seen[n] = seen[n]?.let { it * .7 + v * .3 } ?: v }
    fun json() = JSONObject().also { j -> seen.forEach { (k, v) -> j.put("$k", v) } }
    companion object { fun of(cores: Int, j: JSONObject?) = Speed(cores, HashMap<Int, Double>().apply { j?.m?.forEach { (k, v) -> put(k.toInt(), (v as Number).toDouble()) } }) }
}

/** 대화·학습·엔진을 쥐고 있는 곳 (폰 앱 Brain의 PC판. 파일은 복사하지 않고 있는 자리에서 씀) */
object Brain {
    enum class State { NONE, LOADING, READY, BAD }
    var state = State.NONE; private set
    var why = ""; private set
    lateinit var store: Store; private set
    var busy: Chat? = null; private set
    var doing = ""; private set
    var draft = ""; private set
    var asking = false; private set
    var on: (() -> Unit)? = null
    var tick: (() -> Unit)? = null

    val dir = File(System.getProperty("secretai.dir") ?: (System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home")) + File.separator + "SecretAI").apply { mkdirs() }
    private val work = Executors.newSingleThreadExecutor { Thread(it, "ai").apply { isDaemon = true } }
    private val io = Executors.newSingleThreadExecutor { Thread(it, "save") }
    @Volatile private var h = 0L
    @Volatile private var turn = 0
    @Volatile private var halted = false
    private val cores = Runtime.getRuntime().availableProcessors()
    private lateinit var talk: Talk
    private lateinit var speed: Speed
    private var since = 0L
    val seconds get() = (System.nanoTime() - since) / 1_000_000_000
    /** 이 PC의 램 (바이트) */
    val ram = (java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).totalMemorySize
    private val roomy = ram > 7_000_000_000
    private val ctx = if (roomy) 4096 else 2048
    private val longest = if (roomy) 900 else 320

    // ---- 설정 ----
    private var set = JSONObject()
    private fun write(name: String, s: String) = io.execute { try { val t = File(dir, "$name.tmp"); t.writeText(s); Files.move(t.toPath(), File(dir, name).toPath(), REPLACE_EXISTING, ATOMIC_MOVE) } catch (e: Exception) { System.err.println("저장 실패: $e") } }
    private fun keep(k: String, v: Any) { set.put(k, v); write("settings.json", set.toString()) }
    /** 최대 답변 시간(초), 0이면 제한 없음 */
    var limit: Int get() = set.optInt("limit", 30); set(v) = keep("limit", v)
    /** 답 2개를 써서 채점 AI가 고르기 */
    var two: Boolean get() = set.optBoolean("two"); set(v) = keep("two", v)
    var active: String get() = set.optString("model"); private set(v) = keep("model", v)
    private var before: String get() = set.optString("before"); set(v) = keep("before", v)
    fun models(): List<File> = set.optJSONArray("models")?.a?.map { File(it.toString()) } ?: emptyList()
    private fun models(l: List<File>) = keep("models", JSONArray(l.map { it.path }))
    fun label(p: String) = File(p).name.removeSuffix(".gguf")
    fun heavy(f: File) = f.length() > ram * 6 / 10

    fun start() {
        talk = Talk(Brain::class.java.getResourceAsStream("/talk.txt")!!.readBytes().decodeToString())
        set = try { JSONObject(File(dir, "settings.json").readText()) } catch (e: Exception) { JSONObject() }
        store = try { Store.of(File(dir, "talk.json").readText()) } catch (e: Exception) { Store() }
        if (active.isEmpty()) return
        if (!File(active).exists()) { state = State.BAD; why = "${label(active)} 파일이 없어졌어요.\n옮겼거나 지웠으면 다시 골라 주세요" }
        else if (set.optBoolean("waking")) { state = State.BAD; why = back("${label(active)}: 깨우다가 꺼졌어요.") }
        else wake()
    }
    fun save() = write("talk.json", store.json())
    /** 끄기 전에 저장이 다 끝나길 기다림 */
    fun close() { halt(); io.shutdown(); io.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS) }

    private fun back(s: String): String {
        keep("waking", false); val b = before
        if (b.isEmpty() || b == active || !File(b).exists()) return "$s\n다시 깨우거나 다른 파일을 골라 주세요"
        active = b; return "$s 전에 쓰던 ${label(b)}(으)로 되돌렸어요.\n\"다시 깨우기\"를 눌러 주세요"
    }
    /** 파일 넣기: 진짜 AI 파일인지 첫 글자만 확인. 안 되면 이유를 돌려줌 */
    fun bring(f: File): String? {
        if (busy != null) return "답 쓰는 중엔 못 바꿔요"
        val ok = try { f.inputStream().use { val b = ByteArray(4); it.read(b) == 4 && String(b, Charsets.US_ASCII) == "GGUF" } } catch (e: Exception) { false }
        if (!ok) return "AI 파일이 아니에요.\n이름이 .gguf로 끝나는 파일을 골라 주세요"
        models((models() + f.absoluteFile).distinctBy { it.path }); use(f.absolutePath); return null
    }
    fun use(p: String) { if (busy != null || (p == active && state != State.BAD && state != State.NONE)) return; if (state == State.READY) before = active; active = p; wake() }
    /** 목록에서만 뺌. 파일은 안 지움 */
    fun drop(p: String) { if (busy != null || p == active) return; models(models().filter { it.path != p }); if (before == p) before = ""; on?.invoke() }

    fun wake() {
        val f = active; if (f.isEmpty()) return
        if (!File(f).exists()) { state = State.BAD; why = "${label(f)} 파일이 없어졌어요.\n옮겼거나 지웠으면 다시 골라 주세요"; on?.invoke(); return }
        if (state == State.LOADING) Native.quitLoad()
        speed = Speed.of(cores, set.optJSONObject("speed"))
        state = State.LOADING; why = ""; since = System.nanoTime(); val my = ++turn; keep("waking", true)
        Timer(500) { if (state == State.LOADING && my == turn) tick?.invoke() else (it.source as Timer).stop() }.start()
        on?.invoke()
        work.execute {
            if (h != 0L) { Native.free(h); h = 0 }
            val x = if (my == turn) Native.load(f.toByteArray(), speed.next(), ctx, roomy && File(f).length() < ram / 4) else 0L
            SwingUtilities.invokeLater {
                if (my != turn) { if (x != 0L) work.execute { Native.free(x) }; return@invokeLater }
                keep("waking", false); h = x
                if (x == 0L) { state = State.BAD; why = back("${label(f)}: 못 읽는 파일이에요.") } else { state = State.READY; before = f; warm() }
                on?.invoke()
            }
        }
    }

    /** 코드 물음이면 짧은 말투 본보기 대신 코딩용 지시를 씀 */
    private val CODE = Regex("코드|코딩|파이썬|자바|씨언어|C언어|함수|프로그램|알고리즘|버그|에러|오류|python|java|html|css|sql|#include|def |import ", RegexOption.IGNORE_CASE)
    private fun lead(style: String) = if (style == "코드") listOf("system" to "너는 코딩을 도와주는 AI야. 설명은 한국어로 짧게 하고, 코드는 ``` 안에 빠짐없이 써.") else talk.lead(style)
    private fun pack(m: List<Pair<String, String>>) = m.map { it.first.toByteArray() }.toTypedArray() to m.map { it.second.toByteArray() }.toTypedArray()
    fun warm() { if (state == State.READY && busy == null && store.chat.log.isEmpty()) { Native.stop(h, false); val (r, t) = pack(talk.lead(store.scorer.style())); work.execute { Native.warm(h, r, t) } } }

    fun send(text: String) {
        if (busy != null || state != State.READY) return
        val c = store.chat; if (c.log.isEmpty()) c.style = if (CODE.containsMatchIn(text)) "코드" else store.scorer.style()
        c.log.add(Line(true, text))
        Talk.plain(text, c.style.startsWith("존댓말"))?.let { c.log.add(Line(false, it)); save(); on?.invoke(); return }
        write(c, null)
    }
    fun canRedo(l: Line): Boolean { val g = store.chat.log; return l.o == null && g.size > 1 && g.last() === l && g[g.size - 2].me && Talk.plain(g[g.size - 2].t, false) == null }
    fun redo(l: Line) { if (busy == null && state == State.READY && canRedo(l)) write(store.chat, l) }

    private fun write(c: Chat, redo: Line?) {
        val text = c.log.last { it.me }.t; val count = if (redo == null && two) 2 else 1
        busy = c; draft = ""; doing = "읽는 중"; asking = false; halted = false; Native.stop(h, false); save(); on?.invoke()
        val t0 = System.nanoTime(); val lim = Limit(limit); var wait = 0.0; var read = 0; var total = 0; var wrote = 0
        fun passed() = (System.nanoTime() - t0) / 1e9
        fun beat() {
            val s = passed().toInt(); doing = if (wrote == 0) "읽는 중 ${if (total > 0) "${read * 100 / total}% " else ""}· ${s}초" else "${if (count == 2) "답 2개 쓰는 중" else "쓰는 중"} · ${wrote}자 · ${s}초"
            if (lim.over(passed(), wait, read, total, wrote > 0)) asking = true
            tick?.invoke()
        }
        Timer(1000) { if (busy === c) beat() else (it.source as Timer).stop() }.start()
        val (roles, texts) = pack(lead(c.style) + c.log.filter { it !== redo }.map { (if (it.me) "user" else "assistant") to it.t })
        work.execute {
            val n = speed.next(); Native.threads(h, n); val w = passed(); SwingUtilities.invokeLater { wait = w }
            var shown = 0L
            val a = if (halted) null else Native.generate(h, roles, texts, longest, Random.nextInt(), Talk.foreign(text), count, redo != null) { r, t, l, b ->
                val now = System.nanoTime(); if (l == 0 || now - shown > 40_000_000) { shown = now; val d = b?.let { String(it) }; SwingUtilities.invokeLater { if (busy === c) { read = r; total = t; wrote = l; if (d != null) draft = d; beat() } } } }?.map { String(it).trim() }
            speed.saw(n, Native.speed(h))
            SwingUtilities.invokeLater {
                keep("speed", speed.json()); busy = null; asking = false; draft = ""
                if (store.chats.none { it === c }) { work.execute { Native.reset(h) }; on?.invoke(); return@invokeLater }
                if (redo != null) { if (a == null || a[0].isEmpty() || a[0] == redo.t) work.execute { Native.reset(h) } else { redo.o = a[0]; redo.swap(); work.execute { Native.choose(h, 0) } } }
                else if (a == null || a.all { it.isEmpty() }) { if (c.log.lastOrNull()?.me == true) c.log.add(Line(false, if (halted) "멈췄어요. 다시 물어봐도 돼요." else "답을 못 만들었어요. 한 번 더 말해 주세요.")); work.execute { Native.reset(h) } }
                else { val k = if (a[1].isEmpty() || (a[0].isNotEmpty() && store.scorer.score(a[0]) >= store.scorer.score(a[1]))) 0 else 1
                    c.log.add(Line(false, a[k], a[1 - k].takeIf { it.isNotEmpty() && it != a[k] })); work.execute { Native.choose(h, k) } }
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

/** 윈도우 방화벽에 "이 앱은 바깥으로 못 나감" 규칙 넣기. 앱엔 통신 코드가 없지만 한 겹 더 */
object Wall {
    private const val NAME = "SecretAI offline"
    private val exe: String? = ProcessHandle.current().info().command().orElse(null)?.takeIf { it.endsWith("SecretAI.exe", true) }
    val possible get() = exe != null
    private val local = java.nio.charset.Charset.forName(System.getProperty("sun.jnu.encoding"))
    /** input은 표준 입력으로 줌: 따옴표가 든 명령을 인자로 주면 윈도우가 망가뜨려서 */
    private fun run(vararg c: String, input: String = ""): String = try { ProcessBuilder(*c).redirectErrorStream(true).start().let { p -> p.outputStream.use { it.write(input.toByteArray(local)) }; val s = String(p.inputStream.readBytes(), local); p.waitFor(); s } } catch (e: Exception) { "$e" }
    fun up() = exe != null && run("netsh", "advfirewall", "firewall", "show", "rule", "name=$NAME", "verbose").contains(exe, true)
    /** 관리자 허락 창이 한 번 뜸 */
    fun build(): Boolean { val e = exe ?: return false
        fun add(d: String) = "netsh advfirewall firewall add rule name=\"$NAME\" dir=$d action=block program=\"$e\" enable=yes profile=any"
        val all = "/c \"netsh advfirewall firewall delete rule name=\"$NAME\" & ${add("out")} & ${add("in")}\""
        log = run("powershell", "-NoProfile", "-Command", "-", input = "Start-Process cmd -Verb RunAs -Wait -WindowStyle Hidden -ArgumentList '${all.replace("'", "''")}'\r\n"); return up() }
    var log = ""; private set
}
