package com.example.applock

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView

/** 4자리 비번 키패드 화면 (어두운 화면) */
class PinPad(
    private val c: Context,
    title: String,
    sub: String,
    cancelText: String?,
    private val onDone: (String) -> Unit,
    private val onCancel: () -> Unit = {},
    private val inOverlay: Boolean = false,
) {
    private val h = Handler(Looper.getMainLooper())
    private var entered = ""
    private var busy = false
    private var wrong = false
    private val dots = ArrayList<View>()
    private val msg: TextView
    val view: LinearLayout

    private fun dp(v: Number) = Ui.dp(c, v)

    init {
        view = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(C.DARK)
            isClickable = true
        }
        // 상태 바·내비게이션 바에 안 가리게 (가장자리까지 그리는 화면)
        val navRes = sysDimen("navigation_bar_height")
        view.setPadding(0, BASE_TOP + sysDimen("status_bar_height"), 0, BASE_BOTTOM + navRes)
        view.setOnApplyWindowInsetsListener { v, ins ->
            @Suppress("DEPRECATION")
            val bottom = if (inOverlay) maxOf(ins.systemWindowInsetBottom, navRes) else ins.systemWindowInsetBottom
            @Suppress("DEPRECATION")
            val top = ins.systemWindowInsetTop
            v.setPadding(0, BASE_TOP + top, 0, BASE_BOTTOM + bottom)
            ins
        }
        view.addView(Space(c), LinearLayout.LayoutParams(1, 0, 0.6f))
        view.addView(Ui.icon(c, R.drawable.ic_lock, C.LILAC), LinearLayout.LayoutParams(dp(32), dp(32)))
        view.addView(Ui.text(c, title, 22f, C.DARK_TEXT, true), lp(top = 16))
        view.addView(Ui.text(c, sub, 14f, C.DARK_SUB), lp(top = 8))

        val dotRow = LinearLayout(c).apply { gravity = Gravity.CENTER }
        repeat(4) { i ->
            val d = View(c)
            dots += d
            dotRow.addView(d, LinearLayout.LayoutParams(dp(14), dp(14)).apply { if (i > 0) leftMargin = dp(20) })
        }
        view.addView(dotRow, lp(top = 40))
        msg = Ui.text(c, "", 14f, C.ERR).apply { gravity = Gravity.CENTER }
        view.addView(msg, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(20)).apply { topMargin = dp(16) })

        view.addView(Space(c), LinearLayout.LayoutParams(1, 0, 1f))
        // 키패드는 가운데
        view.addView(keypad(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (cancelText != null) {
            val cancel = Ui.text(c, cancelText, 16f, C.LILAC, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(12), dp(24), dp(12))
                background = Ui.ripple(null, Ui.round(c, 0xFFFFFFFF.toInt(), 22), light = true)
                setOnClickListener { if (!busy) onCancel() }
            }
            view.addView(cancel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply { topMargin = dp(12) })
        }
        paint()
    }

    private val BASE_TOP get() = dp(24)
    private val BASE_BOTTOM get() = dp(28)

    private fun sysDimen(name: String): Int {
        val id = c.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) c.resources.getDimensionPixelSize(id) else 0
    }

    private fun lp(top: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        .apply { topMargin = dp(top) }

    private fun keypad(): LinearLayout {
        val size = dp(68)
        val grid = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("", "0", "<"))
        rows.forEachIndexed { r, row ->
            val line = LinearLayout(c)
            row.forEachIndexed { i, k ->
                val cell = FrameLayout(c)
                when (k) {
                    "" -> Unit
                    "<" -> {
                        val b = FrameLayout(c).apply {
                            background = Ui.ripple(null, Ui.oval(c, 0xFFFFFFFF.toInt()), light = true)
                            contentDescription = "지우기"
                            setOnClickListener { del() }
                        }
                        b.addView(Ui.icon(c, R.drawable.ic_backspace, C.DARK_TEXT),
                            FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
                        cell.addView(b, FrameLayout.LayoutParams(size, size))
                    }
                    else -> {
                        val b = Ui.text(c, k, 28f, C.DARK_TEXT).apply {
                            gravity = Gravity.CENTER
                            background = Ui.ripple(Ui.oval(c, C.DARK_KEY), light = true)
                            setOnClickListener { press(k) }
                        }
                        cell.addView(b, FrameLayout.LayoutParams(size, size))
                    }
                }
                line.addView(cell, LinearLayout.LayoutParams(size, size).apply { if (i > 0) leftMargin = dp(24) })
            }
            grid.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { if (r > 0) topMargin = dp(12) })
        }
        return grid
    }

    private fun paint() {
        val col = if (wrong) C.ERR else C.DARK_TEXT
        dots.forEachIndexed { i, d ->
            d.background = Ui.oval(c, if (i < entered.length) col else 0x00000000, 2, col)
        }
    }

    private fun press(d: String) {
        if (busy || entered.length >= 4) return
        entered += d
        paint()
        if (entered.length == 4) {
            busy = true
            val e = entered
            h.postDelayed({ onDone(e) }, 120)
        }
    }

    private fun del() {
        if (busy || entered.isEmpty()) return
        entered = entered.dropLast(1)
        paint()
    }

    /** 처음 상태로 */
    fun reset(message: String = "") {
        h.removeCallbacksAndMessages(null)
        entered = ""; busy = false; wrong = false
        msg.text = message
        paint()
    }

    /** 틀림 표시 → 잠깐 뒤 [then] */
    fun showWrong(text: String, then: () -> Unit) {
        busy = true; wrong = true
        msg.text = text
        paint()
        h.postDelayed({ then() }, 900)
    }
}
