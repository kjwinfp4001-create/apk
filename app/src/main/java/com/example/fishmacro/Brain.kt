package com.example.fishmacro

/** 터치 출력 (앱=접근성 제스처, 테스트=시뮬레이터) */
interface Touch {
    fun tap()
    /** 정해진 시각에 탭 (기본: 바로) */
    fun tapAt(at: Long) = tap()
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

    fun needGauge() = st == St.IDLE || st == St.COOL || st == St.CHARGE || st == St.THROW
    fun needBar() = st == St.WAIT || st == St.FIGHT

    // 게이지 타이밍 학습
    var period = -1.0; private set        // 왕복 주기(ms)
    private var tpLast = -1.0             // 마지막 최고점 시각
    private var tUp = -1.0                // 기준선을 올라가며 지난 시각
    private var gPrevS = -1.0; private var gPrevST = 0L
    private var frameDt = 33.0            // 프레임 간격(ms)
    private var lastFrameT = 0L
    // 던진 뒤 보정
    private var calDone = true
    private var calStill = 0
    private var calDir = 0
    private var calPrev = -1.0
    var lastPower = -1.0; private set     // 마지막으로 던진 파워(최고점 대비)
    var autoLatency = true

    fun reset(now: Long) { st = St.IDLE; stAt = now; seen = 0; holding = false }
    fun forgetGauge() { peak = -1.0 }

    private fun go(s: St, now: Long) { st = s; stAt = now; seen = 0 }

    /** 프레임마다 호출 */
    fun step(now: Long, b: BarState?, g: Double?, t: Touch) {
        // 입력 갱신
        if (lastFrameT > 0 && now > lastFrameT) frameDt = frameDt * 0.9 + (now - lastFrameT) * 0.1
        lastFrameT = now
        bar = b
        if (b == null) hn = 0
        gv = g
        if (g != null && gPrev >= 0 && now > gPrevT) gRate = gRate * 0.5 + (g - gPrev) / (now - gPrevT) * 0.5
        if (g == null) gRate = 0.0
        gPrev = g ?: -1.0; gPrevT = now

        when (st) {
            St.IDLE, St.COOL -> if (now >= stAt) {
                t.tap(); gMax = -1.0; tUp = -1.0; tpLast = -1.0; gPrevS = -1.0
                go(St.CHARGE, now)
            }
            St.CHARGE -> charge(now, g, t)
            St.THROW -> {
                calibrate(g)
                if (now - stAt > 1100) go(St.WAIT, now)
            }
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

    /**
     * 게이지: 기준선(최고점의 55%)을 올라갈 때와 내려갈 때의 시각 가운데 = 최고점 시각.
     * 최고점 간격 = 주기. 다음 최고점 시각에서 지연만큼 앞당겨 탭을 예약.
     */
    private fun charge(now: Long, g: Double?, t: Touch) {
        if (now - stAt < 150 || g == null) { gPrevS = -1.0; return }
        if (g > gMax) gMax = g
        if (peak < 0) {
            if (gMax > 0.2 && g < gMax - 0.08 && gRate < 0) peak = gMax
            else if (now - stAt > 6000 && gMax > 0.2) peak = gMax
        } else if (gMax > peak) peak = gMax

        if (peak > 0 && gPrevS >= 0) {
            val lvl = peak * 0.55
            val dtv = (now - gPrevST).toDouble()
            if (gPrevS < lvl && g >= lvl) tUp = gPrevST + dtv * (lvl - gPrevS) / (g - gPrevS)
            if (gPrevS >= lvl && g < lvl && tUp > 0) {
                val tDown = gPrevST + dtv * (gPrevS - lvl) / (gPrevS - g)
                val tp = (tUp + tDown) / 2
                if (tpLast > 0) {
                    val p = tp - tpLast
                    if (p in 300.0..5000.0) period = if (period < 0) p else period * 0.7 + p * 0.3
                }
                tpLast = tp; tUp = -1.0
            }
        }
        gPrevS = g; gPrevST = now

        if (period > 0 && tpLast > 0) {
            val off = (1 - power / 100.0) * period / 2      // 목표 % → 최고점보다 얼마나 일찍
            var tn = tpLast + period
            var at = tn - off - latencyMs
            while (at < now - 1) { tn += period; at = tn - off - latencyMs }
            // 다음 프레임보다 먼저 와야 하면 지금 예약
            if (at - now <= frameDt * 1.2) {
                t.tapAt(at.toLong())
                calDone = false; calStill = 0; calDir = 0; calPrev = -1.0
                go(St.THROW, now)
            }
        } else if (now - stAt > 12_000) {
            // 주기를 못 잡으면 예전 방식(값으로 판단)
            val target = peak * power / 100.0 - 0.015
            if (peak > 0 && ((gRate > 0 && g + gRate * latencyMs >= target) || g >= target)) { t.tap(); calDone = true; go(St.THROW, now) }
        }
    }

    /** 던진 뒤 멈춘 게이지 값으로 지연 자동 보정 */
    private fun calibrate(g: Double?) {
        if (calDone || g == null || peak <= 0 || period <= 0) return
        if (calPrev >= 0) {
            val d = g - calPrev
            if (kotlin.math.abs(d) < 0.006) calStill++
            else { calStill = 0; calDir = if (d > 0) 1 else -1 }
        }
        calPrev = g
        if (calStill >= 2 && calDir != 0) {
            val frac = (g / peak).coerceAtMost(1.0)
            lastPower = frac
            val target = power / 100.0
            // 실제 반영 시각 - 의도한 시각 (올라가는 중에 멈췄으면 일렀던 것)
            val err = (frac - target).let { kotlin.math.abs(it) } * period / 2
            val signed = if (frac >= target) 0.0 else if (calDir > 0) -err else err
            if (autoLatency) latencyMs = (latencyMs + signed * 0.6).coerceIn(0.0, 300.0)
            calDone = true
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
