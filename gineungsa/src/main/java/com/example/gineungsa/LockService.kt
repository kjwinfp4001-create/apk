package com.example.gineungsa

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.telecom.TelecomManager
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import java.time.LocalDate

/** 잠긴 동안 전화, 큐넷, 시계 알람, 이 앱이 아니면 화면을 덮음 */
class LockService : AccessibilityService() {
    private val h = Handler(Looper.getMainLooper()); private var view: View? = null; private var shown: Lock? = null; private var fg = ""
    private var ok = emptySet<String>(); private var skip = emptySet<String>()
    private val tick = object : Runnable { override fun run() { check(); h.postDelayed(this, 5_000) } }

    override fun onServiceConnected() { me = this; learn(); h.removeCallbacks(tick); h.post(tick) }
    override fun onInterrupt() {}
    override fun onUnbind(i: Intent?): Boolean { gone(); return super.onUnbind(i) }
    override fun onDestroy() { gone(); super.onDestroy() }
    private fun gone() { if (me === this) me = null; h.removeCallbacksAndMessages(null); hide() }

    private fun learn() {
        val pm = packageManager
        fun who(i: Intent) = try { pm.queryIntentActivities(i, 0).map { it.activityInfo.packageName } } catch (_: Exception) { emptyList() }
        ok = (PHONE + who(Intent(Intent.ACTION_DIAL)) + who(Intent(AlarmClock.ACTION_SHOW_ALARMS)) + listOfNotNull(packageName, getSystemService(TelecomManager::class.java)?.defaultDialerPackage, Phone.qnet(this))).toSet()
        skip = setOf("android", "com.android.systemui") + (try { getSystemService(InputMethodManager::class.java).enabledInputMethodList.map { it.packageName } } catch (_: Exception) { emptyList() })
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        val p = e?.packageName?.toString() ?: return
        if (p in skip || (p == packageName && view != null && e.className?.contains("Activity") != true)) return
        fg = p; check()
    }

    fun check() {
        val l = Store(this).lock()
        try { rootInActiveWindow?.packageName?.toString()?.let { if (it !in skip && !(it == packageName && view != null)) fg = it } } catch (_: Exception) {}
        if (l == null || fg in ok || RingService.on) return hide()
        if (fg.isEmpty()) return
        if (view != null && shown == l) return
        hide(); show(l)
    }

    fun show(l: Lock, preview: Boolean = false) {
        val k = Look(this); val s = Store(this); val study = l.kind == "study"
        val go = { j: String -> hide(); startActivity(Intent(this, MainActivity::class.java).putExtra("jump", j).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        val num = if (l.score % 1 == 0.0) l.score.toInt().toString() else l.score.toString()
        val v = mutableListOf<View>(k.text(if (study) (if (l.sql > 0) "공부 시간, SQL ${l.sql}일차" else "공부 시간") else "시험 ${l.days}일 전", 17, ROSE), k.text(if (study) "${l.left}개 남음" else "점수가 낮아서 잠김", 42, -1, 8))
        if (study) { v += k.marks(l.goal, l.goal - l.left, ROSE); v += k.text("다 하면 바로 풀린다.", 18, -1, 10) }
        else { v += k.text("${num}점", 84, -1, 22); v += k.gauge(l.score, l.need); v += k.text("${l.need}점부터 풀림", 20, GOLD, 12) }
        v += k.fill(); v += k.button(if (study) "이어서 하기" else "모의고사 보기", PINK, INK, h = 64) { if (preview) hide() else go(l.kind) }
        val help = s.helpLeft
        v += k.pair(
            k.button("전화", INK, -1, -1) { if (preview) hide() else { try { startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {} } },
            k.button(if (help || preview) "긴급 해제" else "오늘은 다 씀", INK, if (help || preview) -1 else 0xFF8A7A82.toInt(), 0xFF8A7A82.toInt()) { if (preview) hide() else if (help) { s.help(); hide() } },
        )
        if (study && (l.put || preview)) v += k.button("내일로 미루기", INK, -1, -1, h = 56) { if (preview) hide() else go("put") }
        v += k.text(if (preview) "미리 보기, 아무 버튼이나 누르면 닫힘" else if (help) "긴급 해제는 오늘 1번 남음, 10분 동안" else "긴급 해제는 내일 다시 생김", 15, 0xFFD5C8CE.toInt(), 14).apply { gravity = android.view.Gravity.CENTER }
        val p = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.OPAQUE)
        if (Build.VERSION.SDK_INT >= 28) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        if (Build.VERSION.SDK_INT >= 30) p.setFitInsetsTypes(0)
        val root = k.page(INK, *v.toTypedArray()); p.title = "기능사 잠금"
        try { getSystemService(WindowManager::class.java).addView(root, p); view = root; shown = if (preview) null else l } catch (_: Exception) {}
    }
    private fun hide() { val v = view ?: return; view = null; shown = null; try { getSystemService(WindowManager::class.java).removeView(v) } catch (_: Exception) {} }

    companion object {
        @Volatile var me: LockService? = null
        fun poke() { me?.let { s -> s.h.post { s.check() } } }
        private val PHONE = setOf("com.android.server.telecom", "com.android.phone", "com.android.dialer", "com.google.android.dialer", "com.samsung.android.dialer", "com.samsung.android.incallui",
            "com.samsung.android.app.contacts", "com.android.contacts", "com.android.emergency", "com.sec.android.app.safetyassurance", "com.sec.android.app.clockpackage", "com.google.android.deskclock", "com.android.deskclock")
        fun preview(kind: String, c: android.content.Context): Boolean {
            val s = me ?: return false; val j = Store(c).state; val t = LocalDate.now(); val w = Rules.work(j, t)
            s.h.post { s.hide(); s.show(if (kind == "study") Lock("study", maxOf(1, w.left), w.goal, sql = Rules.sqlDay(j, t)) else Lock("score", 0, score = minOf(Rules.last(j) ?: 40.0, 48.0), need = 50, days = 17), true) }
            return true
        }
    }
}
