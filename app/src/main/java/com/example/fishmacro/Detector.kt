package com.example.fishmacro

/** 낚시 미니게임 바 상태: 물고기 표시선 x, 흰 막대(pill) 좌우 */
data class BarState(val fishX: Int, val pillL: Int, val pillR: Int, val cy: Int) {
    val pillC get() = (pillL + pillR) / 2
    val pillW get() = pillR - pillL
}

object Detector {
    private fun r(p: Int) = (p shr 16) and 255
    private fun g(p: Int) = (p shr 8) and 255
    private fun b(p: Int) = p and 255
    private fun mx(p: Int) = maxOf(r(p), g(p), b(p))
    private fun mn(p: Int) = minOf(r(p), g(p), b(p))

    /** 흰색 기준 (설정에서 조절, 눈 보호 모드면 낮추기) */
    @Volatile var wt = 215
    private fun white(p: Int) = r(p) > wt && g(p) > wt && b(p) > wt - 50 && mx(p) - mn(p) < 60
    private fun dark(p: Int) = mx(p) < 70

    /**
     * 낚시 바 인식 (크기·위치 무관).
     * - 흰 막대(pill): 세로 흰색 길이가 일정한 넓은 구간
     * - 물고기 표시선: 막대보다 위아래로 더 긴 얇은 흰 선 + 양옆 검은 테두리
     */
    // ---------- 큰 바(통) 찾기: 배경 영향 없애기 ----------
    /** 큰 바 위치 (범위 안 좌표) */
    data class Band(val top: Int, val bot: Int, val left: Int, val right: Int)
    private var band: Band? = null
    private var bandW = 0; private var bandH = 0

    /** 바를 이루는 색: 짙은 회색 통·검은 테두리·흰색·진행도 색 */
    private fun barish(p: Int) = mx(p) < 55 || white(p) || colored(p)

    /** 한 줄에서 가장 긴 바 색 구간 (시작, 끝). 경계의 흐릿한 몇 픽셀(4px 이하)은 이어 붙임 */
    private fun longestRun(px: IntArray, w: Int, y: Int): Pair<Int, Int> {
        var bs = -1; var be = -2; var s = -1; var last = -1; var gap = 0
        val o = y * w
        for (x in 0..w) {
            val ok = x < w && barish(px[o + x])
            if (ok) { if (s < 0) s = x; last = x; gap = 0 }
            else if (s >= 0) {
                gap++
                if (gap > 4 || x == w) { if (last - s > be - bs) { bs = s; be = last }; s = -1; gap = 0 }
            }
        }
        return bs to be
    }

    /** 가로로 길게 이어진 통(범위 폭의 30% 이상)이 있는 줄 묶음 = 큰 바 */
    fun findBand(px: IntArray, w: Int, h: Int): Band? {
        val need = (w * 0.30).toInt()
        // 저장된 위치가 아직 맞으면 그대로 사용 (빠름)
        band?.let { b ->
            if (bandW == w && bandH == h) {
                val (s, e) = longestRun(px, w, (b.top + b.bot) / 2)
                if (e - s >= need) return b
            }
        }
        var bestTop = -1; var bestBot = -1
        var top = -1; var gap = 0
        val ls = IntArray(h); val le = IntArray(h)
        for (y in 0..h) {
            var ok = false
            if (y < h) { val (s, e) = longestRun(px, w, y); ls[y] = s; le[y] = e; ok = e - s >= need }
            if (ok) { if (top < 0) top = y; gap = 0 }
            else if (top >= 0) {
                gap++
                if (gap > 1 || y == h) {
                    val bot = y - gap
                    if (bot - top > bestBot - bestTop) { bestTop = top; bestBot = bot }
                    top = -1; gap = 0
                }
            }
        }
        if (bestTop < 0 || bestBot - bestTop < 4 || bestBot - bestTop > h * 0.8) { band = null; return null }
        val mid = (bestTop + bestBot) / 2
        val b = Band(bestTop, bestBot, ls[mid], le[mid])
        band = b; bandW = w; bandH = h
        return b
    }

    /**
     * 낚시 바 인식: 큰 바를 먼저 찾고 그 둘레만 봄 (배경의 흰 물체·이펙트 무시)
     */
    fun detect(px: IntArray, w: Int, h: Int): BarState? {
        val b = findBand(px, w, h) ?: return null
        val m = (b.bot - b.top) / 2 + 2
        val y0 = maxOf(0, b.top - m); val y1 = minOf(h - 1, b.bot + m)
        val x0 = b.left; val x1 = b.right
        val sw = x1 - x0 + 1; val sh = y1 - y0 + 1
        if (sw < 20 || sh < 6) return null
        val sub = IntArray(sw * sh)
        for (y in 0 until sh) System.arraycopy(px, (y0 + y) * w + x0, sub, y * sw, sw)
        val r = detectCore(sub, sw, sh) ?: return null
        return BarState(r.fishX + x0, r.pillL + x0, r.pillR + x0, r.cy + y0)
    }

