package com.example.fishmacro

import kotlin.math.abs
import kotlin.random.Random

/**
 * King Legacy 낚시를 흉내 낸 시뮬레이터 (스크린샷 색·모양 기준)
 * 탭 → 게이지 왕복 → 탭(던지기, 그 순간 게이지 = 파워) → 랜덤 대기 → 낚시 바
 * 누르면 흰 막대 오른쪽, 떼면 왼쪽. 물고기 선이 막대 안이면 진행도↑, 밖이면↓. 100% = 잡힘
 */
class FakeGame(seed: Int, val dropRate: Double = 0.0) : Touch {
    val rnd = Random(seed)

    // ---- 화면 크기 (매번 다르게) ----
    val barW = rnd.nextInt(500, 900)           // 바 범위 폭
    val barH = rnd.nextInt(70, 120)            // 바 범위 높이
    private val trackH = rnd.nextInt(28, 44)   // 바 두께
    private val ml = rnd.nextInt(5, 30)        // 범위 여백
    private val L = barW - ml * 2              // 바 길이
    private val cy = barH / 2 + rnd.nextInt(-4, 5)
    val gW = rnd.nextInt(26, 50)               // 게이지 범위
    val gH = rnd.nextInt(180, 320)
    private val gm = rnd.nextInt(0, 5)         // 게이지 범위 여백
    private val period = rnd.nextDouble(1.0, 1.6) * 1000  // 게이지 왕복(ms)
    private val noise = rnd.nextInt(0, 8)
    val inputLag = rnd.nextLong(40, 110)       // 터치 반영 지연(ms)
    val accF = rnd.nextDouble(1.8, 3.0)   // 영상 측정 ≈2        // 흰 막대 가속도 (바 길이 배수/s²)
    val accLF = accF * rnd.nextDouble(1.0, 2.0)   // 뗄 때(왼쪽) 힘이 더 셀 수 있음
    val vmaxF = rnd.nextDouble(0.6, 0.95)       // 흰 막대 최고 속도

    // ---- 게임 상태 ----
    enum class P { READY, CHARGE, FROZEN, CAST, FIGHT, END }
    var phase = P.READY; private set
    private var phaseAt = 0L
    private var gStart = 0L
    private var biteAt = 0L
    private var pillX = 0.0; private var pillV = 0.0
    private var pw = 0.0
    private var fishX = 0.0; private var fishT = 0.0; private var fishSpd = 0.0; private var fishNext = 0L
    private var progress = 0.0
    private var held = false
    private var frozenG = 0.0
    private var endMs = 1000L
    private var fightAt = 0L

    val log = mutableListOf<String>()
    var caught = 0; var lost = 0
    var biasSum = 0.0; var biasN = 0
    fun debugInfo() = "fish=${fishX.toInt()} pill=${pillX.toInt()}..${(pillX + pw).toInt()} L=$L ml=$ml cy=$cy trackH=$trackH prog=${"%.2f".format(progress)} vel=${pillVel.toInt()}"
    val bias get() = if (biasN == 0) 0.0 else biasSum / biasN
    var centerSum = 0.0
    /** 가운데 오차: 물고기가 작은 바 가운데서 평균 얼마나 떨어져 있나 (0=정가운데, 1=끝) */
    val centerErr get() = if (biasN == 0) 0.0 else centerSum / biasN
    val powers = mutableListOf<Double>()
    var now = 0L; private set
    private var pillVel = 0.0

