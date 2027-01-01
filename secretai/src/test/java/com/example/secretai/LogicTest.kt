package com.example.secretai
import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    private val short = "ㅇㅇ 100도."; private val long = "물은 1기압에서 보통 100도에 끓어요. 산처럼 기압이 낮은 곳에서는 더 낮은 온도에서도 끓기 시작한답니다. 그래서 높은 산에서는 밥이 설익기도 해요."
    @Test fun 누를수록_그쪽을_고름() { val s = Scorer(); repeat(4) { s.teach(short, 1); s.teach(long, 0) }; assertTrue(s.score("응 맞아.") > s.score("네, 맞습니다. 그 이유를 지금부터 하나씩 차근차근 아주 자세하게 설명해 드리겠습니다."))
        assertTrue(s.style().contains("반말")); assertTrue(s.style().contains("짧게")); assertEquals(4, s.plus); assertEquals(4, s.minus) }
    @Test fun 반대로도_배움() { val s = Scorer(); repeat(4) { s.teach(short, 0); s.teach(long, 1) }; assertTrue(s.style().contains("존댓말")); assertTrue(s.score(long) > s.score(short)) }
    @Test fun 말투가_같아도_싫은_말을_배움() { val s = Scorer(); repeat(8) { s.teach("물론이죠 도와드릴게요.", 0); s.teach("산책 어떠신가 싶어요.", 1) }; assertTrue(s.score("산책 나가 보세요.") > s.score("물론이죠 말해 보세요.")) }
    @Test fun 되돌리면_정확히_원래대로() { val s = Scorer(); s.teach(long, 1); val a = s.score(short); val w = s.w.toList(); val e = s.teach(short, 0); s.undo(short, 0, e); assertEquals(a, s.score(short), 1e-12); w.forEachIndexed { i, x -> assertEquals(x, s.w[i], 1e-12) }; assertEquals(0, s.minus); assertEquals(listOf(1), s.last) }
    @Test fun 저장하고_불러와도_같음() { val s = Store(); s.scorer.teach(short, 1); s.chat.log.add(Line(true, "안녕 \"따옴표\"\n줄")); s.chat.log.add(Line(false, "ㅎㅇ 😀", "안녕하세요.").apply { v = 1; ve = .3 }); s.chat.style = "반말로"
        val t = Store.of(s.json()); assertEquals(s.scorer.score(long), t.scorer.score(long), 1e-12); assertEquals("안녕 \"따옴표\"\n줄", t.chat.log[0].t); assertNull(t.chat.log[0].o); val l = t.chat.log[1]; assertEquals("안녕하세요.", l.o); assertEquals(1, l.v); assertNull(l.u); assertEquals("반말로", t.chat.style) }
    @Test fun 다른_답으로_바꿔도_누른_게_따라감() { val l = Line(false, "가", "나"); l.v = 1; l.ve = .2; l.swap(); assertEquals("나", l.t); assertNull(l.v); assertEquals(1, l.u); l.swap(); assertEquals(1, l.v); assertEquals(.2, l.ve, 0.0) }
    @Test fun 대화_지우기() { val s = Store(); s.chat.log.add(Line(true, "1")); s.fresh(); s.chat.log.add(Line(true, "2")); s.fresh(); assertEquals(3, s.chats.size); s.cur = 1; s.remove(2); assertEquals("2", s.chat.log[0].t); s.remove(s.cur); assertTrue(s.chat.log.isEmpty()); assertEquals(1, s.chats.size) }
}