    private fun detectCore(px: IntArray, w: Int, h: Int): BarState? {
        // 열마다 가장 긴 세로 흰색 길이(물고기 선용)와 흰색+진행도색 길이(작은 바용)
        val run = IntArray(w); val best = IntArray(w); val mid = IntArray(w)
        val prun = IntArray(w); val pbest = IntArray(w)
        for (y in 0 until h) {
            val o = y * w
            for (x in 0 until w) {
                val p = px[o + x]
                val wh = white(p)
                if (wh) {
                    run[x]++
                    if (run[x] > best[x]) { best[x] = run[x]; mid[x] = y - run[x] / 2 }
                } else run[x] = 0
                if (wh || colored(p)) { prun[x]++; if (prun[x] > pbest[x]) pbest[x] = prun[x] } else prun[x] = 0
            }
        }
        var maxR = 0
        for (x in 0 until w) if (best[x] > maxR) maxR = best[x]
        if (maxR < 6) return null

        // 1) 물고기 선: 가장 긴 흰 열들의 좁은 묶음 (양옆 어두운 테두리)
        val maxFishW = maxOf(8, w / 25)
        var fishX = -1; var fishL = 0; var fishR = 0
        var x = 0
        while (x < w) {
            if (best[x] < maxR - 2) { x++; continue }
            val s = x
            while (x < w && best[x] >= maxR - 2) x++
            val e = x - 1
            if (e - s + 1 > maxFishW) continue
            val cy = mid[(s + e) / 2]
            val lDark = (1..6).any { d -> s - d >= 0 && dark(px[cy * w + s - d]) }
            val rDark = (1..6).any { d -> e + d < w && dark(px[cy * w + e + d]) }
            if (lDark && rDark) { fishX = (s + e) / 2; fishL = s; fishR = e; break }
        }
        if (fishX < 0) return null

        // 2) 작은 바: 흰색 + 진행도 색(빨강~초록) 열들의 가장 긴 구간.
        //    물고기 선 테두리·방향 화살표 같은 짧은 틈은 이어 붙임
        val lo = maxOf(4, maxR * 2 / 5)
        val gapMax = maxOf(20, maxR)
        var bl = -1; var br = -1
        var s = -1; var e = -1
        for (i in 0 until w) {
            if (pbest[i] < lo || i in (fishL - 6)..(fishR + 6)) continue  // 물고기 선은 제외
            if (s < 0) s = i
            else if (i - e - 1 > gapMax) {
                if (e - s > br - bl) { bl = s; br = e }
                s = i
            }
            e = i
        }
        if (s >= 0 && e - s > br - bl) { bl = s; br = e }
        if (bl < 0 || br - bl < maxFishW + 16) return null
        return BarState(fishX, bl, br, mid[fishX])
    }

    /**
     * 파워 게이지(세로) 채움 비율 0~1. 아래에서부터 채워지는 색(주황/초록/빨강)을 셈.
     * 범위는 게이지 통만 감싸도록 지정.
     */
    fun gauge(px: IntArray, w: Int, h: Int): Double? {
        // 게이지 통 찾기: 세로로 길게 검은 테두리가 있는 열 → 그 사이만 잼 (옆 배경 무시)
        val isDark = BooleanArray(w) { x -> var n = 0; for (y in 0 until h) if (mx(px[y * w + x]) < 25) n++; n >= h / 2 }
        // 왼쪽 테두리 묶음이 끝나는 곳 ~ 오른쪽 테두리 묶음이 시작하는 곳 = 통 안쪽
        val first = isDark.indexOfFirst { it }; if (first < 0) return null
        var xl = first; while (xl < w && isDark[xl]) xl++
        val lastD = isDark.indexOfLast { it }
        var xr = lastD; while (xr >= 0 && isDark[xr]) xr--
        if (xl > xr || lastD <= xl) return null          // 통(양쪽 테두리)이 안 보임 → 게이지 없음
        xr = minOf(xr, w - 1)
        var bestFill = 0
        val skip = maxOf(3, h / 12) // 아래 테두리
        for (x in xl..xr) {
            var y = h - 1; var skipped = 0
            while (y >= 0 && !colored(px[y * w + x]) && skipped < skip) { y--; skipped++ }
            var n = 0
            while (y >= 0 && colored(px[y * w + x])) { n++; y-- }
            if (n > bestFill) bestFill = n
        }
        val v = bestFill.toDouble() / h
        return if (v < 0.03) null else v   // 거의 안 찼으면 "게이지 없음"으로 봄
    }

    private fun colored(p: Int): Boolean {
        val R = r(p); val G = g(p); val B = b(p)
        return mx(p) > 110 && mx(p) - mn(p) > 80 && B < maxOf(R, G) - 40
    }
}
