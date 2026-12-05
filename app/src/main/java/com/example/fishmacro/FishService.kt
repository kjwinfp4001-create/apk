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
    private var baseCatches = 0; private var savedCatches = 0

    private val touch = object : Touch {
        override fun tap() { TouchService.inst?.press(pressX, pressY, 60) }
        /** 정해진 시각(ms, nanoTime 기준)에 탭: 프레임과 상관없이 정확한 타이밍 */
        override fun tapAt(at: Long) {
            val d = at - nowMs()
            val now = { TouchService.inst?.pressNow(pressX, pressY, 40) }
            if (d <= 0) now() else tapH.postDelayed({ now() }, d)
        }
        override fun hold() { TouchService.inst?.hold(pressX, pressY) }
        override fun release() { TouchService.inst?.release() }
    }

    private var panel: LinearLayout? = null

    private val prefs by lazy { getSharedPreferences("cfg", MODE_PRIVATE) }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        bg = Handler(HandlerThread("cap").apply { start() }.looper)
        roi = Rect(prefs.getInt("l", 0), prefs.getInt("t", 0), prefs.getInt("r", 0), prefs.getInt("b", 0))
        pressX = prefs.getFloat("px", -1f); pressY = prefs.getFloat("py", -1f)
        groi = Rect(prefs.getInt("gl", 0), prefs.getInt("gt", 0), prefs.getInt("gr", 0), prefs.getInt("gb", 0))
        brain.power = 100
        baseCatches = prefs.getInt("catches", 0)
        brain.latencyMs = prefs.getFloat("lat3", 80f).toDouble()
        brain.peak = prefs.getFloat("gpeak3", -1f).toDouble()
        brain.rise = prefs.getFloat("grise3", -1f).toDouble()
        brain.period = prefs.getFloat("gper3", -1f).toDouble()
        Detector.wt = 215   // 흰색 기준 고정(버튼 삭제)
    }

    private fun save() = prefs.edit()
        .putInt("l", roi.left).putInt("t", roi.top).putInt("r", roi.right).putInt("b", roi.bottom)
        .putInt("gl", groi.left).putInt("gt", groi.top).putInt("gr", groi.right).putInt("gb", groi.bottom)
        .putFloat("px", pressX).putFloat("py", pressY)
        .putInt("power2", brain.power).putFloat("lat3", brain.latencyMs.toFloat())
        .putFloat("avgPow3", if (brain.recentPowers.isEmpty()) prefs.getFloat("avgPow3", -1f) else brain.recentPowers.average().toFloat())
        .putInt("catches", baseCatches + brain.catches)
        .putFloat("gpeak3", brain.peak.toFloat()).putFloat("grise3", brain.rise.toFloat()).putFloat("gper3", brain.period.toFloat()).putInt("wt", Detector.wt).apply()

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
            val ts = nowMs()   // 탭 예약과 같은 시계 사용
            val idle = !running
            frameNo++
            if (auto != 0 && autoStep(img)) return
            val barChecked = idle || brain.needBar() || frameNo % 3 == 0L
            if (!roi.isEmpty && barChecked) {   // 바: 기다릴 때·낚을 때는 매번, 그 외엔 3번에 1번
                last = crop(img, toCap(roi), false)?.let { (r, a) ->
                    Detector.detect(a, r.width(), r.height())?.let { it.copy(fishX = it.fishX + r.left, pillL = it.pillL + r.left, pillR = it.pillR + r.left, cy = it.cy + r.top) }
                }
            } else last = null
            if (!groi.isEmpty && (idle || brain.needGauge() || (brain.st == Brain.St.WAIT && frameNo % 5 == 0L))) {   // 입질 대기 중에도 가끔 게이지 확인
                gv = crop(img, toCap(groi), true)?.let { (r, a) -> Detector.gauge(a, r.width(), r.height()) }
            } else gv = null
            fcnt++
            val now = nowMs()
            if (now - fAt >= 1000) { fps = fcnt; fcnt = 0; fAt = now }
            if (now - uiAt >= 500) { uiAt = now; ui.post { updateStatus(); bubble?.invalidate(); boxes.forEach { it.invalidate() } } }
            if ((brain.changed || brain.catches != savedCatches) && now - savedAt > 2000) { brain.changed = false; savedCatches = brain.catches; savedAt = now; save() }
            if (running && TouchService.inst != null) brain.step(ts, last, gv, touch, barChecked)
        } catch (e: Exception) {
            ui.post { warnText?.text = "오류: ${e.message?.take(40)}"; warnText?.visibility = View.VISIBLE }
        } finally { img.close() }
    }

    /** 화면 전체 픽셀 */
    private fun full(img: android.media.Image): IntArray? =
        crop(img, Rect(0, 0, img.width, img.height), false)?.second?.let { a -> if (fullPx.size != a.size) fullPx = IntArray(a.size); System.arraycopy(a, 0, fullPx, 0, a.size); fullPx }

    private fun toScreen(r: IntArray) = Rect((r[0] / SCALE).toInt(), (r[1] / SCALE).toInt(), (r[2] / SCALE).toInt(), (r[3] / SCALE).toInt())

    /** 자동 설정 진행. true면 이번 프레임은 여기서 끝 */
    private fun autoStep(img: android.media.Image): Boolean {
        val now = nowMs()
        if (auto == 1) {
            // 탭으로 띄운 게이지를 2.5초 동안 지켜봄
            if (now - autoAt < 300) return true
            val px = full(img) ?: return true
            val f = finder ?: Detector.GaugeFinder(img.width, img.height).also { finder = it }
            if (frameNo % 2 == 0L) f.add(px)
            if (now - autoAt > 2800) {
                val r = f.result()
                finder = null
                if (r == null) { auto = 0; autoMsg = "게이지를 못 찾았어요. [게이지]로 직접 지정해 주세요"; return false }
                groi = toScreen(r); brain.forgetGauge(); save()
                ui.post { showBox() }
                // 게이지가 이미 돌고 있으니 바로 던지기 단계부터
                running = true; brain.resumeCharge(now)
                if (roi.isEmpty) { auto = 2; autoAt = now; autoMsg = "게이지 찾음! 입질이 와서 바가 뜨면 자동으로 잡을게요" }
                else { auto = 0; autoMsg = "자동 설정 완료" }
            }
            return true
        }
        if (auto == 2) {
            // 바가 뜰 때까지 화면 전체에서 3프레임에 1번 찾기
            if (frameNo % 3 != 0L) return false
            val px = full(img) ?: return false
            val r = Detector.findBarAnywhere(px, img.width, img.height) ?: return false
            roi = toScreen(r); save()
            auto = 0; autoMsg = "자동 설정 완료"
            ui.post { showBox() }
            return false
        }
        return false
    }
    @Volatile private var autoMsg = ""

    private fun startAuto() {
        if (TouchService.inst == null) { autoMsg = "접근성 서비스를 먼저 켜 주세요"; updateStatus(); return }
        if (pressX < 0) {   // 누를 곳 기본값: 화면 가운데 위쪽(바다 쪽)
            pressX = scrW * 0.5f; pressY = scrH * 0.35f; save()
        }
        running = false; brain.reset(0)
        TouchService.inst?.press(pressX, pressY, 60)   // 게이지 띄우기
        finder = null; autoAt = nowMs(); auto = 1
        autoMsg = "게이지 찾는 중… (3초)"
        updateStatus()
    }

    // ---------- 오버레이 UI ----------
    private fun ovType() = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    // ---- 디자인 A (다크 글래스) ----
    private val C_BG = Color.argb(235, 11, 18, 32)
    private val C_CARD = Color.rgb(17, 26, 44)
    private val C_LINE = Color.rgb(34, 48, 74)
    private val C_TEXT = Color.rgb(230, 237, 247)
    private val C_SUB = Color.rgb(139, 155, 180)
    private val C_MINT = Color.rgb(94, 234, 212)
    private val C_AMBER = Color.rgb(251, 191, 36)
    private val C_SKY = Color.rgb(125, 211, 252)
    private val C_RED = Color.rgb(248, 113, 113)
    private fun dp(v: Float) = (v * resources.displayMetrics.density)
    private fun dpi(v: Int) = dp(v.toFloat()).toInt()
    private fun round(color: Int, r: Float, stroke: Int = 0, sw: Int = 1) = android.graphics.drawable.GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r); if (stroke != 0) setStroke(dpi(sw), stroke)
    }
    private fun label(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }

    private var stateText: TextView? = null
    private var fpsText: TextView? = null
    private var dot: View? = null
    private var powerText: TextView? = null
    private var chips: LinearLayout? = null
    private var catchText: TextView? = null
    private var gaugeText: TextView? = null
    private var retryText: TextView? = null
    private var warnText: TextView? = null
    private var startBtn: TextView? = null
    private var bubble: View? = null
    private var chipKey = "?"
    // 자동 설정: 0=안 함, 1=게이지 찾는 중, 2=바가 뜨길 기다리는 중
    @Volatile private var auto = 0
    private var autoAt = 0L
    private var finder: Detector.GaugeFinder? = null
    private var fullPx = IntArray(0)
    private var frameNo = 0L
    private lateinit var panelLp: WindowManager.LayoutParams

    private fun stateInfo(): Pair<String, Int> = if (!running) "멈춤" to C_SUB else when (brain.st) {
        Brain.St.IDLE -> "준비" to C_SUB
        Brain.St.CHARGE -> "던지는 중" to C_AMBER
        Brain.St.THROW -> "던짐" to C_AMBER
        Brain.St.WAIT -> "입질 기다리는 중" to C_SKY
        Brain.St.FIGHT -> "낚는 중" to C_MINT
        Brain.St.COOL -> "잡음!" to C_MINT
        Brain.St.PAUSE -> "게이지 확인 필요" to C_RED
    }

    private fun updateStatus() {
        val (t, c) = stateInfo()
        stateText?.text = t
        (dot?.background as? android.graphics.drawable.GradientDrawable)?.setColor(c)
        fpsText?.text = "${fps}fps"
        powerText?.text = if (brain.lastPower >= 0) "${(brain.lastPower * 100).toInt()}%" else "-"
        powerText?.setTextColor(if (brain.lastPower in 0.0..0.949) C_AMBER else C_MINT)
        val key = brain.recentPowers.joinToString(",")
        if (key != chipKey) chips?.let { box ->
            chipKey = key
            box.removeAllViews()
            brain.recentPowers.forEach { v ->
                val pct = (v * 100).toInt()
                val good = pct >= 95
                box.addView(label("$pct", 11f, if (good) C_MINT else C_AMBER, true).apply {
                    background = round(if (good) Color.rgb(18, 49, 47) else Color.rgb(58, 42, 18), 6f)
                    setPadding(dpi(5), dpi(2), dpi(5), dpi(2))
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dpi(3) }
                })
            }
        }
        catchText?.text = "${brain.catches}"
        gaugeText?.text = gv?.let { "${(it * 100).toInt()}%" } ?: "-"
        retryText?.text = "${brain.retries}"
        val warn = buildList {
            if (roi.isEmpty) add("바 범위를 지정하세요")
            if (groi.isEmpty) add("게이지 범위를 지정하세요")
            if (pressX < 0) add("누를 곳을 지정하세요")
            if (TouchService.inst == null) add("접근성 서비스가 꺼져 있어요")
            if (brain.gaugeProblem) add("게이지를 못 찾아서 멈췄어요. 게이지 범위를 다시 지정하세요")
        }
        val lines = if (autoMsg.isNotEmpty()) listOf(autoMsg) + warn.filter { auto == 0 } else warn
        warnText?.text = lines.joinToString("\n")
        warnText?.setTextColor(if (auto != 0 || autoMsg == "자동 설정 완료") C_MINT else C_AMBER)
        warnText?.visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE
        startBtn?.apply {
            text = if (running) "■  정지" else "▶  시작"
            background = round(if (running) C_RED else C_MINT, 12f)
            setTextColor(if (running) Color.rgb(27, 11, 11) else Color.rgb(11, 18, 32))
        }
    }

    private fun statBox(name: String): Pair<LinearLayout, TextView> {
        val v = label("-", 15f, C_TEXT, true)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(C_CARD, 10f)
            setPadding(dpi(8), dpi(6), dpi(8), dpi(6))
            addView(label(name, 10f, C_SUB)); addView(v.apply { setPadding(0, dpi(3), 0, 0) })
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dpi(3); rightMargin = dpi(3) }
        }
        return box to v
    }

    private fun iconBtn(t: String, desc: String, f: () -> Unit) = label(t, 15f, C_SUB, true).apply {
        gravity = Gravity.CENTER; contentDescription = desc
        background = round(Color.rgb(23, 35, 58), 8f)
        layoutParams = LinearLayout.LayoutParams(dpi(30), dpi(30)).apply { leftMargin = dpi(4) }
        setOnClickListener { f() }
    }

    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    private fun showPanel() {
        panelLp = WindowManager.LayoutParams(
            dpi(248), WindowManager.LayoutParams.WRAP_CONTENT, ovType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dpi(16); y = dpi(16) }

        val p = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(C_BG, 20f, C_LINE)
            setPadding(dpi(14), dpi(12), dpi(14), dpi(14))
        }
        fun gapV(h: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dpi(h)) }

        // 머리줄: 상태 점·상태·fps / 접기·종료 (여기를 끌어서 이동)
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        dot = View(this).apply { background = round(C_SUB, 4f); layoutParams = LinearLayout.LayoutParams(dpi(8), dpi(8)).apply { rightMargin = dpi(8) } }
        stateText = label("멈춤", 13f, C_TEXT, true)
        fpsText = label("", 11f, C_SUB).apply { setPadding(dpi(8), 0, 0, 0) }
        header.addView(dot); header.addView(stateText); header.addView(fpsText)
        header.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        header.addView(iconBtn("–", "접기") { collapse(true) })
        header.addView(iconBtn("×", "종료") { stopSelf() })
        p.addView(header)

        warnText = label("", 11f, C_AMBER).apply { setPadding(0, dpi(8), 0, 0); setLineSpacing(0f, 1.3f) }
        p.addView(warnText)
        p.addView(gapV(10))

        // 던진 파워 + 최근 5번
        val pw = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        left.addView(label("던진 파워", 11f, C_SUB))
        powerText = label("-", 32f, C_MINT, true).apply { setPadding(0, dpi(4), 0, 0) }
        left.addView(powerText)
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        right.addView(label("최근 5번", 11f, C_SUB).apply { setPadding(0, 0, 0, dpi(4)) })
        chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        right.addView(chips)
        pw.addView(left); pw.addView(right)
        p.addView(pw)
        p.addView(gapV(10))

        // 잡은 수 / 게이지 / 재시도
        val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(-dpi(3), 0, -dpi(3), 0) }
        statBox("잡은 수").let { (b, v) -> stats.addView(b); catchText = v }
        statBox("게이지").let { (b, v) -> stats.addView(b); gaugeText = v }
        statBox("재시도").let { (b, v) -> stats.addView(b); retryText = v }
        p.addView(stats)
        p.addView(gapV(10))

        startBtn = label("▶  시작", 15f, Color.rgb(11, 18, 32), true).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-1, dpi(44))
            setOnClickListener {
                if (roi.isEmpty || groi.isEmpty || pressX < 0) { updateStatus(); return@setOnClickListener }
                running = !running; auto = 0; autoMsg = ""
                if (running) brain.reset(nowMs())
                else { if (brain.holding) TouchService.inst?.release(); brain.reset(0) }
                updateStatus()
            }
        }
        p.addView(startBtn)
        p.addView(gapV(8))

        // 자동 설정
        p.addView(label("자동 설정", 13f, C_MINT, true).apply {
            gravity = Gravity.CENTER; background = round(Color.rgb(18, 49, 47), 12f, C_MINT)
            layoutParams = LinearLayout.LayoutParams(-1, dpi(44))
            setOnClickListener { if (auto == 0) startAuto() else { auto = 0; finder = null; autoMsg = "자동 설정을 취소했어요"; updateStatus() } }
        })
        p.addView(gapV(8))
        // 범위 버튼 (게임 화면 테두리 색과 같게)
        val ranges = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun rangeBtn(t: String, col: Int, f: () -> Unit) = label(t, 12f, col, true).apply {
            gravity = Gravity.CENTER; background = round(Color.TRANSPARENT, 10f, col)
            layoutParams = LinearLayout.LayoutParams(0, dpi(44), 1f).apply { leftMargin = dpi(3); rightMargin = dpi(3) }
            setOnClickListener { f() }
        }
        ranges.addView(rangeBtn("바 범위", Color.rgb(250, 204, 21)) { pickRegion(false) })
        ranges.addView(rangeBtn("게이지", Color.rgb(34, 211, 238)) { pickRegion(true) })
        ranges.addView(rangeBtn("누를 곳", Color.rgb(160, 174, 196)) { pickPoint() })
        p.addView(ranges.apply { setPadding(-dpi(3), 0, -dpi(3), 0) })

        // 머리줄을 끌어서 이동
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        header.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = panelLp.x; oy = panelLp.y }
                MotionEvent.ACTION_MOVE -> { panelLp.x = ox + (e.rawX - sx).toInt(); panelLp.y = oy + (e.rawY - sy).toInt(); wm.updateViewLayout(p, panelLp) }
            }
            true
        }
        wm.addView(p, panelLp); panel = p
        showBubble()
        updateStatus()
    }

    /** 접었을 때: 민트 테두리 동그라미 버튼 (탭하면 펼침, 끌면 이동) */
    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val size = dpi(52)
        val lp = WindowManager.LayoutParams(size, size, ovType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dpi(16); y = dpi(16) }
        val v = object : View(this) {
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_BG }
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_MINT; style = Paint.Style.STROKE; strokeWidth = dp(2f) }
            val fish = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_MINT; style = Paint.Style.STROKE; strokeWidth = dp(2f); strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
            val stateDot = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(c: Canvas) {
                val w = width.toFloat(); val r = w / 2
                c.drawCircle(r, r, r - dp(1f), bg); c.drawCircle(r, r, r - dp(2f), ring)
                val path = android.graphics.Path().apply {
                    moveTo(w * 0.22f, w * 0.5f); quadTo(w * 0.45f, w * 0.28f, w * 0.66f, w * 0.5f)
                    quadTo(w * 0.45f, w * 0.72f, w * 0.22f, w * 0.5f)
                    moveTo(w * 0.66f, w * 0.5f); lineTo(w * 0.8f, w * 0.38f); lineTo(w * 0.8f, w * 0.62f); close()
                }
                c.drawPath(path, fish)
                stateDot.color = stateInfo().second
                c.drawCircle(w * 0.78f, w * 0.22f, dp(5f), stateDot)
            }
        }
        v.contentDescription = "패널 펼치기"
        v.visibility = View.GONE
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y }
                MotionEvent.ACTION_MOVE -> { lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt(); wm.updateViewLayout(v, lp) }
                MotionEvent.ACTION_UP -> if (Math.abs(e.rawX - sx) < dp(8f) && Math.abs(e.rawY - sy) < dp(8f)) collapse(false)
            }
            true
        }
        wm.addView(v, lp); bubble = v
    }

    private fun collapse(on: Boolean) {
        panel?.visibility = if (on) View.GONE else View.VISIBLE
        bubble?.visibility = if (on) View.VISIBLE else View.GONE
        bubble?.invalidate()
    }

    /**
     * 인식 범위 테두리 + 확인 모드: 테두리 위에 앱이 지금 읽은 값, 바 아래에 작은 바·물고기 위치 표시.
     * 전부 범위 바깥에 그려서 인식에 섞이지 않음. 노랑=바, 하늘=게이지
     */
    private val boxes = mutableListOf<View>()
    private fun showBox() {
        boxes.forEach { wm.removeView(it) }; boxes.clear()
        for ((area, isGauge) in listOf(roi to false, groi to true)) {
            if (area.isEmpty) continue
            val col = if (isGauge) Color.rgb(34, 211, 238) else Color.rgb(250, 204, 21)
            val m = dpi(4); val top = dpi(22); val bottom = dpi(10)
            val lp = WindowManager.LayoutParams(maxOf(area.width() + m * 2, dpi(150)), area.height() + m * 2 + top + bottom, ovType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = area.left - m; y = area.top - m - top }
            if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            val v = object : View(this) {
                val pt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; style = Paint.Style.STROKE; strokeWidth = 3f }
                val txtBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_BG }
                val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; textSize = dp(11f); isFakeBoldText = true }
                val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_MINT; strokeWidth = dp(3f); strokeCap = Paint.Cap.ROUND }
                val fishP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                override fun onDraw(c: Canvas) {
                    val bw = (area.width() + m * 2).toFloat()
                    val y0 = top.toFloat(); val y1 = (top + area.height() + m * 2).toFloat()
                    c.drawRect(1.5f, y0 + 1.5f, bw - 1.5f, y1 - 1.5f, pt)
                    val msg = if (isGauge) "게이지 " + (gv?.let { "${(it * 100).toInt()}%" } ?: "못 찾음")
                    else last?.let { "물고기 · 작은 바 인식됨" } ?: "바 없음"
                    val tw = txt.measureText(msg)
                    c.drawRoundRect(0f, 0f, tw + dp(12f), top - dp(3f), dp(6f), dp(6f), txtBg)
                    c.drawText(msg, dp(6f), top - dp(8f), txt)
                    // 바 아래: 인식한 작은 바(민트 줄)와 물고기 선(흰 점)
                    val b = last
                    if (!isGauge && b != null) {
                        fun sx(capX: Int) = capX / SCALE - (area.left - m)
                        val ly = y1 + dp(5f)
                        c.drawLine(sx(b.pillL), ly, sx(b.pillR), ly, mark)
                        c.drawCircle(sx(b.fishX), ly, dp(4f), fishP)
                    }
                }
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
            val col = if (gauge) Color.rgb(34, 211, 238) else Color.rgb(250, 204, 21)
            val fillP = Paint().apply { color = Color.argb(70, 0, 0, 0) }
            val boxP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; style = Paint.Style.STROKE; strokeWidth = dp(2.5f); pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(8f), dp(5f)), 0f) }
            val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_BG }
            val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_TEXT; textSize = dp(15f); isFakeBoldText = true }
            val msg = if (gauge) "파워 게이지 통만 드래그로 감싸세요 (숫자 빼고)" else "바 전체를 드래그로 넉넉히 감싸세요"
            override fun onDraw(c: Canvas) {
                c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fillP)
                val tw = txt.measureText(msg)
                c.drawRoundRect(dp(16f), dp(16f), dp(16f) + tw + dp(28f), dp(56f), dp(14f), dp(14f), pill)
                c.drawText(msg, dp(30f), dp(41f), txt)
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
                    if (r.width() > 6 && r.height() > 8) { if (gauge) { groi = r; brain.forgetGauge() } else roi = r; save()
                        if (running) brain.reset(nowMs()) }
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
            val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_BG }
            val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_TEXT; textSize = dp(15f); isFakeBoldText = true }
            val msg = "누를 곳을 탭하세요 (버튼 없는 빈 곳)"
            override fun onDraw(c: Canvas) {
                c.drawColor(Color.argb(70, 0, 0, 0))
                val tw = txt.measureText(msg)
                c.drawRoundRect(dp(16f), dp(16f), dp(16f) + tw + dp(28f), dp(56f), dp(14f), dp(14f), pill)
                c.drawText(msg, dp(30f), dp(41f), txt)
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
        panel?.let { wm.removeView(it) }; bubble?.let { wm.removeView(it) }; boxes.forEach { wm.removeView(it) }
        vd?.release(); reader?.close(); proj?.stop(); proj = null
        bg.looper.quitSafely()
        super.onDestroy()
    }
}
