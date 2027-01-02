package com.example.infiniteplay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.widget.Toast
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Collections
import java.util.UUID
import java.util.concurrent.Executors

/** LAME mp3 인코더 */
object Lame {
    init { System.loadLibrary("mp3enc") }
    external fun open(rate: Int, ch: Int, kbps: Int): Long
    external fun write(h: Long, buf: ByteBuffer, off: Int, size: Int, ch: Int, float: Boolean, out: ByteArray): Int
    external fun flush(h: Long, out: ByteArray): Int
    external fun tag(h: Long, out: ByteArray): Int
    external fun close(h: Long)
}

/** 변환 상태. 값은 퍼센트, -1은 차례를 기다리는 중 */
object Conv {
    val state = LinkedHashMap<String, Int>()
    val stop: MutableSet<String> = Collections.synchronizedSet(HashSet())
    val listeners = LinkedHashSet<() -> Unit>()
    fun changed() = listeners.toList().forEach { it() }

    fun start(c: Context, item: Item) {
        if (item.id in state) return
        stop -= item.id
        state[item.id] = -1
        c.startForegroundService(Intent(c, ConvertService::class.java).putExtra("id", item.id))
        changed()
    }
}

private class Stopped : Exception()

object Converter {
    /** 소리만 꺼내 mp3로 바꿔 '음악/무한재생' 폴더에 저장한다 */
    fun run(c: Context, item: Item, progress: (Int) -> Unit, stopped: () -> Boolean): Item {
        val ex = MediaExtractor()
        var dec: MediaCodec? = null
        var lame = 0L
        var out: Uri? = null
        val cr = c.contentResolver
        try {
            ex.setDataSource(c, Uri.parse(item.uri), null)
            val t = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("소리가 없는 영상")
            ex.selectTrack(t)
            val f = ex.getTrackFormat(t)
            val total = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else item.dur * 1000

            out = cr.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, item.title.replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".mp3")
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/무한재생")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }) ?: throw IOException("저장 실패")

            val d = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
            dec = d
            d.configure(f, null, null, 0)
            d.start()

            var rate = 0
            var ch = 0
            var float = false
            var frames = 0L
            var mp3 = ByteArray(65536)
            cr.openFileDescriptor(out, "rw")!!.use { fd ->
                val file = FileOutputStream(fd.fileDescriptor).channel
                fun put(n: Int) {
                    if (n < 0) throw IOException("mp3 만들기 실패 $n")
                    val b = ByteBuffer.wrap(mp3, 0, n)
                    while (b.hasRemaining()) file.write(b)
                }
                val info = MediaCodec.BufferInfo()
                var fed = false
                while (true) {
                    if (stopped()) throw Stopped()
                    if (!fed) {
                        val i = d.dequeueInputBuffer(2000)
                        if (i >= 0) {
                            val n = ex.readSampleData(d.getInputBuffer(i)!!, 0)
                            if (n < 0) {
                                d.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                fed = true
                            } else {
                                d.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val o = d.dequeueOutputBuffer(info, 2000)
                    if (o < 0) continue
                    if (info.size > 0) {
                        val pf = d.getOutputFormat(o)
                        ch = pf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        float = pf.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            pf.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        if (lame == 0L) {
                            rate = pf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            lame = Lame.open(rate, ch, if (ch > 1) 192 else 128)
                            if (lame == 0L) throw IOException("지원 안 되는 소리")
                        }
                        val n = info.size / (ch * if (float) 4 else 2)
                        val need = n * 5 / 4 * (48000 / rate.coerceAtMost(48000) + 1) + 7200
                        if (mp3.size < need) mp3 = ByteArray(need)
                        put(Lame.write(lame, d.getOutputBuffer(o)!!, info.offset, info.size, ch, float, mp3))
                        frames += n
                        if (total > 0) progress((info.presentationTimeUs * 100 / total).toInt().coerceIn(0, 99))
                    }
                    val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    d.releaseOutputBuffer(o, false)
                    if (end) break
                }
                if (lame == 0L) throw IOException("소리가 없는 영상")
                put(Lame.flush(lame, mp3))
                val n = Lame.tag(lame, mp3)
                if (n > 0) file.write(ByteBuffer.wrap(mp3, 0, n), 0L)
                file.force(true)
            }
            cr.update(out, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            var name = item.title + ".mp3"
            cr.query(out, arrayOf(MediaStore.Audio.Media.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(0) ?: name
            }
            return Item(UUID.randomUUID().toString(), out.toString(), name, false, true, frames * 1000 / rate)
        } catch (e: Throwable) {
            out?.let { runCatching { cr.delete(it, null, null) } }
            throw e
        } finally {
            if (lame != 0L) Lame.close(lame)
            dec?.let { runCatching { it.stop() }; it.release() }
            ex.release()
        }
    }
}

class ConvertService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val nm by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(i: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        nm.createNotificationChannel(NotificationChannel("convert", getString(R.string.ch_convert), NotificationManager.IMPORTANCE_LOW))
    }

    private fun note(text: String, p: Int): Notification = Notification.Builder(this, "convert")
        .setSmallIcon(R.drawable.ic_stat).setContentTitle(text).setContentText("mp3 변환 $p%")
        .setProgress(100, p, false).setOngoing(true).setOnlyAlertOnce(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .build()

    override fun onStartCommand(i: Intent?, flags: Int, sid: Int): Int {
        val item = Store.find(i?.getStringExtra("id"))
        startForeground(7, note(item?.name ?: "변환", 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (item == null) done(i?.getStringExtra("id")) else worker.execute { work(item) }
        return START_NOT_STICKY
    }

    private fun work(item: Item) {
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "infiniteplay:convert")
        lock.acquire(3 * 3600_000L)
        var shown = -1
        try {
            val new = Converter.run(this, item, { p ->
                if (p != shown) {
                    shown = p
                    main.post {
                        if (item.id in Conv.state) {
                            Conv.state[item.id] = p
                            Conv.changed()
                            nm.notify(7, note(item.name, p))
                        }
                    }
                }
            }, { item.id in Conv.stop })
            main.post {
                Store.add(listOf(new))
                toast("변환 완료: ${new.name}")
            }
        } catch (e: Stopped) {
            main.post { toast("변환 취소") }
        } catch (e: Throwable) {
            main.post { toast("변환 실패: ${e.message ?: "못 여는 파일"}") }
        } finally {
            if (lock.isHeld) lock.release()
            main.post { done(item.id) }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun done(id: String?) {
        Conv.state.remove(id)
        Conv.changed()
        if (Conv.state.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }
}
