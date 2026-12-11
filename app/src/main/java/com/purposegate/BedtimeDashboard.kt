package com.purposegate

import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.YearMonth

private val BedtimeSignalTime = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

private enum class BedtimeDayStatus { CONFIRMED, UNCONFIRMED, PENDING, FUTURE, NO_RECORD }

@Composable
internal fun BedtimeMonthCard(
    today: LocalDate,
    days: List<Int>,
    pendingToday: Boolean,
    modifier: Modifier = Modifier,
    historyMonth: YearMonth? = null,
    failedDays: Set<Int> = emptySet(),
    viewport: DashboardCardViewport? = null,
    onDateClick: ((LocalDate) -> Unit)? = null
) {
    val month = historyMonth ?: YearMonth.from(today)
    val monthDays = 1..month.lengthOfMonth()
    val leadingSpaces = month.atDay(1).dayOfWeek.value - 1
    val weekCount = (leadingSpaces + monthDays.last + 6) / 7
    val dense = viewport?.let { it.short || it.narrow } == true
    val dayHeight = if (viewport == null || viewport.naturalHeight) {
        if (dense) 20.dp else 32.dp
    } else {
        ((viewport.heightBudget - 104.dp) / weekCount).coerceIn(18.dp, if (dense) 24.dp else 36.dp)
    }
    val showCalendar = viewport == null ||
        (viewport.width / viewport.fontScale >= 136.dp && viewport.heightBudget >= 104.dp + 18.dp * weekCount)
    val colors = MaterialTheme.colorScheme
    fun statusOf(day: Int): BedtimeDayStatus? = when {
        day !in monthDays -> null
        day in days -> BedtimeDayStatus.CONFIRMED
        day in failedDays -> BedtimeDayStatus.UNCONFIRMED
        historyMonth != null -> BedtimeDayStatus.NO_RECORD
        day == today.dayOfMonth && pendingToday -> BedtimeDayStatus.PENDING
        day > today.dayOfMonth -> BedtimeDayStatus.FUTURE
        else -> BedtimeDayStatus.NO_RECORD
    }
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)
    ) {
        Column(Modifier.padding(viewport?.padding ?: 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (dense) 3.dp else 6.dp)) {
            if (historyMonth == null) {
                DashboardCardTitle("睡前月历", dense = dense,
                    leadingContent = { Symbol(Symbols.Schedule, tint = colors.primary, size = if (dense) 18.sp else 24.sp) })
            }
            val monthLabel = if (historyMonth == null) "${month.monthValue} 月" else "${month.year} 年 ${month.monthValue} 月"
            val summary = if (failedDays.isEmpty()) "" else " · 熬夜 ${failedDays.size} 晚"
            Text(
                if (viewport?.short == true) "按时 ${days.size} · 熬夜 ${failedDays.size}"
                else "$monthLabel · 按时睡觉 ${days.size} 晚$summary",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = if (viewport?.short == true) 1 else 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!showCalendar) return@Column
            Row(Modifier.fillMaxWidth()) {
                for (weekday in "一二三四五六日") {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(weekday.toString(), style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant)
                    }
                }
            }
            repeat(weekCount) { week ->
                Row(Modifier.fillMaxWidth()) {
                    repeat(7) { column ->
                        val day = week * 7 + column - leadingSpaces + 1
                        val dayStatus = statusOf(day)
                        if (dayStatus == null) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            val (background, foreground, status) = when (dayStatus) {
                                BedtimeDayStatus.CONFIRMED -> Triple(colors.primary, colors.onPrimary, "按时睡觉")
                                BedtimeDayStatus.PENDING -> Triple(colors.surfaceContainer, colors.onSurfaceVariant, "待判定")
                                BedtimeDayStatus.FUTURE -> Triple(colors.surfaceContainer, colors.onSurfaceVariant, "未来日期")
                                BedtimeDayStatus.UNCONFIRMED -> Triple(colors.errorContainer, colors.onErrorContainer, "熬夜")
                                BedtimeDayStatus.NO_RECORD -> Triple(Color.Transparent, colors.onSurfaceVariant, "无记录")
                            }
                            val joinsStart = dayStatus != BedtimeDayStatus.NO_RECORD && column > 0 && statusOf(day - 1) == dayStatus
                            val joinsEnd = dayStatus != BedtimeDayStatus.NO_RECORD && column < 6 && statusOf(day + 1) == dayStatus
                            val startRadius = if (joinsStart) 0.dp else 6.dp
                            val endRadius = if (joinsEnd) 0.dp else 6.dp
                            val dateClick = if (onDateClick != null &&
                                (dayStatus == BedtimeDayStatus.CONFIRMED || dayStatus == BedtimeDayStatus.UNCONFIRMED)
                            ) {
                                Modifier.clickable(onClickLabel = "查看判断详情") { onDateClick(month.atDay(day)) }
                            } else Modifier
                            Surface(
                                modifier = Modifier.weight(1f)
                                    .padding(start = if (joinsStart) 0.dp else 1.dp, end = if (joinsEnd) 0.dp else 1.dp)
                                    .then(dateClick)
                                    .clearAndSetSemantics {
                                        contentDescription = "${month.monthValue}月${day}日，$status"
                                    },
                                shape = RoundedCornerShape(
                                    topStart = startRadius, bottomStart = startRadius,
                                    topEnd = endRadius, bottomEnd = endRadius
                                ),
                                color = background,
                                contentColor = foreground
                            ) {
                                Box(Modifier.heightIn(min = dayHeight).padding(vertical = if (dense) 1.dp else 4.dp),
                                    contentAlignment = Alignment.Center) {
                                    Text(day.toString(), style = if (dense || dayHeight < 24.dp) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
                                        maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BedtimeHistorySheet(
    today: LocalDate, confirmations: Set<String>, failures: Set<String>, onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val dates = remember(confirmations, failures) {
        (confirmations + failures).mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }
    }
    var selectedDay by rememberSaveable { mutableStateOf<Long?>(null) }
    DashboardHistorySheet(
        today, dates.minOrNull(), onDismiss,
        initialPeriod = DashboardDetailPeriod.MONTH,
        periods = listOf(DashboardDetailPeriod.MONTH, DashboardDetailPeriod.YEAR)
    ) { window, navigate ->
        val visible = dates.filter { it in window }
        val onTime = visible.filter { it.toString() in confirmations }
        val late = visible - onTime.toSet()
        if (window.period == DashboardDetailPeriod.YEAR) {
            item {
                val colors = MaterialTheme.colorScheme
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (visible.isEmpty()) {
                        Text("按时睡觉 0 天 · 熬夜 0 天 · 共 0 天有记录")
                    } else {
                        val buckets = window.buckets()
                        val onTimeCounts = buckets.map { bucket -> onTime.count { it in bucket } }
                        val lateCounts = buckets.map { bucket -> late.count { it in bucket } }
                        HistoryBarChart(buckets.map { it.label }, listOf(
                            HistorySeries("按时睡觉", colors.primary, onTimeCounts.map(Int::toDouble)),
                            HistorySeries("熬夜", colors.error, lateCounts.map(Int::toDouble))
                        ), stacked = true, valueText = { "${it.toInt()} 天" },
                            abovePlot = { index ->
                                val onTimeDays = index?.let(onTimeCounts::get) ?: onTime.size
                                val lateDays = index?.let(lateCounts::get) ?: late.size
                                Column {
                                    index?.let { Text(buckets[it].label, style = MaterialTheme.typography.labelLarge) }
                                    Text("按时睡觉 $onTimeDays 天 · 熬夜 $lateDays 天 · 共 ${onTimeDays + lateDays} 天有记录")
                                }
                            },
                            onLongPressBar = { index -> navigate(DashboardDetailPeriod.MONTH, buckets[index].start) },
                            longPressBarLabel = "查看月历"
                        )
                    }
                }
            }
        } else {
            item {
                BedtimeMonthCard(
                    today, onTime.map { it.dayOfMonth }, pendingToday = false,
                    modifier = Modifier.fillMaxWidth(), historyMonth = YearMonth.from(window.start),
                    failedDays = late.map { it.dayOfMonth }.toSet(),
                    onDateClick = { selectedDay = it.toEpochDay() }
                )
            }
        }
    }
    selectedDay?.let { day ->
        val date = LocalDate.ofEpochDay(day)
        val onTime = date.toString() in confirmations
        val signals = remember(context, date) { PurposeGateStore.bedtimeUsageSignals(context, date) }
        val status = if (onTime) "按时睡觉" else "熬夜"
        PurposeBottomSheet(title = DashboardDetailPeriod.TODAY.title(date), onDismiss = { selectedDay = null }) {
            item {
                Text(status, style = MaterialTheme.typography.titleMedium,
                    color = if (onTime) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
            if (!onTime && signals.isEmpty()) item { Text("这条历史记录未保存判定依据") }
            if (onTime && signals.isEmpty()) item { Text("自动判断依据为确认时段内没有手机操作记录。") }
            items(signals) { signal ->
                val time = Instant.ofEpochMilli(signal.timestamp).atZone(ZoneId.systemDefault()).format(BedtimeSignalTime)
                Text("$time  ${signal.label}", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
