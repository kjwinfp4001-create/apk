package com.example.secretai
import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    private val short = "ㅇㅇ 100도."; private val long = "물은 1기압에서 보통 100도에 끓어요. 산처럼 기압이 낮은 곳에서는 더 낮은 온도에서도 끓기 시작한답니다. 그래서 높은 산에서는 밥이 설익기도 해요."
    @Test fun 누를수록_그쪽을_고름() { val s = Scorer(); repeat(4) { s.teach(short, 1); s.teach(long, 0) }; assertTrue(s.score("응 맞아.") > s.score("네, 맞습니다. 그 이유를 지금부터 하나씩 차근차근 아주 자세하게 설명해 드리겠습니다."))
        assertTrue(s.style().contains("반말")); assertTrue(s.style().contains("짧게")); assertFalse(s.style().contains("ㅋㅋ")); assertEquals(4, s.plus); assertEquals(4, s.minus) }
    @Test fun 한두_번_눌러선_말투가_안_바뀜() { val s = Scorer(); val t = listOf("서울이야.", "아, 심심하구나. 뭐 하고 싶어?", "물은 100도까지 끓어.", "그냥 쉬는 게 좋아.", "떡볶이 먹자!")
        t.take(2).forEach { s.teach(it, 0) }; assertEquals("반말 짧게|", s.style()); t.drop(2).forEach { s.teach(it, 0) }; assertTrue(s.style().startsWith("존댓말")) }
    @Test fun 반대로도_배움() { val s = Scorer(); repeat(4) { s.teach(short, 0); s.teach(long, 1) }; assertTrue(s.style().contains("존댓말")); assertTrue(s.score(long) > s.score(short)) }
    @Test fun 말투가_같아도_싫은_말을_배움() { val s = Scorer(); repeat(8) { s.teach("물론이죠 도와드릴게요.", 0); s.teach("산책 어떠신가 싶어요.", 1) }; assertTrue(s.score("산책 나가 보세요.") > s.score("물론이죠 말해 보세요.")) }
    @Test fun 되돌리면_정확히_원래대로() { val s = Scorer(); s.teach(long, 1); val a = s.score(short); val w = s.w.toList(); val e = s.teach(short, 0); s.undo(short, 0, e); assertEquals(a, s.score(short), 1e-12); w.forEachIndexed { i, x -> assertEquals(x, s.w[i], 1e-12) }; assertEquals(0, s.minus); assertEquals(listOf(1), s.last) }
    @Test fun 저장하고_불러와도_같음() { val s = Store(); s.scorer.teach(short, 1); s.chat.log.add(Line(true, "안녕 \"따옴표\"\n줄")); s.chat.log.add(Line(false, "ㅎㅇ 😀", "안녕하세요.").apply { v = 1; ve = .3 }); s.chat.style = "반말로"
        val t = Store.of(s.json()); assertEquals(s.scorer.score(long), t.scorer.score(long), 1e-12); assertEquals("안녕 \"따옴표\"\n줄", t.chat.log[0].t); assertNull(t.chat.log[0].o); val l = t.chat.log[1]; assertEquals("안녕하세요.", l.o); assertEquals(1, l.v); assertNull(l.u); assertEquals("반말로", t.chat.style) }
    private val talk = Talk(java.io.File("src/main/assets/talk.txt").readText())
    @Test fun 배운_말투의_본보기가_다_있음() { for (a in listOf("반말", "존댓말")) for (b in listOf("짧게", "길게")) { val m = talk.lead("$a $b|ㅋㅋ"); assertEquals("system", m[0].first); assertTrue(m[0].second.endsWith("ㅋㅋ")); assertEquals("assistant", m.last().first); assertTrue(m.size % 2 == 1 && m.size >= 7); assertTrue(m[0].second.contains(if (b == "짧게") "짧고" else "자세하게")) }; assertEquals(talk.lead("반말 짧게|"), talk.lead("옛날 말투")) }
    @Test fun 지금_소식은_지어내지_않음() { val c = java.util.GregorianCalendar(2027, 0, 1, 20, 5)
        for (q in listOf("오늘 날씨 어때?", "날씨 알려줘", "지금 뉴스 뭐 있어", "비트코인 얼마야")) assertTrue(q, Talk.plain(q, false, c)!!.contains("몰라"))
        for (q in listOf("날씨가 영어로 뭐야?", "비가 왜 와?", "심심해", "뉴스 관련 단어 알려줘", "물은 몇 도에 끓어?", "몇 시간 자야 해?", "공부 몇 시에 하지")) assertNull(q, Talk.plain(q, false, c))
        assertEquals("오후 8시 5분이야.", Talk.plain("지금 몇 시야?", false, c)); assertEquals("1월 1일 금요일이에요.", Talk.plain("오늘 무슨 요일이야", true, c)) }
    @Test fun 정한_시간을_넘길_때만_한_번_물어봄() {
        Limit(30).let { assertFalse(it.over(5.0, 0.0, 64, 64, false)); assertFalse(it.over(29.0, 0.0, 64, 64, true)); assertTrue(it.over(30.0, 0.0, 64, 64, true)); assertFalse("두 번은 안 물음", it.over(40.0, 0.0, 64, 64, true)) }
        Limit(30).let { assertFalse("읽기 20초 예상", it.over(4.0, 0.0, 64, 320, false)); assertTrue("읽기 50초 예상이면 바로", it.over(10.0, 0.0, 64, 320, false)) }
        assertFalse("기다린 시간은 늘려 잡지 않음", Limit(30).over(12.0, 10.0, 64, 320, false)); assertFalse(Limit(0).over(999.0, 0.0, 1, 9, true)); assertEquals("1분", Limit.name(60)) }
    @Test fun 빠른_스레드_수에_머묾() { val p = Pace(8); val got = ArrayList<Int>(); val fast = mapOf(4 to 9.0, 2 to 14.0, 3 to 12.0); repeat(6) { val n = p.next(); got.add(n); p.saw(n, fast[n]!!) }; assertEquals(listOf(4, 2, 3, 2, 2, 2), got); assertEquals(2, Pace.of(8, p.text()).next()); assertEquals(4, Pace.of(8, "이상:한,값").next()); assertEquals(2, Pace(2).next()) }
    @Test fun 외국어_물을_때만_외국_글자() { assertTrue(Talk.foreign("안녕을 러시아어로")); assertTrue(Talk.foreign("태국어 인사 알려줘")); assertFalse(Talk.foreign("배고픈데 뭐 먹지")) }
    @Test fun 다른_답으로_바꿔도_누른_게_따라감() { val l = Line(false, "가", "나"); l.v = 1; l.ve = .2; l.swap(); assertEquals("나", l.t); assertNull(l.v); assertEquals(1, l.u); l.swap(); assertEquals(1, l.v); assertEquals(.2, l.ve, 0.0) }
    @Test fun 대화_지우기() { val s = Store(); s.chat.log.add(Line(true, "1")); s.fresh(); s.chat.log.add(Line(true, "2")); s.fresh(); assertEquals(3, s.chats.size); s.cur = 1; s.remove(2); assertEquals("2", s.chat.log[0].t); s.remove(s.cur); assertTrue(s.chat.log.isEmpty()); assertEquals(1, s.chats.size) }
}
