package com.example.newyear

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.*
import android.util.Log
import android.view.*
import android.webkit.*
import kotlin.concurrent.thread

/** 화면은 assets/index.html, 표준시·자동 켜기·진동은 여기 */
class MainActivity : Activity() {
    companion object { @Volatile var front = false }
    private lateinit var web: WebView
    private var foot = 0

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        volumeControlStream = AudioManager.STREAM_MUSIC
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        web = WebView(this); web.setBackgroundColor(0xFF04161A.toInt()); web.overScrollMode = View.OVER_SCROLL_NEVER
        web.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; textZoom = 100; mediaPlaybackRequiresUserGesture = false }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
            override fun onPageFinished(v: WebView, u: String) = inset()
        }
        web.webChromeClient = object : WebChromeClient() { override fun onConsoleMessage(m: ConsoleMessage): Boolean { Log.i("newyear", "화면: ${m.message()}"); return true } }
        web.addJavascriptInterface(Bridge(), "B")
        web.setOnApplyWindowInsetsListener { _, i ->
            foot = if (Build.VERSION.SDK_INT >= 30) i.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom else @Suppress("DEPRECATION") i.stableInsetBottom
            inset(); i
        }
        setContentView(web); full()
        web.loadUrl("file:///android_asset/index.html")
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        Ring.plan(this)
    }

    private fun inset() { web.evaluateJavascript("document.documentElement?.style.setProperty('--nb','${foot / resources.displayMetrics.density}px')", null) }
    @Suppress("DEPRECATION") private fun full() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.apply { hide(WindowInsets.Type.systemBars()); systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }
        } else window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }
    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) full() }

    override fun onResume() {
        super.onResume(); front = true; web.onResume()
        getSystemService(NotificationManager::class.java).cancel(1)
        thread { for (n in 0 until 20) { if (Clock.sync()) { Log.i("newyear", "표준시 ${Clock.now()} 폰과 차이 ${Clock.skew()}ms"); Ring.plan(applicationContext) }; if (Clock.ok || !front) break; Thread.sleep(15_000) } }
    }
    override fun onPause() { front = false; web.onPause(); super.onPause() }
    override fun onDestroy() { web.destroy(); super.onDestroy() }

    inner class Bridge {
        @JavascriptInterface fun now(): Double = Clock.now().toDouble()
        @JavascriptInterface fun synced() = Clock.ok
        @JavascriptInterface fun vib(ms: Int) {
            @Suppress("DEPRECATION") val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
            try { v.vibrate(VibrationEffect.createOneShot(ms.toLong().coerceIn(1, 1000), VibrationEffect.DEFAULT_AMPLITUDE)) } catch (e: Exception) { }
        }
    }
}
