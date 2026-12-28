package com.example.vocab

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Word(val level: String, val sub: String, val en: String, val ko: String, val pron: String) {
    val key: String get() = "$level|$sub|$en"
}

object Data {
    val levels = listOf(
        "dojae" to "도제용 영어", "suneung" to "수능 영어", "high" to "고등 영어",
        "mid" to "중등 영어", "elem" to "초등 영어", "basic" to "영어 기초"
    )
    val subs = listOf(
        "computer" to "컴퓨터", "coding" to "코딩", "talk" to "회화", "elec" to "전기·전자",
        "mech" to "기계", "safety" to "안전", "work" to "직장생활"
    )
    private var cache: List<Word>? = null
    private var sentCache: Map<String, List<Pair<String, String>>>? = null

    /** 기본 단어 + 추가 단어. GitHub에서 받은 파일이 있으면 그걸 쓰고, 없으면 앱에 든 단어 */
    fun all(ctx: Context): List<Word> { load(ctx); return cache!! }
    /** 단어마다 예문 3개 (영어, 한글 해석) */
    fun sentences(ctx: Context): Map<String, List<Pair<String, String>>> { load(ctx); return sentCache!! }
    fun reset() { cache = null; sentCache = null }

    /** 추가 단어장 이름들 (단어가 있는 것만) */
    fun books(ctx: Context): List<String> = all(ctx).filter { it.level == "custom" }.map { it.sub }.distinct()

    private fun load(ctx: Context) {
        if (cache != null) return
        val words = mutableListOf<Word>()
        val sents = mutableMapOf<String, List<Pair<String, String>>>()
        val base = parse(File(ctx.filesDir, "base.tsv"), false)
        if (base.size >= 100) base.forEach { (w, ss) -> words.add(w); sents[w.key] = ss }
        else {
            ctx.assets.open("words.tsv").bufferedReader(Charsets.UTF_8).readLines().filter { it.isNotBlank() }.forEach {
                val p = it.split("\t"); words.add(Word(p[0], p[1], p[2], p[3], p[4]))
            }
            ctx.assets.open("sentences.tsv").bufferedReader(Charsets.UTF_8).readLines().filter { it.isNotBlank() }.forEach {
                val p = it.split("\t")
                sents["${p[0]}|${p[1]}|${p[2]}"] = listOf(p[3] to p[4], p[5] to p[6], p[7] to p[8])
            }
        }
        parse(File(ctx.filesDir, "custom.tsv"), true).forEach { (w, ss) -> words.add(w); sents[w.key] = ss }
        cache = words.distinctBy { it.key }; sentCache = sents
    }

    /** 한 줄씩 읽기. 형식이 틀린 줄은 건너뜀 */
    private fun parse(f: File, custom: Boolean): List<Pair<Word, List<Pair<String, String>>>> {
        if (!f.exists()) return emptyList()
        return parseText(f.readText(Charsets.UTF_8), custom)
    }

    fun parseText(text: String, custom: Boolean): List<Pair<Word, List<Pair<String, String>>>> =
        text.split("\n").mapNotNull { line ->
            val p = line.trimEnd('\r').split("\t")
            if (p.size < if (custom) 10 else 11) return@mapNotNull null
            if (p[0] == "단계" || p[0] == "단어장") return@mapNotNull null
            if (custom) {
                if (p[0].isBlank() || p[1].isBlank() || p[2].isBlank()) return@mapNotNull null
                Word("custom", p[0].trim(), p[1].trim(), p[2].trim(), p[3].trim()) to
                    listOf(p[4] to p[5], p[6] to p[7], p[8] to p[9]).filter { it.first.isNotBlank() }
            } else {
                if (p[2].isBlank() || p[3].isBlank()) return@mapNotNull null
                Word(p[0].trim(), p[1].trim(), p[2].trim(), p[3].trim(), p[4].trim()) to
                    listOf(p[5] to p[6], p[7] to p[8], p[9] to p[10])
            }
        }

