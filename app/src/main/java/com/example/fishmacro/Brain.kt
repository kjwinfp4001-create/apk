package com.example.fishmacro

import kotlin.math.abs

/** 터치 출력 (앱=접근성 제스처, 테스트=시뮬레이터) */
interface Touch {
    /** ms 동안 누르고 떼기 (제스처 하나라 누르는 시간이 정확함) */
    fun press(ms: Long)
    fun hold()
    fun release()
}

/**
 * 낚시 판단 로직 (안드로이드 의존 없음 → 시뮬레이터로 테스트)
 * 1) 꾹 누르기 → 게이지 왕복  2) 학습한 시간만큼 누르고 떼기 = 첫 최고점에서 던지기 (늦어도 5.5초)
 * 3) 바가 나올 때까지 대기  4) 작은 바(누르면 오른쪽, 떼면 왼쪽)를 물고기 선 가운데로  5) 반복
 */
class Brain {
    enum class St { IDLE, CHARGE, THROW, WAIT, FIGHT, COOL, PAUSE }

    var power = 100            // 목표 파워 %
    var latencyMs = 80.0       // 낚기 예측용 지연(화면이 늦게 보이는 시간 + 터치 반영 시간)

    var st = St.IDLE; private set
    private var stAt = 0L
    private var seen = 0
    private var lastSeen = 0L
    var holding = false; private set
    var catches = 0; private set
    var retries = 0; private set
    var gaugeProblem = false; private set   // 게이지를 계속 못 찾아 멈춤
    private var gaugeMiss = 0

    // ---- 던지기 학습값 (저장됨) ----
    var holdMs = -1.0          // 누르는 시간(ms). -1 = 아직 모름 → 학습
    var peak = -1.0            // 게이지 최고점 값
    var period = -1.0          // 게이지 왕복 주기(ms)
    var lastPower = -1.0; private set
    val recentPowers = ArrayDeque<Double>()  // 최근 5번 던진 파워
    var changed = false        // 학습값이 바뀜 (저장용)
    var throwMs = -1L; private set           // 마지막 캐스팅: 누르기 시작 ~ 던짐(ms)

    val LEARN_MS = 2500L       // 학습할 때 누르는 시간
    val MAX_MS = 5500L         // 늦어도 이 안에 뗌 (게임 자동 던지기 10초 전에)

    // 게이지 관찰
    var gv: Double? = null; private set
    var gRate = 0.0; private set
    private var rPrev = -1.0; private var rPrevT = 0L
    private var pressAt = 0L; private var pressMs = 0L; private var learning = false
    private var gaugeSeenAt = 0L
    private var gMax = -1.0
    private val sT = ArrayList<Long>(); private val sG = ArrayList<Double>()   // 이번 캐스팅 게이지 기록
    // 던진 뒤 확인
    private var calDone = false; private var calStill = 0; private var calDir = 0; private var calPrev = -1.0
    private var movingAfter = 0
    private var badRun = 0
    private var missCounted = false

    // 바
    var bar: BarState? = null; private set
    private val hT = DoubleArray(8); private val hP = DoubleArray(8); private val hF = DoubleArray(8)
    private var hn = 0
    var accR = -1.0; private set
    var accL = -1.0; private set
    private var vmax = 0.0
    private var cmd = false; private var cmdAt = 0L
    var errAvg = 0.0; private set

    private var barSeen = 0
    private var lastAny = 0L
    private var lastGaugeT = 0L
    private var wPrev = -1.0; private var wMove = 0

    fun needGauge() = st == St.IDLE || st == St.COOL || st == St.CHARGE || st == St.THROW || st == St.PAUSE
    fun needBar() = st == St.WAIT || st == St.FIGHT

    fun reset(now: Long) { st = St.IDLE; stAt = now; seen = 0; holding = false; lastAny = now; gaugeMiss = 0; gaugeProblem = false }
    fun forgetGauge() { peak = -1.0; period = -1.0; holdMs = -1.0; changed = true }

    var log: MutableList<String>? = null   // 테스트용 기록
    private fun go(s: St, now: Long) {
        if (s == St.WAIT) { wPrev = -1.0; wMove = 0 }
        log?.add("$now ${st}->$s r=$retries")
        st = s; stAt = now; seen = 0
    }

