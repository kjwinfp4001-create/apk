package org.json

/** 폰 앱의 저장 코드(Store, Scorer)를 그대로 쓰려고 만든 아주 작은 JSON. 안드로이드 것과 같은 이름·동작 중 쓰는 것만 */
class JSONObject() {
    val m = LinkedHashMap<String, Any>()
    constructor(s: String) : this() { m.putAll((Reader(s).top() as JSONObject).m) }
    fun put(k: String, v: Any) = apply { m[k] = v }
    fun putOpt(k: String, v: Any?) = apply { if (v != null) m[k] = v }
    fun has(k: String) = k in m
    fun getString(k: String) = m[k]!!.toString()
    fun getBoolean(k: String) = m[k] as Boolean
    fun getInt(k: String) = (m[k] as Number).toInt()
    fun getDouble(k: String) = (m[k] as Number).toDouble()
    fun getJSONObject(k: String) = m[k] as JSONObject
    fun getJSONArray(k: String) = m[k] as JSONArray
    fun optString(k: String, d: String = "") = m[k]?.toString() ?: d
    fun optInt(k: String, d: Int = 0) = (m[k] as? Number)?.toInt() ?: d
    fun optDouble(k: String, d: Double = Double.NaN) = (m[k] as? Number)?.toDouble() ?: d
    fun optBoolean(k: String, d: Boolean = false) = m[k] as? Boolean ?: d
    fun optJSONObject(k: String) = m[k] as? JSONObject
    fun optJSONArray(k: String) = m[k] as? JSONArray
    override fun toString(): String = m.entries.joinToString(",", "{", "}") { quote(it.key) + ":" + text(it.value) }
}
class JSONArray(val a: List<Any>) {
    fun length() = a.size
    fun getInt(i: Int) = (a[i] as Number).toInt()
    fun getDouble(i: Int) = (a[i] as Number).toDouble()
    fun getString(i: Int) = a[i].toString()
    fun getJSONObject(i: Int) = a[i] as JSONObject
    override fun toString(): String = a.joinToString(",", "[", "]") { text(it) }
}
private fun text(v: Any): String = when (v) { is String -> quote(v); is Collection<*> -> JSONArray(v.filterNotNull()).toString(); else -> v.toString() }
private fun quote(s: String): String = buildString { append('"'); for (c in s) when { c == '"' -> append("\\\""); c == '\\' -> append("\\\\"); c == '\n' -> append("\\n"); c < ' ' -> append("\\u%04x".format(c.code)); else -> append(c) }; append('"') }
private class Reader(val s: String) {
    var i = 0
    fun top(): Any { val v = value(); gap(); require(i == s.length); return v }
    private fun gap() { while (i < s.length && s[i].isWhitespace()) i++ }
    private fun eat(c: Char): Boolean { gap(); return if (i < s.length && s[i] == c) { i++; true } else false }
    private fun value(): Any {
        gap()
        return when (s[i]) {
            '{' -> { i++; val o = JSONObject(); if (!eat('}')) { do { gap(); val k = str(); require(eat(':')); val v = value(); if (v != Unit) o.m[k] = v } while (eat(',')); require(eat('}')) }; o }
            '[' -> { i++; val a = ArrayList<Any>(); if (!eat(']')) { do a.add(value()) while (eat(',')); require(eat(']')) }; JSONArray(a) }
            '"' -> str()
            't' -> { i += 4; true }; 'f' -> { i += 5; false }; 'n' -> { i += 4; Unit }
            else -> { val b = i; while (i < s.length && s[i] in "+-0123456789.eE") i++; val t = s.substring(b, i); t.toIntOrNull() ?: t.toDouble() }
        }
    }
    private fun str(): String { require(s[i] == '"'); i++; val b = StringBuilder()
        while (s[i] != '"') { if (s[i] == '\\') { i++; when (val c = s[i]) { 'n' -> b.append('\n'); 't' -> b.append('\t'); 'r' -> b.append('\r'); 'u' -> { b.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }; else -> b.append(c) } } else b.append(s[i]); i++ }
        i++; return b.toString() }
}
