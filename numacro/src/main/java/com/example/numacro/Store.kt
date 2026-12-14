package com.example.numacro

import android.content.Context

/**
 * 저장되는 행동 하나: 0=터치, 1=드래그, 2=꾹누르기, 3=드래그+꾹 (좌표는 화면 픽셀)
 * ms = 누르기/드래그 시간, hold = 드래그 끝에서 꾹 누르는 시간, pts = 손가락이 지나간 길 (x, y, 시간ms)
 */
data class Act(
    val type: Int, val x: Float, val y: Float, val x2: Float = x, val y2: Float = y,
    val ms: Long = 60, val hold: Long = 0, val pts: List<FloatArray> = emptyList()
) {
    fun name() = when (type) { 1 -> "드래그"; 2 -> "꾹누르기"; 3 -> "드래그+꾹"; else -> "터치" }
    fun encode() = "$type,$x,$y,$x2,$y2,$ms,$hold," +
        pts.joinToString("/") { "${it[0].toInt()}:${it[1].toInt()}:${it[2].toInt()}" }
    companion object {
        fun decode(s: String): Act? = try {
            val p = s.split(",")
            val pts = if (p.size >= 8 && p[7].isNotBlank()) p[7].split("/").map { q ->
                val z = q.split(":"); floatArrayOf(z[0].toFloat(), z[1].toFloat(), z[2].toFloat())
            } else emptyList()
            Act(p[0].toInt(), p[1].toFloat(), p[2].toFloat(), p[3].toFloat(), p[4].toFloat(), p[5].toLong(),
                if (p.size >= 7) p[6].toLong() else 0, pts)
        } catch (e: Exception) { null }
    }
}

object Logic {
    /** 글자 인식 결과에서 숫자 하나 뽑기 ("1,234" → 1234, "Lv 5  12O0" → 1200) */
    fun parseNumber(raw: String): Long? {
        val fixed = StringBuilder()
        val s = raw.replace(Regex("(?<=\\d)[,.'\\s](?=\\d{3}(\\D|$))"), "")
        for (i in s.indices) {
            val c = s[i]
            val near = (i > 0 && s[i - 1].isDigit()) || (i + 1 < s.length && s[i + 1].isDigit())
            fixed.append(
                when {
                    !near -> c
                    c == 'O' || c == 'o' || c == 'D' -> '0'
                    c == 'l' || c == 'I' || c == '|' -> '1'
                    c == 'S' || c == 's' -> '5'
                    c == 'B' -> '8'
                    else -> c
                }
            )
        }
        val groups = Regex("\\d+").findAll(fixed).map { it.value }.toList()
        val best = groups.maxByOrNull { it.length } ?: return null
        return best.take(15).toLongOrNull()
    }

    /**
     * 손가락 기록(x, y, 시간)을 행동으로 바꿈.
     * moveTh = 이만큼 넘게 움직이면 드래그, stillR = 이 안에 머물면 멈춘 것, holdMs = 이만큼 멈추면 꾹
     */
    fun classify(pts: List<FloatArray>, upT: Float, moveTh: Float, stillR: Float, holdMs: Long = 500): Act {
        val s = pts.first(); val e = pts.last()
        val maxD = pts.maxOf { kotlin.math.hypot(it[0] - s[0], it[1] - s[1]) }
        if (maxD <= moveTh) {
            val dt = upT.toLong()
            return if (dt >= holdMs) Act(2, s[0], s[1], ms = (dt / 100) * 100) else Act(0, s[0], s[1])
        }
        // 끝에서 멈춰 있던 시간 찾기
        var i = pts.size - 1
        while (i > 0 && kotlin.math.hypot(pts[i - 1][0] - e[0], pts[i - 1][1] - e[1]) <= stillR) i--
        val arrive = pts[i][2]
        val hold = (upT - arrive).toLong()
        val path = thin(if (hold >= holdMs) pts.subList(0, i + 1) else pts)
        return if (hold >= holdMs)
            Act(3, s[0], s[1], pts[i][0], pts[i][1], arrive.toLong().coerceAtLeast(50), (hold / 100) * 100, path)
        else Act(1, s[0], s[1], e[0], e[1], upT.toLong().coerceAtLeast(100), 0, path)
    }

