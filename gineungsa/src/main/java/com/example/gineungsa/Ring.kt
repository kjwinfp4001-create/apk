package com.example.gineungsa

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.*
import android.view.WindowManager
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 소리와 진동을 내고 RingActivity를 화면 가득 띄움 */
class RingService : Service() {
    private var player: MediaPlayer? = null; private var tone: ToneGenerator? = null; private var vib: Vibrator? = null
    private val h = Handler(Looper.getMainLooper()); private var kind = "study"; private var wake: PowerManager.WakeLock? = null; private var vol = -1
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        kind = i?.getStringExtra("k") ?: "study"; val test = i?.getBooleanExtra("test", false) == true
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("ring", "알람", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); lockscreenVisibility = Notification.VISIBILITY_PUBLIC; setBypassDnd(true) })
        val open = Intent(this, RingActivity::class.java).putExtra("k", kind).putExtra("test", test).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(this, 50, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.createNotificationChannel(NotificationChannel("calm", "알람 울리는 중", NotificationManager.IMPORTANCE_LOW))
        this.pi = pi; me = this
        // 바로 덮을 수 있으면 조용한 알림만, 아니면(꺼진 화면 등) 전체 화면 알림
        val direct = getSystemService(PowerManager::class.java).isInteractive && !getSystemService(KeyguardManager::class.java).isKeyguardLocked && (LockService.me != null || android.provider.Settings.canDrawOverlays(this))
        front(!direct); quiet(); on = true
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gineungsa:ring").apply { acquire(4 * 60_000L) }
        sound()
        LockService.me?.let { it.startActivity(open) } ?: try { startActivity(open) } catch (_: Exception) {}
        h.removeCallbacksAndMessages(null)
        if (direct) h.postDelayed({ if (RingActivity.me == null) front(true) }, 2500)
        h.postDelayed({ // 3분 동안 아무도 안 끄면 잠깐 쉬었다가 다시 (하루 세 번까지)
            val s = Store(this); if (!test && s.snoozed("auto-$kind") < 3) { s.snooze("auto-$kind"); Alarms.again(this, kind, 5) }
            RingActivity.me?.finish(); stopSelf()
        }, 3 * 60_000L)
        return START_NOT_STICKY
    }
    private var pi: PendingIntent? = null
    private fun front(loud: Boolean) {
        val n = Notification.Builder(this, if (loud) "ring" else "calm").setSmallIcon(R.drawable.ic_noti).setContentTitle(TITLE[kind]).setContentText("눌러서 알람 화면 열기").setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true).setContentIntent(pi).apply { if (loud) setFullScreenIntent(pi, true) }.build()
        val id = if (loud) 7 else 8
        if (Build.VERSION.SDK_INT >= 29) startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(id, n)
        getSystemService(NotificationManager::class.java).cancel(15 - id)
    }
    /** 알람 화면이 떴으니 위에 겹치는 알림 띠를 치움 */
    fun calm() = front(false)
    private fun sound() {
        val a = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        val am = getSystemService(AudioManager::class.java); val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM); val v = am.getStreamVolume(AudioManager.STREAM_ALARM)
        if (v < max / 2) { vol = v; try { am.setStreamVolume(AudioManager.STREAM_ALARM, max * 7 / 10, 0) } catch (_: Exception) {} } // 알람 소리가 너무 작으면 잠깐 키움
        for (u in listOf(RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM), RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))) {
            if (u == null) continue
            try { player = MediaPlayer().apply { setAudioAttributes(a); setDataSource(this@RingService, u); isLooping = true; prepare(); start() }; break } catch (_: Exception) { player?.release(); player = null }
        }
        if (player == null) try { tone = ToneGenerator(AudioManager.STREAM_ALARM, 100).apply { startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD) } } catch (_: Exception) {}
        @Suppress("DEPRECATION") val vb = getSystemService(VIBRATOR_SERVICE) as Vibrator
        vib = vb; try { @Suppress("DEPRECATION") vb.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 500), 0), a) } catch (_: Exception) {}
    }
    private fun quiet() {
        try { player?.stop() } catch (_: Exception) {}; player?.release(); player = null; tone?.release(); tone = null; vib?.cancel(); wake?.let { if (it.isHeld) it.release() }; wake = null
        if (vol >= 0) { try { getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, vol, 0) } catch (_: Exception) {}; vol = -1 }
    }
    override fun onDestroy() { on = false; me = null; h.removeCallbacksAndMessages(null); quiet(); super.onDestroy() }

    companion object {
        @Volatile var on = false
        var me: RingService? = null
        val TITLE = mapOf("study" to "공부 시간", "apply" to "필기 접수 시작", "apply2" to "실기 접수 시작", "eve" to "내일이 시험")
        fun stop(c: Context) = c.stopService(Intent(c, RingService::class.java))
    }
}

