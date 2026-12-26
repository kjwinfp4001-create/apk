package com.example.mockloc

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.location.Location
import android.location.LocationManager
import android.os.*
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.util.Log
import com.google.android.gms.location.LocationServices
import kotlin.math.atan2
import kotlin.math.hypot

/** 켜져 있는 동안 폰 위치를 고른 곳으로 계속 알려 줌 + 떠 있는 조이스틱 */
class MockService : Service() {
    companion object {
        private val PROVIDERS = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "fused")
        var me: MockService? = null
        var appVisible = false
            set(v) { field = v; me?.overlay() }
        fun allowed(c: Context): Boolean {
            val a = c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            @Suppress("DEPRECATION") return a.checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
        }
        fun start(c: Context) { c.startForegroundService(Intent(c, MockService::class.java)) }
        fun stop(c: Context) { c.stopService(Intent(c, MockService::class.java)) }
        /** 진짜 위치로 되돌리기 */
        fun clean(c: Context) {
            val lm = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            for (p in PROVIDERS) try { lm.removeTestProvider(p) } catch (_: Exception) {}
            google(c, false)
        }
        /** 구글 위치 서비스가 Wi-Fi·기지국으로 찾은 진짜 위치를 섞지 않게 (위치 튐 방지) */
        fun google(c: Context, on: Boolean) = try {
            LocationServices.getFusedLocationProviderClient(c.applicationContext).setMockMode(on)
                .addOnSuccessListener { Log.i("MockLoc", "google mock=$on ok") }.addOnFailureListener { Log.w("MockLoc", "google mock=$on fail $it") }; Unit
        } catch (e: Exception) { Log.w("MockLoc", "google mock=$on fail $e"); Unit }
    }
    private val h = Handler(Looper.getMainLooper())
    private lateinit var lm: LocationManager
    private val live = ArrayList<String>()
    private val gms by lazy { LocationServices.getFusedLocationProviderClient(applicationContext) }
    private var beats = 0
    private val beat = object : Runnable { override fun run() { push(); h.postDelayed(this, 200) } }

    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate(); Spot.init(this); me = this; lm = getSystemService(LOCATION_SERVICE) as LocationManager }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("on", "모의 위치 켜짐", NotificationManager.IMPORTANCE_LOW))
        val fl = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val n = Notification.Builder(this, "on").setSmallIcon(R.drawable.ic_noti).setColor(HOT).setOngoing(true)
            .setContentTitle("모의 위치 켜짐").setContentText("누르면 앱이 열려요")
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), fl))
            .addAction(Notification.Action.Builder(null, "원래 위치로", PendingIntent.getService(this, 1, Intent(this, MockService::class.java).setAction("stop"), fl)).build()).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
        if (i == null || i.action == "stop") { stopSelf(); return START_NOT_STICKY }
        if (live.isEmpty()) for (p in PROVIDERS) try {
            try { lm.removeTestProvider(p) } catch (_: IllegalArgumentException) {}
            @Suppress("DEPRECATION", "WrongConstant") lm.addTestProvider(p, false, false, false, false, true, true, true, 1, 1)
            lm.setTestProviderEnabled(p, true); live += p
        } catch (_: Exception) {}
        if (LocationManager.GPS_PROVIDER !in live) { stopSelf(); return START_NOT_STICKY }
        google(this, true)
        Spot.on = true; h.removeCallbacks(beat); h.post(beat); overlay(); Spot.tell()
        return START_NOT_STICKY
    }
    private fun push() {
        val v = hypot(Spot.ve, Spot.vn)
        fun here(p: String) = Location(p).apply {
                latitude = Spot.lat; longitude = Spot.lng; altitude = 40.0; accuracy = 1f; speed = v.toFloat()
                if (v > 0) bearing = ((Math.toDegrees(atan2(Spot.ve, Spot.vn)) + 360) % 360).toFloat()
                time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        if (beats++ % 50 == 49) google(this, true) // 구글 서비스가 다시 켜져도 10초 안에 복구
        try { gms.setMockLocation(here("fused")) } catch (_: Exception) {}
        for (p in live) try {
            lm.setTestProviderLocation(p, here(p))
        } catch (_: SecurityException) { h.post { stopSelf() }; return } catch (_: IllegalArgumentException) {}
    }
    override fun onTaskRemoved(i: Intent?) { if (Spot.autoBack) stopSelf() }
    override fun onDestroy() {
        h.removeCallbacksAndMessages(null); me = null; Spot.on = false; hide(); clean(this); Spot.save(); Spot.tell(); super.onDestroy()
    }

    // ── 떠 있는 조이스틱 ──
    private var win: View? = null
    private val watch = { refresh() }
    private var bSpeed: TextView? = null; private var bStep: TextView? = null
    fun overlay() {
        val want = Spot.on && !appVisible && Spot.overlay && Settings.canDrawOverlays(this)
        if (want && win == null) show() else if (!want) hide()
    }
    private fun hide() { Spot.watchers -= watch; win?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }; win = null }
    /** 닫기: 앱을 완전히 끄고 원래 위치로 */
    private fun quit() { (getSystemService(ACTIVITY_SERVICE) as ActivityManager).appTasks.forEach { it.finishAndRemoveTask() }; stopSelf() }
    private var small = false
    /** 끌면 창이 움직이고, 살짝 누르면 클릭 */
    private fun drag(v: View, box: View, lp: WindowManager.LayoutParams, wm: WindowManager) {
        var ox = 0f; var oy = 0f; var sx = 0f; var sy = 0f; var moved = false
        @Suppress("ClickableViewAccessibility") v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { ox = e.rawX - lp.x; oy = e.rawY - lp.y; sx = e.rawX; sy = e.rawY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (hypot(e.rawX - sx, e.rawY - sy) > dp(8)) moved = true
                    if (moved) { lp.x = (e.rawX - ox).toInt(); lp.y = (e.rawY - oy).toInt(); fit(box, lp); wm.updateViewLayout(box, lp) }
                }
                MotionEvent.ACTION_UP -> if (!moved) v.performClick()
            }
            true
        }
    }
    private fun fit(box: View, lp: WindowManager.LayoutParams) {
        val m = resources.displayMetrics; val w = dp(if (small) 64 else 196); val h = dp(if (small) 64 else 278)
        lp.x = lp.x.coerceIn(0, maxOf(0, m.widthPixels - w)); lp.y = lp.y.coerceIn(0, maxOf(0, m.heightPixels - h))
    }
    private fun show() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(WRAP, WRAP, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; title = "MockStick"; x = dp(16); y = resources.displayMetrics.heightPixels - dp(380) }
        val all = FrameLayout(this)
        val panel = col().apply { background = box(WHITE, 24); setPadding(dp(10), dp(6), dp(10), dp(12)); gravity = Gravity.CENTER_HORIZONTAL }
        val mini = icon(R.drawable.ic_stick, "조이스틱 다시 펼치기", HOT, 32) {}.apply {
            imageTintList = android.content.res.ColorStateList.valueOf(WHITE); background = box(HOT, 32).also { it.setStroke(dp(4), WHITE) }
        }
        fun fold(b: Boolean) {
            small = b; panel.visibility = if (b) View.GONE else View.VISIBLE; mini.visibility = if (b) View.VISIBLE else View.GONE
            fit(all, lp); if (all.isAttachedToWindow) wm.updateViewLayout(all, lp)
        }
        mini.setOnClickListener { fold(false) }; drag(mini, all, lp, wm)
        val grip = FrameLayout(this).apply { contentDescription = "끌어서 옮기기"; addView(View(this@MockService).apply { background = box(0xFF7D93A6.toInt(), 3) }, FrameLayout.LayoutParams(dp(40), dp(5), Gravity.CENTER)) }
        drag(grip, all, lp, wm)
        val head = row()
        head.put(icon(R.drawable.ic_min, "최소화", GREY, 14) { fold(true) }, dp(44), dp(44)); head.put(grip, 0, dp(44), 1f)
        head.put(icon(R.drawable.ic_close, "닫기", PEACH, 14) { quit() }.apply { imageTintList = android.content.res.ColorStateList.valueOf(0xFFB03404.toInt()) }, dp(44), dp(44))
        // 왼쪽 = 속도(걷기→뛰기→차), 오른쪽 = 한 칸 거리(1cm→10cm→1m→10m)
        val s = button("", GREY, INK, 12, 15) { Spot.speed = Spot.speed % 3 + 1 }
        val t = button("", GREY, INK, 12, 15) { if (Spot.speed == 0) Spot.step = (Spot.step + 1) % 4 else Spot.speed = 0 }
        bSpeed = s; bStep = t
        panel.put(head, MATCH, WRAP); panel.put(StickView(this), dp(156), dp(156), t = 8, b = 8)
        panel.put(row().apply { put(s, 0, dp(44), 1f, r = 6); put(t, 0, dp(44), 1f) }, MATCH, WRAP)
        all.addView(panel, FrameLayout.LayoutParams(dp(196), WRAP)); all.addView(mini, FrameLayout.LayoutParams(dp(64), dp(64)))
        fold(small)
        try { wm.addView(all, lp); win = all; Spot.watchers += watch; refresh() } catch (_: Exception) {}
    }
    private fun refresh() {
        val p = Spot.speed == 0
        fun look(b: TextView?, t: String, on: Boolean) { b ?: return; if (b.text == t && b.tag == on) return; b.text = t; b.tag = on; b.background = press(if (on) INK else GREY, 12); b.setTextColor(if (on) WHITE else INK) }
        look(bSpeed, if (p) "속도" else Spot.SPEEDS[Spot.speed].first, !p); look(bStep, Spot.STEPS[Spot.step].first, p)
    }
}
