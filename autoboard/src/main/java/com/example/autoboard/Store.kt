package com.example.autoboard

import android.content.Context
import android.graphics.Color

/** 설정 저장 */
class Store(c: Context) {
    private val p = c.getSharedPreferences("auto", Context.MODE_PRIVATE)
    var game: Int get() = p.getInt("game", 0); set(v) { p.edit().putInt("game", v).apply() }           // 0 체스 1 바둑 2 오목
    var side: Int get() = p.getInt("side", 0); set(v) { p.edit().putInt("side", v).apply() }           // 0 자동 1 흑 2 백
    var level: Int get() = p.getInt("level", 2); set(v) { p.edit().putInt("level", v).apply() }
    var goSize: Int get() = p.getInt("goSize", 19); set(v) { p.edit().putInt("goSize", v).apply() }
    var omokSize: Int get() = p.getInt("omokSize", 15); set(v) { p.edit().putInt("omokSize", v).apply() }
    var ban: Boolean get() = p.getBoolean("ban", true); set(v) { p.edit().putBoolean("ban", v).apply() }
    val size get() = if (game == 1) goSize else omokSize
    var mini: Boolean get() = p.getBoolean("mini", false); set(v) { p.edit().putBoolean("mini", v).apply() }
    /** 판 자동 맞추기 */
    var fit: Boolean get() = p.getBoolean("fit", true); set(v) { p.edit().putBoolean("fit", v).apply() }
    // 끝난 뒤 자동으로 할 일
    var auto: Boolean get() = p.getBoolean("auto", false); set(v) { p.edit().putBoolean("auto", v).apply() }
    var limit: Int get() = p.getInt("limit", 5); set(v) { p.edit().putInt("limit", v).apply() }        // 0 = 계속
    fun macro(g: Int, win: Boolean): List<Touch> = Touch.read(p.getString("after${g}_$win", null))
    fun macro(g: Int, win: Boolean, m: List<Touch>) { p.edit().putString("after${g}_$win", if (m.isEmpty()) null else Touch.write(m)).apply() }
    /** 판 네모 (게임·크기마다 따로): 왼 위 오 아래 */
    private val key get() = "rect$game" + if (game == 0) "" else "_$size"
    var rect: FloatArray?
        get() = p.getString(key, null)?.split(",")?.map { it.toFloat() }?.toFloatArray()
        set(v) { p.edit().putString(key, v?.joinToString(",")).apply() }
    /** 착수(확인) 버튼 자리 */
    var ok: FloatArray?
        get() = p.getString("ok$game", null)?.split(",")?.map { it.toFloat() }?.toFloatArray()
        set(v) { p.edit().putString("ok$game", v?.joinToString(",")).apply() }
    companion object {
        val NAMES = arrayOf("체스", "바둑", "오목"); val LEVELS = arrayOf("쉬움", "보통", "최강"); val SIDES = arrayOf("자동", "흑", "백")
        val INK = Color.rgb(24, 33, 30); val PAPER = Color.rgb(238, 241, 239); val GROUND = Color.rgb(217, 223, 220); val SEAL = Color.rgb(163, 35, 27); val LINE = Color.rgb(168, 179, 173)
    }
}

/** 녹화한 손동작 하나. gap: 앞 동작 뒤 쉬는 시간, ms: 누른 시간, pts: x,y,x,y… */
class Touch(val gap: Long, val ms: Long, val pts: FloatArray) {
    companion object {
        fun write(l: List<Touch>) = l.joinToString(";") { "${it.gap},${it.ms},${it.pts.joinToString(",") { v -> "%.0f".format(java.util.Locale.US, v) }}" }
        fun read(s: String?) = s?.split(";")?.mapNotNull { t -> val a = t.split(","); if (a.size < 4) null else Touch(a[0].toLong(), a[1].toLong(), FloatArray(a.size - 2) { a[it + 2].toFloat() }) } ?: emptyList()
    }
}
