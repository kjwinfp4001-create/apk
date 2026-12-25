package com.example.boardengine

import android.content.Context
import java.io.BufferedWriter
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** 답: move = 체스 "e2e4" / 바둑 "D4"·"pass" (없으면 null), win = 둘 차례인 쪽 승률 0~1, lead = 집 차이 */
class Reply(val move: String?, val win: Double, val lead: Double? = null, /** 체스: 몇 수 만에 메이트 */ val mate: Int? = null)

/** 체스(Stockfish 11) · 바둑(KataGo) 엔진을 따로 실행해서 말을 주고받음. 메인 스레드에서 부르지 말 것 */
class Engines(private val ctx: Context, /** 최강을 더 세게: 최신 Stockfish + 큰 바둑 모델 */ private val strong: Boolean = false) {
    private class Proc(cmd: List<String>, dir: File, env: Map<String, String> = emptyMap()) {
        private val p = ProcessBuilder(cmd).also { it.environment().putAll(env) }.directory(dir).redirectErrorStream(true).start()
        private val out: BufferedWriter = p.outputStream.bufferedWriter()
        private val q = LinkedBlockingQueue<String>()
        init {
            Thread {
                try { p.inputStream.bufferedReader().forEachLine { q.put(it) } } catch (_: Exception) {}
                q.put(EOF)
            }.apply { isDaemon = true }.start()
        }
        fun send(s: String) { out.write(s); out.write("\n"); out.flush() }
        fun line(ms: Long): String {
            val s = q.poll(ms, TimeUnit.MILLISECONDS) ?: throw IllegalStateException("엔진 응답 없음")
            if (s === EOF) throw IllegalStateException("엔진 꺼짐")
            return s
        }
        fun kill() { runCatching { p.destroyForcibly() } }
        companion object { private val EOF = String(charArrayOf('E', 'O', 'F')) }
    }

    private val lib = ctx.applicationInfo.nativeLibraryDir
    private val cores = Runtime.getRuntime().availableProcessors()
    private var sf: Proc? = null
    private var sfNew: Proc? = null; private var newBad = false; private var sfHash = 0; private var sfRule = "off"
    private val hard = (cores * 3 / 4).coerceIn(1, 6)
    private var kata: Proc? = null; private var kataNet = ""
    private var rap: Proc? = null; private var rapSize = 0; private var rapBan = 0
    /** 무적이 안 돌아 내려갔는지 (바둑 큰 모델 / 오목 Rapfi) */
    @Volatile var godGoBad = false; private set
    @Volatile var godOmokBad = false; private set

