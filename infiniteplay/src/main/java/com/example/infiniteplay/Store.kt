package com.example.infiniteplay

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Item(
    val id: String, val uri: String, val name: String,
    val video: Boolean, val mp3: Boolean, val dur: Long
) {
    val title: String get() = name.substringBeforeLast('.', name)
}

/** 목록과 설정 저장 (메인 스레드에서만 바꾼다) */
object Store {
    private lateinit var sp: SharedPreferences
    private val items = ArrayList<Item>()
    val listeners = LinkedHashSet<() -> Unit>()

    fun init(c: Context) {
        if (::sp.isInitialized) return
        sp = c.applicationContext.getSharedPreferences("store", Context.MODE_PRIVATE)
        val a = JSONArray(sp.getString("items", "[]"))
        for (i in 0 until a.length()) a.getJSONObject(i).run {
            items += Item(getString("id"), getString("uri"), getString("name"),
                getBoolean("video"), getBoolean("mp3"), getLong("dur"))
        }
    }

    /** 음악 먼저, 그다음 영상 — 화면에 보이는 순서와 같다 */
    fun ordered(): List<Item> = items.filter { !it.video } + items.filter { it.video }
    fun find(id: String?): Item? = items.firstOrNull { it.id == id }

    var one: Boolean
        get() = sp.getBoolean("one", true)
        set(v) = sp.edit().putBoolean("one", v).apply()
    var last: String?
        get() = sp.getString("last", null)
        set(v) = sp.edit().putString("last", v).apply()

    fun add(list: List<Item>): List<Item> {
        val new = list.filter { n -> items.none { it.uri == n.uri } }
        items += new
        save()
        return new
    }

    fun remove(id: String) {
        items.removeAll { it.id == id }
        save()
    }

    private fun save() {
        val a = JSONArray()
        items.forEach {
            a.put(JSONObject().put("id", it.id).put("uri", it.uri).put("name", it.name)
                .put("video", it.video).put("mp3", it.mp3).put("dur", it.dur))
        }
        sp.edit().putString("items", a.toString()).apply()
        listeners.toList().forEach { it() }
    }

    /** 고른 파일의 이름·종류·길이를 읽는다. 앱을 다시 켜도 열리게 권한을 잡아 둔다. (백그라운드 스레드) */
    fun read(c: Context, uri: Uri): Item? = try {
        if (uri.scheme == "content")
            c.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        var name = uri.lastPathSegment ?: "이름 없음"
        if (uri.scheme == "content") c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) name = it.getString(0) ?: name
        }
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(c, uri)
            Item(
                UUID.randomUUID().toString(), uri.toString(), name,
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != null,
                name.endsWith(".mp3", true),
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            )
        } finally { r.release() }
    } catch (e: Exception) { null }
}

fun clock(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
