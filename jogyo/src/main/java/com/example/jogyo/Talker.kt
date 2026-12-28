package com.example.jogyo

import java.io.File
import kotlin.math.abs

/** 글을 처음부터 내 목소리·말투로 읽는 AI (Qwen3-TTS, 폰 안에서 계산) */
class Talker(dir: File, private val threads: Int) : AutoCloseable {
    fun interface Chunk { fun chunk(x: FloatArray): Boolean }
    private external fun load(dir: ByteArray): Long
    private external fun free(h: Long)
    private external fun speak(h: Long, text: ByteArray, wav: ByteArray, ref: ByteArray, threads: Int, temp: Float, maxTok: Int, cb: Chunk): FloatArray?
    private val h = load(dir.path.toByteArray())
    override fun close() = free(h)

    /** ref = 24000Hz 내 녹음, refText = 그 녹음에서 말한 글 */
    fun talk(text: String, ref: File, refText: String, temp: Float, stop: () -> Boolean, say: (String, Float) -> Unit, live: (FloatArray) -> Unit): FloatArray {
        val s = split(text); val refSec = (ref.length() - 44) / 48000f; val perChar = (refSec / refText.count { it.isLetterOrDigit() }.coerceAtLeast(1)).coerceIn(.08f, .35f)
        val total = s.sumOf { it.count(Char::isLetterOrDigit) }.coerceAtLeast(1); var past = 0; val out = ArrayList<FloatArray>()
        for ((i, t) in s.withIndex()) {
            val n = t.count(Char::isLetterOrDigit); val want = n * perChar + .4f; var best: FloatArray? = null; val label = if (s.size > 1) "내 말투로 말하는 중 (${i + 1}/${s.size})" else "내 말투로 말하는 중"
            for (k in 0..1) { // 이상하게 길거나 짧으면 한 번 더
                var got = 0; say(if (k == 0) label else "다시 말하는 중", past / total.toFloat())
                val x = speak(h, t.toByteArray(), ref.path.toByteArray(), refText.toByteArray(), threads, temp, 1500) { c -> got += c.size; say(label, ((past + n * minOf(.97f, got / SR.toFloat() / want)) / total)); !stop() } ?: FloatArray(0)
                if (stop()) throw Engine.Stopped(); val y = trim(x); val d = y.size / SR.toFloat()
                if (best == null || abs(d - want) < abs(best.size / SR.toFloat() - want)) best = y
                if (d in want * .4f..want * 2.2f) break
            }
            out.add(best!!); live(best); out.add(FloatArray((SR * if (t.last() in ".!?…") .22f else .12f).toInt())); past += n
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
