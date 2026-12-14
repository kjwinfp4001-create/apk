package com.example.numacro

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*

class MainActivity : Activity() {
    private val Y = MacroService.YELLOW
    private val K = MacroService.INK
    private lateinit var store: Store
    private lateinit var status: TextView
    private lateinit var a11yBtn: TextView
    private lateinit var panelBtn: TextView
    private lateinit var stopBtn: TextView
    private lateinit var rangeInfo: TextView
    private lateinit var actList: LinearLayout

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    private fun bg(c: Int, r: Int = 12, s: Int = 0) = GradientDrawable().apply {
        setColor(c); cornerRadius = dp(r).toFloat(); if (s > 0) setStroke(dp(s), K)
    }
    private fun txt(s: String, size: Float = 14f, bold: Boolean = false, color: Int = K) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun btn(s: String, fill: Int, fg: Int = K, onClick: () -> Unit) = TextView(this).apply {
        text = s; textSize = 15f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        background = bg(fill, 10, 2); setPadding(dp(12), dp(12), dp(12), dp(12)); setOnClickListener { onClick() }
    }
    private fun card(title: String, num: String, body: LinearLayout.() -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = bg(Color.WHITE, 14, 2)
        setPadding(dp(14), dp(12), dp(14), dp(14))
        val head = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this@MainActivity).apply {
            text = num; setTextColor(Y); textSize = 12f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(K) }
        }, LinearLayout.LayoutParams(dp(22), dp(22)))
        head.addView(txt("  $title", 15f, true))
        addView(head)
        body()
    }
    private fun seg(labels: List<String>, sel: Int, onSel: (Int) -> Unit) = LinearLayout(this).apply {
        background = bg(Color.WHITE, 10, 2); setPadding(dp(2), dp(2), dp(2), dp(2))
        val views = mutableListOf<TextView>()
        fun paint(s: Int) = views.forEachIndexed { i, v ->
            v.background = if (i == s) bg(K, 8) else null; v.setTextColor(if (i == s) Y else K)
        }
        labels.forEachIndexed { i, l ->
            val v = txt(l, 15f, true).apply { gravity = Gravity.CENTER; setPadding(dp(8), dp(10), dp(8), dp(10)) }
            v.setOnClickListener { paint(i); onSel(i) }
            views += v; addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        paint(sel)
    }
    private fun numInput(v: Long, onChange: (Long) -> Unit) = EditText(this).apply {
        setText(v.toString()); inputType = InputType.TYPE_CLASS_NUMBER; textSize = 18f
        typeface = Typeface.DEFAULT_BOLD; background = bg(Color.WHITE, 10, 2); setPadding(dp(12), dp(10), dp(12), dp(10))
        addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { s.toString().toLongOrNull()?.let(onChange) }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
    }
    private fun gapTop(v: android.view.View, top: Int = 10) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        store = Store(this)
        window.statusBarColor = K

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(40)) }

        // 머리
        val header = LinearLayout(this).apply {
            setBackgroundColor(K); setPadding(dp(18), dp(16), dp(18), dp(16)); gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(txt("숫자 ", 20f, true, Color.WHITE)); header.addView(txt("매크로", 20f, true, Y))
        status = txt("", 13f, false, Color.LTGRAY).apply { gravity = Gravity.END }
        header.addView(status, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // 0. 준비
        col.addView(card("준비", "0") {
            addView(txt("접근성 권한을 켜면 게임 위에 떠 있는 패널이 나와요. 화면 읽기·터치는 이 권한으로만 해요.", 13f, color = Color.DKGRAY), gapTop(this, 6))
            a11yBtn = btn("접근성 켜기", Y) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            addView(a11yBtn, gapTop(this))
            panelBtn = btn("떠 있는 패널 숨기기", Color.WHITE) {
                val s = MacroService.instance ?: return@btn
                if (s.panelShown()) s.hidePanel() else s.wake(); refresh()
            }
            addView(panelBtn, gapTop(this, 8))
            stopBtn = btn("작동 멈추기", Color.rgb(178, 34, 34), Color.WHITE) {
                MacroService.instance?.shutdown(); refresh()
            }
            addView(stopBtn, gapTop(this, 8))
        })

        // 1. 범위
        col.addView(card("인식 범위", "1") {
            rangeInfo = txt("", 13f, color = Color.DKGRAY)
            addView(rangeInfo, gapTop(this, 6))
        }, gapTop(col, 12))

        // 2. 목표
        col.addView(card("목표 숫자", "2") {
            addView(numInput(store.target) { store.target = it }, gapTop(this))
            addView(seg(listOf("같음", "이상", "이하"), store.cond) { store.cond = it }, gapTop(this, 8))
        }, gapTop(col, 12))

        // 3. 행동
        col.addView(card("행동", "3") {
            addView(txt("패널의 [행동]을 누르고 게임 화면을 누르면 저장돼요. 짧게=터치, 끌기=드래그, 0.5초 넘게=꾹누르기, 끌고 끝에서 멈추기=드래그+꾹. 손 떼면 게임에서도 바로 실행돼요.", 13f, color = Color.DKGRAY), gapTop(this, 6))
            actList = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            addView(actList, gapTop(this, 6))
            addView(btn("행동 모두 지우기", Color.WHITE) { store.acts = emptyList(); refresh() }, gapTop(this, 8))
            val row = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(txt("행동 사이 간격(ms)  ", 14f))
            row.addView(numInput(store.gapMs) { store.gapMs = it }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(row, gapTop(this))
            val row2 = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            row2.addView(txt("터치 누르는 시간(ms)  ", 14f))
            row2.addView(numInput(store.tapMs) { store.tapMs = it }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(row2, gapTop(this, 8))
            addView(txt("게임이 터치를 가끔 못 알아채면 150~200으로 올려 보세요.", 12f, color = Color.GRAY), gapTop(this, 4))
        }, gapTop(col, 12))

        // 4. 실행 후
        col.addView(card("실행 후", "4") {
            addView(seg(listOf("다시 감시", "정지"), store.after) { store.after = it }, gapTop(this))
            val row = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(txt("숫자 읽는 간격(ms)  ", 14f))
            row.addView(numInput(store.scanMs) { store.scanMs = it.coerceAtLeast(350) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(row, gapTop(this))
        }, gapTop(col, 12))

        col.addView(txt("목표 숫자가 두 번 연속 읽히면 행동을 실행해요 (잘못 읽음 방지).", 12f, color = Color.GRAY).apply { gravity = Gravity.CENTER }, gapTop(col, 14))

        val scroll = ScrollView(this).apply { setBackgroundColor(Color.rgb(245, 245, 245)); addView(col) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(header); addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        })
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val s = MacroService.instance
        status.text = when { s == null -> "권한 꺼짐"; s.running -> "● 감시 중"; else -> "● 준비됨" }
        status.setTextColor(if (s == null) Color.LTGRAY else Y)
        a11yBtn.text = if (s == null) "접근성 켜기" else "접근성 켜짐 ✓"
        a11yBtn.background = bg(if (s == null) Y else Color.WHITE, 10, 2)
        panelBtn.alpha = if (s == null) 0.4f else 1f
        panelBtn.text = if (s?.panelShown() == false) "떠 있는 패널 보이기 (다시 켜기)" else "떠 있는 패널 숨기기"
        stopBtn.alpha = if (s == null) 0.4f else 1f

        val r = store.range
        rangeInfo.text = if (r == null) "아직 없음 — 패널의 [범위]를 누르고 숫자 위를 끌어서 정하세요."
        else "저장됨 (${r[0]}, ${r[1]}) ~ (${r[2]}, ${r[3]})" + (s?.lastRead?.let { "\n최근 읽은 숫자: $it" } ?: "")

        actList.removeAllViews()
        val acts = store.acts
        if (acts.isEmpty()) actList.addView(txt("저장된 행동 없음", 13f, color = Color.GRAY))
        acts.forEachIndexed { i, a ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; background = bg(Color.rgb(244, 244, 244), 8)
                setPadding(dp(8), dp(6), dp(6), dp(6))
            }
            row.addView(TextView(this).apply {
                text = "${i + 1}"; gravity = Gravity.CENTER; setTextColor(K); typeface = Typeface.DEFAULT_BOLD
                background = bg(Y, 6)
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            row.addView(txt("  ${a.name()}", 14f, true), LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT))
            val d = when (a.type) {
                1 -> "(${a.x.toInt()},${a.y.toInt()})→(${a.x2.toInt()},${a.y2.toInt()}) ${a.ms}ms"
                2 -> "(${a.x.toInt()},${a.y.toInt()}) ${"%.1f".format(a.ms / 1000f)}초"
                3 -> "(${a.x.toInt()},${a.y.toInt()})→(${a.x2.toInt()},${a.y2.toInt()}) ${a.ms}ms + 꾹 ${"%.1f".format(a.hold / 1000f)}초"
                else -> "(${a.x.toInt()},${a.y.toInt()})"
            }
            row.addView(txt(d, 12f, color = Color.DKGRAY), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply {
                text = "삭제"; textSize = 12f; setTextColor(K); background = bg(Color.WHITE, 6, 1)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setOnClickListener { store.acts = acts.filterIndexed { j, _ -> j != i }; refresh() }
            })
            actList.addView(row, gapTop(actList, 6))
        }
    }
}
