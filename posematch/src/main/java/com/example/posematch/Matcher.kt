package com.example.posematch

import kotlin.math.asin
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

/** 사람 한 명의 관절 33개. w = 몸 기준 3D 위치(거리·위치와 상관없음), v = 보이는 정도, p = 사진 안 위치(0~1) */
class Pose(val w: FloatArray, val v: FloatArray, val p: FloatArray) {
    fun seen(i: Int) = v[i] >= .5f && p[i * 2] in -.03f..1.03f && p[i * 2 + 1] in -.03f..1.03f

    /** 좌우를 바꾼 포즈 */
    fun mirror(): Pose {
        val a = FloatArray(99); val b = FloatArray(33); val c = FloatArray(66)
        for (i in 0..32) {
            val j = PAIR[i]
            a[i * 3] = -w[j * 3]; a[i * 3 + 1] = w[j * 3 + 1]; a[i * 3 + 2] = w[j * 3 + 2]
            b[i] = v[j]; c[i * 2] = 1 - p[j * 2]; c[i * 2 + 1] = p[j * 2 + 1]
        }
        return Pose(a, b, c)
    }

    /** 등록할 만큼 팔이나 다리가 보이는지 (얼굴만 나온 사진은 포즈가 없음) */
    fun usable() = Matcher.LIMBS.filter { it.kind != 2 && it.on(this) }.sumOf { it.weight.toDouble() } >= 2.9

    /** 사진에서 차지하는 키 */
    fun size(): Float {
        var lo = 9f; var hi = -9f
        for (i in 0..32) if (v[i] >= .3f) { val y = p[i * 2 + 1].coerceIn(0f, 1f); lo = min(lo, y); hi = maxOf(hi, y) }
        return hi - lo
    }

    companion object {
        private val PAIR = IntArray(33).also {
            it[0] = 0
            intArrayOf(4, 5, 6, 1, 2, 3, 8, 7, 10, 9).forEachIndexed { k, o -> it[k + 1] = o }
            for (i in 11..32) it[i] = if (i % 2 == 1) i + 1 else i - 1
        }
    }
}

object Matcher {
    /** kind 0 = 팔, 1 = 다리, 2 = 몸통·머리. from/to 가 둘이면 가운데 점 */
    class Limb(val from: IntArray, val to: IntArray, val weight: Float, val kind: Int) {
        fun on(p: Pose) = from.all(p::seen) && to.all(p::seen)
        fun dir(p: Pose, out: FloatArray) {
            for (k in 0..2) out[k] = (to.sumOf { p.w[it * 3 + k].toDouble() } / to.size - from.sumOf { p.w[it * 3 + k].toDouble() } / from.size).toFloat()
            val n = sqrt(out[0] * out[0] + out[1] * out[1] + out[2] * out[2]).coerceAtLeast(1e-5f)
            for (k in 0..2) out[k] /= n
        }
    }

    private fun l(a: Int, b: Int, w: Float, k: Int) = Limb(intArrayOf(a), intArrayOf(b), w, k)
    val LIMBS = listOf(
        l(11, 13, 1.5f, 0), l(13, 15, 1.5f, 0), l(12, 14, 1.5f, 0), l(14, 16, 1.5f, 0),
        l(23, 25, .9f, 1), l(25, 27, .9f, 1), l(24, 26, .9f, 1), l(26, 28, .9f, 1),
        Limb(intArrayOf(23, 24), intArrayOf(11, 12), 1f, 2), l(12, 11, .6f, 2), l(8, 7, .6f, 2)
    )
    private const val DEPTH = .5f   // 사진은 깊이가 부정확해서 절반만 본다
    private const val WIDE = 42f    // 이 각도만큼 다르면 점수가 1/e

    /** 두 포즈가 얼마나 비슷한지 0~100 */
    fun score(photo: Pose, live: Pose, mirrored: Pose?): Float {
        val a = one(photo, live)
        return if (mirrored != null) maxOf(a, one(photo, mirrored)) else a
    }

