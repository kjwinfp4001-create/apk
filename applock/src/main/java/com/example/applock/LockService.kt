package com.example.applock

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager

/**
 * 잠근 앱이 앞에 나오면 위장 화면/비번 창을 덮음.
 * 삭제 방지: 이 앱 삭제 창, 설정의 이 앱 정보·접근성 화면이 뜨면 비번 창을 덮음.
 */
class LockService : AccessibilityService() {
    private lateinit var store: Store
    private lateinit var wm: WindowManager
    private val h = Handler(Looper.getMainLooper())

    private var overlay: View? = null
    private var overlayFor: String? = null
    private var fg: String? = null          // 지금 앞에 있는 앱
    private var unlocked: String? = null    // 비번 풀어 둔 잠금 앱 (홈·화면 꺼짐 때 다시 잠김)
    private var protectOk: String? = null   // 비번 풀어 둔 설정/설치 관리자 (다른 앱으로 가면 다시 잠김)
    private var homes = emptySet<String>()
    private var imes = emptySet<String>()
    private var pending = false

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, i: Intent) {
            unlocked = null
            protectOk = null
            val p = fg ?: return
            if (overlay == null && store.hasPin && p in store.locked) showLock(p, false)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        store = Store(this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        homes = try {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                .map { it.activityInfo.packageName }.toSet()
        } catch (_: Exception) { emptySet() }
        imes = try {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).enabledInputMethodList
                .map { it.packageName }.toSet()
        } catch (_: Exception) { emptySet() }
        // 방금 설정에서 켰으니 이번 설정 화면은 그냥 통과
        protectOk = SETTINGS_TAG
        val f = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, f, Context.RECEIVER_EXPORTED)
        else registerReceiver(screenOff, f)
    }

    override fun onDestroy() {
        try { unregisterReceiver(screenOff) } catch (_: Exception) {}
        hide()
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        e ?: return
        if (!::store.isInitialized) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName || pkg in IGNORE || pkg in imes) return
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> onForeground(pkg)
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ->
                if (pkg == fg && overlay == null && guarded(pkg) && !protectPassed(pkg)) scheduleCheck()
        }
    }

    private fun onForeground(pkg: String) {
        if (pkg != fg) {
            fg = pkg
            if (pkg in homes) unlocked = null
            if (protectOk != null && !protectPassed(pkg)) protectOk = null
            if (overlay != null && overlayFor != pkg) hide()
        }
        if (!store.hasPin || overlay != null) return
        if (pkg in store.locked && unlocked != pkg) {
            showLock(pkg, false)
            return
        }
        if (guarded(pkg) && !protectPassed(pkg)) scheduleCheck()
    }

    private fun isSettings(pkg: String) = pkg in SETTINGS_PKGS
    private fun isInstaller(pkg: String) = pkg.contains("packageinstaller")
    private fun guarded(pkg: String) = store.protect && store.hasPin && (isSettings(pkg) || isInstaller(pkg))
    private fun protectPassed(pkg: String) =
        protectOk == pkg || (protectOk == SETTINGS_TAG && isSettings(pkg))

    private fun scheduleCheck() {
        if (pending) return
        pending = true
        h.postDelayed({
            pending = false
            val p = fg
            if (p != null && overlay == null && guarded(p) && !protectPassed(p) && dangerous(p)) showLock(p, true)
        }, 250)
    }

    /** 이 앱을 지우거나 끌 수 있는 화면인지 */
    private fun dangerous(pkg: String): Boolean {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return false
        val texts = ArrayList<String>()
        collect(root, texts, 0)
        val label = getString(R.string.app_name)
        val hasLabel = texts.any { it.contains(label) }
        if (isInstaller(pkg)) return hasLabel
        if (texts.any { it.contains(DESC_KEY) }) return true // 접근성 › 앱 잠금 화면
        return hasLabel && texts.any { it.trim() in DANGER }  // 앱 정보 화면
    }

    private fun collect(n: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (n == null || depth > 40 || out.size > 800) return
        n.text?.let { out += it.toString() }
        n.contentDescription?.let { out += it.toString() }
        for (i in 0 until n.childCount) collect(n.getChild(i), out, depth + 1)
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { "" }

    private fun showLock(target: String, protect: Boolean) {
        hide()
        val name = if (protect) getString(R.string.app_name) else appLabel(target)
        val sub = if (protect) "앱 잠금 보호" else if (name.isBlank()) "잠금 해제" else "$name 잠금 해제"
        val ls = LockScreen(
            this, name, store.disguise, sub, protect,
            check = { store.checkPin(it) },
            onUnlock = {
                if (protect) {
                    protectOk = if (isSettings(target)) SETTINGS_TAG else target
                } else {
                    unlocked = target
                }
                hide()
            },
            onLeave = {
                hide()
                performGlobalAction(GLOBAL_ACTION_HOME)
            },
            onCancel = {
                hide()
                performGlobalAction(GLOBAL_ACTION_BACK)
                h.postDelayed({ performGlobalAction(GLOBAL_ACTION_HOME) }, 200)
            },
            inOverlay = true,
        )
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE,
        )
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 30) lp.setFitInsetsTypes(0)
        try {
            wm.addView(ls.root, lp)
            overlay = ls.root
            overlayFor = target
        } catch (_: Exception) {}
    }

    private fun hide() {
        val v = overlay ?: return
        overlay = null
        overlayFor = null
        try { wm.removeView(v) } catch (_: Exception) {}
    }

    companion object {
        private const val SETTINGS_TAG = "#settings"
        private const val DESC_KEY = "위장 화면과 비밀번호 창"
        private val IGNORE = setOf("android", "com.android.systemui")
        private val SETTINGS_PKGS = setOf("com.android.settings", "com.samsung.accessibility", "com.samsung.android.settings")
        private val DANGER = setOf(
            "삭제", "제거", "설치 삭제", "앱 삭제", "강제 중지", "강제 종료", "사용 안 함", "사용 중지",
            "데이터 삭제", "저장공간 초기화", "Uninstall", "Force stop", "Disable", "Clear storage", "Clear data",
        )
    }
}
