package com.example.fishmacro

import kotlin.math.abs

/** 터치 출력 (앱=접근성 제스처, 테스트=시뮬레이터) */
interface Touch {
    /** ms 동안 누르고 떼기 (제스처 하나라 누르는 시간이 정확함) */
    fun press(ms: Long)
    fun hold()
    fun release()
    /** 누름이 끊긴 것 같을 때 새로 누르기 */
    fun reHold() = hold()
    /** 뗌이 안 들어간 것 같을 때 확실히 떼기 */
    fun forceRelease() = release()
    /** 낚싯대 칸 빠르게 2번 탭 (내려놨다 다시 들기 = 이번 물고기 건너뛰기). 안 쓰면(꺼짐·위치 없음) false */
    fun rodToggle() {}
    /** 전설 이상만 낚기를 쓰는지 (켜짐 + 낚싯대 위치 있음) */
    fun rodEnabled(): Boolean = false
    /** 점프 버튼을 ms 동안 누르기. 점프를 안 쓰면(꺼짐·위치 없음) false */
    fun jump(ms: Long): Boolean = false
}

/**
 * 낚시 판단 로직 (안드로이드 의존 없음 → 시뮬레이터로 테스트)
 * 1) 탭 → 게이지 왕복 시작  2) 다시 눌러서 최고점에서 떼기 = 던지기 (탭부터 늦어도 5.5초)
 * 3) 바가 나올 때까지 대기  4) 작은 바(누르면 오른쪽, 떼면 왼쪽)를 물고기 선 가운데로  5) 반복
 */
class Brain {
    enum class St { IDLE, JUMP, CHARGE, THROW, WAIT, FIGHT, COOL, PAUSE }

    var power = 100            // 목표 파워 %
    var latencyMs = 80.0       // 화면이 늦게 보이는 시간 + 터치 반영 시간 (던질 때마다 자동 보정)

    var st = St.IDLE; private set
    private var stAt = 0L
    private var seen = 0
    private var lastSeen = 0L
    var holding = false; private set
    var catches = 0; private set
    // 에픽 이상만 낚기 (에픽·전설은 작은 칸 크기가 같음): 작은 칸 폭 / 큰 칸 폭 비율로 등급 추정 (작은 칸이 작을수록 높은 등급)
    var skipped = 0; private set
    var lastRatio = -1.0; private set       // 이번 물고기의 비율 (패널 표시)
    var lastJudge = ""; private set          // "낚음" / "건너뜀" / "모름"
    /** 학습 멈춤: 켜면 이미 배운 던지기 값(지연·주기·최고점)을 더 바꾸지 않음 (처음 배우는 건 함) */
    var frozen = false
    private val lock get() = frozen && peak > 0 && period > 0
    /** 가운데 맞추기 세기 (앱 설정, 앱 기본 강): 0 약(예전 build-66), 1 중, 2 강. 시뮬 테스트 기본은 약 */
    var centerMode = 0
    var trackW = 0                           // 재 둔 큰 칸 폭 (밤엔 테두리가 안 보여서, 작은 칸이 끝을 가리면 짧게 보여서)
    private val trackSamples = ArrayDeque<Int>()
    /** 범위를 바꾸면 큰 칸 폭을 다시 잼 */
    fun forgetTrack() { trackW = 0; trackSamples.clear() }
    private val ratios = ArrayList<Double>(); private var judged = false; private var ignoreBarUntil = 0L
    var retries = 0; private set
    var gaugeProblem = false; private set   // 게이지를 계속 못 찾아 멈춤
    private var gaugeMiss = 0

    // ---- 던지기 학습값 (저장됨) ----
    var peak = -1.0            // 게이지 최고점 값
    var period = -1.0          // 게이지 왕복 주기(ms)
    var rise = -1.0            // 기준선(최고점의 55%)을 올라 지난 뒤 최고점까지(ms)
    // 파워가 좋았을 때(95% 이상)의 값 → 나빠지면 여기로 되돌림
    var goodLat = -1.0; var goodPeriod = -1.0; var goodRise = -1.0
    var periodN = 0                    // 주기를 잰 횟수 (3번까지 학습, 그 뒤 고정)
    private var devRun = 0; private var devSum = 0.0
    var bestAvg = -1.0; private set    // 최근 5번 평균 파워 중 가장 좋았던 값
    private var reverted = false
    var lastPower = -1.0; private set
    val recentPowers = ArrayDeque<Double>()  // 최근 5번 던진 파워
    var changed = false        // 학습값이 바뀜 (저장용)
    var throwMs = -1L; private set           // 마지막 캐스팅: 탭 ~ 던짐(ms)
    var lastHoldMs = -1L; private set        // 마지막으로 누른 시간(ms)

