package com.purposegate

import android.app.KeyguardManager
import android.app.usage.UsageEvents.Event
import android.content.Context
import android.os.PowerManager
import java.util.concurrent.TimeUnit

internal data class ScreenAppUsage(val packageName: String, val usedMs: Long)
internal data class ScreenUsageBreakdown(val screenMs: Long, val apps: List<ScreenAppUsage>)
internal data class ForegroundUsageSpan(val packageName: String, val start: Long, val end: Long)

internal data class TimelineScreenEvents(
    val rests: List<LongRange> = emptyList(),
    val screen: List<LongRange> = emptyList(),
    val foreground: List<ForegroundUsageSpan> = emptyList(),
    val hasEvents: Boolean = false
) {
    fun breakdown(start: Long, end: Long, usageCutoff: Long): ScreenUsageBreakdown? {
        var screenMs = 0L
        var screenIndex = firstEndingAfter(screen.size, start) { screen[it].last + 1 }
        while (screenIndex < screen.size) {
            val span = screen[screenIndex++]
            if (span.first >= end) break
            screenMs += minOf(span.last + 1, end) - maxOf(span.first, start)
        }
        if (screenMs == 0L) return null
        val totals = mutableMapOf<String, Long>()
        val from = maxOf(start, usageCutoff)
        var index = firstEndingAfter(foreground.size, from) { foreground[it].end }
        while (index < foreground.size) {
            val span = foreground[index++]
            if (span.start >= end) break
            val used = minOf(span.end, end) - maxOf(span.start, from)
            if (used > 0L) totals.merge(span.packageName, used, Long::plus)
        }
        if (totals.isEmpty()) return null
        val top = totals.entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .take(3).map { ScreenAppUsage(it.key, it.value) }
        return ScreenUsageBreakdown(screenMs, top)
    }
}

private inline fun firstEndingAfter(size: Int, time: Long, endsAt: (Int) -> Long): Int {
    var lower = 0
    var upper = size
    while (lower < upper) {
        val middle = (lower + upper) ushr 1
        if (endsAt(middle) <= time) lower = middle + 1 else upper = middle
    }
    return lower
}

internal object ScreenUseHistory {
    fun readTimeline(context: Context, start: Long, end: Long, minimumRestMs: Long): TimelineScreenEvents {
        if (start >= end) return TimelineScreenEvents()
        val zone = java.time.ZoneId.systemDefault()
        val previousMidnight = java.time.Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
            .minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val events = UsageEventSnapshots.read(context, previousMidnight, end) ?: return TimelineScreenEvents()
        val resumed = linkedMapOf<Pair<String, String?>, String>()
        val rests = mutableListOf<LongRange>()
        val screen = mutableListOf<LongRange>()
        val foreground = mutableListOf<ForegroundUsageSpan>()
        var interactive: Boolean? = null
        var locked = false
        var offAt: Long? = null
        var screenStart: Long? = null
        var owner: String? = null
        var ownerStart = start

        fun closeOwner(at: Long) {
            owner?.takeIf { ownerStart < at }?.let { foreground += ForegroundUsageSpan(it, ownerStart, at) }
        }

        for (signal in events) {
            val time = signal.timestamp
            val at = time.coerceAtLeast(start)
            val pkg = signal.pkg
            when (signal.type) {
                Event.ACTIVITY_RESUMED -> if (pkg != null) {
                    val key = pkg to signal.activity
                    resumed.remove(key)
                    resumed[key] = pkg
                    if (interactive == null) interactive = true
                }
                Event.ACTIVITY_PAUSED, Event.ACTIVITY_STOPPED -> resumed.remove(pkg to signal.activity)
                Event.SCREEN_NON_INTERACTIVE -> {
                    interactive = false
                    if (offAt == null) offAt = time
                }
                Event.SCREEN_INTERACTIVE -> {
                    interactive = true
                    offAt?.takeIf { time - it >= minimumRestMs && time > start }?.let {
                        rests += maxOf(it, start) until time
                    }
                    offAt = null
                }
                Event.KEYGUARD_SHOWN -> locked = true
                Event.KEYGUARD_HIDDEN -> {
                    locked = false
                    if (interactive == null) interactive = true
                }
                Event.DEVICE_SHUTDOWN, Event.DEVICE_STARTUP -> {
                    resumed.clear()
                    interactive = null
                    locked = false
                    offAt = null
                }
                else -> continue
            }

            val screenUsable = interactive == true && !locked
            if (screenUsable) {
                if (screenStart == null) screenStart = at
            } else {
                screenStart?.takeIf { it < at }?.let { screen += it until at }
                screenStart = null
            }
            // Multi-window can have multiple resumed activities. Attribute each instant to the latest one.
            val next = if (screenUsable) resumed.values.lastOrNull() else null
            if (next != owner) {
                closeOwner(at)
                owner = next
                ownerStart = at
            }
        }
        closeOwner(end)
        screenStart?.takeIf { it < end }?.let { screen += it until end }
        return TimelineScreenEvents(rests, screen, foreground, events.any { it.timestamp >= start })
    }

