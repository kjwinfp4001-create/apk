package com.example.numacro

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class MacroService : AccessibilityService() {
    companion object {
        var instance: MacroService? = null
        val YELLOW = Color.rgb(250, 204, 21)
        val INK = Color.rgb(17, 17, 17)
    }

    private val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var store: Store
    private val ocr by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    private var panel: LinearLayout? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private lateinit var numText: TextView
    private lateinit var runBtn: TextView
    private var frameView: View? = null
    private var fullView: View? = null

    var running = false; private set
    private var playing = false
    private var busy = false
    private var hitCount = 0
    private var cooldownUntil = 0L
    var lastRead: Long? = null; private set

    override fun onServiceConnected() {
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        store = Store(this)
        showPanel()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() {
        running = false
        removeAll()
        instance = null
        super.onDestroy()
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun overlayLp(w: Int, h: Int, touchable: Boolean = true) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private fun bg(color: Int, radius: Int, stroke: Int = 0, strokeColor: Int = INK) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color); cornerRadius = dp(radius).toFloat()
            if (stroke > 0) setStroke(dp(stroke), strokeColor)
        }

    private fun pill(text: String, fill: Int, fg: Int, onClick: () -> Unit) = TextView(this).apply {
        this.text = text; setTextColor(fg); textSize = 13f; typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER; background = bg(fill, 10)
        setPadding(dp(6), dp(8), dp(6), dp(8))
        setOnClickListener { onClick() }
    }

    // ───────── 떠 있는 패널 ─────────
    @SuppressLint("ClickableViewAccessibility")
    fun showPanel() {
        if (panel != null) return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(INK, 14, 2, YELLOW)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        numText = TextView(this).apply {
            text = "–"; setTextColor(YELLOW); textSize = 20f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setPadding(0, dp(2), 0, dp(4))
        }
        val grip = TextView(this).apply {
            text = "≡ 숫자"; setTextColor(Color.LTGRAY); textSize = 10f; gravity = Gravity.CENTER
        }
        root.addView(grip); root.addView(numText)
        runBtn = pill("▶ 시작", YELLOW, INK) { toggleRun() }
        val lpBtn = { LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5) } }
        root.addView(runBtn, lpBtn())
        root.addView(pill("범위", Color.WHITE, INK) { if (!running) startRangeEdit() }, lpBtn())
        root.addView(pill("행동", Color.WHITE, INK) { if (!running) startRecord() }, lpBtn())
        root.addView(pill("설정", Color.rgb(60, 60, 60), Color.WHITE) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }, lpBtn())

        val lp = overlayLp(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
            x = dp(8); y = dp(120)
        }
        // 위쪽(≡ 숫자 부분)을 끌어서 옮기기
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        val drag = View.OnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt()
                    panel?.let { wm.updateViewLayout(it, lp) }
                }
            }
            true
        }
        grip.setOnTouchListener(drag); numText.setOnTouchListener(drag)
        wm.addView(root, lp)
        panel = root; panelLp = lp
        refreshPanel()
    }

    fun hidePanel() {
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
    }

    fun panelShown() = panel != null

    private fun setPanelTouchable(on: Boolean) {
        val p = panel ?: return; val lp = panelLp ?: return
        lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        p.alpha = if (on) 1f else 0.5f
        runCatching { wm.updateViewLayout(p, lp) }
    }

    private fun refreshPanel() {
        if (panel == null) return
        numText.text = lastRead?.toString() ?: "–"
        runBtn.text = if (running) "■ 정지" else "▶ 시작"
        runBtn.background = bg(if (running) Color.WHITE else YELLOW, 10)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun removeAll() {
        hidePanel()
        frameView?.let { runCatching { wm.removeView(it) } }; frameView = null
        fullView?.let { runCatching { wm.removeView(it) } }; fullView = null
    }

    // ───────── 인식 범위 표시(테두리, 터치 안 막음) ─────────
    private fun showFrame() {
        frameView?.let { runCatching { wm.removeView(it) } }; frameView = null
        val r = store.range ?: return
        val pad = dp(3)
        val v = View(this).apply { background = bg(Color.TRANSPARENT, 4, 2, YELLOW) }
        val lp = overlayLp(r[2] - r[0] + pad * 2, r[3] - r[1] + pad * 2, touchable = false).apply {
            x = r[0] - pad; y = r[1] - pad
        }
        wm.addView(v, lp); frameView = v
    }

    private fun hideFrame() { frameView?.let { runCatching { wm.removeView(it) } }; frameView = null }

    // ───────── 범위 설정 화면 ─────────
    @SuppressLint("ClickableViewAccessibility")
    private fun startRangeEdit() {
        if (fullView != null) return
        hidePanel()
        var rect: RectF? = store.range?.let { RectF(it[0].toFloat(), it[1].toFloat(), it[2].toFloat(), it[3].toFloat()) }
        val paintFill = Paint().apply { color = Color.argb(60, 250, 204, 21) }
        val paintLine = Paint().apply { color = YELLOW; style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat(); pathEffect = DashPathEffect(floatArrayOf(18f, 10f), 0f) }
        val canvasView = object : View(this) {
            var sx = 0f; var sy = 0f
            override fun onDraw(c: Canvas) {
                c.drawColor(Color.argb(70, 0, 0, 0))
                val loc = IntArray(2); getLocationOnScreen(loc)
                rect?.let { val rr = RectF(it); rr.offset(-loc[0].toFloat(), -loc[1].toFloat()); c.drawRect(rr, paintFill); c.drawRect(rr, paintLine) }
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; rect = RectF(sx, sy, sx, sy) }
                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP ->
                        rect = RectF(min(sx, e.rawX), min(sy, e.rawY), max(sx, e.rawX), max(sy, e.rawY))
                }
                invalidate(); return true
            }
        }
        val root = FrameLayout(this)
        root.addView(canvasView)
        val bar = bottomBar(
            "숫자가 있는 곳을 끌어서 네모를 그리세요",
            listOf(
                "취소" to { closeFull() },
                "저장" to {
                    val r = rect
                    if (r == null || r.width() < 10 || r.height() < 10) toast("네모를 더 크게 그려 주세요")
                    else {
                        store.range = intArrayOf(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                        toast("인식 범위 저장"); closeFull()
                        readOnce()
                    }
                }
            )
        )
        root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        wm.addView(root, overlayLp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT))
        fullView = root
    }

    private fun bottomBar(msg: String, buttons: List<Pair<String, () -> Unit>>): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(YELLOW); setPadding(dp(12), dp(10), dp(12), dp(28))
        }
        val t = TextView(this).apply { text = msg; setTextColor(INK); textSize = 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER }
        bar.addView(t)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        for ((label, fn) in buttons) {
            val b = pill(label, INK, YELLOW, fn).apply { textSize = 15f }
            row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4); marginEnd = dp(4) })
        }
        bar.addView(row)
        bar.tag = t
        return bar
    }

    private fun closeFull() {
        fullView?.let { runCatching { wm.removeView(it) } }; fullView = null
        showPanel()
    }

    // ───────── 행동 기록 화면 ─────────
    @SuppressLint("ClickableViewAccessibility")
    private fun startRecord() {
        if (fullView != null) return
        hidePanel()
        val list = store.acts.toMutableList()
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 250, 204, 21) }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = YELLOW; strokeWidth = dp(4).toFloat(); strokeCap = Paint.Cap.ROUND }
        val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK; textSize = dp(13).toFloat(); typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
        lateinit var info: TextView
        fun upd() { info.text = "행동 ${list.size}개 · 짧게=터치 · 끌기=드래그 · 0.5초↑=꾹누르기" }

        val canvasView = object : View(this) {
            var sx = 0f; var sy = 0f; var t0 = 0L; var cx = 0f; var cy = 0f; var down = false
            override fun onDraw(c: Canvas) {
                c.drawColor(Color.argb(50, 0, 0, 0))
                val loc = IntArray(2); getLocationOnScreen(loc)
                val ox = loc[0].toFloat(); val oy = loc[1].toFloat()
                list.forEachIndexed { i, a ->
                    if (a.type == 1) c.drawLine(a.x - ox, a.y - oy, a.x2 - ox, a.y2 - oy, line)
                    val r = if (a.type == 2) dp(20).toFloat() else dp(14).toFloat()
                    c.drawCircle(a.x - ox, a.y - oy, r, fill)
                    c.drawText("${i + 1}", a.x - ox, a.y - oy + dp(5), num)
                }
                if (down) c.drawLine(sx - ox, sy - oy, cx - ox, cy - oy, line)
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; cx = sx; cy = sy; t0 = e.eventTime; down = true }
                    MotionEvent.ACTION_MOVE -> { cx = e.rawX; cy = e.rawY }
                    MotionEvent.ACTION_UP -> {
                        down = false
                        val dt = e.eventTime - t0
                        val dist = hypot(e.rawX - sx, e.rawY - sy)
                        list += when {
                            dist > dp(24) -> Act(1, sx, sy, e.rawX, e.rawY, max(100L, dt))
                            dt >= 500 -> Act(2, sx, sy, ms = (dt / 100) * 100)
                            else -> Act(0, sx, sy)
                        }
                        upd()
                    }
                    MotionEvent.ACTION_CANCEL -> down = false
                }
                invalidate(); return true
            }
        }
        val root = FrameLayout(this)
        root.addView(canvasView)
        val bar = bottomBar("", listOf(
            "취소" to { closeFull() },
            "되돌리기" to { if (list.isNotEmpty()) list.removeAt(list.size - 1); upd(); canvasView.invalidate() },
            "저장" to { store.acts = list; toast("행동 ${list.size}개 저장"); closeFull() }
        ))
        info = bar.tag as TextView
        upd()
        root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        wm.addView(root, overlayLp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT))
        fullView = root
    }

    // ───────── 감시 ─────────
    fun toggleRun() {
        if (running) { stop(); return }
        if (store.range == null) { toast("먼저 [범위]로 인식 범위를 정하세요"); return }
        if (store.acts.isEmpty()) { toast("먼저 [행동]으로 행동을 저장하세요"); return }
        running = true; hitCount = 0; cooldownUntil = 0
        showFrame(); refreshPanel()
        scan()
    }

    fun stop() {
        running = false; playing = false
        hideFrame(); setPanelTouchable(true); refreshPanel()
    }

    private fun readOnce() { if (!running) capture { } }

    private fun scan() {
        if (!running) return
        if (playing || busy) { h.postDelayed({ scan() }, 100); return }
        capture { v ->
            if (!running) return@capture
            if (v != null && System.currentTimeMillis() >= cooldownUntil &&
                Logic.hit(v, store.target, store.cond)) hitCount++ else hitCount = 0
            // 잘못 읽는 걸 막으려고 두 번 연속 맞아야 실행
            if (hitCount >= 2) { hitCount = 0; play() }
            else h.postDelayed({ scan() }, store.scanMs)
        }
    }

    /** 화면을 찍어서 범위 안 숫자를 읽음 */
    private fun capture(done: (Long?) -> Unit) {
        val r = store.range ?: return done(null)
        busy = true
        // 테두리가 찍히지 않게 잠깐 숨김은 필요 없음(테두리는 범위 바깥에 그림)
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(res: ScreenshotResult) {
                val crop = try {
                    val hw = Bitmap.wrapHardwareBuffer(res.hardwareBuffer, res.colorSpace)
                    val full = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    hw?.recycle(); res.hardwareBuffer.close()
                    full?.let { cropScaled(it, r).also { _ -> it.recycle() } }
                } catch (e: Exception) { null }
                if (crop == null) { busy = false; done(null); return }
                ocr.process(InputImage.fromBitmap(crop, 0))
                    .addOnSuccessListener { t ->
                        val v = Logic.parseNumber(t.text)
                        lastRead = v; refreshPanel(); busy = false; done(v)
                    }
                    .addOnFailureListener { busy = false; done(null) }
            }
            override fun onFailure(code: Int) {
                busy = false
                // 너무 자주 찍으면 실패 → 조금 쉬고 다시
                h.postDelayed({ done(null) }, 300)
            }
        })
    }

    private fun cropScaled(full: Bitmap, r: IntArray): Bitmap? {
        val dm = resources.displayMetrics
        val real = android.graphics.Point()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(real)
        val sx = full.width.toFloat() / real.x.coerceAtLeast(1)
        val sy = full.height.toFloat() / real.y.coerceAtLeast(1)
        val l = (r[0] * sx).toInt().coerceIn(0, full.width - 1)
        val t = (r[1] * sy).toInt().coerceIn(0, full.height - 1)
        val w = ((r[2] - r[0]) * sx).toInt().coerceIn(1, full.width - l)
        val hh = ((r[3] - r[1]) * sy).toInt().coerceIn(1, full.height - t)
        val c = Bitmap.createBitmap(full, l, t, w, hh)
        // 글자가 작으면 키워서 잘 읽히게 (높이 최소 96px)
        val k = if (hh < 96) 96f / hh else 1f
        val out = Bitmap.createBitmap((w * k).toInt() + 40, (hh * k).toInt() + 40, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        // 가장자리 색으로 여백 채우기
        cv.drawColor(c.getPixel(0, 0))
        cv.drawBitmap(c, null, RectF(20f, 20f, 20f + w * k, 20f + hh * k), Paint(Paint.FILTER_BITMAP_FLAG))
        if (c != full) c.recycle()
        return out
    }

    // ───────── 행동 실행 ─────────
    private fun play() {
        val acts = store.acts
        if (acts.isEmpty()) { stop(); return }
        playing = true
        setPanelTouchable(false)
        runStep(acts, 0)
    }

    private fun runStep(acts: List<Act>, i: Int) {
        if (!running) { playing = false; setPanelTouchable(true); return }
        if (i >= acts.size) {
            playing = false; setPanelTouchable(true)
            if (store.after == 1) { stop(); toast("행동 끝 → 정지") }
            else { cooldownUntil = System.currentTimeMillis() + 1000; scan() }
            return
        }
        val a = acts[i]
        val path = Path().apply {
            moveTo(a.x.coerceAtLeast(0f), a.y.coerceAtLeast(0f))
            if (a.type == 1) lineTo(a.x2.coerceAtLeast(0f), a.y2.coerceAtLeast(0f))
        }
        val dur = when (a.type) { 0 -> 60L; else -> a.ms }.coerceIn(1L, GestureDescription.getMaxGestureDuration())
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, dur)).build()
        val next = { h.postDelayed({ runStep(acts, i + 1) }, store.gapMs) }
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { next() }
            override fun onCancelled(d: GestureDescription?) { next() }
        }, null)
        if (!ok) next()
    }
}
