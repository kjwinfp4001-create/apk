package com.example.infiniteplay

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.graphics.drawable.ColorDrawable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.UUID
import kotlin.math.roundToInt

/** 재생목록 화면들: 모음, 안(순서 바꾸기·이어서 재생), 만들기 */
class Playlists(private val a: MainActivity) {
    private val listLive = ArrayList<Pair<TextView, () -> String>>()
    private val oneLive = ArrayList<Pair<TextView, () -> String>>()

    // 안
    private var openId: String? = null
    private lateinit var oneTitle: TextView
    private lateinit var oneCut: View
    private lateinit var oneEdit: TextView
    private lateinit var oneBody: LinearLayout
    private lateinit var oneScroll: ScrollView
    private lateinit var songs: LinearLayout
    private var oneKey: Any? = null
    private var dragging = false

    // 만들기
    private var editId: String? = null
    private var picks: List<String> = emptyList()
    private lateinit var editTitle: TextView
    private lateinit var input: EditText
    private lateinit var files: LinearLayout
    private lateinit var allBtn: TextView
    private lateinit var doneBtn: TextView

    val one: View = buildOne()
    val edit: View = buildEdit()

    /** 뒤로 가기를 여기서 처리했으면 true */
    fun back(): Boolean = when (View.VISIBLE) {
        edit.visibility -> { if (Store.plist(editId) != null) a.show(one) else a.openList(true); true }
        one.visibility -> { a.openList(true); true }
        else -> false
    }

    /** 흐르는 시간은 0.1초마다 글자만 바꾼다 */
    fun tick() {
        for ((v, f) in listLive + oneLive) {
            val t = f()
            if (v.text.toString() != t) v.text = t
        }
    }

    fun refresh() {
        val p = Store.plist(openId)
        if (p == null) { if (one.visibility == View.VISIBLE) a.openList(true); return }
        if (dragging) return
        val here = a.queueKey() == p.id
        val key = listOf(p, Store.list(p.id), here && a.going(), a.place(p.id)?.song, a.cut)
        if (key != oneKey) {
            oneKey = key
            drawOne(p)
        }
    }

    // ───────── 빼기 ─────────

    fun songIds(): List<String> = Store.plist(openId)?.songs ?: emptyList()

    fun dropSongs(ids: Set<String>) {
        Store.plist(openId)?.let { Store.putPlist(it.copy(songs = it.songs - ids)) }
    }

    fun paintCut(on: Boolean, can: Boolean) {
        oneCut.visibility = if (!on && can) View.VISIBLE else View.GONE
        oneEdit.text = if (on) "취소" else "편집"
    }

    // ───────── 모음 ─────────

    fun clearLists() = listLive.clear()

    private fun spot(p: Plist, at: Place) = "${p.songs.indexOf(at.song) + 1}번째 곡 ${clock(at.pos)}"

    private fun line(p: Plist): String {
        val at = a.place(p.id) ?: return "${p.songs.size}곡, ${clock(Store.list(p.id).sumOf { it.dur })}"
        return if (a.queueKey() == p.id && a.going()) spot(p, at) + " 재생 중" else "${p.songs.size}곡, ${spot(p, at)}부터"
    }

