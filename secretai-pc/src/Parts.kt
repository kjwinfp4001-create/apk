package com.example.secretai

import java.awt.*
import java.awt.event.*
import java.awt.geom.*
import javax.swing.*
import javax.swing.text.*

/** 색과 글꼴. 윈도우 설정이 어두우면 어둡게 */
object Look {
    val dark = System.getProperty("secretai.dark")?.toBoolean() ?: try { ProcessBuilder("reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "/v", "AppsUseLightTheme").start().inputStream.readBytes().decodeToString().contains("0x0") } catch (e: Exception) { false }
    private fun c(l: Int, d: Int) = Color(if (dark) d else l)
    val bg = c(0xFFFFFF, 0x1C1C1C); val ink = c(0x111111, 0xF1F1F1); val soft = c(0xF1F1F1, 0x2C2C2C); val side = c(0xF8F8F8, 0x131313); val line = c(0xDCDCDC, 0x3D3D3D); val mute = c(0x666666, 0xA8A8A8); val red = c(0xC9271B, 0xFF7565)
    private val all = GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toSet()
    private val family = listOf("Malgun Gothic", "맑은 고딕", "Noto Sans CJK KR", "Noto Sans KR").firstOrNull { it in all } ?: Font.SANS_SERIF
    val mono = listOf("Consolas", "D2Coding", "DejaVu Sans Mono").firstOrNull { it in all } ?: Font.MONOSPACED
    fun f(size: Int, bold: Boolean = false) = Font(family, if (bold) Font.BOLD else Font.PLAIN, size)
}
fun smooth(g: Graphics) = (g as Graphics2D).apply { setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE); setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB) }

/** 선 아이콘. 폰 앱과 같은 그림 (M H V L Z와 원만) */
class Pic(path: String, private val size: Int, private val ring: Boolean = false) {
    private val p = Path2D.Double().apply {
        var x = 0.0; var y = 0.0; var sx = 0.0; var sy = 0.0
        Regex("([MHVLZ])([^MHVLZ]*)").findAll(path).forEach { m -> val n = Regex("-?[\\d.]+").findAll(m.groupValues[2]).map { it.value.toDouble() }.toList()
            when (m.groupValues[1]) { "M" -> { x = n[0]; y = n[1]; sx = x; sy = y; moveTo(x, y); n.drop(2).chunked(2).forEach { x = it[0]; y = it[1]; lineTo(x, y) } }; "H" -> { x = n[0]; lineTo(x, y) }; "V" -> { y = n[0]; lineTo(x, y) }; "L" -> n.chunked(2).forEach { x = it[0]; y = it[1]; lineTo(x, y) }; "Z" -> { closePath(); x = sx; y = sy } } } }
    fun draw(g0: Graphics, cx: Int, cy: Int, c: Color, px: Int = size) { val g = smooth(g0.create()); g.translate(cx - px / 2.0, cy - px / 2.0); g.scale(px / size.toDouble(), px / size.toDouble()); g.color = c; g.stroke = BasicStroke(1.9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND); g.draw(p); if (ring) g.draw(Ellipse2D.Double(3.0, 3.0, 16.0, 16.0)); g.dispose() }
}
object Pics {
    val new = Pic("M12,5H5V19H19V12M10,14L11,10L18.5,2.5L21.5,5.5L14,13Z", 24); val plus = Pic("M10,3V17M3,10H17", 20); val minus = Pic("M3,10H17", 20); val swap = Pic("M3,7H16L12,3M17,13H4L8,17", 20)
    val send = Pic("M11,19V4M5,10L11,4L17,10", 22); val stop = Pic("M7,7H15V15H7Z", 22); val back = Pic("M15,5L8,12L15,19", 24); val close = Pic("M4,4L14,14M14,4L4,14", 18)
    val learn = Pic("M4,18V11M11,18V4M18,18V13", 22); val trash = Pic("M4,6H18M8,6V3H14V6M6,6L7,19H15L16,6", 22); val file = Pic("M6,3H13L17,7V19H6ZM13,3V7H17", 22); val time = Pic("M11,7V11L14,13", 22, true); val wall = Pic("M4,4H18V18H4ZM4,9H18M4,13.5H18M11,4V9M8,9V13.5M14,9V13.5M11,13.5V18", 22); val copy = Pic("M7,7H17V17H7ZM3,13V3H13", 20)
    /** 앱 그림: 휘어진 더하기로 갈라진 말풍선 */
    fun mark(g0: Graphics, x: Double, y: Double, s: Double, ink: Color, bg: Color) { val g = smooth(g0.create()); g.translate(x, y); g.scale(s / 104, s / 104); g.color = ink
        g.fill(Ellipse2D.Double(16.0, 15.0, 72.0, 72.0)); g.fill(Path2D.Double().apply { moveTo(34.0, 82.0); lineTo(15.0, 89.0); lineTo(22.0, 70.0); closePath() }); g.color = bg; g.stroke = BasicStroke(6.5f)
        val c = Path2D.Double().apply { moveTo(52.0, 51.0); curveTo(52.0, 37.0, 60.0, 29.0, 65.0, 12.0) }; repeat(4) { g.draw(c); g.rotate(Math.PI / 2, 52.0, 51.0) }; g.dispose() }
}

