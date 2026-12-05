package com.example.fishmacro

/** 낚시 미니게임 바 상태: 물고기 선 x, 작은 바 좌우 */
data class BarState(val fishX: Int, val pillL: Int, val pillR: Int, val cy: Int) {
    val pillC get() = (pillL + pillR) / 2
    val pillW get() = pillR - pillL
}

object Detector {
    private fun r(p: Int) = (p shr 16) and 255
    private fun g(p: Int) = (p shr 8) and 255
    private fun b(p: Int) = p and 255

    /** 흰색 기준 */
    @Volatile var wt = 215

    // 픽셀 분류 비트 (한 번만 판정해서 재사용 → 빠름)
    private const val W = 1        // 흰색
    private const val C = 2        // 진행도·게이지 색 (빨강~초록)
    private const val D55 = 4      // 짙은 회색·검정 (큰 바 통)
    private const val D70 = 8      // 어두움 (물고기 선 테두리)
    private const val D90 = 16     // 조금 어두움 (게이지 테두리, 절반 해상도에서 흐려져도 잡히게)

    private fun cls(p: Int): Int {
        val R = r(p); val G = g(p); val B = b(p)
        val M = maxOf(R, G, B); val N = minOf(R, G, B)
        var c = 0
        if (R > wt && G > wt && B > wt - 50 && M - N < 60) c = c or W
        if (M > 110 && M - N > 80 && B < maxOf(R, G) - 40) c = c or C
        if (M < 55) c = c or D55
        if (M < 70) c = c or D70
        if (M < 90) c = c or D90
        return c
    }

    private var bc = ByteArray(0)          // 바 범위 분류
    private var gc = ByteArray(0)          // 게이지 범위 분류
    private fun classify(px: IntArray, n: Int, gauge: Boolean): ByteArray {
        var a = if (gauge) gc else bc
        if (a.size < n) { a = ByteArray(n); if (gauge) gc = a else bc = a }
        for (i in 0 until n) a[i] = cls(px[i]).toByte()
        return a
    }

    // ---------- 큰 바(통) 찾기: 배경 영향 없애기 ----------
    data class Band(val top: Int, val bot: Int, val left: Int, val right: Int)
    private var band: Band? = null
    private var bandW = 0; private var bandH = 0

    private fun barish(c: Int) = c and (W or C or D55) != 0

    /** 한 줄에서 가장 긴 바 색 구간. 경계의 흐릿한 4px 이하는 이어 붙임 (시작<<32 | 끝) */
    private fun longestRun(a: ByteArray, w: Int, y: Int): Long {
        var bs = -1; var be = -2; var s = -1; var last = -1; var gap = 0
        val o = y * w
        for (x in 0..w) {
            val ok = x < w && barish(a[o + x].toInt())
            if (ok) { if (s < 0) s = x; last = x; gap = 0 }
            else if (s >= 0) {
                gap++
                if (gap > 4 || x == w) { if (last - s > be - bs) { bs = s; be = last }; s = -1; gap = 0 }
            }
        }
        return (bs.toLong() shl 32) or (be.toLong() and 0xffffffffL)
    }
    private fun runLen(v: Long) = (v and 0xffffffffL).toInt() - (v shr 32).toInt()

