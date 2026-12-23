package com.example.boardgame

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.view.WindowInsets
import android.webkit.*
import android.widget.FrameLayout
import com.example.boardengine.Engines
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var eng: Engines
    private val pool = Executors.newSingleThreadExecutor()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        eng = Engines(applicationContext)
        web = WebView(this).apply {
            setBackgroundColor(0xFF130E34.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.textZoom = 100
            overScrollMode = WebView.OVER_SCROLL_NEVER
            addJavascriptInterface(Bridge(), "Native")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                    if (r.url.host != HOST) return null
                    val f = r.url.path!!.trimStart('/').ifEmpty { "index.html" }
                    val type = when (f.substringAfterLast('.')) {
                        "html" -> "text/html"; "js" -> "text/javascript"; "css" -> "text/css"
                        "png" -> "image/png"; "woff2" -> "font/woff2"; else -> "application/octet-stream"
                    }
                    return try { WebResourceResponse(type, "utf-8", assets.open("www/$f")) }
                    catch (e: Exception) { WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, "".byteInputStream()) }
                }
                /** 가상 폰 시험용: 정해진 체스 수순에서 시작 */
                override fun onPageFinished(v: WebView, u: String) {
                    val m = intent.getStringExtra("moves") ?: return
                    if (Regex("[a-h1-8qrbn ]+").matches(m)) v.evaluateJavascript("start({game:'chess',level:0,me:0,moves:'$m'.split(' ')})", null)
                }
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.host != HOST
            }
        }
        // 위아래 시스템 바에 안 가리게
        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF130E34.toInt()); addView(web)
            setOnApplyWindowInsetsListener { v, i ->
                val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(s.left, s.top, s.right, s.bottom); WindowInsets.CONSUMED
            }
        }
        window.setDecorFitsSystemWindows(false)
        setContentView(root)
        web.loadUrl("https://$HOST/index.html")
    }

    inner class Bridge {
        @JavascriptInterface
        fun ask(id: Int, json: String) {
            pool.execute {
                val r = JSONObject()
                try {
                    val q = JSONObject(json); val a = q.getJSONArray("moves"); val lv = q.optInt("level", 2)
                    when (q.getString("game")) {
                        "chess" -> eng.chess(null, List(a.length()) { a.getString(it) }, lv).let { r.put("move", it.move).put("win", it.win) }
                        "go" -> { val n = q.getInt("n")
                            eng.go(n, plays(a, n), if (a.length() % 2 == 0) 'b' else 'w', lv).let {
                                r.put("move", Engines.index(it.move!!, n)).put("win", it.win).put("lead", it.lead)
                            } }
                        else -> { val n = q.getInt("n"); r.put("dead", JSONArray(eng.dead(n, plays(a, n)).map { Engines.index(it, n) })) }
                    }
                } catch (e: Throwable) { android.util.Log.e("boardgame", "engine", e); r.put("error", e.toString()) }
                runOnUiThread { web.evaluateJavascript("onNative($id,$r)", null) }
            }
        }
    }
    private fun plays(a: JSONArray, n: Int) = List(a.length()) { "play ${if (it % 2 == 0) 'b' else 'w'} ${Engines.vertex(a.getInt(it), n)}" }

    @Deprecated("") override fun onBackPressed() {
        web.evaluateJavascript("goBack()") { if (it == "\"exit\"") finish() }
    }
    override fun onDestroy() { eng.close(); pool.shutdown(); web.destroy(); super.onDestroy() }
    companion object { const val HOST = "game.local" }
}
