package com.example.autoboard

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.boardengine.Engines
import java.util.concurrent.Executors

/** 끝난 판을 처음부터 다시 계산해서 실수를 찾고, 진 판이면 기억함 */
object Analyzer {
    private val pool = Executors.newSingleThreadExecutor { Thread(it).apply { priority = Thread.MIN_PRIORITY } }
    private val h = Handler(Looper.getMainLooper())
    val progress = java.util.concurrent.ConcurrentHashMap<Long, String>()
    private var eng: Engines? = null
    @Synchronized fun engines(c: Context) = eng ?: Engines(c.applicationContext, strong = true).also { eng = it }

    fun run(c: Context, id: Long, done: (Rec?) -> Unit = {}) {
        if (progress.putIfAbsent(id, "준비 중") != null) return
        pool.execute {
            val r = try { Records(c).get(id)?.also { work(c, it); Records(c).save(it) } } catch (e: Exception) { Log.e("autoboard", "analyze", e); null }
            progress.remove(id); Log.i("autoboard", "분석 끝 ${r?.mistakes?.size} ${r?.let { reason(it) }}")
            h.post { done(r) }
        }
    }
    /** 한 줄로 된 이유 */
    fun reason(r: Rec): String {
        if (r.ch == Challenge.FAST) return if (r.result == 3) "" else "${r.moves}수" + (if (r.won && !r.whole) " · 중간부터 둠" else ""); if (r.ch > 0) return if (r.result == 3) "" else "예외 ${r.exc}번" + (if (r.dead) " · 고른 기물을 다 잃음" else if (r.ch == 7 && !r.walked) " · 킹이 끝 줄까지 못 감" else "")
        if (r.wins == null) return ""
        val m = r.mistakes.maxByOrNull { it.from - it.to } ?: return if (r.result == 0) "큰 실수 없이 조금씩 밀림" else "큰 실수 없음"
        return "${m.ply + 1}수 실수: ${Learn.name(r.game, r.size, r.frames()[m.ply], r.plies[m.ply].m)}, 승률 ${pc(m.from)} → ${pc(m.to)}"
    }
    fun pc(v: Double) = "${Math.round(v * 100)}%"

    private class Ev(val win: Double, val best: String?)
    private fun work(c: Context, r: Rec) {
        val fr = r.frames(); val n = r.plies.size; val e = engines(c); val om = if (r.game == 2) Omok(r.size) else null
        // 체스: 캐슬링·앙파상까지 맞는 FEN
        val fens = if (r.game == 0) { val t = Track(fr[0].toCharArray()); fr.mapIndexed { i, b -> if (i > 0) t.see(b.toCharArray()); val mine = if (i < n) r.plies[i].mine else !r.plies[n - 1].mine; t.fen(r.side(mine) == 1) } } else emptyList()
        fun side(i: Int) = r.side(if (i < n) r.plies[i].mine else !r.plies[n - 1].mine)
        fun ev(i: Int, deep: Boolean): Ev = when (r.game) {
            0 -> e.chess(fens[i], emptyList(), 2, if (deep) 1500 else 250).let { Ev(it.win, it.move) }
            1 -> { val s = fr[i]; val set = s.indices.filter { s[it] != '0' }.joinToString(" ") { "${if (s[it] == '1') "b" else "w"} ${Engines.vertex(it, r.size)}" }
                e.go(r.size, (if (set.isEmpty()) emptyList() else listOf("set_position $set")) + (if (i > 0 && r.plies[i - 1].m == "pass") listOf("play ${if (side(i) == 1) "w" else "b"} pass") else emptyList()), if (side(i) == 1) 'b' else 'w', 2, if (deep) 600 else if (r.size == 19) 40 else 80)
                    .let { Ev(it.win, it.move?.let { v -> Engines.index(v, r.size).let { k -> if (k < 0) "pass" else "$k" } }) } }
            else -> { val k = om!!.think(ByteArray(r.size * r.size) { (fr[i][it] - '0').toByte() }, side(i), 2, r.ban, if (deep) 3000 else 450); Ev(om.winRate, "$k") }
        }
        val w = DoubleArray(n + 1); val best = arrayOfNulls<String>(n + 1)
        for (i in 0..n) {
            // 바둑을 두는 중이면 모델을 번갈아 바꾸느라 느려져서 기다림
            while (AutoService.instance?.let { it.running && it.onGo } == true) { progress[r.id] = "두는 중이라 대기"; Thread.sleep(500) }
            progress[r.id] = "$i/$n"
            if (i == n && r.result in 0..2) { w[i] = doubleArrayOf(0.0, 1.0, .5)[r.result]; continue }
            val x = try { ev(i, false) } catch (_: IllegalArgumentException) { null }
            val mine = side(i) == r.me; w[i] = if (x == null) (if (i > 0) w[i - 1] else .5) else if (mine) x.win else 1 - x.win; best[i] = x?.best
        }
        // 오목은 차례마다 점수가 출렁여서 내 차례끼리만 비교
        fun after(i: Int) = if (r.game == 2) w[minOf(i + 2, n)] else w[i + 1]
        if (r.game == 2) for (i in 1 until n) if (!r.plies[i].mine) w[i] = (w[i - 1] + w[i + 1]) / 2
        val cand = (0 until n).filter { r.plies[it].mine && r.plies[it].m != "?" && best[it] != null && w[it] >= .15 && w[it] - after(it) >= .1 && best[it] != r.plies[it].m }.sortedByDescending { w[it] - after(it) }.take(6)
        val out = ArrayList<Mistake>()
        for (i in cand) { if (out.size == 3) break; progress[r.id] = "실수 확인 중"
            val d = ev(i, true); val b = d.best ?: continue; if (b == r.plies[i].m || d.win - after(i) < .1) continue       // 깊게 봐도 같은 수면 실수가 아님
            out += Mistake(i, b, d.win, after(i)); w[i] = d.win }
        r.wins = w; r.mistakes = out.sortedBy { it.ply }
        if (r.result == 0) for (m in out) if (m.from - m.to >= .15) Memory.of(c).put(r.game, r.size, fr[m.ply], r.me, if (r.game == 0) castle(fens[m.ply]) else "${r.size}", r.plies[m.ply].m, m.best)
    }
    /** FEN에서 캐슬링·앙파상 부분만 */
    fun castle(fen: String) = fen.split(" ").let { "${it[2]}${it[3]}" }
}
