package com.example.daesinson

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    private fun p(t: String, s: S, f: Boolean = true) = Words.parse(t, s, f)

    @Test fun wake() {
        for (t in listOf("스타플레티나", "스타 플래티나", "스타플라티나", "스타 플레 티나", "스타플래티넘", "Star Platinum")) assertEquals(t, Cmd.Wake(""), p(t, S.WAIT))
        assertEquals(Cmd.Wake("유튜브 열어줘"), p("스타플레티나 유튜브 열어줘", S.WAIT))
        assertEquals(Cmd.None, p("내일 알람 맞춰줘", S.WAIT))
        assertEquals(Cmd.None, p("스타벅스 가자", S.WAIT))
    }
    @Test fun fuzzy() {
        for (t in listOf("스타 플레이티나", "스탑 플래티나", "스타 플랫티나", "스타프 레티나", "스타 플에티나", "스타 블레티나", "스타 플레지나", "슈타플레티나")) assertTrue(t, p(t, S.WAIT) is Cmd.Wake)
        for (t in listOf("스타벅스 가자", "스타일이 나쁘지 않아", "스타트니까 가자", "인스타 틀어 봐", "플레이리스트 틀어줘", "오늘 날씨 어때 진짜", "스타워즈 보러 가자", "스타크래프트 하자"))
            assertEquals(t, Cmd.None, p(t, S.WAIT))
        assertEquals(Cmd.Wake("월드컵 결과 알려줘"), p("스타플레티나 월드컵 결과 알려줘", S.WAIT))
        assertEquals(Cmd.Wake(""), Words.pick(listOf("스타 불 났나", "스타플래티나"), S.WAIT, true))
        assertEquals(Cmd.Do("유튜브 열어"), Words.pick(listOf("유튜브 열어", "유튜브 여러"), S.READY, true))
    }
    @Test fun world() {
        for (s in listOf(S.WAIT, S.READY, S.RUN, S.ASK)) for (t in listOf("스타플레티나 더월드", "스타 플래티나 더 월드", "스타플레티나 더 와르도", "스타플레티나 자 와루도"))
            for (f in listOf(true, false)) assertEquals("$t $s", Cmd.World, p(t, s, f))
        assertEquals(Cmd.Wake("월급 계산해줘"), p("스타플레티나 월급 계산해줘", S.WAIT))
    }
    @Test fun stop() {
        assertEquals(Cmd.Stop, p("멈춰", S.RUN, false)); assertEquals(Cmd.Stop, p("야 멈춰!", S.ASK)); assertEquals(Cmd.Stop, p("멈춰줘", S.READY))
        assertEquals(Cmd.Do("알람 멈춰 줘"), p("알람 멈춰 줘", S.READY)); assertEquals(Cmd.None, p("멈춰", S.WAIT))
    }
    @Test fun permission() {
        assertEquals(Cmd.Yes, p("응", S.ASK)); assertEquals(Cmd.None, p("응", S.ASK, false)); assertEquals(Cmd.No, p("아니", S.ASK, false))
        for (t in listOf("응 근데 그게 뭐야", "어", "보내지 말아봐", "네가 뭔데")) assertEquals(t, Cmd.None, p(t, S.ASK))
        assertEquals(Cmd.No, p("보내지 마", S.ASK))
    }
    @Test fun risk() {
        assertTrue(Risk.ask("전송")); assertTrue(Risk.ask("Send message")); assertTrue(Risk.ask("삭제")); assertFalse(Risk.ask("저장")); assertFalse(Risk.ask("Settings"))
        assertTrue(Risk.pay("12,000원 결제하기")); assertFalse(Risk.pay("알람 추가"))
    }
    private fun res(s: String) = JSONObject().put("candidates", JSONArray().put(JSONObject().put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", s)))))).toString()
    @Test fun gemini() {
        val a = Gemini.parse(res("```json\n{\"say\":\"누르기\",\"action\":\"tap\",\"x\":500,\"y\":20,\"risky\":true}\n```"))
        assertEquals("tap", a.action); assertEquals(500, a.x); assertTrue(a.risky)
        for (bad in listOf("{\"action\":\"tap\"}", "{\"action\":\"tap\",\"x\":5000,\"y\":1}", "몰라")) try { Gemini.parse(res(bad)); fail(bad) } catch (e: Fail) {}
        val b = Gemini.body("일", listOf("1. tap"), "AAA", true).toString()
        assertTrue(b.contains("inlineData") && b.contains("thinkingLevel"))
    }
}
