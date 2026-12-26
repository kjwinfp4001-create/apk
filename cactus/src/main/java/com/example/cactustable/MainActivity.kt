package com.example.cactustable

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewAssetLoader

/** 게임 화면(www)을 앱 안에서 띄운다. 방에 들어가면 가로, 나오면 세로. */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var box: FrameLayout
    private var pick: ValueCallback<Array<Uri>>? = null
    private var inRoom = false
    private val base = "https://appassets.androidplatform.net/"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.parseColor("#1D2440")
        window.navigationBarColor = Color.parseColor("#1D2440")
        web = WebView(this)
        box = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#1D2440")); addView(web) }
        setContentView(box)
        val files = WebViewAssetLoader.Builder().addPathHandler("/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            mediaPlaybackRequiresUserGesture = false
            textZoom = 100
        }
        web.setBackgroundColor(Color.parseColor("#1D2440"))
        web.isHapticFeedbackEnabled = false
        web.setOnLongClickListener { inRoom }
        web.addJavascriptInterface(object {
            @JavascriptInterface fun room(on: Boolean) = runOnUiThread { turn(on) }
        }, "App")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? = files.shouldInterceptRequest(r.url)
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = !r.url.toString().startsWith(base)
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                pick?.onReceiveValue(null)
                pick = cb
                return try {
                    startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), 1); true
                } catch (e: Exception) { pick = null; false }
            }
        }
        web.loadUrl(base + "www/index.html")
    }

    private fun turn(on: Boolean) {
        inRoom = on
        requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        bars()
    }

    /** 방에서는 상태바·내비게이션 바를 숨겨 넓게 쓴다 */
    @Suppress("DEPRECATION")
    private fun bars() {
        window.decorView.systemUiVisibility = if (inRoom)
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN
        else 0
    }

    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) bars() }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        super.onActivityResult(q, r, d)
        if (q == 1) { pick?.onReceiveValue(d?.data?.takeIf { r == RESULT_OK }?.let { arrayOf(it) }); pick = null }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("window.goBack?goBack():false") { if (it != "true") finish() }
    }

    override fun onDestroy() { box.removeView(web); web.destroy(); super.onDestroy() }
}
