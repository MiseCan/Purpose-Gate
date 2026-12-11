@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.purposegate

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.style.TextOverflow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun AppUsageHistory.visibleSessions() = sessions
    .filter { it.totalMs > 120_000L }
    .sortedByDescending { it.totalMs }

@Composable
internal fun AppUsageCard(
    app: InstalledApp,
    history: AppUsageHistory,
    todayUsedMs: Long?,
    previousUsageMs: List<Long>,
    onShowHistory: () -> Unit,
    onShowSessions: () -> Unit,
    selected: Boolean,
    viewport: DashboardCardViewport
) {
    val colors = MaterialTheme.colorScheme
    val sessions = history.visibleSessions()
    val dense = viewport.short || viewport.narrow
    val showTrends = !dense && viewport.heightBudget >= 176.dp
    val sessionLimit = viewport.visibleRows(
        header = if (showTrends) 246.dp else 174.dp, row = 52.dp,
        limit = if (viewport.naturalHeight) { if (dense) 0 else 3 } else 8
    )
    Card(
        onClick = onShowHistory,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = appUsageSelectionColor(selected))
    ) {
        Column(Modifier.fillMaxWidth().padding(viewport.padding), verticalArrangement = Arrangement.spacedBy(viewport.spacing)) {
            DashboardCardTitle(
                app.label,
                dense = dense,
                leadingContent = { InstalledAppIcon(app, if (viewport.short) 20.dp else if (dense) 24.dp else 36.dp) },
                trailingContent = {
                    if (!viewport.short) Symbol(Symbols.ChevronRight, contentDescription = "查看近 7 天明细")
                }
            )
            if (showTrends) {
                AppUsageMetrics(history, todayUsedMs, previousUsageMs)
            } else {
                Text(todayUsedMs?.let(::usageDuration) ?: "—", style = if (viewport.short)
                    MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium, maxLines = 1)
                if (!viewport.short) {
                    Text("打开 ${history.today.prompts} 次 · 超时 ${history.today.timeouts} 次",
                        style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (sessionLimit > 0) {
                HorizontalDivider()
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DashboardCardTitle("今日会话", dense = dense,
                        leadingContent = { Symbol(Symbols.Schedule, tint = colors.primary, size = if (dense) 18.sp else 24.sp) })
                    if (sessions.isEmpty()) {
                        Text("今天暂无超过 2 分钟的会话", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    } else {
                        if (showTrends) UsageSessionLegend()
                        val maximum = sessions.maxOf { it.totalMs }
                        sessions.take(sessionLimit).forEach { UsageSessionBar(it, maximum, showTotal = dense) }
                        if (sessions.size > sessionLimit) {
                            TextButton(onClick = onShowSessions, modifier = Modifier.align(Alignment.End)) {
                                Text("查看全部 ${sessions.size} 次")
                            }
                        }
                    }
                }
            } else if (sessions.isNotEmpty() && viewport.heightBudget >= 170.dp) {
                TextButton(onClick = onShowSessions) { Text("今日会话 ${sessions.size}") }
            }
        }
    }
}

@Composable
private fun AppUsageMetrics(history: AppUsageHistory, todayUsedMs: Long?, previousUsageMs: List<Long>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        UsageMetric(
            "今日使用时长", todayUsedMs?.let(::usageDuration) ?: "—",
            todayUsedMs?.let { usageTrend(it, previousUsageMs) } ?: UsageTrend.UNKNOWN
        )
        UsageMetric("今日使用次数", "${history.today.prompts} 次", history.trend { it.prompts.toLong() })
        UsageMetric("今日超时次数", "${history.today.timeouts} 次", history.trend { it.timeouts.toLong() })
    }
}

@Composable
private fun UsageMetric(label: String, value: String, trend: UsageTrend) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelLarge)
        UsageTrendLabel(trend)
    }
}

