package com.example.jogyo

import ai.onnxruntime.*
import java.io.File
import java.nio.*
import kotlin.math.*

/** 말소리 → 글 (SenseVoice, 폰 안에서 계산) + 긴 녹음에서 쓸 만한 부분 고르기 */
class Listener(model: File, tokens: File, threads: Int) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val s = OrtSession.SessionOptions().use { o -> o.setIntraOpNumThreads(threads); env.createSession(model.path, o) }
    private val md = s.metadata.customMetadata
    private val tok = HashMap<Int, String>().also { m -> tokens.forEachLine { l -> val i = l.lastIndexOf(' '); if (i > 0) l.substring(i + 1).trim().toIntOrNull()?.let { k -> m[k] = l.substring(0, i) } } }
    private val mean = md["neg_mean"]!!.split(',').map { it.trim().toFloat() }.toFloatArray()
    private val dev = md["inv_stddev"]!!.split(',').map { it.trim().toFloat() }.toFloatArray()
    override fun close() = s.close()

    fun text(x: FloatArray, sr: Int, lang: String = "ko") = hear(x, sr, lang).first
    /** 글과 들린 언어(ko en ja zh yue). lang = "auto" 면 언어도 알아맞힘 */
    fun hear(x: FloatArray, sr: Int, lang: String): Pair<String, String> {
        var tag = if (lang == "auto") "ko" else lang
        val f = lfr(fbank(Dsp.resample(x, sr, 16000))); val n = f.size / 560; if (n < 3) return "" to tag
        for (i in f.indices) f[i] = (f[i] + mean[i % 560]) * dev[i % 560]
        fun int(v: Int) = OnnxTensor.createTensor(env, IntBuffer.wrap(intArrayOf(v)), longArrayOf(1))
        val a = OnnxTensor.createTensor(env, FloatBuffer.wrap(f), longArrayOf(1, n.toLong(), 560)); val names = s.inputNames.toList()
        val out = StringBuilder(); val ins = listOf(a, int(n), int((md["lang_$lang"] ?: md["lang_auto"] ?: "0").toInt()), int(md["with_itn"]!!.toInt()))
        try { s.run(names.zip(ins).toMap()).use { r ->
            val t = r[0] as OnnxTensor; val sh = t.info.shape; val T = sh[1].toInt(); val V = sh[2].toInt(); val b = t.floatBuffer; var last = -1
            for (i in 0 until T) { var k = 0; for (j in 1 until V) if (b.get(i * V + j) > b.get(i * V + k)) k = j; if (k != last && k != 0) { val w = tok[k]; if (w != null) { if (!w.startsWith("<|")) out.append(w) else { val g = w.removePrefix("<|").removeSuffix("|>"); if (lang == "auto" && g in LANGS) tag = g } } }; last = k }
        } } finally { ins.forEach { it.close() } }
        return out.toString().replace('▁', ' ').replace(if (tag == "ko") Regex("[^가-힣0-9A-Za-z .,?!%]") else Regex("[^\\p{L}\\p{N} .,?!%'。、，？！]"), " ").replace(Regex("\\s+"), " ").trim() to tag
    }
    companion object {
        val LANGS = listOf("ko", "en", "ja", "zh", "yue")
        /** 또렷한 말이면 1초에 이만큼은 글자가 나옴 */
        fun clear(t: String, lang: String, sec: Float): Boolean = when (lang) { "ko" -> t.count { it in '가'..'힣' } >= sec * 2; "en" -> t.count(Char::isLetter) >= sec * 5; "ja" -> t.count(Char::isLetter) >= sec * 2; else -> t.count(Char::isLetter) >= sec * 1.5f }
        /** 두 글이 소리로 얼마나 같은지 0~1 (띄어쓰기·문장부호 빼고 자음·모음 단위로 비교) */
        fun same(a: String, b: String): Float {
            fun n(s: String) = java.text.Normalizer.normalize(s.lowercase().filter { it.isLetterOrDigit() }, java.text.Normalizer.Form.NFD)
            val x = n(a); val y = n(b); if (x.isEmpty() || y.isEmpty()) return 0f; var p = IntArray(y.length + 1) { it }
            for (i in x.indices) { val q = IntArray(y.length + 1); q[0] = i + 1; for (j in y.indices) q[j + 1] = minOf(p[j + 1] + 1, q[j] + 1, p[j] + (if (x[i] == y[j]) 0 else 1)); p = q }
            return 1f - p[y.length] / max(x.length, y.length).toFloat()
        }
        /** 칼디 방식 80칸 로그멜 */
        fun fbank(x: FloatArray): FloatArray {
            val n = if (x.size < 400) 0 else 1 + (x.size - 400) / 160; val out = FloatArray(n * 80); val w = FloatArray(400) { (.54 - .46 * cos(2 * PI * it / 399)).toFloat() }; val fft = Dsp.Fft(512); val re = FloatArray(512); val im = FloatArray(512)
            fun mel(f: Double) = 1127 * ln(1 + f / 700)
            val lo = mel(20.0); val st = (mel(8000.0) - lo) / 81
            val wt = Array(80) { m -> FloatArray(257) { k -> val v = mel(k * 31.25); val l = lo + m * st; val c = l + st; val r = c + st; if (k == 256 || v <= l || v >= r) 0f else (if (v <= c) (v - l) / st else (r - v) / st).toFloat() } }
            val p = FloatArray(257)
            for (t in 0 until n) {
                var mu = 0f; for (i in 0 until 400) mu += x[t * 160 + i]; mu /= 400; for (i in 0 until 400) re[i] = (x[t * 160 + i] - mu) * 32768f
                for (i in 399 downTo 1) re[i] -= .97f * re[i - 1]; re[0] -= .97f * re[0]; for (i in 0 until 400) re[i] *= w[i]; for (i in 400 until 512) re[i] = 0f; im.fill(0f); fft.forward(re, im)
                for (k in 0..256) p[k] = re[k] * re[k] + im[k] * im[k]
                for (m in 0 until 80) { var e = 0f; val q = wt[m]; for (k in 0..256) e += q[k] * p[k]; out[t * 80 + m] = ln(max(e, 1.1920929e-7f)) }
            }
            return out
        }
        private fun lfr(f: FloatArray): FloatArray { val n = f.size / 80; if (n < 7) return FloatArray(0); val m = (n - 7) / 6 + 1; return FloatArray(m * 560).also { o -> for (i in 0 until m) f.copyInto(o, i * 560, i * 480, i * 480 + 560) } }

        /** 긴 소리에서 6~12초짜리 또렷한 말 구간을 좋은 순서로. 말 중간이 아니라 쉬는 곳에서 자름 */
        fun pick(x: FloatArray, sr: Int, count: Int = 8): List<IntArray> {
            val h = sr / 100; val e = Dsp.rms(x, h); val top = Dsp.pct(e, .95); if (top < 1e-4f) return emptyList(); val floor = Dsp.pct(e, .1); val th = max(top * .07f, min(floor * 2.5f, top * .25f))
            val runs = ArrayList<IntArray>(); var i = 0
            while (i < e.size) { if (e[i] <= th) { i++; continue }; var j = i; while (j < e.size && e[j] > th) j++; val l = runs.lastOrNull(); if (l != null && i - l[1] < 22) l[1] = j else runs.add(intArrayOf(i, j)); i = j }
            runs.removeAll { it[1] - it[0] < 12 }; if (runs.isEmpty()) return emptyList()
            val c = ArrayList<Pair<Float, IntArray>>()
            for (a in runs.indices) for (b in a until runs.size) {
                val s = runs[a][0]; val t = runs[b][1]; val d = (t - s) / 100f; if (d > 12f) break; if (d < 5f && !(a == 0 && b == runs.size - 1)) continue
                var talk = 0; var gap = 0; for (k in a..b) { talk += runs[k][1] - runs[k][0]; if (k > a) gap = max(gap, runs[k][0] - runs[k - 1][1]) }
                var sum = 0.0; var clip = 0; for (k in s until t) sum += ln(e[k] + 1e-5); for (k in s * h until min(x.size, t * h)) if (abs(x[k]) > .985f) clip++
                val before = if (a > 0) s - runs[a - 1][1] else 50; val after = if (b < runs.size - 1) runs[b + 1][0] - t else 50
                val score = -abs(d - 9f) * .12f - max(0, gap - 60) * .02f + talk / (t - s).toFloat() * 1.2f + ((sum / (t - s) - ln(top)) * .25).toFloat() - clip * .004f + min(before, 60) * .008f + min(after, 60) * .008f
                c.add(score to intArrayOf(max(0, s - 8) * h, min(x.size, (t + 10) * h)))
            }
            if (c.isEmpty()) { // 쉬지 않고 이어진 말: 제일 조용한 곳에서 자름
                val r = runs.maxByOrNull { it[1] - it[0] }!!; var s = r[0]
                while (s < r[1] - 500) { val lo = min(r[1] - 1, s + 700); val hi = min(r[1], s + 1150); var q = lo; for (k in lo until hi) if (e[k] < e[q]) q = k; c.add(-c.size * .1f to intArrayOf(s * h, min(x.size, q * h))); s = q }
            }
            val out = ArrayList<IntArray>(); for ((_, r) in c.sortedByDescending { it.first }) { if (out.size >= count) break; if (out.none { min(it[1], r[1]) - max(it[0], r[0]) > (r[1] - r[0]) * .4 }) out.add(r) }
            return out
        }
    }
}
