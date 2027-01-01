package com.example.gineungsa

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

const val INK = 0xFF17131A.toInt(); const val PINK = 0xFFFBDDE4.toInt(); const val ROSE = 0xFFF7B3C3.toInt(); const val GOLD = 0xFFFFD43B.toInt()

/** 알람과 잠금 화면에 쓰는 각진 부품 */
class Look(private val c: Context) {
    private val d = c.resources.displayMetrics.density
    private val face: Typeface = try { Typeface.createFromAsset(c.assets, "f7.ttf") } catch (_: Exception) { Typeface.DEFAULT_BOLD }
    fun px(v: Int) = (v * d).toInt()
    fun text(t: String, size: Int, color: Int, gap: Int = 0, keep: Boolean = false) = TextView(c).apply {
        text = if (keep) t.replace(Regex("(?<=[가-힣0-9])(?=[가-힣.,])"), "\u2060") else t; if (keep) contentDescription = t // 단어 중간에서 안 끊기게
        typeface = face; setTextColor(color); setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size * d); setLineSpacing(0f, 1.05f); includeFontPadding = false
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(gap) }
    }
    fun button(t: String, bg: Int, fg: Int, line: Int = bg, h: Int = 60, f: () -> Unit) = TextView(c).apply {
        text = t; typeface = face; setTextColor(fg); setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 19 * d); gravity = Gravity.CENTER; contentDescription = t; isClickable = true
        background = GradientDrawable().apply { setColor(bg); setStroke(px(2), line) }
        layoutParams = LinearLayout.LayoutParams(-1, px(h)).apply { topMargin = px(12) }; setOnClickListener { f() }
    }
    fun pair(a: View, b: View) = LinearLayout(c).apply {
        for ((i, v) in listOf(a, b).withIndex()) addView(v, LinearLayout.LayoutParams(0, px(56), 1f).apply { if (i == 1) leftMargin = px(12) })
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12) }
    }
    fun fill() = View(c).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1f) }
    fun page(bg: Int, vararg v: View): View {
        val l = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; v.forEach { addView(it) } }
        return ScrollView(c).apply {
            setBackgroundColor(bg); isFillViewport = true; addView(l)
            l.setPadding(px(24), px(56), px(24), px(40))
            setOnApplyWindowInsetsListener { _, i ->
                @Suppress("DEPRECATION") l.setPadding(px(24), i.systemWindowInsetTop + px(24), px(24), maxOf(i.systemWindowInsetBottom, px(16)) + px(20)); i
            }
        }
    }
    /** 답안지 칸 */
    fun marks(n: Int, on: Int, color: Int) = object : View(c) {
        val p = Paint().apply { this.color = color; strokeWidth = 2 * d }; val cols = if (n > 64) 15 else 8; val step = if (n > 64) 26 else 33 // 미룬 것까지 더해 많으면 작게
        override fun onDraw(k: Canvas) {
            val gap = px(if (n > 64) 4 else 7); val w = (width - (cols - 1) * gap) / cols.toFloat()
            for (i in 0 until n) {
                val x = (i % cols) * (w + gap); val y = (i / cols) * px(step).toFloat(); p.style = if (i < on) Paint.Style.FILL else Paint.Style.STROKE
                k.drawRect(x + d, y + d, x + w - d, y + px(step - 11), p)
            }
        }
    }.apply { layoutParams = LinearLayout.LayoutParams(-1, px(if (n > 64) (n + 14) / 15 * 26 else (n + 7) / 8 * 33)).apply { topMargin = px(24) }; contentDescription = "$n 개 중 $on 개 끝" }
    fun gauge(s: Double, need: Int) = object : View(c) {
        val p = Paint()
        override fun onDraw(k: Canvas) {
            p.color = 0xFF3A3239.toInt(); k.drawRect(0f, 8 * d, width.toFloat(), 42 * d, p); p.color = ROSE; k.drawRect(0f, 8 * d, (width * s / 100).toFloat(), 42 * d, p)
            p.color = GOLD; k.drawRect(width * need / 100f, 0f, width * need / 100f + 4 * d, 50 * d, p)
        }
    }.apply { layoutParams = LinearLayout.LayoutParams(-1, px(50)).apply { topMargin = px(20) } }
    fun bell(ink: Int, shade: Int) = object : View(c) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG); val a = Path(); val b = Path(); val t0 = System.currentTimeMillis()
        override fun onDraw(k: Canvas) {
            val u = minOf(width, height) / 220f; k.translate(width / 2f - 100 * u, height / 2f - 100 * u); k.scale(u, u)
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) { k.rotate((7 * Math.sin((System.currentTimeMillis() - t0) / 90.0)).toFloat(), 100f, 20f); postInvalidateOnAnimation() }
            p.color = shade; k.drawRect(80f, 158f, 120f, 176f, p)
            a.reset(); a.moveTo(100f, 22f); a.cubicTo(66f, 22f, 48f, 46f, 48f, 78f); a.cubicTo(48f, 122f, 38f, 136f, 26f, 148f); a.lineTo(174f, 148f); a.cubicTo(162f, 136f, 152f, 122f, 152f, 78f); a.cubicTo(152f, 46f, 134f, 22f, 100f, 22f)
            p.color = ink; k.drawPath(a, p)
            b.reset(); b.moveTo(100f, 22f); b.cubicTo(134f, 22f, 152f, 46f, 152f, 78f); b.cubicTo(152f, 122f, 162f, 136f, 174f, 148f); b.lineTo(128f, 148f); b.cubicTo(134f, 130f, 136f, 108f, 134f, 76f); b.cubicTo(133f, 50f, 122f, 30f, 100f, 22f)
            p.color = shade; k.drawPath(b, p); p.color = ink; k.drawRect(90f, 8f, 110f, 26f, p)
        }
    }.apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f); minimumHeight = px(180) }
}
