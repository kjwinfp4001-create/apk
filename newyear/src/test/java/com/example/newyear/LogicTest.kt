package com.example.newyear

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class LogicTest {
    private fun ms(s: String) = Instant.parse(s).toEpochMilli()
    private fun packet(t: Long, first: Int = 0x24, stratum: Int = 1) = ByteArray(48).also { r ->
        r[0] = first.toByte(); r[1] = stratum.toByte()
        for (o in listOf(32, 40)) { val s = t / 1000 + 2_208_988_800L; val f = (t % 1000 shl 32) / 1000 + 1
            for (i in 0..3) { r[o + i] = (s shr 24 - 8 * i).toByte(); r[o + 4 + i] = (f shr 24 - 8 * i).toByte() } }
    }
    @Test fun 표준시_읽기() { val t = ms("2026-12-31T14:59:59.750Z"); assertEquals(t, Ntp.read(packet(t))) }
    @Test fun 이상한_답은_버림() { val t = ms("2026-12-31T14:59:59Z"); assertNull(Ntp.read(packet(t, 0xE4))); assertNull(Ntp.read(packet(t, 0x24, 0))); assertNull(Ntp.read(packet(t, 0x23))); assertNull(Ntp.read(ByteArray(48))) }
    @Test fun 한국시간_0시() {
        val t = ms("2026-12-31T15:00:00Z")
        assertEquals(t, Year.next(ms("2026-12-31T11:20:00Z"))); assertEquals(t, Year.next(t - 1)); assertEquals(ms("2027-12-31T15:00:00Z"), Year.next(t))
    }
}
