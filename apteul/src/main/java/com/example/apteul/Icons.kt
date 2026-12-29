package com.example.apteul

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Icon
import android.net.Network
import android.text.Html
import android.util.Base64
import android.webkit.WebSettings
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset

object Icons {
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /** 어떤 아이콘이든 빈틈없는 네모(256)로 */
    fun square(raw: Bitmap): Bitmap {
        val s = raw.copy(Bitmap.Config.ARGB_8888, false); val w = s.width; val h = s.height
        val edge = listOf(s.getPixel(w / 2, 0), s.getPixel(0, h / 2), s.getPixel(w - 1, h / 2), s.getPixel(w / 2, h - 1))
        val full = edge.all { Color.alpha(it) > 200 }
        var light = 0; var n = 0
        if (!full) for (y in 0 until h step maxOf(1, h / 24)) for (x in 0 until w step maxOf(1, w / 24)) s.getPixel(x, y).let { if (Color.alpha(it) > 128) { n++; if (Color.luminance(it) > .8f) light++ } }
        val o = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888); val c = Canvas(o)
        c.drawColor(if (full) edge[0] or (255 shl 24) else if (n > 0 && light > n * .8) INK else Color.WHITE)
        val r = (if (full) 256f else 168f) / maxOf(w, h); val bw = w * r / 2; val bh = h * r / 2
        c.drawBitmap(s, null, RectF(128 - bw, 128 - bh, 128 + bw, 128 + bh), smooth)
        return o
    }
    fun data(b: Bitmap): String = ByteArrayOutputStream().let { b.compress(Bitmap.CompressFormat.PNG, 100, it); "data:image/png;base64," + Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) }
    private fun bitmap(d: String): Bitmap? = try { Base64.decode(d.substringAfter(','), Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) } } catch (e: Exception) { null }

    /** 홈 화면용: 432 칸 가운데 288만 보임 */
    fun home(a: JSONObject): Bitmap {
        val o = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888); val c = Canvas(o)
        val b = a.optString("img").takeIf { it.isNotEmpty() }?.let { bitmap(it) }
        if (b != null) {
            c.drawColor(b.getPixel(b.width / 2, 0) or (255 shl 24))
            c.drawBitmap(b, null, RectF(66f, 66f, 366f, 366f), smooth)
        } else {
            c.drawColor(color(a.optString("bg"), INK))
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = color(a.optString("fg"), Color.WHITE); textSize = 160f; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
            c.drawText(a.optString("ch", "앱"), 216f, 216f - (p.ascent() + p.descent()) / 2, p)
        }
        return o
    }
    fun adaptive(a: JSONObject): Icon = Icon.createWithAdaptiveBitmap(home(a))
    private fun color(s: String, d: Int) = try { Color.parseColor(s) } catch (e: Exception) { d }

    private class Got(val body: ByteArray, val type: String, val url: String)
    private fun get(net: Network?, ua: String, start: String, max: Int): Got? {
        var u = URL(start)
        repeat(6) {
            if (u.protocol != "http" && u.protocol != "https") return null
            val c = (net?.openConnection(u) ?: u.openConnection()) as HttpURLConnection
            try {
                c.instanceFollowRedirects = false; c.connectTimeout = 8000; c.readTimeout = 8000; c.setRequestProperty("User-Agent", ua)
                val code = c.responseCode
                if (code in 300..399) { u = URL(u, c.getHeaderField("Location") ?: return null); return@repeat }
                if (code != 200) return null
                val o = ByteArrayOutputStream(); val b = ByteArray(16384)
                c.inputStream.use { while (o.size() < max) { val n = it.read(b); if (n < 0) break; o.write(b, 0, n) } }
                return Got(o.toByteArray(), c.contentType ?: "", u.toString())
            } finally { c.disconnect() }
        }
        return null
    }
    private fun text(g: Got): String {
        val n = Regex("charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).let { r -> r.find(g.type) ?: r.find(String(g.body, 0, minOf(4096, g.body.size), Charsets.ISO_8859_1)) }?.groupValues?.get(1)
        return String(g.body, try { Charset.forName(n ?: "UTF-8") } catch (e: Exception) { Charsets.UTF_8 })
    }
    /** 사이트 이름과 아이콘 가져오기 (백그라운드에서). net이 있으면 그 길로만 */
    fun fetch(c: Context, url: String, net: Network?): Pair<Bitmap?, String> {
        val ua = WebSettings.getDefaultUserAgent(c)
        fun <T> safe(f: () -> T?): T? = try { f() } catch (e: Exception) { null }
        val g = safe { get(net, ua, url, 600_000) } ?: return null to ""
        val p = Page.parse(text(g), g.url); val list = ArrayList(p.icons)
        p.manifest?.let { m -> safe {
            val mg = get(net, ua, m, 200_000)!!; val l = JSONObject(text(mg)).getJSONArray("icons")
            for (i in 0 until l.length()) l.getJSONObject(i).let { o -> if ("svg" !in o.optString("type") && "monochrome" != o.optString("purpose")) Page.abs(mg.url, o.getString("src"))?.let { list += Page.Icon(it, Page.size(o.optString("sizes"))) } }
        } }
        val all = list.sortedByDescending { if (it.size > 512) 100 else it.size }.map { it.url }.distinct().take(4) + listOfNotNull(Page.abs(g.url, "/apple-touch-icon.png"), Page.abs(g.url, "/favicon.ico"))
        var best: Bitmap? = null
        for (u in all) {
            val b = safe { get(net, ua, u, 3_000_000)?.let { BitmapFactory.decodeByteArray(it.body, 0, it.body.size) } } ?: continue
            if (best == null || b.width > best.width) best = b
            if (best.width >= 96) break
        }
        return best?.let { square(it) } to Html.fromHtml(p.name, Html.FROM_HTML_MODE_LEGACY).toString().trim()
    }
    const val INK = 0xFF16181D.toInt()
}
