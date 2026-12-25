package com.example.autoboard

import android.content.Context
import android.graphics.Color

/** 설정 저장 */
class Store(c: Context) {
    private val p = c.getSharedPreferences("auto", Context.MODE_PRIVATE)
    var game: Int get() = p.getInt("game", 0); set(v) { p.edit().putInt("game", v).apply() }           // 0 체스 1 바둑 2 오목
    var level: Int get() = p.getInt("level", 2).coerceIn(2, 3); set(v) { p.edit().putInt("level", v).apply() }
    /** 무적일 때 한 수 최대 시간(초) */
    var sec: Int get() = p.getInt("sec", 30); set(v) { p.edit().putInt("sec", v).apply() }
    /** 체스 챌린지 (0 끔) 와 폰 승급 */
    var ch: Int get() = if (game == 0) p.getInt("ch", 0) else if (p.getBoolean("fast$game", false)) Challenge.FAST else 0; set(v) { (if (game == 0) p.edit().putInt("ch", v) else p.edit().putBoolean("fast$game", v == Challenge.FAST)).apply() }
    /** 스피드런 최고 기록 (게임·판 크기마다 따로, 0 없음) */
    fun best(game: Int, size: Int) = p.getInt("best_${game}_$size", 0)
    fun best(game: Int, size: Int, n: Int): Boolean { val o = best(game, size); if (o in 1..n) return false; p.edit().putInt("best_${game}_$size", n).apply(); return true }
    var chPawn: Boolean get() = p.getBoolean("chPawn", false); set(v) { p.edit().putBoolean("chPawn", v).apply() }
    /** 지금 게임에서 실제로 쓰는 한 수 시간 */
    val limit: Int get() = if (game == 1 || ch > 0) sec else minOf(sec, 10)
    fun nextSec() { sec = when (sec) { 5 -> 10; 10 -> 30; else -> 5 } }
    var goSize: Int get() = p.getInt("goSize", 19); set(v) { p.edit().putInt("goSize", v).apply() }
    var omokSize: Int get() = p.getInt("omokSize", 15); set(v) { p.edit().putInt("omokSize", v).apply() }
    var ban: Boolean get() = p.getBoolean("ban", true); set(v) { p.edit().putBoolean("ban", v).apply() }
    val size get() = if (game == 1) goSize else omokSize
    var mini: Boolean get() = p.getBoolean("mini", false); set(v) { p.edit().putBoolean("mini", v).apply() }
    /** 시작할 때 내 색 물어보기. 끄면 알아서 알아봄 */
    var askColor: Boolean get() = p.getBoolean("askColor", true); set(v) { p.edit().putBoolean("askColor", v).apply() }
    /** 판 네모 (게임·크기마다 따로): 왼 위 오 아래 */
    var land = false        // 가로 화면이면 판·착수 버튼 자리를 따로 기억
    private val side get() = if (land) "_land" else ""
    val key get() = "rect$game" + (if (game == 0) "" else "_$size") + side
    fun put(k: String, v: FloatArray) = p.edit().putString(k, v.joinToString(",")).apply()
    var rect: FloatArray?
        get() = p.getString(key, null)?.split(",")?.map { it.toFloat() }?.toFloatArray()
        set(v) { p.edit().putString(key, v?.joinToString(",")).apply() }
    /** 이 자리에 두기 버튼을 눌러야 하는 게임인지 (바둑·오목 따로) */
    var useOk: Boolean get() = game != 0 && p.getBoolean("useOk$game", p.contains("ok$game")); set(v) { p.edit().putBoolean("useOk$game", v).apply() }
    /** 두기 버튼 자리 */
    var ok: FloatArray?
        get() = p.getString("ok$game$side", null)?.split(",")?.map { it.toFloat() }?.toFloatArray()
        set(v) { p.edit().putString("ok$game$side", v?.joinToString(",")).apply() }
    companion object {
        val CH = intArrayOf(R.drawable.pn_c0, R.drawable.pn_c1, R.drawable.pn_c2, R.drawable.pn_c3, R.drawable.pn_c4, R.drawable.pn_c5, R.drawable.pn_c6, R.drawable.pn_c7, R.drawable.pn_c8)
        val NAMES = arrayOf("체스", "바둑", "오목"); val LEVELS = arrayOf("쉬움", "보통", "최강", "무적")
        val INK = Color.rgb(24, 33, 30); val PAPER = Color.rgb(238, 241, 239); val GROUND = Color.rgb(217, 223, 220); val SEAL = Color.rgb(163, 35, 27); val LINE = Color.rgb(168, 179, 173)
    }
}
