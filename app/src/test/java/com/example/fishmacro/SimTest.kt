package com.example.fishmacro

import org.junit.Assert.assertTrue
import org.junit.Test

class SimTest {
    /** 시뮬레이터에서 실제 인식·판단 코드로 낚시를 반복 */
    private fun run(seed: Int, target: Int = 10, frame: Long = 33, drop: Double = 0.0, restart: Long = 0, jump: Boolean = false, legend: Boolean = false, freeze: Boolean = false, pattern: Boolean = false, drift: Boolean = false): String {
        val game = FakeGame(seed, drop)
        val brain = Brain()
        brain.reset(0)
        game.jumpOn = jump
        brain.frozen = freeze
        if (drift) { brain.autoForget = true; brain.latencyMs = 260.0 }   // 학습값이 틀어진 채로 시작 → 자동 초기화로 돌아오는지
        game.pattern = pattern
        var latLocked = -1.0; var perLocked = -1.0
        if (legend) { game.rodOn = true; game.pwMin = 0.14; game.pwMax = 0.6 }
        brain.log = mutableListOf()
        val limit = 20 * 60 * 1000L     // 최대 20분(시뮬레이션 시간)
        var nextStop = restart; var stopUntil = 0L; var restarts = 0
        var badFrames = 0; var fightFrames = 0; var debugLeft = 6
        while (game.caught < target && game.now < limit && !(frame >= 100 && game.powers.size >= 12)) {
            game.advance(frame)
            val b = Detector.detect(game.barFrame(), game.barW, game.barH)
            val g = Detector.gauge(game.gaugeFrame(), game.gW, game.gH)
            if (game.phase == FakeGame.P.FIGHT) { fightFrames++; if (b == null) { badFrames++; if (debugLeft > 0) { debugLeft--; println("  인식실패 t=${game.now} ${game.debugInfo()}") } } }
            // 정지 → 3초 뒤 다시 시작 (앱: 누르고 있던 것만 떼고 판단 로직 처음으로)
            if (restart > 0 && stopUntil == 0L && game.now >= nextStop) { if (game.appHold) game.release(); stopUntil = game.now + 3000 }
            if (stopUntil > 0) {
                if (game.now < stopUntil) continue
                brain.reset(game.now); stopUntil = 0; nextStop = game.now + restart; restarts++
            }
            brain.step(game.now, b, g, game)
            if (freeze && latLocked < 0 && game.powers.size >= 6) { latLocked = brain.latencyMs; perLocked = brain.period }
        }
        val later = game.powers.drop(3)                 // 처음 3번은 학습·보정 중
        val avgPow = if (later.isEmpty()) 0.0 else later.average()
        val minPow = later.minOrNull() ?: 0.0
        val castAvg = game.castTimes.drop(3).let { if (it.isEmpty()) 0.0 else it.average() }
        val msg = "seed=$seed ${1000 / frame}fps ${if (restart > 0) "재시작=$restarts " else ""}치우침=${"%+.2f".format(game.bias)} 가운데오차=${"%.2f".format(game.centerErr)} 잡음=${game.caught} 놓침=${game.lost} 던짐=${game.powers.size} " +
            "평균파워=${"%.2f".format(avgPow)} 최저파워=${"%.2f".format(minPow)} " +
            "바인식실패=${badFrames}/${fightFrames} 시간=${game.now / 1000}s 지연=${game.inputLag}ms " +
            "가속R=${"%.1f".format(game.accF)} L=${"%.1f".format(game.accLF)} 최고속=${"%.1f".format(game.vmaxF)} " +
            "던지기까지=${castAvg.toInt()}ms(주기 ${game.periodMs.toInt()}) 무시된탭=${game.ignored} 재시도=${brain.retries} " +
            "지연=${brain.latencyMs.toInt()}ms 누름=${brain.lastHoldMs}ms 자동던짐=${game.autoThrows} 누름끊김=${game.drops} 다시누름=${brain.fixes} 파워=${game.powers.joinToString(",") { "%.2f".format(it) }}"
        println(msg)
        if (game.caught < target && frame < 100) {
            println("  게임: " + game.log.takeLast(25).joinToString(" | "))
            println("  앱: " + brain.log!!.takeLast(25).joinToString(" | "))
        }
        if (frame < 100 && drop == 0.0 && restart == 0L && !pattern) assertTrue("작은 바가 한쪽으로 치우침: $msg", kotlin.math.abs(game.bias) <= 0.22)
        if (frame >= 100) {
            // 6fps: 작은 바 조종은 한계가 있으니, 멈추지 않고 계속 던지는지·파워만 확인
            assertTrue("던지기가 멈춤: $msg", game.powers.size >= 8)
        } else assertTrue("10번 못 잡음: $msg", game.caught >= target)
        if (frame < 100) assertTrue("놓친 게 많음: $msg", game.lost <= if (drop > 0) 24 else 12)  // 지연이 크고 물고기가 빠르면 사람도 놓칠 수 있음
        // 정지·시작 테스트: 게이지 도중에 멈추면 그 한 번은 약하게 던져지는 게 정상 → "계속 잘 되는지"만 봄
        if (freeze) {
            println("학습 멈춤: 6번째 던진 뒤 지연 $latLocked → 끝 ${brain.latencyMs}, 주기 $perLocked → ${brain.period}")
            assertTrue("학습 멈춤인데 지연이 바뀜", latLocked == brain.latencyMs)
            assertTrue("학습 멈춤인데 주기가 바뀜", perLocked == brain.period)
        }
        if (legend) {
            println("전설만: 건너뜀 ${game.skips} 잘못 건너뜀 ${game.wrongSkips} 잘못 낚음 ${game.wrongCatches} 마지막 비율 ${brain.lastRatio}")
            assertTrue("건너뛰지 않음", game.skips > 0)
            assertTrue("작은 칸이 작은데(높은 등급) 건너뜀 ${game.wrongSkips}번", game.wrongSkips == 0)
            assertTrue("작은 칸이 큰데(낮은 등급) 낚음 ${game.wrongCatches}번", game.wrongCatches <= 1)
        }
        if (jump) assertTrue("점프를 안 함: 점프 ${game.jumps}번, 던짐 ${game.powers.size}번", game.jumps >= game.powers.size)
        if (drift) {
            val last5 = game.powers.takeLast(5)
            println("자동 초기화: ${brain.autoForgets}번, 마지막 5번 파워 $last5")
            assertTrue("자동 초기화를 안 함: $msg", brain.autoForgets >= 1)
            assertTrue("초기화 뒤에도 파워 낮음: $last5", last5.average() >= 0.9)
        } else if (restart > 0) { } else if (frame >= 100) assertTrue("파워 낮음: $msg", minPow >= 0.85 && avgPow >= 0.90)
        else assertTrue("파워 낮음: $msg", minPow >= 0.90 && avgPow >= 0.95)
        if (frame < 100) assertTrue("던지기 느림: $msg", castAvg <= game.periodMs * 1.1)
        assertTrue("6초 넘게 걸린 던지기: $msg", (game.castTimes.maxOrNull() ?: 0) <= 6000)
        assertTrue("게임이 자동으로 던짐: $msg", game.autoThrows == 0)
        assertTrue("바 인식 실패 많음: $msg", badFrames <= fightFrames / 50)
        return msg
    }