    /** 가로로 길게(범위 폭의 30% 이상) 이어진 줄 묶음 = 큰 바 */
    private fun findBand(a: ByteArray, w: Int, h: Int): Band? {
        val need = (w * 0.30).toInt()
        band?.let { bd ->
            if (bandW == w && bandH == h && runLen(longestRun(a, w, (bd.top + bd.bot) / 2)) >= need) return bd
        }
        // 대충 먼저: 4줄에 1줄만 보고, 바가 있을 것 같을 때만 전부 봄
        var any = false
        var y = 0
        while (y < h) { if (runLen(longestRun(a, w, y)) >= need) { any = true; break }; y += 4 }
        if (!any) { band = null; return null }

        var bestTop = -1; var bestBot = -1
        var top = -1; var gap = 0
        val runs = LongArray(h)
        for (yy in 0..h) {
            var ok = false
            if (yy < h) { runs[yy] = longestRun(a, w, yy); ok = runLen(runs[yy]) >= need }
            if (ok) { if (top < 0) top = yy; gap = 0 }
            else if (top >= 0) {
                gap++
                if (gap > 1 || yy == h) {
                    val bot = yy - gap
                    if (bot - top > bestBot - bestTop) { bestTop = top; bestBot = bot }
                    top = -1; gap = 0
                }
            }
        }
        if (bestTop < 0 || bestBot - bestTop < 4 || bestBot - bestTop > h * 0.8) { band = null; return null }
        val mid = runs[(bestTop + bestBot) / 2]
        val bd = Band(bestTop, bestBot, (mid shr 32).toInt(), (mid and 0xffffffffL).toInt())
        band = bd; bandW = w; bandH = h
        return bd
    }

    /** 낚시 바 인식: 큰 바를 먼저 찾고 그 둘레만 봄 (배경의 흰 물체·이펙트 무시) */
    fun detect(px: IntArray, w: Int, h: Int): BarState? {
        val a = classify(px, w * h, false)
        val bd = findBand(a, w, h) ?: return null
        val m = (bd.bot - bd.top) / 2 + 2
        val y0 = maxOf(0, bd.top - m); val y1 = minOf(h - 1, bd.bot + m)
        if (bd.right - bd.left < 20 || y1 - y0 < 6) return null
        return core(a, w, bd.left, bd.right, y0, y1)
    }

    private fun core(a: ByteArray, w: Int, x0: Int, x1: Int, y0: Int, y1: Int): BarState? {
        val sw = x1 - x0 + 1
        val run = IntArray(sw); val best = IntArray(sw); val mid = IntArray(sw)
        val prun = IntArray(sw); val pbest = IntArray(sw)
        for (y in y0..y1) {
            val o = y * w + x0
            for (i in 0 until sw) {
                val c = a[o + i].toInt()
                if (c and W != 0) {
                    run[i]++
                    if (run[i] > best[i]) { best[i] = run[i]; mid[i] = y - run[i] / 2 }
                } else run[i] = 0
                if (c and (W or C) != 0) { prun[i]++; if (prun[i] > pbest[i]) pbest[i] = prun[i] } else prun[i] = 0
            }
        }
        var maxR = 0
        for (i in 0 until sw) if (best[i] > maxR) maxR = best[i]
        if (maxR < 5) return null

        // 1) 물고기 선: 가장 긴 흰 열들의 좁은 묶음 + 양옆 어두운 테두리
        val maxFishW = maxOf(6, sw / 25)
        var fishX = -1; var fishL = 0; var fishR = 0
        var i = 0
        while (i < sw) {
            if (best[i] < maxR - 2) { i++; continue }
            val s = i
            while (i < sw && best[i] >= maxR - 2) i++
            val e = i - 1
            if (e - s + 1 > maxFishW) continue
            val cy = mid[(s + e) / 2]
            val lDark = (1..6).any { d -> s - d >= 0 && a[cy * w + x0 + s - d].toInt() and D70 != 0 }
            val rDark = (1..6).any { d -> e + d < sw && a[cy * w + x0 + e + d].toInt() and D70 != 0 }
            if (lDark && rDark) { fishX = (s + e) / 2; fishL = s; fishR = e; break }
        }
        if (fishX < 0) return null

        // 2) 작은 바: 흰색 + 진행도 색 열들의 가장 긴 구간 (물고기 선·화살표 같은 짧은 틈은 이어 붙임)
        val lo = maxOf(3, maxR * 2 / 5)
        val excl = maxOf(2, maxR / 5)                       // 물고기 선 테두리 폭 (해상도에 맞춤)
        val gapMax = maxOf(12, maxR, (fishR - fishL) + excl * 2 + 6)
        var bl = -1; var br = -1
        var s = -1; var e = -1
        for (k in 0 until sw) {
            if (pbest[k] < lo || k in (fishL - excl)..(fishR + excl)) continue
            if (s < 0) s = k
            else if (k - e - 1 > gapMax) { if (e - s > br - bl) { bl = s; br = e }; s = k }
            e = k
        }
        if (s >= 0 && e - s > br - bl) { bl = s; br = e }
        if (bl < 0 || br - bl < maxFishW + 10) return null
        return BarState(fishX + x0, bl + x0, br + x0, mid[fishX])
    }

