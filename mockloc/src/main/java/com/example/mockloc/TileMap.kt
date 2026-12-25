package com.example.mockloc

import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.*

const val AGENT = "MockLocationApp/1.0 (Android; github.com/kjwinfp4001-create/apk)"

/** 오픈스트리트맵 지도. 가운데 = 고른 위치 */
class TileMap(c: Context) : View(c) {
    var cx = 0.5; private set
    var cy = 0.5; private set
    var zoom = 15.0
        set(v) { field = v.coerceIn(3.0, 24.0); invalidate() }
    var follow = false                 // 조이스틱 화면: 가운데가 항상 내 위치
    var here = false                   // 핀이 지금 위치면 점은 숨김
    var focusY = 0.4f                  // 핀 위치 (세로 비율)
    var topPad = 0
    var onPick: () -> Unit = {}
    val lat get() = Geo.lat(cy)
    val lng get() = Geo.lng(cx)

    private val den = resources.displayMetrics.density
    private val mem = LruCache<String, Bitmap>(140)
    private val busy = HashSet<String>(); private val failed = HashMap<String, Long>()
    private val pool = Executors.newFixedThreadPool(4)
    private val ui = Handler(Looper.getMainLooper())
    private val dir = File(c.cacheDir, "tiles")
    private val pt = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    fun go(lat: Double, lng: Double) { cx = Geo.wx(lng); cy = Geo.wy(lat); invalidate() }
    private val world get() = 256 * den * 2.0.pow(zoom)

