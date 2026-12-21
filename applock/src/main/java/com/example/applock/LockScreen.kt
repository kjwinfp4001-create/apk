package com.example.applock

import android.content.Context
import android.os.SystemClock
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * 잠금 화면 한 벌.
 * 위장 켜짐: "○○ 앱이 계속 중지됨" 가짜 오류창 → 빈 곳 2초 안에 5번 탭 → 비번 창 → 틀리면 다시 오류창
 * 위장 꺼짐 / 보호 모드: 바로 비번 창
 */
class LockScreen(
    private val c: Context,
    private val appName: String,
    private val disguise: Boolean,
    sub: String,
    protect: Boolean,
    private val check: (String) -> Boolean,
    private val onUnlock: () -> Unit,
    private val onLeave: () -> Unit,
    onCancel: () -> Unit,
    inOverlay: Boolean = false,
) {
    val root = FrameLayout(c)
    private val taps = TapCounter(5, 2000)
    private val pad: PinPad = PinPad(c, "비밀번호 입력", sub, if (protect) "취소" else null, ::entered, onCancel, inOverlay)
    private val useDisguise = disguise && !protect

    private fun dp(v: Number) = Ui.dp(c, v)

    init {
        if (useDisguise) showError() else showPin()
    }

    private fun entered(p: String) {
        if (check(p)) onUnlock()
        else pad.showWrong("비밀번호가 틀렸어요") { if (useDisguise) showError() else pad.reset() }
    }

    private fun showPin() {
        pad.reset()
        root.removeAllViews()
        root.addView(pad.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        pad.view.requestApplyInsets()
    }

    private fun showError() {
        taps.reset()
        root.removeAllViews()
        val bg = FrameLayout(c).apply {
            setBackgroundColor(C.SCRIM)
            // 빈 곳 탭 (소리·물결 없이)
            isSoundEffectsEnabled = false
            setOnClickListener { if (taps.tap(SystemClock.uptimeMillis())) showPin() }
        }
        val dlg = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.round(c, C.DIALOG, 28)
            elevation = dp(6).toFloat()
            setPadding(0, dp(24), 0, dp(12))
            isClickable = true // 창 위 탭은 숫자 세지 않음
        }
        val title = if (appName.isBlank()) "앱이 계속 중지됨" else "$appName 앱이 계속 중지됨"
        dlg.addView(Ui.text(c, title, 22f, C.ON).apply {
            setLineSpacing(0f, 1.15f)
            setPadding(dp(24), 0, dp(24), dp(16))
        })
        dlg.addView(row(R.drawable.ic_info, "앱 정보"))
        dlg.addView(row(R.drawable.ic_close, "앱 닫기"))

        val w = minOf(dp(312), c.resources.displayMetrics.widthPixels - dp(48))
        bg.addView(dlg, FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.addView(bg, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun row(icon: Int, label: String) = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(24), 0, dp(24), 0)
        background = Ui.ripple(null, Ui.round(c, 0xFFFFFFFF.toInt(), 0))
        setOnClickListener { onLeave() }
        addView(Ui.icon(c, icon, C.ON_VAR), LinearLayout.LayoutParams(dp(24), dp(24)))
        addView(Ui.text(c, label, 16f, C.ON), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(16) })
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52))
    }
}