    val TAP_MS = 60L
    val JUMP_MS = 200L         // 점프 버튼 누르는 시간
    val JUMP_GAP = 50L
    val JUDGE_MS = 500L        // 등급 판단에 쓰는 시간 (낚기 시작 후)
    var legendMax = 0.40       // 물고기 구분: 작은 칸 / 큰 칸 비율이 이 이하면 낚음 (앱 설정, 에픽 40% · 전설 38%)
    /** 낚싯대 내렸다 든 뒤 다시 던지기까지 (모바일: 2번 탭 약 0.27초 + 1초). PC는 키 간격이 달라서 바꿔 씀 */
    var rodWaitMs = 1270L
    /** PC 전용: 던진 뒤 1분 동안은 다시 던지지 않음 (1초 안 된 "낚는 중"은 잘못 본 걸로 치고 다시 기다림) */
    var waitGuard = false
    private var castFished = false   // 이번에 던진 뒤 진짜로 낚았는지
    // ---- PC판에서만 쓰는 선택 (기본값은 모바일 동작 그대로) ----
    /** 단순 던지기: > 0이면 게이지를 안 보고 이 시간만큼 꾹 눌렀다 떼고 입질 대기 (참고 프로그램 방식) */
    var simpleCastMs = 0L
    /** 단순 조종: 물고기가 작은 칸 가운데보다 simpleDead 넘게 오른쪽이면 누르고, 왼쪽이면 뗌 (참고 프로그램 방식) */
    var simpleFight = false
    var simpleDead = 3.0
    /** 모바일 전용: 밖으로 나가면 1/2 지점까지 무조건 누르기·떼기 (앱에서 켬, 기본 꺼짐 = PC·테스트 그대로) */
    var hardRescue = false
    /** 모바일 전용: 던진 파워가 2번 연속 90% 밑이면 자동 학습 초기화 (기본 꺼짐 = PC·테스트 그대로) */
    var autoForget = false
    var autoForgets = 0; private set
    private var lowRun = 0; private var forgetSkip = 0
    private var hardOn = false
    // 꾹 누르기 확인: 새로 누른 때, 그때 작은 칸 위치·속도, 뗐다가 다시 누를 때까지
    private var hardPushAt = 0L; private var hardPillC = 0; private var hardPv = 0.0; private var hardGapUntil = 0L
    var hardRepress = 0; private set
    val MAX_MS = 5500L         // 탭부터 늦어도 이 안에 뗌 (게임 자동 던지기 10초 전에)

    // 게이지 관찰
    var gv: Double? = null; private set
    var gRate = 0.0; private set
    private var rPrev = -1.0; private var rPrevT = 0L
    private var tapAt = 0L
    private var gPrev = -1.0; private var gPrevT = 0L; private var tUp = -1.0
    private var aimPeak = 0.0; private var releaseAt = 0L
    private var firstStillT = 0L; private var lastMoveT = 0L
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
    private var prevPv = 0.0; private var prevPvT = 0L
    private var wrongRun = 0
    private var outsideSince = 0L; private var rescue = 0   // 1=오른쪽으로 꾹 누르는 중, -1=왼쪽으로 떼는 중
    private var minPillL = Int.MAX_VALUE; private var maxPillR = Int.MIN_VALUE
    var fixes = 0; private set            // 화면을 보고 누름/뗌을 다시 보낸 횟수
    var centerErr = 0.0; private set      // 가운데 오차(상태창 표시): 0=정가운데, 1=끝

    private var barSeen = 0
    private var lastAny = 0L
    private var lastGaugeT = 0L
    var frameDt = 33.0; private set
    private var lastFrameT = 0L
    private var wPrev = -1.0; private var wMove = 0

    fun needGauge() = simpleCastMs == 0L && (st == St.IDLE || st == St.COOL || st == St.CHARGE || st == St.THROW || st == St.PAUSE)
    fun needBar() = st == St.WAIT || st == St.FIGHT

