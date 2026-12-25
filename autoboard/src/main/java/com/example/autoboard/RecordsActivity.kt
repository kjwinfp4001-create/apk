package com.example.autoboard

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.*
import android.widget.*
import com.example.autoboard.Store.Companion.GROUND
import com.example.autoboard.Store.Companion.INK
import com.example.autoboard.Store.Companion.LINE
import com.example.autoboard.Store.Companion.PAPER
import com.example.autoboard.Store.Companion.SEAL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 두 화면이 같이 쓰는 모양 */
abstract class Page : Activity() {
    protected lateinit var col: LinearLayout
    protected val h = Handler(Looper.getMainLooper())
    protected val soft = Color.rgb(72, 84, 79)
    protected fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    protected val serif: Typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    protected fun text(s: String, size: Float, c: Int = INK, bold: Boolean = false) = TextView(this).apply { text = s; textSize = size; setTextColor(c); if (bold) typeface = serif }
    protected fun btn(s: String, bg: Int, fg: Int, f: () -> Unit) = TextView(this).apply { text = s; textSize = 15f; setTextColor(fg); gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        background = android.graphics.drawable.GradientDrawable().apply { setColor(bg); setStroke(dp(2), if (bg == SEAL) SEAL else INK) }; setOnClickListener { f() } }
    protected fun lp(top: Int = 0, bottom: Int = 0, hh: Int = -2) = LinearLayout.LayoutParams(-1, if (hh < 0) hh else dp(hh)).apply { topMargin = dp(top); bottomMargin = dp(bottom) }
    protected fun row(vararg v: View) = LinearLayout(this).apply { gravity = Gravity.CENTER; for (x in v) addView(x, LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (childCount > 0) marginStart = dp(8) }) }
    override fun onStart() { super.onStart(); AutoService.own(1) }
    override fun onStop() { AutoService.own(-1); super.onStop() }
    override fun onCreate(b: Bundle?) { super.onCreate(b)
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(14), dp(20), dp(24)) }
        window.setDecorFitsSystemWindows(false)
        setContentView(ScrollView(this).apply { setBackgroundColor(GROUND); isFillViewport = true; addView(col)
            setOnApplyWindowInsetsListener { v, i -> val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); v.setPadding(s.left, s.top, s.right, s.bottom); WindowInsets.CONSUMED } }) }
    protected fun head(s: String, side: View? = null) = col.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL
        addView(btn("←", GROUND, INK) { finish() }.apply { contentDescription = "뒤로"; textSize = 20f }, LinearLayout.LayoutParams(dp(48), dp(44))); addView(text(s, 26f, bold = true).apply { setPadding(dp(14), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        side?.let { addView(it, LinearLayout.LayoutParams(-2, dp(44))) } }, lp(bottom = 14))
    protected fun title(r: Rec) = "${Store.NAMES[r.game]}${if (r.game == 0) "" else " ${r.size}줄"} · ${Store.LEVELS[r.level]}" + if (r.ch == 0) "" else "\n${r.chName}${if (r.result == 3) "" else if (r.won) " · 성공" else " · 실패"}${if (r.ch == Challenge.FAST) " · ${r.moves}수" else ""}"
    protected fun date(id: Long): String = SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA).format(Date(id))
}

