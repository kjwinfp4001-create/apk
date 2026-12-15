package com.example.pystudy

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient

class MainActivity : Activity() {
    private lateinit var web: WebView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val bg = Color.parseColor("#F4F6FB")
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        web = WebView(this).apply {
            setBackgroundColor(bg)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true   // 진주·오답 노트 저장(localStorage)
            webViewClient = WebViewClient()
        }
        setContentView(web)
        if (b != null) web.restoreState(b) else web.loadUrl("file:///android_asset/index.html")
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); web.saveState(o) }

    // 뒤로가기: 화면에 '뒤로' 버튼이 있으면 그걸 누르고, 처음 화면이면 앱 종료
    @Deprecated("")
    override fun onBackPressed() {
        web.evaluateJavascript("(function(){var b=document.getElementById('bk');if(b){b.click();return 1}return 0})()") {
            if (it != "1") finish()
        }
    }
}
