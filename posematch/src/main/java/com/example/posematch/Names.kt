package com.example.posematch

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.text.Normalizer

/** ZIP 안 파일 이름 다루기 */
object Names {
    private val EXT = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "avif", "jfif")

    fun isPhoto(path: String): Boolean {
        val n = path.substringAfterLast('/')
        return !path.startsWith("__MACOSX") && !n.startsWith(".") && n.substringAfterLast('.', "").lowercase() in EXT
    }

    /** 윈도우에서 만든 ZIP의 깨진 한글 이름을 되살린다 (이름을 한 바이트씩 읽어 둔 상태에서) */
    fun fix(raw: String): String {
        var s = raw
        if (raw.none { it.code > 0xFF } && raw.any { it.code >= 0x80 }) {
            val b = raw.toByteArray(Charsets.ISO_8859_1)
            for (cs in listOf("UTF-8", "x-windows-949", "ms949", "EUC-KR")) {
                if (!Charset.isSupported(cs)) continue
                val d = Charset.forName(cs).newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                s = runCatching { d.decode(ByteBuffer.wrap(b)).toString() }.getOrNull() ?: continue
                break
            }
        }
        return Normalizer.normalize(s, Normalizer.Form.NFC)
    }
    fun last(path: String) = path.substringAfterLast('/').substringAfterLast('\\')
}