    /**
     * 파워 게이지(세로) 채움 비율 0~1. 테두리 + 색 둘 다 사용.
     * - 아래부터 차오른 세로 색 막대를 찾음
     * - 양옆 어두운 테두리가 있으면 확실, 색만 있으면 좁은 세로 막대일 때만 인정
     * - 테두리만 있으면 거의 빈 게이지(0)
     * 못 찾으면 null
     */
    fun gauge(px: IntArray, w: Int, h: Int): Double? {
        val a = classify(px, w * h, true)
        val skip = maxOf(2, h / 12)
        val fill = IntArray(w); val darkN = IntArray(w)
        for (x in 0 until w) {
            var y = h - 1; var sk = 0
            while (y >= 0 && a[y * w + x].toInt() and C == 0 && sk < skip) { y--; sk++ }
            var n = 0; var gap = 0
            while (y >= 0) {
                if (a[y * w + x].toInt() and C != 0) { n += 1 + gap; gap = 0 }
                else { gap++; if (gap > 1) break }      // 1칸 흐린 곳은 이어 봄
                y--
            }
            fill[x] = n
            var d = 0; for (yy in 0 until h) if (a[yy * w + x].toInt() and D90 != 0) d++
            darkN[x] = d
        }
        val isDark = BooleanArray(w) { darkN[it] >= h * 2 / 5 }

        // 색 막대: 채운 길이가 3% 이상인 열들 중 가장 넓은 묶음
        val minFill = maxOf(2, h * 3 / 100)
        var gs = -1; var ge = -1; var s = -1
        for (x in 0..w) {
            val ok = x < w && fill[x] >= minFill
            if (ok) { if (s < 0) s = x }
            else if (s >= 0) { if (x - 1 - s > ge - gs) { gs = s; ge = x - 1 }; s = -1 }
        }
        if (gs >= 0) {
            val width = ge - gs + 1
            val outlined = (1..4).any { d -> gs - d >= 0 && isDark[gs - d] } && (1..4).any { d -> ge + d < w && isDark[ge + d] }
            var top = 0; for (x in gs..ge) if (fill[x] > top) top = fill[x]
            // 너무 가는 색(옆을 지나가는 물체)은 무시: 게이지는 세로로 길쭉하니 높이 기준으로 판단
            if (width >= maxOf(2, h / 30) && (outlined || width <= maxOf(3, w * 6 / 10))) return top.toDouble() / h
        }
        // 테두리만 보임 → 빈 게이지
        val first = isDark.indexOfFirst { it }
        val last = isDark.indexOfLast { it }
        if (first >= 0 && last - first >= 3) {
            for (x in first..last) if (!isDark[x]) return 0.0
        }
        return null
    }

    // ---------- 자동 설정: 화면 전체에서 찾기 ----------
    private var fc = ByteArray(0)

