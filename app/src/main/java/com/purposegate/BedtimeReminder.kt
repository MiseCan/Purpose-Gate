package com.purposegate

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

internal val SleepReminderLeadMinutes = listOf(5, 10, 15, 20, 30)

internal object BedtimeReminder {
    const val CHANNEL = "bedtime_reminder"
    const val ALARM_ACTION = "com.purposegate.BEDTIME_REMINDER"
    private const val CHECK_ACTION = "com.purposegate.BEDTIME_CHECK"
    private const val NOTIFICATION_ID = 2721
    private const val TEST_NOTIFICATION_ID = 2722

    fun canScheduleExactly(context: Context): Boolean =
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    @Synchronized
    fun reschedule(context: Context) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        fun pending(action: String) = PendingIntent.getBroadcast(
            context, 0, Intent(context, BedtimeReminderReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE
        )
        val reminder = pending(ALARM_ACTION)
        val check = pending(CHECK_ACTION)
        val now = ZonedDateTime.now()
        val today = now.toLocalDate()
        if (PurposeGateStore.bedtimeEnabledSince(context) != null && hasUsageStatsAccess(context)) {
            val end = PurposeGateStore.bedtimeSchedule(context).end
            val todayCheck = today.atTime(end).atZone(now.zone)
            val next = if (now.isBefore(todayCheck)) todayCheck else today.plusDays(1).atTime(end).atZone(now.zone)
            alarm.set(AlarmManager.RTC, next.toInstant().toEpochMilli(), check)
        } else {
            alarm.cancel(check)
        }
        if (!SleepCapsule.enabled(context) || !PurposeGateStore.bedtimeEnabled(context)) {
            alarm.cancel(reminder)
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            return
        }

        val leadMinutes = PurposeGateStore.sleepReminderLeadMinutes(context).toLong()
        val target = upcomingTarget(context, now)
        val targetMs = target.toInstant().toEpochMilli()
        val starts = target.minusMinutes(leadMinutes)
        val sent = PurposeGateStore.lastBedtimeCountdown(context) == targetMs
        val inWindow = !now.isBefore(starts)
        if (!inWindow || !sent) context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        val trigger = when {
            !inWindow -> starts
            !sent && notificationsEnabled(context) -> now
            else -> target.toLocalDate().plusDays(1).atTime(PurposeGateStore.bedtimeSchedule(context).reminder)
                .atZone(now.zone).minusMinutes(leadMinutes)
        }.toInstant().toEpochMilli()
        if (alarm.canScheduleExactAlarms()) {
            try {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, reminder)
                return
            } catch (_: SecurityException) {
                // Access can be revoked between the check and scheduling.
            }
        }
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, reminder)
    }

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "睡前提醒", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    fun notificationsEnabled(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    @Synchronized
    fun deliver(context: Context) {
        if (!SleepCapsule.enabled(context) || !PurposeGateStore.bedtimeEnabled(context)) return
        val now = ZonedDateTime.now()
        val target = upcomingTarget(context, now)
        val leadMinutes = PurposeGateStore.sleepReminderLeadMinutes(context).toLong()
        if (now.isBefore(target.minusMinutes(leadMinutes)) || !notificationsEnabled(context)) return
        val targetMs = target.toInstant().toEpochMilli()
        if (PurposeGateStore.lastBedtimeCountdown(context) == targetMs) return
        PurposeGateStore.markBedtimeCountdownSent(context, targetMs)
        postNotification(context, NOTIFICATION_ID, "距离目标睡眠时间", targetMs)
    }

    private fun upcomingTarget(context: Context, now: ZonedDateTime): ZonedDateTime {
        val day = now.toLocalDate()
        val time = PurposeGateStore.bedtimeSchedule(context).reminder
        val today = day.atTime(time).atZone(now.zone)
        return if (now.isBefore(today)) today else day.plusDays(1).atTime(time).atZone(now.zone)
    }

    fun sendTestNotification(context: Context): Boolean =
        postNotification(context, TEST_NOTIFICATION_ID, "睡前倒计时测试", System.currentTimeMillis() + LiveNotificationTestDurationMs)

    private fun postNotification(context: Context, id: Int, title: String, targetMs: Long): Boolean {
        val remainingMs = targetMs - System.currentTimeMillis()
        if (remainingMs <= 0L) return false
        createChannel(context)
        if (!notificationsEnabled(context)) return false
        val openApp = PendingIntent.getActivity(
            context, id,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val manager = context.getSystemService(NotificationManager::class.java)
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_bedtime)
            .setContentTitle(title)
            .setContentText(PurposeGateStore.sleepReminderText(context))
            .setContentIntent(openApp)
            .setNotificationCountdown(targetMs, remainingMs)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && manager.canPostPromotedNotifications()) {
            builder.requestLiveUpdate()
        }
        return runCatching { manager.notify(id, builder.build()) }.isSuccess
    }
}

class BedtimeReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == BedtimeReminder.ALARM_ACTION) BedtimeReminder.deliver(context)
        BedtimeReminder.reschedule(context)
        if (PurposeGateStore.bedtimeEnabledSince(context) == null) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                BedtimeCheck.settle(context.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }
}