/** 기록 목록 */
class RecordsActivity : Page() {
    override fun onResume() { super.onResume(); draw(); tick() }
    override fun onPause() { h.removeCallbacksAndMessages(null); super.onPause() }
    private var busy = 0
    private fun tick() { h.postDelayed({ if (Analyzer.progress.size > 0 || busy > 0) draw(); tick() }, 1000) }
    private fun draw() {
        val L = Records(this).list(); val mem = Memory.of(this); busy = Analyzer.progress.size; col.removeAllViews()
        head("기록")
        fun n(k: Int) = L.count { it.result == k }
        col.addView(text("${n(1)}승 ${n(0)}패${if (n(2) > 0) " ${n(2)}무" else ""}", 20f, bold = true), lp())
        col.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL
            addView(text("진 판에서 배운 수 ${mem.size}개", 15f, soft), LinearLayout.LayoutParams(0, -2, 1f))
            if (mem.size > 0) addView(btn("배운 수 지우기", GROUND, INK) { AlertDialog.Builder(this@RecordsActivity).setMessage("배운 수 ${mem.size}개를 다 지울까?").setPositiveButton("지우기") { _, _ -> mem.clear(); draw() }.setNegativeButton("아니", null).show() }.apply { setPadding(dp(12), 0, dp(12), 0) }, LinearLayout.LayoutParams(-2, dp(44)))
        }, lp(top = 4, bottom = 12))
        val un = Unread.list(this).size
        if (un > 0) col.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; addView(text("안 읽힌 화면 ${un}장", 15f, soft), LinearLayout.LayoutParams(0, -2, 1f))
            addView(btn("사진첩에 저장", GROUND, INK) { val k = Unread.export(this@RecordsActivity); Toast.makeText(this@RecordsActivity, "사진첩 → 자동대국에 ${k}장 저장", Toast.LENGTH_LONG).show(); draw() }.apply { setPadding(dp(12), 0, dp(12), 0) }, LinearLayout.LayoutParams(-2, dp(44))) }, lp(bottom = 12))
        if (L.isEmpty()) col.addView(text("아직 끝난 판이 없어. 자동 대국이 끝나면 여기에 모여.", 16f, soft), lp(top = 30))
        for (r in L) col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(PAPER); setPadding(dp(14), dp(12), dp(14), dp(12)); contentDescription = "기록 ${title(r)}"
            if (r.ch > 0) addView(ImageView(this@RecordsActivity).apply { setImageDrawable(getDrawable(Store.CH[r.ch])!!.mutate().also { it.setTint(PAPER) }); setBackgroundColor(if (r.won) SEAL else INK); setPadding(dp(6), dp(6), dp(6), dp(6)) }, LinearLayout.LayoutParams(dp(40), dp(40)))
            else addView(text(Rec.RESULT[r.result], 26f, if (r.result == 0) SEAL else INK, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(40), -2))
            addView(LinearLayout(this@RecordsActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0)
                addView(text(title(r), 17f, bold = true)); addView(text("${date(r.id)} · ${r.plies.size}수 · ${r.why}", 13f, soft))
                val p = Analyzer.progress[r.id]; val w = if (p != null) "이유 찾는 중 $p" else Analyzer.reason(r); if (w.isNotEmpty()) addView(text(w, 14f, if (r.result == 0) SEAL else INK)) }, LinearLayout.LayoutParams(0, -2, 1f))
            setOnClickListener { startActivity(Intent(this@RecordsActivity, GameActivity::class.java).putExtra("id", r.id)) }
        }, lp(bottom = 10))
    }
}

/** 한 판 다시 보기: 판 · 승률 그래프 · 실수 */
class GameActivity : Page() {
    private lateinit var r: Rec; private lateinit var fr: List<String>; private var at = 0
    private lateinit var board: BoardView; private lateinit var graph: Graph; private lateinit var cap: TextView; private lateinit var under: LinearLayout; private var wait = false
    override fun onCreate(b: Bundle?) { super.onCreate(b); val x = Records(this).get(intent.getLongExtra("id", 0)); if (x == null) { finish(); return }; r = x; build() }
    override fun onResume() { super.onResume(); tick() }
    override fun onPause() { h.removeCallbacksAndMessages(null); super.onPause() }
    private fun tick() { h.postDelayed({ if (::r.isInitialized) { val p = Analyzer.progress[r.id]; if (p != null) { wait = true; lower() } else if (wait) { wait = false; Records(this).get(r.id)?.let { r = it }; build() } }; tick() }, 500) }

