package com.example.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 가운데 HUD 원: 눈금 링, 끊어진 호, 노란 포인트, 점 지구본, 입자 */
class HudView(ctx: Context) : View(ctx) {
    var listening = false
        set(v) { field = v; invalidate() }
    /** 0..1 말소리 크기 */
    var level = 0f

    private val t0 = SystemClock.uptimeMillis()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val dash1 = DashPathEffect(floatArrayOf(40f, 6f, 4f, 6f), 0f)
    private val dash2 = DashPathEffect(floatArrayOf(150f, 48f, 70f, 40f, 220f, 60f, 120f, 83.7f), 0f)
    private val dots = DashPathEffect(floatArrayOf(2f, 5f), 0f)
    private val glow = RadialGradient(0f, 0f, 150f, intArrayOf(C.a(0xFF0E7490.toInt(), .35f), C.a(C.BG, 0f)), null, Shader.TileMode.CLAMP)
    private val core = RadialGradient(0f, 0f, 42f, intArrayOf(C.a(C.BG, .78f), C.a(C.BG, 0f)), null, Shader.TileMode.CLAMP)
    private val pa = FloatArray(150)
    private val pr = FloatArray(150)
    private val pb = BooleanArray(150)

    init {
        val r = java.util.Random(7)
        for (i in 0 until 150) {
            pa[i] = (r.nextDouble() * 2 * PI).toFloat()
            pr[i] = (140 + r.nextGaussian() * 7).toFloat()
            pb[i] = r.nextBoolean()
        }
        isClickable = true; isFocusable = true
        contentDescription = "말하기"
    }

    private fun stroke(w: Float, color: Int) {
        p.style = Paint.Style.STROKE; p.strokeWidth = w; p.color = color; p.pathEffect = null; p.shader = null
        p.strokeCap = Paint.Cap.BUTT
    }

    private fun arc(cv: Canvas, r: Float, start: Float, sweep: Float) {
        rect.set(-r, -r, r, r); cv.drawArc(rect, start, sweep, false, p)
    }

    override fun onDraw(cv: Canvas) {
        val t = (SystemClock.uptimeMillis() - t0) / 1000f
        val s = min(width, height) / 300f
        val sp = if (listening) 2.4f else 1f
        cv.save()
        cv.translate(width / 2f, height / 2f)
        cv.scale(s, s)

        // 배경 빛
        p.style = Paint.Style.FILL; p.shader = glow; cv.drawCircle(0f, 0f, 150f, p); p.shader = null

        // 반짝이는 입자
        cv.save(); cv.rotate(t * 360f / 70f * sp)
        p.style = Paint.Style.FILL
        for (i in 0 until 150) {
            p.color = C.a(C.CYAN_L, if (pb[i]) .75f else .35f)
            cv.drawCircle(pr[i] * cos(pa[i]), pr[i] * sin(pa[i]), if (pb[i]) 1.1f else .75f, p)
        }
        cv.restore()

        // 바깥 점선 링
        stroke(1f, C.a(C.CYAN, .35f)); p.pathEffect = dash1; cv.drawCircle(0f, 0f, 138f, p)

        // 굵은 끊긴 호 + 노란 포인트
        cv.save(); cv.rotate(t * 360f / 30f * sp)
        stroke(7f, C.a(C.CYAN, .18f)); p.pathEffect = dash2; cv.drawCircle(0f, 0f, 126f, p)
        stroke(4f, C.CYAN); p.pathEffect = dash2; cv.drawCircle(0f, 0f, 126f, p)
        stroke(4f, C.YELLOW); arc(cv, 126f, 20f, 18f)
        cv.restore()

        stroke(1f, C.a(C.CYAN, .4f)); p.pathEffect = dots; cv.drawCircle(0f, 0f, 120f, p)

        // 눈금 링 (반대로)
        cv.save(); cv.rotate(-t * 360f / 90f * sp)
        stroke(1.5f, C.a(C.CYAN, .75f))
        for (k in 0 until 72) {
            val a = Math.toRadians(k * 5.0)
            val r0 = if (k % 6 == 0) 103f else 106f
            val c = cos(a).toFloat(); val sn = sin(a).toFloat()
            cv.drawLine(r0 * c, r0 * sn, 112f * c, 112f * sn, p)
        }
        stroke(2.5f, C.YELLOW); arc(cv, 117f, 255f, 17f)
        cv.restore()

        // 마디 띠 (반대로)
        cv.save(); cv.rotate(-t * 360f / 40f * sp)
        stroke(1f, C.a(C.CYAN, .55f)); cv.drawCircle(0f, 0f, 101.5f, p); cv.drawCircle(0f, 0f, 86.5f, p)
        stroke(13f, C.a(C.SKY, if (listening) .45f + .5f * level else .6f))
        var a0 = -160f
        while (a0 < 70f) { arc(cv, 94f, a0, 5f); a0 += 6.5f }
        cv.restore()

        stroke(2.5f, C.YELLOW); arc(cv, 82f, 160f, 55f)

        // 듣는 중: 퍼지는 링
        if (listening) {
            val ph = (t * 1.4f) % 1f
            stroke(2f, C.a(C.CYAN, (1f - ph) * .7f))
            cv.drawCircle(0f, 0f, 78f + ph * 12f + level * 6f, p)
        }

        // 안쪽 원
        p.style = Paint.Style.FILL; p.color = C.a(0xFF081E3C.toInt(), .8f); cv.drawCircle(0f, 0f, 76f, p)
        stroke(2f, C.CYAN); cv.drawCircle(0f, 0f, 76f, p)

        // 점 지구본 (도는)
        val spin = t * 360f / 55f * sp
        p.style = Paint.Style.FILL
        var lat = -80
        while (lat <= 80) {
            val la = Math.toRadians(lat.toDouble())
            val n = max(1, (36 * cos(la)).toInt())
            for (j in 0 until n) {
                val lo = Math.toRadians(j * 360.0 / n + spin)
                val z = cos(la) * cos(lo)
                if (z < -0.3) continue
                val x = (66 * cos(la) * sin(lo)).toFloat()
                val y = (-66 * sin(la)).toFloat()
                val front = z > 0.15
                p.color = C.a(C.GLOBE, if (front) .85f else .25f)
                cv.drawCircle(x, y, if (front) 1.1f else .8f, p)
            }
            lat += 10
        }

        // 가운데 마이크
        p.style = Paint.Style.FILL; p.shader = core; cv.drawCircle(0f, 0f, 42f, p); p.shader = null
        drawMic(cv, C.a(C.CYAN, .35f), 6f)
        drawMic(cv, 0xFFFFFFFF.toInt(), 3f)

        cv.restore()
        if (isShown) postInvalidateOnAnimation()
    }

    private fun drawMic(cv: Canvas, color: Int, w: Float) {
        stroke(w, color); p.strokeCap = Paint.Cap.ROUND
        rect.set(-7f, -21f, 7f, 3f); cv.drawRoundRect(rect, 7f, 7f, p)
        rect.set(-13f, -12f, 13f, 12f); cv.drawArc(rect, 0f, 180f, false, p)
        cv.drawLine(0f, 12f, 0f, 20f, p)
    }
}
