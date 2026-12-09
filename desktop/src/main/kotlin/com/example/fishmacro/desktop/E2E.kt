package com.example.fishmacro.desktop

import com.example.fishmacro.FakeGame
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.*

/**
 * 실제 윈도우 화면 시험 (GitHub 윈도우 컴퓨터에서 실행):
 * 가짜 낚시 게임(FakeGame)을 창으로 띄우고, PC 매크로가 진짜로 화면을 캡처하고 마우스를 눌러서 잡는지 확인.
 * 사용: E2EKt <simple|peak> <시드> <분> <결과 폴더>
 */
fun e2eMain(args: Array<String>) {
    val mode = args.getOrElse(0) { "simple" }
    val seed = args.getOrElse(1) { "3" }.toInt()
    val minutes = args.getOrElse(2) { "3" }.toDouble()
    val out = File(args.getOrElse(3) { "e2e-out" }).apply { mkdirs() }
    val game = FakeGame(seed)

    SwingUtilities.invokeAndWait {
        val screen = Toolkit.getDefaultToolkit().screenSize
        // 게임 창: 던지기 힘(왼쪽 위), 물고기 칸(아래)
        val gx = 40; val gy = 60
        val bx = 20; val by = screen.height - game.barH - 120
        fun gameWindow(x: Int, y: Int, w: Int, h: Int, frame: () -> IntArray): JWindow {
            val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            val win = JWindow()
            val v = object : JComponent() {
                override fun paintComponent(g: Graphics) {
                    val px = frame(); img.setRGB(0, 0, w, h, px, 0, w); g.drawImage(img, 0, 0, null)
                }
            }
            v.addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) { game.pcDown() }
                override fun mouseReleased(e: MouseEvent) { game.pcUp() }
            })
            win.contentPane = JPanel(BorderLayout()).apply { add(v) }
            win.setBounds(x, y, w, h); win.isVisible = true
            return win
        }
        // 배경 (게임 화면 대신): 회색 전체 창, 여기를 눌러도 게임 입력
        val bg = JWindow().apply {
            contentPane = JPanel().apply { background = Color(70, 67, 60) }
            setBounds(0, 0, screen.width, screen.height)
            contentPane.addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) { game.pcDown() }
                override fun mouseReleased(e: MouseEvent) { game.pcUp() }
            })
            isVisible = true
        }
        val gWin = gameWindow(gx, gy, game.gW, game.gH) { game.gaugeFrame() }
        val bWin = gameWindow(bx, by, game.barW, game.barH) { game.barFrame() }
        // 게임 시간 진행 + 그리기
        var lastT = System.nanoTime()
        Timer(15) {
            val t = System.nanoTime(); val dt = ((t - lastT) / 1_000_000).coerceIn(0, 100); lastT = t
            game.advance(dt); gWin.repaint(); bWin.repaint()
        }.start()

        // 매크로 설정: 범위 = 게임 창, 누를 곳 = 배경 빈 곳
        Cfg.put("l", bx); Cfg.put("t", by); Cfg.put("w", game.barW); Cfg.put("h", game.barH)
        Cfg.put("gl", gx); Cfg.put("gt", gy); Cfg.put("gw", game.gW); Cfg.put("gh", game.gH)
        Cfg.put("px", screen.width / 2); Cfg.put("py", screen.height / 3)
        Cfg.put("throwMode", if (mode == "simple") 0 else 1); Cfg.put("fightMode", if (mode == "simple") 0 else 1)
        Cfg.put("castMs", 500); Cfg.put("centerMode", 2)
        Cfg.put("panelX", screen.width - 300); Cfg.put("panelY", 40)
        Cfg.save()
        val overlay = Overlay(Home())
        Timer(2000) { overlay.toggleRun() }.apply { isRepeats = false; start() }
    }

    // 스크린샷 (5초마다) + 끝나면 결과
    val robot = Robot()
    val screen = Toolkit.getDefaultToolkit().screenSize
    val end = System.currentTimeMillis() + (minutes * 60_000).toLong()
    var n = 0
    while (System.currentTimeMillis() < end) {
        Thread.sleep(5000)
        try { ImageIO.write(robot.createScreenCapture(Rectangle(screen)), "png", File(out, "shot_%03d.png".format(n++))) } catch (_: Exception) {}
    }
    val later = game.powers.drop(1)
    val rep = buildString {
        appendLine("방식=$mode 시드=$seed 시간=${minutes}분 화면=${screen.width}x${screen.height}")
        appendLine("잡음=${game.caught} 놓침=${game.lost} 던짐=${game.powers.size} 게임자동던짐=${game.autoThrows}")
        appendLine("파워=${game.powers.joinToString(",") { "%.2f".format(it) }}")
        appendLine("평균파워(2번째부터)=${if (later.isEmpty()) "-" else "%.2f".format(later.average())}")
        appendLine("가운데오차=${"%.2f".format(game.centerErr)} 치우침=${"%.2f".format(game.bias)}")
        appendLine("게임기록=${game.log.takeLast(30).joinToString(" | ")}")
    }
    File(out, "report.txt").writeText(rep)
    print(rep)
    System.exit(if (game.caught > 0) 0 else 1)
}

/** 실행 진입점: java -cp FishMacro.jar com.example.fishmacro.desktop.E2E <simple|peak> <시드> <분> <결과 폴더> */
object E2E { @JvmStatic fun main(args: Array<String>) = e2eMain(args) }
