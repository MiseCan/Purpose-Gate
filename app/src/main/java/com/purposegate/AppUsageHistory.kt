package com.purposegate

import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.UUID

internal data class UsageSessionId(val startedAtMs: Long, val id: String) {
    companion object {
        fun now(): UsageSessionId {
            val now = ZonedDateTime.now()
            return UsageSessionId(now.toInstant().toEpochMilli(), UUID.randomUUID().toString())
        }
    }
}

internal data class UsageExtension(val number: Int, val usedMs: Long, val confirmedAtMs: Long)

internal data class AppUsageSession(
    val startedAtMs: Long,
    val normalMs: Long,
    val extendedMs: Long,
    val extensions: List<UsageExtension> = emptyList()
) {
    val totalMs get() = normalMs + extendedMs
}

internal data class UsageAmounts(val usedMs: Long = 0L, val prompts: Int = 0, val timeouts: Int = 0)
internal data class UsageDay(val date: LocalDate, val amounts: UsageAmounts?)

internal data class AppUsageHistory(
    val today: UsageAmounts = UsageAmounts(),
    val previousDays: List<UsageDay> = emptyList(),
    val sessions: List<AppUsageSession> = emptyList()
) {
    fun trend(metric: (UsageAmounts) -> Long): UsageTrend =
        usageTrend(today.let(metric), previousDays.mapNotNull { it.amounts?.let(metric) })
}

internal enum class UsageTrend { UP, DOWN, STEADY, UNKNOWN }

internal fun usageTrend(today: Long, history: List<Long>): UsageTrend {
    if (history.isEmpty()) return UsageTrend.UNKNOWN
    val scaledToday = today * history.size
    val historicalSum = history.sum()
    return when {
        scaledToday > historicalSum -> UsageTrend.UP
        scaledToday < historicalSum -> UsageTrend.DOWN
        else -> UsageTrend.STEADY
    }
}

internal fun Iterable<AppUsageHistory>.combinedUsageTrend(todayMs: Long): UsageTrend {
    val days = flatMap { it.previousDays }.groupBy { it.date }
    return usageTrend(todayMs, days.values.mapNotNull { sameDate ->
        val recorded = sameDate.mapNotNull { it.amounts }
        recorded.takeIf { it.isNotEmpty() }?.sumOf { it.usedMs }
    })
}