private const val LINE = 1.25f
/** 여러 줄 글. 폭을 정해 주면 높이를 스스로 맞춤. **굵게**, * 목록, ```코드``` 를 보기 좋게 */
class Rich(size: Int = 16, private val color: Color = Look.ink, center: Boolean = false, bold: Boolean = false) : JTextPane() {
    private val base = SimpleAttributeSet().apply { val f = Look.f(size); StyleConstants.setFontFamily(this, f.family); StyleConstants.setFontSize(this, size); StyleConstants.setForeground(this, color); StyleConstants.setBold(this, bold) }
    private val strong = SimpleAttributeSet(base).apply { StyleConstants.setBold(this, true) }
    private val code = SimpleAttributeSet(base).apply { StyleConstants.setFontFamily(this, Look.mono); StyleConstants.setFontSize(this, size - 1); StyleConstants.setBackground(this, Look.soft) }
    private val para = SimpleAttributeSet().apply { StyleConstants.setLineSpacing(this, LINE - 1); if (center) StyleConstants.setAlignment(this, StyleConstants.ALIGN_CENTER) }
    private var now: String? = null
    init { isEditable = false; isOpaque = false; border = null; margin = Insets(0, 0, 0, 0); selectionColor = if (Look.dark) Color(0x4A4A4A) else Color(0xCFCFCF); selectedTextColor = Look.ink; putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true)
        (caret as? DefaultCaret)?.updatePolicy = DefaultCaret.NEVER_UPDATE
        componentPopupMenu = JPopupMenu().apply { add(JMenuItem("복사").apply { addActionListener { if (selectedText == null) selectAll(); copy() } }) } }
    fun show(s: String, plain: Boolean = false): Rich { if (s == now) return this; now = s; val d = DefaultStyledDocument(); fun add(t: String, a: AttributeSet) = d.insertString(d.length, t, a)
        if (plain) add(s, base) else s.split("```").forEachIndexed { i, part -> if (i % 2 == 1) add(part.substringAfter('\n', part).trimEnd('\n'), code) else {
            val t = part.trim('\n').lines().joinToString("\n") { it.replace(Regex("^\\s*[*-]\\s+"), "• ").replace(Regex("^#+\\s*(.*)$"), "**$1**") }; if (i > 0 && t.isNotEmpty()) add("\n", base); var k = 0
            Regex("\\*\\*(.+?)\\*\\*|`([^`\n]+)`").findAll(t).forEach { m -> add(t.substring(k, m.range.first), base); if (m.groupValues[1].isNotEmpty()) add(m.groupValues[1], strong) else add(m.groupValues[2], code); k = m.range.last + 1 }
            add(t.substring(k), base); if (i < s.split("```").size - 1 && t.isNotEmpty()) add("\n", base) } }
        d.setParagraphAttributes(0, d.length, para, false); document = d; return this }
    override fun paintComponent(g: Graphics) { smooth(g); super.paintComponent(g) }
    fun high(w: Int): Int { setSize(w, 30000); return preferredSize.height }
    fun natural(): Int { val m = getFontMetrics(Look.f(StyleConstants.getFontSize(base), StyleConstants.isBold(base))); return (now ?: "").lines().maxOf { m.stringWidth(it) } + 6 }
}
fun label(s: String, size: Int = 15, c: Color = Look.ink, bold: Boolean = false) = object : JLabel(s) { override fun paintComponent(g: Graphics) { smooth(g); super.paintComponent(g) } }.apply { font = Look.f(size, bold); foreground = c }

