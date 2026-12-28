package com.example.jogyo

import android.content.Context
import android.media.*
import android.net.Uri
import java.nio.ByteOrder

/** mp3·wav·m4a 읽기 → 왼쪽·오른쪽, 샘플레이트 */
object Media {
    fun decode(c: Context, u: Uri, maxSec: Int, prog: (Float) -> Unit): Pair<List<FloatArray>, Int> {
        val ex = MediaExtractor(); var codec: MediaCodec? = null
        try {
            ex.setDataSource(c, u, null)
            val k = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: error("소리가 없는 파일이야.")
            ex.selectTrack(k); val f = ex.getTrackFormat(k); val dur = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0L
            var sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var flt = false
            val d = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!); codec = d; d.configure(f, null, null, 0); d.start()
            var l = FloatArray((minOf(dur / 1e6 + 1, maxSec + 1.0) * sr).toInt()); var r = FloatArray(l.size); var n = 0; val info = MediaCodec.BufferInfo(); var inDone = false
            while (true) {
                if (!inDone) { val i = d.dequeueInputBuffer(5000); if (i >= 0) { val q = ex.readSampleData(d.getInputBuffer(i)!!, 0); if (q < 0) { d.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true } else { d.queueInputBuffer(i, 0, q, ex.sampleTime, 0); ex.advance() } } }
                val o = d.dequeueOutputBuffer(info, 5000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { val g = d.outputFormat; sr = g.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = g.getInteger(MediaFormat.KEY_CHANNEL_COUNT); flt = g.containsKey(MediaFormat.KEY_PCM_ENCODING) && g.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT }
                else if (o >= 0) {
                    val b = d.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()); b.position(info.offset); b.limit(info.offset + info.size); val m = info.size / (if (flt) 4 else 2) / ch
                    if (n + m > l.size) { val z = maxOf(n + m, l.size + sr * 20); l = l.copyOf(z); r = r.copyOf(z) }
                    val fb = if (flt) b.asFloatBuffer() else null; val sb = if (flt) null else b.asShortBuffer(); val at = { i: Int -> if (fb != null) fb.get(i) else sb!!.get(i) / 32768f }
                    for (i in 0 until m) { l[n] = at(i * ch); r[n] = if (ch > 1) at(i * ch + 1) else l[n]; n++ }
                    d.releaseOutputBuffer(o, false); if (dur > 0) prog((info.presentationTimeUs.toFloat() / minOf(dur, maxSec * 1_000_000L)).coerceIn(0f, 1f))
                    if (n >= sr.toLong() * maxSec) { val f2 = minOf(n, sr * 2); for (i in 0 until f2) { val g = i / f2.toFloat(); l[n - 1 - i] *= g; r[n - 1 - i] *= g }; break } // 너무 긴 파일은 앞부분만, 끝은 자연스럽게 작아짐
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            require(n > sr / 2) { "소리가 너무 짧아." }; return listOf(l.copyOf(n), r.copyOf(n)) to sr
        } finally { try { codec?.stop() } catch (_: Exception) {}; codec?.release(); ex.release() }
    }
    fun mono22(p: Pair<List<FloatArray>, Int>): FloatArray { val (c, sr) = p; return Dsp.resample(FloatArray(c[0].size) { (c[0][it] + c.last()[it]) / 2 }, sr, Engine.SR) }
}
