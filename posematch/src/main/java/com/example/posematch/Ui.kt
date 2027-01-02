package com.example.posematch

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

object C {
    val bg = Color.parseColor("#FAF9F5"); val ink = Color.parseColor("#1F1E1B"); val sub = Color.parseColor("#625F57")
    val line = Color.parseColor("#DDD9CC"); val soft = Color.parseColor("#F3F0E7"); val rail = Color.parseColor("#E9E5D9")
    val clay = Color.parseColor("#D97757"); val btn = Color.parseColor("#B5532F"); val clayInk = Color.parseColor("#A8492A")
    val grey = Color.parseColor("#A39E90"); val dark = Color.parseColor("#2C2A26"); val on = Color.parseColor("#C4623F")
}

val Context.den get() = resources.displayMetrics.density
fun View.dp(v: Number) = (v.toFloat() * context.den + .5f).toInt()
val View.MATCH get() = ViewGroup.LayoutParams.MATCH_PARENT
val View.WRAP get() = ViewGroup.LayoutParams.WRAP_CONTENT

fun View.box(color: Int, radius: Number, border: Int = 0, press: Boolean = false) {
    fun g(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(radius).toFloat(); if (border != 0) setStroke(max(1, dp(1)), border) }
    background = if (press) RippleDrawable(ColorStateList.valueOf(0x1A000000), g(color), g(Color.WHITE)) else g(color)
}
fun View.round(radius: Number) {
    outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(radius).toFloat()) } }
    clipToOutline = true
}

fun Context.text(s: String, size: Number, color: Int = C.ink, bold: Boolean = false, serif: Boolean = false) = TextView(this).apply {
    text = s; textSize = size.toFloat(); setTextColor(color); includeFontPadding = false
    setLineSpacing(0f, 1.15f)
    typeface = when { serif -> resources.getFont(R.font.serif); bold -> Typeface.create("sans-serif-medium", Typeface.BOLD); else -> Typeface.create("sans-serif", Typeface.NORMAL) }
}
fun Context.icon(res: Int, label: String, tint: Int = C.ink, tap: () -> Unit) = ImageView(this).apply {
    setImageResource(res); setColorFilter(tint); scaleType = ImageView.ScaleType.CENTER; contentDescription = label
    background = RippleDrawable(ColorStateList.valueOf(0x1A000000), null, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
    setOnClickListener { tap() }
}
/** 가운데 글자 버튼 */
fun Context.button(s: String, main: Boolean, tap: () -> Unit) = text(s, if (main) 17 else 16, if (main) Color.WHITE else C.ink, main).apply {
    gravity = Gravity.CENTER; isClickable = true
    if (main) box(C.btn, 16, press = true) else box(Color.WHITE, 16, C.line, true)
    setOnClickListener { tap() }
}
fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
fun LinearLayout.put(v: View, w: Int, h: Int, weight: Float = 0f, top: Number = 0, left: Number = 0): View {
    addView(v, LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top); leftMargin = dp(left) }); return v
}
fun FrameLayout.put(v: View, w: Int, h: Int, g: Int = Gravity.NO_GRAVITY, m: Number = 0): View {
    addView(v, FrameLayout.LayoutParams(w, h, g).apply { setMargins(dp(m), dp(m), dp(m), dp(m)) }); return v
}

/** 시안에 있던 세 사람 그림 */
class Figures(c: Context) : View(c) {
    private val p = Paint(1).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = 18f }
    private val body = Path().apply { moveTo(78f, 80f); lineTo(122f, 80f); lineTo(114f, 146f); lineTo(86f, 146f); close() }
    private val legs = listOf(floatArrayOf(86f, 146f, 80f, 192f, 72f, 238f), floatArrayOf(114f, 146f, 120f, 192f, 128f, 238f))
    private val who = listOf(
        listOf(floatArrayOf(84f, 138f, 46f, 112f, 78f, 80f), floatArrayOf(116f, 138f, 154f, 112f, 122f, 80f)) + legs,
        listOf(floatArrayOf(50f, 16f, 54f, 52f, 78f, 80f), floatArrayOf(150f, 16f, 146f, 52f, 122f, 80f)) + legs,
        listOf(floatArrayOf(30f, 44f, 50f, 72f, 78f, 80f), floatArrayOf(170f, 44f, 150f, 72f, 122f, 80f), floatArrayOf(86f, 146f, 86f, 192f, 86f, 240f), floatArrayOf(114f, 146f, 152f, 172f, 108f, 192f)))
    override fun onDraw(g: Canvas) {
        val k = min(width / 580f, height / 256f); g.translate((width - 580 * k) / 2, (height - 256 * k) / 2); g.scale(k, k)
        who.forEachIndexed { i, l ->
            p.color = if (i == 1) C.clay else Color.parseColor("#B9B3A4")
            g.save(); g.translate(190f * i, 0f)
            p.style = Paint.Style.FILL; g.drawCircle(100f, 40f, 19f, p); p.style = Paint.Style.FILL_AND_STROKE; g.drawPath(body, p); p.style = Paint.Style.STROKE
            for (a in l) { g.drawLine(a[0], a[1], a[2], a[3], p); g.drawLine(a[2], a[3], a[4], a[5], p) }
            g.restore()
        }
    }
}

