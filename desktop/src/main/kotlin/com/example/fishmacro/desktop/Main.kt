package com.example.fishmacro.desktop

import com.example.fishmacro.AutoFind
import com.example.fishmacro.BarState
import com.example.fishmacro.Brain
import com.example.fishmacro.Detector
import com.example.fishmacro.Touch
import com.github.kwhat.jnativehook.GlobalScreen
import com.github.kwhat.jnativehook.keyboard.NativeKeyEvent
import com.github.kwhat.jnativehook.keyboard.NativeKeyListener
import java.awt.*
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import java.util.Properties
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.swing.*
import javax.swing.border.EmptyBorder

/**
 * 낚시 매크로 PC(윈도우)판.
 * 인식(Detector)·판단(Brain)·자동 맞추기(AutoFind)는 모바일 앱과 같은 코드.
 * 터치 → 마우스(차징 클릭, 꾹 누르기, 낚싯대 칸 2번 클릭), 점프 → 스페이스.
 */
fun main() {
    System.setProperty("awt.useSystemAAFontSettings", "on")
    SwingUtilities.invokeLater { Home().show() }
}

// ---------- 설정 저장 (모바일의 SharedPreferences 대신 파일) ----------
object Cfg {
    private val dir = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "FishMacro").apply { mkdirs() }
    private val file = File(dir, "cfg.properties")
    private val p = Properties().apply { if (file.exists()) file.inputStream().use { load(it) } }
    @Synchronized fun int(k: String, d: Int) = p.getProperty(k)?.toIntOrNull() ?: d
    @Synchronized fun float(k: String, d: Float) = p.getProperty(k)?.toFloatOrNull() ?: d
    @Synchronized fun bool(k: String, d: Boolean) = p.getProperty(k)?.toBoolean() ?: d
    @Synchronized fun put(k: String, v: Any) { p.setProperty(k, v.toString()) }
    @Synchronized fun save() { try { file.outputStream().use { p.store(it, "FishMacro") } } catch (_: Exception) {} }
}

// ---------- 디자인 (모바일과 같음: 흰색 · 검정 · 노랑, 줄로 구분) ----------
object D {
    val BG = Color.WHITE
    val INK = Color(17, 17, 17)
    val SUB = Color(85, 85, 85)
    val YEL = Color(255, 212, 0)
    val WARN = Color(178, 34, 34)
    fun font(size: Float, bold: Boolean = false) = Font("Malgun Gothic", if (bold) Font.BOLD else Font.PLAIN, 12).deriveFont(size)
    fun mono(size: Float) = Font("Consolas", Font.BOLD, 12).deriveFont(size)
    fun label(t: String, size: Float, color: Color = INK, bold: Boolean = false, mono: Boolean = false) = JLabel(t).apply {
        font = if (mono) D.mono(size) else D.font(size, bold); foreground = color
    }
    fun hLine(th: Int = 1) = JPanel().apply { background = INK; preferredSize = Dimension(1, th); maximumSize = Dimension(Int.MAX_VALUE, th); minimumSize = Dimension(1, th) }
    fun vLine() = JPanel().apply { background = INK; preferredSize = Dimension(1, 1); maximumSize = Dimension(1, Int.MAX_VALUE) }
    fun row() = JPanel().apply { layout = BoxLayout(this, BoxLayout.X_AXIS); isOpaque = false; alignmentX = 0f }
    fun col() = JPanel().apply { layout = BoxLayout(this, BoxLayout.Y_AXIS); isOpaque = false; alignmentX = 0f }

    /** 각진 버튼: 배경색 + 테두리(굵기, 점선) */
    class Btn(text: String, size: Float, var fill: Color, var stroke: Int, val dash: Boolean = false) : JLabel(text, SwingConstants.CENTER) {
        init { font = D.font(size, true); foreground = D.INK; isOpaque = false; cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) }
        override fun paintComponent(g: Graphics) {
            val g2 = g as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.color = fill; g2.fillRoundRect(0, 0, width - 1, height - 1, 4, 4)
            g2.color = D.INK
            g2.stroke = if (dash) BasicStroke(stroke.toFloat(), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(5f, 3f), 0f) else BasicStroke(stroke.toFloat())
            val o = stroke / 2f
            g2.drawRect(o.toInt(), o.toInt(), (width - stroke).coerceAtLeast(1), (height - stroke).coerceAtLeast(1))
            super.paintComponent(g)
        }
        fun onClick(f: () -> Unit) = apply { addMouseListener(object : MouseAdapter() { override fun mouseClicked(e: MouseEvent) { if (SwingUtilities.isLeftMouseButton(e)) f() } }) }
    }
}

// ---------- 첫 화면 (모바일 첫 화면과 같은 구성) ----------
class Home {
    val frame = JFrame("낚시 매크로")
    private val settings = D.col()
    private val stats = D.row()
    var overlay: Overlay? = null

