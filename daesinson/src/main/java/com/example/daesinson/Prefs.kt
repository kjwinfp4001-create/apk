package com.example.daesinson

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("hand", Context.MODE_PRIVATE)
    private fun b(k: String, d: Boolean) = sp.getBoolean(k, d)

    var confirm: Boolean get() = b("confirm", true); set(v) = sp.edit().putBoolean("confirm", v).apply()
    var guard: Boolean get() = b("guard", true); set(v) = sp.edit().putBoolean("guard", v).apply()
    var talk: Boolean get() = b("talk", false); set(v) = sp.edit().putBoolean("talk", v).apply()
    var max: Int get() = sp.getInt("max", 30); set(v) = sp.edit().putInt("max", v.coerceIn(10, 60)).apply()
    var last: String get() = sp.getString("last", "") ?: ""; set(v) = sp.edit().putString("last", v).apply()

    /** 키는 폰의 보안 저장소 열쇠로 암호화해서 저장 */
    var key: String
        get() = try {
            val a = Base64.decode(sp.getString("k", "") ?: "", Base64.NO_WRAP)
            if (a.size < 13) "" else Cipher.getInstance(T).run {
                init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, a, 0, 12)); String(doFinal(a, 12, a.size - 12))
            }
        } catch (e: Exception) { "" }
        set(v) {
            if (v.isBlank()) { sp.edit().remove("k").apply(); return }
            val c = Cipher.getInstance(T).apply { init(Cipher.ENCRYPT_MODE, secret()) }
            sp.edit().putString("k", Base64.encodeToString(c.iv + c.doFinal(v.trim().toByteArray()), Base64.NO_WRAP)).apply()
        }

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("hand", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder("hand", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    private companion object { const val T = "AES/GCM/NoPadding" }
}
