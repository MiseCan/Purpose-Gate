package com.purposegate

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.provider.Settings
import java.time.Instant
import java.time.YearMonth
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal val SleepGrayMinutes = listOf(0, 5, 10, 15, 30, 60)
internal val SleepLateMinutes = listOf(0, 10, 15, 30, 45, 60)
internal val SleepDurationMinutes = listOf(390, 420, 450, 480, 510)
internal const val DefaultSleepDurationMinutes = 480

internal enum class SleepStrength { REMINDER_ONLY, GRAYSCALE, LOCK_APPS }

internal data class CapsuleWindow(val start: Long, val end: Long)

internal data class CapsuleSession(val start: Long, val end: Long, val endedAt: Long, val result: String)

internal object SleepCapsule {
    private const val Channel = "sleep_capsule"
    private const val NotificationId = 2851
    private const val Tick = "capsule.tick"
    private const val BackupTick = "capsule.backup"
    private const val Skip = "capsule.skip"
    private const val Hour = 3_600_000L
    private const val Minute = 60_000L

    fun prefs(context: Context) = context.getSharedPreferences("sleep_capsule", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean {
        val settings = prefs(context)
        return settings.getBoolean("plan_enabled",
            settings.getBoolean("enabled", false) || PurposeGateStore.bedtimeEnabled(context) ||
                PurposeGateStore.bedtimeCheckEnabled(context))
    }

    fun strength(context: Context): SleepStrength {
        val settings = prefs(context)
        return SleepStrength.entries.firstOrNull { it.name == settings.getString("strength", null) }
            ?: if (settings.getBoolean("enabled", false)) SleepStrength.LOCK_APPS else SleepStrength.REMINDER_ONLY
    }

    fun legacyTarget(context: Context): Int? = runCatching {
        JSONArray(prefs(context).getString("plans", "[]")).optJSONObject(0)
            ?.optInt("start", -1)?.takeIf { it in 0 until MinutesPerDay }
    }.getOrNull()

    fun allowed(context: Context): Set<String> =
        prefs(context).getStringSet("allowed", emptySet()).orEmpty()

    @Synchronized
    fun setAllowed(context: Context, apps: Set<String>): Boolean =
        enabled(context) && strength(context) == SleepStrength.LOCK_APPS &&
            !editsFrozen(context) && prefs(context).edit().putStringSet("allowed", apps).commit()

    fun active(context: Context): CapsuleWindow? {
        val p = prefs(context)
        val end = p.getLong("locked_end", 0)
        return if (end > 0) CapsuleWindow(p.getLong("locked_start", 0), end) else null
    }

    fun history(context: Context): List<CapsuleSession> {
        val rows = JSONArray(prefs(context).getString("history", "[]"))
        return List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            CapsuleSession(row.getLong("start"), row.getLong("end"), row.getLong("endedAt"), row.getString("result"))
        }
    }

    private fun windows(context: Context, now: ZonedDateTime): List<CapsuleWindow> {
        if (!enabled(context) || strength(context) == SleepStrength.REMINDER_ONLY) return emptyList()
        val skipped = prefs(context).getStringSet("skipped", emptySet()).orEmpty()
        val target = PurposeGateStore.bedtimeSchedule(context).reminder
        val duration = PurposeGateStore.sleepDurationMinutes(context).toLong()
        return (-1L..3L).map { offset ->
            val start = now.toLocalDate().plusDays(offset).atTime(target).atZone(now.zone)
            val end = start.toLocalDateTime().plusMinutes(duration).atZone(now.zone)
            CapsuleWindow(start.toInstant().toEpochMilli(), end.toInstant().toEpochMilli())
        }.filter { it.start.toString() !in skipped }
    }

    fun editsFrozen(context: Context): Boolean {
        if (active(context) != null) return true
        val now = ZonedDateTime.now()
        val ms = now.toInstant().toEpochMilli()
        return windows(context, now).any {
            prefs(context).getLong("gray_for", 0L) == it.start && ms < it.end
        }
    }

    fun remainingOverrides(context: Context): Int =
        (3 - prefs(context).getInt("override_" + YearMonth.now(), 0)).coerceAtLeast(0)

