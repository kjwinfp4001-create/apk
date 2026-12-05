package com.example.fishmacro

/** 터치 출력 (앱=접근성 제스처, 테스트=시뮬레이터) */
interface Touch {
    fun tap()
    fun hold()
    fun release()
}

/**
 * 낚시 판단 로직 (안드로이드 의존 없음 → 시뮬레이터로 테스트 가능)
 * 1) 탭 → 게이지 왕복  2) 게이지 최고점에서 탭 → 던지기  3) 흰 막대 나올 때까지 대기
 * 4) 흰 막대(누르면 오른쪽, 떼면 왼쪽)를 물고기 선 가운데로  5) 막대 사라지면 반복
 */
class Brain {
    enum class St { IDLE, CHARGE, THROW, WAIT, FIGHT, COOL }

    var power = 100            // 최고점 대비 목표 %
    var latencyMs = 80.0       // 탭 반영 지연 보정

    var st = St.IDLE; private set
    private var stAt = 0L
    private var seen = 0
    private var lastSeen = 0L
    var holding = false; private set
    var catches = 0; private set

    // 게이지
    var gv: Double? = null; private set
    var gRate = 0.0; private set
    var peak = -1.0; private set          // 학습한 최고점 (-1 = 학습 전)
    private var gMax = -1.0
    private var gPrev = -1.0; private var gPrevT = 0L

    // 바
    var bar: BarState? = null; private set
    // 흰 막대 움직임 기록 (속도·가속도 추정)
    private val hT = DoubleArray(8); private val hP = DoubleArray(8); private val hF = DoubleArray(8)
    private var hn = 0
    var accel = -1.0; private set        // 학습한 작은 바 가속도(px/ms²)
    private var vmax = 0.0               // 관찰한 작은 바 최고 속도(px/ms)
    private var cmd = false; private var cmdAt = 0L

    fun reset(now: Long) { st = St.IDLE; stAt = now; seen = 0; holding = false }
    fun forgetGauge() { peak = -1.0 }

    private fun go(s: St, now: Long) { st = s; stAt = now; seen = 0 }

    /** 프레임마다 호출 */
    fun step(now: Long, b: BarState?, g: Double?, t: Touch) {
        // 입력 갱신
        bar = b
        if (b == null) hn = 0
        gv = g
        if (g != null && gPrev >= 0 && now > gPrevT) gRate = gRate * 0.5 + (g - gPrev) / (now - gPrevT) * 0.5
        if (g == null) gRate = 0.0
        gPrev = g ?: -1.0; gPrevT = now

        when (st) {
            St.IDLE, St.COOL -> if (now >= stAt) {
                t.tap(); gMax = -1.0
                go(St.CHARGE, now)
            }
            St.CHARGE -> charge(now, g, t)
            St.THROW -> if (now - stAt > 800) go(St.WAIT, now)
            St.WAIT -> {
                seen = if (b != null) seen + 1 else 0
                if (seen >= 2) { go(St.FIGHT, now); lastSeen = now; hn = 0; fight(now, b!!, t) }
                else if (now - stAt > 90_000) go(St.COOL, now)
            }
            St.FIGHT -> {
                if (b != null) { lastSeen = now; fight(now, b, t) }
                else if (now - lastSeen > 1200) {
                    if (holding) { t.release(); holding = false }
                    catches++
                    go(St.COOL, now); stAt = now + 1500
                }
                if (st == St.FIGHT && now - stAt > 180_000) { if (holding) t.release(); holding = false; go(St.COOL, now) }
            }
        }
    }

    private fun charge(now: Long, g: Double?, t: Touch) {
        if (now - stAt < 250 || g == null) return
        if (g > gMax) gMax = g
        if (peak < 0) {
            // 최고점 학습: 올라갔다가 확실히 내려오면 그때의 최대값이 최고점
            if (gMax > 0.2 && g < gMax - 0.08 && gRate < 0) peak = gMax
            else if (now - stAt > 6000 && gMax > 0.2) peak = gMax
            return
        }
        if (gMax > peak) peak = gMax  // 더 높은 값이 보이면 갱신
        val target = peak * power / 100.0 - 0.015
        val pred = g + gRate * latencyMs
        if ((gRate > 0 && pred >= target) || g >= target) {
            t.tap(); go(St.THROW, now)
        }
    }

