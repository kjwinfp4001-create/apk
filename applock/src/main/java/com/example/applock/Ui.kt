package com.example.applock

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.View
import android.widget.ImageView
import android.widget.TextView

/** 색 (디자인 캔버스와 같은 값) */
object C {
    val SCRIM = 0xFFADADAD.toInt()      // 흰 화면 + 32% 검정
    val DIALOG = 0xFFECE6F0.toInt()
    val ON = 0xFF1D1B20.toInt()
    val ON_VAR = 0xFF49454F.toInt()
    val DARK = 0xFF1C1B1F.toInt()
    val DARK_KEY = 0xFF2B2930.toInt()
    val DARK_TEXT = 0xFFE6E1E5.toInt()
    val DARK_SUB = 0xFFCAC4D0.toInt()
    val LILAC = 0xFFD0BCFF.toInt()
    val ERR = 0xFFF2B8B5.toInt()
    val PRIMARY = 0xFF6750A4.toInt()
    val SURFACE = 0xFFFEF7FF.toInt()
    val INFO_BG = 0xFFE8DEF8.toInt()
    val INFO_TEXT = 0xFF1D192B.toInt()
    val WARN_BG = 0xFFF9DEDC.toInt()
    val WARN_TEXT = 0xFF410E0B.toInt()
}

object Ui {
    fun dp(c: Context, v: Number): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()

    fun round(c: Context, color: Int, r: Number, strokeDp: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(c, r).toFloat()
        if (strokeDp > 0) setStroke(dp(c, strokeDp), strokeColor)
    }

    fun oval(c: Context, color: Int, strokeDp: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL; setColor(color)
        if (strokeDp > 0) setStroke(dp(c, strokeDp), strokeColor)
    }

    /** 누르면 물결 */
    fun ripple(content: Drawable?, mask: Drawable? = content, light: Boolean = false): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(if (light) 0x33FFFFFF else 0x1F000000), content,
            mask ?: GradientDrawable().apply { setColor(Color.WHITE) })

    fun text(c: Context, s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(c).apply {
        text = s; textSize = sp; setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun icon(c: Context, res: Int, tint: Int) = ImageView(c).apply {
        setImageResource(res); imageTintList = ColorStateList.valueOf(tint)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}
