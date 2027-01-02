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

/** 등록한 사진들. 전부 앱 안(내 폰)에만 저장된다 */
object Library {
    private lateinit var dir: File
    @Volatile var photos: List<Photo> = emptyList(); private set
    @Volatile var ready = false; private set
    private val thumbs = object : LruCache<String, Bitmap>(16 * 1024) { override fun sizeOf(k: String, b: Bitmap) = b.byteCount / 1024 }

    fun full(id: String) = File(dir, "$id.jpg")
    fun small(id: String) = File(dir, "$id.s.jpg")
    private val index get() = File(dir, "index.bin")

    @Synchronized fun load(c: Context) {
        if (ready) return
        dir = File(c.filesDir, "photos").apply { mkdirs() }
        val out = ArrayList<Photo>()
        if (index.exists()) runCatching {
            DataInputStream(index.inputStream().buffered()).use { s ->
                s.readInt()
                repeat(s.readInt()) {
                    val id = s.readUTF(); val name = s.readUTF()
                    val poses = List(s.readByte().toInt()) { Pose(floats(s, 99), floats(s, 33), floats(s, 66)) }
                    if (full(id).exists()) out += Photo(id, name, poses)
                }
            }
        }
        photos = out; ready = true
    }
    private fun floats(s: DataInputStream, n: Int) = FloatArray(n) { s.readFloat() }

    @Synchronized fun save() {
        val tmp = File(dir, "index.tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { s ->
            s.writeInt(1); s.writeInt(photos.size)
            for (p in photos) {
                s.writeUTF(p.id); s.writeUTF(p.name); s.writeByte(p.poses.size)
                for (q in p.poses) { q.w.forEach(s::writeFloat); q.v.forEach(s::writeFloat); q.p.forEach(s::writeFloat) }
            }
        }
        tmp.renameTo(index)
    }
    @Synchronized fun add(p: Photo) { photos = photos + p }
    fun has(id: String) = photos.any { it.id == id }
    fun find(id: String) = photos.firstOrNull { it.id == id }

    @Synchronized fun delete(ids: Set<String>) {
        photos = photos.filter { it.id !in ids }; save()
        for (i in ids) { full(i).delete(); small(i).delete(); thumbs.remove(i) }
    }

    fun cachedThumb(id: String): Bitmap? = thumbs.get(id)
    fun thumb(id: String): Bitmap? = thumbs.get(id) ?: BitmapFactory.decodeFile(small(id).path)?.also { thumbs.put(id, it) }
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
