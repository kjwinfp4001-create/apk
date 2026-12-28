package com.example.infiniteplay

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.File
import java.io.FileNotFoundException

/** 폰에 있는 진짜 파일 지우기 */
object Kill {
    /** 안드로이드에 따로 묻지 않고 바로 지울 수 있는 파일인가 (앱이 만든 mp3, 쓰기 권한이 있는 파일) */
    fun direct(c: Context, i: Item): Boolean {
        val u = Uri.parse(i.uri)
        return u.scheme == "file" || u.authority == MediaStore.AUTHORITY ||
            c.contentResolver.persistedUriPermissions.any { it.uri == u && it.isWritePermission }
    }

    fun now(c: Context, i: Item): Boolean = try {
        val u = Uri.parse(i.uri)
        when {
            u.scheme == "file" -> File(u.path!!).delete()
            DocumentsContract.isDocumentUri(c, u) -> DocumentsContract.deleteDocument(c.contentResolver, u)
            else -> c.contentResolver.delete(u, null, null) > 0
        }
    } catch (e: Exception) { false }

    /** 이미 다른 데서 지워진 파일 */
    fun gone(c: Context, i: Item): Boolean = try {
        c.contentResolver.openFileDescriptor(Uri.parse(i.uri), "r")?.close()
        false
    } catch (e: FileNotFoundException) { true } catch (e: Exception) { false }

    /** 안드로이드의 '삭제 허용' 창에 넘길 주소 */
    fun media(c: Context, i: Item): Uri? = try {
        val u = Uri.parse(i.uri)
        val id = if (u.authority == MediaStore.AUTHORITY) ContentUris.parseId(u) else {
            val doc = DocumentsContract.getDocumentId(u)
            if (doc.substringBefore(':') in setOf("msf", "audio", "video")) doc.substringAfter(':').toLong()
            else ContentUris.parseId(MediaStore.getMediaUri(c, u)!!)
        }
        val video = c.contentResolver.getType(u)?.startsWith("video/") ?: i.video
        ContentUris.withAppendedId(if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
    } catch (e: Exception) { null }

    /** 목록에서 뺀 파일은 잡아 둔 권한도 놓아 준다 */
    fun release(c: Context, i: Item) {
        for (f in intArrayOf(Intent.FLAG_GRANT_READ_URI_PERMISSION, Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
            runCatching { c.contentResolver.releasePersistableUriPermission(Uri.parse(i.uri), f) }
    }
}
