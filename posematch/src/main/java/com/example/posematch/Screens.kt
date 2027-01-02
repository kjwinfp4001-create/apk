package com.example.posematch

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

class HomeScreen(a: MainActivity) : Screen(a) {
    private val start: TextView
    init {
        setBackgroundColor(C.bg)
        val col = a.column(); put(col, MATCH, MATCH)
        val head = a.row(); col.put(head, MATCH, dp(52))
        head.put(a.text("포즈 매칭", 28, serif = true), 0, WRAP, 1f)
        head.put(a.icon(R.drawable.ic_tune, "설정") { a.open(SettingsScreen(a)) }, dp(48), dp(48))

        val zip = a.column().apply { gravity = Gravity.CENTER; box(Color.WHITE, 20, C.line, true); contentDescription = "ZIP 파일 넣기"; setOnClickListener { a.pickZip() } }
        col.put(zip, MATCH, 0, 1f, 12)
        zip.put(Figures(a), dp(280), dp(124))
        zip.put(a.text("ZIP 파일 넣기", 20, bold = true), WRAP, WRAP, top = 36)
        zip.put(a.text("안에 든 사진 전부 등록", 15, C.sub), WRAP, WRAP, top = 10)

        val g = a.row().apply { box(Color.WHITE, 16, C.line, true); setPadding(dp(20), 0, dp(16), 0); setOnClickListener { a.pickPhotos() } }
        col.put(g, MATCH, dp(56), top = 16)
        g.put(a.text("갤러리에서 고르기", 16), 0, WRAP, 1f)
        g.put(ImageView(a).apply { setImageResource(R.drawable.ic_next); setColorFilter(C.sub) }, dp(18), dp(18))

        start = a.button("카메라 시작", true) { a.startCamera() }
        col.put(start, MATCH, dp(56), top = 16)
    }
    override fun shown() { // 사진이 없을 땐 흐린 버튼
        val on = Library.photos.isNotEmpty()
        start.box(if (on) C.btn else C.rail, 16, press = true); start.setTextColor(if (on) Color.WHITE else C.sub)
    }
}

class PhotosScreen(a: MainActivity) : Screen(a) {
    private val title = a.text("사진", 28, serif = true)
    private val note = a.text("", 15, C.sub)
    private val bar = Bar(a).apply { color = C.clay }
    private val left: TextView; private val start: TextView
    private val wipe = a.icon(R.drawable.ic_trash, "전부 삭제") { askWipe() }
    private val grid = GridView(a)
    private var list: List<Photo> = emptyList()
    private val pool = Executors.newFixedThreadPool(2)
    private val ui = Handler(Looper.getMainLooper())

    init {
        setBackgroundColor(C.bg)
        val col = a.column(); put(col, MATCH, MATCH)
        val head = a.row(); col.put(head, MATCH, dp(52))
        head.put(a.icon(R.drawable.ic_back, "뒤로") { a.goBack() }.apply { translationX = -dp(14).toFloat() }, dp(48), dp(48))
        head.put(View(a), 0, 1, 1f); head.put(wipe, dp(48), dp(48))
        col.put(title, MATCH, WRAP, top = 8); col.put(note, MATCH, WRAP, top = 8); col.put(bar, MATCH, dp(16), top = 8)
        grid.apply {
            numColumns = 3; horizontalSpacing = dp(10); verticalSpacing = dp(10); stretchMode = GridView.STRETCH_COLUMN_WIDTH
            isVerticalScrollBarEnabled = false; selector = android.graphics.drawable.ColorDrawable(0); adapter = Tiles()
            setOnItemClickListener { _, _, i, _ -> list.getOrNull(i)?.let { a.open(PhotoScreen(a, it)) } }
        }
        col.put(grid, MATCH, 0, 1f, 16)
        val low = a.row(); col.put(low, MATCH, dp(56), top = 16)
        left = a.button("ZIP 추가", false) { if (Importer.state?.running == true) Importer.cancel() else a.pickZip() }
        start = a.button("카메라 시작", true) { a.startCamera() }
        low.put(left, 0, MATCH, 1f); low.put(start, 0, MATCH, 2f, left = 10)
    }

    override fun shown() { Importer.listener = { update() }; update() }
    override fun hidden() { Importer.listener = null }

