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
    }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(i: Intent?): Boolean { stop(""); finish(3, "결과 모름"); hidePanel(); closeEdit(false); instance = null; return super.onUnbind(i) }
    /** 앱에서 설정을 바꿨을 때 */
    fun reload() { if (running) stop("설정 바꿈 → 정지") }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun olp(w: Int, hh: Int) = WindowManager.LayoutParams(w, hh, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.START; layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
    private fun screen() = wm.currentWindowMetrics.bounds

    // ───────── 떠 있는 패널 ─────────
    private var panel: LinearLayout? = null; private var plp: WindowManager.LayoutParams? = null
    private lateinit var info: TextView; private lateinit var run: TextView
    private fun box(bg: Int, line: Int) = android.graphics.drawable.GradientDrawable().apply { setColor(bg); setStroke(dp(2), line) }
    private fun btn(s: String, bg: Int, fg: Int, f: () -> Unit) = TextView(this).apply {
        text = s; textSize = 14f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; background = box(bg, if (bg == SEAL) SEAL else INK); minHeight = dp(44); setPadding(dp(10), 0, dp(10), 0); setOnClickListener { f() } }

    private var mini: TextView? = null; private lateinit var gameBtn: TextView; private lateinit var lvBtn: TextView; private var askRow: View? = null; private lateinit var autoBtn: TextView; private lateinit var fitBtn: TextView
    private val PW get() = dp(264)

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
            // 작은 네모: 승률·상태만
            val t = TextView(this).apply { textSize = 15f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; setTextColor(Color.WHITE); contentDescription = "창 크게" }
            root.addView(t, LinearLayout.LayoutParams(dp(56), dp(56))); mini = t; drag(t) { resize(false) }; lp.width = dp(56)
        } else {
            mini = null; lp.width = PW
            root.background = box(PAPER, INK); root.setPadding(dp(6), dp(4), dp(6), dp(6))
            info = TextView(this).apply { textSize = 14f; setTextColor(INK); setPadding(dp(8), dp(6), dp(8), dp(6)); maxLines = 3; gravity = Gravity.CENTER_VERTICAL; minHeight = dp(44) }
            drag(info) { if (todo == PASSED) { oppPass = true; tapAt = System.currentTimeMillis(); say("상대 통과") } }
            val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            head.addView(info, LinearLayout.LayoutParams(0, -2, 1f)); head.addView(btn("–", PAPER, INK) { resize(true) }.apply { textSize = 20f; contentDescription = "최소화" }, LinearLayout.LayoutParams(dp(44), dp(44)))
            root.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
            fun row(vararg v: Pair<View, Float>) = root.addView(LinearLayout(this).apply { for ((x, w) in v) addView(x, LinearLayout.LayoutParams(0, dp(44), w).apply { if (childCount > 0) marginStart = dp(6) }) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            run = btn("시작", SEAL, Color.WHITE) { if (running || pending) stop("정지함") else start() }
            row(run to 1.2f, btn("판 위치", PAPER, INK) { stop(""); editRect() } to 1f, btn("닫기", PAPER, INK) { stop(""); if (asking) finish(3, "결과 모름"); hidePanel() } to .8f)
            gameBtn = btn("", PAPER, INK) { stop(""); if (asking) finish(3, "결과 모름"); st.game = (st.game + 1) % 3; chess = null; msg = ""; Log.i(TAG, "게임 ${Store.NAMES[st.game]}"); refresh() }
            lvBtn = btn("", PAPER, INK) { st.level = (st.level + 1) % 3; Log.i(TAG, "실력 ${Store.LEVELS[st.level]}"); refresh() }
            row(gameBtn to 1f, lvBtn to 1f)
            autoBtn = btn("", PAPER, INK) { if (!st.auto && st.macro(st.game, true).isEmpty() && st.macro(st.game, false).isEmpty()) toast("먼저 오른쪽 [녹화]로 할 일을 녹화해 줘"); st.auto = !st.auto; Log.i(TAG, "끝난 뒤 ${st.auto}"); refresh() }
            fitBtn = btn("", PAPER, INK) { st.fit = !st.fit; Log.i(TAG, "자동 맞추기 ${st.fit}"); refresh() }
            for (x in listOf(fitBtn, autoBtn)) { x.textSize = 12f; x.setPadding(0, 0, 0, 0) }
            row(fitBtn to 1.3f, autoBtn to 1.1f, btn("녹화", PAPER, INK) { stop(""); record() }.apply { textSize = 12f; setPadding(0, 0, 0, 0) } to .8f)
            askRow = LinearLayout(this).apply { for ((k, t) in listOf("이겼어", "졌어", "비겼어").withIndex()) addView(btn(t, INK, Color.WHITE) { val v = intArrayOf(1, 0, 2)[k]; msg = ""; finish(v, "직접 알려 줌") }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { if (k > 0) marginStart = dp(6) }) }
            root.addView(askRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        lp.x = lp.x.coerceIn(0, maxOf(0, s.width() - lp.width)); panel = root; wm.addView(root, lp); veil(); refresh()
        root.post { if (panel === root && running && covers()) { place(); runCatching { wm.updateViewLayout(root, lp) } }
            if (panel === root && lp.y + root.height > s.height() - dp(24)) { lp.y = maxOf(dp(30), s.height() - dp(24) - root.height); runCatching { wm.updateViewLayout(root, lp) } } }
    }
    /** 최소화 ↔ 크게. 누른 자리(오른쪽 위)를 기준으로 줄고 커짐 */
    private fun resize(small: Boolean) { val lp = plp!!; val d = PW - dp(56); st.mini = small; hidePanel(); lp.x += if (small) d else -d; Log.i(TAG, if (small) "최소화" else "크게"); showPanel() }
    /** 판을 안 가리는 곳에 놓기 */
    private fun place() { val lp = plp ?: return; val s = screen(); lp.x = (s.width() - lp.width) / 2; val r = st.rect; val ph = dp(210)
        lp.y = if (r == null) dp(60) else if (s.height() - r[3] - edge() > ph + dp(60)) (r[3] + edge() + dp(14)).toInt() else maxOf(dp(30), (r[1] - edge() - ph - dp(8)).toInt()) }
    private fun edge(): Float { val r = st.rect ?: return 0f; return if (st.game == 0) 0f else (r[2] - r[0]) / (st.size - 1) * .6f }
    /** 우리 앱 화면이 떠 있을 때는 창을 숨김 */
    fun veil() { panel?.visibility = if (shown > 0) View.GONE else View.VISIBLE }
    private fun hidePanel() { panel?.let { runCatching { wm.removeView(it) } }; panel = null }
    private fun covers(): Boolean { val p = panel ?: return false; val lp = plp!!; val r = st.rect ?: return false; val e = edge()
        return lp.x < r[2] + e && lp.x + p.width > r[0] - e && lp.y < r[3] + e && lp.y + p.height > r[1] - e }
    private fun touchable(on: Boolean) { val p = panel ?: return; val lp = plp!!; val f = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE; lp.flags = if (on) lp.flags and f.inv() else lp.flags or f; runCatching { wm.updateViewLayout(p, lp) } }
    private var msg = ""
    // ───────── 사람이 할 일 (승진 고르기 · 통과) ─────────
    private var todo: String? = null; private var wasMini = false
    private var oppPass = false; private val PASSED = "상대가 통과했으면 여기 누르기"
    private fun ask(what: String, note: String = "", grow: Boolean = true) { todo = what; msg = note; Log.i(TAG, "할 일: $what"); if (st.mini && grow) { resize(false); wasMini = true } else refresh() }
    private fun finishTodo() { if (todo == null) return; todo = null; msg = ""; Log.i(TAG, "할 일 끝"); if (wasMini && !st.mini) resize(true) else refresh(); wasMini = false }
    private fun say(s: String) { if (s != msg) Log.i(TAG, s); msg = s; refresh() }
    private var rate = -1; private var thinking = false
    private fun refresh() {
        if (panel == null) return
        mini?.let { it.background = box(if (running) SEAL else INK, PAPER); it.text = if (pending) "새 판" else if (!running) (if (asking) "끝?" else "멈춤") else if (todo != null) "할 일!" else if (bad >= 8) "안 보임" else if (thinking) "생각 중" else if (rate < 0) "대기" else "$rate%"; it.textSize = if (it.text.length > 3) 12f else 16f; return }
        askRow?.visibility = if (asking && !running) View.VISIBLE else View.GONE
        val t = todo; info.setBackgroundColor(if (t != null) SEAL else PAPER); info.setTextColor(if (t != null) Color.WHITE else INK); info.textSize = if (t != null) 18f else 14f; info.typeface = if (t != null) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        if (t == null && asking && !running) info.text = "대국이 끝났으면 결과를 눌러 줘" + (if (msg.isEmpty()) "" else "\n$msg") else if (t != null) info.text = "할 일: $t" + if (msg.isEmpty()) "" else "\n($msg)" else info.text = "≡ ${Store.NAMES[st.game]}${if (st.game == 0) "" else " ${st.size}줄"}${if (running && rate >= 0) " · 내 승률 $rate%" else ""}\n${msg.ifEmpty { if (st.rect == null && !st.fit) "먼저 판 위치를 맞춰 줘" else "판을 띄우고 시작을 눌러" }}"
        run.text = if (running || pending) "정지" else "시작"; fitBtn.text = "자동 맞추기: ${if (st.fit) "켬" else "끔"}"; autoBtn.text = "끝난 뒤: ${if (st.auto) "켬" else "끔"}"; gameBtn.text = "게임: ${Store.NAMES[st.game]}"; lvBtn.text = "실력: ${Store.LEVELS[st.level]}"
    }

    // ───────── 판 위치 맞추기 ─────────
    private var edit: View? = null
    @SuppressLint("ClickableViewAccessibility")
    fun editRect() {
        if (edit != null) return; hidePanel()
        val s = screen(); val n = if (st.game == 0) 9 else st.size; val m = if (st.game == 0) 0f else s.width() / (n + 1f)
        val r = st.rect ?: floatArrayOf(m, s.height() * .3f, s.width() - m, s.height() * .3f + s.width() - 2 * m)
        var ok = st.ok; val p = Paint(Paint.ANTI_ALIAS_FLAG); val hs = dp(16).toFloat()
        val v = object : View(this) {
            var g = 0; var lx = 0f; var ly = 0f
            override fun onDraw(c: Canvas) {
                val o = IntArray(2); getLocationOnScreen(o); c.translate(-o[0].toFloat(), -o[1].toFloat())
                c.drawColor(Color.argb(60, 0, 0, 0)); p.color = SEAL; p.strokeWidth = dp(1).toFloat().coerceAtLeast(2f)
                for (i in 0 until n) { val x = r[0] + (r[2] - r[0]) * i / (n - 1); val y = r[1] + (r[3] - r[1]) * i / (n - 1); c.drawLine(x, r[1], x, r[3], p); c.drawLine(r[0], y, r[2], y, p) }
                for ((x, y) in listOf(r[0] to r[1], r[2] to r[3])) { p.color = SEAL; c.drawRect(x - hs, y - hs, x + hs, y + hs, p); p.color = Color.WHITE; c.drawRect(x - hs * .25f, y - hs * .8f, x + hs * .25f, y + hs * .8f, p); c.drawRect(x - hs * .8f, y - hs * .25f, x + hs * .8f, y + hs * .25f, p) }
                ok?.let { p.color = INK; c.drawRect(it[0] - hs * 1.6f, it[1] - hs, it[0] + hs * 1.6f, it[1] + hs, p); p.color = Color.WHITE; p.textSize = dp(13).toFloat(); p.textAlign = Paint.Align.CENTER; c.drawText("착수", it[0], it[1] + dp(5), p) }
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { lx = e.rawX; ly = e.rawY; val k = ok; val t = hs * 2.4f
                        g = when { k != null && abs(lx - k[0]) < t && abs(ly - k[1]) < hs * 1.6f -> 4; hypot(lx - r[0], ly - r[1]) < t -> 1; hypot(lx - r[2], ly - r[3]) < t -> 2; lx > r[0] && lx < r[2] && ly > r[1] && ly < r[3] -> 3; else -> 0 } }
                    MotionEvent.ACTION_MOVE -> { val dx = e.rawX - lx; val dy = e.rawY - ly; lx = e.rawX; ly = e.rawY
                        if (g == 1 || g == 3) { r[0] += dx; r[1] += dy }; if (g == 2 || g == 3) { r[2] += dx; r[3] += dy }; if (g == 4) ok = floatArrayOf(ok!![0] + dx, ok!![1] + dy)
                        if (r[2] - r[0] < dp(120)) r[2] = r[0] + dp(120); if (r[3] - r[1] < dp(120)) r[3] = r[1] + dp(120); invalidate() }
                }
                return true
            }
        }
        val tail = if (st.fit) " 대충 맞추면 나머지는 자동으로 딱 맞춤." else " 자동 맞추기가 꺼져 있으니 정확하게."
        val root = FrameLayout(this); root.addView(v)
        val bar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(PAPER); setPadding(dp(14), dp(10), dp(14), dp(14)) }
        bar.addView(TextView(this).apply { text = if (st.game == 0) "빨간 두 모서리를 판의 바깥 모서리에 맞춰." + tail else "빨간 두 모서리를 맨 끝 줄이 만나는 점에 맞춰." + tail; textSize = 14f; setTextColor(INK) })
        val row = LinearLayout(this).apply { setPadding(0, dp(10), 0, 0) }
        fun add(b: View, w: Float) = row.addView(b, LinearLayout.LayoutParams(0, dp(46), w).apply { if (row.childCount > 0) marginStart = dp(8) })
        lateinit var okb: TextView
        okb = btn(if (ok == null) "착수 버튼 없음" else "착수 버튼 있음", PAPER, INK) { ok = if (ok == null) floatArrayOf(s.width() / 2f, minOf(r[3] + dp(90), s.height() - dp(80).toFloat())) else null; okb.text = if (ok == null) "착수 버튼 없음" else "착수 버튼 있음"; v.invalidate() }
        if (st.game != 0) add(okb, 1.3f)
        add(btn("취소", PAPER, INK) { closeEdit(true) }, .7f)
        add(btn("맞춤", SEAL, Color.WHITE) { closeEdit(false); h.postDelayed({ snap(r, ok) }, 450) }, 1f)
        bar.addView(row)
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, if (r[1] > s.height() * .28f) Gravity.TOP else Gravity.BOTTOM).apply { topMargin = dp(36); bottomMargin = dp(40) })
        wm.addView(root, olp(-1, -1)); edit = root
    }
    private fun closeEdit(show: Boolean) { edit?.let { runCatching { wm.removeView(it) } }; edit = null; if (show) showPanel() }
    private fun snap(r: FloatArray, ok: FloatArray?) {
        shot { v -> if (v == null) { msg = "화면을 못 찍음 (캡처 막힌 앱?)"; showPanel(); return@shot }
            pool.execute { val n = if (st.game == 0) 9 else st.size; val s = if (st.fit) v.snap(r, n, st.game == 0) else r
                h.post { st.rect = s; st.ok = ok; chess = null; Log.i(TAG, "rect ${s.joinToString()}"); msg = "판 위치 저장됨"; hidePanel(); showPanel() } } }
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
    private var gen = 0                       // 정지하면 예전 일은 버림
    private var chess: Vision.Chess? = null; private var track: Track? = null
    private var seen: String? = null; private var same = 0; private var bad = 0
    private var base: String? = null          // 내가 두고 난 판 (이대로면 상대 기다림)
    private var before: String? = null; private var want: String? = null; private var move = ""; private var idx = -1
    private var tries = 0; private var tapAt = 0L; private var me = 1; private var count = 0; private var fail = 0

    private fun start(auto: Boolean = false) {
        if (st.rect == null && !st.fit) { editRect(); return }
        if (!st.fit && covers()) place().also { panel?.let { p -> wm.updateViewLayout(p, plp) } }
        running = true; todo = null; oppPass = false; wasMini = false; rate = -1; thinking = false; gen++; seen = null; same = 0; bad = 0; base = null; before = null; want = null; tries = 0; count = 0; fail = 0; first = true; track = null; startAt = System.currentTimeMillis(); awaitUntil = if (auto) startAt + 30000 else 0; if (!auto) played = 0; pending = false; lostAsked = false
        val g = gen
        if (st.fit && !auto) { say("판 찾는 중…"); h.postDelayed({ locate(g) }, 300) } else { say("판 읽는 중…"); h.postDelayed({ scan(g) }, 400) }
    }
    fun stop(s: String) { if (running && (rec?.plies?.size ?: 0) >= 6) asking = true; running = false; thinking = false; todo = null; pending = false; awaitUntil = 0; wasMini = false; gen++; touchable(true); msg = s; if (s.isNotEmpty()) Log.i(TAG, s); refresh() }
    private var first = true; private var startAt = 0L; private var awaitUntil = 0L; private var played = 0; private var pending = false; private var lostAsked = false

    // ───────── 기록 ─────────
    private var rec: Rec? = null; private var asking = false
    private fun newRec(b: String): Rec {
        // 내가 흑인데 상대가 이미 첫 수를 둔 판이면 시작 배치부터
        val s = if (st.game == 0 && b != Track.START && me == 2 && Learn.chessMove(Track.START, b, true) != null) Track.START else if (st.game != 0 && b.count { it != '0' } == 1) "0".repeat(b.length) else b
        return Rec(System.currentTimeMillis(), st.game, if (st.game == 0) 8 else st.size, me, st.level, s, st.ban)
    }
    /** 내 차례 판을 보고 상대가 둔 수를 적음 */
    private fun seeOpp(b: String, pass: Boolean) { val r = rec ?: return; if (pass) { r.add(false, "pass", b); return }; if (b == r.last) return
        val m = if (st.game == 0) Learn.chessMove(r.last, b, me == 2) else Learn.stoneMove(r.last, b, '0' + (3 - me)).let { if (it < 0) null else "$it" }
        r.add(false, m ?: "?", b) }
    /** 결과가 정해짐 → 저장하고 분석 */
    private fun finish(result: Int, why: String) {
        asking = false; val r = rec ?: return; rec = null; if (r.plies.size < 4) { refresh(); return }
        r.result = result; r.why = why; recs.save(r); Log.i(TAG, "기록 저장 ${Rec.RESULT[result]} ${r.plies.size}수 $why")
        if (result == 0) { msg = "졌다 · 이유 찾는 중"; Analyzer.run(this, r.id) { x -> if (!running && !pending && x != null) { msg = Analyzer.reason(x); refresh() } }; watch(r.id) } else if (msg.isEmpty()) msg = "기록에 저장함"
        refresh(); if (result != 3) nextGame(result)
    }
    private fun watch(id: Long) { val p = Analyzer.progress[id] ?: return; if (!running && !pending) { msg = "졌다 · 이유 찾는 중 $p"; refresh() }; h.postDelayed({ watch(id) }, 500) }

    /** 판 자동 맞추기: 화면에서 판을 스스로 찾음 */
    private fun locate(g: Int) {
        if (g != gen) return
        shot { v -> if (g != gen) return@shot
            if (v == null) { stop("화면을 못 찍음 (캡처 막힌 앱?)"); return@shot }
            pool.execute { val r = try { v.detect(if (st.game == 0) 9 else st.size, st.game == 0)?.takeIf { st.game == 0 || v.stones(it, st.size) != null } } catch (e: Exception) { Log.e(TAG, "detect", e); null }
                h.post { if (g != gen) return@post
                    if (r != null) { Log.i(TAG, "판 찾음 ${r.joinToString()}"); st.rect = r } else { Log.i(TAG, "판 못 찾음"); if (st.rect == null) { stop("판을 못 찾았어. 직접 맞춰 줘"); editRect(); return@post } }
                    say("판 읽는 중…"); h.postDelayed({ scan(g) }, 350) } } }
    }
    /** 지금 나올 수 있는 체스판들 (못 알아본 칸 채우기용) */
    private fun can(): Set<String>? { if (st.game != 0) return null; val w = want; val b = w ?: base ?: return null; val o = Moves.next(b, me == 2); o += b; if (w != null) { o += before!!; if (move.length == 5) for (c in "qrbn") o += String(Track.apply(before!!.toCharArray(), move.take(4) + c)) }; return o }
    private fun promoted(b: String?) = b != null && b[Track.sq(move)] == '.' && b[Track.sq(move.substring(2))] != (if (me == 1) 'P' else 'p')
    private var promoTry = 0; private var promoMiss = 0; private var badWhy = ""

    private fun scan(g: Int) {
        if (g != gen) return
        // 창이 판을 가리면 비켜 줌
        if (covers()) { place(); panel?.let { runCatching { wm.updateViewLayout(it, plp) } }; if (!covers()) { Log.i(TAG, "창 비킴"); h.postDelayed({ scan(g) }, 300); return } }
        val can = can(); val hidden = covers(); val pm = want != null && st.game == 0 && move.length == 5 && todo == null; val bd = before; val mv = move; val old = base ?: before
        val fix = st.fit && bad > 0 && bad % 8 == 6 && !first && old != null
        shot { v ->
            if (g != gen) return@shot
            if (v == null) { stop("화면을 못 찍음 (캡처 막힌 앱?)"); return@shot }
            pool.execute {
                var r = st.rect!!; var err = ""; var why = ""
                val b: String? = try {
                    if (st.game == 0) {
                        var c = chess
                        if (c == null) { c = Vision.Chess(); if (c.learn(v, r)) { chess = c; val w = c.whiteBottom; h.post { if (g == gen) say("기물 32개 자동 세팅됨 · 나는 ${if (w) "백" else "흑"}") } } else { err = c.error; c = null } }
                        else if (first) { val c2 = Vision.Chess(); if (c2.learn(v, r)) { chess = c2; c = c2 } }     // 새 판이면 다시 세팅
                        if (c != null && fix && can != null) c.relocate(v, r, can)?.let { if (kotlin.math.abs(it[1] - r[1]) > 3) { st.rect = it; r = it; Log.i(TAG, "판 위치 다시 맞춤 ${it.joinToString()}") } }
                        val x = c?.read(v, r, can); if (x == null && c != null) why = if (c.badCount in 1..3) "${Track.nm(c.screen(c.badCell))} 칸을 못 알아봄" else "판이 가려졌거나 다른 화면"
                        x?.let { String(c!!.norm(it)) }
                    } else {
                        if (fix) v.relocate(r, st.size, old!!)?.let { if (kotlin.math.abs(it[1] - r[1]) > 3) { st.rect = it; r = it; Log.i(TAG, "판 위치 다시 맞춤 ${it.joinToString()}") } }
                        v.stones(r, st.size)?.joinToString("").also { if (it == null) why = "판이 가려졌거나 다른 화면" }
                    }
                } catch (e: Exception) { Log.e(TAG, "read", e); null }
                if (hidden && b == null) why = "떠 있는 창이 판을 가림"
                if (b == null && bad == 5 && awaitUntil == 0L) runCatching { Unread.save(this, v, r, why) }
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
    private fun again(g: Int, ms: Long = 350) { h.postDelayed({ scan(g) }, ms) }

    private fun judge(g: Int, b: String?, err: String) {
        val now = System.currentTimeMillis()
        // 끝난 뒤 자동 시작: 새 판이 보일 때까지 기다림
        if (awaitUntil > 0) { val fresh = b != null && (if (st.game == 0) b == Track.START || Learn.chessMove(Track.START, b, true) != null else b.count { it != '0' } <= 1)
            if (fresh) { awaitUntil = 0; bad = 0; Log.i(TAG, "새 판 보임") } else if (now > awaitUntil) { stop("새 판이 안 보여서 멈춤"); return } else { say("새 판 기다리는 중"); again(g, 600); return } }
        if (b == null) { seen = null; if (++bad == 6 && todo == null) say(err.ifEmpty { badWhy }); if (bad == 10 && !lostAsked && want == null && base != null) { lostAsked = true; guessLost(g) }; if (bad > (if (todo == null) 60 else 500)) { stop("판이 안 보임 → 자동 정지 (대국이 끝났거나 판 위치가 틀어짐)"); return }; again(g, 600); return }
        bad = 0
        if (b != seen) { seen = b; same = 1; again(g); return }
        if (++same < 2) { again(g); return }
        // 내가 방금 누른 뒤
        if (want != null) {
            if (b == before) {
                if (System.currentTimeMillis() - tapAt < 2500) { again(g); return }
                if (move.length == 5) { again(g, 500); return }      // 승진: 사람이 고를 때까지 기다림
                if (tries < 3) { tap(g); return }
                say("눌러도 안 둬짐 · 상대 차례면 기다리는 중"); base = b; want = null; again(g, 800); return
            }
            val done = if (st.game == 0) b[Track.sq(move)] != before!![Track.sq(move)] && (move.length < 5 || b[Track.sq(move.substring(2))] != (if (me == 1) 'P' else 'p')) else b[idx] == '0' + me || b.indices.any { b[it] == '0' + (3 - me) && before!![it] != b[it] }   // 두자마자 따였어도 상대가 뒀으면 된 것
            if (!done) { again(g); return }
            count++;             // 승진: 다른 기물을 골랐어도 고른 대로 따라감
            if (move.length == 5) { val t = Track.sq(move.substring(2)); if (b[t] != '.' && b[t].isUpperCase() == (me == 1)) { want = StringBuilder(want!!).also { it.setCharAt(t, b[t]) }.toString(); move = move.take(4) + b[t].lowercaseChar() } }
            if (st.game == 0) track?.see(want!!.toCharArray()); finishTodo(); base = want; want = null; fail = 0
            rec?.add(true, if (st.game == 0) move else "$idx", base!!); if (st.game == 0) mated(g)
            Log.i(TAG, "played $count")
        }
        if (st.game == 2) Track.five(b, st.size).let { if (it != '0') { val w = it == '0' + me; if (!w && rec != null && rec!!.last != b) seeOpp(b, false); stop(if (it == '0' + me) "이겼다! ${count}수 둠" else "졌다 · ${count}수 둠"); finish(if (w) 1 else 0, "다섯 줄 완성"); return } }
        // 색이 '자동'인데 빈 판이면 상대가 먼저 두는지 잠깐 봄
        if (first && st.game != 0 && st.side == 0 && b.all { it == '0' } && System.currentTimeMillis() - startAt < 4000) { again(g, 500); return }
        if (first) { first = false; val go = begin(b); if (!go) base = b
            // 멈췄다가 같은 판을 이어서 두면 기록도 이어감
            val o = rec; if (o != null && !(o.game == st.game && o.me == me && o.last.length == b.length && (o.last == b || (if (o.game == 0) Learn.chessMove(o.last, b, me == 2) != null else Learn.stoneMove(o.last, b, '0' + (3 - me)) >= 0)))) finish(3, "결과 모름")
            if (rec == null) { rec = newRec(b); if (go && rec!!.start != b) seeOpp(b, false) }; asking = false }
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
        if (st.game == 0) { track = Track(b.toCharArray()); me = if (chess!!.whiteBottom) 1 else 2; return !(b == Track.START && me == 2) }
        val k = b.count { it == '1' }; val w = b.count { it == '2' }
        me = if (st.side != 0) st.side else if (k == w) 1 else if (k > w) 2 else 1
        return if (k + w == 0) me == 1 else true
    }

    /** 상대가 끝내는 수를 두자마자 결과 창이 판을 가린 경우: 상대에게 한 수 만에 끝내는 수가 있었으면 진 것 */
    private fun guessLost(g: Int) { val b = base ?: return; val n = st.size; val o = '0' + (3 - me); val f = if (st.game == 0) track?.fen(me != 1) ?: return else ""
        if (st.game == 1) return
        pool.execute { val lost = if (st.game == 0) runCatching { eng.chess(f, emptyList(), 2, 300).mate == 1 }.getOrDefault(false) else b.indices.any { b[it] == '0' && Track.five(StringBuilder(b).also { x -> x.setCharAt(it, o) }.toString(), n) == o }
            if (lost) h.post { if (g == gen && bad > 0) { stop("졌다 · ${count}수 둠"); finish(0, if (st.game == 0) "체크메이트" else "다섯 줄 완성") } } } }

    // ───────── 끝난 뒤 자동으로 할 일 ─────────
    private fun nextGame(result: Int) {
        if (!st.auto) return; played++
        val a = st.macro(st.game, result != 0); val m = a.ifEmpty { st.macro(st.game, result == 0) }
        if (m.isEmpty()) { msg += "\n끝난 뒤 할 일이 녹화 안 됨"; refresh(); return }
        if (st.limit > 0 && played >= st.limit) { msg += "\n${st.limit}판 끝 → 멈춤"; Log.i(TAG, "판 수 끝"); refresh(); return }
        pending = true; val g = gen; Log.i(TAG, "끝난 뒤 할 일 ${m.size}개 (${played}판 끝)"); refresh()
        fun step(i: Int) { if (g != gen) { touchable(true); return }
            if (i == m.size) { touchable(true); h.postDelayed({ if (g == gen) { Log.i(TAG, "자동으로 다시 시작"); start(true) } }, 1200); return }
            h.postDelayed({ if (g == gen) { touchable(false); h.postDelayed({ if (g == gen) play(m[i]) { touchable(true); step(i + 1) } else touchable(true) }, 150) } }, m[i].gap.coerceIn(400, 15000)) }
        h.postDelayed({ step(0) }, 2500)
    }
    /** 녹화한 손동작 하나를 그대로 */
    private fun play(t: Touch, done: () -> Unit) {
        val path = Path().apply { moveTo(t.pts[0].coerceAtLeast(0f), t.pts[1].coerceAtLeast(0f)); for (k in 2 until t.pts.size step 2) lineTo(t.pts[k].coerceAtLeast(0f), t.pts[k + 1].coerceAtLeast(0f)) }
        val d = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, t.ms.coerceIn(40, 10000))).build()
        if (!dispatchGesture(d, object : GestureResultCallback() { override fun onCompleted(x: GestureDescription?) { h.postDelayed(done, 60) }; override fun onCancelled(x: GestureDescription?) { h.postDelayed(done, 60) } }, null)) h.post(done)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun record() {
        if (edit != null) return; hidePanel(); val list = ArrayList<Touch>(); var win = true; var endAt = 0L; var busy = false
        val s = screen(); val lp = olp(-1, -1); val root = FrameLayout(this); val p = Paint(Paint.ANTI_ALIAS_FLAG); lateinit var info: TextView; lateinit var who: TextView
        fun upd() { info.text = "평소처럼 눌러 줘 · ${list.size}번"; who.text = if (win) "이겼을 때" else "졌을 때" }
        fun pass(on: Boolean) { val f = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE; lp.flags = if (on) lp.flags or f else lp.flags and f.inv(); runCatching { wm.updateViewLayout(root, lp) } }
        val v = object : View(this) { val cur = ArrayList<Float>(); var t0 = 0L
            override fun onDraw(c: Canvas) { val o = IntArray(2); getLocationOnScreen(o); p.style = Paint.Style.STROKE; p.strokeWidth = dp(3).toFloat(); p.color = SEAL; c.drawRect(2f, 2f, width - 2f, height - 2f, p)
                list.forEachIndexed { i, t -> val x = t.pts[0] - o[0]; val y = t.pts[1] - o[1]; p.style = Paint.Style.FILL; p.color = Color.argb(150, 163, 35, 27); c.drawRect(x - dp(12), y - dp(12), x + dp(12), y + dp(12), p); p.color = Color.WHITE; p.textSize = dp(13).toFloat(); p.textAlign = Paint.Align.CENTER; c.drawText("${i + 1}", x, y + dp(5), p) } }
            override fun onTouchEvent(e: MotionEvent): Boolean { if (busy) return true
                when (e.action) { MotionEvent.ACTION_DOWN -> { cur.clear(); t0 = e.eventTime; cur += e.rawX; cur += e.rawY }
                    MotionEvent.ACTION_MOVE -> if (hypot(e.rawX - cur[cur.size - 2], e.rawY - cur[cur.size - 1]) > dp(8)) { cur += e.rawX; cur += e.rawY }
                    MotionEvent.ACTION_UP -> { val now = System.currentTimeMillis(); val t = Touch(if (endAt == 0L) 500 else now - (e.eventTime - t0) - endAt, e.eventTime - t0, cur.toFloatArray()); list += t; upd(); invalidate()
                        busy = true; pass(true); h.postDelayed({ play(t) { h.postDelayed({ pass(false); busy = false; endAt = System.currentTimeMillis() }, 80) } }, 150) } }
                return true } }
        root.addView(v)
        val bar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = box(PAPER, INK); setPadding(dp(8), dp(4), dp(8), dp(8)) }
        info = TextView(this).apply { textSize = 14f; setTextColor(INK); setPadding(dp(4), dp(6), dp(4), dp(8)) }; bar.addView(info)
        val row = LinearLayout(this); fun add(b: View, w: Float) = row.addView(b, LinearLayout.LayoutParams(0, dp(44), w).apply { if (row.childCount > 0) marginStart = dp(6) })
        who = btn("", INK, Color.WHITE) { win = !win; upd() }; add(who, 1.5f); add(btn("취소", PAPER, INK) { closeEdit(true) }, 1f)
        add(btn("저장", SEAL, Color.WHITE) { if (list.isEmpty()) toast("한 번 이상 눌러 줘") else { st.macro(st.game, win, list); st.auto = true; Log.i(TAG, "녹화 저장 ${if (win) "이김" else "짐"} ${list.size}개"); msg = "${if (win) "이겼을" else "졌을"} 때 할 일 ${list.size}개 저장 · 끝난 뒤 켬"; closeEdit(true) } }, 1f)
        bar.addView(row)
        // 막대는 끌어서 옮길 수 있음
        var sx = 0f; var sy = 0f; info.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_DOWN) { sx = e.rawX - bar.translationX; sy = e.rawY - bar.translationY } else if (e.action == MotionEvent.ACTION_MOVE) { bar.translationX = e.rawX - sx; bar.translationY = e.rawY - sy }; true }
        root.addView(bar, FrameLayout.LayoutParams(minOf(dp(320), s.width() - dp(24)), -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(40) })
        upd(); wm.addView(root, lp); edit = root
    }

    /** 내가 둔 수로 체스가 끝났는지 */
    private fun mated(g: Int) { val f = track?.fen(me != 1) ?: return
        pool.execute { val x = runCatching { eng.chess(f, emptyList(), 0) }.getOrNull() ?: return@execute
            if (x.move == null) h.post { if (g == gen) { val w = x.win == 0.0; stop(if (w) "이겼다! 체크메이트 · ${count}수 둠" else "비겼다 · ${count}수 둠"); finish(if (w) 1 else 2, if (w) "체크메이트" else "스테일메이트") } } } }

    private fun think(g: Int, b: String) {
        thinking = true; val ps = oppPass; oppPass = false
        say("${if (st.game == 0) (if (me == 1) "백" else "흑") else if (me == 1) "흑" else "백"} · 생각 중…")
        val prev = base; val lv = st.level; val n = st.size; seeOpp(b, ps); var known = false
        pool.execute {
            var m: String? = null; var i = -1; var win = .5; var pass = false
            try {
                when (st.game) {
                    0 -> { val t = track ?: Track(b.toCharArray()).also { track = it }; t.see(b.toCharArray()); val f = t.fen(me == 1); val k = mem.get(0, 8, b, me, Analyzer.castle(f)); if (k != null) { m = k; win = -1.0; known = true } else { val r = eng.chess(f, emptyList(), lv); m = r.move; win = r.win } }
                    1 -> { val k = if (ps) null else mem.get(1, n, b, me, "$n")?.takeIf { it != "pass" && Track.goPlay(b, n, it.toInt(), '0' + me) != prev }
                        if (k != null) { i = k.toInt(); m = Engines.vertex(i, n); win = -1.0; known = true } else { val r = eng.go(n, goCmds(b, prev, n) + (if (ps) listOf("play ${if (me == 1) "w" else "b"} pass") else emptyList()), if (me == 1) 'b' else 'w', lv); win = r.win; val z = Engines.index(r.move!!, n); if (z < 0) pass = true else { i = z; m = r.move } } }
                    else -> { val k = mem.get(2, n, b, me, "$n"); if (k != null) { i = k.toInt(); m = "o"; win = -1.0; known = true } else { val a = ByteArray(n * n) { (b[it] - '0').toByte() }; val o = omok?.takeIf { it.Z == n } ?: Omok(n).also { omok = it }; i = o.think(a, me, lv, st.ban); win = o.winRate; if (i >= 0) m = "o" } }
                }
            } catch (e: Exception) { Log.e(TAG, "think", e) ; h.post { if (g == gen) { thinking = false; if (++fail > 3) stop("계산 실패 → 자동 정지") else { seen = null; again(g, 700) } } }; return@execute }
            val mv = m; val at = i; val rate0 = win; val kn = known
            h.post {
                if (g != gen) return@post
                thinking = false; if (rate0 >= 0) rate = (rate0 * 100).toInt(); if (kn) Log.i(TAG, "배운 수")
                if (pass) { base = b; rec?.add(true, "pass", b); if (ps) { val w = rate0 >= .5; stop("통과 누르면 끝 · ${if (w) "이겼다!" else "졌다"}"); finish(if (w) 1 else 0, "둘 다 통과"); return@post }; ask("통과 누르기"); again(g, 500); return@post }
                if (mv == null) { val l = st.game == 0 && rate0 == 0.0; stop(if (l) "졌다 · 체크메이트" else "비겼다 · ${count}수 둠"); finish(if (l) 0 else 2, if (l) "체크메이트" else if (st.game == 0) "스테일메이트" else "둘 곳 없음"); return@post }
                before = b; move = mv; idx = at; tries = 0; Log.i(TAG, "승률 $rate% 실력 $lv")
                want = if (st.game == 0) String(Track.apply(b.toCharArray(), mv)) else if (st.game == 1) Track.goPlay(b, n, at, '0' + me) else StringBuilder(b).also { it.setCharAt(at, '0' + me) }.toString()
                say("${if (st.game == 0) "${mv.substring(0, 2)} → ${mv.substring(2, 4)}" else if (st.game == 1) mv else "${at % n + 1}열 ${at / n + 1}줄"} 둠${if (kn) " (배운 수)" else ""}")
                promoTry = 0; promoMiss = 0
                tap(g)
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
        } else { val n = st.size; pts += floatArrayOf(r[0] + (idx % n) * (r[2] - r[0]) / (n - 1), r[1] + (idx / n) * (r[3] - r[1]) / (n - 1)); st.ok?.let { pts += it } }
        h.postDelayed({ if (g == gen) touch(pts, g) { tapAt = System.currentTimeMillis(); again(g, 400) } }, 60)
    }
    /** 여러 자리를 차례로 톡톡. 누를 자리를 창이 가릴 때만 잠깐 통과시킴 */
    private fun touch(pts: List<FloatArray>, g: Int, done: () -> Unit) {
        val w = panel; val lp = plp; if (w != null && lp != null && pts.any { it[0] >= lp.x && it[0] <= lp.x + w.width && it[1] >= lp.y && it[1] <= lp.y + w.height }) touchable(false)
        fun go(k: Int) { if (g != gen) { touchable(true); return }; if (k == pts.size) { touchable(true); done(); return }; play(Touch(0, 60, pts[k])) { h.postDelayed({ go(k + 1) }, 200) } }
        // 통과 설정이 먹는 데 시간이 조금 걸림
        if (lp != null && lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0) h.postDelayed({ go(0) }, 150) else go(0)
    }
}