    /** 처음 상태로 (정지·시작 때): 학습값·범위는 유지 */
    fun reset(now: Long) {
        st = St.IDLE; stAt = now; seen = 0; holding = false; lastAny = now; gaugeMiss = 0; gaugeProblem = false
        cmd = false; rescue = 0; outsideSince = 0; hn = 0; barSeen = 0; wrongRun = 0; lastFrameT = 0; hardOn = false; hardGapUntil = 0L
    }
    /** 학습 초기화: 지연·게이지 주기·좋았던 값 전부 처음으로 */
    fun forgetAll() {
        forgetGauge(); latencyMs = 80.0; goodLat = -1.0; goodPeriod = -1.0; goodRise = -1.0
        recentPowers.clear(); badRun = 0; reverted = false; devRun = 0
    }
    fun forgetGauge() { peak = -1.0; period = -1.0; rise = -1.0; periodN = 0; bestAvg = -1.0; changed = true }

    var log: MutableList<String>? = null   // 테스트용 기록
    private fun go(s: St, now: Long) {
        if (s == St.WAIT) { wPrev = -1.0; wMove = 0 }
        log?.add("$now ${st}->$s r=$retries")
        st = s; stAt = now; seen = 0
    }

    /** 탭해서 게이지 띄우기 */
    /** 던지기 시작: 점프를 쓰면 먼저 점프 버튼 0.2초 → 떼고 조금 뒤에 차징 탭 */
    private fun startCast(now: Long, t: Touch) {
        if (t.jump(JUMP_MS)) { go(St.JUMP, now); return }
        chargeTap(now, t)
    }

    private fun chargeTap(now: Long, t: Touch) {
        castFished = false
        if (simpleCastMs > 0) {   // 단순 던지기: 꾹 눌렀다 떼고 바로 입질 대기
            t.press(simpleCastMs); tapAt = now; throwMs = simpleCastMs
            go(St.WAIT, now); return
        }
        t.press(TAP_MS); tapAt = now
        gaugeSeenAt = 0; gMax = -1.0; sT.clear(); sG.clear(); gPrev = -1.0; tUp = -1.0
        calDone = false; calStill = 0; calDir = 0; calPrev = -1.0; movingAfter = 0; missCounted = false
        go(St.CHARGE, now)
    }

    private fun enterFight(now: Long, b: BarState, t: Touch) {
        go(St.FIGHT, now); lastSeen = now; hn = 0; errAvg = 0.0; minPillL = Int.MAX_VALUE; maxPillR = Int.MIN_VALUE; rescue = 0; outsideSince = 0; hardOn = false; hardGapUntil = 0L
        ratios.clear(); judged = false; lastRatio = -1.0; lastJudge = ""
        if (judge(now, b, t)) return
        fight(now, b, t)
    }

