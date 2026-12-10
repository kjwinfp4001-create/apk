package com.example.fishmacro

import kotlin.math.abs

/**
 * U버전 (새 낚시 화면) 인식
 *  - 물고기 바: 갈색 틀 안 남색 긴 칸(큰 칸) + 황토색 반투명 칸(작은 칸) + 주황 물고기 그림, 아래 주황 진행 바
 *  - 던지는 힘: 캐릭터 옆 세로 노란 게이지 (검은 테두리, 4칸, 위에 "PERFECT")
 * 모바일 절반 해상도 기준으로 맞춤 (PC는 절반으로 줄여서 넣음)
 */
object UDetector {
    private fun r(p: Int) = (p shr 16) and 255
    private fun g(p: Int) = (p shr 8) and 255
    private fun b(p: Int) = p and 255

    /** 큰 칸 남색 (바다색 (8,105,212)은 초록이 커서 빠짐) */
    fun navy(p: Int): Boolean { val r = r(p); val g = g(p); val b = b(p); return r < 50 && g in 18..78 && b in 50..145 && b > g + 22 && b > r + 35 }
    /** 작은 칸 황토색 (반투명이라 회갈색) */
    fun tan(p: Int): Boolean {
        val r = r(p); val g = g(p); val b = b(p)
        return r in 88..185 && g in 82..175 && b in 45..150 && r >= b + 10 && r - b <= 75 && abs(r - g) <= 24
    }
    /** 물고기 그림: 주황·살구색 */
    fun fish(p: Int): Boolean { val r = r(p); val g = g(p); val b = b(p); return r >= 180 && r >= g + 30 && r >= b + 50 }
    /** 진행 바 주황 */
    private fun prog(p: Int): Boolean { val r = r(p); val g = g(p); val b = b(p); return r >= 170 && g in 60..140 && b in 30..110 && r >= g + 70 }

    /** 마지막으로 본 진행도 (0~1, 못 보면 -1) */
    @Volatile var lastProgress = -1.0; private set

    private class Band(val y0: Int, val y1: Int)

    /** 큰 칸 줄들: 남색·황토색이 가로로 길게 이어진 줄 묶음 (작은 칸이 있는 묶음 우선) */
    private fun findBand(px: IntArray, w: Int, h: Int): Band? {
        val navyN = IntArray(h); val tanN = IntArray(h)
        for (y in 0 until h) { val o = y * w; var n = 0; var t = 0; for (x in 0 until w) { val p = px[o + x]; if (navy(p)) n++ else if (tan(p)) t++ }; navyN[y] = n; tanN[y] = t }
        var best: Band? = null; var bestScore = 0L
        var s = -1; var gap = 0
        fun close(e: Int) {
            if (s < 0) return
            val hh = e - s + 1
            if (hh >= 3) {
                var nn = 0L; var tt = 0L; for (y in s..e) { nn += navyN[y]; tt += tanN[y] }
                val score = (nn + 1) * (tt + 1) * hh
                if (tt > 0 && score > bestScore) { bestScore = score; best = Band(s, e) }
            }
            s = -1
        }
        for (y in 0..h) {
            val ok = y < h && navyN[y] + tanN[y] >= w * 0.25 && navyN[y] >= maxOf(2, w / 60)
            if (ok) { if (s < 0) s = y; gap = 0 }
            else if (s >= 0) { if (++gap > 1 || y == h) { close(y - gap); gap = 0 } }
        }
        return best
    }