    override fun onDraw(g: Canvas) {
        g.drawColor(0xFFE6EBE1.toInt())
        val w = world; val px = width / 2.0; val py = height * focusY.toDouble()
        val tz = zoom.roundToInt().coerceIn(2, 19); val n = 1 shl tz; val s = w / n
        val left = cx * w - px; val top = cy * w - py
        val x1 = floor(left / s).toInt(); val x2 = floor((left + width) / s).toInt()
        val y1 = max(0, floor(top / s).toInt()); val y2 = min(n - 1, floor((top + height) / s).toInt())
        val dst = RectF(); pt.color = Color.BLACK
        for (y in y1..y2) for (x in x1..x2) {
            dst.set((x * s - left).toFloat(), (y * s - top).toFloat(), ((x + 1) * s - left).toFloat(), ((y + 1) * s - top).toFloat())
            tile(g, tz, Math.floorMod(x, n), y, dst)
        }
        if (zoom > 20) grid(g, px, py)
        if (Spot.on && !follow && !here) dot(g, (Geo.wx(Spot.lng) * w - left).toFloat(), (Geo.wy(Spot.lat) * w - top).toFloat())
        if (follow) dot(g, px.toFloat(), py.toFloat())
        pt.textSize = 11 * den; pt.color = SUB
        g.drawText("© OpenStreetMap", 12 * den, topPad + 14 * den, pt)
        bar(g)
    }
    private fun dot(g: Canvas, x: Float, y: Float) {
        pt.color = 0x33CF3F05; g.drawCircle(x, y, 30 * den, pt); pt.color = WHITE; g.drawCircle(x, y, 15 * den, pt); pt.color = HOT; g.drawCircle(x, y, 11 * den, pt)
    }
    private fun nice(m: Double): Double { val p = 10.0.pow(floor(log10(m))); return listOf(5.0, 2.0, 1.0).first { it * p <= m * 1.0001 } * p }
    /** 아주 가까이 볼 때: 움직임이 보이도록 눈금 */
    private fun grid(g: Canvas, px: Double, py: Double) {
        val m = Geo.mPerDp(lat, zoom); val step = nice(m * 60) / m * den
        val ox = ((px - cx * world) % step + step) % step; val oy = ((py - cy * world) % step + step) % step
        pt.color = 0x3317324D; pt.strokeWidth = den
        var x = ox; while (x < width) { g.drawLine(x.toFloat(), 0f, x.toFloat(), height.toFloat(), pt); x += step }
        var y = oy; while (y < height) { g.drawLine(0f, y.toFloat(), width.toFloat(), y.toFloat(), pt); y += step }
    }
    private fun bar(g: Canvas) {
        val m = Geo.mPerDp(lat, zoom); val v = nice(m * 90); val l = (v / m * den).toFloat(); val r = width - 16 * den; val y = topPad + 20 * den
        pt.color = INK; pt.strokeWidth = 2 * den; g.drawLine(r - l, y, r, y, pt); g.drawLine(r - l, y - 4 * den, r - l, y, pt); g.drawLine(r, y - 4 * den, r, y, pt)
        val t = if (v < 1) "${(v * 100).roundToInt()}cm" else if (v < 1000) "${v.roundToInt()}m" else "${(v / 1000).roundToInt()}km"
        pt.textSize = 12 * den; g.drawText(t, r - pt.measureText(t), y - 6 * den, pt)
    }
    private fun tile(g: Canvas, z: Int, x: Int, y: Int, dst: RectF) {
        val k = "$z/$x/$y"; mem.get(k)?.let { g.drawBitmap(it, null, dst, pt); return }
        load(k)
        for (u in 1..5) { // 아직 없으면 윗단계 그림을 늘려서
            if (z - u < 0) break
            val b = mem.get("${z - u}/${x shr u}/${y shr u}") ?: continue
            val q = b.width.toFloat() / (1 shl u); val sx = (x and ((1 shl u) - 1)) * q; val sy = (y and ((1 shl u) - 1)) * q
            g.save(); g.clipRect(dst)
            g.drawBitmap(b, Matrix().apply { setRectToRect(RectF(sx, sy, sx + q, sy + q), dst, Matrix.ScaleToFit.FILL) }, pt); g.restore(); return
        }
    }
    private fun load(k: String) {
        if (k in busy || System.currentTimeMillis() - (failed[k] ?: 0) < 5000) return
        busy += k
        pool.execute {
            val f = File(dir, "$k.png"); var b: Bitmap? = null
            try {
                val old = f.exists(); val fresh = old && System.currentTimeMillis() - f.lastModified() < 14 * 86400000L
                if (!fresh) try {
                    val c = URL("https://tile.openstreetmap.org/$k.png").openConnection() as HttpURLConnection
                    c.setRequestProperty("User-Agent", AGENT); c.connectTimeout = 8000; c.readTimeout = 8000
                    if (c.responseCode == 200) { val d = c.inputStream.use { it.readBytes() }; f.parentFile?.mkdirs(); f.writeBytes(d) } else c.errorStream?.close()
                } catch (_: Exception) {}
                if (f.exists()) { b = BitmapFactory.decodeFile(f.path); if (b == null) f.delete() }
            } catch (_: Exception) {}
            ui.post { busy -= k; if (b != null) { mem.put(k, b); failed -= k; invalidate() } else { failed[k] = System.currentTimeMillis(); postInvalidateDelayed(5200) } }
        }
    }

    private fun shift(dx: Float, dy: Float) { cx = ((cx + dx / world) % 1 + 1) % 1; cy = (cy + dy / world).coerceIn(0.01, 0.99); invalidate() }
    private var flingX = 0f; private var flingY = 0f
    private val glide = object : Runnable {
        override fun run() { flingX *= .9f; flingY *= .9f; if (hypot(flingX, flingY) < 1) { onPick(); return }; shift(flingX, flingY); onPick(); postOnAnimation(this) }
    }
    private val tap = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { removeCallbacks(glide); return true }
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean { if (!follow && b.pointerCount == 1) { shift(dx, dy); onPick() }; return true }
        override fun onFling(a: MotionEvent?, b: MotionEvent, vx: Float, vy: Float): Boolean { if (!follow) { flingX = -vx / 60; flingY = -vy / 60; postOnAnimation(glide) }; return true }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { if (!follow) { shift(e.x - width / 2f, e.y - height * focusY); onPick(); performClick() }; return true }
        override fun onDoubleTap(e: MotionEvent): Boolean { zoom += 1; return true }
    })
    private val pinch = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { zoom += ln(d.scaleFactor.toDouble()) / ln(2.0); return true }
    })
    override fun onTouchEvent(e: MotionEvent): Boolean { pinch.onTouchEvent(e); if (!pinch.isInProgress) tap.onTouchEvent(e); return true }
}