    /**
     * 전설 이상만 낚기: 낚기 시작 후 0.5초 동안 비율을 모아 중앙값으로 판단.
     * 비율이 legendMax보다 크면(작은 칸이 큼 = 낮은 등급) 낚싯대 칸 2번 탭으로 건너뛰고 다시 던짐.
     * 건너뛰었으면 true
     */
    private fun judge(now: Long, b: BarState, t: Touch): Boolean {
        if (b.trackW > 0) {
            // 최근 큰 칸 폭 중 위쪽 값(90%)을 씀: 작은 칸이 끝을 가려 짧게 잡힌 값은 무시
            trackSamples.addLast(b.trackW); while (trackSamples.size > 60) trackSamples.removeFirst()
            // 큰 칸 길이는 범위를 바꾸기 전엔 그대로 → 지금까지 잰 값 중 가장 긴 쪽 (한 번 튀는 값은 무시: 두 번째로 긴 값)
            val sorted = trackSamples.sorted()
            val cand = if (sorted.size >= 2) sorted[sorted.size - 2] else sorted.last()
            trackW = maxOf(trackW, cand)
        }
        if (judged) return false
        if (Detector.uMode) { judged = true; lastJudge = "U버전"; return false }   // U버전: 물고기 구분 안 함 (크기 기준 모름)
        val tw = trackW
        val pw = if (b.judgeW != 0) b.judgeW else b.pillW
        if (tw > 0 && pw > 0) ratios.add(pw.toDouble() / tw)
        if (now - stAt < JUDGE_MS || ratios.size < 3) {
            if (now - stAt > JUDGE_MS * 4) { judged = true; lastJudge = "모름" }   // 큰 칸 폭을 모르면 그냥 낚음
            return false
        }
        judged = true
        lastRatio = ratios.sorted()[ratios.size / 2]
        if (lastRatio <= legendMax) { lastJudge = "낚음"; return false }
        if (!t.rodEnabled()) { lastJudge = "낚음"; return false }   // 기능 꺼짐·위치 없음 → 그냥 낚음
        if (holding) { t.release(); holding = false }
        t.rodToggle()
        lastJudge = "건너뜀"; skipped++
        // 사라지는 바를 다시 보고 또 건너뛰지 않게 (PC: 다시 던질 때까지 남은 바 무시)
        ignoreBarUntil = if (waitGuard) now + rodWaitMs + 1000 else now + 1500
        castFished = true                          // 버린 경우엔 1분 기다리기 안 씀
        go(St.COOL, now); stAt = now + rodWaitMs
        return true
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

        // 입질이 1분 동안 안 오거나, 게이지도 바도 1분 동안 안 보이면 다시 던지기
        // 던지는 중(게이지 보는 중·던짐)이 탭한 뒤 1분을 넘어도 다시 (던지는 중↔던짐을 계속 오가며 멈춘 경우)
        if (((st == St.CHARGE || st == St.THROW) && now - tapAt > 60_000) ||
            (st == St.WAIT && now - stAt > 60_000) ||
            (st != St.FIGHT && st != St.IDLE && st != St.PAUSE && st != St.CHARGE && now - lastAny > 60_000)) {
            if (holding) { t.release(); holding = false }
            retries++; lastAny = now
            startCast(now, t); return
        }

        // 어느 단계든 바가 2번 연속 보이면 바로 낚기
        if (st != St.FIGHT && st != St.WAIT && barChecked) {
            barSeen = if (b != null && now >= ignoreBarUntil) barSeen + 1 else 0
            if (barSeen >= 2) { barSeen = 0; enterFight(now, b!!, t); return }
        } else if (barChecked) barSeen = 0

        when (st) {
            St.IDLE, St.COOL -> if (now >= stAt) startCast(now, t)
            St.JUMP -> if (now - stAt >= JUMP_MS + JUMP_GAP) chargeTap(now, t)
            // 게이지를 못 찾아 멈춤: 게이지가 보이면 다시 시작, 안 보여도 5초마다 한 번씩 다시 시도 (영원히 멈추지 않게)
            St.PAUSE -> if (g != null || now - stAt > 5000) { gaugeMiss = 2; go(St.COOL, now); stAt = now + 300 }
            St.CHARGE -> charge(now, g, t)
            St.THROW -> afterThrow(now, g, t)
            St.WAIT -> {
                // 입질 대기 중에 움직이는 게이지가 보이면 던지기가 안 된 것 → 다시 누르기
                if (g != null && simpleCastMs == 0L && !waitGuard) {
                    if (wPrev >= 0 && abs(g - wPrev) > 0.02) wMove++
                    wPrev = g
                    if (wMove >= 3) {   // 게이지는 이미 떠 있으니 탭 없이 최고점만 다시 노림
                        retries++; tapAt = now; gaugeSeenAt = now; gMax = -1.0; sT.clear(); sG.clear(); gPrev = -1.0; tUp = -1.0
                        go(St.CHARGE, now); return
                    }
                }
                seen = if (b != null) seen + 1 else 0
                if (seen >= 2 && now >= ignoreBarUntil) enterFight(now, b!!, t)
            }
            St.FIGHT -> {
                if (b != null) {
                    lastSeen = now
                    if (judge(now, b, t)) return
                    fight(now, b, t)
                }
                else if (now - lastSeen > 2500) {   // 이펙트로 잠깐 가려져도 바로 끝내지 않음
                    if (holding) { t.release(); holding = false }
                    if (waitGuard && !castFished && lastSeen - stAt < 1000 && now - tapAt < 60_000) {
                        val cast = tapAt; go(St.WAIT, now); stAt = cast; return
                    }
                    catches++
                    castFished = true
                    go(St.COOL, now); stAt = now + 1500
                }
            }
        }
    }

