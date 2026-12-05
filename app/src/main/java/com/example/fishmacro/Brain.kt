package com.example.fishmacro

import kotlin.math.abs

/** 터치 출력 (앱=접근성 제스처, 테스트=시뮬레이터) */
interface Touch {
    fun tap()
    /** 정해진 시각(ms)에 탭 */
    fun tapAt(at: Long) = tap()
    fun hold()
    fun release()
}

/**
 * 낚시 판단 로직 (안드로이드 의존 없음 → 시뮬레이터로 테스트)
 * 1) 탭 → 게이지 왕복  2) 첫 번째 최고점에 맞춰 탭 → 던지기  3) 바가 나올 때까지 대기
 * 4) 작은 바(누르면 오른쪽, 떼면 왼쪽)를 물고기 선 가운데로  5) 바가 사라지면 반복
 */
class Brain {
    enum class St { IDLE, CHARGE, THROW, WAIT, FIGHT, COOL, PAUSE }

    var power = 100            // 목표 파워 %
    var latencyMs = 80.0       // 탭이 게임에 반영되기까지 + 화면이 늦게 보이는 시간 (자동 보정)
    var autoLatency = true

    var st = St.IDLE; private set
    private var stAt = 0L
    private var seen = 0
    private var lastSeen = 0L
    var holding = false; private set
    var catches = 0; private set
    var retries = 0; private set
    var gaugeProblem = false; private set   // 게이지를 계속 못 찾아 멈춤
    private var gaugeMiss = 0
    private var seenMoving = 0             // 이번 캐스팅에서 움직이는 게이지를 본 횟수

    // ---- 게이지 학습값 (저장됨) ----
    var peak = -1.0            // 최고점 값
    var rise = -1.0            // 기준선(최고점의 55%)을 올라 지난 뒤 최고점까지 시간(ms)
    var period = -1.0          // 왕복 주기(ms)
    var lastPower = -1.0; private set
    val recentPowers = ArrayDeque<Double>()  // 최근 5번 던진 파워
    var changed = false        // 학습값이 바뀌었음 (저장용)

    // 게이지 관찰
    var gv: Double? = null; private set
    var gRate = 0.0; private set          // 게이지 변화 속도(상태창 표시용)
    private var rPrev = -1.0; private var rPrevT = 0L
    private var gPrev = -1.0; private var gPrevT = 0L
    private var gMax = -1.0
    private var tUp = -1.0
    private var gaugeSeenAt = 0L
    private var tapTime = 0L
    // 던진 뒤 확인
    private var calDone = true
    private var calStill = 0
    private var calDir = 0
    private var calPrev = -1.0
    private var moving = 0

    // 바
    var bar: BarState? = null; private set
    private val hT = DoubleArray(8); private val hP = DoubleArray(8); private val hF = DoubleArray(8)
    private var hn = 0
    var accR = -1.0; private set        // 누를 때(오른쪽) 가속도
    var accL = -1.0; private set        // 뗄 때(왼쪽) 가속도
    private var vmax = 0.0
    private var cmd = false; private var cmdAt = 0L
    var errAvg = 0.0; private set          // 물고기가 작은 바 가운데서 평균적으로 얼마나 벗어나 있나 (치우침 보정)

    private var barSeen = 0
    private var gaugeLostAt = 0L
    private var lastAny = 0L
    private var lastGaugeT = 0L
    private var aimPeak = 0.0
    private var firstStillT = 0L; private var lastMoveT = 0L
    private var badRun = 0
    private var lastLat = 80.0
    var lastTapToFreeze = -1L; private set
    var diag: ((String) -> Unit)? = null      // 진단 기록
    var frameDt = 33.0; private set           // 프레임 간격(ms)
    private var lastFrameT = 0L
    private var wPrev = -1.0; private var wMove = 0   // 게이지나 바가 마지막으로 보인 시각

    fun needGauge() = st == St.IDLE || st == St.COOL || st == St.CHARGE || st == St.THROW || st == St.PAUSE
    fun needBar() = st == St.WAIT || st == St.FIGHT

    fun reset(now: Long) { st = St.IDLE; stAt = now; seen = 0; holding = false; lastAny = now; gaugeMiss = 0; gaugeProblem = false }
    /** 자동 설정 중 이미 게이지가 돌고 있을 때: 탭 없이 던지기 단계부터 시작 */
    fun resumeCharge(now: Long) {
        reset(now)
        gMax = -1.0; tUp = -1.0; gPrev = -1.0; gaugeSeenAt = now; tapTime = now; seenMoving = 0
        go(St.CHARGE, now)
    }

    fun forgetGauge() { peak = -1.0; rise = -1.0; period = -1.0; changed = true }

    var log: MutableList<String>? = null   // 테스트용 기록
    private fun go(s: St, now: Long) { if (s == St.WAIT) { wPrev = -1.0; wMove = 0 }; log?.add("$now ${st}->$s r=$retries m=$gaugeMiss"); diag?.invoke("STATE $st->$s"); st = s; stAt = now; seen = 0 }

