package com.example.infiniteplay

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlin.concurrent.thread

object Ui {
    const val BG = 0xFF123C3A.toInt()
    const val DARK = 0xFF0A2423.toInt()
    const val CARD = 0xFF1C504D.toInt()
    const val AMBER = 0xFFF0A93B.toInt()
    const val CREAM = 0xFFFFF4DC.toInt()
    const val LIGHT = 0xFFEAF4F1.toInt()
    const val MUTED = 0xFFB4D3CE.toInt()
    const val PALE = 0xFFCFE3DF.toInt()
    const val RED = 0xFFC23B26.toInt()
}

class MainActivity : Activity() {
    private var future: ListenableFuture<MediaController>? = null
    var ctl: MediaController? = null
        private set
    lateinit var font: Typeface
        private set
    private lateinit var deck: DeckView
    private lateinit var playPage: View
    private lateinit var listPage: View
    private lateinit var rows: LinearLayout
    private lateinit var playBtn: ImageButton
    private lateinit var timerBtn: ImageButton
    private lateinit var timerText: TextView
    private lateinit var oneBtn: TextView
    private lateinit var allBtn: TextView
    private lateinit var tabList: TextView
    private lateinit var tabPlay: TextView
    private lateinit var title: TextView
    private lateinit var addBtn: TextView
    private lateinit var allTab: TextView
    private lateinit var myTab: TextView
    private lateinit var nav: View
    lateinit var pl: Playlists
        private set
    private var mine = false // 목록 화면에서 '재생목록' 쪽을 보는 중
    private lateinit var cutBtn: ImageButton
    private lateinit var cutBar: View
    private lateinit var cutAll: TextView
    private lateinit var cutGo: TextView

    /** 삭제할 것 고르는 중이면 고른 것들, 아니면 null */
    var cut: Set<String>? = null
        private set
    private var lapText: TextView? = null
    private val bars = HashMap<String, Pair<TextView, View>>()
    private var drawnFor: Any? = null
    private val main = Handler(Looper.getMainLooper())
    private val onStore: () -> Unit = { syncQueue(); refresh() }
    private val onLive: () -> Unit = { refresh() }
    private val tick = object : Runnable {
        override fun run() {
            clockTick()
            main.postDelayed(this, 100)
        }
    }
    private val events = object : Player.Listener {
        override fun onEvents(p: Player, e: Player.Events) = refresh()
    }

    fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Store.init(this)
        font = resources.getFont(R.font.dohyeon)
        setContentView(build())
        openList()
        if (Store.ordered().isNotEmpty()) show(playPage)
    }

    override fun onStart() {
        super.onStart()
        Store.listeners += onStore
        Live.listeners += onLive
        Conv.listeners += onLive
        val f = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlayService::class.java))).buildAsync()
        future = f
        f.addListener({
            ctl = try { f.get() } catch (e: Exception) { null }
            ctl?.addListener(events)
            syncQueue()
            refresh()
        }, mainExecutor)
        refresh()
        main.post(tick)
    }

    override fun onStop() {
        main.removeCallbacks(tick)
        Store.listeners -= onStore
        Live.listeners -= onLive
        Conv.listeners -= onLive
        ctl = null
        future?.let { MediaController.releaseFuture(it) }
        future = null
        super.onStop()
    }

    @Deprecated("뒤로 가기")
    override fun onBackPressed() {
        if (cut != null) return endCut()
        if (pl.back()) return
        if (listPage.visibility == View.VISIBLE && Store.ordered().isNotEmpty()) show(playPage)
        else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ───────── 재생 ─────────

    private fun mode() = if (Store.one) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_ALL

    fun queueKey(): String? = ctl?.currentMediaItem?.mediaId?.let { keyOf(it) }
    fun song(): String? = ctl?.currentMediaItem?.mediaId?.let { songOf(it) }
    fun going(): Boolean = ctl?.let { it.mediaItemCount > 0 && it.playWhenReady && it.playbackState != Player.STATE_IDLE } == true

    /** 목록의 지금 자리. 듣는 중이면 살아 있는 값, 아니면 적어 둔 값 */
    fun place(key: String): Place? {
        val c = ctl
        return if (c != null && queueKey() == key) Place(song()!!, c.currentPosition, Live.laps) else Store.place(key)
    }

    /** 고른 곡부터 시작하는 순서로 큐를 만든다 */
    fun play(key: String, id: String, pos: Long = 0, laps: Int = 1) {
        val c = ctl ?: return
        val all = Store.list(key).map { it.id }
        val at = all.indexOf(id)
        if (at < 0) return
        queueKey()?.let { k -> Store.setPlace(k, place(k)!!) } // 듣던 목록의 자리를 적어 두고
        if (c.repeatMode != mode()) c.repeatMode = mode()
        Live.startLaps = laps
        val end = Store.find(id)!!.dur
        c.setMediaItems(line(key, all, at), 0, if (end > 0 && pos > end - 500) 0L else pos)
        c.prepare()
        c.play()
    }

    /** 이어 듣기: 적어 둔 곡·위치·바퀴 수에서 다시 */
    fun resume(key: String) {
        if (queueKey() == key) return toggle()
        val p = Store.place(key)
        if (p != null) play(key, p.song, p.pos, p.laps)
        else Store.list(key).firstOrNull()?.let { play(key, it.id) }
    }

    fun toggle() {
        val c = ctl ?: return
        when {
            c.mediaItemCount == 0 -> {
                val key = if (Store.list(Store.cur).isEmpty()) ALL else Store.cur
                if (Store.list(key).isEmpty()) pick() else resume(key)
            }
            going() -> c.pause()
            else -> {
                if (c.playbackState == Player.STATE_IDLE) c.prepare()
                c.play()
            }
        }
    }

    /** '전체 파일'에서 누른 곡. 듣던 곡이면 이어서 */
    private fun playRow(it: Item) {
        if (queueKey() == ALL && song() == it.id) { if (!going()) toggle() }
        else {
            val p = Store.place(ALL)
            if (p?.song == it.id) play(ALL, it.id, p.pos, p.laps) else play(ALL, it.id)
        }
        show(playPage)
    }

    private fun step(by: Int) {
        val c = ctl ?: return
        val n = c.mediaItemCount
        when {
            n == 0 -> toggle()
            n == 1 || (by < 0 && c.currentPosition > 3000) -> c.seekTo(0)
            else -> c.seekToDefaultPosition((c.currentMediaItemIndex + by + n) % n)
        }
    }

    fun setOne(one: Boolean) {
        Store.one = one
        ctl?.repeatMode = mode()
        refresh()
    }

    /** 목록이 바뀌면 재생을 끊지 않고 큐만 맞춘다 */
    private fun syncQueue() {
        val c = ctl ?: return
        val n = c.mediaItemCount
        val key = queueKey() ?: return
        val i = c.currentMediaItemIndex
        val have = (0 until n).map { songOf(c.getMediaItemAt((i + it) % n).mediaId) } // 지금 곡부터 한 바퀴
        val want = Store.list(key).map { it.id }
        val at = want.indexOf(have[0])
        when {
            want.isEmpty() -> { c.stop(); c.clearMediaItems() }
            at < 0 -> { // 듣던 곡이 빠짐 → 다음 곡으로
                val next = want.indexOf(have.firstOrNull { it in want } ?: want[0])
                c.setMediaItems(line(key, want, next), 0, 0L)
                c.prepare()
            }
            have != want.drop(at) + want.take(at) -> { // 지금 곡은 그대로 두고 나머지만 다시 줄 세운다
                if (i + 1 < n) c.removeMediaItems(i + 1, n)
                if (i > 0) c.removeMediaItems(0, i)
                c.addMediaItems(line(key, want, at).drop(1))
            }
        }
    }

    /** at번째 곡부터 한 바퀴 도는 순서 */
    private fun line(key: String, songs: List<String>, at: Int) =
        (songs.drop(at) + songs.take(at)).map { MediaItem.Builder().setMediaId(mid(key, it)).build() }

    // ───────── 화면 갱신 ─────────

    private fun now(): Item? = Store.find(song()) ?: Store.find(Store.place(Store.cur)?.song)
        ?: Store.list(Store.cur).firstOrNull() ?: Store.ordered().firstOrNull()

    private fun clockTick() {
        val c = ctl
        val on = c != null && c.mediaItemCount > 0
        val d = if (on) c!!.duration.takeIf { it != C.TIME_UNSET && it > 0 } else null
        deck.time(if (on) c!!.currentPosition else Store.place(Store.cur)?.pos ?: 0L, d ?: now()?.dur ?: 0L)
        pl.tick()
        val left = Live.sleepAt - System.currentTimeMillis()
        val t = if (Live.sleepAt > 0 && left > 0) "${clock(left)} 뒤 꺼짐" else ""
        if (timerText.text.toString() != t) timerText.text = t
    }

    private fun refresh() {
        val c = ctl
        val cur = now()
        val on = c != null && c.mediaItemCount > 0
        val laps = if (on) Live.laps else Store.place(Store.cur)?.laps ?: 0
        val key0 = queueKey() ?: Store.cur
        title.text = Store.plist(key0)?.let { p -> "${p.name} ${p.songs.indexOf(cur?.id) + 1}/${p.songs.size}" } ?: getString(R.string.app_name)
        deck.title = cur?.name ?: "파일을 추가하세요"
        deck.side = if (cur?.video == true) "영상" else "A면"
        deck.laps = laps
        deck.spin = c?.isPlaying == true
        val going = going()
        playBtn.setImageResource(if (going) R.drawable.ic_pause else R.drawable.ic_play)
        playBtn.contentDescription = if (going) "일시정지" else "재생"
        paintMode(oneBtn, Store.one)
        paintMode(allBtn, !Store.one)
        val timed = Live.sleepAt > 0
        timerBtn.background = press(ColorDrawable(if (timed) Ui.AMBER else Ui.CARD))
        timerBtn.imageTintList = ColorStateList.valueOf(if (timed) Ui.DARK else Ui.LIGHT)
        clockTick()

        paintCut()
        val key = listOf(Store.ordered(), if (on) cur?.id else null, Conv.state.keys.toList(), mine, cut,
            if (mine) listOf(Store.plists(), queueKey(), going) else null)
        if (key != drawnFor) {
            drawnFor = key
            drawRows(if (on) cur?.id else null)
        }
        pl.refresh()
        lapText?.text = "${laps}바퀴"
        for ((id, v) in bars) {
            val p = Conv.state[id] ?: continue
            v.first.text = if (p < 0) "대기 중" else "변환 $p%"
            (v.second.layoutParams as LinearLayout.LayoutParams).weight = p.coerceAtLeast(0).toFloat()
            v.second.requestLayout()
        }
    }

    private fun paintMode(v: TextView, on: Boolean) {
        v.background = press(if (on) ColorDrawable(Ui.LIGHT) else edge(0xFF4C7F7A.toInt()))
        v.setTextColor(if (on) Ui.DARK else Ui.LIGHT)
        v.isSelected = on
    }

    fun show(page: View) {
        for (p in listOf(playPage, listPage, pl.one, pl.edit)) p.visibility = if (p === page) View.VISIBLE else View.GONE
        val was = cut != null
        cut = null
        nav.visibility = if (page === pl.edit) View.GONE else View.VISIBLE
        tabPlay.setTextColor(if (page === playPage) Ui.AMBER else 0xFFA5C9C3.toInt())
        tabList.setTextColor(if (page !== playPage) Ui.AMBER else 0xFFA5C9C3.toInt())
        if (page !== pl.edit) getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(page.windowToken, 0)
        if (was) refresh() else paintCut()
    }

    // ───────── 삭제 ─────────

    private fun cuttable(): List<String> = when {
        pl.one.visibility == View.VISIBLE -> pl.songIds()
        mine -> Store.plists().map { it.id }
        else -> Store.ordered().map { it.id }.filter { it !in Conv.state }
    }

    fun startCut() {
        cut = emptySet()
        refresh()
    }

    fun endCut() {
        cut = null
        refresh()
    }

    fun flip(id: String) {
        val c = cut ?: return
        if (id !in cuttable()) return say("변환 중이라 지금은 못 지움")
        cut = if (id in c) c - id else c + id
        refresh()
    }

    private fun paintCut() {
        val can = cuttable()
        cut = cut?.intersect(can.toSet())
        val c = cut
        val inOne = pl.one.visibility == View.VISIBLE
        cutBar.visibility = if (c != null) View.VISIBLE else View.GONE
        if (pl.edit.visibility != View.VISIBLE) nav.visibility = if (c != null) View.GONE else View.VISIBLE
        cutBtn.visibility = if (c == null && can.isNotEmpty()) View.VISIBLE else View.GONE
        addBtn.text = if (c != null) "취소" else if (mine) "새 재생목록" else "파일 추가"
        pl.paintCut(c != null, can.isNotEmpty())
        if (c == null) return
        cutAll.text = if (c.size == can.size && can.isNotEmpty()) "모두 풀기" else "모두 고르기"
        cutGo.text = "${c.size}개 ${if (inOne) "빼기" else "삭제"}"
        cutGo.alpha = if (c.isEmpty()) 0.5f else 1f
    }

    private fun buildCutBar() = row().apply {
        setPadding(dp(24), dp(12), dp(24), dp(16))
        cutAll = button("", 17f, Ui.LIGHT, edge(0xFF8DB8B2.toInt())) {
            val can = cuttable().toSet()
            cut = if (cut == can) emptySet() else can
            refresh()
        }
        cutGo = button("", 19f, 0xFFFFFFFF.toInt(), ColorDrawable(Ui.RED)) { goCut() }
        addView(cutAll, lp(128, 60, r = 10))
        addView(cutGo, lp(0, 60, 1f))
        visibility = View.GONE
    }

    private fun goCut() {
        val c = cut ?: return
        when {
            c.isEmpty() -> say("지울 것을 고르세요")
            pl.one.visibility == View.VISIBLE -> { pl.dropSongs(c); endCut() }
            mine -> AlertDialog.Builder(this).setTitle("재생목록 ${c.size}개 지울까요?").setMessage("파일은 그대로 남아요")
                .setPositiveButton("지우기") { _, _ -> cut = null; c.forEach { Store.dropPlist(it) }; refresh() }
                .setNegativeButton("취소", null).show()
            else -> askFiles(Store.ordered().filter { it.id in c })
        }
    }

    private fun askFiles(list: List<Item>) {
        val name = if (list.size == 1) list[0].name else "파일 ${list.size}개"
        AlertDialog.Builder(this).setTitle(name).setItems(arrayOf("목록에서만 빼기", "폰에서 파일까지 삭제")) { _, i ->
            val (own, other) = list.partition { Kill.direct(this, it) }
            when {
                i == 0 -> drop(list)
                own.isEmpty() -> askSystem(other)
                else -> AlertDialog.Builder(this).setTitle("폰에서 지울까요?").setMessage("$name\n되돌릴 수 없어요")
                    .setPositiveButton("삭제") { _, _ ->
                        val app = applicationContext
                        thread {
                            val left = own.filter { !Kill.now(app, it) }
                            main.post { drop(own - left.toSet()); askSystem(other + left) }
                        }
                    }.setNegativeButton("취소", null).show()
            }
        }.setNegativeButton("취소", null).show()
    }

    /** 앱이 바로 못 지우는 파일은 안드로이드의 '삭제 허용' 창으로 */
    private fun askSystem(list: List<Item>) {
        val (gone, rest) = list.partition { Kill.gone(this, it) }
        drop(gone)
        val got = if (Build.VERSION.SDK_INT < 30) emptyList() else rest.mapNotNull { i -> Kill.media(this, i)?.let { i.id to it } }
        val no = rest.size - got.size
        if (no > 0) Toast.makeText(this, "${no}개는 여기서 못 지움. '내 파일' 앱에서 지워 주세요", Toast.LENGTH_LONG).show()
        if (got.isEmpty() || Build.VERSION.SDK_INT < 30) return
        asked = got.map { it.first }.toSet()
        try {
            startIntentSenderForResult(MediaStore.createDeleteRequest(contentResolver, got.map { it.second }).intentSender, 3, null, 0, 0, 0)
        } catch (e: Exception) { say("폰에서 못 지움") }
    }

    private fun drop(list: List<Item>) {
        if (list.isEmpty()) return
        cut = null
        list.forEach { Kill.release(this, it) }
        Store.remove(list.map { it.id }.toSet())
        say("${list.size}개 삭제")
    }

    /** 고르는 중에 줄 오른쪽에 붙는 네모 */
    fun check(on: Boolean, amber: Boolean) = ImageView(this).apply {
        background = if (on) ColorDrawable(Ui.RED) else edge(if (amber) Ui.DARK else 0xFF8DB8B2.toInt())
        scaleType = ImageView.ScaleType.CENTER
        if (on) setImageResource(R.drawable.ic_check)
        contentDescription = if (on) "고름" else "안 고름"
    }

    fun openList(lists: Boolean = false) {
        mine = lists
        addBtn.text = if (lists) "새 재생목록" else "파일 추가"
        for ((v, on) in listOf(allTab to !lists, myTab to lists)) {
            v.setTextColor(if (on) Ui.LIGHT else Ui.MUTED)
            v.isSelected = on
            v.background = press(LayerDrawable(arrayOf(ColorDrawable(if (on) Ui.AMBER else Ui.CARD), ColorDrawable(Ui.BG))).apply { setLayerInsetBottom(1, dp(4)) })
        }
        show(listPage)
        refresh()
    }

    fun openPlay() = show(playPage)

    // ───────── 화면 만들기 ─────────

    fun edge(color: Int) = GradientDrawable().apply { setColor(0); setStroke(dp(2), color) }
    fun press(d: android.graphics.drawable.Drawable) =
        RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), d, ColorDrawable(-1))

    fun col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    fun lp(w: Int, h: Int, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
        LinearLayout.LayoutParams(if (w > 0) dp(w) else w, if (h > 0) dp(h) else h, weight).apply { setMargins(dp(l), dp(t), dp(r), dp(b)) }

    fun words(s: String, size: Float, color: Int, bold: Boolean = true, face: Typeface? = null) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        typeface = face ?: if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        includeFontPadding = face == null
        maxLines = 1
    }

    fun button(s: String, size: Float, color: Int, bg: android.graphics.drawable.Drawable, act: () -> Unit) =
        words(s, size, color).apply {
            gravity = Gravity.CENTER
            background = press(bg)
            isFocusable = true
            setOnClickListener { act() }
        }

    fun icon(res: Int, desc: String, color: Int, act: () -> Unit) = ImageButton(this).apply {
        setImageResource(res)
        contentDescription = desc
        background = press(ColorDrawable(color))
        setOnClickListener { act() }
    }

    private fun build(): View {
        val root = col().apply { setBackgroundColor(Ui.BG) }
        val body = FrameLayout(this)
        playPage = buildPlay()
        listPage = buildList()
        body.addView(playPage)
        body.addView(listPage)
        pl = Playlists(this)
        body.addView(pl.one)
        body.addView(pl.edit)
        root.addView(body, lp(-1, 0, 1f))
        val bar = row().apply { setBackgroundColor(Ui.DARK) }
        nav = bar
        tabList = button("목록", 17f, Ui.MUTED, ColorDrawable(0)) { openList(mine) }
        tabPlay = button("재생", 17f, Ui.MUTED, ColorDrawable(0)) { show(playPage) }
        bar.addView(tabList, lp(0, -1, 1f))
        bar.addView(tabPlay, lp(0, -1, 1f))
        cutBar = buildCutBar()
        root.addView(cutBar, lp(-1, -2))
        root.addView(nav, lp(-1, 64))
        return root
    }

    private fun buildPlay(): View {
        val p = col().apply { setPadding(dp(24), dp(14), dp(24), dp(20)) }
        val head = row()
        title = words(getString(R.string.app_name), 28f, Ui.LIGHT, face = font).apply { ellipsize = TextUtils.TruncateAt.END; setSingleLine() }
        head.addView(title, lp(0, -2, 1f, r = 8))
        timerText = words("", 15f, Ui.AMBER)
        head.addView(timerText, lp(-2, -2, r = 12))
        timerBtn = icon(R.drawable.ic_timer, "꺼짐 예약", Ui.CARD) { askTimer() }
        head.addView(timerBtn, lp(48, 48))
        p.addView(head, lp(-1, 48))

        deck = DeckView(this, font)
        deck.onSeek = { ms ->
            val c = ctl
            if (c != null && c.mediaItemCount > 0) c.seekTo(ms)
            else now()?.let { Store.setPlace(Store.cur, Place(it.id, ms, Store.place(Store.cur)?.laps ?: 1)) }
        }
        deck.onName = { now()?.let { askName(it) } }
        p.addView(deck, lp(-1, 0, 1f, t = 14, b = 16))

        val keys = row().apply { gravity = Gravity.CENTER }
        keys.addView(icon(R.drawable.ic_prev, "이전 곡", Ui.CARD) { step(-1) }, lp(64, 64))
        playBtn = icon(R.drawable.ic_play, "재생", Ui.AMBER) { toggle() }
        keys.addView(playBtn, lp(112, 84, l = 24, r = 24))
        keys.addView(icon(R.drawable.ic_next, "다음 곡", Ui.CARD) { step(1) }, lp(64, 64))
        p.addView(keys, lp(-1, 84))

        val modes = row()
        oneBtn = button("한 곡 무한", 17f, Ui.LIGHT, ColorDrawable(0)) { setOne(true) }
        allBtn = button("전체 무한", 17f, Ui.LIGHT, ColorDrawable(0)) { setOne(false) }
        modes.addView(oneBtn, lp(0, -1, 1f, r = 6))
        modes.addView(allBtn, lp(0, -1, 1f, l = 6))
        p.addView(modes, lp(-1, 52, t = 20))
        return p
    }

    private fun buildList(): View {
        val p = col().apply { setPadding(0, dp(14), 0, 0) }
        val head = row().apply { setPadding(dp(24), 0, dp(24), 0) }
        head.addView(words("목록", 28f, Ui.LIGHT, face = font), lp(0, -2, 1f))
        cutBtn = icon(R.drawable.ic_trash, "삭제", Ui.CARD) { startCut() }
        head.addView(cutBtn, lp(48, 48, r = 10))
        addBtn = button("파일 추가", 16f, Ui.DARK, ColorDrawable(Ui.AMBER)) { if (cut != null) endCut() else if (mine) pl.openEdit(null) else pick() }.apply { setPadding(dp(18), 0, dp(18), 0) }
        head.addView(addBtn, lp(-2, 48))
        p.addView(head, lp(-1, 48))
        val tabs = row().apply { setPadding(dp(24), 0, dp(24), 0) }
        allTab = button("전체 파일", 17f, Ui.LIGHT, ColorDrawable(0)) { openList(false) }
        myTab = button("재생목록", 17f, Ui.LIGHT, ColorDrawable(0)) { openList(true) }
        tabs.addView(allTab, lp(0, -1, 1f))
        tabs.addView(myTab, lp(0, -1, 1f))
        p.addView(tabs, lp(-1, 48, t = 12))
        rows = col().apply { setPadding(dp(24), dp(8), dp(24), dp(24)) }
        p.addView(ScrollView(this).apply { addView(rows) }, lp(-1, 0, 1f, t = 8))
        return p
    }

    private fun drawRows(playing: String?) {
        rows.removeAllViews()
        bars.clear()
        lapText = null
        pl.clearLists()
        if (mine) return pl.drawLists(rows)
        val all = Store.ordered()
        if (all.isEmpty()) {
            rows.addView(words("음악이나 영상 파일을 추가하세요", 17f, Ui.MUTED).apply { gravity = Gravity.CENTER; maxLines = 2 }, lp(-1, -2, t = 120))
            return
        }
        val songs = all.filter { !it.video }
        val films = all.filter { it.video }
        if (songs.isNotEmpty()) rows.addView(words("음악", 16f, Ui.MUTED), lp(-1, -2, t = 8, b = 8))
        songs.forEach { rows.addView(songRow(it, it.id == playing), lp(-1, -2, b = 8)) }
        if (films.isNotEmpty()) rows.addView(words("영상", 16f, Ui.MUTED), lp(-1, -2, t = 14, b = 8))
        films.forEach { rows.addView(filmRow(it, it.id == playing), lp(-1, -2, b = 10)) }
    }

    private fun songRow(it: Item, on: Boolean): View {
        val box = col().apply { background = press(ColorDrawable(if (on) Ui.AMBER else Ui.DARK)) }
        val r = row().apply { setPadding(dp(8), dp(8), dp(16), dp(8)) }
        r.addView(words(it.name, 21f, Ui.DARK, face = font).apply {
            setBackgroundColor(if (on) Ui.CREAM else Ui.PALE)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setSingleLine()
        }, lp(0, 44, 1f))
        val side = words(if (on) "" else clock(it.dur), 16f, if (on) Ui.DARK else Ui.MUTED)
        if (on) lapText = side
        cut.let { c -> if (c == null) r.addView(side, lp(-2, -2, l = 14)) else r.addView(check(it.id in c, on), lp(32, 32, l = 14)) }
        box.addView(r)
        if (it.id in Conv.state) box.addView(convBar(it, side), lp(-1, 10, l = 8, r = 8, b = 10))
        tap(box, it)
        return box
    }

    private fun filmRow(it: Item, on: Boolean): View {
        val box = col().apply {
            background = press(ColorDrawable(Ui.CARD))
            setPadding(dp(16), dp(14), dp(14), dp(14))
        }
        val r = row()
        r.addView(words(it.name, 21f, if (on) Ui.AMBER else Ui.LIGHT, face = font).apply {
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setSingleLine()
        }, lp(0, -2, 1f))
        val busy = it.id in Conv.state
        val side = words(clock(it.dur), 16f, if (busy || on) 0xFFFFC469.toInt() else 0xFFC4DEDA.toInt())
        if (on && !busy) lapText = side
        cut.let { c -> if (c == null) r.addView(side, lp(-2, -2, l = 14)) else r.addView(check(it.id in c, false), lp(32, 32, l = 14)) }
        box.addView(r, lp(-1, -2))
        if (busy) box.addView(convBar(it, side), lp(-1, 10, t = 14, b = 2))
        else if (cut == null) {
            val b = row()
            b.addView(button("소리만 재생", 16f, Ui.DARK, ColorDrawable(Ui.LIGHT)) { playRow(it) }, lp(0, -1, 1f, r = 5))
            b.addView(button("mp3로 변환", 16f, Ui.LIGHT, edge(0xFF8DB8B2.toInt())) { convert(it) }, lp(0, -1, 1f, l = 5))
            box.addView(b, lp(-1, 48, t = 12))
        }
        tap(box, it)
        return box
    }

    private fun convBar(it: Item, side: TextView): View {
        val bar = LinearLayout(this).apply { setBackgroundColor(if (it.video) Ui.DARK else Ui.BG); weightSum = 100f }
        val done = View(this).apply { setBackgroundColor(Ui.AMBER) }
        bar.addView(done, LinearLayout.LayoutParams(0, -1, 0f))
        bars[it.id] = side to done
        return bar
    }

    private fun tap(v: View, it: Item) {
        v.isFocusable = true
        v.setOnClickListener { _ -> if (cut != null) flip(it.id) else playRow(it) }
        v.setOnLongClickListener { _ -> if (cut != null) flip(it.id) else menu(it); true }
    }

    // ───────── 고르기 창 ─────────

    private fun menu(it: Item) {
        val busy = it.id in Conv.state
        val names = arrayListOf("이름 바꾸기")
        if (busy) names += "변환 취소" else if (!it.mp3) names += "mp3로 변환"
        names += "재생목록에 담기"
        if (!busy) names += "삭제"
        AlertDialog.Builder(this).setTitle(it.name).setItems(names.toTypedArray()) { _, i ->
            when (names[i]) {
                "이름 바꾸기" -> askName(it)
                "변환 취소" -> Conv.stop += it.id
                "mp3로 변환" -> convert(it)
                "재생목록에 담기" -> pl.askAdd(it)
                else -> askFiles(listOf(it))
            }
        }.setNegativeButton("닫기", null).show()
    }

    fun askName(it: Item) {
        val box = EditText(this).apply {
            setText(it.title)
            setSingleLine()
            textSize = 20f
            filters = arrayOf(InputFilter.LengthFilter(100))
            contentDescription = "새 이름"
            selectAll()
        }
        val pad = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(box)
        }
        val b = AlertDialog.Builder(this).setTitle("이름 바꾸기").setView(pad)
            .setPositiveButton("저장") { _, _ -> if (box.text.isBlank()) say("이름을 적으세요") else rename(it.id, box.text.toString()) }
            .setNegativeButton("취소", null)
        if (it.name != it.orig) b.setMessage("원래 이름: ${it.orig}").setNeutralButton("원래 이름으로") { _, _ -> rename(it.id, "") }
        b.create().apply {
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            show()
        }
        box.requestFocus()
    }

    private fun rename(id: String, to: String) {
        Store.rename(id, to)
        // 알림창 이름도 바로. 같은 파일이라 재생은 끊기지 않는다
        val c = ctl ?: return
        for (i in 0 until c.mediaItemCount) {
            val m = c.getMediaItemAt(i).mediaId
            if (songOf(m) == id) c.replaceMediaItem(i, MediaItem.Builder().setMediaId(m).build())
        }
    }

    private fun askTimer() {
        val s = PlayService.self
        if (s == null || (ctl?.mediaItemCount ?: 0) == 0) return say("먼저 재생하세요")
        val mins = intArrayOf(0, 15, 30, 60, 120, 240, 480)
        val names = arrayOf("예약 끄기", "15분", "30분", "1시간", "2시간", "4시간", "8시간")
        AlertDialog.Builder(this).setTitle("꺼짐 예약").setItems(names) { _, i -> s.sleepIn(mins[i]) }.show()
    }

    private fun convert(it: Item) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        Conv.start(this, it)
    }

    private fun pick() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/*"))
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            .addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            @Suppress("DEPRECATION") startActivityForResult(i, 1)
        } catch (e: Exception) { say("파일 창을 못 엶") }
    }

    @Deprecated("파일 고르기 결과")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (req == 3) {
            if (res == RESULT_OK) drop(Store.ordered().filter { it.id in asked })
            asked = emptySet()
            return
        }
        if (req != 1 || res != RESULT_OK || data == null) return
        val clip = data.clipData
        val uris: List<Uri> = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data)
        val app: Context = applicationContext
        thread {
            val got = uris.map { Store.read(app, it) }
            main.post {
                val bad = got.count { it == null }
                val ok = got.filterNotNull()
                val new = Store.add(ok)
                if (bad > 0) Toast.makeText(app, "못 여는 파일 ${bad}개", Toast.LENGTH_LONG).show()
                else if (new.size < ok.size) Toast.makeText(app, "이미 있는 파일 ${ok.size - new.size}개", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun say(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private companion object {
        var asked: Set<String> = emptySet() // 안드로이드 창에 삭제를 물어본 것들
    }
}