    // 터치 입력은 지연 후 반영
    private val queue = ArrayDeque<Pair<Long, Int>>() // 1=누름 2=뗌
    private fun add(at: Long, e: Int) {
        var i = queue.size
        while (i > 0 && queue[i - 1].first > at) i--
        queue.add(i, at to e)
    }
    /** ms 동안 누르고 떼기: 누름·뗌 모두 같은 지연 뒤 반영 (가끔 통째로 무시됨) */
    override fun press(ms: Long) {
        if (rnd.nextDouble() < 0.1) { ignored++; return }
        add(now + inputLag, 1); add(now + inputLag + ms, 2)
    }
    // 실제 앱처럼: 이미 누르고 있다고 생각하면 다시 누르지 않음
    var appHold = false; private set
    override fun hold() { if (!appHold) { appHold = true; add(now + inputLag, 1) } }
    override fun release() { appHold = false; add(now + inputLag, 2) }
    override fun reHold() { appHold = true; add(now + inputLag, 1) }
    /** 점프: 게임 쪽 누를 곳과 다른 버튼이라 낚시에는 영향 없음 (횟수만 셈) */
    var pattern = false
    var jumpOn = false; var jumps = 0
    // 전설 이상만 낚기 시험용: 작은 칸 폭 범위(큰 칸 대비), 낚싯대 2번 탭 → 이번 물고기 놓아줌
    var pwMin = 0.14; var pwMax = 0.35
    var rodOn = false; var skips = 0; var wrongSkips = 0; var wrongCatches = 0
    override fun rodEnabled() = rodOn
    override fun rodToggle() {
        val r = pw / L
        if (phase == P.FIGHT) { skips++; if (r < 0.33) wrongSkips++; phase = P.END; phaseAt = now; endMs = 300 }
    }
    override fun jump(ms: Long): Boolean { if (!jumpOn) return false; jumps++; return true }
    override fun forceRelease() { appHold = false; add(now + inputLag, 2) }
    var drops = 0   // 시스템이 누름을 몰래 끊은 횟수
    var autoThrows = 0

    var ignored = 0
    val castTimes = mutableListOf<Long>()   // 누르기 시작 → 던지기까지(ms)
    val periodMs get() = period

    fun gauge(t: Long): Double {           // 0→1→0 삼각파
        val p = ((t - gStart) % period.toLong()) / period
        return if (p < 0.5) p * 2 else 2 - p * 2
    }

    private var tapDone = false; private var armed = false
    /** PC 시험용 마우스 (실제 윈도우 화면 시험): 누르기·떼기 */
    fun pcDown() = add(now + inputLag, 3)
    fun pcUp() = add(now + inputLag, 2)
    /** 누름: 대기 중이면 게이지 시작(탭), 게이지 중이고 탭을 뗀 뒤면 던질 준비 */
    private fun onDown() {
        held = true
        if (phase == P.READY) { phase = P.CHARGE; gStart = now; phaseAt = now; tapDone = false; armed = false; log.add("$now tap→charge") }
        else if (phase == P.CHARGE && tapDone) armed = true
    }
    /** 뗌: 처음 탭을 뗀 건 그냥 넘어가고, 다시 누른 걸 떼면 그 순간 게이지 값으로 던지기 */
    private fun onUp() {
        held = false
        if (phase == P.CHARGE) { if (!tapDone) tapDone = true else if (armed) throwNow() }
    }
    private fun throwNow() {
        frozenG = gauge(now); powers.add(frozenG); castTimes.add(now - gStart)
        log.add("$now throw ${"%.2f".format(frozenG)}")
        phase = P.FROZEN; phaseAt = now
        biteAt = now + rnd.nextLong(2000, 15000)
    }

    /** 시간 진행 */
    fun advance(dt: Long) {
        val end = now + dt
        while (now < end) {
            now += 4
            while (queue.isNotEmpty() && queue.first().first <= now) {
                when (queue.removeFirst().second) {
                    1 -> onDown(); 2 -> onUp()
                    3 -> if (phase == P.READY) { onDown(); onUp(); onDown() } else onDown()   // PC: 탭 없이 꾹 = 바로 차징
                }
            }
            physics(4.0 / 1000)
        }
    }