    fun detect(px: IntArray, w: Int, h: Int): BarState? {
        if (w < 20 || h < 4) return null
        val bd = findBand(px, w, h) ?: return null
        val bh = bd.y1 - bd.y0 + 1
        val nN = IntArray(w); val tN = IntArray(w); val fN = IntArray(w)
        // 물고기 그림은 칸 안에서만 봄 (아래 주황 진행 바와 섞이지 않게)
        val fy0 = bd.y0; val fy1 = bd.y1
        for (y in fy0..fy1) {
            val inBand = y >= bd.y0 && y <= bd.y1
            val o = y * w
            for (x in 0 until w) {
                val p = px[o + x]
                if (inBand && navy(p)) nN[x]++
                else if (inBand && tan(p)) tN[x]++
                else if (fish(p)) fN[x]++
            }
        }
        // 큰 칸 양 끝
        var tl = -1; var tr = -1
        for (x in 0 until w) if (nN[x] + tN[x] + fN[x] >= bh / 2) { if (tl < 0) tl = x; tr = x }
        if (tl < 0 || tr - tl < w / 5) return null
        // 작은 칸: 황토색 열이 가장 길게 이어진 곳 (물고기 그림이 가리는 곳은 이어 봄)
        val need = maxOf(1, bh * 3 / 10)
        val gapMax = maxOf(3, bh * 3 / 2)
        var pl = -1; var pr = -1; var s = -1; var last = -1; var gap = 0
        for (x in tl..tr + 1) {
            val ok = x <= tr && tN[x] >= need
            if (ok) { if (s < 0) s = x; last = x; gap = 0 }
            else if (s >= 0) {
                // 물고기 그림이 가린 곳만 길게 이어 봄, 남색이면 바로 끊음
                val lim = if (x <= tr && fN[x] > 0 && nN[x] < need) gapMax else 2
                if (++gap > lim || x > tr) { if (last - s > pr - pl) { pl = s; pr = last }; s = -1; gap = 0 }
            }
        }
        if (pl < 0 || pr - pl < maxOf(4, (tr - tl) / 30)) return null
        // 물고기: 주황·살구색 열의 가운데 (큰 칸 안)
        var sx = 0L; var sn = 0L
        for (x in tl..tr) if (fN[x] > 0) { sx += x.toLong() * fN[x]; sn += fN[x] }
        if (sn < 3) return null
        val fx = (sx / sn).toInt()
        // 진행 바 (칸 아래)
        var pn = 0; var pl2 = -1; var pr2 = -1
        for (y in bd.y1 + 1 until minOf(h, bd.y1 + bh * 2)) {
            val o = y * w; var c = 0; var a = -1; var z = -1
            for (x in tl..tr) if (prog(px[o + x])) { c++; if (a < 0) a = x; z = x }
            if (c > pn) { pn = c; pl2 = a; pr2 = z }
        }
        lastProgress = if (pn >= 2 && pl2 >= 0) ((pr2 - tl + 1).toDouble() / (tr - tl + 1)).coerceIn(0.0, 1.0) else -1.0
        return BarState(fx, pl, pr, (bd.y0 + bd.y1) / 2, tr - tl)
    }

    /** 화면 전체에서 물고기 바 범위 찾기 (자동 맞추기) */
    fun findBox(px: IntArray, w: Int, h: Int): AutoFind.Box? {
        val bd = findBand(px, w, h) ?: return null
        val bh = bd.y1 - bd.y0 + 1
        var tl = -1; var tr = -1
        for (x in 0 until w) {
            var c = 0
            for (y in bd.y0..bd.y1) { val p = px[y * w + x]; if (navy(p) || tan(p) || fish(p)) c++ }
            if (c >= bh / 2) { if (tl < 0) tl = x; tr = x }
        }
        if (tl < 0 || tr - tl < w / 10) return null
        val m = maxOf(4, bh / 2)
        return AutoFind.Box(maxOf(0, tl - m), maxOf(0, bd.y0 - bh), minOf(w - 1, tr + m), minOf(h - 1, bd.y1 + bh * 2))
    }

    // ---------------- 던지는 힘 (세로 노란 게이지) ----------------
    private fun yellow(p: Int): Boolean { val r = r(p); val g = g(p); val b = b(p); return r >= 195 && g >= 165 && b <= 180 && r - b >= 60 && abs(r - g) <= 60 }
    private fun dark(p: Int) = r(p) + g(p) + b(p) < 110
    var dbg = ""
    private var fullH = 0.0   // 테두리를 못 볼 때 쓰는, 지금까지 본 가장 긴 노란 칸