    private fun build() {
        fr = r.frames(); col.removeAllViews()
        head(title(r), btn("지우기", GROUND, INK) { AlertDialog.Builder(this).setMessage("이 기록을 지울까?").setPositiveButton("지우기") { _, _ -> Records(this).delete(r.id); finish() }.setNegativeButton("아니", null).show() }.apply { setPadding(dp(12), 0, dp(12), 0) })
        col.addView(text("${arrayOf("졌다", "이겼다", "비겼다", "결과 모름")[r.result]} · ${r.why}", 20f, if (r.result == 0) SEAL else INK, true)); col.addView(text("${date(r.id)} · ${r.plies.size}수 · 나는 ${if ((r.game == 0) == (r.me == 1)) "백" else "흑"}", 14f, soft), lp(bottom = 12))
        board = BoardView(); col.addView(board, LinearLayout.LayoutParams(-1, resources.displayMetrics.widthPixels - dp(40)))
        cap = text("", 16f).apply { minLines = 2; setPadding(0, dp(10), 0, dp(6)) }; col.addView(cap)
        col.addView(row(btn("처음", PAPER, INK) { go(0) }, btn("이전", PAPER, INK) { go(at - 1) }, btn("다음", PAPER, INK) { go(at + 1) }, btn("끝", PAPER, INK) { go(r.plies.size) }), lp(bottom = 12))
        graph = Graph(); col.addView(graph, lp(hh = 110)); graph.visibility = if (r.wins == null) View.GONE else View.VISIBLE
        under = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; col.addView(under, lp(top = 10)); lower()
        go(r.mistakes.maxByOrNull { it.from - it.to }?.ply ?: r.plies.size)
    }
    private fun lower() {
        under.removeAllViews(); val p = Analyzer.progress[r.id]
        if (r.result == 3) { under.addView(text("이 판 결과가 뭐였어?", 16f)); under.addView(row(btn("이겼어", PAPER, INK) { set(1) }, btn("졌어", PAPER, INK) { set(0) }, btn("비겼어", PAPER, INK) { set(2) }), lp(top = 8, bottom = 12)) }
        if (p != null) { under.addView(text("다시 계산하는 중 $p", 16f, SEAL, true)); return }
        if (r.ch > 0) { under.addView(text("${r.chName} 챌린지 · ${if (r.result == 3) "결과 모름" else if (r.won) "성공" else "실패"} · ${if (r.ch == Challenge.FAST) "${r.moves}수" else "예외 ${r.exc}번"}", 16f, bold = true)); return }
        if (r.wins == null) { under.addView(btn("실수 찾기", SEAL, Color.WHITE) { analyze() }, lp(hh = 52)); return }
        under.addView(text(if (r.result == 0) "패배한 이유" else "아쉬운 수", 20f, bold = true), lp(bottom = 6))
        if (r.mistakes.isEmpty()) under.addView(text(Analyzer.reason(r), 16f))
        for (m in r.mistakes) under.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(PAPER); setPadding(dp(14), dp(10), dp(14), dp(12))
            addView(text("${m.ply + 1}수 실수 · 승률 ${Analyzer.pc(m.from)} → ${Analyzer.pc(m.to)}", 17f, SEAL, true)); addView(text("둔 수: ${nm(m.ply, r.plies[m.ply].m)}", 15f)); addView(text("더 좋은 수: ${nm(m.ply, m.best)}", 15f)); setOnClickListener { go(m.ply) } }, lp(bottom = 8))
        if (r.result == 0 && r.mistakes.any { it.from - it.to >= .15 }) under.addView(text("같은 모양이 또 나오면 더 좋은 수로 둠.", 14f, soft))
    }
    private fun nm(i: Int, m: String) = Learn.name(r.game, r.size, fr[i], m)
    private fun set(k: Int) { r.result = k; r.why = "직접 알려 줌"; Records(this).save(r); if (k == 0 && r.ch == 0) analyze() else { r.wins = null; build() } }
    private fun analyze() { r.wins = null; r.mistakes = emptyList(); Records(this).save(r); Analyzer.run(this, r.id); wait = true; build() }
    private fun go(i: Int) { at = i.coerceIn(0, r.plies.size); board.invalidate(); graph.invalidate()
        val m = r.mistakes.find { it.ply == at }; val w = r.wins?.let { " · 내 승률 ${Analyzer.pc(it[at])}" } ?: ""
        cap.text = if (m != null) "${at + 1}수 차례$w\n빨강 = 둔 수, 초록 = 더 좋은 수" else if (at == 0) "시작$w" else "$at/${r.plies.size}수 · ${if (r.plies[at - 1].mine) "나" else "상대"}: ${nm(at - 1, r.plies[at - 1].m)}$w" }

    private val good = Color.rgb(20, 120, 80)
    inner class BoardView : View(this@GameActivity) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val b = fr[at]; val m = r.mistakes.find { it.ply == at }; val prev = if (m == null && at > 0) r.plies[at - 1].m else null
            if (r.game == 0) { val s = w / 8; val f = r.me == 2
                fun xy(q: Int): Pair<Float, Float> { val k = if (f) 63 - q else q; return k % 8 * s to k / 8 * s }
                fun sqs(v: String?) = if (v == null || v.length < 4) emptyList() else listOf(Track.sq(v), Track.sq(v.substring(2)))
                for (i in 0 until 64) { val (x, y) = xy(i); p.style = Paint.Style.FILL; p.color = if (i in sqs(prev)) Color.rgb(222, 205, 140) else if ((i % 8 + i / 8) % 2 == 1) Color.rgb(127, 143, 136) else Color.rgb(223, 229, 226); c.drawRect(x, y, x + s, y + s, p)
                    val k = b[i]; if (k != '.') { val t = "♚♛♜♝♞♟"["kqrbnp".indexOf(k.lowercaseChar())] + "\uFE0E"; p.textSize = s * .82f; p.textAlign = Paint.Align.CENTER; val yy = y + s * .79f; p.style = Paint.Style.STROKE; p.strokeWidth = s * .07f; p.color = INK; c.drawText(t, x + s / 2, yy, p); p.style = Paint.Style.FILL; p.color = if (k.isUpperCase()) Color.WHITE else INK; c.drawText(t, x + s / 2, yy, p) } }
                fun arrow(v: String, col: Int) { val (a, z) = sqs(v).ifEmpty { return }; val (x0, y0) = xy(a); val (x1, y1) = xy(z); val dx = x1 - x0; val dy = y1 - y0; val l = kotlin.math.hypot(dx, dy); val ux = dx / l; val uy = dy / l; val ex = x1 + s / 2 - ux * s * .15f; val ey = y1 + s / 2 - uy * s * .15f
                    p.color = col; p.style = Paint.Style.STROKE; p.strokeWidth = s * .13f; c.drawLine(x0 + s / 2, y0 + s / 2, ex - ux * s * .2f, ey - uy * s * .2f, p); p.style = Paint.Style.FILL; c.drawPath(Path().apply { moveTo(ex, ey); lineTo(ex - ux * s * .36f - uy * s * .22f, ey - uy * s * .36f + ux * s * .22f); lineTo(ex - ux * s * .36f + uy * s * .22f, ey - uy * s * .36f - ux * s * .22f); close() }, p) }
                if (m != null) { arrow(r.plies[at].m, SEAL); arrow(m.best, good) }
            } else { val n = r.size; val s = w / n; c.drawColor(Color.rgb(195, 204, 199)); p.style = Paint.Style.FILL; p.color = Color.rgb(93, 107, 101); p.strokeWidth = resources.displayMetrics.density
                for (i in 0 until n) { val o = s / 2 + i * s; c.drawLine(s / 2, o, w - s / 2, o, p); c.drawLine(o, s / 2, o, w - s / 2, p) }
                fun dot(i: Int, rad: Float, col: Int) { p.color = col; c.drawCircle(s / 2 + i % n * s, s / 2 + i / n * s, rad, p) }
                for (i in b.indices) if (b[i] != '0') { dot(i, s * .47f, INK); if (b[i] == '2') dot(i, s * .44f, Color.WHITE) }
                prev?.toIntOrNull()?.let { dot(it, s * .16f, SEAL) }
                if (m != null) { r.plies[at].m.toIntOrNull()?.let { dot(it, s * .44f, SEAL) }; m.best.toIntOrNull()?.let { dot(it, s * .44f, good) } } }
        }
    }
    inner class Graph : View(this@GameActivity) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) { val w = r.wins ?: return; val W = width.toFloat(); val H = height.toFloat(); val n = maxOf(1, w.size - 1); 
            fun x(i: Int): Float { return i * W / n }
            fun y(v: Double): Float { return (H - 6) * (1 - v.toFloat()) + 3 }
            c.drawColor(PAPER); p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = LINE; c.drawLine(0f, H / 2, W, H / 2, p)
            val q = Path(); for (i in w.indices) if (i == 0) q.moveTo(x(i), y(w[i])) else q.lineTo(x(i), y(w[i])); p.color = INK; p.strokeWidth = dp(2).toFloat(); c.drawPath(q, p)
            p.style = Paint.Style.FILL; p.color = SEAL; for (m in r.mistakes) c.drawRect(x(m.ply) - dp(4), y(w[m.ply]) - dp(4), x(m.ply) + dp(4), y(w[m.ply]) + dp(4), p); p.color = good; c.drawRect(x(at) - dp(1), 0f, x(at) + dp(1), H, p)
            p.color = soft; p.textSize = dp(12).toFloat(); p.textAlign = Paint.Align.LEFT; c.drawText("내 승률", dp(6).toFloat(), dp(16).toFloat(), p) }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { parent.requestDisallowInterceptTouchEvent(true); go(Math.round(e.x / width * r.plies.size)); return true }
    }
}
