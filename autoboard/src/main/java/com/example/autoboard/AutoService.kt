package com.example.autoboard

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.*
import com.example.autoboard.Store.Companion.GROUND
import com.example.autoboard.Store.Companion.INK
import com.example.autoboard.Store.Companion.PAPER
import com.example.autoboard.Store.Companion.SEAL
import com.example.boardengine.Engines
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot

/** 화면을 찍어 판을 읽고 → 계산하고 → 눌러 줌 */
class AutoService : AccessibilityService() {
    companion object { var instance: AutoService? = null; var shown = 0 /* 떠 있는 우리 화면 수 */; fun own(d: Int) { shown += d; instance?.veil() }; const val TAG = "autoboard" }

    private val h = Handler(Looper.getMainLooper())
    private val pool = Executors.newSingleThreadExecutor()
    private lateinit var wm: WindowManager
    private lateinit var st: Store
    private lateinit var eng: Engines
    private var omok: Omok? = null
    private lateinit var recs: Records; private lateinit var mem: Memory

    override fun onServiceConnected() {
        instance = this; wm = getSystemService(WINDOW_SERVICE) as WindowManager; st = Store(this); eng = Analyzer.engines(this); recs = Records(this); mem = Memory.of(this)
        size = screen(); spin = turn(); st.land = size.width() > size.height()
        dm.registerDisplayListener(turns, h)
    }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(i: Intent?): Boolean { stop(""); keep(); rec = null; asking = false; hidePanel(); closeEdit(false); unflash(); dm.unregisterDisplayListener(turns); instance = null; return super.onUnbind(i) }
    /** 앱에서 설정을 바꿨을 때 */
    fun reload() { if (running) stop("설정 바꿈 → 정지") }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun olp(w: Int, hh: Int) = WindowManager.LayoutParams(w, hh, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.START; layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
    private val dm by lazy { getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager }
    private fun disp() = dm.getDisplay(Display.DEFAULT_DISPLAY)
    @Suppress("DEPRECATION") private fun screen(): Rect { val o = Point(); disp().getRealSize(o); return Rect(0, 0, o.x, o.y) }
    private fun turn() = disp().rotation

    // ───────── 화면 돌리기 ─────────
    private var size = Rect(); private var spin = 0
    private class Spot(val x: Int, val y: Int, val mini: Boolean)
    private val spots = HashMap<Boolean, Spot>()          // 가로·세로 따로 기억한 창 자리
    private val turns = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(i: Int) {}
        override fun onDisplayRemoved(i: Int) {}
        override fun onDisplayChanged(i: Int) { if (i == Display.DEFAULT_DISPLAY) turned() }
    }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); turned(); h.postDelayed({ turned() }, 400) }
    /** 화면이 돌았으면 창을 화면 안으로 옮기고, 대국 중이면 판을 다시 찾아 이어 감 */
    private fun turned() {
        if (instance !== this) return
        val s = screen(); val t = turn(); if (s == size && t == spin) return
        val old = size; val was = st.land; val flip = s != size; size = s; spin = t; st.land = s.width() > s.height()
        Log.i(TAG, "화면 돌아감 ${s.width()}x${s.height()}")
        if (edit != null) closeEdit(true)
        val lp = plp
        if (flip && lp != null) {
            val w = if (st.mini) MW else PW; val ph = panel?.height ?: w
            spots[was] = Spot(lp.x, lp.y, st.mini)
            val k = spots[st.land]
            if (k != null && was != st.land) { lp.x = k.x + (if (k.mini == st.mini) 0 else if (st.mini) PW - MW else MW - PW); lp.y = k.y }
            else { lp.x = lp.x * maxOf(1, s.width() - w) / maxOf(1, old.width() - w); lp.y = lp.y * maxOf(1, s.height() - ph) / maxOf(1, old.height() - ph) }
            lp.x = lp.x.coerceIn(0, maxOf(0, s.width() - w)); lp.y = lp.y.coerceIn(0, maxOf(0, s.height() - ph)); from = null; landed = null
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            if (panel != null) { hidePanel(); showPanel() }
        }
        flash?.let { unflash() }
        if (!running) { if (fitting) { gen++; fitting = false; veil(); say("화면이 돌아가서 멈춤 · 자동 맞추기를 다시 눌러 줘") }; return }
        // 하던 누르기·계산은 버리고 판부터 다시
        gen++; touchable(true); if (thinking && passing) oppPass = true
        thinking = false; seen = null; same = 0; bad = 0; ready = false; fitting = false; tapAt = System.currentTimeMillis(); veil(); if (!first) gap = true
        if (quiz == 0) relook(700)
    }
    /** 저장된 판 위치로 이어 읽기. 이 방향의 위치가 없으면 그때만 찾음 */
    private fun relook(ms: Long) { val g = gen
        if (st.rect != null) { h.postDelayed({ scan(g) }, ms); return }
        seek(ms) { ok -> if (ok) h.postDelayed({ scan(g) }, 1300) else if (first && !gap) stop("돌린 뒤 판을 $failWhy → 정지") else { say("판을 기다리는 중 · 다시 보이면 이어 둠"); h.postDelayed({ if (g == gen) relook(0) }, 5000) } } }

    // ───────── 떠 있는 패널 ─────────
    private var panel: LinearLayout? = null; private var plp: WindowManager.LayoutParams? = null
    private lateinit var info: TextView; private lateinit var sub: TextView; private lateinit var run: Icon
    private fun box(bg: Int, line: Int) = android.graphics.drawable.GradientDrawable().apply { setColor(bg); setStroke(dp(2), line) }
    private fun btn(s: String, bg: Int, fg: Int, f: () -> Unit) = TextView(this).apply {
        text = s; textSize = 14f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; background = box(bg, if (bg == SEAL) SEAL else INK); minHeight = dp(44); setPadding(dp(10), 0, dp(10), 0); setOnClickListener { f() } }

    /** 아이콘 버튼. 꾹 누르면 이름이 뜸 */
    private inner class Icon(var name: String, res: Int, bg: Int = PAPER, f: () -> Unit) : View(this@AutoService) {
        private var res = 0; private var bg = 0; private var tint: Int? = null; private var pic: android.graphics.drawable.Drawable? = null; var label = ""
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        init { set(name, res, bg); setOnClickListener { f() }; setOnLongClickListener { toast(this@Icon.name); true } }
        fun set(n: String, r: Int, b: Int = PAPER, t: Int? = null, l: String = "") {
            name = n; contentDescription = n
            if (r != res || t != tint) { res = r; tint = t; pic = getDrawable(r)!!.mutate().also { if (t != null) it.setTint(t) } }
            if (b != bg) { bg = b; background = box(b, if (b == SEAL) SEAL else INK) }
            label = l; invalidate()
        }
        override fun onDraw(c: Canvas) { val z = minOf(width, height) * .62f; val x = (width - z) / 2; val y = (height - z) / 2
            pic?.setBounds(x.toInt(), y.toInt(), (x + z).toInt(), (y + z).toInt()); pic?.draw(c)
            if (label.isNotEmpty()) { p.textSize = z * .38f; c.drawText(label, width / 2f, y + z * 13 / 24 + p.textSize * .36f, p) } }
    }
    private var mini: Dot? = null; private lateinit var gameBtn: Icon; private lateinit var lvBtn: Icon; private var askRow: View? = null; private var colorRow: View? = null; private lateinit var colorBtn: Icon; private lateinit var fitBtn: Icon
    private lateinit var secBtn: Icon; private lateinit var okBtn: Icon; private lateinit var okPos: Icon; private lateinit var banBtn: Icon; private var row2: LinearLayout? = null; private var row3: LinearLayout? = null
    private val PW get() = dp(216)
    // ───────── 체스 챌린지 ─────────
    private lateinit var chBtn: Icon; private var chGrid: LinearLayout? = null; private var chIcons = emptyList<Icon>(); private var chOff: Icon? = null; private var chRows = emptyList<View>(); private var plusBtn: Plus? = null; private var chOpen = false
    private var frozen: MutableSet<Int> = HashSet(); private var walked = false; private var dead = false; private var exc = 0; private var odd = false; private var done: Rec? = null
    /** "폰 → 기물" 켜고 끄기 */
    private inner class Plus : View(this@AutoService) {
        init { setOnClickListener { st.chPawn = !st.chPawn; Log.i(TAG, "폰 승급 ${st.chPawn}"); refresh() }; setOnLongClickListener { toast("폰 승급: ${if (st.chPawn) "켬" else "끔"}"); true } }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        override fun onDraw(c: Canvas) { val on = st.chPawn; val k = if (on) PAPER else INK; val z = dp(26); val y = (height - z) / 2; val m = height / 2f; val x0 = width / 2 - dp(66)
            fun pic(r: Int, x: Int) { getDrawable(r)!!.mutate().let { it.setTint(k); it.setBounds(x, y, x + z, y + z); it.draw(c) } }
            pic(R.drawable.pn_pawn, x0); pic(Store.CH[st.ch], x0 + dp(62)); val a = x0 + dp(33).toFloat(); val u = dp(1).toFloat()
            p.color = if (on) Color.rgb(255, 138, 126) else SEAL; p.strokeWidth = 2.8f * u; c.drawPath(Path().apply { moveTo(a, m); lineTo(a + 20 * u, m); moveTo(a + 13 * u, m - 7 * u); lineTo(a + 20 * u, m); lineTo(a + 13 * u, m + 7 * u) }, p)
            val q = x0 + dp(108).toFloat(); p.color = k; p.strokeWidth = 2.2f * u; c.drawRect(q, m - 10 * u, q + 20 * u, m + 10 * u, p); if (on) { p.strokeWidth = 2.8f * u; c.drawPath(Path().apply { moveTo(q + 4 * u, m); lineTo(q + 8.5f * u, m + 5 * u); lineTo(q + 16 * u, m - 5 * u) }, p) } }
    }
    /** 아이콘을 글자처럼 끼움 */
    private fun android.text.SpannableStringBuilder.pic(res: Int, size: Int, tint: Int) = apply { val d = getDrawable(res)!!.mutate(); d.setTint(tint); d.setBounds(0, 0, dp(size), dp(size)); append(" ", object : android.text.style.ImageSpan(d, 2) {}, 0) }
    private fun chLine(ch: Int, pawn: Boolean, tint: Int, size: Int) = android.text.SpannableStringBuilder().pic(Store.CH[ch], size, tint).also { if (pawn && Challenge.plus(ch)) it.pic(R.drawable.pn_pawn, size * 2 / 3, tint) }
    private fun android.text.SpannableStringBuilder.odds(n: Int, bg: Int, fg: Int) = apply { append("  "); val a = length; append(" !$n "); setSpan(android.text.style.BackgroundColorSpan(bg), a, length, 0); setSpan(android.text.style.ForegroundColorSpan(fg), a, length, 0) }
    private val MW get() = dp(36)
    /** 최소화하면 나오는 작은 점. 승률은 검은 부채꼴, 생각 중엔 빨간 테두리가 돎 */
    private inner class Dot : View(this@AutoService) {
        var mode = STOP; var spin = false
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val o = RectF()
        override fun onDraw(c: Canvas) {
            val u = resources.displayMetrics.density; val x = width / 2f; val y = height / 2f
            fun disc(rad: Float, k: Int) { p.style = Paint.Style.FILL; p.color = k; c.drawCircle(x, y, rad * u, p) }
            fun line(k: Int, w: Float, vararg q: Float) { p.style = Paint.Style.STROKE; p.color = k; p.strokeWidth = w * u; for (i in q.indices step 4) c.drawLine(x + q[i] * u, y + q[i + 1] * u, x + q[i + 2] * u, y + q[i + 3] * u, p) }
            val edge = mode == WIN || mode == BLIND
            disc(11f, INK); disc(if (edge) 8.5f else 10.5f, Color.WHITE)      // 어떤 배경에서도 보이게 어두운 테 + 흰 테
            when (mode) {
                THINK -> disc(8f, INK)
                WIN -> if (rate >= 0) { p.style = Paint.Style.FILL; p.color = INK; o.set(x - 7.5f * u, y - 7.5f * u, x + 7.5f * u, y + 7.5f * u); c.drawArc(o, -90f, 3.6f * rate, true, p) }
                TODO -> { disc(8.5f, SEAL); line(Color.WHITE, 2.4f, 0f, -5f, 0f, 1.4f, 0f, 3.2f, 0f, 5.4f) }
                BLIND -> { p.style = Paint.Style.FILL; p.color = INK; for (k in -1..1) c.drawRect(x + (k * 4.6f - 1.5f) * u, y - 1.5f * u, x + (k * 4.6f + 1.5f) * u, y + 1.5f * u, p) }      // 점 세 개: 기다리는 중
                else -> disc(8.5f, Color.rgb(139, 150, 145))
            }
            if (spin) { p.style = Paint.Style.STROKE; p.color = SEAL; p.strokeWidth = 3f * u; o.set(x - 9.5f * u, y - 9.5f * u, x + 9.5f * u, y + 9.5f * u); c.drawArc(o, (System.currentTimeMillis() % 1200) * .3f, 100f, false, p); postInvalidateDelayed(80) }
        }
    }

    /** 끌면 옮기고, 톡 누르면 tap */
    @SuppressLint("ClickableViewAccessibility")
    private fun drag(v: View, tap: (() -> Unit)?) { var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        v.setOnTouchListener { _, e -> val lp = plp!!; when (e.action) {
            MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false }
            MotionEvent.ACTION_MOVE -> { if (hypot(e.rawX - sx, e.rawY - sy) > dp(6)) moved = true
                if (moved) { val s = screen(); val w = panel?.width ?: 0; val hh = panel?.height ?: 0; lp.x = (ox + e.rawX - sx).toInt().coerceIn(0, maxOf(0, s.width() - w)); lp.y = (oy + e.rawY - sy).toInt().coerceIn(0, maxOf(0, s.height() - hh)); panel?.let { wm.updateViewLayout(it, lp) } } }
            MotionEvent.ACTION_UP -> if (!moved) tap?.invoke() }; true } }

    fun showPanel() {
        if (panel != null) { refresh(); return }
        if (plp == null) { plp = olp(PW, -2); place() }
        val lp = plp!!; val s = screen()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (st.mini) {
            // 작은 점: 상태만. 보이는 건 22dp, 눌리는 건 MW
            val t = Dot(); root.addView(t, LinearLayout.LayoutParams(MW, MW)); mini = t; drag(t) { resize(false) }; lp.width = MW
        } else {
            mini = null; lp.width = PW
            root.background = box(PAPER, INK); root.setPadding(dp(6), dp(4), dp(6), dp(6))
            info = TextView(this).apply { textSize = 13f; setTextColor(INK); setPadding(dp(5), dp(2), dp(4), dp(2)); maxLines = 3; gravity = Gravity.CENTER_VERTICAL; minHeight = dp(34) }
            sub = TextView(this).apply { textSize = 12f; setTextColor(INK); setPadding(dp(5), 0, dp(4), dp(3)); maxLines = 4 }; drag(sub, null)
            drag(info) { if (todo == PASSED) { oppPass = true; tapAt = System.currentTimeMillis(); say("상대 통과") } }
            val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            fun line(h: Int, v: List<View>, w: Int = 0) = LinearLayout(this).apply { for ((k, x) in v.withIndex()) addView(x, LinearLayout.LayoutParams(w, dp(h), if (w == 0) 1f else 0f).apply { if (k > 0) marginStart = dp(5) }) }
            fun put(v: View) = root.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            head.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            for (x in listOf(Icon("최소화", R.drawable.pn_min) { resize(true) }, Icon("닫기", R.drawable.pn_close) { stop(""); if (asking) finish(3, "결과 모름"); hidePanel() })) head.addView(x, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginStart = dp(5) })
            root.addView(head, LinearLayout.LayoutParams(-1, -2)); root.addView(sub, LinearLayout.LayoutParams(-1, -2))
            colorRow = line(46, listOf(Icon("흑", R.drawable.pn_black) { start(1) }, Icon("백", R.drawable.pn_white) { start(2) })); put(colorRow!!)
            quizA = Icon("내 차례", R.drawable.pn_mine) { answer(1) }; quizB = Icon("상대 차례", R.drawable.pn_yours) { answer(2) }
            quizRow = line(46, listOf(quizA, quizB)); put(quizRow!!)
            chIcons = Store.CH.indices.map { k -> Icon(Challenge.NAMES[k], Store.CH[k]) { st.ch = k; done = null; msg = ""; Log.i(TAG, "챌린지 ${Challenge.NAMES[k]}"); if (k == 0) chOpen = false; refresh() } }
            chGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; val r1 = line(44, chIcons.subList(0, 4)); val r2 = line(44, chIcons.subList(4, 8)); chRows = listOf(r1, r2)
                chOff = Icon(Challenge.NAMES[0], Store.CH[0]) { st.ch = 0; done = null; msg = ""; chOpen = false; Log.i(TAG, "챌린지 끔"); refresh() }
                addView(r1); addView(r2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5); bottomMargin = dp(5) }); addView(line(44, listOf(chOff!!, chIcons[8])))
                plusBtn = Plus(); addView(plusBtn, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(5) }) }; put(chGrid!!)
            chBtn = Icon("챌린지", R.drawable.pn_ch) { if (running) toast("두는 중에는 못 바꿈. 정지하고 바꿔 줘") else { chOpen = !chOpen; done = null; refresh() } }
            run = Icon("시작", R.drawable.pn_start, SEAL) { if (running) stop("정지함") else if (choosing) { choosing = false; msg = ""; refresh() } else if (st.askColor) { choosing = true; Log.i(TAG, "색 고르기"); refresh() } else start(0) }
            fitBtn = Icon("자동 맞추기", R.drawable.pn_fit) { autoFit() }
            gameBtn = Icon("게임", R.drawable.pn_chess) { stop(""); if (asking) finish(3, "결과 모름"); st.game = (st.game + 1) % 3; chess = null; msg = ""; Log.i(TAG, "게임 ${Store.NAMES[st.game]}"); refresh() }
            lvBtn = Icon("실력", R.drawable.pn_strong) { st.level = 5 - st.level; Log.i(TAG, "실력 ${Store.LEVELS[st.level]}"); refresh() }
            put(line(40, listOf(run, fitBtn, Icon("판 위치", R.drawable.pn_rect) { stop(""); editRect() }, gameBtn, lvBtn)))
            secBtn = Icon("한 수 시간", R.drawable.pn_sec) { st.nextSec(); Log.i(TAG, "한 수 시간 ${st.sec}"); refresh() }
            colorBtn = Icon("색 고르기", R.drawable.pn_color) { st.askColor = !st.askColor; if (!st.askColor) choosing = false; Log.i(TAG, "색 고르기 ${st.askColor}"); refresh() }
            okBtn = Icon("두기 버튼", R.drawable.pn_ok) { if (st.useOk) { st.useOk = false; Log.i(TAG, "두기 버튼 끔"); refresh() } else { st.useOk = true; Log.i(TAG, "두기 버튼 켬"); if (st.ok == null) { stop(""); editOk() } else refresh() } }
            okPos = Icon("버튼 위치", R.drawable.pn_okpos) { stop(""); editOk() }
            banBtn = Icon("33", R.drawable.pn_33_off) { st.ban = !st.ban; Log.i(TAG, "33 ${if (st.ban) "금지" else "허용"}"); refresh() }      // 두는 중에도 됨 (다음 수부터)
            val w5 = (PW - dp(12) - 4 * dp(5)) / 5; row2 = line(40, listOf(colorBtn, secBtn, okBtn, okPos, chBtn, banBtn), w5) as LinearLayout; row3 = line(40, listOf(View(this@AutoService)), w5) as LinearLayout; row3!!.removeAllViews()
            put(row2!!); put(row3!!)
            askRow = line(40, listOf(Triple("이겼어", R.drawable.pn_win, 1), Triple("졌어", R.drawable.pn_lose, 0), Triple("비겼어", R.drawable.pn_draw, 2)).map { (t, d, v) -> Icon(t, d) { msg = ""; finish(v, "직접 알려 줌") } })
            root.addView(askRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        lp.x = lp.x.coerceIn(0, maxOf(0, s.width() - lp.width)); panel = root; wm.addView(root, lp); veil(); refresh()
        root.post { if (panel === root && running && ready && covers()) { place(); runCatching { wm.updateViewLayout(root, lp) } }
            if (panel === root) inside(root)
            if (panel === root) landed = lp.x to lp.y }
        // 줄이 늘어 창이 길어져도 화면 밖으로 안 나가게
        root.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t > ob - ot) root.post { if (panel === root) inside(root) } }
    }
    private fun inside(root: View) { val lp = plp ?: return; val s = screen(); val y = if (lp.y + root.height > s.height() - dp(24)) maxOf(0, minOf(lp.y, s.height() - dp(24) - root.height)) else lp.y
        val x = lp.x.coerceIn(0, maxOf(0, s.width() - lp.width)); if (x != lp.x || y != lp.y) { val same = landed == lp.x to lp.y; lp.x = x; lp.y = y; if (same) landed = x to y; runCatching { wm.updateViewLayout(root, lp) } } }
    /** 최소화 ↔ 크게. 그 뒤로 안 옮겼으면 바꾸기 전 자리로 정확히 돌아감 */
    private var from: Pair<Int, Int>? = null; private var landed: Pair<Int, Int>? = null; private var ready = false
    private fun resize(small: Boolean) {
        val lp = plp!!; val cur = lp.x to lp.y; val d = PW - MW; val old = from; st.mini = small; hidePanel()
        if (old != null && cur == landed) { lp.x = old.first; lp.y = old.second } else lp.x += if (small) d else -d
        from = cur; landed = null; Log.i(TAG, if (small) "최소화" else "크게"); showPanel()
    }
    /** 판을 가리면 판 바깥의 가장 가까운 자리로. 처음 띄울 때는 가운데 */
    private fun place() {
        val lp = plp ?: return; val s = screen(); val r = st.rect; val p = panel
        val w = if (st.mini) MW else PW; val ph = if (st.mini) MW else maxOf(dp(150), p?.height ?: 0); val top = dp(30); val end = s.height() - dp(24) - ph
        if (p != null && r != null) { val e = edge(); val g = dp(8); val x = lp.x; val y = lp.y
            val near = listOf(x to (r[1] - e - ph - g).toInt(), x to (r[3] + e + g).toInt(), (r[0] - e - w - g).toInt() to y, (r[2] + e + g).toInt() to y)
                .filter { it.first >= 0 && it.first + w <= s.width() && it.second in top..end }.minByOrNull { abs(it.first - x) + abs(it.second - y) }
            if (near != null) { lp.x = near.first; lp.y = near.second; return } }
        lp.x = (s.width() - w) / 2
        lp.y = if (r == null) dp(60) else if (s.height() - r[3] - edge() > ph + dp(60)) (r[3] + edge() + dp(14)).toInt() else maxOf(top, (r[1] - edge() - ph - dp(8)).toInt())
        if (st.land && r != null) { lp.x = if (s.width() - r[2] >= r[0]) s.width() - w else 0; lp.y = top }      // 가로: 위아래는 좁으니 넓은 옆쪽
    }
    private fun edge(): Float { val r = st.rect ?: return 0f; return if (st.game == 0) 0f else (r[2] - r[0]) / (st.size - 1) * .6f }
    /** 우리 앱 화면이 떠 있을 때는 창을 숨김 */
    fun veil() { panel?.visibility = if (shown > 0) View.GONE else View.VISIBLE }
    private fun hidePanel() { panel?.let { runCatching { wm.removeView(it) } }; panel = null }
    private fun covers(): Boolean { val p = panel ?: return false; val lp = plp!!; val r = st.rect ?: return false; val e = edge() - if (st.mini) dp(7) else 0      // 점 둘레의 빈 곳은 빼고 봄
        return lp.x < r[2] + e && lp.x + p.width > r[0] - e && lp.y < r[3] + e && lp.y + p.height > r[1] - e }
    private fun touchable(on: Boolean) { val p = panel ?: return; val lp = plp!!; val f = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE; lp.flags = if (on) lp.flags and f.inv() else lp.flags or f; runCatching { wm.updateViewLayout(p, lp) } }
    private var msg = ""
    // ───────── 사람이 할 일 (승진 고르기 · 통과) ─────────
    private var todo: String? = null; private var wasMini = false
    private var oppPass = false; private val PASSED = "상대가 통과했으면 여기 누르기"
    private fun ask(what: String, note: String = "", grow: Boolean = true) { todo = what; msg = note; Log.i(TAG, "할 일: $what"); if (st.mini && grow) { resize(false); wasMini = true } else refresh() }
    private fun finishTodo() { if (todo == null) return; todo = null; msg = ""; Log.i(TAG, "할 일 끝"); if (wasMini && !st.mini) resize(true) else refresh(); wasMini = false }
    // 이어서 두기: 돌이 있는 판이면 누구 차례인지 물음
    private var quiz = 0 /* 1 내 색 2 차례 */; private var whose = 0 /* 1 나 2 상대 */; private var passing = false
    private var quizRow: View? = null; private lateinit var quizA: Icon; private lateinit var quizB: Icon
    private fun unsure(b: String): Boolean { val k = b.count { it == '1' }; val w = b.count { it == '2' }
        return if (k + w == 0 || (k == 1 && w == 0)) false else if (st.game == 1) true else !(k == w || k == w + 1) }
    private fun answer(v: Int) { if (!running || quiz == 0) return
        if (quiz == 1) { pick = v; quiz = 2; Log.i(TAG, "내 색 ${if (v == 1) "흑" else "백"}"); ask("지금 누구 차례?"); return }
        whose = v; quiz = 0; Log.i(TAG, if (v == 1) "내 차례" else "상대 차례"); finishTodo(); seen = null; same = 0; bad = 0; relook(300) }
    private fun routine(s: String) = s.isEmpty() || s.contains("생각 중") || s.contains(" 둠") || s.contains("읽는 중") || s.contains("기다") || s.contains("찾는 중") || s.contains("상대")
    private fun say(s: String) { if (s != msg) Log.i(TAG, s); msg = s; refresh() }
    private var rate = -1; private var thinking = false
    private fun refresh() {
        if (panel == null) return
        mini?.let { val was = it.mode; it.spin = fitting || (running && thinking && todo == null)
            it.mode = if (it.spin) THINK else if (!running) (if (asking) TODO else STOP) else if (todo != null) TODO else if (bad >= 8) BLIND else WIN
            it.contentDescription = "창 크게 · " + if (fitting) "판 찾는 중" else if (!running) (if (asking) "결과 눌러 줘" else "멈춤") else if (todo != null) "할 일 $todo" else if (bad >= 8) "판 기다리는 중" else if (thinking) "생각 중" else if (rate < 0) "대기" else "승률 $rate%"
            if (was != it.mode) Log.i(TAG, "점 ${it.contentDescription}"); it.invalidate(); return }
        askRow?.visibility = if (asking && !running && !choosing) View.VISIBLE else View.GONE
        val t = todo; info.setBackgroundColor(if (t != null) SEAL else PAPER); info.setTextColor(if (t != null) Color.WHITE else INK); info.textSize = if (t != null) 15f else 13f; info.typeface = if (t != null) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        if (choosing && !running) info.text = "≡ ${Store.NAMES[st.game]}\n내 색을 골라 줘" else if (t == null && asking && !running) info.text = "대국이 끝났으면 결과를 눌러 줘" + (if (msg.isEmpty()) "" else "\n$msg") else if (t != null) info.text = "할 일: $t" + if (msg.isEmpty()) "" else "\n($msg)" else info.text = "≡ ${Store.NAMES[st.game]}${if (st.game == 0) "" else " ${st.size}줄"}${if (running && rate >= 0) " · 승률 $rate%" else ""}\n${msg.ifEmpty { if (st.rect == null) "판을 띄우고 자동 맞추기를 눌러" else "" }}"
        // 첫 줄은 위에, 나머지는 그 아래 넓은 줄에
        // 챌린지는 글씨 대신 기물 · 승률 · 예외 횟수
        val ch = st.ch; val icons = ch > 0 && t == null && !choosing && running; val end = done.takeIf { !running && !asking && !choosing && !chOpen }
        info.textSize = if (end != null) 18f else if (icons) 16f else info.textSize / resources.displayMetrics.scaledDensity
        if (ch > 0) chBtn.set("챌린지: ${Challenge.name(ch, st.chPawn)}", R.drawable.pn_ch, INK) else chBtn.set("챌린지: 끔", R.drawable.pn_ch)
        for (x in chRows) x.visibility = if (st.game == 0) View.VISIBLE else View.GONE; chOff?.let { it.visibility = if (st.game == 0) View.GONE else View.VISIBLE; if (ch == 0) it.set(Challenge.NAMES[0], Store.CH[0], INK, PAPER) else it.set(Challenge.NAMES[0], Store.CH[0]) }
        chGrid?.visibility = if (chOpen && !running && !choosing) View.VISIBLE else View.GONE
        for ((k, x) in chIcons.withIndex()) if (k == ch) x.set(Challenge.NAMES[k], Store.CH[k], INK, PAPER) else x.set(Challenge.NAMES[k], Store.CH[k])
        plusBtn?.let { it.visibility = if (Challenge.plus(ch)) View.VISIBLE else View.GONE; it.background = box(if (st.chPawn) INK else PAPER, INK); it.contentDescription = "폰 승급"; it.invalidate() }
        val all = info.text.toString().split("\n", limit = 2); info.text = all[0]; sub.text = all.getOrElse(1) { "" }; if (icons) { info.text = chLine(ch, st.chPawn, INK, 24).append(if (rate >= 0) "  $rate%" else "").also { if (ch == Challenge.FAST) it.append("  ").pic(R.drawable.pn_mine, 18, INK).append(" ${rec?.moves ?: 0}"); if (exc > 0) it.odds(exc, SEAL, Color.WHITE) }; if (bad < 8 && routine(msg)) sub.text = "" }
        if (end != null) { info.setBackgroundColor(if (end.won) SEAL else INK); info.setTextColor(Color.WHITE); info.typeface = Typeface.DEFAULT_BOLD
            info.text = chLine(end.ch, end.chPawn, Color.WHITE, 26).append(" ").pic(if (end.won) R.drawable.pn_trophy else R.drawable.pn_flag, 24, Color.WHITE).append("  ${if (end.ch == Challenge.FAST) end.moves else (end.plies.size + 1) / 2}").also { if (end.ch == Challenge.FAST) st.best(end.game, end.size).let { b -> if (b > 0) it.append("\n").pic(R.drawable.pn_best, 22, Color.WHITE).append(" $b") }; if (end.exc > 0) it.odds(end.exc, Color.WHITE, INK) }; sub.text = "" }
        sub.visibility = if (sub.text.isEmpty()) View.GONE else View.VISIBLE
        quizRow?.visibility = if (running && quiz != 0) View.VISIBLE else View.GONE; colorRow?.visibility = if (choosing && !running) View.VISIBLE else View.GONE
        if (quiz == 1) { quizA.set("흑", R.drawable.pn_black); quizB.set("백", R.drawable.pn_white) } else { quizA.set("내 차례", R.drawable.pn_mine); quizB.set("상대 차례", R.drawable.pn_yours) }
        if (running) run.set("정지", R.drawable.pn_stop, SEAL) else if (choosing) run.set("취소", R.drawable.pn_close, SEAL, PAPER) else run.set("시작", R.drawable.pn_start, SEAL)
        if (fitting) fitBtn.set("찾는 중", R.drawable.pn_fit, SEAL, PAPER) else fitBtn.set("자동 맞추기", R.drawable.pn_fit)
        gameBtn.set("게임: ${Store.NAMES[st.game]}", intArrayOf(R.drawable.pn_chess, R.drawable.pn_go, R.drawable.pn_omok)[st.game])
        lvBtn.set("실력: ${Store.LEVELS[st.level]}", if (st.level == 3) R.drawable.pn_god else R.drawable.pn_strong)
        val sec = st.limit; secBtn.visibility = if (st.level == 3 || ch > 0) View.VISIBLE else View.GONE; secBtn.set("한 수 시간: 최대 ${sec}초", R.drawable.pn_sec, l = "$sec")
        if (st.askColor) colorBtn.set("색 고르기: 켬", R.drawable.pn_color) else colorBtn.set("색 고르기: 끔", R.drawable.pn_color_off)
        if (st.ban) banBtn.set("33 금지", R.drawable.pn_33_off) else banBtn.set("33 허용", R.drawable.pn_33); banBtn.visibility = if (st.game == 2) View.VISIBLE else View.GONE
        okBtn.visibility = if (st.game != 0) View.VISIBLE else View.GONE; okPos.visibility = if (st.game != 0 && st.useOk) View.VISIBLE else View.GONE
        // 둘째 줄이 다섯 개로 꽉 차면 33은 셋째 줄로
        seat33()
        if (st.useOk) okBtn.set("두기 버튼: 켬", R.drawable.pn_ok) else okBtn.set("두기 버튼: 끔", R.drawable.pn_ok_off)
    }

    // ───────── 판 위치 맞추기 ─────────
    private var edit: View? = null
    @SuppressLint("ClickableViewAccessibility")
    fun editRect() {
        if (edit != null) return; hidePanel()
        val s = screen(); val n = if (st.game == 0) 9 else st.size; val m = if (st.game == 0) 0f else s.width() / (n + 1f)
        val r = st.rect ?: floatArrayOf(m, s.height() * .3f, s.width() - m, s.height() * .3f + s.width() - 2 * m)
        val p = Paint(Paint.ANTI_ALIAS_FLAG); val hs = dp(16).toFloat()
        val v = object : View(this) {
            var g = 0; var lx = 0f; var ly = 0f
            override fun onDraw(c: Canvas) {
                val o = IntArray(2); getLocationOnScreen(o); c.translate(-o[0].toFloat(), -o[1].toFloat())
                c.drawColor(Color.argb(60, 0, 0, 0)); p.color = SEAL; p.strokeWidth = dp(1).toFloat().coerceAtLeast(2f)
                for (i in 0 until n) { val x = r[0] + (r[2] - r[0]) * i / (n - 1); val y = r[1] + (r[3] - r[1]) * i / (n - 1); c.drawLine(x, r[1], x, r[3], p); c.drawLine(r[0], y, r[2], y, p) }
                for ((x, y) in listOf(r[0] to r[1], r[2] to r[3])) { p.color = SEAL; c.drawRect(x - hs, y - hs, x + hs, y + hs, p); p.color = Color.WHITE; c.drawRect(x - hs * .25f, y - hs * .8f, x + hs * .25f, y + hs * .8f, p); c.drawRect(x - hs * .8f, y - hs * .25f, x + hs * .8f, y + hs * .25f, p) }
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { lx = e.rawX; ly = e.rawY; val t = hs * 2.4f
                        g = when { hypot(lx - r[0], ly - r[1]) < t -> 1; hypot(lx - r[2], ly - r[3]) < t -> 2; lx > r[0] && lx < r[2] && ly > r[1] && ly < r[3] -> 3; else -> 0 } }
                    MotionEvent.ACTION_MOVE -> { val dx = e.rawX - lx; val dy = e.rawY - ly; lx = e.rawX; ly = e.rawY
                        if (g == 1 || g == 3) { r[0] += dx; r[1] += dy }; if (g == 2 || g == 3) { r[2] += dx; r[3] += dy }
                        if (r[2] - r[0] < dp(120)) r[2] = r[0] + dp(120); if (r[3] - r[1] < dp(120)) r[3] = r[1] + dp(120); invalidate() }
                }
                return true
            }
        }
        val tail = " 대충 맞추면 나머지는 자동으로 딱 맞춤."
        val root = FrameLayout(this); root.addView(v)
        val bar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(PAPER); setPadding(dp(14), dp(10), dp(14), dp(14)) }
        bar.addView(TextView(this).apply { text = if (st.game == 0) "빨간 두 모서리를 판의 바깥 모서리에 맞춰." + tail else "빨간 두 모서리를 맨 끝 줄이 만나는 점에 맞춰." + tail; textSize = 14f; setTextColor(INK) })
        val row = LinearLayout(this).apply { setPadding(0, dp(10), 0, 0) }
        fun add(b: View, w: Float) = row.addView(b, LinearLayout.LayoutParams(0, dp(46), w).apply { if (row.childCount > 0) marginStart = dp(8) })
        add(btn("취소", PAPER, INK) { closeEdit(true) }, .7f)
        add(btn("맞춤", SEAL, Color.WHITE) { closeEdit(false); h.postDelayed({ snap(r) }, 450) }, 1f)
        bar.addView(row)
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, if (r[1] > s.height() * .28f) Gravity.TOP else Gravity.BOTTOM).apply { topMargin = dp(36); bottomMargin = dp(40) })
        wm.addView(root, olp(-1, -1)); edit = root
    }
    /** 이 자리에 두기 버튼 위치 맞추기 */
    @SuppressLint("ClickableViewAccessibility")
    private fun editOk() {
        if (edit != null) return; hidePanel()
        val s = screen(); val hw = dp(44).toFloat(); val hh = dp(20).toFloat(); val b = st.rect
        val o = st.ok ?: floatArrayOf(s.width() / 2f, (if (b == null || st.land) s.height() * .8f else b[3] + dp(90)).coerceIn(s.height() * .5f, s.height() - dp(80).toFloat()))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val v = object : View(this) {
            var on = false; var lx = 0f; var ly = 0f
            override fun onDraw(c: Canvas) {
                val at = IntArray(2); getLocationOnScreen(at); c.translate(-at[0].toFloat(), -at[1].toFloat()); c.drawColor(Color.argb(60, 0, 0, 0))
                // 가운데는 비워서 밑의 버튼이 보이게
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(3).toFloat(); p.color = SEAL; c.drawRect(o[0] - hw, o[1] - hh, o[0] + hw, o[1] + hh, p)
                p.strokeWidth = dp(2).toFloat(); c.drawLine(o[0] - dp(8), o[1], o[0] + dp(8), o[1], p); c.drawLine(o[0], o[1] - dp(8), o[0], o[1] + dp(8), p); p.style = Paint.Style.FILL
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { lx = e.rawX; ly = e.rawY; on = abs(lx - o[0]) < hw * 1.4f && abs(ly - o[1]) < hh * 2; if (!on) { o[0] = lx; o[1] = ly; on = true; invalidate() } }
                    MotionEvent.ACTION_MOVE -> if (on) { o[0] = (o[0] + e.rawX - lx).coerceIn(0f, s.width() - 1f); o[1] = (o[1] + e.rawY - ly).coerceIn(0f, s.height() - 1f); lx = e.rawX; ly = e.rawY; invalidate() }
                }
                return true
            }
        }
        val root = FrameLayout(this); root.addView(v)
        val bar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(PAPER); setPadding(dp(14), dp(10), dp(14), dp(14)) }
        bar.addView(TextView(this).apply { text = "빨간 네모의 가운데를 게임의 '이 자리에 두기' 버튼 위로 옮겨. 버튼이 안 보이면 취소하고, 게임에서 자리를 한 번 눌러 버튼을 띄운 뒤 다시 켜."; textSize = 14f; setTextColor(INK) })
        val row = LinearLayout(this).apply { setPadding(0, dp(10), 0, 0) }
        row.addView(btn("취소", PAPER, INK) { if (st.ok == null) st.useOk = false; closeEdit(true) }, LinearLayout.LayoutParams(0, dp(46), .7f))
        row.addView(btn("저장", SEAL, Color.WHITE) { st.ok = o; Log.i(TAG, "두기 버튼 자리 ${o.joinToString()}"); msg = "두기 버튼 위치 저장됨"; closeEdit(true) }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginStart = dp(8) })
        bar.addView(row)
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, if (o[1] > s.height() * .45f) Gravity.TOP else Gravity.BOTTOM).apply { topMargin = dp(36); bottomMargin = dp(40) })
        wm.addView(root, olp(-1, -1)); edit = root
    }
    private fun closeEdit(show: Boolean) { edit?.let { runCatching { wm.removeView(it) } }; edit = null; if (show) showPanel() }
    private fun snap(r: FloatArray) { val t = spin
        shot { v -> if (v == null) { msg = "화면을 못 찍음 (캡처 막힌 앱?)"; showPanel(); return@shot }
            pool.execute { val n = if (st.game == 0) 9 else st.size; val s = v.snap(r, n, st.game == 0)
                h.post { if (t != spin) { msg = "화면이 돌아가서 저장 안 함"; showPanel(); return@post }; st.rect = s; chess = null; Log.i(TAG, "rect ${s.joinToString()}"); msg = "판 위치 저장됨"; hidePanel(); showPanel() } } }
    }

    // ───────── 화면 찍기 ─────────
    private fun shot(done: (Vision?) -> Unit) {
        takeScreenshot(Display.DEFAULT_DISPLAY, pool, object : TakeScreenshotCallback {
            override fun onSuccess(res: ScreenshotResult) {
                val v = try { val hw = Bitmap.wrapHardwareBuffer(res.hardwareBuffer, res.colorSpace)!!; val b = hw.copy(Bitmap.Config.ARGB_8888, false); hw.recycle(); res.hardwareBuffer.close()
                    val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); Vision(px, b.width, b.height).also { b.recycle() } } catch (e: Exception) { Log.e(TAG, "shot", e); null }
                h.post { done(v) }
            }
            override fun onFailure(c: Int) { h.postDelayed({ if (c == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) shot(done) else done(null) }, 350) }
        })
    }

    // ───────── 두기 ─────────
    @Volatile var running = false; private set
    val onGo get() = st.game == 1
    @Volatile private var gen = 0                       // 정지하면 예전 일은 버림
    private var chess: Vision.Chess? = null; private var track: Track? = null
    private var seen: String? = null; private var same = 0; private var bad = 0
    private var base: String? = null          // 내가 두고 난 판 (이대로면 상대 기다림)
    private var before: String? = null; private var want: String? = null; private var move = ""; private var idx = -1
    private var tries = 0; private var tapAt = 0L; private var me = 1; private var count = 0; private var fail = 0

    /** pick: 내 색 0 알아서 1 흑 2 백 */
    private var pick = 0; private var choosing = false
    private fun start(color: Int) {
        pick = color; choosing = false; Log.i(TAG, "내 색 ${arrayOf("자동", "흑", "백")[color]}")
        if (st.useOk && st.ok == null) { editOk(); return }
        restore(); if (st.game == 0 && chess == null) Vision.Chess().let { if (it.load(looks)) chess = it }; gap = false; jumped = false; lined = false
        unflash(); done = null; chOpen = false; walked = false; dead = false; exc = 0; odd = false; frozen = HashSet(); running = true; fitting = false; quiz = 0; whose = 0; ready = false; todo = null; oppPass = false; wasMini = false; rate = -1; thinking = false; gen++; seen = null; same = 0; bad = 0; base = null; before = null; want = null; tries = 0; count = 0; fail = 0; first = true; track = null; startAt = System.currentTimeMillis(); lostAsked = false
        if (!st.mini) resize(true)      // 시작하면 그 자리에서 작은 네모로
        val g = gen
        if (st.rect != null) { say("판 읽는 중…"); h.postDelayed({ scan(g) }, 400) }
        else seek(200) { ok -> if (ok) { say("판 읽는 중…"); h.postDelayed({ scan(g) }, 1300) } else { stop("판을 $failWhy · 직접 맞춰 줘"); editRect() } }
    }
    fun stop(s: String) { if (running && (rec?.plies?.size ?: 0) >= 6) asking = true; running = false; quiz = 0; whose = 0; thinking = false; todo = null; choosing = false; wasMini = false; gen++; if (fitting) { fitting = false; veil() }; touchable(true); msg = s; if (s.isNotEmpty()) Log.i(TAG, s); refresh() }
    private var first = true; private var startAt = 0L; private var lostAsked = false

    // ───────── 기록 ─────────
    private var rec: Rec? = null; private var asking = false
    private fun newRec(b: String): Rec {
        // 내가 흑인데 상대가 이미 첫 수를 둔 판이면 시작 배치부터
        val s = if (st.game == 0 && b != Track.START && me == 2 && Learn.chessMove(Track.START, b, true) != null) Track.START else if (st.game != 0 && b.count { it != '0' } == 1) "0".repeat(b.length) else b
        return Rec(System.currentTimeMillis(), st.game, if (st.game == 0) 8 else st.size, me, st.level, s, st.ban).also { it.ch = st.ch; it.chPawn = st.chPawn }
    }
    /** 내 차례 판을 보고 상대가 둔 수를 적음 */
    private fun seeOpp(b: String, pass: Boolean) { val r = rec ?: return; if (pass) { r.add(false, "pass", b); return }; if (b == r.last) return
        val m = if (st.game == 0) Learn.chessMove(r.last, b, me == 2) else Learn.stoneMove(r.last, b, '0' + (3 - me)).let { if (it < 0) null else "$it" }
        r.add(false, m ?: "?", b) }
    /** 결과가 정해짐 → 저장하고 분석 */
    private fun finish(result: Int, why: String) {
        asking = false; val r = rec ?: return; rec = null; now.delete()
        // 챌린지: 마지막 수를 두자마자 결과 화면이 판을 가렸으면 그 수도 셈
        val w = want; if (r.ch > 0 && result in 1..2 && w != null && w != r.last && r.plies.lastOrNull()?.mine != true) { r.add(true, if (r.game == 0) move else "$idx", w); if (odd) exc++; if (r.game == 0 && Challenge.far(w, me == 1)) walked = true }; want = null
         if (r.ch > 0) { r.exc = exc; r.walked = walked; r.dead = dead }; if (r.plies.size < 4) { refresh(); return }
        r.result = result; r.why = why; recs.save(r); Log.i(TAG, "기록 저장 ${Rec.RESULT[result]} ${r.plies.size}수 $why")
        if (r.ch > 0) { if (result != 3) { done = r; if (r.ch == Challenge.FAST && r.won && r.whole && st.best(r.game, r.size, r.moves)) Log.i(TAG, "최고 기록 ${r.moves}"); Log.i(TAG, "챌린지 ${if (r.won) "성공" else "실패"} ${r.chName} 예외 $exc") }; msg = "" }
        else if (result == 0) { msg = "졌다 · 이유 찾는 중"; Analyzer.run(this, r.id) { x -> if (!running && x != null) { msg = Analyzer.reason(x); refresh() } }; watch(r.id) } else if (msg.isEmpty()) msg = "기록에 저장함"
        refresh()
    }
    private fun watch(id: Long) { val p = Analyzer.progress[id] ?: return; if (!running) { msg = "졌다 · 이유 찾는 중 $p"; refresh() }; h.postDelayed({ watch(id) }, 500) }

    // ───────── 자동 맞추기: 누르면 화면에서 판을 찾아 판 위치로 저장 (최대 15초) ─────────
    private var fitting = false; private var failWhy = ""; private var flash: View? = null
    private fun autoFit() {
        if (fitting || edit != null) return
        val live = running; choosing = false; unflash(); gen++; touchable(true); Log.i(TAG, "자동 맞추기")
        if (live) { if (thinking && passing) oppPass = true; thinking = false; seen = null; same = 0; bad = 0; ready = false; tapAt = System.currentTimeMillis() }
        val big = !st.mini; if (big) resize(true); val g = gen
        seek(250) { ok ->
            if (!live && ok) chess = null
            if (big && (!live || quiz != 0)) resize(false)
            say(if (ok) "완료 · 판 위치 저장됨" else "$failWhy · " + if (st.rect == null) "판이 보일 때 다시 누르거나 판 위치로 직접 맞춰 줘" else "전에 맞춘 위치 그대로 둠")
            if (live && quiz == 0) h.postDelayed({ scan(g) }, 1300)
        }
    }
    private fun seek(ms: Long, done: (Boolean) -> Unit) { val g = gen; fitting = true; say("판 찾는 중…"); val until = System.currentTimeMillis() + 15000; h.postDelayed({ look(g, until, done) }, ms) }
    private fun look(g: Int, until: Long, done: (Boolean) -> Unit) {
        if (g != gen) return
        panel?.visibility = View.INVISIBLE      // 찍는 동안만 창을 숨겨서 판을 안 가리게
        h.postDelayed({ if (g == gen) shot { v -> if (g != gen) return@shot
            veil()
            if (v == null) { fitting = false; failWhy = "화면을 못 찍음 (캡처 막힌 앱?)"; Log.i(TAG, failWhy); done(false); return@shot }
            pool.execute { val r = try { v.detect(if (st.game == 0) 9 else st.size, st.game == 0)?.takeIf { st.game == 0 || v.stones(it, st.size) != null } } catch (e: Exception) { Log.e(TAG, "detect", e); null }
                h.post { if (g != gen) return@post
                    if (r != null) { Log.i(TAG, "판 찾음 ${r.joinToString()}"); fitting = false; st.rect = r; mark(r); done(true) }
                    else if (System.currentTimeMillis() < until) h.postDelayed({ look(g, until, done) }, 900)
                    else { Log.i(TAG, "판 못 찾음"); fitting = false; failWhy = "못찾음"; done(false) } } } } }, 200)
    }
    /** 찾은 자리에 빨간 테두리를 잠깐 보여 줌 */
    private fun mark(r: FloatArray) {
        unflash(); val e = edge(); val p = Paint().apply { style = Paint.Style.STROKE; strokeWidth = dp(4).toFloat(); color = SEAL }
        val v = object : View(this) { override fun onDraw(c: Canvas) { val at = IntArray(2); getLocationOnScreen(at); c.drawRect(r[0] - e - at[0], r[1] - e - at[1], r[2] + e - at[0], r[3] + e - at[1], p) } }
        runCatching { wm.addView(v, olp(-1, -1).apply { flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE }); flash = v }
        h.postDelayed({ if (flash === v) unflash() }, if (running) 1000 else 2000)
    }
    private fun unflash() { flash?.let { runCatching { wm.removeView(it) } }; flash = null }
    /** 지금 나올 수 있는 체스판들 (못 알아본 칸 채우기용) */
    private fun can(): Set<String>? { if (st.game != 0) return null; val w = want; val z = rec?.takeIf { first && it.game == 0 && it.plies.isNotEmpty() }; val b = w ?: base ?: z?.last ?: return null; val o = Moves.next(b, (if (w == null && base == null) z!!.me else me) == 2); o += b; if (w == null && base == null) pend?.let { o += it.first; o += Moves.next(it.first, z!!.me == 2) }; if (w != null) { o += before!!; if (move.length == 5) for (c in "qrbn") o += String(Track.apply(before!!.toCharArray(), move.take(4) + c)) }; return o }
    private fun promoted(b: String?) = b != null && b[Track.sq(move)] == '.' && b[Track.sq(move.substring(2))] != (if (me == 1) 'P' else 'p')
    private var promoTry = 0; private var promoMiss = 0; private var badWhy = ""

    private fun scan(g: Int) {
        if (g != gen) return
        val r0 = st.rect; if (r0 == null) { stop("이 방향은 판 위치가 없어. '판 위치'를 눌러 맞춰 줘"); if (st.mini) resize(false); return }
        if (st.useOk && st.ok == null) { stop("이 방향은 두기 버튼 위치가 없어. '버튼 위치'를 눌러 맞춰 줘"); if (st.mini) resize(false); return }
        val key = st.key; ready = true
        // 창이 판을 가리면 비켜 줌
        if (covers()) { place(); panel?.let { runCatching { wm.updateViewLayout(it, plp) } }; if (!covers()) { Log.i(TAG, "창 비킴"); h.postDelayed({ scan(g) }, 300); return } }
        val can = can(); val hidden = covers(); val pm = want != null && tries > 0 && st.game == 0 && move.length == 5 && todo == null; val bd = before; val mv = move; val old = base ?: before
        if (gap && !getSystemService(android.os.PowerManager::class.java).isInteractive) { again(g, 3000); return }      // 화면이 꺼져 있으면 쉼
        val lost = gap && !first; val last = want ?: base ?: before; val hunt = lost && bad % 6 == 4
        val fix = bad > 0 && bad % 8 == 6 && !first && old != null
        shot { v ->
            if (g != gen) return@shot
            if (v == null) { if (first && !gap) stop("화면을 못 찍음 (캡처 막힌 앱?)") else { badWhy = "화면을 못 찍음"; judge(g, null, "") }; return@shot }
            pool.execute {
                if (g != gen) return@execute
                var r: FloatArray = r0; var err = ""; var why = ""
                fun see(q: FloatArray) = if (st.game == 0) chess?.let { c -> c.read(v, q, can)?.let { String(c.norm(it)) } } else v.stones(q, st.size)?.joinToString("")
                fun grid() = v.detect(if (st.game == 0) 9 else st.size, st.game == 0)
                var now1: String? = try {
                    if (st.game == 0) {
                        var c = chess
                        if (c == null) { c = Vision.Chess(); if (c.learn(v, r)) { chess = c; c.save(looks); h.post { if (g == gen) say("기물 32개 자동 세팅됨") } } else { err = c.error; c = null } }
                        else if (first) { val c2 = Vision.Chess(); if (c2.learn(v, r)) { chess = c2; c = c2; c2.save(looks) } }     // 새 판이면 다시 세팅
                        if (c != null && fix && can != null) c.relocate(v, r, can)?.let { if (kotlin.math.abs(it[1] - r[1]) > 3) { st.put(key, it); r = it; Log.i(TAG, "판 위치 다시 맞춤 ${it.joinToString()}") } }
                        val x = c?.read(v, r, can); if (x == null && c != null) why = if (c.badCount in 1..3) "${Track.nm(c.screen(c.badCell))} 칸을 못 알아봄" else "판이 가려졌거나 다른 화면"
                        if (first && x != null) c!!.turnBy(x)
                        x?.let { String(c!!.norm(it)) }
                    } else {
                        if (fix) v.relocate(r, st.size, old!!)?.let { if (kotlin.math.abs(it[1] - r[1]) > 3) { st.put(key, it); r = it; Log.i(TAG, "판 위치 다시 맞춤 ${it.joinToString()}") } }
                        v.stones(r, st.size)?.joinToString("").also { if (it == null) why = "판이 가려졌거나 다른 화면" }
                    }
                } catch (e: Exception) { Log.e(TAG, "read", e); null }
                // 바둑·오목은 자리가 틀려도 뭔가 읽히므로, 처음 한 번 판 선이 더 잘 맞는 자리가 있는지 봄
                if (first && !lined && st.game != 0 && now1 != null) try { lined = true; grid()?.let { q -> if (!near(q, r) && v.fit(q, st.size) > v.fit(r, st.size) + .15f) { st.put(key, q); r = q; now1 = see(q); Log.i(TAG, "판 자리를 새로 찾음 ${q.joinToString()}") } } } catch (e: Exception) { Log.e(TAG, "find", e) }
                // 처음인데 저장된 자리에 판이 없으면 화면 전체에서 찾음
                if (first && !lost && now1 == null && bad % 6 == 3) try { grid()?.let { q -> val c = chess
                    if (st.game == 0) { val c2 = Vision.Chess(); if (c2.learn(v, q)) { chess = c2; c2.save(looks); now1 = String(c2.norm(c2.read(v, q)!!)) } else if (c != null) c.read(v, q, can)?.let { c.turnBy(it); now1 = String(c.norm(it)) } } else now1 = see(q)
                    if (now1 != null) { st.put(key, q); r = q; err = ""; Log.i(TAG, "판 자리를 새로 찾음 ${q.joinToString()}") } } } catch (e: Exception) { Log.e(TAG, "find", e) }
                // 판이 사라진 뒤: 진짜 그 판인지 확인하고, 자리가 바뀌었으면 화면 전체에서 찾음
                if (lost && last != null) try {
                    val x = now1; if (x != null && !(same(last, x) || tinted(v, r) || near(grid(), r))) { now1 = null; why = "다른 화면" }
                    if (now1 == null && hunt) grid()?.let { q -> see(q)?.let { y -> if (same(last, y) || tinted(v, q)) { st.put(key, q); r = q; now1 = y; Log.i(TAG, "판 자리가 바뀜 ${q.joinToString()}") } } }
                } catch (e: Exception) { Log.e(TAG, "find", e); now1 = null }
                else if (st.game != 0 && now1 != null) tone = v.tone(r, st.size)
                val b = now1
                if (hidden && b == null) why = "떠 있는 창이 판을 가림"
                if (b == null && bad == 5) runCatching { Unread.save(this, v, r, why) }
                // 승진: 고르는 창에서 기물을 찾아 누름
                if (pm && !promoted(b) && System.currentTimeMillis() - tapAt > 700 && chess != null) {
                    val c = chess!!; val q = if (promoTry < 2) c.find(v, r, if (me == 1) mv[4].uppercaseChar() else mv[4], c.norm(bd!!.toCharArray()), c.screen(Track.sq(mv.substring(2))), 0) else null
                    h.post { if (g != gen) return@post
                        if (q != null) { promoTry++; Log.i(TAG, "자동 승진 누름 ${q.joinToString()}"); say("${piece(mv[4])} 자동으로 고름"); tapAt = System.currentTimeMillis(); touch(listOf(floatArrayOf(q[0], q[1])), g) { tapAt = System.currentTimeMillis(); again(g, 900) } }
                        else if (b == bd && tries < 2 && System.currentTimeMillis() - tapAt > 2500) tap(g)
                        else { if (++promoMiss >= 3 || promoTry >= 2) ask("${piece(mv[4])}으로 바꾸기".replace("나이트으로", "나이트로"), "${mv.substring(0, 2)} → ${mv.substring(2, 4)}"); again(g, 500) } }
                    return@execute
                }
                h.post { if (g == gen) { badWhy = why; judge(g, b, err) } }
            }
        }
    }
    private fun piece(c: Char) = when (c) { 'q' -> "퀸"; 'r' -> "룩"; 'b' -> "비숍"; else -> "나이트" }
    // ───────── 판이 사라졌을 때 ─────────
    private var gap = false; private var jumped = false; private var ice: Set<Int>? = null
    private fun step(a: String, b: String, m: Int) = if (st.game == 0) Learn.chessMove(a, b, m == 2) != null else Learn.stoneMove(a, b, '0' + (3 - m)) >= 0 && a.indices.none { b[it] == '0' + m && a[it] != b[it] }
    private var tone: FloatArray? = null; private var lined = false
    /** 판 바닥색이 두던 판과 같은지 */
    private fun tinted(v: Vision, r: FloatArray): Boolean { val a = tone ?: return false; val b = v.tone(r, st.size); return (0..2).all { kotlin.math.abs(a[it] - b[it]) < 16 } }
    private fun near(q: FloatArray?, r: FloatArray) = q != null && (0..3).all { kotlin.math.abs(q[it] - r[it]) < (r[2] - r[0]) / st.size / 2 }
    /** 돌만 보고도 두던 판이 확실한지. 체스는 기물 모양이 다 읽혔으면 판이 맞음 */
    private fun same(a: String, b: String) = st.game == 0 || sure(a, b) || (a.count { it != '0' } >= 3 && (a == b || step(a, b, me)))
    /** 두던 돌이 다 남아 있어서 그 판이 확실한지 */
    private fun sure(a: String, b: String) = a.count { it != '0' } >= 6 && a.indices.all { a[it] == '0' || a[it] == b[it] }
    /** 다시 보인 판이 두던 판(a)과 어떤 사이인지: 1 그대로거나 한 수 뒤 2 새 게임 3 몇 수 지났거나 무른 판 */
    private fun kind(a: String, b: String) = if (b == a || b == before || b == base || step(a, b, me)) 1 else if (if (st.game == 0) b == Track.START else b.all { it == '0' }) 2 else 3
    /** 두던 판을 파일로 (앱이 꺼졌다 켜져도 이어 두게) */
    private val looks by lazy { java.io.File(filesDir, "chess.bin") }
    private val now by lazy { java.io.File(filesDir, "now.json") }
    private fun keep() { val r = rec ?: return; if (r.ch > 0) { r.exc = exc; r.walked = walked; r.dead = dead }
        val w = want; val t = r.json().also { if (w != null) it.put("want", w).put("move", if (r.game == 0) move else "$idx").put("odd", odd) }.put("ice", org.json.JSONArray(frozen.toList())).toString(); runCatching { val f = java.io.File(filesDir, "now.tmp"); f.writeText(t); f.renameTo(now) } }
    /** 누른 뒤 확인 못 하고 멈춘 내 수: 판, 수, 예외인지 */
    private var pend: Triple<String, String, Boolean>? = null
    private fun restore() { pend = null; val o = rec; if (o != null) { ice = HashSet(frozen); want?.let { pend = Triple(it, if (o.game == 0) move else "$idx", odd) }; return }
        val j = runCatching { org.json.JSONObject(now.readText()) }.getOrNull() ?: return; val r = runCatching { Rec.of(j) }.getOrNull() ?: return
        rec = r; ice = j.optJSONArray("ice")?.let { a -> (0 until a.length()).map { a.getInt(it) }.toSet() }; if (j.has("want")) pend = Triple(j.getString("want"), j.getString("move"), j.optBoolean("odd"))
        if (r.game == 0 && st.game == 0 && chess == null) Vision.Chess().let { if (it.load(looks)) chess = it }
        Log.i(TAG, "저장된 판 불러옴 ${r.plies.size}수") }

    private fun again(g: Int, ms: Long = 350) { h.postDelayed({ scan(g) }, ms) }

    private fun judge(g: Int, b: String?, err: String) {
        if (b == null) { seen = null; if (++bad == 3 && !first) gap = true; if (bad == 6 && todo == null) say(err.ifEmpty { badWhy } + if (first) " · 자동 맞추기를 눌러 봐" else ""); if (bad == 3 && st.ch > 0 && want != null) ended(g); if (bad == 10 && !lostAsked && want == null && base != null) { lostAsked = true; guessLost(g) }; if (first && !gap) { if (bad > (if (todo == null) 60 else 500)) { stop("판이 안 보임 → 자동 정지 (판을 띄우고 자동 맞추기를 눌러 봐)"); return } }
            else if (bad == 10) { if (todo == null) say("판을 기다리는 중 · 다시 보이면 이어 둠"); keep() }
            again(g, if (bad < 100) 600 else if (bad < 300) 1500 else 3000); return }
        bad = 0
        if (b != seen) { seen = b; same = 1; again(g); return }
        if (++same < 2) { again(g); return }
        // 판이 사라졌다가 다시 보임 → 마지막 판과 견줘서 이어 둠
        val last = want ?: base ?: before
        if (gap && !first && last != null) { gap = false; when (kind(last, b)) {
            1 -> { Log.i(TAG, "판 돌아옴 · 이어 둠"); if (want != null && b == before) { tries = 0; tapAt = 0 }; if (todo == null) say("판이 돌아옴 · 이어 둠") }
            2 -> { stop("새 게임이 시작됨 · 이어 두려면 시작을 눌러 줘"); return }
            else -> { Log.i(TAG, "판 돌아옴 · 몇 수 지났거나 무른 판"); finishTodo(); want = null; base = null; before = null; track = null; first = true; jumped = true; pick = if (st.game == 0) 3 - me else me; whose = 0 }
        } }
        // 내가 방금 누른 뒤
        // 생각하는 동안 판이 바뀌었으면 누르지 않고 다시 봄
        if (want != null && tries == 0 && b != before) { Log.i(TAG, "생각하는 사이 판이 바뀜"); want = null; seen = null; again(g); return }
        if (want != null) {
            if (b == before) {
                if (System.currentTimeMillis() - tapAt < 2500) { again(g); return }
                if (move.length == 5 && tries > 0) { again(g, 500); return }      // 승진: 사람이 고를 때까지 기다림
                if (tries < 3) { tap(g); return }
                say("눌러도 안 둬짐 · 상대 차례면 기다리는 중"); base = b; want = null; again(g, 800); return
            }
            val done = if (st.game == 0) b[Track.sq(move)] != before!![Track.sq(move)] && (move.length < 5 || b[Track.sq(move.substring(2))] != (if (me == 1) 'P' else 'p')) else true      // 바둑·오목: 두 번 똑같이 읽힌 판이 전과 다르면 둔 것 (두자마자 되따여도)
            if (!done) {
                // 오래 어긋나 있으면 지금 판을 기준으로 다시 생각
                if (System.currentTimeMillis() - tapAt > 10000 && move.length < 5) { Log.i(TAG, "판을 다시 봄"); want = null; base = null; track = null } 
                again(g); return }
            count++;             // 승진: 다른 기물을 골랐어도 고른 대로 따라감
            if (move.length == 5) { val t = Track.sq(move.substring(2)); if (b[t] != '.' && b[t].isUpperCase() == (me == 1)) { want = StringBuilder(want!!).also { it.setCharAt(t, b[t]) }.toString(); move = move.take(4) + b[t].lowercaseChar() } }
            if (st.game == 0) track?.see(want!!.toCharArray()); finishTodo(); base = want; want = null; fail = 0
            rec?.add(true, if (st.game == 0) move else "$idx", base!!); if (st.ch > 0) { if (odd) { exc++; Challenge.moved(frozen, move); Log.i(TAG, "예외 $exc") }; if (st.game == 0 && Challenge.far(base!!, me == 1)) walked = true }; if (st.game == 0) mated(g)
            Log.i(TAG, "played $count"); keep()
        }
        if (st.game == 2) Track.five(b, st.size).let { if (it != '0') { val w = it == '0' + me; if (!w && rec != null && rec!!.last != b) seeOpp(b, false); stop(if (it == '0' + me) "이겼다! ${count}수 둠" else "졌다 · ${count}수 둠"); finish(if (w) 1 else 0, "다섯 줄 완성"); return } }
        // 색이 '자동'인데 빈 판이면 상대가 먼저 두는지 잠깐 봄
        if (first && st.game != 0 && pick == 0 && b.all { it == '0' } && System.currentTimeMillis() - startAt < 4000) { again(g, 500); return }
        // 멈추기 직전에 누른 내 수가 둬져 있으면 그것도 넣음
        if (first && !jumped) rec?.let { o -> pend?.let { (w, m, x) -> pend = null; if (o.game == st.game && w.length == b.length && b != o.last && o.plies.lastOrNull()?.mine != true && (b == w || step(w, b, o.me))) { o.add(true, m, w)
            if (o.ch > 0) { if (x) { o.exc++; ice = HashSet(ice ?: emptySet()).also { f -> Challenge.moved(f, m) } }; if (o.game == 0 && Challenge.far(w, o.me == 1)) o.walked = true } } } }
        // 돌이 다 남아 있고 몇 수 더 지난 판이면 색은 알고 차례만 물음
        if (first && !jumped && whose == 0 && st.game != 0) rec?.let { o -> if (o.game == st.game && o.last.length == b.length && o.ch == st.ch && (pick == 0 || pick == o.me) && o.last != b && !step(o.last, b, o.me) && sure(o.last, b)) { jumped = true; pick = o.me } }
        // 저장된 판 그대로거나 상대가 한 수 둔 판이면 안 묻고 이어 둠
        val old = rec.takeIf { first && !jumped && whose == 0 && it != null && it.game == st.game && it.last.length == b.length && it.ch == st.ch && (pick == 0 || pick == (if (st.game == 0) 3 - it.me else it.me)) && (it.last == b || step(it.last, b, it.me)) && it.plies.isNotEmpty() }
        if (old != null) { pick = if (st.game == 0) 3 - old.me else old.me; whose = if (old.last != b || !old.plies.last().mine) 1 else 2; Log.i(TAG, "저장된 판 이어 둠") }
        if (first && jumped && st.game == 0 && whose == 0) { quiz = 2; ask("지금 누구 차례?", "두던 판을 이어서 둠"); return }
        if (first && old == null && st.game == 0 && whose == 0 && b != Track.START && b !in Moves.next(Track.START, true)) { quiz = 2; ask("지금 누구 차례?", "두던 판을 이어서 둠"); return }
        if (first && st.game != 0 && whose == 0 && unsure(b)) { quiz = if (pick == 0) 1 else 2; ask(if (quiz == 1) "내 색이 뭐야?" else "지금 누구 차례?", "두던 판을 이어서 둠"); return }
        if (first) { first = false; val go = begin(b); whose = 0; if (!go) base = b
            if (old != null) { exc = old.exc; walked = old.walked; dead = old.dead; frozen = HashSet(ice ?: Challenge.frozen(st.ch, b, me == 1)) }
            val hopped = jumped; if (jumped) { jumped = false; rec?.let { it.add(false, "?", b); exc = it.exc; walked = it.walked; dead = it.dead } }; ice = null
            // 멈췄다가 같은 판을 이어서 두면 기록도 이어감
            val whole = old != null || (hopped && rec != null)
            val o = rec; if (o != null && !whole && !(o.game == st.game && o.me == me && o.last.length == b.length && (o.last == b || (if (o.game == 0) Learn.chessMove(o.last, b, me == 2) != null else Learn.stoneMove(o.last, b, '0' + (3 - me)) >= 0)))) finish(3, "결과 모름")
            if (rec == null) { exc = 0; walked = false; dead = false; done = null; frozen = Challenge.frozen(st.ch, b, me == 1); rec = newRec(b); if (go && rec!!.start != b) seeOpp(b, false) }; asking = false; keep() }
        // 상대가 통과하면 판이 그대로라 안 보임 → 20초 넘게 조용하면 물어봄
        if (b == base && oppPass) { finishTodo(); think(g, b); return }
        if (b == base && st.game == 1 && todo == null && count > 0 && System.currentTimeMillis() - tapAt > 20000) ask(PASSED, "아니면 그냥 두면 돼", false)
        if (b == base) { if (todo == null) say("상대 기다리는 중 · ${count}수 둠"); again(g, 450); return }
        // 새 판이 시작됐으면 처음부터
        if (st.game == 0 && b == Track.START && base != null) { first = true; track = null; again(g); return }
        if (st.game != 0 && b.all { it == '0' } && base != null && base!!.any { it != '0' }) { first = true; base = null; again(g); return }
        if (st.game != 0 && base != null && !oppMoved(b)) { again(g, 500); return }
        finishTodo(); think(g, b)
    }
    /** 돌 놀이에서 상대 돌이 새로 생겼는지 */
    private fun oppMoved(b: String): Boolean { val o = '0' + (3 - me); return b.indices.any { b[it] == o && base!![it] != o } }

    /** 시작할 때 내 차례면 true */
    private fun begin(b: String): Boolean {
        if (st.game == 0) { track = Track(b.toCharArray()); me = when (pick) { 1 -> 2; 2 -> 1; else -> if (chess!!.whiteBottom) 1 else 2 }; return if (whose != 0) whose == 1 else !(b == Track.START && me == 2) }
        val k = b.count { it == '1' }; val w = b.count { it == '2' }
        me = if (pick != 0) pick else if (k == w) 1 else if (k > w) 2 else 1
        return if (whose != 0) whose == 1 else if (k + w == 0) me == 1 else if (st.game == 2 || k + w == 1) (me == 1) == (k == w) else true      // 오목은 돌 수로 누구 차례인지 앎
    }

    /** 상대가 끝내는 수를 두자마자 결과 창이 판을 가린 경우: 상대에게 한 수 만에 끝내는 수가 있었으면 진 것 */
    private fun guessLost(g: Int) { val b = base ?: return; val n = st.size; val o = '0' + (3 - me); val f = if (st.game == 0) track?.fen(me != 1) ?: return else ""
        if (st.game == 1) return
        pool.execute { val lost = if (st.game == 0) runCatching { eng.chess(f, emptyList(), 2, 300).mate == 1 }.getOrDefault(false) else b.indices.any { b[it] == '0' && Track.five(StringBuilder(b).also { x -> x.setCharAt(it, o) }.toString(), n) == o }
            if (lost) h.post { if (g == gen && bad > 0) { stop("졌다 · ${count}수 둠"); finish(0, if (st.game == 0) "체크메이트" else "다섯 줄 완성") } } } }

    /** 한 자리 톡 누르기 */
    private fun play(p: FloatArray, done: () -> Unit) {
        val path = Path().apply { moveTo(p[0].coerceAtLeast(0f), p[1].coerceAtLeast(0f)) }
        val d = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build()
        if (!dispatchGesture(d, object : GestureResultCallback() { override fun onCompleted(x: GestureDescription?) { h.postDelayed(done, 60) }; override fun onCancelled(x: GestureDescription?) { h.postDelayed(done, 60) } }, null)) h.post(done)
    }

    /** 내가 둔 수로 체스가 끝났는지 */
    private fun mated(g: Int) { val f = track?.fen(me != 1) ?: return
        pool.execute { val x = runCatching { eng.chess(f, emptyList(), 0) }.getOrNull() ?: return@execute
            if (x.move == null) h.post { if (g == gen) { val w = x.win == 0.0; stop(if (w) "이겼다! 체크메이트 · ${count}수 둠" else "비겼다 · ${count}수 둠"); finish(if (w) 1 else 2, if (w) "체크메이트" else "스테일메이트") } } } }

    /** 챌린지: 내가 누른 뒤 판이 안 보이면, 그 수로 끝난 것인지 (메이트·다섯 줄) */
    private fun ended(g: Int) { val w = want ?: return
        if (st.game == 2 && Track.five(w, st.size) == '0' + me) { stop("이겼다!"); finish(1, "다섯 줄 완성"); return }; if (st.game != 0) return
        val f = Track(w.toCharArray()).fen(me != 1); pool.execute { val x = runCatching { eng.chess(f, emptyList(), 0) }.getOrNull() ?: return@execute
            if (x.move == null) h.post { if (g == gen && want == w && bad > 0) { val won = x.win == 0.0; stop(if (won) "이겼다! 체크메이트" else "비겼다"); finish(if (won) 1 else 2, if (won) "체크메이트" else "스테일메이트") } } } }

    private fun seat33() {
        val a = row2 ?: return; val c = row3 ?: return; val full = listOf(colorBtn, secBtn, okBtn, okPos, chBtn).count { it.visibility == View.VISIBLE } >= 5; val to = if (full) c else a
        if (banBtn.parent !== to) { (banBtn.parent as? android.view.ViewGroup)?.removeView(banBtn); to.addView(banBtn, LinearLayout.LayoutParams((PW - dp(12) - 4 * dp(5)) / 5, dp(40)).apply { marginStart = if (full) 0 else dp(5) }) }
        c.visibility = if (full && st.game == 2) View.VISIBLE else View.GONE
    }
    private var fell = false
    /** 처음 배치부터 지금까지 둔 수 (같은 모양이 세 번 나와 비기는 것을 엔진이 알게). 빠진 수가 있으면 null */
    private fun history(b: String): List<String>? { val r = rec ?: return null; if (r.start != Track.START || r.last != b || r.plies.any { it.m.length !in 4..5 }) return null
        if (r.plies.isEmpty()) return null; if (r.plies[0].mine != (me == 1)) return null; for (i in 1 until r.plies.size) if (r.plies[i].mine == r.plies[i - 1].mine) return null; return r.plies.map { it.m } }
    private fun think(g: Int, b: String) {
        thinking = true; val ps = oppPass; oppPass = false; passing = ps
        say("${if (st.game == 0) (if (me == 1) "백" else "흑") else if (me == 1) "흑" else "백"} · 생각 중…")
        val prev = base; val lv = st.level; val god = lv == 3; val ms = st.limit * 1000; val ch = st.ch; val pw = st.chPawn; if (st.game == 0 && ch > 0) { Challenge.sync(frozen, b, me == 1); if (Challenge.lost(ch, pw, b, me == 1, frozen)) { if (!dead) Log.i(TAG, "고른 기물 다 잃음"); dead = true } }; val rule = if (dead) "off" else Challenge.option(ch, pw, me == 1, frozen, walked); val ice = HashSet(frozen); val fast = ch == Challenge.FAST; val past = if (st.game == 0 && ch > 0) history(b) else null; val sec = st.sec; val n = st.size; seeOpp(b, ps); keep(); val asked = System.currentTimeMillis(); var known = false
        pool.execute {
            var m: String? = null; var i = -1; var win = .5; var pass = false; var odds = false
            try {
                when (st.game) {
                    0 -> { val t = track ?: Track(b.toCharArray()).also { track = it }; t.see(b.toCharArray()); val f = t.fen(me == 1); val k = if (god || ch > 0) null else mem.get(0, 8, b, me, Analyzer.castle(f)); if (k != null) { m = k; win = -1.0; known = true } else { val t0 = if (god || (ch > 0 && !dead)) ms else null; val r = if (past == null) eng.chess(f, emptyList(), lv, t0, rule) else try { eng.chess(START_FEN, past, lv, t0, rule) } catch (e: Exception) { Log.e(TAG, "지난 수", e); eng.chess(f, emptyList(), lv, t0, rule) }; m = r.move; win = r.win; odds = m != null && !Challenge.allowed(b, m, ch, pw, me == 1, ice) } }
                    1 -> { val k = if (ps || god || fast) null else mem.get(1, n, b, me, "$n")?.takeIf { it != "pass" && Track.goPlay(b, n, it.toInt(), '0' + me) != prev }
                        if (k != null) { i = k.toInt(); m = Engines.vertex(i, n); win = -1.0; known = true } else { val r = eng.go(n, goCmds(b, prev, n) + (if (ps) listOf("play ${if (me == 1) "w" else "b"} pass") else emptyList()), if (me == 1) 'b' else 'w', lv, null, sec, if (fast) b else null, ps); win = r.win; val z = Engines.index(r.move!!, n); if (z < 0) pass = true else { i = z; m = r.move } } }
                    else -> { val ban = st.ban; val k = if (god || fast) null else mem.get(2, n, b, me, "$n")?.takeIf { !ban || it.toInt() !in Omok(n).banned(ByteArray(n * n) { j -> (b[j] - '0').toByte() }, me) }; if (k != null) { i = k.toInt(); m = "o"; win = -1.0; known = true } else { val a = ByteArray(n * n) { (b[it] - '0').toByte() }; val o = omok?.takeIf { it.Z == n } ?: Omok(n).also { omok = it }; val x = if (god || fast) eng.omok(n, b, me, ban, if (ban) o.banned(a, me) else emptyList(), ms) else null; if (x != null) { i = x.first; win = x.second } else { i = o.think(a, me, 2, ban); win = o.winRate }; if (i >= 0) m = "o" } }
                }
            } catch (e: Exception) { Log.e(TAG, "think", e) ; h.post { if (g == gen) { thinking = false; if (++fail > (if (ch > 0) 1 else 3)) stop(if (ch > 0) "이 폰에서는 챌린지가 안 됨" else "계산 실패 → 자동 정지") else { seen = null; again(g, 700) } } }; return@execute }
            val mv = m; val at = i; val rate0 = win; val kn = known
            h.post {
                if (g != gen) return@post
                if (god && !fell && ((st.game == 1 && eng.godGoBad) || (st.game == 2 && eng.godOmokBad))) { fell = true; Log.i(TAG, "무적 안 됨 → 최강"); toast("이 폰에서는 무적이 안 돌아서 최강으로 둠") }
                thinking = false; if (rate0 >= 0) rate = (rate0 * 100).toInt(); if (kn) Log.i(TAG, "배운 수")
                if (pass) { base = b; rec?.add(true, "pass", b); if (ps) { val w = rate0 >= .5; stop("통과 누르면 끝 · ${if (w) "이겼다!" else "졌다"}"); finish(if (w) 1 else 0, "둘 다 통과"); return@post }; ask("통과 누르기"); again(g, 500); return@post }
                if (mv == null) { val l = st.game == 0 && rate0 == 0.0; stop(if (l) "졌다 · 체크메이트" else "비겼다 · ${count}수 둠"); finish(if (l) 0 else 2, if (l) "체크메이트" else if (st.game == 0) "스테일메이트" else "둘 곳 없음"); return@post }
                odd = odds; before = b; move = mv; idx = at; tries = 0; Log.i(TAG, "승률 $rate% 실력 $lv")
                want = if (st.game == 0) String(Track.apply(b.toCharArray(), mv)) else if (st.game == 1) Track.goPlay(b, n, at, '0' + me) else StringBuilder(b).also { it.setCharAt(at, '0' + me) }.toString()
                say("${if (st.game == 0) "${mv.substring(0, 2)} → ${mv.substring(2, 4)}" else if (st.game == 1) mv else "${at % n + 1}열 ${at / n + 1}줄"} 둠${if (kn) " (배운 수)" else ""}")
                promoTry = 0; promoMiss = 0
                keep()
                // 오래 생각했으면 판이 그대로 있는지 보고 나서 누름 (다른 화면을 누르지 않게)
                if (System.currentTimeMillis() - asked > 1500) { tapAt = 0; seen = null; again(g, 0) } else tap(g)
            }
        }
    }
    /** 패를 알 수 있게: 전 판 + 상대가 방금 둔 수 */
    private fun goCmds(b: String, prev: String?, n: Int): List<String> {
        fun set(s: String) = s.indices.filter { s[it] != '0' }.joinToString(" ") { "${if (s[it] == '1') "b" else "w"} ${Engines.vertex(it, n)}" }.let { if (it.isEmpty()) emptyList() else listOf("set_position $it") }
        val o = '0' + (3 - me)
        if (prev != null) { val add = b.indices.filter { b[it] == o && prev[it] != o }; if (add.size == 1 && prev[add[0]] == '0' && b.indices.none { b[it] == '0' + me && prev[it] != b[it] }) return set(prev) + "play ${if (o == '1') "b" else "w"} ${Engines.vertex(add[0], n)}" }
        return set(b)
    }

    private fun tap(g: Int) {
        tries++; tapAt = System.currentTimeMillis(); seen = null; same = 0
        val r = st.rect!!; val pts = ArrayList<FloatArray>()
        if (st.game == 0) { val s = (r[2] - r[0]) / 8; val t = (r[3] - r[1]) / 8
            fun at(q: Int) { val i = chess!!.screen(q); pts += floatArrayOf(r[0] + (i % 8 + .5f) * s, r[1] + (i / 8 + .5f) * t) }
            at(Track.sq(move)); at(Track.sq(move.substring(2)))
        } else { val n = st.size; pts += floatArrayOf(r[0] + (idx % n) * (r[2] - r[0]) / (n - 1), r[1] + (idx / n) * (r[3] - r[1]) / (n - 1)); if (st.useOk) st.ok?.let { pts += it } }
        h.postDelayed({ if (g == gen) touch(pts, g) { tapAt = System.currentTimeMillis(); again(g, 400) } }, 60)
    }
    /** 여러 자리를 차례로 톡톡. 누를 자리를 창이 가릴 때만 잠깐 통과시킴 */
    private fun touch(pts: List<FloatArray>, g: Int, done: () -> Unit) {
        val w = panel; val lp = plp; if (w != null && lp != null && pts.any { it[0] >= lp.x && it[0] <= lp.x + w.width && it[1] >= lp.y && it[1] <= lp.y + w.height }) touchable(false)
        fun go(k: Int) { if (g != gen) { touchable(true); return }; if (k == pts.size) { touchable(true); done(); return }; play(pts[k]) { h.postDelayed({ go(k + 1) }, if (st.useOk && k + 1 < pts.size) 450 else 200) } }
        // 통과 설정이 먹는 데 시간이 조금 걸림
        if (lp != null && lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0) h.postDelayed({ go(0) }, 150) else go(0)
    }
}

private const val THINK = 0; private const val WIN = 1; private const val TODO = 2; private const val BLIND = 3; private const val STOP = 4
private const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
