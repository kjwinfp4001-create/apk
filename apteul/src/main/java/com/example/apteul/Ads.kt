package com.example.apteul

import android.content.Context
import java.io.InputStream
import java.nio.ByteBuffer

/** 광고·추적 주소 막기. 목록은 tools/ads.py가 만듦 */
object Ads {
    private class Rule(val re: Regex, val on: List<String>)
    private var hosts = LongArray(0)
    private var paths = emptyMap<String, List<Rule>>()
    private var hide = emptyMap<String, List<String>>()
    private var ready = false

    fun load(c: Context) = load { c.assets.open(it) }
    /** 처음 한 번만 읽음 (백그라운드에서) */
    @Synchronized fun load(open: (String) -> InputStream) {
        if (ready) return
        val b = ByteBuffer.wrap(open("ads.bin").use { it.readBytes() }); hosts = LongArray(b.remaining() / 8) { b.long }
        fun rows(f: String) = open(f).bufferedReader().use { r -> r.readLines().filter { it.isNotEmpty() }.map { it.split('\t') } }
        paths = rows("ads-path.txt").groupBy({ it[0] }) { Rule(glob(it[1]), it[2].split('|').filter { d -> d.isNotEmpty() }) }
        hide = rows("ads-hide.txt").flatMap { l -> l[0].split(',').map { it to l[1] } }.groupBy({ it.first }) { it.second }
        ready = true
    }
    private fun glob(p: String) = Regex("^" + p.map { when (it) { '*' -> ".*"; '^' -> "(?:[^\\w.%-]|$)"; else -> Regex.escape("$it") } }.joinToString(""))
    private fun hash(s: String): Long { var v = -0x340d631b7bdddcdbL; for (c in s) v = (v xor c.code.toLong()) * 0x100000001b3L; return v }
    /** a.b.co.kr → a.b.co.kr, b.co.kr, co.kr */
    private fun up(h: String): List<String> { val l = h.split('.'); return (0..maxOf(0, l.size - 2)).map { l.drop(it).joinToString(".") } }
    private fun under(h: String, d: String) = h == d || h.endsWith(".$d")

    /** page = 지금 보고 있는 사이트 (그 사이트 자체는 안 막음) */
    fun blocked(host: String?, path: String, page: String): Boolean {
        val u = up((host ?: return false).lowercase())
        return u.any { hosts.binarySearch(hash(it)) >= 0 && !under(page, it) } ||
            u.any { d -> paths[d]?.any { r -> (r.on.isEmpty() || r.on.any { under(page, it) }) && r.re.containsMatchIn(path) } == true }
    }
    /** 그 사이트에서 숨길 칸 */
    fun css(page: String) = if (page.isEmpty()) "" else up(page).flatMap { hide[it] ?: emptyList() }.joinToString("\n") { "$it{display:none!important}" }
}
