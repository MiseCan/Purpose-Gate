@file:OptIn(ExperimentalMaterial3Api::class)

package com.purposegate

/** 页面枚举、已安装应用清单、权限与偏好访问这些数据层代码。 */

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.app.usage.UsageEvents
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap

// STATS remains an alias for HOME so saved state from older versions opens the dashboard.
internal enum class Page { HOME, APPS, APP_CONTROL, CHECKS, SETTINGS, PRESETS, ABOUT, RULES, RULE_EDITOR, STATS, APPEARANCE, BEDTIME, CAPSULE, CAPSULE_APPS, SCREEN_BREAK, FEATURE_TESTS, REHEARSAL, DAILY_ACTIVITY, ACTIVITY_AUTOMATION, ENTERTAINMENT_APPS, LEDGER, LEDGER_APPS, DASHBOARD_SETTINGS, DASHBOARD_LAYOUT, CLOUD_BACKUP }


/** The dashboard is the sole root. STATS is a legacy alias. */
internal fun Page.parent(): Page? = when (this) {
    Page.HOME, Page.STATS -> null
    Page.SETTINGS -> Page.HOME
    Page.DASHBOARD_SETTINGS, Page.CLOUD_BACKUP -> Page.SETTINGS
    Page.DASHBOARD_LAYOUT -> Page.DASHBOARD_SETTINGS
    Page.ABOUT, Page.APP_CONTROL, Page.APPEARANCE, Page.CHECKS, Page.BEDTIME, Page.CAPSULE, Page.SCREEN_BREAK, Page.FEATURE_TESTS, Page.DAILY_ACTIVITY -> Page.SETTINGS
    Page.CAPSULE_APPS -> Page.CAPSULE
    Page.APPS, Page.RULES, Page.PRESETS -> Page.APP_CONTROL
    Page.RULE_EDITOR -> Page.RULES
    Page.REHEARSAL -> Page.FEATURE_TESTS
    Page.ACTIVITY_AUTOMATION -> Page.DAILY_ACTIVITY
    Page.ENTERTAINMENT_APPS -> Page.ACTIVITY_AUTOMATION
    Page.LEDGER -> Page.SETTINGS
    Page.LEDGER_APPS -> Page.LEDGER
}


internal enum class AppFilter(val label: String) {
    ALL("全部"),
    SYSTEM("系统"),
    USER("用户"),
    SELECTED("已选中")
}


internal data class InstalledApp(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val lastUsed: Long
)


internal val sectionSpacing = 12.dp

internal val contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 32.dp)


internal fun launcherApplications(context: Context): List<ApplicationInfo> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val results = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.queryIntentActivities(intent, 0)
    }
    return results.map { it.activityInfo.applicationInfo }
}


internal object AppPickerCache {
    enum class ListType { LAUNCHER, WHITELIST, PLATFORM, ACCOUNT }

    private const val FreshForMs = 5 * 60_000L
    private data class IconKey(val packageName: String, val pixels: Int, val density: Int, val uiMode: Int)
    private val icons = object : LruCache<IconKey, ImageBitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: IconKey, value: ImageBitmap): Int = value.width * value.height * 4
    }

    fun register(context: Context) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                synchronized(this@AppPickerCache) { cache = emptyMap() }
                val pkg = intent.data?.schemeSpecificPart
                icons.snapshot().keys.filter { it.packageName == pkg }.forEach(icons::remove)
            }
        }, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    fun icon(context: Context, packageName: String, pixels: Int): ImageBitmap? {
        val config = context.resources.configuration
        val key = IconKey(packageName, pixels, config.densityDpi, config.uiMode)
        return icons.get(key) ?: runCatching {
            context.packageManager.getApplicationIcon(packageName).toBitmap(pixels, pixels).asImageBitmap()
        }.getOrNull()?.also { icons.put(key, it) }
    }
    private data class Snapshot(val apps: List<InstalledApp>, val at: Long, val locales: String)
    @Volatile private var cache = emptyMap<ListType, Snapshot>()

    fun cached(context: Context, type: ListType): List<InstalledApp>? =
        cache[type]?.takeIf {
            SystemClock.elapsedRealtime() - it.at < FreshForMs &&
                it.locales == context.resources.configuration.locales.toLanguageTags()
        }?.apps

    @Synchronized
    fun load(context: Context, type: ListType): List<InstalledApp> {
        cached(context, type)?.let { return it }
        val locales = context.resources.configuration.locales.toLanguageTags()
        val apps = loadInstalledApps(
            context,
            includeNonLauncher = type == ListType.PLATFORM || type == ListType.ACCOUNT,
            includeSystem = type == ListType.LAUNCHER
        ) { app, label -> type != ListType.ACCOUNT || isLedgerAccountApp(app, label) }
        cache = cache + (type to Snapshot(apps, SystemClock.elapsedRealtime(), locales))
        return apps
    }
}

