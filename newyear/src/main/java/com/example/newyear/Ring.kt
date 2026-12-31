package com.example.newyear

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** 12월 31일 23:59에 저절로 띄우기 */
class Ring : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == GO) show(c)
        plan(c)
    }

    companion object {
        const val GO = "com.example.newyear.GO"
        private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        private fun open(c: Context) = PendingIntent.getActivity(c, 1, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS)

        fun plan(c: Context) {
            val now = Clock.now(); var t = Year.next(now)
            if (t - 63_000 <= now) t = Year.next(t + 1000)
            val at = t - 63_000 - Clock.skew()
            val pi = PendingIntent.getBroadcast(c, 0, Intent(c, Ring::class.java).setAction(GO), FLAGS)
            try { c.getSystemService(AlarmManager::class.java).setAlarmClock(AlarmManager.AlarmClockInfo(at, open(c)), pi); Log.i("newyear", "예약 ${java.time.Instant.ofEpochMilli(at)}") }
            catch (e: SecurityException) { Log.w("newyear", "예약 안 됨", e) }
        }

        private fun show(c: Context) {
            if (MainActivity.front) return
            val nm = c.getSystemService(NotificationManager::class.java); val t = Year.next(Clock.now())
            nm.createNotificationChannel(NotificationChannel("go", "마지막 1분", NotificationManager.IMPORTANCE_HIGH))
            nm.notify(1, Notification.Builder(c, "go").setSmallIcon(R.drawable.ic_noti).setColor(0xFFD61C0C.toInt())
                .setContentTitle("올해 마지막 1분").setContentText("눌러서 카운트다운 보기").setCategory(Notification.CATEGORY_ALARM)
                .setWhen(t - Clock.skew()).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC).setAutoCancel(true).setTimeoutAfter(600_000)
                .setContentIntent(open(c)).setFullScreenIntent(open(c), true).build())
        }
    }
}
