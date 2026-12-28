package com.example.adder

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.CheckBox
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
    private val WARN = Color.parseColor("#C26A12")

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
        screen = homeRef
        go(screen)
        reload()
        Thread { try { Pron.load { assets.open("dict.txt") } } catch (_: Exception) { } }.start()
        Importer.pdfText = { bytes ->
            com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(applicationContext)
            com.tom_roush.pdfbox.pdmodel.PDDocument.load(bytes).use { com.tom_roush.pdfbox.text.PDFTextStripper().getText(it) }
        }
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
        if (!loaded) c.add(tv("불러오는 중…", 14f, SUB), 10)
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
        c.add(btn("파일로 한 번에 넣기", true) { startImport(repo.books.firstOrNull(), repo.books.isEmpty()) }, 8)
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
                l.add(tv("${w.ko}${if (w.pron.isNotBlank()) " · " + w.pron else ""} · 예문 ${w.sents.count { it.first.isNotBlank() }}개", 13f, SUB), 2)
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
        c.add(btn("파일로 한 번에 넣기", false) { startImport(book, false) }, 10)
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
        val pr = field(c, "한글 발음", old?.pron ?: "", "비우면 자동으로 채워요")
        val prNote = tv("", 13f, SUB)
        val autoRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        autoRow.addView(small("발음 자동", ACC, SOFT, "발음 자동으로 채우기") {
            val p = Pron.auto(en.text.toString())
            prNote.text = when {
                !Pron.ready -> "발음 사전을 여는 중이에요. 잠시 뒤 다시 눌러 주세요"
                p.isEmpty() -> "사전에 없는 단어예요. 직접 써 주세요"
                else -> { pr.setText(p); "자동으로 채웠어요. 틀리면 고쳐 주세요" }
            }
        })
        autoRow.addView(prNote, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        c.add(autoRow, 8)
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
            if (pr.text.isBlank()) pr.setText(Pron.auto(en.text.toString()))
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
        if (repo.words.any { it.book == w.book && it.en.equals(w.en, true) && !(old != null && it.en == old.en) })
            return "이 단어장에 ‘${w.en}’이(가) 벌써 있어요"
        val re = Repo.highlight(w.en)
        w.sents.forEachIndexed { i, (s, k) ->
            if (s.isBlank() && k.isBlank()) return@forEachIndexed // 예문은 없어도 돼요
            if (s.isBlank()) return "예문 ${i + 1}의 영어 문장을 넣어 주세요"
            if (!re.containsMatchIn(s)) return "예문 ${i + 1}에 단어가 없어요. 문장에 ${w.en}을(를) 넣어 주세요"
        }
        return null
    }

    // ---------- 파일로 한 번에 넣기 ----------
    private class Item(
        var en: String, var ko: String, var pron: String, var auto: Boolean,
        val sents: List<Pair<String, String>>, val bad: List<Int>, val line: Int,
        val dupFile: Boolean, val dupBook: Boolean, var on: Boolean = false
    ) {
        fun err(): String? = when {
            en.isBlank() -> "단어가 비어 있어요"
            !en.any { it in 'a'..'z' || it in 'A'..'Z' } -> "영어 단어가 아니에요"
            ko.isBlank() -> "뜻이 비어 있어요. 위에 써 주세요"
            else -> null
        }
    }

    private var impBook: String? = null
    private var impNew = false
    private var impNewName = ""
    private var impErr = ""
    private var items: List<Item> = emptyList()
    private var impFile = ""
    private val PICK = 7

    private fun startImport(book: String?, asNew: Boolean) {
        impBook = book; impNew = asNew || book == null; impErr = ""
        go { importScreen() }
    }

    private fun importScreen() {
        val c = page()
        header(c, "파일로 넣기", "추가 단어장", true)
        c.add(tv("1. 넣을 단어장", 13f, SUB, true), 18)
        val seg = LinearLayout(this).apply { background = round(CARD, 14); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        listOf(false to "기존 단어장", true to "새 단어장").forEach { (nw, t) ->
            val on = impNew == nw
            seg.addView(tv(t, 15f, if (on) Color.WHITE else SUB, on).apply {
                gravity = Gravity.CENTER; minHeight = dp(44)
                if (on) background = round(ACC, 12)
                setOnClickListener {
                    if (!nw && repo.books.isEmpty()) { toast("아직 추가 단어장이 없어요. 새 단어장을 만들어요"); return@setOnClickListener }
                    impNew = nw; importScreen()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        c.add(seg, 6)
        if (impNew) {
            val e = EditText(this).apply {
                hint = "새 단어장 이름"; setSingleLine(); setText(impNewName); textSize = 16f
                background = round(CARD, 12); setPadding(dp(14), dp(12), dp(14), dp(12))
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                    override fun afterTextChanged(s: Editable?) { impNewName = s.toString() }
                })
            }
            c.add(e, 8)
        } else {
            if (impBook == null || impBook !in repo.books) impBook = repo.books.firstOrNull()
            repo.books.forEach { b ->
                val on = b == impBook
                c.add(tv((if (on) "●  " else "○  ") + b, 16f, if (on) ACC else TEXT, on).apply {
                    background = round(if (on) SOFT else CARD, 12); setPadding(dp(14), dp(12), dp(14), dp(12))
                    setOnClickListener { impBook = b; importScreen() }
                }, 6)
            }
        }
        c.add(tv("2. 파일 고르기", 13f, SUB, true), 18)
        c.add(btn("파일 고르기  (엑셀 · txt · PDF)", true) { pickFile() }, 6)
        if (impErr.isNotEmpty()) c.add(tv(impErr, 14f, BAD).apply { background = round(BAD_BG, 12); setPadding(dp(14), dp(10), dp(14), dp(10)) }, 10)
        val ex = col().apply { background = round(CARD, 14); setPadding(dp(16), dp(14), dp(16), dp(14)) }
        ex.add(tv("이렇게 써요", 15f, TEXT, true))
        ex.add(tv("friend, 친구, f렌드", 16f, TEXT, true).apply {
            typeface = Typeface.MONOSPACE; background = round(BG, 8); setPadding(dp(10), dp(8), dp(10), dp(8))
        }, 8)
        ex.add(tv("· 한 줄에 단어 하나\n· 순서: 단어, 뜻, 발음, 예문1, 해석1, 예문2, 해석2, 예문3, 해석3\n· 쉼표(,)나 | 로 칸 나누기\n· 단어와 뜻만 꼭 써요\n· 발음이 비면 자동으로 채워요\n· 예문은 없어도 돼요\n· 엑셀은 칸(열) 순서만 같으면 돼요", 13f, SUB).apply { setLineSpacing(0f, 1.3f) }, 8)
        c.add(ex, 16)
    }

    private fun targetName(): String? {
        if (!impNew) return impBook
        val n = impNewName.trim()
        nameOk(n)?.let { impErr = it; importScreen(); return null }
        return n
    }

    private fun pickFile() {
        val t = targetName() ?: return
        if (impNew) impBook = t
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                "text/plain", "text/csv", "text/comma-separated-values", "application/pdf",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.ms-excel", "application/octet-stream"
            ))
        }
        try { startActivityForResult(i, PICK) } catch (e: Exception) { toast("파일을 고를 수 없어요") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != PICK || res != RESULT_OK) return
        val uri = data?.data ?: return
        readPicked(uri)
    }

    private fun fileName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) return it.getString(0) ?: "파일"
            }
        } catch (_: Exception) { }
        return uri.lastPathSegment ?: "파일"
    }

    private fun readPicked(uri: Uri) {
        val book = impBook ?: return
        val name = fileName(uri)
        toast("파일 읽는 중…")
        Thread {
            var err: String? = null
            var list: List<Item> = emptyList()
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw Importer.Bad("파일을 열 수 없어요")
                if (bytes.size > 20 * 1024 * 1024) throw Importer.Bad("파일이 너무 커요 (20MB까지)")
                var n = 0
                while (!Pron.ready && n++ < 50) Thread.sleep(100)
                list = build(Importer.read(name, bytes), book)
                if (list.isEmpty()) throw Importer.Bad("읽을 수 있는 줄이 없어요. 칸 나누기를 확인해 주세요")
            } catch (e: Importer.Bad) { err = e.message } catch (e: OutOfMemoryError) { err = "파일이 너무 커요" } catch (e: Exception) { err = "파일을 읽지 못했어요" }
            ui.post {
                if (err != null) { impErr = err!!; go { importScreen() } }
                else { impErr = ""; items = list; impFile = name; go { preview() } }
            }
        }.start()
    }

    private fun build(rows0: List<List<String>>, book: String): List<Item> {
        var rows = rows0
        if (rows.isNotEmpty() && Regex("^(단어|word|영어|영단어)$", RegexOption.IGNORE_CASE).matches(rows[0].getOrNull(0)?.trim() ?: "")) rows = rows.drop(1)
        val have = repo.words.filter { it.book == book }.map { it.en.lowercase() }.toSet()
        val seen = HashSet<String>()
        return rows.mapIndexed { idx, r ->
            val en = r.getOrNull(0)?.trim() ?: ""
            val ko = r.getOrNull(1)?.trim() ?: ""
            var pron = r.getOrNull(2)?.trim() ?: ""
            var auto = false
            if (en.isNotEmpty() && pron.isEmpty()) { pron = Pron.auto(en); auto = pron.isNotEmpty() }
            val re = if (en.isNotEmpty()) Repo.highlight(en) else null
            val ss = mutableListOf<Pair<String, String>>()
            val bad = mutableListOf<Int>()
            for (k in 0 until 3) {
                val a = r.getOrNull(3 + k * 2)?.trim() ?: ""
                val b = r.getOrNull(4 + k * 2)?.trim() ?: ""
                if (a.isEmpty()) continue
                if (re != null && re.containsMatchIn(a)) ss.add(a to b) else bad.add(k + 1)
            }
            val key = en.lowercase()
            val it = Item(en, ko, pron, auto, ss, bad, idx + 1, key in seen, key in have)
            seen.add(key)
            it.on = it.err() == null && !it.dupBook && !it.dupFile
            it
        }
    }

    private fun preview() {
        val book = impBook ?: return
        val c = page()
        header(c, "미리보기", "$impFile → $book", true)
        val sum = LinearLayout(this).apply { background = round(CARD, 14); setPadding(0, dp(10), 0, dp(10)) }
        val cnt = tv("", 22f, ACC, true)
        fun cell(v: View, label: String) = col().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(v); addView(tv(label, 12f, SUB))
        }
        val errs = items.count { it.err() != null }
        val warns = items.count { it.err() == null && (it.dupBook || it.dupFile || it.bad.isNotEmpty() || it.pron.isBlank()) }
        sum.addView(cell(tv("${items.size}", 22f, TEXT, true), "읽은 줄"), LinearLayout.LayoutParams(0, -2, 1f))
        sum.addView(cell(cnt, "넣을 단어"), LinearLayout.LayoutParams(0, -2, 1f))
        sum.addView(cell(tv("$errs", 22f, BAD, true), "고칠 것"), LinearLayout.LayoutParams(0, -2, 1f))
        sum.addView(cell(tv("$warns", 22f, WARN, true), "확인"), LinearLayout.LayoutParams(0, -2, 1f))
        c.add(sum, 14)
        val save = btn("", true) { saveImport(book) }
        fun refresh() {
            val n = items.count { it.on }
            cnt.text = "$n"; save.text = "${n}개 한 번에 넣기"; save.isEnabled = n > 0; save.alpha = if (n > 0) 1f else 0.4f
        }
        items.forEach { it ->
            val box = LinearLayout(this).apply { background = round(CARD, 14); setPadding(dp(8), dp(10), dp(12), dp(12)) }
            val cb = CheckBox(this)
            val body = col()
            val msg = tv("", 13f, BAD)
            fun paint() {
                val e = it.err()
                cb.isEnabled = e == null
                if (e != null) { it.on = false; cb.isChecked = false }
                box.alpha = if (it.on) 1f else 0.6f
                val m = mutableListOf<String>()
                if (e != null) m.add(e)
                if (it.dupFile) m.add("파일 안에 같은 단어가 또 있어요")
                if (it.dupBook) m.add("이미 있는 단어예요. 체크하면 새 내용으로 바뀌어요")
                if (it.bad.isNotEmpty()) m.add("예문 ${it.bad.joinToString(", ")}에 단어가 없어서 그 예문은 빼고 넣어요")
                if (it.en.isNotBlank() && it.pron.isBlank()) m.add("사전에 없는 단어라 발음이 비어 있어요. 직접 써도 돼요")
                msg.text = m.joinToString("\n")
                msg.setTextColor(if (e != null) BAD else WARN)
                msg.visibility = if (m.isEmpty()) View.GONE else View.VISIBLE
            }
            cb.isChecked = it.on
            cb.setOnCheckedChangeListener { _, on -> it.on = on; paint(); refresh() }
            body.add(tv((it.en.ifBlank { "(빈 칸)" }) + "   ${it.line}번째 줄", 17f, TEXT, true))
            fun mini(label: String, value: String, hintText: String, tag: Boolean, onChange: (String) -> Unit): LinearLayout {
                val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                r.addView(tv(label, 12f, SUB), LinearLayout.LayoutParams(dp(34), -2))
                val e = EditText(this).apply {
                    setText(value); hint = hintText; setSingleLine(); textSize = 15f
                    background = round(BG, 8); setPadding(dp(10), dp(8), dp(10), dp(8))
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                        override fun afterTextChanged(s: Editable?) { onChange(s.toString().trim()) }
                    })
                }
                r.addView(e, LinearLayout.LayoutParams(0, -2, 1f))
                if (tag) r.addView(pill("자동", ACC, SOFT), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
                return r
            }
            body.add(mini("뜻", it.ko, "뜻 쓰기", false) { v ->
                val was = it.err() == null; it.ko = v
                val now = it.err() == null
                if (!was && now) { it.on = true; cb.isChecked = true }
                paint(); refresh()
            }, 6)
            body.add(mini("발음", it.pron, "비어 있음", it.auto) { v -> it.pron = v; it.auto = false; paint() }, 6)
            it.sents.forEach { (s, k) ->
                body.add(TextView(this).apply { text = highlighted(s, it.en); textSize = 13f; setTextColor(TEXT) }, 6)
                if (k.isNotBlank()) body.add(tv(k, 12f, SUB), 1)
            }
            body.add(msg, 6)
            box.addView(cb, LinearLayout.LayoutParams(-2, -2))
            box.addView(body, LinearLayout.LayoutParams(0, -2, 1f))
            paint()
            c.add(box, 8)
        }
        c.add(save, 16)
        refresh()
    }

    private fun highlighted(s: String, w: String): CharSequence {
        val sp = android.text.SpannableString(s)
        Repo.highlight(w).find(s)?.let { m ->
            sp.setSpan(android.text.style.ForegroundColorSpan(ACC), m.range.first, m.range.last + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(android.text.style.StyleSpan(Typeface.BOLD), m.range.first, m.range.last + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sp
    }

    private fun saveImport(book: String) {
        val sel = LinkedHashMap<String, Item>()
        items.filter { it.on && it.err() == null }.forEach { sel[it.en.lowercase()] = it }
        if (sel.isEmpty()) return
        val list = sel.values.map { CWord(book, it.en, it.ko, it.pron, it.sents) }
        var ok = false
        work("저장하는 중…", { repo.bulkUpsert(book, list); ok = true }) {
            if (ok) {
                status = ""
                AlertDialog.Builder(this).setTitle("완료")
                    .setMessage("‘$book’에 단어 ${list.size}개를 넣었어요.\n학생 앱에는 1분 안에 나와요.")
                    .setPositiveButton("확인", null).show()
                items = emptyList()
                go { customBook(book) }
            } else screen()
        }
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
        val st = when {
            status.isNotEmpty() -> tv(status, 14f, BAD, true).apply { background = round(BAD_BG, 12) }
            loaded -> tv("✓ 연결됨 · 기본 ${repo.base.size}개 + 추가 ${repo.words.size}개", 14f, OK, true).apply { background = round(OK_BG, 12) }
            else -> tv("확인하는 중…", 14f, SUB, true).apply { background = round(LOCKBG, 12) }
        }
        st.setPadding(dp(12), dp(10), dp(12), dp(10))
        box.add(st, 10)
        box.add(tv("추가한 단어는 학생들의 영어 단어 앱에 자동으로 들어가요.", 13f, SUB), 10)
        c.add(box, 16)
        c.add(btn("지금 다시 불러오기", false) { loaded = false; status = ""; settings(); reload() }, 10)
    }
}
