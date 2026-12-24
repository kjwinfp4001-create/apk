package com.example.daesinson

/** 꺼짐, 대기(손 없음), 명령 기다림, 일하는 중, 허락 기다림 */
enum class S { OFF, WAIT, READY, RUN, ASK }

sealed class Cmd {
    object None : Cmd()
    object World : Cmd()
    object Stop : Cmd()
    object Yes : Cmd()
    object No : Cmd()
    data class Wake(val tail: String) : Cmd()
    data class Do(val text: String) : Cmd()
}

/** 들은 말을 뜻으로 바꾸기 */
object Words {
    private val STAR = Regex("(스타|스따|수타)\\s*(플|프|블|폴|풀)\\s*((레|래|라|러|리|르|를)\\s*)*(티|디|테|치|틴)\\s*(나|너|넘|눔|늄|아)|star\\s*platin(um|a)", RegexOption.IGNORE_CASE)
    private val WORLD = Regex("^(더|떠|저|자|the|za)?\\s*(월\\s*드|왈\\s*드|와\\s*르\\s*도|와\\s*루\\s*도|와\\s*르\\s*드|왈\\s*도|월\\s*도|워\\s*르\\s*도|world|warudo)", RegexOption.IGNORE_CASE)
    private val STOP = Regex("멈춰|멈추|정지|스톱|스탑|그만")
    private val STOP_ONLY = Regex("^(야|잠깐)?(멈춰|멈추어|정지|스톱|스탑|그만)(줘|요|봐|해|해줘)?$")
    private val YES = setOf("응", "응응", "네", "예", "그래", "좋아", "오케이", "ok", "해", "해줘", "보내", "보내줘", "허락", "허락해", "허락할게", "승인")
    private val NO = setOf("아니", "아니야", "아니요", "아니오", "안돼", "하지마", "하지마라", "취소", "싫어", "보내지마", "안해")
    private val PUNCT = Regex("[\\s.,!?~'\"]")

    fun parse(text: String, st: S, final: Boolean): Cmd {
        val t = text.trim()
        if (t.isEmpty() || st == S.OFF) return Cmd.None
        val m = STAR.find(t)
        if (m != null) {
            val tail = t.substring(m.range.last + 1).trim(' ', ',', '.', '!', '?', '~')
            if (WORLD.containsMatchIn(tail)) return Cmd.World
            if (!final) return if (st == S.WAIT) Cmd.Wake("") else Cmd.None
            return if (st == S.RUN || st == S.ASK) Cmd.None else Cmd.Wake(tail)
        }
        if (st == S.WAIT) return Cmd.None
        val n = t.replace(PUNCT, "").lowercase()
        if (st == S.RUN || st == S.ASK) { if (STOP.containsMatchIn(n)) return Cmd.Stop }
        else if (STOP_ONLY.matches(n)) return Cmd.Stop
        if (st == S.ASK) {
            if (n in NO) return Cmd.No
            // 허락은 말이 끝난 뒤 정확히 들렸을 때만
            return if (final && n in YES) Cmd.Yes else Cmd.None
        }
        return if (st == S.READY && final && n.length >= 2) Cmd.Do(t) else Cmd.None
    }
}

/** AI 판단과 따로, 앱이 스스로 거르는 위험한 버튼 */
object Risk {
    private val ASK = Regex("보내기|전송|삭제|지우기|제거|휴지통|게시|올리기|공유|구매|주문|탈퇴|초기화|신고|차단|전화\\s*걸기|통화|동의|^확인$|\\b(send|delete|remove|erase|post|publish|share|buy|order|call|reset|uninstall|agree)\\b", RegexOption.IGNORE_CASE)
    private val PAY = Regex("결제|송금|이체|충전하기|구독하기|\\b(pay|purchase|subscribe|checkout|transfer)\\b", RegexOption.IGNORE_CASE)
    private val SECRET = Regex("카드\\s*번호|cvc|cvv|계좌\\s*비밀번호|card\\s*number", RegexOption.IGNORE_CASE)
    fun ask(label: String) = ASK.containsMatchIn(label)
    fun pay(label: String) = PAY.containsMatchIn(label)
    fun secret(text: String) = SECRET.containsMatchIn(text)
}