internal fun loadInstalledApps(
    context: Context,
    includeNonLauncher: Boolean = false,
    includeSystem: Boolean = true,
    accept: (String, String) -> Boolean = { _, _ -> true }
): List<InstalledApp> {
    val packageManager = context.packageManager
    val lastUsedTimes = recentUsageTimes(context)
    val applications = if (!includeNonLauncher) {
        launcherApplications(context)
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        packageManager.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        packageManager.getInstalledApplications(0)
    }
    return applications.asSequence()
        .filter { it.packageName != context.packageName }
        .distinctBy { it.packageName }
        .mapNotNull {
            val isSystem = it.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            if (!includeSystem && isSystem) return@mapNotNull null
            val label = it.loadLabel(packageManager).toString()
            if (!accept(it.packageName, label)) return@mapNotNull null
            InstalledApp(
                packageName = it.packageName,
                label = label,
                isSystem = isSystem,
                lastUsed = lastUsedTimes[it.packageName] ?: 0L
            )
        }
        .sortedWith(compareByDescending<InstalledApp> { it.lastUsed }.thenBy { it.label.lowercase() })
        .toList()
}


@Composable
internal fun rememberAppIcon(packageName: String?, size: Dp): ImageBitmap? {
    val context = LocalContext.current
    val pixels = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(1) }
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val icon by produceState<ImageBitmap?>(null, context, packageName, pixels, config.uiMode) {
        value = null
        if (packageName != null) value = withContext(Dispatchers.IO) { AppPickerCache.icon(context, packageName, pixels) }
    }
    return icon
}

@Composable
internal fun InstalledAppIcon(app: InstalledApp, size: Dp) {
    val icon = rememberAppIcon(app.packageName, size)
    val modifier = androidx.compose.ui.Modifier.size(size)
    if (icon != null) androidx.compose.foundation.Image(icon, null, modifier)
    else androidx.compose.foundation.layout.Box(modifier, contentAlignment = androidx.compose.ui.Alignment.Center) {
        Symbol(Symbols.Apps)
    }
}


internal fun recentUsageTimes(context: Context): Map<String, Long> {
    val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
        ?: return emptyMap()
    val end = System.currentTimeMillis()
    val start = end - 30L * 24L * 60L * 60L * 1000L
    return runCatching {
        buildMap {
            manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end).forEach { stats ->
                val previous = get(stats.packageName) ?: 0L
                if (stats.lastTimeUsed > previous) put(stats.packageName, stats.lastTimeUsed)
            }
        }
    }.getOrDefault(emptyMap())
}


/** Reads system foreground events and counts only the portion after local midnight. */
internal fun todaySystemUsage(context: Context, now: Long): Map<String, Long>? =
    systemForegroundUsage(context, now)

private fun systemForegroundUsage(context: Context, now: Long, startAt: Long? = null): Map<String, Long>? {
    val zone = java.time.ZoneId.systemDefault()
    val day = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
    val previousMidnight = day.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val events = UsageEventSnapshots.read(context, previousMidnight, now) ?: return null
    val started = mutableMapOf<String, Long>()
    val active = mutableMapOf<String, MutableSet<String?>>()
    val totals = mutableMapOf<String, Long>()
    fun finish(pkg: String, at: Long) {
        val start = started.remove(pkg) ?: return
        totals[pkg] = totals.getOrDefault(pkg, 0L) + (at - maxOf(start, midnight, startAt ?: midnight)).coerceAtLeast(0L)
    }
    for (event in events) {
        val pkg = event.pkg
        when (event.type) {
            UsageEvents.Event.ACTIVITY_RESUMED -> if (pkg != null) {
                active.getOrPut(pkg) { mutableSetOf() }.add(event.activity)
                started.putIfAbsent(pkg, event.timestamp)
            }
            UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> if (pkg != null) {
                val activities = active[pkg]
                if (activities != null && activities.remove(event.activity) && activities.isEmpty()) {
                    active.remove(pkg)
                    finish(pkg, event.timestamp)
                }
            }
            UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP -> {
                started.keys.toList().forEach { finish(it, event.timestamp) }
                active.clear()
            }
        }
    }
    started.keys.toList().forEach { finish(it, now) }
    return totals
}

