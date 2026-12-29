package com.example.apteul

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import java.io.File
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.Executors

/** 앱틀로 만든 앱에만 걸리는 VPN (WireGuard) */
object Vpn : Tunnel {
    private const val PKG = "com.example.apteul"
    private val pool = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var be: GoBackend? = null
    @Volatile private var wanted = false
    /** 화면에 떠 있는 VPN 앱 수 */
    var users = 0
    /** 쓰는 중에 VPN이 끊기면 */
    var onDrop: (() -> Unit)? = null

    override fun getName() = "apteul"
    override fun onStateChange(s: Tunnel.State) { if (s == Tunnel.State.DOWN && wanted) { wanted = false; ui.post { onDrop?.invoke() } } }

    fun file(c: Context) = File(c.filesDir, "wg.conf")
    /** 다른 앱은 안 건드리고 앱틀만 VPN을 타게 */
    fun clean(t: String): String = t.replace("\uFEFF", "").lineSequence()
        .filterNot { it.trim().matches(Regex("(?i)(included|excluded)applications\\s*=.*")) }
        .joinToString("\n") { if (it.trim().equals("[interface]", true)) "[Interface]\nIncludedApplications = $PKG" else it }
    fun config(t: String): Config = Config.parse(clean(t).byteInputStream())
    fun isUp() = be?.getState(this) == Tunnel.State.UP
    /** Proton 앱 같은 다른 VPN이 이미 켜져 있나 */
    fun other(c: Context): Boolean = !isUp() && net(c) != null
    private fun cm(c: Context) = c.getSystemService(ConnectivityManager::class.java)
    /** 지금 쓰는 VPN 길 (없으면 null) */
    fun net(c: Context): Network? = cm(c).let { m -> m.activeNetwork?.takeIf { m.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true } }
    /** 앱틀 전체를 VPN 길에 묶음: VPN이 사라지면 새지 않고 그냥 끊김 */
    fun bind(c: Context): Boolean = net(c)?.let { cm(c).bindProcessToNetwork(it) } ?: false
    fun unbind(c: Context) { cm(c).bindProcessToNetwork(null) }

    /** done(null) = 연결됨, 아니면 까닭 */
    fun up(c: Context, url: String, done: (String?) -> Unit) {
        val app = c.applicationContext
        pool.execute {
            val r = if (isUp()) null else try {
                val b = be ?: GoBackend(app).also { be = it }
                b.setState(this, Tunnel.State.UP, config(file(app).readText())); wanted = true
                if (answers(app, b, url)) null else { stop(); "VPN 서버가 답이 없음" }
            } catch (e: Exception) { android.util.Log.e("Apteul", "vpn", e); stop(); "VPN을 켤 수 없음" }
            ui.post { done(r) }
        }
    }
    private fun answers(c: Context, b: GoBackend, url: String): Boolean {
        val u = URL(url); val end = SystemClock.elapsedRealtime() + 12000
        // 길이 VPN으로 바뀐 걸 보고 나서야 첫 접속 (새어 나감 막기)
        while (net(c) == null) { if (SystemClock.elapsedRealtime() > end) return false; Thread.sleep(50) }
        while (SystemClock.elapsedRealtime() < end) {
            try { (net(c) ?: return false).socketFactory.createSocket().use { it.connect(InetSocketAddress(net(c)?.getByName(u.host) ?: return false, if (u.port > 0) u.port else u.defaultPort), 3000) } } catch (e: Exception) { }
            if (b.getStatistics(this).totalRx() > 0) return true
            Thread.sleep(300)
        }
        return false
    }
    private fun stop() { wanted = false; try { be?.setState(this, Tunnel.State.DOWN, null) } catch (e: Exception) { } }
    fun down() { wanted = false; pool.execute { stop() } }
}
