package com.example.secretai

import org.json.JSONArray
import org.json.JSONObject

/** 대화 한 줄. o = 안 뽑힌 답, v/u = 보이는 답/안 뽑힌 답에 누른 +1·-0, ve/ue = 되돌릴 때 쓰는 값 */
class Line(val me: Boolean, var t: String, var o: String? = null) {
    var v: Int? = null; var u: Int? = null; var ve = 0.0; var ue = 0.0
    fun swap() { val x = o ?: return; o = t; t = x; v = u.also { u = v }; ve = ue.also { ue = ve } }
    fun json(): JSONObject = JSONObject().put("me", me).put("t", t).putOpt("o", o).putOpt("v", v).putOpt("u", u).put("ve", ve).put("ue", ue)
    companion object { fun of(j: JSONObject) = Line(j.getBoolean("me"), j.getString("t"), if (j.has("o")) j.getString("o") else null).apply {
        if (j.has("v")) v = j.getInt("v"); if (j.has("u")) u = j.getInt("u"); ve = j.optDouble("ve", 0.0); ue = j.optDouble("ue", 0.0) } }
}
class Chat(val log: ArrayList<Line> = ArrayList(), var style: String = "")

class Store(var scorer: Scorer = Scorer(), val chats: ArrayList<Chat> = arrayListOf(Chat()), var cur: Int = 0) {
    val chat get() = chats[cur]
    fun fresh() { chats.removeAll { it.log.isEmpty() }; chats.add(0, Chat()); cur = 0 }
    fun remove(i: Int) { val c = chat; val gone = chats.removeAt(i); if (gone === c) fresh() else cur = chats.indexOf(c) }
    fun json(): String = JSONObject().put("s", scorer.json()).put("cur", cur).put("c", JSONArray(chats.map { c -> JSONObject().put("style", c.style).put("log", JSONArray(c.log.map { it.json() })) })).toString()
    companion object {
        fun of(s: String): Store { val j = JSONObject(s); val a = j.getJSONArray("c")
            val c = ArrayList((0 until a.length()).map { i -> a.getJSONObject(i).let { x -> val l = x.getJSONArray("log"); Chat(ArrayList((0 until l.length()).map { k -> Line.of(l.getJSONObject(k)) }), x.optString("style")) } })
            if (c.isEmpty()) c.add(Chat()); return Store(Scorer.of(j.optJSONObject("s")), c, j.optInt("cur").coerceIn(0, c.size - 1)) }
    }
}
