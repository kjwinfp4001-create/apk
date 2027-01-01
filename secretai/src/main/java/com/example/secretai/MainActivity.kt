package com.example.secretai

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.*
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT as MP
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT as WC
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*

class MainActivity : Activity() {
    private val d by lazy { resources.displayMetrics.density }
    private fun dp(x: Number) = (x.toFloat() * d + .5f).toInt()
    private fun c(id: Int) = getColor(id)
    private lateinit var root: FrameLayout; private lateinit var talk: LinearLayout; private lateinit var learn: LinearLayout; private lateinit var first: LinearLayout
    private lateinit var log: LinearLayout; private lateinit var scroll: ScrollView; private lateinit var say: EditText; private lateinit var go: ImageButton; private lateinit var sub: TextView
    private lateinit var shade: View; private lateinit var side: LinearLayout; private lateinit var list: LinearLayout; private lateinit var count: TextView
    private lateinit var axes: LinearLayout; private lateinit var total: TextView; private lateinit var recent: TextView; private lateinit var meter: Bar
    private lateinit var pTitle: TextView; private lateinit var pText: TextView; private lateinit var pBar: Bar; private lateinit var pick: TextView; private lateinit var get: TextView; private lateinit var firstBack: View; private lateinit var again: TextView; private var wait: TextView? = null
    private lateinit var slow: LinearLayout; private lateinit var slowText: TextView; private lateinit var limitText: TextView; private lateinit var twoText: TextView; private lateinit var modelText: TextView
    private var doing: TextView? = null; private var draft: TextView? = null; private var dot: View? = null
    private var last: Brain.State? = null
    private var page = "talk"; private var said: Pair<Line, String>? = null; private var change = false

