package com.example.fishmacro

/** 낚시 미니게임 바 상태: 물고기 선 x, 작은 바 좌우 */
/** trackW: 큰 칸(테두리) 폭. 테두리로 찾았을 때만 > 0 (밤에는 0) */
/** judgeW: 크기 판단용 작은 칸 폭 (0 = pillW 사용, -1 = 이 화면은 크기 판단에 안 씀) — PC판에서만 씀 */
data class BarState(val fishX: Int, val pillL: Int, val pillR: Int, val cy: Int, val trackW: Int = 0, val judgeW: Int = 0) {
    val pillC get() = (pillL + pillR) / 2
    val pillW get() = pillR - pillL
}

object Detector {
    /** U버전(새 낚시 화면) 인식 사용: 켜면 UDetector로 넘김 */
    @Volatile var uMode = false
    private fun r(p: Int) = (p shr 16) and 255
    private fun g(p: Int) = (p shr 8) and 255
    private fun b(p: Int) = p and 255

    /** 흰색 기준 */
    @Volatile var wt = 215

    // 픽셀 분류 비트 (한 번만 판정해서 재사용 → 빠름)
    const val W = 1        // 흰색
    const val C = 2        // 진행도·게이지 색 (빨강~초록)
    const val D55 = 4      // 짙은 회색·검정 (큰 바 통)
    const val D70 = 8      // 어두움 (물고기 선 테두리)
    const val D90 = 16     // 조금 어두움 (게이지 테두리, 절반 해상도에서 흐려져도 잡히게)

