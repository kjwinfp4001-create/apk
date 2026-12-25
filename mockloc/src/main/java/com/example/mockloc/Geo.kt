package com.example.mockloc

import java.util.Locale
import kotlin.math.*

/** 순수 계산 (폰 없이 시험 가능) */
object Geo {
    private const val A = 6378137.0
    private const val E2 = 0.00669437999014

    /** 동쪽 east m, 북쪽 north m 만큼 옮긴 좌표. 1cm 이하까지 정확 */
    fun move(lat: Double, lng: Double, east: Double, north: Double): Pair<Double, Double> {
        val s = sin(Math.toRadians(lat)); val w = 1 - E2 * s * s
        val m = A * (1 - E2) / (w * sqrt(w)); val n = A / sqrt(w)
        val la = (lat + Math.toDegrees(north / m)).coerceIn(-85.0, 85.0)
        val lo = lng + Math.toDegrees(east / (n * cos(Math.toRadians(lat)).coerceAtLeast(0.01)))
        return la to wrap(lo)
    }
    fun wrap(lng: Double) = ((lng + 180) % 360 + 360) % 360 - 180

    fun distance(a: Double, b: Double, c: Double, d: Double): Double {
        val p = Math.toRadians(c - a); val q = Math.toRadians(d - b)
        val h = sin(p / 2).pow(2) + cos(Math.toRadians(a)) * cos(Math.toRadians(c)) * sin(q / 2).pow(2)
        return 2 * 6371008.8 * asin(min(1.0, sqrt(h)))
    }
    fun meters(m: Double): String = when {
        m < 0.995 -> "${(m * 100).roundToInt()}cm"
        m < 10 -> String.format(Locale.US, "%.2fm", m)
        m < 1000 -> "${m.roundToInt()}m"
        m < 100000 -> String.format(Locale.US, "%.1fkm", m / 1000)
        else -> "${(m / 1000).roundToInt()}km"
    }
    fun coord(lat: Double, lng: Double, n: Int = 6): String = String.format(Locale.US, "%.${n}f, %.${n}f", lat, lng)

    /** "36.64, 127.48" 같은 글을 좌표로. 좌표가 아니면 null */
    fun parse(t: String): Pair<Double, Double>? {
        val m = Regex("""^\s*\(?\s*(-?\d{1,2}(?:\.\d+)?)\s*[, ]\s*(-?\d{1,3}(?:\.\d+)?)\s*\)?\s*$""").find(t) ?: return null
        val la = m.groupValues[1].toDouble(); val lo = m.groupValues[2].toDouble()
        return if (abs(la) <= 85 && abs(lo) <= 180) la to lo else null
    }

    // 지도 투영 (0..1)
    fun wx(lng: Double) = (lng + 180) / 360
    fun wy(lat: Double): Double { val s = sin(Math.toRadians(lat)); return 0.5 - ln((1 + s) / (1 - s)) / (4 * PI) }
    fun lng(x: Double) = wrap(x * 360 - 180)
    fun lat(y: Double) = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))
    /** 줌 z에서 1dp가 몇 m인지 */
    fun mPerDp(lat: Double, z: Double) = cos(Math.toRadians(lat)) * 2 * PI * A / (256 * 2.0.pow(z))
}