    private fun physics(dt: Double) {
        when (phase) {
            P.CHARGE -> if (now - gStart >= 10_000) { autoThrows++; throwNow() }   // 10초가 되면 게임이 자동으로 던짐
            P.FROZEN -> if (now - phaseAt > 1000) phase = P.CAST   // 던진 뒤 게이지가 1초 멈춰 보임
            P.CAST -> if (now >= biteAt) {
                phase = P.FIGHT; phaseAt = now; fightAt = now
                pw = L * rnd.nextDouble(pwMin, pwMax)
                pillX = (L - pw) / 2; pillV = 0.0
                fishX = L * rnd.nextDouble(0.2, 0.8); fishT = fishX
                fishSpd = L * rnd.nextDouble(0.25, 0.55); fishNext = now + 1000
                progress = 0.15
            }
            P.FIGHT -> if (now - fightAt > 1000) {   // 바가 나온 뒤 1초는 멈춤
                // 가끔 시스템이 누름을 몰래 끊음 (앱은 모름)
                if (held && dropRate > 0 && rnd.nextDouble() < dropRate * dt) { held = false; drops++ }
                // 흰 막대: 누르면 오른쪽 가속, 떼면 왼쪽 가속
                val acc = L * accF
                pillV += (if (held) acc else -L * accLF) * dt
                pillV = pillV.coerceIn(-L * vmaxF, L * vmaxF)
                pillX += pillV * dt
                if (pillX < 0) { pillX = 0.0; pillV = 0.0 }
                if (pillX > L - pw) { pillX = L - pw; pillV = 0.0 }
                // 물고기: 랜덤 목표로 이동
                // 시험용: 물고기가 왼쪽 끝 ↔ 오른쪽(85%)을 2.5초마다 오감
                if (pattern) fishT = L * (if (((now - fightAt) / 2500) % 2 == 0L) 0.02 else 0.85)
                else if (now >= fishNext) { fishT = L * rnd.nextDouble(0.05, 0.95); fishNext = now + rnd.nextLong(400, 2000) }
                val d = fishT - fishX
                fishX += d.coerceIn(-fishSpd * dt, fishSpd * dt)
                // 진행도
                if (now - fightAt > 2500) { biasSum += (fishX - (pillX + pw / 2)) / pw; biasN++; centerSum += kotlin.math.abs(fishX - (pillX + pw / 2)) / (pw / 2) }  // 시작 직후(멈춤+따라잡기)는 빼고   // 물고기가 작은 바 가운데서 얼마나 벗어났나(작은 바 폭 기준)
                val inside = fishX >= pillX && fishX <= pillX + pw
                progress += if (inside) dt * 0.22 else -dt * 0.18
                if (progress >= 1) { caught++; if (rodOn && pw / L > 0.47) wrongCatches++; phase = P.END; phaseAt = now; endMs = rnd.nextLong(1000, 2500) }
                if (progress <= 0) { lost++; phase = P.END; phaseAt = now; endMs = rnd.nextLong(1000, 2500) }
                pillVel = pillV
            }
            P.END -> if (now - phaseAt > endMs) { phase = P.READY; held = false; appHold = false }
            else -> {}
        }
    }

    // ---------- 화면 그리기 ----------
    private fun rgb(r: Int, g: Int, b: Int): Int {
        fun n(v: Int) = (v + if (noise > 0) rnd.nextInt(-noise, noise + 1) else 0).coerceIn(0, 255)
        return (n(r) shl 16) or (n(g) shl 8) or n(b)
    }

    private fun level(p: Double): IntArray = when ((p * 6).toInt().coerceIn(0, 5)) {
        0 -> intArrayOf(220, 30, 20); 1 -> intArrayOf(200, 80, 0); 2 -> intArrayOf(160, 110, 0)
        3 -> intArrayOf(120, 150, 0); 4 -> intArrayOf(70, 190, 0); else -> intArrayOf(30, 230, 20)
    }

