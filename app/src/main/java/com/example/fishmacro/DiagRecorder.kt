package com.example.fishmacro

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 진단 기록: 화면 녹화 대신 앱이 스스로 남기는 기록.
 * - log.txt: 던지기마다 예약 시각·멈춘 시각·값·지연 변화 등
 * - cast_N/: 던지기 직전~멈출 때까지 게이지 범위 사진
 * - fight_N.csv: 낚을 때 시각·물고기·작은 바 위치·누름 여부
 */
class DiagRecorder(private val ctx: Context) {
    private val dir = File(ctx.cacheDir, "diag").apply { mkdirs() }
    private val io = Executors.newSingleThreadExecutor()
    private val log = StringBuilder()

    // 게이지 사진 (최근 약 1.5초)
    private class Snap(val t: Long, val w: Int, val h: Int, val px: IntArray, val g: Double?)
    private val ring = ArrayDeque<Snap>()
    private var castNo = 0
    private var fight: StringBuilder? = null
    private var fightNo = 0

    @Synchronized fun line(s: String) {
        log.append(System.nanoTime() / 1_000_000).append(' ').append(s).append('\n')
        if (log.length > 400_000) log.delete(0, 100_000)
    }

    @Synchronized fun gauge(t: Long, px: IntArray, w: Int, h: Int, g: Double?) {
        ring.addLast(Snap(t, w, h, px.copyOf(w * h), g))
        while (ring.size > 50) ring.removeFirst()
    }

    /** 던지기 결과가 나왔을 때: 모아 둔 게이지 사진을 저장 */
    @Synchronized fun saveCast() {
        val snaps = ring.toList(); ring.clear()
        val n = ++castNo
        io.execute {
            val d = File(dir, "cast_%03d".format(n)).apply { mkdirs() }
            snaps.forEachIndexed { k, s ->
                val bmp = Bitmap.createBitmap(s.w, s.h, Bitmap.Config.ARGB_8888)
                bmp.setPixels(IntArray(s.px.size) { s.px[it] or 0xFF000000.toInt() }, 0, s.w, 0, 0, s.w, s.h)
                File(d, "%02d_t%d_g%s.png".format(k, s.t, s.g?.let { "%.3f".format(it) } ?: "none")).outputStream().use {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                bmp.recycle()
            }
            // 오래된 것은 지움 (최근 8번만)
            dir.listFiles { f -> f.name.startsWith("cast_") }?.sortedBy { it.name }?.dropLast(8)?.forEach { it.deleteRecursively() }
        }
    }

    @Synchronized fun fightFrame(t: Long, b: BarState?, holding: Boolean) {
        val f = fight ?: StringBuilder("t,fishX,pillL,pillR,holding\n").also { fight = it }
        if (f.length < 600_000) f.append(t).append(',').append(b?.fishX ?: -1).append(',').append(b?.pillL ?: -1)
            .append(',').append(b?.pillR ?: -1).append(',').append(if (holding) 1 else 0).append('\n')
    }

    @Synchronized fun endFight() {
        val f = fight ?: return
        fight = null
        val n = ++fightNo
        io.execute {
            File(dir, "fight_%03d.csv".format(n)).writeText(f.toString())
            dir.listFiles { x -> x.name.startsWith("fight_") }?.sortedBy { it.name }?.dropLast(5)?.forEach { it.delete() }
        }
    }

    /** 다운로드 폴더에 zip으로 저장하고 공유 화면 열기. 결과 메시지 반환 */
    fun export(info: String, done: (String) -> Unit) {
        val text = synchronized(this) { log.toString() }
        io.execute {
            try {
                val name = "FishMacro_기록_" + SimpleDateFormat("MMdd_HHmmss", Locale.KOREA).format(Date()) + ".zip"
                val uri: Uri?
                if (Build.VERSION.SDK_INT >= 29) {
                    val cv = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                    }
                    uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                } else uri = null
                val out = if (uri != null) ctx.contentResolver.openOutputStream(uri)!! else File(ctx.getExternalFilesDir(null), name).outputStream()
                ZipOutputStream(out).use { z ->
                    z.putNextEntry(ZipEntry("info.txt")); z.write(info.toByteArray()); z.closeEntry()
                    z.putNextEntry(ZipEntry("log.txt")); z.write(text.toByteArray()); z.closeEntry()
                    dir.walkTopDown().filter { it.isFile }.forEach { f ->
                        z.putNextEntry(ZipEntry(f.relativeTo(dir).path)); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
                    }
                }
                if (uri != null) {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    ctx.startActivity(Intent.createChooser(send, "기록 보내기").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                done("다운로드 폴더에 저장했어요: $name")
            } catch (e: Exception) {
                done("기록 저장 실패: ${e.message?.take(60)}")
            }
        }
    }
}
