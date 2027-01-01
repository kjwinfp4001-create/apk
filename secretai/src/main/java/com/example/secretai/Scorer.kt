package com.example.secretai

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

/** 채점 AI: 답의 말투 4가지와 자주 나온 글자 조각을 보고 +가 눌릴 확률을 배움 (RLHF의 보상 모델을 아주 작게 만든 것) */
class Scorer {
    val w = DoubleArray(4)
    private var b = 0.0
    private val v = DoubleArray(1024)
    var plus = 0; private set
    var minus = 0; private set
    val last = ArrayList<Int>()

    private fun feat(t: String) = doubleArrayOf(
        ((ln(max(1, t.length).toDouble()) - ln(45.0)) / 1.1).coerceIn(-1.0, 1.0),
        if (POLITE.containsMatchIn(t)) 1.0 else -1.0,
        if (LAUGH.containsMatchIn(t)) 1.0 else -.25,
        if (ASKS.containsMatchIn(t)) 1.0 else -.25)   // 없는 게 보통이라, 없다고 크게 배우진 않음
    private fun bits(t: String): Map<Int, Double> {
        val s = t.filter { it.isLetterOrDigit() }; if (s.length < 2) return emptyMap()
        val ids = (0 until s.length - 1).map { (s[it].code * 31 + s[it + 1].code).let { h -> (h xor (h ushr 10)) and 1023 } }.toSet()
        val k = 1 / sqrt(ids.size.toDouble()); return ids.associateWith { k }
    }
    fun score(t: String) = 1 / (1 + exp(-(b + feat(t).withIndex().sumOf { it.value * w[it.index] } + bits(t).entries.sumOf { it.value * v[it.key] })))
    private fun move(t: String, e: Double) { feat(t).forEachIndexed { i, x -> w[i] += e * x }; bits(t).forEach { (i, x) -> v[i] += e * x * 1.5 }; b += e * .4 }

    /** 가르치기. 돌려준 값을 [undo]에 넣으면 배운 걸 정확히 되돌림 (글은 저장하지 않음) */
    fun teach(t: String, y: Int): Double { val e = (y - score(t)) * .55; move(t, e); if (y == 1) plus++ else minus++; last.add(y); while (last.size > 10) last.removeAt(0); return e }
    fun undo(t: String, y: Int, e: Double) { move(t, -e); if (y == 1) plus = max(0, plus - 1) else minus = max(0, minus - 1); val i = last.lastIndexOf(y); if (i >= 0) last.removeAt(i) }

    /** 방금 누른 게 어느 쪽으로 배웠는지 */
    fun said(t: String, y: Int) = "이제 " + feat(t).take(2).mapIndexed { i, x -> if ((x > 0) == (y == 1)) AXES[i].second else AXES[i].first }.joinToString(", ") + " 쪽으로"

    /** 뚜렷하게 배운 취향은 새 대화의 말투로도 씀. "반말 짧게|더할 지시" (talk.txt의 본보기 이름) */
    fun style() = (if (w[1] > LEARNED) "존댓말" else "반말") + " " + (if (w[0] > LEARNED) "길게" else "짧게") + "|" +
        listOfNotNull("가끔 ㅋㅋ를 섞어.".takeIf { w[2] > LEARNED }, "답 끝에 짧게 되물어 봐.".takeIf { w[3] > LEARNED }).joinToString(" ")

    fun json() = JSONObject().put("w", JSONArray(w.toList())).put("b", b).put("v", JSONArray(v.toList())).put("p", plus).put("m", minus).put("l", JSONArray(last))
    companion object {
        const val LEARNED = .65   // 같은 쪽으로 4번쯤 눌러야 말투가 바뀜
        val AXES = listOf("짧은 답" to "긴 답", "반말" to "존댓말", "담백하게" to "ㅋㅋ 섞어서", "답만" to "되물어 보기")
        private val POLITE = Regex("(요|니다|세요|죠|니까)[.?!~ ]*(\$|\n|[.?!])")
        private val LAUGH = Regex("ㅋㅋ|ㅎㅎ")
        private val ASKS = Regex("\\?\\s*\$")
        fun of(j: JSONObject?) = Scorer().apply {
            if (j == null) return@apply
            j.getJSONArray("w").let { a -> for (i in w.indices) w[i] = a.getDouble(i) }; j.getJSONArray("v").let { a -> for (i in v.indices) v[i] = a.getDouble(i) }
            b = j.getDouble("b"); plus = j.getInt("p"); minus = j.getInt("m"); j.getJSONArray("l").let { a -> for (i in 0 until a.length()) last.add(a.getInt(i)) }
        }
    }
}
