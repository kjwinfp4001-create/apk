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
    private val WORLD = Regex("^(더|떠|저|자|다|도|the|za)?\\s*(월\\s*드(?!컵)|왈\\s*드|월\\s*들|워\\s*드|바\\s*르\\s*도|와\\s*르\\s*두|와\\s*르\\s*도|와\\s*루\\s*도|와\\s*르\\s*드|왈\\s*도|월\\s*도|워\\s*르\\s*도|world|warudo)", RegexOption.IGNORE_CASE)
    private val STOP = Regex("멈춰|멈추|정지|스톱|스탑|그만")
    private val STOP_ONLY = Regex("^(야|잠깐)?(멈춰|멈추어|정지|스톱|스탑|그만)(줘|요|봐|해|해줘)?$")
    private val YES = setOf("응", "응응", "네", "예", "그래", "좋아", "오케이", "ok", "해", "해줘", "보내", "보내줘", "허락", "허락해", "허락할게", "승인")
    private val NO = setOf("아니", "아니야", "아니요", "아니오", "안돼", "하지마", "하지마라", "취소", "싫어", "보내지마", "안해")
    private val PUNCT = Regex("[\\s.,!?~'\"]")

    private const val NAME = "스타플레티나"
    /** 글자를 자음·모음으로 풀기 */
    private fun jamo(s: String): IntArray {
        val o = ArrayList<Int>()
        for (c in s) { val k = c.code - 0xAC00; if (k in 0..11171) { o.add(k / 588); o.add(100 + k % 588 / 28); if (k % 28 != 0) o.add(FINAL[k % 28]) } else o.add(c.code + 1000) }
        return o.toIntArray()
    }
    // 받침을 같은 소리의 첫 자음 번호로 (ㄹㄹ처럼 이어지는 소리 비교용)
    private val FINAL = intArrayOf(-1, 0, 1, 0, 2, 2, 2, 3, 5, 5, 5, 5, 5, 5, 5, 5, 6, 7, 7, 9, 10, 11, 12, 14, 15, 16, 17, 18)
    private fun dist(a: IntArray, b: IntArray): Int {
        var p = IntArray(b.size + 1) { it }
        for (i in a.indices) { val c = IntArray(b.size + 1); c[0] = i + 1; for (j in b.indices) c[j + 1] = minOf(p[j] + if (a[i] == b[j]) 0 else 1, p[j + 1] + 1, c[j] + 1); p = c }
        return p[b.size]
    }
    private val NJ by lazy { jamo(NAME) }

    /** 이름이 (비슷하게라도) 들렸으면 이름이 끝난 자리, 아니면 -1 */
    fun star(t: String, max: Int): Int {
        STAR.find(t)?.let { return it.range.last + 1 }
        val at = t.indices.filter { !t[it].isWhitespace() }
        var best = max + 1; var end = -1
        for (i in at.indices) for (n in 5..8) {
            if (i + n > at.size) break
            val d = dist(jamo(String(CharArray(n) { t[at[i + it]] })), NJ)
            if (d < best) { best = d; end = at[i + n - 1] + 1 }
        }
        return end
    }

    /** 음성 인식이 준 여러 후보 중에서 고르기 */
    fun pick(all: List<String>, st: S, final: Boolean): Cmd {
        val l = all.map { parse(it, st, final) }
        return l.firstOrNull { it == Cmd.World } ?: l.firstOrNull { it is Cmd.Wake } ?: l.firstOrNull { it == Cmd.Stop || it == Cmd.No } ?: l.firstOrNull() ?: Cmd.None
    }

    fun parse(text: String, st: S, final: Boolean): Cmd {
        val t = text.trim()
        if (t.isEmpty() || st == S.OFF) return Cmd.None
        val e = star(t, if (final) 4 else 2)
        if (e >= 0) {
            val tail = t.substring(e).trim(' ', ',', '.', '!', '?', '~')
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
