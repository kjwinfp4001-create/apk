package com.example.apteul

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 만든 앱 목록 (폰 안에만 저장) */
object Store {
    private fun f(c: Context) = File(c.filesDir, "apps.json")
    @Synchronized fun read(c: Context): JSONObject =
        try { JSONObject(f(c).readText()) } catch (e: Exception) { JSONObject().put("apps", JSONArray()).put("off", true) }
    @Synchronized fun write(c: Context, j: JSONObject) {
        val t = File(c.filesDir, "apps.tmp"); t.writeText(j.toString()); t.renameTo(f(c))
    }
    fun app(c: Context, id: String): JSONObject? = find(read(c), id)
    private fun find(j: JSONObject, id: String): JSONObject? {
        val l = j.getJSONArray("apps")
        return (0 until l.length()).map { l.getJSONObject(it) }.find { it.getString("id") == id }
    }
    @Synchronized fun edit(c: Context, id: String, f: (JSONObject) -> Unit): JSONObject? {
        val j = read(c); val a = find(j, id) ?: return null
        f(a); write(c, j); return a
    }
}