    fun show() {
        val root = D.col().apply { isOpaque = true; background = D.BG; border = EmptyBorder(28, 24, 24, 24) }
        val head = D.row().apply { border = EmptyBorder(0, 0, 10, 0) }
        head.add(D.label("낚시 매크로", 24f, bold = true)); head.add(Box.createHorizontalGlue()); head.add(D.label("KING LEGACY · PC", 12f, D.SUB, mono = true))
        root.add(head); root.add(D.hLine(2))

        root.add(D.label("사용법", 12f, D.SUB, bold = true).apply { border = EmptyBorder(22, 0, 6, 0) })
        for ((i, t) in listOf("게임 화면이 가려지지 않게 두기" to "로블록스 창을 최소화하거나 다른 창으로 가리지 않기",
                "패널에서 범위·누를 곳 지정" to "물고기 칸·던지기 힘: 길게 누르면 자동",
                "시작 누르고 마우스에서 손 떼기" to "매크로가 마우스를 직접 움직이고 눌러요").withIndex()) {
            val r = D.row().apply { border = EmptyBorder(12, 0, 12, 0) }
            r.add(D.label("${i + 1}.", 14f, mono = true).apply { preferredSize = Dimension(26, 20) })
            r.add(D.col().apply { add(D.label(t.first, 15f, bold = true)); add(D.label(t.second, 12f, D.SUB)) })
            r.add(Box.createHorizontalGlue())
            root.add(r); root.add(D.hLine())
        }

        root.add(D.label("설정", 12f, D.SUB, bold = true).apply { border = EmptyBorder(22, 0, 6, 0) })
        root.add(D.hLine())
        root.add(settings)
        root.add(Box.createVerticalGlue())
        root.add(D.label("지난 기록", 12f, D.SUB, bold = true).apply { border = EmptyBorder(16, 0, 6, 0) })
        root.add(D.hLine()); root.add(stats); root.add(D.hLine())
        root.add(Box.createVerticalStrut(16))
        root.add(D.Btn("매크로 패널 열기", 17f, D.YEL, 2).apply {
            maximumSize = Dimension(Int.MAX_VALUE, 56); preferredSize = Dimension(360, 56); alignmentX = 0f
        }.onClick { openOverlay() })

        refresh()
        frame.contentPane = JScrollPane(root).apply { border = null; verticalScrollBar.unitIncrement = 16 }
        frame.defaultCloseOperation = JFrame.EXIT_ON_CLOSE
        frame.setSize(440, 820); frame.setLocationRelativeTo(null)
        frame.isVisible = true
    }

    fun refresh() {
        settings.removeAll()
        fun toggle(key: String, title: String, sub: String) {
            val on = Cfg.bool(key, false)
            val r = D.row().apply { border = EmptyBorder(12, 0, 12, 0); cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) }
            r.add(D.col().apply { add(D.label(title, 15f, bold = true)); add(D.label("<html><div style='width:250px'>$sub</div></html>", 12f, D.SUB)) })
            r.add(Box.createHorizontalGlue())
            r.add(D.Btn(if (on) "켜짐" else "꺼짐", 13f, if (on) D.YEL else D.BG, if (on) 2 else 1).apply {
                preferredSize = Dimension(56, 30); maximumSize = Dimension(56, 30)
            }.onClick { Cfg.put(key, !on); Cfg.save(); refresh() })
            settings.add(r); settings.add(D.hLine())
        }
        toggle("jumpOn", "점프 후 던지기", "차징 전에 스페이스를 0.2초 누름")
        toggle("legendOnly", "물고기 구분", "작은 칸이 기준보다 크면(낮은 등급) 낚싯대 칸 2번 클릭으로 건너뜀 (패널에서 낚싯대 칸 지정)")
        // 물고기 구분 기준: [−] 40% [+]
        val pct = Cfg.int("legendPct", 40)
        D.row().apply {
            border = EmptyBorder(10, 0, 10, 0)
            add(D.col().apply { add(D.label("작은 칸 크기 기준", 15f, bold = true)); add(D.label("에픽 40% · 전설 38%", 12f, D.SUB)) })
            add(Box.createHorizontalGlue())
            fun btn(t: String, d: Int) = D.Btn(t, 18f, D.BG, 1).apply { preferredSize = Dimension(44, 40); maximumSize = Dimension(44, 40) }
                .onClick { Cfg.put("legendPct", (pct + d).coerceIn(30, 50)); Cfg.save(); refresh() }
            add(btn("−", -1))
            add(D.label("$pct%", 17f, mono = true).apply { horizontalAlignment = SwingConstants.CENTER; preferredSize = Dimension(64, 30); maximumSize = Dimension(64, 30) })
            add(btn("+", 1))
            settings.add(this)
        }
        settings.add(D.hLine())
        // 가운데 맞추기: [약] [중] [강]
        val cm = Cfg.int("centerMode", 2)
        D.row().apply {
            border = EmptyBorder(10, 0, 10, 0)
            add(D.col().apply { add(D.label("가운데 맞추기", 15f, bold = true)); add(D.label("물고기를 작은 칸 1/2 지점에 두는 세기", 12f, D.SUB)) })
            add(Box.createHorizontalGlue())
            for ((i, t) in listOf("약", "중", "강").withIndex()) {
                add(Box.createHorizontalStrut(4))
                add(D.Btn(t, 15f, if (i == cm) D.YEL else D.BG, if (i == cm) 2 else 1).apply { preferredSize = Dimension(44, 40); maximumSize = Dimension(44, 40) }
                    .onClick { Cfg.put("centerMode", i); Cfg.save(); refresh() })
            }
            settings.add(this)
        }
        settings.add(D.hLine())
        toggle("lowLag", "렉 줄이기", "화면 분석을 초당 20번만 (PC가 느릴 때 켜기, 반응이 조금 느려질 수 있음)")