/** 둥근 바탕 */
open class Box(private val fill: Color?, private val r: Int, private val edge: Color? = null) : JPanel(null) {
    init { isOpaque = false }
    override fun paintComponent(g0: Graphics) { val g = smooth(g0); val s = RoundRectangle2D.Double(.5, .5, width - 1.0, height - 1.0, r * 2.0, r * 2.0); fill?.let { g.color = it; g.fill(s) }; edge?.let { g.color = it; g.draw(s) } }
}
abstract class Press(name: String, f: () -> Unit) : JButton() {
    init { this.name = name; getAccessibleContext().accessibleName = name; isContentAreaFilled = false; isBorderPainted = false; isOpaque = false; isFocusPainted = false; border = null; cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR); addActionListener { f() } }
    protected fun focus(g: Graphics2D, r: Int) { if (isFocusOwner && FocusByKey.on) { g.color = Look.ink; g.stroke = BasicStroke(1.6f); g.draw(RoundRectangle2D.Double(1.0, 1.0, width - 2.0, height - 2.0, r * 2.0, r * 2.0)) } }
}
/** 키보드로 옮겨 다닐 때만 초점 테두리를 보임 */
object FocusByKey { var on = false; init { Toolkit.getDefaultToolkit().addAWTEventListener({ e -> if (e is KeyEvent && e.keyCode == KeyEvent.VK_TAB) on = true else if (e is MouseEvent && e.id == MouseEvent.MOUSE_PRESSED) on = false }, AWTEvent.KEY_EVENT_MASK or AWTEvent.MOUSE_EVENT_MASK) } }
/** 글자 단추. kind 0 테두리, 1 까만, 2 빨강 */
class Pill(private val s: String, private val kind: Int = 0, private val high: Int = 46, f: () -> Unit) : Press(s, f) {
    override fun getPreferredSize() = Dimension(getFontMetrics(Look.f(15, true)).stringWidth(s) + 40, high)
    override fun paintComponent(g0: Graphics) { val g = smooth(g0); val r = height / 2; val b = RoundRectangle2D.Double(.5, .5, width - 1.0, height - 1.0, r * 2.0, r * 2.0); g.color = if (kind == 1) Look.ink else if (model.isRollover) Look.soft else Look.bg; g.fill(b); if (kind != 1) { g.color = Look.line; g.draw(b) }
        g.font = Look.f(15, kind != 0 || high > 40); g.color = when (kind) { 1 -> Look.bg; 2 -> Look.red; else -> Look.ink }; val m = g.fontMetrics; g.drawString(s, (width - m.stringWidth(s)) / 2, (height - m.height) / 2 + m.ascent); focus(g, r) }
}
/** 그림 단추 */
class Tap(private var pic: Pic, name: String, private val size: Int = 38, private val px: Int = 20, private val on: Boolean = false, private val color: Color = Look.mute, f: () -> Unit) : Press(name, f) {
    init { toolTipText = name }
    override fun getPreferredSize() = Dimension(size, size)
    fun set(p: Pic, n: String) { pic = p; name = n; toolTipText = n; getAccessibleContext().accessibleName = n; repaint() }
    override fun paintComponent(g0: Graphics) { val g = smooth(g0); val c = Ellipse2D.Double((width - size) / 2.0, (height - size) / 2.0, size.toDouble(), size.toDouble()); if (on) { g.color = Look.ink; g.fill(c) } else if (model.isRollover) { g.color = Look.soft; g.fill(c) }
        pic.draw(g, width / 2, height / 2, if (!isEnabled) Look.line else if (on) Look.bg else color, px); focus(g, size / 2) }
}
/** 왼쪽 메뉴 한 줄 */
class Item(private val pic: Pic?, private val s: String, private val color: Color = Look.ink, f: () -> Unit) : Press(s, f) {
    var value = ""; var picked = false; var tail = 0   // tail = 오른쪽 단추 자리
    override fun getPreferredSize() = Dimension(100, 42)
    override fun paintComponent(g0: Graphics) { val g = smooth(g0); if (picked || model.isRollover) { g.color = if (picked || Look.dark) Look.soft else Color(0xEFEFEF); g.fill(RoundRectangle2D.Double(0.0, 0.0, width.toDouble(), height.toDouble(), 20.0, 20.0)) }
        var x = 12; pic?.let { it.draw(g, 22, height / 2, color, 20); x = 42 }; g.font = Look.f(15); val m = g.fontMetrics; val y = (height - m.height) / 2 + m.ascent; var right = width - 12 - tail
        if (value.isNotEmpty()) { g.color = Look.mute; g.font = Look.f(13); val v = cut(value, g.fontMetrics, 120); right -= g.fontMetrics.stringWidth(v); g.drawString(v, right, y); right -= 8 }
        g.font = Look.f(15); g.color = color; g.drawString(cut(s, m, right - x), x, y); focus(g, 10) }
}
fun cut(s: String, m: FontMetrics, w: Int): String { if (m.stringWidth(s) <= w) return s; var n = s.length; while (n > 0 && m.stringWidth(s.substring(0, n) + "…") > w) n--; return s.substring(0, n) + "…" }
/** 막대. mid면 가운데서 양쪽으로 */
class Bar(private val mid: Boolean) : JComponent() {
    private var v = 0.0; fun to(x: Double) { v = x; repaint() }
    override fun getPreferredSize() = Dimension(100, if (mid) 18 else 10)
    override fun paintComponent(g: Graphics) { val a = if (mid) 4 else 0; g.color = Look.soft; g.fillRect(0, a, width, height - 2 * a); g.color = Look.ink; val h = width / 2
        if (mid) { val w = (Math.abs(v) * h).toInt(); g.fillRect(if (v < 0) h - w else h, a, w, height - 2 * a); g.color = Look.mute; g.fillRect(h - 1, 0, 2, height) } else g.fillRect(0, 0, (width * v).toInt(), height) }
}
class Dot : JComponent() { private var dim = false; fun blink() { dim = !dim; repaint() }; override fun getPreferredSize() = Dimension(13, 13); override fun paintComponent(g0: Graphics) { val g = smooth(g0); g.color = if (dim) Look.line else Look.ink; g.fill(Ellipse2D.Double(0.0, (height - 12) / 2.0, 12.0, 12.0)) } }

