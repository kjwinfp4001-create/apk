package com.example.gineungsa

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class Lock(val kind: String, val left: Int, val goal: Int = 0, val score: Double = 0.0, val need: Int = 0, val days: Int = 0)

/** 잠금과 알람 규칙. 화면(index.html)의 lock()과 같은 규칙이고, 안드로이드 없이 시험할 수 있음 */
object Rules {
    val OPEN: LocalDate = LocalDate.of(2027, 1, 4) // 2027년 상시시험 접수 시작

    fun exam(j: JSONObject): LocalDate? = try { LocalDate.parse(j.optString("date")) } catch (_: Exception) { null }
    fun goal(j: JSONObject) = if (j.optString("kind", "w") == "w") 40 else 20
    fun pass(j: JSONObject) = if (j.optString("kind", "w") == "w") 60 else 70
    fun done(j: JSONObject, today: LocalDate): Int {
        val d = j.optJSONObject("day") ?: return 0
        if (d.optString("d") != today.toString()) return 0
        return d.optInt(if (j.optString("kind", "w") == "w") "n" else "f")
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
        val t = at(today, j.optInt("study", 960)); val n = done(j, today)
        val since = LocalDateTime.ofInstant(Instant.ofEpochMilli(ready), zone)
        if (studyOn(j) && !now.isBefore(t) && !t.isBefore(since) && n < goal(j)) return Lock("study", goal(j) - n, goal(j), days = days)
        val s = last(j) ?: return null
        if (days > 20) return null
        val need = pass(j) + if (days <= 3) 5 else -10
        return if (s < need) Lock("score", 0, score = s, need = need, days = days) else null
    }

    /** 종류마다 다음에 울릴 시각 */
    fun alarms(j: JSONObject, now: LocalDateTime): Map<String, LocalDateTime> {
        val exam = exam(j) ?: return emptyMap()
        if (j.optLong("ready") == 0L) return emptyMap()
        val out = LinkedHashMap<String, LocalDateTime>()
        at(OPEN, min(j, "apply", 540)).let { if (on(j, "apply") && it.isAfter(now)) out["apply"] = it }
        at(exam.minusDays(1), min(j, "eve", 1200)).let { if (on(j, "eve") && it.isAfter(now)) out["eve"] = it }
        if (studyOn(j)) {
            var t = at(now.toLocalDate(), j.optInt("study", 960))
            if (!t.isAfter(now)) t = t.plusDays(1)
            if (t.toLocalDate().isBefore(exam)) out["study"] = t
        }
        return out
    }
}
