package com.purposegate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import java.util.concurrent.Executors

private const val BreakChannel = "screen_break"
private const val BreakNotificationId = 2852
private const val BreakTestNotificationId = 2892
internal val ScreenReminderMinutes = listOf(15, 30, 45)
internal val ScreenRepeatMinutes = listOf(5, 10, 15, 20, 25, 30)
internal val ScreenMarkerMinutes = listOf(1, 2, 3, 4, 5)
internal val ScreenRestMinutes = listOf(1, 2, 3, 5, 10)

internal object ScreenBreak {
    private val grayscaleWorker = Executors.newSingleThreadExecutor()

    fun setGrayscale(enabled: Boolean) {
        grayscaleWorker.execute { CapsuleRoot.setScreenBreakGrayscale(enabled) }
    }

    fun prefs(context: Context) = context.getSharedPreferences("screen_break", Context.MODE_PRIVATE)

    fun markerEnabled(context: Context): Boolean = prefs(context).let {
        it.getBoolean("marker_enabled", it.getBoolean("enabled", false))
    }

    fun markerThresholdMs(context: Context): Long = prefs(context).getInt("marker_minutes", 3) * 60_000L

    fun restThresholdMs(context: Context): Long = prefs(context).getInt("gap", 2) * 60_000L

    fun reminderStartMinutes(context: Context): Int =
        prefs(context).getInt("interval", 45).takeIf { it in ScreenReminderMinutes } ?: 45

    fun reminderRepeatMinutes(context: Context): Int =
        prefs(context).getInt("repeat_minutes", 10).takeIf { it in ScreenRepeatMinutes } ?: 10

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(BreakChannel, "寸止提醒", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    fun showTimer(context: Context, usedMs: Long, alert: Boolean): Boolean =
        postTimer(context, BreakNotificationId, "本轮亮屏使用时间", usedMs, alert)

    fun sendTestNotification(context: Context): Boolean {
        createChannel(context)
        return postTimer(context, BreakTestNotificationId, "寸止提醒实况测试", 15 * 60_000L,
            alert = true, timeoutMs = LiveNotificationTestDurationMs)
    }

    private fun postTimer(
        context: Context,
        id: Int,
        title: String,
        usedMs: Long,
        alert: Boolean,
        timeoutMs: Long? = null
    ): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled() ||
            manager.getNotificationChannel(BreakChannel)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val intent = PageActivity.createIntent(context, Page.DAILY_ACTIVITY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val builder = Notification.Builder(context, BreakChannel).setSmallIcon(R.drawable.ic_notification_screen_break)
            .setContentTitle(title)
            .setContentText("放下手机，休息一下")
            .setNotificationChronometer(System.currentTimeMillis() - usedMs)
            .setOngoing(true)
            .setOnlyAlertOnce(!alert)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE))
        timeoutMs?.let { builder.setTimeoutAfter(it) }
        if (!alert) {
            builder.setGroup(BreakChannel).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
        }
        if (FocusLiveTimer.supported && manager.canPostPromotedNotifications()) {
            builder.requestLiveUpdate()
        }
        return runCatching { manager.notify(id, builder.build()) }.isSuccess
    }

    fun hideTimer(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(BreakNotificationId)
    }
}

internal data class ScreenUseSession(val start: Long, val end: Long, val usedMs: Long)

/** Shares the accessibility service's screen events and clock. */
internal class ScreenBreakTracker(private val context: Context) {
    private val preferences by lazy { ScreenBreak.prefs(context) }

    private val markerEnabled get() = ScreenBreak.markerEnabled(context)
    private val reminderEnabled get() = preferences.getBoolean("enabled", false)

    private var activeSince = -1L
    private var screenOffSince = -1L
    private var startedAt = 0L
    private var accumulated = 0L
    private var showingTimer = false
    private var grayscaleRequested = false
    private var lastAlertUsage: Long? = null
    private var lastAttempt = -60_000L
    private var savedUsage = 0L
    private var removed = false

    fun onScreenOn(): Boolean {
        val rested = screenOffSince >= 0L &&
            SystemClock.elapsedRealtime() - screenOffSince >= ScreenBreak.restThresholdMs(context)
        if (rested) reset()
        screenOffSince = -1L
        return rested
    }

    fun observe(active: Boolean, screenOff: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!active && screenOff && screenOffSince < 0L) screenOffSince = now
        if (!markerEnabled && !reminderEnabled) {
            if (startedAt != 0L) {
                val offSince = screenOffSince
                stop()
                screenOffSince = offSince
            }
            return
        }
        if (!active) {
            if (!reminderEnabled) updateGrayscale(false)
            hideTimer()
            if (activeSince >= 0) {
                accumulated += now - activeSince
                activeSince = -1L
                save(accumulated, force = true)
            }
            return
        }
        if (activeSince < 0) {
            onScreenOn()
            if (startedAt == 0L) startedAt = System.currentTimeMillis()
            activeSince = now
        }
        val used = accumulated + now - activeSince
        save(used)
        if (!reminderEnabled || used < ScreenBreak.reminderStartMinutes(context) * 60_000L) {
            updateGrayscale(false)
            hideTimer()
            lastAlertUsage = null
            return
        }
        updateGrayscale(true)
        val repeatMs = ScreenBreak.reminderRepeatMinutes(context) * 60_000L
        val previousAlert = lastAlertUsage
        val alert = previousAlert == null || used - previousAlert >= repeatMs
        if ((alert || !showingTimer) && now - lastAttempt >= 60_000L) {
            lastAttempt = now
            if (ScreenBreak.showTimer(context, used, alert)) {
                showingTimer = true
                if (alert) lastAlertUsage = used
            }
        }
    }

    private fun updateGrayscale(enabled: Boolean) {
        if (grayscaleRequested == enabled) return
        grayscaleRequested = enabled
        ScreenBreak.setGrayscale(enabled)
    }

    private fun hideTimer() {
        if (!showingTimer) return
        ScreenBreak.hideTimer(context)
        showingTimer = false
        lastAttempt = -60_000L
    }

    fun flush() {
        if (activeSince >= 0L) {
            save(accumulated + SystemClock.elapsedRealtime() - activeSince, force = true)
        }
    }

    fun stop() {
        flush()
        reset()
    }

    private fun save(used: Long, force: Boolean = false) {
        val threshold = ScreenBreak.markerThresholdMs(context)
        if (!markerEnabled || removed || startedAt == 0L || used <= savedUsage) return
        if (savedUsage == 0L && used < threshold) return
        if (savedUsage > 0L && !force && used - savedUsage < 60_000L) return
        val session = ScreenUseSession(startedAt, System.currentTimeMillis().coerceAtLeast(startedAt + 1), used)
        val onlyExisting = savedUsage > 0L
        savedUsage = used
        TimelineHistoryWriter.screen(context, session, onlyExisting) { saved ->
            if (!saved && startedAt == session.start && savedUsage == used) removed = true
        }
    }

    private fun reset() {
        activeSince = -1L
        screenOffSince = -1L
        startedAt = 0L
        accumulated = 0L
        updateGrayscale(false)
        lastAlertUsage = null
        hideTimer()
        lastAttempt = -60_000L
        savedUsage = 0L
        removed = false
    }
}
