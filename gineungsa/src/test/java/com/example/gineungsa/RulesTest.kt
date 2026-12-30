package com.example.gineungsa

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RulesTest {
    private val z = ZoneId.of("Asia/Seoul")
    private fun t(s: String) = LocalDateTime.parse(s)
    private fun ms(s: String) = t(s).atZone(z).toInstant().toEpochMilli()
    /** 2급 필기 1/16, 공부 16:00, 12/30 10시에 설정 */
    private fun st(n: Int = 0, day: String = "2026-12-31", score: Double? = null, kind: String = "w", ready: String = "2026-12-30T10:00") = JSONObject("""{"kind":"$kind","date":"2027-01-16","study":960,"stOn":1,
        "apply":{"on":1,"min":540},"eve":{"on":1,"min":1200},"ready":${ms(ready)},"day":{"d":"$day","n":$n,"f":$n},"exams":${if (score == null) "[]" else """[{"p":"$kind","s":$score}]"""}}""")
    private fun lock(j: JSONObject, s: String) = Rules.lock(j, t(s), z)

    @Test fun 공부시간_전에는_안_잠김() = assertNull(lock(st(), "2026-12-31T15:59"))
    @Test fun 공부시간에_안_풀면_잠김() { val l = lock(st(12), "2026-12-31T16:00")!!; assertEquals("study", l.kind); assertEquals(28, l.left) }
    @Test fun 사십문제_풀면_풀림() = assertNull(lock(st(40), "2026-12-31T16:30"))
    @Test fun 어제_푼_것은_안_쳐줌() = assertEquals(40, lock(st(40, "2026-12-30"), "2026-12-31T16:30")!!.left)
    @Test fun 공부시간_지나서_설정한_첫날은_안_잠김() = assertNull(lock(st(ready = "2026-12-31T17:00"), "2026-12-31T18:00"))
    @Test fun 자정이_지나면_풀림() = assertNull(lock(st(), "2027-01-01T00:00"))
    @Test fun 모의고사_전에는_점수로_안_잠김() = assertNull(lock(st(40), "2026-12-31T20:00"))
    @Test fun 이십일_전부터_50점_미만이면_잠김() {
        assertEquals("score", lock(st(40, score = 47.5), "2026-12-31T20:00")!!.kind)
        assertNull(lock(st(40, score = 50.0), "2026-12-31T20:00"))
        assertNotNull(lock(st(score = 47.5), "2026-12-27T09:00".replace("27T", "31T")))
        val far = st(40, score = 10.0).put("date", "2027-01-21"); assertNull(lock(far, "2026-12-31T20:00")) // 21일 전
        assertNotNull(lock(far.put("date", "2027-01-20"), "2026-12-31T20:00")) // 20일 전
    }
    @Test fun 삼일_전부터_65점_미만이면_잠김() {
        assertNull(lock(st(40, "2027-01-12", 62.5), "2027-01-12T20:00")) // 4일 전
        assertEquals(65, lock(st(40, "2027-01-13", 62.5), "2027-01-13T20:00")!!.need) // 3일 전
        assertNull(lock(st(40, "2027-01-13", 65.0), "2027-01-13T20:00"))
    }
    @Test fun 시험_당일은_안_잠김() { assertNull(lock(st(0, "2027-01-16", 10.0), "2027-01-16T17:00")); assertNotNull(lock(st(40, "2027-01-15", 10.0), "2027-01-15T23:59")) }
    @Test fun 실기는_70점_기준에_20개() { assertEquals(60, lock(st(20, score = 55.0, kind = "p"), "2026-12-31T20:00")!!.need); assertEquals(20, lock(st(0, kind = "p"), "2026-12-31T16:00")!!.left) }
    @Test fun 설정_전에는_아무것도_없음() { assertNull(lock(JSONObject(), "2026-12-31T20:00")); assertTrue(Rules.alarms(JSONObject(), t("2026-12-31T20:00")).isEmpty()) }

    @Test fun 알람_시각() {
        val a = Rules.alarms(st(), t("2026-12-31T15:00"))
        assertEquals(t("2027-01-04T09:00"), a["apply"]); assertEquals(t("2027-01-15T20:00"), a["eve"]); assertEquals(t("2026-12-31T16:00"), a["study"])
        assertEquals(t("2027-01-01T16:00"), Rules.alarms(st(), t("2026-12-31T16:00"))["study"])
        val b = Rules.alarms(st(), t("2027-01-15T21:00")); assertTrue(b.isEmpty()) // 전날 공부 알람까지 지나면 끝
        assertNull(Rules.alarms(st().put("stOn", 0), t("2026-12-31T15:00"))["study"])
    }
}
