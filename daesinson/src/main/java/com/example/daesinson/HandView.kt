package com.example.daesinson

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/** 화면 위에 그리는 손, 물음표, 더 월드 */
class HandView(ctx: Context) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val hand: Bitmap = BitmapFactory.decodeResource(resources, R.drawable.hand)
    private val hw = 104 * dp
    private val tip = .067f // 사진에서 손가락 끝의 가로 위치
    var hx = 0f; var hy = 0f          // 손가락 끝 (화면 좌표)
    private var size = 0f             // 0 없음 → 1 다 나옴
    private var press = 0f
    private var ring = -1f
    var hidden = false                // 화면을 찍는 순간만 숨김
    var ask = false; set(v) { field = v; postInvalidateOnAnimation() }
    private var world: Bitmap? = null
    private var radius = 0f
    private var wave = -1f
    private val off = IntArray(2)

    private val pic = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    // 시안과 같은 반전 (밝기만 뒤집고 색조는 유지)
    private val inv = ColorMatrixColorFilter(ColorMatrix(FloatArray(20).also { a ->
        val m = floatArrayOf(-.574f, 1.43f, .144f, .426f, .43f, .144f, .426f, 1.43f, -.856f)
        for (r in 0..2) { for (c in 0..2) a[r * 5 + c] = -1.15f * m[r * 3 + c]; a[r * 5 + 4] = 274f }
        a[18] = 1f
    }))
    private val q = Path().apply { moveTo(10f, 20f); cubicTo(10f, 2f, 42f, 2f, 42f, 20f); cubicTo(42f, 33f, 26f, 31f, 26f, 45f); moveTo(26f, 54f); lineTo(26f, 61f) }

    private fun anim(from: Float, to: Float, ms: Long, end: (() -> Unit)? = null, f: (Float) -> Unit) = ValueAnimator.ofFloat(from, to).apply {
        duration = ms; interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener { f(it.animatedValue as Float); invalidate() }
        if (end != null) addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) = end() })
        start()
    }

    fun pop() { anim(0f, 1f, 350) { size = it }.interpolator = OvershootInterpolator() }
    fun gone(end: () -> Unit) { ask = false; anim(size, 0f, 220, end) { size = it } }
    fun move(x: Float, y: Float, ms: Long, end: () -> Unit) {
        val a = hx; val b = hy
        anim(0f, 1f, ms, end) { hx = a + (x - a) * it; hy = b + (y - b) * it }
    }
    fun tap() { anim(0f, 1f, 420, { ring = -1f; press = 0f; invalidate() }) { ring = it; press = sin(it * Math.PI).toFloat() } }

    /** 손끝에서 반전된 원이 퍼지고, 5초 뒤 다시 모임 */
    fun world(shot: Bitmap?, end: () -> Unit) {
        world = shot
        val far = listOf(0f to 0f, width.toFloat() to 0f, 0f to height.toFloat(), width.toFloat() to height.toFloat())
            .maxOf { hypot(it.first - lx(), it.second - ly()) } * 1.05f
        anim(0f, far, 850, { wave = -1f }) { radius = it; wave = it }
        postDelayed({ anim(far, 0f, 850, { world = null; radius = 0f; invalidate(); end() }) { radius = it } }, 4150)
    }

    private fun lx() = hx - off[0]
    private fun ly() = hy - off[1]

    override fun onDraw(c: Canvas) {
        getLocationOnScreen(off)
        if (hidden) return
        val x = lx(); val y = ly()
        if (radius > 0f) {
            c.save(); c.clipPath(Path().apply { addCircle(x, y, radius, Path.Direction.CW) })
            val w = world
            if (w != null) { pic.colorFilter = inv; c.drawBitmap(w, -off[0].toFloat(), -off[1].toFloat(), pic); pic.colorFilter = null }
            else c.drawColor(0xCC2A1240.toInt()) // 찍을 수 없게 막힌 화면
            c.restore()
            if (wave > 0f) for ((k, col) in listOf(0xFFFFFFFF, 0xFFA77FD0, 0xFFFFFFFF).withIndex()) {
                line.color = col.toInt(); line.strokeWidth = (9 - k * 2) * dp
                c.drawCircle(x, y, max(1f, wave - k * 14 * dp), line)
            }
        }
        if (size <= 0f) return
        if (ring >= 0f) { line.color = 0xE2B84A or (((1 - ring) * 255).toInt() shl 24); line.strokeWidth = 4 * dp; c.drawCircle(x, y, ring * 38 * dp, line) }
        val s = hw / hand.width * size * (1 - .14f * press)
        c.save(); c.translate(x, y); c.scale(s, s)
        if (radius > hw) pic.colorFilter = inv
        c.drawBitmap(hand, null, RectF(-tip * hand.width, 0f, (1 - tip) * hand.width, hand.height.toFloat()), pic)
        pic.colorFilter = null; c.restore()
        if (ask) {
            val up = (sin(SystemClock.uptimeMillis() / 220.0) * 5).toFloat()
            // 화면 맨 위에서는 물음표를 손 옆으로
            val m = Matrix().apply { setScale(dp, dp); postTranslate(x - 26 * dp, if (y > 90 * dp) y - (76 + up) * dp else y + (up + 6) * dp); if (y <= 90 * dp) postTranslate((if (x > width / 2) -64 else 74) * dp, 0f) }
            val p = Path(); q.transform(m, p)
            line.color = 0xFF15111C.toInt(); line.strokeWidth = 15 * dp; c.drawPath(p, line)
            line.color = 0xFFE2B84A.toInt(); line.strokeWidth = 8 * dp; c.drawPath(p, line)
            postInvalidateOnAnimation()
        }
    }
}