    // ───── 체스 ─────
    @Synchronized
    fun chess(fen: String?, moves: List<String>, level: Int, ms: Int? = null, /** 챌린지 규칙 (없으면 off) */ rule: String = "off"): Reply {
        if (strong && (level >= 2 || rule != "off") && !newBad && File("$lib/libstockfish19.so").exists()) {
            try {
                val p = sfNew ?: Proc(listOf("$lib/libstockfish19.so"), ctx.filesDir).also {
                    sfNew = it; it.send("uci"); while (it.line(30000) != "uciok") {}
                    it.send("setoption name Threads value $hard"); sfHash = 0; sfRule = "off"
                    it.send("isready"); while (it.line(30000) != "readyok") {}
                }
                val hash = if (level == 3) 256 else 64
                if (sfHash < hash) { p.send("setoption name Hash value $hash"); p.send("isready"); while (p.line(30000) != "readyok") {}; sfHash = hash }
                val t = ms ?: if (level == 3) 10000 else 3000
                // 지난 수들은 규칙을 끈 채로 넣어야 예외로 둔 수도 받아들임
                if (sfRule != "off") p.send("setoption name Challenge value off")
                if (sfRule != rule) p.send("setoption name Clear Hash")
                sfRule = rule
                if (rule != "off" && !rule.endsWith(" 1") && !rule.startsWith("rush")) return trap(p, fen, moves, t, rule)      // 킹 산책·스피드런은 원래 방식이 나음
                return ask(p, fen, moves, "go movetime $t", t + 15000L, if (rule == "off") null else "setoption name Challenge value $rule")
            } catch (e: Exception) { android.util.Log.e("boardengine", "새 체스 엔진", e); sfNew?.kill(); sfNew = null; if (moves.isNotEmpty() && fen != null) throw e; newBad = true }   // 안 되는 폰이면 예전 엔진으로
        }
        if (rule != "off") throw IllegalStateException("챌린지 못 함")
        try {
            val p = sf ?: Proc(listOf("$lib/libstockfish.so"), ctx.filesDir).also {
                sf = it; it.send("uci"); while (it.line(8000) != "uciok") {}
                it.send("setoption name Threads value ${(cores / 2).coerceIn(1, 4)}")
                it.send("setoption name Hash value 32")
            }
            p.send("setoption name Skill Level value ${intArrayOf(0, 7, 20)[minOf(level, 2)]}")
            return ask(p, fen, moves, if (ms != null) "go movetime $ms" else arrayOf("go depth 2", "go movetime 350", "go movetime 1500")[minOf(level, 2)], (ms ?: 0) + 15000L)
        } catch (e: Exception) { sf?.kill(); sf = null; throw e }
    }
    /**
     * 챌린지: 상대가 완벽하다고 보면 금방 포기한 듯이 두므로, 후보 수마다 상대가 실수할 가능성까지 따져서 고름.
     * 1) 좋은 후보 6개를 찾고 2) 후보마다 상대의 모든 대답을 얕게(상대 눈에 보이는 값) · 깊게(진짜 값) 재서
     * 3) 얼핏 좋아 보이는 대답을 상대가 고를 확률로 평균
     */
    private fun trap(p: Proc, fen: String?, moves: List<String>, ms: Int, rule: String): Reply {
        try {
            val (best, d) = many(p, fen, moves, rule, 6, (ms * .4).toInt()); if (best == null) return Reply(null, .5)
            val wide = d.values.maxOfOrNull { it.size } ?: 0; val c = LinkedHashMap(d.filterValues { it.size == wide }.maxByOrNull { it.key }?.value ?: emptyMap<String, Int>())
            if (best !in c) c[best] = c.values.maxOrNull() ?: 0
            val top = c.getValue(best); val win = if (top >= 29000) 1.0 else if (top <= -29000) 0.0 else 1 / (1 + Math.exp(-top / 280.0)); val mate = if (top >= 29000) 30000 - top else null
            if (c.size == 1 || top >= 29000) return Reply(best, win, null, mate)
            val each = (ms * .6 / c.size).toInt(); var pick = best; var high = -9.0
            for ((m, v) in c) {
                val (_, r) = many(p, fen, moves + m, rule, 250, each); val n = r.values.maxOfOrNull { it.size } ?: 0; val ds = r.filter { it.key > 0 && it.value.size == n }.keys.sorted()
                val e = if (ds.isEmpty()) worth(v) else {
                    val near = r.getValue(ds[minOf(1, ds.size - 1)]); val far = r.getValue(ds.last()); val t = near.values.max()
                    val q = near.mapValues { Math.exp(maxOf(-50.0, (it.value - t) / 100.0)) }; val z = q.values.sum()
                    .4 * worth(v) + .6 * near.keys.sumOf { (.85 * q.getValue(it) / z + .15 / n) * worth(-(far[it] ?: near.getValue(it))) }
                }
                if (e > high) { high = e; pick = m }
            }
            android.util.Log.i("boardengine", "챌린지 후보 ${c.size}개, 으뜸 $best → 고름 $pick")
            return Reply(pick, win, null, null)
        } finally { runCatching { p.send("setoption name MultiPV value 1") } }      // 평소 두기에 영향이 없게 되돌림
    }
    private fun worth(v: Int) = 1 / (1 + Math.exp(-v / 300.0)) + .01 * (v / 6000.0).coerceIn(-1.0, 1.0)
    /** 여러 수의 점수를 깊이별로 (깊이 → 수 → 점수). 메이트는 ±(30000 - 수) */
    private fun many(p: Proc, fen: String?, moves: List<String>, rule: String, n: Int, ms: Int): Pair<String?, Map<Int, Map<String, Int>>> {
        p.send("setoption name Challenge value off")
        p.send("position ${if (fen == null) "startpos" else "fen $fen"}${if (moves.isEmpty()) "" else moves.joinToString(" ", " moves ")}")
        p.send("setoption name Challenge value $rule"); p.send("setoption name MultiPV value $n"); p.send("go movetime $ms")
        val d = HashMap<Int, LinkedHashMap<String, Int>>()
        while (true) {
            val s = p.line(ms + 15000L); if (s.startsWith("bestmove")) return s.split(" ")[1].takeIf { it != "(none)" } to d
            if ("bound" in s) continue; val g = LINE.find(s) ?: continue; val v = g.groupValues[3].toInt()
            d.getOrPut(g.groupValues[1].toInt()) { LinkedHashMap() }[g.groupValues[4]] = if (g.groupValues[2] == "mate") (if (v > 0) 30000 - v else -30000 - v) else v
        }
    }
    private val LINE = Regex("info depth (\\d+) .*score (cp|mate) (-?\\d+).* pv (\\S+)")
    private fun ask(p: Proc, fen: String?, moves: List<String>, go: String, wait: Long, then: String? = null): Reply {
        p.send("position ${if (fen == null) "startpos" else "fen $fen"}${if (moves.isEmpty()) "" else moves.joinToString(" ", " moves ")}")
        then?.let { p.send(it) }; p.send(go)
        var win = 0.5; var mate: Int? = null
        while (true) {
            val s = p.line(wait)
            Regex("score (cp|mate) (-?\\d+)").find(s)?.let {
                val v = it.groupValues[2].toInt()
                mate = if (it.groupValues[1] == "mate") v else null
                win = if (it.groupValues[1] == "mate") (if (v > 0) 1.0 else 0.0) else 1 / (1 + Math.exp(-v / 280.0))
            }
            if (s.startsWith("bestmove")) return Reply(s.split(" ")[1].takeIf { it != "(none)" }, win, null, mate)
        }
    }

