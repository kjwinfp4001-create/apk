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
    companion object { @Volatile var alive = false }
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
    @Volatile private var note = ""
    @Volatile private var last: BarState? = null
    @Volatile private var gv: Double? = null      // 게이지 값 0~1
    private var fps = 0; private var fcnt = 0; private var fAt = 0L; private var uiAt = 0L; private var savedAt = 0L
    private var baseCatches = 0; private var savedCatches = 0

    private val touch = object : Touch {
        override fun press(ms: Long) { TouchService.inst?.pressFor(pressX, pressY, ms) }
        override fun hold() { TouchService.inst?.hold(pressX, pressY) }
        override fun release() { TouchService.inst?.release() }
        override fun reHold() { TouchService.inst?.reHold(pressX, pressY) }
        override fun forceRelease() { TouchService.inst?.forceRelease(pressX, pressY) }
        override fun jump(ms: Long): Boolean {
            if (!prefs.getBoolean("jumpOn", false) || jumpX < 0) return false
            TouchService.inst?.pressFor(jumpX, jumpY, ms); return true
        }
        override fun rodEnabled() = !Detector.uMode && prefs.getBoolean("legendOnly", false) && rodX >= 0
        override fun rodToggle() {
            // 누름을 뗀 직후라 조금 뒤에: 탭(0.06초) → 0.15초 → 탭
            ui.postDelayed({ TouchService.inst?.pressFor(rodX, rodY, 60) }, 50)
            ui.postDelayed({ TouchService.inst?.pressFor(rodX, rodY, 60) }, 50 + 60 + 150)
        }
    }
    private var jumpX = -1f; private var jumpY = -1f
    @Volatile private var lowLag = false; private var lastProcT = 0L
    private var rodX = -1f; private var rodY = -1f
    private var jumpBtn: View? = null; private var rodBtn: View? = null; private var legendBtn: View? = null

    private var panel: LinearLayout? = null

    private val prefs by lazy { getSharedPreferences("cfg", MODE_PRIVATE) }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        bg = Handler(HandlerThread("cap").apply { start() }.looper)
        roi = Rect(prefs.getInt("l", 0), prefs.getInt("t", 0), prefs.getInt("r", 0), prefs.getInt("b", 0))
        pressX = prefs.getFloat("px", -1f); pressY = prefs.getFloat("py", -1f)
        jumpX = prefs.getFloat("jx", -1f); jumpY = prefs.getFloat("jy", -1f)
        rodX = prefs.getFloat("rx", -1f); rodY = prefs.getFloat("ry", -1f)
        brain.trackW = prefs.getInt("trackW", 0)
        brain.frozen = prefs.getBoolean("frozen", false)
        groi = Rect(prefs.getInt("gl", 0), prefs.getInt("gt", 0), prefs.getInt("gr", 0), prefs.getInt("gb", 0))
        brain.power = 100
        baseCatches = prefs.getInt("catches", 0)
        brain.latencyMs = prefs.getFloat("lat5", 80f).toDouble()
        brain.peak = prefs.getFloat("gpeak5", -1f).toDouble()
        brain.period = prefs.getFloat("gper5", -1f).toDouble()
        brain.rise = prefs.getFloat("grise5", -1f).toDouble()
        brain.goodLat = prefs.getFloat("goodLat5", -1f).toDouble()
        brain.goodPeriod = prefs.getFloat("goodPer5", -1f).toDouble()
        brain.goodRise = prefs.getFloat("goodRise5", -1f).toDouble()
        brain.periodN = prefs.getInt("perN5", 0)
        Detector.wt = 215
    }

    private fun save() = prefs.edit()
        .putInt("l", roi.left).putInt("t", roi.top).putInt("r", roi.right).putInt("b", roi.bottom)
        .putInt("gl", groi.left).putInt("gt", groi.top).putInt("gr", groi.right).putInt("gb", groi.bottom)
        .putFloat("px", pressX).putFloat("py", pressY).putFloat("jx", jumpX).putFloat("jy", jumpY).putFloat("rx", rodX).putFloat("ry", rodY).putInt("trackW", brain.trackW)
        .putInt("power2", brain.power).putFloat("lat5", brain.latencyMs.toFloat())
        .putFloat("avgPow5", if (brain.recentPowers.isEmpty()) prefs.getFloat("avgPow5", -1f) else brain.recentPowers.average().toFloat())
        .putInt("catches", baseCatches + brain.catches)
        .putFloat("gpeak5", brain.peak.toFloat()).putFloat("gper5", brain.period.toFloat()).putFloat("grise5", brain.rise.toFloat())
        .putFloat("goodLat5", brain.goodLat.toFloat()).putFloat("goodPer5", brain.goodPeriod.toFloat()).putFloat("goodRise5", brain.goodRise.toFloat()).putInt("perN5", brain.periodN).putInt("wt", Detector.wt).apply()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("fish", "낚시 매크로", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "fish").setContentTitle("낚시 매크로 실행 중")
            .setSmallIcon(android.R.drawable.ic_menu_compass).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(1, n)

        if (intent?.action == "resume") {
            ui.post { if (!running && !(roi.isEmpty || groi.isEmpty || pressX < 0)) { running = true; restartLogic(); updateStatus(); collapse(true) } }
            return START_NOT_STICKY
        }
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
                alive = true
                // 알림으로 다시 켠 경우: 패널이 뜨면 바로 낚시 시작
                if (intent.getBooleanExtra("autoRun", false)) ui.postDelayed({
                    if (!running && !(roi.isEmpty || groi.isEmpty || pressX < 0)) {
                        running = true; restartLogic(); updateStatus(); collapse(true)
                    }
                }, 800)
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
            // 렉 줄이기(앱 설정): 분석은 0.05초에 1번(초당 20번)만, 나머지 화면은 바로 버림
            if (lowLag && autoMode == 0 && ts - lastProcT < 50) return
            lastProcT = ts
            if (autoMode != 0) autoStep(img, ts)
            val idle = !running
            frameNo++
            val barChecked = idle || brain.needBar() || frameNo % 3 == 0L
            if (!roi.isEmpty && barChecked) {   // 바: 기다릴 때·낚을 때는 매번, 그 외엔 3번에 1번
                last = crop(img, toCap(roi), false)?.let { (r, a) ->
                    val d = Detector.detect(a, r.width(), r.height())
                    d?.let { it.copy(fishX = it.fishX + r.left, pillL = it.pillL + r.left, pillR = it.pillR + r.left, cy = it.cy + r.top) }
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
            if (running && TouchService.inst != null) {
                brain.step(ts, last, gv, touch, barChecked)
            }
        } catch (e: Exception) {
            ui.post { warnText?.text = "오류: ${e.message?.take(40)}"; warnText?.visibility = View.VISIBLE }
        } finally { img.close() }
    }

    // ---------- 범위 자동 맞추기 ----------
    @Volatile private var autoMode = 0          // 0 없음, 1 물고기 칸, 2 던지기 힘
    @Volatile private var autoMsg: String? = null
    private var autoUntil = 0L; private var autoN = 0
    private var gFinder: AutoFind.GaugeFinder? = null

    private fun startAuto(mode: Int) {
        if (proj == null) return
        boxes.forEach { it.visibility = View.GONE }   // 범위 상자가 화면에 찍혀 헷갈리지 않게
        collapse(true)
        autoMsg = "찾는중"; bubble?.invalidate()
        bg.post { gFinder = null; autoN = 0; autoUntil = nowMs() + 15000; autoMode = mode }
    }

    /** 화면 전체(캡처 해상도)를 새 배열로 읽음. 내 패널(접힌 작은 상자) 자리는 회색으로 가림 */
    private fun fullFrame(img: android.media.Image): IntArray {
        val w = img.width; val h = img.height
        val pl = img.planes[0]; val buf = pl.buffer; val rs = pl.rowStride; val ps = pl.pixelStride
        val out = IntArray(w * h)
        if (row.size < w * ps) row = ByteArray(w * ps)
        var k = 0
        for (y in 0 until h) {
            buf.position(y * rs); buf.get(row, 0, w * ps)
            var o = 0
            for (x in 0 until w) { out[k++] = ((row[o].toInt() and 255) shl 16) or ((row[o + 1].toInt() and 255) shl 8) or (row[o + 2].toInt() and 255); o += ps }
        }
        bubble?.let { b ->
            val loc = IntArray(2); b.getLocationOnScreen(loc)
            val x0 = maxOf(0, (loc[0] * SCALE).toInt() - 2); val y0 = maxOf(0, (loc[1] * SCALE).toInt() - 2)
            val x1 = minOf(w - 1, ((loc[0] + b.width) * SCALE).toInt() + 2); val y1 = minOf(h - 1, ((loc[1] + b.height) * SCALE).toInt() + 2)
            for (y in y0..y1) for (x in x0..x1) out[y * w + x] = 0x808080
        }
        return out
    }

    private fun autoStep(img: android.media.Image, now: Long) {
        val mode = autoMode
        if (now > autoUntil) { finishAuto(mode, null); return }
        autoN++
        val w = img.width; val h = img.height
        val found: AutoFind.Box? = if (mode == 1) {
            if (autoN % 4 != 1) return            // 무거우니 4장에 1번
            AutoFind.findBar(fullFrame(img), w, h)
        } else {
            val gf = gFinder ?: AutoFind.GaugeFinder(w, h).also { gFinder = it }
            if (gf.w != w || gf.h != h) { gFinder = null; return }
            gf.feed(fullFrame(img))
            if (autoN >= 20 && autoN % 10 == 0) gf.result() else null
        }
        if (found != null) finishAuto(mode, found)
    }

    private fun finishAuto(mode: Int, b: AutoFind.Box?) {
        autoMode = 0; gFinder = null
        val r = b?.let { Rect((it.left / SCALE).toInt(), (it.top / SCALE).toInt(), ((it.right + 1) / SCALE).toInt(), ((it.bottom + 1) / SCALE).toInt()) }
        ui.post {
            val name = if (mode == 1) "물고기 칸" else "던지기 힘"
            if (r != null) {
                if (mode == 1) { roi = r; brain.forgetTrack() } else { groi = r; brain.forgetGauge() }
                save(); if (running) bg.post { brain.reset(nowMs()) }
                autoMsg = "완료"
                note = "$name 범위를 자동으로 맞췄어요"
            } else {
                autoMsg = "못찾음"
                note = "$name 을 15초 안에 못 찾았어요. ${if (mode == 1) "물고기 칸이 보일 때" else "던지기 힘 막대가 오르내릴 때"} 다시 길게 누르세요"
            }
            showBox(); bubble?.invalidate(); updateStatus()
            ui.postDelayed({ autoMsg = null; bubble?.invalidate(); if (!running) collapse(false) }, 2000)
            ui.postDelayed({ note = ""; updateStatus() }, 10000)
        }
    }

    /** 정지·시작: 누르고 있던 걸 확실히 떼고 판단 로직만 처음으로 (앱을 막 켠 것처럼, 학습값·범위는 유지) */
    private fun restartLogic() {
        TouchService.inst?.release()   // 누르고 있던 게 있으면 뗌 (없으면 아무것도 안 함)
        bg.post { brain.reset(nowMs()); last = null; gv = null }
    }

    // ---------- 오버레이 UI ----------
    private fun ovType() = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    // ---- 디자인 (흰색 · 검정 · 노랑, 각진 줄 구분) ----
    private val C_BG = Color.WHITE
    private val C_INK = Color.rgb(17, 17, 17)
    private val C_SUB = Color.rgb(85, 85, 85)
    private val C_YEL = Color.rgb(255, 212, 0)
    private val C_WARN = Color.rgb(178, 34, 34)
    private val MONO = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
    private fun dp(v: Float) = (v * resources.displayMetrics.density)
    private fun dpi(v: Int) = dp(v.toFloat()).toInt()
    private fun round(color: Int, r: Float, stroke: Int = 0, sw: Int = 1, dash: Boolean = false) = android.graphics.drawable.GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r)
        if (stroke != 0) { if (dash) setStroke(dpi(sw), stroke, dp(5f), dp(3f)) else setStroke(dpi(sw), stroke) }
    }
    private fun label(t: String, size: Float, color: Int, bold: Boolean = false, mono: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
        if (mono) typeface = MONO else if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }
    private fun hLine(th: Int = 1) = View(this).apply { setBackgroundColor(C_INK); layoutParams = LinearLayout.LayoutParams(-1, dpi(th)) }
    private fun vLine() = View(this).apply { setBackgroundColor(C_INK); layoutParams = LinearLayout.LayoutParams(dpi(1), -1) }

    private var stateText: TextView? = null
    private var fpsText: TextView? = null
    private var powerText: TextView? = null
    private var recentText: TextView? = null
    private var catchText: TextView? = null
    private var gaugeText: TextView? = null
    private var retryText: TextView? = null
    private var warnText: TextView? = null
    private var diagText: TextView? = null
    private var startBtn: TextView? = null
    private var bubble: View? = null
    private var frameNo = 0L
    private lateinit var panelLp: WindowManager.LayoutParams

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
        lowLag = prefs.getBoolean("lowLag", false)
        brain.legendMax = prefs.getInt("legendPct", 40) / 100.0
        brain.centerMode = prefs.getInt("centerMode", 2)
        brain.hardRescue = true   // 모바일: 밖으로 나가면 1/2 지점까지 무조건 누르기·떼기
        brain.autoForget = true   // 모바일: 파워 2번 연속 90% 밑이면 자동 학습 초기화
        val jOn = prefs.getBoolean("jumpOn", false)
        jumpBtn?.visibility = if (jOn) View.VISIBLE else View.GONE
        Detector.uMode = prefs.getBoolean("uMode", false)
        // U버전: 물고기 구분 꺼 둠 (회색, 안 눌림)
        val lOn = prefs.getBoolean("legendOnly", false) && !Detector.uMode
        rodBtn?.visibility = if (lOn) View.VISIBLE else View.GONE
        legendBtn?.background = round(if (lOn) C_YEL else C_BG, 2f, C_INK, if (lOn) 2 else 1)
        legendBtn?.isEnabled = !Detector.uMode; legendBtn?.alpha = if (Detector.uMode) 0.35f else 1f
        stateText?.text = stateName()
        fpsText?.text = "${fps}fps"
        powerText?.text = if (brain.lastPower >= 0) " ${(brain.lastPower * 100).toInt()}% " else " - "
        recentText?.text = brain.recentPowers.joinToString(" ") { "${(it * 100).toInt()}" }
        catchText?.text = "${brain.catches}"
        gaugeText?.text = gv?.let { "${(it * 100).toInt()}%" } ?: "-"
        retryText?.text = "${brain.retries}"
        val warn = buildList {
            if (roi.isEmpty) add("물고기 칸 범위를 지정하세요")
            if (groi.isEmpty) add("던지기 힘 범위를 지정하세요")
            if (pressX < 0) add("누를 곳을 지정하세요")
            if (jOn && jumpX < 0) add("점프 위치를 안 정해서 점프 없이 낚시해요")
            if (lOn && rodX < 0) add("낚싯대 칸을 안 정해서 등급 상관없이 다 낚아요")
            if (TouchService.inst == null) add("접근성 서비스가 꺼져 있어요")
            if (brain.gaugeProblem) add("던지기 힘을 못 찾아서 멈췄어요. 던지기 힘 범위를 다시 지정하세요")
        }
        val lines = if (note.isNotEmpty()) listOf(note) + warn else warn
        warnText?.text = lines.joinToString("\n")
        warnText?.visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE
        diagText?.text = (if (lOn) "크기 ${if (brain.lastRatio >= 0) "${(brain.lastRatio * 100).toInt()}%" else "-"} ${brain.lastJudge} · 건너뜀 ${brain.skipped}\n" else "") +
            (if (brain.st == Brain.St.FIGHT) "center ${(brain.centerErr * 100).toInt()}% · " else "") +
            (if (brain.recentPowers.size >= 5) "avg ${(brain.recentPowers.average() * 100).toInt()} / best ${(brain.bestAvg * 100).toInt()} · " else "") +
            (if (brain.autoForgets > 0) "자동 초기화 ${brain.autoForgets}번 · " else "") +
            "T ${if (brain.period > 0) brain.period.toInt().toString() else "-"} · lat ${brain.latencyMs.toInt()} · throw ${if (brain.throwMs >= 0) "%.1fs".format(brain.throwMs / 1000.0) else "-"}"
        startBtn?.apply {
            text = if (running) "정지" else "시작"
            background = if (running) round(C_INK, 2f, C_INK, 2) else round(C_YEL, 2f, C_INK, 2)
            setTextColor(if (running) Color.WHITE else C_INK)
        }
    }

    private fun cell(name: String, first: Boolean): Pair<LinearLayout, TextView> {
        val v = label("-", 12f, C_INK, mono = true)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(8), dpi(7), dpi(6), dpi(7))
            addView(label("$name ", 12f, C_INK)); addView(v)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        return box to v
    }

    private fun sqBtn(t: String, desc: String, f: () -> Unit) = label(t, 14f, C_INK, true).apply {
        gravity = Gravity.CENTER; contentDescription = desc
        background = round(Color.WHITE, 2f, C_INK, 1)
        layoutParams = LinearLayout.LayoutParams(dpi(28), dpi(28)).apply { leftMargin = dpi(6) }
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
            background = round(C_BG, 4f, C_INK, 2)
            setPadding(dpi(2), dpi(2), dpi(2), dpi(2))
        }

        // 머리줄: 상태 / fps · 접기 · 종료 (여기를 끌어서 이동)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(10), dpi(8), dpi(8), dpi(8))
        }
        stateText = label("멈춤", 13f, C_INK, true)
        fpsText = label("", 11f, C_SUB, mono = true)
        header.addView(stateText)
        header.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        header.addView(fpsText)
        header.addView(sqBtn("–", "접기") { collapse(true) })
        header.addView(sqBtn("×", "종료") { stopSelf() })
        p.addView(header); p.addView(hLine(2))

        warnText = label("", 11f, C_WARN, true).apply { setPadding(dpi(10), dpi(6), dpi(10), dpi(6)); setLineSpacing(0f, 1.3f) }
        p.addView(warnText)

        // 던진 파워 (노랑 띠) + 최근 5번 숫자
        val pw = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(10), dpi(10), dpi(10), dpi(8)) }
        pw.addView(label("던진 파워", 11f, C_SUB))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; setPadding(0, dpi(4), 0, 0) }
        powerText = label(" - ", 30f, C_INK, mono = true).apply { setBackgroundColor(C_YEL) }
        row.addView(powerText)
        row.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        recentText = label("", 12f, C_SUB, mono = true)
        row.addView(recentText)
        pw.addView(row)
        p.addView(pw); p.addView(hLine())

        // 잡은 수 │ 게이지 │ 재시도 (한 줄 표)
        val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        cell("잡은 수", true).let { (b, v) -> stats.addView(b); catchText = v }
        stats.addView(vLine())
        cell("던지기 힘", false).let { (b, v) -> stats.addView(b); gaugeText = v }
        stats.addView(vLine())
        cell("재시도", false).let { (b, v) -> stats.addView(b); retryText = v }
        p.addView(stats); p.addView(hLine())
        diagText = label("", 10f, C_SUB, mono = true).apply {
            setPadding(dpi(10), dpi(6), dpi(4), dpi(6)); setLineSpacing(0f, 1.25f)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        // 학습 초기화: 작게 (게이지 주기·지연이 틀어졌을 때)
        val forget = label("학습\n초기화", 9f, C_INK, true).apply {
            gravity = Gravity.CENTER; setPadding(dpi(5), dpi(2), dpi(5), dpi(2))
            background = round(C_BG, 2f, C_INK, 1)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, dpi(8), 0); gravity = Gravity.CENTER_VERTICAL }
            setOnClickListener { bg.post { brain.forgetAll(); save() }; ui.postDelayed({ updateStatus() }, 100) }
        }
        // 학습 멈춤: 켜면 노란색 (배운 던지기 값 고정)
        val freeze = label("학습\n멈춤", 9f, C_INK, true).apply {
            gravity = Gravity.CENTER; setPadding(dpi(5), dpi(2), dpi(5), dpi(2))
            fun paint() { background = round(if (brain.frozen) C_YEL else C_BG, 2f, C_INK, if (brain.frozen) 2 else 1) }
            paint()
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, dpi(6), 0); gravity = Gravity.CENTER_VERTICAL }
            setOnClickListener { brain.frozen = !brain.frozen; prefs.edit().putBoolean("frozen", brain.frozen).apply(); paint() }
        }
        // 물고기 구분 켜기·끄기 (앱 설정과 같은 스위치), 켜면 노랑
        legendBtn = label("물고기\n구분", 9f, C_INK, true).apply {
            gravity = Gravity.CENTER; setPadding(dpi(5), dpi(2), dpi(5), dpi(2))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, dpi(6), 0); gravity = Gravity.CENTER_VERTICAL }
            setOnClickListener { prefs.edit().putBoolean("legendOnly", !prefs.getBoolean("legendOnly", false)).apply(); updateStatus() }
        }
        val diagRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        diagRow.addView(diagText); diagRow.addView(legendBtn); diagRow.addView(freeze); diagRow.addView(forget)
        p.addView(diagRow)

        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(8), 0, dpi(8), dpi(8)) }
        startBtn = label("시작", 15f, C_INK, true).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-1, dpi(44))
            setOnClickListener {
                if (roi.isEmpty || groi.isEmpty || pressX < 0) { updateStatus(); return@setOnClickListener }
                running = !running
                restartLogic()
                updateStatus()
                if (running) collapse(true)   // 시작하면 패널을 작게 접기 (바·게이지를 가리지 않게)
            }
        }
        body.addView(startBtn)
        val ranges = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dpi(6), 0, 0) }
        fun rangeBtn(t: String, bg: Int, sw: Int, dash: Boolean, f: () -> Unit) = label(t, 12f, C_INK, true).apply {
            gravity = Gravity.CENTER; background = round(bg, 2f, C_INK, sw, dash)
            layoutParams = LinearLayout.LayoutParams(0, dpi(44), 1f).apply { leftMargin = dpi(3); rightMargin = dpi(3) }
            setOnClickListener { f() }
        }
        ranges.addView(rangeBtn("물고기 칸", C_YEL, 2, false) { pickRegion(false) }.apply { setOnLongClickListener { startAuto(1); true } })
        ranges.addView(rangeBtn("던지기 힘", Color.WHITE, 2, true) { pickRegion(true) }.apply { setOnLongClickListener { startAuto(2); true } })
        ranges.addView(rangeBtn("누를 곳", Color.WHITE, 1, false) { pickPoint(0) })
        // 점프 후 던지기를 켰을 때만 보임 (앱 첫 화면 설정)
        jumpBtn = rangeBtn("점프", Color.WHITE, 1, false) { pickPoint(1) }.also { ranges.addView(it) }
        // 에픽 이상만 낚기 (에픽·전설은 작은 칸 크기가 같음)를 켰을 때만 보임
        rodBtn = rangeBtn("낚싯대", Color.WHITE, 1, false) { pickPoint(2) }.also { ranges.addView(it) }
        body.addView(ranges.apply { setPadding(-dpi(3), dpi(6), -dpi(3), 0) })
        body.addView(label("물고기 칸·던지기 힘: 길게 누르면 자동", 9f, C_SUB).apply { setPadding(0, dpi(3), 0, 0); gravity = Gravity.CENTER })
        p.addView(body)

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

    /** 접었을 때: 작은 각진 검정 네모에 노랑으로 던진 파워 (탭하면 펼침, 끌면 이동) */
    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val lp = WindowManager.LayoutParams(dpi(64), dpi(36), ovType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dpi(16); y = dpi(16) }
        val v = object : View(this) {
            val bg = Paint().apply { color = C_INK }
            val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_YEL; textSize = dp(15f); typeface = MONO; textAlign = Paint.Align.CENTER }
            val dot = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(c: Canvas) {
                c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
                val am = autoMsg
                val s = am ?: if (brain.lastPower >= 0) "${(brain.lastPower * 100).toInt()}%" else "--"
                txt.textSize = dp(if (am != null) 11f else 15f)
                c.drawText(s, width / 2f, height / 2f - (txt.descent() + txt.ascent()) / 2, txt)
                // 오른쪽 위 작은 점: 켜져 있으면 노랑, 멈춰 있으면 회색
                dot.color = if (running) C_YEL else Color.GRAY
                c.drawRect(width - dp(7f), dp(3f), width - dp(3f), dp(7f), dot)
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
            val col = if (isGauge) Color.WHITE else Color.rgb(250, 204, 21)
            val m = dpi(4); val top = dpi(22); val bottom = dpi(10)
            val lp = WindowManager.LayoutParams(maxOf(area.width() + m * 2, dpi(150)), area.height() + m * 2 + top + bottom, ovType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = area.left - m; y = area.top - m - top }
            if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            val v = object : View(this) {
                val pt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; style = Paint.Style.STROKE; strokeWidth = 3f; if (isGauge) pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(6f), dp(4f)), 0f) }
                val txtBg = Paint().apply { color = Color.WHITE }
                val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_INK; textSize = dp(11f); isFakeBoldText = true }
                val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_YEL; strokeWidth = dp(3f); strokeCap = Paint.Cap.ROUND }
                val fishP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_INK }
                override fun onDraw(c: Canvas) {
                    val bw = (area.width() + m * 2).toFloat()
                    val y0 = top.toFloat(); val y1 = (top + area.height() + m * 2).toFloat()
                    c.drawRect(1.5f, y0 + 1.5f, bw - 1.5f, y1 - 1.5f, pt)
                    val msg = if (isGauge) "던지기 힘 " + (gv?.let { "${(it * 100).toInt()}%" } ?: "못 찾음")
                    else last?.let { "물고기 칸 인식됨" } ?: "물고기 칸 없음"
                    val tw = txt.measureText(msg)
                    c.drawRect(0f, 0f, tw + dp(12f), top - dp(3f), txtBg)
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
            val col = if (gauge) Color.WHITE else Color.rgb(250, 204, 21)
            val fillP = Paint().apply { color = Color.argb(70, 0, 0, 0) }
            val boxP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; style = Paint.Style.STROKE; strokeWidth = dp(2.5f); pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(8f), dp(5f)), 0f) }
            val pill = Paint().apply { color = Color.WHITE }
            val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_INK; textSize = dp(15f); isFakeBoldText = true }
            val msg = if (gauge) "던지기 힘 막대만 드래그로 감싸세요 (숫자 빼고)" else "물고기 칸 전체를 드래그로 넉넉히 감싸세요"
            override fun onDraw(c: Canvas) {
                c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fillP)
                val tw = txt.measureText(msg)
                c.drawRect(dp(16f), dp(16f), dp(16f) + tw + dp(28f), dp(56f), pill)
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
                    if (r.width() > 6 && r.height() > 8) { if (gauge) { groi = r; brain.forgetGauge() } else { roi = r; brain.forgetTrack() }; save()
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
    /** 0: 누를 곳, 1: 점프 버튼, 2: 낚싯대 칸 */
    private fun pickPoint(kind: Int) {
        if (running) return
        panel?.visibility = View.GONE
        val v = object : View(this) {
            val pill = Paint().apply { color = Color.WHITE }
            val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_INK; textSize = dp(15f); isFakeBoldText = true }
            val msg = when (kind) { 1 -> "게임의 점프 버튼을 탭하세요"; 2 -> "게임의 낚싯대 칸을 탭하세요"; else -> "누를 곳을 탭하세요 (버튼 없는 빈 곳)" }
            override fun onDraw(c: Canvas) {
                c.drawColor(Color.argb(70, 0, 0, 0))
                val tw = txt.measureText(msg)
                c.drawRect(dp(16f), dp(16f), dp(16f) + tw + dp(28f), dp(56f), pill)
                c.drawText(msg, dp(30f), dp(41f), txt)
            }
        }
        v.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_UP) {
                when (kind) { 1 -> { jumpX = e.rawX; jumpY = e.rawY }; 2 -> { rodX = e.rawX; rodY = e.rawY }; else -> { pressX = e.rawX; pressY = e.rawY } }
                save()
                wm.removeView(v); panel?.visibility = View.VISIBLE; updateStatus()
            }
            true
        }
        wm.addView(v, fullLp())
    }

    override fun onDestroy() {
        alive = false
        running = false
        if (brain.holding) TouchService.inst?.release()
        panel?.let { wm.removeView(it) }; bubble?.let { wm.removeView(it) }; boxes.forEach { wm.removeView(it) }
        vd?.release(); reader?.close(); proj?.stop(); proj = null
        bg.looper.quitSafely()
        super.onDestroy()
    }
}
