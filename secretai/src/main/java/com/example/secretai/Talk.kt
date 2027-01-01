package com.example.secretai

import java.util.Calendar

/** AI에게 먼저 보여 주는 말투 본보기와, AI가 지어내면 안 되는 질문에 앱이 대신 하는 답 */
class Talk(file: String) {
    private val sets = LinkedHashMap<String, List<Pair<String, String>>>().apply {
        var name = ""; file.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { l -> if (l.startsWith("#")) { name = l.drop(1).trim(); put(name, emptyList()) } else { val m = get(name)!!; put(name, m + ((if (m.isEmpty()) "system" else if (m.size % 2 == 1) "user" else "assistant") to l)) } } }
    /** style = "반말 짧게|더할 지시" */
    fun lead(style: String): List<Pair<String, String>> {
        val m = sets[style.substringBefore('|')] ?: sets.values.first(); val more = style.substringAfter('|', "").trim()
        return if (more.isEmpty()) m else listOf(m[0].first to m[0].second + " " + more) + m.drop(1)
    }
    companion object {
        private val NEWS = Regex("날씨|기온|미세먼지|뉴스|속보|주가|환율|비트코인"); private val NOW = Regex("오늘|지금|내일|모레|현재|이번|요즘|어때|어떄|알려|몇|얼마|있어")
        private val ABOUT = Regex("영어|뜻|단어|왜|이유|원리|만들|써 ?줘|무슨 말|뭐야|이란|좋아해|관련")
        private val CLOCK = Regex("(지금|현재).{0,4}몇 ?시|^몇 ?시(야|예요|에요|지|임|냐)?[ ?]*$"); private val DAY = Regex("오늘.{0,5}(며칠|몇 ?일|무슨 ?요일|날짜|몇 ?월)")
        /** 지금 소식은 AI가 그럴듯하게 지어내서, 앱이 솔직하게 답함. 아니면 null */
        fun plain(q: String, polite: Boolean, c: Calendar = Calendar.getInstance()): String? = when {
            q.length > 40 -> null
            CLOCK.containsMatchIn(q) -> { val h = c.get(Calendar.HOUR_OF_DAY); "${if (h < 12) "오전" else "오후"} ${if (h % 12 == 0) 12 else h % 12}시 ${c.get(Calendar.MINUTE)}분" + if (polite) "이에요." else "이야." }
            DAY.containsMatchIn(q) -> "${c.get(Calendar.MONTH) + 1}월 ${c.get(Calendar.DAY_OF_MONTH)}일 ${"일월화수목금토"[c.get(Calendar.DAY_OF_WEEK) - 1]}요일" + if (polite) "이에요." else "이야."
            NEWS.containsMatchIn(q) && NOW.containsMatchIn(q) && !ABOUT.containsMatchIn(q) -> if (polite) "그건 몰라요. 인터넷을 안 써서 날씨나 뉴스 같은 지금 소식은 못 봐요." else "그건 몰라. 인터넷을 안 써서 날씨나 뉴스 같은 지금 소식은 못 봐."
            else -> null
        }
        private val TONGUE = Regex("[가-힣]{1,6}어로|번역|외국어|영어|[가-힣]{2,5}어 ?(단어|인사|글자)")
        fun foreign(q: String) = TONGUE.containsMatchIn(q)
    }
}
