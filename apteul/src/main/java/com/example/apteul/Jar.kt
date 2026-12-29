package com.example.apteul

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** 앱마다 따로 쓰는 쿠키 통 (한 앱을 지워도 다른 앱 로그인은 그대로). 모두 화면 스레드에서만 부름 */
object Jar {
    private val split by lazy { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE).also { Log.i("Apteul", "통 따로: $it") } }
    private var swept = false
    private fun pref(c: Context) = c.getSharedPreferences("jar", 0)
    private fun marks(c: Context): Set<String> = pref(c).getStringSet("wipe", null) ?: emptySet()

    /** WebView를 만들자마자 불러야 함 */
    fun attach(w: WebView, id: String) { if (split) WebViewCompat.setProfile(w, id) }
    fun cookies(id: String): CookieManager = if (split) ProfileStore.getInstance().getOrCreateProfile(id).cookieManager else CookieManager.getInstance()
    private fun storage(id: String): WebStorage = if (split) ProfileStore.getInstance().getOrCreateProfile(id).webStorage else WebStorage.getInstance()

    /** 다음에 앱틀이 켜질 때 통째로 지울 표시 (강제로 꺼져도 남지 않게) */
    fun mark(c: Context, id: String, on: Boolean) { pref(c).edit().putStringSet("wipe", if (on) marks(c) + id else marks(c) - id).commit() }
    fun wipe(id: String) { storage(id).deleteAllData(); cookies(id).let { k -> k.removeAllCookies { k.flush() } } }

    /** 앱틀이 새로 켜질 때 한 번: 표시된 통과 주인 없는 통 지우기 */
    fun sweep(c: Context) {
        if (swept) return
        swept = true
        if (!split) return
        val p = ProfileStore.getInstance()
        if (!pref(c).getBoolean("moved", false)) { CookieManager.getInstance().removeAllCookies(null); WebStorage.getInstance().deleteAllData(); pref(c).edit().putBoolean("moved", true).apply() }
        for (n in p.allProfileNames) if (n != "Default" && (n in marks(c) || Store.app(c, n) == null)) try { p.deleteProfile(n); mark(c, n, false) } catch (e: Exception) { Log.w("Apteul", "통 지우기", e) }
    }
}
