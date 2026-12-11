@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.purposegate

import kotlinx.coroutines.launch
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.text.style.TextOverflow
import android.graphics.Bitmap
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private val ActivityTime = DateTimeFormatter.ofPattern("HH:mm")
private val ActivityDetailTime = DateTimeFormatter.ofPattern("HH:mm:ss")
private val LocationIntervalMinutes = listOf(15, 30, 45, 60, 90, 120, 180, 240, 360, 720)


@Composable
internal fun DailyActivitySettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var config by remember { mutableStateOf(PurposeGateStore.dailyActivitySettings(context)) }
    var showPlaces by rememberSaveable { mutableStateOf(false) }
    var showAddressWords by rememberSaveable { mutableStateOf(false) }
    var addressWords by remember { mutableStateOf(PurposeGateStore.activityHiddenAddressWords(context)) }
    val locationIntervals = remember(config.interval) { (LocationIntervalMinutes + config.interval).distinct().sorted() }
    val screenPrefs = remember(context) { ScreenBreak.prefs(context) }
    var markerEnabled by remember { mutableStateOf(ScreenBreak.markerEnabled(context)) }
    var reminderEnabled by remember { mutableStateOf(screenPrefs.getBoolean("enabled", false)) }
    var markerMinutes by remember {
        mutableIntStateOf(screenPrefs.getInt("marker_minutes", 3).takeIf { it in ScreenMarkerMinutes } ?: 3)
    }
    var reminderMinutes by remember {
        mutableIntStateOf(ScreenBreak.reminderStartMinutes(context))
    }
    var repeatMinutes by remember { mutableIntStateOf(ScreenBreak.reminderRepeatMinutes(context)) }
    var restMinutes by remember {
        mutableIntStateOf(screenPrefs.getInt("gap", 2).takeIf { it in ScreenRestMinutes } ?: 2)
    }
    LifecycleResumeEffect(context) {
        config = PurposeGateStore.dailyActivitySettings(context)
        DailyActivityReminder.reschedule(context)
        onPauseOrDispose { }
    }
    fun save(next: DailyActivitySettings) {
        config = next
        PurposeGateStore.setDailyActivitySettings(context, next)
        DailyActivityReminder.reschedule(context)
    }

    val listState = rememberLazyListState()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { PurposeTopBar("今日活动", scroll, listState, onBack) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().consumeWindowInsets(padding),
            state = listState,
            contentPadding = floatingBarListPadding(padding, contentPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "feature_enabled") {
                SwitchRow(Symbols.Schedule, "今日活动", null, config.enabled) {
                    save(config.copy(enabled = it))
                }
            }
            item(key = "timeline_settings") {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SectionHeader("时间轴")
                    SwitchRow(Symbols.Visibility, "时间轴连续使用标记", null, markerEnabled,
                        enabled = config.enabled, index = 0, count = 8) {
                        markerEnabled = it
                        screenPrefs.edit().putBoolean("marker_enabled", it).apply()
                    }
                    StepSliderRow("持续亮屏多久标记", ScreenMarkerMinutes, markerMinutes,
                        config.enabled && markerEnabled, unit = "分钟", index = 1, count = 8) {
                        markerMinutes = it
                        screenPrefs.edit().putInt("marker_minutes", it).apply()
                    }
                    StepSliderRow("连续使用时长", ActivitySwitchSeconds, config.switchSeconds, config.enabled,
                        index = 2, count = 8) { seconds ->
                        config = config.copy(switchSeconds = seconds)
                        PurposeGateStore.setDailyActivitySettings(context, config)
                    }
                    StepSliderRow("中途切换时间", ActivityInterruptionSeconds, config.interruptionSeconds,
                        config.enabled, index = 3, count = 8) { seconds ->
                        config = config.copy(interruptionSeconds = seconds)
                        PurposeGateStore.setDailyActivitySettings(context, config)
                    }
                    StepSliderRow("定位间隔", locationIntervals, config.interval, config.enabled,
                        unit = "分钟", index = 4, count = 8) { minutes ->
                        save(config.copy(interval = minutes))
                    }
                    val start = config.start.toSecondOfDay() / 60
                    val end = config.end.toSecondOfDay() / 60 +
                        if (config.end <= config.start) MinutesPerDay else 0
                    TimeRangeRow("定位时段", start, end, 0..MinutesPerDay, config.interval,
                        index = 5, count = 8, sameDay = true, enabled = config.enabled) {
                        newStart, newEnd ->
                        save(config.copy(start = newStart, end = newEnd))
                    }
                    EntryCard(Symbols.Flag, "常用地点", "在地图上标记宿舍、教室或食堂",
                        onClick = { showPlaces = true }, index = 6, count = 8, enabled = config.enabled)
                    EntryCard(Symbols.Label, "地址隐藏词",
                        if (addressWords.isEmpty()) "从简略地址中隐藏指定文字" else "已设置 ${addressWords.size} 个词",
                        onClick = { showAddressWords = true }, index = 7, count = 8, enabled = config.enabled)
                }
            }
            item(key = "break_settings") {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SectionHeader("寸止提醒")
                    SwitchRow(Symbols.Notifications, "寸止提醒", "到时变黑白屏，需要 Root", reminderEnabled, index = 0, count = 3) {
                        reminderEnabled = it
                        screenPrefs.edit().putBoolean("marker_enabled", markerEnabled).putBoolean("enabled", it).apply()
                    }
                    StepSliderRow("连续使用多久开始提醒", ScreenReminderMinutes, reminderMinutes, reminderEnabled,
                        unit = "分钟", index = 1, count = 3) {
                        reminderMinutes = it
                        screenPrefs.edit().putInt("interval", it).apply()
                    }
                    StepSliderRow("开始提醒后隔多久发一次通知", ScreenRepeatMinutes, repeatMinutes, reminderEnabled,
                        unit = "分钟", index = 2, count = 3) {
                        repeatMinutes = it
                        screenPrefs.edit().putInt("repeat_minutes", it).apply()
                    }
                }
            }
            item(key = "shared_rest_settings") {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SectionHeader("时间轴与寸止提醒共用")
                    StepSliderRow("连续息屏多久算休息", ScreenRestMinutes, restMinutes,
                        (config.enabled && markerEnabled) || reminderEnabled, unit = "分钟") {
                        restMinutes = it
                        screenPrefs.edit().putInt("gap", it).apply()
                    }
                }
            }
            item(key = "feature_logic") { FeatureLogicCard(ActivityLogic + "\n\n" + ScreenBreakLogic) }
        }
    }
    if (config.enabled && showPlaces) ActivityPlacesSheet { showPlaces = false }
    if (config.enabled && showAddressWords) {
        var words by rememberSaveable { mutableStateOf(addressWords.sorted().joinToString("\n")) }
        PurposeBottomSheet(title = "地址隐藏词", onDismiss = { showAddressWords = false }) { close ->
            item {
                OutlinedTextField(
                    words, { words = it },
                    label = { Text("每行填写一个词") },
                    placeholder = { Text("例如：南京工程学院") },
                    supportingText = { Text("仅影响简略地址，单条详情仍显示原地址。") },
                    minLines = 3, maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                Button(onClick = {
                    addressWords = words.lineSequence().map(String::trim).filter(String::isNotEmpty).toSet()
                    PurposeGateStore.setActivityHiddenAddressWords(context, addressWords)
                    close()
                }, modifier = Modifier.fillMaxWidth()) { Text("保存") }
            }
        }
    }
}

@Composable
internal fun ActivityAutomationPage(onBack: () -> Unit, navigate: (Page) -> Unit) {
    val context = LocalContext.current
    var config by remember { mutableStateOf(PurposeGateStore.dailyActivitySettings(context)) }
    LifecycleResumeEffect(context) {
        config = PurposeGateStore.dailyActivitySettings(context)
        onPauseOrDispose { }
    }
    val entertainmentApps by remember(context) {
        PurposeGateStore.observeChanges(context) { it == "daily_activity_entertainment_apps" }.map { PurposeGateStore.entertainmentApps(context) }
    }.collectAsStateWithLifecycle(initialValue = PurposeGateStore.entertainmentApps(context))
    val listState = rememberLazyListState()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { PurposeTopBar("自动判断", scroll, listState, onBack) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().consumeWindowInsets(padding),
            state = listState,
            contentPadding = floatingBarListPadding(padding, contentPadding)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SwitchRow(Symbols.SportsEsports, "自动判断娱乐", "仅匹配你选中的应用",
                        config.autoEntertainment, enabled = config.enabled, index = 0, count = 2) {
                        config = config.copy(autoEntertainment = it)
                        PurposeGateStore.setDailyActivitySettings(context, config)
                        DailyActivityReminder.reschedule(context)
                    }
                    EntryCard(Symbols.Apps, "娱乐应用",
                        if (entertainmentApps.isEmpty()) "尚未选择应用" else "已选择 ${entertainmentApps.size} 个",
                        onClick = { navigate(Page.ENTERTAINMENT_APPS) },
                        index = 1, count = 2, enabled = config.enabled)
                }
            }
        }
    }
}