    private fun update() {
        val s = Importer.state; val now = Library.photos
        if (now.size != list.size || now.lastOrNull() !== list.lastOrNull()) { list = now; (grid.adapter as BaseAdapter).notifyDataSetChanged() }
        title.text = "사진 ${list.size}장"
        val run = s?.running == true
        bar.visibility = if (run) View.VISIBLE else View.GONE
        if (run) bar.value = if (s!!.total > 0) s.done / s.total.toFloat() else 0f
        note.text = when {
            s == null -> if (list.isEmpty()) "아직 없음" else "누르면 크게 보기"
            run && s.total == 0 -> if (s.readMb > 0) "${s.from} 읽는 중 ${s.readMb}MB" else "준비 중"
            run -> "포즈 찾는 중 ${s.done}/${s.total}"
            else -> listOfNotNull(s.error, "${s.added}장 등록", if (s.noPose > 0) "포즈 안 보이는 ${s.noPose}장 제외" else null,
                if (s.same > 0) "이미 있는 ${s.same}장" else null, if (s.broken > 0) "깨진 ${s.broken}장" else null).joinToString(", ")
        }
        left.text = if (run) "멈추기" else "ZIP 추가"
        val on = list.isNotEmpty()
        start.box(if (on) C.btn else C.rail, 16, press = true); start.setTextColor(if (on) Color.WHITE else C.sub)
        wipe.visibility = if (on && !run) View.VISIBLE else View.INVISIBLE
    }

    private fun askWipe() {
        AlertDialog.Builder(a).setMessage("등록한 사진 ${list.size}장을 전부 지울까? (원본은 그대로)")
            .setPositiveButton("전부 삭제") { _, _ -> Library.delete(list.map { it.id }.toSet()); Importer.clearNote(); update() }.setNegativeButton("취소", null).show()
    }

    private inner class Tiles : BaseAdapter() {
        override fun getCount() = list.size
        override fun getItem(i: Int) = list[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, g: ViewGroup): View {
            val v = old as? ImageView ?: ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(C.rail); round(16) }
            val w = max(1, (g.width - dp(20)) / 3); v.layoutParams = android.widget.AbsListView.LayoutParams(w, w * 4 / 3)
            val p = list[i]; v.contentDescription = p.name; v.tag = p.id
            val b = Library.cachedThumb(p.id); v.setImageBitmap(b)
            if (b == null) pool.execute { val t = Library.thumb(p.id); ui.post { if (v.tag == p.id) v.setImageBitmap(t) } }
            return v
        }
    }
}

/** 등록한 사진 크게 보기 */
class PhotoScreen(a: MainActivity, p: Photo) : Screen(a) {
    private val close = a.icon(R.drawable.ic_close, "닫기") { a.goBack() }.apply { box(C.bg, 24, press = true) }
    private val del = a.button("삭제", false) { Library.delete(setOf(p.id)); Importer.clearNote(); a.goBack() }.apply { setPadding(dp(28), 0, dp(28), 0) }
    init {
        setBackgroundColor(C.dark); isClickable = true
        val b = BitmapFactory.decodeFile(Library.full(p.id).path)
        put(ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setImageBitmap(b); contentDescription = p.name }, MATCH, MATCH)
        // 앱이 누구의 포즈로 알아봤는지 보여 준다 (엉뚱한 사람이면 지우면 됨)
        if (b != null) put(Skeleton(a).apply { fit = true; show(p.poses.first(), b.width, b.height, false, false) }, MATCH, MATCH)
        put(close, dp(48), dp(48)); put(del, WRAP, dp(52))
    }
    override fun shown() = a.darkTop(true)
    override fun hidden() = a.darkTop(false)
    override fun insets(top: Int, bottom: Int) {
        (close.layoutParams as FrameLayout.LayoutParams).apply { gravity = Gravity.TOP or Gravity.START; leftMargin = dp(16); topMargin = top + dp(12) }
        (del.layoutParams as FrameLayout.LayoutParams).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; bottomMargin = bottom + dp(24) }
        requestLayout()
    }
}

