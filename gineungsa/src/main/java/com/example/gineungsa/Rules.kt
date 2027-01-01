package com.example.gineungsa

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class Lock(val kind: String, val left: Int, val goal: Int = 0, val score: Double = 0.0, val need: Int = 0, val days: Int = 0, val sql: Int = 0, val put: Boolean = false)
/** 오늘 할 양: sql은 SQL 기간인지, left는 남은 수 */
data class Work(val sql: Boolean, val goal: Int, val left: Int)

/** 잠금과 알람 규칙. 화면(index.html)의 lock()과 같은 규칙이고, 안드로이드 없이 시험할 수 있음 */
object Rules {
    private const val WEEK = 24 // SQL 기간 하루치: 용어 8개 + 문제 16개
    private const val PASS = 60

    fun date(s: String?): LocalDate? = try { LocalDate.parse(s ?: "") } catch (_: Exception) { null }
    fun exam(j: JSONObject): LocalDate? = date(j.optString("date"))
    fun written(j: JSONObject) = j.optString("kind", "w") == "w"
    private fun sq(j: JSONObject) = j.optJSONObject("sq") ?: JSONObject()
    private fun sqlEnded(j: JSONObject, today: LocalDate) = sq(j).optString("last") == today.toString()
    /** 처음 며칠은 SQL만. 오늘이 SQL 며칠째인지, SQL 기간이 아니면 0 */
    fun sqlDay(j: JSONObject, today: LocalDate): Int {
        val w = work(j, today); return if (w.sql) sq(j).optInt("n") + (if (w.left == 0) 0 else 1) else 0
    }
    private fun pp(j: JSONObject) = j.optJSONObject("pp") ?: JSONObject()
    private fun putOn(j: JSONObject, d: LocalDate) = pp(j).optString("d") == d.toString()
    /** 내일로 미루기: 이틀 연속은 안 되고, 내일이 시험이면 안 됨 */
    fun canPut(j: JSONObject, today: LocalDate): Boolean {
        val days = ChronoUnit.DAYS.between(today, exam(j) ?: return false)
        return days > 1 && !putOn(j, today) && !putOn(j, today.minusDays(1)) && work(j, today).left > 0
    }
    /** 오늘 잠금을 풀려면 남은 수. 내일로 미뤘으면 0 */
    fun left(j: JSONObject, today: LocalDate) = if (putOn(j, today)) 0 else work(j, today).left
    /** 화면(index.html)의 work()와 같은 규칙 */
    fun work(j: JSONObject, today: LocalDate): Work {
        val wk = j.optInt("wk", 7); val n = sq(j).optInt("n"); val prog = sq(j).optInt("t") + sq(j).optInt("e"); val end = sqlEnded(j, today)
        val day = j.optJSONObject("day")?.takeIf { it.optString("d") == today.toString() } ?: JSONObject()
        val usual = if (written(j)) j.optInt("gw", 30) else j.optInt("gp", 10)
        val p = pp(j).takeIf { putOn(j, today.minusDays(1)) }; val c = p?.optInt("c") ?: 0
        if (p != null && p.optInt("s") == 1 && p.optInt("n") < wk) { // 어제 SQL을 미룸: 어제 것을 끝내고, 이어서 오늘 것까지
            val was = p.optInt("n"); val more = was + 1 < wk; val base = if (more) WEEK else usual
            val left = if (n <= was) WEEK - prog + base else if (n == was + 1) (if (more) WEEK - prog else maxOf(0, base - day.optInt("q"))) else 0
            return Work(n <= was || more, c + base, left)
        }
        if (n < wk || end) return Work(true, WEEK, if (end) 0 else WEEK - prog)
        return Work(false, usual + c, maxOf(0, usual + c - day.optInt("n")))
    }
    fun last(j: JSONObject): Double? {
        val a = j.optJSONArray("exams") ?: return null
        for (i in a.length() - 1 downTo 0) a.optJSONObject(i)?.let { if (it.optString("p") == j.optString("kind", "w")) return it.optDouble("s") }
        return null
    }
    private fun min(j: JSONObject, k: String, def: Int) = j.optJSONObject(k)?.optInt("min", def) ?: def
    private fun on(j: JSONObject, k: String) = (j.optJSONObject(k)?.optInt("on", 1) ?: 1) == 1
    private fun at(d: LocalDate, m: Int) = d.atStartOfDay().plusMinutes(m.toLong())
    private fun studyOn(j: JSONObject) = j.optInt("stOn", 1) == 1

    fun lock(j: JSONObject, now: LocalDateTime, zone: ZoneId = ZoneId.systemDefault()): Lock? {
        val ready = j.optLong("ready"); val exam = exam(j)
        if (ready == 0L || exam == null) return null
        val today = now.toLocalDate(); val days = ChronoUnit.DAYS.between(today, exam).toInt()
        if (days <= 0) return null // 시험 당일과 그 뒤에는 잠그지 않음
        val t = at(today, j.optInt("study", 960)); val n = left(j, today)
        val since = LocalDateTime.ofInstant(Instant.ofEpochMilli(ready), zone)
        if (studyOn(j) && !now.isBefore(t) && !t.isBefore(since) && n > 0) return Lock("study", n, work(j, today).goal, days = days, sql = sqlDay(j, today), put = canPut(j, today))
        val s = last(j) ?: return null
        if (days > 20) return null
        val need = PASS + if (days <= 3) 5 else -10
        return if (s < need) Lock("score", 0, score = s, need = need, days = days) else null
    }

    /** 종류마다 다음에 울릴 시각 */
    fun alarms(j: JSONObject, now: LocalDateTime): Map<String, LocalDateTime> {
        val exam = exam(j) ?: return emptyMap()
        if (j.optLong("ready") == 0L) return emptyMap()
        val out = LinkedHashMap<String, LocalDateTime>()
        for (k in if (written(j)) listOf("apply", "apply2") else listOf("apply2")) { // 필기 접수, 실기 접수
            val d = date(j.optJSONObject(k)?.optString("d")) ?: continue
            at(d, min(j, k, 600)).let { if (on(j, k) && it.isAfter(now)) out[k] = it }
        }
        at(exam.minusDays(1), min(j, "eve", 1200)).let { if (on(j, "eve") && it.isAfter(now)) out["eve"] = it }
        if (studyOn(j)) {
            var t = at(now.toLocalDate(), j.optInt("study", 960))
            if (!t.isAfter(now)) t = t.plusDays(1)
            if (t.toLocalDate().isBefore(exam)) out["study"] = t
        }
        return out
    }
}
