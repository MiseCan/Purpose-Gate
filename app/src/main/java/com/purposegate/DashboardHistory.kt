@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class
)

package com.purposegate

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import kotlinx.coroutines.flow.drop

internal enum class DashboardDetailPeriod(val label: String, private val unit: ChronoUnit) {
    TODAY("日", ChronoUnit.DAYS),
    WEEK("周", ChronoUnit.WEEKS),
    MONTH("月", ChronoUnit.MONTHS),
    YEAR("年", ChronoUnit.YEARS);

    fun start(date: LocalDate): LocalDate = when (this) {
        TODAY -> date
        WEEK -> date.minusDays((date.dayOfWeek.value - 1).toLong())
        MONTH -> date.withDayOfMonth(1)
        YEAR -> date.withDayOfYear(1)
    }

    fun offset(start: LocalDate, periods: Int): LocalDate = start.plus(periods.toLong(), unit)

    fun distance(first: LocalDate, last: LocalDate): Int =
        unit.between(start(first), start(last)).toInt()

    fun title(date: LocalDate): String = when (this) {
        TODAY -> "${date.monthValue}月${date.dayOfMonth}日"
        WEEK -> "${date.get(WeekFields.ISO.weekBasedYear())}年第${date.get(WeekFields.ISO.weekOfWeekBasedYear())}周"
        MONTH -> "${date.year}年${date.monthValue}月"
        YEAR -> "${date.year}年"
    }
}

internal data class HistoryBucket(val label: String, val start: LocalDate, val end: LocalDate) {
    operator fun contains(date: LocalDate): Boolean = date >= start && date < end
}

internal data class HistoryWindow(
    val period: DashboardDetailPeriod,
    val start: LocalDate,
    val today: LocalDate
) {
    private val end = period.offset(start, 1)
    operator fun contains(date: LocalDate): Boolean = date >= start && date < end && date <= today

    fun buckets(): List<HistoryBucket> = when (period) {
        DashboardDetailPeriod.TODAY -> listOf(HistoryBucket("当日", start, end))
        DashboardDetailPeriod.WEEK -> List(7) { index ->
            val day = start.plusDays(index.toLong())
            HistoryBucket("一二三四五六日"[index].toString(), day, day.plusDays(1))
        }
        DashboardDetailPeriod.MONTH -> generateSequence(start) { it.plusWeeks(1) }
            .takeWhile { it < end }.map { first ->
                val last = minOf(first.plusWeeks(1), end)
                HistoryBucket("${first.dayOfMonth}–${last.minusDays(1).dayOfMonth}", first, last)
            }.toList()
        DashboardDetailPeriod.YEAR -> List(12) { index ->
            val month = start.plusMonths(index.toLong())
            HistoryBucket("${index + 1}月", month, month.plusMonths(1))
        }
    }
}

