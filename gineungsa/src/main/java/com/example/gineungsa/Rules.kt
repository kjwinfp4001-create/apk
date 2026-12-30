package com.example.gineungsa

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class Lock(val kind: String, val left: Int, val goal: Int = 0, val score: Double = 0.0, val need: Int = 0, val days: Int = 0, val sql: Int = 0)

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
        val n = sq(j).optInt("n"); val end = sqlEnded(j, today)
        return if (n < j.optInt("wk", 7) || end) n + (if (end) 0 else 1) else 0
    }
    fun goal(j: JSONObject, today: LocalDate) = if (sqlDay(j, today) > 0) WEEK else if (written(j)) j.optInt("gw", 30) else j.optInt("gp", 10)
    fun done(j: JSONObject, today: LocalDate): Int {
        if (sqlDay(j, today) > 0) return if (sqlEnded(j, today)) WEEK else sq(j).optInt("t") + sq(j).optInt("e")
        val d = j.optJSONObject("day") ?: return 0
        return if (d.optString("d") == today.toString()) d.optInt("n") else 0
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
        val t = at(today, j.optInt("study", 960)); val n = done(j, today); val g = goal(j, today)
        val since = LocalDateTime.ofInstant(Instant.ofEpochMilli(ready), zone)
        if (studyOn(j) && !now.isBefore(t) && !t.isBefore(since) && n < g) return Lock("study", g - n, g, days = days, sql = sqlDay(j, today))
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
