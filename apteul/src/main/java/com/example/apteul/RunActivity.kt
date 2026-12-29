package com.example.apteul

import android.app.Activity
import android.app.ActivityManager
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.*
import android.webkit.*
import android.widget.*
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** 잘라 만든 앱: 주소창·버튼 없이 사이트만 */
class RunActivity : Activity() {
    private lateinit var a: JSONObject
    private lateinit var root: FrameLayout
    private lateinit var web: WebView
    private lateinit var cover: LinearLayout
    private var on = false; private var loaded = false; private var bare = false; private var asking = false; private var counted = false
    private var busy = 0; private var failed = false
    private var pick: ValueCallback<Array<Uri>>? = null
    private var tint = Color.WHITE
    private var video: View? = null; private var videoEnd: WebChromeClient.CustomViewCallback? = null
    private val url get() = a.getString("url"); private val full get() = a.optBoolean("full", true); private val vpn get() = a.optBoolean("vpn") && !bare
    private val id get() = a.getString("id"); private val all get() = a.optString("wipe") == "all"
    private val ads get() = a.optBoolean("ads", true)
    @Volatile private var page = ""; private val gone = HashSet<String>()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Jar.sweep(this)
        a = intent.data?.lastPathSegment?.let { Store.app(this, it) } ?: run { a = JSONObject(); Toast.makeText(this, "삭제된 앱", Toast.LENGTH_SHORT).show(); finishAndRemoveTask(); return }
        @Suppress("DEPRECATION") setTaskDescription(ActivityManager.TaskDescription(a.getString("name"), Icons.home(a).let { Bitmap.createBitmap(it, 66, 66, 300, 300) }))
        root = FrameLayout(this); root.setBackgroundColor(Color.WHITE)
        web = WebView(this); Jar.attach(web, id); root.addView(web)
        cover = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(Icons.INK); isClickable = true; visibility = View.GONE }
        root.addView(cover); setContentView(root); bars(); site()
        if (all) { Jar.mark(this, id, true); if (b == null) { web.clearCache(true); Jar.wipe(id) } }
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun bars() {
        if (full && Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { v, i ->
                val t = WindowInsets.Type.displayCutout() or WindowInsets.Type.ime() or if (full) 0 else WindowInsets.Type.systemBars()
                if (video == null) i.getInsets(t).let { v.setPadding(it.left, it.top, it.right, it.bottom) } else v.setPadding(0, 0, 0, 0)
                i
            }
        } else if (!full) { window.statusBarColor = Icons.INK; window.navigationBarColor = Icons.INK }
        hide(full)
    }
    @Suppress("DEPRECATION") private fun hide(h: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) window.decorView.windowInsetsController?.let {
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (h) it.hide(WindowInsets.Type.systemBars()) else it.show(WindowInsets.Type.systemBars())
        } else window.decorView.systemUiVisibility = if (h) View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY else 0
    }
    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f && ::root.isInitialized) hide(full || video != null) }

    // ---- 켜고 끄기
    override fun onStart() {
        super.onStart(); if (!::web.isInitialized) return
        val new = Store.app(this, id) ?: run { finishAndRemoveTask(); return }
        val redo = new.getString("url") != url || new.optBoolean("ads", true) != ads
        a = new
        if (redo) { recreate(); return } // 앱틀에서 고친 게 바로 먹게
        Jar.mark(this, id, all); hide(full); root.requestApplyInsets()
        on = true
        if (vpn) { if (!counted) { counted = true; Vpn.users++ }; if (!asking) connect() }
        else { if (Vpn.users == 0 && Vpn.isUp() && Store.read(this).optBoolean("off", true)) Vpn.down(); open() }
    }
    override fun onStop() {
        super.onStop(); if (!::web.isInitialized) return
        on = false; web.onPause()
        if (counted) { counted = false; Vpn.users--; if (busy == 0) { web.settings.blockNetworkLoads = true; quiet() } }
    }
    private fun quiet() { if (Vpn.users == 0) Vpn.unbind(this); if (Vpn.users == 0 && Store.read(this).optBoolean("off", true)) Vpn.down() }
    private fun connect() {
        web.settings.blockNetworkLoads = true
        if (Vpn.other(this)) { open(); return }
        if (!Vpn.file(this).exists()) { fail("VPN 설정 파일 없음"); return }
        show("VPN 켜는 중", true)
        VpnService.prepare(this)?.let { asking = true; try { startActivityForResult(it, 2) } catch (e: Exception) { asking = false; fail("VPN을 켤 수 없음") }; return }
        Vpn.onDrop = { if (on && vpn) { web.settings.blockNetworkLoads = true; web.stopLoading(); fail("VPN이 끊김") } }
        Vpn.up(this, url) { if (!on || !vpn) return@up; if (it == null) open() else fail(it) }
    }
    private fun open() {
        if (!vpn) Vpn.unbind(this) else if (!Vpn.bind(this)) { fail("VPN이 끊김"); return }
        web.settings.blockNetworkLoads = false; web.onResume(); clear()
        if (!loaded) { loaded = true; web.loadUrl(url) } else if (failed) { failed = false; web.reload() }
    }
    private fun fail(t: String) = show(t, false, "다시" to { connect() }, "VPN 없이 열기" to {
        bare = true; if (counted) { counted = false; Vpn.users-- }; quiet(); open() })

    private fun show(t: String, wait: Boolean, vararg btn: Pair<String, () -> Unit>) {
        cover.removeAllViews(); cover.visibility = View.VISIBLE; edge(Icons.INK)
        val lp = { w: Int, h: Int, top: Int -> LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top) } }
        cover.addView(TextView(this).apply { text = t; textSize = 22f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER })
        if (wait) cover.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true; indeterminateTintList = android.content.res.ColorStateList.valueOf(YEL) }, lp(dp(200), dp(10), 18))
        btn.forEachIndexed { i, (n, f) -> cover.addView(TextView(this).apply {
            text = n; textSize = 18f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; isClickable = true; isFocusable = true
            setTextColor(if (i == 0) Icons.INK else Color.WHITE); setBackgroundColor(if (i == 0) YEL else 0xFF343840.toInt()); setOnClickListener { f() }
        }, lp(dp(240), dp(56), if (i == 0) 28 else 12)) }
    }

    // ---- 사이트
    private fun site() {
        web.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true; builtInZoomControls = true; displayZoomControls = false; allowFileAccess = false; allowContentAccess = false; mediaPlaybackRequiresUserGesture = true }
        Jar.cookies(id).setAcceptThirdPartyCookies(web, false) // 광고·추적 쿠키 막기
        val early = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT); val base = if (ads) assets.open("ads.css").bufferedReader().use { it.readText() } else ""
        if (ads) { thread { Ads.load(applicationContext) }; if (early) WebViewCompat.addDocumentStartJavaScript(web, css(base), setOf("*")) }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                if (r.isForMainFrame) { page = r.url.host?.lowercase() ?: ""; return null }
                if (!ads) return null
                Ads.load(applicationContext)
                val u = r.url; val h = u.host
                if (!Ads.blocked(h, (u.encodedPath ?: "/") + (u.encodedQuery?.let { "?$it" } ?: ""), page)) return null
                if (h != null && h.matches(Regex("[\\w.-]+")) && "text/html" in (r.requestHeaders["Accept"] ?: "")) v.post { if (gone.add(h)) v.evaluateJavascript(css("iframe[src*=\"//$h\"]{display:none!important}"), null) }
                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            }
            override fun onPageStarted(v: WebView, u: String, i: Bitmap?) { page = Uri.parse(u).host?.lowercase() ?: ""; gone.clear() }
            override fun onPageCommitVisible(v: WebView, u: String) { if (ads) { Ads.load(applicationContext); v.evaluateJavascript(css((if (early) "" else base) + "\n" + Ads.css(page)), null) } }
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url; if (u.scheme == "http" || u.scheme == "https") return ads && !r.hasGesture() && !r.isRedirect && Ads.blocked(u.host, u.encodedPath ?: "/", page) // 저절로 넘어가는 광고
                if (!r.hasGesture() && !r.isRedirect) return true
                try {
                    val i = Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME).apply { addCategory(Intent.CATEGORY_BROWSABLE); component = null; selector = null; flags = Intent.FLAG_ACTIVITY_NEW_TASK }
                    try { startActivity(i) } catch (e: Exception) { i.getStringExtra("browser_fallback_url")?.takeIf { it.startsWith("http") }?.let { v.loadUrl(it) } ?: say("열 앱이 없음") }
                } catch (e: Exception) { }
                return true
            }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (r.isForMainFrame && on && cover.visibility != View.VISIBLE) { failed = true; show("연결 안 됨", false, "다시" to { clear(); failed = false; web.reload() }) }
            }
            override fun onPageFinished(v: WebView, u: String) = v.evaluateJavascript(TINT) { paint(it) }
            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { recreate(); return true }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                pick?.onReceiveValue(null); pick = cb; busy++
                return try { startActivityForResult(p.createIntent(), 1); true } catch (e: Exception) { pick = null; busy--; false }
            }
            override fun onShowCustomView(v: View, cb: CustomViewCallback) { video = v; videoEnd = cb; v.setBackgroundColor(Color.BLACK); root.addView(v); root.setPadding(0, 0, 0, 0); hide(true) }
            override fun onHideCustomView() { root.removeView(video ?: return); video = null; videoEnd = null; hide(full); root.requestApplyInsets() }
            override fun onReceivedIcon(v: WebView, i: Bitmap) { // 자를 때 못 가져온 아이콘은 열면서 채움
                if (a.optString("icon") != "site" || a.optString("img").isNotEmpty() || Uri.parse(v.url ?: "").host != Uri.parse(url).host) return
                val d = Icons.data(Icons.square(i)); a.put("img", d)
                Store.edit(this@RunActivity, a.getString("id")) { it.put("img", d).put("sic", d) }?.let { getSystemService(ShortcutManager::class.java).updateShortcuts(listOf(shortcut(this@RunActivity, it))) }
            }
        }
        web.setDownloadListener { u, ua, cd, mime, _ -> download(u, ua, cd, mime) }
    }
    private fun paint(rgb: String?) {
        val m = Regex("(\\d+), (\\d+), (\\d+)(?:, ([\\d.]+))?").find(rgb ?: "")?.groupValues ?: return
        val c = if (m[4].isNotEmpty() && m[4].toFloat() < .5f) Color.WHITE else Color.rgb(m[1].toInt(), m[2].toInt(), m[3].toInt())
        tint = c; if (cover.visibility != View.VISIBLE) edge(c)
    }
    private fun clear() { cover.visibility = View.GONE; edge(tint) }
    /** 화면 맨 위아래 빈 자리 색 */
    private fun edge(c: Int) {
        root.setBackgroundColor(c)
        if (Build.VERSION.SDK_INT >= 30) { val l = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS; window.decorView.windowInsetsController?.setSystemBarsAppearance(if (Color.luminance(c) > .5f) l else 0, l) }
    }
    private fun say(t: String) = runOnUiThread { Toast.makeText(this, t, Toast.LENGTH_SHORT).show() }

    /** 앱틀이 직접 받아야 VPN을 탐 */
    private fun download(u: String, ua: String, cd: String?, mime: String?) {
        if (!u.startsWith("http")) { say("이 파일은 못 받음"); return }
        val name = URLUtil.guessFileName(u, cd, mime); val ck = Jar.cookies(id).getCookie(u); val ref = web.url; busy++; say("받는 중: $name")
        thread {
            try {
                val c = URL(u).openConnection() as HttpURLConnection
                c.setRequestProperty("User-Agent", ua); ck?.let { c.setRequestProperty("Cookie", it) }; ref?.let { c.setRequestProperty("Referer", it) }
                if (c.responseCode != 200) throw Exception("${c.responseCode}")
                c.inputStream.use { s ->
                    if (Build.VERSION.SDK_INT >= 29) {
                        val k = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                        val f = contentResolver.insert(k, ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.IS_PENDING, 1); mime?.let { put(MediaStore.Downloads.MIME_TYPE, it) } })!!
                        try { contentResolver.openOutputStream(f)!!.use { s.copyTo(it) } } catch (e: Exception) { contentResolver.delete(f, null, null); throw e }
                        contentResolver.update(f, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                    } else File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), name).outputStream().use { s.copyTo(it) }
                }
                say("다운로드 폴더에 저장됨")
            } catch (e: Exception) { say("못 받음") }
            runOnUiThread { busy--; if (!on && busy == 0 && vpn) { if (!isDestroyed) web.settings.blockNetworkLoads = true; quiet() } }
        }
    }

    override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        if (q == 1 && pick != null) { busy--; pick?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r, d)); pick = null }
        if (q == 2) { asking = false; if (r == RESULT_OK) connect() else fail("VPN 허용이 필요함") }
    }
    @Deprecated("") override fun onBackPressed() { if (video != null) videoEnd?.onCustomViewHidden() else if (cover.visibility != View.VISIBLE && web.canGoBack()) web.goBack() else finish() }
    override fun onDestroy() { if (::web.isInitialized) { if (isFinishing) { web.stopLoading(); web.clearCache(true) }; root.removeView(web); web.destroy(); if (isFinishing && all) Jar.wipe(id) }; super.onDestroy() }

    /** 사이트 보안 규칙에 안 걸리게 스타일 넣기 */
    private fun css(t: String) = "(function(t){try{var s=new CSSStyleSheet();s.replaceSync(t);document.adoptedStyleSheets=document.adoptedStyleSheets.concat(s)}catch(x){}})(${JSONObject.quote(t)})"

    companion object {
        private const val YEL = 0xFFFFC72C.toInt()
        private const val TINT = "(function(){try{var m=document.querySelector('meta[name=theme-color]'),e=document.createElement('i');e.style.color=m?m.content:getComputedStyle(document.body).backgroundColor;document.body.appendChild(e);var c=getComputedStyle(e).color;e.remove();return c}catch(x){return ''}})()"
    }
}
