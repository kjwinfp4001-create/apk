package com.example.voice

import java.time.LocalDateTime

/** 말로 한 명령 → 할 일 */
sealed class Cmd {
    object Time : Cmd()
    object Date : Cmd()
    data class Timer(val seconds: Int) : Cmd()
    object TimerAsk : Cmd()
    data class Alarm(val hour: Int, val minute: Int, val tomorrow: Boolean) : Cmd()
    object AlarmAsk : Cmd()
    data class Torch(val on: Boolean) : Cmd()
    data class MemoAdd(val text: String) : Cmd()
    object MemoAsk : Cmd()
    object MemoList : Cmd()
    object MemoClear : Cmd()
    data class Call(val who: String) : Cmd()
    data class Sms(val who: String, val body: String) : Cmd()
    data class Search(val q: String) : Cmd()
    data class OpenApp(val name: String) : Cmd()
    data class Claude(val msg: String, val newChat: Boolean) : Cmd()
    object ClaudeAsk : Cmd()
    object ClaudeOpen : Cmd()
    object Camera : Cmd()
    object Help : Cmd()
    object Name : Cmd()
    object Thanks : Cmd()
    object Hello : Cmd()
    object Unknown : Cmd()
}

object Parser {
    private val NAT = mapOf(
        "한" to 1, "하나" to 1, "두" to 2, "둘" to 2, "세" to 3, "셋" to 3, "네" to 4, "넷" to 4,
        "다섯" to 5, "여섯" to 6, "일곱" to 7, "여덟" to 8, "아홉" to 9, "열" to 10,
        "스무" to 20, "스물" to 20, "서른" to 30, "마흔" to 40, "쉰" to 50
    )
    private val SINO = mapOf('일' to 1, '이' to 2, '삼' to 3, '사' to 4, '오' to 5, '육' to 6, '칠' to 7, '팔' to 8, '구' to 9)
    private const val N = "(\\d+|열[한두세네]|열다섯|열여섯|열일곱|열여덟|열아홉|스물[한두세네]?|스무|서른|마흔|쉰|다섯|여섯|일곱|여덟|아홉|하나|[한두세네열]|[일이삼사오육칠팔구십]+)"
    private val COMBO = Regex("^(열|스물|스무|서른|마흔|쉰)(한|두|세|네|다섯|여섯|일곱|여덟|아홉)$")
    private val SINO_RX = Regex("^[일이삼사오육칠팔구십]+$")

    /** "5", "다섯", "열한", "이십오" → 숫자 */
    fun num(s: String): Int? {
        s.toIntOrNull()?.let { return it }
        NAT[s]?.let { return it }
        COMBO.find(s)?.let { return NAT.getValue(it.groupValues[1]) + NAT.getValue(it.groupValues[2]) }
        if (SINO_RX.matches(s)) {
            var t = 0
            var c = 0
            for (ch in s) {
                if (ch == '십') { t += (if (c == 0) 1 else c) * 10; c = 0 } else c = SINO.getValue(ch)
            }
            return t + c
        }
        return null
    }

    /** "1시간 반", "3분 20초" → 초 */
    fun dur(t: String): Int {
        var s = 0
        for (m in Regex(N + "\\s*(시간|분|초)").findAll(t)) {
            val v = num(m.groupValues[1]) ?: continue
            s += v * when (m.groupValues[2]) { "시간" -> 3600; "분" -> 60; else -> 1 }
        }
        if (Regex("시간\\s*반").containsMatchIn(t)) s += 1800
        else if (Regex("분\\s*반").containsMatchIn(t)) s += 30
        return s
    }

    data class Clock(val hour: Int, val minute: Int, val tomorrow: Boolean)

