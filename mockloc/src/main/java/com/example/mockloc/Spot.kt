package com.example.mockloc

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import kotlin.math.hypot

class Place(val name: String, val lat: Double, val lng: Double)

/** 지금 위치·설정. 앱 화면, 떠 있는 조이스틱, 서비스가 같이 씀 (메인 스레드 전용) */
object Spot {
    val SPEEDS = listOf(Triple("미세", "0.1m/s", 0.1), Triple("걷기", "5km/h", 5 / 3.6), Triple("뛰기", "12km/h", 12 / 3.6), Triple("차", "60km/h", 60 / 3.6))
    val STEPS = listOf("1cm" to 0.01, "10cm" to 0.1, "1m" to 1.0, "10m" to 10.0)
    private lateinit var p: SharedPreferences
    private val ui = Handler(Looper.getMainLooper())
    val watchers = LinkedHashSet<() -> Unit>()

    var lat = 36.6424; private set
    var lng = 127.4890; private set
    var on = false
    var dist = 0.0
    var ve = 0.0; private set
    var vn = 0.0; private set
    var speed = 0
        set(v) { field = v; p.edit().putInt("speed", v).apply(); tell() }
    var step = 0
        set(v) { field = v; p.edit().putInt("step", v).apply(); tell() }

    fun init(c: Context) {
        if (::p.isInitialized) return
        p = c.applicationContext.getSharedPreferences("mockloc", Context.MODE_PRIVATE)
        lat = p.getString("lat", null)?.toDoubleOrNull() ?: lat
        lng = p.getString("lng", null)?.toDoubleOrNull() ?: lng
        speed = p.getInt("speed", 0).coerceIn(SPEEDS.indices); step = p.getInt("step", 0).coerceIn(STEPS.indices)
    }
    fun flag(k: String, d: Boolean) = p.getBoolean(k, d)
    fun flag(k: String, d: Boolean, v: Boolean) { p.edit().putBoolean(k, v).apply() }
    val overlay get() = flag("overlay", true)
    val vibrate get() = flag("vibrate", true)
    val awake get() = flag("awake", false)
    val autoBack get() = flag("autoBack", true)

    fun save() = p.edit().putString("lat", lat.toString()).putString("lng", lng.toString()).apply()
    fun tell() = watchers.toList().forEach { it() }
    fun set(a: Double, b: Double) { lat = a; lng = b; dist = 0.0; save(); tell() }
    fun move(east: Double, north: Double) {
        val (a, b) = Geo.move(lat, lng, east, north); lat = a; lng = b; dist += hypot(east, north); tell()
    }

    // 조이스틱: -1..1. 누르고 있는 동안 실제 지난 시간만큼 이동
    private var sx = 0f; private var sy = 0f; private var last = 0L
    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime(); val dt = (now - last).coerceAtMost(200) / 1000.0; last = now
            val v = SPEEDS[speed].third; ve = sx * v; vn = -sy * v
            if (sx != 0f || sy != 0f) move(ve * dt, vn * dt)
            ui.postDelayed(this, 50)
        }
    }
    fun stick(x: Float, y: Float) {
        sx = x; sy = y
        if (last == 0L) { last = SystemClock.elapsedRealtime(); ui.post(tick) }
    }
    fun release() { if (last == 0L) return; ui.removeCallbacks(tick); last = 0; sx = 0f; sy = 0f; ve = 0.0; vn = 0.0; save(); tell() }

    fun places(): MutableList<Place> {
        val s = p.getString("places", null) ?: return mutableListOf(Place("청주시청", 36.6424, 127.4890), Place("대전역", 36.3324, 127.4346),
            Place("독립기념관", 36.7836, 127.2231), Place("대천해수욕장", 36.3053, 126.5165))
        val a = JSONArray(s)
        return MutableList(a.length()) { val o = a.getJSONArray(it); Place(o.getString(0), o.getDouble(1), o.getDouble(2)) }
    }
    fun places(l: List<Place>) {
        val a = JSONArray(); l.forEach { a.put(JSONArray().put(it.name).put(it.lat).put(it.lng)) }
        p.edit().putString("places", a.toString()).apply()
    }
}
