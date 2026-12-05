package com.example.fishmacro

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class FishService : Service() {
    private lateinit var wm: WindowManager
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var bg: Handler
    private var proj: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var capW = 0; private var capH = 0; private var dpi = 0

    // 설정 (저장됨)
    private var roi = Rect()            // 낚시 바 인식 범위 (화면 좌표)
    private var groi = Rect()           // 파워 게이지 인식 범위
    private var pressX = -1f; private var pressY = -1f

    // 상태
    @Volatile private var running = false
    private val brain = Brain()
    @Volatile private var last: BarState? = null
    @Volatile private var gv: Double? = null      // 게이지 값 0~1
    private var fps = 0; private var fcnt = 0; private var fAt = 0L; private var uiAt = 0L; private var savedAt = 0L

    private val touch = object : Touch {
        override fun tap() { TouchService.inst?.press(pressX, pressY, 60) }
        /** 정해진 시각(ms, nanoTime 기준)에 탭: 프레임과 상관없이 정확한 타이밍 */
        override fun tapAt(at: Long) {
            val d = at - nowMs()
            if (d <= 0) tap() else tapH.postDelayed({ tap() }, d)
        }
        override fun hold() { TouchService.inst?.hold(pressX, pressY) }
        override fun release() { TouchService.inst?.release() }
    }

    private var panel: LinearLayout? = null
    private var status: TextView? = null

    private val prefs by lazy { getSharedPreferences("cfg", MODE_PRIVATE) }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        bg = Handler(HandlerThread("cap").apply { start() }.looper)
        roi = Rect(prefs.getInt("l", 0), prefs.getInt("t", 0), prefs.getInt("r", 0), prefs.getInt("b", 0))
        pressX = prefs.getFloat("px", -1f); pressY = prefs.getFloat("py", -1f)
        groi = Rect(prefs.getInt("gl", 0), prefs.getInt("gt", 0), prefs.getInt("gr", 0), prefs.getInt("gb", 0))
        brain.power = prefs.getInt("power2", 100)
        brain.latencyMs = prefs.getFloat("lat2", 80f).toDouble()
        brain.peak = prefs.getFloat("gpeak", -1f).toDouble()
        brain.rise = prefs.getFloat("grise", -1f).toDouble()
        brain.period = prefs.getFloat("gper", -1f).toDouble()
        Detector.wt = prefs.getInt("wt", 215)
    }

    private fun save() = prefs.edit()
        .putInt("l", roi.left).putInt("t", roi.top).putInt("r", roi.right).putInt("b", roi.bottom)
        .putInt("gl", groi.left).putInt("gt", groi.top).putInt("gr", groi.right).putInt("gb", groi.bottom)
        .putFloat("px", pressX).putFloat("py", pressY)
        .putInt("power2", brain.power).putFloat("lat2", brain.latencyMs.toFloat())
        .putFloat("gpeak", brain.peak.toFloat()).putFloat("grise", brain.rise.toFloat()).putFloat("gper", brain.period.toFloat()).putInt("wt", Detector.wt).apply()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("fish", "낚시 매크로", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "fish").setContentTitle("낚시 매크로 실행 중")
            .setSmallIcon(android.R.drawable.ic_menu_compass).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)

        if (proj == null && intent != null) {
            val code = intent.getIntExtra("code", 0)
            @Suppress("DEPRECATION")
            val data: Intent? = intent.getParcelableExtra("data")
            if (data != null) {
                val mpm = getSystemService(MediaProjectionManager::class.java)
                proj = mpm.getMediaProjection(code, data)
                proj?.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() { ui.post { stopSelf() } }
                }, ui)
                setupCapture()
                showPanel()
                showBox()
            }
        }
        return START_NOT_STICKY
    }

    // ---------- 화면 캡처 ----------
    private fun screenSize(): Point {
        val p = Point()
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds; p.set(b.width(), b.height())
        } else {
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(p)
        }
        return p
    }

    private val SCALE = 0.5f                       // 절반 해상도로 캡처 (처리량 1/4)
    private fun nowMs() = System.nanoTime() / 1_000_000
    private val tapH by lazy { Handler(HandlerThread("tap").apply { start(); priority = Thread.MAX_PRIORITY }.looper) }

    @SuppressLint("WrongConstant")
    private fun setupCapture() {
        val s = screenSize()
        scrW = s.x; scrH = s.y
        capW = (s.x * SCALE).toInt(); capH = (s.y * SCALE).toInt()
        dpi = (resources.displayMetrics.densityDpi * SCALE).toInt()
        val old = reader
        reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 3).apply {
            setOnImageAvailableListener({ onFrame() }, bg)   // 새 화면이 오면 바로 처리
        }
        if (vd == null) {
            vd = proj?.createVirtualDisplay("fish", capW, capH, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, bg)
        } else {
            vd?.resize(capW, capH, dpi)
            vd?.surface = reader!!.surface
        }
        old?.close()
    }
    private var scrW = 0; private var scrH = 0

    /** 화면 좌표 범위 → 캡처 좌표 범위 */
    private fun toCap(r: Rect) = Rect((r.left * SCALE).toInt(), (r.top * SCALE).toInt(), (r.right * SCALE).toInt(), (r.bottom * SCALE).toInt())

    private var px = IntArray(0)
    private var gpx = IntArray(0)
    private var row = ByteArray(0)

    /** 이미지에서 범위 픽셀(0xRRGGBB)을 한 줄씩 한꺼번에 읽기 */
    private fun crop(img: android.media.Image, area: Rect, isGauge: Boolean): Pair<Rect, IntArray>? {
        val r = Rect(area)
        if (!r.intersect(0, 0, img.width, img.height) || r.width() < 4 || r.height() < 4) return null
        val pl = img.planes[0]
        val buf = pl.buffer; val rs = pl.rowStride; val ps = pl.pixelStride
        val w = r.width(); val n = w * r.height()
        val arr = if (isGauge) { if (gpx.size != n) gpx = IntArray(n); gpx } else { if (px.size != n) px = IntArray(n); px }
        if (row.size < w * ps) row = ByteArray(w * ps)
        var k = 0
        for (y in r.top until r.bottom) {
            buf.position(y * rs + r.left * ps)
            buf.get(row, 0, w * ps)
            var o = 0
            for (x in 0 until w) {
                arr[k++] = ((row[o].toInt() and 255) shl 16) or ((row[o + 1].toInt() and 255) shl 8) or (row[o + 2].toInt() and 255)
                o += ps
            }
        }
        return r to arr
    }

    /** 새 화면 처리: 지금 필요한 것만 인식 (던질 땐 게이지, 낚을 땐 바) */
    private fun onFrame() {
        val img = try { reader?.acquireLatestImage() } catch (e: Exception) { null } ?: return
        try {
            val s = screenSize()
            if (s.x != scrW || s.y != scrH) { bg.post { setupCapture() }; return } // 회전 대응 (finally에서 닫힘)
            val ts = if (img.timestamp > 0) img.timestamp / 1_000_000 else nowMs()
            val idle = !running
            if (!roi.isEmpty && (idle || brain.needBar())) {
                last = crop(img, toCap(roi), false)?.let { (r, a) ->
                    Detector.detect(a, r.width(), r.height())?.let { it.copy(fishX = it.fishX + r.left, pillL = it.pillL + r.left, pillR = it.pillR + r.left, cy = it.cy + r.top) }
                }
            } else last = null
            if (!groi.isEmpty && (idle || brain.needGauge())) {
                gv = crop(img, toCap(groi), true)?.let { (r, a) -> Detector.gauge(a, r.width(), r.height()) }
            } else gv = null
            fcnt++
            val now = nowMs()
            if (now - fAt >= 1000) { fps = fcnt; fcnt = 0; fAt = now }
            if (now - uiAt >= 500) { uiAt = now; ui.post { updateStatus() } }
            if (brain.changed && now - savedAt > 2000) { brain.changed = false; savedAt = now; save() }
            if (running && TouchService.inst != null) brain.step(ts, last, gv, touch)
        } catch (e: Exception) {
            ui.post { status?.text = "오류: ${e.message?.take(40)}" }
        } finally { img.close() }
    }

    // ---------- 오버레이 UI ----------
    private fun ovType() = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    private fun updateStatus() {
        val b = last
        status?.text = buildString {
            append("상태 ${brain.st}  ${fps}fps  잡은 수 ${brain.catches}  재시도 ${brain.retries}\n")
            append(if (b == null) "바: 못 찾음" else "물고기 ${b.fishX} / 흰 막대 ${b.pillL}~${b.pillR}")
            if (groi.isEmpty) append("\n⚠ 게이지 범위 지정 필요")
            else {
                val g = gv
                val r = brain.gRate
                val dir = if (r > 0.0002) "▲" else if (r < -0.0002) "▼" else "■"
                append("\n게이지 ${if (g == null) "못 찾음" else "${(g * 100).toInt()}% $dir"}")
                if (brain.peak < 0) append(" (최고점 학습 중)")
                else append(" → 목표 ${brain.power}%")
                append("\n타이밍 ${if (brain.rise > 0 && brain.period > 0) "학습됨(주기 ${brain.period.toInt()}ms)" else "학습 중"}  지난 파워 ${if (brain.lastPower >= 0) "${(brain.lastPower * 100).toInt()}%" else "-"}")
            }
            append("\n흰색기준 ${Detector.wt}  지연 ${brain.latencyMs.toInt()}ms(자동)")
            if (roi.isEmpty) append("\n⚠ 낚시 바 범위 지정 필요")
            if (pressX < 0) append("\n⚠ 누를 곳 지정 필요")
            if (TouchService.inst == null) append("\n⚠ 접근성 꺼짐")
        }
    }

    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    private fun showPanel() {
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, ovType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 20; y = 120 }

        val p = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(200, 20, 30, 50)); setPadding(16, 16, 16, 16)
        }
        val st0 = TextView(this).apply { setTextColor(Color.WHITE); textSize = 11f; text = "이동: 여기 드래그" }
        status = TextView(this).apply { setTextColor(Color.WHITE); textSize = 11f }
        p.addView(st0); p.addView(status)

        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun row(vararg bs: Pair<String, () -> Unit>) = body.addView(LinearLayout(this).apply {
            bs.forEach { (t, f) -> addView(Button(this@FishService).apply { text = t; textSize = 11f; minWidth = 0; minimumWidth = 0; setPadding(12, 0, 12, 0); setOnClickListener { f() } }) }
        })
        lateinit var startBtn: Button
        startBtn = Button(this).apply {
            text = "시작"; setOnClickListener {
                if (roi.isEmpty || groi.isEmpty || pressX < 0) { updateStatus(); return@setOnClickListener }
                running = !running
                if (running) brain.reset(nowMs())
                else { if (brain.holding) TouchService.inst?.release(); brain.reset(0) }
                text = if (running) "정지" else "시작"
            }
        }
        body.addView(startBtn)
        row("바 범위" to { pickRegion(false) }, "게이지 범위" to { pickRegion(true) }, "누를 곳" to { pickPoint() })
        row("파워-" to { brain.power = (brain.power - 5).coerceAtLeast(10); save(); updateStatus() },
            "파워+" to { brain.power = (brain.power + 5).coerceAtMost(100); save(); updateStatus() })
        row("지연-" to { brain.latencyMs = (brain.latencyMs - 10).coerceAtLeast(0.0); save(); updateStatus() },
            "지연+" to { brain.latencyMs = (brain.latencyMs + 10).coerceAtMost(300.0); save(); updateStatus() })
        row("흰색-" to { Detector.wt = (Detector.wt - 5).coerceAtLeast(150); save(); updateStatus() },
            "흰색+" to { Detector.wt = (Detector.wt + 5).coerceAtMost(250); save(); updateStatus() })
        row("접기" to { body.visibility = if (body.visibility == View.VISIBLE) View.GONE else View.VISIBLE },
            "종료" to { stopSelf() })
        // 접기 버튼이 body 안에 있으니, 헤더 탭으로도 펼치기
        st0.setOnClickListener { body.visibility = View.VISIBLE }
        p.addView(body)

        // 헤더 드래그로 패널 이동
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        st0.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y }
                MotionEvent.ACTION_MOVE -> { lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt(); wm.updateViewLayout(p, lp) }
                MotionEvent.ACTION_UP -> if (Math.abs(e.rawX - sx) < 10 && Math.abs(e.rawY - sy) < 10) body.visibility = View.VISIBLE
            }
            true
        }
        wm.addView(p, lp); panel = p
        updateStatus()
    }

    /** 인식 범위 테두리 (범위 바깥쪽에 그려서 인식에 안 섞이게). 노랑=바, 하늘=게이지 */
    private val boxes = mutableListOf<View>()
    private fun showBox() {
        boxes.forEach { wm.removeView(it) }; boxes.clear()
        for ((area, col) in listOf(roi to Color.YELLOW, groi to Color.CYAN)) {
            if (area.isEmpty) continue
            val m = 6
            val lp = WindowManager.LayoutParams(area.width() + m * 2, area.height() + m * 2, ovType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = area.left - m; y = area.top - m }
            if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            val v = object : View(this) {
                val pt = Paint().apply { color = col; style = Paint.Style.STROKE; strokeWidth = 3f }
                override fun onDraw(c: Canvas) { c.drawRect(1.5f, 1.5f, width - 1.5f, height - 1.5f, pt) }
            }
            wm.addView(v, lp); boxes.add(v)
        }
    }

    private fun fullLp() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, ovType(),
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    /** 화면을 드래그해서 낚시 바가 있는 범위 지정 */
    @SuppressLint("ClickableViewAccessibility")
    private fun pickRegion(gauge: Boolean) {
        if (running) return
        panel?.visibility = View.GONE
        boxes.forEach { it.visibility = View.GONE }
        var x0 = 0f; var y0 = 0f; var x1 = 0f; var y1 = 0f
        val v = object : View(this) {
            val fillP = Paint().apply { color = Color.argb(60, 0, 0, 0) }
            val boxP = Paint().apply { color = Color.YELLOW; style = Paint.Style.STROKE; strokeWidth = 5f }
            val txt = Paint().apply { color = Color.WHITE; textSize = 48f }
            override fun onDraw(c: Canvas) {
                c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fillP)
                c.drawText(if (gauge) "파워 게이지 통만 드래그로 감싸세요 (숫자 빼고)" else "흰 막대가 나오는 바 전체를 넉넉히 감싸세요", 60f, 120f, txt)
                c.drawRect(minOf(x0, x1), minOf(y0, y1), maxOf(x0, x1), maxOf(y0, y1), boxP)
            }
        }
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; x1 = x0; y1 = y0 }
                MotionEvent.ACTION_MOVE -> { x1 = e.rawX; y1 = e.rawY; v.invalidate() }
                MotionEvent.ACTION_UP -> {
                    x1 = e.rawX; y1 = e.rawY
                    val r = Rect(minOf(x0, x1).toInt(), minOf(y0, y1).toInt(), maxOf(x0, x1).toInt(), maxOf(y0, y1).toInt())
                    wm.removeView(v)
                    if (r.width() > 6 && r.height() > 8) { if (gauge) { groi = r; brain.forgetGauge() } else roi = r; save() }
                    panel?.visibility = View.VISIBLE
                    showBox(); updateStatus()
                }
            }
            true
        }
        wm.addView(v, fullLp())
    }

    /** 낚싯대 던질 때/당길 때 누를 곳 (버튼 없는 빈 곳) */
    @SuppressLint("ClickableViewAccessibility")
    private fun pickPoint() {
        if (running) return
        panel?.visibility = View.GONE
        val v = object : View(this) {
            val txt = Paint().apply { color = Color.WHITE; textSize = 48f }
            override fun onDraw(c: Canvas) {
                c.drawColor(Color.argb(60, 0, 0, 0))
                c.drawText("누를 곳을 탭하세요 (버튼 없는 바다 쪽)", 60f, 120f, txt)
            }
        }
        v.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_UP) {
                pressX = e.rawX; pressY = e.rawY; save()
                wm.removeView(v); panel?.visibility = View.VISIBLE; updateStatus()
            }
            true
        }
        wm.addView(v, fullLp())
    }

    override fun onDestroy() {
        running = false
        if (brain.holding) TouchService.inst?.release()
        panel?.let { wm.removeView(it) }; boxes.forEach { wm.removeView(it) }
        vd?.release(); reader?.close(); proj?.stop(); proj = null
        bg.looper.quitSafely()
        super.onDestroy()
    }
}