internal data class DashboardUsage(
    val today: Map<String, Long>? = null,
    val previousDays: Map<java.time.LocalDate, Map<String, Long>> = emptyMap()
)

internal fun dashboardSystemUsage(context: Context, now: Long): DashboardUsage {
    val zone = java.time.ZoneId.systemDefault()
    val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val cleanup = PurposeBackupData.systemUsageCleanup(context)
    val todayByApp = systemForegroundUsage(context, now, cleanup[today]) ?: return DashboardUsage()
    val previous = WeeklyUsageCache.read(context, today, zone, cleanup) ?: emptyMap()
    return DashboardUsage(todayByApp, previous)
}

private object WeeklyUsageCache {
    private data class Snapshot(
        val today: java.time.LocalDate,
        val zone: java.time.ZoneId,
        val cleanup: Map<java.time.LocalDate, Long>,
        val savedAt: Long,
        val days: Map<java.time.LocalDate, Map<String, Long>>
    )
    private var snapshot: Snapshot? = null

    @Synchronized
    fun read(
        context: Context, today: java.time.LocalDate, zone: java.time.ZoneId,
        cleanup: Map<java.time.LocalDate, Long>
    ): Map<java.time.LocalDate, Map<String, Long>>? {
        val now = SystemClock.elapsedRealtime()
        snapshot?.takeIf { it.today == today && it.zone == zone && it.cleanup == cleanup &&
            now - it.savedAt < 5 * 60_000L }?.let { return it.days }
        val days = load(context, today, zone, cleanup) ?: return null
        snapshot = Snapshot(today, zone, cleanup, now, days)
        return days
    }

    private fun load(
        context: Context, today: java.time.LocalDate, zone: java.time.ZoneId,
        cleanup: Map<java.time.LocalDate, Long>
    ): Map<java.time.LocalDate, Map<String, Long>>? {
        val firstDay = today.minusDays(7)
        val stats = try {
            context.getSystemService(UsageStatsManager::class.java)?.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                firstDay.atStartOfDay(zone).toInstant().toEpochMilli(),
                today.atStartOfDay(zone).toInstant().toEpochMilli()
            ).orEmpty()
        } catch (_: SecurityException) {
            return null
        }
        val days = mutableMapOf<java.time.LocalDate, MutableMap<String, Long>>()
        for (entry in stats) {
            val date = java.time.Instant.ofEpochMilli(entry.firstTimeStamp).atZone(zone).toLocalDate()
            if (date < firstDay || date >= today || date in cleanup) continue
            val apps = days.getOrPut(date) { mutableMapOf() }
            apps.merge(entry.packageName, entry.totalTimeInForeground, Long::plus)
        }
        cleanup.forEach { (day, start) ->
            if (day < firstDay || day >= today) return@forEach
            val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            if (start < end) systemForegroundUsage(context, end - 1, start)?.let { days[day] = it.toMutableMap() }
        }
        return days
    }
}

internal fun foregroundAppAt(context: Context, at: Long): String? =
    foregroundApps(context, at).firstOrNull()

internal fun foregroundApps(context: Context, at: Long, since: Long? = null): List<String> {
    val zone = java.time.ZoneId.systemDefault()
    val start = java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        .minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val events = UsageEventSnapshots.read(context, start, at + 1) ?: return emptyList()
    // Most lookups only need the last 30 seconds and the state at its beginning.
    // Walk backwards to the most recent screen-off/lock boundary, which clears that state.
    val lastBoundary = events.indexOfLast { event ->
        (since == null || event.timestamp < since) && when (event.type) {
            UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.KEYGUARD_SHOWN,
            UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP -> true
            else -> false
        }
    }
    val resumed = linkedMapOf<Pair<String, String?>, String>()
    val recent = linkedSetOf<String>()
    var crossedStart = false
    for (index in lastBoundary + 1 until events.size) {
        val event = events[index]
        if (since != null && !crossedStart && event.timestamp >= since) {
            recent.addAll(resumed.values)
            crossedStart = true
        }
        val pkg = event.pkg
        when (event.type) {
            UsageEvents.Event.ACTIVITY_RESUMED -> if (pkg != null) {
                val key = pkg to event.activity
                resumed.remove(key)
                resumed[key] = pkg
                if (since != null && event.timestamp >= since) {
                    recent.remove(pkg)
                    recent.add(pkg)
                }
            }
            UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> resumed.remove(pkg to event.activity)
            UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.KEYGUARD_SHOWN,
            UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP -> resumed.clear()
        }
    }
    if (since == null) return listOfNotNull(resumed.values.lastOrNull())
    if (!crossedStart) recent.addAll(resumed.values)
    return recent.toList().asReversed()
}

