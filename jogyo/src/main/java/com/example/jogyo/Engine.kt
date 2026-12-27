package com.example.jogyo

import ai.onnxruntime.*
import java.nio.FloatBuffer
import java.util.Random
import kotlin.math.*

/** 폰 안에서 도는 AI: 반주 분리(MDX-Net) + 음색 변환(OpenVoice V2) */
class Engine(private val model: (String) -> java.nio.ByteBuffer, private val threads: Int = 4) {
    var stop = false
    class Stopped : Exception("멈춤")
    private val env = OrtEnvironment.getEnvironment()
    private fun open(name: String) = OrtSession.SessionOptions().use { o -> o.setIntraOpNumThreads(threads); o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT); env.createSession(model(name), o) }
    private fun t(d: FloatArray, vararg s: Long) = OnnxTensor.createTensor(env, FloatBuffer.wrap(d), s)
    private fun check() { if (stop) throw Stopped() }

    /** 스테레오 44100Hz → 목소리만 */
    fun separate(l: FloatArray, r: FloatArray, prog: (Float) -> Unit): List<FloatArray> {
        open("sep.onnx").use { s ->
            val shape = (s.inputInfo.values.first().info as TensorInfo).shape; val F = shape[2].toInt()
            val md = s.metadata.customMetadata; val N = md["n_fft"]?.toIntOrNull() ?: 4096; val T = 256; val hop = 1024
            val trim = N / 2; val gen = hop * (T - 1) - 2 * trim; val n = l.size; val out = List(2) { FloatArray(n) }; val src = listOf(l, r)
            val fft = Dsp.Fft(N); val w = Dsp.hann(N); val re = FloatArray(N); val im = FloatArray(N); val seg = hop * (T - 1); val chunks = (n + gen - 1) / gen
            val norm = FloatArray(seg + N); for (k in 0 until T) for (i in 0 until N) norm[k * hop + i] += w[i] * w[i]
            val y = FloatArray(seg + N); val x = FloatArray(seg + N); val buf = FloatArray(4 * F * T)
            for (c in 0 until chunks) {
                check(); prog(c.toFloat() / chunks); val st = c * gen - trim
                for (ch in 0..1) {
                    for (i in 0 until seg) { val q = st + i; x[N / 2 + i] = if (q in 0 until n) src[ch][q] else 0f }
                    for (i in 1..N / 2) { x[N / 2 - i] = x[N / 2 + i]; x[N / 2 + seg - 1 + i] = x[N / 2 + seg - 1 - i] }
                    for (k in 0 until T) { for (i in 0 until N) { re[i] = x[k * hop + i] * w[i]; im[i] = 0f }; fft.forward(re, im); for (f in 0 until F) { buf[(2 * ch * F + f) * T + k] = re[f]; buf[((2 * ch + 1) * F + f) * T + k] = im[f] } }
                }
                for (f in 0..2) for (ch in 0..3) java.util.Arrays.fill(buf, (ch * F + f) * T, (ch * F + f + 1) * T, 0f)
                val o = t(buf, 1, 4, F.toLong(), T.toLong()).use { i -> s.run(mapOf(s.inputNames.first() to i)).use { q -> val b = (q[0] as OnnxTensor).floatBuffer; FloatArray(b.remaining()).also { b.get(it) } } }
                for (ch in 0..1) {
                    y.fill(0f)
                    for (k in 0 until T) {
                        re.fill(0f); im.fill(0f)
                        // 역변환: 켤레를 넣고 정방향 FFT
                        for (f in 0 until F) { val a = o[(2 * ch * F + f) * T + k]; val b = o[((2 * ch + 1) * F + f) * T + k]; re[f] = a; im[f] = -b; if (f in 1 until N / 2) { re[N - f] = a; im[N - f] = b } }
                        fft.forward(re, im); for (i in 0 until N) y[k * hop + i] += re[i] / N * w[i]
                    }
                    for (i in 0 until gen) { val q = c * gen + i; val p = N / 2 + trim + i; if (q < n) out[ch][q] = y[p] / max(norm[p], 1e-4f) }
                }
            }
            prog(1f); return out
        }
    }

    private val N = 1024; private val H = 256; private val P = (N - H) / 2
    /** 22050Hz 목소리 → 목소리 특징 256개 */
    fun feature(x22: FloatArray): FloatArray {
        val o = Dsp.voicedOnly(x22, SR, 40); require(o.size > SR / 4) { "목소리를 못 찾았어." }; val v = if (o.size >= SR * 3) o else FloatArray(SR * 3) { o[it % o.size] }
        val pk = v.maxOf { abs(it) }.coerceAtLeast(1e-3f); for (i in v.indices) v[i] *= .7f / pk
        open("se.onnx").use { s -> val a = FloatArray(256); var n = 0; val len = SR * 10; var p = 0
            while (p < v.size) { check(); var e = min(v.size, p + len); if (v.size - e < SR * 3) e = v.size; t(v.copyOfRange(p, e), 1, (e - p).toLong()).use { i -> s.run(mapOf("y" to i)).use { q -> val b = (q[0] as OnnxTensor).floatBuffer; for (k in a.indices) a[k] += b.get(k) } }; n++; p = e }
            for (k in a.indices) { a[k] = a[k] / n }
            return a }
    }
    /** 22050Hz 소리를 tgt 목소리로. 음높이·박자·발음은 그대로 */
    fun convert(x: FloatArray, src: FloatArray, tgt: FloatArray, tau: Float, prog: (Float) -> Unit): FloatArray {
        val pk = x.maxOf { abs(it) }.coerceAtLeast(1e-3f); val g = .8f / pk; val body = 344; val ctx = 32; val frames = x.size / H + 1; val out = FloatArray(x.size)
        val e = Dsp.rms(x, H); val th = max(Dsp.pct(e, .95) * .01f, 1e-4f); val rnd = Random(7); val noise = FloatArray(192 * (frames + 2 * ctx)) { rnd.nextGaussian().toFloat() * tau }; val stride = frames + 2 * ctx
        open("conv.onnx").use { s ->
            var f = 0
            while (f < frames) {
                check(); prog(f.toFloat() / frames); val L = min(body, frames - f)
                if ((f until min(e.size, f + L)).any { e[it] > th }) {
                    val fr = L + 2 * ctx; val st = (f - ctx) * H - P; val y = FloatArray(fr * H + N - H) { val q = st + it; if (q in x.indices) x[q] * g else 0f }
                    val no = FloatArray(192 * fr); for (c in 0 until 192) System.arraycopy(noise, c * stride + f, no, c * fr, fr)
                    t(y, 1, y.size.toLong()).use { a -> t(no, 1, 192, fr.toLong()).use { b -> t(src, 1, 256, 1).use { c -> t(tgt, 1, 256, 1).use { d ->
                        s.run(mapOf("y" to a, "noise" to b, "src" to c, "tgt" to d).filterKeys { it in s.inputNames }).use { q -> val o = (q[0] as OnnxTensor).floatBuffer; for (i in 0 until L * H) { val p = f * H + i; if (p < out.size) out[p] = o.get(ctx * H + i) / g } } } } } }
                }
                f += L
            }
        }
        // 원래 목소리의 셈여림을 따라가고 빈 곳은 조용하게
        val o = Dsp.rms(out, H); val gain = FloatArray(e.size) { if (e[it] < th) 0f else ((e[it] + 1e-4f) / (o[it] + 1e-4f)).coerceIn(.3f, 3f) }
        for (i in out.indices) { val q = i.toFloat() / H; val a = q.toInt(); val fr = q - a; out[i] *= gain[min(a, gain.size - 1)] * (1 - fr) + gain[min(a + 1, gain.size - 1)] * fr }
        prog(1f); return out
    }

    var push = .6f; var passes = 2; var eq = .8f
    /** 더 닮게: 원래 가수에서 나 쪽으로 조금 더 밀고, 필요하면 두 번 돌리고, 평균 음색을 맞춤 */
    fun toMe(x: FloatArray, voice22: FloatArray, me: FloatArray, tau: Float, say: (Float) -> Unit): FloatArray {
        var y = x
        for (p in 0 until passes) { val src = feature(y); val t = FloatArray(256) { me[it] + push * (me[it] - src[it]) }; y = convert(y, src, t, tau) { say((p + it) / passes) }; check() }
        return if (eq > 0) Dsp.matchTone(y, SR, Dsp.tone(voice22, SR), eq) else y
    }

    /** 노래 전체. 결과는 l, r 자리에 그대로 씀(메모리 아끼기). oct: 0 자동, 1 그대로, 2 한 옥타브 내림, 3 한 옥타브 올림 */
    fun song(l: FloatArray, r: FloatArray, voice22: FloatArray, acapella: Boolean, oct: Int, tau: Float, say: (String, Float) -> Unit): List<FloatArray> {
        say("내 목소리 배우는 중", 0f); val me = feature(voice22)
        val vo = if (acapella) listOf(l, r) else separate(l, r) { say("반주와 목소리 나누는 중", it) }
        val m = Dsp.resample(FloatArray(l.size) { (vo[0][it] + vo[1][it]) / 2 }, 44100, SR); val hop = 110
        val mine = Dsp.median(Dsp.pitch(voice22.copyOf(min(voice22.size, SR * 20)), SR, 220)); check()
        val f = Dsp.pitch(m, SR, hop) { say("멜로디 읽는 중", it) }; check(); val b = Dsp.median(f)
        val up = when (oct) { 1 -> 1f; 2 -> .5f; 3 -> 2f; else -> if (mine > 0 && b > 0) 2f.pow(((12 * log2(mine / b) + 4) / 12).roundToInt().coerceIn(-1, 1)) else 1f }
        val y = toMe(m, voice22, me, tau) { say("내 목소리로 바꾸는 중", it) }; check()
        // AI가 음높이를 내 평소 목소리 쪽으로 끌고 가므로, 원래 멜로디로 다시 맞춤
        val fy = Dsp.pitch(y, SR, hop) { say("음정 맞추는 중", it) }; check()
        val z = Dsp.shift(y, SR, fy, hop, FloatArray(f.size) { f[it] * up })
        val c = Dsp.resample(z, SR, 44100); say("합치는 중", 1f)
        val fix = run { var q = 0.0; var w = 0.0; for (v in m) q += v * v; for (v in z) w += v * v; sqrt((q + 1e-9) / (w + 1e-9)).toFloat().coerceIn(.3f, 3f) }
        val out = listOf(l, r); for (ch in 0..1) { val x = out[ch]; for (i in x.indices) x[i] = (if (acapella) 0f else x[i] - vo[ch][i]) + (if (i < c.size) c[i] * fix else 0f) }
        val pk = out.maxOf { q -> q.maxOf { abs(it) } }; if (pk > .98f) for (q in out) for (i in q.indices) q[i] *= .98f / pk
        return out
    }
    /** 읽어 준 소리(22050Hz)를 내 목소리로 */
    fun talk(x: FloatArray, voice22: FloatArray, tau: Float, say: (String, Float) -> Unit): FloatArray {
        say("내 목소리 배우는 중", 0f); val me = feature(voice22); val hop = 110
        val f = Dsp.pitch(x, SR, hop); val b = Dsp.median(f); val mine = Dsp.median(Dsp.pitch(voice22.copyOf(min(voice22.size, SR * 20)), SR, 220)); check()
        val y = toMe(x, voice22, me, tau) { say("내 목소리로 바꾸는 중", it) }; val k = if (b > 0 && mine > 0) mine / b else 1f
        val z = Dsp.shift(y, SR, Dsp.pitch(y, SR, hop), hop, FloatArray(f.size) { f[it] * k }); val pk = z.maxOf { abs(it) }.coerceAtLeast(1e-3f); for (i in z.indices) z[i] *= .85f / pk; return z
    }
    companion object { const val SR = 22050 }
}