    private fun startCast(now: Long, t: Touch) {
        t.tap(); tapTime = now
        gMax = -1.0; tUp = -1.0; gPrev = -1.0; gaugeSeenAt = 0; seenMoving = 0; gaugeLostAt = 0
        go(St.CHARGE, now)
    }

    /** 프레임마다 호출 */
    fun step(now: Long, b: BarState?, g: Double?, t: Touch, barChecked: Boolean = true) {
        bar = b; gv = g
        if (lastFrameT > 0 && now > lastFrameT) frameDt = frameDt * 0.9 + (now - lastFrameT) * 0.1
        lastFrameT = now
        if (g != null && rPrev >= 0 && now > rPrevT) gRate = gRate * 0.5 + (g - rPrev) / (now - rPrevT) * 0.5
        if (g == null) gRate = 0.0
        rPrev = g ?: -1.0; rPrevT = now
        if (b == null) hn = 0
        if (g != null || b != null) lastAny = now

        // 게이지도 바도 40초 동안 안 보이면 다시 시작
        if (st != St.FIGHT && st != St.IDLE && st != St.PAUSE && now - lastAny > 40_000) {
            if (holding) { t.release(); holding = false }
            retries++; lastAny = now
            startCast(now, t); return
        }

        // 어느 단계든 바가 2번 연속 보이면 바로 낚기 (던지기 판단이 틀렸어도 놓치지 않게)
        if (st != St.FIGHT && st != St.WAIT && barChecked) {
            barSeen = if (b != null) barSeen + 1 else 0
            if (barSeen >= 2) { barSeen = 0; go(St.FIGHT, now); lastSeen = now; hn = 0; errAvg = 0.0; fight(now, b!!, t); return }
        } else if (barChecked) barSeen = 0

        when (st) {
            St.IDLE, St.COOL -> if (now >= stAt) startCast(now, t)
            // 게이지를 3번 연속 못 찾음 → 더 탭하지 않고 기다림 (게이지가 보이면 다시 시작)
            St.PAUSE -> if (g != null) { gaugeProblem = false; gaugeMiss = 0; go(St.CHARGE, now); tapTime = now; gaugeSeenAt = now }
            St.CHARGE -> charge(now, g, t)
            St.THROW -> afterThrow(now, g)
            St.WAIT -> {
                // 입질 대기 중에 움직이는 게이지가 보이면 아직 안 던진 것 → 던지기 단계로
                if (g != null) {
                    if (wPrev >= 0 && abs(g - wPrev) > 0.02) wMove++
                    wPrev = g
                    if (wMove >= 2) {
                        wMove = 0; wPrev = -1.0
                        gMax = -1.0; tUp = -1.0; gPrev = -1.0; gaugeSeenAt = now; tapTime = now; seenMoving = 0
                        go(St.CHARGE, now); return
                    }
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
    /**
     * 기준선(최고점의 55%)을 올라가는 순간을 보고, 학습한 시간(rise) 뒤에 오는 최고점에 맞춰
     * 지연만큼 일찍 탭을 예약. 처음 한 번은 한 바퀴 지켜보며 rise·주기를 배움.
     */
    private fun charge(now: Long, g: Double?, t: Touch) {
        if (g == null) {
            // 탭했는데 1.5초 동안 게이지가 안 나오면 탭이 무시된 것 → 다시 탭
            if (gaugeSeenAt == 0L && now - tapTime > 1500) {
                gaugeMiss++
                if (gaugeMiss >= 3) { gaugeProblem = true; go(St.PAUSE, now); return }
                retries++; startCast(now, t)
            }
            gPrev = -1.0
            return
        }
        gaugeLostAt = 0
        if (gaugeSeenAt == 0L) gaugeSeenAt = now
        gaugeMiss = 0; gaugeProblem = false
        if (gPrev >= 0 && abs(g - gPrev) > 0.01) seenMoving++
        if (g > gMax) gMax = g
        if (peak < 0 && gMax > 0.2 && g < gMax - 0.08) { peak = gMax; changed = true }
        if (peak > 0 && gMax > peak) { peak = gMax; changed = true }

        if (peak > 0 && gPrev >= 0) {
            val lvl = peak * 0.55
            val dt = (now - gPrevT).toDouble()
            if (gPrev < lvl && g >= lvl) {
                tUp = gPrevT + dt * (lvl - gPrev) / (g - gPrev)
                if (rise > 0 && period > 0) { schedule(now, t); return }
            }
            if (gPrev >= lvl && g < lvl && tUp > 0) {
                // 내려가며 지남 → 올라간 시각과의 가운데가 최고점
                val tDown = gPrevT + dt * (gPrev - lvl) / (gPrev - g)
                val r = (tDown - tUp) / 2
                val p = (tDown - tUp) / 0.45          // 삼각파: 기준선 위에 있는 시간 = 주기의 45%
                if (r in 50.0..3000.0) {
                    rise = if (rise < 0) r else rise * 0.7 + r * 0.3
                    period = if (period < 0) p else period * 0.7 + p * 0.3
                    changed = true
                }
                tUp = -1.0
            }
        }
        gPrev = g; gPrevT = now
    }

    private fun schedule(now: Long, t: Touch) {
        val off = (1 - power / 100.0) * period / 2   // 목표가 100%보다 낮으면 그만큼 일찍
        var aim = tUp + rise                         // 노리는 최고점 시각(화면에 보이는 시각 기준)
        var at = aim - off - latencyMs
        if (at < now) { at += period; aim += period } // 이미 지났으면 다음 최고점
        t.tapAt(at.toLong())
        tapTime = at.toLong(); aimPeak = aim - off
        calDone = false; calStill = 0; calDir = 0; calPrev = -1.0; moving = 0; firstStillT = 0L; lastMoveT = 0L
        diag?.invoke("SCHEDULE now=$now tUp=${tUp.toLong()} rise=${rise.toInt()} period=${period.toInt()} peak=${"%.3f".format(peak)} lat=${latencyMs.toInt()} tapAt=${at.toLong()} aim=${aimPeak.toLong()} frameDt=${frameDt.toInt()}")
        go(St.THROW, now)
    }

    /** 던진 뒤: 게이지가 멈췄는지 확인 → 멈춘 값으로 지연 보정, 안 멈추면 탭이 무시된 것 */
    private fun afterThrow(now: Long, g: Double?) {
        if (g != null && calPrev >= 0) {
            val d = g - calPrev
            if (abs(d) < 0.006) { if (calStill == 0) firstStillT = now; calStill++ }
            else { calStill = 0; calDir = if (d > 0) 1 else -1; lastMoveT = now; if (now > tapTime + latencyMs + 250) moving++ }
        }
        calPrev = g ?: -1.0
        if (!calDone && g != null && calStill >= 2 && calDir != 0 && peak > 0) {
            val frac = (g / peak).coerceAtMost(1.0)
            if (frac < 0.3) { calDone = true; diag?.invoke("RESULT_IGNORED g=$g peak=$peak"); return }   // 말이 안 되는 값(인식 실패)은 기록·보정에서 뺌
            lastPower = frac
            recentPowers.addLast(frac); while (recentPowers.size > 5) recentPowers.removeFirst()
            val target = power / 100.0
            // 게이지가 멈춘 시각 ≈ 마지막으로 움직인 프레임과 처음 멈춘 프레임의 가운데
            val freezeT = if (lastMoveT > 0) (lastMoveT + firstStillT) / 2.0 else firstStillT.toDouble()
            val before = lastLat
            var signed = 0.0
            if (frac < target - 0.01) {
                val err = (target - frac) * period / 2
                // 최고점보다 앞에서 멈췄으면 일렀음 → 지연을 줄임, 뒤에서 멈췄으면 늦었음 → 늘림
                // 방향은 "멈춘 시각"으로 판단하고, 애매하면(한 프레임 이내) 멈추기 전 움직이던 방향으로
                val dt = freezeT - aimPeak
                val late = if (abs(dt) > frameDt) dt > 0 else calDir < 0
                signed = if (late) err else -err
                if (autoLatency) { latencyMs = (latencyMs + signed * 0.6).coerceIn(0.0, 400.0); changed = true }
            }
            // 보정이 엉뚱하게 가면 되돌리기: 3번 연속 85% 미만이면 지연을 처음 값으로
            badRun = if (frac < 0.85) badRun + 1 else 0
            if (badRun >= 3) { latencyMs = 80.0; badRun = 0; changed = true; diag?.invoke("RESET_LATENCY") }
            lastLat = latencyMs
            lastTapToFreeze = (freezeT - tapTime).toLong()
            diag?.invoke("RESULT frac=${"%.3f".format(frac)} g=${"%.3f".format(g)} freezeT=${freezeT.toLong()} aim=${aimPeak.toLong()} dt=${(freezeT - aimPeak).toLong()} dir=$calDir signed=${signed.toInt()} lat ${before.toInt()}->${latencyMs.toInt()} tapToFreeze=$lastTapToFreeze")
            calDone = true
        }
        // 예약 시각이 지나고도 게이지가 계속 움직이면 탭이 무시된 것 → 다음 최고점 다시 노림
        if (!calDone && moving >= 3) {
            retries++; diag?.invoke("TAP_IGNORED now=$now")
            gMax = -1.0; tUp = -1.0; gPrev = -1.0; gaugeSeenAt = now
            go(St.CHARGE, now); tapTime = now
            return
        }
        // 던졌다는 증거: 멈춘 게이지를 봤거나, 움직이던 게이지가 사라짐
        if (g != null) lastGaugeT = now
        if (now - stAt > 1300) {
            if (calDone) go(St.WAIT, now)
            else if (g == null && seenMoving >= 3 && now - lastGaugeT > 600) go(St.WAIT, now)
            else if (g == null && seenMoving < 3) { gaugeMiss++; if (gaugeMiss >= 3) { gaugeProblem = true; go(St.PAUSE, now) } else { retries++; go(St.IDLE, now) } }
        }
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
        errAvg = (errAvg + (b.fishX - b.pillC) * 0.015).coerceIn(-b.pillW / 2.0, b.pillW / 2.0)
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
