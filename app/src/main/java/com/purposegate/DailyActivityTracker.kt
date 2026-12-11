package com.purposegate

import android.content.Context
import android.os.SystemClock

/** Runs on the accessibility service's main thread. */
internal class DailyActivityTracker(private val context: Context) {
    private val segments = ActivitySegmentTracker(SystemClock.elapsedRealtime()) { record, onlyExisting, done ->
        TimelineHistoryWriter.activity(context, record, onlyExisting, done)
    }

    fun observe(pkg: String?, operable: Boolean, serviceRunning: Boolean = true, screenPaused: Boolean = false): Boolean {
        val settings = PurposeGateStore.dailyActivitySettings(context)
        return segments.observe(pkg, operable, SystemClock.elapsedRealtime(), System.currentTimeMillis(),
            settings, serviceRunning, screenPaused)
    }

    fun finishAfterRest() = segments.finishAfterRest()
}

internal class ActivitySegmentTracker(
    private var lastMark: Long,
    private val saveRecord: (DailyActivityRecord, Boolean, (Boolean) -> Unit) -> Unit
) {
    private class Segment(val pkg: String, val start: Long) {
        var usedMs = 0L
        var endedAt = start
        var savedMs = 0L
        var departedAt: Long? = null
    }

    private var active: Segment? = null
    private val candidates = mutableMapOf<String, Segment>()
    private var foregroundSegment: Segment? = null
    private var counting: Segment? = null

    /** Returns whether a recorded App visit was saved as it stopped counting. */
    fun observe(
        pkg: String?,
        operable: Boolean,
        now: Long,
        wallTime: Long,
        settings: DailyActivitySettings,
        serviceRunning: Boolean = true,
        screenPaused: Boolean = false
    ): Boolean {
        val enabled = serviceRunning && settings.enabled
        val previous = counting
        val previousSavedMs = previous?.savedMs
        if (previous != null && now > lastMark) {
            previous.usedMs += now - lastMark
            previous.endedAt = maxOf(previous.endedAt, wallTime)
        }
        lastMark = now

        if (!enabled) {
            finishAfterRest()
            return previous != null && previous.savedMs != previousSavedMs
        }

        if (previous != null && previous !== active && previous.usedMs >= settings.switchSeconds * 1_000L) {
            active?.let(::save)
            active = previous
            candidates.clear()
            save(previous)
            if (active == null) foregroundSegment = null
        }

        if (screenPaused) {
            counting = null
        } else {
            if (foregroundSegment?.pkg != pkg) foregroundSegment?.departedAt = now
            val graceMs = settings.interruptionSeconds * 1_000L
            fun expired(segment: Segment): Boolean =
                segment.departedAt?.let { now - it >= graceMs } == true

            active?.takeIf(::expired)?.let {
                save(it)
                active = null
            }
            candidates.values.removeAll(::expired)

            val next = pkg?.let { packageName ->
                active?.takeIf { it.pkg == packageName } ?: candidates[packageName]
                    ?: if (operable) Segment(packageName, wallTime).also { candidates[packageName] = it } else null
            }
            next?.departedAt = null
            foregroundSegment = next
            counting = next?.takeIf { operable }
        }
        active?.let {
            if ((it === previous && counting !== it) || it.usedMs - it.savedMs >= 30_000L) save(it)
        }
        return previous != null && counting !== previous && previous.savedMs != previousSavedMs
    }

    fun finishAfterRest() {
        active?.let(::save)
        active = null
        candidates.clear()
        foregroundSegment = null
        counting = null
    }

    private fun save(segment: Segment) {
        if (segment.savedMs == segment.usedMs) return
        val onlyExisting = segment.savedMs > 0L
        val usedMs = segment.usedMs
        segment.savedMs = usedMs
        saveRecord(DailyActivityRecord(
            id = segment.start, at = segment.start, appPackage = segment.pkg,
            usedMs = usedMs, endedAt = segment.endedAt
        ), onlyExisting) { saved ->
            if (!saved && segment.savedMs == usedMs) {
                if (active === segment) active = null
                if (counting === segment) counting = null
                if (foregroundSegment === segment) foregroundSegment = null
            }
        }
    }
}