    /** 바 범위 화면 (영상 기준: 짙은 회색 통, 흰 작은 바 안에 진행도 색, 방향 화살표, 물고기 선, 물고기 아이콘) */
    fun barFrame(): IntArray {
        val px = IntArray(barW * barH) { rgb(70, 67, 60) }
        fun set(x: Int, y: Int, c: Int) { if (x in 0 until barW && y in 0 until barH) px[y * barW + x] = c }
        // 뒤에 캐릭터 실루엣
        for (y in 0 until barH) for (x in barW / 3 until barW / 3 + 50) set(x, y, rgb(18, 18, 22))
        // 배경 방해물: 흰 물체·주황/초록 물고기·흰 이펙트가 돌아다님
        val tt = now / 1000.0
        fun blob(cx: Int, cyy: Int, rw: Int, rh: Int, r: Int, g: Int, b: Int) {
            for (y in cyy - rh..cyy + rh) for (x in cx - rw..cx + rw) set(x, y, rgb(r, g, b))
        }
        blob(((tt * 90) % barW).toInt(), 6, 14, 5, 255, 255, 255)                  // 흰 물체 (위쪽)
        blob((barW - (tt * 60) % barW).toInt(), barH - 7, 30, 6, 230, 120, 30)       // 주황 물고기 (아래쪽)
        blob(((tt * 40 + 200) % barW).toInt(), barH - 6, 12, 5, 40, 220, 60)        // 초록 이펙트
        if ((now / 3000) % 4 == 1L) blob(barW / 2, 8, 60, 8, 255, 255, 250)         // "좋아요!" 같은 빛
        if (phase != P.FIGHT) return px
        val top = cy - trackH / 2; val bot = cy + trackH / 2
        val ol = 3
        val pc = level(progress)
        for (y in top..bot) for (x in ml..ml + L) {
            val edge = y < top + ol || y > bot - ol || x < ml + ol || x > ml + L - ol
            val xi = x - ml
            val c = when {
                edge -> rgb(0, 0, 0)
                xi >= pillX && xi <= pillX + pw ->
                    if (xi <= pillX + maxOf(10.0, pw * progress)) rgb(pc[0], pc[1], pc[2]) else rgb(254, 254, 252)
                else -> rgb(35, 35, 35)
            }
            set(x, y, c)
        }
        // 방향 화살표 (작은 바 안, 검정)
        if (abs(pillVel) > L * 0.05) {
            val ax = ml + (pillX + if (pillVel > 0) pw * 0.85 else pw * 0.12).toInt()
            val dir = if (pillVel > 0) 1 else -1
            for (k in 0..10) for (yy in -(10 - k) / 2..(10 - k) / 2) set(ax + dir * k, cy + yy, rgb(0, 0, 0))
        }
        // 물고기 선: 흰 심 + 검은 테두리, 바보다 위아래로 김
        val fx = ml + fishX.toInt()
        val fTop = top - 6; val fBot = bot + 6
        for (y in fTop..fBot) for (dx in -6..6) {
            val core = abs(dx) <= 3 && y >= fTop + 3 && y <= fBot - 3
            set(fx + dx, y, if (core) rgb(255, 255, 255) else rgb(0, 0, 0))
        }
        // 물고기 아이콘(하늘색) 바 위
        for (y in maxOf(0, top - 24) until top - 10) for (dx in -20..20) set(fx + dx, y, rgb(80, 220, 220))
        return px
    }

    /** 게이지 범위 화면 */
    fun gaugeFrame(): IntArray {
        val px = IntArray(gW * gH) { rgb(40, 39, 35) }
        // 배경 방해물: 게이지 범위 안쪽 가장자리로 주황 물체가 지나감
        val by = ((now / 4) % (gH + 40)).toInt() - 20
        for (y in by..by + 20) for (x in 0 until 2) if (y in 0 until gH) px[y * gW + x] = rgb(230, 120, 30)
        if (phase != P.CHARGE && phase != P.FROZEN) return px
        val gval = if (phase == P.FROZEN) frozenG else gauge(now)
        val gc = level(gval)
        val x0 = gm; val x1 = gW - 1 - gm; val y0 = gm; val y1 = gH - 1 - gm
        val ol = 3
        val inner = (y1 - ol) - (y0 + ol)
        val fillTop = (y1 - ol) - (inner * gval).toInt()
        for (y in y0..y1) for (x in x0..x1) {
            val edge = x < x0 + ol || x > x1 - ol || y < y0 + ol || y > y1 - ol
            px[y * gW + x] = when {
                edge -> rgb(0, 0, 0)
                y >= fillTop -> rgb(gc[0], gc[1], gc[2])
                else -> rgb(43, 42, 37)
            }
        }
        return px
    }
}
