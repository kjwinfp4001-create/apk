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
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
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
}

class MainActivity : Activity() {
    private var future: ListenableFuture<MediaController>? = null
    var ctl: MediaController? = null
        private set
    private lateinit var font: Typeface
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

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Store.init(this)
        font = resources.getFont(R.font.dohyeon)
        setContentView(build())
        show(if (Store.ordered().isEmpty()) listPage else playPage)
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
        if (listPage.visibility == View.VISIBLE && Store.ordered().isNotEmpty()) show(playPage)
        else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ───────── 재생 ─────────

    private fun mode() = if (Store.one) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_ALL

    /** 고른 곡부터 시작하는 순서로 큐를 만든다 */
    fun playFrom(id: String) {
        val c = ctl ?: return
        val all = Store.ordered()
        val at = all.indexOfFirst { it.id == id }.coerceAtLeast(0)
        if (all.isEmpty()) return
        val q = all.drop(at) + all.take(at)
        c.setMediaItems(q.map { MediaItem.Builder().setMediaId(it.id).build() }, 0, 0L)
        c.repeatMode = mode()
        c.prepare()
        c.play()
    }

    fun toggle() {
        val c = ctl ?: return
        val first = Store.find(Store.last) ?: Store.ordered().firstOrNull()
        when {
            first == null -> pick()
            c.mediaItemCount == 0 -> playFrom(first.id)
            c.isPlaying -> c.pause()
            else -> {
                if (c.playbackState == Player.STATE_IDLE) c.prepare()
                c.play()
            }
        }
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
        if (c.mediaItemCount == 0) return
        for (i in c.mediaItemCount - 1 downTo 0) if (Store.find(c.getMediaItemAt(i).mediaId) == null) c.removeMediaItem(i)
        val have = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }.toSet()
        val new = Store.ordered().filter { it.id !in have }
        if (have.isNotEmpty() && new.isNotEmpty()) c.addMediaItems(new.map { MediaItem.Builder().setMediaId(it.id).build() })
    }

    // ───────── 화면 갱신 ─────────

    private fun now(): Item? = Store.find(ctl?.currentMediaItem?.mediaId) ?: Store.find(Store.last) ?: Store.ordered().firstOrNull()

    private fun clockTick() {
        val c = ctl
        val on = c != null && c.mediaItemCount > 0
        val d = if (on) c!!.duration.takeIf { it != C.TIME_UNSET && it > 0 } else null
        deck.time(if (on) c!!.currentPosition else 0L, d ?: now()?.dur ?: 0L)
        val left = Live.sleepAt - System.currentTimeMillis()
        val t = if (Live.sleepAt > 0 && left > 0) "${clock(left)} 뒤 꺼짐" else ""
        if (timerText.text.toString() != t) timerText.text = t
    }

    private fun refresh() {
        val c = ctl
        val cur = now()
        val on = c != null && c.mediaItemCount > 0
        val laps = if (on) Live.laps else 0
        deck.title = cur?.name ?: "파일을 추가하세요"
        deck.side = if (cur?.video == true) "영상" else "A면"
        deck.laps = laps
        deck.spin = c?.isPlaying == true
        val going = c != null && c.playWhenReady && c.playbackState != Player.STATE_IDLE && on
        playBtn.setImageResource(if (going) R.drawable.ic_pause else R.drawable.ic_play)
        playBtn.contentDescription = if (going) "일시정지" else "재생"
        paintMode(oneBtn, Store.one)
        paintMode(allBtn, !Store.one)
        val timed = Live.sleepAt > 0
        timerBtn.background = press(ColorDrawable(if (timed) Ui.AMBER else Ui.CARD))
        timerBtn.imageTintList = ColorStateList.valueOf(if (timed) Ui.DARK else Ui.LIGHT)
        clockTick()

        val key = listOf(Store.ordered(), if (on) cur?.id else null, Conv.state.keys.toList())
        if (key != drawnFor) {
            drawnFor = key
            drawRows(if (on) cur?.id else null)
        }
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

    private fun show(page: View) {
        playPage.visibility = if (page === playPage) View.VISIBLE else View.GONE
        listPage.visibility = if (page === listPage) View.VISIBLE else View.GONE
        tabPlay.setTextColor(if (page === playPage) Ui.AMBER else 0xFFA5C9C3.toInt())
        tabList.setTextColor(if (page === listPage) Ui.AMBER else 0xFFA5C9C3.toInt())
    }

    fun openList() = show(listPage)
    fun openPlay() = show(playPage)

    // ───────── 화면 만들기 ─────────

    private fun edge(color: Int) = GradientDrawable().apply { setColor(0); setStroke(dp(2), color) }
    private fun press(d: android.graphics.drawable.Drawable) =
        RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), d, ColorDrawable(-1))

    private fun col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun lp(w: Int, h: Int, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
        LinearLayout.LayoutParams(if (w > 0) dp(w) else w, if (h > 0) dp(h) else h, weight).apply { setMargins(dp(l), dp(t), dp(r), dp(b)) }

    private fun words(s: String, size: Float, color: Int, bold: Boolean = true, face: Typeface? = null) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        typeface = face ?: if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        includeFontPadding = face == null
        maxLines = 1
    }

    private fun button(s: String, size: Float, color: Int, bg: android.graphics.drawable.Drawable, act: () -> Unit) =
        words(s, size, color).apply {
            gravity = Gravity.CENTER
            background = press(bg)
            isFocusable = true
            setOnClickListener { act() }
        }

    private fun icon(res: Int, desc: String, color: Int, act: () -> Unit) = ImageButton(this).apply {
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
        root.addView(body, lp(-1, 0, 1f))
        val nav = row().apply { setBackgroundColor(Ui.DARK) }
        tabList = button("목록", 17f, Ui.MUTED, ColorDrawable(0)) { show(listPage) }
        tabPlay = button("재생", 17f, Ui.MUTED, ColorDrawable(0)) { show(playPage) }
        nav.addView(tabList, lp(0, -1, 1f))
        nav.addView(tabPlay, lp(0, -1, 1f))
        root.addView(nav, lp(-1, 64))
        return root
    }

    private fun buildPlay(): View {
        val p = col().apply { setPadding(dp(24), dp(14), dp(24), dp(20)) }
        val head = row()
        head.addView(words(getString(R.string.app_name), 28f, Ui.LIGHT, face = font), lp(0, -2, 1f))
        timerText = words("", 15f, Ui.AMBER)
        head.addView(timerText, lp(-2, -2, r = 12))
        timerBtn = icon(R.drawable.ic_timer, "꺼짐 예약", Ui.CARD) { askTimer() }
        head.addView(timerBtn, lp(48, 48))
        p.addView(head, lp(-1, 48))

        deck = DeckView(this, font)
        deck.onSeek = { ms -> ctl?.let { if (it.mediaItemCount > 0) it.seekTo(ms) } }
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
        head.addView(button("파일 추가", 16f, Ui.DARK, ColorDrawable(Ui.AMBER)) { pick() }.apply { setPadding(dp(18), 0, dp(18), 0) }, lp(-2, 48))
        p.addView(head, lp(-1, 48))
        rows = col().apply { setPadding(dp(24), dp(8), dp(24), dp(24)) }
        p.addView(ScrollView(this).apply { addView(rows) }, lp(-1, 0, 1f, t = 8))
        return p
    }

    private fun drawRows(playing: String?) {
        rows.removeAllViews()
        bars.clear()
        lapText = null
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
        r.addView(side, lp(-2, -2, l = 14))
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
        r.addView(side, lp(-2, -2, l = 14))
        box.addView(r, lp(-1, -2))
        if (busy) box.addView(convBar(it, side), lp(-1, 10, t = 14, b = 2))
        else {
            val b = row()
            b.addView(button("소리만 재생", 16f, Ui.DARK, ColorDrawable(Ui.LIGHT)) { playFrom(it.id); show(playPage) }, lp(0, -1, 1f, r = 5))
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
        v.setOnClickListener { _ -> playFrom(it.id); show(playPage) }
        v.setOnLongClickListener { _ -> menu(it); true }
    }

    // ───────── 고르기 창 ─────────

    private fun menu(it: Item) {
        val busy = it.id in Conv.state
        val names = ArrayList<String>()
        if (busy) names += "변환 취소" else if (!it.mp3) names += "mp3로 변환"
        if (!busy) names += "목록에서 빼기"
        AlertDialog.Builder(this).setTitle(it.name).setItems(names.toTypedArray()) { _, i ->
            when (names[i]) {
                "변환 취소" -> Conv.stop += it.id
                "mp3로 변환" -> convert(it)
                else -> Store.remove(it.id)
            }
        }.setNegativeButton("닫기", null).show()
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

    private fun say(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
