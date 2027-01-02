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
    val video: Boolean, val mp3: Boolean, val dur: Long,
    val orig: String = name // 파일의 원래 이름 (name은 앱에서 바꿀 수 있다)
) {
    val title: String get() = name.substringBeforeLast('.', name)
}

/** 재생목록: 이름과 곡 순서 */
data class Plist(val id: String, val name: String, val songs: List<String>)

/** 이어 들을 자리: 어떤 곡의 어디, 몇 바퀴째 */
data class Place(val song: String, val pos: Long, val laps: Int)

/** '전체 파일'도 재생목록 하나처럼 다룬다. 재생 항목 이름은 "목록/곡" */
const val ALL = "all"
fun mid(key: String, song: String) = "$key/$song"
fun keyOf(m: String) = m.substringBefore('/')
fun songOf(m: String) = m.substringAfter('/')

/** 목록과 설정 저장 (메인 스레드에서만 바꾼다) */
object Store {
    private lateinit var sp: SharedPreferences
    private val items = ArrayList<Item>()
    private val lists = ArrayList<Plist>()
    private val places = HashMap<String, Place>()
    val listeners = LinkedHashSet<() -> Unit>()

    fun init(c: Context) {
        if (::sp.isInitialized) return
        sp = c.applicationContext.getSharedPreferences("store", Context.MODE_PRIVATE)
        val a = JSONArray(sp.getString("items", "[]"))
        for (i in 0 until a.length()) a.getJSONObject(i).run {
            items += Item(getString("id"), getString("uri"), getString("name"),
                getBoolean("video"), getBoolean("mp3"), getLong("dur"),
                optString("orig").ifEmpty { getString("name") })
        }
        val l = JSONArray(sp.getString("lists", "[]"))
        for (i in 0 until l.length()) l.getJSONObject(i).run {
            val s = getJSONArray("songs")
            lists += Plist(getString("id"), getString("name"), (0 until s.length()).map { s.getString(it) })
        }
        val p = JSONObject(sp.getString("places", "{}")!!)
        for (k in p.keys()) p.getJSONObject(k).run { places[k] = Place(getString("song"), getLong("pos"), getInt("laps")) }
        // 예전 버전에서 듣던 곡
        if (ALL !in places) sp.getString("last", null)?.let { places[ALL] = Place(it, 0, 1) }
    }

    /** 음악 먼저, 그다음 영상 — 화면에 보이는 순서와 같다 */
    fun ordered(): List<Item> = items.filter { !it.video } + items.filter { it.video }
    fun find(id: String?): Item? = items.firstOrNull { it.id == id }

    var one: Boolean
        get() = sp.getBoolean("one", true)
        set(v) = sp.edit().putBoolean("one", v).apply()

    // ───────── 재생목록 ─────────

    /** 마지막으로 듣던 목록 */
    var cur: String
        get() = sp.getString("cur", ALL)!!.takeIf { it == ALL || plist(it) != null } ?: ALL
        set(v) { if (v != sp.getString("cur", ALL)) sp.edit().putString("cur", v).apply() }

    fun plists(): List<Plist> = lists.toList()
    fun plist(id: String?): Plist? = lists.firstOrNull { it.id == id }
    fun list(key: String): List<Item> = if (key == ALL) ordered() else plist(key)?.songs?.mapNotNull { find(it) } ?: emptyList()

    fun putPlist(p: Plist) {
        val i = lists.indexOfFirst { it.id == p.id }
        if (i < 0) lists += p else lists[i] = p
        save()
    }

    fun dropPlist(id: String) {
        lists.removeAll { it.id == id }
        places -= id
        savePlaces()
        save()
    }

    fun place(key: String): Place? = places[key]?.takeIf { p -> list(key).any { it.id == p.song } }

    fun setPlace(key: String, p: Place) {
        if (list(key).none { it.id == p.song } || places[key] == p) return
        places[key] = p
        savePlaces()
    }

    private fun savePlaces() {
        val o = JSONObject()
        for ((k, p) in places) o.put(k, JSONObject().put("song", p.song).put("pos", p.pos).put("laps", p.laps))
        sp.edit().putString("places", o.toString()).apply()
    }

    fun add(list: List<Item>): List<Item> {
        val new = list.filter { n -> items.none { it.uri == n.uri } }
        items += new
        save()
        return new
    }

    /** 앱 안에서 보이는 이름만 바꾼다. 확장자는 그대로 붙인다. 빈칸이면 원래 이름으로 */
    fun rename(id: String, to: String) {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return
        val o = items[i].orig
        val ext = o.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        val base = to.trim().let { if (ext.isNotEmpty() && it.endsWith(ext, true)) it.dropLast(ext.length).trim() else it }
        items[i] = items[i].copy(name = if (base.isEmpty()) o else base + ext)
        save()
    }

    fun remove(ids: Set<String>) {
        items.removeAll { it.id in ids }
        for (i in lists.indices) lists[i] = lists[i].copy(songs = lists[i].songs - ids)
        save()
    }

    private fun save() {
        val a = JSONArray()
        items.forEach {
            a.put(JSONObject().put("id", it.id).put("uri", it.uri).put("name", it.name)
                .put("video", it.video).put("mp3", it.mp3).put("dur", it.dur).put("orig", it.orig))
        }
        val l = JSONArray()
        lists.forEach { l.put(JSONObject().put("id", it.id).put("name", it.name).put("songs", JSONArray(it.songs))) }
        sp.edit().putString("items", a.toString()).putString("lists", l.toString()).apply()
        listeners.toList().forEach { it() }
    }

    /** 고른 파일의 이름·종류·길이를 읽는다. 앱을 다시 켜도 열리게 권한을 잡아 둔다. (백그라운드 스레드) */
    fun read(c: Context, uri: Uri): Item? = try {
        if (uri.scheme == "content") try { // 쓰기 권한까지 있으면 나중에 앱에서 파일도 지울 수 있다
            c.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (e: SecurityException) {
            c.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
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
