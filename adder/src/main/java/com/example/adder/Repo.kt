package com.example.adder

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** 추가 단어 한 개: 단어장, 단어, 뜻, 발음, 예문 3개(영어, 해석) */
data class CWord(
    val book: String, val en: String, val ko: String, val pron: String,
    val sents: List<Pair<String, String>>
) {
    // 예문은 없어도 돼요: 빈 예문은 빼고 앞으로 당겨서 항상 3칸
    fun line() = (listOf(book, en, ko, pron) +
        (sents.filter { it.first.isNotBlank() }.take(3) + List(3) { "" to "" }).take(3).flatMap { listOf(it.first, it.second) })
        .joinToString("\t") { it.replace("\t", " ").replace("\n", " ").trim() }
}

data class BWord(val level: String, val sub: String, val en: String, val ko: String, val pron: String)

/** GitHub english 저장소 읽고 쓰기 */
class Repo(ctx: Context) {
    companion object {
        const val OWNER = "kjwinfp4001-create"
        const val NAME = "english"
        const val HEADER = "단어장\t단어\t뜻\t발음\t예문1\t해석1\t예문2\t해석2\t예문3\t해석3"
        val LEVELS = listOf(
            "dojae" to "도제용 영어", "suneung" to "수능 영어", "high" to "고등 영어",
            "mid" to "중등 영어", "elem" to "초등 영어", "basic" to "영어 기초"
        )
        val SUBS = mapOf(
            "computer" to "컴퓨터", "coding" to "코딩", "talk" to "회화", "elec" to "전기·전자",
            "mech" to "기계", "safety" to "안전", "work" to "직장생활"
        )

        /** 예문 안에서 단어(변형 포함) 찾기 — 학습 앱과 같은 규칙 */
        fun highlight(word: String): Regex {
            val w = word.lowercase()
            val stem = if (w.length > 3 && (w.endsWith("e") || w.endsWith("y"))) w.dropLast(1) else w
            val last = Regex.escape(stem.takeLast(1))
            return Regex(
                "\\b(" + Regex.escape(stem) + "(?:" + last + ")?(?:e|y|i)?(?:s|es|d|ed|ing|er|ers|or|ly|ion|ions|ation|ment|ies|ied|ive|ous|al|ally|ance|ence)?)\\b",
                RegexOption.IGNORE_CASE
            )
        }
    }

    /** 토큰은 앱에 들어 있어요 (선생님이 입력할 필요 없음) */
    val token: String get() = BuildConfig.TOKEN.trim()

    var base: List<BWord> = emptyList(); private set
    var words: List<CWord> = emptyList(); private set
    var books: List<String> = emptyList(); private set
    private var wordsSha: String? = null
    private var booksSha: String? = null

    class Fail(msg: String) : Exception(msg)

    private fun api(method: String, path: String, body: JSONObject? = null): Pair<Int, String> {
        val c = URL("https://api.github.com/repos/$OWNER/$NAME/contents/$path").openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 10000; c.readTimeout = 15000; c.useCaches = false
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        return try {
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
            code to text
        } finally { c.disconnect() }
    }

    private fun readFile(path: String): Pair<String, String?> {
        val (code, text) = api("GET", "$path?ref=main")
        if (code == 404) return "" to null
        if (code == 401) throw Fail("GitHub 연결이 끊겼어요. 앱을 만든 사람에게 알려 주세요")
        if (code !in 200..299) throw Fail("GitHub에서 읽지 못했어요 ($code)")
        val j = JSONObject(text)
        val raw = Base64.decode(j.getString("content").replace("\n", ""), Base64.DEFAULT)
        return String(raw, Charsets.UTF_8) to j.getString("sha")
    }

