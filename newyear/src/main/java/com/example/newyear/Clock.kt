package com.example.newyear

import android.os.SystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** 표준시 서버(NTP)로 맞춘 진짜 시각. 폰 시계가 틀려도 0시가 정확함 */
object Clock {
    private val HOSTS = listOf("time.kriss.re.kr", "time.google.com", "time.cloudflare.com", "pool.ntp.org")
    @Volatile private var base = 0L
    @Volatile var ok = false; private set
    @Volatile private var at = 0L

    fun now() = if (ok) base + SystemClock.elapsedRealtime() else System.currentTimeMillis()
    fun skew() = now() - System.currentTimeMillis()

    /** 새로 맞췄으면 true. 가장 빨리 답한 서버 것을 씀 */
    @Synchronized fun sync(): Boolean {
        if (ok && SystemClock.elapsedRealtime() - at < 600_000) return false
        var best = Long.MAX_VALUE; var b = 0L
        for (h in HOSTS) try {
            DatagramSocket().use { s ->
                s.soTimeout = 1500
                val q = ByteArray(48); q[0] = 0x23
                val a = InetAddress.getByName(h); val t0 = SystemClock.elapsedRealtime()
                s.send(DatagramPacket(q, 48, a, 123))
                val r = ByteArray(48); s.receive(DatagramPacket(r, 48)); val t1 = SystemClock.elapsedRealtime()
                val mid = Ntp.read(r) ?: return@use
                if (t1 - t0 < best) { best = t1 - t0; b = mid - (t0 + t1) / 2 }
            }
            if (best < 60) break
        } catch (e: Exception) { }
        if (best == Long.MAX_VALUE) return false
        base = b; at = SystemClock.elapsedRealtime(); ok = true
        return true
    }
}

object Ntp {
    /** 서버가 받은 때와 보낸 때의 가운데 (유닉스 밀리초). 이상한 답이면 null */
    fun read(r: ByteArray): Long? {
        val mode = r[0].toInt() and 7; val li = r[0].toInt() shr 6 and 3; val st = r[1].toInt() and 255
        if (mode != 4 || li == 3 || st !in 1..15) return null
        val a = stamp(r, 32); val b = stamp(r, 40)
        if (b < 1_767_225_600_000L) return null // 2026년 전이면 틀린 답
        return (a + b) / 2
    }
    private fun u32(r: ByteArray, o: Int) = (0..3).fold(0L) { v, i -> v shl 8 or (r[o + i].toLong() and 255) }
    private fun stamp(r: ByteArray, o: Int): Long { var s = u32(r, o); if (s < 0x80000000L) s += 1L shl 32; return (s - 2_208_988_800L) * 1000 + (u32(r, o + 4) * 1000 shr 32) }
}

object Year {
    private const val KST = 9 * 3600_000L
    /** 다음 1월 1일 0시 (한국 시간, 유닉스 밀리초) */
    fun next(now: Long): Long {
        val y = java.time.Instant.ofEpochMilli(now + KST).atZone(java.time.ZoneOffset.UTC).year + 1
        return java.time.LocalDate.of(y, 1, 1).toEpochDay() * 86_400_000L - KST
    }
}