@Composable
internal fun DailyActivityCard(viewport: DashboardCardViewport) {
    val context = LocalContext.current
    val model = LocalPurposeGateViewModel.current
    val uiState by model.uiState.collectAsStateWithLifecycle()
    val installedApps = uiState.apps.orEmpty()
    val recordsFlow = remember(context) {
        PurposeGateStore.observeChanges(context) { it == HistoryRows.Kind.ACTIVITY.revisionKey }.map { PurposeGateStore.dailyActivityRecords(context) }.flowOn(Dispatchers.IO)
    }
    val records by recordsFlow.collectAsStateWithLifecycle(
        initialValue = emptyList()
    )
    val screenUseFlow = remember(context) {
        PurposeGateStore.observeChanges(context) { it == HistoryRows.Kind.SCREEN.revisionKey }.map { PurposeGateStore.screenUseSessions(context) }.flowOn(Dispatchers.IO)
    }
    val sessions by screenUseFlow.collectAsStateWithLifecycle(
        initialValue = emptyList()
    )
    val today = uiState.bedtimeToday
    val zone = ZoneId.systemDefault()
    fun sessionsOn(day: LocalDate): List<ScreenUseSession> {
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return sessions.mapNotNull { it.clippedTo(start, end) }
    }
    val todaySessions = remember(sessions, today, zone) { sessionsOn(today) }
    val rows = remember(records, today, zone) {
        records.filter { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() == today }
            .sortedByDescending { it.at }
    }
    val placeFlow = remember(context) {
        PurposeGateStore.observeChanges(context) { it == "activity_places" }.map { PurposeGateStore.activityPlaces(context) }
    }
    val places by placeFlow.collectAsStateWithLifecycle(initialValue = PurposeGateStore.activityPlaces(context))
    val addressWordsFlow = remember(context) {
        PurposeGateStore.observeChanges(context) { it == "activity_hidden_address_words" }.map {
            PurposeGateStore.activityHiddenAddressWords(context).sortedByDescending(String::length)
        }
    }
    val addressWords by addressWordsFlow.collectAsStateWithLifecycle(
        initialValue = PurposeGateStore.activityHiddenAddressWords(context).sortedByDescending(String::length)
    )
    var open by rememberSaveable { mutableStateOf(false) }
    var selection by remember { mutableStateOf<ActivityHistorySelection?>(null) }
    val currentDay = HistoryWindow(DashboardDetailPeriod.TODAY, today, today)
    Card(
        onClick = { open = true },
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        val dense = viewport.short || viewport.narrow
        Column(Modifier.padding(viewport.padding), verticalArrangement = Arrangement.spacedBy(viewport.spacing)) {
            DashboardCardTitle("今日活动", dense = dense,
                leadingContent = { Symbol(Symbols.Schedule, size = if (dense) 18.sp else 24.sp) })
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val timelineViewport = viewport.copy(height = maxHeight)
                val maximum = if (timelineViewport.naturalHeight) {
                    if (timelineViewport.narrow) 2 else 3
                } else 8
                val limit = timelineViewport.visibleRows(0.dp, 52.dp, maximum).coerceAtLeast(1)
                val orderedSessions = remember(todaySessions) { todaySessions.sortedByDescending { it.end } }
                val appRows = rows.filterNot { it.locationSample }
                val cutoff = appRows.take(limit).lastOrNull()?.at ?: orderedSessions.take(limit).lastOrNull()?.start
                val recent = appRows.filter { cutoff == null || it.at >= cutoff }
                val visibleSessions = orderedSessions.filter { cutoff == null || it.end > cutoff }
                ActivitySegmentTimeline(
                    recent, installedApps, locationLabel = { it.locationLabel(places, addressWords) },
                    screenUse = visibleSessions,
                    previewHeight = maxHeight.coerceAtLeast(1.dp),
                    onSelect = { point, detail ->
                        selection = ActivityHistorySelection(currentDay, detail, point = point)
                        open = true
                    }
                )
            }
        }
    }
    if (open) {
        val byDay = remember(records, zone) {
            records.sortedByDescending { it.at }.groupBy { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
        }
        val oldest = listOfNotNull(byDay.keys.minOrNull(), sessions.minOfOrNull {
            Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate()
        }).minOrNull()
        DashboardHistorySheet(
            today, oldest, onDismiss = {
                open = false
                selection = null
            },
            belowTitle = { window ->
                val detail = selection?.takeIf { it.window == window && it.bar == null }?.detail
                AnimatedSheetContent(detail, "activity chart detail") { shown ->
                    if (shown != null) ActivitySelectionDetail(shown)
                }
            }
        ) { window, _ ->
            val activityDays = byDay.filterKeys { it in window }
            if (window.period != DashboardDetailPeriod.TODAY) {
                item {
                    ActivityHistorySummary(
                        window, activityDays, installedApps,
                        selection = selection?.takeIf { it.window == window },
                        onSelect = { selected ->
                            if (selected != null || selection?.window == window) selection = selected
                        }
                    ) { row ->
                        row.location?.let { point -> matchActivityPlace(point, places) }
                            ?: row.systemPlaceName?.let { row.locationLabel(places, addressWords) }
                                ?.takeUnless { it == "地址已隐藏" }
                    }
                }
            } else {
                val daySessions = sessionsOn(window.start)
                val dayRows = activityDays[window.start].orEmpty()
                item(key = window.start.toString()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        ActivitySegmentTimeline(
                            dayRows, installedApps, locationLabel = { it.locationLabel(places, addressWords) },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            screenUse = daySessions,
                            historyDay = window.start.takeIf { it < today },
                            selectedPoint = selection?.takeIf { it.window == window }?.point,
                            onSelect = { point, detail ->
                                selection = if (selection?.window == window && selection?.point == point) null
                                    else ActivityHistorySelection(window, detail, point = point)
                            }
                        )
                    }
                }
            }
        }
    }
}

private enum class ActivityHistoryMetric(val label: String) {
    CATEGORY("活动"), APP("应用"), PLACE("地点")
}

@Composable
private fun ActivityHistorySummary(
    window: HistoryWindow,
    byDay: Map<LocalDate, List<DailyActivityRecord>>,
    installedApps: List<InstalledApp>,
    selection: ActivityHistorySelection?,
    onSelect: (ActivityHistorySelection?) -> Unit,
    place: (DailyActivityRecord) -> String?
) {
    var selectedMetric by rememberSaveable { mutableStateOf(ActivityHistoryMetric.APP) }
    val rows = byDay.values.flatten()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ConnectedChoiceButtons(ActivityHistoryMetric.entries.map { it.label }, selectedMetric.ordinal,
            onSelect = {
                val metric = ActivityHistoryMetric.entries[it]
                if (selectedMetric != metric) {
                    onSelect(null)
                    selectedMetric = metric
                }
            })
        Text("${byDay.size} 天有记录 · 共 ${rows.size} 条")
        if (rows.isEmpty()) {
            Text("所选时段没有活动记录")
        } else {
            AnimatedSheetContent(selectedMetric, "activity history metric") { metric ->
                ActivityHistoryMetricContent(metric, window, byDay, rows, installedApps, selection, onSelect, place)
            }
        }
    }
}

