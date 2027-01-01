package com.example.secretai

import java.awt.*
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.event.*
import java.awt.image.BufferedImage
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption.*
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

private class Offer(val name: String, val size: String, val need: Int, val about: String, val url: String)
private val OFFERS = listOf(
    Offer("Gemma 3 1B", "806MB", 4, "가볍고 빠름, 잡담용", "https://huggingface.co/ggml-org/gemma-3-1b-it-GGUF/resolve/main/gemma-3-1b-it-Q4_K_M.gguf?download=true"),
    Offer("Gemma 3 4B", "2.5GB", 8, "1B보다 훨씬 똑똑함", "https://huggingface.co/ggml-org/gemma-3-4b-it-GGUF/resolve/main/gemma-3-4b-it-Q4_K_M.gguf?download=true"),
    Offer("Qwen2.5 Coder 7B", "4.7GB", 16, "간단한 코딩용", "https://huggingface.co/Qwen/Qwen2.5-Coder-7B-Instruct-GGUF/resolve/main/qwen2.5-coder-7b-instruct-q4_k_m.gguf?download=true"))

class Window : JFrame("비밀 AI") {
    private val B = Brain
    private val log = Col(740, Insets(8, 28, 20, 28)); private val sheet = scroll(log); private val hello = Col(740, Insets(0, 28, 40, 28), true)
    private val say = object : JTextArea() { override fun paintComponent(g: Graphics) { smooth(g); super.paintComponent(g); if (text.isEmpty()) { g.font = font; g.color = Look.mute; g.drawString("비밀 AI에게 말하기", insets.left, insets.top + g.fontMetrics.ascent) } } }
    private val go = Tap(Pics.send, "보내기", 44, 20, true) { if (B.busy != null) B.halt() else send() }
    private val sub = label("", 13, Look.mute); private val list = Col(400); private val cards = CardLayout(); private val pages = JPanel(cards)
    private val cLearn = Item(Pics.learn, "배운 것") { page = "learn"; draw() }; private val cTime = Item(Pics.time, "최대 답변 시간") { times() }; private val cTwo = Item(Pics.swap, "답 2개 중 고르기 (느림)") { B.two = !B.two; draw() }
    private val cModel = Item(Pics.file, "AI 모델") { shelf() }; private val cWall = Item(Pics.wall, "인터넷 막기") { wall() }
    private val slow = Box(Look.bg, 18, Look.line); private val slowText = Rich(14, Look.mute)
    private val learn = Col(640, Insets(16, 28, 30, 28)); private val first = Col(560, Insets(20, 28, 30, 28), true)
    private var page = "talk"; private var change = false; private var oops = ""; private var said: Pair<Line, String>? = null
    private var draft: Rich? = null; private var doing: JLabel? = null; private var dot: Dot? = null; private var wait: Rich? = null
    private val veil = object : JPanel(null) { init { isOpaque = false; isVisible = false; addMouseListener(object : MouseAdapter() { override fun mousePressed(e: MouseEvent) { if (components.none { it.bounds.contains(e.point) }) shut() } }) }
        override fun paintComponent(g: Graphics) { g.color = Color(0, 0, 0, 120); g.fillRect(0, 0, width, height) }
        override fun doLayout() { components.forEach { c -> val w = minOf(400, width - 60); val b = (c as Box).getComponent(0) as Col; val h = minOf(b.high(w - 44) + 44, height - 40); c.setBounds((width - w) / 2, (height - h) / 2, w, h); b.setBounds(22, 22, w - 44, h - 44); b.doLayout() } } }