@Composable
private fun UsageTrendLabel(trend: UsageTrend) {
    val textStyle = MaterialTheme.typography.bodyMedium
    val colors = MaterialTheme.colorScheme
    val (label, background, foreground) = when (trend) {
        UsageTrend.UP -> Triple("上升", colors.tertiaryContainer, colors.onTertiaryContainer)
        UsageTrend.DOWN -> Triple("下降", colors.primaryContainer, colors.onPrimaryContainer)
        UsageTrend.STEADY -> Triple("持平", colors.surfaceContainerHighest, colors.onSurfaceVariant)
        UsageTrend.UNKNOWN -> return
    }
    Row(
        modifier = Modifier.background(background, RoundedCornerShape(50))
            .clearAndSetSemantics { contentDescription = "和过去七天日均相比：$label" }
            .padding(horizontal = 5.dp, vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when (trend) {
            UsageTrend.UP -> Symbol(Symbols.KeyboardArrowUp, tint = foreground, size = textStyle.fontSize)
            UsageTrend.DOWN -> Symbol(Symbols.KeyboardArrowDown, tint = foreground, size = textStyle.fontSize)
            UsageTrend.STEADY -> Text("—", color = foreground, style = textStyle)
            UsageTrend.UNKNOWN -> Unit
        }
        Text(label, color = foreground, style = textStyle)
    }
}

private enum class ChartMetric(val label: String) {
    DURATION("时长"),
    PROMPTS("使用次数"),
    TIMEOUTS("超时次数");

    fun valueText(value: Long): String = if (this == DURATION) usageDuration(value) else "$value 次"
}

@Composable
internal fun AppUsageDetailsSheet(
    app: InstalledApp,
    history: AppUsageHistory,
    systemUsage: DashboardUsage,
    today: LocalDate,
    showSessions: Boolean,
    onShowSessions: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var metric by rememberSaveable(app.packageName) { mutableStateOf(ChartMetric.DURATION) }
    var selectedDay by rememberSaveable(app.packageName) { mutableStateOf<Long?>(null) }
    var expandedSession by rememberSaveable(app.packageName) { mutableStateOf<Long?>(null) }
    val todayUsedMs = systemUsage.today?.getOrDefault(app.packageName, 0L)
    val previousUsageMs = systemUsage.previousDays.values.map { it[app.packageName] ?: 0L }
    val sessions = history.visibleSessions()
    PurposeSheetWindow(onDismiss, animateHeight = false) { modifier, close ->
        val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
        var firstContentY by remember { mutableStateOf<(() -> Int?)?>(null) }
        Box(modifier.fillMaxWidth().nestedScroll(scroll.nestedScrollConnection)) {
            AnimatedSheetContent(showSessions, "app usage section") { sessionsPage ->
                Column {
                    val listState = rememberLazyListState()
                    val contentPosition = remember(listState) { { sheetListContentTop(listState) } }
                    if (sessionsPage == showSessions) SideEffect { firstContentY = contentPosition }
                    SheetList(
                        Modifier.weight(1f, fill = false), topPadding = sheetTitleHeight(scroll) + 8.dp,
                        extraBottomPadding = sheetTitleCollapseDistance(scroll), state = listState
                    ) {
                        item(key = "usage-view") {
                            ConnectedChoiceButtons(listOf("近七天", "今日会话"), if (showSessions) 1 else 0,
                                onSelect = { onShowSessions(it == 1) })
                        }
                        if (sessionsPage) {
                            if (sessions.isEmpty()) {
                                item(key = "empty-sessions") { Text("今天暂无超过 2 分钟的会话") }
                            } else {
                                item(key = "session-legend") { UsageSessionLegend() }
                                val maximum = sessions.maxOf { it.totalMs }
                                itemsIndexed(sessions, key = { _, session -> session.startedAtMs }) { _, session ->
                                    val selected = expandedSession == session.startedAtMs
                                    UsageSessionBar(session, maximum, showTotal = true, selected = selected, onBarClick = {
                                        expandedSession = session.startedAtMs.takeUnless { selected }
                                    })
                                }
                            }
                        } else {
                            item(key = "metrics") {
                                AppUsageMetrics(history, todayUsedMs, previousUsageMs)
                            }
                            item(key = "metric-picker") {
                                ConnectedChoiceButtons(ChartMetric.entries.map { it.label }, metric.ordinal,
                                    onSelect = { metric = ChartMetric.entries[it] })
                            }
                            item(key = "weekly-chart") {
                                AnimatedSheetContent(metric, "weekly app usage metric") { shownMetric ->
                                    val localDays = history.previousDays.associate { it.date to it.amounts }
                                    val dates = (6L downTo 0L).map(today::minusDays)
                                    val values = dates.map { date ->
                                        when (shownMetric) {
                                            ChartMetric.DURATION -> if (date == today) todayUsedMs
                                                else systemUsage.previousDays[date]?.getOrDefault(app.packageName, 0L)
                                            ChartMetric.PROMPTS -> (if (date == today) history.today else localDays[date])?.prompts?.toLong()
                                            ChartMetric.TIMEOUTS -> (if (date == today) history.today else localDays[date])?.timeouts?.toLong()
                                        }
                                    }
                                    val selection = dates.firstOrNull { it.toEpochDay() == selectedDay }
                                    WeeklyUsageChart(dates, values, selection, shownMetric) { selectedDay = it?.toEpochDay() }
                                }
                            }
                        }
                    }
                    if (sessionsPage && sessions.isNotEmpty()) {
                        val selection = sessions.firstOrNull { it.startedAtMs == expandedSession }
                        ChartSelectionDetail(selection?.let(::sessionChartDetail), hint = "点选会话柱查看用时和延长记录",
                            modifier = Modifier.padding(horizontal = 24.dp))
                    }
                    ExpressiveTonalButton(close,
                        Modifier.fillMaxWidth().padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 24.dp)) {
                        Text("关闭")
                    }
                }
            }
            PurposeSheetTopBar(app.label, scroll, leadingContent = { InstalledAppIcon(app, 40.dp) },
                contentTop = { firstContentY?.invoke() })
        }
    }
}