    /** 기울기(최소제곱 1차) */
    private fun slope(t: DoubleArray, y: DoubleArray, from: Int, n: Int): Double {
        var mt = 0.0; var my = 0.0
        for (i in from until n) { mt += t[i]; my += y[i] }
        val k = n - from; mt /= k; my /= k
        var num = 0.0; var den = 0.0
        for (i in from until n) { num += (t[i] - mt) * (y[i] - my); den += (t[i] - mt) * (t[i] - mt) }
        return if (den == 0.0) 0.0 else num / den
    }

    /** 2차 최소제곱의 t² 계수 ×2 = 가속도 */
    private fun accelFit(t: DoubleArray, y: DoubleArray, n: Int): Double {
        // 정규방정식 3x3
        var s0 = 0.0; var s1 = 0.0; var s2 = 0.0; var s3 = 0.0; var s4 = 0.0
        var r0 = 0.0; var r1 = 0.0; var r2 = 0.0
        for (i in 0 until n) {
            val x = t[i]; val x2 = x * x
            s0 += 1; s1 += x; s2 += x2; s3 += x2 * x; s4 += x2 * x2
            r0 += y[i]; r1 += x * y[i]; r2 += x2 * y[i]
        }
        // [s4 s3 s2][c]=[r2], [s3 s2 s1][b]=[r1], [s2 s1 s0][a]=[r0]  → c (크라메르)
        fun det(a: Double, b: Double, c: Double, d: Double, e: Double, f: Double, g: Double, h: Double, i: Double) =
            a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        val D = det(s4, s3, s2, s3, s2, s1, s2, s1, s0)
        if (D == 0.0) return 0.0
        val Dc = det(r2, s3, s2, r1, s2, s1, r0, s1, s0)
        return 2 * Dc / D
    }

    /**
     * 흰 막대를 물고기 선 가운데로. 막대는 누르면 오른쪽, 떼면 왼쪽으로 가속.
     * 지연시간 뒤 위치를 예측하고, 멈추는 데 필요한 거리까지 계산해서 누를지 뗄지 결정.
     */
    private fun fight(now: Long, b: BarState, t: Touch) {
        // 기록 추가 (최근 8프레임)
        if (hn == 8) { for (i in 0 until 7) { hT[i] = hT[i + 1]; hP[i] = hP[i + 1]; hF[i] = hF[i + 1] }; hn = 7 }
        hT[hn] = now.toDouble(); hP[hn] = b.pillC.toDouble(); hF[hn] = b.fishX.toDouble(); hn++
        if (hn < 4) { if (holding) t.release(); holding = false; cmd = false; return }

        val base = hT[hn - 1]
        val tt = DoubleArray(hn) { hT[it] - base }
        val from = maxOf(0, hn - 5)
        val pv = slope(tt, hP, from, hn)
        val fv = slope(tt, hF, from, hn)

        // 같은 입력이 충분히 유지됐을 때 가속도 학습
        if (hn == 8 && now - cmdAt > latencyMs + 140) {
            val a = kotlin.math.abs(accelFit(tt, hP, hn))
            if (a > 1e-5) accel = if (accel < 0) a else accel * 0.8 + a * 0.2
        }
        val a = maxOf(if (accel > 0) accel else 0.002, 0.0003)
        val s = if (cmd) 1 else -1
        val lat = latencyMs
        vmax = maxOf(vmax * 0.999, kotlin.math.abs(pv))
        // 지연시간 동안 현재 입력대로 움직였을 때 위치·속도 (최고 속도 제한 반영)
        var pillP = b.pillC.toDouble(); var pillV = pv
        if (vmax > 0.05) {
            val vm = vmax * 1.05; val stepT = lat / 8
            repeat(8) { pillV = (pillV + a * s * stepT).coerceIn(-vm, vm); pillP += pillV * stepT }
        } else {
            pillP += pv * lat + 0.5 * a * s * lat * lat; pillV += a * s * lat
        }
        val fishP = b.fishX + fv * lat
        val e = fishP - pillP
        val rv = pillV - fv
        val want = e - rv * kotlin.math.abs(rv) / (2 * a) > 0

        if (want != cmd) cmdAt = now
        cmd = want
        if (want) { t.hold(); holding = true }
        else { if (holding) t.release(); holding = false }
    }
}