@Composable
internal fun DashboardHistorySheet(
    today: LocalDate,
    earliest: LocalDate?,
    onDismiss: () -> Unit,
    initialPeriod: DashboardDetailPeriod = DashboardDetailPeriod.TODAY,
    periods: List<DashboardDetailPeriod> = DashboardDetailPeriod.entries,
    belowTitle: @Composable (HistoryWindow) -> Unit = {},
    content: LazyListScope.(HistoryWindow, (DashboardDetailPeriod, LocalDate) -> Unit) -> Unit
) {
    var period by rememberSaveable { mutableStateOf(initialPeriod) }
    var selectedDay by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    val selected = LocalDate.ofEpochDay(selectedDay).coerceAtMost(today)
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()

    PurposeSheetWindow(onDismiss, animateHeight = false, allowHandlePanel = false) { modifier, _ ->
        AnimatedSheetContent(period, "history screen", modifier) { selectedPeriod ->
            // Measure the header and pager together so a shrinking header immediately frees space for the list.
            val bodyModifier = if (transition.isRunning) Modifier.fillMaxWidth()
                else Modifier.fillMaxWidth().animateContentSize(spatial, Alignment.TopStart)
            val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
            val first = selectedPeriod.start(minOf(earliest ?: today, selected))
            val lastPage = selectedPeriod.distance(first, today)
            key(first) {
                val initialPage = selectedPeriod.distance(first, selected).coerceIn(0, lastPage)
                val pager = rememberPagerState(initialPage) { lastPage + 1 }
                LaunchedEffect(pager) {
                    snapshotFlow { pager.settledPage }.drop(1).collect { page ->
                        if (selectedPeriod == period) {
                            selectedDay = selectedPeriod.offset(first, page).toEpochDay()
                        }
                    }
                }
                WithTitleBarBackdrop { capture ->
                    Box(bodyModifier.nestedScroll(scroll.nestedScrollConnection)) {
                        val titleDate = selectedPeriod.offset(first, pager.settledPage.coerceIn(0, lastPage))
                        val density = LocalDensity.current
                        val titleHeight = sheetTitleHeight(scroll)
                        val settledPage = pager.settledPage
                        var detailHeight by remember { mutableIntStateOf(0) }
                        var firstContentY by remember { mutableStateOf<(() -> Int?)?>(null) }
                        HorizontalPager(
                            state = pager,
                            modifier = Modifier.fillMaxWidth().then(capture),
                            verticalAlignment = Alignment.Top,
                            userScrollEnabled = selectedPeriod == period,
                            key = { selectedPeriod.offset(first, it).toEpochDay() }
                        ) { page ->
                            val date = selectedPeriod.offset(first, page)
                            val listState = rememberLazyListState()
                            val contentPosition = remember(listState) {
                                { sheetListContentTop(listState) }
                            }
                            if (page == settledPage) SideEffect { firstContentY = contentPosition }
                            SheetList(
                                Modifier,
                                topPadding = titleHeight + 12.dp + with(density) { detailHeight.toDp() },
                                extraBottomPadding = sheetTitleCollapseDistance(scroll), state = listState
                            ) {
                                content(HistoryWindow(selectedPeriod, date, today)) { targetPeriod, targetDate ->
                                    if (selectedPeriod == period && targetPeriod in periods && targetDate <= today) {
                                        selectedDay = targetDate.toEpochDay()
                                        period = targetPeriod
                                    }
                                }
                            }
                        }
                        Box(Modifier.padding(top = titleHeight + 12.dp)) {
                            Box(Modifier.onSizeChanged { detailHeight = it.height }) {
                                belowTitle(HistoryWindow(selectedPeriod, titleDate, today))
                            }
                        }
                        PurposeSheetTopBar(
                            selectedPeriod.title(titleDate), scroll,
                            actions = {
                                PurposeTopBarButton(onClick = {
                                    if (selectedPeriod == period) {
                                        period = periods[(periods.indexOf(selectedPeriod) + 1) % periods.size]
                                    }
                                }) { Text(selectedPeriod.label) }
                            },
                            contentTop = { firstContentY?.invoke() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChartSelectionDetail(
    detail: String?,
    hint: String,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val titleStyle = MaterialTheme.typography.labelLarge
    val bodyStyle = MaterialTheme.typography.bodySmall
    AnimatedSheetContent(detail, "chart selection", modifier) { shown ->
        ChartSelectionDetailFrame {
            if (shown == null) {
                Text(hint, style = bodyStyle, color = colors.onSurfaceVariant)
            } else {
                Text(shown.substringBefore('\n'), style = titleStyle, color = colors.onSurface)
                val body = shown.substringAfter('\n', "")
                if (body.isNotEmpty()) Text(body, style = bodyStyle, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun ChartSelectionDetailFrame(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val windowHeight = LocalWindowInfo.current.containerDpSize.height
    // Keep the selected plot reachable when a long detail needs its own scroll area.
    val maxHeight = if (windowHeight > 0.dp) windowHeight * 0.4f else 240.dp
    Column(
        modifier.fillMaxWidth().heightIn(max = maxHeight)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        content = content
    )
}

internal const val ChartPointHighlightScale = 1.25f

private val SelectedChartPalette = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.35f) })

@Composable
internal fun Modifier.chartPointHighlight(
    selected: Boolean,
    origin: TransformOrigin = TransformOrigin.Center,
    maxScaleX: Float = ChartPointHighlightScale
): Modifier {
    val transition = updateTransition(selected, label = "chart highlight")
    if (!transition.currentState && !transition.targetState) return this

    val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val scale by transition.animateFloat(transitionSpec = { effects }, label = "chart scale") {
        if (it) ChartPointHighlightScale else 1f
    }
    return graphicsLayer {
        scaleX = minOf(scale, maxScaleX)
        scaleY = scale
        transformOrigin = origin
        colorFilter = if (selected) SelectedChartPalette else null
    }
}

internal val HistoryBarShape = RoundedCornerShape(2.dp)

internal fun Modifier.chartBarIndication(interactions: MutableInteractionSource?): Modifier =
    if (interactions == null) this
    else clip(HistoryBarShape).indication(interactions, ripple(bounded = false))

internal data class HistorySeries(val label: String, val color: Color, val values: List<Double>)

@Composable
internal fun HistoryBarChart(
    labels: List<String>,
    series: List<HistorySeries>,
    stacked: Boolean = false,
    valueText: (Double) -> String = { it.toInt().toString() },
    selectedDetail: ((Int) -> String)? = null,
    abovePlot: (@Composable (Int?) -> Unit)? = null,
    onLongPressBar: ((Int) -> Unit)? = null,
    longPressBarLabel: String = "查看明细",
    selectedBar: Int? = null,
    onSelectBar: ((Int?) -> Unit)? = null
) {
    val heights = labels.indices.map { index ->
        if (stacked) series.sumOf { it.values[index] } else series.maxOfOrNull { it.values[index] } ?: 0.0
    }
    val maximum = heights.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    val windowHeight = LocalWindowInfo.current.containerSize.height
    val plotHeight = with(LocalDensity.current) { (windowHeight.toDp() * 0.14f).coerceIn(48.dp, 64.dp) }
    var localSelection by rememberSaveable { mutableIntStateOf(-1) }
    val selectedIndex = if (onSelectBar == null) localSelection else selectedBar ?: -1
    fun detail(index: Int): String = selectedDetail?.invoke(index)
        ?: labels[index] + "\n" + series.joinToString("\n") { "${it.label} ${valueText(it.values[index])}" }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        abovePlot?.invoke(selectedIndex.takeIf { it in labels.indices })
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            labels.forEachIndexed { index, label ->
                val selected = selectedIndex == index
                val description = detail(index)
                val selectBar = {
                    val next = index.takeUnless { selected }
                    if (onSelectBar == null) localSelection = next ?: -1
                    else onSelectBar(next)
                }
                val bar: @Composable () -> Unit = {
                    val interactions = remember { MutableInteractionSource() }
                    val gesture = if (onLongPressBar == null) {
                        Modifier.selectable(selected, interactions, indication = null, role = Role.RadioButton, onClick = selectBar)
                    } else {
                        Modifier.combinedClickable(
                            interactionSource = interactions, indication = null,
                            role = Role.RadioButton, onClick = selectBar,
                            onLongClickLabel = longPressBarLabel, onLongClick = { onLongPressBar(index) }
                        ).semantics { this.selected = selected }
                    }
                    Column(
                        Modifier.fillMaxWidth().then(gesture)
                            .semantics { contentDescription = description },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(Modifier.fillMaxWidth().height(plotHeight + 8.dp), contentAlignment = Alignment.BottomCenter) {
                            Box(
                                Modifier.fillMaxWidth().height((plotHeight * (heights[index] / maximum).toFloat()).coerceAtLeast(1.dp))
                                    .chartPointHighlight(selected, TransformOrigin(0.5f, 1f)),
                                contentAlignment = Alignment.BottomCenter
                            ) {
                                if (stacked && heights[index] == 0.0) {
                                    Box(Modifier.fillMaxWidth(.65f).fillMaxHeight()
                                        .background(MaterialTheme.colorScheme.outlineVariant, HistoryBarShape)
                                        .chartBarIndication(interactions))
                                } else if (stacked) {
                                    Column(Modifier.fillMaxHeight().fillMaxWidth(.65f)) {
                                        series.asReversed().forEach { entry ->
                                            val weight = (entry.values[index] / maximum).toFloat()
                                            if (weight > 0f) {
                                                Box(Modifier.fillMaxWidth().weight(weight)
                                                    .background(entry.color, HistoryBarShape)
                                                    .chartBarIndication(interactions))
                                            }
                                        }
                                    }
                                } else {
                                    Row(Modifier.fillMaxHeight().fillMaxWidth(.85f),
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        verticalAlignment = Alignment.Bottom) {
                                        series.forEach { entry ->
                                            val value = entry.values[index]
                                            val barHeight = (plotHeight * (value / maximum).toFloat()).coerceAtLeast(1.dp)
                                            val color = if (value > 0.0) entry.color else MaterialTheme.colorScheme.outlineVariant
                                            Box(Modifier.weight(1f).height(barHeight)
                                                .background(color, HistoryBarShape)
                                                .chartBarIndication(interactions))
                                        }
                                    }
                                }
                            }
                        }
                        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
                val chartItem = Modifier.weight(1f).zIndex(if (selected) 1f else 0f)
                if (abovePlot != null || onSelectBar != null) {
                    Box(chartItem) { bar() }
                } else {
                    ChartValueTooltip(selected, description, chartItem, content = bar)
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            series.forEach { entry ->
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(entry.color, HistoryBarShape))
                    Text(entry.label, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
internal fun ChartValueTooltip(
    selected: Boolean,
    description: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val tooltip = rememberTooltipState(isPersistent = true)
    val backdrop = LocalChartTooltipBackdrop.current
    if (selected && backdrop != null) {
        DisposableEffect(backdrop) {
            backdrop.visibleTooltips++
            onDispose { backdrop.visibleTooltips-- }
        }
    }
    LaunchedEffect(selected, tooltip) {
        if (selected) tooltip.show() else tooltip.dismiss()
    }
    // Row reads weight from its direct child. TooltipBox applies its modifier to the inner anchor.
    Box(modifier, propagateMinConstraints = true) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = {
                val colors = MaterialTheme.colorScheme
                val cornerRadius = 8.dp
                val shape = RoundedCornerShape(cornerRadius)
                val fill = colors.surfaceContainerHigh
                val dark = colors.surface.luminance() < 0.5f
                val glass = if (backdrop != null) {
                    Modifier.liquidGlass(
                        backdrop = backdrop,
                        tint = fill.copy(alpha = if (dark) 0.88f else 0.80f),
                        dark = dark,
                        cornerRadius = cornerRadius
                    )
                } else Modifier
                PlainTooltip(
                    modifier = Modifier.background(fill, shape).then(glass),
                    shape = shape,
                    containerColor = Color.Transparent,
                    contentColor = colors.onSurface
                ) {
                    Text(description, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                }
            },
            state = tooltip,
            focusable = false,
            enableUserInput = false,
            content = content
        )
    }
}
