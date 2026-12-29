package com.example.jogyo

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.*

/** 목소리 모델 보관함. 폴더 하나 = 모델 하나: voice.wav(24000Hz 10초쯤), full.wav(노래용 22050Hz), ex*.wav(가나다라마), talk_*.wav, meta.json */
class Voices(private val dir: File) {
    init { dir.mkdirs() }
    val draft = File(dir, "draft")
    fun meta(d: File): JSONObject = try { JSONObject(File(d, "meta.json").readText()) } catch (_: Exception) { JSONObject() }
    fun put(d: File, o: JSONObject) { val t = File(d, "meta.tmp"); t.writeText(o.toString()); t.renameTo(File(d, "meta.json")) }
    fun list(): List<File> = (dir.listFiles { f -> f.name.startsWith("m_") && File(f, "voice.wav").exists() } ?: emptyArray()).sortedByDescending { it.name }
    fun get(id: String): File { val d = File(dir, id); check(id.matches(Regex("m_\\d+")) && File(d, "voice.wav").exists()) { "모델을 먼저 골라 줘." }; return d }
    fun free(n: String, but: File? = null) = list().none { it != but && meta(it).optString("n") == n }
    fun make(n: String): File { var t = System.currentTimeMillis(); while (File(dir, "m_$t").exists()) t++; val d = File(dir, "m_$t"); d.mkdirs(); put(d, JSONObject().put("n", n)); return d }

    /** 새로 넣은 목소리(24000Hz). 아직 학습 전 */
    fun begin(y: FloatArray) {
        draft.deleteRecursively(); draft.mkdirs(); Dsp.writeWav(File(draft, "src.wav"), listOf(y), Talker.SR)
        put(draft, JSONObject().put("sec", y.size / Talker.SR).put("w", wave(y)).put("nth", -1))
    }
    fun store(name: String): File {
        check(File(draft, "voice.wav").exists() && meta(draft).optBoolean("ok")) { "먼저 학습해 줘." }; val n = name.trim().take(16); require(n.isNotEmpty()) { "모델 이름을 적어 줘." }; require(free(n)) { "같은 이름의 모델이 있어. 다른 이름으로 적어 줘." }
        val o = meta(draft).put("n", n); File(draft, "src.wav").delete(); put(draft, o); var t = System.currentTimeMillis(); while (File(dir, "m_$t").exists()) t++
        val d = File(dir, "m_$t"); check(draft.renameTo(d)) { "저장 실패" }; return d
    }
    /** 직접 부른 노래가 모이는 곳 */
    val duet = File(dir, "duet")
    fun json(): JSONArray = JSONArray(list().map { d -> val o = meta(d); JSONObject().put("id", d.name).put("n", o.optString("n")).put("d", o.optInt("sec")).put("l", o.optString("lang", "ko")).put("w", o.optJSONArray("w") ?: JSONArray()).put("t", JSONArray(talks(d).map { JSONObject().put("id", "voices/${d.name}/${it.nameWithoutExtension}").put("t", o.optJSONObject("talks")?.optString(it.name) ?: "") })).put("s", songs(d)).put("st", styles(d)).put("mb", mb(d)).put("p", JSONArray(picks(d).map { "voices/${d.name}/${it.nameWithoutExtension}" })) })
    /** 저장한 말투: 이 모델 목소리로 된 짧은 녹음(style_*.wav)과 그 글. 글로 적은 말을 이 말투로 말하게 함 */
    private fun styleFiles(d: File) = (d.listFiles { f -> f.name.startsWith("style_") && f.name.endsWith(".wav") } ?: emptyArray()).sortedBy { it.name }
    fun styles(d: File): JSONArray { val o = meta(d).optJSONObject("styles"); return JSONArray(styleFiles(d).mapNotNull { f -> o?.optJSONObject(f.name)?.let { JSONObject().put("id", "voices/${d.name}/${f.nameWithoutExtension}").put("n", it.optString("n")).put("s", it.optInt("sec")) } }) }
    /** 말투 하나의 정보(n 이름, text 글, lang 언어, sec 길이). 없으면 null */
    fun style(f: File): JSONObject? = if (f.exists()) meta(f.parentFile!!).optJSONObject("styles")?.optJSONObject(f.name) else null
    fun freeStyle(d: File, n: String): Boolean { val o = meta(d).optJSONObject("styles"); return n != "기본" && styleFiles(d).none { o?.optJSONObject(it.name)?.optString("n") == n } }
    fun addStyle(d: File, y: FloatArray, n: String, text: String, lang: String): File { var t = System.currentTimeMillis(); while (File(d, "style_$t.wav").exists()) t++; val f = File(d, "style_$t.wav"); Dsp.writeWav(f, listOf(y), Talker.SR); note(d, "styles", f.name, JSONObject().put("n", n).put("text", text).put("lang", lang).put("sec", (y.size + Talker.SR / 4) / Talker.SR)); return f }
    fun talks(d: File) = (d.listFiles { f -> f.name.startsWith("talk_") && f.name.endsWith(".wav") } ?: emptyArray()).sortedByDescending { it.name }
    /** 방금 같은 글로 만든 것들. 하나를 고를 때까지 묶어서 보여 줌 */
    fun picks(d: File): List<File> { val a = meta(d).optJSONArray("picks") ?: return emptyList(); val l = List(a.length()) { File(d, a.getString(it)) }.filter { it.exists() }; return if (l.size > 1) l else emptyList() }
    fun newPicks(d: File) = put(d, meta(d).put("picks", JSONArray()))
    fun addPick(d: File, f: File) { val o = meta(d); put(d, o.put("picks", (o.optJSONArray("picks") ?: JSONArray()).put(f.name))) }
    /** f 만 남기고 같이 만든 나머지는 지움 */
    fun keep(f: File) { val d = f.parentFile!!; val p = picks(d); require(f in p) { "이미 골랐어." }; for (x in p) if (x != f) drop(x); newPicks(d) }
    fun addTalk(d: File, f: File, text: String) = note(d, "talks", f.name, text.take(80))
    private fun songFiles(d: File) = (d.listFiles { f -> f.name.startsWith("song_") && f.name.endsWith(".m4a") } ?: emptyArray()).sortedByDescending { it.name }
    /** 만든 노래. 지울 때까지 계속 남음 */
    fun songs(d: File): JSONArray { val o = meta(d).optJSONObject("songs"); return JSONArray(songFiles(d).map { val q = o?.optJSONObject(it.name); JSONObject().put("id", "voices/${d.name}/${it.nameWithoutExtension}").put("t", q?.optString("t") ?: "노래").put("s", q?.optInt("s") ?: 0) }) }
    fun mb(d: File) = (songFiles(d).sumOf { it.length() } + 500_000) / 1_000_000
    fun newSong(d: File): File { d.mkdirs(); var t = System.currentTimeMillis(); while (File(d, "song_$t.m4a").exists()) t++; return File(d, "song_$t.m4a") }
    fun addSong(d: File, f: File, title: String, sec: Int) = note(d, "songs", f.name, JSONObject().put("t", title.take(80)).put("s", sec))
    private fun note(d: File, k: String, n: String, v: Any?) { val o = meta(d); val t = o.optJSONObject(k) ?: JSONObject(); if (v == null) t.remove(n) else t.put(n, v); put(d, o.put(k, t)) }
    fun drop(f: File) { val d = f.parentFile!!; f.delete(); File(f.path + ".ctx").delete(); note(d, if (f.name.startsWith("song_")) "songs" else if (f.name.startsWith("style_")) "styles" else "talks", f.name, null) }

