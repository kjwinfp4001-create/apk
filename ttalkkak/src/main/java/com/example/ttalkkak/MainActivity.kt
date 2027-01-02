package com.example.ttalkkak

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*

class MainActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var store: Store
    private lateinit var root: FrameLayout
    private lateinit var bud: BudView
    private lateinit var hint: TextView
    private lateinit var onText: TextView
    private lateinit var onKnob: Knob
    private lateinit var onRow: LinearLayout
    private lateinit var videoKnob: Knob
    private lateinit var videoRow: LinearLayout
    private lateinit var videoSub: TextView
    private lateinit var list: LinearLayout
    private var sheet: View? = null
    private var padTop = 0; private var padBottom = 0
    private var sheetPad: (() -> Unit)? = null
    private val counter = PressCounter()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); store = Store(this)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        root = FrameLayout(this).apply { setBackgroundColor(SKY) }
        setContentView(root); home()
        root.setOnApplyWindowInsetsListener { _, i ->
            @Suppress("DEPRECATION") run { padTop = i.systemWindowInsetTop; padBottom = i.systemWindowInsetBottom }
            pads.forEach { it() }; sheetPad?.invoke(); i
        }
    }

    private val pads = ArrayList<() -> Unit>()
    private fun pad(f: () -> Unit) { pads += f; f() }

    override fun onResume() {
        super.onResume(); Live.front = true
        Live.screen = { c, f -> runOnUiThread { show(c, f) } }
        if (sheet?.tag == "access" && allowed()) { close(); store.on = true; BudService.me?.apply() }
        refresh()
    }
    override fun onPause() { super.onPause(); Live.front = false; Live.screen = null }
    @Deprecated("") override fun onBackPressed() { if (sheet != null) close() else @Suppress("DEPRECATION") super.onBackPressed() }

    private fun allowed() = BudService.me != null || (Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
        .split(":").any { ComponentName.unflattenFromString(it) == ComponentName(this, BudService::class.java) }
    private fun active() = store.on && allowed()

    // ───────── 첫 화면 ─────────
    @SuppressLint("ClickableViewAccessibility")
    private fun home() {
        val page = col()
        val head = row()
        head.put(text("딸깍", 30, INK, 3), 0, WRAP, 1f)
        onText = text("", 15, INK, 2); onKnob = Knob(this)
        onRow = row().apply { minimumHeight = dp(48); setPadding(dp(8), 0, 0, 0); setOnClickListener { toggle() } }
        onRow.put(onText, WRAP, WRAP, r = 10); onRow.put(onKnob, dp(56), dp(32))
        head.put(onRow, WRAP, WRAP)
        page.put(head, MATCH, WRAP, l = 24, r = 24)
        pad { page.setPadding(0, padTop + dp(12), 0, 0) }

        val hero = col().apply { gravity = Gravity.CENTER; contentDescription = "이어폰을 눌러 시험하기"; isClickable = true; accessibilityDelegate = role(Button::class.java.name) }
        bud = BudView(this).apply { minimumHeight = dp(180) }; hint = text("", 17, INK, 2).apply { gravity = Gravity.CENTER; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        hero.put(bud, MATCH, 0, 1f, t = 4); hero.put(hint, MATCH, WRAP, l = 24, t = 6, r = 24, b = 18)
        hero.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_DOWN) bud.down = true else if (e.action != MotionEvent.ACTION_MOVE) bud.down = false; false }
        hero.setOnClickListener { tryPress() }
        page.put(hero, MATCH, 0, 1f).apply { minimumHeight = dp(230) }

        val panel = col().apply {
            background = android.graphics.drawable.GradientDrawable().apply { setColor(WHITE); val r = dp(28).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
        }
        pad { panel.setPadding(dp(24), dp(10), dp(24), dp(12) + padBottom) }
        list = col(); panel.put(list, MATCH, WRAP)
        videoKnob = Knob(this); videoSub = text("", 14, SUB)
        videoRow = row().apply { minimumHeight = dp(76); setOnClickListener { store.video = !store.video; BudService.me?.apply(); refresh() } }
        val v = col(); v.put(text("영상 볼 때도 쓰기", 17, INK, 2), MATCH, WRAP); v.put(videoSub, MATCH, WRAP, t = 3)
        videoRow.put(v, 0, WRAP, 1f, r = 12); videoRow.put(videoKnob, dp(56), dp(32))
        panel.put(videoRow, MATCH, WRAP)
        page.put(panel, MATCH, WRAP)
        // 작은 화면·큰 글씨에서는 넘겨서 봄
        root.addView(ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(page, ViewGroup.LayoutParams(MATCH, WRAP)) }, MATCH, MATCH)
    }

    private fun refresh() {
        val a = active()
        onText.text = if (a) "켜짐" else "꺼짐"; onKnob.on = a; onRow.asSwitch("이어폰 버튼 바꾸기", a)
        bud.on = a
        videoKnob.on = store.video; videoRow.asSwitch("영상 볼 때도 쓰기", store.video)
        videoSub.text = if (store.video) "영상은 그대로 두고 정한 일만 해요" else "영상 볼 땐 원래대로 멈춤·재생"
        list.removeAllViews()
        for (n in 1..3) {
            val set = store.ready(n, store.type(n))
            val r = row().apply { minimumHeight = dp(76); background = press(WHITE, 0); setOnClickListener { edit(n) }; accessibilityDelegate = role(Button::class.java.name) }
            val left = col(); left.put(text("${n}번", 15, INK, 2), WRAP, WRAP); left.put(Dots(this, n).apply { color = if (a) ORANGE else 0xFF9FB4C1.toInt() }, MATCH, dp(11), t = 7)
            r.put(left, dp(54), WRAP, r = 16)
            val mid = col(); mid.put(text(store.name(n), 19, if (set) INK else SUB, 3).oneLine(), MATCH, WRAP); mid.put(text(store.kind(if (set) store.type(n) else ""), 14, SUB).oneLine(), MATCH, WRAP, t = 3)
            r.put(mid, 0, WRAP, 1f, r = 10)
            r.put(text(if (set) "바꾸기" else "정하기", 15, RUST, 2), WRAP, WRAP)
            list.put(r, MATCH, WRAP); list.put(View(this).apply { setBackgroundColor(LINE) }, MATCH, dp(1))
        }
        show(0, 0)
    }

    private val calm = Runnable { show(0, 0) }
    private fun show(count: Int, fired: Int) {
        h.removeCallbacks(calm)
        bud.rings = if (count > 0) count else fired
        hint.text = when {
            !active() -> "꺼져 있어요. 오른쪽 위를 눌러 켜세요"
            count > 0 -> "${count}번"
            fired > 0 -> store.type(fired).let { t -> if (!store.ready(fired, t)) "${fired}번은 아직 안 정했어요" else store.name(fired) }
            else -> "이어폰을 눌러 시험해 보세요"
        }
        if (fired > 0) h.postDelayed(calm, 1800)
    }

    /** 화면 속 이어폰을 눌러 보기 (이름만 보여 줌) */
    private val tick = Runnable { val n = counter.tick(SystemClock.uptimeMillis()); if (n > 0) show(0, n) }
    private fun tryPress() {
        if (!active()) { toggle(); return }
        val now = SystemClock.uptimeMillis(); val n = counter.key(1, now); h.removeCallbacks(tick)
        if (n > 0) show(0, n) else { show(counter.count, 0); h.postDelayed(tick, counter.due - now + 5) }
    }

    private fun toggle() {
        if (!allowed()) { access(); return }
        store.on = !store.on; BudService.me?.apply(); refresh()
    }

    // ───────── 아래에서 올라오는 창 ─────────
    /** 창이 떠 있는 동안 뒤 화면은 화면 읽기에서 숨김 */
    private fun cover(on: Boolean) { root.getChildAt(0).importantForAccessibility = if (on) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO }
    private fun close() { sheet?.let { root.removeView(it) }; sheet = null; sheetPad = null; cover(false); refresh() }
    private fun open(tag: String, title: String, fill: (LinearLayout) -> Unit) {
        sheet?.let { root.removeView(it) }
        val dim = FrameLayout(this).apply { setBackgroundColor(0x8C17303F.toInt()); setOnClickListener { close() }; this.tag = tag }
        val box = col().apply {
            background = android.graphics.drawable.GradientDrawable().apply { setColor(WHITE); val r = dp(28).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            isClickable = true; setPadding(dp(24), dp(26), dp(24), dp(20) + padBottom)
        }
        box.put(text(title, 24, INK, 3).apply { if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }, MATCH, WRAP, b = 14); fill(box)
        dim.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(box) }, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply { topMargin = padTop + dp(20) })
        root.addView(dim, MATCH, MATCH); sheet = dim; cover(true)
        box.translationY = dp(60).toFloat(); box.animate().translationY(0f).setDuration(160).start()
    }

    private fun access() = open("access", "한 번만 허락해 주세요") { b ->
        fun step(n: Int, s: String, sub: String) {
            val r = row().apply { gravity = Gravity.TOP }
            r.put(text("$n", 18, RUST, 3), dp(26), WRAP)
            val c = col(); c.put(text(s, 17, INK, 2), MATCH, WRAP); c.put(text(sub, 14, SUB), MATCH, WRAP, t = 4); r.put(c, 0, WRAP, 1f)
            b.put(r, MATCH, WRAP, b = 16)
        }
        step(1, "접근성에서 딸깍 켜기", "설치된 앱 → 딸깍 → 사용 중으로 바꿔요")
        step(2, "회색이라 안 눌리면", "앱 정보 → 오른쪽 위 점 세 개 → 제한된 설정 허용을 누르고 1번을 다시 해요")
        b.put(button("접근성 설정 열기", INK, WHITE, 16, 17) { runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }, MATCH, dp(54))
        b.put(button("앱 정보 열기", PALE, INK, 16, 17) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }, MATCH, dp(54), t = 8)
    }

    private fun edit(n: Int, pick: String = store.type(n)): Unit = open("edit", "${n}번 누르면") { b ->
        for ((t, d) in listOf("app" to "고른 앱을 바로 열어요", "tap" to "화면에서 정한 곳을 대신 눌러요", "macro" to "저장한 터치와 드래그를 순서대로 해요")) {
            val sel = t == pick
            val r = row().apply { background = press(if (sel) PEACH else PALE, 16); minimumHeight = dp(72); setPadding(dp(16), dp(10), dp(16), dp(10)); isSelected = sel; setOnClickListener { edit(n, t) }; accessibilityDelegate = role(RadioButton::class.java.name) }
            r.put(Radio(this, sel), dp(22), dp(22), r = 14)
            val c = col(); c.put(text(store.kind(t), 18, INK, 3), MATCH, WRAP); c.put(text(if (store.ready(n, t)) store.name(n, t) else d, 14, 0xFF3F5967.toInt()).oneLine(), MATCH, WRAP, t = 3); r.put(c, 0, WRAP, 1f)
            b.put(r, MATCH, WRAP, b = 6)
        }
        if (pick.isEmpty()) return@open
        val again = { when (pick) { "app" -> apps(n); else -> if (BudService.me == null) access() else { BudService.me?.guide(n, pick); close(); moveTaskToBack(true) } } }
        if (store.ready(n, pick)) {
            b.put(button("저장", INK, WHITE, 16, 17) { store.setType(n, pick); close() }, MATCH, dp(54), t = 10)
            val r = row()
            r.put(button(when (pick) { "app" -> "다른 앱 고르기"; "tap" -> "위치 다시 정하기"; else -> "다시 녹화하기" }, WHITE, INK, 16, 16) { again() }, 0, dp(50), 1f)
            if (store.type(n) == pick) r.put(button("비우기", WHITE, RUST, 16, 16) { store.setType(n, ""); close() }, 0, dp(50), 1f)
            b.put(r, MATCH, WRAP, t = 4)
        } else b.put(button(when (pick) { "app" -> "앱 고르기"; "tap" -> "위치 정하기"; else -> "행동 녹화하기" }, INK, WHITE, 16, 17) { again() }, MATCH, dp(54), t = 10)
    }

    // ───────── 앱 고르기 ─────────
    private class App(val pkg: String, val label: String, val info: android.content.pm.ResolveInfo?)
    private fun apps(n: Int) {
        sheet?.let { root.removeView(it) }
        val page = col().apply { setBackgroundColor(WHITE); isClickable = true; tag = "apps"; setPadding(0, padTop + dp(12), 0, 0) }
        val head = row()
        head.put(text("앱 고르기", 24, INK, 3), 0, WRAP, 1f); head.put(button("닫기", WHITE, RUST, 0, 16) { edit(n, "app") }, WRAP, dp(48))
        page.put(head, MATCH, WRAP, l = 24, r = 24)
        val find = EditText(this).apply { setHint("앱 이름 찾기"); textSize = 17f; typeface = font(1); setTextColor(INK); setHintTextColor(SUB); background = box(PALE, 16); setPadding(dp(16), 0, dp(16), 0); setSingleLine() }
        page.put(find, MATCH, dp(52), l = 24, t = 6, r = 24, b = 6)
        val lv = ListView(this).apply { divider = null; clipToPadding = false }
        sheetPad = { lv.setPadding(0, 0, 0, padBottom + dp(12)) }; sheetPad?.invoke()
        val wait = text("앱 목록 불러오는 중", 16, SUB).apply { gravity = Gravity.CENTER }
        val f = FrameLayout(this); f.addView(lv, MATCH, MATCH); f.addView(wait, MATCH, dp(120)); page.put(f, MATCH, 0, 1f)
        root.addView(page, MATCH, MATCH); sheet = page; cover(true)

        var all = emptyList<App>(); var shown = emptyList<App>(); val icons = HashMap<String, android.graphics.drawable.Drawable>()
        val ad = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(i: Int) = shown[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, v: View?, p: ViewGroup?): View {
                val a = shown[i]
                val r = (v as? LinearLayout) ?: row().apply { minimumHeight = dp(64); setPadding(dp(24), dp(8), dp(24), dp(8)); put(ImageView(context), dp(40), dp(40), r = 16); put(text("", 17, INK, 2).oneLine(), 0, WRAP, 1f) }
                (r.getChildAt(0) as ImageView).setImageDrawable(icons.getOrPut(a.pkg) { a.info?.loadIcon(packageManager) ?: packageManager.defaultActivityIcon })
                (r.getChildAt(1) as TextView).text = a.label; return r
            }
        }
        lv.adapter = ad; lv.setOnItemClickListener { _, _, i, _ -> val a = shown[i]; store.setApp(n, a.pkg, a.label); hideKeys(find); close() }
        find.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { val q = s.toString().trim(); shown = all.filter { it.label.contains(q, true) }; ad.notifyDataSetChanged(); wait.text = "그런 앱이 없어요"; wait.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        Thread {
            val l = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .filter { it.activityInfo.packageName != packageName }.distinctBy { it.activityInfo.packageName }
                .map { App(it.activityInfo.packageName, it.loadLabel(packageManager).toString(), it) }.sortedWith { a, b -> java.text.Collator.getInstance(java.util.Locale.KOREAN).compare(a.label, b.label) }
            runOnUiThread { all = l; shown = l.filter { it.label.contains(find.text.toString().trim(), true) }; wait.visibility = View.GONE; ad.notifyDataSetChanged() }
        }.start()
    }
    private fun hideKeys(v: View) = (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
}
