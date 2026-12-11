package com.purposegate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.core.graphics.drawable.toBitmap

internal object FocusLiveTimer {
    private const val Channel = "focus_live_timer"
    private const val Id = 2853
    private const val TestId = 2891
    const val DismissAction = "com.purposegate.action.DISMISS_LIVE_TIMER"
    const val PostingId = "posting_id"

    @get:ChecksSdkIntAtLeast(api = 36)
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA

    private var lastPromotionRejected = false

    fun displayUnavailableReason(context: Context): String? =
        unavailableReason(context) ?: "系统未提升上一次通知".takeIf { lastPromotionRejected }

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(Channel, "管控实况倒计时", NotificationManager.IMPORTANCE_LOW)
        )
    }

    fun unavailableReason(context: Context): String? {
        if (!supported) return "需要 Android 16 或更新版本"
        val manager = context.getSystemService(NotificationManager::class.java)
        return when {
            !manager.areNotificationsEnabled() -> "发送通知未授权"
            !manager.canPostPromotedNotifications() -> "系统未允许实况通知"
            (manager.getNotificationChannel(Channel)?.importance ?: NotificationManager.IMPORTANCE_LOW) <=
                NotificationManager.IMPORTANCE_MIN -> "管控实况倒计时的通知类别已关闭或设为最低优先级"
            else -> null
        }
    }

    fun openSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        runCatching { context.startActivity(intent) }.onFailure { context.openNotificationSettings() }
    }

    fun show(context: Context, targetPackage: String, purpose: String?, remainingMs: Long, postingId: Int): Boolean {
        if (!supported || unavailableReason(context) != null) return false
        val dismissed = PendingIntent.getBroadcast(
            context, postingId,
            Intent(DismissAction).setPackage(context.packageName).putExtra(PostingId, postingId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT
        )
        val icon = runCatching {
            val width = context.resources.getDimensionPixelSize(android.R.dimen.notification_large_icon_width)
            val height = context.resources.getDimensionPixelSize(android.R.dimen.notification_large_icon_height)
            context.packageManager.getApplicationIcon(targetPackage).toBitmap(width, height)
        }.getOrNull()
        val posted = post(context, Id, context.appDisplayName(targetPackage),
            purpose ?: "本次剩余使用时间", remainingMs, dismissed = dismissed, appIcon = icon)
        if (!posted) lastPromotionRejected = true
        return posted
    }

    fun sendTestNotification(context: Context): String {
        createChannel(context)
        unavailableReason(context)?.let { return it }
        val posted = post(context, TestId, "应用管控实况测试", "本次剩余使用时间",
            LiveNotificationTestDurationMs)
        return if (posted) "已发送，展开实况卡片查看" else "发送失败，可重试"
    }

    private fun post(
        context: Context,
        id: Int,
        title: String,
        text: String,
        remainingMs: Long,
        dismissed: PendingIntent? = null,
        appIcon: Bitmap? = null
    ): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        val openApp = PendingIntent.getActivity(
            context, id, Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, Channel)
            .setSmallIcon(R.drawable.ic_notification_focus)
            .setContentTitle(title)
            .setContentText(text)
            .setNotificationCountdown(System.currentTimeMillis() + remainingMs, remainingMs)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(openApp)
            .setDeleteIntent(dismissed)
            .requestLiveUpdate()
            .apply { appIcon?.let { setLargeIcon(it) } }
            .build()
        return notification.hasPromotableCharacteristics() &&
            runCatching { manager.notify(id, notification) }.isSuccess
    }

    fun checkPromotion(context: Context): Boolean {
        val promoted = runCatching {
            context.getSystemService(NotificationManager::class.java).activeNotifications.any {
                it.id == Id && it.notification.flags and Notification.FLAG_PROMOTED_ONGOING != 0
            }
        }.getOrDefault(false)
        lastPromotionRejected = !promoted
        return promoted
    }

    fun hide(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(Id)
    }
}

internal const val LiveNotificationTestDurationMs = 60_000L

internal fun Notification.Builder.setNotificationChronometer(at: Long): Notification.Builder =
    setWhen(at).setShowWhen(true).setUsesChronometer(true)

internal fun Notification.Builder.setNotificationCountdown(endsAt: Long, remainingMs: Long): Notification.Builder =
    setNotificationChronometer(endsAt)
        .setChronometerCountDown(true)
        .setTimeoutAfter(remainingMs)

// The documented extra also works on Android 16 builds preceding the Builder setter.
internal fun Notification.Builder.requestLiveUpdate(): Notification.Builder =
    addExtras(Bundle().apply { putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true) })