    fun cls(p: Int): Int {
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
    /** 마지막으로 인식에 성공한 큰 바 위치 (자동 맞추기용) */
    var lastBand: Band? = null; private set
    /** 큰 바 기억 지우기 (자동 맞추기에서 다른 곳을 볼 때) */
    fun forgetBand() { band = null; bandW = 0; bandH = 0 }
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

    /** 한 줄에서 가장 긴 "검은 테두리" 구간 (물고기 선이 지나가는 짧은 틈은 이어 붙임). 바닥 회색과 헷갈리지 않게 아주 어두운 것만 */
    private fun longestDark(a: ByteArray, w: Int, y: Int, gapMax: Int): Long {
        var bs = -1; var be = -2; var s = -1; var last = -1; var gap = 0
        val o = y * w
        for (x in 0..w) {
            val ok = x < w && a[o + x].toInt() and D55 != 0
            if (ok) { if (s < 0) s = x; last = x; gap = 0 }
            else if (s >= 0) {
                gap++
                if (gap > gapMax || x == w) { if (last - s > be - bs) { bs = s; be = last }; s = -1; gap = 0 }
            }
        }
        return (bs.toLong() shl 32) or (be.toLong() and 0xffffffffL)
    }

    /** 한 줄에서 흰색·진행도 색·어두운 회색이 길게 이어진 구간 (반투명 통이 밝게 보여도 포함) */
    private fun longestRun70(a: ByteArray, w: Int, y: Int): Long {
        var bs = -1; var be = -2; var s = -1; var last = -1; var gap = 0
        val o = y * w
        for (x in 0..w) {
            val ok = x < w && a[o + x].toInt() and (W or C or D70) != 0
            if (ok) { if (s < 0) s = x; last = x; gap = 0 }
            else if (s >= 0) {
                gap++
                if (gap > 4 || x == w) { if (last - s > be - bs) { bs = s; be = last }; s = -1; gap = 0 }
            }
        }
        return (bs.toLong() shl 32) or (be.toLong() and 0xffffffffL)
    }

    /**
     * 큰 바 찾기 ①: 위아래 검은 테두리 줄로 찾기.
     * 큰 바 안쪽은 반투명이라 뒤가 밝으면 회색이 되지만, 테두리는 처음부터 끝까지 검게 이어져 있음.
     */
    private fun findBandByOutline(a: ByteArray, w: Int, h: Int): Band? {
        val need = (w * 0.30).toInt()
        val gapMax = maxOf(6, w / 50)
        var y = 0
        val rows = ArrayList<Int>(); val runs = ArrayList<Long>()
        while (y < h) { val r = longestDark(a, w, y, gapMax); if (runLen(r) >= need) { rows.add(y); runs.add(r) }; y++ }
        if (rows.size < 2) return null
        // 위 테두리 묶음과 아래 테두리 묶음: 가장 위 줄과 가장 아래 줄, 사이 간격이 적당해야 함
        val top = rows.first(); val bot = rows.last()
        if (bot - top < 6 || bot - top > h * 0.8) return null
        // 좌우 끝: 가운데 줄에서 "바를 이루는 색"(흰색·진행도 색·회색 통)이 길게 이어진 구간
        //  + 테두리 줄들이 닿는 가장 왼쪽·오른쪽 (작은 바가 끝에 붙어 테두리가 가려져도 빠지지 않게)
        var l = Int.MAX_VALUE; var r = -1
        for (rr in runs) { l = minOf(l, (rr shr 32).toInt()); r = maxOf(r, (rr and 0xffffffffL).toInt()) }
        val mid = longestRun70(a, w, (top + bot) / 2)
        if (runLen(mid) >= need) { l = minOf(l, (mid shr 32).toInt()); r = maxOf(r, (mid and 0xffffffffL).toInt()) }
        return Band(top, bot, l, r)
    }

    /** 큰 바 찾기: 테두리로 먼저, 안 되면 바 색이 길게 이어진 줄로 */
    private fun findBand(a: ByteArray, w: Int, h: Int): Band? {
        band?.let { bd ->
            // 저장된 위치의 위 테두리가 아직 있으면 그대로 사용 (빠름)
            if (bandW == w && bandH == h) {
                val r = longestDark(a, w, bd.top, maxOf(6, w / 50))
                if (runLen(r) >= (bd.right - bd.left) * 0.8) return bd
            }
        }
        findBandByOutline(a, w, h)?.let { band = it; bandW = w; bandH = h; return it }
        return findBandByColor(a, w, h)
    }

    /** 큰 바 찾기 ②: 가로로 길게(범위 폭의 30% 이상) 이어진 바 색 줄 묶음 */
    private fun findBandByColor(a: ByteArray, w: Int, h: Int): Band? {
        val need = (w * 0.30).toInt()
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
        if (uMode) return UDetector.detect(px, w, h)
        val a = classify(px, w * h, false)
        val bd = findBand(a, w, h)?.let { extendByPill(a, w, h, it) }
        if (bd != null) {
            val m = (bd.bot - bd.top) / 2 + 2
            val y0 = maxOf(0, bd.top - m); val y1 = minOf(h - 1, bd.bot + m)
            if (bd.right - bd.left >= 20 && y1 - y0 >= 6) {
                val r = core(a, w, bd.left, bd.right, y0, y1)
                if (r != null) { lastBand = bd; return r.copy(trackW = bd.right - bd.left) }
            }
        }
        lastBand = null
        // 밤 등으로 검은 테두리를 못 찾으면: 밝게 보이는 작은 칸(흰색·진행도 색 가로 띠)으로 찾기
        val pr = findPillRows(a, w, h) ?: return null
        val ph = pr[1] - pr[0] + 1
        return core(a, w, 0, w - 1, maxOf(0, pr[0] - ph - 2), minOf(h - 1, pr[1] + ph + 2))
    }

    /**
     * 작은 칸이 큰 칸 끝을 가리면 그쪽 검은 테두리가 끊겨서 큰 칸이 짧게 잡힘
     * → 큰 칸 끝 바로 옆(4칸 안)에서 흰색·진행도 색(작은 칸)이 이어지면 그 끝까지 큰 칸으로 넓힘
     */
    private fun extendByPill(a: ByteArray, w: Int, h: Int, bd: Band): Band {
        // 작은 칸 안 화살표(검정)에 끊기지 않게, 큰 칸 높이 전체에서 한 줄이라도 작은 칸 색이면 이어진 걸로
        fun on(x: Int): Boolean { for (y in maxOf(0, bd.top)..minOf(h - 1, bd.bot)) if (a[y * w + x].toInt() and (W or C) != 0) return true; return false }
        fun go(from: Int, dir: Int): Int {
            var x = from + dir; var start = -1
            while (x in 0 until w && kotlin.math.abs(x - from) <= 4) { if (on(x)) { start = x; break }; x += dir }
            if (start < 0) return from
            var last = start; var gap = 0; x = start
            while (x in 0 until w) { if (on(x)) { last = x; gap = 0 } else if (++gap > 3) break; x += dir }
            return last
        }
        val l = go(bd.left, -1); val r = go(bd.right, 1)
        return if (l == bd.left && r == bd.right) bd else bd.copy(left = l, right = r)
    }

    /** 작은 칸 띠 찾기: 흰색·진행도 색이 가로로 길게 이어진 줄이 위아래로 몇 줄 이어진 곳 → [위, 아래] */
    private fun findPillRows(a: ByteArray, w: Int, h: Int): IntArray? {
        val minLen = maxOf(8, w / 25); val gapMax = maxOf(3, w / 100)
        val tol = maxOf(4, w / 50)
        val rl = IntArray(h); val rr = IntArray(h); val ok = BooleanArray(h)
        for (y in 0 until h) {
            var bs = -1; var be = -2; var st = -1; var last = -1; var gap = 0; val o = y * w
            for (x in 0..w) {
                val on = x < w && a[o + x].toInt() and (W or C) != 0
                if (on) { if (st < 0) st = x; last = x; gap = 0 }
                else if (st >= 0) { gap++; if (gap > gapMax || x == w) { if (last - st > be - bs) { bs = st; be = last }; st = -1; gap = 0 } }
            }
            rl[y] = bs; rr[y] = be; ok[y] = be - bs >= minLen
        }
        var bestT = -1; var bestB = -1; var bestScore = 0
        var y = 0
        while (y < h) {
            if (!ok[y]) { y++; continue }
            val t = y; var l = rl[y]; var r = rr[y]; var sum = 0
            while (y < h && ok[y] && kotlin.math.abs(rl[y] - rl[t]) <= tol && kotlin.math.abs(rr[y] - rr[t]) <= tol) {
                l = minOf(l, rl[y]); r = maxOf(r, rr[y]); sum += rr[y] - rl[y]; y++
            }
            val n = y - t
            if (n >= 3 && n <= h / 2 && sum > bestScore) { bestScore = sum; bestT = t; bestB = y - 1 }
            if (y == t) y++
        }
        return if (bestT < 0) null else intArrayOf(bestT, bestB)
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
        if (uMode) return UDetector.gauge(px, w, h)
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
}
