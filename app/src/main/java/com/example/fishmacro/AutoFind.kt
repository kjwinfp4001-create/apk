package com.example.fishmacro

/**
 * 범위 자동 맞추기 (화면 전체 캡처에서)
 *  - 물고기 칸: 한 장으로 찾음
 *  - 던지기 힘: 여러 장을 넣어 "채워졌다 줄었다 하는 세로 막대"를 찾음
 * 시뮬 페이지의 autofind.js 와 똑같은 방식
 */
object AutoFind {
    /** 찾은 범위 (캡처 좌표, 오른쪽·아래 포함) */
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)

    fun crop(px: IntArray, w: Int, x0: Int, y0: Int, x1: Int, y1: Int): IntArray {
        val cw = x1 - x0 + 1; val ch = y1 - y0 + 1
        val out = IntArray(cw * ch)
        for (y in 0 until ch) System.arraycopy(px, (y0 + y) * w + x0, out, y * cw, cw)
        return out
    }

    /** 진짜 물고기 칸처럼 생겼는지: 가로로 길고, 작은 바 폭이 적당하고, 물고기가 칸 안에 있음 */
    private fun plausible(b: BarState, bd: Detector.Band): Boolean {
        val bw = bd.right - bd.left; val h = bd.bot - bd.top
        if (h < 4 || bw < h * 10) return false
        val pw = b.pillR - b.pillL
        if (pw < bw * 0.06 || pw > bw * 0.75) return false
        if (b.cy < bd.top || b.cy > bd.bot) return false
        return b.fishX >= bd.left - 2 && b.fishX <= bd.right + 2 && b.pillL >= bd.left - 4 && b.pillR <= bd.right + 4
    }

    /** 물고기 칸: 화면 전체(px, w×h)에서 찾아 범위(같은 좌표)로 돌려줌. 못 찾으면 null */
    fun findBar(px: IntArray, w: Int, h: Int): Box? {
        if (Detector.uMode) return UDetector.findBox(px, w, h)
        val a = ByteArray(w * h)
        for (i in 0 until w * h) a[i] = Detector.cls(px[i]).toByte()
        val gapMax = maxOf(6, w / 50)
        val minLen = (w * 0.08).toInt(); val maxLen = (w * 0.6).toInt()
        // 어두운 가로 줄들 (y, 왼쪽, 오른쪽)
        val rows = ArrayList<IntArray>()
        for (y in 0 until h) {
            var s = -1; var last = -1; var gap = 0; val o = y * w
            for (x in 0..w) {
                val ok = x < w && (a[o + x].toInt() and Detector.D55) != 0
                if (ok) { if (s < 0) s = x; last = x; gap = 0 }
                else if (s >= 0) { gap++; if (gap > gapMax || x == w) { val len = last - s; if (len in minLen..maxLen) rows.add(intArrayOf(y, s, last)); s = -1; gap = 0 } }
            }
        }
        val tol = maxOf(4, (w * 0.012).toInt()); val maxDy = (h * 0.12).toInt()
        val seen = HashSet<Long>(); val cands = ArrayList<IntArray>()
        for (i in rows.indices) {
            val (y1, l1, r1) = rows[i]
            for (j in i + 1 until rows.size) {
                val (y2, l2, r2) = rows[j]
                val dy = y2 - y1
                if (dy < 4) continue
                if (dy > maxDy) break
                if (kotlin.math.abs(l1 - l2) > tol || kotlin.math.abs(r1 - r2) > tol) continue
                val c = intArrayOf(y1, y2, minOf(l1, l2), maxOf(r1, r2))
                val key = ((c[0] shr 2).toLong() shl 48) or ((c[1] shr 2).toLong() shl 32) or ((c[2] shr 3).toLong() shl 16) or (c[3] shr 3).toLong()
                if (!seen.add(key)) continue
                cands.add(c)
            }
        }
        // 바 안쪽까지 어두운 경우: 비슷한 폭의 어두운 줄이 위아래로 이어진 덩어리 전체도 후보 (먼저 시도)
        val stacks = ArrayList<IntArray>()
        for (r in rows) {
            val (y, l, rr) = r
            val st = stacks.firstOrNull { y - it[1] <= 2 && y > it[1] && kotlin.math.abs(it[2] - l) <= tol && kotlin.math.abs(it[3] - rr) <= tol }
            if (st != null) { st[1] = y; st[2] = minOf(st[2], l); st[3] = maxOf(st[3], rr) } else stacks.add(intArrayOf(y, y, l, rr))
        }
        val big = stacks.filter { it[1] - it[0] in 4..maxDy }
        cands.sortWith { p, q -> (q[3] - q[2]) - (p[3] - p[2]) }
        cands.addAll(0, big)

        var tried = 0
        for (c in cands) {
            val top = c[0]; val bot = c[1]; val l = c[2]; val r = c[3]
            if (++tried > 1500) break
            if ((top + bot) / 2.0 < h * 0.4) continue   // 물고기 칸은 화면 아래쪽 (위쪽 아이콘 줄 제외)
            val hh = bot - top; val bw = r - l
            val x0 = maxOf(0, l - (bw * 0.5).toInt()); val x1 = minOf(w - 1, r + (bw * 0.5).toInt())
            val y0 = maxOf(0, top - (hh * 1.5).toInt() - 4); val y1 = minOf(h - 1, bot + (hh * 1.5).toInt() + 4)
            Detector.forgetBand()
            val b = Detector.detect(crop(px, w, x0, y0, x1, y1), x1 - x0 + 1, y1 - y0 + 1)
            val bd = Detector.lastBand
            if (b == null || bd == null || !plausible(b, bd)) continue
            // 바 전체 길이: 바 가운데 줄을 양옆으로 따라감 (어두운 칸·흰 작은 바·색 진행도는 이어지고, 바닥에서 멈춤)
            val t = y0 + bd.top; val bo = y0 + bd.bot; val cx = x0 + ((bd.left + bd.right) shr 1)
            fun follow(yy: Int, dir: Int): Int {
                var best = cx
                for (y in yy - 2..yy + 2) {
                    if (y < 0 || y >= h) continue
                    var x = cx; var last = cx; var gap = 0
                    while (x in 0 until w) {
                        if (a[y * w + x].toInt() and (Detector.W or Detector.C or Detector.D55) != 0) { last = x; gap = 0 } else if (++gap > 4) break
                        x += dir
                    }
                    if (if (dir < 0) last < best else last > best) best = last
                }
                return best
            }
            val my = (t + bo) shr 1
            var lft = follow(my, -1); var rgt = follow(my, 1)
            // 배경이 밝아서 칸 안쪽이 어둡지 않으면 따라가기가 짧게 끝남 → 그때는 테두리로 찾은 칸 길이 사용
            if (rgt - lft < (bd.right - bd.left) * 0.8) { lft = x0 + bd.left; rgt = x0 + bd.right }
            val bw2 = rgt - lft; val h2 = bo - t
            Detector.forgetBand()
            return Box(maxOf(0, lft - (bw2 * 0.08).toInt()), maxOf(0, t - (h2 * 1.5).toInt() - 4),
                minOf(w - 1, rgt + (bw2 * 0.08).toInt()), minOf(h - 1, bo + (h2 * 1.5).toInt() + 4))
        }
        Detector.forgetBand()
        return null
    }

    /** 던지기 힘: 프레임을 계속 넣고(feed), 가끔 result()로 확인 */
    class GaugeFinder(val w: Int, val h: Int) {
        private val prev = ByteArray(w * h)
        val cnt = ByteArray(w * h)          // 픽셀마다 색이 바뀐 횟수 (최대 127)
        private var n = 0
        private val recent = ArrayDeque<IntArray>()

        fun feed(px: IntArray) {
            for (i in 0 until w * h) {
                val c: Byte = if (Detector.cls(px[i]) and Detector.C != 0) 1 else 0
                if (n > 0 && c != prev[i] && cnt[i] < 127) cnt[i]++
                prev[i] = c
            }
            n++
            recent.addLast(px); if (recent.size > 8) recent.removeFirst()
        }

        fun result(): Box? {
            val bs = 4; val bw = (w + bs - 1) / bs; val bh = (h + bs - 1) / bs
            val blk = IntArray(bw * bh)
            for (y in 0 until h) for (x in 0 until w) if (cnt[y * w + x] >= 2) blk[(y / bs) * bw + x / bs]++
            val mark = BooleanArray(bw * bh) { blk[it] >= 3 }
            // 블록 열마다 세로로 이어진 구간
            data class Seg(var x0: Int, var x1: Int, var y0: Int, var y1: Int)
            val segs = ArrayList<Seg>()
            for (bx in 0 until bw) {
                var s = -1; var gap = 0; var last = -1
                for (by in 0..bh) {
                    val ok = by < bh && mark[by * bw + bx]
                    if (ok) { if (s < 0) s = by; last = by; gap = 0 }
                    else if (s >= 0) { gap++; if (gap > 1 || by == bh) { segs.add(Seg(bx, bx, s, last)); s = -1; gap = 0 } }
                }
            }
            val minH = maxOf(4, (bh * 0.06).toInt())
            val tall = segs.filter { it.y1 - it.y0 + 1 >= minH }.sortedBy { it.x0 }
            // 옆 열끼리 위아래 끝이 거의 같으면 합침 (막대는 위아래 끝이 일정함)
            val groups = ArrayList<Seg>()
            for (s in tall) {
                val g = groups.firstOrNull { s.x0 <= it.x1 + 1 && kotlin.math.abs(s.y0 - it.y0) <= 2 && kotlin.math.abs(s.y1 - it.y1) <= 2 }
                if (g != null) { g.x1 = maxOf(g.x1, s.x1); g.y0 = minOf(g.y0, s.y0); g.y1 = maxOf(g.y1, s.y1) } else groups.add(s.copy())
            }
            var best: Seg? = null
            for (g in groups) {
                val gw = g.x1 - g.x0 + 1; val gh = g.y1 - g.y0 + 1
                if (gh < gw * 3) continue
                if (best == null || gh > best.y1 - best.y0 + 1) best = g
            }
            best ?: return null
            val fx0 = best.x0 * bs; val fx1 = minOf(w - 1, best.x1 * bs + bs - 1)
            // 위아래 끝은 픽셀 단위로: 막대 열 안에서 깜빡인 픽셀이 있는 줄 중 가장 길게 이어진 구간
            var fy0 = -1; var fy1 = -1; var s0 = -1; var gap = 0; var lastY = -1
            for (y in maxOf(0, best.y0 * bs - bs)..minOf(h, best.y1 * bs + 2 * bs)) {
                var on = false
                if (y < h) for (x in fx0..fx1) if (cnt[y * w + x] >= 2) { on = true; break }
                if (on) { if (s0 < 0) s0 = y; lastY = y; gap = 0 }
                else if (s0 >= 0 && ++gap > 3) { if (lastY - s0 > fy1 - fy0) { fy0 = s0; fy1 = lastY }; s0 = -1; gap = 0 }
            }
            if (s0 >= 0 && lastY - s0 > fy1 - fy0) { fy0 = s0; fy1 = lastY }
            if (fy0 < 0) return null
            val fw = fx1 - fx0 + 1; val fh = fy1 - fy0 + 1
            val mx = maxOf(4, (fw * 0.5).toInt())
            val x0 = maxOf(0, fx0 - mx); val x1 = minOf(w - 1, fx1 + mx)
            val y0 = maxOf(0, fy0 - (fh * 0.04).toInt() - 2); val y1 = minOf(h - 1, fy1 + 3)
            // 아래 끝 맞추기: 막대 밑에서 움직이는 것(탈것·효과) 때문에 길게 잡힐 수 있음
            // → 아래 끝을 조금씩 올려 보면서 최근 프레임에서 던지기 힘이 가장 많이 읽히는 위치를 고름
            fun score(yb: Int): Int {
                var ok = 0; var nz = 0
                for (f in recent) {
                    val v = Detector.gauge(crop(f, w, x0, y0, x1, yb), x1 - x0 + 1, yb - y0 + 1)
                    if (v != null) { ok++; if (v > 0.02) nz++ }
                }
                return ok * 100 + nz
            }
            var bestY = -1; var bestS = -1
            var yb = y1
            while (yb >= y1 - (fh * 0.35).toInt() && yb > y0 + 10) { val sc = score(yb); if (sc > bestS) { bestS = sc; bestY = yb }; yb -= 2 }
            // 최근 프레임 중 절반 이상에서 읽혀야 함 (번쩍이는 효과가 한두 장 덮어도 괜찮게)
            if (bestY < 0 || (bestS / 100) * 2 < recent.size) return null
            return Box(x0, y0, x1, bestY)
        }
    }
}