@Composable
private fun ActivityHistoryMetricContent(
    metric: ActivityHistoryMetric,
    window: HistoryWindow,
    byDay: Map<LocalDate, List<DailyActivityRecord>>,
    rows: List<DailyActivityRecord>,
    installedApps: List<InstalledApp>,
    selection: ActivityHistorySelection?,
    onSelect: (ActivityHistorySelection?) -> Unit,
    place: (DailyActivityRecord) -> String?
) {
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    val palette = listOf(colors.primary, colors.tertiary, colors.secondary, colors.error, colors.outline)
    fun name(record: DailyActivityRecord): String? = when (metric) {
        ActivityHistoryMetric.CATEGORY -> record.category
        ActivityHistoryMetric.APP -> record.app
        ActivityHistoryMetric.PLACE -> place(record)
    }
    val ranks = rows.mapNotNull(::name).groupingBy { it }.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
    val top = ranks.take(4).map { it.key }
    val missing = rows.count { (metric == ActivityHistoryMetric.PLACE || !it.locationSample) && name(it) == null }
    val buckets = window.buckets()
    fun detailLine(label: String, value: String): ActivityDetailLine = if (metric == ActivityHistoryMetric.APP && label != "其他") {
        val pkg = rows.firstNotNullOfOrNull { if (it.app == label) it.appPackage else null }
            ?: installedApps.singleOrNull { it.label == label }?.packageName
        ActivityDetailLine(value, appLabel = label, packageName = pkg)
    } else ActivityDetailLine("$label  $value")

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (missing > 0) {
            val label = when (metric) {
                ActivityHistoryMetric.CATEGORY -> "未填写活动"
                ActivityHistoryMetric.APP -> "未识别应用"
                ActivityHistoryMetric.PLACE -> "无位置"
            }
            Text("$label $missing 条", style = MaterialTheme.typography.bodySmall)
        }
        if (top.isEmpty()) return@Column

        if (window.period == DashboardDetailPeriod.WEEK && metric != ActivityHistoryMetric.CATEGORY) {
            val leading = ranks.take(5)
            leading.forEach { (label, count) ->
                val selected = selection?.rank == label
                Column(
                    Modifier.fillMaxWidth().zIndex(if (selected) 1f else 0f).clip(MaterialTheme.shapes.small)
                        .selectable(selected, onClick = {
                            onSelect(if (selected) null else ActivityHistorySelection(
                                window, listOf(detailLine(label, "$count 次")), rank = label
                            ))
                        })
                        .padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (metric == ActivityHistoryMetric.APP) {
                            val pkg = rows.firstOrNull { it.app == label }?.appPackage
                            val icon = rememberAppIcon(pkg, 24.dp)
                            if (icon != null) Image(icon, null, Modifier.size(24.dp).clip(CircleShape))
                            else SymbolBadge(Symbols.Apps, size = 24.dp)
                        }
                        Text(label, Modifier.weight(1f))
                        Text("$count 次")
                    }
                    LinearProgressIndicator(progress = { count.toFloat() / leading.first().value },
                        modifier = Modifier.fillMaxWidth().chartPointHighlight(selected, maxScaleX = 1f))
                }
            }
            return@Column
        }

        val yearBreakdown = window.period == DashboardDetailPeriod.YEAR && metric != ActivityHistoryMetric.CATEGORY
        val countDays = window.period != DashboardDetailPeriod.WEEK && metric == ActivityHistoryMetric.PLACE
        val chosen = selectedName?.takeIf { it in top } ?: top.first()
        if (yearBreakdown) {
            ConnectedChoiceButtons(top, top.indexOf(chosen), onSelect = {
                if (chosen != top[it]) {
                    onSelect(null)
                    selectedName = top[it]
                }
            })
        }

        val selectedNames = if (yearBreakdown) listOf(chosen) else top
        AnimatedSheetContent(selectedNames, "activity history series") { names ->
            val series = names.mapIndexed { index, label ->
                HistorySeries(label, palette[index], buckets.map { bucket ->
                    val days = byDay.filterKeys { it in bucket }.values
                    if (countDays) days.count { records -> records.any { name(it) == label } }.toDouble()
                    else days.sumOf { records -> records.count { name(it) == label } }.toDouble()
                })
            }
            val other = if (!yearBreakdown && !countDays && ranks.size > top.size) {
                listOf(HistorySeries("其他", palette.last(), buckets.map { bucket ->
                    byDay.filterKeys { it in bucket }.values.sumOf { records ->
                        records.count { record -> name(record)?.let { it !in top } == true }
                    }.toDouble()
                }))
            } else emptyList()
            val displayedSeries = series + other
            fun valueText(value: Double) = "${value.toInt()} ${if (countDays) "天" else "次"}"
            HistoryBarChart(buckets.map { it.label }, displayedSeries,
                abovePlot = { index ->
                    val detail = selection?.takeIf { index != null && it.bar == index }?.detail
                    if (detail == null) {
                        Text(if (countDays) "有记录天数" else "记录次数", style = MaterialTheme.typography.labelLarge)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            ActivitySelectionLines(detail)
                        }
                    }
                },
                stacked = metric == ActivityHistoryMetric.CATEGORY || metric == ActivityHistoryMetric.APP && !yearBreakdown,
                valueText = ::valueText,
                selectedBar = selection?.bar,
                onSelectBar = { index ->
                    onSelect(index?.let {
                        val detail = listOf(ActivityDetailLine(buckets[it].label)) + displayedSeries.map { entry ->
                            detailLine(entry.label, valueText(entry.values[it]))
                        }
                        ActivityHistorySelection(window, detail, bar = it)
                    })
                })
        }
    }
}

@Composable
internal fun DailyActivityNotificationSheet(id: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val changes = remember(context, id) {
        PurposeGateStore.observeChanges(context) { it == HistoryRows.Kind.ACTIVITY.revisionKey }.map {
            true to PurposeGateStore.dailyActivityRecord(context, id)
        }.flowOn(Dispatchers.IO)
    }
    val result by changes.collectAsStateWithLifecycle(initialValue = false to null)
    val (loaded, record) = result
    if (!loaded) return
    val pending = remember(context, id) { PurposeGateStore.pendingActivityReminder(context) }
    val current = record
    if (pending?.id != id || current == null || current.category != null || pending.expiresAt <= System.currentTimeMillis()) {
        LaunchedEffect(id) { onDismiss() }
        return
    }
    LaunchedEffect(id, pending.expiresAt) {
        delay((pending.expiresAt - System.currentTimeMillis()).coerceAtLeast(0L))
        onDismiss()
    }
    key(id) {
        PurposeBottomSheet(title = "你现在在做什么？", onDismiss = onDismiss, animateHeight = true) { close ->
            dailyActivityEditor(current, onSave = {
                if (PurposeGateStore.dailyActivitySettings(context).enabled &&
                    PurposeGateStore.completeActivityReminder(context, id, checkNotNull(it.category))) {
                    DailyActivityReminder.acknowledge(context, id)
                }
                close()
            }, onCancel = close)
        }
    }
}

private fun LazyListScope.dailyActivityEditor(
    record: DailyActivityRecord?,
    onSave: (DailyActivityRecord) -> Unit,
    onCancel: () -> Unit,
) {
    item(key = "activity-editor-${record?.id}") {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val customPresets = remember(context) { PurposeGateStore.customActivityPresets(context) }
        val presets = (PurposeGateStore.defaultActivityPresets + customPresets + listOfNotNull(record?.category)).distinct()
        var customName by rememberSaveable { mutableStateOf("") }
        var showCustom by rememberSaveable { mutableStateOf(false) }
        var saving by remember { mutableStateOf(false) }
        fun save(category: String, locate: Boolean) {
            if (saving) return
            saving = true
            val now = System.currentTimeMillis()
            scope.launch {
                val base = record ?: DailyActivityRecord(-now, now)
                val location = base.location ?: if (locate) currentActivityLocation(context) else null
                val place = base.placeName ?: location?.let {
                    matchActivityPlace(it, PurposeGateStore.activityPlaces(context))
                }
                if (showCustom && category == customName.trim() && category !in presets) {
                    PurposeGateStore.updateCustomActivityPresets(context) { it + category }
                }
                onSave(base.copy(category = category, note = "", location = location, placeName = place))
            }
        }
        fun choose(category: String) = save(category, record == null && hasActivityLocationPermission(context))
        val enabled = !saving
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (record != null) {
                Text(listOfNotNull(record.timeLabel(), record.app).joinToString("  ·  "),
                    style = MaterialTheme.typography.bodyMedium)
                val address = record.systemFullAddress ?: record.systemPlaceName
                    ?: record.locationLabel(PurposeGateStore.activityPlaces(context))
                Text(address, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                presets.forEachIndexed { index, preset ->
                    ChoiceListRow(preset, preset == record?.category, { choose(preset) },
                        index, presets.size, enabled = enabled)
                }
            }
            AnimatedSheetContent(showCustom, "custom activity") { expanded ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (expanded) {
                        OutlinedTextField(customName, { customName = it.take(40) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(), label = { Text("活动名称") }, enabled = enabled)
                        Button(onClick = { choose(customName.trim()) }, enabled = enabled && customName.isNotBlank()) {
                            Text("记录并加入预设")
                        }
                    } else {
                        FilledTonalButton(onClick = { showCustom = true }, enabled = enabled) { Text("自定义活动") }
                    }
                }
            }
            if (saving && record == null) Text("正在获取当前位置…")
            TextButton(onClick = onCancel, enabled = !saving) { Text("取消") }
        }
    }
}

