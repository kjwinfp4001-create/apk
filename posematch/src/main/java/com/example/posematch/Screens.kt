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

/** 첫 화면. 묶음이 없으면 ZIP 넣기, 있으면 묶음 목록 */
class HomeScreen(a: MainActivity) : Screen(a) {
    private val body = a.column()
    private val zipBtn = a.button("ZIP 추가", false) { a.pickZip() }
    private val start = a.button("카메라 시작", true) { a.startCamera(null) }
    private var drawn: String? = null
    private val notes = HashMap<String, TextView>()
    private val pool = Executors.newSingleThreadExecutor()
    private var wasRunning = false
    init {
        setBackgroundColor(C.bg)
        val col = a.column(); put(col, MATCH, MATCH)
        val head = a.row(); col.put(head, MATCH, dp(52))
        head.put(a.text("포즈 매칭", 28, serif = true), 0, WRAP, 1f)
        head.put(a.icon(R.drawable.ic_tune, "설정") { a.open(SettingsScreen(a)) }, dp(48), dp(48))
        col.put(body, MATCH, 0, 1f, 12)
        val low = a.row(); col.put(low, MATCH, dp(56), top = 16)
        low.put(zipBtn, 0, MATCH, 1f); low.put(start, 0, MATCH, 2f, left = 10)
    }
    override fun shown() { Importer.listener = { update() }; update() }
    override fun hidden() { Importer.listener = null }

    private fun update() {
        if (!Library.ready) return
        val sets = Library.sets
        val look = sets.joinToString("|") { "${it.id}/${it.name}/${it.ids.firstOrNull()}" }
        if (look != drawn) { drawn = look; body.removeAllViews(); notes.clear(); if (sets.isEmpty()) empty() else list(sets) }
        for (g in sets) { val s = Importer.of(g.id)
            notes[g.id]?.text = when { s?.running == true -> if (s.total > 0) "포즈 찾는 중 ${s.done}/${s.total}" else "읽는 중 ${s.readMb}MB"; g.ids.isEmpty() -> "기다리는 중"; else -> "${g.ids.size}장" } }
        zipBtn.visibility = if (sets.isEmpty()) View.GONE else View.VISIBLE
        (start.layoutParams as LinearLayout.LayoutParams).leftMargin = if (sets.isEmpty()) 0 else dp(10)
        start.text = if (sets.isEmpty()) "카메라 시작" else "전부로 카메라 시작"
        val on = Library.photos.isNotEmpty() // 사진이 없을 땐 흐린 버튼
        start.box(if (on) C.btn else C.rail, 16, press = true); start.setTextColor(if (on) Color.WHITE else C.sub)
        if (wasRunning && !Importer.running) Importer.failed()?.let { a.say(it) } // 여러 ZIP 중 못 넣은 것
        wasRunning = Importer.running
    }

