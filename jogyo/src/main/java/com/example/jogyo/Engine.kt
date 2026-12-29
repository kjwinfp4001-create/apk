package com.example.jogyo

import ai.onnxruntime.*
import java.nio.FloatBuffer
import kotlin.math.*

/** 노래 만들기: 반주 분리(MDX-Net) → 모델이 부르기(Singer) 또는 직접 부르기 → 원곡 비율로 합치기 */
class Engine(private val model: (String) -> java.nio.ByteBuffer, private val threads: Int = 4) {
    var stop = false
    class Stopped : Exception("멈춤")
    private val env = OrtEnvironment.getEnvironment()
    private fun open(name: String) = OrtSession.SessionOptions().use { o -> o.setIntraOpNumThreads(threads); o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT); o.addConfigEntry("session.intra_op.allow_spinning", "0"); env.createSession(model(name), o) }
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

    /** 반주와 목소리 나누기. 같은 노래는 한 번만 (keep 폴더에 남김) */
    fun vocals(l: FloatArray, r: FloatArray, keep: java.io.File?, say: (String, Float) -> Unit): List<FloatArray> {
        val f = keep?.let { java.io.File(it, "vo.wav") }; if (f != null && f.exists()) Dsp.readWav(f).let { (c, _) -> if (c.size == 2 && c[0].size == l.size) return c }
        val v = separate(l, r) { say("반주와 목소리 나누는 중", it) }; if (f != null) { keep.mkdirs(); val t = java.io.File(keep, "vo.tmp"); Dsp.writeWav(t, v, 44100); t.renameTo(f) }; return v
    }

    /**
     * 모델이 부르기. me24 = 모델 목소리(24000Hz), oct: 0 자동, 1 그대로, 2 한 옥타브 내림, 3 한 옥타브 올림.
     * 반주와 목소리의 비율은 원곡 그대로. 결과는 l, r 자리에 씀
     */
    fun song(l: FloatArray, r: FloatArray, me24: FloatArray, acapella: Boolean, oct: Int, calm: Float, singer: Singer, keep: java.io.File, tag: String, key: Int = 0, say: (String, Float) -> Unit): List<FloatArray> {
        val m = FloatArray(l.size); if (acapella) { for (i in m.indices) m[i] = (l[i] + r[i]) / 2; l.fill(0f); r.fill(0f) } else { val vo = vocals(l, r, keep, say); for (i in m.indices) { m[i] = (vo[0][i] + vo[1][i]) / 2; l[i] -= vo[0][i]; r[i] -= vo[1][i] } }; check() // 이제 l, r 은 반주만
        val x = Dsp.resample(m, 44100, Singer.SR); val f0 = Singer.at50(x, Singer.SR) { say("멜로디 읽는 중", it) }; check(); val a = Dsp.median(f0); require(a > 0) { "노래에서 목소리를 못 찾았어." }; val b = Dsp.median(Singer.at50(me24, Singer.SR))
        var up = when (oct) { 1 -> 0; 2 -> -1; 3 -> 1; else -> if (b > 0) ((12 * log2(b / a) + 4) / 12).roundToInt().coerceIn(-1, 1) else 0 }
        // 자동 키: 제일 높은 음들이 갈라지지 않는 높이까지. 여섯 칸으로도 모자라면 한 옥타브 내림
        val hi = Dsp.pct(f0.filter { it > 0 }.toFloatArray(), .97); fun need(top: Float) = ceil(12 * log2(hi * 2f.pow(up) / top)).toInt()
        if (key == AUTO && oct == 0 && need(MOST) > 6 && up > -1) up--
        var ky = if (key == AUTO) -need(TOP).coerceIn(0, 6) else key.coerceIn(-6, 0); usedUp = up; again = false
        fun once(): FloatArray {
            val g = 2f.pow(ky / 12f); val fk = FloatArray(f0.size) { f0[it] * g }; val f = if (calm > 0) Dsp.calm(fk, calm, 5, 3) else fk; val k = java.io.File(keep, "$tag-$up-$ky"); keep.listFiles { q -> q.isDirectory && q.name != k.name }?.forEach { it.deleteRecursively() }; k.mkdirs()
            val y = singer.sing(x, f, me24, up, k, 0, say)
            // 스스로 들어 보기: 원곡은 맑은데 만든 고음이 갈라졌으면 두 칸 더 낮춰 다시 부름(한 번만)
            if (key == AUTO && ky > -6 && !again) { val h = FloatArray(f.size) { if (f[it] > 0) f[it] * 2f.pow(up) else 0f }; val a0 = Dsp.clear(x, Singer.SR, f0); val a1 = Dsp.clear(y, Singer.SR, h); val q = h.indices.filter { h[it] > 480 && a0[it] > .93f && a1[it] >= 0 }; val bad = q.count { a1[it] < .91f }; rough = if (q.isEmpty()) 0f else bad / q.size.toFloat()
                if (q.size > 40 && rough > .1f) { again = true; ky = max(-6, ky - 2); k.deleteRecursively(); return once() } }
            madeIn = k; return y
        }
        val y = once(); val k = madeIn!!; usedKey = ky; val z = Dsp.follow(Dsp.resample(y, Singer.SR, 44100).copyOf(l.size), m, 44100, .3f); check()
        if (!acapella) Dsp.key(l, r, 44100, ky) { say("반주 키 낮추는 중", it) }; check(); say("합치는 중", .5f)
        val out = listOf(l, r); for (ch in 0..1) { val o = out[ch]; val wet = if (acapella) null else Dsp.reverb(z, 44100, ch); for (i in o.indices) o[i] += z[i] + (if (wet != null) .08f * wet[i] else 0f) }
        Dsp.limit(out, 44100)
        k.deleteRecursively(); say("합치는 중", 1f); return out
    }
    /**
     * 말투 따라 하기: x24 = 억양을 따라 할 말(24000Hz), me24 = 모델 목소리. 억양·빠르기·쉬는 곳·셈여림은 그대로, 목소리만 바꿈.
     * 말은 노래와 달리 음을 꼭 맞출 필요가 없으니, 평균 높이를 모델 목소리에 맞춰 통째로 옮김
     */
    fun speak(x24: FloatArray, me24: FloatArray, singer: Singer, keep: java.io.File, seed: Long = 0, say: (String, Float) -> Unit): FloatArray {
        val f = Singer.at50(x24, Singer.SR) { say("말투 읽는 중", it) }; check(); val a = Dsp.median(f); require(a > 0) { "말소리가 안 들려. 조금 더 크게 말해 줘." }; val b = Dsp.median(Singer.at50(me24, Singer.SR)); val g = if (b > 0) (b / a).coerceIn(.4f, 2.5f) else 1f; for (i in f.indices) f[i] *= g
        keep.deleteRecursively(); keep.mkdirs(); val y = singer.sing(x24, f, me24, 0, keep, seed) { m, p -> say(when { m.startsWith("노래") -> "말 듣는 중"; m.startsWith("모델") -> "그 말투로 말하는 중"; else -> m }, p) }; keep.deleteRecursively()
        val z = Dsp.follow(y, x24, Singer.SR, .3f); val pk = z.maxOfOrNull { abs(it) } ?: 0f; check(pk > 1e-3f) { "말소리가 안 나왔어. 다시 해 줘." }; for (i in z.indices) z[i] *= .9f / pk; return z
    }
    /** 이번에 실제로 쓴 키(반음)와 옥타브 */
    var usedKey = 0; private set
    var usedUp = 0; private set
    /** 고음이 갈라져서 더 낮춰 다시 불렀는지, 잰 거친 비율 */
    var again = false; private set
    var rough = 0f; private set
    private var madeIn: java.io.File? = null
    /**
     * 직접 부르기: 내가 따라 부른 소리의 음정만 원곡 멜로디에 맞추고 반주와 합침. 목소리·발음·말투는 진짜 내 것.
     * take = 노래를 틀어 놓고 녹음한 44100Hz 소리, fix = 음정 맞추는 세기 0~1. 결과는 l, r 자리에 씀
     */
    fun duet(l: FloatArray, r: FloatArray, take: FloatArray, fix: Float, reverb: Float, keep: java.io.File? = null, say: (String, Float) -> Unit): Float {
        val vo = vocals(l, r, keep, say); val hop = 110
        val m = Dsp.resample(FloatArray(l.size) { (vo[0][it] + vo[1][it]) / 2 }, 44100, SR); val f = Dsp.pitch(m, SR, hop) { say("원곡 멜로디 읽는 중", it) }; check()
        val t22 = Dsp.resample(take, 44100, SR); val ft = Dsp.pitch(t22, SR, hop) { say("내 노래 읽는 중", it) }; check(); require(ft.count { it > 0 } > 200) { "부른 목소리를 못 찾았어. 더 크게 불러 줘." }
        say("박자 맞추는 중", 0f); val lag = Dsp.lag(f, ft, Dsp.rms(m, hop), Dsp.rms(t22, hop), 160) // 녹음이 늦은 만큼(5ms 단위)
        val z = Dsp.shift(take, 44100, ft, 220, Dsp.tune(ft, FloatArray(ft.size) { f.getOrElse(it - lag) { 0f } }, fix)); check(); say("합치는 중", .5f)
        val hp = run { var a = 0f; var b = 0f; val k = (2 * PI * 80 / 44100).toFloat(); FloatArray(z.size) { a += k * (z[it] - a); b += k * (z[it] - a - b); z[it] - a - b } } // 낮은 웅웅거림 빼기
        val e = Dsp.rms(hp, 441); val gate = max(Dsp.pct(e, .95) * .05f, 2e-4f); val loud = Dsp.pct(e, .8); val comp = FloatArray(e.size) { val x = max(e[it], 1e-5f); if (x < gate) (x / gate) * (loud / gate).pow(.35f) else (loud / x).pow(.35f) }
        var a = 0f; for (i in hp.indices) { val g = comp[min(e.size - 1, i / 441)]; a += (g - a) * .002f; hp[i] *= a }
        // 내 목소리를 노래 시간에 맞춰 놓고, 크기를 원곡 목소리에 맞춤 → 반주와의 비율이 원곡과 같음
        val off = lag * 220; val lead = FloatArray(l.size) { (vo[0][it] + vo[1][it]) / 2 }; val mine = Dsp.follow(FloatArray(l.size) { hp.getOrElse(it + off) { 0f } }, lead, 44100, .8f)
        for (ch in 0..1) { val x = if (ch == 0) l else r; val wet = if (reverb > 0) Dsp.reverb(mine, 44100, ch) else null; for (i in x.indices) x[i] = x[i] - vo[ch][i] + mine[i] + (if (wet != null) reverb * wet[i] else 0f) }
        Dsp.limit(listOf(l, r), 44100)
        say("합치는 중", 1f); return lag * .005f
    }
    companion object {
        const val AUTO = 99
        // 목소리 9개 × 노래 3곡으로 잼: 목소리 높낮이와 상관없이 650Hz 위부터 갈라지고, 자연스러움은 590Hz 아래에서야 제대로 나옴
        private const val TOP = 590f
        private const val MOST = 660f // 여섯 칸 낮춰도 이보다 높으면 한 옥타브 내림
        const val SR = 22050 }
}
