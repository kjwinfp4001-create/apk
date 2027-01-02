package com.example.ttalkkak

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

const val INK = 0xFF17303F.toInt()
const val ORANGE = 0xFFE85D0C.toInt()
const val RUST = 0xFFB8450A.toInt()
const val SKY = 0xFFCFE0EA.toInt()
const val PALE = 0xFFEEF4F7.toInt()
const val PEACH = 0xFFFFE3D1.toInt()
const val LINE = 0xFFDCE8EF.toInt()
const val SUB = 0xFF4C6776.toInt()
const val OFF = 0xFF7D94A1.toInt()
const val WHITE = Color.WHITE
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

private val fonts = HashMap<Int, Typeface>()
/** 1 보통, 2 조금 굵게, 3 굵게 */
fun Context.font(w: Int): Typeface = fonts.getOrPut(w) { resources.getFont(when (w) { 3 -> R.font.plex_bold; 2 -> R.font.plex_semibold; else -> R.font.plex_regular }) }
fun Context.dp(v: Number) = (v.toFloat() * resources.displayMetrics.density + .5f).toInt()
fun Context.box(c: Int, r: Number) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
fun Context.press(c: Int, r: Number) = RippleDrawable(ColorStateList.valueOf(0x2617303F), box(c, r), box(WHITE, r))
fun Context.text(s: String, size: Number, c: Int = INK, w: Int = 1) = TextView(this).apply {
    text = s; textSize = size.toFloat(); setTextColor(c); typeface = font(w); includeFontPadding = false; setLineSpacing(0f, 1.15f)
}
fun Context.button(s: String, bg: Int, fg: Int, r: Number, size: Number, f: () -> Unit): TextView = text(s, size, fg, 2).apply {
    gravity = Gravity.CENTER; background = press(bg, r); isClickable = true; isFocusable = true; setOnClickListener { f() }
    accessibilityDelegate = role(Button::class.java.name)
}
fun role(name: String) = object : View.AccessibilityDelegate() {
    override fun onInitializeAccessibilityNodeInfo(v: View, i: android.view.accessibility.AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(v, i); i.className = name }
}
fun Context.col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
fun LinearLayout.put(v: View, w: Int, h: Int, wt: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0): View {
    addView(v, LinearLayout.LayoutParams(w, h, wt).apply { setMargins(context.dp(l), context.dp(t), context.dp(r), context.dp(b)) }); return v
}
fun TextView.oneLine() = apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }

/** 켜고 끄는 스위치 그림. 누르기는 부모 줄이 받음 */
class Knob(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var on = false; set(v) { field = v; invalidate() }
    override fun onDraw(g: Canvas) {
        val h = height.toFloat(); val w = width.toFloat(); val k = h / 2
        p.color = if (on) INK else OFF; g.drawRoundRect(0f, 0f, w, h, k, k, p)
        p.color = WHITE; g.drawCircle(if (on) w - k else k, k, h * .375f, p)
    }
}
fun View.asSwitch(name: String, on: Boolean) {
    contentDescription = name; accessibilityDelegate = role(Switch::class.java.name)
    if (Build.VERSION.SDK_INT >= 30) stateDescription = if (on) "켜짐" else "꺼짐"
}

/** 누른 횟수만큼 점 */
class Dots(c: Context, private val n: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var color = ORANGE; set(v) { if (field != v) { field = v; invalidate() } }
    override fun onDraw(g: Canvas) { val s = context.dp(11).toFloat(); val gap = context.dp(5); p.color = color; for (i in 0 until n) g.drawCircle(s / 2 + i * (s + gap), height / 2f, s / 2, p) }
}

/** 고르는 동그라미 */
class Radio(c: Context, private val on: Boolean) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(g: Canvas) {
        val k = width / 2f; val w = context.dp(if (on) 7 else 2).toFloat()
        p.color = WHITE; p.style = Paint.Style.FILL; g.drawCircle(k, k, k, p)
        p.color = if (on) ORANGE else 0xFF6C8593.toInt(); p.style = Paint.Style.STROKE; p.strokeWidth = w; g.drawCircle(k, k, k - w / 2, p)
    }
}

/** 이어폰 그림. 누른 횟수만큼 둘레에 고리가 생김 (시안 A와 같은 좌표 316×290) */
class BudView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val body = Path().apply { moveTo(172f, 22f); cubicTo(236f, 18f, 284f, 64f, 284f, 128f); cubicTo(284f, 196f, 236f, 244f, 172f, 244f); cubicTo(128f, 244f, 92f, 222f, 80f, 184f); cubicTo(70f, 150f, 76f, 104f, 98f, 70f); cubicTo(114f, 44f, 140f, 24f, 172f, 22f); close() }
    private val shade = Path().apply { moveTo(80f, 184f); cubicTo(70f, 150f, 76f, 104f, 98f, 70f); cubicTo(86f, 128f, 104f, 196f, 172f, 244f); cubicTo(128f, 244f, 92f, 222f, 80f, 184f); close() }
    var rings = 0; set(v) { if (field != v) { field = v; invalidate() } }
    var on = true; set(v) { if (field != v) { field = v; invalidate() } }
    var down = false; set(v) { if (field != v) { field = v; invalidate() } }
    private fun fill(c: Int) { p.style = Paint.Style.FILL; p.color = c }
    override fun onDraw(g: Canvas) {
        val k = minOf(width / 316f, height / 290f); g.save(); g.translate((width - 316 * k) / 2, (height - 290 * k) / 2); g.scale(k, k)
        fill(0xFFB3CAD8.toInt()); g.drawOval(56f, 261f, 264f, 283f, p)
        g.save(); g.rotate(-38f, 84f, 196f)
        fill(0xFFA9BECC.toInt()); g.drawRoundRect(62f, 150f, 124f, 212f, 20f, 20f, p)
        fill(0xFF48626F.toInt()); g.drawOval(30f, 166f, 134f, 246f, p)
        fill(0xFF243B47.toInt()); g.drawOval(53f, 203f, 103f, 233f, p)
        g.restore()
        fill(WHITE); g.drawPath(body, p); fill(LINE); g.drawPath(shade, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 5f; p.color = ORANGE
        for (i in 1..rings) g.drawCircle(188f, 130f, 50f + 14 * i, p)
        fill(if (!on) 0xFFC3D2DB.toInt() else if (down) RUST else ORANGE); g.drawCircle(188f, 130f, 50f, p)
        fill(0x8C17303F.toInt()); g.drawCircle(188f, 130f, 5f, p)
        g.restore()
    }
}
