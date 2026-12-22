package com.example.voice

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** 클로드 앱 열기 → 새 채팅 → 입력칸에 쓰기 → 보내기 */
class ClaudeService : AccessibilityService() {
    companion object {
        @Volatile var instance: ClaudeService? = null
        const val PKG = "com.anthropic.claude"
        const val S_OPEN = 0
        const val S_NEW = 1
        const val S_TYPE = 2
        const val S_SEND = 3

        fun enabled(ctx: Context): Boolean {
            val on = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return on.contains(ctx.packageName + "/") && on.contains("ClaudeService")
        }
    }

    interface Progress {
        fun step(s: Int, ok: Boolean)
        fun done(ok: Boolean, msg: String)
    }

    private val h = Handler(Looper.getMainLooper())
    private var target = PKG

    private val NEW_RX = Regex("새\\s*(채팅|대화)|새로운\\s*(채팅|대화)|new\\s*(chat|conversation)|start\\s*new|new_chat|newchat|new_conversation", RegexOption.IGNORE_CASE)
    private val MENU_RX = Regex("메뉴|탐색\\s*창|사이드바|navigation|menu|drawer|sidebar", RegexOption.IGNORE_CASE)
    private val SEND_RX = Regex("보내기|전송|send|submit", RegexOption.IGNORE_CASE)

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun send(msg: String, newChat: Boolean, p: Progress) {
        h.removeCallbacksAndMessages(null)
        val launch = packageManager.getLaunchIntentForPackage(PKG) ?: findByLabel()
        if (launch == null) { p.step(S_OPEN, false); p.done(false, "클로드 앱을 못 찾았어."); return }
        target = launch.component?.packageName ?: launch.`package` ?: PKG
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { startActivity(launch) } catch (e: Exception) { p.step(S_OPEN, false); p.done(false, "클로드 앱을 못 열었어."); return }
        waitFor(10_000L, { root()?.packageName?.toString() == target }) { ok ->
            p.step(S_OPEN, ok)
            if (!ok) { p.done(false, "클로드 앱이 안 열렸어."); return@waitFor }
            h.postDelayed({
                if (newChat) newChat(p) { type(msg, p) } else type(msg, p)
            }, 1500)
        }
    }

    private fun findByLabel(): Intent? {
        val pm = packageManager
        val ri = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .firstOrNull { val l = it.loadLabel(pm).toString().lowercase(); l.contains("claude") || l.contains("클로드") } ?: return null
        return Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(ri.activityInfo.packageName, ri.activityInfo.name)
    }

    private fun root(): AccessibilityNodeInfo? {
        val r = rootInActiveWindow
        if (r?.packageName?.toString() == target) return r
        return try { windows.mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == target } } catch (e: Exception) { r }
    }

    private fun waitFor(timeout: Long, cond: () -> Boolean, cb: (Boolean) -> Unit) {
        val end = System.currentTimeMillis() + timeout
        val r = object : Runnable {
            override fun run() {
                if (cond()) cb(true)
                else if (System.currentTimeMillis() > end) cb(false)
                else h.postDelayed(this, 300)
            }
        }
        h.post(r)
    }

    private fun retryFind(times: Int, gap: Long, finder: () -> AccessibilityNodeInfo?, cb: (AccessibilityNodeInfo?) -> Unit) {
        val n = finder()
        if (n != null || times <= 1) cb(n)
        else h.postDelayed({ retryFind(times - 1, gap, finder, cb) }, gap)
    }

    private fun all(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val r = root() ?: return out
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(r)
        while (stack.isNotEmpty() && out.size < 3000) {
            val n = stack.removeLast()
            out.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return out
    }

    private fun label(n: AccessibilityNodeInfo): String =
        listOfNotNull(n.contentDescription?.toString(), n.text?.toString(), n.viewIdResourceName?.substringAfterLast('/')).joinToString(" ")

    private fun find(rx: Regex): AccessibilityNodeInfo? =
        all().firstOrNull { it.isVisibleToUser && !it.isEditable && rx.containsMatchIn(label(it)) }

    private fun clickNode(n: AccessibilityNodeInfo): Boolean {
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isClickable) c = c.parent
        if (c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        return tap(n)
    }

    private fun tap(n: AccessibilityNodeInfo): Boolean {
        val b = Rect(); n.getBoundsInScreen(b)
        if (b.isEmpty) return false
        val path = Path().apply { moveTo(b.exactCenterX(), b.exactCenterY()) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build()
        return dispatchGesture(g, null, null)
    }

    private fun newChat(p: Progress, next: () -> Unit) {
        retryFind(6, 400, { find(NEW_RX) }) { node ->
            if (node != null && clickNode(node)) { p.step(S_NEW, true); h.postDelayed(next, 1300); return@retryFind }
            val menu = find(MENU_RX)
            if (menu != null && clickNode(menu)) {
                h.postDelayed({
                    retryFind(4, 400, { find(NEW_RX) }) { n2 ->
                        val ok = n2 != null && clickNode(n2)
                        p.step(S_NEW, ok)
                        h.postDelayed(next, if (ok) 1300 else 300)
                    }
                }, 800)
            } else { p.step(S_NEW, false); next() }
        }
    }

    private fun editable(): AccessibilityNodeInfo? =
        all().filter { it.isEditable && it.isVisibleToUser }.maxByOrNull { val b = Rect(); it.getBoundsInScreen(b); b.top }

    private fun type(msg: String, p: Progress) {
        retryFind(10, 400, { editable() }) { ed ->
            if (ed == null) { p.step(S_TYPE, false); p.done(false, "입력칸을 못 찾았어."); return@retryFind }
            ed.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            ed.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, msg) }
            val ok = ed.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            p.step(S_TYPE, ok)
            if (!ok) { p.done(false, "입력칸에 글을 못 썼어."); return@retryFind }
            h.postDelayed({ pressSend(p) }, 800)
        }
    }

    private fun sendButton(): AccessibilityNodeInfo? =
        all().filter { it.isVisibleToUser && !it.isEditable && it.isEnabled && SEND_RX.containsMatchIn(label(it)) }
            .minByOrNull { (it.contentDescription ?: it.text ?: "").length }

    private fun pressSend(p: Progress) {
        retryFind(6, 400, { sendButton() }) { b ->
            var ok = b != null && clickNode(b)
            if (!ok && Build.VERSION.SDK_INT >= 30) {
                ok = editable()?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true
            }
            p.step(S_SEND, ok)
            p.done(ok, if (ok) "보냈어." else "보내기 버튼을 못 찾았어. 직접 눌러 줘.")
        }
    }
}