    /** "내일 아침 7시 반" → 7:30 내일 */
    fun clock(t: String, now: LocalDateTime): Clock? {
        val hm = Regex(N + "\\s*시(?!간)").find(t) ?: return null
        var h = num(hm.groupValues[1]) ?: return null
        var mi = 0
        val mm = Regex("시\\s*" + N + "\\s*분").find(t)
        if (mm != null) mi = num(mm.groupValues[1]) ?: 0
        else if (Regex("시\\s*반").containsMatchIn(t)) mi = 30
        val pm = Regex("오후|저녁|밤").containsMatchIn(t)
        val am = Regex("오전|아침|새벽").containsMatchIn(t)
        if (pm && h < 12) h += 12
        if (am && h == 12) h = 0
        if (h > 23 || mi > 59) return null
        if (t.contains("내일")) return Clock(h, mi, true)
        val cand = now.withHour(h).withMinute(mi).withSecond(0).withNano(0)
        if (!pm && !am && h < 12 && !cand.isAfter(now) && cand.plusHours(12).isAfter(now)) return Clock(h + 12, mi, false)
        return Clock(h, mi, !cand.isAfter(now))
    }

    /** 받침 뒤 '이라고'의 '이' 떼기: "안녕이" → "안녕" */
    fun strip(w: String): String {
        if (w.length > 1 && w.endsWith("이")) {
            val c = w[w.length - 2].code - 0xAC00
            if (c in 0 until 11172 && c % 28 != 0) return w.dropLast(1)
        }
        return w
    }

    fun hasBatchim(w: String): Boolean {
        val c = (w.lastOrNull()?.code ?: return false) - 0xAC00
        return c in 0 until 11172 && c % 28 != 0
    }

    /** "클로드 켜서 새 창에 안녕이라고 보내" → "안녕" */
    fun claudeMsg(t: String): String? {
        Regex("[\"“'‘「](.+?)[\"”'’」]").find(t)?.let { return it.groupValues[1] }
        val i = t.lastIndexOf("라고")
        if (i < 0) return null
        var s = t.substring(0, i)
        s = s.split(Regex("(?:들어가서|가서|켜서|열고|열어서|거기에다가|거기에다|거기에|거기다|에다가|한테|에게)\\s*")).last()
        s = s.replace(Regex("^.*?새\\s*(?:창|채팅|대화)(?:에서|에|으로|로)?\\s*"), "")
            .replace(Regex("^클로드(?:에|에서)?\\s*"), "").trim()
        return strip(s).ifBlank { null }
    }

    fun durText(sec: Int): String {
        var s = sec
        val parts = mutableListOf<String>()
        for ((u, n) in listOf(3600 to "시간", 60 to "분", 1 to "초")) {
            val v = s / u; s %= u
            if (v > 0) parts.add("$v$n")
        }
        return parts.joinToString(" ")
    }

