package com.example.ttalkkak

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.os.*
import android.provider.MediaStore
import android.util.Log
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.hypot

/** 이어폰 버튼을 받아서 정해 둔 일을 하는 곳 */
class BudService : AccessibilityService() {
    companion object { var me: BudService? = null }

    private val h = Handler(Looper.getMainLooper())
    private val store by lazy { Store(this) }
    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val pm by lazy { getSystemService(POWER_SERVICE) as PowerManager }
    private val awake by lazy { pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ttalkkak:count") }
    private var claimer: Claimer? = null
    private val counter = PressCounter()
    private var running = 0   // 실행 중인 행동 표시. 바뀌면 멈춤

    override fun onServiceConnected() { me = this; apply() }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() {
        me = null; h.removeCallbacksAndMessages(null)
        claimer?.stop(); claimer = null; closeOverlay(); stopService(Intent(this, KeepService::class.java))
        super.onDestroy()
    }

    /** 켜짐·꺼짐, 영상 설정이 바뀌었을 때 */
    fun apply() {
        if (store.on) {
            if (claimer == null) claimer = Claimer(this, store) { key(it) }.also { it.start() } else claimer?.refresh()
            runCatching { startService(Intent(this, KeepService::class.java)) }.onFailure { Log.w("Ttalkkak", "keep", it) }
        } else { claimer?.stop(); claimer = null; running++; stopService(Intent(this, KeepService::class.java)) }
    }

    // ───────── 누르기 세기 ─────────
    private val tick = Runnable { val n = counter.tick(SystemClock.uptimeMillis()); if (n > 0) fire(n) }
    private fun key(p: Int) {
        @Suppress("WakelockTimeout") runCatching { awake.acquire(3000) }
        val now = SystemClock.uptimeMillis(); val n = counter.key(p, now)
        h.removeCallbacks(tick)
        if (n > 0) fire(n) else { Live.screen?.invoke(counter.count, 0); h.postDelayed(tick, counter.due - now + 5) }
    }

    private fun fire(n: Int) {
        val t = store.type(n)
        Log.i("Ttalkkak", "fire $n $t"); Live.screen?.invoke(0, n)
        if (overlay != null) return                     // 위치·행동 정하는 중
        if (!store.ready(n, t)) { buzz(30); if (!Live.front) toast("${n}번 누르기는 아직 안 정했어요"); return }
        if (Live.front && t != "app") return             // 이 앱 화면에서는 이름만 보여 줌
        if (running > 0 && playing) { running++; playing = false; buzz(30); toast("행동을 멈췄어요"); return }
        buzz(18)
        val off = !pm.isInteractive
        if (off) @Suppress("DEPRECATION") pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "ttalkkak:screen").acquire(4000)
        if (t == "app") openApp(n)
        else h.postDelayed({
            if ((getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked) { buzz(60); toast("잠금을 풀고 눌러 주세요") }
            else if (t == "tap") tap(n) else macro(n)
        }, if (off) 900 else 0)
    }

    private fun buzz(ms: Long) { @Suppress("DEPRECATION") (getSystemService(VIBRATOR_SERVICE) as Vibrator).vibrate(VibrationEffect.createOneShot(ms, 120)) }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    // ───────── 하는 일 ─────────
    private fun openApp(n: Int) {
        val pkg = store.pkg(n); val locked = (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
        val i = if (pkg == CAMERA) Intent(if (locked) MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE else MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        else packageManager.getLaunchIntentForPackage(pkg)
        try { startActivity(i!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) }
        catch (e: Exception) { Log.w("Ttalkkak", "open $pkg", e); toast("${store.label(n)} 앱을 못 찾았어요. 다시 골라 주세요") }
    }

    private fun size(): Point = Point().also { @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(it) }

    private fun tap(n: Int) {
        val t = store.tap(n) ?: return; val s = size()
        val x = t[0] * s.x / t[2]; val y = t[1] * s.y / t[3]
        perform(Act(0, 60, 0, listOf(floatArrayOf(x, y, 0f)))) {}
    }

    private var playing = false
    private fun macro(n: Int) {
        val l = store.acts(n); val s = size(); val z = store.actsSize(n) ?: intArrayOf(s.x, s.y)
        val my = ++running; playing = true
        fun step(i: Int) {
            if (my != running) return
            if (i >= l.size) { playing = false; return }
            val a = l[i].copy(pts = l[i].pts.map { floatArrayOf(it[0] * s.x / z[0], it[1] * s.y / z[1], it[2]) })
            h.postDelayed({ if (my == running) perform(a) { step(i + 1) } }, if (i == 0) 0 else a.wait)
        }
        step(0)
    }

    /** 손동작 하나를 실제로 (드래그는 조각을 이어 붙여 원래 길·속도로, 끝에서 꾹) */
    private fun perform(a: Act, done: () -> Unit) {
        fun path(p: List<FloatArray>) = Path().apply { moveTo(p[0][0].coerceAtLeast(0f), p[0][1].coerceAtLeast(0f)); for (k in 1 until p.size) lineTo(p[k][0].coerceAtLeast(0f), p[k][1].coerceAtLeast(0f)) }
        val segs = ArrayList<Pair<Path, Long>>()
        if (a.pts.size < 2) segs += path(a.pts) to a.ms
        else {
            segs += path(a.pts.take(1)) to 50L
            Logic.segments(a).forEach { segs += path(it.first) to it.second }
            if (a.hold > 0) segs += path(a.pts.takeLast(1)) to a.hold
        }
        var prev: GestureDescription.StrokeDescription? = null
        fun step(i: Int) {
            if (i >= segs.size) { done(); return }
            val d = segs[i].second.coerceIn(1L, GestureDescription.getMaxGestureDuration()); val more = i < segs.size - 1
            val sd = runCatching { prev?.continueStroke(segs[i].first, 0, d, more) ?: GestureDescription.StrokeDescription(segs[i].first, 0, d, more) }.getOrNull()
            prev = sd
            if (sd == null || !dispatchGesture(GestureDescription.Builder().addStroke(sd).build(), object : GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription?) = step(i + 1)
                    override fun onCancelled(g: GestureDescription?) = done()
                }, null)) done()
        }
        step(0)
    }

    // ───────── 위치 정하기 · 행동 녹화 (다른 앱 위에 뜨는 화면) ─────────
    private var overlay: View? = null
    private fun closeOverlay() { overlay?.let { runCatching { wm.removeView(it) } }; overlay = null }
    private fun lp(w: Int, ht: Int) = WindowManager.LayoutParams(w, ht, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    private fun back() {
        closeOverlay()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    private fun chip(s: String, bg: Int, fg: Int, f: () -> Unit) = button(s, bg, fg, 12, 15, f).apply { setPadding(dp(14), 0, dp(14), 0); minHeight = dp(44); minimumHeight = dp(44)
        addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.post { val l = IntArray(2); v.getLocationOnScreen(l); Log.d("TtalkkakChip", "$s ${l[0] + v.width / 2} ${l[1] + v.height / 2}") } } }

    /** 1단계: 원하는 화면으로 가는 동안 떠 있는 작은 막대 (끌어서 옮길 수 있음) */
    @SuppressLint("ClickableViewAccessibility")
    fun guide(n: Int, type: String) {
        closeOverlay()
        val rec = type == "macro"; val p = lp(WRAP, WRAP)
        val card = col().apply { background = box(WHITE, 20); setPadding(dp(16), dp(14), dp(16), dp(14)); elevation = dp(8).toFloat() }
        card.put(text(if (rec) "녹화할 화면으로 가세요" else "누를 화면으로 가세요", 17, INK, 3), WRAP, WRAP)
        card.put(text("이 창은 끌어서 옮길 수 있어요", 13, SUB), WRAP, WRAP, t = 3)
        val r = row()
        r.put(chip(if (rec) "녹화 시작" else "여기서 고르기", ORANGE, INK) { if (rec) record(n) else aim(n) }, WRAP, WRAP)
        r.put(chip("취소", PALE, INK) { back() }, WRAP, WRAP, l = 8)
        card.put(r, WRAP, WRAP, t = 12)
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        card.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = p.x; oy = p.y }
                MotionEvent.ACTION_MOVE -> { p.x = ox + (e.rawX - sx).toInt(); p.y = oy + (e.rawY - sy).toInt(); overlay?.let { wm.updateViewLayout(it, p) } }
            }
            true
        }
        p.x = dp(16); p.y = dp(64); p.title = "TtalkkakGuide"
        wm.addView(card, p); overlay = card
    }

    /** 2단계(위치): 누를 곳에 과녁 놓기 */
    @SuppressLint("ClickableViewAccessibility")
    private fun aim(n: Int) {
        closeOverlay()
        val s = size(); val old = store.tap(n)
        var x = old?.let { it[0] * s.x / it[2] } ?: s.x / 2f; var y = old?.let { it[1] * s.y / it[3] } ?: s.y / 2f
        val pt = Paint(Paint.ANTI_ALIAS_FLAG); val loc = IntArray(2)
        val v = object : View(this) {
            override fun onDraw(g: Canvas) {
                g.drawColor(0x5917303F); getLocationOnScreen(loc); val cx = x - loc[0]; val cy = y - loc[1]; val d = dp(1).toFloat()
                for ((r, w, c) in listOf(Triple(30f, 8f, WHITE), Triple(30f, 4f, ORANGE), Triple(16f, 8f, WHITE), Triple(16f, 4f, ORANGE))) { pt.style = Paint.Style.STROKE; pt.strokeWidth = w * d; pt.color = c; g.drawCircle(cx, cy, r * d, pt) }
                pt.style = Paint.Style.FILL; pt.color = WHITE; g.drawCircle(cx, cy, 6 * d, pt); pt.color = INK; g.drawCircle(cx, cy, 4 * d, pt)
            }
            override fun onTouchEvent(e: MotionEvent): Boolean { x = e.rawX.coerceIn(0f, s.x - 1f); y = e.rawY.coerceIn(0f, s.y - 1f); invalidate(); return true }
        }
        val root = FrameLayout(this).apply { addView(v) }
        val r = row().apply { background = box(WHITE, 20); setPadding(dp(8), dp(8), dp(8), dp(8)); isClickable = true }
        r.put(text("누를 곳을 터치", 15, INK, 2), WRAP, WRAP, l = 8, r = 12)
        r.put(chip("저장", ORANGE, INK) { store.setTap(n, x, y, s.x, s.y); back() }, WRAP, WRAP)
        r.put(chip("취소", PALE, INK) { back() }, WRAP, WRAP, l = 8)
        // 막대가 누를 곳을 가리면 위아래로 피함
        val fl = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(56); bottomMargin = dp(64) }
        root.addView(r, fl)
        v.setOnTouchListener { _, e ->
            val top = e.rawY > s.y / 2; val g = (if (top) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
            if (fl.gravity != g) { fl.gravity = g; r.layoutParams = fl }
            false
        }
        if (y < s.y / 2) fl.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        wm.addView(root, lp(MATCH, MATCH).apply { title = "TtalkkakAim" }); overlay = root
    }

    /** 2단계(행동): 손동작을 기록하면서 아래 앱에도 바로 똑같이 실행 */
    private fun record(n: Int) {
        closeOverlay()
        val s = size(); val list = ArrayList<Act>(); val p = lp(MATCH, MATCH).apply { title = "TtalkkakRecord" }
        val pt = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; textAlign = Paint.Align.CENTER; typeface = font(3) }
        var replay = false; var endAt = 0L; val loc = IntArray(2)
        val info = text("0단계", 15, INK, 3)
        lateinit var root: FrameLayout
        fun through(on: Boolean) {
            p.flags = if (on) p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            root.alpha = if (on) .35f else 1f
            if (overlay === root) runCatching { wm.updateViewLayout(root, p) }
        }
        val v = object : View(this) {
            val cur = ArrayList<FloatArray>(); var t0 = 0L; var wait = 0L
            fun line(g: Canvas, q: List<FloatArray>) { for (k in 1 until q.size) g.drawLine(q[k - 1][0] - loc[0], q[k - 1][1] - loc[1], q[k][0] - loc[0], q[k][1] - loc[1], pt) }
            override fun onDraw(g: Canvas) {
                g.drawColor(0x1F17303F); getLocationOnScreen(loc); val d = dp(1).toFloat()
                pt.style = Paint.Style.STROKE; pt.color = ORANGE; pt.strokeWidth = 4 * d; g.drawRect(2 * d, 2 * d, width - 2 * d, height - 2 * d, pt)
                list.forEachIndexed { i, a ->
                    val x = a.pts[0][0] - loc[0]; val y = a.pts[0][1] - loc[1]
                    pt.style = Paint.Style.STROKE; pt.color = ORANGE; line(g, a.pts)
                    pt.style = Paint.Style.FILL; g.drawCircle(x, y, 15 * d, pt)
                    pt.color = INK; pt.textSize = 15 * d; g.drawText("${i + 1}", x, y + 5.5f * d, pt)
                }
                pt.style = Paint.Style.STROKE; pt.color = WHITE; line(g, cur)
            }
            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (replay) return true
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { t0 = e.eventTime; wait = if (endAt == 0L) 0 else (SystemClock.uptimeMillis() - endAt).coerceIn(300, 4000); cur.clear(); cur += floatArrayOf(e.rawX, e.rawY, 0f) }
                    MotionEvent.ACTION_MOVE -> cur += floatArrayOf(e.rawX, e.rawY, (e.eventTime - t0).toFloat())
                    MotionEvent.ACTION_UP -> if (cur.isNotEmpty()) {
                        val t = (e.eventTime - t0).toFloat(); cur += floatArrayOf(e.rawX, e.rawY, t)
                        val a = Logic.classify(cur.toList(), t, wait, dp(18).toFloat(), dp(10).toFloat()); list += a; cur.clear(); info.text = "${list.size}단계"
                        replay = true; through(true)
                        h.postDelayed({ perform(a) { h.postDelayed({ replay = false; through(false); endAt = SystemClock.uptimeMillis() }, 80) } }, 150)
                    }
                    MotionEvent.ACTION_CANCEL -> cur.clear()
                }
                invalidate(); return true
            }
        }
        root = FrameLayout(this).apply { addView(v) }
        val r = row().apply { background = box(WHITE, 20); setPadding(dp(8), dp(6), dp(8), dp(6)); isClickable = true }
        r.put(info, WRAP, WRAP, l = 8, r = 10)
        r.put(chip("저장", ORANGE, INK) { if (list.isEmpty()) toast("화면을 먼저 눌러 주세요") else { store.setActs(n, list, s.x, s.y); back() } }, WRAP, WRAP)
        r.put(chip("하나 지우기", PALE, INK) { if (list.isNotEmpty()) list.removeAt(list.size - 1); info.text = "${list.size}단계"; v.invalidate() }, WRAP, WRAP, l = 6)
        r.put(chip("취소", PALE, INK) { back() }, WRAP, WRAP, l = 6)
        val fl = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(48) }
        root.addView(r, fl)
        // 버튼 줄이 누를 곳을 가리면 단계 글자를 눌러 아래로 옮김
        info.setOnClickListener { fl.gravity = (if (fl.gravity and Gravity.BOTTOM == Gravity.BOTTOM) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL; fl.bottomMargin = dp(64); r.layoutParams = fl }
        wm.addView(root, p); overlay = root
        toast("평소처럼 눌러 보세요. 그대로 기억해요")
    }
}

/** 화면이 꺼져 있어도 버튼을 받도록 켜 두는 알림 */
class KeepService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("on", "켜짐 표시", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "on").setSmallIcon(R.drawable.ic_noti).setContentTitle("이어폰 버튼 바꾸는 중")
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).setOngoing(true).build()
        runCatching { if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(1, n) }
            .onFailure { Log.w("Ttalkkak", "fgs", it); stopSelf() }
        if (BudService.me == null) stopSelf()
        return START_NOT_STICKY
    }
}
