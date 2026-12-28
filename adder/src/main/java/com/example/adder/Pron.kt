package com.example.adder

import java.io.InputStream

/**
 * 영어 발음 사전(CMU) → 한글 발음.
 * 한국어에 없는 소리는 영어 글자로 섞어 써요 (f, v, th, r, s, z).
 */
object Pron {
    private val dict = HashMap<String, String>(140000)
    @Volatile var ready = false; private set

    /** 앱을 켤 때 뒤에서 한 번 읽어요 */
    @Synchronized fun load(input: () -> InputStream) {
        if (ready) return
        input().bufferedReader(Charsets.UTF_8).forEachLine { l ->
            val i = l.indexOf(':')
            if (i > 0) dict[l.substring(0, i)] = l.substring(i + 1)
        }
        ready = true
    }

    /** 단어(여러 단어도 가능) → 한글 발음. 사전에 없으면 "" */
    fun auto(word: String): String {
        val parts = word.lowercase().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""
        val out = mutableListOf<String>()
        for (x in parts) {
            val k = x.replace(Regex("[^a-z']"), "")
            val ph = dict[k] ?: return ""
            out.add(toKo(ph))
        }
        return out.joinToString(" ")
    }

    private const val CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
    private const val JUNG = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
    private const val JONG = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"
    private val V = mapOf(
        "AA" to listOf('ㅏ'), "AE" to listOf('ㅐ'), "AH" to listOf('ㅓ'), "AO" to listOf('ㅗ'),
        "AW" to listOf('ㅏ', 'ㅜ'), "AY" to listOf('ㅏ', 'ㅣ'), "EH" to listOf('ㅔ'), "ER" to listOf('ㅓ'),
        "EY" to listOf('ㅔ', 'ㅣ'), "IH" to listOf('ㅣ'), "IY" to listOf('ㅣ'), "OW" to listOf('ㅗ', 'ㅜ'),
        "OY" to listOf('ㅗ', 'ㅣ'), "UH" to listOf('ㅜ'), "UW" to listOf('ㅜ')
    )
    private val YG = mapOf('ㅏ' to 'ㅑ', 'ㅐ' to 'ㅒ', 'ㅓ' to 'ㅕ', 'ㅔ' to 'ㅖ', 'ㅗ' to 'ㅛ', 'ㅜ' to 'ㅠ', 'ㅣ' to 'ㅣ')
    private val WG = mapOf('ㅏ' to 'ㅘ', 'ㅐ' to 'ㅙ', 'ㅓ' to 'ㅝ', 'ㅔ' to 'ㅞ', 'ㅣ' to 'ㅟ', 'ㅗ' to 'ㅝ', 'ㅜ' to 'ㅜ')
    private val ON = mapOf(
        "B" to 'ㅂ', "CH" to 'ㅊ', "D" to 'ㄷ', "DH" to 'ㄷ', "G" to 'ㄱ', "HH" to 'ㅎ', "JH" to 'ㅈ', "K" to 'ㅋ',
        "L" to 'ㄹ', "M" to 'ㅁ', "N" to 'ㄴ', "P" to 'ㅍ', "S" to 'ㅆ', "SH" to 'ㅅ', "T" to 'ㅌ', "Z" to 'ㅈ',
        "ZH" to 'ㅈ', "R" to 'ㄹ', "F" to 'ㅇ', "V" to 'ㅇ', "TH" to 'ㅇ', "NG" to 'ㅇ'
    )
    private val LET = mapOf("F" to "f", "V" to "v", "TH" to "th")
    private val SHORT = setOf("AE", "EH", "IH", "AH", "UH", "AA")
    private val FIN = mapOf(
        "B" to ('ㅂ' to 'ㅡ'), "CH" to ('ㅊ' to 'ㅣ'), "D" to ('ㄷ' to 'ㅡ'), "DH" to ('ㄷ' to 'ㅡ'), "G" to ('ㄱ' to 'ㅡ'),
        "HH" to ('ㅎ' to 'ㅡ'), "JH" to ('ㅈ' to 'ㅣ'), "K" to ('ㅋ' to 'ㅡ'), "P" to ('ㅍ' to 'ㅡ'), "SH" to ('ㅅ' to 'ㅟ'),
        "T" to ('ㅌ' to 'ㅡ'), "ZH" to ('ㅈ' to 'ㅣ')
    )

    /** 글자 한 칸: 한글 음절이거나 영어 글자 */
    private class U(var c: Char = 'ㅇ', var j: Char = 'ㅡ', var k: Char = ' ', val s: String? = null)

