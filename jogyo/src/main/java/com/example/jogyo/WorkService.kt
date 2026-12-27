package com.example.jogyo

import android.app.*
import android.content.Intent

/** 화면이 꺼져도 만드는 일이 끊기지 않게 하는 알림 */
class WorkService : Service() {
    override fun onBind(i: Intent?) = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("work", "만드는 중", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, "work").setSmallIcon(R.drawable.ic_launcher_fg).setContentTitle("내 목소리로 만드는 중").setContentIntent(open).setOngoing(true).build())
        return START_NOT_STICKY
    }
}