internal data class SystemUsageEvent(val type: Int, val timestamp: Long, val pkg: String?, val activity: String?)

/** Share the settled part of the system event window. Re-read the newest seconds for late events. */
internal object UsageEventSnapshots {
    private const val UnsettledTailMs = 5_000L
    private data class Window(val through: Long, val events: List<SystemUsageEvent>)
    private val windows = android.util.LruCache<Long, Window>(3)

    @Synchronized
    fun read(context: Context, start: Long, end: Long): List<SystemUsageEvent>? {
        if (end <= start || !hasUsageStatsAccess(context)) return null
        val previous = windows.get(start)
        if (previous != null && previous.through >= end) {
            val index = previous.events.binarySearchBy(end, selector = SystemUsageEvent::timestamp)
            var stop = if (index < 0) -index - 1 else index
            while (stop > 0 && previous.events[stop - 1].timestamp == end) stop--
            return previous.events.subList(0, stop)
        }
        val from = previous?.through ?: start
        val events = querySystemUsageEvents(context, from, end) ?: return null
        val stableThrough = minOf(end, System.currentTimeMillis() - UnsettledTailMs).coerceAtLeast(from)
        val stable = mutableListOf<SystemUsageEvent>()
        val tail = mutableListOf<SystemUsageEvent>()
        val event = UsageEvents.Event()
        while (events.getNextEvent(event)) {
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED, UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED,
                UsageEvents.Event.SCREEN_INTERACTIVE, UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                UsageEvents.Event.KEYGUARD_SHOWN, UsageEvents.Event.KEYGUARD_HIDDEN,
                UsageEvents.Event.DEVICE_SHUTDOWN, UsageEvents.Event.DEVICE_STARTUP -> {
                    val target = if (event.timeStamp < stableThrough) stable else tail
                    target += SystemUsageEvent(event.eventType, event.timeStamp, event.packageName, event.className)
                }
            }
        }
        val old = previous?.events.orEmpty()
        val settled = if (stable.isEmpty()) old else old + stable
        if (stableThrough > from || previous == null) windows.put(start, Window(stableThrough, settled))
        return if (tail.isEmpty()) settled else settled + tail
    }
}

internal fun querySystemUsageEvents(context: Context, start: Long, end: Long): UsageEvents? {
    if (!hasUsageStatsAccess(context)) return null
    return try {
        context.getSystemService(UsageStatsManager::class.java)?.queryEvents(start, end)
    } catch (_: SecurityException) {
        null
    }
}

internal fun hasUsageStatsAccess(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    val mode = appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    return mode == AppOpsManager.MODE_ALLOWED
}

internal fun Context.appDisplayName(pkg: String): String = runCatching {
    packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

internal fun formatUsageDuration(usedMs: Long, showBothUnits: Boolean = false): String {
    val minutes = usedMs / 60_000L
    return when {
        showBothUnits -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
        usedMs in 1L until 60_000L -> "不足 1 分钟"
        minutes < 60 -> "$minutes 分钟"
        minutes % 60L == 0L -> "${minutes / 60} 小时"
        else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
    }
}

internal fun Context.openNotificationSettings() {
    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
}






internal fun Set<String>.setMembership(value: String, present: Boolean): Set<String> =
    if (present) this + value else this - value


internal fun isAccessibilityServiceEnabled(context: Context): Boolean {
    val expected = ComponentName(context, PurposeAccessibilityService::class.java).flattenToString()
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    )
    return enabled?.split(':')?.any { it.equals(expected, true) } == true
}
