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
    fun detect(px: IntArray, w: Int, h: Int): BarState? {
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
        var bestFill = -1
        val skip = maxOf(3, h / 12) // 아래 테두리
        for (x in 0 until w) {
            var y = h - 1; var skipped = 0
            while (y >= 0 && !colored(px[y * w + x]) && skipped < skip) { y--; skipped++ }
            var n = 0
            while (y >= 0 && colored(px[y * w + x])) { n++; y-- }
            if (n > bestFill) bestFill = n
        }
        if (bestFill < 0) return null
        return bestFill.toDouble() / h
    }

    private fun colored(p: Int): Boolean {
        val R = r(p); val G = g(p); val B = b(p)
        return mx(p) > 110 && mx(p) - mn(p) > 80 && B < maxOf(R, G) - 40
    }
}
