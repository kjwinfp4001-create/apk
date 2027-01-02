package com.example.posematch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.zip.ZipFile
import kotlin.math.max
import kotlin.math.roundToInt

/** ZIP·갤러리 사진을 읽어서 포즈를 찾아 등록한다. 화면을 옮겨도 계속 돈다 */
object Importer {
    class State(val running: Boolean, val from: String, val readMb: Int, val done: Int, val total: Int,
                val added: Int, val noPose: Int, val broken: Int, val same: Int, val error: String?)
    private val states = java.util.concurrent.ConcurrentHashMap<String, State>()
    @Volatile var running = false; private set
    /** 그 묶음의 등록 상황 */
    fun of(set: String): State? = states[set]
    var listener: (() -> Unit)? = null
    private val ui = Handler(Looper.getMainLooper())
    private val pool = Executors.newSingleThreadExecutor()
    @Volatile private var stop = false

    fun cancel() { stop = true }
    fun clearNote(set: String) { if (!running) states.remove(set) }

    /** sets: ZIP마다 들어갈 묶음. 하나뿐이면 전부 거기에 넣는다 */
    fun start(c: Context, uris: List<Uri>, zip: Boolean, sets: List<String>) {
        if (uris.isEmpty() || running) return
        running = true; stop = false; states.clear()
        Run(c.applicationContext, zip, sets).let { r -> r.post(true); pool.execute { r.go(uris) } }
    }

    /** 여러 ZIP 중 못 넣은 것 */
    fun failed(): String? = states.values.filter { it.added == 0 && it.same == 0 }.takeIf { it.isNotEmpty() && states.size > 1 }?.joinToString("\n") { "${it.from}: ${it.error ?: "포즈 보이는 사진 없음"}" }

    fun nameOf(c: Context, u: Uri): String {
        if (u.scheme == "content") runCatching { c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0)?.let { n -> return n } } }
        return Names.last(u.path ?: "사진")
    }

    private class Run(val c: Context, val zip: Boolean, val sets: List<String>) {
        var set = sets.first()
        var from = ""; var mb = 0; var done = 0; var total = 0
        var added = 0; var noPose = 0; var broken = 0; var same = 0; var error: String? = null
        val tmp = File(c.cacheDir, "one.tmp"); val zipTmp = File(c.cacheDir, "in.zip")

        fun post(run: Boolean) { states[set] = State(run, from, mb, done, total, added, noPose, broken, same, error); ui.post { listener?.invoke() } }
        fun next(s: String) { if (s == set) return; post(false); set = s; mb = 0; done = 0; total = 0; added = 0; noPose = 0; broken = 0; same = 0; error = null }

        fun go(uris: List<Uri>) {
            try {
                Library.load(c)
                if (Build.VERSION.SDK_INT >= 34) dalvik.system.ZipPathValidator.clearCallback() // 이름대로 저장하지 않으니 안전
                Tracker(c, false).use { t ->
                    if (zip) uris.forEachIndexed { i, u -> if (!stop) { next(sets.getOrElse(i) { sets.last() }); zip(u, t) } }
                    else {
                        from = "갤러리"; total = uris.size; post(true)
                        for (u in uris) { if (stop) break; one(nameOf(c, u), t) { c.contentResolver.openInputStream(u)!! } }
                    }
                }
            } catch (e: Throwable) { Log.e("PoseMatch", "등록 실패", e); error = "등록하다 멈춤" }
            runCatching { Library.sweep(sets) }
            tmp.delete(); zipTmp.delete(); running = false; post(false)
        }

        fun zip(u: Uri, t: Tracker) {
            from = nameOf(c, u); mb = 0; post(true)
            try {
                c.contentResolver.openInputStream(u)!!.use { i -> zipTmp.outputStream().use { o ->
                    val b = ByteArray(1 shl 16); var n = 0L
                    while (!stop) { val k = i.read(b); if (k < 0) break; o.write(b, 0, k); n += k; if ((n shr 20).toInt() != mb) { mb = (n shr 20).toInt(); post(true) } }
                } }
                if (stop) return
                ZipFile(zipTmp, ZipFile.OPEN_READ, Charsets.ISO_8859_1).use { z ->
                    val list = z.entries().asSequence().filter { !it.isDirectory }.map { it to Names.fix(it.name) }.filter { Names.isPhoto(it.second) }.toList()
                    total += list.size; post(true)
                    if (list.isEmpty()) error = "ZIP 안에 사진이 없음"
                    for ((e, n) in list) { if (stop) break; one(Names.last(n), t) { z.getInputStream(e) } }
                }
            } catch (e: Exception) {
                Log.w("PoseMatch", "ZIP 못 엶", e)
                error = if (e.message?.contains("encrypted", true) == true) "암호 걸린 ZIP은 못 엶" else "ZIP을 못 엶"
            }
        }

        fun one(name: String, t: Tracker, open: () -> InputStream) {
            try {
                val md = MessageDigest.getInstance("SHA-1")
                open().use { i -> tmp.outputStream().use { o ->
                    val b = ByteArray(1 shl 16)
                    while (true) { val k = i.read(b); if (k < 0) break; md.update(b, 0, k); o.write(b, 0, k) }
                } }
                val id = md.digest().take(10).joinToString("") { "%02x".format(it) }
                if (Library.find(id) != null) { if (Library.link(set, id)) added++ else same++ } // 다른 묶음에 이미 있으면 다시 안 읽고 잇기만
                else {
                    val b = decode(tmp, 1600)
                    val small = scale(b, 1024)
                    val poses = t.find(small)
                    if (poses.isEmpty()) noPose++ else {
                        Library.full(id).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                        val th = scale(b, 480)
                        Library.small(id).outputStream().use { th.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                        Library.add(Photo(id, name.take(120), poses), set); added++
                        if (added % 20 == 0) Library.save()
                    }
                }
            } catch (e: Exception) { Log.w("PoseMatch", "못 읽음", e); broken++ }
            catch (e: OutOfMemoryError) { broken++ }
            done++; post(true)
        }
    }

    /** 사진 방향(EXIF)까지 바로잡아 읽는다 */
    fun decode(f: File, most: Int): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val k = most / max(info.size.width, info.size.height).toFloat()
        if (k < 1) d.setTargetSize(max(1, (info.size.width * k).roundToInt()), max(1, (info.size.height * k).roundToInt()))
    }
    private fun scale(b: Bitmap, most: Int): Bitmap {
        val k = most / max(b.width, b.height).toFloat()
        val s = if (k < 1) Bitmap.createScaledBitmap(b, max(1, (b.width * k).roundToInt()), max(1, (b.height * k).roundToInt()), true) else b
        return if (s.config == Bitmap.Config.ARGB_8888) s else s.copy(Bitmap.Config.ARGB_8888, false)
    }
}
