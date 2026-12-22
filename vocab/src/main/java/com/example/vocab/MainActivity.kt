package com.example.vocab

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {
    // 디자인 A: 깔끔 화이트
    private val BG = Color.parseColor("#F4F6FB")
    private val CARD = Color.WHITE
    private val TEXT = Color.parseColor("#16213A")
    private val SUB = Color.parseColor("#5B6680")
    private val ACC = Color.parseColor("#2F6BFF")
    private val SOFT = Color.parseColor("#E6EDFF")
    private val TRACK = Color.parseColor("#DFE5F2")
    private val OK = Color.parseColor("#127A4A")
    private val OK_BG = Color.parseColor("#E3F6EC")
    private val BAD = Color.parseColor("#C2362F")
    private val BAD_BG = Color.parseColor("#FDE8E7")
    private val GOLD = Color.parseColor("#8A5A00")
    private val GOLD_BG = Color.parseColor("#FFF1D6")

    private lateinit var s: Store
    private lateinit var content: FrameLayout
    private lateinit var nav: LinearLayout
    private var tts: TextToSpeech? = null
    private var tab = "study"
    private var idx = 0
    private var fromAlarm = false
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        s = Store(this)
        window.statusBarColor = BG
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }
        content = FrameLayout(this)
        nav = LinearLayout(this).apply {
            setPadding(dp(6), dp(6), dp(6), dp(6)); background = round(CARD, 20)
        }
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(nav, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(4), dp(16), dp(16)) })
        setContentView(root)
        tts = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) tts?.setLanguage(Locale.US) }
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        handle(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        handle(i)
    }

    /** 알림에서 열면: 취침 → 바로 퀴즈, 아침 → 학습 화면 */
    private fun handle(i: Intent?) {
        when (i?.getStringExtra("open")) {
            Reminder.BED -> { s.refresh(); tab = "quiz"; fromAlarm = true; queue.clear() }
            Reminder.MORNING -> { tab = "study"; idx = 0; fromAlarm = false }
            else -> return
        }
        i?.removeExtra("open")
    }

    override fun onResume() {
        super.onResume(); s = Store(this); s.refresh()
        if (s.active) Reminder.schedule(this)
        show()
        if (!BuildConfig.DEMO) Sync.fetch(this, false) { changed -> if (changed && tab != "quiz") show() }
    }

    private val isCustom get() = s.mode == Mode.CUSTOM

    /** 기존 단어 학습장 ↔ 추가 단어 학습장 */
    private fun switchMode() {
        customFetched = false
        Mode.set(this, if (isCustom) Mode.BASE else Mode.CUSTOM)
        s = Store(this); s.refresh()
        idx = 0; queue.clear(); fromAlarm = false; tab = "study"
        Reminder.schedule(this)
        show()
        toast(if (isCustom) "추가 단어 학습장으로 왔어요" else "기존 단어 학습장으로 왔어요")
    }

    private fun askExact() {
        if (Reminder.canExact(this) || s.askedExact || Build.VERSION.SDK_INT < 31) return
        s.askedExact = true
        AlertDialog.Builder(this)
            .setMessage("알림이 정한 시간에 딱 맞춰 오려면 '알람 및 리마인더' 권한이 필요해요. 켜 주세요.")
            .setPositiveButton("켜기") { _, _ ->
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            }.setNegativeButton("나중에", null).show()
    }
    override fun onDestroy() { tts?.shutdown(); super.onDestroy() }

    // ---------- 공통 ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
    private fun tv(t: String, size: Float, color: Int = TEXT, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun btn(t: String, primary: Boolean, r: Int = 16, onClick: () -> Unit) = Button(this).apply {
        text = t; textSize = 17f; isAllCaps = false; stateListAnimator = null
        setTextColor(if (primary) Color.WHITE else TEXT); typeface = Typeface.DEFAULT_BOLD
        background = round(if (primary) ACC else SOFT, r); minHeight = dp(54)
        setOnClickListener { onClick() }
    }
    private fun pill(t: String, fg: Int, bg: Int) = tv(t, 14f, fg, true).apply {
        background = round(bg, 999); setPadding(dp(12), dp(6), dp(12), dp(6))
    }
    private fun col(gap: Int = 0) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; dividerPadding = gap }
    private fun LinearLayout.add(v: View, top: Int = 0, w: Int = -1, h: Int = -2, weight: Float = 0f) {
        addView(v, LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top) })
    }
    private fun page(): LinearLayout {
        content.removeAllViews()
        val sc = ScrollView(this)
        val c = col().apply { setPadding(dp(20), dp(24), dp(20), dp(20)) }
        sc.addView(c); content.addView(sc)
        return c
    }
    private fun cardBox() = col().apply {
        background = round(CARD, 20); elevation = dp(3).toFloat()
        setPadding(dp(24), dp(28), dp(24), dp(28)); gravity = Gravity.CENTER_HORIZONTAL
    }
    private fun say(w: Word) { tts?.speak(w.en, TextToSpeech.QUEUE_FLUSH, null, "w") }
    private fun hhmm() = String.format("%02d:%02d", s.bedH, s.bedM)

    private fun show() {
        nav.visibility = if (s.active && !s.finished && tab != "setup") View.VISIBLE else View.GONE
        when {
            tab == "setup" || !s.active -> setup()
            s.finished -> complete()
            tab == "review" -> review()
            tab == "quiz" -> if (queue.isEmpty()) quizStart() else quiz()
            tab == "sents" && !BuildConfig.DEMO -> sents()
            tab == "stats" -> stats()
            tab == "settings" -> settings()
            else -> study()
        }
        drawNav()
    }

    private fun drawNav() {
        nav.removeAllViews()
        val tabs = if (BuildConfig.DEMO) listOf("study" to "학습", "quiz" to "퀴즈", "stats" to "기록", "settings" to "설정")
        else listOf("study" to "학습", "quiz" to "퀴즈", "sents" to "문장", "stats" to "기록", "settings" to "설정")
        tabs.forEach { (id, name) ->
            val on = tab == id || (id == "quiz" && tab == "review")
            val t = tv(name, 15f, if (on) Color.WHITE else SUB, on).apply {
                gravity = Gravity.CENTER; minHeight = dp(48)
                if (on) background = round(ACC, 14)
                setOnClickListener { tab = id; queue.clear(); fromAlarm = false; show() }
            }
            nav.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    // ---------- 시작: 단계·목표·취침 시간 ----------
    private var selLevel = "basic"
    private val selSubs = mutableSetOf("computer")
    private var bedH = 22
    private var bedM = 0
    private var mornH = 7
    private var mornM = 30

    private val selBooks = mutableSetOf<String>()

    private var customFetched = false

    private fun customSetup() {
        nav.visibility = View.GONE
        // 추가 단어장 화면을 열 때마다 GitHub에서 새 단어장 받아 오기
        if (!customFetched) { customFetched = true; Sync.fetch(this, true) { ok -> if (ok && isCustom && (tab == "setup" || !s.active)) customSetup() } }
        bedH = s.bedH; bedM = s.bedM; mornH = s.mornH; mornM = s.mornM
        val c = page()
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val tl = col()
        tl.add(tv("처음 시작", 13f, SUB))
        tl.add(tv("추가 단어 학습장", 24f, TEXT, true), 2)
        top.addView(tl, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(pill("추가 단어", GOLD, GOLD_BG))
        c.add(top)
        val books = Data.books(this)
        selBooks.retainAll(books.toSet())
        val all = s.levelWords("custom", selBooks.toList())
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(tv("추가 단어장 (여러 개 선택)", 16f, TEXT, true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(tv("${selBooks.size}개 · ${all.size}단어", 13f, ACC, true))
        c.add(head, 20)
        if (books.isEmpty()) {
            c.add(tv("아직 추가 단어장이 없어요. ‘단어 추가’ 앱에서 단어장을 만들고 단어를 넣어 주세요.", 15f, SUB).apply {
                background = round(CARD, 14); setPadding(dp(16), dp(14), dp(16), dp(14))
            }, 8)
        }
        books.forEach { b ->
            val on = b in selBooks
            val n = Data.all(this).count { it.level == "custom" && it.sub == b }
            val r = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(16), 0, dp(16), 0)
                background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(16).toFloat(); setStroke(dp(2), if (on) ACC else CARD) }
                contentDescription = "$b ${n}단어 ${if (on) "선택됨" else "선택 안 됨"}"
                setOnClickListener { if (on) selBooks.remove(b) else selBooks.add(b); customSetup() }
            }
            r.addView(tv(if (on) "✓" else "", 15f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; background = round(if (on) ACC else Color.parseColor("#E9ECF2"), 8)
            }, LinearLayout.LayoutParams(dp(26), dp(26)).apply { rightMargin = dp(12) })
            r.addView(tv(b, 16f, TEXT, true), LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(tv("${n}단어", 13f, SUB))
            c.add(r, 8)
        }
        c.add(btn("단어 다시 불러오기", false) {
            toast("불러오는 중…")
            Sync.fetch(this, true) { ok -> toast(if (ok) "새 단어를 불러왔어요" else "불러오지 못했어요. 인터넷을 확인해 주세요"); customSetup() }
        }, 10)
        val pool = s.pool("custom", selBooks.toList()).size
        val max = if (pool == 0) all.size else pool
        c.add(tv("최종 목표 단어 수", 16f, TEXT, true), 20)
        val goal = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; hint = "최대 ${max}개"; textSize = 18f
            setText(max.toString()); background = round(CARD, 16); setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        c.add(goal, 8)
        c.add(tv("고른 단어장에 새 단어가 ${max}개 있어요", 13f, SUB), 6)
        c.add(tv("아침 학습 시간 (이때 단어 알림)", 16f, TEXT, true), 20)
        val morn = btn(String.format("%02d:%02d", mornH, mornM), false) {}
        morn.setOnClickListener {
            TimePickerDialog(this, { _, h, m -> mornH = h; mornM = m; morn.text = String.format("%02d:%02d", h, m) }, mornH, mornM, true).show()
        }
        c.add(morn, 8)
        c.add(tv("취침 시간 (이때 퀴즈 알림)", 16f, TEXT, true), 20)
        val bed = btn(String.format("%02d:%02d", bedH, bedM), false) {}
        bed.setOnClickListener {
            TimePickerDialog(this, { _, h, m -> bedH = h; bedM = m; bed.text = String.format("%02d:%02d", h, m) }, bedH, bedM, true).show()
        }
        c.add(bed, 8)
        c.add(tv("하루 학습량은 기존 단어와 같아요. 1일차 5개, 다음 날부터 배운 단어 + 새 단어 2개.", 14f, SUB).apply {
            background = round(CARD, 14); setPadding(dp(16), dp(12), dp(16), dp(12))
        }, 16)
        c.add(btn("추가 단어 학습 시작", true) {
            val list = selBooks.toList()
            if (list.isEmpty()) { toast("추가 단어장을 하나 이상 골라 주세요"); return@btn }
            val n = goal.text.toString().toIntOrNull() ?: 0
            if (n < 1) { toast("목표는 1개 이상으로 정해 주세요"); return@btn }
            if (s.resetUsedIfEmpty("custom", list)) toast("고른 단어장을 다 배워서 처음부터 다시 나와요")
            val real = minOf(n, s.pool("custom", list).size)
            if (real == 0) { toast("고른 단어장에 단어가 없어요"); return@btn }
            s.setBed(bedH, bedM); s.setMorning(mornH, mornM)
            s.start("custom", list, real)
            Reminder.schedule(this)
            idx = 0; tab = "study"; show()
            askExact()
        }, 16)
        c.add(btn("기존 단어 학습장으로 돌아가기", false) { switchMode() }, 10)
    }

    private fun setup() {
        if (isCustom) { customSetup(); return }
        nav.visibility = View.GONE
        bedH = s.bedH; bedM = s.bedM; mornH = s.mornH; mornM = s.mornM
        val c = page()
        c.add(tv("영어 단어", 26f, TEXT, true))
        c.add(tv("단계를 고르고 최종 목표를 정해요", 15f, SUB), 4)
        c.add(tv("단계", 16f, TEXT, true), 24)
        val grid = GridLayout(this).apply { columnCount = 2 }
        Data.levels.forEach { (id, name) ->
            val on = id == selLevel
            val t = tv(name, 16f, if (on) Color.WHITE else TEXT, true).apply {
                gravity = Gravity.CENTER; minHeight = dp(54)
                background = round(if (on) ACC else CARD, 16)
                setOnClickListener { selLevel = id; setup() }
            }
            grid.addView(t, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0; setMargins(dp(4), dp(4), dp(4), dp(4))
            })
        }
        c.add(grid, 8)
        if (selLevel == "dojae") {
            c.add(tv("분야 (여러 개 선택)", 16f, TEXT, true), 20)
            val g2 = GridLayout(this).apply { columnCount = 3 }
            Data.subs.forEach { (id, name) ->
                val on = id in selSubs
                val t = tv(name, 14f, if (on) ACC else SUB, true).apply {
                    gravity = Gravity.CENTER; minHeight = dp(44)
                    background = round(if (on) SOFT else CARD, 999)
                    setOnClickListener { if (on) selSubs.remove(id) else selSubs.add(id); setup() }
                }
                g2.addView(t, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                    width = 0; setMargins(dp(3), dp(3), dp(3), dp(3))
                })
            }
            c.add(g2, 8)
        }
        val subs = selSubs.toList()
        val max = s.pool(selLevel, subs).size.let { if (it == 0) s.levelWords(selLevel, subs).size else it }
        c.add(tv("최종 목표 단어 수", 16f, TEXT, true), 20)
        val goal = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; hint = "최대 ${max}개"; textSize = 18f
            setText(minOf(50, max).toString()); background = round(CARD, 16); setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        c.add(goal, 8)
        c.add(tv("새 단어가 최대 ${max}개 있어요", 13f, SUB), 6)
        c.add(tv("아침 학습 시간 (이때 단어 알림)", 16f, TEXT, true), 20)
        val morn = btn(String.format("%02d:%02d", mornH, mornM), false) {}
        morn.setOnClickListener {
            TimePickerDialog(this, { _, h, m -> mornH = h; mornM = m; morn.text = String.format("%02d:%02d", h, m) }, mornH, mornM, true).show()
        }
        c.add(morn, 8)
        c.add(tv("취침 시간 (이때 퀴즈 알림)", 16f, TEXT, true), 20)
        val bed = btn(String.format("%02d:%02d", bedH, bedM), false) {}
        bed.setOnClickListener {
            TimePickerDialog(this, { _, h, m -> bedH = h; bedM = m; bed.text = String.format("%02d:%02d", h, m) }, bedH, bedM, true).show()
        }
        c.add(bed, 8)
        c.add(btn("시작하기", true) {
            if (selLevel == "dojae" && selSubs.isEmpty()) { toast("분야를 하나 이상 골라 주세요"); return@btn }
            val n = goal.text.toString().toIntOrNull() ?: 0
            if (n < 5) { toast("목표는 5개 이상으로 정해 주세요"); return@btn }
            if (s.resetUsedIfEmpty(selLevel, subs)) toast("이 단계 단어를 다 배워서 처음부터 다시 나와요")
            val real = minOf(n, s.pool(selLevel, subs).size)
            s.setBed(bedH, bedM)
            s.setMorning(mornH, mornM)
            s.start(selLevel, subs, real)
            Reminder.schedule(this)
            idx = 0; tab = "study"; show()
            askExact()
        }, 28)
        if (!BuildConfig.DEMO) c.add(btn("추가 단어 학습장 가기", false) { switchMode() }, 10)
    }

    // ---------- 학습 ----------
    private fun header(c: LinearLayout, done: Int, all: Int) {
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val left = col()
        left.add(tv("${s.day}일차", 13f, SUB))
        val name = when {
            isCustom -> s.subs.joinToString(" + ")
            s.level == "dojae" -> Data.levelName(s.level) + " · " + s.subs.joinToString(", ") { Data.subName(it) }
            else -> Data.levelName(s.level)
        }
        left.add(tv(name, 22f, TEXT, true), 2)
        top.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(pill("${s.learned} / ${s.goal}", TEXT, SOFT))
        c.add(top)
        if (isCustom) c.add(pill("추가 단어 학습장", GOLD, GOLD_BG), 8, -2)
        val bar = FrameLayout(this).apply { background = round(TRACK, 999) }
        val fill = View(this).apply { background = round(ACC, 999) }
        bar.addView(fill, FrameLayout.LayoutParams(0, dp(10)))
        c.add(bar, 18, -1, dp(10))
        bar.post { fill.layoutParams = fill.layoutParams.apply { width = (bar.width * done / maxOf(1, all)) } }
    }

    private fun study() {
        val words = s.today
        val c = page()
        idx = idx.coerceIn(0, maxOf(0, words.size - 1))
        header(c, idx + 1, words.size)
        if (words.isEmpty()) { c.add(tv("오늘 단어가 없어요", 16f, SUB), 24); return }
        val w = words[idx]
        val fresh = s.fresh
        c.add(tv("오늘 ${words.size}개 (새 단어 ${fresh.size}개 + 복습 ${words.size - fresh.size}개) 중 ${idx + 1}번째", 14f, SUB), 8)
        val card = cardBox()
        card.add(tv(w.en, 40f, TEXT, true).apply { gravity = Gravity.CENTER })
        card.add(tv(w.pron, 20f, SUB).apply { gravity = Gravity.CENTER }, 6)
        card.add(tv(w.ko, 34f, ACC, true).apply { gravity = Gravity.CENTER }, 12)
        val (ok, bad) = s.stat(w)
        val chips = LinearLayout(this).apply { gravity = Gravity.CENTER }
        if (w.key in fresh) chips.addView(pill("새 단어", ACC, SOFT), LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) })
        if (isCustom && s.subs.size > 1) chips.addView(pill(w.sub, GOLD, GOLD_BG), LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) })
        chips.addView(pill("맞힘 $ok", OK, OK_BG))
        chips.addView(pill("틀림 $bad", BAD, BAD_BG), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })
        card.add(chips, 14, -2)
        card.add(btn("발음 듣기", false, 999) { say(w) }, 16, -2)
        if (!BuildConfig.DEMO) {
            val n = s.openCount(w)
            for (i in n - 1 downTo 0) card.add(sentRow(w, i, i == n - 1 && s.isNewSentence(w), BG), 10)
        }
        c.add(card, 16)
        val row = LinearLayout(this)
        row.addView(btn("이전", false) { if (idx > 0) { idx--; study() } }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        row.addView(btn("다음", true) { if (idx < words.size - 1) { idx++; study() } else { tab = "review"; show() } },
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        c.add(row, 18)
        val q = LinearLayout(this).apply {
            background = round(CARD, 16); elevation = dp(2).toFloat()
            setPadding(dp(18), dp(14), dp(18), dp(14)); gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { tab = "review"; show() }
        }
        val qt = col()
        qt.add(tv("취침 전 퀴즈", 16f, TEXT, true))
        qt.add(tv(if (s.quizDone) "오늘 퀴즈 완료! 내일 새 단어가 나와요" else "틀린 문제는 맞힐 때까지 다시", 13f, SUB), 2)
        q.addView(qt, LinearLayout.LayoutParams(0, -2, 1f))
        q.addView(tv(hhmm(), 18f, ACC, true))
        c.add(q, 18)
    }

    // ---------- 자기 전 복습 → 퀴즈 ----------
    private fun review() {
        val c = page()
        c.add(tv("자기 전 복습", 24f, TEXT, true))
        c.add(tv("오늘 단어를 한 번 더 보고 퀴즈를 풀어요", 14f, SUB), 4)
        s.today.forEach { w ->
            val r = LinearLayout(this).apply {
                background = round(CARD, 14); setPadding(dp(16), dp(12), dp(16), dp(12)); gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { say(w) }
            }
            val l = col()
            l.add(tv(w.en, 18f, TEXT, true))
            l.add(tv(w.pron, 13f, SUB), 2)
            r.addView(l, LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(tv(w.ko, 17f, ACC, true))
            c.add(r, 10)
        }
        c.add(btn("퀴즈 시작", true) { tab = "quiz"; show() }, 20)
    }

    private var queue = ArrayDeque<Word>()
    private var total = 0

    private fun quizStart() {
        queue = ArrayDeque(s.today.shuffled()); total = queue.size
        quiz()
    }

    private fun quiz() {
        val c = page()
        val w = queue.firstOrNull()
        if (w == null) {
            s.setQuizDone()
            c.add(tv("퀴즈 완료!", 28f, TEXT, true))
            c.add(tv("오늘 단어 ${total}개를 모두 맞혔어요", 15f, SUB), 6)
            c.add(btn("완료", true) {
                tab = "study"
                if (fromAlarm) { fromAlarm = false; show(); moveTaskToBack(true) } else show()
            }, 24)
            return
        }
        c.add(tv("남은 문제 ${queue.size}개", 14f, SUB))
        val bar = FrameLayout(this).apply { background = round(TRACK, 999) }
        val fill = View(this).apply { background = round(ACC, 999) }
        bar.addView(fill, FrameLayout.LayoutParams(0, dp(10)))
        c.add(bar, 10, -1, dp(10))
        bar.post { fill.layoutParams = fill.layoutParams.apply { width = bar.width * (total - queue.size) / maxOf(1, total) } }
        val card = cardBox()
        card.add(tv(w.en, 38f, TEXT, true).apply { gravity = Gravity.CENTER })
        card.add(tv("뜻을 고르세요", 14f, SUB).apply { gravity = Gravity.CENTER }, 14)
        c.add(card, 12)
        var others = s.levelWords(s.level, s.subs).map { it.ko }.filter { it != w.ko }.distinct().shuffled().take(3)
        if (others.size < 3) others = (others + Data.all(this).filter { it.level != "custom" }.map { it.ko }
            .filter { it != w.ko && it !in others }.distinct().shuffled()).take(3)
        val opts = (others + w.ko).shuffled()
        val buttons = mutableListOf<Button>()
        var locked = false
        opts.forEach { o ->
            val b = btn(o, false) {}
            b.setOnClickListener {
                if (locked) return@setOnClickListener
                locked = true
                val ok = o == w.ko
                s.record(w, ok)
                queue.removeFirst()
                if (!ok) queue.addLast(w)
                b.background = round(if (ok) OK_BG else BAD_BG, 16); b.setTextColor(if (ok) OK else BAD)
                if (!ok) buttons.first { it.text.toString() == w.ko }.apply { background = round(OK_BG, 16); setTextColor(OK) }
                ui.postDelayed({ if (tab == "quiz") quiz() }, if (ok) 600 else 1300)
            }
            buttons.add(b)
            c.add(b, 10)
        }
    }

    // ---------- 기록 ----------
    private fun statsList(c: LinearLayout) {
        val run = s.run
        if (run.isEmpty()) { c.add(tv("아직 기록이 없어요", 15f, SUB), 16); return }
        run.forEach { w ->
            val (ok, bad) = s.stat(w)
            val r = LinearLayout(this).apply {
                background = round(CARD, 14); setPadding(dp(16), dp(12), dp(16), dp(12)); gravity = Gravity.CENTER_VERTICAL
            }
            val l = col()
            l.add(tv(w.en, 17f, TEXT, true))
            l.add(tv(w.ko, 13f, SUB), 2)
            r.addView(l, LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(pill("맞힘 $ok", OK, OK_BG))
            r.addView(pill("틀림 $bad", BAD, BAD_BG), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
            c.add(r, 8)
        }
    }

    // ---------- 예문 ----------
    private fun sayText(t: String) { tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "s") }

    private fun highlighted(text: String, w: Word): CharSequence {
        val m = Data.highlight(w.en).find(text) ?: return text
        return SpannableString(text).apply {
            setSpan(ForegroundColorSpan(ACC), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(StyleSpan(Typeface.BOLD), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun sentRow(w: Word, i: Int, isNew: Boolean, bg: Int): View {
        val (en, ko) = Data.sentences(this)[w.key]?.get(i) ?: ("" to "")
        val r = LinearLayout(this).apply {
            background = round(bg, 14); setPadding(dp(12), dp(10), dp(12), dp(10)); gravity = Gravity.CENTER_VERTICAL
        }
        val l = col()
        if (isNew) l.add(tv("새 문장", 11f, Color.WHITE, true).apply {
            background = round(ACC, 999); setPadding(dp(8), dp(1), dp(8), dp(1))
        }, 0, -2)
        l.add(TextView(this).apply { text = highlighted(en, w); textSize = 16f; setTextColor(TEXT) }, if (isNew) 4 else 0)
        l.add(tv(ko, 13f, SUB), 2)
        r.addView(l, LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(tv("듣기", 13f, ACC, true).apply {
            gravity = Gravity.CENTER; minHeight = dp(40); minWidth = dp(56)
            background = round(SOFT, 999); contentDescription = "문장 듣기"
            setOnClickListener { sayText(en) }
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        return r
    }

    private fun sents() {
        val c = page()
        data class Row(val w: Word, val i: Int, val isNew: Boolean)
        val rows = mutableListOf<Row>()
        s.run.reversed().forEach { w ->
            val n = s.openCount(w)
            for (i in n - 1 downTo 0) rows.add(Row(w, i, i == n - 1 && s.isNewSentence(w)))
        }
        val sorted = rows.sortedByDescending { it.isNew }
        c.add(tv("문장 모음", 24f, TEXT, true))
        c.add(tv("지금까지 열린 문장 ${sorted.size}개 · 단어마다 하루에 1개씩, 3개까지 늘어나요", 14f, SUB), 4)
        if (sorted.isEmpty()) { c.add(tv("아직 문장이 없어요", 15f, SUB), 16); return }
        sorted.forEach { r ->
            val box = col().apply { background = round(CARD, 14); setPadding(dp(4), dp(10), dp(4), dp(4)) }
            box.add(tv("${r.w.en} · ${r.w.ko}", 13f, SUB).apply { setPadding(dp(12), 0, dp(12), 0) })
            box.add(sentRow(r.w, r.i, r.isNew, CARD), 2)
            c.add(box, 10)
        }
    }

    private fun stats() {
        val c = page()
        c.add(tv("단어별 기록", 24f, TEXT, true))
        c.add(tv("지금까지 배운 ${s.run.size}개", 14f, SUB), 4)
        statsList(c)
    }

    // ---------- 설정 ----------
    private fun settings() {
        val c = page()
        val st = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        st.addView(tv("설정", 24f, TEXT, true), LinearLayout.LayoutParams(0, -2, 1f))
        if (!BuildConfig.DEMO) st.addView(if (isCustom) pill("추가 단어", GOLD, GOLD_BG) else pill("기존 단어", ACC, SOFT))
        c.add(st)
        if (!BuildConfig.DEMO) {
            val here = col().apply { background = round(CARD, 16); setPadding(dp(16), dp(14), dp(16), dp(14)) }
            here.add(tv("지금 학습장", 13f, SUB))
            here.add(tv(if (isCustom) "추가 단어 학습장 · " + s.subs.joinToString(", ") else "기존 단어 학습장 · " + Data.levelName(s.level), 16f, TEXT, true), 4)
            c.add(here, 16)
            val other = Store(this, if (isCustom) Mode.BASE else Mode.CUSTOM)
            val desc = when {
                !other.active -> "아직 시작 전이에요. 가서 새로 정해요"
                other.mode == Mode.CUSTOM -> other.subs.joinToString(", ") + " · ${other.day}일차 진도로 가요"
                else -> Data.levelName(other.level) + " · ${other.day}일차 진도로 돌아가요"
            }
            val go = col().apply {
                background = round(if (isCustom) TEXT else ACC, 16); setPadding(dp(18), dp(14), dp(18), dp(14))
                setOnClickListener { switchMode() }
            }
            go.add(tv(if (isCustom) "기존 단어 학습장 가기  ›" else "추가 단어 학습장 가기  ›", 17f, Color.WHITE, true))
            go.add(tv(desc, 13f, Color.parseColor("#DCE4F5")), 2)
            c.add(go, 10)
            c.add(tv("두 학습장은 진도와 기록을 따로 저장해요. 바꿨다가 돌아와도 하던 곳에서 이어져요.", 13f, SUB), 6)
        }
        c.add(tv("아침 학습 시간", 16f, TEXT, true), 20)
        c.add(btn(String.format("%02d:%02d", s.mornH, s.mornM), false) {
            TimePickerDialog(this, { _, h, m -> s.setMorning(h, m); Reminder.schedule(this); settings() }, s.mornH, s.mornM, true).show()
        }, 8)
        c.add(tv("취침 시간", 16f, TEXT, true), 20)
        c.add(btn(hhmm(), false) {
            TimePickerDialog(this, { _, h, m -> s.setBed(h, m); Reminder.schedule(this); settings() }, s.bedH, s.bedM, true).show()
        }, 8)
        c.add(tv(if (isCustom) "추가 단어장 다시 고르기" else "단계 다시 정하기", 16f, TEXT, true), 24)
        c.add(tv(if (isCustom) "지금 진도는 끝나고, 같은 단어장을 고르면 안 배운 단어가 나와요" else "지금 진도는 끝나고, 같은 단계를 고르면 안 배운 단어가 나와요", 13f, SUB), 4)
        c.add(btn("다시 정하기", false) {
            AlertDialog.Builder(this).setMessage("지금 진도를 끝내고 다시 정할까요?")
                .setPositiveButton("네") { _, _ -> goSetup() }.setNegativeButton("아니요", null).show()
        }, 8)
        if (!BuildConfig.DEMO) {
            c.add(tv("단어 불러오기", 16f, TEXT, true), 24)
            val t = Sync.lastTime(this)
            c.add(tv(if (t == 0L) "아직 GitHub에서 불러온 적이 없어요" else "마지막으로 불러온 때: " + java.text.SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA).format(java.util.Date(t)), 13f, SUB), 4)
            c.add(btn("지금 다시 불러오기", false) {
                toast("불러오는 중…")
                Sync.fetch(this, true) { ok -> toast(if (ok) "새 단어를 불러왔어요" else "불러오지 못했어요. 인터넷을 확인해 주세요"); if (tab == "settings") settings() }
            }, 8)
        }
        if (BuildConfig.DEMO) {
            c.add(tv("처음부터", 16f, TEXT, true), 24)
            c.add(tv("진도, 배운 단어, 맞힘·틀림 기록, 시간 설정을 모두 지우고 처음 상태로 돌아가요", 13f, SUB), 4)
            c.add(btn("처음부터", false) {
                AlertDialog.Builder(this).setMessage("모든 기록을 지우고 처음부터 시작할까요?")
                    .setPositiveButton("지우기") { _, _ ->
                        s.wipeAll(); Reminder.schedule(this)
                        selLevel = "basic"; selSubs.clear(); selSubs.add("computer")
                        idx = 0; queue.clear(); fromAlarm = false
                        tab = "setup"; show(); toast("처음 상태로 돌아갔어요")
                    }.setNegativeButton("취소", null).show()
            }.apply { setTextColor(BAD); background = round(BAD_BG, 16) }, 8)
        }
    }

    private fun goSetup() { if (!isCustom) selLevel = s.level else selBooks.addAll(s.subs); s.stop(); Reminder.schedule(this); tab = "setup"; show() }

    // ---------- 목표 달성 ----------
    private fun complete() {
        nav.visibility = View.GONE
        val c = page()
        c.add(tv("목표 달성!", 30f, ACC, true))
        val run = s.run
        val ok = run.sumOf { s.stat(it).first }
        val bad = run.sumOf { s.stat(it).second }
        c.add(tv("${s.day}일 동안 단어 ${run.size}개를 배웠어요", 16f, TEXT), 6)
        val chips = LinearLayout(this)
        chips.addView(pill("맞힘 $ok", OK, OK_BG))
        chips.addView(pill("틀림 $bad", BAD, BAD_BG), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        c.add(chips, 12, -2)
        c.add(btn("다시 정하기", true) { goSetup() }, 20)
        if (!BuildConfig.DEMO) c.add(btn(if (isCustom) "기존 단어 학습장 가기" else "추가 단어 학습장 가기", false) { switchMode() }, 10)
        c.add(tv("단어별 기록", 18f, TEXT, true), 24)
        statsList(c)
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}
