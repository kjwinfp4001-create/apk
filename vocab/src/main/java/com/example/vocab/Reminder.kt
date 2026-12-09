package com.example.vocab

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

object Reminder {
    const val BED = "bed"
    const val MORNING = "morning"

    fun canExact(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun pi(ctx: Context, kind: String) = PendingIntent.getBroadcast(
        ctx, if (kind == BED) 1 else 3,
        Intent(ctx, ReminderReceiver::class.java).putExtra("kind", kind),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun schedule(ctx: Context) {
        val s = Store(ctx)
        val am = ctx.getSystemService(AlarmManager::class.java)
        for (kind in listOf(BED, MORNING)) {
            val p = pi(ctx, kind)
            am.cancel(p)
            if (!s.active) continue
            val h = if (kind == BED) s.bedH else s.mornH
            val m = if (kind == BED) s.bedM else s.mornM
            val c = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            }
            if (canExact(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.timeInMillis, p)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.timeInMillis, p)
        }
    }

    fun notify(ctx: Context, kind: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val ch = if (kind == BED) "bedtime" else "morning"
        nm.createNotificationChannel(
            NotificationChannel(ch, if (kind == BED) "취침 전 퀴즈" else "아침 단어", NotificationManager.IMPORTANCE_HIGH)
        )
        val open = PendingIntent.getActivity(
            ctx, if (kind == BED) 2 else 4,
            Intent(ctx, MainActivity::class.java).putExtra("open", kind)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(ctx, ch)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(if (kind == BED) "취침 전 퀴즈 시간이에요" else "아침 단어 시간이에요")
            .setContentText(if (kind == BED) "누르면 바로 퀴즈가 시작돼요" else "누르면 오늘 단어가 열려요")
            .setContentIntent(open).setAutoCancel(true).build()
        nm.notify(if (kind == BED) 1 else 2, n)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val s = Store(ctx)
        s.refresh()
        val kind = intent.getStringExtra("kind") ?: Reminder.BED
        if (s.active && !s.finished && (kind == Reminder.MORNING || !s.quizDone)) Reminder.notify(ctx, kind)
        Reminder.schedule(ctx)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) Reminder.schedule(ctx)
    }
}
