package com.example.autoboard

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 둔 수 하나. mine: 내 수, m: 수, after: 계산한 판과 다르면 실제 판 */
class Ply(val mine: Boolean, val m: String, val after: String? = null)
class Mistake(val ply: Int, val best: String, val from: Double, val to: Double)

/** 한 판 기록 */
class Rec(val id: Long, val game: Int, val size: Int, val me: Int, val level: Int, val start: String, val ban: Boolean) {
    val plies = ArrayList<Ply>()
    var result = NONE                       // 0 패 1 승 2 무 3 모름
    var why = ""
    var wins: DoubleArray? = null           // 수마다 내 승률 (분석 뒤)
    var mistakes: List<Mistake> = emptyList()
    var last = start
    // 챌린지: 종류, 폰 승급, 예외 횟수, 킹이 끝 줄에 닿았는지
    var ch = 0; var chPawn = false; var exc = 0; var walked = false; var dead = false
    val won get() = result == 1 && !dead && (ch != 7 || walked)
    /** 내가 둔 수 (통과는 빼고) */
    val moves get() = plies.count { it.mine && it.m != "pass" }
    /** 처음부터 둔 판인지 (중간부터 이어 둔 판은 최고 기록에 안 넣음) */
    val whole get() = (if (game == 0) start == Track.START else start.all { it == '0' }) && plies.none { it.m == "?" }
    val chName: String get() = Challenge.name(ch, chPawn)

    fun side(mine: Boolean) = if (mine) me else 3 - me
    fun add(mine: Boolean, m: String, real: String) { val p = Learn.play(game, size, last, m, side(mine)); plies += Ply(mine, m, if (p == real) null else real); last = real }
    /** 판 모음: [0]=시작, [i]=i번째 수를 둔 뒤 */
    fun frames(): List<String> { val o = arrayListOf(start); for (p in plies) o += p.after ?: Learn.play(game, size, o.last(), p.m, side(p.mine)); return o }

    fun json() = JSONObject().apply {
        put("id", id); put("game", game); put("size", size); put("me", me); put("level", level); put("start", start); put("ban", ban); put("result", result); put("why", why); if (ch > 0) { put("ch", ch); put("chPawn", chPawn); put("exc", exc); put("walked", walked); put("dead", dead) }
        put("plies", JSONArray().also { a -> for (p in plies) a.put((if (p.mine) "+" else "-") + p.m + (p.after?.let { "=$it" } ?: "")) })
        wins?.let { w -> put("wins", JSONArray().also { a -> for (v in w) a.put(Math.round(v * 1000) / 1000.0) }) }
        put("mistakes", JSONArray().also { a -> for (x in mistakes) a.put(JSONObject().put("ply", x.ply).put("best", x.best).put("from", x.from).put("to", x.to)) })
    }
    companion object {
        const val NONE = -1; val RESULT = arrayOf("패", "승", "무", "?")
        fun of(j: JSONObject) = Rec(j.getLong("id"), j.getInt("game"), j.getInt("size"), j.getInt("me"), j.getInt("level"), j.getString("start"), j.optBoolean("ban")).apply {
            j.getJSONArray("plies").let { a -> for (i in 0 until a.length()) { val s = a.getString(i); val k = s.indexOf('='); plies += Ply(s[0] == '+', if (k < 0) s.substring(1) else s.substring(1, k), if (k < 0) null else s.substring(k + 1)) } }
            ch = j.optInt("ch"); chPawn = j.optBoolean("chPawn"); exc = j.optInt("exc"); walked = j.optBoolean("walked"); dead = j.optBoolean("dead"); result = j.getInt("result"); why = j.optString("why"); j.optJSONArray("wins")?.let { a -> wins = DoubleArray(a.length()) { a.getDouble(it) } }
            j.optJSONArray("mistakes")?.let { a -> mistakes = List(a.length()) { a.getJSONObject(it).let { x -> Mistake(x.getInt("ply"), x.getString("best"), x.getDouble("from"), x.getDouble("to")) } } }
            last = frames().last()
        }
    }
}

/** 기록 파일들 */
class Records(c: Context) {
    private val dir = File(c.filesDir, "games").apply { mkdirs() }
    fun save(r: Rec) { val t = File(dir, "${r.id}.tmp"); t.writeText(r.json().toString()); t.renameTo(File(dir, "${r.id}.json")) }
    fun list(): List<Rec> = (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).sortedByDescending { it.name }.mapNotNull { f -> runCatching { Rec.of(JSONObject(f.readText())) }.getOrNull() }
    fun get(id: Long): Rec? = runCatching { Rec.of(JSONObject(File(dir, "$id.json").readText())) }.getOrNull()
    fun delete(id: Long) { File(dir, "$id.json").delete() }
}

/** 배운 수: 진 판에서 실수한 모양 → 더 좋은 수 */
class Memory private constructor(c: Context) {
    private val f = File(c.filesDir, "memory.json")
    private val j = runCatching { JSONObject(f.readText()) }.getOrElse { JSONObject() }
    val size @Synchronized get() = j.length()
    @Synchronized fun put(game: Int, n: Int, b: String, side: Int, castle: String, bad: String, best: String) {
        fun k(m: String) = if (game == 0 || m == "pass") m else "${Learn.toKey(b, n, m.toInt())}"
        val key = Learn.key(game, n, b, side, castle); val o = j.optJSONObject(key) ?: JSONObject(); val bads = o.optJSONArray("bad") ?: JSONArray(); bads.put(k(bad))
        // 전에 배운 수로도 졌으면 그 수도 버림
        if ((0 until bads.length()).any { bads.getString(it) == k(best) }) o.remove("best") else o.put("best", k(best))
        j.put(key, o.put("bad", bads)); f.writeText(j.toString())
    }
    @Synchronized fun get(game: Int, n: Int, b: String, side: Int, castle: String): String? {
        val m = j.optJSONObject(Learn.key(game, n, b, side, castle))?.optString("best")?.ifEmpty { null } ?: return null
        if (game == 0 || m == "pass") return m
        val i = Learn.fromKey(b, n, m.toInt()); return if (i >= 0 && b[i] == '0') "$i" else null
    }
    @Synchronized fun clear() { j.keys().asSequence().toList().forEach { j.remove(it) }; f.delete() }
    companion object { private var one: Memory? = null; @Synchronized fun of(c: Context) = one ?: Memory(c.applicationContext).also { one = it } }
}
