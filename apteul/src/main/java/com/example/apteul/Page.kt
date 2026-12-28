package com.example.apteul

import java.net.URL

/** 사이트 첫 화면 HTML에서 이름·아이콘 주소 뽑기 */
object Page {
    class Icon(val url: String, val size: Int)
    class Info(val name: String, val icons: List<Icon>, val manifest: String?)

    private val tag = Regex("<(link|meta)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private fun attr(t: String, n: String) = Regex("\\b$n\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE)
        .find(t)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.replace("&amp;", "&")?.trim()
    fun abs(base: String, u: String): String? =
        try { URL(URL(base), u).toString().takeIf { it.startsWith("http") } } catch (e: Exception) { null }
    fun size(s: String?) = Regex("(\\d+)[xX]\\d+").findAll(s ?: "").maxOfOrNull { it.groupValues[1].toInt() } ?: 0

    fun parse(html: String, base: String): Info {
        val icons = ArrayList<Icon>(); var manifest: String? = null; val names = HashMap<String, String>()
        for (m in tag.findAll(html)) {
            val t = m.value
            if (t.startsWith("<l", true)) {
                val rel = attr(t, "rel")?.lowercase() ?: continue
                val u = abs(base, attr(t, "href") ?: continue) ?: continue
                if (rel == "manifest") manifest = u
                else if (rel.split(Regex("\\s+")).any { it == "icon" || it.startsWith("apple-touch-icon") } && !u.substringBefore('?').endsWith(".svg", true))
                    icons += Icon(u, size(attr(t, "sizes")).takeIf { it > 0 } ?: if ("apple" in rel) 180 else 32)
            } else {
                val k = (attr(t, "property") ?: attr(t, "name") ?: continue).lowercase()
                if (k in setOf("og:site_name", "application-name", "apple-mobile-web-app-title")) attr(t, "content")?.let { names[k] = it }
            }
        }
        val title = Regex("<title[^>]*>([^<]*)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.trim() ?: ""
        val parts = title.split(Regex("\\s+[-|–—·»:]\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
        val first = URL(base).path.let { it.isEmpty() || it == "/" }
        val name = names["apple-mobile-web-app-title"] ?: names["og:site_name"] ?: names["application-name"] ?: (if (first) parts.firstOrNull() else parts.lastOrNull()) ?: ""
        return Info(name.take(20), icons.sortedByDescending { it.size }, manifest)
    }
}
