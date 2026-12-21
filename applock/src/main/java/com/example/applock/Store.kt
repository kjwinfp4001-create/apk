package com.example.applock

import android.content.Context
import java.security.MessageDigest

/** 설정 저장 (비번은 해시로만 저장) */
class Store(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("lock", Context.MODE_PRIVATE)

    val hasPin: Boolean get() = p.contains("pin")
    fun setPin(pin: String) = p.edit().putString("pin", hash(pin)).apply()
    fun checkPin(pin: String): Boolean = p.getString("pin", null) == hash(pin)

    var locked: Set<String>
        get() = p.getStringSet("apps", emptySet())?.toSet() ?: emptySet()
        set(v) = p.edit().putStringSet("apps", HashSet(v)).apply()

    /** 오류 위장 화면 */
    var disguise: Boolean
        get() = p.getBoolean("disguise", true)
        set(v) = p.edit().putBoolean("disguise", v).apply()

    /** 앱 투명하게 하기 */
    var clear: Boolean
        get() = p.getBoolean("clear", false)
        set(v) = p.edit().putBoolean("clear", v).apply()

    /** 삭제 방지 */
    var protect: Boolean
        get() = p.getBoolean("protect", true)
        set(v) = p.edit().putBoolean("protect", v).apply()

    companion object {
        fun hash(pin: String): String =
            MessageDigest.getInstance("SHA-256").digest("applock:$pin".toByteArray())
                .joinToString("") { "%02x".format(it) }
    }
}