    fun route(raw: String, now: LocalDateTime = LocalDateTime.now()): Cmd {
        val t = raw.replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return Cmd.Unknown
        val cl = Regex("클로드|claude", RegexOption.IGNORE_CASE).containsMatchIn(t)
        if (cl && Regex("보내|보네|써|입력|물어|말해|전해").containsMatchIn(t)) {
            val m = claudeMsg(t) ?: return Cmd.ClaudeAsk
            return Cmd.Claude(m, Regex("새\\s*(창|채팅|대화)").containsMatchIn(t))
        }
        if (cl && Regex("켜|열|실행|들어가").containsMatchIn(t)) return Cmd.ClaudeOpen
        if (Regex("카메라|뭐가\\s*보여|이거\\s*뭐|뭐야\\s*이거|글자\\s*읽어|이게\\s*뭐").containsMatchIn(t)) return Cmd.Camera
        val d = dur(t)
        if (t.contains("타이머") || (Regex("뒤에|후에|있다가").containsMatchIn(t) && Regex("알려|깨워|불러").containsMatchIn(t) && d > 0))
            return if (d > 0) Cmd.Timer(d) else Cmd.TimerAsk
        if (Regex("알람|깨워").containsMatchIn(t)) {
            val c = clock(t, now) ?: return Cmd.AlarmAsk
            return Cmd.Alarm(c.hour, c.minute, c.tomorrow)
        }
        if (Regex("손전등|플래시|후레시|후레쉬|라이트|불\\s*(좀\\s*)?(켜|꺼)").containsMatchIn(t))
            return Cmd.Torch(!Regex("꺼|끄").containsMatchIn(t))
        if (Regex("메모|적어\\s*줘|기억해\\s*줘").containsMatchIn(t)) return memo(t)
        Regex("^(.+?)\\s*(?:한테|에게|께)\\s*(?:문자|메시지|메세지)").find(t)?.let { return sms(it.groupValues[1].trim(), t) }
        Regex("^(.+?)\\s*(?:한테|에게|께)\\s*전화").find(t)?.let { return Cmd.Call(it.groupValues[1].trim()) }
        if (Regex("몇\\s*시|지금\\s*시간|시간\\s*알려").containsMatchIn(t)) return Cmd.Time
        if (Regex("며칠|날짜|무슨\\s*요일|몇\\s*월|오늘\\s*무슨\\s*날").containsMatchIn(t)) return Cmd.Date
        if (t.contains("날씨")) {
            val w = Regex("내일|모레|이번\\s*주").find(t)?.value ?: "오늘"
            return Cmd.Search("$w 날씨")
        }
        Regex("^(.+?)\\s*(?:검색|찾아)").find(t)?.let {
            val q = it.groupValues[1].replace(Regex("(을|를|좀)$"), "").trim()
            if (q.isNotBlank() && !q.contains("앱")) return Cmd.Search(q)
        }
        Regex("^(.+?)\\s*(?:켜|열어|실행|틀어)").find(t)?.let {
            val n = it.groupValues[1].replace(Regex("\\s*(을|를|좀)\\s*$"), "").replace(Regex("\\s*앱\\s*$"), "")
                .replace(Regex("\\s*(을|를|좀)\\s*$"), "").trim()
            if (n.isNotBlank()) return Cmd.OpenApp(n)
        }
        if (Regex("뭐\\s*할\\s*수|도움말|기능|뭐\\s*해\\s*줄").containsMatchIn(t)) return Cmd.Help
        if (t.contains("이름")) return Cmd.Name
        if (Regex("고마워|감사").containsMatchIn(t)) return Cmd.Thanks
        if (Regex("안녕|하이|헬로").containsMatchIn(t)) return Cmd.Hello
        return Cmd.Unknown
    }

    private fun memo(t: String): Cmd {
        if (Regex("보여|읽어|알려|뭐\\s*있|목록").containsMatchIn(t)) return Cmd.MemoList
        if (Regex("지워|삭제|비워").containsMatchIn(t)) return Cmd.MemoClear
        var x = t.replace(Regex("^(메모|적어)\\s*(해|좀)?\\s*(줘|주라)?\\s*[:,]?\\s*"), "")
        x = x.replace(Regex("\\s*(이?라고)?\\s*(메모|적어|기억해)\\s*(좀)?\\s*(해|하기)?\\s*(줘|주라|줄래)?\\s*[.!?]?$"), "")
            .replace(Regex("(을|를)$"), "").trim()
        return if (x.isBlank()) Cmd.MemoAsk else Cmd.MemoAdd(x)
    }

    private fun sms(who: String, t: String): Cmd {
        Regex("[\"“'‘](.+?)[\"”'’]").find(t)?.let { return Cmd.Sms(who, it.groupValues[1]) }
        val m = Regex("(?:문자|메시지|메세지)(?:로|를)?\\s*(.+?)(?:\\s*이?라고)?\\s*(?:보내|해|써)").find(t)
        val x = m?.let { strip(it.groupValues[1].replace(Regex("이?라고$"), "").trim()) } ?: ""
        return Cmd.Sms(who, x)
    }
}