private fun sessionChartDetail(session: AppUsageSession): String = buildString {
    val start = Instant.ofEpochMilli(session.startedAtMs).atZone(ZoneId.systemDefault()).format(sessionTimeFormat)
    append("$start  会话用时 ${usageDuration(session.totalMs)}")
    append("\n普通使用 ${usageDuration(session.normalMs)}")
    append("\n延长使用 ${usageDuration(session.extendedMs)}")
    session.extensions.forEach { extension ->
        val seconds = extension.usedMs / 1_000
        val elapsed = "%d:%02d".format(seconds / 60, seconds % 60)
        val time = Instant.ofEpochMilli(extension.confirmedAtMs).atZone(ZoneId.systemDefault())
            .format(extensionTimeFormat)
        append("\n第 ${extension.number} 次延长  $time  已用 $elapsed")
    }
}

@Composable
private fun WeeklyUsageChart(
    dates: List<LocalDate>,
    values: List<Long?>,
    selected: LocalDate?,
    metric: ChartMetric,
    onSelect: (LocalDate?) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val maximum = values.filterNotNull().maxOrNull()?.coerceAtLeast(1L) ?: 1L
    val plotHeight = 64.dp
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            dates.forEachIndexed { index, date ->
                val value = values[index]
                val isSelected = date == selected
                val dateLabel = "${date.monthValue}/${date.dayOfMonth}"
                val valueLabel = value?.let(metric::valueText) ?: "无数据"
                val tint = if (index == dates.lastIndex) colors.primary else colors.secondary
                val description = "$dateLabel\n${metric.label} $valueLabel"
                val interactions = remember(date) { MutableInteractionSource() }
                Column(
                    Modifier.weight(1f)
                        .zIndex(if (isSelected) 1f else 0f)
                        .selectable(isSelected, interactions, indication = null, role = Role.RadioButton,
                            onClick = { onSelect(date.takeUnless { isSelected }) })
                        .semantics { contentDescription = description }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        Modifier.height(plotHeight).fillMaxWidth(),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        if (value != null && value > 0L) {
                            Box(Modifier.fillMaxWidth(.62f).height(plotHeight * (value.toDouble() / maximum).toFloat())
                                .chartPointHighlight(isSelected, TransformOrigin(0.5f, 1f))
                                .background(tint, HistoryBarShape)
                                .chartBarIndication(interactions))
                        } else if (value == 0L) {
                            Text("0", modifier = Modifier.chartPointHighlight(isSelected, TransformOrigin(0.5f, 1f)),
                                color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                        } else {
                            Box(Modifier.fillMaxWidth(.62f).height(2.dp)
                                .chartPointHighlight(isSelected, TransformOrigin(0.5f, 1f))
                                .background(if (isSelected) colors.secondary else Color.Transparent, HistoryBarShape)
                                .chartBarIndication(interactions))
                        }
                    }
                    Text(dateLabel, maxLines = 1, style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) colors.onPrimaryContainer else colors.onSurface)
                }
            }
        }
        val selectedIndex = dates.indexOf(selected)
        val detail = if (selectedIndex < 0) null else {
            val date = dates[selectedIndex]
            val value = values[selectedIndex]?.let(metric::valueText) ?: "无数据"
            "${date.monthValue}月${date.dayOfMonth}日\n${metric.label} $value"
        }
        ChartSelectionDetail(detail, hint = "点选日期柱查看明细")
    }
}

