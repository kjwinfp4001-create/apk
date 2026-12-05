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
    private var prevFish = -1; private var prevPill = -1; private var prevT = 0L
    private var fishVel = 0.0; private var pillVel = 0.0

    fun reset(now: Long) { st = St.IDLE; stAt = now; seen = 0; holding = false }
    fun forgetGauge() { peak = -1.0 }

    private fun go(s: St, now: Long) { st = s; stAt = now; seen = 0 }

    /** 프레임마다 호출 */
    fun step(now: Long, b: BarState?, g: Double?, t: Touch) {
        // 입력 갱신
        bar = b
        if (b != null && prevFish >= 0 && now > prevT) {
            val dt = (now - prevT).toDouble()
            fishVel = fishVel * 0.5 + (b.fishX - prevFish) / dt * 0.5
            pillVel = pillVel * 0.5 + (b.pillC - prevPill) / dt * 0.5
        }
        if (b != null) { prevFish = b.fishX; prevPill = b.pillC; prevT = now } else { prevFish = -1; fishVel = 0.0; pillVel = 0.0 }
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
                if (seen >= 2) { go(St.FIGHT, now); lastSeen = now; fight(b!!, t) }
                else if (now - stAt > 90_000) go(St.COOL, now)
            }
            St.FIGHT -> {
                if (b != null) { lastSeen = now; fight(b, t) }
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

    private fun fight(b: BarState, t: Touch) {
        val fishP = b.fishX + fishVel * latencyMs
        val pillP = b.pillC + pillVel * latencyMs
        val dead = maxOf(2.0, b.pillW * 0.05)
        if (fishP > pillP + dead) { t.hold(); holding = true }
        else if (fishP < pillP - dead) { if (holding) t.release(); holding = false }
        else if (holding) t.hold()
    }
}
