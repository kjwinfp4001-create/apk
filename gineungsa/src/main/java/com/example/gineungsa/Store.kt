package com.example.gineungsa

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class Store(c: Context) {
    private val p = c.getSharedPreferences("c", Context.MODE_PRIVATE)
    var raw: String get() = p.getString("state", "") ?: ""; set(v) { p.edit().putString("state", v).apply() }
    val state: JSONObject get() = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
    /** 이 시각까지는 잠그지 않음 (긴급 해제, 접수하러 갈 때, 알람 미루기) */
    var free: Long get() = p.getLong("free", 0); set(v) { p.edit().putLong("free", v).apply() }
    var asked: Boolean get() = p.getBoolean("asked", false); set(v) { p.edit().putBoolean("asked", v).apply() }
    val helpLeft get() = p.getString("help", "") != LocalDate.now().toString()
    fun help() { p.edit().putString("help", LocalDate.now().toString()).putLong("free", System.currentTimeMillis() + 10 * 60_000).apply() }
    fun snoozed(k: String) = p.getString("sn-$k", "")!!.split("|").let { if (it.getOrNull(0) == LocalDate.now().toString()) it[1].toInt() else 0 }
    fun snooze(k: String) = p.edit().putString("sn-$k", "${LocalDate.now()}|${snoozed(k) + 1}").apply()
    fun lock(): Lock? = if (System.currentTimeMillis() < free) null else Rules.lock(state, LocalDateTime.now())
}

object Alarms {
    private val KINDS = listOf("apply", "study", "eve", "apply2")
    private fun pi(c: Context, k: String, again: Boolean) = PendingIntent.getBroadcast(c, KINDS.indexOf(k) + if (again) 10 else 0,
        Intent(c, AlarmReceiver::class.java).setAction(k + if (again) "-again" else "").putExtra("k", k), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun set(c: Context, ms: Long, p: PendingIntent) {
        val m = c.getSystemService(AlarmManager::class.java)
        val show = PendingIntent.getActivity(c, 99, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        try { m.setAlarmClock(AlarmManager.AlarmClockInfo(ms, show), p) } catch (_: SecurityException) { m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, p) }
    }
    fun schedule(c: Context) {
        val a = Rules.alarms(Store(c).state, LocalDateTime.now()); val m = c.getSystemService(AlarmManager::class.java)
        for (k in KINDS) a[k]?.let { set(c, it.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), pi(c, k, false)) } ?: m.cancel(pi(c, k, false))
    }
    fun again(c: Context, k: String, min: Int) = set(c, System.currentTimeMillis() + min * 60_000L, pi(c, k, true))
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val k = i.getStringExtra("k") ?: return; val j = Store(c).state
        Alarms.schedule(c); LockService.poke()
        if (k == "study" && Rules.done(j, LocalDate.now()) >= Rules.goal(j, LocalDate.now())) return // 벌써 다 했으면 안 울림
        val s = Intent(c, RingService::class.java).putExtra("k", k)
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s) else c.startService(s)
    }
}

class BootReceiver : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = Alarms.schedule(c) }
