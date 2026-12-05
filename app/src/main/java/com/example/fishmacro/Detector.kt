package com.example.fishmacro

/** 낚시 미니게임 바 상태: 물고기 x, 초록/흰 막대(pill) 좌우 */
data class BarState(val fishX: Int, val pillL: Int, val pillR: Int, val cy: Int) {
    val pillC get() = (pillL + pillR) / 2
}

object Detector {
    private fun r(p: Int) = (p shr 16) and 255
    private fun g(p: Int) = (p shr 8) and 255
    private fun b(p: Int) = p and 255
    private fun mx(p: Int) = maxOf(r(p), g(p), b(p))
    private fun mn(p: Int) = minOf(r(p), g(p), b(p))

    /** 흰색 기준 (설정에서 조절, 눈 보호 모드면 낮추기) */
    @Volatile var wt = 215
    private fun white(p: Int) = r(p) > wt && g(p) > wt && b(p) > wt - 40
    private fun black(p: Int) = mx(p) < 90
    /** 채도 높은 색(초록 등) 막대 */
    private fun fill(p: Int) = mx(p) - mn(p) > 100 && b(p) < 60
    private fun pillish(p: Int) = white(p) || fill(p)

    /**
     * px: ARGB 픽셀(w*h). 물고기 = 세로로 긴 흰 선(양옆 검정 테두리),
     * pill = 물고기 중심 행에서 가장 긴 pillish 구간.
     */
    fun detect(px: IntArray, w: Int, h: Int): BarState? {
        val run = IntArray(w); val best = IntArray(w); val bestEnd = IntArray(w)
        for (y in 0 until h) {
            val o = y * w
            for (x in 0 until w) {
                if (white(px[o + x])) {
                    run[x]++
                    if (run[x] > best[x]) { best[x] = run[x]; bestEnd[x] = y }
                } else run[x] = 0
            }
        }
        val minRun = maxOf(10, h / 3)
        val maxW = maxOf(24, w / 40)

        // 1) 물고기 찾기
        var fishX = -1; var fishTop = 0; var fishBot = 0; var fishScore = 0
        var x = 0
        while (x < w) {
            if (best[x] < minRun) { x++; continue }
            val s = x
            while (x < w && best[x] >= minRun) x++
            val e = x - 1
            if (e - s + 1 > maxW) continue
            var m = s
            for (i in s..e) if (best[i] > best[m]) m = i
            val bot = bestEnd[m]; val top = bot - best[m] + 1; val cy = (top + bot) / 2
            val leftBlk = (1..4).any { d -> s - d >= 0 && black(px[cy * w + s - d]) }
            val rightBlk = (1..4).any { d -> e + d < w && black(px[cy * w + e + d]) }
            if (leftBlk && rightBlk && best[m] > fishScore) {
                fishScore = best[m]; fishX = (s + e) / 2; fishTop = top; fishBot = bot
            }
        }
        if (fishX < 0) return null

        // 2) pill 찾기 (물고기 위아래 몇 줄 중 가장 긴 구간)
        val fw = maxW + 6
        var bl = -1; var br = -1; var by = 0
        for (cy in intArrayOf((fishTop + fishBot) / 2, fishTop + 2, fishBot - 2)) {
            if (cy !in 0 until h) continue
            val o = cy * w
            var s = -1; var gap = 0
            for (i in 0..w) {
                val inFish = i in (fishX - fw)..(fishX + fw)
                val ok = i < w && (pillish(px[o + i]) || (inFish && s >= 0))
                if (ok) { if (s < 0) s = i; gap = 0 }
                else if (s >= 0) {
                    gap++
                    if (gap > 3 || i == w) {
                        val e = i - gap
                        if (e - s > br - bl) { bl = s; br = e; by = cy }
                        s = -1; gap = 0
                    }
                }
            }
        }
        if (bl < 0 || br - bl < maxW * 2) return null
        return BarState(fishX, bl, br, by)
    }
}
