package com.example.mockloc

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import kotlin.math.hypot

const val INK = 0xFF17324D.toInt()
const val HOT = 0xFFCF3F05.toInt()
const val SKY = 0xFFE3F0F8.toInt()
const val PEACH = 0xFFFFE9DD.toInt()
const val GREY = 0xFFEDF1F4.toInt()
const val SUB = 0xFF4A6075.toInt()
const val WHITE = Color.WHITE
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Number) = (v.toFloat() * resources.displayMetrics.density + .5f).toInt()
fun Context.box(c: Int, r: Number) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
fun Context.press(c: Int, r: Number) = RippleDrawable(ColorStateList.valueOf(0x2217324D), box(c, r), box(WHITE, r))
fun Context.text(s: String, size: Number, c: Int = INK, bold: Boolean = false) = TextView(this).apply {
    text = s; textSize = size.toFloat(); setTextColor(c); includeFontPadding = false
    if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    fontFeatureSettings = "tnum"
}
fun Context.button(s: String, bg: Int, fg: Int, r: Number, size: Number, f: () -> Unit) = text(s, size, fg, true).apply {
    gravity = Gravity.CENTER; background = press(bg, r); isClickable = true; isFocusable = true; setOnClickListener { f() }
}
fun Context.icon(res: Int, name: String, bg: Int, r: Number, f: () -> Unit) = ImageButton(this).apply {
    setImageResource(res); background = press(bg, r); contentDescription = name; scaleType = ImageView.ScaleType.CENTER; setOnClickListener { f() }
}
fun Context.col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
fun LinearLayout.put(v: View, w: Int, h: Int, wt: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0): View {
    addView(v, LinearLayout.LayoutParams(w, h, wt).apply { setMargins(context.dp(l), context.dp(t), context.dp(r), context.dp(b)) }); return v
}
fun Context.buzz() {
    if (!Spot.vibrate) return
    @Suppress("DEPRECATION") (getSystemService(Context.VIBRATOR_SERVICE) as Vibrator).vibrate(VibrationEffect.createOneShot(12, 90))
}

/** 조이스틱 */
class StickView(c: Context) : View(c) {
    private val pt = Paint(Paint.ANTI_ALIAS_FLAG); private var x0 = 0f; private var y0 = 0f
    init { contentDescription = "조이스틱" }
    override fun onDraw(g: Canvas) {
        val r = width / 2f; val d = resources.displayMetrics.density
        pt.style = Paint.Style.FILL; pt.color = SKY; g.drawCircle(r, r, r - d, pt)
        pt.style = Paint.Style.STROKE; pt.color = 0xFFB5D3E6.toInt(); pt.strokeWidth = 2 * d; g.drawCircle(r, r, r - d, pt)
        pt.color = 0xFF38566E.toInt(); pt.strokeWidth = 3 * d; pt.strokeCap = Paint.Cap.ROUND
        for (i in 0..3) { g.save(); g.rotate(90f * i, r, r); g.drawLine(r - 8 * d, 20 * d, r, 12 * d, pt); g.drawLine(r, 12 * d, r + 8 * d, 20 * d, pt); g.restore() }
        val cx = r + x0 * reach(); val cy = r + y0 * reach(); val k = r * .43f
        pt.style = Paint.Style.FILL; pt.color = 0x33782805; g.drawCircle(cx, cy + 4 * d, k, pt)
        pt.color = 0xFFDD6233.toInt(); g.drawCircle(cx, cy, k, pt); pt.color = HOT; g.drawCircle(cx, cy + 1.5f * d, k - 1.5f * d, pt)
    }
    private fun reach() = width / 2f * .57f
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) { parent.requestDisallowInterceptTouchEvent(true); context.buzz() }
                var x = (e.x - width / 2f) / reach(); var y = (e.y - height / 2f) / reach()
                val l = hypot(x, y); if (l > 1) { x /= l; y /= l } else if (l < .08f) { x = 0f; y = 0f }
                x0 = x; y0 = y; Spot.stick(x, y)
            }
            else -> drop()
        }
        invalidate(); return true
    }
    private fun drop() { x0 = 0f; y0 = 0f; Spot.release() }
    override fun onDetachedFromWindow() { drop(); super.onDetachedFromWindow() }
}

/** 한 칸 이동 십자 버튼 */
class PadView(c: Context, size: Int) : FrameLayout(c) {
    private val mid = c.text("", 14, INK, true).apply { gravity = Gravity.CENTER }
    init {
        val s = c.dp(size); val g = c.dp(4)
        fun at(v: View, col: Int, row: Int) = addView(v, LayoutParams(s, s).apply { leftMargin = col * (s + g); topMargin = row * (s + g) })
        listOf(Triple("북쪽", 1 to 0, 0f), Triple("동쪽", 2 to 1, 90f), Triple("남쪽", 1 to 2, 180f), Triple("서쪽", 0 to 1, 270f)).forEach { (n, p, rot) ->
            at(c.icon(R.drawable.ic_up, n, GREY, 14) {
                val m = Spot.STEPS[Spot.step].second
                Spot.move(when (n) { "동쪽" -> m; "서쪽" -> -m; else -> 0.0 }, when (n) { "북쪽" -> m; "남쪽" -> -m; else -> 0.0 })
                Spot.save(); c.buzz()
            }.apply { rotation = rot }, p.first, p.second)
        }
        at(mid, 1, 1); refresh()
    }
    fun refresh() { val t = Spot.STEPS[Spot.step].first; if (mid.text != t) mid.text = t }
}

/** 켜고 끄는 스위치 */
class Toggle(c: Context) : View(c) {
    private val pt = Paint(Paint.ANTI_ALIAS_FLAG)
    var on = false; set(v) { field = v; stateText(); invalidate() }
    private fun stateText() { if (android.os.Build.VERSION.SDK_INT >= 30) stateDescription = if (on) "켜짐" else "꺼짐" }
    override fun onDraw(g: Canvas) {
        val d = resources.displayMetrics.density; val h = 32 * d; val t = (height - h) / 2
        pt.color = if (on) HOT else 0xFF7D93A6.toInt(); g.drawRoundRect(0f, t, width.toFloat(), t + h, h / 2, h / 2, pt)
        pt.color = WHITE; g.drawCircle(if (on) width - h / 2 else h / 2, height / 2f, 12 * d, pt)
    }
}

/** 사진을 아이콘처럼 둥근 네모로 */
class RoundPhoto(private val b: Bitmap) : android.graphics.drawable.Drawable() {
    private val pt = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    override fun draw(g: Canvas) {
        val r = RectF(bounds)
        pt.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setRectToRect(RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()), r, Matrix.ScaleToFit.FILL) }) }
        g.drawRoundRect(r, r.width() * .3f, r.width() * .3f, pt)
    }
    override fun getIntrinsicWidth() = b.width
    override fun getIntrinsicHeight() = b.height
    override fun setAlpha(a: Int) { pt.alpha = a }
    override fun setColorFilter(f: ColorFilter?) { pt.colorFilter = f }
    @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