        stats.removeAll()
        fun stat(name: String, v: String, mark: Boolean, first: Boolean) {
            if (!first) stats.add(D.vLine())
            stats.add(D.col().apply {
                border = EmptyBorder(10, if (first) 0 else 12, 10, 0)
                add(D.label(name, 11f, D.SUB))
                add(D.label(if (mark) " $v " else v, 20f, mono = true).apply { if (mark) { isOpaque = true; background = D.YEL } })
            })
        }
        val avg = Cfg.float("avgPow5", -1f)
        stat("평균 파워", if (avg >= 0) "${(avg * 100).toInt()}%" else "-", avg >= 0, true)
        stat("잡은 수", "${Cfg.int("catches", 0)}", false, false)
        stat("지연", if (Cfg.float("gper5", -1f) > 0) "${Cfg.float("lat5", 80f).toInt()}ms" else "-", false, false)
        settings.revalidate(); settings.repaint(); stats.revalidate(); stats.repaint()
    }

    private fun openOverlay() {
        if (overlay == null) overlay = Overlay(this)
        frame.state = Frame.ICONIFIED
    }
}

// ---------- 게임 위 패널 + 화면 분석 (모바일의 FishService) ----------
class Overlay(private val home: Home) {
    private val brain = Brain()
    private val robot = Robot()          // 화면 캡처용
    private val inRobot = Robot()        // 마우스·키보드용
    private val input = Executors.newSingleThreadScheduledExecutor()
    private val screen = Toolkit.getDefaultToolkit().screenSize
    /** 분석 해상도: 폰(절반 해상도 약 1170px)과 비슷하게 */
    private val SCALE = (1170.0 / screen.width).coerceIn(0.4, 1.0)

    @Volatile var running = false
    @Volatile private var alive = true
    private var roi = Rectangle(Cfg.int("l", 0), Cfg.int("t", 0), Cfg.int("w", 0), Cfg.int("h", 0))
    private var groi = Rectangle(Cfg.int("gl", 0), Cfg.int("gt", 0), Cfg.int("gw", 0), Cfg.int("gh", 0))
    private var pressX = Cfg.int("px", -1); private var pressY = Cfg.int("py", -1)
    private var rodX = Cfg.int("rx", -1); private var rodY = Cfg.int("ry", -1)
    @Volatile private var last: BarState? = null
    @Volatile private var lastCap: Rectangle? = null
    @Volatile private var gv: Double? = null
    private var baseCatches = Cfg.int("catches", 0)
    @Volatile private var lowLag = false
    private var note = ""

    private fun nowMs() = System.nanoTime() / 1_000_000

