package com.example.voice

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView

/** 색 (디자인 캔버스 HUD 원 시안과 같은 값) */
object C {
    val BG = 0xFF050B1A.toInt()
    val CYAN = 0xFF67E8F9.toInt()
    val CYAN_L = 0xFFA5F3FC.toInt()
    val SKY = 0xFF38BDF8.toInt()
    val YELLOW = 0xFFFACC15.toInt()
    val TEXT = 0xFFEAF4FF.toInt()
    val MUTE = 0xFF9FB4D4.toInt()
    val DIM = 0xFF3B6A85.toInt()
    val PANEL = 0xB8081830.toInt()
    val GLOBE = 0xFFBAE6FD.toInt()
    val RED = 0xFFFF7A90.toInt()

    fun a(color: Int, alpha: Float): Int = (color and 0x00FFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24)
}

object Ui {
    fun dp(c: Context, v: Number): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()

    fun round(c: Context, color: Int, r: Number, strokeDp: Float = 0f, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(c, r).toFloat()
        if (strokeDp > 0f) setStroke(dp(c, strokeDp).coerceAtLeast(1), strokeColor)
    }

    fun oval(c: Context, color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    fun ripple(content: Drawable, dark: Boolean = false): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(if (dark) 0x33000000 else 0x3367E8F9), content, null)

    fun text(c: Context, s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(c).apply {
        text = s; textSize = sp; setTextColor(color); setLineSpacing(0f, 1.15f)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /** HUD 버튼 (얇은 하늘색 테두리) */
    fun chip(c: Context, s: String) = TextView(c).apply {
        text = s; textSize = 15f; setTextColor(C.CYAN_L); gravity = Gravity.CENTER
        setPadding(dp(c, 14), 0, dp(c, 14), 0)
        background = ripple(round(c, C.a(C.CYAN, .06f), 4, 1f, C.a(C.CYAN, .5f)))
        isClickable = true; isFocusable = true
    }

    /** 꽉 찬 하늘색 버튼 */
    fun primary(c: Context, s: String) = TextView(c).apply {
        text = s; textSize = 16f; setTextColor(C.BG); gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(c, 20), 0, dp(c, 20), 0)
        background = ripple(round(c, C.CYAN, 4), dark = true)
        isClickable = true; isFocusable = true
    }
}

/** 모서리 꺾쇠가 있는 HUD 판 */
class Bracket(private val ctx: Context, private val fill: Int = C.PANEL, private val line: Int = C.CYAN) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(cv: Canvas) {
        val b = bounds
        p.style = Paint.Style.FILL; p.color = fill
        cv.drawRect(b, p)
        val len = Ui.dp(ctx, 12).toFloat()
        val w = Ui.dp(ctx, 2).toFloat()
        p.color = line
        val l = b.left.toFloat(); val t = b.top.toFloat(); val r = b.right.toFloat(); val bt = b.bottom.toFloat()
        cv.drawRect(l, t, l + len, t + w, p); cv.drawRect(l, t, l + w, t + len, p)
        cv.drawRect(r - len, t, r, t + w, p); cv.drawRect(r - w, t, r, t + len, p)
        cv.drawRect(l, bt - w, l + len, bt, p); cv.drawRect(l, bt - len, l + w, bt, p)
        cv.drawRect(r - len, bt - w, r, bt, p); cv.drawRect(r - w, bt - len, r, bt, p)
    }
    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

fun Int.isDark(): Boolean = Color.luminance(this) < 0.5f