/** 위에서 아래로 쌓는 칸. 가운데 최대 폭(wide)까지만 쓰고, 글은 폭에 맞춰 높이를 잡음 */
class Col(private val wide: Int = 720, private val pad: Insets = Insets(0, 0, 0, 0), private val middle: Boolean = false) : JPanel(null), Scrollable {
    private val gaps = HashMap<Component, Int>(); private val right = HashSet<Component>()
    init { isOpaque = false }
    fun put(c: Component, gap: Int = 0, toRight: Boolean = false): Col { gaps[c] = gap; if (toRight) right.add(c); add(c); return this }
    fun clear() { removeAll(); gaps.clear(); right.clear() }
    private fun run(w: Int, move: Boolean): Int { val cw = minOf(wide, w - pad.left - pad.right).coerceAtLeast(40); val x0 = (w - cw) / 2; var y = pad.top; val spots = ArrayList<Pair<Component, Rectangle>>()
        for (c in components) { if (!c.isVisible) continue; y += gaps[c] ?: 0; var x = x0; var iw = cw
            val h = when (c) { is Rich -> c.high(cw); is Bubble -> { iw = c.wide(cw * 3 / 4); if (c in right) x = x0 + cw - iw; c.high(iw) }; is Col -> c.run(cw, false); is Flow -> c.high(cw); else -> c.preferredSize.height }
            spots.add(c to Rectangle(x, y, iw, h)); y += h }
        if (move) { val push = if (middle) maxOf(0, (height - y - pad.bottom) / 2) else 0; spots.forEach { (c, r) -> r.y += push; c.bounds = r; if (c is Container) c.doLayout() } }
        return y + pad.bottom }
    fun high(w: Int) = run(w, false)
    override fun doLayout() { run(width, true) }
    override fun getPreferredSize() = Dimension(minOf(wide, 400), run(if (width > 0) width else (parent?.width ?: 400), false))
    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
    override fun getScrollableUnitIncrement(r: Rectangle, o: Int, d: Int) = 24
    override fun getScrollableBlockIncrement(r: Rectangle, o: Int, d: Int) = r.height - 40
    override fun getScrollableTracksViewportWidth() = true
    override fun getScrollableTracksViewportHeight() = (parent?.height ?: 0) > preferredSize.height
}
/** 내 말풍선 */
class Bubble(s: String) : Box(Look.soft, 20) {
    private val t = Rich().show(s, true); init { add(t) }
    fun wide(max: Int) = minOf(max, t.natural() + 34); fun high(w: Int) = t.high(w - 32) + 20
    override fun doLayout() { t.setBounds(16, 9, width - 32, height - 18) }
}
/** 옆으로 늘어놓는 칸. fill이면 폭을 똑같이 나눔, center면 가운데 */
class Flow(private val gap: Int = 8, private val fill: Boolean = false, private val center: Boolean = false, vararg c: Component) : JPanel(null) {
    init { isOpaque = false; c.forEach { add(it) } }
    private fun tall() = components.filter { it.isVisible }.maxOfOrNull { it.preferredSize.height } ?: 0
    fun high(w: Int) = tall()
    override fun getPreferredSize() = Dimension(components.filter { it.isVisible }.sumOf { it.preferredSize.width + gap } - gap, tall())
    override fun doLayout() { val v = components.filter { it.isVisible }; if (v.isEmpty()) return; if (fill) { val w = (width - gap * (v.size - 1)) / v.size; v.forEachIndexed { i, c -> c.setBounds(i * (w + gap), 0, w, height) } }
        else { var x = if (center) (width - preferredSize.width) / 2 else 0; v.forEach { val p = it.preferredSize; it.setBounds(x, (height - p.height) / 2, minOf(p.width, width - x), p.height); x += p.width + gap } } }
}
fun scroll(c: Component) = JScrollPane(c, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER).apply { border = null; isOpaque = false; viewport.isOpaque = false; verticalScrollBar.unitIncrement = 24; verticalScrollBar.preferredSize = Dimension(10, 0); verticalScrollBar.isOpaque = false
    verticalScrollBar.setUI(object : javax.swing.plaf.basic.BasicScrollBarUI() { private fun none() = JButton().apply { preferredSize = Dimension(0, 0) }; override fun createDecreaseButton(o: Int) = none(); override fun createIncreaseButton(o: Int) = none(); override fun paintTrack(g: Graphics, c: JComponent, r: Rectangle) {}
        override fun paintThumb(g: Graphics, c: JComponent, r: Rectangle) { smooth(g); g.color = Look.line; g.fillRoundRect(r.x + 2, r.y + 2, 6, r.height - 4, 6, 6) } }) }