    // ---- 작은 부품 ----
    private fun text(s: CharSequence, size: Number = 16, color: Int = R.color.ink, bold: Boolean = false) = TextView(this).apply { text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat()); setTextColor(c(color)); setLineSpacing(0f, 1.25f); if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private fun round(color: Int, r: Number, line: Int? = null) = GradientDrawable().apply { setColor(c(color)); cornerRadius = dp(r).toFloat(); line?.let { setStroke(dp(1), c(it)) } }
    private fun press(bg: android.graphics.drawable.Drawable?, r: Number) = RippleDrawable(ColorStateList.valueOf(0x22888888), bg, GradientDrawable().apply { setColor(-1); cornerRadius = dp(r).toFloat() })
    private fun icon(res: Int, name: String, size: Int = 48, pad: Int = 12, color: Int = R.color.ink, f: () -> Unit) = ImageButton(this).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(c(color)); contentDescription = name; background = press(null, size / 2); setPadding(dp(pad), dp(pad), dp(pad), dp(pad)); scaleType = ImageView.ScaleType.FIT_CENTER; setOnClickListener { f() }; layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)) }
    private fun col(vararg v: View) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; v.forEach { addView(it) } }
    private fun row(vararg v: View) = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; v.forEach { addView(it) } }
    private fun lp(w: Int, h: Int, wt: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) = LinearLayout.LayoutParams(w, h, wt).apply { setMargins(dp(l), dp(t), dp(r), dp(b)) }
    private fun wide(s: String, kind: Int, f: () -> Unit) = text(s, 16, when (kind) { 1 -> R.color.bg; 2 -> R.color.red; else -> R.color.ink }, true).apply { gravity = Gravity.CENTER; background = press(if (kind == 1) round(R.color.ink, 26) else round(R.color.bg, 26, R.color.line), 26); layoutParams = lp(MP, dp(52), 0f, 0, 10, 0, 0); isClickable = true; setOnClickListener { f() } }
    private fun head(left: View, title: String, under: TextView?, right: View) = row(left, col(text(title, 17, bold = true).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1f) }).apply { under?.let { it.gravity = Gravity.CENTER; it.setLineSpacing(0f, 1f); addView(it) }; layoutParams = lp(0, WC, 1f) }, right).apply { setPadding(dp(6), 0, dp(6), 0); layoutParams = lp(MP, dp(56)) }
    private fun gap() = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)) }

    /** 막대. mid면 가운데서 양쪽으로 자람 */
    inner class Bar(private val mid: Boolean) : View(this) {
        private var v = 0f; private val p = Paint()
        fun to(x: Float, soft: Boolean = true) { if (!soft) { v = x; invalidate() } else android.animation.ValueAnimator.ofFloat(v, x).apply { duration = 250; addUpdateListener { v = it.animatedValue as Float; invalidate() } }.start() }
        override fun onDraw(g: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val a = if (mid) dp(4).toFloat() else 0f
            p.color = c(R.color.soft); g.drawRect(0f, a, w, h - a, p); p.color = c(R.color.ink)
            if (mid) { g.drawRect(w / 2 + minOf(0f, v) * w / 2, a, w / 2 + maxOf(0f, v) * w / 2, h - a, p); p.color = c(R.color.mute); g.drawRect(w / 2 - dp(1), 0f, w / 2 + dp(1), h, p) } else g.drawRect(0f, a, w * v, h - a, p)
        }
    }
    /** Gemma가 쓰는 **굵게**, * 목록만 보기 좋게 */
    private fun pretty(s: String): CharSequence {
        val o = SpannableStringBuilder(); val t = s.lines().joinToString("\n") { it.replace(Regex("^\\s*[*-]\\s+"), "• ").replace(Regex("^#+\\s*(.*)$"), "**$1**") }; var i = 0
        Regex("\\*\\*(.+?)\\*\\*").findAll(t).forEach { m -> o.append(t, i, m.range.first); val a = o.length; o.append(m.groupValues[1]); o.setSpan(StyleSpan(Typeface.BOLD), a, o.length, 0); i = m.range.last + 1 }
        return o.append(t, i, t.length)
    }
    private fun ask(q: String, yes: String, f: () -> Unit) { val g = Dialog(this); g.requestWindowFeature(Window.FEATURE_NO_TITLE)
        g.setContentView(col(text(q, 17, bold = true).apply { setPadding(0, 0, 0, dp(8)) }, wide(yes, 2) { g.dismiss(); f() }, wide("그만두기", 0) { g.dismiss() }).apply { background = round(R.color.bg, 18, R.color.line); setPadding(dp(20), dp(20), dp(20), dp(20)) })
        g.window!!.setBackgroundDrawable(ColorDrawable(0)); g.window!!.setLayout(minOf(resources.displayMetrics.widthPixels - dp(40), dp(360)), WC); g.show() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Brain.start(this); page = b?.getString("page") ?: "talk"
        root = FrameLayout(this).apply { setBackgroundColor(c(R.color.bg)); isFocusableInTouchMode = true }   // 켜자마자 키보드가 뜨지 않게
        makeTalk(); makeLearn(); makeFirst(); listOf(talk, learn, first).forEach { root.addView(it, MP, MP) }; makeSide(); setContentView(root)
        // 화면 글자를 폰의 추천·분석 기능이 읽어 가지 못하게
        if (Build.VERSION.SDK_INT >= 29) getSystemService(android.view.contentcapture.ContentCaptureManager::class.java)?.isContentCaptureEnabled = false
        root.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        say.setText(b?.getString("say") ?: "")
    }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString("page", page); o.putString("say", say.text.toString()) }
    override fun onStart() { super.onStart(); Brain.on = { draw() }; Brain.tick = { live() }; draw() }
    override fun onStop() { super.onStop(); Brain.on = null; Brain.tick = null }
    @Deprecated("") override fun onBackPressed() { if (side.visibility == View.VISIBLE) open(false) else if (page == "learn") to("talk") else if (change && Brain.state != Brain.State.COPYING) { change = false; draw() } else super.onBackPressed() }

    // ---- 대화 화면 ----
    private fun makeTalk() {
        sub = text("", 13, R.color.mute)
        log = col().apply { clipChildren = false; clipToPadding = false; setPadding(dp(18), dp(8), dp(18), dp(14)) }
        scroll = ScrollView(this).apply { isFillViewport = true; addView(log, MP, WC); addOnLayoutChangeListener { _, _, t, _, bt, _, ot, _, ob -> if (bt - t < ob - ot) post { bottom() } } }
        say = EditText(this).apply { hint = "비밀 AI에게 말하기"; setHintTextColor(c(R.color.mute)); setTextColor(c(R.color.ink)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); background = null; setPadding(0, dp(10), 0, dp(10))
            inputType = InputType.TYPE_CLASS_TEXT; imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI; setHorizontallyScrolling(false); maxLines = 5
            filters = arrayOf(InputFilter.LengthFilter(1500)); setOnEditorActionListener { _, _, _ -> send(); true }; layoutParams = lp(0, WC, 1f) }
        go = icon(R.drawable.ic_send, "보내기", 46, 12, R.color.bg) { if (Brain.busy != null) Brain.halt() else send() }.apply { background = press(round(R.color.ink, 23), 23) }
        fun half(s: String, main: Boolean, i: Int, f: () -> Unit) = wide(s, if (main) 1 else 0, f).apply { id = i; layoutParams = lp(0, dp(46), 1f, if (main) 0 else 4, 0, if (main) 4 else 0, 0) }
        slowText = text("", 14, R.color.mute)
        slow = col(text("시간이 걸립니다. 그래도 계속?", 16, bold = true), slowText, row(half("계속", true, R.id.more) { Brain.goOn() }, half("여기서 멈추기", false, R.id.halt) { Brain.halt() }).apply { setPadding(0, dp(10), 0, 0) })
            .apply { id = R.id.slow; visibility = View.GONE; background = round(R.color.bg, 20, R.color.line); setPadding(dp(16), dp(13), dp(16), dp(14)); layoutParams = lp(MP, WC, 0f, 12, 0, 12, 10) }
        talk = col(head(icon(R.drawable.ic_menu, "대화 목록") { open(true) }, "비밀 AI", sub, icon(R.drawable.ic_new, "새 대화") { fresh() }), scroll.apply { layoutParams = lp(MP, 0, 1f) },
            slow, row(say, go).apply { gravity = Gravity.BOTTOM; background = round(R.color.soft, 29); setPadding(dp(20), dp(6), dp(6), dp(6)); layoutParams = lp(MP, WC, 0f, 12, 0, 12, 0) },
            text("가끔 틀려요. 중요한 건 꼭 확인하기", 13, R.color.mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(5), 0, dp(8)) })
    }
    private fun send(s: String = say.text.toString().trim()) { if (s.isEmpty() || Brain.busy != null || Brain.state != Brain.State.READY) return; say.setText(""); said = null; Brain.send(s); down() }
    private fun bottom() = scroll.scrollTo(0, maxOf(0, log.height - scroll.height))   // 입력칸 초점을 뺏지 않는 맨 아래로
    private fun down() { scroll.post { bottom() } }
    private fun fresh() { Brain.store.fresh(); Brain.save(); Brain.warm(); said = null; open(false); to("talk") }
    private fun key() = getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0)
    private fun to(p: String) { page = p; key(); draw() }

    private fun line(l: Line): View {
        if (l.me) return text(l.t).apply { background = round(R.color.soft, 20); setPadding(dp(16), dp(9), dp(16), dp(9)); maxWidth = (resources.displayMetrics.widthPixels * .76).toInt(); setTextIsSelectable(true); layoutParams = lp(WC, WC, 0f, 0, 10, 0, 12).apply { gravity = Gravity.END } }
        fun key(res: Int, n: String, on: Boolean, f: () -> Unit) = icon(res, n, 42, 11, if (on) R.color.bg else R.color.mute, f).apply { if (on) background = press(round(R.color.ink, 21), 21); isSelected = on }
        fun vote(y: Int) { said = l to Brain.vote(l, y); draw(false) }
        val r = row(key(R.drawable.ic_plus, "더하기", l.v == 1) { vote(1) }, key(R.drawable.ic_minus, "빼기", l.v == 0) { vote(0) })
        if (l.o != null) r.addView(key(R.drawable.ic_swap, "다른 답 보기", false) { l.swap(); said = null; Brain.save(); draw(false) })
        else if (Brain.busy == null && Brain.canRedo(l)) r.addView(key(R.drawable.ic_swap, "다른 답 쓰기", false) { said = null; Brain.redo(l); draw() })
        r.addView(text(said?.takeIf { it.first === l }?.second ?: "${if (l.o != null) "둘 중 " else ""}${Math.round(Brain.store.scorer.score(l.t) * 100)}점", 13, R.color.mute).apply { setPadding(dp(8), 0, 0, 0) })
        return col(text(pretty(l.t)).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.35f) }, r.apply { layoutParams = lp(MP, WC, 0f, -11, 2, 0, 0) }).apply { clipChildren = false; layoutParams = lp(MP, WC, 0f, 0, 4, 0, 6) }
    }
    private fun asks() { val v = if (Brain.asking && Brain.busy === Brain.store.chat) View.VISIBLE else View.GONE; if (slow.visibility != v) { slow.visibility = v; slowText.text = "정한 ${Limit.name(Brain.limit)}를 넘길 것 같아요. 묻는 동안에도 계속 쓰고 있어요."; down() } }
    private fun limits() { val g = Dialog(this); g.requestWindowFeature(Window.FEATURE_NO_TITLE)
        g.setContentView(col(text("최대 답변 시간", 17, bold = true), text("넘을 것 같으면 계속할지 물어봐요", 14, R.color.mute), *Limit.CHOICES.map { (n, t) -> wide(t, if (n == Brain.limit) 1 else 0) { Brain.limit = n; g.dismiss(); draw(false) }.apply { layoutParams = lp(MP, dp(46), 0f, 0, 8, 0, 0) } }.toTypedArray()).apply { background = round(R.color.bg, 18, R.color.line); setPadding(dp(20), dp(18), dp(20), dp(20)) })
        g.window!!.setBackgroundDrawable(ColorDrawable(0)); g.window!!.setLayout(minOf(resources.displayMetrics.widthPixels - dp(40), dp(360)), WC); g.show() }
    /** 넣어 둔 AI 모델 목록: 누르면 바꿔 씀 */
    private fun shelf() {
        if (Brain.busy != null) { Toast.makeText(this, "답 쓰는 중엔 못 바꿔요", Toast.LENGTH_SHORT).show(); return }
        val g = Dialog(this); g.requestWindowFeature(Window.FEATURE_NO_TITLE); val box = col()
        Brain.models().forEach { f -> val me = f.name == Brain.active; val n = Brain.label(f.name)
            box.addView(row(col(text(n, 16, bold = me).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.MIDDLE }, text("%,dMB".format(f.length() / 1_000_000) + if (me) " · 지금 쓰는 중" else "", 13, R.color.mute)).apply { layoutParams = lp(0, WC, 1f); setPadding(dp(14), dp(8), dp(4), dp(9)); contentDescription = "모델 $n"; isClickable = true; setOnClickListener { g.dismiss(); open(false); Brain.use(f.name) } },
                if (me) gap() else icon(R.drawable.ic_close, "$n 지우기", 44, 14, R.color.mute) { g.dismiss(); ask("$n\n이 파일을 앱에서 지울까요?", "지우기") { Brain.drop(f.name) } }).apply { background = if (me) round(R.color.soft, 14) else null; layoutParams = lp(MP, WC, 0f, 0, 6, 0, 0) }) }
        g.setContentView(col(text("AI 모델", 17, bold = true), text("누르면 바꿔 써요. 대화와 배운 건 그대로예요", 14, R.color.mute), ScrollView(this).apply { addView(box, MP, WC); layoutParams = lp(MP, WC, 1f) }, wide("새 AI 파일 넣기", 1) { g.dismiss(); change = true; draw() }).apply { background = round(R.color.bg, 18, R.color.line); setPadding(dp(18), dp(18), dp(18), dp(18)) })
        g.window!!.setBackgroundDrawable(ColorDrawable(0)); g.window!!.setLayout(minOf(resources.displayMetrics.widthPixels - dp(40), dp(380)), WC); g.show() }
    private fun waiting() = "AI 깨우는 중 · ${Brain.seconds}초" + if (Brain.seconds > 40) "\n\n너무 오래 걸리면 왼쪽 메뉴의\nAI 모델에서 더 작은 걸로 바꿔 보세요" else ""
    // 계속 도는 애니메이션은 AI 계산을 느리게 해서, 점은 글자가 늘 때만 깜빡임
    private fun live() { doing?.text = Brain.doing; draft?.let { val t = pretty(Brain.draft); if (it.text.length != t.length) { val low = scroll.scrollY + scroll.height >= log.height - dp(60); it.text = t; it.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE; if (low) down() } }; asks(); dot?.let { it.alpha = if (it.alpha < 1f) 1f else .3f }; if (Brain.state == Brain.State.LOADING) { sub.text = "AI 깨우는 중 ${Brain.seconds}초"; wait?.text = waiting() }; if (first.visibility == View.VISIBLE) { pText.text = Brain.why; pBar.to(Brain.part, false) } }

    private fun draw(end: Boolean = true) {
        val st = Brain.state; val s = Brain.store; val setup = change || st == Brain.State.NONE || st == Brain.State.COPYING || st == Brain.State.BAD
        if (st == Brain.State.LOADING && last != st) change = false; last = st
        first.visibility = if (setup) View.VISIBLE else View.GONE; talk.visibility = if (!setup && page == "talk") View.VISIBLE else View.GONE; learn.visibility = if (!setup && page == "learn") View.VISIBLE else View.GONE
        sub.text = if (st == Brain.State.LOADING) "AI 깨우는 중 ${Brain.seconds}초" else "인터넷 권한 없음"
        // 대화
        log.removeAllViews(); doing = null; draft = null; val busy = Brain.busy === s.chat
        wait = null
        if (st == Brain.State.LOADING && s.chat.log.isEmpty()) { log.gravity = Gravity.CENTER; wait = text(waiting(), 18, R.color.mute).apply { gravity = Gravity.CENTER }; log.addView(wait) }
        else if (s.chat.log.isEmpty()) { log.gravity = Gravity.CENTER; log.addView(text("무슨 얘기 할까?", 28).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(18)) })
            log.addView(row(*listOf("심심해", "배고파", "물은 몇 도에 끓어?").map { q -> text(q, 15).apply { background = press(round(R.color.bg, 22, R.color.line), 22); gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0); isClickable = true; setOnClickListener { send(q) }; layoutParams = lp(WC, dp(44), 0f, 4, 0, 4, 0) } }.toTypedArray()).apply { gravity = Gravity.CENTER }) }
        else { log.gravity = Gravity.TOP; s.chat.log.forEach { log.addView(line(it)) } }
        if (busy) { val x = View(this).apply { background = round(R.color.ink, 7); layoutParams = lp(dp(13), dp(13), 0f, 0, 0, 10, 0) }; dot = x
            draft = text(pretty(Brain.draft)).apply { setLineSpacing(0f, 1.35f); layoutParams = lp(MP, WC, 0f, 0, 4, 0, 4); visibility = if (Brain.draft.isEmpty()) View.GONE else View.VISIBLE }; log.addView(draft)
            doing = text(Brain.doing, 15, R.color.mute); log.addView(row(x, doing!!).apply { layoutParams = lp(MP, WC, 0f, 0, 6, 0, 6) }) }
        asks(); limitText.text = Limit.name(Brain.limit); twoText.text = if (Brain.two) "켜짐" else "꺼짐"; modelText.text = Brain.label(Brain.active)
        go.setImageResource(if (Brain.busy != null) R.drawable.ic_stop else R.drawable.ic_send); go.contentDescription = if (Brain.busy != null) "멈추기" else "보내기"; go.alpha = if (st == Brain.State.READY) 1f else .35f
        if (end) down()
        // 왼쪽 목록
        count.text = "+${s.scorer.plus} −${s.scorer.minus}"; list.removeAllViews()
        s.chats.forEachIndexed { i, ch -> if (ch.log.isNotEmpty()) list.addView(row(text(ch.log[0].t).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(12), 0, 0, 0); gravity = Gravity.CENTER_VERTICAL; layoutParams = lp(0, dp(46), 1f); setOnClickListener { s.cur = i; said = null; Brain.save(); open(false); to("talk") } },
            icon(R.drawable.ic_close, "이 대화 지우기", 44, 14, R.color.mute) { ask("이 대화를 지울까요?\n배운 건 남아요.", "지우기") { if (Brain.busy === ch) Brain.halt(); s.remove(s.chats.indexOf(ch)); Brain.save(); draw() } }).apply { if (i == s.cur) background = round(R.color.soft, 10) }) }
        // 배운 것
        Scorer.AXES.forEachIndexed { i, (a, z) -> val v = (s.scorer.w[i] * .76).coerceIn(-1.0, 1.0).toFloat(); val r = axes.getChildAt(i) as LinearLayout; val t = r.getChildAt(0) as LinearLayout
            fun mark(x: TextView, on: Boolean) { x.setTextColor(c(if (on) R.color.ink else R.color.mute)); x.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
            mark(t.getChildAt(0) as TextView, v < -.06f); mark(t.getChildAt(1) as TextView, v > .06f); (r.getChildAt(1) as Bar).to(v) ; r.contentDescription = if (v < -.06f) a else if (v > .06f) z else "$a·$z 아직" }
        val n = s.scorer.last.size; val g = s.scorer.last.count { it == 1 }; total.text = "+ ${s.scorer.plus}   − ${s.scorer.minus}"; recent.text = if (n > 0) "최근 ${n}번 중 ${g}번이 +" else "아직 안 배움"; meter.to(if (n > 0) g.toFloat() / n else 0f)
        // 파일 넣기
        val copy = st == Brain.State.COPYING; pTitle.text = if (change) "새 AI 파일 넣기" else "AI 파일을 넣어 주세요"; pick.visibility = if (copy) View.GONE else View.VISIBLE; get.visibility = pick.visibility; again.visibility = if (st == Brain.State.BAD && Brain.hasModel && Brain.runs) View.VISIBLE else View.GONE; pBar.visibility = if (copy) View.VISIBLE else View.GONE
        pText.text = Brain.why; pText.visibility = if (Brain.why.isNotEmpty() && (copy || st == Brain.State.BAD || change)) View.VISIBLE else View.GONE; pText.setTextColor(c(if (copy) R.color.ink else R.color.red)); pBar.to(Brain.part, false); firstBack.visibility = if (change && !copy) View.VISIBLE else View.INVISIBLE
        if (setup) open(false)
    }

    // ---- 왼쪽 목록 ----
    private fun item(res: Int, s: String, color: Int = R.color.ink, f: () -> Unit) = row(ImageView(this).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(c(color)); layoutParams = lp(dp(22), dp(22), 0f, 12, 0, 12, 0) }, text(s, 16, color).apply { layoutParams = lp(0, WC, 1f) }).apply { background = press(null, 10); isClickable = true; contentDescription = s; setOnClickListener { f() }; layoutParams = lp(MP, dp(48)) }
    private fun makeSide() {
        shade = View(this).apply { setBackgroundColor(0x80000000.toInt()); visibility = View.GONE; setOnClickListener { open(false) } }; root.addView(shade, MP, MP)
        list = col(); count = text("", 14, R.color.mute).apply { setPadding(0, 0, dp(12), 0) }; limitText = text("", 14, R.color.mute).apply { setPadding(0, 0, dp(12), 0) }; twoText = text("", 14, R.color.mute).apply { setPadding(0, 0, dp(12), 0) }; modelText = text("", 14, R.color.mute).apply { setPadding(dp(6), 0, dp(12), 0); isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(150) }
        side = col(item(R.drawable.ic_plus, "새 대화하기") { fresh() }, text("대화", 13, R.color.mute).apply { setPadding(dp(12), dp(14), 0, dp(4)) }, ScrollView(this).apply { addView(list, MP, WC); layoutParams = lp(MP, 0, 1f) },
            View(this).apply { setBackgroundColor(c(R.color.line)); layoutParams = lp(MP, maxOf(1, dp(1)), 0f, 0, 8, 0, 8) },
            item(R.drawable.ic_learn, "배운 것") { open(false); to("learn") }.apply { addView(count) }, item(R.drawable.ic_time, "최대 답변 시간") { limits() }.apply { addView(limitText) }, item(R.drawable.ic_swap, "답 2개 중 고르기 (느림)") { Brain.two = !Brain.two; draw(false) }.apply { addView(twoText) }, item(R.drawable.ic_file, "AI 모델") { shelf() }.apply { addView(modelText) },
            item(R.drawable.ic_trash, "전부 지우기", R.color.red) { ask("대화와 배운 것을 전부 지울까요?\n되돌릴 수 없어요.", "전부 지우기") { Brain.wipe(); said = null; open(false); to("talk") } })
            .apply { setBackgroundColor(c(R.color.side)); setPadding(dp(10), dp(10), dp(10), dp(10)); visibility = View.GONE; isClickable = true }
        root.addView(side, FrameLayout.LayoutParams(minOf((resources.displayMetrics.widthPixels * .82).toInt(), dp(330)), MP))
    }
    private fun open(o: Boolean) { if (o) { key(); draw(false) }; if (o && side.visibility != View.VISIBLE) { side.translationX = -dp(330).toFloat(); side.animate().translationX(0f).setDuration(180).start() }; side.visibility = if (o) View.VISIBLE else View.GONE; shade.visibility = side.visibility }

    // ---- 배운 것 ----
    private fun makeLearn() {
        axes = col(*Scorer.AXES.map { (a, z) -> col(row(text(a).apply { layoutParams = lp(0, WC, 1f) }, text(z)), Bar(true).apply { layoutParams = lp(MP, dp(18), 0f, 0, 4, 0, 18) }) }.toTypedArray())
        total = text("", 34); recent = text("", 16, R.color.mute); meter = Bar(false).apply { layoutParams = lp(MP, dp(10), 0f, 0, 10, 0, 16) }
        learn = col(head(icon(R.drawable.ic_back, "뒤로") { to("talk") }, "배운 것", text("폰 안에만 저장", 13, R.color.mute), gap()), ScrollView(this).apply { layoutParams = lp(MP, 0, 1f); addView(col(axes, total, recent, meter,
            text("같은 쪽으로 여러 번 누르면,\n새 대화부터 아예 그 말투로 말해요.", 15, R.color.mute), wide("배운 것만 지우기", 2) { ask("+/−로 가르친 걸 지울까요?\n대화는 남아요.", "지우기") { Brain.forget(); said = null; draw() } }).apply { setPadding(dp(18), dp(10), dp(18), dp(24)) }) })
    }

    // ---- 파일 넣기 ----
    private fun makeFirst() {
        fun step(a: String, b: String) = col(View(this).apply { setBackgroundColor(c(R.color.line)); layoutParams = lp(MP, maxOf(1, dp(1))) }, text(a, 16, bold = true).apply { setPadding(0, dp(12), 0, 0) }, text(b, 15, R.color.mute).apply { setPadding(0, 0, 0, dp(12)) })
        pTitle = text("", 26).apply { gravity = Gravity.CENTER }; pText = text("", 15).apply { setPadding(0, dp(6), 0, dp(6)) }; pBar = Bar(false).apply { layoutParams = lp(MP, dp(10), 0f, 0, 0, 0, 10) }
        get = wide("브라우저로 받기", 0) { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(URL))) } catch (e: Exception) { Toast.makeText(this, "브라우저가 없어요", Toast.LENGTH_SHORT).show() } }
        pick = wide("받은 파일 고르기", 1) { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1) }
        again = wide("다시 깨우기", 0) { change = false; Brain.wake() }
        firstBack = icon(R.drawable.ic_back, "뒤로") { change = false; draw() }
        first = col(row(firstBack).apply { setPadding(dp(6), dp(4), 0, 0) }, ScrollView(this).apply { isFillViewport = true; layoutParams = lp(MP, 0, 1f); addView(col(View(this@MainActivity).apply { layoutParams = lp(1, 0, 1f) },
            ImageView(this@MainActivity).apply { setImageResource(R.drawable.ic_mark); layoutParams = lp(MP, dp(104), 0f, 0, 0, 0, 20) }, pTitle, text("인터넷을 못 쓰는 앱이라,\n파일은 브라우저로 한 번만 받아요.", 16, R.color.mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(22)) },
            step("AI 파일 받기", "Gemma 3 1B, 806MB, 와이파이 추천"), step("받은 파일 고르기", "크기 제한 없음, 넣은 뒤 원본은 지워도 됨"), View(this@MainActivity).apply { layoutParams = lp(1, 0, 1f) }, pText, pBar, again, get, pick).apply { setPadding(dp(18), 0, dp(18), dp(18)) }) })
    }
    @Deprecated("") override fun onActivityResult(q: Int, r: Int, i: Intent?) { val u = i?.data; if (q != 1 || r != RESULT_OK || u == null) return; val n = Brain.sizeOf(u)
        if (Brain.heavy(n)) ask("%,dMB짜리는 이 폰 램에 비해 커서\n아주 느리거나 꺼질 수 있어요.\n그래도 넣을까요?".format(n / 1_000_000), "그래도 넣기") { Brain.bring(u) } else Brain.bring(u) }
    companion object { const val URL = "https://huggingface.co/ggml-org/gemma-3-1b-it-GGUF/resolve/main/gemma-3-1b-it-Q4_K_M.gguf?download=true" }
}
