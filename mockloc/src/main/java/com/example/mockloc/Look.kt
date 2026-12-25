package com.example.mockloc

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.*
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** 앱 이름·아이콘 바꾸기.
 *  계산기 아이콘 3개와 원래 아이콘은 앱 자체가 바뀌고, 직접 쓴 이름·갤러리 사진은 홈 화면 바로가기로 만듦 (안드로이드 제한) */
object Look {
    const val CALC = "계산기"
    const val PHOTO = "photo"
    val ICONS = linkedMapOf("B" to R.mipmap.ic_calc_b, "A" to R.mipmap.ic_calc_a, "C" to R.mipmap.ic_calc_c)
    private fun p(c: Context) = c.getSharedPreferences("look", Context.MODE_PRIVATE)
    fun on(c: Context) = p(c).getBoolean("on", true)
    fun name(c: Context): String = p(c).getString("name", CALC)!!
    fun icon(c: Context): String = p(c).getString("icon", "B")!!
    fun photo(c: Context, draft: Boolean = false) = File(c.filesDir, if (draft) "icon-draft.png" else "icon.png")

    /** 고른 사진을 가운데 정사각형으로 잘라 임시 저장 */
    fun load(c: Context, u: Uri) {
        val b = if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, u)) { d, i, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val m = min(i.size.width, i.size.height)
            if (m > 600) d.setTargetSize(max(1, i.size.width * 600 / m), max(1, i.size.height * 600 / m))
        } else c.contentResolver.openInputStream(u).use { BitmapFactory.decodeStream(it) } ?: throw IllegalArgumentException()
        val s = min(b.width, b.height); val o = Bitmap.createBitmap(288, 288, Bitmap.Config.ARGB_8888); val x = (b.width - s) / 2; val y = (b.height - s) / 2
        Canvas(o).apply { drawColor(Color.WHITE); drawBitmap(b, Rect(x, y, x + s, y + s), Rect(0, 0, 288, 288), Paint(Paint.FILTER_BITMAP_FLAG)) }
        photo(c, true).outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    /** 적응형 아이콘은 가운데 2/3만 보임 → 사진을 그 자리에, 바깥은 늘린 사진으로 */
    private fun photoIcon(c: Context): Icon {
        val b = BitmapFactory.decodeFile(photo(c).path); val o = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888); val pt = Paint(Paint.FILTER_BITMAP_FLAG)
        Canvas(o).apply { drawBitmap(b, null, Rect(0, 0, 432, 432), pt); drawBitmap(b, null, Rect(72, 72, 360, 360), pt) }
        return Icon.createWithAdaptiveBitmap(o)
    }

    /** @return 홈 화면에 추가하라는 창을 띄웠으면 true */
    fun apply(c: Context, on: Boolean, name: String, icon: String): Boolean {
        if (icon == PHOTO && photo(c, true).exists()) photo(c, true).copyTo(photo(c), true)
        p(c).edit().putBoolean("on", on).putString("name", name).putString("icon", icon).apply()
        val pm = c.packageManager; val want = if (!on) "Own" else if (icon == PHOTO) "B" else icon
        fun comp(k: String) = ComponentName(c.packageName, "com.example.mockloc.Icon$k")
        pm.setComponentEnabledSetting(comp(want), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        for (k in ICONS.keys + "Own") if (k != want) pm.setComponentEnabledSetting(comp(k), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)

        val sm = c.getSystemService(ShortcutManager::class.java) ?: return false
        val had = sm.pinnedShortcuts.any { it.id == "look" }; val custom = on && (icon == PHOTO || name != CALC)
        if (!had && !custom) return false
        val s = ShortcutInfo.Builder(c, "look").setActivity(comp(want)).setShortLabel(if (on) name else c.getString(R.string.own_name))
            .setIcon(if (!on) Icon.createWithResource(c, R.mipmap.ic_launcher) else if (icon == PHOTO) photoIcon(c) else Icon.createWithResource(c, ICONS.getValue(icon)))
            .setIntent(Intent(c, MainActivity::class.java).setAction(Intent.ACTION_MAIN)).build()
        if (had) { sm.updateShortcuts(listOf(s)); return false }
        return sm.isRequestPinShortcutSupported && sm.requestPinShortcut(s, null)
    }
}