    // ───── 바둑 ─────
    private fun has(f: String) = ctx.assets.list("engine")?.contains(f) == true
    private fun kata(big: Boolean = false, god: Boolean = false): Proc { val f = if (god) "go18.bin" else if (big && has("go10.bin")) "go10.bin" else "go6.bin"
        if (kataNet != f) { kata?.kill(); kata = null; kataNet = f }
        return kata ?: open(f) }
    private fun open(f: String): Proc {
        val net = File(ctx.filesDir, "$f.gz")
        ctx.assets.open("engine/$f").use { i -> if (net.length() != i.available().toLong()) net.outputStream().use { i.copyTo(it) } }
        val th = if (f != "go6.bin") hard else (cores / 2).coerceIn(1, 4)
        val cfg = File(ctx.filesDir, "gtp.cfg").apply { writeText("""
logAllGTPCommunication = false
logSearchInfo = false
logToStderr = false
rules = japanese
allowResignation = false
resignThreshold = -0.99
resignConsecTurns = 20
reportAnalysisWinratesAs = SIDETOMOVE
maxVisits = 200
maxTime = 4
ponderingEnabled = false
lagBuffer = 0.1
numSearchThreads = $th
numNNServerThreadsPerModel = 1
numEigenThreadsPerModel = $th
nnCacheSizePowerOfTwo = 16
nnMutexPoolSizePowerOfTwo = 12
""") }
        return Proc(listOf("$lib/libkatago.so", "gtp", "-model", net.path, "-config", cfg.path), ctx.filesDir).also {
            kata = it; it.send("name"); while (!it.line(90000).startsWith("=")) {}; it.line(5000)
        }
    }

    private fun gtp(p: Proc, cmd: String, wait: Long = 20000): String {
        p.send(cmd)
        val sb = StringBuilder(); var on = false
        while (true) {
            val s = p.line(wait)
            if (!on) { if (s.startsWith("=")) on = true else if (s.startsWith("?")) { p.line(3000); throw IllegalArgumentException("$cmd $s") } else continue }
            if (s.isEmpty()) return sb.removePrefix("=").trim().toString()
            sb.append(s).append('\n')
        }
    }

    private fun setup(p: Proc, n: Int, cmds: List<String>) {
        gtp(p, "boardsize $n"); gtp(p, "komi 6.5"); gtp(p, "kata-set-param playoutDoublingAdvantage 0"); gtp(p, "clear_board")
        for (c in cmds) gtp(p, c)
    }

