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
    /** 소리를 m4a(AAC)로 남김 */
    fun encode(out: java.io.File, ch: List<FloatArray>, sr: Int, kbps: Int = 256) {
        val C = ch.size; val n = ch[0].size; val tmp = java.io.File(out.path + ".tmp"); val f = MediaFormat.createAudioFormat("audio/mp4a-latm", sr, C); f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); f.setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000); f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        val e = MediaCodec.createEncoderByType("audio/mp4a-latm"); val m = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); var ok = false
        try {
            e.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); e.start(); var p = 0; var track = -1; val info = MediaCodec.BufferInfo(); var fed = false
            while (true) {
                if (!fed) { val i = e.dequeueInputBuffer(5000); if (i >= 0) { val b = e.getInputBuffer(i)!!.order(ByteOrder.nativeOrder()); b.clear(); val k = minOf(n - p, b.remaining() / 2 / C, 2048); val t = p * 1_000_000L / sr
                    for (q in p until p + k) for (x in ch) b.putShort((x[q].coerceIn(-1f, 1f) * 32767).toInt().toShort()); p += k; fed = p >= n; e.queueInputBuffer(i, 0, k * 2 * C, t, if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0) } }
                val o = e.dequeueOutputBuffer(info, if (fed) 5000 else 0)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = m.addTrack(e.outputFormat); m.start() }
                else if (o >= 0) { val b = e.getOutputBuffer(o)!!; if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) { b.position(info.offset); b.limit(info.offset + info.size); m.writeSampleData(track, b, info) }; e.releaseOutputBuffer(o, false); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break }
            }
            m.stop(); ok = true
        } finally { try { e.stop() } catch (_: Exception) {}; e.release(); try { m.release() } catch (_: Exception) {}; if (!ok) tmp.delete() }
        check(tmp.renameTo(out)) { "노래를 저장하지 못했어." }
    }
    fun mono22(p: Pair<List<FloatArray>, Int>): FloatArray { val (c, sr) = p; return Dsp.resample(FloatArray(c[0].size) { (c[0][it] + c.last()[it]) / 2 }, sr, Engine.SR) }
}
