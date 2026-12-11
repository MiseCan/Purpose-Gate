package com.purposegate

import android.app.usage.UsageEvents.Event
import android.content.Context
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

internal data class BedtimeSchedule(
    val reminder: LocalTime = LocalTime.MIDNIGHT,
    val start: LocalTime = LocalTime.of(0, 30),
    val end: LocalTime = LocalTime.of(6, 0),
) {
    fun startDate(endDate: LocalDate): LocalDate = if (start > end) endDate.minusDays(1) else endDate
}

internal fun latestCompletedBedtime(now: ZonedDateTime, end: LocalTime = BedtimeSchedule().end): LocalDate =
    now.toLocalDate().minusDays(if (now.toLocalTime().isBefore(end)) 1 else 0)

internal object BedtimeCheck {
    @Synchronized
    fun settle(context: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        val enabledSince = PurposeGateStore.bedtimeEnabledSince(context) ?: return
        val schedule = PurposeGateStore.bedtimeSchedule(context)
        val date = latestCompletedBedtime(now, schedule.end)
        val start = schedule.startDate(date).atTime(schedule.start).atZone(now.zone)
        val end = date.atTime(schedule.end).atZone(now.zone)
        val startMs = start.toInstant().toEpochMilli()
        val endMs = end.toInstant().toEpochMilli()
        if (enabledSince > startMs || now.isBefore(end) ||
            PurposeGateStore.bedtimeEvaluated(context, date) ||
            date.toString() in PurposeGateStore.bedtimeConfirmations(context)
        ) return

        val events = querySystemUsageEvents(context, startMs, endMs)
            ?: return
        val event = Event()
        val assessment = assessBedtime(startMs, endMs, sequence {
            while (events.getNextEvent(event)) yield(event.timeStamp to event.eventType)
        })
        if (ZoneId.systemDefault() == now.zone) {
            PurposeGateStore.finishBedtimeCheck(context, enabledSince, date, assessment)
        }
    }
}

internal enum class BedtimeCheckResult { IDLE, USED }

internal data class BedtimeUsageSignal(val timestamp: Long, val type: Int) {
    val label: String get() = when (type) {
        Event.SCREEN_INTERACTIVE -> "屏幕亮起"
        Event.KEYGUARD_HIDDEN -> "锁屏解除"
        else -> "检测到用户操作"
    }
}

internal data class BedtimeAssessment(
    val result: BedtimeCheckResult,
    val signals: List<BedtimeUsageSignal> = emptyList()
)

internal fun wasPhoneIdle(start: Long, end: Long, events: Sequence<Pair<Long, Int>>): Boolean =
    assessBedtime(start, end, events).result == BedtimeCheckResult.IDLE

private fun assessBedtime(start: Long, end: Long, events: Sequence<Pair<Long, Int>>): BedtimeAssessment {
    val signals = events.mapNotNull { (time, type) ->
        if (time < start || time >= end) return@mapNotNull null
        when (type) {
            Event.SCREEN_INTERACTIVE, Event.KEYGUARD_HIDDEN, Event.USER_INTERACTION ->
                BedtimeUsageSignal(time, type)
            else -> null
        }
    }.distinct().toList()
    return BedtimeAssessment(
        if (signals.isEmpty()) BedtimeCheckResult.IDLE else BedtimeCheckResult.USED,
        signals
    )
}
