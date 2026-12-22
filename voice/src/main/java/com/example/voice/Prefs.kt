package com.example.voice

import android.content.Context
import org.json.JSONArray

class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("voice", Context.MODE_PRIVATE)

    var name: String
        get() = sp.getString("name", "비서") ?: "비서"
        set(v) = sp.edit().putString("name", v).apply()
    var wake: Boolean
        get() = sp.getBoolean("wake", false)
        set(v) = sp.edit().putBoolean("wake", v).apply()
    var wakeWord: String
        get() = sp.getString("wakeWord", "헤이 비서") ?: "헤이 비서"
        set(v) = sp.edit().putString("wakeWord", v).apply()
    var shake: Boolean
        get() = sp.getBoolean("shake", false)
        set(v) = sp.edit().putBoolean("shake", v).apply()
    /** 1 살살, 2 보통, 3 세게 */
    var shakeLv: Int
        get() = sp.getInt("shakeLv", 2)
        set(v) = sp.edit().putInt("shakeLv", v).apply()
    var noti: Boolean
        get() = sp.getBoolean("noti", false)
        set(v) = sp.edit().putBoolean("noti", v).apply()
    var home: Boolean
        get() = sp.getBoolean("home", false)
        set(v) = sp.edit().putBoolean("home", v).apply()
    var autoListen: Boolean
        get() = sp.getBoolean("autoListen", false)
        set(v) = sp.edit().putBoolean("autoListen", v).apply()
    var voice: Boolean
        get() = sp.getBoolean("voice", true)
        set(v) = sp.edit().putBoolean("voice", v).apply()
    var rate: Float
        get() = sp.getFloat("rate", 1f)
        set(v) = sp.edit().putFloat("rate", v).apply()

    fun memos(): MutableList<String> {
        val a = JSONArray(sp.getString("memos", "[]") ?: "[]")
        return MutableList(a.length()) { a.getString(it) }
    }

    fun setMemos(l: List<String>) = sp.edit().putString("memos", JSONArray(l).toString()).apply()

    fun callSummary(): String {
        val w = mutableListOf("화면 버튼")
        if (wake) w.add("호출어 \"$wakeWord\"")
        if (shake) w.add("흔들기")
        if (noti) w.add("알림창")
        if (home) w.add("홈 길게")
        return "부르기: " + w.joinToString(" · ")
    }
}
