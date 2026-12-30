package com.example.gineungsa

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowInsets
import android.webkit.*
import android.widget.FrameLayout
import android.widget.Toast
import org.json.JSONObject

/** 화면은 assets/index.html, 폰 기능(알람, 잠금, 권한)은 여기 */
class MainActivity : Activity() {
    private lateinit var web: WebView; private var jump: String? = null; private var loaded = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); jump = intent.getStringExtra("jump")
        val pink = getColor(R.color.pk); val root = FrameLayout(this); web = WebView(this); web.setBackgroundColor(pink); root.setBackgroundColor(pink); root.addView(web)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { v, i -> i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()).let { v.setPadding(it.left, it.top, it.right, it.bottom) }; i }
        }
        setContentView(root)
        web.overScrollMode = WebView.OVER_SCROLL_NEVER
        web.settings.apply { javaScriptEnabled = true; textZoom = 100; domStorageEnabled = true }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
            override fun onPageFinished(v: WebView, u: String) { loaded = true; go() }
        }
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "B")
        web.loadUrl("file:///android_asset/index.html")
        Alarms.schedule(this)
    }
    private fun go() { val j = jump ?: return; if (!loaded) return; jump = null; web.evaluateJavascript("jump(${JSONObject.quote(j)})", null) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); jump = i.getStringExtra("jump"); go() }
    @Deprecated("") override fun onBackPressed() = web.evaluateJavascript("back()") { if (it != "true") moveTaskToBack(true) }
    override fun onResume() { super.onResume(); web.evaluateJavascript("window.refresh&&refresh()", null) }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { web.evaluateJavascript("window.refresh&&refresh()", null) }
    override fun onDestroy() { web.destroy(); super.onDestroy() }
    private fun say(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    private fun open(a: String, own: Boolean = true) = try { startActivity(Intent(a).apply { if (own) data = Uri.parse("package:$packageName") }) } catch (_: Exception) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }

    inner class Bridge {
        private val s = Store(this@MainActivity)
        @JavascriptInterface fun load() = s.raw
        @JavascriptInterface fun save(t: String) { s.raw = t; Alarms.schedule(this@MainActivity); LockService.poke() }
        @JavascriptInterface fun leave() = runOnUiThread { moveTaskToBack(true) }
        @JavascriptInterface fun apply() = runOnUiThread { s.free = maxOf(s.free, System.currentTimeMillis() + 30 * 60_000L); Phone.apply(this@MainActivity) }
        @JavascriptInterface fun ring(k: String) = runOnUiThread { startForegroundService(Intent(this@MainActivity, RingService::class.java).putExtra("k", k).putExtra("test", true)) }
        @JavascriptInterface fun lock(k: String) = runOnUiThread { if (!LockService.preview(k, this@MainActivity)) say("폰 권한에서 접근성을 먼저 켜기") }
        @JavascriptInterface fun perms(): String {
            val n = getSystemService(NotificationManager::class.java)
            val a = (Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "").contains("$packageName/")
            return JSONObject().put("noti", n.areNotificationsEnabled()).put("over", Settings.canDrawOverlays(this@MainActivity)).put("full", Build.VERSION.SDK_INT < 34 || n.canUseFullScreenIntent()).put("lock", a).toString()
        }
        @JavascriptInterface fun ask(k: String) = runOnUiThread {
            s.free = maxOf(s.free, System.currentTimeMillis() + 3 * 60_000L) // 권한 켜는 3분은 안 잠금
            when (k) {
                "noti" -> if (Build.VERSION.SDK_INT >= 33 && (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) || !s.asked)) { s.asked = true; requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) }
                    else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                "over" -> open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                "full" -> if (Build.VERSION.SDK_INT >= 34) open(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                "lock" -> { say("설치된 앱에서 기능사 공부를 켜기"); open(Settings.ACTION_ACCESSIBILITY_SETTINGS, false) }
            }
        }
    }
}