    init {
        iconImages = listOf(16, 24, 32, 48, 64, 128, 256).map { s -> BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB).also { val g = smooth(it.createGraphics()); g.color = Color.WHITE; g.fillRoundRect(0, 0, s, s, s / 3, s / 3); Pics.mark(g, s * .04, s * .04, s * .92, Color(0x111111), Color.WHITE); g.dispose() } }
        contentPane.background = Look.bg; contentPane.layout = BorderLayout(); contentPane.add(sidebar(), BorderLayout.WEST)
        pages.isOpaque = false; pages.add(talk(), "talk"); pages.add(framed("배운 것", "이 PC 안에만 저장", scroll(learn)), "learn"); pages.add(scroll(first), "first"); contentPane.add(pages, BorderLayout.CENTER)
        glassPane = veil; minimumSize = Dimension(760, 560); GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds.let { size = Dimension(minOf(1020, it.width - 20), minOf(760, it.height - 20)) }; setLocationRelativeTo(null)
        defaultCloseOperation = DO_NOTHING_ON_CLOSE; addWindowListener(object : WindowAdapter() { override fun windowClosing(e: WindowEvent) { isVisible = false; B.close(); dispose(); Runtime.getRuntime().halt(0) } })
        transferHandler = object : TransferHandler() { override fun canImport(s: TransferSupport) = s.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
            override fun importData(s: TransferSupport): Boolean { @Suppress("UNCHECKED_CAST") val f = (s.transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<File>).firstOrNull() ?: return false; put(f); return true } }
        rootPane.registerKeyboardAction({ shut() }, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW)
        rootPane.registerKeyboardAction({ fresh() }, KeyStroke.getKeyStroke(KeyEvent.VK_N, InputEvent.CTRL_DOWN_MASK), JComponent.WHEN_IN_FOCUSED_WINDOW)
        B.on = { draw() }; B.tick = { live() }; B.start(); draw(); wallState()
    }

    // ---- 왼쪽 ----
    private fun sidebar() = JPanel(BorderLayout()).apply { background = Look.side; preferredSize = Dimension(270, 0); border = BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, Look.line), BorderFactory.createEmptyBorder(12, 10, 12, 10))
        add(Col(400).put(Item(Pics.new, "새 대화") { fresh() }).put(label("  대화", 13, Look.mute), 14).put(JLabel(" ").apply { preferredSize = Dimension(1, 4) }), BorderLayout.NORTH); add(scroll(list), BorderLayout.CENTER)
        val foot = Col(400).put(JPanel().apply { background = Look.line; preferredSize = Dimension(1, 1) }, 8).put(cLearn, 8).put(cTime).put(cTwo).put(cModel); if (Wall.possible) foot.put(cWall); foot.put(Item(Pics.trash, "전부 지우기", Look.red) { ask("대화와 배운 것을 전부 지울까요?\n되돌릴 수 없어요.", "전부 지우기") { B.wipe(); said = null; page = "talk"; draw() } }); add(foot, BorderLayout.SOUTH) }
    private fun fresh() { B.store.fresh(); B.save(); B.warm(); said = null; page = "talk"; change = false; draw(); say.requestFocusInWindow() }

    // ---- 대화 ----
    private fun talk() = JPanel(BorderLayout()).apply { isOpaque = false
        add(Col(900, Insets(12, 20, 8, 20)).put(Flow(0, false, true, label("비밀 AI", 17, Look.ink, true))).put(Flow(0, false, true, sub)), BorderLayout.NORTH); add(sheet, BorderLayout.CENTER)
        slow.layout = null; val q = Rich(16, Look.ink, false, true).show("시간이 걸립니다. 그래도 계속?", true); val two = Flow(8, true, false, Pill("계속", 1, 40) { B.goOn() }, Pill("여기서 멈추기", 0, 40) { B.halt() }); val inner = Col(740).put(q).put(slowText, 2).put(two, 10); slow.add(inner); slow.isVisible = false; slow.name = "slow"
        say.apply { name = "say"; lineWrap = true; wrapStyleWord = true; font = Look.f(16); isOpaque = false; foreground = Look.ink; caretColor = Look.ink; border = BorderFactory.createEmptyBorder(11, 0, 11, 0); selectionColor = if (Look.dark) Color(0x4A4A4A) else Color(0xCFCFCF); selectedTextColor = Look.ink
            inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "send"); inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK), "insert-break")
            actionMap.put("send", object : AbstractAction() { override fun actionPerformed(e: ActionEvent?) { say.inputContext?.endComposition(); SwingUtilities.invokeLater { send() } } })   // 한글 마지막 글자까지 마무리한 뒤 보냄
            document.addDocumentListener(object : DocumentListener { fun go() { SwingUtilities.invokeLater { contentPane.revalidate(); repaint() } }; override fun insertUpdate(e: DocumentEvent) = go(); override fun removeUpdate(e: DocumentEvent) = go(); override fun changedUpdate(e: DocumentEvent) {} }) }
        val box = Box(Look.soft, 27); val sp = scroll(say); box.add(sp); box.add(go); val note = label("가끔 틀려요. 중요한 건 꼭 확인하기", 13, Look.mute)
        add(object : JPanel(null) { init { isOpaque = false; add(slow); add(box); add(note) }
            private fun w(x: Int) = minOf(740, x - 48)
            private fun sayHigh(x: Int): Int { say.setSize(w(x) - 84, 30000); return say.preferredSize.height.coerceIn(44, 170) }
            override fun getPreferredSize(): Dimension { val x = if (width > 0) width else 700; return Dimension(x, sayHigh(x) + 10 + 34 + if (slow.isVisible) inner.high(w(x) - 36) + 28 + 10 else 0) }
            override fun doLayout() { val x = (width - w(width)) / 2; var y = 0; if (slow.isVisible) { val h = inner.high(w(width) - 36) + 28; slow.setBounds(x, 0, w(width), h); inner.setBounds(18, 14, w(width) - 36, h - 28); inner.doLayout(); y = h + 10 }
                val h = sayHigh(width) + 10; box.setBounds(x, y, w(width), h); sp.setBounds(22, 5, w(width) - 84, h - 10); go.setBounds(w(width) - 50, h - 49, 44, 44); note.setBounds((width - note.preferredSize.width) / 2, y + h + 7, note.preferredSize.width, 20) } }, BorderLayout.SOUTH) }
    private fun send(s: String = say.text.trim()) { if (s.isEmpty() || B.busy != null || B.state != Brain.State.READY) return; say.text = ""; said = null; B.send(s) }
    private fun end() = SwingUtilities.invokeLater { sheet.verticalScrollBar.let { it.value = it.maximum } }

    private fun row(l: Line): JComponent { fun vote(y: Int) { said = l to B.vote(l, y); draw(false) }
        val b = ArrayList<Component>(); b.add(Tap(Pics.plus, "더하기", 36, 18, l.v == 1) { vote(1) }); b.add(Tap(Pics.minus, "빼기", 36, 18, l.v == 0) { vote(0) })
        if (l.o != null) b.add(Tap(Pics.swap, "다른 답 보기", 36, 18) { l.swap(); said = null; B.save(); draw(false) }) else if (B.busy == null && B.canRedo(l)) b.add(Tap(Pics.swap, "다른 답 쓰기", 36, 18) { said = null; B.redo(l); draw() })
        b.add(Tap(Pics.copy, "복사", 36, 17) { toolkit.systemClipboard.setContents(StringSelection(l.t), null); said = l to "복사했어요"; draw(false) })
        b.add(label("  " + (said?.takeIf { it.first === l }?.second ?: "${if (l.o != null) "둘 중 " else ""}${Math.round(B.store.scorer.score(l.t) * 100)}점"), 13, Look.mute)); return Flow(2, false, false, *b.toTypedArray()) }

    private fun live() {
        doing?.text = B.doing; dot?.blink(); sub()
        draft?.let { d -> val t = B.draft; val bar = sheet.verticalScrollBar; val low = bar.value + bar.visibleAmount >= bar.maximum - 60; d.isVisible = t.isNotEmpty(); d.show(t); log.revalidate(); if (low) end() }
        wait?.show(waiting(), true); asks()
    }
    private fun sub() { sub.text = if (B.state == Brain.State.LOADING) "AI 깨우는 중 ${B.seconds}초" else if (B.active.isNotEmpty()) "${B.label(B.active)} · 이 PC 안에서만" else "이 PC 안에서만"; sub.parent?.revalidate() }
    private fun asks() { val v = B.asking && B.busy === B.store.chat; if (slow.isVisible != v) { slow.isVisible = v; slowText.show("정한 ${Limit.name(B.limit)}를 넘길 것 같아요. 묻는 동안에도 계속 쓰고 있어요.", true); contentPane.revalidate(); repaint(); end() } }
    private fun waiting() = "AI 깨우는 중 · ${B.seconds}초" + if (B.seconds > 40) "\n\n너무 오래 걸리면 왼쪽 AI 모델에서\n더 작은 걸로 바꿔 보세요" else ""

    private fun draw(down: Boolean = true) {
        val st = B.state; val s = B.store; val setup = change || st == Brain.State.NONE || st == Brain.State.BAD
        sub(); log.clear(); draft = null; doing = null; dot = null; wait = null
        if (s.chat.log.isEmpty()) { hello.clear()
            if (st == Brain.State.LOADING) { wait = Rich(18, Look.mute, true).show(waiting(), true); hello.put(wait!!) }
            else hello.put(Rich(30, Look.ink, true).show("무슨 얘기 할까?", true)).put(Flow(8, false, true, *listOf("심심해", "배고파", "물은 몇 도에 끓어?").map { q -> Pill(q, 0, 40) { send(q) } }.toTypedArray()), 18)
            if (sheet.viewport.view !== hello) sheet.setViewportView(hello) }
        else { if (sheet.viewport.view !== log) sheet.setViewportView(log)
            s.chat.log.forEach { l -> if (l.me) log.put(Bubble(l.t), 18, true) else log.put(Rich().show(l.t), 16).put(row(l), 4) }
            if (B.busy === s.chat) { draft = Rich().show(B.draft).apply { isVisible = B.draft.isNotEmpty() }; log.put(draft!!, 16); dot = Dot(); doing = label(B.doing, 15, Look.mute); log.put(Flow(10, false, false, dot!!, doing!!), 10) } }
        go.set(if (B.busy != null) Pics.stop else Pics.send, if (B.busy != null) "멈추기" else "보내기"); go.isEnabled = st == Brain.State.READY
        list.clear(); s.chats.forEachIndexed { i, c -> if (c.log.isNotEmpty()) list.put(entry(i, c)) }
        cLearn.value = "+${s.scorer.plus} -${s.scorer.minus}"; cLearn.picked = page == "learn" && !setup; cTime.value = Limit.name(B.limit); cTwo.value = if (B.two) "켜짐" else "꺼짐"; cModel.value = if (B.active.isEmpty()) "" else B.label(B.active)
        drawLearn(); drawFirst(); cards.show(pages, if (setup) "first" else page); asks(); list.revalidate(); log.revalidate(); hello.revalidate(); learn.revalidate(); first.revalidate(); contentPane.revalidate(); repaint(); if (down) end()
    }
    private fun entry(i: Int, c: Chat): JComponent { val it1 = Item(null, c.log[0].t.replace('\n', ' ')) { B.store.cur = i; B.save(); said = null; page = "talk"; change = false; draw() }.apply { tail = 30; picked = i == B.store.cur && page == "talk" && !change }
        val x = Tap(Pics.close, "이 대화 지우기", 30, 14) { ask("이 대화를 지울까요?\n배운 건 남아요.", "지우기") { if (B.busy === c) B.halt(); B.store.remove(B.store.chats.indexOf(c)); B.save(); draw() } }
        return object : JPanel(null) { init { isOpaque = false; add(x); add(it1) }; override fun getPreferredSize() = Dimension(100, 42); override fun isOptimizedDrawingEnabled() = false; override fun doLayout() { it1.setBounds(0, 0, width, 42); x.setBounds(width - 36, 6, 30, 30) } } }

    // ---- 배운 것 ----
    private fun framed(t: String, u: String, c: Component) = JPanel(BorderLayout()).apply { isOpaque = false; add(JPanel(BorderLayout()).apply { isOpaque = false; border = BorderFactory.createEmptyBorder(10, 14, 4, 62); add(Tap(Pics.back, "뒤로", 48, 22, false, Look.ink) { page = "talk"; draw() }, BorderLayout.WEST); add(Col(500).put(Flow(0, false, true, label(t, 17, Look.ink, true))).put(Flow(0, false, true, label(u, 13, Look.mute))), BorderLayout.CENTER) }, BorderLayout.NORTH); add(c, BorderLayout.CENTER) }
    private fun drawLearn() { learn.clear(); val s = B.store.scorer
        Scorer.AXES.forEachIndexed { i, (a, z) -> val v = (s.w[i] * .76).coerceIn(-1.0, 1.0); fun t(x: String, on: Boolean) = label(x, 16, if (on) Look.ink else Look.mute, on)
            learn.put(JPanel(BorderLayout()).apply { isOpaque = false; add(t(a, v < -.06), BorderLayout.WEST); add(t(z, v > .06), BorderLayout.EAST) }, if (i > 0) 18 else 0).put(Bar(true).apply { to(v) }, 4) }
        val n = s.last.size; val g = s.last.count { it == 1 }; learn.put(Rich(34).show("+ ${s.plus}   - ${s.minus}", true), 28).put(Rich(16, Look.mute).show(if (n > 0) "최근 ${n}번 중 ${g}번이 +" else "아직 안 배움", true), 2).put(Bar(false).apply { to(if (n > 0) g.toDouble() / n else 0.0) }, 10)
            .put(Rich(15, Look.mute).show("같은 쪽으로 여러 번 누르면, 새 대화부터 아예 그 말투로 말해요.", true), 18).put(Pill("배운 것만 지우기", 2) { ask("+/-로 가르친 걸 지울까요?\n대화는 남아요.", "지우기") { B.forget(); said = null; draw() } }, 16) }

    // ---- 파일 넣기 ----
    private fun drawFirst() { first.clear(); val gb = Math.round(B.ram / 1e9).toInt(); val best = OFFERS.take(2).last { it.need <= gb + 1 }
        first.put(object : JComponent() { override fun getPreferredSize() = Dimension(96, 96); override fun paintComponent(g: Graphics) { Pics.mark(g, (width - 92) / 2.0, 0.0, 92.0, Look.ink, Look.bg) } })
            .put(Rich(27, Look.ink, true).show(if (change) "새 AI 파일 넣기" else "AI 파일을 넣어 주세요", true), 14).put(Rich(16, Look.mute, true).show("앱이 직접 받지 않아요. 브라우저로 한 번만 받아서 골라 주세요.", true), 4)
        OFFERS.forEachIndexed { i, o -> val mine = o === best; val off = o.need > gb + 1
            first.put(JPanel(BorderLayout(12, 0)).apply { isOpaque = false; border = BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, if (i == OFFERS.size - 1) 1 else 0, 0, Look.line), BorderFactory.createEmptyBorder(11, 2, 11, 2))
                add(Col(4000).put(label(o.name + if (mine) "  (이 PC 추천)" else "", 16, Look.ink, true)).put(label("${o.size} · ${o.about}" + if (off) " · 램 ${o.need}GB 이상 (이 PC ${gb}GB)" else "", 14, Look.mute), 2), BorderLayout.CENTER); add(Flow(0, false, false, Pill("받기", 0, 38) { web(o.url) }), BorderLayout.EAST) }, if (i == 0) 22 else 0) }
        val w = if (oops.isNotEmpty()) oops else B.why; if (w.isNotEmpty()) first.put(Rich(15, Look.red, true).show(w, true), 16)
        if (B.state == Brain.State.BAD && B.active.isNotEmpty()) first.put(Pill("다시 깨우기") { change = false; oops = ""; B.wake() }, 14)
        first.put(Pill("받은 파일 고르기", 1, 50) { choose() }, 16).put(Rich(14, Look.mute, true).show("파일을 이 창에 끌어다 놓아도 돼요. 크기 제한 없음.\n파일은 옮기지 않고 그 자리에서 써요.", true), 10)
        if (change) first.put(Pill("그만두기") { change = false; oops = ""; draw() }, 12) }
    private fun web(u: String) { try { ProcessBuilder(if (System.getProperty("os.name").startsWith("Windows")) listOf("rundll32", "url.dll,FileProtocolHandler", u) else listOf("xdg-open", u)).start() } catch (e: Exception) { oops = "브라우저를 못 열었어요"; draw() } }
    private fun choose() { val d = FileDialog(this, "AI 파일 고르기", FileDialog.LOAD); d.file = "*.gguf"; d.isVisible = true; d.files.firstOrNull()?.let { put(it) } }
    fun put(f: File) { fun go() { oops = B.bring(f) ?: ""; if (oops.isEmpty()) { change = false; page = "talk" } else if (B.state == Brain.State.READY) change = true; draw() }
        if (B.heavy(f)) ask("%,dMB짜리는 이 PC 램에 비해 커서\n아주 느리거나 꺼질 수 있어요.\n그래도 넣을까요?".format(f.length() / 1_000_000), "그래도 넣기") { go() } else go() }

    // ---- 위에 뜨는 창 ----
    private fun pop(c: Col) { veil.removeAll(); veil.add(Box(Look.bg, 18, Look.line).apply { add(c) }); veil.isVisible = true; veil.doLayout(); veil.repaint() }
    private fun shut() { veil.isVisible = false; veil.removeAll(); say.requestFocusInWindow() }
    private fun ask(q: String, yes: String, f: () -> Unit) = pop(Col().put(Rich(17, Look.ink, false, true).show(q, true)).put(Pill(yes, 2) { shut(); f() }, 18).put(Pill("그만두기") { shut() }, 8))
    private fun times() { val c = Col().put(Rich(17, Look.ink, false, true).show("최대 답변 시간", true)).put(Rich(14, Look.mute).show("넘을 것 같으면 계속할지 물어봐요", true), 2); Limit.CHOICES.forEachIndexed { i, (n, t) -> c.put(Pill(t, if (n == B.limit) 1 else 0, 42) { B.limit = n; shut(); draw(false) }, if (i == 0) 14 else 8) }; pop(c) }
    private fun shelf() { if (B.busy != null) return pop(Col().put(Rich(17, Look.ink, false, true).show("답 쓰는 중엔 못 바꿔요", true)).put(Pill("확인", 1) { shut() }, 16))
        val c = Col().put(Rich(17, Look.ink, false, true).show("AI 모델", true)).put(Rich(14, Look.mute).show("누르면 바꿔 써요. 대화와 배운 건 그대로예요", true), 2)
        B.models().forEachIndexed { i, f -> val me = f.path == B.active; val it1 = Item(null, B.label(f.path)) { shut(); change = false; B.use(f.path) }.apply { picked = me; value = if (!f.exists()) "없어짐" else "%,dMB".format(f.length() / 1_000_000); getAccessibleContext().accessibleName = "모델 " + B.label(f.path) }
            c.put(JPanel(BorderLayout(4, 0)).apply { isOpaque = false; add(it1, BorderLayout.CENTER); add(if (me) label(" 쓰는 중 ", 13, Look.mute) else Tap(Pics.close, B.label(f.path) + " 목록에서 빼기", 36, 14) { B.drop(f.path); shelf() }, BorderLayout.EAST) }, if (i == 0) 12 else 4) }
        c.put(Pill("새 AI 파일 넣기", 1) { shut(); change = true; oops = ""; draw() }, 16).put(Pill("닫기") { shut() }, 8); pop(c) }
    private fun wallState() { if (!Wall.possible) return; cWall.value = "확인 중"; Thread { val u = Wall.up(); SwingUtilities.invokeLater { cWall.value = if (u) "막음" else "안 막음"; cWall.repaint() } }.apply { isDaemon = true }.start() }
    private fun wall() { if (cWall.value == "막음") return pop(Col().put(Rich(17, Look.ink, false, true).show("이 앱은 인터넷이 막혀 있어요", true)).put(Rich(15, Look.mute).show("윈도우 방화벽이 나가는 길과 들어오는 길을 다 막고 있어요.\n폴더를 옮기면 다시 눌러 주세요.", true), 6).put(Pill("확인", 1) { shut() }, 16))
        pop(Col().put(Rich(17, Look.ink, false, true).show("방화벽으로 인터넷을 막을까요?", true)).put(Rich(15, Look.mute).show("이 앱엔 통신 코드가 없지만, 윈도우 방화벽으로 한 겹 더 막아요. 관리자 허락 창이 한 번 떠요.", true), 6)
            .put(Pill("막기", 1) { shut(); cWall.value = "확인 중"; cWall.repaint(); Thread { val u = Wall.build(); SwingUtilities.invokeLater { cWall.value = if (u) "막음" else "안 막음"; cWall.repaint() } }.start() }, 16).put(Pill("그만두기") { shut() }, 8)) }
}

fun main() {
    System.setProperty("sun.java2d.uiScale.enabled", "true")
    val lock = try { FileChannel.open(File(Brain.dir, "lock").toPath(), CREATE, WRITE).tryLock() } catch (e: Exception) { null }
    SwingUtilities.invokeLater {
        if (lock == null) { JOptionPane.showMessageDialog(null, "비밀 AI가 이미 켜져 있어요", "비밀 AI", JOptionPane.INFORMATION_MESSAGE); Runtime.getRuntime().halt(0) }
        Window().isVisible = true
    }
}