class SettingsScreen(a: MainActivity) : Screen(a) {
    private val count = a.text("", 16, C.sub)
    init {
        setBackgroundColor(C.bg)
        val sc = android.widget.ScrollView(a).apply { isVerticalScrollBarEnabled = false; clipChildren = false }; put(sc, MATCH, MATCH)
        val col = a.column(); sc.addView(col)
        val head = a.row(); col.put(head, MATCH, dp(52))
        head.put(a.icon(R.drawable.ic_back, "뒤로") { a.goBack() }.apply { translationX = -dp(14).toFloat() }, dp(48), dp(48))
        col.put(a.text("설정", 28, serif = true), MATCH, WRAP, top = 8)

        val one = card(); col.put(one, MATCH, WRAP, top = 20); one.setPadding(dp(20), dp(20), dp(20), dp(20))
        val r = a.row(); one.put(r, MATCH, WRAP)
        r.put(a.text("일치율", 16, bold = true), 0, WRAP, 1f)
        val pct = a.text("${Prefs.need}%", 34, C.clayInk, serif = true); r.put(pct, WRAP, WRAP)
        one.put(SeekBar(a).apply {
            contentDescription = "일치율"; max = 13; progress = (Prefs.need - 30) / 5; setPadding(dp(12), 0, dp(12), 0); splitTrack = false
            fun g(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(4).toFloat() }
            progressDrawable = LayerDrawable(arrayOf(g(C.rail), ClipDrawable(g(C.on), Gravity.START, ClipDrawable.HORIZONTAL))).apply {
                setId(0, android.R.id.background); setId(1, android.R.id.progress); for (i in 0..1) { setLayerHeight(i, dp(8)); setLayerGravity(i, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL) }
            }
            thumb = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(C.on); setSize(dp(24), dp(24)) }; thumbOffset = dp(12)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) { Prefs.need = 30 + v * 5; pct.text = "${Prefs.need}%" }
                override fun onStartTrackingTouch(s: SeekBar) { s.parent.requestDisallowInterceptTouchEvent(true) }
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }, MATCH, dp(44), top = 10)
        val e = a.row(); one.put(e, MATCH, WRAP, top = 6)
        e.put(a.text("느슨하게", 14, C.sub), 0, WRAP, 1f); e.put(a.text("엄격하게", 14, C.sub), WRAP, WRAP)

        val two = card(); col.put(two, MATCH, WRAP, top = 16); two.setPadding(dp(20), dp(4), dp(12), dp(4))
        val t = line(two, "사진 뜨기까지")
        val sec = a.text("${Prefs.wait}초", 16, bold = true).apply { gravity = Gravity.CENTER }
        fun step(s: String, d: Int, label: String) = a.text(s, 20).apply { gravity = Gravity.CENTER; contentDescription = label; box(C.soft, 12, press = true); setOnClickListener { Prefs.wait = min(10, max(0, Prefs.wait + d)); sec.text = "${Prefs.wait}초" } }
        t.put(step("−", -1, "1초 줄이기"), dp(44), dp(44)); t.put(sec, dp(52), WRAP); t.put(step("+", 1, "1초 늘리기"), dp(44), dp(44))
        rule(two)
        val cam = line(two, "카메라"); val seg = a.row().apply { box(C.soft, 13); setPadding(dp(3), dp(3), dp(3), dp(3)) }; cam.put(seg, WRAP, WRAP)
        val sides = listOf("전면" to true, "후면" to false).map { (n, f) -> a.text(n, 15, bold = true).apply { gravity = Gravity.CENTER; tag = f } }
        fun paint() = sides.forEach { it.isSelected = it.tag == Prefs.front; if (it.isSelected) it.box(Color.WHITE, 10) else it.background = null; it.setTextColor(if (it.isSelected) C.ink else C.sub) }
        sides.forEach { v -> seg.put(v, dp(64), dp(42)); v.setOnClickListener { Prefs.front = v.tag as Boolean; paint() } }; paint()
        rule(two)
        val fl = line(two, "좌우 반대도 인정", "오른손, 왼손 구분 안 함")
        fl.put(Toggle(a, "좌우 반대도 인정", Prefs.flip) { Prefs.flip = it }, dp(60), dp(48))
        (fl.getChildAt(fl.childCount - 1).layoutParams as LinearLayout.LayoutParams).rightMargin = dp(8)

        val three = card(); col.put(three, MATCH, WRAP, top = 16); three.setPadding(dp(20), 0, dp(16), 0)
        three.isClickable = true; three.box(Color.WHITE, 20, C.line, true); three.setOnClickListener { a.goTo(PhotosScreen::class.java) { PhotosScreen(a) } }
        val ph = line(three, "등록한 사진"); ph.put(count, WRAP, WRAP)
        ph.put(ImageView(a).apply { setImageResource(R.drawable.ic_next); setColorFilter(C.sub) }, dp(18), dp(18), left = 8)
    }
    private fun card() = a.column().apply { box(Color.WHITE, 20, C.line) }
    private fun rule(c: LinearLayout) { c.put(View(a).apply { setBackgroundColor(Color.parseColor("#ECE8DD")) }, MATCH, max(1, dp(1))) }
    private fun line(c: LinearLayout, name: String, more: String? = null): LinearLayout {
        val r = a.row(); r.minimumHeight = dp(68); c.put(r, MATCH, WRAP)
        val t = a.column(); r.put(t, 0, WRAP, 1f); t.put(a.text(name, 16), MATCH, WRAP)
        if (more != null) t.put(a.text(more, 14, C.sub), MATCH, WRAP, top = 6)
        return r
    }
    override fun shown() { count.text = "${Library.photos.size}장" }
}