    /** 예문에서 단어(변형 포함)를 찾는 규칙 — 웹판과 같음 */
    fun highlight(word: String): Regex {
        val w = word.lowercase()
        val stem = if (w.length > 3 && (w.endsWith("e") || w.endsWith("y"))) w.dropLast(1) else w
        val last = Regex.escape(stem.takeLast(1))
        return Regex(
            "\\b(" + Regex.escape(stem) + "(?:" + last + ")?(?:e|y|i)?(?:s|es|d|ed|ing|er|ers|or|ly|ion|ions|ation|ment|ies|ied|ive|ous|al|ally|ance|ence)?)\\b",
            RegexOption.IGNORE_CASE
        )
    }

    fun levelName(id: String) = if (id == "custom") "추가 단어" else levels.firstOrNull { it.first == id }?.second ?: id
    fun subName(id: String) = subs.firstOrNull { it.first == id }?.second ?: id
}

/** GitHub english 저장소에서 단어 받아 오기 (하루 몇 번만) */
object Sync {
    private const val BASE = "https://raw.githubusercontent.com/kjwinfp4001-create/english/main/"
    @Volatile private var running = false

    fun lastTime(ctx: Context) = ctx.getSharedPreferences("app", Context.MODE_PRIVATE).getLong("syncAt", 0L)

    fun fetch(ctx: Context, force: Boolean, done: (Boolean) -> Unit) {
        val app = ctx.applicationContext
        val due = System.currentTimeMillis() - lastTime(app) > 60 * 1000L
        if (running || (!force && !due)) { done(false); return }
        running = true
        Thread {
            var ok = false
            try {
                val base = get(BASE + "words.tsv")
                val custom = get(BASE + "custom.tsv")
                if (base != null && Data.parseText(base, false).size >= 100) {
                    File(app.filesDir, "base.tsv").writeText(base, Charsets.UTF_8); ok = true
                }
                if (custom != null) { File(app.filesDir, "custom.tsv").writeText(custom, Charsets.UTF_8); ok = true }
                if (ok) {
                    Data.reset()
                    app.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putLong("syncAt", System.currentTimeMillis()).apply()
                }
            } catch (_: Exception) { }
            running = false
            val r = ok
            Handler(Looper.getMainLooper()).post { done(r) }
        }.start()
    }

    private fun get(url: String): String? {
        val c = URL(url + "?t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000; c.useCaches = false
        return try { if (c.responseCode == 200) c.inputStream.bufferedReader(Charsets.UTF_8).readText() else null } finally { c.disconnect() }
    }
}

/** 기존 단어 학습장 / 추가 단어 학습장 (진도는 따로 저장) */
object Mode {
    const val BASE = "base"
    const val CUSTOM = "custom"
    fun get(ctx: Context) = ctx.getSharedPreferences("app", Context.MODE_PRIVATE).getString("mode", BASE)!!
    fun set(ctx: Context, m: String) = ctx.getSharedPreferences("app", Context.MODE_PRIVATE).edit().putString("mode", m).apply()
}

class Store(private val ctx: Context, val mode: String = Mode.get(ctx)) {
    private val sfx = if (mode == Mode.CUSTOM) "_custom" else ""
    private val p = ctx.getSharedPreferences("vocab$sfx", Context.MODE_PRIVATE)
    private val st = ctx.getSharedPreferences("stats", Context.MODE_PRIVATE)

    val active get() = p.getBoolean("active", false)
    val level get() = p.getString("level", "basic")!!
    val subs: List<String> get() = p.getString("subs", "")!!.split(Regex("[,\n]")).filter { it.isNotEmpty() }
    val goal get() = p.getInt("goal", 0)
    val day get() = p.getInt("day", 1)
    val learned get() = p.getInt("learned", 0)
    val quizDone get() = p.getBoolean("quizDone", false)
    val bedH get() = p.getInt("bedH", 22)
    val bedM get() = p.getInt("bedM", 0)
    val mornH get() = p.getInt("mornH", 7)
    val mornM get() = p.getInt("mornM", 30)
    val fresh get() = list("fresh")
    val finished get() = active && quizDone && learned >= goal

    private fun list(k: String) = p.getString(k, "")!!.split("\n").filter { it.isNotEmpty() }
    private val used get() = p.getStringSet("used", emptySet())!!.toSet()

    fun words(keys: List<String>): List<Word> {
        val m = Data.all(ctx).associateBy { it.key }
        return keys.mapNotNull { m[it] }
    }
    /** 새 단어가 맨 앞, 그다음 복습 단어 */
    val today: List<Word> get() {
        val f = list("fresh")
        return words(f + list("today").filter { it !in f })
    }
    val run get() = words(list("run"))