private fun DailyActivityRecord.timeLabel(): String =
    Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(ActivityTime)

private fun activitySymbol(category: String?): Int = when (category) {
    "学习" -> Symbols.Label
    "工作" -> Symbols.Work
    "通勤" -> Symbols.DirectionsBus
    "休息" -> Symbols.PauseCircle
    "娱乐" -> Symbols.SportsEsports
    null -> Symbols.Schedule
    else -> Symbols.Flag
}

private enum class ActivityTimelineTarget { APP, EMPTY, SCREEN, REST, RING, LOCATION }

private data class ActivityTimelinePoint(
    val target: ActivityTimelineTarget,
    val start: Long,
    val ringSlice: String? = null
)

private enum class ActivityDetailIcon(val label: String) {
    SCREEN("持续亮屏"), LOCATION("位置"), NO_APP("无 App 记录"), REST("休息")
}

private data class ActivityDetailLine(
    val value: String,
    val appLabel: String? = null,
    val packageName: String? = null,
    val icon: ActivityDetailIcon? = null
) {
    val description: String get() = listOfNotNull(icon?.label ?: appLabel, value).joinToString(" ")
}

@Composable
private fun ActivitySelectionDetail(detail: List<ActivityDetailLine>) {
    ChartSelectionDetailFrame(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp)) {
        ActivitySelectionLines(detail)
    }
}

@Composable
private fun ActivitySelectionLines(detail: List<ActivityDetailLine>) {
    detail.forEachIndexed { index, line ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            when (line.icon) {
                ActivityDetailIcon.SCREEN -> Symbol(Symbols.LightMode, line.icon.label, size = 16.sp)
                ActivityDetailIcon.NO_APP -> Symbol(Symbols.DoNotDisturbOn, line.icon.label, size = 16.sp)
                ActivityDetailIcon.REST -> Symbol(Symbols.PauseCircle, line.icon.label, size = 16.sp)
                ActivityDetailIcon.LOCATION -> Icon(
                    androidx.compose.ui.res.painterResource(R.drawable.ic_activity_location_on),
                    contentDescription = line.icon.label,
                    modifier = Modifier.size(16.dp)
                )
                null -> if (line.appLabel != null) {
                    val icon = rememberAppIcon(line.packageName, 16.dp)
                    if (icon != null) Image(icon, line.appLabel, Modifier.size(16.dp).clip(CircleShape))
                    else Symbol(Symbols.Apps, line.appLabel, size = 16.sp)
                }
            }
            Text(line.value, style = if (index == 0) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodySmall)
        }
    }
}

private data class ActivityHistorySelection(
    val window: HistoryWindow,
    val detail: List<ActivityDetailLine>,
    val point: ActivityTimelinePoint? = null,
    val bar: Int? = null,
    val rank: String? = null
)

private fun ScreenUseSession.clippedTo(from: Long, until: Long): ScreenUseSession? {
    val start = maxOf(start, from)
    val end = minOf(end, until)
    if (start >= end) return null
    val duration = end - start
    val usage = (usedMs * duration.toDouble() / (this.end - this.start)).toLong()
    return copy(start = start, end = end, usedMs = usage.coerceIn(0L, duration))
}

private data class ActivityTimelineBand(
    val record: DailyActivityRecord,
    val start: Long,
    val end: Long,
    val usedMs: Double
)

private fun subtractActivityRests(start: Long, end: Long, rests: List<LongRange>): List<LongRange> = buildList {
    var nextStart = start
    rests.forEach { rest ->
        if (rest.last >= nextStart && rest.first < end) {
            if (nextStart < rest.first) add(nextStart until rest.first)
            nextStart = rest.last + 1
        }
    }
    if (nextStart < end) add(nextStart until end)
}

private data class ActivityTimelineDisplay(
    val events: TimelineScreenEvents = TimelineScreenEvents(),
    val screenUse: List<ScreenUseSession>? = null,
    val records: List<DailyActivityRecord>? = null
)

