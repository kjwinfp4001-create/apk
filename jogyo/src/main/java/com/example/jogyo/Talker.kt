package com.example.jogyo

import java.io.File
import kotlin.math.abs

/** 글을 처음부터 내 목소리·말투로 읽는 AI (Qwen3-TTS, 폰 안에서 계산) */
class Talker(dir: File, private val threads: Int) : AutoCloseable {
    fun interface Made { fun made(n: Int): Boolean }
    private external fun load(dir: ByteArray, threads: Int): Long
    private external fun free(h: Long)
    private external fun speak(h: Long, text: ByteArray, wav: ByteArray, ref: ByteArray, threads: Int, temp: Float, maxTok: Int, cb: Made): FloatArray?
    private val h = load(dir.path.toByteArray(), threads)
    override fun close() = free(h)
    /** 쓴 글과 조금 다르게 들리는 문장 수 */
    var unsure = 0; private set

    /** ref = 24000Hz 내 녹음, refText = 그 녹음에서 말한 글 */
    fun talk(text: String, ref: File, refText: String, temp: Float, stop: () -> Boolean, hear: (FloatArray) -> String, say: (String, Float) -> Unit): FloatArray {
        val s = split(text); val refSec = (ref.length() - 44) / 48000f - .5f; val perChar = (refSec / refText.count { it.isLetterOrDigit() }.coerceAtLeast(1)).coerceIn(.08f, .35f)
        val total = s.sumOf { it.count(Char::isLetterOrDigit) }.coerceAtLeast(1); val rt = refText.trim().let { if (it.last().isLetterOrDigit()) "$it." else it }; var past = 0; val out = ArrayList<FloatArray>()
        unsure = 0
        for ((i, t) in s.withIndex()) {
            val n = t.count(Char::isLetterOrDigit); val want = n * perChar + .3f; var best: FloatArray? = null; var bs = -1f; var heard = 0; val label = if (s.size > 1) "내 말투로 말하는 중 (${i + 1}/${s.size})" else "내 말투로 말하는 중"
            for (k in 0..7) { // 길이가 이상하거나, 받아 적어 봤을 때 쓴 글과 다르면 → 다시
                say(if (k == 0) label else "다시 말하는 중", past / total.toFloat())
                val x = speak(h, t.toByteArray(), ref.path.toByteArray(), rt.toByteArray(), threads, temp, 1500) { c -> say(label, ((past + n * minOf(.95f, c / 12.5f / want)) / total)); !stop() } ?: FloatArray(0)
                if (stop()) throw Engine.Stopped(); val y = trim(x); val d = y.size / SR.toFloat()
                if (d < .3f || d > want * 3f) continue
                val m = Listener.same(t, hear(y)); android.util.Log.i("jogyo", "말 확인 ${k + 1}번째 ${d}초 같음 $m"); if (m > bs) { bs = m; best = y }
                if (bs >= .85f || ++heard >= 4) break
            }
            check(best != null && bs >= .4f) { "\"$t\" 이 문장을 제대로 못 말했어. 내 말투를 더 조용한 곳에서 다시 녹음하거나 다른 부분으로 바꿔 줘." }; if (bs < .7f) unsure++; out.add(best); out.add(FloatArray((SR * if (t.last() in ".!?…") .22f else .12f).toInt())); past += n
        }
        val z = FloatArray(out.sumOf { it.size }); var p = 0; for (x in out) { x.copyInto(z, p); p += x.size }
        val pk = z.maxOfOrNull { abs(it) } ?: 0f; check(pk > .005f) { "말소리가 안 나왔어. 다시 해 줘." }; for (i in z.indices) z[i] *= .9f / pk; return z
    }
    companion object {
        const val SR = 24000
        init { System.loadLibrary("talker") }
        /** 문장 단위로 나누되 너무 짧으면 붙이고 너무 길면 쉼표에서 자름 */
        fun split(text: String): List<String> {
            val r = ArrayList<String>()
            for (line in text.split('\n').map { it.trim() }.filter { x -> x.any(Char::isLetterOrDigit) }) for (q in line.split(Regex("(?<=[.!?…~])\\s+"))) { var x = q.trim(); if (x.none(Char::isLetterOrDigit)) continue
                while (x.length > 90) { val c = x.lastIndexOfAny(charArrayOf(',', ' '), 80).let { if (it < 20) 80 else it + 1 }; r.add(x.substring(0, c).trim()); x = x.substring(c).trim() }
                if (x.isEmpty()) continue; if (r.isNotEmpty() && r.last().length + x.length < 45) r[r.size - 1] = r.last() + " " + x else r.add(x) }
            return r.map { if (it.last().isLetterOrDigit()) "$it." else it }
        }
        private fun trim(x: FloatArray): FloatArray {
            val h = SR / 100; val e = Dsp.rms(x, h); val th = maxOf(Dsp.pct(e, .95) * .03f, 1e-3f); val a = e.indexOfFirst { it > th }; if (a < 0) return FloatArray(0); val b = e.indexOfLast { it > th }
            val y = x.copyOfRange(maxOf(0, (a - 4) * h), minOf(x.size, (b + 12) * h)); val f = minOf(y.size / 2, SR / 100); for (i in 0 until f) { y[i] *= i / f.toFloat(); y[y.size - 1 - i] *= i / f.toFloat() }; return y
        }
    }
}
