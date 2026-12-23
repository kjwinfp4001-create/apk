package com.example.autoboard

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.provider.MediaStore
import java.io.File

/** 안 읽힌 화면을 모아 둠 (판 둘레만, 최근 8장) */
object Unread {
    private fun dir(c: Context) = File(c.filesDir, "unread").apply { mkdirs() }
    fun save(c: Context, v: Vision, r: FloatArray, why: String) {
        val m = (r[2] - r[0]) / 6; val x = (r[0] - m).toInt().coerceIn(0, v.w - 2); val y = (r[1] - m).toInt().coerceIn(0, v.h - 2); val w = (r[2] - r[0] + 2 * m).toInt().coerceIn(1, v.w - x); val h = (r[3] - r[1] + 2 * m).toInt().coerceIn(1, v.h - y)
        val b = Bitmap.createBitmap(v.px, y * v.w + x, v.w, w, h, Bitmap.Config.ARGB_8888)
        File(dir(c), "${System.currentTimeMillis()}_${why.replace(Regex("[^가-힣a-h0-9]"), "")}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        list(c).drop(8).forEach { it.delete() }
    }
    fun list(c: Context): List<File> = (dir(c).listFiles() ?: emptyArray()).sortedByDescending { it.name }
    /** 사진첩(Pictures/자동대국)으로 */
    fun export(c: Context): Int { var n = 0; for (f in list(c)) { val u = c.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, f.name); put(MediaStore.Images.Media.MIME_TYPE, "image/png"); put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/자동대국") }) ?: continue
        c.contentResolver.openOutputStream(u)?.use { o -> f.inputStream().use { it.copyTo(o) } }; f.delete(); n++ }; return n }
}