    private fun gallery() = a.row().apply {
        box(Color.WHITE, 16, C.line, true); setPadding(dp(20), 0, dp(16), 0); setOnClickListener { a.pickPhotos() }
        put(a.text("갤러리에서 고르기", 16), 0, WRAP, 1f)
        put(ImageView(a).apply { setImageResource(R.drawable.ic_next); setColorFilter(C.sub) }, dp(18), dp(18))
    }
    private fun empty() {
        val zip = a.column().apply { gravity = Gravity.CENTER; box(Color.WHITE, 20, C.line, true); contentDescription = "ZIP 파일 넣기"; setOnClickListener { a.pickZip() } }
        body.put(zip, MATCH, 0, 1f)
        zip.put(Figures(a), dp(280), dp(124))
        zip.put(a.text("ZIP 파일 넣기", 20, bold = true), WRAP, WRAP, top = 36)
        zip.put(a.text("안에 든 사진 전부 등록", 15, C.sub), WRAP, WRAP, top = 10)
        body.put(gallery(), MATCH, dp(56), top = 16)
    }
    private fun list(sets: List<PhotoSet>) {
        val sc = android.widget.ScrollView(a).apply { isVerticalScrollBarEnabled = false }; body.put(sc, MATCH, MATCH)
        val col = a.column(); sc.addView(col)
        sets.forEachIndexed { i, g ->
            val card = a.row().apply { box(Color.WHITE, 20, C.line, true); setPadding(dp(12), dp(12), dp(18), dp(12)); setOnClickListener { a.open(SetScreen(a, g.id)) } }
            col.put(card, MATCH, dp(112), top = if (i == 0) 0 else 12)
            val im = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(C.rail); round(12) }; card.put(im, dp(70), dp(86))
            g.ids.firstOrNull()?.let { id -> val c = Library.cachedThumb(id); if (c != null) im.setImageBitmap(c) else pool.execute { val t = Library.thumb(id); im.post { im.setImageBitmap(t) } } }
            val t = a.column(); card.put(t, 0, WRAP, 1f, left = 18)
            t.put(a.text(g.name, 18, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, MATCH, WRAP)
            t.put(a.text("", 15, C.sub).also { notes[g.id] = it }, MATCH, WRAP, top = 6)
            card.put(ImageView(a).apply { setImageResource(R.drawable.ic_next); setColorFilter(C.sub) }, dp(18), dp(18), left = 10)
        }
        col.put(gallery(), MATCH, dp(56), top = 12)
    }
}

/** 묶음 이름 정하기. 사진은 뒤에서 계속 등록된다 */
class NameScreen(a: MainActivity, private val set: String) : Screen(a) {
    private val note = a.text("", 15, C.sub)
    private val bar = Bar(a).apply { color = C.clay }
    private val edit = android.widget.EditText(a)
    private val tiles = a.row()
    private val save = a.button("저장", true) { done() }
    private var seen = emptyList<String>()
    private val pool = Executors.newSingleThreadExecutor()
    init {
        setBackgroundColor(C.bg)
        val col = a.column(); put(col, MATCH, MATCH)
        val head = a.row(); col.put(head, MATCH, dp(52))
        head.put(a.icon(R.drawable.ic_close, "닫기") { a.goBack() }.apply { translationX = -dp(14).toFloat() }, dp(48), dp(48))
        val sc = android.widget.ScrollView(a).apply { isVerticalScrollBarEnabled = false }; col.put(sc, MATCH, 0, 1f)
        val mid = a.column(); sc.addView(mid)
        mid.put(a.text("이름 정하기", 28, serif = true), MATCH, WRAP, top = 8)
        val field = FrameLayout(a); mid.put(field, MATCH, dp(76), top = 20)
        fun edge(on: Boolean) { field.background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(16).toFloat(); setStroke(dp(if (on) 2 else 1), if (on) C.on else C.line) } }
        edit.apply {
            background = null; setText(Library.group(set)?.name ?: ""); textSize = 20f; setTextColor(C.ink); typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            contentDescription = "묶음 이름"; isSingleLine = true; filters = arrayOf(android.text.InputFilter.LengthFilter(Library.NAME)); gravity = Gravity.BOTTOM; setPadding(dp(20), 0, dp(56), dp(14))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE; setOnEditorActionListener { _, _, _ -> done(); true }
            setOnFocusChangeListener { _, f -> edge(f) }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(e: android.text.Editable) = update()
                override fun beforeTextChanged(s: CharSequence, x: Int, y: Int, z: Int) {}
                override fun onTextChanged(s: CharSequence, x: Int, y: Int, z: Int) {}
            })
        }
        edge(false); field.put(edit, MATCH, MATCH)
        field.addView(a.text("묶음 이름", 13, C.sub), LayoutParams(WRAP, WRAP).apply { leftMargin = dp(20); topMargin = dp(13) })
        field.put(a.icon(R.drawable.ic_close, "이름 지우기", C.sub) { edit.setText(""); edit.requestFocus(); keys(true) }.apply { scaleX = .8f; scaleY = .8f }, dp(48), dp(48), Gravity.CENTER_VERTICAL or Gravity.END)
        mid.put(tiles, MATCH, WRAP, top = 16)
        mid.put(note, MATCH, WRAP, top = 14); mid.put(bar, MATCH, dp(16), top = 6)
        col.put(save, MATCH, dp(56), top = 12)
    }
    private fun keys(show: Boolean) { val m = a.getSystemService(android.view.inputmethod.InputMethodManager::class.java); if (show) m.showSoftInput(edit, 0) else m.hideSoftInputFromWindow(windowToken, 0) }
    override fun back(): Boolean { if (!lost()) return false; a.home(); return true }
    private fun lost() = Library.group(set) == null // 등록된 사진이 하나도 없어 묶음이 사라짐
    private fun done() {
        if (lost()) { a.home(); a.pickZip(); return }
        if (edit.text.isBlank()) return a.say("이름을 쓰기")
        Library.rename(set, edit.text.toString()); a.goBack()
    }
    override fun shown() { Importer.listener = { update() }; update() }
    override fun hidden() { Importer.listener = null; keys(false) }
    private fun update() {
        val s = Importer.of(set); val run = s?.running == true; val ids = Library.group(set)?.ids.orEmpty()
        note.text = progressText(s, ids.size); bar.visibility = if (run) View.VISIBLE else View.GONE
        if (run) bar.value = if (s!!.total > 0) s.done / s.total.toFloat() else 0f
        val first = ids.take(3)
        if (first != seen) {
            seen = first; tiles.removeAllViews()
            for (i in 0..2) { val im = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; round(16) }; tiles.put(im, 0, dp(146), 1f, left = if (i == 0) 0 else 10)
                first.getOrNull(i)?.let { id -> im.setBackgroundColor(C.rail); pool.execute { val t = Library.thumb(id); im.post { im.setImageBitmap(t) } } } }
        }
        val ok = lost() || edit.text.isNotBlank()
        save.text = if (lost()) "다른 ZIP 고르기" else "저장"
        save.box(if (ok) C.btn else C.rail, 16, press = true); save.setTextColor(if (ok) Color.WHITE else C.sub)
    }
}