    @Synchronized
    fun enable(context: Context, value: Boolean): Boolean {
        if (!value && editsFrozen(context)) return false
        val saved = prefs(context).edit().putBoolean("plan_enabled", value).commit()
        if (saved) {
            if (value && !PurposeGateStore.hasSleepTarget(context)) {
                PurposeGateStore.setSleepPlan(context, targetMinute = PurposeGateStore.sleepTargetMinute(context))
            }
            if (value) PurposeGateStore.restartBedtimeCheck(context)
            BedtimeReminder.reschedule(context)
            refresh(context)
        }
        return saved
    }

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(Channel, "入眠胶囊", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    private fun pending(context: Context, action: String, at: Long = 0L) = PendingIntent.getBroadcast(
        context, 0, Intent(context, SleepCapsuleReceiver::class.java).setAction(action).putExtra("start", at),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    @Synchronized
    fun schedule(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val now = ZonedDateTime.now()
        val ms = now.toInstant().toEpochMilli()
        val grayLead = PurposeGateStore.sleepGrayMinutes(context) * Minute
        val signals = windows(context, now).flatMap {
            listOf(it.start - Hour, it.start - 5 * Minute, it.start - grayLead, it.start, it.end)
        }
        val next = (signals + listOfNotNull(active(context)?.end?.let { if (it <= ms) ms + Minute else it })).filter { it > ms }.minOrNull()
        val tick = pending(context, Tick)
        val backup = pending(context, BackupTick)
        alarms.cancel(tick)
        alarms.cancel(backup)
        if (next == null) return
        if (alarms.canScheduleExactAlarms()) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, tick)
                val scheduled = PendingIntent.getActivity(context, 0, pageIntent(context), PendingIntent.FLAG_IMMUTABLE)
                alarms.setAlarmClock(AlarmManager.AlarmClockInfo(next + 15_000L, scheduled), backup)
                return
            } catch (_: SecurityException) { }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, tick)
    }

    @Synchronized
    fun refresh(context: Context) {
        val now = ZonedDateTime.now()
        val ms = now.toInstant().toEpochMilli()
        val p = prefs(context)
        try {
            active(context)?.let {
                val result = if (p.getBoolean("locked_test", false)) "体验结束" else "准时结束"
                if (ms < it.end || !finish(context, it, result, ms)) return
            }
            val upcoming = windows(context, now).firstOrNull { it.end > ms } ?: return
            val remaining = upcoming.start - ms
            if (remaining <= 0) {
                if (p.getLong("attempted", 0) != upcoming.start) {
                    p.edit().putLong("attempted", upcoming.start).apply()
                    start(context, upcoming, test = false)?.let { post(context, "入眠胶囊未开始", it) }
                }
            } else {
                if (remaining <= PurposeGateStore.sleepGrayMinutes(context) * Minute &&
                    p.getLong("gray_for", 0L) != upcoming.start) {
                    if (CapsuleRoot.ready() && CapsuleRoot.grayscale(upcoming.end)) {
                        p.edit().putLong("gray_for", upcoming.start).apply()
                    } else {
                        CapsuleRoot.restoreGray()
                    }
                }
                val warning = when {
                    remaining <= 5 * Minute -> "countdown"
                    remaining <= Hour -> "reminder"
                    else -> null
                }
                if (warning != null && p.getLong(warning, 0) != upcoming.start) {
                    val time = Instant.ofEpochMilli(upcoming.start).atZone(now.zone).toLocalTime()
                    val title = if (warning == "countdown") "入眠管控即将开始" else "今晚的入眠管控"
                    if (post(context, title, "预计 $time 开始", upcoming.start)) {
                        p.edit().putLong(warning, upcoming.start).apply()
                    }
                }
            }
        } finally {
            schedule(context)
        }
    }

    private fun pageIntent(context: Context) =
        PageActivity.createIntent(context, Page.CAPSULE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun post(context: Context, title: String, detail: String, skip: Long? = null): Boolean {
        createChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false
        val builder = Notification.Builder(context, Channel).setSmallIcon(R.drawable.ic_purposegate)
            .setContentTitle(title).setContentText(detail).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, pageIntent(context), PendingIntent.FLAG_IMMUTABLE))
        if (skip != null) {
            builder.addAction(Notification.Action.Builder(null, "跳过本次", pending(context, Skip, skip)).build())
        }
        return runCatching { manager.notify(NotificationId, builder.build()); true }.getOrDefault(false)
    }

    @Synchronized
    fun skip(context: Context, start: Long) {
        val now = ZonedDateTime.now()
        val ms = now.toInstant().toEpochMilli()
        if (windows(context, now).none { it.start == start && ms in (start - Hour) until start }) return
        val p = prefs(context)
        val skipped = p.getStringSet("skipped", emptySet()).orEmpty()
            .filter { (it.toLongOrNull() ?: 0L) >= ms - 2 * 24 * Hour }.toSet()
        p.edit().putStringSet("skipped", skipped + start.toString()).apply()
        if (p.getLong("gray_for", 0L) == start) CapsuleRoot.restoreGray()
        context.getSystemService(NotificationManager::class.java).cancel(NotificationId)
        schedule(context)
    }

    @Synchronized
    fun startTest(context: Context): String? {
        if (!enabled(context) || strength(context) == SleepStrength.REMINDER_ONLY) return "请先开启屏幕管控"
        val now = System.currentTimeMillis()
        return start(context, CapsuleWindow(now, now + Minute), test = true)
    }

    private fun protected(context: Context): Set<String> = buildSet {
        add(context.packageName)
        val pm = context.packageManager
        listOf(Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:"))
        ).forEach { intent ->
            pm.queryIntentActivities(intent, 0).mapNotNullTo(this) { it.activityInfo?.packageName }
        }
        pm.queryIntentActivities(Intent(AlarmClock.ACTION_SET_ALARM), 0).mapNotNullTo(this) { it.activityInfo?.packageName }
        context.getSystemService(android.app.admin.DevicePolicyManager::class.java).activeAdmins
            .orEmpty().mapTo(this) { it.packageName }
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.substringBefore('/')?.let(::add)
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').mapTo(this) { it.substringBefore('/') }
        addAll(setOf("com.topjohnwu.magisk", "me.weishu.kernelsu", "com.rifsxd.ksunext", "me.bmax.apatch"))
    }

    private fun start(context: Context, window: CapsuleWindow, test: Boolean): String? {
        val p = prefs(context)
        if (active(context) != null) return "已有锁定正在运行"
        if (!BedtimeReminder.canScheduleExactly(context)) return "请先在「权限与配置」允许准时提醒"
        if (!CapsuleRoot.ready()) return "未取得主用户 Root 授权，或系统无法启动恢复保护"

        val lockApps = strength(context) == SleepStrength.LOCK_APPS
        val targets = if (lockApps) {
            val exclusions = allowed(context) + protected(context)
            val pm = context.packageManager
            launcherApplications(context).filter {
                it.packageName !in exclusions &&
                    it.flags and (android.content.pm.ApplicationInfo.FLAG_SYSTEM or android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 &&
                    runCatching { !pm.isPackageSuspended(it.packageName) }.getOrDefault(false)
            }.map { it.packageName }.distinct()
        } else emptyList()
        if (test && lockApps && targets.isEmpty()) return "没有可用于体验的应用，请检查锁定白名单"
        val start = System.currentTimeMillis()
        val activeWindow = if (test) CapsuleWindow(start, start + Minute) else window.copy(start = start)
        if (!p.edit().putLong("locked_start", activeWindow.start)
                .putLong("locked_end", activeWindow.end).putBoolean("locked_test", test).commit()) {
            return "无法保存锁定和恢复时间"
        }
        schedule(context)
        val earlyGray = p.getLong("gray_for", 0)
        val keepEarlyGray = earlyGray == window.start && earlyGray > 0
        val grayApplied = keepEarlyGray ||
            (CapsuleRoot.restoreGray(resumeScreenBreak = false) && CapsuleRoot.grayscale(activeWindow.end))
        if (!grayApplied) {
            finish(context, activeWindow, "切换黑白屏失败", System.currentTimeMillis())
            return "系统未能切换黑白屏，已停止锁定"
        }
        val appsSuspended = targets.isNotEmpty() && CapsuleRoot.suspendApps(targets, activeWindow.end)
        if (!appsSuspended && test && lockApps) {
            finish(context, activeWindow, "体验锁定未完成", System.currentTimeMillis())
            return "系统未暂停任何可用应用，已结束体验"
        }
        if (!appsSuspended) CapsuleRoot.restoreApps()
        p.edit().putBoolean("locked_apps", appsSuspended).apply()
        post(context, "入眠胶囊已开始", if (appsSuspended) "已切为黑白屏，白名单应用仍可使用"
            else "已切为黑白屏，未暂停应用")
        return null
    }

    @Synchronized
    fun endEarly(context: Context): Boolean {
        val current = active(context) ?: return false
        val now = System.currentTimeMillis()
        val p = prefs(context)
        val key = "override_" + YearMonth.now()
        val count = p.getInt(key, 0)
        val testing = p.getBoolean("locked_test", false)
        val regular = !testing && now < current.end
        if (regular && count >= 3) return false
        val result = when {
            testing -> "体验结束"
            regular -> "提前结束"
            else -> "准时结束"
        }
        if (!finish(context, current, result, now)) return false
        if (regular) p.edit().putInt(key, count + 1).apply()
        schedule(context)
        return true
    }

    private fun finish(context: Context, window: CapsuleWindow, result: String, now: Long): Boolean {
        val appsRestored = CapsuleRoot.restoreApps()
        val grayRestored = CapsuleRoot.restoreGray()
        if (!appsRestored || !grayRestored) {
            val alarm = context.getSystemService(AlarmManager::class.java)
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, now + Minute, pending(context, BackupTick))
            post(context, "入眠胶囊正在恢复", "到点恢复尚未完成，正在重试")
            return false
        }
        val saved = JSONArray()
        (listOf(CapsuleSession(window.start, window.end, now, result)) + history(context)).take(120).forEach {
            saved.put(JSONObject().put("start", it.start).put("end", it.end).put("endedAt", it.endedAt).put("result", it.result))
        }
        val recorded = prefs(context).edit().remove("locked_start").remove("locked_end").remove("gray_for")
            .remove("locked_test").remove("locked_apps").putString("history", saved.toString()).commit()
        if (recorded) post(context, "入眠胶囊已结束", result)
        return recorded
    }

    fun receive(context: Context, intent: Intent) {
        when (intent.action) {
            Skip -> skip(context, intent.getLongExtra("start", 0))
            Intent.ACTION_BOOT_COMPLETED -> synchronized(this) {
                active(context)?.let { finish(context, it, "重启后恢复", System.currentTimeMillis()) }
                refresh(context)
            }
            else -> refresh(context)
        }
    }
}

class SleepCapsuleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val completion = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { SleepCapsule.receive(context.applicationContext, intent) }
            finally { completion.finish() }
        }
    }
}