    // ---- 마우스·키보드 (모바일의 터치) ----
    private var held = false
    private fun down() { inRobot.mouseMove(pressX, pressY); inRobot.mousePress(InputEvent.BUTTON1_DOWN_MASK) }
    private fun up() { inRobot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK) }
    private val touch = object : Touch {
        override fun press(ms: Long) { input.execute { down() }; input.schedule({ up() }, ms, TimeUnit.MILLISECONDS) }
        override fun hold() { if (!held) { held = true; input.execute { down() } } }
        override fun release() { if (held) { held = false; input.execute { up() } } }
        override fun reHold() { held = true; input.execute { up(); down() } }
        override fun forceRelease() { held = false; input.execute { up() } }
        override fun jump(ms: Long): Boolean {
            if (!Cfg.bool("jumpOn", false)) return false
            input.execute { inRobot.keyPress(KeyEvent.VK_SPACE) }
            input.schedule({ inRobot.keyRelease(KeyEvent.VK_SPACE) }, ms, TimeUnit.MILLISECONDS)
            return true
        }
        override fun rodEnabled() = Cfg.bool("legendOnly", false) && rodX >= 0
        override fun rodToggle() {
            // 누름을 뗀 직후라 조금 뒤에: 클릭(0.06초) → 0.15초 → 클릭
            fun click(at: Long) {
                input.schedule({ inRobot.mouseMove(rodX, rodY); inRobot.mousePress(InputEvent.BUTTON1_DOWN_MASK) }, at, TimeUnit.MILLISECONDS)
                input.schedule({ inRobot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK) }, at + 60, TimeUnit.MILLISECONDS)
            }
            click(50); click(50 + 60 + 150)
        }
    }

    // ---- 화면 캡처 ----
    /** 화면 범위를 캡처해서 분석 해상도로 줄인 픽셀(0xRRGGBB) */
    private fun grab(r: Rectangle): Pair<Rectangle, IntArray>? {
        val rr = r.intersection(Rectangle(0, 0, screen.width, screen.height))
        if (rr.width < 4 || rr.height < 4) return null
        val src = robot.createScreenCapture(rr)
        val w = maxOf(4, (rr.width * SCALE).toInt()); val h = maxOf(4, (rr.height * SCALE).toInt())
        val dst = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = dst.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.drawImage(src, 0, 0, w, h, null); g.dispose()
        val px = (dst.raster.dataBuffer as DataBufferInt).data
        return Rectangle((rr.x * SCALE).toInt(), (rr.y * SCALE).toInt(), w, h) to px
    }

    // ---- 패널 UI ----
    private val panel = JWindow()
    private val bubble = JWindow()
    private val stateText = D.label("멈춤", 13f, bold = true)
    private val fpsText = D.label("", 11f, D.SUB, mono = true)
    private val warnText = D.label("", 11f, D.WARN, bold = true)
    private val powerText = D.label(" - ", 30f, mono = true).apply { isOpaque = true; background = D.YEL }
    private val recentText = D.label("", 12f, D.SUB, mono = true)
    private val catchText = D.label("-", 12f, mono = true)
    private val gaugeText = D.label("-", 12f, mono = true)
    private val retryText = D.label("-", 12f, mono = true)
    private val diagText = D.label("", 10f, D.SUB, mono = true)
    private val startBtn = D.Btn("시작", 15f, D.YEL, 2)
    private lateinit var rodBtn: D.Btn
    private var autoMsg: String? = null
    private var fps = 0


    private fun buildPanel() {
        val p = D.col().apply { isOpaque = true; background = D.BG; border = BorderFactory.createLineBorder(D.INK, 2) }
        val header = D.row().apply { border = EmptyBorder(8, 10, 8, 8) }
        header.add(stateText); header.add(Box.createHorizontalGlue()); header.add(fpsText)
        fun sq(t: String, f: () -> Unit) = D.Btn(t, 14f, D.BG, 1).apply { preferredSize = Dimension(28, 28); maximumSize = Dimension(28, 28) }.onClick(f)
        header.add(Box.createHorizontalStrut(6)); header.add(sq("–") { collapse(true) })
        header.add(Box.createHorizontalStrut(6)); header.add(sq("×") { close() })
        p.add(header); p.add(D.hLine(2))
        p.add(D.row().apply { border = EmptyBorder(6, 10, 6, 10); add(warnText) })

        val pw = D.col().apply { border = EmptyBorder(10, 10, 8, 10) }
        pw.add(D.label("던진 파워", 11f, D.SUB))
        pw.add(D.row().apply { border = EmptyBorder(4, 0, 0, 0); add(powerText); add(Box.createHorizontalGlue()); add(recentText) })
        p.add(pw); p.add(D.hLine())

        val stats = D.row()
        fun cell(name: String, v: JLabel) = D.row().apply { border = EmptyBorder(7, 8, 7, 6); add(D.label("$name ", 12f)); add(v); add(Box.createHorizontalGlue()) }
        stats.add(cell("잡은 수", catchText)); stats.add(D.vLine()); stats.add(cell("던지기 힘", gaugeText)); stats.add(D.vLine()); stats.add(cell("재시도", retryText))
        p.add(stats); p.add(D.hLine())

        // 진단 줄 + 학습 멈춤 + 학습 초기화 (작게)
        val freeze = D.Btn("<html><center>학습<br>멈춤</center></html>", 9f, if (brain.frozen) D.YEL else D.BG, 1)
        freeze.preferredSize = Dimension(38, 30); freeze.maximumSize = Dimension(38, 30)
        freeze.onClick { brain.frozen = !brain.frozen; Cfg.put("frozen", brain.frozen); Cfg.save(); freeze.fill = if (brain.frozen) D.YEL else D.BG; freeze.stroke = if (brain.frozen) 2 else 1; freeze.repaint() }
        val forget = D.Btn("<html><center>학습<br>초기화</center></html>", 9f, D.BG, 1).apply { preferredSize = Dimension(40, 30); maximumSize = Dimension(40, 30) }
            .onClick { synchronized(brain) { brain.forgetAll() }; save(); updateStatus() }
        p.add(D.row().apply { border = EmptyBorder(6, 10, 6, 8); add(diagText); add(Box.createHorizontalGlue()); add(freeze); add(Box.createHorizontalStrut(6)); add(forget) })

        val body = D.col().apply { border = EmptyBorder(0, 8, 8, 8) }
        startBtn.maximumSize = Dimension(Int.MAX_VALUE, 44); startBtn.preferredSize = Dimension(230, 44)
        startBtn.onClick {
            if (roi.isEmpty || groi.isEmpty || pressX < 0) { updateStatus(); return@onClick }
            running = !running
            restartLogic(); updateStatus()
            if (running) collapse(true)   // 시작하면 패널을 작게 접기 (바·게이지를 가리지 않게)
        }
        body.add(startBtn)
        val ranges = D.row().apply { border = EmptyBorder(6, 0, 0, 0) }
        fun rangeBtn(t: String, fill: Color, sw: Int, dash: Boolean, f: () -> Unit, auto: (() -> Unit)? = null) = D.Btn(t, 12f, fill, sw, dash).apply {
            preferredSize = Dimension(56, 44); maximumSize = Dimension(Int.MAX_VALUE, 44)
            // 짧게 클릭: 직접 지정, 길게 누르기(0.6초): 자동
            var t0 = 0L
            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) { t0 = System.currentTimeMillis() }
                override fun mouseReleased(e: MouseEvent) {
                    if (!contains(e.point)) return
                    if (auto != null && System.currentTimeMillis() - t0 >= 600) auto() else f()
                }
            })
        }
        ranges.add(rangeBtn("물고기 칸", D.YEL, 2, false, { pickRegion(false) }, { startAuto(1) }))
        ranges.add(Box.createHorizontalStrut(6))
        ranges.add(rangeBtn("던지기 힘", D.BG, 2, true, { pickRegion(true) }, { startAuto(2) }))
        ranges.add(Box.createHorizontalStrut(6))
        ranges.add(rangeBtn("누를 곳", D.BG, 1, false, { pickPoint(false) }))
        rodBtn = rangeBtn("낚싯대", D.BG, 1, false, { pickPoint(true) })
        ranges.add(Box.createHorizontalStrut(6)); ranges.add(rodBtn)
        body.add(ranges)
        body.add(D.row().apply { border = EmptyBorder(3, 0, 0, 0); add(Box.createHorizontalGlue()); add(D.label("길게 누르면 자동 · 단축키 물고기 칸 M / 던지기 힘 D", 9f, D.SUB)); add(Box.createHorizontalGlue()) })
        p.add(body)

        drag(header, panel)
        panel.contentPane = p
        panel.isAlwaysOnTop = true
        panel.focusableWindowState = false     // 패널을 눌러도 게임 창이 앞에 남게 (스페이스가 게임으로)
        panel.setSize(Dimension(260, 10)); panel.pack(); panel.setSize(260, panel.height)
        panel.setLocation(16, 16)
        panel.isVisible = true
        updateStatus()
    }

    /** 끌어서 창 옮기기 */
    private fun drag(handle: JComponent, w: Window, onTap: (() -> Unit)? = null) {
        var sx = 0; var sy = 0; var ox = 0; var oy = 0; var moved = false
        handle.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) { sx = e.xOnScreen; sy = e.yOnScreen; ox = w.x; oy = w.y; moved = false }
            override fun mouseReleased(e: MouseEvent) { if (!moved) onTap?.invoke() }
        })
        handle.addMouseMotionListener(object : MouseAdapter() {
            override fun mouseDragged(e: MouseEvent) {
                if (Math.abs(e.xOnScreen - sx) + Math.abs(e.yOnScreen - sy) > 6) moved = true
                w.setLocation(ox + e.xOnScreen - sx, oy + e.yOnScreen - sy)
            }
        })
    }

    /** 접었을 때: 작은 각진 검정 네모에 노랑으로 던진 파워 (클릭하면 펼침, 끌면 이동) */
    private fun buildBubble() {
        val v = object : JComponent() {
            override fun paintComponent(g: Graphics) {
                val g2 = g as Graphics2D
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                g2.color = D.INK; g2.fillRect(0, 0, width, height)
                val am = autoMsg
                val s = am ?: if (brain.lastPower >= 0) "${(brain.lastPower * 100).toInt()}%" else "--"
                g2.font = if (am != null) D.font(11f, true) else D.mono(15f)
                g2.color = D.YEL
                val fm = g2.fontMetrics
                g2.drawString(s, (width - fm.stringWidth(s)) / 2, (height + fm.ascent - fm.descent) / 2)
                // 오른쪽 위 작은 점: 켜져 있으면 노랑, 멈춰 있으면 회색
                g2.color = if (running) D.YEL else Color.GRAY
                g2.fillRect(width - 7, 3, 4, 4)
            }
        }
        bubble.contentPane = JPanel(BorderLayout()).apply { add(v) }
        bubble.setSize(64, 36); bubble.setLocation(16, 16)
        bubble.isAlwaysOnTop = true; bubble.focusableWindowState = false
        drag(v, bubble) { collapse(false) }
    }

    private fun collapse(on: Boolean) {
        if (on) bubble.setLocation(panel.x, panel.y) else panel.setLocation(bubble.x, bubble.y)
        panel.isVisible = !on; bubble.isVisible = on; bubble.repaint()
    }

    private fun close() {
        running = false; alive = false
        touch.forceRelease()
        save()
        try { GlobalScreen.removeNativeKeyListener(keys); GlobalScreen.unregisterNativeHook() } catch (_: Throwable) {}
        panel.dispose(); bubble.dispose(); boxes.forEach { it.dispose() }
        input.shutdown()
        home.overlay = null
        home.refresh()
        home.frame.state = Frame.NORMAL; home.frame.toFront()
    }

    private fun stateName(): String = if (!running) "멈춤" else when (brain.st) {
        Brain.St.IDLE -> "준비"
        Brain.St.JUMP -> "점프"
        Brain.St.CHARGE -> "던지는 중"
        Brain.St.THROW -> "던짐"
        Brain.St.WAIT -> "입질 기다리는 중"
        Brain.St.FIGHT -> "낚는 중"
        Brain.St.COOL -> "잡음"
        Brain.St.PAUSE -> "던지기 힘 확인 필요"
    }

    private fun updateStatus() {
        lowLag = Cfg.bool("lowLag", false)
        brain.legendMax = Cfg.int("legendPct", 40) / 100.0
        brain.centerMode = Cfg.int("centerMode", 2)
        val lOn = Cfg.bool("legendOnly", false)
        rodBtn.isVisible = lOn
        stateText.text = stateName()
        fpsText.text = "${fps}fps"
        powerText.text = if (brain.lastPower >= 0) " ${(brain.lastPower * 100).toInt()}% " else " - "
        recentText.text = brain.recentPowers.joinToString(" ") { "${(it * 100).toInt()}" }
        catchText.text = "${brain.catches}"
        gaugeText.text = gv?.let { "${(it * 100).toInt()}%" } ?: "-"
        retryText.text = "${brain.retries}"
        val warn = buildList {
            if (roi.isEmpty) add("물고기 칸 범위를 지정하세요")
            if (groi.isEmpty) add("던지기 힘 범위를 지정하세요")
            if (pressX < 0) add("누를 곳을 지정하세요")
            if (lOn && rodX < 0) add("낚싯대 칸을 안 정해서 등급 상관없이 다 낚아요")
            if (brain.gaugeProblem) add("던지기 힘을 못 찾아서 멈췄어요. 던지기 힘 범위를 다시 지정하세요")
        }
        val lines = if (note.isNotEmpty()) listOf(note) + warn else warn
        warnText.text = if (lines.isEmpty()) "" else "<html><div style='width:200px'>${lines.joinToString("<br>")}</div></html>"
        warnText.parent?.isVisible = lines.isNotEmpty()
        diagText.text = "<html>" + (if (lOn) "크기 ${if (brain.lastRatio >= 0) "${(brain.lastRatio * 100).toInt()}%" else "-"} ${brain.lastJudge} · 건너뜀 ${brain.skipped}<br>" else "") +
            (if (brain.st == Brain.St.FIGHT) "center ${(brain.centerErr * 100).toInt()}% · " else "") +
            (if (brain.recentPowers.size >= 5) "avg ${(brain.recentPowers.average() * 100).toInt()} / best ${(brain.bestAvg * 100).toInt()}<br>" else "") +
            "T ${if (brain.period > 0) brain.period.toInt().toString() else "-"} · lat ${brain.latencyMs.toInt()} · throw ${if (brain.throwMs >= 0) "%.1fs".format(brain.throwMs / 1000.0) else "-"}</html>"
        startBtn.text = if (running) "정지" else "시작"
        startBtn.fill = if (running) D.INK else D.YEL
        startBtn.foreground = if (running) Color.WHITE else D.INK
        startBtn.repaint()
        if (panel.isVisible) { panel.pack(); panel.setSize(260, panel.height) }
    }

    // ---- 저장 (모바일과 같은 값) ----
    private fun load() {
        brain.trackW = Cfg.int("trackW", 0)
        brain.frozen = Cfg.bool("frozen", false)
        brain.power = 100
        brain.latencyMs = Cfg.float("lat5", 80f).toDouble()
        brain.peak = Cfg.float("gpeak5", -1f).toDouble()
        brain.period = Cfg.float("gper5", -1f).toDouble()
        brain.rise = Cfg.float("grise5", -1f).toDouble()
        brain.goodLat = Cfg.float("goodLat5", -1f).toDouble()
        brain.goodPeriod = Cfg.float("goodPer5", -1f).toDouble()
        brain.goodRise = Cfg.float("goodRise5", -1f).toDouble()
        brain.periodN = Cfg.int("perN5", 0)
        Detector.wt = 215
    }

    private fun save() {
        Cfg.put("l", roi.x); Cfg.put("t", roi.y); Cfg.put("w", roi.width); Cfg.put("h", roi.height)
        Cfg.put("gl", groi.x); Cfg.put("gt", groi.y); Cfg.put("gw", groi.width); Cfg.put("gh", groi.height)
        Cfg.put("px", pressX); Cfg.put("py", pressY); Cfg.put("rx", rodX); Cfg.put("ry", rodY)
        Cfg.put("trackW", brain.trackW); Cfg.put("lat5", brain.latencyMs.toFloat())
        if (brain.recentPowers.isNotEmpty()) Cfg.put("avgPow5", brain.recentPowers.average().toFloat())
        Cfg.put("catches", baseCatches + brain.catches)
        Cfg.put("gpeak5", brain.peak.toFloat()); Cfg.put("gper5", brain.period.toFloat()); Cfg.put("grise5", brain.rise.toFloat())
        Cfg.put("goodLat5", brain.goodLat.toFloat()); Cfg.put("goodPer5", brain.goodPeriod.toFloat()); Cfg.put("goodRise5", brain.goodRise.toFloat())
        Cfg.put("perN5", brain.periodN)
        Cfg.save()
    }

    private fun restartLogic() {
        touch.release()
        synchronized(brain) { brain.reset(nowMs()) }
        last = null; gv = null
    }

    // ---- 분석 반복 (모바일의 onFrame) ----
    private fun loop() {
        var frameNo = 0L; var fcnt = 0; var fAt = nowMs(); var savedAt = 0L; var savedCatches = 0
        while (alive) {
            val t0 = nowMs()
            try {
                if (autoMode != 0) autoStep(t0)
                val idle = !running
                frameNo++
                val barChecked = idle || brain.needBar() || frameNo % 3 == 0L
                last = if (!roi.isEmpty && barChecked) grab(roi)?.let { (r, a) ->
                    lastCap = r
                    Detector.detect(a, r.width, r.height)?.let { it.copy(fishX = it.fishX + r.x, pillL = it.pillL + r.x, pillR = it.pillR + r.x, cy = it.cy + r.y) }
                } else null
                gv = if (!groi.isEmpty && (idle || brain.needGauge() || (brain.st == Brain.St.WAIT && frameNo % 5 == 0L)))
                    grab(groi)?.let { (r, a) -> Detector.gauge(a, r.width, r.height) } else null
                fcnt++
                val now = nowMs()
                if (now - fAt >= 1000) { fps = fcnt; fcnt = 0; fAt = now }
                if ((brain.changed || brain.catches != savedCatches) && now - savedAt > 2000) {
                    brain.changed = false; savedCatches = brain.catches; savedAt = now
                    SwingUtilities.invokeLater { save() }
                }
                if (running) synchronized(brain) { brain.step(t0, last, gv, touch, barChecked) }
            } catch (e: Exception) {
                note = "오류: ${e.message?.take(40)}"
            }
            // 초당 최대 60번, 렉 줄이기면 20번
            val target = if (lowLag) 50 else 16
            val dt = nowMs() - t0
            if (dt < target) Thread.sleep(target - dt)
        }
    }

    // ---- 범위 자동 맞추기 ----
    @Volatile private var autoMode = 0
    private var autoUntil = 0L; private var autoN = 0
    private var gFinder: AutoFind.GaugeFinder? = null

    private fun startAuto(mode: Int) {
        boxes.forEach { it.isVisible = false }   // 범위 상자가 화면에 찍혀 헷갈리지 않게
        collapse(true)
        autoMsg = "찾는중"; bubble.repaint()
        gFinder = null; autoN = 0; autoUntil = nowMs() + 15000; autoMode = mode
    }

    /** 화면 전체를 분석 해상도로. 내 작은 상자 자리는 회색으로 가림 */
    private fun fullFrame(): Pair<Rectangle, IntArray>? {
        val (r, a) = grab(Rectangle(0, 0, screen.width, screen.height)) ?: return null
        val x0 = maxOf(0, (bubble.x * SCALE).toInt() - 2); val y0 = maxOf(0, (bubble.y * SCALE).toInt() - 2)
        val x1 = minOf(r.width - 1, ((bubble.x + bubble.width) * SCALE).toInt() + 2); val y1 = minOf(r.height - 1, ((bubble.y + bubble.height) * SCALE).toInt() + 2)
        for (y in y0..y1) for (x in x0..x1) a[y * r.width + x] = 0x808080
        return r to a.copyOf()
    }

    private fun autoStep(now: Long) {
        val mode = autoMode
        if (now > autoUntil) { finishAuto(mode, null); return }
        autoN++
        val (r, a) = fullFrame() ?: return
        val found: AutoFind.Box? = if (mode == 1) {
            if (autoN % 4 != 1) return
            AutoFind.findBar(a, r.width, r.height)
        } else {
            val gf = gFinder ?: AutoFind.GaugeFinder(r.width, r.height).also { gFinder = it }
            gf.feed(a)
            if (autoN >= 20 && autoN % 10 == 0) gf.result() else null
        }
        if (found != null) finishAuto(mode, found)
    }

    private fun finishAuto(mode: Int, b: AutoFind.Box?) {
        autoMode = 0; gFinder = null
        val r = b?.let { Rectangle((it.left / SCALE).toInt(), (it.top / SCALE).toInt(), ((it.right - it.left + 1) / SCALE).toInt(), ((it.bottom - it.top + 1) / SCALE).toInt()) }
        SwingUtilities.invokeLater {
            val name = if (mode == 1) "물고기 칸" else "던지기 힘"
            if (r != null) {
                synchronized(brain) { if (mode == 1) { roi = r; brain.forgetTrack() } else { groi = r; brain.forgetGauge() }; if (running) brain.reset(nowMs()) }
                save()
                autoMsg = "완료"; note = "$name 범위를 자동으로 맞췄어요"
            } else {
                autoMsg = "못찾음"
                note = "$name 을 15초 안에 못 찾았어요. ${if (mode == 1) "물고기 칸이 보일 때" else "던지기 힘 막대가 오르내릴 때"} 다시 길게 누르세요"
            }
            showBoxes(); bubble.repaint(); updateStatus()
            Timer(2000) { autoMsg = null; bubble.repaint(); if (!running) collapse(false) }.apply { isRepeats = false; start() }
            Timer(10000) { note = ""; updateStatus() }.apply { isRepeats = false; start() }
        }
    }

    // ---- 범위 상자 (클릭은 게임으로 통과되게 투명 창, 범위 바깥에 그림) ----
    private val boxes = mutableListOf<JWindow>()
    private fun showBoxes() {
        boxes.forEach { it.dispose() }; boxes.clear()
        for ((area, isGauge) in listOf(roi to false, groi to true)) {
            if (area.isEmpty) continue
            val col = if (isGauge) Color.WHITE else Color(250, 204, 21)
            val m = 4; val top = 22; val bottom = 12
            val w = JWindow()
            w.background = Color(0, 0, 0, 0)
            val bw = maxOf(area.width + m * 2, 150)
            val v = object : JComponent() {
                override fun paintComponent(g: Graphics) {
                    val g2 = g as Graphics2D
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    val y0 = top; val y1 = top + area.height + m * 2
                    g2.color = col
                    g2.stroke = if (isGauge) BasicStroke(3f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(6f, 4f), 0f) else BasicStroke(3f)
                    g2.drawRect(1, y0 + 1, area.width + m * 2 - 3, y1 - y0 - 3)
                    val msg = if (isGauge) "던지기 힘 " + (gv?.let { "${(it * 100).toInt()}%" } ?: "못 찾음")
                    else if (last != null) "물고기 칸 인식됨" else "물고기 칸 없음"
                    g2.font = D.font(11f, true)
                    val tw = g2.fontMetrics.stringWidth(msg)
                    g2.color = Color.WHITE; g2.fillRect(0, 0, tw + 12, top - 3)
                    g2.color = D.INK; g2.drawString(msg, 6, top - 8)
                    // 아래: 인식한 작은 칸(노랑 줄)과 물고기(검은 점)
                    val b = last
                    if (!isGauge && b != null) {
                        fun sx(capX: Int) = (capX / SCALE - (area.x - m)).toInt()
                        val ly = y1 + 5
                        g2.color = D.YEL; g2.stroke = BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                        g2.drawLine(sx(b.pillL), ly, sx(b.pillR), ly)
                        g2.color = D.INK; g2.fillOval(sx(b.fishX) - 4, ly - 4, 8, 8)
                    }
                }
            }
            v.isOpaque = false
            w.contentPane = JPanel(BorderLayout()).apply { isOpaque = false; add(v) }
            w.setBounds(area.x - m, area.y - m - top, bw, area.height + m * 2 + top + bottom)
            w.isAlwaysOnTop = true; w.focusableWindowState = false
            w.isVisible = true
            boxes.add(w)
        }
        panel.toFront(); if (bubble.isVisible) bubble.toFront()
    }

    // ---- 화면에서 드래그로 범위 지정 / 클릭으로 위치 지정 ----
    private fun pickerWindow(msg: String, painter: (Graphics2D) -> Unit): Pair<JWindow, JComponent> {
        val w = JWindow()
        w.background = Color(0, 0, 0, 70)
        val v = object : JComponent() {
            override fun paintComponent(g: Graphics) {
                val g2 = g as Graphics2D
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.font = D.font(15f, true)
                val tw = g2.fontMetrics.stringWidth(msg)
                g2.color = Color.WHITE; g2.fillRect(16, 16, tw + 28, 40)
                g2.color = D.INK; g2.drawString(msg, 30, 42)
                painter(g2)
            }
        }
        w.contentPane = JPanel(BorderLayout()).apply { isOpaque = false; add(v) }
        w.setBounds(0, 0, screen.width, screen.height)
        w.isAlwaysOnTop = true
        return w to v
    }

    private fun pickRegion(gauge: Boolean) {
        if (running) return
        panel.isVisible = false; boxes.forEach { it.isVisible = false }
        var x0 = 0; var y0 = 0; var x1 = 0; var y1 = 0
        val col = if (gauge) Color.WHITE else Color(250, 204, 21)
        val msg = if (gauge) "던지기 힘 막대만 드래그로 감싸세요 (숫자 빼고) · 오른쪽 클릭: 취소" else "물고기 칸 전체를 드래그로 넉넉히 감싸세요 · 오른쪽 클릭: 취소"
        val (w, v) = pickerWindow(msg) { g ->
            g.color = col
            g.stroke = BasicStroke(2.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(8f, 5f), 0f)
            g.drawRect(minOf(x0, x1), minOf(y0, y1), Math.abs(x1 - x0), Math.abs(y1 - y0))
        }
        fun done() { w.dispose(); panel.isVisible = true; showBoxes(); updateStatus() }
        v.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) { if (SwingUtilities.isRightMouseButton(e)) { done(); return }; x0 = e.xOnScreen; y0 = e.yOnScreen; x1 = x0; y1 = y0 }
            override fun mouseReleased(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                x1 = e.xOnScreen; y1 = e.yOnScreen
                val r = Rectangle(minOf(x0, x1), minOf(y0, y1), Math.abs(x1 - x0), Math.abs(y1 - y0))
                if (r.width > 6 && r.height > 8) {
                    synchronized(brain) { if (gauge) { groi = r; brain.forgetGauge() } else { roi = r; brain.forgetTrack() } }
                    save()
                }
                done()
            }
        })
        v.addMouseMotionListener(object : MouseAdapter() { override fun mouseDragged(e: MouseEvent) { x1 = e.xOnScreen; y1 = e.yOnScreen; v.repaint() } })
        w.isVisible = true
    }

    /** false: 누를 곳, true: 낚싯대 칸 */
    private fun pickPoint(rod: Boolean) {
        if (running) return
        panel.isVisible = false
        val msg = if (rod) "게임의 낚싯대 칸을 클릭하세요 · 오른쪽 클릭: 취소" else "누를 곳을 클릭하세요 (버튼 없는 빈 곳) · 오른쪽 클릭: 취소"
        val (w, v) = pickerWindow(msg) { }
        v.addMouseListener(object : MouseAdapter() {
            override fun mouseReleased(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    if (rod) { rodX = e.xOnScreen; rodY = e.yOnScreen } else { pressX = e.xOnScreen; pressY = e.yOnScreen }
                    save()
                }
                w.dispose(); panel.isVisible = true; updateStatus()
            }
        })
        w.isVisible = true
    }

    // ---- 전역 단축키: M = 물고기 칸 자동, D = 던지기 힘 자동 (멈춰 있을 때만) ----
    private val keys = object : NativeKeyListener {
        override fun nativeKeyPressed(e: NativeKeyEvent) {
            if (running || autoMode != 0) return
            when (e.keyCode) {
                NativeKeyEvent.VC_M -> SwingUtilities.invokeLater { startAuto(1) }
                NativeKeyEvent.VC_D -> SwingUtilities.invokeLater { startAuto(2) }
            }
        }
    }
    private fun hookKeys() {
        try {
            java.util.logging.Logger.getLogger(GlobalScreen::class.java.packageName).apply { level = java.util.logging.Level.OFF; useParentHandlers = false }
            GlobalScreen.registerNativeHook()
            GlobalScreen.addNativeKeyListener(keys)
        } catch (e: Throwable) { note = "단축키(D·M)를 못 켰어요: ${e.message?.take(30)}" }
    }

    // 모든 값이 준비된 뒤에 시작 (선언 순서 때문에 맨 끝에 둠)
    init {
        hookKeys()
        load()
        buildPanel(); buildBubble()
        showBoxes()
        Thread({ loop() }, "fish-loop").apply { isDaemon = true; start() }
        Timer(500) { updateStatus(); bubble.repaint(); boxes.forEach { it.repaint() } }.start()
    }
}
