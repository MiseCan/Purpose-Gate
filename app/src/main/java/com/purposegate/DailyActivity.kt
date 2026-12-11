package com.purposegate

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalTime
import java.time.ZonedDateTime

internal val ActivitySwitchSeconds = listOf(30, 60, 90, 120, 180, 300)
internal const val DefaultActivitySwitchSeconds = 120
internal val ActivityInterruptionSeconds = listOf(30, 45, 60, 75, 90, 120)
internal const val DefaultActivityInterruptionSeconds = 30

internal data class DailyActivitySettings(
    val enabled: Boolean = false,
    val interval: Int = 60,
    val start: LocalTime = LocalTime.of(9, 0),
    val end: LocalTime = LocalTime.of(23, 0),
    val autoEntertainment: Boolean = false,
    val switchSeconds: Int = DefaultActivitySwitchSeconds,
    val interruptionSeconds: Int = DefaultActivityInterruptionSeconds,
) {
    init {
        require(interval in 15..720 && (start != end || start == LocalTime.MIDNIGHT))
    }

    fun slotsAround(now: ZonedDateTime): Sequence<ZonedDateTime> = sequence {
        val today = now.toLocalDate()
        for (dayOffset in -1L..1L) {
            val day = today.plusDays(dayOffset)
            val first = day.atTime(start).atZone(now.zone)
            val last = day.plusDays(if (end <= start) 1 else 0).atTime(end).atZone(now.zone)
            yieldAll(generateSequence(first) { it.plusMinutes(interval.toLong()) }.takeWhile { it < last })
        }
    }
}

internal data class DailyActivityRecord(
    val id: Long,
    val at: Long,
    val app: String? = null,
    val category: String? = null,
    val note: String = "",
    val appPackage: String? = null,
    val location: ActivityCoordinates? = null,
    val placeName: String? = null,
    val systemPlaceName: String? = null,
    val systemFullAddress: String? = null,
    val usedMs: Long? = null,
    val locationSample: Boolean = false,
    val endedAt: Long? = null,
)

internal data class PendingActivityReminder(
    val id: Long, val shownAfter: Long, val expiresAt: Long, val automatic: Boolean = false
)

internal object DailyActivityReminder {
    const val OPEN = "com.purposegate.OPEN_DAILY_ACTIVITY"
    const val RECORD_ID = "daily_activity_record_id"
    const val ALARM = "com.purposegate.DAILY_ACTIVITY_ALARM"
    private const val CHANNEL = "daily_activity"
    private const val NOTIFICATION_ID = 2730
    private const val OVERLAY_DELAY_MS = 60_000L
    private const val OVERLAY_DURATION_MS = 180_000L
    private const val SESSION_DURATION_MS = OVERLAY_DELAY_MS + OVERLAY_DURATION_MS
    const val CHANGED = "com.purposegate.DAILY_ACTIVITY_CHANGED"
    private const val RETRY_DELAY_MS = 30_000L
    private const val ENTERTAINMENT = "娱乐"
    private val retryScope = CoroutineScope(Dispatchers.IO)
    private var retryJob: Job? = null

    private suspend fun saveActivityLocation(context: Context, id: Long, point: ActivityCoordinates) {
        PurposeGateStore.saveReminderLocation(context, id, point)
        if (matchActivityPlace(point, PurposeGateStore.activityPlaces(context)) == null) {
            lookupActivityPlace(context, point)?.let { PurposeGateStore.saveSystemActivityPlace(context, id, point, it) }
        }
    }

