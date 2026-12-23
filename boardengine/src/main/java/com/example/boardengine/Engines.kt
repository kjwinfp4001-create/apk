package com.example.boardengine

import android.content.Context
import java.io.BufferedWriter
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** 답: move = 체스 "e2e4" / 바둑 "D4"·"pass" (없으면 null), win = 둘 차례인 쪽 승률 0~1, lead = 집 차이 */
class Reply(val move: String?, val win: Double, val lead: Double? = null)

/** 체스(Stockfish 11) · 바둑(KataGo) 엔진을 따로 실행해서 말을 주고받음. 메인 스레드에서 부르지 말 것 */
class Engines(private val ctx: Context) {
    private class Proc(cmd: List<String>, dir: File) {
        private val p = ProcessBuilder(cmd).directory(dir).redirectErrorStream(true).start()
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
    private var kata: Proc? = null

    // ───── 체스 ─────
    @Synchronized
    fun chess(fen: String?, moves: List<String>, level: Int): Reply = try {
        val p = sf ?: Proc(listOf("$lib/libstockfish.so"), ctx.filesDir).also {
            it.send("uci"); while (it.line(8000) != "uciok") {}
            it.send("setoption name Threads value ${(cores / 2).coerceIn(1, 4)}")
            it.send("setoption name Hash value 32")
            sf = it
        }
        p.send("setoption name Skill Level value ${intArrayOf(0, 7, 20)[level]}")
        p.send("position ${if (fen == null) "startpos" else "fen $fen"}${if (moves.isEmpty()) "" else moves.joinToString(" ", " moves ")}")
        p.send(arrayOf("go depth 2", "go movetime 350", "go movetime 1500")[level])
        var win = 0.5; var mv: String?
        while (true) {
            val s = p.line(12000)
            Regex("score (cp|mate) (-?\\d+)").find(s)?.let {
                val v = it.groupValues[2].toInt()
                win = if (it.groupValues[1] == "mate") (if (v > 0) 1.0 else 0.0) else 1 / (1 + Math.exp(-v / 280.0))
            }
            if (s.startsWith("bestmove")) { mv = s.split(" ")[1].takeIf { it != "(none)" }; break }
        }
        Reply(mv, win)
    } catch (e: Exception) { sf?.kill(); sf = null; throw e }

    // ───── 바둑 ─────
    private fun kata(): Proc = kata ?: run {
        val net = File(ctx.filesDir, "go6.bin.gz")
        ctx.assets.open("engine/go6.bin").use { i -> if (net.length() != i.available().toLong()) net.outputStream().use { i.copyTo(it) } }
        val th = (cores / 2).coerceIn(1, 4)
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
        Proc(listOf("$lib/libkatago.so", "gtp", "-model", net.path, "-config", cfg.path), ctx.filesDir).also {
            kata = it; it.send("name"); while (!it.line(60000).startsWith("=")) {}; it.line(5000)
        }
    }

    private fun gtp(p: Proc, cmd: String): String {
        p.send(cmd)
        val sb = StringBuilder(); var on = false
        while (true) {
            val s = p.line(20000)
            if (!on) { if (s.startsWith("=")) on = true else if (s.startsWith("?")) { p.line(3000); throw IllegalArgumentException("$cmd $s") } else continue }
            if (s.isEmpty()) return sb.removePrefix("=").trim().toString()
            sb.append(s).append('\n')
        }
    }

    private fun setup(p: Proc, n: Int, cmds: List<String>) {
        gtp(p, "boardsize $n"); gtp(p, "komi 6.5"); gtp(p, "clear_board")
        for (c in cmds) gtp(p, c)
    }

    /** cmds: "play b D4" · "set_position b D4 w Q16" 같은 준비 명령, me: 'b'/'w' */
    @Synchronized
    fun go(n: Int, cmds: List<String>, me: Char, level: Int): Reply = try {
        val p = kata(); setup(p, n, cmds)
        gtp(p, "kata-set-param maxVisits ${intArrayOf(2, 10, 400)[level]}")
        gtp(p, "kata-set-param maxTime ${intArrayOf(2, 3, 4)[level]}")
        gtp(p, "kata-set-param chosenMoveTemperature ${arrayOf("1.0", "0.7", "0.1")[level]}")
        val r = gtp(p, "kata-search_analyze $me 100000")
        val info = r.lines().lastOrNull { it.startsWith("info") } ?: ""
        val win = Regex("winrate ([\\d.eE+-]+)").find(info)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.5
        val lead = Regex("scoreLead ([\\d.eE+-]+)").find(info)?.groupValues?.get(1)?.toDoubleOrNull()
        Reply(r.lines().lastOrNull { it.startsWith("play") }?.substring(5)?.trim(), win, lead)
    } catch (e: IllegalArgumentException) { throw e } catch (e: Exception) { kata?.kill(); kata = null; throw e }

    /** 죽은 돌 */
    @Synchronized
    fun dead(n: Int, cmds: List<String>): List<String> = try {
        val p = kata(); setup(p, n, cmds)
        gtp(p, "kata-set-param maxVisits 200"); gtp(p, "kata-set-param maxTime 4")
        gtp(p, "final_status_list dead").split(Regex("\\s+")).filter { it.isNotEmpty() }
    } catch (e: IllegalArgumentException) { throw e } catch (e: Exception) { kata?.kill(); kata = null; throw e }

    fun close() { sf?.kill(); kata?.kill(); sf = null; kata = null }

    companion object {
        private const val COL = "ABCDEFGHJKLMNOPQRST"
        fun vertex(i: Int, n: Int) = if (i < 0) "pass" else "${COL[i % n]}${n - i / n}"
        fun index(v: String, n: Int) = if (v.equals("pass", true)) -1 else (n - v.substring(1).toInt()) * n + COL.indexOf(v[0].uppercaseChar())
    }
}
