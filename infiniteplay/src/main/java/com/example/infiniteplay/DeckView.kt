package com.example.infiniteplay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.min

/** 카세트와, 카세트에서 나온 테이프 고리(진행 바). 테이프를 끌면 그 위치로 간다. */
class DeckView(c: Context, private val label: Typeface) : View(c) {
    var title = ""; set(v) { if (field != v) { field = v; describe(); invalidate() } }
    var side = "A면"; set(v) { if (field != v) { field = v; invalidate() } }
    var laps = 0; set(v) { if (field != v) { field = v; describe(); invalidate() } }
    var spin = false; set(v) { if (field != v) { field = v; seen = 0; invalidate() } }
    var onSeek: ((Long) -> Unit)? = null
    var onName: (() -> Unit)? = null // 이름표를 누르면
    private var onLabel = false
    private var pos = 0L
    private var dur = 0L
    private var drag = -1f
    private var angle = 0f
    private var seen = 0L

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val foot = Path().apply { moveTo(74f, 194f); lineTo(86f, 170f); lineTo(226f, 170f); lineTo(238f, 194f); close() }
    private val tape = Path()
    private var k = 1f
    private var ox = 0f
    private var oy = 0f

    fun time(p: Long, d: Long) {
        if (p == pos && d == dur) return
        pos = p; dur = d
        invalidate()
    }

    private fun describe() { contentDescription = "$title, ${laps}바퀴" }

    override fun onSizeChanged(w: Int, h: Int, a: Int, b: Int) {
        k = min(w / W, h / H)
        ox = (w - W * k) / 2
        oy = (h - H * k) / 2
    }

    private fun tapeTo(f: Float): Path {
        var left = f.coerceIn(0f, 1f) * LEN
        tape.rewind()
        tape.moveTo(X0, Y0)
        tape.lineTo(X0, Y0 + min(left, DOWN)); left -= DOWN
        if (left > 0) { tape.lineTo(X0 + min(left, ACROSS), Y1); left -= ACROSS }
        if (left > 0) tape.lineTo(X1, Y1 - left)
        return tape
    }

    private fun point(f: Float): Pair<Float, Float> {
        val d = f.coerceIn(0f, 1f) * LEN
        return when {
            d < DOWN -> X0 to Y0 + d
            d < DOWN + ACROSS -> X0 + d - DOWN to Y1
            else -> X1 to Y1 - (d - DOWN - ACROSS)
        }
    }

    override fun onDraw(cv: Canvas) {
        cv.save()
        cv.translate(ox, oy)
        cv.scale(k, k)
        val f = if (drag >= 0) drag else if (dur > 0) pos.toFloat() / dur else 0f

        line.strokeCap = Paint.Cap.BUTT
        line.strokeJoin = Paint.Join.MITER
        line.strokeWidth = 10f
        line.color = Ui.DARK
        cv.drawPath(tapeTo(1f), line)
        line.color = Ui.AMBER
        cv.drawPath(tapeTo(f), line)
        val (hx, hy) = point(f)
        val hs = if (drag >= 0) 15f else 10f
        fill.color = Ui.CREAM
        cv.drawRect(hx - hs, hy - hs, hx + hs, hy + hs, fill)

        fill.color = Ui.AMBER
        cv.drawRect(0f, 0f, 312f, 194f, fill)
        fill.color = Ui.CREAM
        cv.drawRect(16f, 16f, 296f, 70f, fill)
        fill.color = Ui.DARK
        cv.drawRect(46f, 86f, 266f, 156f, fill)
        fill.color = 0xFFC98520.toInt()
        cv.drawPath(foot, fill)
        line.color = 0xFF7A5316.toInt()
        line.strokeWidth = 5f
        for (y in intArrayOf(108, 121, 134)) cv.drawLine(124f, y.toFloat(), 188f, y.toFloat(), line)
        reel(cv, 86f)
        reel(cv, 226f)

        text.color = Ui.DARK
        text.textAlign = Paint.Align.RIGHT
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = 16f
        cv.drawText(side, 284f, 49f, text)
        val room = 284f - text.measureText(side) - 12f - 30f
        text.textAlign = Paint.Align.LEFT
        text.typeface = label
        text.textSize = 27f
        cv.drawText(TextUtils.ellipsize(title, text, room, TextUtils.TruncateAt.MIDDLE).toString(), 30f, 52f, text)

        text.textAlign = Paint.Align.CENTER
        text.color = Ui.LIGHT
        text.textSize = 62f
        val lap = "${laps}바퀴"
        val w = text.measureText(lap)
        if (w > 230f) text.textSize = 62f * 230f / w
        cv.drawText(lap, 156f, 298f, text)
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = 17f
        text.color = if (drag >= 0) Ui.AMBER else Ui.MUTED
        cv.drawText("${clock(if (drag >= 0) (drag * dur).toLong() else pos)} / ${clock(dur)}", 156f, 332f, text)
        cv.restore()

        if (spin && isShown && ValueAnimator.areAnimatorsEnabled()) {
            val now = SystemClock.uptimeMillis()
            if (seen > 0) angle = (angle + (now - seen) * 0.09f) % 360f
            seen = now
            postInvalidateOnAnimation()
        }
    }

    private fun reel(cv: Canvas, x: Float) {
        fill.color = Ui.CREAM
        cv.drawCircle(x, 121f, 25f, fill)
        line.color = Ui.DARK
        line.strokeWidth = 6f
        cv.save()
        cv.rotate(angle, x, 121f)
        for (i in 0 until 3) {
            cv.drawLine(x, 105f, x, 137f, line)
            cv.rotate(60f, x, 121f)
        }
        cv.restore()
    }

    /** 손가락에서 가장 가까운 테이프 위치 (너무 멀면 -1) */
    private fun near(x: Float, y: Float, limit: Float): Float {
        val cy = y.coerceIn(Y0, Y1)
        val cx = x.coerceIn(X0, X1)
        val a = Triple(abs(x - X0) + abs(y - cy), cy - Y0, 0)
        val b = Triple(abs(y - Y1) + abs(x - cx), DOWN + cx - X0, 1)
        val c = Triple(abs(x - X1) + abs(y - cy), DOWN + ACROSS + Y1 - cy, 2)
        val m = listOf(b, a, c).minByOrNull { it.first }!!
        return if (m.first > limit) -1f else (m.second / LEN).coerceIn(0f, 1f)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = (e.x - ox) / k
        val y = (e.y - oy) / k
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onLabel = x in 0f..W && y in 0f..78f
                if (onLabel) return true
                if (dur <= 0 || y < Y0) return false
                drag = near(x, y, 30f)
                if (drag < 0) return false
            }
            MotionEvent.ACTION_MOVE -> if (drag >= 0) drag = near(x, y, 9999f)
            MotionEvent.ACTION_UP -> if (onLabel) {
                if (x in 0f..W && y in -10f..90f) onName?.invoke()
            } else if (drag >= 0) {
                pos = (drag * dur).toLong()
                onSeek?.invoke(pos)
                drag = -1f
            }
            MotionEvent.ACTION_CANCEL -> drag = -1f
        }
        invalidate()
        return true
    }

    private companion object {
        const val W = 312f
        const val H = 384f
        const val X0 = 22f
        const val X1 = 290f
        const val Y0 = 194f
        const val Y1 = 369f
        const val DOWN = Y1 - Y0
        const val ACROSS = X1 - X0
        const val LEN = DOWN * 2 + ACROSS
    }
}