    @Synchronized
    fun resumeSampling(context: Context) {
        retryJob?.cancel()
        val session = PurposeGateStore.pendingActivityReminder(context) ?: return
        val appContext = context.applicationContext
        retryJob = retryScope.launch {
            while (true) {
                val pending = PurposeGateStore.pendingActivityReminder(appContext)
                if (pending?.id != session.id) break
                val record = PurposeGateStore.pendingActivityRecord(appContext, session.id)
                val remaining = pending.expiresAt - System.currentTimeMillis()
                val canLocate = hasBackgroundActivityLocationPermission(appContext)
                if (pending.automatic && (record?.location != null || !canLocate || remaining <= 0L)) {
                    if (PurposeGateStore.completeActivityReminder(appContext, session.id, ENTERTAINMENT, automatic = true)) {
                        acknowledge(appContext, session.id)
                        postEntertainmentResult(appContext, record?.app ?:
                            PurposeGateStore.dailyActivityRecords(appContext).firstOrNull { it.id == session.id }?.app)
                    }
                    break
                }
                if (record == null || (!pending.automatic && record.appPackage != null && record.location != null)) break
                delay(minOf(RETRY_DELAY_MS, remaining))
                val current = PurposeGateStore.pendingActivityRecord(appContext, session.id) ?: continue
                if (current.appPackage == null) {
                    val appPackage = currentApp(appContext, System.currentTimeMillis())
                        ?.takeUnless { it == appContext.packageName }
                    if (appPackage != null) {
                        PurposeGateStore.saveReminderApp(appContext, session.id, appPackage)
                        if (PurposeGateStore.dailyActivitySettings(appContext).autoEntertainment &&
                            isEntertainmentApp(appContext, appPackage) &&
                            PurposeGateStore.markActivityReminderAutomatic(appContext, session.id)) {
                            notifyChanged(appContext)
                        }
                    }
                }
                if (current.location == null && canLocate) {
                    val budget = (session.expiresAt - System.currentTimeMillis()).coerceAtLeast(0L)
                    val point = withTimeoutOrNull(minOf(3500L, budget)) { currentActivityLocation(appContext) }
                    if (point != null) saveActivityLocation(appContext, session.id, point)
                }
            }
        }
    }

    fun notifyChanged(context: Context) {
        context.sendBroadcast(Intent(CHANGED).setPackage(context.packageName))
    }

