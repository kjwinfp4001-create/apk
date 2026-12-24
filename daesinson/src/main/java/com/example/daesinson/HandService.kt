package com.example.daesinson

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Base64
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 화면 보기, 누르기, 손 띄우기 */
class HandService : AccessibilityService() {
    companion object {
        @Volatile var inst: HandService? = null
        fun enabled(c: Context) = (Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
            .split(':').any { it.startsWith(c.packageName + "/") }
    }

    private val h = Handler(Looper.getMainLooper())
    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private var view: HandView? = null
    private var lp: LayoutParams? = null

    override fun onServiceConnected() { inst = this }
    override fun onUnbind(i: Intent?): Boolean { drop(); inst = null; Core.lost(); return super.onUnbind(i) }
    override fun onDestroy() { drop(); inst = null; super.onDestroy() }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    /** 일하는 중에만 볼륨 아래 키 = 바로 멈춤 */
    override fun onKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN || !Core.busy()) return false
        if (e.action == KeyEvent.ACTION_DOWN) Core.stop()
        return true
    }

    // ---- 손 (메인 스레드) ----
    fun show() {
        if (view != null) return
        val v = HandView(this); val b = wm.currentWindowMetrics.bounds
        v.hx = b.width() * .5f; v.hy = b.height() * .45f
        val p = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
        p.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        p.setFitInsetsTypes(0)
        try { wm.addView(v, p); view = v; lp = p; v.pop() } catch (e: Exception) {}
    }
    fun hide() { val v = view ?: return; v.gone { if (view === v) drop() } }
    private fun drop() { view?.let { try { wm.removeViewImmediate(it) } catch (e: Exception) {} }; view = null }
    fun ask(on: Boolean) { view?.ask = on }

    /** 5초 동안 시간이 멈춘 것처럼: 찍은 화면을 반전해 덮고 그동안 터치도 막음 */
    fun world(end: () -> Unit) {
        val v = view ?: return end()
        shoot { bmp ->
            if (view !== v) return@shoot end()
            touch(v, true)
            v.world(bmp) { touch(v, false); end() }
        }
    }
    private fun touch(v: HandView, block: Boolean) {
        val p = lp ?: return
        p.flags = if (block) p.flags and LayoutParams.FLAG_NOT_TOUCHABLE.inv() else p.flags or LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(v, p) } catch (e: Exception) {}
    }

    // ---- 화면 찍기 ----
    private fun shoot(tries: Int = 4, cb: (Bitmap?) -> Unit) {
        val v = view
        v?.hidden = true; v?.invalidate()
        h.postDelayed({
            val back = { v?.hidden = false; v?.invalidate(); Unit }
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(r: ScreenshotResult) {
                        back()
                        val b = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        r.hardwareBuffer.close(); cb(b)
                    }
                    override fun onFailure(code: Int) {
                        back()
                        if (code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && tries > 0) h.postDelayed({ shoot(tries - 1, cb) }, 500) else cb(null)
                    }
                })
            } catch (e: Exception) { back(); cb(null) }
        }, 70)
    }

    /** 작업 스레드용: 줄인 JPEG 사진 */
    fun capture(): String? {
        var bmp: Bitmap? = null
        val l = CountDownLatch(1)
        h.post { shoot { bmp = it; l.countDown() } }
        l.await(8, TimeUnit.SECONDS)
        val b = bmp ?: return null
        val s = 1280f / maxOf(b.width, b.height)
        val small = if (s < 1) Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true) else b
        return ByteArrayOutputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 75, it); Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) }
    }

    // ---- 화면 속 버튼 읽기 ----
    private fun nodes(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>(); val st = ArrayDeque<AccessibilityNodeInfo>()
        try { windows.forEach { w -> w.root?.let { if (it.packageName != packageName) st.add(it) } } } catch (e: Exception) {}
        if (st.isEmpty()) rootInActiveWindow?.let { st.add(it) }
        while (st.isNotEmpty() && out.size < 2500) { val n = st.removeLast(); out.add(n); for (i in 0 until n.childCount) n.getChild(i)?.let { st.add(it) } }
        return out
    }
    private fun text(n: AccessibilityNodeInfo) = listOfNotNull(n.text, n.contentDescription, n.hintText).joinToString(" ")

    /** 비밀번호·카드번호 칸이 보이는지 */
    fun secret() = nodes().any { it.isVisibleToUser && (it.isPassword || it.isEditable && Risk.secret(text(it))) }

    /** 그 자리에 있는 가장 작은 버튼의 이름 */
    fun labelAt(px: Float, py: Float): String {
        val r = Rect()
        val hit = nodes().filter { it.isVisibleToUser && !it.isEditable && run { it.getBoundsInScreen(r); r.contains(px.toInt(), py.toInt()) } }
        val area = { n: AccessibilityNodeInfo -> n.getBoundsInScreen(r); r.width().toLong() * r.height() }
        val btn = hit.filter { it.isClickable }.minByOrNull(area)
        val out = StringBuilder(hit.filter { text(it).isNotBlank() }.minByOrNull(area)?.let { text(it).take(60) } ?: "")
        if (btn != null) { out.append(' ').append(text(btn).take(60)); for (i in 0 until minOf(btn.childCount, 6)) btn.getChild(i)?.let { out.append(' ').append(text(it).take(40)) } }
        return out.toString().trim()
    }
    fun hasSend() = nodes().any { it.isVisibleToUser && it.isClickable && Risk.ask(text(it)) && text(it).length < 12 }

    // ---- 동작 (작업 스레드) ----
    fun px(x: Int, y: Int): Pair<Float, Float> { val b = wm.currentWindowMetrics.bounds; return (x / 1000f * (b.width() - 1)) to (y / 1000f * (b.height() - 1)) }
    fun point(x: Float, y: Float, ms: Long = 420) {
        val l = CountDownLatch(1)
        h.post { view?.move(x, y, ms) { l.countDown() } ?: l.countDown() }
        l.await(3, TimeUnit.SECONDS)
    }

    private fun gesture(p: Path, ms: Long): Boolean {
        val l = CountDownLatch(1); var ok = false
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build()
        h.post {
            val sent = dispatchGesture(g, object : GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) { ok = true; l.countDown() }
                override fun onCancelled(d: GestureDescription?) { l.countDown() }
            }, null)
            if (!sent) l.countDown()
        }
        l.await(ms + 3000, TimeUnit.MILLISECONDS); return ok
    }

    fun act(a: Act): String = when (a.action) {
        "tap", "long" -> { val (x, y) = px(a.x, a.y); h.post { view?.tap() }; if (gesture(Path().apply { moveTo(x, y) }, if (a.action == "tap") 60 else 800)) "됨" else "안 눌림" }
        "swipe" -> {
            val (x, y) = px(a.x, a.y); val (x2, y2) = px(a.x2, a.y2)
            h.post { view?.move(x2, y2, 380) {} }
            if (gesture(Path().apply { moveTo(x, y); lineTo(x2, y2) }, 380)) "됨" else "안 밀림"
        }
        "type" -> type(a)
        "open" -> open(a.text)
        "back" -> { performGlobalAction(GLOBAL_ACTION_BACK); "됨" }
        "home" -> { performGlobalAction(GLOBAL_ACTION_HOME); "됨" }
        "wait" -> { Thread.sleep(1200); "기다림" }
        else -> "모르는 동작"
    }

    private fun type(a: Act): String {
        val e = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable } ?: nodes().firstOrNull { it.isEditable && it.isVisibleToUser } ?: return "입력칸이 없음"
        if (e.isPassword) return "비밀번호 칸이라 안 씀"
        val ok = e.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, a.text) })
        if (!ok) return "글이 안 써짐"
        if (a.enter) { Thread.sleep(300); e.refresh(); e.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) }
        return "됨"
    }

    private fun open(name: String): String {
        val n = name.replace(" ", "").lowercase(); if (n.isEmpty()) return "앱 이름이 없음"
        val all = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it to it.loadLabel(packageManager).toString().replace(" ", "").lowercase() }
        val r = (all.firstOrNull { it.second == n } ?: all.filter { it.second.contains(n) }.minByOrNull { it.second.length }
            ?: all.filter { it.second.length > 1 && n.contains(it.second) }.maxByOrNull { it.second.length })?.first ?: return "그런 앱이 없음"
        return try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(r.activityInfo.packageName, r.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)); Thread.sleep(700); "됨"
        } catch (e: Exception) { "안 열림" }
    }
}