    // ---------- 던지기 ----------
    /**
     * 탭 뒤 게이지를 보면서 다음 최고점 시각을 계산하고, "지금 눌러서 그때 떼기"를 제스처 하나로 보냄.
     * 기준선(최고점의 55%)을 올라간 시각·내려간 시각 → 최고점 시각과 주기를 앎.
     */
    private fun charge(now: Long, g: Double?, t: Touch) {
        if (g == null) {
            gPrev = -1.0
            if (gaugeSeenAt == 0L && now - tapAt > 1500) {
                // 1.5초 동안 게이지가 안 나옴 → 탭이 안 들어갔거나 게이지 범위가 틀림 (캐스팅마다 한 번만 셈)
                if (!missCounted) { missCounted = true; gaugeMiss++ }
                if (gaugeMiss >= 3) { gaugeProblem = true; go(St.PAUSE, now); return }
                retries++; go(St.COOL, now); stAt = now + 300
            }
            return
        }
        if (gaugeSeenAt == 0L) gaugeSeenAt = now
        gaugeMiss = 0; gaugeProblem = false
        if (g > gMax) gMax = g
        if (peak < 0 && gMax > 0.2 && g < gMax - 0.08) { peak = gMax; changed = true }
        if (peak > 0 && gMax > peak && !lock) { peak = gMax; changed = true }
        sT.add(now); sG.add(g)

        if (peak > 0 && gPrev >= 0) {
            val lvl = peak * 0.55
            val dt = (now - gPrevT).toDouble()
            if (gPrev < lvl && g >= lvl) {
                tUp = gPrevT + dt * (lvl - gPrev) / (g - gPrev)
                if (rise > 0 && period > 0) { schedule(now, tUp + rise, t); gPrev = g; gPrevT = now; return }
            }
            if (gPrev >= lvl && g < lvl && tUp > 0) {
                val tDown = gPrevT + dt * (gPrev - lvl) / (gPrev - g)
                val r = (tDown - tUp) / 2
                val p = (tDown - tUp) / 0.45          // 삼각파: 기준선 위에 있는 시간 = 주기의 45%
                // 이미 배운 주기와 15% 넘게 다르면 잘못 잰 것 → 버림
                val ok = r in 50.0..3000.0 && (period < 0 || abs(p - period) / period <= 0.15)
                if (ok) {
                    if (periodN < 3 && !lock) {
                        // 처음 3번은 학습
                        rise = if (rise < 0) r else rise * 0.7 + r * 0.3
                        period = if (period < 0) p else period * 0.7 + p * 0.3
                        periodN++; changed = true
                    } else if (lock) {
                        // 학습 멈춤: 주기 고정
                    } else if (abs(p - period) / period > 0.03) {
                        // 학습 뒤에는 고정: 3번 연속 같은 쪽으로 3% 넘게 다를 때만 바꿈
                        val sgn = if (p > period) 1 else -1
                        devRun = if (devRun * sgn > 0) devRun + sgn else sgn
                        devSum = if (abs(devRun) == 1) p else devSum + p
                        if (abs(devRun) >= 3) { period = devSum / 3; rise = period * 0.45 / 2; devRun = 0; changed = true }
                    } else devRun = 0
                    // 방금 지난 최고점 + 주기 = 다음 최고점
                    schedule(now, (tUp + tDown) / 2 + period, t); gPrev = g; gPrevT = now; return
                }
                tUp = -1.0
            }
        }
        gPrev = g; gPrevT = now

        // 늦어도 5.5초 안에 던지기 (게임 자동 던지기 10초 전에)
        if (now - tapAt > MAX_MS - 800) { press(now, now + 300.0, t); go(St.THROW, now) }
    }

    /** 최고점 시각(화면 기준)에 손이 떨어지게 지금 눌러서 그때 떼기 */
    private fun schedule(now: Long, peakT: Double, t: Touch) {
        var aim = peakT
        while (aim - latencyMs - now < 100) aim += period          // 너무 짧으면 다음 최고점
        if (aim - latencyMs - tapAt > MAX_MS) aim = tapAt + MAX_MS + latencyMs   // 5.5초 넘기지 않기
        press(now, aim, t)
        go(St.THROW, now)
    }

    private fun press(now: Long, aim: Double, t: Touch) {
        val hold = (aim - latencyMs - now).toLong().coerceAtLeast(60)
        t.press(hold)
        lastHoldMs = hold; aimPeak = aim; releaseAt = now + hold
        calDone = false; calStill = 0; calPrev = sG.lastOrNull() ?: -1.0; movingAfter = 0; firstStillT = 0; lastMoveT = 0
        calDir = 0
        for (i in sG.size - 1 downTo 1) { val d = sG[i] - sG[i - 1]; if (abs(d) >= 0.006) { calDir = if (d > 0) 1 else -1; break } }
    }