    /** 꾹 눌러서 던지기 시작: 학습 전이면 2.5초, 학습 후면 학습한 시간만큼 누르고 뗌 */
    private fun startCast(now: Long, t: Touch) {
        learning = holdMs <= 0 || peak <= 0 || period <= 0
        pressMs = if (learning) LEARN_MS else holdMs.toLong().coerceIn(100, MAX_MS)
        t.press(pressMs); pressAt = now
        gaugeSeenAt = 0; gMax = -1.0; sT.clear(); sG.clear()
        calDone = false; calStill = 0; calDir = 0; calPrev = -1.0; movingAfter = 0; missCounted = false
        go(St.CHARGE, now)
    }

    /** 프레임마다 호출 */
    fun step(now: Long, b: BarState?, g: Double?, t: Touch, barChecked: Boolean = true) {
        bar = b; gv = g
        if (g != null && rPrev >= 0 && now > rPrevT) gRate = gRate * 0.5 + (g - rPrev) / (now - rPrevT) * 0.5
        if (g == null) gRate = 0.0
        rPrev = g ?: -1.0; rPrevT = now
        if (b == null) hn = 0
        if (g != null || b != null) lastAny = now

        // 입질이 1분 동안 안 오거나, 게이지도 바도 1분 동안 안 보이면 다시 던지기
        if ((st == St.WAIT && now - stAt > 60_000) ||
            (st != St.FIGHT && st != St.IDLE && st != St.PAUSE && st != St.CHARGE && now - lastAny > 60_000)) {
            if (holding) { t.release(); holding = false }
            retries++; lastAny = now
            startCast(now, t); return
        }

        // 어느 단계든 바가 2번 연속 보이면 바로 낚기
        if (st != St.FIGHT && st != St.WAIT && barChecked) {
            barSeen = if (b != null) barSeen + 1 else 0
            if (barSeen >= 2) { barSeen = 0; go(St.FIGHT, now); lastSeen = now; hn = 0; errAvg = 0.0; fight(now, b!!, t); return }
        } else if (barChecked) barSeen = 0

        when (st) {
            St.IDLE, St.COOL -> if (now >= stAt) startCast(now, t)
            St.PAUSE -> if (g != null) { gaugeProblem = false; gaugeMiss = 0; go(St.COOL, now); stAt = now + 2000 }
            St.CHARGE -> charge(now, g, t)
            St.THROW -> afterThrow(now, g, t)
            St.WAIT -> {
                // 입질 대기 중에 움직이는 게이지가 보이면 던지기가 안 된 것 → 다시 누르기
                if (g != null) {
                    if (wPrev >= 0 && abs(g - wPrev) > 0.02) wMove++
                    wPrev = g
                    if (wMove >= 3) { retries++; startCast(now, t); return }
                }
                seen = if (b != null) seen + 1 else 0
                if (seen >= 2) { go(St.FIGHT, now); lastSeen = now; hn = 0; errAvg = 0.0; fight(now, b!!, t) }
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

    // ---------- 던지기 ----------
    /** 누르고 있는 동안: 게이지 기록. 뗄 시각이 지나면 결과 확인 단계로 */
    private fun charge(now: Long, g: Double?, t: Touch) {
        if (g != null) {
            if (gaugeSeenAt == 0L) gaugeSeenAt = now
            gaugeMiss = 0; gaugeProblem = false
            if (g > gMax) gMax = g
            sT.add(now); sG.add(g)
        } else if (gaugeSeenAt == 0L && now - pressAt > 1500) {
            // 1.5초 동안 게이지가 안 나옴 → 누름이 안 들어갔거나 게이지 범위가 틀림 (캐스팅마다 한 번만 셈)
            if (!missCounted) { missCounted = true; gaugeMiss++ }
            if (gaugeMiss >= 3) { gaugeProblem = true; go(St.PAUSE, now); return }
            if (now - pressAt > pressMs + 300) { retries++; go(St.COOL, now); stAt = now + 300 }
            return
        }
        if (now > pressAt + pressMs + 120) {
            if (learning) learn()
            // 떼기 직전에 게이지가 움직이던 방향 (이미 멈춰 있어도 알 수 있게)
            for (i in sG.size - 1 downTo 1) { val d = sG[i] - sG[i - 1]; if (abs(d) >= 0.006) { calDir = if (d > 0) 1 else -1; break } }
            calPrev = sG.lastOrNull() ?: -1.0
            go(St.THROW, now)
        }
    }

    /**
     * 학습: 누르고 있던 동안의 게이지 기록에서 첫 최고점을 찾음.
     * 기준선(최고점의 55%)을 올라간 시각과 내려간 시각의 가운데 = 최고점, 둘의 간격으로 주기 계산.
     * 게이지는 누르는 순간 0에서 시작하니, 누르는 시간 = 반 주기.
     */
    private fun learn() {
        if (sG.size < 6) return
        val mx = sG.maxOrNull() ?: return
        if (mx < 0.1) return
        peak = maxOf(peak, mx)
        val lvl = mx * 0.55
        var tUp = -1.0
        for (i in 1 until sG.size) {
            val a = sG[i - 1]; val c = sG[i]
            val dt = (sT[i] - sT[i - 1]).toDouble()
            if (a < lvl && c >= lvl) tUp = sT[i - 1] + dt * (lvl - a) / (c - a)
            if (a >= lvl && c < lvl && tUp > 0) {
                val tDown = sT[i - 1] + dt * (a - lvl) / (a - c)
                val p = (tDown - tUp) / 0.45
                if (p in 300.0..6000.0) {
                    period = p; holdMs = p / 2; changed = true
                    log?.add("LEARN period=${p.toInt()} hold=${holdMs.toInt()}")
                }
                return
            }
        }
    }

    /** 뗀 뒤: 게이지가 멈추면 던지기 성공 → 멈춘 값으로 누르는 시간 보정 */
    private fun afterThrow(now: Long, g: Double?, t: Touch) {
        if (g != null) {
            lastGaugeT = now
            if (calPrev >= 0) {
                val d = g - calPrev
                if (abs(d) < 0.006) calStill++ else { calStill = 0; calDir = if (d > 0) 1 else -1; movingAfter++ }
            }
            calPrev = g
        }
        if (!calDone && g != null && calStill >= 2) {
            calDone = true
            throwMs = now - pressAt
            if (peak > 0) {
                val frac = (g / peak).coerceAtMost(1.0)
                if (frac >= 0.3) {
                    lastPower = frac
                    recentPowers.addLast(frac); while (recentPowers.size > 5) recentPowers.removeFirst()
                    // 올라가는 중에 멈춤 = 너무 일찍 뗌 → 더 길게, 내려가는 중 = 늦게 뗌 → 더 짧게
                    if (!learning && period > 0 && frac < power / 100.0 - 0.01 && calDir != 0) {
                        val d = (power / 100.0 - frac) * period / 2
                        holdMs = (holdMs + if (calDir > 0) d * 0.7 else -d * 0.7).coerceIn(100.0, MAX_MS.toDouble())
                        changed = true
                    }
                    badRun = if (!learning && frac < 0.85) badRun + 1 else 0
                    if (badRun >= 3) { holdMs = -1.0; badRun = 0; changed = true }   // 계속 낮으면 다시 학습
                    log?.add("THROW frac=${"%.2f".format(frac)} dir=$calDir hold=${holdMs.toInt()}")
                }
            }
        }
        if (calDone && now - stAt > 600) { go(St.WAIT, now); return }
        // 뗐는데도 게이지가 계속 움직임 → 던지기가 안 됨 → 다시 누르기
        if (!calDone && movingAfter >= 8) { retries++; startCast(now, t); return }
        // 멈춘 걸 못 봤지만 게이지가 사라짐 → 던진 것으로 봄
        if (!calDone && g == null && now - lastGaugeT > 600) { go(St.WAIT, now); return }
        if (now - stAt > 4000) go(St.WAIT, now)
    }

    // ---------- 낚기 ----------
    private fun slope(t: DoubleArray, y: DoubleArray, from: Int, n: Int): Double {
        var mt = 0.0; var my = 0.0
        for (i in from until n) { mt += t[i]; my += y[i] }
        val k = n - from; mt /= k; my /= k
        var num = 0.0; var den = 0.0
        for (i in from until n) { num += (t[i] - mt) * (y[i] - my); den += (t[i] - mt) * (t[i] - mt) }
        return if (den == 0.0) 0.0 else num / den
    }

    private fun accelFit(t: DoubleArray, y: DoubleArray, n: Int): Double {
        var s0 = 0.0; var s1 = 0.0; var s2 = 0.0; var s3 = 0.0; var s4 = 0.0
        var r0 = 0.0; var r1 = 0.0; var r2 = 0.0
        for (i in 0 until n) {
            val x = t[i]; val x2 = x * x
            s0 += 1; s1 += x; s2 += x2; s3 += x2 * x; s4 += x2 * x2
            r0 += y[i]; r1 += x * y[i]; r2 += x2 * y[i]
        }
        fun det(a: Double, b: Double, c: Double, d: Double, e: Double, f: Double, g: Double, h: Double, i: Double) =
            a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        val D = det(s4, s3, s2, s3, s2, s1, s2, s1, s0)
        if (D == 0.0) return 0.0
        return 2 * det(r2, s3, s2, r1, s2, s1, r0, s1, s0) / D
    }

    /**
     * 작은 바를 물고기 선 가운데로. 지연 뒤 위치를 예측하고(최고 속도 반영),
     * 멈추는 데 필요한 거리까지 계산해서 누를지 뗄지 결정. 가속도는 화면을 보며 학습.
     */
    private fun fight(now: Long, b: BarState, t: Touch) {
        if (hn == 8) { for (i in 0 until 7) { hT[i] = hT[i + 1]; hP[i] = hP[i + 1]; hF[i] = hF[i + 1] }; hn = 7 }
        hT[hn] = now.toDouble(); hP[hn] = b.pillC.toDouble(); hF[hn] = b.fishX.toDouble(); hn++
        if (hn < 3) { if (holding) t.release(); holding = false; cmd = false; return }

        val base = hT[hn - 1]
        val tt = DoubleArray(hn) { hT[it] - base }
        val from = maxOf(0, hn - 5)
        val pv = slope(tt, hP, from, hn)
        val fv = slope(tt, hF, from, hn)

        // 같은 입력이 충분히 이어졌을 때 그 방향의 가속도 학습 (오른쪽·왼쪽 따로)
        if (hn >= 6 && now - cmdAt > latencyMs + 140) {
            val a = abs(accelFit(tt, hP, hn))
            if (a > 1e-5) {
                if (cmd) accR = if (accR < 0) a else accR * 0.8 + a * 0.2
                else accL = if (accL < 0) a else accL * 0.8 + a * 0.2
            }
        }
        val known = if (accR > 0) accR else if (accL > 0) accL else 0.002
        val aR = maxOf(if (accR > 0) accR else known, 0.0003)
        val aL = maxOf(if (accL > 0) accL else known, 0.0003)
        val lat = latencyMs
        vmax = maxOf(vmax * 0.999, abs(pv))
        // 지연시간 동안 지금 입력대로 움직였을 때 위치·속도
        var pillP = b.pillC.toDouble(); var pillV = pv
        val acc = if (cmd) aR else -aL
        if (vmax > 0.05) {
            val vm = vmax * 1.05; val stepT = lat / 8
            repeat(8) { pillV = (pillV + acc * stepT).coerceIn(-vm, vm); pillP += pillV * stepT }
        } else {
            pillP += pv * lat + 0.5 * acc * lat * lat; pillV += acc * lat
        }
        val fishP = b.fishX + fv * lat
        // 치우침 보정: 평균적으로 한쪽에 몰려 있으면 그만큼 목표를 옮김
        // 적분 보정: 물고기가 계속 한쪽에 있으면 그쪽으로 목표를 조금씩 옮김
        errAvg = (errAvg + (b.fishX - b.pillC) * 0.02).coerceIn(-b.pillW / 3.0, b.pillW / 3.0)
        val e = fishP - pillP + errAvg
        val rv = pillV - fv
        // 멈추는 데 필요한 거리: 오른쪽으로 가는 중이면 떼서(왼쪽 힘) 멈추고, 왼쪽이면 눌러서(오른쪽 힘) 멈춤
        val stop = if (rv > 0) rv * rv / (2 * aL) else -rv * rv / (2 * aR)
        val want = e - stop > 0

        if (want != cmd) cmdAt = now
        cmd = want
        if (want) { t.hold(); holding = true }
        else { if (holding) t.release(); holding = false }
    }
}
