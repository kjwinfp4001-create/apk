package com.example.apteul

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.WindowInsets
import android.webkit.*
import android.widget.FrameLayout
import android.widget.Toast
import org.json.JSONObject
import kotlin.concurrent.thread

fun runIntent(c: Context, id: String): Intent = Intent(Intent.ACTION_VIEW, Uri.parse("apteul://app/$id"), c, RunActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
fun shortcut(c: Context, a: JSONObject): ShortcutInfo = ShortcutInfo.Builder(c, a.getString("id"))
    .setShortLabel(a.getString("name")).setLongLabel(a.getString("name")).setIcon(Icons.adaptive(a)).setIntent(runIntent(c, a.getString("id"))).build()

/** 앱틀 화면 (자르는 곳). 화면은 assets/index.html, 폰 기능은 여기 */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private var pick: ValueCallback<Array<Uri>>? = null
    private var share: String? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Jar.sweep(this)
        share = link(intent)
        val root = FrameLayout(this); web = WebView(this); web.setBackgroundColor(0xFF0E6B53.toInt()); root.setBackgroundColor(0xFF0E6B53.toInt()); root.addView(web)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { v, i -> i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()).let { v.setPadding(it.left, it.top, it.right, it.bottom) }; i }
        }
        setContentView(root)
        web.overScrollMode = WebView.OVER_SCROLL_NEVER
        web.settings.apply { javaScriptEnabled = true; textZoom = 100 }
        web.webViewClient = object : WebViewClient() { override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                pick?.onReceiveValue(null); pick = cb
                return try { startActivityForResult(p.createIntent(), 1); true } catch (e: Exception) { pick = null; false }
            }
        }
        web.addJavascriptInterface(Bridge(), "B")
        web.loadUrl("file:///android_asset/index.html")
    }
    private fun link(i: Intent?) = if (i?.action == Intent.ACTION_SEND) Regex("https?://\\S+").find(i.getStringExtra(Intent.EXTRA_TEXT) ?: "")?.value else null
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); link(i)?.let { js("shared", it) } }
    private fun js(f: String, vararg a: Any?) = runOnUiThread { web.evaluateJavascript("$f(${a.joinToString(",") { if (it is String) JSONObject.quote(it) else "$it" }})", null) }
    private fun say(t: String) = runOnUiThread { Toast.makeText(this, t, Toast.LENGTH_SHORT).show() }

    @Deprecated("") override fun onBackPressed() = web.evaluateJavascript("back()") { if (it != "true") moveTaskToBack(true) }
    override fun onResume() { super.onResume(); web.evaluateJavascript("window.refresh&&refresh()", null) }
    override fun onDestroy() { web.destroy(); super.onDestroy() }

    override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        if (q == 1) { pick?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r, d)); pick = null }
        if (q == 2 && r == RESULT_OK) d?.data?.let { u ->
            try {
                val t = contentResolver.openInputStream(u)!!.use { String(it.readBytes().take(65536).toByteArray()) }
                Vpn.config(t); Vpn.file(this).writeText(t); Vpn.down()
                val n = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "설정 파일"
                getPreferences(0).edit().putString("conf", n).apply()
                js("conf", n)
                VpnService.prepare(this)?.let { startActivityForResult(it, 3) }
            } catch (e: Exception) { js("confBad") }
        }
    }

    inner class Bridge {
        private val sm get() = getSystemService(ShortcutManager::class.java)
        @JavascriptInterface fun load(): String = Store.read(this@MainActivity)
            .put("conf", if (Vpn.file(this@MainActivity).exists()) getPreferences(0).getString("conf", "설정 파일") else "")
            .put("up", Vpn.isUp()).put("share", share ?: "").toString().also { share = null }
        @JavascriptInterface fun save(json: String, id: String) {
            Store.write(this@MainActivity, JSONObject(json))
            Store.app(this@MainActivity, id)?.let { sm.updateShortcuts(listOf(shortcut(this@MainActivity, it))); if (it.optString("wipe") != "all") Jar.mark(this@MainActivity, id, false) }
        }
        @JavascriptInterface fun pin(id: String) {
            val a = Store.app(this@MainActivity, id) ?: return
            if (!sm.isRequestPinShortcutSupported) { say("이 홈 화면은 아이콘 추가가 안 됨"); return }
            runOnUiThread { try { sm.requestPinShortcut(shortcut(this@MainActivity, a), null) } catch (e: Exception) { say("홈 화면에 추가 못 함") } }
        }
        @JavascriptInterface fun remove(id: String) { sm.disableShortcuts(listOf(id), "삭제된 앱"); runOnUiThread { Jar.wipe(id) } }
        @JavascriptInterface fun open(id: String) = runOnUiThread { startActivity(runIntent(this@MainActivity, id)) }
        /** VPN 파일이 있으면 아이콘도 VPN으로만 가져옴 */
        @JavascriptInterface fun icon(url: String) = runOnUiThread {
            val c = this@MainActivity
            fun go(safe: Boolean, after: () -> Unit) { thread {
                val net = if (safe) Vpn.net(c) else null
                android.util.Log.i("Apteul", "아이콘 길: vpn=$safe $net 켜짐=${Vpn.isUp()}")
                if (safe && net == null) { js("got", url, "", "", true); runOnUiThread(after); return@thread }
                val (b, n) = try { Icons.fetch(c, url, net) } catch (e: Exception) { null to "" }
                js("got", url, b?.let { Icons.data(it) } ?: "", n, false); runOnUiThread(after)
            } }
            if (Vpn.other(c)) go(true) {}
            else if (!Vpn.file(c).exists()) go(false) {}
            else if (VpnService.prepare(c) != null) js("got", url, "", "", true)
            else {
                Vpn.users++
                val end = { Vpn.users--; if (Vpn.users == 0 && Store.read(c).optBoolean("off", true)) Vpn.down() }
                Vpn.up(c, url) { e -> if (e == null) go(true, end) else { end(); js("got", url, "", "", true) } }
            }
        }
        @JavascriptInterface fun pickConf() = runOnUiThread { try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 2) } catch (e: Exception) { say("파일 앱이 없음") } }
        @JavascriptInterface fun dropConf() { Vpn.down(); Vpn.file(this@MainActivity).delete() }
        @JavascriptInterface fun vpnOff() = Vpn.down()
        @JavascriptInterface fun proton() = runOnUiThread { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://account.protonvpn.com/downloads"))) } catch (e: Exception) { say("브라우저가 없음") } }
    }
}
