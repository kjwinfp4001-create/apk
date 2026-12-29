package com.example.jogyo

import ai.onnxruntime.*
import java.io.*
import java.nio.*
import java.util.Random
import kotlin.math.*

/** 노래 전용 AI (SoulX-Singer SVC MeanFlow). 저장한 목소리 10초를 듣고, 원곡의 발음·멜로디대로 그 목소리로 새로 부름 */
class Singer(private val dir: File, private val threads: Int, private val stop: () -> Boolean) {
    private val env = OrtEnvironment.getEnvironment()
    private fun open(n: String) = OrtSession.SessionOptions().use { o -> o.setIntraOpNumThreads(threads); o.addConfigEntry("session.intra_op.allow_spinning", "0"); o.setMemoryPatternOptimization(false); o.setCPUArenaAllocator(false); env.createSession(File(dir, n).path, o) }
    private fun check() { if (stop()) throw Engine.Stopped() }
    private fun t(d: FloatArray, vararg s: Long) = OnnxTensor.createTensor(env, FloatBuffer.wrap(d), s)
    private fun OrtSession.go(m: Map<String, OnnxTensor>): FloatArray = try { run(m).use { r -> val b = (r[0] as OnnxTensor).floatBuffer; FloatArray(b.remaining()).also { b.get(it) } } } finally { m.values.forEach { it.close() } }
    private fun hear(s: OrtSession, x24: FloatArray, n: Int): FloatArray { val y = Dsp.resample(x24, SR, 16000); return s.go(mapOf("y" to t(y, 1, y.size.toLong()))).copyOf(n * 512) }
    private fun bins(f: FloatArray, up: Int) = LongArray(f.size) { if (f[it] <= 0f) 0L else ((1200 * log2(max(f[it], C1) / C1) / 20 + 1).roundToInt() + up * 60).coerceIn(1, 360).toLong() }
    private fun save(f: File, x: FloatArray) { val b = ByteBuffer.allocate(x.size * 4).order(ByteOrder.LITTLE_ENDIAN); b.asFloatBuffer().put(x); val p = File(f.path + ".tmp"); p.writeBytes(b.array()); p.renameTo(f) }
    private fun load(f: File, n: Int): FloatArray? { if (f.length() != n * 4L) return null; val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); return FloatArray(n).also { b.get(it) } }

    /**
     * x24 = 24000Hz 원곡 목소리, f = 그 음높이(20ms 마다, 0=무성음), me24 = 내 목소리, up = 옥타브.
     * keep 폴더에 만든 부분을 그때그때 남겨서 멈추거나 꺼져도 이어서 만듦
     */
    fun sing(x24: FloatArray, f: FloatArray, me24: FloatArray, up: Int, keep: File, seed: Long = 0, say: (String, Float) -> Unit): FloatArray {
        val me = me24.copyOf(min(me24.size, SR * 12) / 480 * 480); val fm = at50(me, SR); val P = me.size / 480; val out = FloatArray(x24.size); val segs = parts(x24, f); if (segs.isEmpty()) return out
        val mels = arrayOfNulls<FloatArray>(segs.size); for ((i, s) in segs.withIndex()) mels[i] = load(File(keep, "m$i"), (s[1] - s[0]) * 128); val all = segs.sumOf { it[1] - it[0] }.toFloat()
        if (mels.any { it == null }) {
            // 1) 발음·음높이 듣기 (작은 AI들은 쓰고 바로 닫음)
            say("노래 듣는 중", 0f); val hs = ArrayList<FloatArray>(); var hm = FloatArray(0)
            open("sing-hear.onnx").use { h -> hm = hear(h, me, P); for ((i, s) in segs.withIndex()) { check(); say("노래 듣는 중", i.toFloat() / segs.size); hs.add(if (mels[i] != null) FloatArray(0) else hear(h, x24.copyOfRange(s[0] * 480, min(x24.size, s[1] * 480)), s[1] - s[0])) } }
            val pm = open("sing-mel.onnx").use { it.go(mapOf("y" to t(me, 1, me.size.toLong()))) }
            // 2) 새로 부르기
            val m = "모델이 부르는 중"; say(m, 0f); var done = segs.indices.filter { mels[it] != null }.sumOf { segs[it][1] - segs[it][0] }.toFloat()
            open("sing-cond.onnx").use { co -> open("sing-flow.onnx").use { s ->
                for ((i, g) in segs.withIndex()) { if (mels[i] != null) continue; val n = g[1] - g[0]; val T = P + n; val r = Random(7L + g[0] + seed * 1000003); val z = FloatArray(n * 128) { r.nextGaussian().toFloat() }
                    val cond = co.go(mapOf("h" to t(hm + hs[i], 1, T.toLong(), 512), "f" to OnnxTensor.createTensor(env, LongBuffer.wrap(bins(fm, 0).copyOf(P) + bins(FloatArray(n) { q -> f.getOrElse(g[0] + q) { 0f } }, up)), longArrayOf(1, T.toLong())))); hs[i] = FloatArray(0)
                    t(cond, 1, T.toLong(), 1024).use { c -> for (k in 0 until STEPS) { check(); say(m, (done + n * k / STEPS.toFloat()) / all); val x = FloatArray(T * 128); pm.copyInto(x, 0, 0, P * 128); z.copyInto(x, P * 128)
                        t(x, 1, T.toLong(), 128).use { a -> t(floatArrayOf(k / STEPS.toFloat(), 1f / STEPS), 1, 2).use { b -> s.run(mapOf("x" to a, "c" to c, "t" to b)).use { q -> val v = (q[0] as OnnxTensor).floatBuffer; for (j in z.indices) z[j] += v.get(P * 128 + j) / STEPS } } } } }
                    mels[i] = z; save(File(keep, "m$i"), z); done += n }
            } }
        }
        // 3) 소리로 바꾸고 이음매는 겹쳐서 부드럽게
        open("sing-voc.onnx").use { s -> for ((i, g) in segs.withIndex()) { check(); say("소리로 바꾸는 중", i.toFloat() / segs.size); val n = g[1] - g[0]; val y = ola(s.go(mapOf("m" to t(mels[i]!!, 1, n.toLong(), 128))), n); mels[i] = null
            val a = g[0] * 480; val fi = g[2] * 480; val fo = g[3] * 480; for (q in y.indices) { val p = a + q; if (p < out.size) out[p] += y[q] * min(1f, min((q + .5f) / fi, (y.size - q - .5f) / fo)) } } }
        return out
    }
    companion object {
        const val SR = 24000; const val STEPS = 4; private const val C1 = 32.7031956625f; private const val MAX = 1000; private const val X = 12 // 한 번에 20초까지, 이음매 0.24초
        /** 음높이를 20ms 간격으로 */
        fun at50(x: FloatArray, sr: Int, say: (Float) -> Unit = {}): FloatArray { val y = Dsp.resample(x, sr, Engine.SR); val p = Dsp.pitch(y, Engine.SR, 110, 65.0, 1100.0, say); return FloatArray(x.size / (sr / 50)) { p.getOrElse(((it * .02 * Engine.SR - 55) / 110).roundToInt().coerceAtLeast(0)) { 0f } } }
        /** 노래하는 곳만 20초 안쪽으로 나눔 → [시작, 끝, 앞 이음 길이, 뒤 이음 길이] (20ms 칸). 전주·간주는 건너뜀 */
        fun parts(x: FloatArray, f: FloatArray): List<IntArray> {
            val T = x.size / 480; val e = Dsp.rms(x, 480); val th = max(Dsp.pct(e, .95) * .025f, 2e-4f); val runs = ArrayList<IntArray>(); var i = 0
            while (i < T) { if (e[i] <= th) { i++; continue }; var j = i; while (j < T && e[j] > th) j++; val l = runs.lastOrNull(); if (l != null && i - l[1] < 40) l[1] = j else runs.add(intArrayOf(i, j)); i = j }
            runs.removeAll { r -> (r[0] until r[1]).count { f.getOrElse(it) { 0f } > 0 } < 6 } // 음이 없는 잡음은 뺌
            for (k in runs.indices) { val r = runs[k]; r[0] = max(if (k > 0) runs[k - 1][1] else 0, r[0] - 10); r[1] = min(if (k + 1 < runs.size) max(r[1], runs[k + 1][0] - 10) else T, r[1] + 15) }
            val o = ArrayList<IntArray>(); var c: IntArray? = null
            fun put(r: IntArray) { // 너무 길면 가장 조용한 데서 자름
                var a = r[0]; var fi = r[2]
                while (r[1] - a > MAX) { var q = a + MAX * 2 / 3; for (z in q until a + MAX - X) if (e[z] < e[q]) q = z; o.add(intArrayOf(a, q + X, fi, 2 * X)); a = q - X; fi = 2 * X }
                o.add(intArrayOf(a, r[1], fi, r[3])) }
            for (r in runs) { val l = c; if (l != null && r[1] - l[0] <= MAX && r[0] - l[1] < 100) l[1] = r[1] else { if (l != null) put(l); c = intArrayOf(r[0], r[1], 2, 2) } }
            c?.let { put(it) }; return o
        }
        private val W = FloatArray(1920) { (.5 - .5 * cos(2 * PI * it / 1920)).toFloat() }
        fun ola(f: FloatArray, T: Int): FloatArray { val y = FloatArray(T * 480 + 1440); val e = FloatArray(y.size); for (t in 0 until T) for (i in 0 until 1920) { y[t * 480 + i] += f[t * 1920 + i]; e[t * 480 + i] += W[i] * W[i] }; return FloatArray(T * 480) { y[it + 720] / max(e[it + 720], 1e-6f) } }
    }
}