/** 등록 상황을 한 줄로 */
fun progressText(s: Importer.State?, count: Int): String = when {
    s == null -> "사진 ${count}장"
    s.running && s.total == 0 -> if (s.readMb > 0) "${s.from} 읽는 중 ${s.readMb}MB" else "준비 중"
    s.running -> "포즈 찾는 중 ${s.done}/${s.total}"
    else -> listOfNotNull(s.error, if (s.added > 0 || s.error == null) "${s.added}장 등록" else null, if (s.noPose > 0) "포즈 안 보이는 ${s.noPose}장 제외" else null,
        if (s.same > 0) "이미 있는 ${s.same}장" else null, if (s.broken > 0) "깨진 ${s.broken}장" else null).joinToString(", ")
}

/** 묶음 하나 안의 사진들 */
class SetScreen(a: MainActivity, private val set: String) : Screen(a) {
    private val title = a.text("", 28, serif = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val note = a.text("", 15, C.sub)
    private val bar = Bar(a).apply { color = C.clay }
    private val left = a.button("사진 추가", false) { if (running()) Importer.cancel() else more() }
    private val start = a.button("이 묶음으로 시작", true) { a.startCamera(set) }
    private val wipe = a.icon(R.drawable.ic_trash, "묶음 삭제") { askWipe() }
    private val pen = a.icon(R.drawable.ic_edit, "이름 바꾸기", C.sub) { a.open(NameScreen(a, set)) }
    private val grid = GridView(a)
    private var list: List<Photo> = emptyList(); private var seen = -1
    private val pool = Executors.newFixedThreadPool(2)
    private val ui = Handler(Looper.getMainLooper())

    init {
        setBackgroundColor(C.bg)
        val col = a.column(); put(col, MATCH, MATCH)
        val head = a.row(); col.put(head, MATCH, dp(52))
        head.put(a.icon(R.drawable.ic_back, "뒤로") { a.goBack() }.apply { translationX = -dp(14).toFloat() }, dp(48), dp(48))
        head.put(View(a), 0, 1, 1f); head.put(wipe.apply { translationX = dp(12).toFloat() }, dp(48), dp(48))
        val name = a.row(); col.put(name, MATCH, dp(48))
        name.addView(title, LinearLayout.LayoutParams(WRAP, WRAP, 0f)); title.maxWidth = resources.displayMetrics.widthPixels - dp(40 + 52); name.put(pen, dp(48), dp(48), left = 2)
        col.put(note, MATCH, WRAP, top = 2); col.put(bar, MATCH, dp(16), top = 8)
        grid.apply {
            numColumns = 3; horizontalSpacing = dp(10); verticalSpacing = dp(10); stretchMode = GridView.STRETCH_COLUMN_WIDTH
            isVerticalScrollBarEnabled = false; selector = android.graphics.drawable.ColorDrawable(0); adapter = Tiles()
            setOnItemClickListener { _, _, i, _ -> list.getOrNull(i)?.let { a.open(PhotoScreen(a, set, it)) } }
        }
        col.put(grid, MATCH, 0, 1f, 16)
        val low = a.row(); col.put(low, MATCH, dp(56), top = 16)
        low.put(left, 0, MATCH, 1f); low.put(start, 0, MATCH, 2f, left = 10)
    }
    private fun running() = Importer.of(set)?.running == true
    override fun shown() { Importer.listener = { update() }; update() }
    override fun hidden() { Importer.listener = null }

    private fun update() {
        val g = Library.group(set); val s = Importer.of(set); val run = running()
        if (Library.version != seen) { seen = Library.version; val now = Library.of(set); if (now.map { it.id } != list.map { it.id }) { list = now; (grid.adapter as BaseAdapter).notifyDataSetChanged() } }
        if (g != null) title.text = g.name
        bar.visibility = if (run) View.VISIBLE else View.GONE
        if (run) bar.value = if (s!!.total > 0) s.done / s.total.toFloat() else 0f
        note.text = progressText(s, list.size)
        left.text = if (run) "멈추기" else "사진 추가"
        val on = list.isNotEmpty()
        start.box(if (on) C.btn else C.rail, 16, press = true); start.setTextColor(if (on) Color.WHITE else C.sub)
        wipe.visibility = if (g != null && !run) View.VISIBLE else View.INVISIBLE; pen.visibility = if (g != null) View.VISIBLE else View.INVISIBLE
    }
    private fun more() { AlertDialog.Builder(a).setItems(arrayOf("ZIP 파일", "갤러리")) { _, i -> if (i == 0) a.pickZip(set) else a.pickPhotos(set) }.show() }
    private fun askWipe() {
        AlertDialog.Builder(a).setMessage("\"${title.text}\" 묶음(${list.size}장)을 지울까? 원본은 그대로")
            .setPositiveButton("삭제") { _, _ -> Library.drop(set); a.home() }.setNegativeButton("취소", null).show()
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
class PhotoScreen(a: MainActivity, set: String, p: Photo) : Screen(a) {
    private val close = a.icon(R.drawable.ic_close, "닫기") { a.goBack() }.apply { box(C.bg, 24, press = true) }
    private val del = a.button("삭제", false) { Importer.clearNote(set); Library.unlink(set, p.id); if (Library.group(set) == null) a.home() else a.goBack() }.apply { setPadding(dp(28), 0, dp(28), 0) }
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
        three.isClickable = true; three.box(Color.WHITE, 20, C.line, true); three.setOnClickListener { a.home() }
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
    override fun shown() { count.text = "묶음 ${Library.sets.size}개, ${Library.photos.size}장" }
}