    @Test fun seed1() { run(1) }
    @Test fun seed2() { run(2) }
    @Test fun seed3() { run(3) }
    @Test fun seed4() { run(4) }
    @Test fun seed5() { run(5) }
    @Test fun seed6() { run(6) }
    @Test fun seed7() { run(7) }
    @Test fun seed8() { run(8) }
    @Test fun seed9() { run(9) }
    @Test fun seed10() { run(10) }
    @Test fun seed14() { run(14) }
    @Test fun seed15() { run(15) }
    // 추가 시드 (여러 화면 크기·속도·지연)
    @Test fun seed16() { run(16) }
    @Test fun seed17() { run(17) }
    @Test fun seed18() { run(18) }
    @Test fun seed19() { run(19) }
    @Test fun seed20() { run(20) }
    @Test fun seed24() { run(24) }
    @Test fun seed25() { run(25) }
    @Test fun seed26() { run(26) }
    @Test fun seed27() { run(27) }
    @Test fun seed28() { run(28) }
    @Test fun seed29() { run(29) }
    @Test fun seed30() { run(30) }
    @Test fun seed34() { run(34) }
    @Test fun seed35() { run(35) }
    @Test fun seed36() { run(36) }
    // 40초마다 정지 → 3초 뒤 다시 시작해도 계속 잘 되는지
    @Test fun restart1() { run(41, restart = 40_000) }
    @Test fun restart2() { run(42, restart = 40_000) }
    @Test fun restart3() { run(43, restart = 40_000) }
    @Test fun restart4() { run(44, restart = 40_000) }
    @Test fun restart5() { run(45, restart = 40_000) }
    // 점프 후 던지기를 켜도 똑같이 잘 되는지 (6초 안에 던지기 포함)
    @Test fun jump1() { run(51, jump = true) }
    @Test fun jump2() { run(52, jump = true) }
    @Test fun jump3() { run(53, jump = true) }
    // 전설 이상만 낚기: 작은 칸이 큰(낮은 등급) 물고기는 건너뛰고, 작은(높은 등급) 물고기만 낚는지
    @Test fun legend1() { run(61, legend = true) }
    @Test fun legend2() { run(62, legend = true, jump = true) }
    @Test fun legend3() { run(63, legend = true) }
    // 학습 멈춤: 배운 값이 더 바뀌지 않고 낚시도 잘 되는지
    @Test fun freeze1() { run(71, freeze = true) }
    @Test fun freeze2() { run(72, freeze = true) }
    // 자동 학습 초기화(모바일): 지연값이 틀어진 채로 시작해도 2번 연속 90% 밑 → 초기화 → 파워가 돌아오는지
    @Test fun autoForget1() { run(91, drift = true) }
    @Test fun autoForget2() { run(92, drift = true) }
    // 물고기가 왼쪽 끝까지 갔다가 오른쪽으로 가는 판 (작은 칸이 왼쪽 벽에 붙은 뒤 따라가는지)
    @Test fun leftRight1() { run(81, pattern = true) }
    @Test fun leftRight2() { run(82, pattern = true) }
    @Test fun leftRight3() { run(84, pattern = true) }
    // 시스템이 가끔 누름을 몰래 끊는 경우(초당 0.4번): 화면을 보고 다시 눌러서 계속 낚는지
    @Test fun drop1() { run(21, drop = 0.4) }
    @Test fun drop2() { run(22, drop = 0.4) }
    @Test fun drop3() { run(23, drop = 0.4) }
    // 6fps처럼 느린 화면
    @Test fun slow1() { run(11, frame = 166) }
    @Test fun slow2() { run(12, frame = 166) }
    @Test fun slow3() { run(13, frame = 166) }
}
