package com.example.posematch

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.ceil
import kotlin.math.roundToInt

/** 카메라로 포즈를 보고, 비슷한 사진이 2초 이어지면 그 사진을 화면 가득 띄운다 */
class CameraScreen(a: MainActivity, private val set: String? = null) : Screen(a) {
    private val ui = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private val col = a.column()
    private val finder = FrameLayout(a)
    private val preview = PreviewView(a).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FILL_CENTER }
    private val fakeView = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
    private val bones = Skeleton(a)
    private val ring = Ring(a).apply { visibility = View.GONE }
    private val frameLine = View(a)
    private val ask = a.column()
    private val askText = a.text("", 16, Color.WHITE).apply { gravity = Gravity.CENTER }
    private val thumb = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(C.rail); round(12) }
    private val label = a.text("", 15, C.sub)
    private val pct = a.text("", 24, bold = true)
    private val bar = Bar(a)
    private val hint = a.text("", 13, C.sub)

    // 띄운 사진
    private val photo = FrameLayout(a).apply { setBackgroundColor(C.dark); visibility = View.GONE; isClickable = true }
    private val big = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val close = a.icon(R.drawable.ic_close, "닫기") { closePhoto() }.apply { box(C.bg, 24, press = true) }
    private val nextRing = Ring(a).apply { visibility = View.GONE }
    private val chip = a.row().apply { box(C.bg, 24); setPadding(dp(22), 0, dp(22), 0) }
    private val chipName = a.text("", 16).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE; maxWidth = dp(220) }
    private val chipPct = a.text("", 16, C.clayInk, bold = true)

    @Volatile private var open = false
    @Volatile private var running = false
    @Volatile private var failed: String? = null
    private var provider: ProcessCameraProvider? = null
    private var mirror = true
    private var smooth = 0f
    private var thumbId: String? = null
    @Volatile private var ready: Pair<String, Bitmap?>? = null // 미리 읽어 둔 큰 사진
    private var loading: String? = null
    private var began = 0L

    init {
        setBackgroundColor(C.bg); keepScreenOn = true
        put(col, MATCH, MATCH)
        val head = a.row(); col.put(head, MATCH, dp(52))
        head.put(a.icon(R.drawable.ic_back, "뒤로") { a.goBack() }.apply { translationX = -dp(14).toFloat() }, dp(48), dp(48))
        head.put(a.text(set?.let { Library.group(it)?.name } ?: "카메라", 17, bold = true).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, 0, WRAP, 1f)
        head.put(a.icon(R.drawable.ic_tune, "설정") { a.open(SettingsScreen(a)) }.apply { translationX = dp(12).toFloat() }, dp(48), dp(48))

        finder.setBackgroundColor(C.dark); finder.round(20); col.put(finder, MATCH, 0, 1f, 8)
        finder.put(preview, MATCH, MATCH); finder.put(fakeView, MATCH, MATCH); finder.put(bones, MATCH, MATCH)
        frameLine.background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setStroke(dp(4), C.clay) }; frameLine.visibility = View.GONE
        finder.put(frameLine, MATCH, MATCH); finder.put(ring, dp(76), dp(76), Gravity.BOTTOM or Gravity.END, 16)
        ask.gravity = Gravity.CENTER; ask.visibility = View.GONE; finder.put(ask, MATCH, MATCH)
        ask.put(askText, WRAP, WRAP); ask.put(a.button("카메라 켜기", false) { a.askCamera() }.apply { setPadding(dp(24), 0, dp(24), 0) }, WRAP, dp(52), top = 20)

        val low = a.row(); col.put(low, MATCH, dp(80), top = 20)
        low.put(thumb, dp(64), dp(80))
        val t = a.column().apply { gravity = Gravity.CENTER_VERTICAL }; low.put(t, 0, MATCH, 1f, left = 16)
        val r = a.row(); t.put(r, MATCH, WRAP); r.put(label, 0, WRAP, 1f); r.put(pct, WRAP, WRAP)
        t.put(bar, MATCH, dp(20), top = 4); t.put(hint, MATCH, WRAP, top = 4)
        low.setOnClickListener { if (failed != null) { stop(); shown() } }

        put(photo, MATCH, MATCH)
        photo.put(big, MATCH, MATCH); photo.put(close, dp(48), dp(48)); photo.put(nextRing, dp(56), dp(56)); photo.put(chip, WRAP, dp(48))
        chip.put(chipName, WRAP, WRAP); chip.put(chipPct, WRAP, WRAP, left = 12)
    }

    override fun insets(top: Int, bottom: Int) {
        col.setPadding(dp(20), top + dp(8), dp(20), bottom + dp(20))
        fun at(v: View, g: Int, t: Int, b: Int) { (v.layoutParams as LayoutParams).apply { gravity = g; setMargins(dp(16), t, dp(16), b) }; v.requestLayout() }
        at(close, Gravity.TOP or Gravity.START, top + dp(12), 0); at(nextRing, Gravity.TOP or Gravity.END, top + dp(12), 0)
        at(chip, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, bottom + dp(24))
    }

    override fun shown() {
        if (running) return
        if (!a.canCamera()) { ask.visibility = View.VISIBLE; askText.text = "포즈를 보려면 카메라가 필요함"; idle("카메라 꺼짐", ""); if (!asked) { asked = true; a.askCamera() }; return }
        if (open) a.darkTop(true)
        ask.visibility = View.GONE; running = true; failed = null; smooth = 0f; began = SystemClock.elapsedRealtime(); mirror = Prefs.front
        val w = Executors.newSingleThreadExecutor()
        val loop = Loop(w); tick(loop)
        w.execute { loop.load() }
        val fake = MainActivity.fakeCamera
        preview.visibility = if (fake == null) View.VISIBLE else View.GONE; fakeView.visibility = if (fake == null) View.GONE else View.VISIBLE
        if (fake != null) thread { while (loop.on) { val b = fake(); ui.post { fakeView.scaleX = if (mirror) -1f else 1f; fakeView.setImageBitmap(b) }; runCatching { w.submit { loop.frame(b) }.get() }; Thread.sleep(30) } }
        else bind(loop)
    }
    private var asked = false
    fun denied() { ask.visibility = View.VISIBLE }

    override fun hidden() = stop()
    private fun stop() {
        if (!running) return
        running = false; current?.on = false; provider?.unbindAll()
        current?.let { l -> l.w.execute { l.close() }; l.w.shutdown() }; current = null
        show(false, 0f, 0)
        bones.show(null, 3, 4, false, false)
    }

    /** 켜지는 동안 움직이는 초를 보여 준다 */
    private fun tick(l: Loop) {
        current = l
        if (!l.on) return
        if (l.saw || failed != null) return
        idle("포즈 인식 켜는 중", "${(SystemClock.elapsedRealtime() - began) / 1000}초")
        ui.postDelayed({ tick(l) }, 250)
    }
    private var current: Loop? = null

    private fun fail(s: String) = ui.post { failed = s; idle(s, "여기를 누르면 다시 켜기") }
    private fun idle(s: String, h: String) { label.text = s; label.setTextColor(C.sub); pct.text = ""; bar.value = 0f; bar.mark = Prefs.need / 100f; hint.text = h; setThumb(null) }

    private fun bind(l: Loop) {
        val f = ProcessCameraProvider.getInstance(a)
        f.addListener({
            if (!l.on) return@addListener
            try {
                val p = f.get(); provider = p; p.unbindAll()
                val want = if (Prefs.front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val other = if (Prefs.front) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                val use = if (p.hasCamera(want)) want else other
                mirror = use == CameraSelector.DEFAULT_FRONT_CAMERA
                val ratio = AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO)
                val view = Preview.Builder().setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build()).build()
                view.setSurfaceProvider(preview.surfaceProvider)
                val look = ImageAnalysis.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).setOutputImageRotationEnabled(true)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                look.setAnalyzer(l.w) { img -> val b = try { img.toBitmap() } finally { img.close() }; l.frame(b) }
                val cam = p.bindToLifecycle(a, use, view, look)
                cam.cameraInfo.cameraState.removeObservers(a)
                cam.cameraInfo.cameraState.observe(a) { s -> if (l.on && s.error != null) fail("카메라를 못 켬 (다른 앱이 쓰는 중일 수 있음)") }
            } catch (e: Exception) { Log.e("PoseMatch", "카메라 실패", e); fail("카메라를 못 켬") }
        }, a.mainExecutor)
    }

    /** 카메라 한 번 켠 동안의 인식 작업. 전부 같은 줄(w)에서만 돈다 */
    private inner class Loop(val w: ExecutorService) {
        @Volatile var on = true
        @Volatile var saw = false
        private var t: Tracker? = null
        private val session = Session(); private var holdId: String? = null; private var holdAt = 0L
        private var from = -1; private var keys: List<Session.Photo> = emptyList()

        fun load() { if (on) try { t = Tracker(a, true) } catch (e: Throwable) { Log.e("PoseMatch", "인식 실패", e); fail("포즈 인식을 못 켬") } }
        fun close() { runCatching { t?.close() }; t = null }

        fun frame(b: Bitmap) {
            val t = t ?: return
            if (!on) return
            try {
                val pose = t.track(b, SystemClock.elapsedRealtime())
                val now = SystemClock.elapsedRealtime()
                Library.version.let { if (it != from) { from = it; keys = Library.of(set).map { p -> p.key } } }
                val need = Prefs.need; val wait = Prefs.wait * 1000L
                val hit = session.step(now, pose, keys, need, wait, Prefs.flip, open)
                val best = session.bestId; val s = session.best; val hold = session.holdId; val left = session.left; val prog = session.progress; val hs = session.hitScore
                if (hold != null || hit != null) preload((hit ?: hold)!!)
                saw = true
                if (hold != holdId) { holdId = hold; if (hold != null) holdAt = now }
                if (hit != null) Log.i("PoseMatch", "세기 시작 → 띄우기 ${now - holdAt}ms")
                ui.post { if (on && failed == null) draw(pose, b.width, b.height, best, s, hold, left, prog, hit, hs, need) }
            } catch (e: Exception) { Log.e("PoseMatch", "인식 중 오류", e); fail("포즈 인식이 멈춤") }
        }
    }

    private fun preload(id: String) {
        if (loading == id) return
        loading = id
        loader.execute { ready = id to BitmapFactory.decodeFile(Library.full(id).path) }
    }

    private fun draw(pose: Pose?, w: Int, h: Int, best: String?, s: Float, hold: String?, left: Long, prog: Float, hit: String?, hs: Float, need: Int) {
        val on = hold != null || hit != null
        bones.show(pose, w, h, mirror, on)
        smooth = if (pose == null) 0f else smooth + (s - smooth) * .5f
        bar.mark = need / 100f; bar.value = smooth / 100; bar.color = if (on) C.clay else C.grey
        pct.text = if (pose == null) "" else "${smooth.roundToInt()}%"; pct.setTextColor(if (on) C.clayInk else C.ink)
        label.setTextColor(if (on) C.clayInk else C.sub)
        val sec = ceil(left / 1000f).toInt()
        label.text = when { pose == null -> "사람이 안 보임"; on -> "일치"; !pose.usable() -> "팔이 안 보임"; else -> "가장 비슷한 사진" }
        hint.text = when { pose == null || !pose.usable() -> "몸이 보이게 뒤로 가기"; on -> "${sec}초 후 사진 표시"; else -> "${need}%부터 일치" }
        setThumb(if (pose == null) null else hold ?: best)
        show(hold != null, prog, sec)
        if (hit != null) openPhoto(hit, hs)
    }
    private fun show(on: Boolean, prog: Float, sec: Int) {
        val v = if (on && !open) View.VISIBLE else View.GONE; ring.visibility = v; frameLine.visibility = v
        nextRing.visibility = if (on && open) View.VISIBLE else View.GONE
        for (r in listOf(ring, nextRing)) { r.progress = prog; r.label = "$sec" }
    }
    private fun setThumb(id: String?) {
        if (id == thumbId) return
        thumbId = id
        if (id == null) return thumb.setImageBitmap(null)
        val c = Library.cachedThumb(id)
        if (c != null) thumb.setImageBitmap(c) else loader.execute { val b = Library.thumb(id); ui.post { if (thumbId == id) thumb.setImageBitmap(b) } }
    }

    private fun openPhoto(id: String, s: Float) {
        val p = Library.find(id) ?: return
        open = true; show(false, 0f, 0)
        loader.execute { // 미리 읽기가 끝난 다음 차례라 바로 뜬다
            val b = ready?.takeIf { it.first == id }?.second ?: BitmapFactory.decodeFile(Library.full(id).path)
            ui.post {
                if (!open) return@post
                big.setImageBitmap(b); big.contentDescription = "띄운 사진 ${p.name}"; chipName.text = p.name; chipPct.text = "${s.roundToInt()}%"
                photo.visibility = View.VISIBLE; a.darkTop(true); big.alpha = .2f; big.animate().alpha(1f).setDuration(160).start()
            }
        }
    }
    private fun closePhoto() { open = false; a.darkTop(false); photo.visibility = View.GONE; big.setImageBitmap(null) }
    override fun back(): Boolean { if (!open) return false; closePhoto(); return true }
}
