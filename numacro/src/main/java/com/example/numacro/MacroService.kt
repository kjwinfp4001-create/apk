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
        showPanel(); showFrame(); ensureLoop()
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
    private var mini = false
    private lateinit var headRow: LinearLayout
    private lateinit var btnBox: LinearLayout

    @SuppressLint("ClickableViewAccessibility")
    fun showPanel() {
        if (panel != null) return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(INK, 14, 2, YELLOW)
            setPadding(dp(6), dp(4), dp(6), dp(6))
        }
        numText = TextView(this).apply {
            text = "–"; setTextColor(YELLOW); textSize = 20f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; setPadding(0, dp(2), 0, dp(4))
        }
        headRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val grip = TextView(this).apply {
            text = "≡ 숫자"; setTextColor(Color.LTGRAY); textSize = 10f; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), 0, dp(4))
        }
        val minBtn = TextView(this).apply {
            text = "—"; setTextColor(YELLOW); textSize = 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setOnClickListener { setMini(true) }
        }
        headRow.addView(grip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        headRow.addView(minBtn, LinearLayout.LayoutParams(dp(26), dp(24)))
        root.addView(headRow, LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(numText)
        btnBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        runBtn = pill("▶ 시작", YELLOW, INK) { toggleRun() }
        val lpBtn = { LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5) } }
        btnBox.addView(runBtn, lpBtn())
        btnBox.addView(pill("범위", Color.WHITE, INK) { if (!running) startRangeEdit() }, lpBtn())
        btnBox.addView(pill("행동", Color.WHITE, INK) { if (!running) startRecord() }, lpBtn())
        btnBox.addView(pill("작동 멈추기", Color.rgb(178, 34, 34), Color.WHITE) { shutdown() }.apply { textSize = 11f }, lpBtn())
        btnBox.addView(pill("설정", Color.rgb(60, 60, 60), Color.WHITE) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }, lpBtn())
        root.addView(btnBox)

        val lp = panelLp ?: overlayLp(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
            x = dp(8); y = dp(120)
        }
        // 끌어서 옮기기 · 작게 만든 상태에서는 숫자를 톡 누르면 다시 커짐
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        val drag = View.OnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (hypot(e.rawX - sx, e.rawY - sy) > dp(6)) moved = true
                    lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt()
                    panel?.let { wm.updateViewLayout(it, lp) }
                }
                MotionEvent.ACTION_UP -> if (!moved && mini) setMini(false)
            }
            true
        }
        grip.setOnTouchListener(drag); numText.setOnTouchListener(drag)
        wm.addView(root, lp)
        panel = root; panelLp = lp
        setMini(mini)
        refreshPanel()
    }

    private fun setMini(on: Boolean) {
        mini = on
        if (panel == null) return
        headRow.visibility = if (on) View.GONE else View.VISIBLE
        btnBox.visibility = if (on) View.GONE else View.VISIBLE
        numText.textSize = if (on) 16f else 20f
        numText.setPadding(dp(if (on) 8 else 0), dp(if (on) 6 else 2), dp(if (on) 8 else 0), dp(if (on) 6 else 4))
        panel?.background = if (on) bg(if (running) YELLOW else INK, 22, 2, YELLOW) else bg(INK, 14, 2, YELLOW)
        numText.setTextColor(if (on && running) INK else YELLOW)
    }

    fun hidePanel() {
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
    }

    fun panelShown() = panel != null

    /** 작동 멈추기: 감시·행동 멈추고 패널·범위 표시도 숨김 (앱에서 다시 켤 수 있음) */
    fun shutdown() {
        stop()
        fullView?.let { runCatching { wm.removeView(it) } }; fullView = null
        hidePanel(); hideFrame()
        toast("작동 멈춤 — 앱에서 다시 켤 수 있어요")
    }

    /** 다시 켜기 */
    fun wake() { showPanel(); showFrame(); ensureLoop() }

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
        if (mini) setMini(true)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun removeAll() {
        hidePanel()
        frameView?.let { runCatching { wm.removeView(it) } }; frameView = null
        fullView?.let { runCatching { wm.removeView(it) } }; fullView = null
    }

    // ───────── 인식 범위 표시(항상 보임, 터치 안 막음) ─────────
    private fun showFrame() {
        frameView?.let { runCatching { wm.removeView(it) } }; frameView = null
        val r = store.range ?: return
        val pad = dp(3)
        val v = View(this).apply { background = bg(Color.TRANSPARENT, 4, 2, if (running) YELLOW else Color.argb(170, 250, 204, 21)) }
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
        hidePanel(); hideFrame()
        var rect: RectF? = store.range?.let { RectF(it[0].toFloat(), it[1].toFloat(), it[2].toFloat(), it[3].toFloat()) }
        val paintFill = Paint().apply { color = Color.argb(60, 250, 204, 21) }
        val paintLine = Paint().apply { color = YELLOW; style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat(); pathEffect = DashPathEffect(floatArrayOf(18f, 10f), 0f) }
        val paintHandle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = YELLOW }
        val paintHandleIn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK; strokeWidth = dp(2).toFloat() }
        val hs = dp(13).toFloat()   // 손잡이 반 크기
        val canvasView = object : View(this) {
            var sx = 0f; var sy = 0f; var moving = false; var ox = 0f; var oy = 0f
            override fun onDraw(c: Canvas) {
                c.drawColor(Color.argb(70, 0, 0, 0))
                val loc = IntArray(2); getLocationOnScreen(loc)
                rect?.let {
                    val rr = RectF(it); rr.offset(-loc[0].toFloat(), -loc[1].toFloat())
                    c.drawRect(rr, paintFill); c.drawRect(rr, paintLine)
                    // 왼쪽 위 이동 손잡이 (✥)
                    c.drawRoundRect(RectF(rr.left - hs, rr.top - hs, rr.left + hs, rr.top + hs), dp(4).toFloat(), dp(4).toFloat(), paintHandle)
                    val a = hs * 0.6f
                    c.drawLine(rr.left - a, rr.top, rr.left + a, rr.top, paintHandleIn)
                    c.drawLine(rr.left, rr.top - a, rr.left, rr.top + a, paintHandleIn)
                }
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = e.rawX; sy = e.rawY
                        val r = rect
                        val grab = hs * 1.8f
                        moving = r != null && kotlin.math.abs(sx - r.left) < grab && kotlin.math.abs(sy - r.top) < grab
                        if (moving) { ox = r!!.left; oy = r.top } else rect = RectF(sx, sy, sx, sy)
                    }
                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                        if (moving) {
                            val r = rect!!; val w = r.width(); val hh = r.height()
                            val nl = ox + (e.rawX - sx); val nt = oy + (e.rawY - sy)
                            rect = RectF(nl, nt, nl + w, nt + hh)
                        } else rect = RectF(min(sx, e.rawX), min(sy, e.rawY), max(sx, e.rawX), max(sy, e.rawY))
                    }
                }
                invalidate(); return true
            }
        }
        val root = FrameLayout(this)
        root.addView(canvasView)
        // 오른쪽 위 작은 버튼
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(small("취소", INK, Color.WHITE) { closeFull() })
        row.addView(small("확인", YELLOW, INK) {
            val r = rect
            if (r == null || r.width() < 10 || r.height() < 10) toast("네모를 더 크게 그려 주세요")
            else {
                store.range = intArrayOf(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                toast("인식 범위 저장"); closeFull()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
        root.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            topMargin = dp(36); marginEnd = dp(10)
        })
        wm.addView(root, overlayLp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT))
        fullView = root
        toast(if (rect == null) "끌어서 네모 그리기" else "새로 끌면 다시 그리기 · 왼쪽 위 손잡이로 옮기기")
    }

    private fun small(label: String, fill: Int, fg: Int, fn: () -> Unit) = pill(label, fill, fg, fn).apply {
        textSize = 12f; setPadding(dp(10), dp(5), dp(10), dp(5)); background = bg(fill, 8, 2, YELLOW)
    }

    /** 오른쪽 위 작은 버튼 줄 */
    private fun topRightRow(root: FrameLayout, views: List<View>) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        views.forEachIndexed { i, v ->
            row.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (i > 0) marginStart = dp(6) })
        }
        root.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            topMargin = dp(36); marginEnd = dp(10)
        })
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
        showPanel(); showFrame(); ensureLoop()
    }

    // ───────── 행동 기록 화면 ─────────
    @SuppressLint("ClickableViewAccessibility")
    private fun startRecord() {
        if (fullView != null) return
        hidePanel(); hideFrame()
        val list = store.acts.toMutableList()
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 250, 204, 21) }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = YELLOW; strokeWidth = dp(4).toFloat(); strokeCap = Paint.Cap.ROUND }
        val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK; textSize = dp(13).toFloat(); typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
        lateinit var info: TextView
        fun upd() { info.text = "${list.size}개" }

        var live = true          // 손 떼면 게임에서도 바로 실행
        var replaying = false
        lateinit var liveBtn: TextView
        lateinit var rootRef: FrameLayout
        var rootLp: WindowManager.LayoutParams? = null
        fun setTouch(on: Boolean) {
            val lp = rootLp ?: return
            lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            rootRef.alpha = if (on) 1f else 0.4f
            runCatching { wm.updateViewLayout(rootRef, lp) }
        }

        val canvasView = object : View(this) {
            val cur = ArrayList<FloatArray>(); var t0 = 0L; var down = false
            fun drawPts(c: Canvas, pts: List<FloatArray>, ox: Float, oy: Float) {
                for (k in 1 until pts.size) c.drawLine(pts[k - 1][0] - ox, pts[k - 1][1] - oy, pts[k][0] - ox, pts[k][1] - oy, line)
            }
            override fun onDraw(c: Canvas) {
                c.drawColor(Color.argb(50, 0, 0, 0))
                val loc = IntArray(2); getLocationOnScreen(loc)
                val ox = loc[0].toFloat(); val oy = loc[1].toFloat()
                list.forEachIndexed { i, a ->
                    if (a.type == 1 || a.type == 3) {
                        if (a.pts.size >= 2) drawPts(c, a.pts, ox, oy) else c.drawLine(a.x - ox, a.y - oy, a.x2 - ox, a.y2 - oy, line)
                    }
                    if (a.type == 3) c.drawCircle(a.x2 - ox, a.y2 - oy, dp(20).toFloat(), fill)
                    val r = if (a.type == 2) dp(20).toFloat() else dp(14).toFloat()
                    c.drawCircle(a.x - ox, a.y - oy, r, fill)
                    c.drawText("${i + 1}", a.x - ox, a.y - oy + dp(5), num)
                }
                if (down) drawPts(c, cur, ox, oy)
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (replaying) return true
                val t = (e.eventTime - t0).toFloat()
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { t0 = e.eventTime; cur.clear(); cur += floatArrayOf(e.rawX, e.rawY, 0f); down = true }
                    MotionEvent.ACTION_MOVE -> {
                        for (hi in 0 until e.historySize) {
                            cur += floatArrayOf(e.getHistoricalX(hi) + e.rawX - e.x, e.getHistoricalY(hi) + e.rawY - e.y, (e.getHistoricalEventTime(hi) - t0).toFloat())
                        }
                        cur += floatArrayOf(e.rawX, e.rawY, t)
                    }
                    MotionEvent.ACTION_UP -> {
                        down = false
                        cur += floatArrayOf(e.rawX, e.rawY, t)
                        val act = Logic.classify(cur.toList(), t, dp(24).toFloat(), dp(10).toFloat())
                        list += act
                        upd()
                        if (live) {
                            // 기록 창을 잠깐 통과시키고 게임에 같은 동작 실행
                            replaying = true; setTouch(false)
                            h.postDelayed({ perform(act) { h.postDelayed({ replaying = false; setTouch(true) }, 80) } }, 150)
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> down = false
                }
                invalidate(); return true
            }
        }
        val root = FrameLayout(this)
        root.addView(canvasView)
        info = TextView(this).apply {
            setTextColor(INK); textSize = 12f; typeface = Typeface.DEFAULT_BOLD
            background = bg(YELLOW, 8); setPadding(dp(8), dp(5), dp(8), dp(5))
        }
        upd()
        liveBtn = small("게임 실행 켬", YELLOW, INK) {}
        liveBtn.setOnClickListener {
            live = !live
            liveBtn.text = if (live) "게임 실행 켬" else "게임 실행 끔"
            liveBtn.background = bg(if (live) YELLOW else Color.WHITE, 8, 2, YELLOW)
        }
        topRightRow(root, listOf(
            info, liveBtn,
            small("취소", INK, Color.WHITE) { closeFull() },
            small("되돌리기", Color.WHITE, INK) { if (list.isNotEmpty()) list.removeAt(list.size - 1); upd(); canvasView.invalidate() },
            small("저장", YELLOW, INK) { store.acts = list; toast("행동 ${list.size}개 저장"); closeFull() }
        ))
        toast("짧게=터치 · 끌기=드래그 · 0.5초 넘게=꾹 · 끌고 멈추기=드래그+꾹")
        rootRef = root
        rootLp = overlayLp(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        wm.addView(root, rootLp)
        fullView = root
    }

    // ───────── 감시 ─────────
    fun toggleRun() {
        if (running) { stop(); return }
        if (store.range == null) { toast("먼저 [범위]로 인식 범위를 정하세요"); return }
        if (store.acts.isEmpty()) { toast("먼저 [행동]으로 행동을 저장하세요"); return }
        running = true; hitCount = 0; cooldownUntil = 0
        showFrame(); refreshPanel()
        ensureLoop()
    }

    fun stop() {
        running = false; playing = false
        setPanelTouchable(true); refreshPanel(); showFrame()
    }

    // 숫자 읽기는 꺼져 있어도(시작 안 눌러도) 계속 돌고, 시작했을 때만 행동 실행
    private var loopOn = false
    private fun ensureLoop() { if (!loopOn) { loopOn = true; scan() } }

    private fun scan() {
        if (panel == null && !running) { loopOn = false; return }   // 작동 멈춤 → 읽기도 멈춤
        if (playing || busy || fullView != null || store.range == null) { h.postDelayed({ scan() }, 300); return }
        capture { v ->
            if (running) {
                if (v != null && System.currentTimeMillis() >= cooldownUntil &&
                    Logic.hit(v, store.target, store.cond)) hitCount++ else hitCount = 0
                // 잘못 읽는 걸 막으려고 두 번 연속 맞아야 실행
                if (hitCount >= 2) { hitCount = 0; play(); return@capture }
            } else hitCount = 0
            h.postDelayed({ scan() }, store.scanMs)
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
        if (!running) { playing = false; setPanelTouchable(true); scan(); return }
        if (i >= acts.size) {
            playing = false; setPanelTouchable(true)
            if (store.after == 1) { stop(); toast("행동 끝 → 정지") }
            else cooldownUntil = System.currentTimeMillis() + 1000
            scan()
            return
        }
        perform(acts[i]) { h.postDelayed({ runStep(acts, i + 1) }, store.gapMs) }
    }

    /** 행동 하나를 실제로 실행 (드래그는 조각을 이어 붙여 원래 길·속도대로, 끝에서 꾹) */
    private fun perform(a: Act, done: () -> Unit) {
        val maxD = GestureDescription.getMaxGestureDuration()
        fun pt(v: Float) = v.coerceAtLeast(0f)
        val segs = ArrayList<Pair<Path, Long>>()
        when (a.type) {
            0, 2 -> segs += Path().apply { moveTo(pt(a.x), pt(a.y)) } to (if (a.type == 0) store.tapMs.coerceAtLeast(30) else a.ms)
            else -> {
                // 드래그 시작 전에 잠깐 눌러서 게임이 "눌렀다"를 먼저 알게 함
                segs += Path().apply { moveTo(pt(a.x), pt(a.y)) } to 60L
                for ((pts, d) in Logic.segments(a)) {
                    segs += Path().apply {
                        moveTo(pt(pts[0][0]), pt(pts[0][1]))
                        for (k in 1 until pts.size) lineTo(pt(pts[k][0]), pt(pts[k][1]))
                    } to d
                }
                if (a.type == 3 && a.hold > 0) {
                    val e = if (a.pts.size >= 2) Logic.segments(a).last().first.last() else floatArrayOf(a.x2, a.y2)
                    segs += Path().apply { moveTo(pt(e[0]), pt(e[1])) } to a.hold
                }
            }
        }
        var prev: GestureDescription.StrokeDescription? = null
        var finished = false
        fun end() { if (!finished) { finished = true; done() } }
        fun step(i: Int) {
            if (i >= segs.size) { end(); return }
            val (path, d0) = segs[i]
            val d = d0.coerceIn(1L, maxD)
            val more = i < segs.size - 1
            val sd = try {
                prev?.continueStroke(path, 0, d, more) ?: GestureDescription.StrokeDescription(path, 0, d, more)
            } catch (e: Exception) { null }
            if (sd == null) { end(); return }
            prev = sd
            val ok = dispatchGesture(GestureDescription.Builder().addStroke(sd).build(), object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { step(i + 1) }
                override fun onCancelled(g: GestureDescription?) { end() }
            }, null)
            if (!ok) end()
        }
        step(0)
    }
}