class RingActivity : Activity() {
    private var kind = "study"; private var test = false
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); me = this
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        draw(intent)
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); draw(i) }
    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f && RingService.on) RingService.me?.calm() }
    private fun draw(i: Intent) {
        kind = i.getStringExtra("k") ?: "study"; test = i.getBooleanExtra("test", false)
        val s = Store(this); val j = s.state; val l = Look(this)
        val day = DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN)
        val (bg, ink, shade) = when (kind) { "apply", "apply2" -> Triple(0xFFC5163F.toInt(), -1, 0xFFF4A9BA.toInt()); "eve" -> Triple(GOLD, INK, 0xFF9A7A00.toInt()); else -> Triple(INK, PINK, 0xFFD98BA0.toInt()) }
        val body = when (kind) {
            "apply", "apply2" -> "큐넷에서 ${if (kind == "apply") "필기" else "실기"}를 접수할 시간. " + (Rules.date(j.optJSONObject(kind)?.optString("end"))?.let { it.format(DateTimeFormatter.ofPattern("M월 d일")) + " 오후 6시에 닫힌다. " } ?: "") + "가까운 시험장은 빨리 찰 수 있다."
            "eve" -> "신분증, ${if (Rules.written(j)) "" else "검은 볼펜, "}시험장 위치, 시작 시간을 확인하고 일찍 자기. 내일은 폰을 잠그지 않는다."
            else -> { val t = LocalDate.now(); val d = Rules.sqlDay(j, t); val n = Rules.goal(j, t) - Rules.done(j, t); (if (d > 0) "SQL ${d}일차, 용어와 문제 ${n}개 남음." else "오늘은 ${n}문제 남음.") + " 다 할 때까지 다른 앱은 잠긴다." }
        }
        val wait = if (kind == "study") 5 else 10; val left = if (kind == "study") 2 - s.snoozed(kind) else 9
        val v = mutableListOf(
            l.text(LocalDate.now().format(day), 18, ink), l.text(LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm")), 92, ink, 6), l.bell(ink, shade),
            l.text(RingService.TITLE[kind]!!, 34, ink, 12), l.text(body, 17, ink, 10, keep = true),
            l.button(when (kind) { "apply", "apply2" -> "접수하러 가기"; "eve" -> "확인했음"; else -> "풀러 가기" }, ink, bg, h = 64) { main(s) },
        )
        if (left > 0) v += l.button(if (kind == "study") "${wait}분 뒤 다시 (${left}번 남음)" else "${wait}분 뒤 다시", bg, ink, ink, 54) {
            if (!test) { s.snooze(kind); Alarms.again(this, kind, wait); if (kind == "study") s.free = maxOf(s.free, System.currentTimeMillis() + wait * 60_000L) }
            LockService.poke(); close()
        }
        setContentView(l.page(bg, *v.toTypedArray()))
        @Suppress("DEPRECATION") run { window.statusBarColor = bg; window.navigationBarColor = bg; window.decorView.systemUiVisibility = (if (kind == "eve") android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else 0) or android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION }
    }
    private fun main(s: Store) {
        RingService.stop(this)
        if (kind == "eve") return close()
        if (kind.startsWith("apply") && !test) s.free = maxOf(s.free, System.currentTimeMillis() + 30 * 60_000L) // 접수하는 30분은 안 잠금
        val go = { if (kind.startsWith("apply")) Phone.apply(this) else startActivity(Intent(this, MainActivity::class.java).putExtra("jump", "study").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); close() }
        val k = getSystemService(KeyguardManager::class.java)
        if (k.isKeyguardLocked) k.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() { override fun onDismissSucceeded() { go() } }) else go()
    }
    private fun close() { RingService.stop(this); finish() }
    @Deprecated("") override fun onBackPressed() {} // 버튼으로만 끔
    override fun onDestroy() { if (me === this) me = null; super.onDestroy() }
    companion object { var me: RingActivity? = null }
}

object Phone {
    /** 큐넷 앱이 깔려 있으면 그 앱, 없으면 큐넷 사이트 */
    fun apply(c: Context) {
        val i = qnet(c)?.let { c.packageManager.getLaunchIntentForPackage(it) } ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://www.q-net.or.kr"))
        try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
    fun qnet(c: Context): String? = c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .firstOrNull { val n = it.loadLabel(c.packageManager).toString().lowercase(); n.contains("큐넷") || n.contains("q-net") || n.contains("qnet") }?.activityInfo?.packageName
}
