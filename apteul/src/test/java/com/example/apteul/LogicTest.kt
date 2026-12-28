package com.example.apteul

import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    @Test fun page() {
        val p = Page.parse("""<title>오늘 글 - 우리 블로그</title><link rel="shortcut icon" href="/f.ico"><LINK href='t.png' sizes="180x180" rel=apple-touch-icon><link rel="icon" href="a.svg"><link rel="manifest" href="/m.json">""", "https://a.com/x/y")
        assertEquals("우리 블로그", p.name); assertEquals(listOf("https://a.com/x/t.png", "https://a.com/f.ico"), p.icons.map { it.url }); assertEquals("https://a.com/m.json", p.manifest)
        assertEquals("가게", Page.parse("<title>가게 | 좋은 물건</title>", "https://a.com/").name)
        assertEquals("짧은", Page.parse("<meta property='og:site_name' content='짧은'><title>x</title>", "https://a.com").name)
    }
    @Test fun conf() {
        val k = "A".repeat(43) + "="
        val c = Vpn.clean("[Interface]\n# Proton\nPrivateKey = $k\nAddress = 10.2.0.2/32\nDNS = 10.2.0.1\nExcludedApplications = b.c\n\n[Peer]\nPublicKey = $k\nAllowedIPs = 0.0.0.0/0, ::/0\nEndpoint = 1.2.3.4:51820")
        assertTrue("IncludedApplications = com.example.apteul" in c); assertFalse("b.c" in c)
        val g = com.wireguard.config.Config.parse(c.byteInputStream())
        assertEquals(setOf("com.example.apteul"), g.`interface`.includedApplications); assertEquals(1, g.peers.size)
    }
}