@Composable
internal fun UsageSessionLegend() {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        LegendEntry("普通使用", extended = false)
        LegendEntry("延长使用", extended = true)
    }
}

@Composable
private fun LegendEntry(label: String, extended: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        SessionSegment(Modifier.size(width = 16.dp, height = 9.dp), extended)
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun SessionSegment(
    modifier: Modifier,
    extended: Boolean,
    selected: Boolean = false,
    interactions: MutableInteractionSource? = null
) {
    val colors = MaterialTheme.colorScheme
    val segment = modifier.clip(HistoryBarShape).chartBarIndication(interactions)
    if (!extended) {
        Box(segment.background(colors.primary))
        return
    }

    StripedChartFill(segment,
        background = if (selected) colors.primaryContainer else colors.surfaceContainerHighest,
        stripeColor = if (selected) colors.primary else colors.outline
    )
}

@Composable
internal fun StripedChartFill(
    modifier: Modifier,
    background: androidx.compose.ui.graphics.Color,
    stripeColor: androidx.compose.ui.graphics.Color
) {
    Canvas(modifier.background(background)) {
        drawChartStripes(stripeColor)
    }
}

internal fun DrawScope.drawChartStripes(color: Color) {
    val spacing = 5.dp.toPx()
    var x = -size.height
    while (x < size.width) {
        drawLine(
            color = color,
            start = Offset(x, size.height),
            end = Offset(x + size.height, 0f),
            strokeWidth = 1.dp.toPx()
        )
        x += spacing
    }
}

private val sessionTimeFormat = DateTimeFormatter.ofPattern("M/d HH:mm")
private val extensionTimeFormat = DateTimeFormatter.ofPattern("HH:mm:ss")

@Composable
internal fun UsageSessionBar(
    session: AppUsageSession,
    maximum: Long,
    showTotal: Boolean = false,
    onBarClick: (() -> Unit)? = null,
    selected: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val label = Instant.ofEpochMilli(session.startedAtMs).atZone(ZoneId.systemDefault()).format(sessionTimeFormat)
    val normal = usageDuration(session.normalMs)
    val extra = usageDuration(session.extendedMs)
    Column(
        Modifier.fillMaxWidth().zIndex(if (selected) 1f else 0f)
            .semantics { contentDescription = "$label，普通使用 $normal，延长使用 $extra" },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp))
            Text(if (showTotal) usageDuration(session.totalMs) else if (session.extendedMs > 0) "$normal + $extra" else normal,
                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        val fraction = (session.totalMs.toDouble() / maximum.coerceAtLeast(1L)).toFloat().coerceIn(0f, 1f)
        val interactions = if (onBarClick == null) null else remember { MutableInteractionSource() }
        val interaction = if (onBarClick == null) Modifier else Modifier.selectable(
            selected, interactions, indication = null, role = Role.RadioButton, onClick = onBarClick
        )
        BoxWithConstraints(
            Modifier.fillMaxWidth(fraction).height(if (showTotal) 28.dp else 10.dp).then(interaction)
                .chartPointHighlight(selected, TransformOrigin(0f, 0.5f), maxScaleX = 1f / fraction),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(Modifier.fillMaxWidth().height(10.dp)) {
                if (session.normalMs > 0) {
                    SessionSegment(Modifier.weight(session.normalMs.toFloat()).fillMaxHeight(),
                        extended = false, interactions = interactions)
                }
                if (session.extendedMs > 0) {
                    SessionSegment(Modifier.weight(session.extendedMs.toFloat()).fillMaxHeight(),
                        extended = true, selected = selected, interactions = interactions)
                }
            }
            if (showTotal) {
                val maximumOffset = (maxWidth - 1.dp).coerceAtLeast(0.dp)
                session.extensions.forEach { extension ->
                    val position = (extension.usedMs.toDouble() / session.totalMs.coerceAtLeast(1L))
                        .toFloat().coerceIn(0f, 1f)
                    Box(Modifier.offset(x = maximumOffset * position).size(width = 1.dp, height = 16.dp)
                        .background(colors.onSurface))
                }
            }
        }
    }
}

@Composable
private fun appUsageSelectionColor(selected: Boolean): Color {
    val colors = MaterialTheme.colorScheme
    val base = colors.surfaceContainerLow
    return if (selected) colors.primary.copy(alpha = 0.22f).compositeOver(base) else base
}

private fun usageDuration(ms: Long): String =
    if (ms < 60_000L) "${ms / 1_000} 秒" else formatUsageDuration(ms)
