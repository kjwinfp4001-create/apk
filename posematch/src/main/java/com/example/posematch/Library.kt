package com.example.posematch

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

class Photo(val id: String, val name: String, val poses: List<Pose>) { val key = Session.Photo(id, poses) }
/** 이름 붙인 사진 묶음. 같은 사진이 여러 묶음에 들어갈 수 있다 */
class PhotoSet(val id: String, val name: String, val ids: List<String>)

/** 등록한 사진과 묶음. 전부 앱 안(내 폰)에만 저장된다 */
object Library {
    private lateinit var dir: File
    @Volatile var photos: List<Photo> = emptyList(); private set
    @Volatile var sets: List<PhotoSet> = emptyList(); private set
    @Volatile var version = 0; private set   // 바뀔 때마다 1씩 커진다
    @Volatile var ready = false; private set
    private val thumbs = object : LruCache<String, Bitmap>(16 * 1024) { override fun sizeOf(k: String, b: Bitmap) = b.byteCount / 1024 }

    fun full(id: String) = File(dir, "$id.jpg")
    fun small(id: String) = File(dir, "$id.s.jpg")
    internal val index get() = File(dir, "index.bin")

    @Synchronized fun load(c: Context, again: Boolean = false) {
        if (ready && !again) return
        dir = File(c.filesDir, "photos").apply { mkdirs() }
        val out = ArrayList<Photo>(); val groups = ArrayList<PhotoSet>()
        if (index.exists()) runCatching {
            DataInputStream(index.inputStream().buffered()).use { s ->
                val v = s.readInt()
                repeat(s.readInt()) {
                    val id = s.readUTF(); val name = s.readUTF()
                    val poses = List(s.readByte().toInt()) { Pose(floats(s, 99), floats(s, 33), floats(s, 66)) }
                    if (full(id).exists()) out += Photo(id, name, poses)
                }
                val have = out.map { it.id }.toSet()
                if (v >= 2) repeat(s.readInt()) { groups += PhotoSet(s.readUTF(), s.readUTF(), List(s.readInt()) { s.readUTF() }.filter { it in have }) }
            }
        }.onFailure { android.util.Log.e("PoseMatch", "목록 읽기 실패", it) }
        // 묶음이 없던 첫 버전에서 넣었거나 갈 곳 잃은 사진은 "내 사진"으로
        val use = groups.flatMap { it.ids }.toSet(); val alone = out.map { it.id }.filter { it !in use }
        if (alone.isNotEmpty()) { val old = groups.firstOrNull { it.id == "old" }; groups.remove(old); groups.add(0, PhotoSet("old", old?.name ?: "내 사진", old?.ids.orEmpty() + alone)) }
        photos = out; sets = groups.filter { it.ids.isNotEmpty() }; version++; ready = true
    }
    private fun floats(s: DataInputStream, n: Int) = FloatArray(n) { s.readFloat() }

    @Synchronized fun save() {
        val tmp = File(dir, "index.tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { s ->
            s.writeInt(2); s.writeInt(photos.size)
            for (p in photos) {
                s.writeUTF(p.id); s.writeUTF(p.name); s.writeByte(p.poses.size)
                for (q in p.poses) { q.w.forEach(s::writeFloat); q.v.forEach(s::writeFloat); q.p.forEach(s::writeFloat) }
            }
            s.writeInt(sets.size)
            for (g in sets) { s.writeUTF(g.id); s.writeUTF(g.name); s.writeInt(g.ids.size); g.ids.forEach(s::writeUTF) }
        }
        tmp.renameTo(index)
    }

    fun find(id: String) = photos.firstOrNull { it.id == id }
    fun group(id: String) = sets.firstOrNull { it.id == id }
    /** 묶음 안 사진들. null 이면 전부 */
    fun of(set: String?): List<Photo> { if (set == null) return photos; val m = photos.associateBy { it.id }; return group(set)?.ids?.mapNotNull(m::get) ?: emptyList() }

    /** 새 묶음. 같은 이름이 있으면 뒤에 숫자를 붙인다 */
    @Synchronized fun newSet(name: String): String {
        val base = name.trim().take(NAME).ifEmpty { "사진" }; var n = base; var k = 2
        while (sets.any { it.name == n }) n = "$base ${k++}"
        val id = java.util.UUID.randomUUID().toString().take(8)
        sets = sets + PhotoSet(id, n, emptyList()); version++; return id
    }
    @Synchronized private fun change(id: String, f: (PhotoSet) -> PhotoSet) { sets = sets.map { if (it.id == id) f(it) else it }; version++ }
    @Synchronized fun rename(id: String, name: String) { val n = name.trim().take(NAME); if (n.isNotEmpty()) { change(id) { PhotoSet(id, n, it.ids) }; save() } }
    @Synchronized fun add(p: Photo, set: String) { photos = photos + p; link(set, p.id) }
    /** @return 새로 들어갔으면 true, 이미 그 묶음에 있으면 false */
    @Synchronized fun link(set: String, photo: String): Boolean {
        val g = group(set) ?: return false; if (photo in g.ids) return false
        change(set) { PhotoSet(it.id, it.name, it.ids + photo) }; return true
    }
    @Synchronized fun unlink(set: String, photo: String) { change(set) { PhotoSet(it.id, it.name, it.ids - photo) }; sweep() }
    @Synchronized fun drop(set: String) { sets = sets.filter { it.id != set }; sweep() }
    /** 어느 묶음에도 없는 사진과 빈 묶음을 치운다. 등록 중엔 아직 빈 묶음을 남겨 둔다 (ended = 방금 등록이 끝난 묶음) */
    @Synchronized fun sweep(ended: List<String> = emptyList()) {
        sets = sets.filter { it.ids.isNotEmpty() || (Importer.running && it.id !in ended) }
        val use = sets.flatMap { it.ids }.toSet(); val gone = photos.filter { it.id !in use }
        photos = photos.filter { it.id in use }; version++; save()
        for (p in gone) { full(p.id).delete(); small(p.id).delete(); thumbs.remove(p.id) }
    }

    fun cachedThumb(id: String): Bitmap? = thumbs.get(id)
    fun thumb(id: String): Bitmap? = thumbs.get(id) ?: BitmapFactory.decodeFile(small(id).path)?.also { thumbs.put(id, it) }
    const val NAME = 30
}

/** 설정값 */
object Prefs {
    private lateinit var p: SharedPreferences
    fun init(c: Context) { p = c.getSharedPreferences("set", 0) }
    var need get() = p.getInt("need", 60); set(v) = p.edit().putInt("need", v).apply()
    var wait get() = p.getInt("wait", 2); set(v) = p.edit().putInt("wait", v).apply()
    var front get() = p.getBoolean("front", true); set(v) = p.edit().putBoolean("front", v).apply()
    var flip get() = p.getBoolean("flip", true); set(v) = p.edit().putBoolean("flip", v).apply()
}