    private fun writeFile(path: String, content: String, sha: String?, msg: String): String {
        val body = JSONObject().put("message", msg).put("branch", "main")
            .put("content", Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
        if (sha != null) body.put("sha", sha)
        val (code, text) = api("PUT", path, body)
        if (code == 409 || code == 422) throw Fail("CONFLICT")
        if (code == 401) throw Fail("GitHub 연결이 끊겼어요. 앱을 만든 사람에게 알려 주세요")
        if (code == 403 || code == 404) throw Fail("단어를 저장할 권한이 없어요. 앱을 만든 사람에게 알려 주세요")
        if (code !in 200..299) throw Fail("GitHub에 저장하지 못했어요 ($code)")
        return JSONObject(text).getJSONObject("content").getString("sha")
    }

    /** 기본 단어(읽기 전용)는 토큰 없이 받아요 */
    fun loadBase() {
        val c = URL("https://raw.githubusercontent.com/$OWNER/$NAME/main/words.tsv?t=" + System.currentTimeMillis())
            .openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000; c.useCaches = false
        val text = try { if (c.responseCode == 200) c.inputStream.bufferedReader(Charsets.UTF_8).readText() else "" } finally { c.disconnect() }
        base = text.split("\n").mapNotNull {
            val p = it.trimEnd('\r').split("\t")
            if (p.size < 5 || p[0] == "단계" || p[2].isBlank()) null else BWord(p[0], p[1], p[2], p[3], p[4])
        }
    }

    /** 추가 단어장(수정 가능)은 토큰으로 */
    fun loadCustom() {
        if (token.isBlank()) throw Fail("앱에 GitHub 연결 정보가 없어요. 새 버전으로 업데이트해 주세요")
        val (w, ws) = readFile("custom.tsv")
        val (b, bs) = readFile("books.txt")
        wordsSha = ws; booksSha = bs
        words = w.split("\n").mapNotNull {
            val p = it.trimEnd('\r').split("\t")
            if (p.size < 10 || p[0] == "단어장" || p[0].isBlank() || p[1].isBlank()) null
            else CWord(p[0], p[1], p[2], p[3], listOf(p[4] to p[5], p[6] to p[7], p[8] to p[9]))
        }
        books = (b.split("\n").map { it.trim() }.filter { it.isNotEmpty() } + words.map { it.book }).distinct()
    }

    private fun saveWords(list: List<CWord>, msg: String) {
        val text = (listOf(HEADER) + list.map { it.line() }).joinToString("\n") + "\n"
        wordsSha = writeFile("custom.tsv", text, wordsSha, msg)
        words = list
    }

    private fun saveBooks(list: List<String>, msg: String) {
        booksSha = writeFile("books.txt", list.joinToString("\n") + "\n", booksSha, msg)
        books = list
    }

    /** 다른 기기에서 먼저 고쳤으면 다시 읽고 한 번 더 */
    private fun <T> retry(block: () -> T): T = try { block() } catch (e: Fail) {
        if (e.message != "CONFLICT") throw e
        loadCustom(); block()
    }

    fun upsertWord(old: CWord?, w: CWord): Unit = retry {
        val list = words.toMutableList()
        val i = if (old == null) -1 else list.indexOfFirst { it.book == old.book && it.en == old.en }
        if (i >= 0) list[i] = w else list.add(w)
        saveWords(list, (if (old == null) "단어 추가: " else "단어 수정: ") + "${w.book} / ${w.en}")
        if (w.book !in books) saveBooks(books + w.book, "단어장 추가: ${w.book}")
        Unit
    }

    /** 파일로 넣은 단어를 한 번에 저장 (같은 단어는 새 내용으로 바꿔요) */
    fun bulkUpsert(book: String, list: List<CWord>): Unit = retry {
        val all = words.toMutableList()
        list.forEach { w ->
            val i = all.indexOfFirst { it.book == book && it.en.equals(w.en, true) }
            if (i >= 0) all[i] = w else all.add(w)
        }
        saveWords(all, "파일로 단어 ${list.size}개 넣기: $book")
        if (book !in books) saveBooks(books + book, "단어장 추가: $book")
        Unit
    }

    fun deleteWord(w: CWord): Unit = retry {
        saveWords(words.filterNot { it.book == w.book && it.en == w.en }, "단어 삭제: ${w.book} / ${w.en}")
    }

    fun addBook(name: String): Unit = retry { saveBooks(books + name, "단어장 추가: $name") }

    fun renameBook(old: String, name: String): Unit = retry {
        if (words.any { it.book == old }) saveWords(words.map { if (it.book == old) it.copy(book = name) else it }, "단어장 이름 바꾸기: $old → $name")
        saveBooks(books.map { if (it == old) name else it }, "단어장 이름 바꾸기: $old → $name")
    }

    fun deleteBook(name: String): Unit = retry {
        if (words.any { it.book == name }) saveWords(words.filterNot { it.book == name }, "단어장 삭제: $name")
        saveBooks(books - name, "단어장 삭제: $name")
    }
}