    fun drawLists(rows: LinearLayout) {
        val all = Store.plists()
        if (all.isEmpty()) {
            rows.addView(a.words("재생목록을 만들어 보세요", 17f, Ui.MUTED).apply { gravity = Gravity.CENTER }, a.lp(-1, -2, t = 120))
            return
        }
        for (p in all) {
            val on = a.queueKey() == p.id
            val going = on && a.going()
            val box = a.row().apply {
                background = a.press(ColorDrawable(if (on) Ui.AMBER else Ui.DARK))
                setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10))
                isFocusable = true
                setOnClickListener { if (a.cut != null) a.flip(p.id) else open(p.id) }
                setOnLongClickListener { if (a.cut != null) a.flip(p.id) else menu(p); true }
            }
            val label = a.col().apply {
                setBackgroundColor(if (on) Ui.CREAM else Ui.PALE)
                setPadding(a.dp(14), 0, a.dp(14), 0)
                gravity = Gravity.CENTER_VERTICAL
            }
            label.addView(a.words(p.name, 24f, Ui.DARK, face = a.font).apply { ellipsize = TextUtils.TruncateAt.END; setSingleLine() })
            val sub = a.words(line(p), 15f, if (on) 0xFF6B4508.toInt() else 0xFF2C4F4B.toInt())
            listLive += sub to { line(p) }
            label.addView(sub, a.lp(-2, -2, t = 3))
            box.addView(label, a.lp(0, 72, 1f))
            val c = a.cut
            if (c != null) box.addView(a.check(p.id in c, on), a.lp(32, 32, l = 14, r = 6))
            else box.addView(a.icon(if (going) R.drawable.ic_pause else R.drawable.ic_play, "${p.name} ${if (going) "일시정지" else "재생"}",
                if (on) Ui.DARK else Ui.CARD) { if (p.songs.isEmpty()) open(p.id) else a.resume(p.id) }
                .apply { setColorFilter(if (on) Ui.AMBER else Ui.LIGHT) }, a.lp(60, 72, l = 10))
            rows.addView(box, a.lp(-1, -2, t = 4, b = 8))
        }
    }

    // ───────── 안 ─────────

    fun open(id: String) {
        openId = id
        oneKey = null
        refresh()
        oneScroll.scrollTo(0, 0)
        a.show(one)
    }

    private fun backBtn() = a.icon(R.drawable.ic_back, "뒤로", Ui.CARD) { back() }

    private fun buildOne(): View {
        val p = a.col().apply { setPadding(0, a.dp(14), 0, 0) }
        val head = a.row().apply { setPadding(a.dp(24), 0, a.dp(24), 0) }
        head.addView(backBtn(), a.lp(48, 48))
        oneTitle = a.words("", 28f, Ui.LIGHT, face = a.font).apply { ellipsize = TextUtils.TruncateAt.END; setSingleLine() }
        head.addView(oneTitle, a.lp(0, -2, 1f, l = 12, r = 12))
        oneCut = a.icon(R.drawable.ic_trash, "삭제", Ui.CARD) { a.startCut() }
        head.addView(oneCut, a.lp(48, 48, r = 8))
        oneEdit = a.button("편집", 16f, Ui.LIGHT, ColorDrawable(Ui.CARD)) { if (a.cut != null) a.endCut() else Store.plist(openId)?.let { menu(it) } }.apply { setPadding(a.dp(16), 0, a.dp(16), 0) }
        head.addView(oneEdit, a.lp(-2, 48))
        p.addView(head, a.lp(-1, 48))
        oneBody = a.col().apply { setPadding(a.dp(24), a.dp(10), a.dp(24), a.dp(24)) }
        oneScroll = ScrollView(a).apply { addView(oneBody) }
        p.addView(oneScroll, a.lp(-1, 0, 1f, t = 8))
        songs = a.col()
        return p
    }

    private fun drawOne(p: Plist) {
        oneTitle.text = p.name
        oneBody.removeAllViews()
        oneLive.clear()
        songs = a.col()
        val all = Store.list(p.id)
        val at = a.place(p.id)
        val here = a.queueKey() == p.id
        val going = here && a.going()
        if (all.isNotEmpty() && a.cut == null) {
            val top = a.row()
            if (at != null) {
                val big = a.col().apply {
                    gravity = Gravity.CENTER
                    background = a.press(ColorDrawable(Ui.AMBER))
                    isFocusable = true
                    setOnClickListener { a.resume(p.id) }
                }
                big.addView(a.words(if (going) "일시정지" else "이어서 재생", 19f, Ui.DARK), a.lp(-2, -2))
                val f = { a.place(p.id)?.let { spot(p, it) + if (going) "" else "부터" } ?: "" }
                val sub = a.words(f(), 15f, 0xFF4A2F04.toInt())
                oneLive += sub to f
                big.addView(sub, a.lp(-2, -2, t = 1))
                top.addView(big, a.lp(0, -1, 1f, r = 10))
                top.addView(a.button("처음부터", 17f, Ui.LIGHT, a.edge(EDGE)) { a.play(p.id, all[0].id) }, a.lp(104, -1))
            } else top.addView(a.button("처음부터 재생", 19f, Ui.DARK, ColorDrawable(Ui.AMBER)) { a.play(p.id, all[0].id) }, a.lp(-1, -1))
            oneBody.addView(top, a.lp(-1, 76, b = 18))
        }
        all.forEachIndexed { i, s -> songs.addView(songRow(p, i, s, at?.song == s.id), a.lp(-1, 60, b = 8)) }
        oneBody.addView(songs, a.lp(-1, -2))
        if (a.cut == null) oneBody.addView(a.button("곡 담기", 17f, Ui.LIGHT, a.edge(EDGE)) { openEdit(p.id) }, a.lp(-1, 52, t = 10))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun songRow(p: Plist, i: Int, s: Item, on: Boolean): View {
        val ink = if (on) Ui.DARK else Ui.MUTED
        val r = a.row().apply {
            background = a.press(ColorDrawable(if (on) Ui.AMBER else Ui.DARK))
            setPadding(a.dp(8), 0, a.dp(4), 0)
            isFocusable = true
            setOnClickListener {
                if (a.cut != null) a.flip(s.id)
                else if (a.queueKey() == p.id && a.song() == s.id) { if (!a.going()) a.toggle() }
                else if (a.place(p.id)?.song == s.id) a.resume(p.id)
                else a.play(p.id, s.id)
            }
            setOnLongClickListener {
                if (a.cut != null) a.flip(s.id)
                else AlertDialog.Builder(a).setTitle(s.name).setItems(arrayOf("이름 바꾸기", "이 재생목록에서 빼기")) { _, w ->
                    if (w == 0) a.askName(s)
                    else Store.plist(p.id)?.let { Store.putPlist(it.copy(songs = it.songs - s.id)) }
                }.setNegativeButton("닫기", null).show()
                true
            }
        }
        val label = a.row().apply {
            setBackgroundColor(if (on) Ui.CREAM else Ui.PALE)
            setPadding(a.dp(12), 0, a.dp(12), 0)
        }
        label.addView(a.words("${i + 1}", 21f, 0xFF4F5F55.toInt(), face = a.font), a.lp(-2, -2, r = 10))
        label.addView(a.words(s.name, 21f, Ui.DARK, face = a.font).apply { ellipsize = TextUtils.TruncateAt.MIDDLE; setSingleLine() }, a.lp(0, -2, 1f))
        r.addView(label, a.lp(0, 44, 1f))
        a.cut?.let { c ->
            r.addView(a.check(s.id in c, on), a.lp(32, 32, l = 12, r = 8))
            return r
        }
        val f = { clock(if (on) a.place(p.id)?.pos ?: 0L else s.dur) }
        val time = a.words(f(), 16f, ink)
        if (on) oneLive += time to f
        r.addView(time, a.lp(-2, -2, l = 10))
        r.addView(ImageView(a).apply {
            setImageResource(R.drawable.ic_grip)
            setColorFilter(ink)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "끌어서 순서 바꾸기"
            setOnTouchListener(Drag(r, i, p.id))
        }, a.lp(48, 52))
        return r
    }

    /** ≡ 를 잡고 끌면 다른 곡들이 비켜 주고, 놓으면 순서를 저장한다 */
    private inner class Drag(private val row: View, private val from: Int, private val id: String) : View.OnTouchListener {
        private val pitch = a.dp(68).toFloat()
        private var start = 0f
        private var raw = 0f
        private var to = from
        private val auto = object : Runnable {
            override fun run() {
                val l = IntArray(2)
                oneScroll.getLocationOnScreen(l)
                val by = if (raw < l[1] + a.dp(60)) -a.dp(6) else if (raw > l[1] + oneScroll.height - a.dp(60)) a.dp(6) else 0
                if (by != 0) { oneScroll.scrollBy(0, by); move() }
                row.postDelayed(this, 16)
            }
        }

        private fun y(): Float {
            val l = IntArray(2)
            songs.getLocationOnScreen(l)
            return raw - l[1]
        }

        private fun move() {
            val dy = y() - start
            row.translationY = dy
            to = (from + (dy / pitch).roundToInt()).coerceIn(0, songs.childCount - 1)
            for (j in 0 until songs.childCount) if (j != from) songs.getChildAt(j).translationY = when (j) {
                in from + 1..to -> -pitch
                in to until from -> pitch
                else -> 0f
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            raw = e.rawY
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = true
                    v.parent.requestDisallowInterceptTouchEvent(true)
                    start = y()
                    row.translationZ = a.dp(8).toFloat()
                    row.postDelayed(auto, 200)
                }
                MotionEvent.ACTION_MOVE -> move()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                    row.removeCallbacks(auto)
                    dragging = false
                    val moved = e.actionMasked == MotionEvent.ACTION_UP && to != from
                    // 손을 떼는 처리가 끝난 뒤에 다시 그린다 (처리 중에 줄을 지우면 앱이 꺼진다)
                    one.post {
                        oneKey = null
                        val p = Store.plist(id)
                        if (moved && p != null) {
                            val l = p.songs.toMutableList()
                            l.add(to, l.removeAt(from))
                            Store.putPlist(p.copy(songs = l))
                        } else refresh()
                    }
                }
            }
            return true
        }
    }

    private fun menu(p: Plist) {
        AlertDialog.Builder(a).setTitle(p.name).setItems(arrayOf("이름·곡 바꾸기", "재생목록 지우기")) { _, i ->
            if (i == 0) openEdit(p.id)
            else AlertDialog.Builder(a).setTitle("\"${p.name}\" 지울까요?").setMessage("파일은 그대로 남아요")
                .setPositiveButton("지우기") { _, _ -> Store.dropPlist(p.id) }
                .setNegativeButton("취소", null).show()
        }.setNegativeButton("닫기", null).show()
    }

    /** '전체 파일'에서 꾹 눌러 바로 담기 */
    fun askAdd(s: Item) {
        val all = Store.plists()
        AlertDialog.Builder(a).setTitle("어디에 담을까요?").setItems((all.map { it.name } + "새 재생목록").toTypedArray()) { _, i ->
            val p = all.getOrNull(i)
            when {
                p == null -> openEdit(null, listOf(s.id))
                s.id in p.songs -> a.say("이미 있는 곡")
                else -> { Store.putPlist(p.copy(songs = p.songs + s.id)); a.say("${p.name}에 담음") }
            }
        }.setNegativeButton("닫기", null).show()
    }

    // ───────── 만들기 ─────────

    fun openEdit(id: String?, start: List<String> = emptyList()) {
        if (Store.ordered().isEmpty()) return a.say("먼저 파일을 추가하세요")
        val p = Store.plist(id)
        editId = p?.id
        picks = p?.songs ?: start
        editTitle.text = if (p == null) "새 재생목록" else "재생목록 편집"
        input.setText(p?.name ?: "")
        input.hint = "재생목록 ${Store.plists().size + 1}"
        drawFiles()
        a.show(edit)
    }

    private fun buildEdit(): View {
        val p = a.col().apply { setPadding(0, a.dp(14), 0, 0) }
        val head = a.row().apply { setPadding(a.dp(24), 0, a.dp(24), 0) }
        head.addView(backBtn(), a.lp(48, 48))
        editTitle = a.words("", 28f, Ui.LIGHT, face = a.font)
        head.addView(editTitle, a.lp(0, -2, 1f, l = 12))
        p.addView(head, a.lp(-1, 48))
        p.addView(a.words("이름", 16f, Ui.MUTED), a.lp(-1, -2, l = 24, t = 18, r = 24, b = 8))
        input = EditText(a).apply {
            setBackgroundColor(Ui.CREAM)
            setTextColor(Ui.DARK)
            setHintTextColor(0xFF6F6A58.toInt())
            typeface = a.font
            textSize = 25f
            contentDescription = "재생목록 이름"
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(InputFilter.LengthFilter(30))
            setPadding(a.dp(16), 0, a.dp(16), 0)
        }
        p.addView(input, a.lp(-1, 60, l = 24, r = 24))
        val mid = a.row().apply { setPadding(a.dp(24), 0, a.dp(24), 0) }
        mid.addView(a.words("담을 곡", 16f, Ui.MUTED), a.lp(0, -2, 1f))
        allBtn = a.button("", 16f, Ui.AMBER, ColorDrawable(0)) {
            val all = Store.ordered().map { it.id }
            picks = if (picks.containsAll(all)) emptyList() else picks + (all - picks.toSet())
            drawFiles()
        }.apply { setPadding(a.dp(8), 0, 0, 0) }
        mid.addView(allBtn, a.lp(-2, 48))
        p.addView(mid, a.lp(-1, 48, t = 8))
        files = a.col().apply { setPadding(a.dp(24), 0, a.dp(24), a.dp(8)) }
        p.addView(ScrollView(a).apply { addView(files) }, a.lp(-1, 0, 1f))
        doneBtn = a.button("", 19f, Ui.DARK, ColorDrawable(Ui.AMBER)) { done() }
        p.addView(doneBtn, a.lp(-1, 64, l = 24, t = 12, r = 24, b = 20))
        return p
    }

    private fun drawFiles() {
        files.removeAllViews()
        for (s in Store.ordered()) {
            val n = picks.indexOf(s.id)
            val on = n >= 0
            val r = a.row().apply {
                background = a.press(ColorDrawable(if (on) Ui.CARD else Ui.DARK))
                setPadding(a.dp(16), 0, a.dp(16), 0)
                isFocusable = true
                contentDescription = "${s.name} ${if (on) "${n + 1}번째로 담음" else "안 담음"}"
                setOnClickListener {
                    picks = if (on) picks - s.id else picks + s.id
                    drawFiles()
                }
            }
            r.addView(a.words(if (on) "${n + 1}" else "", 20f, Ui.DARK, face = a.font).apply {
                gravity = Gravity.CENTER
                background = if (on) ColorDrawable(Ui.AMBER) else a.edge(EDGE)
            }, a.lp(32, 32))
            r.addView(a.words(s.name, 21f, Ui.LIGHT, face = a.font).apply { ellipsize = TextUtils.TruncateAt.MIDDLE; setSingleLine() }, a.lp(0, -2, 1f, l = 14, r = 10))
            r.addView(a.words(clock(s.dur), 16f, 0xFFC4DEDA.toInt()))
            files.addView(r, a.lp(-1, 60, b = 8))
        }
        allBtn.text = if (picks.containsAll(Store.ordered().map { it.id })) "모두 빼기" else "모두 고르기"
        doneBtn.text = "${picks.size}곡으로 ${if (editId == null) "만들기" else "저장"}"
        doneBtn.alpha = if (picks.isEmpty()) 0.5f else 1f
    }

    private fun done() {
        if (picks.isEmpty()) return a.say("곡을 고르세요")
        val name = input.text.toString().trim().ifEmpty { Store.plist(editId)?.name ?: input.hint.toString() }
        val id = editId ?: UUID.randomUUID().toString()
        Store.putPlist(Plist(id, name, picks))
        open(id)
    }

    private companion object {
        const val EDGE = 0xFF8DB8B2.toInt()
    }
}