    fun historicalActivity(
        context: Context,
        day: java.time.LocalDate,
        events: TimelineScreenEvents,
        stored: List<DailyActivityRecord>,
        settings: DailyActivitySettings
    ): List<DailyActivityRecord>? {
        val packages = events.foreground.mapTo(mutableSetOf()) { it.packageName }
        if (packages.isEmpty()) return null
        // System foreground events do not retain intervals blocked by the app-control overlay.
        if (PurposeGateStore.appUsageHistories(context, packages, day).values.any {
                it.today.prompts > 0 || it.today.timeouts > 0
            }) return null

        val labels = mutableMapOf<String, String>()
        val replay = linkedMapOf<Long, DailyActivityRecord>()
        val tracker = ActivitySegmentTracker(events.foreground.first().start) { row, _, done ->
            val label = row.appPackage?.let { pkg -> labels.getOrPut(pkg) { context.appDisplayName(pkg) } }
            replay[row.id] = row.copy(app = label)
            done(true)
        }
        val rules = settings.copy(enabled = true)
        var previousEnd = events.foreground.first().start
        var screenIndex = 0
        var restIndex = 0
        events.foreground.forEach { span ->
            while (restIndex < events.rests.size && events.rests[restIndex].last < span.start) {
                val rest = events.rests[restIndex++]
                if (rest.last >= previousEnd) tracker.finishAfterRest()
            }
            tracker.observe(span.packageName, true, span.start, span.start, rules)
            while (screenIndex < events.screen.size && events.screen[screenIndex].last < span.end) screenIndex++
            val stillOn = screenIndex < events.screen.size && span.end in events.screen[screenIndex]
            tracker.observe(null, false, span.end, span.end, rules, screenPaused = !stillOn)
            previousEnd = span.end
        }
        tracker.finishAfterRest()
        return stored.filter { it.locationSample || it.location != null || it.usedMs == null } + replay.values
    }

    @Synchronized
    fun repair(context: Context) {
        if (PurposeGateStore.didRepairScreenUseHistory(context) || !ScreenBreak.markerEnabled(context)) return
        val now = System.currentTimeMillis()
        val events = querySystemUsageEvents(context, now - TimeUnit.DAYS.toMillis(7), now) ?: return
        val signal = Event()
        var interactive: Boolean? = null
        var locked: Boolean? = null
        var start: Long? = null
        val confirmed = buildList {
            fun close(at: Long) {
                start?.takeIf { it < at }?.let { add(it until at) }
                start = null
            }
            while (events.getNextEvent(signal)) {
                val at = signal.timeStamp
                when (signal.eventType) {
                    Event.SCREEN_INTERACTIVE -> interactive = true
                    Event.SCREEN_NON_INTERACTIVE -> interactive = false
                    Event.KEYGUARD_SHOWN -> locked = true
                    Event.KEYGUARD_HIDDEN -> {
                        locked = false
                        if (interactive == null) interactive = true
                    }
                    Event.DEVICE_SHUTDOWN, Event.DEVICE_STARTUP -> {
                        if (signal.eventType == Event.DEVICE_SHUTDOWN) close(at) else start = null
                        interactive = null
                        locked = null
                    }
                    else -> continue
                }
                if (interactive == true && locked != true) {
                    if (start == null) start = at
                } else {
                    close(at)
                }
            }
            if (context.getSystemService(PowerManager::class.java).isInteractive &&
                !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) close(now)
        }
        if (confirmed.isEmpty()) return

        val rest = ScreenBreak.restThresholdMs(context)
        val threshold = ScreenBreak.markerThresholdMs(context)
        val groups = buildList<List<LongRange>> {
            var group = mutableListOf<LongRange>()
            confirmed.forEach { span ->
                if (group.isNotEmpty() && span.first - (group.last().last + 1) >= rest) {
                    add(group)
                    group = mutableListOf()
                }
                group.add(span)
            }
            if (group.isNotEmpty()) add(group)
        }
        val stored = PurposeGateStore.screenUseSessions(context)
        val repairable = groups
            .filter { group ->
                group.sumOf { it.last - it.first + 1 } >= threshold ||
                    stored.any { saved -> group.any { it.first < saved.end && it.last >= saved.start } }
            }
            .flatten()
            .map { ScreenUseSession(it.first, it.last + 1, it.last - it.first + 1) }
        PurposeGateStore.finishScreenUseHistoryRepair(context, repairable)
    }
}