    /** cmds: "play b D4" · "set_position b D4 w Q16" 같은 준비 명령, me: 'b'/'w' */
    fun go(n: Int, cmds: List<String>, me: Char, level: Int, visits: Int? = null, sec: Int = 30, /** 스피드런: 지금 판 */ fast: String? = null, /** 상대가 방금 통과 */ passed: Boolean = false): Reply {
        if (level == 3 && strong && !godGoBad && has("go18.bin")) {
            try { return go1(n, cmds, me, 3, visits, sec, fast, passed) } catch (e: IllegalArgumentException) { throw e }
            catch (e: Exception) { android.util.Log.e("boardengine", "바둑 큰 모델", e); godGoBad = true }      // 메모리가 모자라거나 너무 느린 폰
        }
        return go1(n, cmds, me, minOf(level, 2), visits, sec, fast, passed)
    }
    @Synchronized
    private fun go1(n: Int, cmds: List<String>, me: Char, level: Int, visits: Int?, sec: Int, fast: String?, passed: Boolean): Reply = try {
        val god = level == 3; val big = strong && level >= 2; val p = kata(big, god); setup(p, n, cmds)
        // 스피드런: 이긴 게 확실하면 바로 통과. 아니면 판을 빨리 굳히게(음수 = 단순하고 단단하게) 둠
        if (fast != null && (passed || fast.count { it == (if (me == 'b') '1' else '2') } >= n * n / 14)) sure(p, n, fast, me)?.let { return Reply("pass", it) }
        gtp(p, "kata-set-param playoutDoublingAdvantage ${if (fast != null) "-1.5" else "0"}")
        gtp(p, "kata-set-param maxVisits ${visits ?: if (god) 1000000 else if (big) 3000 else intArrayOf(2, 10, 400)[level]}")
        gtp(p, "kata-set-param maxTime ${if (god) sec else if (big) (if (fast != null) minOf(8, sec) else 8) else intArrayOf(2, 3, 4)[level]}")
        gtp(p, "kata-set-param chosenMoveTemperature ${arrayOf("1.0", "0.7", "0.1", "0.05")[level]}")
        val r = gtp(p, "kata-search_analyze $me 100000", if (god) sec * 1000L + 40000 else 20000)
        val info = r.lines().lastOrNull { it.startsWith("info") } ?: ""
        val win = Regex("winrate ([\\d.eE+-]+)").find(info)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.5
        val lead = Regex("scoreLead ([\\d.eE+-]+)").find(info)?.groupValues?.get(1)?.toDoubleOrNull()
        Reply(r.lines().lastOrNull { it.startsWith("play") }?.substring(5)?.trim(), win, lead)
    } catch (e: IllegalArgumentException) { throw e } catch (e: Exception) { kata?.kill(); kata = null; throw e }

    /** 지금 통과해도 이기는지. 죽은 돌을 빼고 집을 세어도, 상대가 계속 둬도 이길 때만 내 승률을 돌려줌 */
    private fun sure(p: Proc, n: Int, b: String, me: Char): Double? {
        val op = if (me == 'b') 'w' else 'b'; gtp(p, "play $me pass")
        try {
            val t = gtp(p, "kata-raw-nn 0"); val w = Regex((if (me == 'w') "whiteWin" else "whiteLoss") + "\\s+(\\S+)").find(t)?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
            if (w < .9) return null
            val own = t.substringAfter("whiteOwnership", "").trim().split(Regex("\\s+")).take(n * n).map { (it.toDoubleOrNull() ?: 0.0) * (if (me == 'w') 1 else -1) }; if (own.size < n * n) return null
            val mine = if (me == 'b') '1' else '2'; val g = CharArray(n * n) { if (b[it] != '0' && (own[it] > 0) == (b[it] == mine)) b[it] else '0' }
            var lead = if (me == 'w') 7.5 else -7.5; val seen = BooleanArray(n * n)
            for (i in g.indices) {
                if (g[i] != '0') { lead += if (g[i] == mine) 1 else -1; continue }; if (seen[i]) continue
                val q = ArrayDeque(listOf(i)); seen[i] = true; val side = HashSet<Char>(); var k = 0
                while (q.isNotEmpty()) { val x = q.removeLast(); k++; for (y in listOf(if (x % n > 0) x - 1 else -1, if (x % n < n - 1) x + 1 else -1, x - n, x + n)) { if (y !in g.indices) continue; if (g[y] != '0') side += g[y] else if (!seen[y]) { seen[y] = true; q.add(y) } } }
                if (side.size == 1) lead += if (side.first() == mine) k else -k
            }
            if (lead < .5) return null
            gtp(p, "kata-set-param playoutDoublingAdvantage 0"); gtp(p, "kata-set-param maxVisits 200"); gtp(p, "kata-set-param maxTime 4")
            val r = gtp(p, "kata-search_analyze $op 100000"); val x = Regex("winrate ([\\d.eE+-]+)").find(r.lines().lastOrNull { it.startsWith("info") } ?: "")?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
            android.util.Log.i("boardengine", "통과 검사: 집 차이 $lead 상대 승률 $x"); return if (x < .05) 1 - x else null
        } finally { gtp(p, "undo") }
    }

    /** 죽은 돌 */
    @Synchronized
    fun dead(n: Int, cmds: List<String>): List<String> = try {
        val p = kata(); setup(p, n, cmds)
        gtp(p, "kata-set-param maxVisits 200"); gtp(p, "kata-set-param maxTime 4")
        gtp(p, "final_status_list dead").split(Regex("\\s+")).filter { it.isNotEmpty() }
    } catch (e: IllegalArgumentException) { throw e } catch (e: Exception) { kata?.kill(); kata = null; throw e }