    private fun syl(u: U): String =
        (0xAC00 + (CHO.indexOf(u.c) * 21 + JUNG.indexOf(u.j)) * 28 + JONG.indexOf(u.k)).toChar().toString()

    fun toKo(ph: String): String {
        val raw = ph.trim().split(" ")
        val p = raw.map { it.replace(Regex("[0-9]"), "") }
        val out = mutableListOf<U>()
        fun last() = out.lastOrNull()
        fun canJong(): Boolean { val u = last(); return u != null && u.s == null && u.k == ' ' }
        fun isV(x: String?) = x != null && V.containsKey(x)
        var onset: Char? = null
        var glide: String? = null
        var sh = false
        var i = 0
        while (i < p.size) {
            val x = p[i]
            val nx = p.getOrNull(i + 1)
            if (isV(x)) {
                val js = V[x]!!.toMutableList()
                if (glide == "Y") js[0] = YG[js[0]] ?: js[0]
                if (glide == "W") js[0] = if (x == "AO" || x == "AH" || x == "ER") 'ㅝ' else WG[js[0]] ?: js[0]
                if (sh && glide != "W") js[0] = YG[js[0]] ?: js[0]
                out.add(U(onset ?: 'ㅇ', js[0])); sh = false
                for (e in js.drop(1)) out.add(U('ㅇ', e))
                if (x == "ER") { out.add(U(s = "r")); if (isV(nx)) onset = 'ㄹ' }
                if (x == "AH" && nx == "L" && raw[i].endsWith("0") && !isV(p.getOrNull(i + 2)) &&
                    i > 0 && !isV(p[i - 1]) && !LET.containsKey(p[i - 1]) && p[i - 1] != "R"
                ) {
                    // 끝의 "-ple, -ble" → 플, 블
                    val u = last()!!; u.j = 'ㅡ'; u.k = 'ㄹ'
                    i++
                }
                if (!(x == "ER" && isV(nx))) onset = null
                glide = null; i++; continue
            }
            if (x == "Y" || x == "W") {
                if (isV(nx)) { glide = x; i++; continue }
                out.add(U('ㅇ', if (x == "Y") 'ㅣ' else 'ㅜ')); i++; continue
            }
            val nextIsV = isV(nx) || ((nx == "Y" || nx == "W") && isV(p.getOrNull(i + 2)))
            if (nextIsV) {
                when {
                    LET.containsKey(x) -> { out.add(U(s = LET[x])); onset = 'ㅇ' }
                    x == "R" -> { if (last()?.s == null) out.add(U(s = "r")); onset = 'ㄹ' }
                    x == "L" -> { if (canJong() && i > 0 && isV(p[i - 1])) last()!!.k = 'ㄹ'; onset = 'ㄹ' }
                    x == "NG" -> { if (canJong()) last()!!.k = 'ㅇ'; onset = 'ㅇ' }
                    else -> { onset = ON[x]; if (x == "SH") sh = true }
                }
                i++; continue
            }
            val end = nx == null
            val pv = if (i > 0 && isV(p[i - 1])) p[i - 1] else null
            when {
                x == "M" || x == "N" || x == "NG" -> {
                    val jk = mapOf("M" to 'ㅁ', "N" to 'ㄴ', "NG" to 'ㅇ')[x]!!
                    if (canJong()) last()!!.k = jk else out.add(U(if (x == "NG") 'ㅇ' else ON[x]!!, 'ㅡ'))
                }
                x == "L" -> {
                    val u = last()
                    if (canJong() && pv != null) u!!.k = 'ㄹ'
                    else if (u != null && u.s == null && u.j == 'ㅡ' && u.k == ' ') u.k = 'ㄹ'
                    else out.add(U('ㅇ', 'ㅡ', 'ㄹ'))
                }
                x == "R" -> out.add(U(s = "r"))
                LET.containsKey(x) -> out.add(U(s = LET[x]))
                x == "S" || x == "Z" -> if (end) out.add(U(s = if (x == "S") "s" else "z")) else out.add(U(if (x == "S") 'ㅅ' else 'ㅈ', 'ㅡ'))
                (x == "K" || x == "P" || x == "T" || x == "G" || x == "B") && pv != null && pv in SHORT && canJong() &&
                    (end || nx !in listOf("S", "L", "R")) ->
                    last()!!.k = mapOf("K" to 'ㄱ', "G" to 'ㄱ', "P" to 'ㅂ', "B" to 'ㅂ', "T" to 'ㅅ')[x]!!
                else -> FIN[x]?.let { out.add(U(it.first, it.second)) }
            }
            i++
        }
        return out.joinToString("") { it.s ?: syl(it) }
    }
}