    private fun one(photo: Pose, live: Pose): Float {
        val a = FloatArray(3); val b = FloatArray(3)
        var sum = 0f; var got = 0f; var all = 0f
        var w1 = 1f; var w2 = 1f // 가장 안 맞는 팔다리 둘
        for (m in LIMBS) {
            if (!m.on(photo)) continue
            all += m.weight
            val s = if (m.on(live)) {
                m.dir(photo, a); m.dir(live, b)
                val x = a[0] - b[0]; val y = a[1] - b[1]; val z = (a[2] - b[2]) * DEPTH
                val deg = Math.toDegrees(2.0 * asin(min(1.0, sqrt((x * x + y * y + z * z).toDouble()) / 2))).toFloat()
                exp(-(deg / WIDE) * (deg / WIDE))
            } else if (m.kind == 0) .2f // 사진엔 팔이 있는데 카메라엔 안 보임
            else continue               // 다리는 화면 밖에 있어도 팔만으로 비교
            sum += s * m.weight; got += m.weight
            if (m.kind != 2) { if (s < w1) { w2 = w1; w1 = s } else if (s < w2) w2 = s }
        }
        if (got < 2.9f) return 0f
        return 100f * (.55f * sum / got + .45f * (w1 + w2) / 2) * (.8f + .2f * got / all)
    }
}

/** 카메라에 비친 포즈로 "어떤 사진을 언제 띄울지" 정하는 부분. 화면과 상관없이 숫자만 다룬다 */
class Session {
    class Photo(val id: String, val poses: List<Pose>)

    var bestId: String? = null; private set     // 지금 가장 비슷한 사진
    var best = 0f; private set                  // 그 사진과의 일치율
    var holdId: String? = null; private set     // 2초를 세는 중인 사진
    var left = 0L; private set                  // 남은 시간(ms)
    var progress = 0f; private set
    var hitScore = 0f; private set              // 띄우기로 한 순간의 일치율
    private var start = 0L
    private var lastOk = 0L
    private var shown: String? = null           // 방금 띄운 사진. 자세를 풀기 전엔 다시 안 띄운다
    private var shownLast = 0L

    private fun stop() { holdId = null; progress = 0f; left = 0 }
    fun reset() { stop(); bestId = null; best = 0f; shown = null }

    /** @param open 사진이 화면에 떠 있는지. @return 지금 띄울 사진 id, 없으면 null */
    fun step(now: Long, live: Pose?, photos: List<Photo>, need: Int, waitMs: Long, flip: Boolean, open: Boolean): String? {
        var id: String? = null; var top = 0f; var held = 0f; var old = 0f
        if (live != null) {
            val m = if (flip) live.mirror() else null
            for (p in photos) {
                var s = 0f
                for (q in p.poses) s = maxOf(s, Matcher.score(q, live, m))
                if (s > top) { top = s; id = p.id }
                if (p.id == holdId) held = s
                if (p.id == shown) old = s
            }
        }
        bestId = id; best = top
        if (shown != null) {
            if (old >= need - 6) shownLast = now
            else if (!open && now - shownLast > 400) shown = null
            if (id == shown || top < old + 8) id = null
        }
        val cur = holdId
        if (cur != null) {
            if (held >= need - 6) lastOk = now                          // 살짝 흔들리는 건 봐줌
            if (id != null && id != cur && top >= need && top > held + 8) { holdId = id; start = now; lastOk = now }
            else if (now - lastOk > 400) stop()
        } else if (id != null && top >= need) { holdId = id; start = now; lastOk = now }
        val c = holdId ?: return null
        left = maxOf(0L, waitMs - (now - start))
        progress = if (waitMs <= 0) 1f else min(1f, (now - start) / waitMs.toFloat())
        if (left > 0) return null
        hitScore = if (c == bestId) top else held
        stop(); shown = c; shownLast = now
        return c
    }
}