    /** 뗀 뒤: 게이지가 멈추면 던지기 성공 → 멈춘 값·시각으로 지연 보정 */
    private fun afterThrow(now: Long, g: Double?, t: Touch) {
        if (g != null) {
            lastGaugeT = now
            if (calPrev >= 0) {
                val d = g - calPrev
                if (abs(d) < 0.006) { if (calStill == 0) firstStillT = now; calStill++ }
                else { calStill = 0; calDir = if (d > 0) 1 else -1; lastMoveT = now; if (now > releaseAt + latencyMs + 250) movingAfter++ }
            }
            calPrev = g
        }
        if (!calDone && g != null && calStill >= 2 && now > releaseAt) {
            calDone = true
            throwMs = now - tapAt
            if (peak > 0) {
                val frac = (g / peak).coerceAtMost(1.0)
                if (frac >= 0.3) {
                    lastPower = frac
                    recentPowers.addLast(frac); while (recentPowers.size > 5) recentPowers.removeFirst()
                    if (recentPowers.size >= 5) bestAvg = maxOf(bestAvg, recentPowers.average())
                    val target = power / 100.0
                    if (!lock && period > 0 && frac < target - 0.01) {
                        // 멈춘 시각이 노린 최고점보다 뒤면 늦게 뗀 것 → 지연을 늘려 더 일찍, 앞이면 줄임
                        val freezeT = if (lastMoveT > 0) (lastMoveT + firstStillT) / 2.0 else firstStillT.toDouble()
                        val err = (target - frac) * period / 2
                        val dtF = freezeT - aimPeak
                        // 화면이 느리면(프레임 간격이 길면) 멈춘 시각이 부정확하니 더 확실할 때만, 더 조금씩 보정
                        val sure = maxOf(40.0, frameDt * 0.75)
                        val late = if (abs(dtF) > sure) dtF > 0 else calDir < 0
                        // 최근 평균이 가장 좋았을 때보다 5% 넘게 떨어졌으면 더 크게 따라감 (폰이 느려지는 경우)
                        val dropping = recentPowers.size >= 5 && bestAvg > 0 && recentPowers.average() < bestAvg - 0.05
                        val gain = (if (frameDt > 80) 0.35 else 0.6) * (if (dropping) 1.5 else 1.0)
                        val cap = if (dropping) 60.0 else 30.0
                        val step = ((if (late) err else -err) * gain).coerceIn(-cap, cap)
                        latencyMs = (latencyMs + step).coerceIn(0.0, 400.0)
                        changed = true
                    }
                    if (!lock && frac >= 0.95) {   // 좋았을 때 값 기억
                        goodLat = latencyMs; goodPeriod = period; goodRise = rise; reverted = false; changed = true
                    }
                    badRun = if (frac < 0.85 && !lock) badRun + 1 else 0
                    val farDrop = recentPowers.size >= 5 && bestAvg > 0 && recentPowers.average() < bestAvg - 0.08
                    if (farDrop && !lock && !reverted && goodLat >= 0) { badRun = 3; recentPowers.clear() }
                    if (badRun >= 3) {
                        badRun = 0; changed = true
                        if (goodLat >= 0 && goodPeriod > 0 && !reverted) {
                            // 좋았을 때 값으로 되돌림
                            latencyMs = goodLat; period = goodPeriod; rise = goodRise; reverted = true
                            log?.add("REVERT lat=${latencyMs.toInt()} period=${period.toInt()}")
                        } else {
                            // 되돌려도 안 되면 주기·지연을 처음부터 다시 학습
                            period = -1.0; rise = -1.0; latencyMs = if (goodLat >= 0) goodLat else 80.0; reverted = false
                            log?.add("RELEARN")
                        }
                    }
                    log?.add("THROW frac=${"%.2f".format(frac)} lat=${latencyMs.toInt()}")
                    // 모바일 전용 자동 학습 초기화: 2번 연속 90% 밑이면 (초기화 직후 2번은 안 셈, 학습 멈춤이면 안 함)
                    if (autoForget && !frozen) {
                        if (forgetSkip > 0) forgetSkip--
                        else {
                            lowRun = if (frac < 0.9) lowRun + 1 else 0
                            if (lowRun >= 2) { lowRun = 0; forgetAll(); autoForgets++; forgetSkip = 2; changed = true; log?.add("AUTO FORGET") }
                        }
                    }
                }
            }
        }
        if (calDone && now - stAt > 600) { go(St.WAIT, now); return }
        // 뗄 시각이 지났는데 게이지가 계속 움직임 → 누름이 안 들어감 → 다시 최고점 노리기
        if (!calDone && movingAfter >= 3) {
            retries++; gPrev = -1.0; tUp = -1.0
            if (now - tapAt < MAX_MS - 1500) { go(St.CHARGE, now); return }
            press(now, now + 300.0, t); return
        }
        // 멈춘 걸 못 봤지만 게이지가 사라짐 → 던진 것으로 봄
        if (!calDone && g == null && now > releaseAt + 300 && now - lastGaugeT > 600) { go(St.WAIT, now); return }
        if (now - stAt > 6000) go(St.WAIT, now)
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
        if (simpleFight) {   // 단순 조종 (참고 프로그램 방식)
            val diff = b.fishX - b.pillC
            if (diff > simpleDead && !holding) { t.hold(); holding = true }
            else if (diff < -simpleDead && holding) { t.release(); holding = false }
            else if (holding) t.hold()
            return
        }
        if (hn == 8) { for (i in 0 until 7) { hT[i] = hT[i + 1]; hP[i] = hP[i + 1]; hF[i] = hF[i + 1] }; hn = 7 }
        hT[hn] = now.toDouble(); hP[hn] = b.pillC.toDouble(); hF[hn] = b.fishX.toDouble(); hn++
        if (b.pillW > 0) centerErr = centerErr * 0.95 + abs(b.fishX - b.pillC) / (b.pillW / 2.0) * 0.05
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
        if (b.pillL < minPillL) minPillL = b.pillL
        if (b.pillR > maxPillR) maxPillR = b.pillR
        val atLeft = b.pillL <= minPillL + 3; val atRight = b.pillR >= maxPillR - 3
        // 쏠림 보정: "약"에서만 (중·강은 목표를 정확히 1/2 지점에)
        errAvg = if (centerMode == 0) (errAvg + (b.fishX - b.pillC) * 0.005).coerceIn(-b.pillW / 3.0, b.pillW / 3.0) else 0.0
        val e = fishP - pillP + errAvg
        val rv = pillV - fv
        // 멈추는 데 필요한 거리: 오른쪽으로 가는 중이면 떼서(왼쪽 힘) 멈추고, 왼쪽이면 눌러서(오른쪽 힘) 멈춤
        val stop = if (rv > 0) rv * rv / (2 * aL) else -rv * rv / (2 * aR)
        val want = e - stop > 0

        // 화면으로 누름 확인용: 작은 바 가속, 왼쪽·오른쪽 끝 (벽에 붙어 멈춘 건 정상)
        val pAcc = if (prevPvT > 0 && now > prevPvT) (pv - prevPv) / (now - prevPvT) else 0.0
        prevPv = pv; prevPvT = now
        val settled = now - cmdAt > latencyMs + 150
        // 누르는 중인데 오른쪽으로 안 가고 오른쪽으로 가속도 안 함 (오른쪽 벽 아님) → 누름이 끊김
        val holdBroken = cmd && pv <= 0.005 && pAcc < aR * 0.3 && !atRight
        // 뗀 상태인데 왼쪽으로 안 가고 왼쪽으로 가속도 안 함 (왼쪽 벽 아님) → 뗌이 안 들어감
        val releaseBroken = !cmd && pv >= -0.005 && pAcc > -aL * 0.3 && !atLeft

        // 물고기(점)가 작은 바 밖으로 나가거나, 안에 있어도 가운데(1/2 지점)에서 폭의 1/6보다 멀어지면 바로:
        //  오른쪽 → 계속 꾹 누르기, 왼쪽 → 계속 떼기. 1/2 지점에 가까워지면(폭의 1/20) 평소 조종으로.
        //  지나치지 않게, 화면 지연과 멈추는 거리만큼 미리 끝냄 (rel = 예측한 물고기 - 예측한 가운데 - 멈추는 거리)
        val outside = b.fishX > b.pillR || b.fishX < b.pillL
        val far = abs(b.fishX - b.pillC) > b.pillW / (when (centerMode) { 0 -> 4.0; 1 -> 6.0; else -> 10.0 })
        // 데려오기 끝: 예측한 멈추는 거리를 약은 전부, 중·강은 절반만 빼서 더 가운데 가까이까지
        val rel = fishP - pillP - stop * (if (centerMode == 0) 1.0 else 0.5)
        if (outside) { if (outsideSince == 0L) outsideSince = now } else outsideSince = 0L
        // 모바일 전용(hardRescue): 물고기가 작은 칸 밖으로 나가면 다른 조종을 모두 멈추고
        //  오른쪽 → 1/2 지점에 올 때까지 계속 꾹 누르기, 왼쪽 → 1/2 지점에 올 때까지 계속 떼기 (예측으로 미리 멈추지 않음)
        if (hardRescue && outside && !hardOn) {
            hardOn = true; rescue = if (b.fishX > b.pillC) 1 else -1; wrongRun = 0
            // 오른쪽 밖: 전에 누르던 게 끊겼어도 상관없이 새로 꾹 누름
            if (rescue > 0) { t.reHold(); holding = true; cmd = true; cmdAt = now; hardPushAt = now; hardPillC = b.pillC; hardPv = pv; hardGapUntil = 0L }
        }
        if (hardOn) {
            val act = b.fishX - b.pillC
            if (if (rescue > 0) act <= 0 else act >= 0) { hardOn = false; rescue = 0; hardGapUntil = 0L }
            else {
                val push = rescue > 0
                if (push && hardGapUntil > 0L) {
                    // 뗀 상태 → 0.1초 안에 다시 꾹
                    if (now >= hardGapUntil) { hardGapUntil = 0L; t.reHold(); holding = true; cmd = true; cmdAt = now; hardPushAt = now; hardPillC = b.pillC; hardPv = pv }
                    return
                }
                if (push) {
                    if (!holding || !cmd) { cmdAt = now; hardPushAt = now; hardPillC = b.pillC; hardPv = pv }
                    cmd = true; t.hold(); holding = true
                    // 오른쪽으로 움직였거나 오른쪽으로 빨라지는 중이면 정상 → 확인 시작점을 지금으로
                    val moved = b.pillC - hardPillC >= maxOf(2, b.pillW / 40) || pv - hardPv > aR * 100
                    if (moved || atRight) { hardPushAt = now; hardPillC = b.pillC; hardPv = pv }
                    else if (now - hardPushAt >= 200) {
                        // 0.2초 동안 안 움직임 → 떼고(0.05초 뒤) 다시 꾹
                        t.forceRelease(); holding = false; hardRepress++
                        hardGapUntil = now + 50
                        return
                    }
                }
                else { if (holding) t.release(); holding = false; if (cmd) cmdAt = now; cmd = false }
                return
            }
        }
        if (rescue == 0 && (outside || far)) rescue = if (b.fishX > b.pillC) 1 else -1
        if (rescue != 0) {
            val q = b.pillW / (if (centerMode == 0) 10.0 else 20.0)
            val act = b.fishX - b.pillC
            // 강: 실제로 가운데(±q)에 올 때까지, 다만 반대쪽으로 지나칠 것 같으면(예측) 멈춤
            val reached = if (centerMode == 2) { if (rescue > 0) act <= q || rel <= -q else act >= -q || rel >= q }
                          else { if (rescue > 0) rel <= q else rel >= -q }
            if (reached) rescue = 0
            else {
                val push = rescue > 0
                if (push != cmd) {
                    cmdAt = now; cmd = push; wrongRun = 0
                    if (push) { t.hold(); holding = true } else { if (holding) t.release(); holding = false }
                } else {
                    if (push) t.hold()   // 계속 누르고 있기 (이미 누르고 있으면 그대로)
                    // 누름/뗌이 끊긴 게 확실할 때만 다시 보내기
                    wrongRun = if (settled && ((push && holdBroken) || (!push && releaseBroken))) wrongRun + 1 else 0
                    if (wrongRun >= 3) { wrongRun = 0; fixes++; cmdAt = now; if (push) t.reHold() else t.forceRelease() }
                }
                return
            }
        }

        val wrong = settled && want == cmd && (holdBroken || releaseBroken)
        wrongRun = if (wrong) wrongRun + 1 else 0
        if (wrongRun >= 3) {
            wrongRun = 0; fixes++; cmdAt = now
            if (cmd) t.reHold() else t.forceRelease()
            log?.add("FIX ${if (cmd) "rehold" else "release"} at $now")
            return
        }

        if (want != cmd) cmdAt = now
        cmd = want
        if (want) { t.hold(); holding = true }
        else { if (holding) t.release(); holding = false }
    }
}
