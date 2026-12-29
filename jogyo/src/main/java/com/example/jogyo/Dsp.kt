package com.example.jogyo

import kotlin.math.*

/** 소리 계산 모음 (안드로이드 없이도 시험할 수 있게 순수 코틀린) */
object Dsp {
    /** 크기가 2^k 또는 3·2^k 인 복소 FFT */
    class Fft(val n: Int) {
        private val m = if (n % 3 == 0) n / 3 else n
        private val c = FloatArray(m / 2) { cos(2 * PI * it / m).toFloat() }
        private val s = FloatArray(m / 2) { -sin(2 * PI * it / m).toFloat() }
        private val rev = IntArray(m).also { r -> val b = Integer.numberOfTrailingZeros(m); for (i in 0 until m) r[i] = if (b == 0) 0 else Integer.reverse(i) ushr (32 - b) }
        private val c3 = if (m != n) FloatArray(n) { cos(2 * PI * it / n).toFloat() } else FloatArray(0)
        private val s3 = if (m != n) FloatArray(n) { -sin(2 * PI * it / n).toFloat() } else FloatArray(0)
        private val tr = Array(3) { FloatArray(if (m != n) m else 0) }
        private val ti = Array(3) { FloatArray(if (m != n) m else 0) }
        init { require(Integer.bitCount(m) == 1) }
        private fun r2(re: FloatArray, im: FloatArray) {
            for (i in 0 until m) { val j = rev[i]; if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t } }
            var len = 2
            while (len <= m) {
                val h = len / 2; val st = m / len; var i = 0
                while (i < m) {
                    var w = 0
                    for (k in i until i + h) { val q = k + h; val xr = re[q] * c[w] - im[q] * s[w]; val xi = re[q] * s[w] + im[q] * c[w]; re[q] = re[k] - xr; im[q] = im[k] - xi; re[k] += xr; im[k] += xi; w += st }
                    i += len
                }
                len = len shl 1
            }
        }
        fun forward(re: FloatArray, im: FloatArray) {
            if (m == n) { r2(re, im); return }
            for (k in 0 until m) for (a in 0..2) { tr[a][k] = re[3 * k + a]; ti[a][k] = im[3 * k + a] }
            for (a in 0..2) r2(tr[a], ti[a])
            for (k in 0 until n) {
                val j = k % m; val k2 = (2 * k) % n
                re[k] = tr[0][j] + tr[1][j] * c3[k] - ti[1][j] * s3[k] + tr[2][j] * c3[k2] - ti[2][j] * s3[k2]
                im[k] = ti[0][j] + tr[1][j] * s3[k] + ti[1][j] * c3[k] + tr[2][j] * s3[k2] + ti[2][j] * c3[k2]
            }
        }
    }

    fun hann(n: Int) = FloatArray(n) { (.5 - .5 * cos(2 * PI * it / n)).toFloat() }

    fun resample(x: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to || x.isEmpty()) return x
        var a = from; var b = to; while (b != 0) { val t = a % b; a = b; b = t }
        val up = to / a; val dn = from / a; val fc = min(1.0, to.toDouble() / from) * .95; val half = ceil(16 / fc).toInt()
        val tab = arrayOfNulls<FloatArray>(up)
        val out = FloatArray((x.size.toLong() * up / dn).toInt())
        for (i in out.indices) {
            val p = i.toLong() * dn; val c = (p / up).toInt(); val ph = (p % up).toInt()
            val h = tab[ph] ?: FloatArray(2 * half + 1).also { t ->
                var s = 0.0
                for (k in -half..half) { val d = k - ph.toDouble() / up; val z = PI * d * fc; val v = (if (abs(z) < 1e-9) 1.0 else sin(z) / z) * (if (abs(d) > half) 0.0 else .5 + .5 * cos(PI * d / half)); t[k + half] = v.toFloat(); s += v }
                for (k in t.indices) t[k] = (t[k] / s).toFloat(); tab[ph] = t
            }
            var s = 0f; val lo = max(0, c - half); val hi = min(x.size - 1, c + half); for (j in lo..hi) s += x[j] * h[j - c + half]; out[i] = s
        }
        return out
    }

    fun rms(x: FloatArray, hop: Int): FloatArray = FloatArray(x.size / hop + 1) { t ->
        var s = 0.0; val a = max(0, t * hop - hop / 2); val b = min(x.size, t * hop + hop * 3 / 2); for (i in a until b) s += x[i] * x[i]; sqrt(s / max(1, b - a)).toFloat()
    }
    fun pct(a: FloatArray, p: Double): Float { if (a.isEmpty()) return 0f; val s = a.copyOf(); s.sort(); return s[min(s.size - 1, (s.size * p).toInt())] }

    /** 소리 있는 곳만 이어 붙임 (목소리 특징 뽑기용) */
    fun voicedOnly(x: FloatArray, sr: Int, maxSec: Int): FloatArray {
        val hop = sr / 100; val e = rms(x, hop); val th = max(pct(e, .95) * .08f, 1e-4f); val keep = BooleanArray(e.size)
        for (t in e.indices) if (e[t] > th) for (k in max(0, t - 5)..min(e.size - 1, t + 5)) keep[k] = true
        val out = FloatArray(min(x.size, sr * maxSec)); var n = 0
        for (t in e.indices) if (keep[t]) for (i in t * hop until min(x.size, (t + 1) * hop)) if (n < out.size) out[n++] = x[i]
        return out.copyOf(n)
    }

    /** YIN + 비터비 음높이. 0 = 무성음 */
    /** 소리가 얼마나 맑은지(0~1): f = 20ms 마다 있어야 할 음높이. 그 주기로 겹쳐 봤을 때 같은 정도. 음이 없는 곳은 -1, .91 아래면 갈라진 소리 */
    fun clear(x: FloatArray, sr: Int, f: FloatArray): FloatArray = FloatArray(f.size) { t ->
        val hz = f[t]; val w = (sr * .03f).toInt(); val c = t * sr / 50 + sr / 100; val s = c - w / 2; val p = if (hz > 0) sr / hz else 0f; if (hz <= 0 || s < 0 || s + w + p * 1.1f + 2 >= x.size) -1f else {
            var best = 0f
            for (L in floor(p * .94f).toInt()..ceil(p * 1.06f).toInt()) { var ab = 0.0; var aa = 1e-9; var bb = 1e-9; for (i in s until s + w) { val a = x[i]; val b = x[i + L]; ab += a * b; aa += a * a; bb += b * b }; val r = (ab / sqrt(aa * bb)).toFloat(); if (r > best) best = r }
            best }
    }
    fun pitch(x: FloatArray, sr: Int, hop: Int, fmin: Double = 70.0, fmax: Double = 900.0, prog: (Float) -> Unit = {}): FloatArray {
        val T = x.size / hop; if (T == 0) return FloatArray(0)
        val a = (sr / fmax).toInt(); val b = ceil(sr / fmin).toInt(); val W = sr / 40; val K = 4; val S = K + 1
        val e = rms(x, hop); val gate = max(pct(e, .95) * .03f, 2e-4f)
        val cf = FloatArray(T * K); val cc = FloatArray(T * K) { 9f }; val d = FloatArray(b + 2)
        for (t in 0 until T) {
            if (t % 200 == 0) prog(t.toFloat() / T)
            if (e[t] < gate) continue
            val s = max(0, t * hop + hop / 2 - (W + b) / 2); if (s + W + b + 2 >= x.size) continue
            var run = 0f; d[0] = 1f
            for (L in 1..b + 1) { var v = 0f; for (i in s until s + W) { val q = x[i] - x[i + L]; v += q * q }; run += v; d[L] = if (run > 0) v * L / run else 1f }
            val c = ArrayList<FloatArray>()
            for (L in a..b) if (d[L] < d[L - 1] && d[L] <= d[L + 1] && d[L] < .6f) { val q = d[L - 1] - 2 * d[L] + d[L + 1]; val o = if (q != 0f) .5f * (d[L - 1] - d[L + 1]) / q else 0f; c.add(floatArrayOf(sr / (L + o), d[L] + .08f * L / b)) }
            c.sortBy { it[1] }; for (k in 0 until min(K, c.size)) { cf[t * K + k] = c[k][0]; cc[t * K + k] = c[k][1] }
        }
        val bp = ByteArray(T * S); var p = DoubleArray(S); var u = DoubleArray(S)
        for (t in 0 until T) {
            for (k in 0 until S) {
                var best = 0.0; var bi = K
                if (t > 0) { best = 1e18; for (j in 0 until S) { val tr = if (k == K) (if (j == K) 0.0 else .35) else if (j == K) .35 else if (cf[t * K + k] <= 0 || cf[(t - 1) * K + j] <= 0) 3.0 else min(3.0, abs(ln(cf[t * K + k] / cf[(t - 1) * K + j].toDouble())) * 8.6); if (p[j] + tr < best) { best = p[j] + tr; bi = j } } }
                u[k] = best + if (k == K) .3 else if (cc[t * K + k] > 8f) 50.0 else cc[t * K + k].toDouble(); bp[t * S + k] = bi.toByte()
            }
            val z = p; p = u; u = z
        }
        var k = 0; for (j in 0 until S) if (p[j] < p[k]) k = j
        val f = FloatArray(T); for (t in T - 1 downTo 0) { f[t] = if (k == K) 0f else cf[t * K + k]; k = bp[t * S + k].toInt() }
        return f
    }
    fun median(f0: FloatArray): Float { val v = f0.filter { it > 0 }.toFloatArray(); return if (v.isEmpty()) 0f else pct(v, .5) }

    /** 박자·목소리 색은 두고 음높이만 바꿈 (PSOLA). want = 원하는 음높이, 0 이면 바로 앞 비율 유지 */
    fun shift(x: FloatArray, sr: Int, f0: FloatArray, hop: Int, want: FloatArray): FloatArray {
        val n = x.size; val T = f0.size; val y = FloatArray(n); val k = (1 - exp(-2 * PI * 900 / sr)).toFloat(); var a = 0f; var b = 0f
        for (i in 0 until n) { a += k * (x[i] - a); b += k * (a - b); y[i] = b }
        val out = FloatArray(n)
        fun add(P: Double, c: Double, half: Double, w: Float) { var i = ceil(P - half).toInt(); while (i < P + half) { val s = c + (i - P); val q = floor(s).toInt(); if (i in 0 until n && q >= 0 && q + 1 < n) { val fr = (s - q).toFloat(); out[i] += w * (.5 + .5 * cos(PI * (i - P) / half)).toFloat() * (x[q] * (1 - fr) + x[q + 1] * fr) }; i++ } }
        val g = sr * .005; var P = 0.0; var t = 0
        // 프레임마다 비율을 구해 부드럽게
        val raw = FloatArray(T) { i -> if (f0[i] > 0 && i < want.size && want[i] > 0) ln(want[i] / f0[i]).coerceIn(-1.1f, 1.1f) else Float.NaN }
        val md = raw.filter { !it.isNaN() }.toFloatArray().let { if (it.isEmpty()) 0f else pct(it, .5) }; var last = md
        for (i in 0 until T) if (raw[i].isNaN()) raw[i] = last else last = raw[i]
        val rat = FloatArray(T) { i -> var q = 0f; var c = 0; for (z in max(0, i - 2)..min(T - 1, i + 2)) { q += raw[z]; c++ }; exp(q / c) }
        while (t < T) {
            if (f0[t] <= 0f) { val e = (t + 1) * hop; while (P < e) { add(P, P, g, 1f); P += g }; t++; continue }
            var u = t; while (u < T && f0[u] > 0f) u++
            val s = t * hop; val e = min(n, u * hop); val pos = ArrayList<Int>(); val per = ArrayList<Double>()
            var c = s; for (i in s until min(e, s + (sr / f0[t]).toInt())) if (y[i] > y[c]) c = i
            while (c < e) { val p = sr / f0[min(u - 1, c / hop)].toDouble(); pos.add(c); per.add(p); val q = c + p; var bi = q.toInt(); var bv = -9f; for (i in (q - p * .18).toInt()..(q + p * .18).toInt()) if (i < n) { val v = y[i] - (abs(i - q) / p * .02).toFloat(); if (v > bv) { bv = v; bi = i } }; c = max(bi, c + 1) }
            var j = 0
            while (P < e && pos.isNotEmpty()) { while (j + 1 < pos.size && abs(pos[j + 1] - P) <= abs(pos[j] - P)) j++; val ps = per[j]; val po = ps / rat[min(T - 1, (P / hop).toInt())]; add(P, pos[j].toDouble(), ps, sqrt(min(2.0, po / ps)).toFloat()); P += po }
            t = u
        }
        return out
    }

    private fun smooth(x: FloatArray, on: BooleanArray, r: Int): FloatArray { // 끊긴 곳(on=false)은 넘지 않음
        val o = x.copyOf(); var i = 0
        while (i < x.size) { if (!on[i]) { i++; continue }; var j = i; while (j < x.size && on[j]) j++
            val c = DoubleArray(j - i + 1); for (k in i until j) c[k - i + 1] = c[k - i] + x[k]
            for (k in i until j) { val a = max(i, k - r); val b = min(j, k + r + 1); o[k] = ((c[b - i] - c[a - i]) / (b - a)).toFloat() }; i = j }
        return o
    }
    /** 떨림·꺾기를 amt 만큼 덜어낸 음높이 */
    fun calm(f: FloatArray, amt: Float, r1: Int = 18, r2: Int = 10): FloatArray { val on = BooleanArray(f.size) { f[it] > 0 }; val l = FloatArray(f.size) { if (on[it]) ln(f[it]) else 0f }; val s = smooth(smooth(l, on, r1), on, r2); return FloatArray(f.size) { if (on[it]) exp(l[it] + (s[it] - l[it]) * amt) else 0f } }

    /** 내 노래(ft)가 원곡(f)보다 몇 칸 늦은지. 음이름과 소리 크기가 가장 잘 겹치는 곳 */
    fun lag(f: FloatArray, ft: FloatArray, e: FloatArray, et: FloatArray, maxLag: Int): Int {
        val a = max(pct(e, .95) * .1f, 1e-4f); val b = max(pct(et, .95) * .1f, 1e-4f); var best = 0; var bs = -1e18
        for (d in -20..maxLag) { var s = 0.0; var n = 0; var t = max(0, -d); while (t < f.size && t + d < ft.size) { val x = f[t]; val y = ft[t + d]; val u = t < e.size && e[t] > a; val v = t + d < et.size && et[t + d] > b; if (x > 0 && y > 0) { val c = 12 * log2(y / x); s += max(-.4, 1.0 - abs(c - (c / 12).roundToInt() * 12)) }; s += if (u == v) .25 else -.25; n++; t += 2 }; s /= max(1, n); if (s > bs) { bs = s; best = d } }
        return best
    }
    /** 내 음높이를 원곡 멜로디(옥타브는 나한테 가까운 쪽)로 amt 만큼 당김. 내 떨림과 말투는 남김 */
    fun tune(me: FloatArray, song: FloatArray, amt: Float): FloatArray {
        val n = me.size; val on = BooleanArray(n) { me[it] > 0 }; val near = FloatArray(n); var last = 0f; var age = 999
        for (i in 0 until n) { if (song[i] > 0) { last = song[i]; age = 0 } else age++; near[i] = if (age < 40) last else 0f }
        last = 0f; age = 999; for (i in n - 1 downTo 0) { if (song[i] > 0) { last = song[i]; age = 0 } else age++; if (near[i] == 0f && age < 40) near[i] = last }
        val lm = FloatArray(n) { if (on[it]) 12 * log2(me[it] / 440) else 0f }; val r = if (amt > .9f) 6 else 14; val sm = smooth(lm, on, r)
        // 구간마다 옥타브 하나로 정해 튀지 않게
        val oct = FloatArray(n); var i = 0
        while (i < n) { if (!on[i]) { i++; continue }; var j = i; while (j < n && on[j]) j++; val d = (i until j).filter { near[it] > 0 }.map { sm[it] - 12 * log2(near[it] / 440) }.sorted(); val o = if (d.isEmpty()) 0f else (d[d.size / 2] / 12).roundToInt() * 12f; for (k in i until j) oct[k] = o; i = j }
        val tg = FloatArray(n) { if (!on[it]) 0f else if (near[it] > 0) 12 * log2(near[it] / 440) + oct[it] else sm[it].roundToInt().toFloat() }; val ts = smooth(tg, on, if (amt > .9f) 5 else 12)
        val c = smooth(FloatArray(n) { if (!on[it]) 0f else { val d = ts[it] - sm[it]; if (abs(d) > 5) 0f else d * amt } }, on, 5)
        return FloatArray(n) { if (on[it]) me[it] * 2f.pow(c[it] / 12) else 0f }
    }
    fun reverb(x: FloatArray, sr: Int, ch: Int): FloatArray {
        val o = FloatArray(x.size); for ((k, ms) in listOf(29.7, 37.1, 41.1, 43.7).withIndex()) { val d = (sr * (ms + ch * .9) / 1000).toInt(); val b = FloatArray(d); var p = 0; var lp = 0f; val g = .80f - k * .01f; for (i in x.indices) { val y = b[p]; lp += .45f * (y - lp); b[p] = x[i] + lp * g; o[i] += y * .25f; p = if (p + 1 == d) 0 else p + 1 } }
        for (ms in listOf(5.0, 1.7)) { val d = (sr * (ms + ch * .2) / 1000).toInt(); val b = FloatArray(d); var p = 0; for (i in o.indices) { val y = b[p]; val v = o[i] + y * .7f; b[p] = v; o[i] = y - v * .7f; p = if (p + 1 == d) 0 else p + 1 } }; return o }

    /** 귀에 들리는 크기(ITU-R BS.1770 비슷하게 낮은 소리는 덜, 높은 소리는 더 침)의 제곱을 10ms 마다 */
    private fun loud(x: FloatArray, sr: Int): FloatArray {
        val hop = sr / 100; val o = FloatArray(x.size / hop + 1); val kl = (1 - exp(-2 * PI * 60 / sr)).toFloat(); val kh = (1 - exp(-2 * PI * 1500 / sr)).toFloat(); var a = 0f; var b = 0f; var c = 0f
        for (i in x.indices) { a += kl * (x[i] - a); b += kl * (x[i] - a - b); val y = x[i] - a - b; c += kh * (y - c); val z = c + (y - c) * 1.58f; o[i / hop] += z * z }
        for (i in o.indices) { o[i] = o[i] / hop }; return o
    }
    private fun around(e: FloatArray, r: Int): FloatArray { val c = DoubleArray(e.size + 1); for (i in e.indices) c[i + 1] = c[i] + e[i]; return FloatArray(e.size) { val a = max(0, it - r); val b = min(e.size, it + r + 1); ((c[b] - c[a]) / (b - a)).toFloat() } }
    /** y 의 크기를 원곡 목소리 ref 에 맞춤: 전체 크기를 맞춘 뒤, 앞뒤 sec 초마다 원곡의 셈여림을 따라감. 반주와의 비율이 원곡과 같아짐 */
    fun follow(y: FloatArray, ref: FloatArray, sr: Int, sec: Float): FloatArray {
        val hop = sr / 100; val a = loud(ref, sr); val b = loud(y, sr); val ga = pct(a, .95) * .003f + 1e-9f; val gb = pct(b, .95) * .003f + 1e-9f; val n = min(a.size, b.size)
        var sa = 0.0; var sb = 0.0; for (i in 0 until n) if (a[i] > ga && b[i] > gb) { sa += a[i]; sb += b[i] }; val all = if (sb > 0) sqrt(sa / sb).toFloat() else 1f
        val on = BooleanArray(n) { a[it] > ga && b[it] > gb }; val r = (sec * 100).toInt(); val wa = around(FloatArray(n) { if (on[it]) a[it] else 0f }, r); val wb = around(FloatArray(n) { if (on[it]) b[it] else 0f }, r)
        // 원곡이 잠깐 쉬는 곳은 전체 비율로 서서히 돌아감
        val g = FloatArray(n) { sqrt((wa[it] + ga) / (wb[it] + ga / (all * all))).coerceIn(all / 4, all * 4) }; val gs = around(g, 5)
        return FloatArray(y.size) { val q = it.toFloat() / hop; val i = min(q.toInt(), n - 1); val j = min(i + 1, n - 1); val f = q - q.toInt(); y[it] * (gs[i] * (1 - f) + gs[j] * f) }
    }

    /**
     * 키 낮추기(semi = -1 ~ -6 반음). 길이는 그대로. 결과는 l, r 자리에 씀.
     * 드럼처럼 톡 치는 소리는 그대로 두고 음이 있는 소리만 내려서 박자가 뭉개지지 않게 함
     */
    fun key(l: FloatArray, r: FloatArray, sr: Int, semi: Int, prog: (Float) -> Unit = {}) {
        if (semi >= 0) return; val q = 2.0.pow(semi / 12.0); val N = 4096; val B = N / 2 + 1; val hs = 1024; val K = 8; val L = 2 * K + 1; val src = arrayOf(l, r); val n = l.size; val w = hann(N); val fft = Fft(N)
        val ring = 1 shl 16; val rm = ring - 1; val ph = Array(2) { FloatArray(ring) }; val pn = FloatArray(ring); val hh = Array(2) { FloatArray(ring) }; val hn = FloatArray(ring)
        val fr = Array(L) { Array(4) { FloatArray(B) } }; val mg = Array(L) { FloatArray(B) }; val at = IntArray(L) { Int.MIN_VALUE }
        val last = FloatArray(B); val syn = FloatArray(B); var before = 0; var first = true; val re = FloatArray(N); val im = FloatArray(N); val tmp = FloatArray(L); val mask = FloatArray(B); val rot = FloatArray(B); val an = FloatArray(B); val pk = IntArray(B)
        var e0 = 0.0; for (c in src) for (v in c) e0 += v * v
        val frames = ((n + N) * q / hs).toInt() + 2; var wrote = 0; val shift = N // 고리 버퍼에서 음수 자리를 피함
        fun pos(t: Int) = (t * hs / q).roundToInt() - N / 2
        fun read(t: Int) { val k = Math.floorMod(t, L); val p = pos(t); at[k] = t
            for (c in 0..1) { for (i in 0 until N) { val j = p + i; re[i] = if (j in 0 until n) src[c][j] * w[i] else 0f; im[i] = 0f }; fft.forward(re, im); re.copyInto(fr[k][2 * c], 0, 0, B); im.copyInto(fr[k][2 * c + 1], 0, 0, B) }
            for (b in 0 until B) { val x = fr[k][0][b]; val y = fr[k][1][b]; val u = fr[k][2][b]; val v = fr[k][3][b]; mg[k][b] = sqrt(x * x + y * y + u * u + v * v) } }
        fun mid(m: Int): Float { java.util.Arrays.sort(tmp, 0, m); return tmp[m / 2] }
        fun wrap(x: Float) = x - (2 * PI).toFloat() * (x / (2 * PI).toFloat()).roundToInt()
        for (t in 0 until K) read(t)
        for (t in 0 until frames) {
            read(t + K); val k = t % L; val M = mg[k]; if (t % 64 == 0) prog(t.toFloat() / frames)
            for (b in 0 until B) { // 옆 시간과 비슷하면 음, 옆 높이와 비슷하면 치는 소리
                var c = 0; for (z in 0 until L) if (at[z] in t - K..t + K) tmp[c++] = mg[z][b]; val h = mid(c); c = 0; for (z in max(0, b - 8)..min(B - 1, b + 8)) tmp[c++] = M[z]; val p = mid(c); mask[b] = h * h / (h * h + p * p + 1e-12f) }
            val F = fr[k]; for (b in 0 until B) { val x = F[0][b] + F[2][b]; val y = F[1][b] + F[3][b]; an[b] = if (x * x + y * y > 1e-4f * M[b] * M[b]) atan2(y, x) else atan2(F[1][b], F[0][b]) }
            // 봉우리마다 위상을 잇고, 둘레는 봉우리와 같이 돌림
            var np = 0; for (b in 2 until B - 2) if (M[b] > M[b - 1] && M[b] >= M[b + 1] && M[b] > M[b - 2] && M[b] >= M[b + 2]) pk[np++] = b
            val ha = pos(t) - before; before = pos(t)
            if (first || np == 0) { java.util.Arrays.fill(rot, 0f); first = false } else for (i in 0 until np) { val b = pk[i]; val om = (2 * PI * b / N).toFloat(); val d = wrap(an[b] - last[b] - om * ha); val z = syn[b] + (om + d / ha) * hs - an[b]
                val a0 = if (i == 0) 0 else (pk[i - 1] + b) / 2 + 1; val a1 = if (i == np - 1) B - 1 else (b + pk[i + 1]) / 2; for (y in a0..a1) rot[y] = z }
            for (b in 0 until B) { last[b] = an[b]; syn[b] = wrap(an[b] + rot[b]) }
            for (c in 0..1) for (part in 0..1) { // 두 소리를 되돌려 겹쳐 더함
                for (b in 0 until B) { val g = if (part == 0) 1 - mask[b] else mask[b]; var x = F[2 * c][b] * g; var y = F[2 * c + 1][b] * g; if (part == 1) { val cs = cos(rot[b]); val sn = sin(rot[b]); val o = x * cs - y * sn; y = x * sn + y * cs; x = o }
                    re[b] = x; im[b] = -y; if (b in 1 until N / 2) { re[N - b] = x; im[N - b] = y } }
                fft.forward(re, im); val o = (if (part == 0) pos(t) else t * hs - N / 2) + shift; val d = if (part == 0) ph[c] else hh[c]; for (i in 0 until N) d[(o + i) and rm] += re[i] * w[i] / N
                if (c == 0) { val nn = if (part == 0) pn else hn; for (i in 0 until N) nn[(o + i) and rm] += w[i] * w[i] } }
            // 다 더해진 데까지 내보냄. 읽을 자리(pos(t+K+1))보다 뒤쪽만 씀
            val doneP = pos(t + 1); val doneH = (t + 1) * hs - N / 2 - 17; val end = min(n, min(doneP, (doneH / q).toInt() - 1))
            for (p in wrote until end) { val x = p * q; val i0 = floor(x).toInt(); val f = (x - i0).toFloat(); val tb = SINC[(f * 256).toInt()]; val o = p + shift; val nw = max(pn[o and rm], 1e-3f)
                for (c in 0..1) { var h = 0f; for (z in 0 until 32) { val j = (i0 - 15 + z + shift) and rm; h += tb[z] * hh[c][j] / max(hn[j], 1e-3f) }; src[c][p] = h + ph[c][o and rm] / nw } }
            if (end > wrote) { for (p in max(-shift, wrote - 1) until end - 1) { val j = (p + shift) and rm; pn[j] = 0f; ph[0][j] = 0f; ph[1][j] = 0f }; val a = (wrote * q).toInt() - 40; val e = (end * q).toInt() - 40; for (p in max(-shift, a) until e) { val j = (p + shift) and rm; hn[j] = 0f; hh[0][j] = 0f; hh[1][j] = 0f }; wrote = end }
        }
        // 나눴다 합치면서 줄어든 크기를 되돌려 목소리와의 비율을 지킴
        var e1 = 0.0; for (c in src) for (v in c) e1 += v * v; if (e1 > 0) { val g = sqrt(e0 / e1).coerceIn(.8, 1.5).toFloat(); for (c in src) for (i in c.indices) c[i] *= g }
    }
    private val SINC by lazy { Array(257) { k -> val f = k / 256.0; val t = FloatArray(32) { z -> val d = z - 15 - f; (if (abs(d) < 1e-9) 1.0 else sin(PI * d) / (PI * d)).toFloat() * (.5 + .5 * cos(PI * (d / 16.5).coerceIn(-1.0, 1.0))).toFloat() }; val s = t.sum(); FloatArray(32) { t[it] / s } } }

    /** 넘치는 순간만 부드럽게 줄임(양쪽·목소리·반주 똑같이) → 전체 크기와 비율이 그대로 */
    fun limit(ch: List<FloatArray>, sr: Int, top: Float = .98f) {
        val h = sr / 400; val n = ch[0].size; val T = n / h + 1; val g = FloatArray(T) { 1f }
        for (x in ch) for (i in x.indices) { val a = abs(x[i]); if (a > top) { val t = i / h; if (top / a < g[t]) g[t] = top / a } }
        val m = FloatArray(T) { t -> var v = 1f; for (k in max(0, t - 5)..min(T - 1, t + 5)) if (g[k] < v) v = g[k]; v } // 앞뒤 12ms 를 미리 보고
        for (t in 1 until T) m[t] = min(m[t], m[t - 1] + (1 - m[t - 1]) * .04f) // 천천히 돌아옴
        val s = FloatArray(T) { t -> var v = 0f; for (k in t - 4..t + 4) v += m[k.coerceIn(0, T - 1)]; v / 9 }
        for (x in ch) for (i in x.indices) { val t = i / h; val f = (i - t * h) / h.toFloat(); x[i] = (x[i] * (s[t] * (1 - f) + s[min(t + 1, T - 1)] * f)).coerceIn(-1f, 1f) }
    }

    /** 소리 있는 곳의 평균 음색(대역별 세기, dB) */
    fun tone(x: FloatArray, sr: Int): FloatArray {
        val n = 1024; val f = Fft(n); val w = hann(n); val re = FloatArray(n); val im = FloatArray(n); val e = rms(x, 512); val th = pct(e, .95) * .15f; val s = DoubleArray(n / 2 + 1); var c = 0
        for (t in 0 until (x.size - n) / 512) if (e[t] > th) { for (i in 0 until n) { re[i] = x[t * 512 + i] * w[i] / e[t]; im[i] = 0f }; f.forward(re, im); for (k in s.indices) s[k] += (re[k] * re[k] + im[k] * im[k]).toDouble(); c++ }
        return FloatArray(s.size) { k -> val r = max(2, k / 5); var q = 0.0; var z = 0; for (i in max(1, k - r)..min(n / 2, k + r)) { q += s[i]; z++ }; (10 * log10(q / z / max(1, c) + 1e-9)).toFloat() }
    }
    /** 평균 음색을 want 쪽으로 amt 만큼 */
    fun matchTone(x: FloatArray, sr: Int, want: FloatArray, amt: Float): FloatArray {
        val have = tone(x, sr); var m = 0f; for (k in 5..200) m += (want[k] - have[k]) / 196
        val g = FloatArray(have.size) { 10f.pow(((want[it] - have[it] - m) * amt).coerceIn(-10f, 10f) / 20) }
        val n = 1024; val h = 256; val f = Fft(n); val w = hann(n); val re = FloatArray(n); val im = FloatArray(n); val o = FloatArray(x.size); var p = -n + h
        while (p < x.size) { for (i in 0 until n) { val q = p + i; re[i] = if (q in x.indices) x[q] * w[i] else 0f; im[i] = 0f }; f.forward(re, im)
            for (k in 0 until n) { val a = g[if (k <= n / 2) k else n - k]; re[k] *= a; im[k] *= -a }; f.forward(re, im)
            for (i in 0 until n) { val q = p + i; if (q in o.indices) o[q] += re[i] / n * w[i] / 1.5f }; p += h }
        return o
    }

    fun writeWav(f: java.io.File, ch: List<FloatArray>, sr: Int) {
        val n = ch[0].size; val c = ch.size
        java.io.DataOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(f), 1 shl 16)).use { o ->
            fun i4(v: Int) { o.writeInt(Integer.reverseBytes(v)) }
            fun i2(v: Int) { o.writeByte(v and 255); o.writeByte(v shr 8 and 255) }
            o.writeBytes("RIFF"); i4(36 + n * c * 2); o.writeBytes("WAVEfmt "); i4(16); i2(1); i2(c); i4(sr); i4(sr * c * 2); i2(c * 2); i2(16); o.writeBytes("data"); i4(n * c * 2)
            for (i in 0 until n) for (q in ch) i2((q[i].coerceIn(-1f, 1f) * 32767).toInt())
        }
    }
    fun readWav(f: java.io.File): Pair<List<FloatArray>, Int> {
        val b = java.nio.ByteBuffer.wrap(f.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN); var p = 12; var c = 1; var sr = 44100
        while (p + 8 <= b.capacity()) {
            val id = String(ByteArray(4) { b.get(p + it) }); var len = b.getInt(p + 4); if (len < 0 || p + 8 + len > b.capacity()) len = b.capacity() - p - 8
            if (id == "fmt ") { c = b.getShort(p + 10).toInt(); sr = b.getInt(p + 12) }
            if (id == "data") { val n = len / 2 / c; val q = p; return List(c) { k -> FloatArray(n) { b.getShort(q + 8 + (it * c + k) * 2) / 32768f } } to sr }
            p += 8 + len + (len and 1)
        }
        error("wav 아님")
    }
}