    companion object {
        /** 화면에 그릴 소리 무늬 44칸(8~100) */
        fun wave(y: FloatArray): JSONArray { val n = 44; val v = FloatArray(n) { i -> val a = (y.size.toLong() * i / n).toInt(); val b = (y.size.toLong() * (i + 1) / n).toInt(); var s = 0.0; for (k in a until b) s += y[k] * y[k]; sqrt(s / max(1, b - a)).toFloat() }; val m = v.maxOf { it }.coerceAtLeast(1e-4f); return JSONArray(v.map { (8 + 92 * (it / m).pow(.7f)).roundToInt() }) }

        /** "가, 나, 다, 라, 마" 소리를 다섯 조각으로. 두 번째 값 = 쉬는 곳이 딱 네 군데였는지 */
        fun five(x: FloatArray, sr: Int): Pair<List<IntArray>, Boolean> {
            val h = sr / 100; val e = Dsp.rms(x, h); val th = max(Dsp.pct(e, .95) * .12f, 1e-3f); val r = ArrayList<IntArray>(); var i = 0
            while (i < e.size) { if (e[i] <= th) { i++; continue }; var j = i; while (j < e.size && e[j] > th) j++; val l = r.lastOrNull(); if (l != null && i - l[1] < 4) l[1] = j else r.add(intArrayOf(i, j)); i = j }
            r.removeAll { it[1] - it[0] < 6 }; val clean = r.size == 5; if (r.isEmpty()) r.add(intArrayOf(0, e.size))
            while (r.size > 5) { var k = 1; for (q in 1 until r.size) if (r[q][0] - r[q - 1][1] < r[k][0] - r[k - 1][1]) k = q; r[k - 1][1] = r[k][1]; r.removeAt(k) }
            while (r.size < 5) { val k = r.indices.maxByOrNull { r[it][1] - r[it][0] }!!; val (a, b) = r[k]; val m = (b - a) / 3; var q = a + m; for (z in a + m..b - m) if (z < e.size && e[z] < e[q]) q = z; r[k] = intArrayOf(a, q); r.add(k + 1, intArrayOf(q, b)) }
            return r.indices.map { k -> val a = if (k == 0) max(0, r[0][0] - 6) else max((r[k - 1][1] + r[k][0]) / 2, r[k][0] - 8); val b = if (k == 4) min(e.size, r[4][1] + 12) else min((r[k][1] + r[k + 1][0]) / 2, r[k][1] + 12); intArrayOf(a * h, min(x.size, b * h)) } to clean
        }
    }
}
