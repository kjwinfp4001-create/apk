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
        }
    }
    private val h = Handler(Looper.getMainLooper())
    private lateinit var lm: LocationManager
    private val live = ArrayList<String>()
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
        Spot.on = true; h.removeCallbacks(beat); h.post(beat); overlay(); Spot.tell()
        return START_NOT_STICKY
    }
    private fun push() {
        val v = hypot(Spot.ve, Spot.vn)
        for (p in live) try {
            lm.setTestProviderLocation(p, Location(p).apply {
                latitude = Spot.lat; longitude = Spot.lng; altitude = 40.0; accuracy = 1f; speed = v.toFloat()
                if (v > 0) bearing = ((Math.toDegrees(atan2(Spot.ve, Spot.vn)) + 360) % 360).toFloat()
                time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            })
        } catch (_: SecurityException) { h.post { stopSelf() }; return } catch (_: IllegalArgumentException) {}
    }
    override fun onTaskRemoved(i: Intent?) { if (Spot.autoBack) stopSelf() }
    override fun onDestroy() {
        h.removeCallbacksAndMessages(null); me = null; Spot.on = false; hide(); clean(this); Spot.save(); Spot.tell(); super.onDestroy()
    }

    // ── 떠 있는 조이스틱 ──
    private var win: View? = null
    private val watch = { refresh() }
    private var bSpeed: TextView? = null; private var bStep: TextView? = null; private var pad: PadView? = null
    fun overlay() {
        val want = Spot.on && !appVisible && Spot.overlay && Settings.canDrawOverlays(this)
        if (want && win == null) show() else if (!want) hide()
    }
    private fun hide() { Spot.watchers -= watch; win?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }; win = null }
    private fun show() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(WRAP, WRAP, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = dp(16); y = resources.displayMetrics.heightPixels - dp(330) }
        val box = col().apply { background = box(WHITE, 24); elevation = dp(6).toFloat(); setPadding(dp(10), dp(4), dp(10), dp(10)); gravity = Gravity.CENTER_HORIZONTAL }
        val grip = FrameLayout(this).apply { contentDescription = "끌어서 옮기기"; addView(View(this@MockService).apply { background = box(0xFF7D93A6.toInt(), 3) }, FrameLayout.LayoutParams(dp(44), dp(5), Gravity.CENTER)) }
        var ox = 0f; var oy = 0f
        @Suppress("ClickableViewAccessibility") grip.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { ox = e.rawX - lp.x; oy = e.rawY - lp.y }
            if (e.actionMasked == MotionEvent.ACTION_MOVE) { lp.x = (e.rawX - ox).toInt(); lp.y = (e.rawY - oy).toInt(); wm.updateViewLayout(box, lp) }
            true
        }
        val stick = StickView(this); val pd = PadView(this, 44).apply { visibility = View.GONE }; pad = pd
        val area = FrameLayout(this).apply { addView(stick, FrameLayout.LayoutParams(dp(140), dp(140), Gravity.CENTER)); addView(pd, FrameLayout.LayoutParams(dp(140), dp(140), Gravity.CENTER)) }
        // 같은 걸 또 누르면 다음 단계로
        val s = button("", GREY, INK, 12, 14) { if (stick.visibility == View.VISIBLE) Spot.speed = (Spot.speed + 1) % 4 else { pd.visibility = View.GONE; stick.visibility = View.VISIBLE; refresh() } }
        val t = button("", GREY, INK, 12, 14) { if (pd.visibility == View.VISIBLE) Spot.step = (Spot.step + 1) % 4 else { stick.visibility = View.GONE; pd.visibility = View.VISIBLE; refresh() } }
        bSpeed = s; bStep = t
        box.put(grip, dp(144), dp(28)); box.put(area, dp(144), dp(144))
        box.addView(row().apply { put(s, 0, dp(44), 1f, r = 4); put(t, 0, dp(44), 1f) }, android.widget.LinearLayout.LayoutParams(dp(144), WRAP).apply { topMargin = dp(8) })
        try { wm.addView(box, lp); win = box; Spot.watchers += watch; refresh() } catch (_: Exception) {}
    }
    private fun refresh() {
        val p = pad?.visibility == View.VISIBLE
        fun look(b: TextView?, t: String, on: Boolean) { b ?: return; if (b.text == t && b.tag == on) return; b.text = t; b.tag = on; b.background = press(if (on) INK else GREY, 12); b.setTextColor(if (on) WHITE else INK) }
        look(bSpeed, Spot.SPEEDS[Spot.speed].first, !p); look(bStep, Spot.STEPS[Spot.step].first, p); pad?.refresh()
    }
}