    // ───── 오목 (Rapfi) ─────
    /** b: '0' 빈칸 '1' 흑 '2' 백, block: 두면 안 되는 자리. 답은 칸 번호, 안 되면 null */
    @Synchronized
    fun omok(n: Int, b: String, me: Int, ban: Boolean, block: List<Int>, ms: Int): Pair<Int, Double>? {
        if (godOmokBad || !has("rapfi.toml")) return null
        return try {
            // 3·3을 못 두는 색: 1 흑 2 백 3 둘 다. 상대가 백이면 금지가 아닐 수도 있으니 둘 수 있다고 봄
            val no33 = if (!ban) 0 else if (me == 1) 1 else 3
            if (rapBan != no33) { rap?.kill(); rap = null; rapBan = no33 }
            val p = rap ?: openRapfi(no33).also { rap = it; rapSize = 0 }
            if (rapSize != n) { p.send("START $n"); while (true) { val s = p.line(60000); if (s.startsWith("OK")) break; if (s.startsWith("ERROR")) throw IllegalStateException(s) }; rapSize = n }
            p.send("INFO rule 0"); p.send("INFO timeout_turn $ms"); p.send("INFO timeout_match 0")
            p.send("YXBLOCKRESET"); if (block.isNotEmpty()) p.send(block.joinToString("\n", "YXBLOCK\n", "\nDONE") { "${it % n},${it / n}" })
            val x = b.indices.filter { b[it] == '1' }; val y = b.indices.filter { b[it] == '2' }; val sb = StringBuilder("BOARD\n")
            // 첫 돌은 흑으로 치므로 흑부터 번갈아 적음
            for (k in 0 until maxOf(x.size, y.size)) { x.getOrNull(k)?.let { sb.append("${it % n},${it / n},${if (me == 1) 1 else 2}\n") }; y.getOrNull(k)?.let { sb.append("${it % n},${it / n},${if (me == 2) 1 else 2}\n") } }
            p.send(sb.append("DONE").toString()); var win = .5
            while (true) {
                val s = p.line(ms + 30000L)
                if (s.startsWith("ERROR")) throw IllegalStateException(s)
                Regex("Eval ([+-]?)(M?)(\\d+)").find(s)?.let { val g = it.groupValues; val neg = g[1] == "-"; win = if (g[2] == "M") (if (neg) 0.0 else 1.0) else 1 / (1 + Math.exp((if (neg) 1 else -1) * g[3].toDouble() / 200)) }
                val m = Regex("^(\\d+),(\\d+)$").find(s.trim()) ?: continue
                val i = m.groupValues[2].toInt() * n + m.groupValues[1].toInt()
                if (b[i] != '0') throw IllegalStateException("둔 자리 $s"); return i to win
            }
            @Suppress("UNREACHABLE_CODE") null
        } catch (e: Exception) { android.util.Log.e("boardengine", "오목 엔진", e); rap?.kill(); rap = null; godOmokBad = true; null }
    }
    private fun openRapfi(no33: Int): Proc {
        val dir = File(ctx.filesDir, "rapfi").apply { mkdirs() }
        for (f in ctx.assets.list("engine")!!) if (f.endsWith(".lz4") || f == "model210901.bin" || f == "rapfi.toml") ctx.assets.open("engine/$f").use { i -> val o = File(dir, f); if (o.length() != i.available().toLong()) o.outputStream().use { i.copyTo(it) } }
        val dot = runCatching { File("/proc/cpuinfo").readText().contains("asimddp") }.getOrDefault(false) && File("$lib/librapfi_dot.so").exists()
        return Proc(listOf(if (dot) "$lib/librapfi_dot.so" else "$lib/librapfi.so", "--config", File(dir, "rapfi.toml").path), dir, if (no33 == 0) emptyMap() else mapOf("RAPFI_NO33" to "$no33")).also { it.send("INFO thread_num $hard"); it.send("INFO max_memory 300000000") }
    }

    fun close() { sf?.kill(); sfNew?.kill(); kata?.kill(); rap?.kill(); sf = null; sfNew = null; kata = null; rap = null }

    companion object {
        private const val COL = "ABCDEFGHJKLMNOPQRST"
        fun vertex(i: Int, n: Int) = if (i < 0) "pass" else "${COL[i % n]}${n - i / n}"
        fun index(v: String, n: Int) = if (v.equals("pass", true)) -1 else (n - v.substring(1).toInt()) * n + COL.indexOf(v[0].uppercaseChar())
    }
}
