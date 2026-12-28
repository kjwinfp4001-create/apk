package com.example.jogyo

import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** AI 파일을 처음 한 번만 받음. 끊기면 이어 받고, 다 받으면 SHA-256 으로 확인 */
class Pack(val dir: File, kind: String = "talk") {
    private class F(val url: String, val name: String, val size: Long, val sha: String)
    private val base = if (kind == "sing") BuildConfig.TALK_URL.replace("jogyo-talk", "jogyo-sing") else BuildConfig.TALK_URL
    private val files = if (kind == "sing") SING.trim().lines().map { val (n, z, h) = it.trim().split(' '); F(n, n, z.toLong(), h) } else if (kind == "ears") listOf(F("listen.onnx", "listen.onnx", BuildConfig.LISTEN_SIZE, BuildConfig.LISTEN_SHA), F("listen-tokens.txt", "listen-tokens.txt", BuildConfig.TOKENS_SIZE, BuildConfig.TOKENS_SHA)) else listOf(
        F(BuildConfig.TALK_FILE, "qwen3-tts-0.6b-q8_0.gguf", BuildConfig.TALK_SIZE, BuildConfig.TALK_SHA),
        F("talk-codec.gguf", "qwen3-tts-tokenizer-f16.gguf", BuildConfig.CODEC_SIZE, BuildConfig.CODEC_SHA))
    private fun ok(f: F) = File(dir, f.name).length() == f.size
    fun ready() = files.all { ok(it) }
    fun leftMb() = files.filter { !ok(it) }.sumOf { it.size - File(dir, it.name + ".part").length() } / 1_000_000
    fun fetch(stop: () -> Boolean, say: (String, Float) -> Unit) {
        if (ready()) return; dir.mkdirs(); val all = files.sumOf { it.size }
        check(dir.usableSpace > leftMb() * 1_000_000 + 300_000_000) { "저장 공간이 모자라. ${leftMb() + 300}MB 넘게 비워 줘." }
        for (f in files) { if (ok(f)) continue; val p = File(dir, f.name + ".part"); var tries = 0
            while (p.length() < f.size) {
                try {
                    val c = URL(base + f.url).openConnection() as HttpURLConnection; c.connectTimeout = 20000; c.readTimeout = 30000; if (p.length() > 0) c.setRequestProperty("Range", "bytes=${p.length()}-")
                    try {
                        val code = c.responseCode; if (code == 200) p.delete() else if (code != 206) throw IOException("서버 응답 $code"); val b = ByteArray(1 shl 16); var n = p.length(); var seen = 0L
                        FileOutputStream(p, true).use { o -> c.inputStream.use { i -> while (true) { if (stop()) throw Engine.Stopped(); val k = i.read(b); if (k < 0) break; o.write(b, 0, k); n += k; seen += k; if (seen > 1_000_000) { seen = 0; tries = 0; say("AI 파일 받는 중 (처음 한 번)", files.sumOf { x -> if (x === f) n else if (ok(x)) x.size else 0L }.toFloat() / all) } } } }
                    } finally { c.disconnect() }
                    if (p.length() > f.size) p.delete()
                } catch (e: IOException) { if (stop()) throw Engine.Stopped(); if (++tries > 4) throw IllegalStateException("AI 파일을 못 받았어. 와이파이를 확인하고 다시 눌러 줘. 이어서 받아."); Thread.sleep(2000) }
            }
            say("받은 파일 확인하는 중", 1f); val d = MessageDigest.getInstance("SHA-256"); p.inputStream().use { i -> val b = ByteArray(1 shl 18); while (true) { val k = i.read(b); if (k < 0) break; d.update(b, 0, k) } }
            if (d.digest().joinToString("") { "%02x".format(it) } != f.sha) { p.delete(); error("받은 파일이 깨졌어. 다시 눌러 줘.") }; check(p.renameTo(File(dir, f.name)))
        }
    }
    companion object {
        /** 노래 AI 파일: 이름 크기 SHA-256 */
        private const val SING = """
sing-cond.onnx 36416499 90729fda69a829aa76b9e28c71f5dc702fb6640ff92eb3deab000dfa52bfd542
sing-flow.onnx 2241419 f2a1dcaf6b516b7fa29583100e3b3a7889029e1e15a40ebe7927d18fb3cbcf78
sing-flow.onnx.data 435406848 e656d027547524231e625028ffd99e0e08f4fe9bd7013e2e00d961082b290572
sing-hear.onnx 27697180 88b28340d54c0d68d5f5104db3424bfd2619b9cedcb7d4efc9f6851b14911cd9
sing-mel.onnx 15256847 caeb67cc0553f4ecd0ac985bb710d63871321939fff27e0f455707832f61ddfb
sing-voc.onnx 1032786 ae33be6d35cca73c7dd128d5d5ded9a10f19c7ee2d2bcea4dc7541899fde2966
sing-voc.onnx.data 262980872 8bea8403adbcd7140ae43054b92d50ab3069b4125fde90714c642a0b3135229e
"""
    }
}
