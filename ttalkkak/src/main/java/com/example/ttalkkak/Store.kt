package com.example.ttalkkak

import android.content.Context

const val CAMERA = "@camera"

/** 번호마다 정한 것 저장 */
class Store(c: Context) {
    private val sp = c.applicationContext.getSharedPreferences("ttalkkak", Context.MODE_PRIVATE)
    private fun put(k: String, v: String?) = sp.edit().putString(k, v).apply()

    var on: Boolean get() = sp.getBoolean("on", true); set(v) = sp.edit().putBoolean("on", v).apply()
    /** 다른 앱이 소리를 내는 중에도 버튼을 받을지 */
    var video: Boolean get() = sp.getBoolean("video", true); set(v) = sp.edit().putBoolean("video", v).apply()

    /** "", "app", "tap", "macro" */
    fun type(n: Int): String = sp.getString("type$n", if (n == 1) "app" else "")!!
    fun setType(n: Int, t: String) = put("type$n", t)

    fun pkg(n: Int): String = sp.getString("pkg$n", if (n == 1) CAMERA else "")!!
    fun label(n: Int): String = sp.getString("label$n", if (n == 1) "카메라" else "")!!
    fun setApp(n: Int, pkg: String, label: String) { put("pkg$n", pkg); put("label$n", label); setType(n, "app") }

    /** x, y, 화면 너비, 화면 높이 */
    fun tap(n: Int): FloatArray? = sp.getString("tap$n", null)?.split(",")?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 4 }?.toFloatArray()
    fun setTap(n: Int, x: Float, y: Float, w: Int, h: Int) { put("tap$n", "$x,$y,$w,$h"); setType(n, "tap") }

    fun acts(n: Int): List<Act> = sp.getString("acts$n", "")!!.split(";").filter { it.isNotBlank() }.mapNotNull { Act.decode(it) }
    fun actsSize(n: Int): IntArray? = sp.getString("size$n", null)?.split(",")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }?.toIntArray()
    fun setActs(n: Int, l: List<Act>, w: Int, h: Int) { put("acts$n", l.joinToString(";") { it.encode() }); put("size$n", "$w,$h"); setType(n, "macro") }

    fun ready(n: Int, t: String) = when (t) { "app" -> pkg(n).isNotEmpty(); "tap" -> tap(n) != null; "macro" -> acts(n).isNotEmpty(); else -> false }

    fun kind(t: String) = when (t) { "app" -> "앱 열기"; "tap" -> "위치 누르기"; "macro" -> "행동 실행"; else -> "눌러서 정하세요" }
    fun name(n: Int, t: String = type(n)): String = when {
        !ready(n, t) -> "아직 안 정함"
        t == "app" -> "${label(n)} 열기"
        t == "tap" -> tap(n)!!.let { Logic.zone(it[0], it[1], it[2].toInt(), it[3].toInt()) } + " 누르기"
        else -> "행동 ${acts(n).size}단계 실행"
    }
}

/** 지금 누르고 있는 번호를 화면에 바로 보여 주기 위한 통로 */
object Live {
    var screen: ((count: Int, fired: Int) -> Unit)? = null
    /** 앱 화면이 보이는 중인지 */
    var front = false
}