/** 일치율 막대. mark = 기준 눈금(없으면 음수) */
class Bar(c: Context) : View(c) {
    private val p = Paint(1)
    var value = 0f; set(v) { field = v; invalidate() }
    var mark = -1f; set(v) { field = v; invalidate() }
    var color = C.grey; set(v) { field = v; invalidate() }
    override fun onDraw(g: Canvas) {
        val h = dp(8).toFloat(); val y = (height - h) / 2; val r = h / 2
        p.color = C.rail; g.drawRoundRect(0f, y, width.toFloat(), y + h, r, r, p)
        if (value > 0) { p.color = color; g.drawRoundRect(0f, y, max(h, width * min(1f, value)), y + h, r, r, p) }
        if (mark >= 0) { p.color = C.ink; val x = width * mark; g.drawRect(x - dp(1), y - dp(4), x + dp(1), y + h + dp(4), p) }
    }
}

/** 남은 초를 보여 주는 동그라미 */
class Ring(c: Context) : View(c) {
    private val p = Paint(1)
    private val t = Paint(1).apply { textAlign = Paint.Align.CENTER; typeface = c.resources.getFont(R.font.serif); color = C.ink }
    var progress = 0f; set(v) { field = v; invalidate() }
    var label = ""; set(v) { field = v; invalidate() }
    private val r = RectF()
    override fun onDraw(g: Canvas) {
        val c = width / 2f; val s = width / 76f
        p.style = Paint.Style.FILL; p.color = C.bg; g.drawCircle(c, c, c, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 5 * s; p.strokeCap = Paint.Cap.ROUND
        p.color = C.rail; g.drawCircle(c, c, 32 * s, p)
        p.color = C.clay; r.set(c - 32 * s, c - 32 * s, c + 32 * s, c + 32 * s); g.drawArc(r, -90f, 360 * progress, false, p)
        t.textSize = 32 * s; g.drawText(label, c, c - (t.ascent() + t.descent()) / 2, t)
    }
}

/** 카메라 위에 관절을 잇는 선 */
class Skeleton(c: Context) : View(c) {
    private val p = Paint(1).apply { strokeCap = Paint.Cap.ROUND }
    private var pose: Pose? = null; private var iw = 3; private var ih = 4; private var mirror = false; private var hot = false
    var fit = false // 사진 전체가 보이게 맞춘 화면 위에 그릴 때
    fun show(q: Pose?, w: Int, h: Int, m: Boolean, on: Boolean) { pose = q; iw = w; ih = h; mirror = m; hot = on; invalidate() }
    override fun onDraw(g: Canvas) {
        val q = pose ?: return
        val kx = width / iw.toFloat(); val ky = height / ih.toFloat(); val k = if (fit) min(kx, ky) else max(kx, ky); val ox = (width - iw * k) / 2; val oy = (height - ih * k) / 2
        fun x(i: Int) = (if (mirror) 1 - q.p[i * 2] else q.p[i * 2]) * iw * k + ox
        fun y(i: Int) = q.p[i * 2 + 1] * ih * k + oy
        p.color = if (hot) Color.parseColor("#E8845F") else Color.parseColor("#F0A98C"); p.strokeWidth = dp(if (hot) 6 else 4).toFloat()
        for (i in BONES.indices step 2) if (q.seen(BONES[i]) && q.seen(BONES[i + 1])) g.drawLine(x(BONES[i]), y(BONES[i]), x(BONES[i + 1]), y(BONES[i + 1]), p)
        p.color = C.bg
        for (i in DOTS) if (q.seen(i)) g.drawCircle(x(i), y(i), dp(5).toFloat(), p)
    }
    companion object {
        val BONES = intArrayOf(11, 12, 11, 13, 13, 15, 12, 14, 14, 16, 11, 23, 12, 24, 23, 24, 23, 25, 25, 27, 24, 26, 26, 28)
        val DOTS = intArrayOf(0, 11, 12, 13, 14, 15, 16, 23, 24, 25, 26, 27, 28)
    }
}

/** 켜고 끄는 스위치 */
@SuppressLint("ViewConstructor")
class Toggle(c: Context, label: String, var on: Boolean, val change: (Boolean) -> Unit) : View(c) {
    private val p = Paint(1)
    init {
        contentDescription = label; isClickable = true
        setOnClickListener { on = !on; change(on); invalidate() }
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(h: View, i: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(h, i); i.className = "android.widget.Switch"; i.isCheckable = true; i.isChecked = on
            }
        }
    }
    override fun onDraw(g: Canvas) {
        val w = dp(52).toFloat(); val h = dp(32).toFloat(); val x = width - w; val y = (height - h) / 2
        p.color = if (on) C.on else Color.parseColor("#8F8A7D"); g.drawRoundRect(x, y, x + w, y + h, h / 2, h / 2, p)
        p.color = Color.WHITE; g.drawCircle(if (on) x + w - h / 2 else x + h / 2, y + h / 2, dp(12).toFloat(), p)
    }
}
