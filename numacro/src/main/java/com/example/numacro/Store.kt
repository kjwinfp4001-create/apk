package com.example.numacro

import android.content.Context

/** 저장되는 행동 하나: 0=터치, 1=드래그, 2=꾹누르기 (좌표는 화면 픽셀) */
data class Act(val type: Int, val x: Float, val y: Float, val x2: Float = x, val y2: Float = y, val ms: Long = 60) {
    fun name() = when (type) { 1 -> "드래그"; 2 -> "꾹누르기"; else -> "터치" }
    fun encode() = "$type,$x,$y,$x2,$y2,$ms"
    companion object {
        fun decode(s: String): Act? = try {
            val p = s.split(",")
            Act(p[0].toInt(), p[1].toFloat(), p[2].toFloat(), p[3].toFloat(), p[4].toFloat(), p[5].toLong())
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