    @Synchronized
    fun acknowledge(context: Context, id: Long) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (PurposeGateStore.pendingActivityReminder(context)?.id == id) {
            PurposeGateStore.setPendingActivityReminder(context, null)
            retryJob?.cancel()
        }
        if (manager.activeNotifications.any {
                it.id == NOTIFICATION_ID && it.notification.extras.getLong(RECORD_ID) == id
            }) {
            manager.cancel(NOTIFICATION_ID)
        }
        notifyChanged(context)
    }

    fun openIntent(context: Context, id: Long) =
        Intent(context, DailyActivitySheetActivity::class.java).setAction(OPEN).putExtra(RECORD_ID, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    private const val SCHEDULED = "scheduled_time"

    fun retirePendingReminder(context: Context) {
        PurposeGateStore.setPendingActivityReminder(context, null)
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    fun createChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "今日活动", NotificationManager.IMPORTANCE_DEFAULT)
        )
        // Remove the retired channel from older installed builds.
        manager.deleteNotificationChannel("daily_activity_strong")
    }

    fun notificationsEnabled(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun openNotificationSettings(context: Context) {
        createChannel(context)
        context.startActivity(Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, CHANNEL))
    }

    @Synchronized
    fun reschedule(context: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        val config = PurposeGateStore.dailyActivitySettings(context)
        val alarm = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, DailyActivityReceiver::class.java).setAction(ALARM)
        if (!config.enabled) {
            PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
                ?.let(alarm::cancel)
            PurposeGateStore.setPendingActivityReminder(context, null)
            retryJob?.cancel()
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            notifyChanged(context)
            return
        }

        val next = config.slotsAround(now).first { it.isAfter(now) }.toInstant().toEpochMilli()
        val delivery = PendingIntent.getBroadcast(context, 0, intent.putExtra(SCHEDULED, next),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (alarm.canScheduleExactAlarms()) {
            try {
                alarm.setExact(AlarmManager.RTC, next, delivery)
                return
            } catch (_: SecurityException) {
                // Exact-alarm access changed before scheduling.
            }
        }
        alarm.set(AlarmManager.RTC, next, delivery)
    }

    suspend fun deliver(context: Context, intent: Intent, now: ZonedDateTime) {
        val config = PurposeGateStore.dailyActivitySettings(context)
        if (!config.enabled) return
        val requested = intent.getLongExtra(SCHEDULED, 0)
        val nowMs = now.toInstant().toEpochMilli()
        val time = now.toLocalTime()
        val withinHours = if (config.start < config.end) time >= config.start && time < config.end
            else time >= config.start || time < config.end
        if (!withinHours || requested <= 0 || requested > nowMs) return
        val slot = config.slotsAround(now).lastOrNull { it <= now } ?: return
        val slotMs = slot.toInstant().toEpochMilli()
        if (slotMs < requested) return

        if (!hasBackgroundActivityLocationPermission(context)) return
        val point = withTimeoutOrNull(3500L) { currentActivityLocation(context) } ?: return
        val place = matchActivityPlace(point, PurposeGateStore.activityPlaces(context))
        val systemPlace = if (place == null) {
            withTimeoutOrNull(3500L) { lookupActivityPlace(context, point) }
        } else null
        if (PurposeGateStore.dailyActivitySettings(context) != config) return
        PurposeGateStore.saveDailyActivity(context, DailyActivityRecord(
            id = -slotMs, at = nowMs, location = point, placeName = place,
            systemPlaceName = systemPlace?.shortName, systemFullAddress = systemPlace?.fullAddress,
            locationSample = true
        ), onlyNew = true)
    }

    private fun isEntertainmentApp(context: Context, packageName: String?): Boolean =
        packageName != null && packageName in PurposeGateStore.entertainmentApps(context)

    private fun postEntertainmentResult(context: Context, app: String?) {
        createChannel(context)
        if (!notificationsEnabled(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_purposegate)
            .setContentTitle("已自动记录为娱乐")
            .setContentText(app ?: "今日活动已记录")
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setTimeoutAfter(SESSION_DURATION_MS)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Notification permission changed after checking it.
        }
    }

    private fun postNotification(
        context: Context, manager: NotificationManager, record: DailyActivityRecord, config: DailyActivitySettings
    ) {
        val open = PendingIntent.getActivity(context, NOTIFICATION_ID,
            openIntent(context, record.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_purposegate)
            .setContentTitle("你现在在做什么？")
            .setContentText("点一下，快速记录当前活动")
            .setContentIntent(open)
            .setExtras(android.os.Bundle().apply { putLong(RECORD_ID, record.id) })
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setTimeoutAfter(SESSION_DURATION_MS)
            .build()
        publish(context, manager, record, config, notification)
    }

    @Synchronized
    private fun publish(context: Context, manager: NotificationManager, record: DailyActivityRecord,
        config: DailyActivitySettings, notification: Notification?) {
        if (PurposeGateStore.dailyActivitySettings(context) != config ||
            PurposeGateStore.dailyActivityRecords(context).none { it.id == record.id && it.category == null }) return
        try {
            val postedAt = System.currentTimeMillis()
            PurposeGateStore.setPendingActivityReminder(context,
                PendingActivityReminder(record.id, postedAt + OVERLAY_DELAY_MS, postedAt + SESSION_DURATION_MS,
                    automatic = notification == null))
            try {
                if (notification != null) manager.notify(NOTIFICATION_ID, notification)
            } catch (error: SecurityException) {
                PurposeGateStore.setPendingActivityReminder(context, null)
                throw error
            }
            notifyChanged(context)
        } catch (_: SecurityException) {
            // Notification access changed after checking it.
        }
    }

    private fun currentApp(context: Context, now: Long): String? {
        if (!context.getSystemService(PowerManager::class.java).isInteractive ||
            context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return null
        return foregroundAppAt(context, now)
    }
}

class DailyActivityReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val now = ZonedDateTime.now()
        DailyActivityReminder.reschedule(context, now)
        if (intent.action != DailyActivityReminder.ALARM) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                DailyActivityReminder.deliver(context.applicationContext, intent, now)
            } finally {
                pending.finish()
            }
        }
    }
}
