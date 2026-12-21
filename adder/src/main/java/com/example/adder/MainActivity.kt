package com.example.adder

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    // 단어 앱과 같은 디자인 A
    private val BG = Color.parseColor("#F4F6FB")
    private val CARD = Color.WHITE
    private val TEXT = Color.parseColor("#16213A")
    private val SUB = Color.parseColor("#5B6680")
    private val ACC = Color.parseColor("#2F6BFF")
    private val SOFT = Color.parseColor("#E6EDFF")
    private val LOCKBG = Color.parseColor("#E9ECF2")
    private val OK = Color.parseColor("#127A4A")
    private val OK_BG = Color.parseColor("#E3F6EC")
    private val BAD = Color.parseColor("#C2362F")
    private val BAD_BG = Color.parseColor("#FDE8E7")

    private lateinit var repo: Repo
    private lateinit var content: FrameLayout
    private lateinit var nav: LinearLayout
    private val ui = Handler(Looper.getMainLooper())
    private var tab = "books"
    private var screen: () -> Unit = { books() }
    private var loaded = false
    private var status = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        repo = Repo(this)
        window.statusBarColor = BG
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }
        content = FrameLayout(this)
        nav = LinearLayout(this).apply { setPadding(dp(6), dp(6), dp(6), dp(6)); background = round(CARD, 20) }
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(nav, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(4), dp(16), dp(16)) })
        setContentView(root)
        if (repo.token.isBlank()) { tab = "settings"; screen = { settings() } } else screen = homeRef
        go(screen)
        reload()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (tab == "books" && screen !== homeRef) go(homeRef) else super.onBackPressed()
    }
    private val homeRef: () -> Unit = { books() }

    // ---------- 공통 ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
    private fun tv(t: String, size: Float, color: Int = TEXT, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun btn(t: String, primary: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = t; textSize = 17f; isAllCaps = false; stateListAnimator = null
        setTextColor(if (primary) Color.WHITE else TEXT); typeface = Typeface.DEFAULT_BOLD
        background = round(if (primary) ACC else SOFT, 16); minHeight = dp(54)
        setOnClickListener { onClick() }
    }
    private fun small(t: String, fg: Int, bg: Int, desc: String, onClick: () -> Unit) = tv(t, 14f, fg, true).apply {
        gravity = Gravity.CENTER; background = round(bg, 12); contentDescription = desc
        minWidth = dp(48); minHeight = dp(44); setPadding(dp(10), 0, dp(10), 0); setOnClickListener { onClick() }
    }
    private fun pill(t: String, fg: Int, bg: Int) = tv(t, 13f, fg, true).apply {
        background = round(bg, 999); setPadding(dp(10), dp(5), dp(10), dp(5))
    }
    private fun col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun LinearLayout.add(v: View, top: Int = 0, w: Int = -1, h: Int = -2) {
        addView(v, LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top) })
    }
    private fun page(): LinearLayout {
        content.removeAllViews()
        val sc = ScrollView(this)
        val c = col().apply { setPadding(dp(20), dp(24), dp(20), dp(20)) }
        sc.addView(c); content.addView(sc)
        return c
    }
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun go(s: () -> Unit) { screen = s; s(); drawNav() }

    private fun drawNav() {
        nav.removeAllViews()
        listOf("books" to "단어장", "settings" to "설정").forEach { (id, name) ->
            val on = tab == id
            nav.addView(tv(name, 15f, if (on) Color.WHITE else SUB, on).apply {
                gravity = Gravity.CENTER; minHeight = dp(48)
                if (on) background = round(ACC, 14)
                setOnClickListener { tab = id; go(if (id == "books") homeRef else ({ settings() })) }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    /** 네트워크 일은 뒤에서, 끝나면 화면 다시 그리기 */
    private fun work(msg: String?, job: () -> Unit, after: () -> Unit = { screen() }) {
        if (msg != null) toast(msg)
        Thread {
            var err: String? = null
            try { job() } catch (e: Repo.Fail) { err = e.message } catch (e: Exception) { err = "인터넷 연결을 확인해 주세요" }
            ui.post { if (err != null) { status = err!!; toast(err!!) }; after() }
        }.start()
    }

    private fun reload() = work(null, {
        try { repo.loadBase() } catch (_: Exception) { }
        repo.loadCustom(); loaded = true; status = ""
    })

    private fun header(c: LinearLayout, title: String, sub: String?, back: Boolean, right: View? = null) {
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        if (back) top.addView(small("‹", TEXT, CARD, "뒤로") { go(homeRef) }.apply { textSize = 24f },
            LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(12) })
        val l = col()
        if (sub != null) l.add(tv(sub, 13f, SUB))
        l.add(tv(title, 24f, TEXT, true), 2)
        top.addView(l, LinearLayout.LayoutParams(0, -2, 1f))
        if (right != null) top.addView(right)
        c.add(top)
    }

    private fun rowBox() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; background = round(CARD, 16); setPadding(dp(16), dp(12), dp(12), dp(12))
    }

    // ---------- 단어장 목록 ----------
    private fun books() {
        tab = "books"
        val c = page()
        header(c, "단어장", "영어 단어 추가", false)
        if (status.isNotEmpty()) c.add(tv(status, 14f, BAD).apply { background = round(BAD_BG, 12); setPadding(dp(14), dp(10), dp(14), dp(10)) }, 14)
        val h1 = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        h1.addView(tv("추가 단어장", 16f, TEXT, true), LinearLayout.LayoutParams(0, -2, 1f))
        h1.addView(tv("수정 가능", 13f, ACC, true))
        c.add(h1, 18)
        if (!loaded && repo.token.isNotBlank()) c.add(tv("불러오는 중…", 14f, SUB), 10)
        repo.books.forEach { b ->
            val n = repo.words.count { it.book == b }
            val r = rowBox().apply { minimumHeight = dp(64); setOnClickListener { go { customBook(b) } } }
            val l = col()
            l.add(tv(b, 17f, TEXT, true)); l.add(tv("${n}단어", 13f, SUB), 2)
            r.addView(l, LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(tv("›", 22f, SUB))
            c.add(r, 8)
        }
        c.add(btn("+  새 단어장 만들기", false) { newBook() }.apply {
            background = GradientDrawable().apply { setColor(BG); cornerRadius = dp(16).toFloat(); setStroke(dp(2), Color.parseColor("#B9C6E6"), dp(6).toFloat(), dp(4).toFloat()) }
            setTextColor(ACC)
        }, 8)
        val h2 = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        h2.addView(tv("기본 단어장", 16f, TEXT, true), LinearLayout.LayoutParams(0, -2, 1f))
        h2.addView(tv("보기만 가능", 13f, SUB))
        c.add(h2, 22)
        Repo.LEVELS.forEach { (id, name) ->
            val n = repo.base.count { it.level == id }
            val r = rowBox().apply { setOnClickListener { go { baseBook(id) } } }
            r.addView(pill("잠김", SUB, LOCKBG), LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) })
            r.addView(tv(name, 15f, TEXT, true), LinearLayout.LayoutParams(0, -2, 1f))
            r.addView(tv(if (repo.base.isEmpty()) "" else "${n}단어", 13f, SUB))
            c.add(r, 6)
        }
    }

    private fun nameOk(name: String, except: String? = null): String? = when {
        name.isBlank() -> "이름을 넣어 주세요"
        name.contains(",") || name.contains("\t") -> "이름에 쉼표(,)는 쓸 수 없어요"
        name != except && name in repo.books -> "같은 이름의 단어장이 있어요"
        else -> null
    }

    private fun askName(title: String, initial: String, done: (String) -> Unit) {
        val e = EditText(this).apply { setText(initial); setSingleLine(); hint = "예: 시험 범위" }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e) }
        AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("확인") { _, _ -> done(e.text.toString().trim()) }
            .setNegativeButton("취소", null).show()
    }

    private fun newBook() {
        if (repo.token.isBlank()) { toast("설정에서 GitHub 토큰을 먼저 넣어 주세요"); return }
        askName("새 단어장", "") { name ->
            nameOk(name)?.let { toast(it); return@askName }
            work("저장하는 중…", { repo.addBook(name) }) { go { customBook(name) } }
        }
    }

    // ---------- 기본 단어장 (읽기 전용) ----------
    private fun baseBook(level: String) {
        val c = page()
        val name = Repo.LEVELS.first { it.first == level }.second
        val list = repo.base.filter { it.level == level }
        header(c, name, "기본 단어장 · ${list.size}단어", true, pill("잠김", SUB, LOCKBG))
        c.add(tv("기본 단어는 고칠 수 없어요. 단어를 더 넣고 싶으면 추가 단어장을 만들어요.", 14f, SUB).apply {
            background = round(CARD, 14); setPadding(dp(14), dp(12), dp(14), dp(12))
        }, 14)
        if (list.isEmpty()) c.add(tv("기본 단어를 불러오지 못했어요. 인터넷을 확인해 주세요.", 14f, SUB), 10)
        list.forEach { w ->
            val r = rowBox()
            val l = col()
            l.add(tv(w.en, 18f, TEXT, true))
            val sub = if (w.level == "dojae") " · " + (Repo.SUBS[w.sub] ?: w.sub) else ""
            l.add(tv("${w.ko} · ${w.pron}$sub", 13f, SUB), 2)
            r.addView(l, LinearLayout.LayoutParams(0, -2, 1f))
            c.add(r, 8)
        }
    }

    // ---------- 추가 단어장 ----------
    private var query = ""

    private fun customBook(book: String) {
        val c = page()
        val list = repo.words.filter { it.book == book }
        val edit = small("이름", TEXT, CARD, "단어장 이름 바꾸기") {
            askName("단어장 이름 바꾸기", book) { name ->
                if (name == book) return@askName
                nameOk(name, book)?.let { toast(it); return@askName }
                work("바꾸는 중…", { repo.renameBook(book, name) }) { go { customBook(name) } }
            }
        }
        header(c, book, "추가 단어장 · ${list.size}단어", true, edit)
        val search = EditText(this).apply {
            hint = "단어 찾기"; setSingleLine(); setText(query); textSize = 16f
            background = round(CARD, 14); setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        c.add(search, 14)
        val listBox = col()
        c.add(listBox, 0)
        fun fill() {
            listBox.removeAllViews()
            val q = query.trim().lowercase()
            val shown = list.filter { q.isEmpty() || it.en.lowercase().contains(q) || it.ko.contains(q) }
            if (list.isEmpty()) listBox.add(tv("아직 단어가 없어요. 아래 ‘단어 추가’를 눌러 넣어 보세요.", 15f, SUB), 12)
            shown.forEach { w ->
                val r = rowBox()
                val l = col()
                l.add(tv(w.en, 18f, TEXT, true))
                l.add(tv("${w.ko} · ${w.pron} · 예문 ${w.sents.count { it.first.isNotBlank() }}개", 13f, SUB), 2)
                r.addView(l, LinearLayout.LayoutParams(0, -2, 1f))
                r.addView(small("수정", ACC, SOFT, "${w.en} 수정") { go { editWord(book, w) } },
                    LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
                r.addView(small("삭제", BAD, BAD_BG, "${w.en} 삭제") {
                    AlertDialog.Builder(this).setMessage("‘${w.en}’을(를) 지울까요?")
                        .setPositiveButton("지우기") { _, _ -> work("지우는 중…", { repo.deleteWord(w) }) }
                        .setNegativeButton("취소", null).show()
                })
                listBox.add(r, 8)
            }
        }
        fill()
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun afterTextChanged(s: Editable?) { query = s.toString(); fill() }
        })
        c.add(btn("+  단어 추가", true) { go { editWord(book, null) } }, 18)
        c.add(btn("단어장 삭제", false) {
            AlertDialog.Builder(this).setMessage("‘$book’ 단어장과 단어 ${list.size}개를 모두 지울까요?")
                .setPositiveButton("지우기") { _, _ -> work("지우는 중…", { repo.deleteBook(book) }) { go(homeRef) } }
                .setNegativeButton("취소", null).show()
        }.apply { setTextColor(BAD); background = round(BAD_BG, 16) }, 10)
    }

    // ---------- 단어 추가 · 수정 ----------
    private fun field(c: LinearLayout, label: String, value: String, hintText: String = ""): EditText {
        c.add(tv(label, 13f, SUB, true), 12)
        val e = EditText(this).apply {
            setText(value); hint = hintText; setSingleLine(); textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = round(CARD, 12); setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        c.add(e, 6)
        return e
    }

    private fun editWord(book: String, old: CWord?) {
        val c = page()
        header(c, if (old == null) "단어 추가" else "단어 수정", book, true)
        val en = field(c, "영어 단어", old?.en ?: "", "예: deadline")
        val ko = field(c, "뜻", old?.ko ?: "", "예: 마감일")
        val pr = field(c, "한글 발음", old?.pron ?: "", "없는 소리는 영어 글자로 (예: f, v, r, th)")
        val sents = (0 until 3).map { i ->
            val box = col().apply { background = round(CARD, 14); setPadding(dp(12), dp(10), dp(12), dp(10)) }
            box.add(tv("예문 ${i + 1}", 12f, ACC, true))
            val s = EditText(this).apply { setText(old?.sents?.getOrNull(i)?.first ?: ""); hint = "영어 문장"; textSize = 15f; background = null }
            val k = EditText(this).apply { setText(old?.sents?.getOrNull(i)?.second ?: ""); hint = "한글 해석"; textSize = 14f; setTextColor(SUB); background = null }
            box.add(s, 2); box.add(k, 0)
            c.add(box, 10)
            s to k
        }
        val err = tv("", 14f, BAD).apply { background = round(BAD_BG, 12); setPadding(dp(14), dp(10), dp(14), dp(10)); visibility = View.GONE }
        c.add(err, 12)
        val row = LinearLayout(this)
        row.addView(btn("취소", false) { go { customBook(book) } }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        row.addView(btn("GitHub에 저장", true) {
            val w = CWord(book, en.text.toString().trim(), ko.text.toString().trim(), pr.text.toString().trim(),
                sents.map { (s, k) -> s.text.toString().trim() to k.text.toString().trim() })
            val problem = check(w, old)
            if (problem != null) { err.text = problem; err.visibility = View.VISIBLE; return@btn }
            err.visibility = View.GONE
            work("저장하는 중…", { repo.upsertWord(old, w) }) { toast("저장했어요. 학습 앱에는 다음에 단어를 불러올 때 들어가요"); go { customBook(book) } }
        }, LinearLayout.LayoutParams(0, -2, 2f).apply { leftMargin = dp(6) })
        c.add(row, 16)
    }

    private fun check(w: CWord, old: CWord?): String? {
        if (w.en.isBlank()) return "영어 단어를 넣어 주세요"
        if (w.ko.isBlank()) return "뜻을 넣어 주세요"
        if (w.pron.isBlank()) return "한글 발음을 넣어 주세요"
        if (repo.words.any { it.book == w.book && it.en.equals(w.en, true) && !(old != null && it.en == old.en) })
            return "이 단어장에 ‘${w.en}’이(가) 벌써 있어요"
        val re = Repo.highlight(w.en)
        w.sents.forEachIndexed { i, (s, k) ->
            if (s.isBlank() || k.isBlank()) return "예문 ${i + 1}과 해석을 모두 넣어 주세요"
            if (!re.containsMatchIn(s)) return "예문 ${i + 1}에 단어가 없어요. 문장에 ${w.en}을(를) 넣어 주세요"
        }
        return null
    }

    // ---------- 설정 ----------
    private fun settings() {
        tab = "settings"
        val c = page()
        header(c, "설정", "영어 단어 추가", false)
        val box = col().apply { background = round(CARD, 16); setPadding(dp(16), dp(16), dp(16), dp(16)) }
        box.add(tv("GitHub 연결", 16f, TEXT, true))
        val r = LinearLayout(this)
        r.addView(tv("저장소", 14f, SUB), LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(tv("${Repo.OWNER}/${Repo.NAME}", 14f, TEXT, true))
        box.add(r, 10)
        box.add(tv("토큰 (앱 전용 비밀번호)", 13f, SUB, true), 14)
        val tok = EditText(this).apply {
            setText(repo.token); hint = "github_pat_로 시작"; setSingleLine(); textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = round(BG, 12); setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        box.add(tok, 6)
        val st = when {
            repo.token.isBlank() -> tv("아직 연결 안 됨", 14f, SUB, true).apply { background = round(LOCKBG, 12) }
            status.isNotEmpty() -> tv(status, 14f, BAD, true).apply { background = round(BAD_BG, 12) }
            loaded -> tv("✓ 연결됨 · 기본 ${repo.base.size}개 + 추가 ${repo.words.size}개", 14f, OK, true).apply { background = round(OK_BG, 12) }
            else -> tv("확인하는 중…", 14f, SUB, true).apply { background = round(LOCKBG, 12) }
        }
        st.setPadding(dp(12), dp(10), dp(12), dp(10))
        box.add(st, 10)
        box.add(tv("토큰은 이 휴대폰에만 저장돼요. english 저장소만 고칠 수 있는 토큰을 쓰세요.", 13f, SUB), 10)
        c.add(box, 16)
        c.add(btn("토큰 저장하고 연결", true) {
            repo.token = tok.text.toString(); loaded = false; status = ""
            work("연결하는 중…", { repo.loadBase(); repo.loadCustom(); loaded = true })
        }, 14)
        c.add(btn("토큰 만드는 방법 보기", false) { howTo() }, 10)
        c.add(btn("지금 다시 불러오기", false) { loaded = false; status = ""; settings(); reload() }, 10)
    }

    private fun howTo() {
        AlertDialog.Builder(this).setTitle("토큰 만드는 방법")
            .setMessage(
                "1. GitHub 설정 → Developer settings → Personal access tokens → Fine-grained tokens\n" +
                "2. Generate new token\n" +
                "3. Repository access: Only select repositories → english 하나만\n" +
                "4. Permissions → Contents: Read and write\n" +
                "5. 만든 토큰(github_pat_…)을 복사해서 이 앱 설정에 붙여 넣기\n\n" +
                "토큰은 다른 사람에게 보여 주지 마세요."
            )
            .setPositiveButton("GitHub 열기") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/personal-access-tokens/new")))
            }
            .setNegativeButton("닫기", null).show()
    }
}