    fun gauge(px: IntArray, w: Int, h: Int): Double? {
        if (w < 3 || h < 8) return null
        val gapMax = maxOf(2, h / 40)    // 칸 사이 검은 줄은 이어 봄
        // 열마다 가장 아래쪽 노란 칸 (게이지는 아래부터 차고, "PERFECT" 글씨는 그 위에 있음)
        val run = IntArray(w); val bot = IntArray(w) { -1 }
        for (x in 0 until w) {
            var y = h - 1
            while (y >= 0 && !yellow(px[y * w + x])) y--
            if (y < 0) continue
            val b0 = y; var top = y; var gap = 0
            while (y >= 0) { if (yellow(px[y * w + x])) { top = y; gap = 0 } else if (++gap > gapMax) break; y-- }
            run[x] = b0 - top + 1; bot[x] = b0
        }
        // 이어진 열 묶음 (바닥 높이가 비슷한 것끼리)
        val near = maxOf(3, h / 30)
        val groups = ArrayList<IntArray>()   // [시작, 끝, 바닥]
        var s = -1
        fun close(e: Int) {
            if (s >= 0 && e - s + 1 >= 2) { val bs = (s..e).map { bot[it] }.sorted(); groups.add(intArrayOf(s, e, bs[bs.size / 2])) }
            s = -1
        }
        for (x in 0..w) {
            val ok = x < w && run[x] >= 3
            if (ok && s >= 0 && abs(bot[x] - bot[x - 1]) > near) close(x - 1)
            if (ok) { if (s < 0) s = x } else close(x - 1)
        }
        // 테두리(검은 세로줄): 노란 칸 바로 옆, 길게
        fun frame(cols: IntRange): IntArray? {
            var bestLen = 0; var fb = -1; var ft = -1
            for (x in cols) {
                if (x !in 0 until w) continue
                var y = h - 1
                while (y >= 0) {
                    if (!dark(px[y * w + x])) { y--; continue }
                    val b0 = y; var top = y; var gap = 0
                    while (y >= 0) { if (dark(px[y * w + x])) { top = y; gap = 0 } else if (++gap > gapMax) break; y-- }
                    if (b0 - top + 1 > bestLen) { bestLen = b0 - top + 1; fb = b0; ft = top }
                }
            }
            return if (bestLen >= maxOf(6, h / 5)) intArrayOf(ft, fb) else null
        }
        fun level(gr: IntArray): Double {
            val cols = (gr[0]..gr[1]).sortedBy { run[it] }
            val mid = cols[cols.size / 2]
            return (bot[mid] - run[mid] + 1).toDouble()   // 채운 꼭대기 y
        }
        // 1순위: 옆에 긴 테두리가 있고, 채움 바닥이 테두리 바닥에 붙은 묶음 = 게이지
        for (gr in groups.sortedByDescending { it[1] - it[0] }) {
            val f = frame(gr[0] - 4 until gr[0]) ?: frame(gr[1] + 1..gr[1] + 4) ?: continue
            if (abs(gr[2] - f[1]) > near * 2) continue
            val inner = (f[1] - f[0] + 1).toDouble()
            val v = ((f[1] - level(gr) + 1) / inner).coerceIn(0.0, 1.0)
            dbg = "테두리 ${gr.toList()} f=${f.toList()}"
            return v
        }
        // 노란 칸이 없거나 테두리 없는 것만: 긴 검은 세로줄(테두리)만 보이면 빈 게이지
        for (x in 0 until w) {
            var n = 0; var best = 0
            for (y in 0 until h) { if (dark(px[y * w + x])) { n++; if (n > best) best = n } else n = 0 }
            if (best >= h / 3) { dbg = "빈 게이지"; return 0.0 }
        }
        // 테두리를 못 봄: 가장 긴 노란 칸 / 지금까지 본 가장 긴 길이
        val gr = groups.maxByOrNull { run[it[0]] + run[it[1]] } ?: return null
        val len = (gr[0]..gr[1]).map { run[it] }.sorted().let { it[it.size / 2] }
        fullH = maxOf(fullH * 0.999, len.toDouble())
        dbg = "테두리 없음"
        return (len / fullH).coerceIn(0.0, 1.0)
    }

    fun forget() { fullH = 0.0 }
}