    fun levelWords(level: String, subs: List<String>) = Data.all(ctx).filter {
        it.level == level && (level != "dojae" && level != "custom" || it.sub in subs)
    }

    fun pool(level: String, subs: List<String>) = levelWords(level, subs).filter { it.key !in used }

    /** 남은 단어가 없으면 그 단계 기록을 지우고 처음부터. 지웠으면 true */
    fun resetUsedIfEmpty(level: String, subs: List<String>): Boolean {
        if (pool(level, subs).isNotEmpty()) return false
        val keys = levelWords(level, subs).map { it.key }.toSet()
        p.edit().putStringSet("used", used - keys).apply()
        return true
    }

    fun setBed(h: Int, m: Int) = p.edit().putInt("bedH", h).putInt("bedM", m).apply()
    fun setMorning(h: Int, m: Int) = p.edit().putInt("mornH", h).putInt("mornM", m).apply()
    var askedExact: Boolean
        get() = p.getBoolean("askedExact", false)
        set(v) = p.edit().putBoolean("askedExact", v).apply()

    fun start(level: String, subs: List<String>, goal: Int) {
        p.edit().putBoolean("active", true).putString("level", level).putString("subs", subs.joinToString("\n"))
            .putInt("goal", goal).putInt("day", 1).also { ld.edit().clear().apply() }.putInt("learned", 0).putString("run", "").apply()
        pickToday()
    }

    /** 시연용 '처음부터': 진도·배운 단어·기록·시간 설정 전부 지우기 */
    fun wipeAll() { p.edit().clear().commit(); st.edit().clear().commit(); ld.edit().clear().commit() }

    fun stop() = p.edit().putBoolean("active", false).apply()

    private fun now() = SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(Date())

    private fun pickToday() {
        // 누적 복습: 1일차 5개, 다음 날부터 지금까지 배운 단어 전부 + 새 단어 2개
        val n = minOf(if (day == 1) 5 else 2, goal - learned)
        val chosen = pool(level, subs).shuffled().take(n)
        val keys = chosen.map { it.key }
        val run = list("run") + keys
        ld.edit().apply { keys.forEach { putInt(it, day) } }.apply()
        p.edit().putString("today", run.joinToString("\n"))
            .putString("fresh", keys.joinToString("\n"))
            .putString("run", run.joinToString("\n"))
            .putStringSet("used", used + keys)
            .putInt("learned", learned + chosen.size)
            .putBoolean("quizDone", false)
            .putString("date", now()).apply()
    }

    /** 날짜가 바뀌었고 어제 퀴즈를 끝냈으면 다음 날 단어로 */
    fun refresh() {
        if (!active || !quizDone || finished) return
        if (p.getString("date", "") == now()) return
        p.edit().putInt("day", day + 1).apply()
        pickToday()
    }

    fun setQuizDone() = p.edit().putBoolean("quizDone", true).apply()

    fun stat(w: Word): Pair<Int, Int> {
        val s = st.getString(w.key, "0,0")!!.split(",")
        return s[0].toInt() to s[1].toInt()
    }

    // ---------- 예문: 단어를 배운 날부터 하루에 1개씩, 3개까지 ----------
    private val ld = ctx.getSharedPreferences("learnDay$sfx", Context.MODE_PRIVATE)
    private fun learnDay(key: String): Int? {
        if (!ld.contains(key)) {
            if (key !in list("run")) return null
            ld.edit().putInt(key, day).apply() // 예전에 배운 단어는 오늘부터 시작
        }
        return ld.getInt(key, day)
    }
    // 예문이 없거나 적은 단어도 있어요 (선생님이 예문 없이 넣은 단어)
    private fun sentMax(w: Word): Int = minOf(3, Data.sentences(ctx)[w.key]?.size ?: 0)
    fun openCount(w: Word): Int = learnDay(w.key)?.let { minOf(sentMax(w), day - it + 1) } ?: 0
    fun isNewSentence(w: Word): Boolean = learnDay(w.key)?.let { day - it + 1 <= sentMax(w) } ?: false

    fun record(w: Word, ok: Boolean) {
        val (c, x) = stat(w)
        st.edit().putString(w.key, if (ok) "${c + 1},$x" else "$c,${x + 1}").apply()
    }
}
