package com.example.fishmacro

import org.junit.Assert.assertTrue
import org.junit.Test

class SimTest {
    /** 시뮬레이터에서 실제 인식·판단 코드로 낚시를 반복 */
    private fun run(seed: Int, target: Int = 10, frame: Long = 33): String {
        val game = FakeGame(seed)
        val brain = Brain()
        brain.reset(0)
        val limit = 20 * 60 * 1000L     // 최대 20분(시뮬레이션 시간)
        var badFrames = 0; var fightFrames = 0
        while (game.caught < target && game.now < limit) {
            game.advance(frame)
            val b = Detector.detect(game.barFrame(), game.barW, game.barH)
            val g = Detector.gauge(game.gaugeFrame(), game.gW, game.gH)
            if (game.phase == FakeGame.P.FIGHT) { fightFrames++; if (b == null) badFrames++ }
            brain.step(game.now, b, g, game)
        }
        val later = game.powers.drop(3)              // 처음 3번은 학습·보정 중
        val avgPow = if (later.isEmpty()) 0.0 else later.average()
        val minPow = later.minOrNull() ?: 0.0
        val msg = "seed=$seed 프레임=${frame}ms 잡음=${game.caught} 놓침=${game.lost} 던짐=${game.powers.size} " +
            "평균파워=${"%.2f".format(avgPow)} 최저파워=${"%.2f".format(minPow)} " +
            "바인식실패=${badFrames}/${fightFrames} 시간=${game.now / 1000}s 지연=${game.inputLag}ms " +
            "가속=${"%.1f".format(game.accF)} 최고속=${"%.1f".format(game.vmaxF)} " +
            "보정된지연=${brain.latencyMs.toInt()}ms 파워들=${game.powers.joinToString(",") { "%.2f".format(it) }}"
        println(msg)
        assertTrue("10번 못 잡음: $msg", game.caught >= target)
        assertTrue("놓친 게 많음: $msg", game.lost <= if (frame >= 100) 10 else 4)  // 지연이 크고 물고기가 빠르면 사람도 놓칠 수 있음
        assertTrue("파워 낮음: $msg", minPow >= 0.90 && avgPow >= 0.95)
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
    // 10fps처럼 느린 화면에서도 파워가 나오는지
    @Test fun slow1() { run(11, frame = 100) }
    @Test fun slow2() { run(12, frame = 100) }
    @Test fun slow3() { run(13, frame = 100) }
}