    /** 점이 너무 많으면 줄이기 (처음·끝은 꼭 남김, 최대 60개) */
    fun thin(p: List<FloatArray>, max: Int = 60): List<FloatArray> {
        if (p.size <= max) return p
        val out = ArrayList<FloatArray>()
        for (k in 0 until max) out += p[(k.toLong() * (p.size - 1) / (max - 1)).toInt()]
        return out
    }

    /**
     * 드래그 길을 시간 조각으로 나눔 → 각 조각을 이어 붙여 실행하면 원래 속도와 비슷하게 따라감.
     * 돌려주는 값: 조각마다 점 목록과 걸리는 시간
     */
    fun segments(a: Act, chunkMs: Long = 150): List<Pair<List<FloatArray>, Long>> {
        val pts = if (a.pts.size >= 2) a.pts
        else listOf(floatArrayOf(a.x, a.y, 0f), floatArrayOf(a.x2, a.y2, a.ms.toFloat()))
        val total = pts.last()[2].coerceAtLeast(1f)
        val k = a.ms / total   // 기록 시간과 저장 시간 맞추기
        val chunk = maxOf(chunkMs, a.ms / 20)
        val out = ArrayList<Pair<List<FloatArray>, Long>>()
        var cur = arrayListOf(pts[0])
        for (j in 1 until pts.size) {
            cur += pts[j]
            val dur = ((pts[j][2] - cur[0][2]) * k).toLong()
            if (dur >= chunk || j == pts.size - 1) {
                out += cur.toList() to dur.coerceAtLeast(1)
                cur = arrayListOf(pts[j])
            }
        }
        return out
    }

    /** 조건: 0=같음 1=이상 2=이하 */
    fun hit(v: Long, target: Long, cond: Int) = when (cond) {
        0 -> v == target
        1 -> v >= target
        else -> v <= target
    }
}

class Store(ctx: Context) {
    private val sp = ctx.getSharedPreferences("numacro", Context.MODE_PRIVATE)

    var target: Long
        get() = sp.getLong("target", 500)
        set(v) = sp.edit().putLong("target", v).apply()
    var cond: Int
        get() = sp.getInt("cond", 1)
        set(v) = sp.edit().putInt("cond", v).apply()
    /** 실행 후: 0=다시 감시 1=정지 */
    var after: Int
        get() = sp.getInt("after", 0)
        set(v) = sp.edit().putInt("after", v).apply()
    var gapMs: Long
        get() = sp.getLong("gap", 300)
        set(v) = sp.edit().putLong("gap", v).apply()
    /** 터치 누르는 시간 (너무 짧으면 게임이 못 알아챔) */
    var tapMs: Long
        get() = sp.getLong("tap", 120)
        set(v) = sp.edit().putLong("tap", v).apply()
    /** 감시 간격 */
    var scanMs: Long
        get() = sp.getLong("scan", 500)
        set(v) = sp.edit().putLong("scan", v).apply()

    /** 인식 범위 (화면 픽셀) left,top,right,bottom — 없으면 null */
    var range: IntArray?
        get() = sp.getString("range", null)?.split(",")?.mapNotNull { it.toIntOrNull() }
            ?.takeIf { it.size == 4 }?.toIntArray()
        set(v) = sp.edit().putString("range", v?.joinToString(",")).apply()

    var acts: List<Act>
        get() = sp.getString("acts", "")!!.split(";").filter { it.isNotBlank() }.mapNotNull { Act.decode(it) }
        set(v) = sp.edit().putString("acts", v.joinToString(";") { it.encode() }).apply()
}