@Composable
private fun ActivitySegmentTimeline(
    records: List<DailyActivityRecord>,
    apps: List<InstalledApp>,
    locationLabel: (DailyActivityRecord) -> String,
    modifier: Modifier = Modifier,
    screenUse: List<ScreenUseSession> = emptyList(),
    previewHeight: Dp? = null,
    historyDay: LocalDate? = null,
    selectedPoint: ActivityTimelinePoint? = null,
    onSelect: (ActivityTimelinePoint, List<ActivityDetailLine>) -> Unit
) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val context = LocalContext.current
    val screenRestMs = ScreenBreak.restThresholdMs(context)
    val markerEnabled = ScreenBreak.markerEnabled(context)
    val markerThreshold = ScreenBreak.markerThresholdMs(context)
    val queryDay = historyDay ?: listOfNotNull(records.minOfOrNull { it.at }, screenUse.minOfOrNull { it.start })
        .minOrNull()?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
    val rules = PurposeGateStore.dailyActivitySettings(context)
    var resumeCount by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(context) {
        resumeCount++
        onPauseOrDispose { }
    }
    val recordsToReplay = if (historyDay == null) emptyList() else records
    val display by produceState(ActivityTimelineDisplay(), context, queryDay, screenUse, recordsToReplay, screenRestMs, rules, resumeCount) {
        val day = queryDay ?: return@produceState
        if (screenUse.isEmpty() && historyDay == null) {
            value = ActivityTimelineDisplay()
            return@produceState
        }
        val zone = ZoneId.systemDefault()
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = minOf(System.currentTimeMillis(), day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        value = withContext(Dispatchers.IO) {
            val events = ScreenUseHistory.readTimeline(context, start, end, screenRestMs)
            val first = events.screen.firstOrNull()?.first
            val last = events.screen.lastOrNull()?.last
            val cutoff = PurposeBackupData.systemUsageCleanup(context)[day]
            val covered = historyDay != null && cutoff == null && events.hasEvents && first != null && last != null &&
                screenUse.all { it.start >= first - 30_000L && it.end <= last + 30_000L } &&
                recordsToReplay.filter { it.usedMs != null }.all { it.at >= first - 30_000L && (it.endedAt ?: it.at) <= last + 30_000L }
            if (covered) {
                val screen = events.screen.map { ScreenUseSession(it.first, it.last + 1, it.last - it.first + 1) }
                ActivityTimelineDisplay(events, screen, ScreenUseHistory.historicalActivity(context, day, events, recordsToReplay, rules))
            } else ActivityTimelineDisplay(events)
        }
    }
    val screenEvents = display.events
    val displayedScreenUse = display.screenUse ?: screenUse
    val displayedRecords = display.records ?: records
    val rests = screenEvents.rests
    val screenRanges = remember(displayedScreenUse, screenRestMs, rests) {
        val useSpans = displayedScreenUse.flatMap { span -> subtractActivityRests(span.start, span.end, rests) }
        buildList<Pair<Long, Long>> {
            useSpans.sortedByDescending { it.last }.forEach { span ->
                val end = span.last + 1
                val previous = lastOrNull()
                val restsBetween = previous != null && rests.any {
                    it.first < previous.first && it.last >= end
                }
                if (previous != null && !restsBetween && previous.first - end < screenRestMs) {
                    this[lastIndex] = minOf(previous.first, span.first) to previous.second
                } else {
                    add(span.first to end)
                }
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val isPreview = previewHeight != null
    val density = LocalDensity.current
    val fontScale = density.fontScale.coerceAtLeast(1f)
    val axisWidth = 32.dp
    val appRecords = displayedRecords.filterNot { it.locationSample }.sortedBy { it.at }
    val ends = remember(appRecords) {
        appRecords.mapIndexedNotNull { index, record ->
            val usedMs = record.usedMs?.takeIf { it > 0L } ?: return@mapIndexedNotNull null
            val nextStart = appRecords.getOrNull(index + 1)?.at?.takeIf { it > record.at }
            val end = record.endedAt?.takeIf { it > record.at } ?: run {
                val estimate = record.at + usedMs
                when {
                    nextStart == null -> estimate
                    estimate / 60_000L == nextStart / 60_000L -> nextStart
                    else -> minOf(estimate, nextStart)
                }
            }
            (record.id to end).takeIf { end > record.at }
        }.toMap()
    }
    val segments = remember(appRecords, ends, screenRanges) {
        appRecords.flatMap { record ->
            val end = ends[record.id] ?: return@flatMap emptyList()
            val recordedSpan = end - record.at
            val usedMs = requireNotNull(record.usedMs)
            screenRanges.mapNotNull { (screenStart, screenEnd) ->
                val start = maxOf(record.at, screenStart)
                val stop = minOf(end, screenEnd)
                if (start >= stop) return@mapNotNull null
                val visibleUsage = usedMs * (stop - start).toDouble() / recordedSpan
                ActivityTimelineBand(record, start, stop, visibleUsage)
            }
        }
    }
    val points = displayedRecords.filter { record ->
        record.id !in ends && (
            (!isPreview && (record.locationSample || record.location != null)) ||
                screenRanges.any { (start, end) -> record.at >= start && record.at < end }
            )
    }
    val connectors = screenRanges.zipWithNext().map { (newer, older) -> older.second to newer.first }
    val appBoundaries = segments.flatMap { listOf(it.start, it.end) }
    val restBoundaries = connectors.flatMap { (start, end) -> listOf(start, end) }
    val screenBoundaries = screenRanges.flatMap { (start, end) -> listOf(start, end) }
    val times = (points.map { it.at } + appBoundaries + restBoundaries + screenBoundaries)
        .distinct().sortedDescending()
    val newestTime = times.firstOrNull()
    val oldestTime = times.lastOrNull()
    val layoutTimes = (appBoundaries + screenBoundaries + listOfNotNull(newestTime, oldestTime))
        .distinct().sortedDescending()
    val locationTimes = if (isPreview) emptySet() else
        points.filter { it.locationSample || it.location != null }.map { it.at }.toSet()
    val locationRowHeight = maxOf(26.dp, 22.dp * fontScale)
    val usageCutoff = queryDay?.let { PurposeBackupData.systemUsageCleanup(context)[it] } ?: Long.MIN_VALUE
    val breakdowns = remember(screenEvents, screenRanges, usageCutoff) {
        screenRanges.mapNotNull { range ->
            screenEvents.breakdown(range.first, range.second, usageCutoff)?.let { range to it }
        }.toMap()
    }
    val separatorWidth = 50.dp
    val axisX = (separatorWidth - axisWidth) / 2f
    val labelX = axisX + axisWidth + 12.dp
    val timelineWidth = maxWidth
    val ringLane = if (breakdowns.isEmpty()) 0.dp else
        (timelineWidth - labelX - (if (isPreview) 37.dp else 82.dp)).coerceIn(0.dp, 92.dp)
            .takeIf { it >= 36.dp } ?: 0.dp
    val positions = remember(times, layoutTimes, locationTimes, segments, screenRanges, fontScale, axisWidth, breakdowns, ringLane) {
        buildMap {
            var y = 21.dp * fontScale
            var bandIndex = 0
            var previousLocationY: androidx.compose.ui.unit.Dp? = null
            times.forEachIndexed { index, time ->
                if (time in locationTimes) {
                    previousLocationY?.let { y = maxOf(y, it + locationRowHeight) }
                    previousLocationY = y
                }
                put(time, y)
                val older = times.getOrNull(index + 1) ?: return@forEachIndexed
                if (time == layoutTimes.getOrNull(bandIndex + 1)) bandIndex++
                val bandStart = layoutTimes[bandIndex + 1]
                val bandEnd = layoutTimes[bandIndex]
                val band = segments.firstOrNull { it.start <= bandStart && it.end >= bandEnd }
                // Samples subdivide the existing span without adding their own base height.
                val height = if (band == null) {
                    val minutes = (bandEnd - bandStart) / 60_000f
                    val withinScreen = screenRanges.any { (start, end) -> start <= bandStart && end >= bandEnd }
                    if (bandEnd / 60_000L == bandStart / 60_000L) {
                        if (withinScreen) 8f else 0f
                    } else 18f * fontScale + 26f * minutes / (minutes + 10f)
                } else {
                    val minutes = (band.usedMs / 60_000).toFloat()
                    maxOf(axisWidth.value + 2f, 18f * fontScale) + 58f * minutes / (minutes + 25f)
                }
                val spanHeight = (height * (time - older).toFloat() / (bandEnd - bandStart).toFloat()).dp
                val ringSpace = if (ringLane == 0.dp) {
                    0.dp
                } else {
                    screenRanges.firstOrNull { (start, end) -> start <= older && end >= time }
                        ?.let { range ->
                            breakdowns[range]?.let { breakdown ->
                                (activityUsageRingDiameter(breakdown.screenMs) + 8.dp) *
                                    ((time - older).toFloat() / (range.second - range.first).toFloat())
                            }
                        } ?: 0.dp
                }
                y += maxOf(spanHeight, ringSpace)
            }
        }
    }
    fun unscaledPosition(at: Long): Dp = positions[at] ?: run {
        val index = times.binarySearch(at, compareByDescending<Long> { it })
        val olderIndex = -index - 1
        val newer = times[olderIndex - 1]
        val older = times[olderIndex]
        val fraction = (newer - at).toFloat() / (newer - older).toFloat()
        positions.getValue(newer) + (positions.getValue(older) - positions.getValue(newer)) * fraction
    }
    val shadeWidth = axisWidth + 4.dp
    val separatorThickness = 3.dp
    val bandShape = RoundedCornerShape(2.dp)
    val surface = colors.surfaceContainerLow
    val bandGap = 1.dp
    val labelHeight = (if (isPreview) 18.dp else 32.dp) * fontScale
    val zone = ZoneId.systemDefault()

    if (isPreview && times.isEmpty()) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
            Symbol(Symbols.Schedule, contentDescription = "暂无可显示的活动记录",
                tint = colors.onSurfaceVariant)
        }
        return@BoxWithConstraints
    }
    val axisBottom = (positions.values.lastOrNull() ?: 0.dp) + 21.dp * fontScale
    val scale = if (previewHeight == null) 1f else (previewHeight / axisBottom).coerceAtMost(1f)
    fun position(at: Long): Dp = unscaledPosition(at) * scale
    val markerSize = minOf(24.dp, locationRowHeight)
    val labelTops = buildMap {
        if (newestTime == null || oldestTime == null) return@buildMap
        fun topAt(time: Long): Dp {
            val centered = position(time) - labelHeight / 2f
            if (previewHeight == null) return centered
            return centered.coerceIn(0.dp, (previewHeight - labelHeight).coerceAtLeast(0.dp))
        }
        put(newestTime, topAt(newestTime))
        val spacing = 40.dp * fontScale
        val oldestY = position(oldestTime)
        val newestHour = Instant.ofEpochMilli(newestTime).atZone(zone).truncatedTo(ChronoUnit.HOURS)
        generateSequence(newestHour) { it.minusHours(1) }
            .map { it.toInstant().toEpochMilli() }
            .takeWhile { it > oldestTime }
            .filter { it < newestTime }
            .forEach { hour ->
                val top = topAt(hour)
                if (top - values.last() >= spacing && oldestY - position(hour) >= spacing) put(hour, top)
            }
        val oldestTop = topAt(oldestTime)
        if (oldestTime / 60_000L != newestTime / 60_000L &&
            (!isPreview || oldestTop - values.last() >= labelHeight)
        ) {
            put(oldestTime, oldestTop)
        }
    }
    val locationTops = buildMap {
        var nextTop = 0.dp
        locationTimes.sortedDescending().forEach { time ->
            val centered = position(time) - locationRowHeight / 2f
            val preferred = if (previewHeight == null) centered
                else minOf(centered, previewHeight - locationRowHeight)
            var top = maxOf(nextTop, preferred)
            labelTops.values.forEach { labelTop ->
                if (top < labelTop + labelHeight && top + locationRowHeight > labelTop) {
                    top = labelTop + labelHeight
                }
            }
            if (previewHeight == null || top + locationRowHeight <= previewHeight) {
                put(time, top)
                nextTop = top + locationRowHeight + 2.dp
            }
        }
    }
    val labelBottom = (labelTops.values.maxOrNull() ?: 0.dp) + labelHeight
    val locationBottom = (locationTops.values.lastOrNull() ?: 0.dp) + locationRowHeight
    val neededHeight = maxOf(axisBottom * scale, labelBottom, locationBottom)
    val timelineHeight = if (previewHeight == null) neededHeight else minOf(previewHeight, neededHeight)
    Box(Modifier.fillMaxWidth().height(timelineHeight)) {
        val selectedLayer = 4f // Draw above the time labels and the transparent touch targets.
        val labelWidth = (timelineWidth - labelX - ringLane).coerceAtLeast(0.dp)
        fun enclosingScreen(start: Long, end: Long) =
            screenRanges.firstOrNull { it.first <= start && end <= it.second }

        fun isScreenSelected(range: Pair<Long, Long>?) =
            range != null && selectedPoint == ActivityTimelinePoint(ActivityTimelineTarget.SCREEN, range.first)

        @Composable
        fun Modifier.screenHighlight(range: Pair<Long, Long>?, top: Dp, height: Dp): Modifier {
            if (range == null || height <= 0.dp) return this
            // Apply the same pivot to each piece so the screen interval scales as one segment.
            val center = (position(range.first) + position(range.second)) / 2f
            return chartPointHighlight(isScreenSelected(range), TransformOrigin(.5f, (center - top) / height))
        }

        @Composable
        fun durationTarget(
            target: ActivityTimelineTarget,
            start: Long,
            end: Long,
            duration: Long,
            title: String,
            x: Dp,
            top: Dp,
            width: Dp,
            height: Dp,
            elevation: Float = 2f,
            app: DailyActivityRecord? = null,
            screenRange: Pair<Long, Long>? = null
        ) {
            if (isPreview || height <= 0.dp) return
            val point = ActivityTimelinePoint(target, start)
            val selected = selectedPoint == point
            val startTime = Instant.ofEpochMilli(start).atZone(zone).format(ActivityDetailTime)
            val endTime = Instant.ofEpochMilli(end).atZone(zone).format(ActivityDetailTime)
            val elapsed = "用时 ${activityUsageMinutes(duration)}"
            val times = ActivityDetailLine("$startTime–$endTime")
            val detail = when (target) {
                ActivityTimelineTarget.SCREEN ->
                    listOf(ActivityDetailLine(elapsed, icon = ActivityDetailIcon.SCREEN), times)
                ActivityTimelineTarget.EMPTY ->
                    listOf(ActivityDetailLine(elapsed, icon = ActivityDetailIcon.NO_APP), times)
                ActivityTimelineTarget.REST ->
                    listOf(ActivityDetailLine(elapsed, icon = ActivityDetailIcon.REST), times)
                else -> if (app == null) listOf(ActivityDetailLine(title), ActivityDetailLine(elapsed), times)
                    else listOf(ActivityDetailLine(elapsed, title, activityAppPackage(app.appPackage, app.app, apps)), times)
            }
            val shape = if (elevation == 3f) CircleShape else bandShape
            key(point, top) {
                Box(
                    Modifier.offset(x = x, y = top).width(width).height(height)
                        .zIndex(if (isScreenSelected(screenRange)) selectedLayer * 2f + elevation else elevation)
                        .screenHighlight(screenRange, top, height).clip(shape)
                        .selectable(selected, onClick = { onSelect(point, detail) })
                        .semantics { contentDescription = detail.joinToString("\n", transform = ActivityDetailLine::description) }
                )
            }
        }

        val emptyBands = buildList {
            var gapStart: Long? = null
            times.zipWithNext().forEach { (newer, older) ->
                val hasApp = segments.any { it.start <= older && it.end >= newer }
                val withinScreen = screenRanges.any { (start, end) -> start <= older && end >= newer }
                if (hasApp || !withinScreen) {
                    gapStart?.let { add(newer to it) }
                    gapStart = null
                } else if (gapStart == null) {
                    gapStart = newer
                }
            }
            gapStart?.let { add(times.last() to it) }
        }
        val visibleScreenUse = screenRanges.mapNotNull { (start, end) ->
            val top = position(end)
            val bottom = position(start)
            (start to end).takeIf { bottom > top }
        }
        emptyBands.forEach { (start, end) ->
            val top = position(end)
            val bottom = position(start)
            if (bottom > top) {
                val height = bottom - top
                val inset = minOf(bandGap / 2f, (height - 1.dp).coerceAtLeast(0.dp) / 2f)
                val selected = selectedPoint == ActivityTimelinePoint(ActivityTimelineTarget.EMPTY, start)
                val range = enclosingScreen(start, end)
                val bandHeight = height - inset * 2f
                StripedChartFill(
                    Modifier.offset(x = axisX, y = top + inset)
                        .width(axisWidth).height(bandHeight)
                        .zIndex(if (selected || isScreenSelected(range)) selectedLayer else 0f)
                        .screenHighlight(range, top + inset, bandHeight)
                        .chartPointHighlight(selected).clip(bandShape),
                    background = colors.surfaceContainerHighest,
                    stripeColor = colors.outline
                )
                durationTarget(ActivityTimelineTarget.EMPTY, start, end, end - start,
                    "无 App 记录", axisX, top, axisWidth, height, screenRange = range)
            }
        }
        segments.forEach { band ->
            val record = band.record
            key(record.id, band.start) {
                val top = position(band.end)
                val bottom = position(band.start)
                val icon = activityAppIcon(record, apps)
                val color = activitySegmentColor(icon)
                val height = bottom - top
                val inset = minOf(bandGap / 2f, ((height - 2.dp) / 2f).coerceAtLeast(0.dp))
                val center = (top + bottom) / 2f
                val selected = selectedPoint == ActivityTimelinePoint(ActivityTimelineTarget.APP, band.start)
                val range = enclosingScreen(band.start, band.end)
                val raised = selected || isScreenSelected(range)
                val bandHeight = (height - inset * 2f).coerceAtLeast(0.dp)
                Box(
                    Modifier.offset(x = axisX, y = top + inset)
                        .width(axisWidth).height(bandHeight)
                        .zIndex(if (raised) selectedLayer else 0f)
                        .screenHighlight(range, top + inset, bandHeight)
                        .chartPointHighlight(selected).background(color, bandShape)
                )
                val iconSize = if (isPreview) minOf(axisWidth, height) else axisWidth
                val iconTop = center - iconSize / 2f
                val iconModifier = Modifier.offset(x = axisX + (axisWidth - iconSize) / 2f, y = iconTop)
                    .zIndex(if (raised) selectedLayer + 1f else 1f)
                    .screenHighlight(range, iconTop, iconSize).chartPointHighlight(selected)
                if (icon != null) {
                    Image(icon, record.app, iconModifier.size(iconSize).clip(CircleShape))
                } else {
                    Box(iconModifier.size(iconSize).background(colors.secondaryContainer, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Symbol(Symbols.Apps, record.app ?: "未识别应用",
                            size = if (isPreview) minOf(14f, with(density) { iconSize.toSp().value }).sp else 14.sp,
                            tint = colors.onSecondaryContainer)
                    }
                }
                durationTarget(ActivityTimelineTarget.APP, band.start, band.end, band.usedMs.toLong(),
                    record.app ?: "App 使用", axisX, top, axisWidth, height, app = record, screenRange = range)
            }
        }
        connectors.forEach { (start, end) ->
            val top = position(end)
            val bottom = position(start)
            val center = (top + bottom) / 2f
            val selected = selectedPoint == ActivityTimelinePoint(ActivityTimelineTarget.REST, start)
            Canvas(Modifier.offset(x = axisX, y = top).width(axisWidth).height(bottom - top)
                .zIndex(if (selected) selectedLayer else 0f).chartPointHighlight(selected)) {
                drawLine(
                    color = colors.outline,
                    start = Offset(size.width / 2f, 0f),
                    end = Offset(size.width / 2f, size.height),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))
                )
            }
            val pauseSize = if (isPreview) minOf(18.dp, bottom - top) else 18.dp
            Box(
                Modifier.offset(x = axisX + (axisWidth - pauseSize) / 2f, y = center - pauseSize / 2f)
                    .size(pauseSize).zIndex(if (selected) selectedLayer + 1f else 0f)
                    .chartPointHighlight(selected).background(surface, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Symbol(Symbols.PauseCircle, null,
                    size = if (isPreview) minOf(16f, with(density) { pauseSize.toSp().value }).sp else 16.sp, tint = colors.onSurfaceVariant)
            }
            durationTarget(ActivityTimelineTarget.REST, start, end, end - start,
                "休息", axisX, top, axisWidth, bottom - top)
        }
        fun screenDuration(start: Long, end: Long) =
            displayedScreenUse.sumOf { it.clippedTo(start, end)?.usedMs ?: 0L }.coerceAtMost(end - start)

        val markedScreenUse = if (markerEnabled) visibleScreenUse.filter { (start, end) ->
            screenDuration(start, end) >= markerThreshold
        } else emptyList()
        markedScreenUse.forEach { (start, end) ->
            val top = position(end)
            val bottom = position(start)
            Box(
                Modifier.offset(x = axisX - (shadeWidth - axisWidth) / 2f, y = top)
                    .width(shadeWidth).height(bottom - top)
                    .zIndex(if (isScreenSelected(start to end)) selectedLayer + .5f else 0f)
                    .screenHighlight(start to end, top, bottom - top)
                    .background(colors.primary.copy(alpha = 0.24f))
                    .semantics { contentDescription = "连续亮屏区间" }
            )
        }
        labelTops.forEach { (time, top) ->
            val timestamp = Instant.ofEpochMilli(time).atZone(zone)
            Box(Modifier.offset(x = labelX, y = top).width(labelWidth).height(labelHeight),
                contentAlignment = Alignment.CenterStart) {
                Text(timestamp.format(ActivityTime), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
        val dividerX = axisX - (separatorWidth - axisWidth) / 2f
        visibleScreenUse.forEach { (start, end) ->
            val usage = screenDuration(start, end)
            val top = position(end)
            val bottom = position(start)
            val touchHeight = minOf(16.dp, bottom - top)
            if (ringLane > 0.dp) {
                breakdowns[start to end]?.let { breakdown ->
                    val diameter = minOf(activityUsageRingDiameter(breakdown.screenMs), ringLane, bottom - top)
                    if (diameter >= 27.dp) {
                        val point = ActivityTimelinePoint(ActivityTimelineTarget.RING, start)
                        val selectedSlice = selectedPoint
                            ?.takeIf { it.target == ActivityTimelineTarget.RING && it.start == start }
                            ?.ringSlice
                        key(point) {
                            ActivityUsageRing(
                                breakdown, apps, diameter,
                                Modifier.offset(x = timelineWidth - ringLane + (ringLane - diameter) / 2f,
                                    y = (top + bottom - diameter) / 2f)
                                    .zIndex(if (selectedSlice != null) selectedLayer else 0f),
                                selectedSlice = selectedSlice,
                                onClick = { slice, detail -> onSelect(point.copy(ringSlice = slice), listOf(detail)) }
                            )
                        }
                    }
                }
            }
            val range = start to end
            if (range !in markedScreenUse) return@forEach
            listOf(top, bottom).forEach { y ->
                val lineTop = y - separatorThickness / 2f
                HorizontalDivider(
                    Modifier.offset(x = dividerX, y = lineTop)
                        .width(separatorWidth).zIndex(if (isScreenSelected(range)) selectedLayer + 2f else 0f)
                        .screenHighlight(range, lineTop, separatorThickness)
                        .clip(CircleShape),
                    thickness = separatorThickness, color = colors.outline
                )
                durationTarget(ActivityTimelineTarget.SCREEN, start, end, usage, "持续亮屏",
                    dividerX, y - touchHeight / 2f, separatorWidth, touchHeight, elevation = 3f, screenRange = range)
            }
        }
        points.groupBy { it.at }.forEach { (time, atTime) ->
            val point = atTime.firstOrNull { it.locationSample } ?: atTime.first()
            val isLocation = time in locationTimes
            val y = position(time)
            if (isLocation) {
                val selection = ActivityTimelinePoint(ActivityTimelineTarget.LOCATION, time)
                val selected = selection == selectedPoint
                Row(
                    Modifier.offset(x = labelX, y = locationTops[time] ?: return@forEach)
                        .width(labelWidth).height(locationRowHeight)
                        .zIndex(if (selected) selectedLayer else 0f)
                        .selectable(selected, onClick = {
                            val address = point.systemFullAddress ?: point.systemPlaceName
                                ?: point.location?.display() ?: "无位置"
                            onSelect(selection, listOf(ActivityDetailLine(address, icon = ActivityDetailIcon.LOCATION)))
                        }),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(markerSize).chartPointHighlight(selected).background(colors.secondaryContainer, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_activity_location_on),
                            contentDescription = "定位", modifier = Modifier.size(minOf(14.dp, markerSize)),
                            tint = colors.onSecondaryContainer)
                    }
                    Text(locationLabel(point), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                }
            } else {
                val pointSize = axisWidth * scale
                Box(
                    Modifier.offset(x = axisX + (axisWidth - pointSize) / 2f, y = y - pointSize / 2f)
                        .size(pointSize).zIndex(1f).background(colors.secondaryContainer, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    val icon = activityAppIcon(point, apps)
                    if (icon != null) Image(icon, point.app, Modifier.size(pointSize).clip(CircleShape))
                    else Symbol(activitySymbol(point.category), point.category,
                        size = if (isPreview) minOf(14f, with(density) { pointSize.toSp().value }).sp else 14.sp, tint = colors.onSecondaryContainer)
                }
            }
        }
    }
}

@Composable
private fun activitySegmentColor(icon: androidx.compose.ui.graphics.ImageBitmap?): Color {
    val color by produceState<Color?>(null, icon) {
        value = withContext(Dispatchers.Default) {
            icon?.asAndroidBitmap()?.let(::activityIconEdgeColor)
        }
    }
    return color?.let { Color.Black.copy(alpha = 0.12f).compositeOver(it) }
        ?: MaterialTheme.colorScheme.outline
}

private fun activityIconEdgeColor(source: Bitmap): Color? {
    val bitmap = if (source.config == Bitmap.Config.HARDWARE) {
        source.copy(Bitmap.Config.ARGB_8888, false) ?: return null
    } else source
    val centerX = (bitmap.width - 1) / 2.0
    val centerY = (bitmap.height - 1) / 2.0
    val pixels = (0 until 48).mapNotNull { index ->
        val angle = index * (2 * Math.PI / 48)
        val x = (centerX + centerX * .9 * cos(angle)).roundToInt()
        val y = (centerY + centerY * .9 * sin(angle)).roundToInt()
        bitmap.getPixel(x, y).takeIf { (it ushr 24) >= 192 }
    }
    if (pixels.isEmpty()) return null
    val edge = pixels.groupBy { android.graphics.Color.red(it) / 16 shl 8 or
        (android.graphics.Color.green(it) / 16 shl 4) or (android.graphics.Color.blue(it) / 16) }
        .values.maxBy { it.size }
    return Color(
        edge.sumOf { android.graphics.Color.red(it) } / edge.size,
        edge.sumOf { android.graphics.Color.green(it) } / edge.size,
        edge.sumOf { android.graphics.Color.blue(it) } / edge.size
    )
}

private fun activityUsageRingDiameter(usedMs: Long): Dp {
    val minutes = usedMs / 60_000f
    return (40f + 46f * minutes / (minutes + 12f)).dp
}

private fun activityUsageMinutes(usedMs: Long): String = when {
    usedMs <= 0L -> "0 分钟"
    usedMs < 60_000L -> "不足 1 分钟"
    else -> "${usedMs / 60_000L} 分钟"
}

private data class ActivityRingSlice(
    val detail: ActivityDetailLine,
    val color: Color?,
    val usedMs: Long
) {
    val key get() = detail.packageName.orEmpty()
}

@Composable
private fun ActivityUsageRing(
    breakdown: ScreenUsageBreakdown,
    apps: List<InstalledApp>,
    diameter: Dp,
    modifier: Modifier,
    selectedSlice: String?,
    onClick: (String, ActivityDetailLine) -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val appSlices = breakdown.apps.filter { it.usedMs > 0L }.map { entry ->
        val app = apps.firstOrNull { it.packageName == entry.packageName }
        val label = remember(context, app, entry.packageName) { app?.label ?: context.appDisplayName(entry.packageName) }
        ActivityRingSlice(
            ActivityDetailLine(activityUsageMinutes(entry.usedMs), label, entry.packageName),
            activitySegmentColor(activityAppIcon(entry.packageName, label, apps)),
            entry.usedMs
        )
    }
    val remaining = breakdown.screenMs - appSlices.sumOf { it.usedMs }
    val slices = buildList {
        addAll(appSlices)
        if (remaining > 0L) add(ActivityRingSlice(ActivityDetailLine("其他用时 ${activityUsageMinutes(remaining)}"), null, remaining))
    }.sortedByDescending { it.usedMs }
    val total = slices.sumOf { it.usedMs }
    if (total <= 0L) return
    val halfGap = if (slices.size > 1) 2.25f else 0f
    val angles = slices.runningFold(0f) { angle, slice -> angle + (360.0 * slice.usedMs / total).toFloat() }
    val onSelect by rememberUpdatedState(onClick)
    val minutes = breakdown.screenMs / 60_000L
    val time = if (minutes == 0L) "<1分" else "${minutes}分"
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val activeSlice = slices.firstOrNull { it.key == selectedSlice }
    // The draw layer grows above the chart without changing its size. Match its outer edge for taps.
    val touchPadding = if (activeSlice == null) 0.dp else diameter * ((ChartPointHighlightScale - 1f) / 2f)
    Box(
        modifier.offset(x = -touchPadding, y = -touchPadding)
            .requiredSize(diameter + touchPadding * 2f)
            .pointerInput(slices, activeSlice, diameter) {
                detectTapGestures { tap ->
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val delta = tap - center
                    // Accept the full Compose touch target, including its minimum-size padding.
                    val slice = if (delta.getDistance() < diameter.toPx() * 0.275f) {
                        activeSlice ?: slices.first()
                    } else {
                        val angle = ((Math.toDegrees(atan2(delta.y.toDouble(), delta.x.toDouble())) + 450.0) % 360.0).toFloat()
                        val index = angles.indexOfLast { it <= angle }.coerceIn(0, slices.lastIndex)
                        slices[index]
                    }
                    onSelect(slice.key, slice.detail)
                }
            }
            .semantics {
                contentDescription = "亮屏 ${activityUsageMinutes(breakdown.screenMs)}"
                activeSlice?.let { stateDescription = it.detail.description }
                customActions = slices.map { slice ->
                    val label = if (slice == activeSlice) "取消选择 ${slice.detail.description}" else slice.detail.description
                    CustomAccessibilityAction(label) {
                        onSelect(slice.key, slice.detail)
                        true
                    }
                }
            }
            .padding(touchPadding),
        contentAlignment = Alignment.Center
    ) {
        slices.forEachIndexed { index, slice ->
            key(slice.key) {
                val selected = slice.key == selectedSlice
                Canvas(Modifier.matchParentSize().zIndex(if (selected) 1f else 0f).chartPointHighlight(selected)) {
                    val stroke = size.minDimension * 0.11f
                    val sweep = angles[index + 1] - angles[index]
                    val inset = minOf(halfGap, sweep / 4f)
                    val start = angles[index] - 90f + inset
                    val visibleSweep = sweep - 2f * inset
                    if (slice.color != null) {
                        drawArc(slice.color, start, visibleSweep, false, Offset(stroke / 2f, stroke / 2f),
                            Size(size.width - stroke, size.height - stroke), style = Stroke(stroke))
                    } else {
                        val ringSlice = Path().apply {
                            arcTo(Rect(Offset.Zero, size), start, visibleSweep, forceMoveTo = true)
                            arcTo(Rect(stroke, stroke, size.width - stroke, size.height - stroke),
                                start + visibleSweep, -visibleSweep, forceMoveTo = false)
                            close()
                        }
                        clipPath(ringSlice) {
                            drawRect(colors.surfaceContainerHighest)
                            drawChartStripes(colors.outline)
                        }
                    }
                }
            }
        }
        Text(time, modifier = Modifier.zIndex(2f), style = MaterialTheme.typography.labelSmall, color = colors.onSurface,
            fontSize = (diameter.value * 0.22f / fontScale).coerceIn(6f, 15f).sp,
            maxLines = 1, softWrap = false)
    }
}

@Composable
private fun activityAppIcon(record: DailyActivityRecord, apps: List<InstalledApp>) =
    activityAppIcon(record.appPackage, record.app, apps)

@Composable
private fun activityAppIcon(
    packageName: String?,
    label: String?,
    apps: List<InstalledApp>
): androidx.compose.ui.graphics.ImageBitmap? {
    return rememberAppIcon(activityAppPackage(packageName, label, apps), 32.dp)
}

private fun activityAppPackage(packageName: String?, label: String?, apps: List<InstalledApp>): String? =
    packageName ?: apps.singleOrNull { it.label == label }?.packageName

private val AdministrativeAddressPrefix = Regex(
    """^(?:[\p{IsHan}]{1,16}?(?:特别行政区|自治区|自治州|街道|省|市|区|县)[\s，,·]*)+"""
)

private fun DailyActivityRecord.locationLabel(
    places: List<ActivityPlace>,
    hiddenWords: List<String> = emptyList()
): String {
    val point = location ?: return "无位置"
    matchActivityPlace(point, places)?.let { return it }
    val name = systemPlaceName ?: return point.display()
    val shortName = shortActivityPlaceName(name, systemFullAddress)
        .replace(AdministrativeAddressPrefix, "").trim().ifEmpty { point.display() }
    if (hiddenWords.none { shortName.contains(it, ignoreCase = true) }) return shortName
    return hiddenWords.fold(shortName) { label, word -> label.replace(word, "", ignoreCase = true) }
        .trim { it.isWhitespace() || it in "-—·、，,：:／/（）()" }
        .ifEmpty { "地址已隐藏" }
}

@Composable
private fun ActivityPresetsSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val changes = remember(context) {
        PurposeGateStore.observeChanges(context) { it == "daily_activity_presets" }.map { PurposeGateStore.customActivityPresets(context) }
    }
    val presets by changes.collectAsStateWithLifecycle(initialValue = PurposeGateStore.customActivityPresets(context))
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    PurposeBottomSheet(title = "活动预设", onDismiss = onDismiss, animateHeight = true) {
        items(presets, key = { it }) { preset ->
            val index = presets.indexOf(preset)
            PreferenceRow(preset, onClick = { editing = preset; name = preset },
                leadingContent = { SymbolBadge(Symbols.Label) },
                trailingContent = {
                    IconButton(onClick = {
                        PurposeGateStore.updateCustomActivityPresets(context) { it - preset }
                        if (editing == preset) { editing = null; name = "" }
                    }) { Symbol(Symbols.Delete, "删除预设") }
                }, index = index, count = presets.size)
        }
        item {
            val value = name.trim()
            val allowed = value.isNotEmpty() && value !in PurposeGateStore.defaultActivityPresets &&
                (value == editing || value !in presets)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("活动名称") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(onClick = {
                    val original = editing
                    PurposeGateStore.updateCustomActivityPresets(context) { list ->
                        if (original == null) list + value else list.map { if (it == original) value else it }
                    }
                    editing = null
                    name = ""
                }, enabled = allowed) {
                    Text(if (editing == null) "添加预设" else "保存名称")
                }
                if (editing != null) TextButton(onClick = { editing = null; name = "" }) { Text("取消改名") }
            }
        }
    }
}

@Composable
private fun ActivityPlacesSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val changes = remember(context) {
        PurposeGateStore.observeChanges(context) { it == "activity_places" }.map { PurposeGateStore.activityPlaces(context) }
    }
    val places by changes.collectAsStateWithLifecycle(initialValue = PurposeGateStore.activityPlaces(context))
    val activity = androidx.activity.compose.LocalActivity.current
    PurposeBottomSheet(title = "常用地点", onDismiss = onDismiss) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                places.forEachIndexed { index, place ->
                    PreferenceRow(
                        place.name,
                        onClick = { activity?.let { PageActivity.openPlaceEditor(it, place.id) } },
                        leadingContent = { SymbolBadge(Symbols.Flag) },
                        supportingContent = { Text("识别半径 ${place.radiusMeters} 米") },
                        trailingContent = {
                            IconButton(onClick = {
                                PurposeGateStore.updateActivityPlaces(context) { list ->
                                    list.filter { it.id != place.id }
                                }
                            }) { Symbol(Symbols.Delete, "删除地点") }
                        },
                        index = index,
                        count = places.size
                    )
                }
            }
        }
        item {
            Button(
                onClick = { activity?.let { PageActivity.openPlaceEditor(it, 0L) } },
                enabled = activity != null,
                modifier = Modifier.fillMaxWidth()
            ) { Text("在地图上添加地点") }
        }
    }
}

