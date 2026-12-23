package com.example.autoboard

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Bundle
import android.provider.Settings
import android.view.*
import android.widget.*
import com.example.autoboard.Store.Companion.GROUND
import com.example.autoboard.Store.Companion.INK
import com.example.autoboard.Store.Companion.LINE
import com.example.autoboard.Store.Companion.PAPER
import com.example.autoboard.Store.Companion.SEAL

class MainActivity : Activity() {
    private lateinit var st: Store
    private lateinit var col: LinearLayout
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val serif = Typeface.create(Typeface.SERIF, Typeface.BOLD)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); st = Store(this)
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(20)) }
        window.setDecorFitsSystemWindows(false)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(GROUND); isFillViewport = true; addView(col)
            setOnApplyWindowInsetsListener { v, i -> val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); v.setPadding(s.left, s.top, s.right, s.bottom); WindowInsets.CONSUMED }
        })
    }
    override fun onResume() { super.onResume(); render() }
    override fun onStart() { super.onStart(); AutoService.own(1) }
    override fun onStop() { AutoService.own(-1); super.onStop() }

    private fun text(s: String, size: Float, c: Int = INK, bold: Boolean = false) = TextView(this).apply { text = s; textSize = size; setTextColor(c); if (bold) typeface = serif }
    private fun enabled(): Boolean = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?.split(":")?.any { ComponentName.unflattenFromString(it) == ComponentName(this, AutoService::class.java) } == true

    private fun render() {
        col.removeAllViews()
        col.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL
            addView(text("무엇을 둘까", 32f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(btn("기록", GROUND, INK, true) { startActivity(Intent(this@MainActivity, RecordsActivity::class.java)) }, LinearLayout.LayoutParams(dp(76), dp(44)))
        }, lp(bottom = 12))
        val sub = arrayOf("시작 배치를 보고\n기물 자동 세팅", "${st.goSize}줄 판을 읽고\n좋은 자리에 착수", "${st.omokSize}줄 판을 읽고\n다섯 줄 만들기")
        for (g in 0..2) {
            val on = g == st.game
            val card = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(if (on) INK else PAPER); setPadding(dp(12), dp(12), dp(12), dp(12))
                contentDescription = Store.NAMES[g] + if (on) " 선택됨" else ""
                setOnClickListener { st.game = g; render() }
            }
            card.addView(Mini(this, g), LinearLayout.LayoutParams(dp(100), dp(100)))
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(18), 0, 0, 0)
                addView(text(Store.NAMES[g], 26f, if (on) Color.WHITE else INK, true)); addView(text(sub[g], 15f, if (on) Color.WHITE else INK))
            })
            col.addView(card, lp(bottom = 10))
        }
        if (st.game == 0) row("내 색", "아래쪽 기물로 자동") {}
        else row("내 색", Store.SIDES[st.side]) { st.side = (st.side + 1) % 3 }
        row("실력", Store.LEVELS[st.level]) { st.level = (st.level + 1) % 3 }
        if (st.game == 1) row("판 크기", "${st.goSize}줄") { st.goSize = when (st.goSize) { 19 -> 9; 9 -> 13; else -> 19 } }
        if (st.game == 2) { row("판 크기", "${st.omokSize}줄") { st.omokSize = if (st.omokSize == 15) 19 else if (st.omokSize == 19) 13 else 15 }
            row("3·3 금지", if (st.ban) "켬" else "끔") { st.ban = !st.ban } }
        row("판 자동 맞추기", if (st.fit) "켬" else "끔") { st.fit = !st.fit }
        row("끝난 뒤 자동으로", if (st.auto) "켬" else "끔") { st.auto = !st.auto }
        if (st.auto) { row("몇 판까지", if (st.limit == 0) "계속" else "${st.limit}판") { st.limit = when (st.limit) { 5 -> 10; 10 -> 0; else -> 5 } }
            val a = st.macro(st.game, true).size; val c = st.macro(st.game, false).size
            row("녹화한 할 일", if (a + c == 0) "없음 (창에서 녹화)" else "이김 $a · 짐 $c") { if (a + c > 0) android.app.AlertDialog.Builder(this).setMessage("${Store.NAMES[st.game]}에서 녹화한 할 일을 지울까?").setPositiveButton("지우기") { _, _ -> st.macro(st.game, true, emptyList()); st.macro(st.game, false, emptyList()); render() }.setNegativeButton("아니", null).show() } }
        val on = enabled()
        col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        col.addView(text("컴퓨터 상대·연습용. 사람 상대 온라인 대국에서 쓰면 반칙이고 계정이 막힐 수 있음.", 13f, Color.rgb(72, 84, 79)), lp(top = 10, bottom = 12))
        val bar = LinearLayout(this)
        bar.addView(btn("판 위치", GROUND, INK, true) { ready { it.editRect() } }, LinearLayout.LayoutParams(dp(110), dp(60)))
        bar.addView(btn(if (on) "자동 시작" else "권한 켜기", SEAL, Color.WHITE, false) { ready { it.showPanel(); moveTaskToBack(true) } }, LinearLayout.LayoutParams(0, dp(60), 1f).apply { marginStart = dp(10) })
        col.addView(bar)
    }
    private fun ready(f: (AutoService) -> Unit) {
        val s = AutoService.instance
        if (s != null && enabled()) { s.reload(); f(s); return }
        Toast.makeText(this, "설치된 앱 → 자동 대국 → 켜기\n(회색이면 앱 정보 ⋮ → 제한된 설정 허용)", Toast.LENGTH_LONG).show()
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }
    private fun lp(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top); bottomMargin = dp(bottom) }
    private fun row(k: String, v: String, f: () -> Unit) {
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48)
            addView(text(k, 16f), LinearLayout.LayoutParams(0, -2, 1f)); addView(text(v, 18f, bold = true))
            setOnClickListener { f(); render() }
        }, lp())
        col.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(-1, dp(1)))
    }
    private fun btn(s: String, bg: Int, fg: Int, line: Boolean, f: () -> Unit) = TextView(this).apply {
        text = s; textSize = if (line) 16f else 20f; setTextColor(fg); gravity = Gravity.CENTER; if (!line) typeface = serif
        background = android.graphics.drawable.GradientDrawable().apply { setColor(bg); if (line) setStroke(dp(2), INK) }
        isClickable = true; setOnClickListener { f() }
    }

    /** 카드 속 작은 판 그림 */
    private class Mini(c: Context, val g: Int) : View(c) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            if (g == 0) {
                val s = w / 4; val pcs = mapOf(1 to ("♞" to INK), 4 to ("♟" to INK), 6 to ("♟" to INK), 14 to ("♞" to Color.WHITE), 12 to ("♟" to Color.WHITE))
                for (i in 0 until 16) { val x = i % 4 * s; val y = i / 4 * s
                    p.style = Paint.Style.FILL; p.color = if ((i % 4 + i / 4) % 2 == 1) Color.rgb(127, 143, 136) else Color.rgb(223, 229, 226); c.drawRect(x, y, x + s, y + s, p)
                    pcs[i]?.let { (t, k) -> p.textSize = s * .8f; p.textAlign = Paint.Align.CENTER; val yy = y + s * .78f
                        p.style = Paint.Style.STROKE; p.strokeWidth = s * .08f; p.color = INK; c.drawText(t + "\uFE0E", x + s / 2, yy, p); p.style = Paint.Style.FILL; p.color = k; c.drawText(t + "\uFE0E", x + s / 2, yy, p) } }
            } else {
                val n = if (g == 1) 7 else 6; val s = w / n
                c.drawColor(Color.rgb(195, 204, 199)); p.color = Color.rgb(93, 107, 101); p.strokeWidth = resources.displayMetrics.density
                for (i in 0 until n) { val o = s / 2 + i * s; c.drawLine(0f, o, w, o, p); c.drawLine(o, 0f, o, w, p) }
                val st = if (g == 1) listOf(1, 1, 0, 2, 1, 1, 2, 2, 0, 4, 3, 1, 5, 4, 0, 4, 5, 1, 1, 4, 0, 3, 2, 2) else listOf(1, 4, 0, 2, 3, 0, 3, 2, 0, 1, 2, 1, 2, 2, 1, 3, 4, 1, 4, 3, 1, 4, 1, 2)
                for (k in st.indices step 3) { p.color = intArrayOf(INK, Color.WHITE, SEAL)[st[k + 2]]; c.drawCircle(s / 2 + st[k] * s, s / 2 + st[k + 1] * s, s * .44f, p) }
            }
        }
    }
}
