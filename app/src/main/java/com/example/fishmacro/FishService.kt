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
    enum class St { IDLE, CHARGE, THROW, WAIT, FIGHT, COOL }

    private lateinit var wm: WindowManager
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var bg: Handler
    private var proj: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var capW = 0; private var capH = 0; private var dpi = 0

    // 설정 (저장됨)
    private var roi = Rect()            // 낚시 바 인식 범위 (화면 좌표)
    private var groi = Rect()           // 파워 게이지 인식 범위 (선택)
    private var pressX = -1f; private var pressY = -1f
    private var castMs = 700L           // 게이지 범위 없을 때: 첫 탭 후 던지기까지 시간
    private var power = 90              // 게이지 목표 %
    private val latencyMs = 80.0        // 탭 반영 지연 보정

    // 상태
    @Volatile private var running = false
    private var st = St.IDLE
    private var stAt = 0L
    private var seen = 0
    private var lastSeen = 0L
    private var holding = false
    private var last: BarState? = null
    private var gv: Double? = null      // 게이지 값 0~1
    private var gPrev = -1.0; private var gPrevT = 0L; private var gRate = 0.0
    private var prevFish = -1; private var prevPill = -1; private var prevT = 0L
    private var fishVel = 0.0; private var pillVel = 0.0
    private var fps = 0; private var fcnt = 0; private var fAt = 0L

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
        castMs = prefs.getLong("cast", 700L)
        power = prefs.getInt("power", 90)
        Detector.wt = prefs.getInt("wt", 215)
    }

    private fun save() = prefs.edit()
        .putInt("l", roi.left).putInt("t", roi.top).putInt("r", roi.right).putInt("b", roi.bottom)
        .putInt("gl", groi.left).putInt("gt", groi.top).putInt("gr", groi.right).putInt("gb", groi.bottom)
        .putFloat("px", pressX).putFloat("py", pressY).putLong("cast", castMs)
        .putInt("power", power).putInt("wt", Detector.wt).apply()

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
                bg.post(loop)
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

    @SuppressLint("WrongConstant")
    private fun setupCapture() {
        val s = screenSize()
        capW = s.x; capH = s.y; dpi = resources.displayMetrics.densityDpi
        val old = reader
        reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
        if (vd == null) {
            vd = proj?.createVirtualDisplay("fish", capW, capH, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, bg)
        } else {
            vd?.resize(capW, capH, dpi)
            vd?.surface = reader!!.surface
        }
        old?.close()
    }

    private var px = IntArray(0)
    private var gpx = IntArray(0)

    /** 이미지에서 범위 픽셀(0xRRGGBB) 꺼내기. 반환: 실제 범위 */
    private fun crop(img: android.media.Image, area: Rect, out: (IntArray) -> IntArray): Pair<Rect, IntArray>? {
        val r = Rect(area)
        if (!r.intersect(0, 0, img.width, img.height) || r.width() < 4 || r.height() < 4) return null
        val pl = img.planes[0]
        val buf = pl.buffer; val rs = pl.rowStride; val ps = pl.pixelStride
        val w = r.width()
        val arr = out(IntArray(w * r.height()))
        var k = 0
        for (y in r.top until r.bottom) {
            var o = y * rs + r.left * ps
            for (x in 0 until w) {
                arr[k++] = ((buf.get(o).toInt() and 255) shl 16) or ((buf.get(o + 1).toInt() and 255) shl 8) or (buf.get(o + 2).toInt() and 255)
                o += ps
            }
        }
        return r to arr
    }

    /** 최신 프레임에서 낚시 바·게이지 인식 */
    private fun grab(): Boolean {
        val s = screenSize()
        if (s.x != capW || s.y != capH) { setupCapture(); return false } // 회전 대응
        val img = reader?.acquireLatestImage() ?: return false
        try {
            val now = System.currentTimeMillis()
            if (!roi.isEmpty) {
                val c = crop(img, roi) { if (px.size == it.size) px else { px = it; it } }
                last = c?.let { (r, a) ->
                    Detector.detect(a, r.width(), r.height())?.let { it.copy(fishX = it.fishX + r.left, pillL = it.pillL + r.left, pillR = it.pillR + r.left, cy = it.cy + r.top) }
                }
                val b = last
                if (b != null && prevFish >= 0 && now > prevT) {
                    val dt = (now - prevT).toDouble()
                    fishVel = fishVel * 0.5 + (b.fishX - prevFish) / dt * 0.5
                    pillVel = pillVel * 0.5 + (b.pillC - prevPill) / dt * 0.5
                }
                if (b != null) { prevFish = b.fishX; prevPill = b.pillC; prevT = now } else prevFish = -1
            }
            if (!groi.isEmpty) {
                val c = crop(img, groi) { if (gpx.size == it.size) gpx else { gpx = it; it } }
                gv = c?.let { (r, a) -> Detector.gauge(a, r.width(), r.height()) }
                val v = gv
                if (v != null && gPrev >= 0 && now > gPrevT) gRate = gRate * 0.5 + (v - gPrev) / (now - gPrevT) * 0.5
                gPrev = v ?: -1.0; gPrevT = now
            }
            return true
        } finally { img.close() }
    }

    // ---------- 메인 루프 ----------
    private val loop = object : Runnable {
        override fun run() {
            try {
                val got = grab()
                if (got) { fcnt++ }
                val now = System.currentTimeMillis()
                if (now - fAt >= 1000) { fps = fcnt; fcnt = 0; fAt = now; ui.post { updateStatus() } }
                if (running && got) tick(now)
            } catch (e: Exception) {
                ui.post { status?.text = "오류: ${e.message?.take(40)}" }
            }
            if (proj != null) bg.postDelayed(this, 16)
        }
    }

    private fun go(s: St, now: Long) { st = s; stAt = now; seen = 0 }

    private fun tick(now: Long) {
        val t = TouchService.inst ?: return
        val b = last
        when (st) {
            // 1) 탭 → 파워 게이지 시작
            St.IDLE, St.COOL -> if (now >= stAt) {
                t.press(pressX, pressY, 60)
                go(St.CHARGE, now)
            }
            // 2) 게이지가 목표 %에 닿는 순간 한 번 더 탭 → 던지기
            St.CHARGE -> {
                if (now - stAt < 250) return
                val v = gv
                val fire = if (groi.isEmpty) now - stAt >= castMs
                else if (v == null) now - stAt > 4000         // 게이지 못 찾으면 4초 뒤 그냥 던짐
                else {
                    val pred = v + gRate * latencyMs        // 지연 보정한 예상값
                    pred >= power / 100.0 && gRate >= 0 || v >= power / 100.0
                }
                if (fire) { t.press(pressX, pressY, 60); go(St.THROW, now) }
                else if (now - stAt > 8000) { t.press(pressX, pressY, 60); go(St.THROW, now) }
            }
            St.THROW -> if (now - stAt > 800) go(St.WAIT, now)
            // 3) 랜덤 시간 뒤 흰 막대 나올 때까지 대기
            St.WAIT -> {
                seen = if (b != null) seen + 1 else 0
                if (seen >= 2) { go(St.FIGHT, now); lastSeen = now }
                else if (now - stAt > 90_000) go(St.COOL, now)   // 너무 오래면 다시
            }
            // 4) 흰 막대(누르면 오른쪽, 떼면 왼쪽)를 물고기 선 가운데로
            St.FIGHT -> {
                if (b != null) {
                    lastSeen = now
                    val fishP = b.fishX + fishVel * latencyMs
                    val pillP = b.pillC + pillVel * latencyMs
                    val dead = maxOf(3.0, b.pillW * 0.06)
                    // 흰 막대(내가 조종)를 물고기 선 위로: 물고기가 오른쪽이면 누르기, 왼쪽이면 떼기
                    if (fishP > pillP + dead) { t.hold(pressX, pressY); holding = true }
                    else if (fishP < pillP - dead) { if (holding) t.release(); holding = false }
                    else if (holding) t.hold(pressX, pressY)
                } else if (now - lastSeen > 1200) {
                    // 5) 막대 사라짐 = 잡힘(또는 놓침) → 반복
                    if (holding) { t.release(); holding = false }
                    go(St.COOL, now); stAt = now + 1500
                }
                if (st == St.FIGHT && now - stAt > 180_000) { if (holding) t.release(); holding = false; go(St.COOL, now) }
            }
        }
    }

    // ---------- 오버레이 UI ----------
    private fun ovType() = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    private fun updateStatus() {
        val b = last
        status?.text = buildString {
            append("상태 ${st}  ${fps}fps\n")
            append(if (b == null) "바: 못 찾음" else "물고기 ${b.fishX} / 막대 ${b.pillL}~${b.pillR}")
            if (!groi.isEmpty) append("\n게이지 ${gv?.let { (it * 100).toInt() }?.toString() ?: "못 찾음"}% → 목표 ${power}%")
            else append("\n던지기 대기 ${castMs}ms (게이지 범위 없음)")
            append("\n흰색기준 ${Detector.wt}")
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
                if (roi.isEmpty || pressX < 0) { updateStatus(); return@setOnClickListener }
                running = !running
                if (running) { go(St.IDLE, System.currentTimeMillis()) }
                else { if (holding) TouchService.inst?.release(); holding = false; st = St.IDLE }
                text = if (running) "정지" else "시작"
            }
        }
        body.addView(startBtn)
        row("바 범위" to { pickRegion(false) }, "게이지 범위" to { pickRegion(true) }, "누를 곳" to { pickPoint() })
        row("파워-" to { power = (power - 5).coerceAtLeast(10); save(); updateStatus() },
            "파워+" to { power = (power + 5).coerceAtMost(100); save(); updateStatus() })
        row("흰색-" to { Detector.wt = (Detector.wt - 5).coerceAtLeast(150); save(); updateStatus() },
            "흰색+" to { Detector.wt = (Detector.wt + 5).coerceAtMost(250); save(); updateStatus() })
        row("던지기-" to { castMs = (castMs - 100).coerceAtLeast(100); save(); updateStatus() },
            "던지기+" to { castMs = (castMs + 100).coerceAtMost(3000); save(); updateStatus() })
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
                    if (r.width() > 6 && r.height() > 8) { if (gauge) groi = r else roi = r; save() }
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
        if (holding) TouchService.inst?.release()
        panel?.let { wm.removeView(it) }; boxes.forEach { wm.removeView(it) }
        vd?.release(); reader?.close(); proj?.stop(); proj = null
        bg.looper.quitSafely()
        super.onDestroy()
    }
}