@Composable
internal fun ActivityLocationTestSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    fun runCheck() {
        if (running) return
        running = true
        result = emptyList()
        scope.launch {
            try {
                val point = currentActivityLocation(context)
                result = if (point == null) {
                    listOf("定位结果" to "未获取到坐标，请检查系统定位和位置权限。")
                } else {
                    val preset = matchActivityPlace(point, PurposeGateStore.activityPlaces(context))
                    val systemName = lookupActivityPlace(context, point)
                    listOf(
                        "当前坐标" to point.display(),
                        "常用地点" to (preset ?: "未匹配"),
                        "地图地名" to (systemName?.shortName ?: "未查到"),
                        "看板显示" to (preset ?: systemName?.shortName ?: point.display())
                    )
                }
            } finally {
                running = false
            }
        }
    }
    PurposeBottomSheet(title = "地点识别测试", onDismiss = onDismiss, animateHeight = true) {
        items(result, key = { it.first }) { (title, value) ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Text(value, style = MaterialTheme.typography.bodyMedium)
            }
        }
        item {
            Button(
                onClick = {
                    if (hasActivityLocationPermission(context)) runCheck()
                    else result = listOf("位置权限" to "请在「权限与配置」中开启位置权限。")
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !running
            ) { Text(if (running) "正在定位和查询…" else if (result.isEmpty()) "测试当前位置" else "重新测试") }
        }
    }
}