    /** 화면 전체에서 낚시 바 찾기 → (왼, 위, 오른, 아래) 범위. 바가 화면 폭의 15% 이상인 가로 통 + 작은 바 + 물고기 선 */
    fun findBarAnywhere(px: IntArray, w: Int, h: Int): IntArray? {
        if (fc.size < w * h) fc = ByteArray(w * h)
        for (i in 0 until w * h) fc[i] = cls(px[i]).toByte()
        val need = (w * 0.15).toInt()
        var y = (h * 0.3).toInt()
        while (y < h) {
            if (runLen(longestRun(fc, w, y)) >= need) {
                // 이 줄부터 아래로 이어진 줄 묶음
                var top = y; var bot = y
                while (top > 0 && runLen(longestRun(fc, w, top - 1)) >= need) top--
                while (bot < h - 1 && runLen(longestRun(fc, w, bot + 1)) >= need) bot++
                val bh = bot - top
                if (bh in 4..(h / 8)) {
                    val mid = longestRun(fc, w, (top + bot) / 2)
                    val l = (mid shr 32).toInt(); val r = (mid and 0xffffffffL).toInt()
                    val m = bh / 2 + 2
                    val bs = core(fc, w, l, r, maxOf(0, top - m), minOf(h - 1, bot + m))
                    if (bs != null) {
                        val padX = (r - l) / 10; val padY = bh + 4
                        return intArrayOf(maxOf(0, l - padX), maxOf(0, top - padY), minOf(w - 1, r + padX), minOf(h - 1, bot + padY))
                    }
                }
                y = bot + 1
            } else y += 2
        }
        return null
    }

    /**
     * 게이지 자동 찾기: 여러 프레임 동안 열마다 "아래에서 위로 이어진 색 길이"를 모아서,
     * 아래 끝은 그대로인데 길이가 크게 변하는(왕복하는) 좁은 세로 막대를 찾음.
     */
    class GaugeFinder(val w: Int, val h: Int) {
        private val minL = IntArray(w) { Int.MAX_VALUE }
        private val maxL = IntArray(w)
        private val botMin = IntArray(w) { Int.MAX_VALUE }
        private val botMax = IntArray(w) { -1 }
        var frames = 0; private set

        fun add(px: IntArray) {
            frames++
            val a = ByteArray(w * h)
            for (i in 0 until w * h) a[i] = cls(px[i]).toByte()
            for (x in 0 until w) {
                var best = 0; var bestBot = -1; var run = 0
                for (y in 0 until h) {
                    if (a[y * w + x].toInt() and C != 0) { run++; if (run > best) { best = run; bestBot = y } } else run = 0
                }
                if (best < minL[x]) minL[x] = best
                if (best > maxL[x]) maxL[x] = best
                if (best >= 6) { if (bestBot < botMin[x]) botMin[x] = bestBot; if (bestBot > botMax[x]) botMax[x] = bestBot }
            }
        }

        /** 찾으면 (왼, 위, 오른, 아래) 범위 */
        fun result(): IntArray? {
            val cand = BooleanArray(w) { x ->
                maxL[x] >= 15 && maxL[x] - minL[x] >= maxOf(10, maxL[x] * 3 / 10) && botMax[x] >= 0 && botMax[x] - botMin[x] <= 4
            }
            var bs = -1; var be = -1; var bestScore = 0; var s = -1; var gap = 0
            for (x in 0..w) {
                val ok = x < w && cand[x]
                if (ok) { if (s < 0) s = x; gap = 0 }
                else if (s >= 0) {
                    gap++
                    if (gap > 1 || x == w) {
                        val e = x - gap
                        val width = e - s + 1
                        var top = 0; var bot = 0
                        for (i in s..e) { if (maxL[i] > top) top = maxL[i]; if (botMax[i] > bot) bot = botMax[i] }
                        // 가장 길게 차오르는 세로 막대 (화면 맨 아래에 붙은 것·납작한 것은 제외)
                        val score = top
                        if (width in 2..40 && top >= width * 3 && bot < h - 3 && score > bestScore) { bestScore = score; bs = s; be = e }
                        s = -1; gap = 0
                    }
                }
            }
            if (bs < 0) return null
            var bot = 0; var len = 0
            for (i in bs..be) { if (botMax[i] > bot) bot = botMax[i]; if (maxL[i] > len) len = maxL[i] }
            val gw = be - bs + 1
            val padX = maxOf(3, gw * 6 / 10)
            return intArrayOf(maxOf(0, bs - padX), maxOf(0, bot - len - 2), minOf(w - 1, be + padX), minOf(h - 1, bot + 4))
        }
    }
}
