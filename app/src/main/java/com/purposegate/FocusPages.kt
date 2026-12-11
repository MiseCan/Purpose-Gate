@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.purposegate

import androidx.compose.foundation.clickable

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

@Composable
internal fun DashboardPage(
    navigate: (Page) -> Unit,
    chartBackdrop: Modifier,
    onLayoutBack: (() -> Unit)? = null
) {
    val model = LocalPurposeGateViewModel.current
    val uiState by model.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var dashboardOrder by remember(context) { mutableStateOf(PurposeGateStore.dashboardOrder(context)) }
    var hiddenSections by remember(context) { mutableStateOf(PurposeGateStore.hiddenDashboardSections(context)) }
    var cardOrder by remember(context) { mutableStateOf(PurposeGateStore.dashboardCardOrder(context)) }
    var compactCards by remember(context) { mutableStateOf(PurposeGateStore.compactDashboardCards(context)) }
    var cardRows by remember(context) { mutableStateOf(PurposeGateStore.dashboardCardRows(context)) }
    val editingLayout = onLayoutBack != null
    LifecycleResumeEffect(context) {
        dashboardOrder = PurposeGateStore.dashboardOrder(context)
        hiddenSections = PurposeGateStore.hiddenDashboardSections(context)
        cardOrder = PurposeGateStore.dashboardCardOrder(context)
        compactCards = PurposeGateStore.compactDashboardCards(context)
        cardRows = PurposeGateStore.dashboardCardRows(context)
        onPauseOrDispose { }
    }
    val apps = uiState.apps
    var statsPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var showTodaySessions by rememberSaveable { mutableStateOf(false) }
    val selected = uiState.selected
    val history = uiState.appUsageHistory
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var systemUsage by remember { mutableStateOf(DashboardUsage()) }
    LaunchedEffect(model, lifecycle, uiState.usageAccess, selected.isEmpty()) {
        systemUsage = DashboardUsage()
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                if (uiState.usageAccess && selected.isNotEmpty()) systemUsage = model.loadDashboardUsage()
                delay(60_000L)
                model.refresh()
            }
        }
    }
    val rows = remember(apps, selected, systemUsage.today) {
        apps.orEmpty().filter { it.packageName in selected }
            .sortedByDescending { systemUsage.today?.get(it.packageName) ?: 0L }
    }
    val totalToday = systemUsage.today?.let { usage -> selected.sumOf { usage[it] ?: 0L } }
    val serviceEnabled = uiState.serviceEnabled
    var showBedtimeHistory by rememberSaveable { mutableStateOf(false) }

    val candidates = dashboardOrder.filterNot { it in hiddenSections }.flatMap { section ->
        if (section == DashboardSection.USAGE && rows.isNotEmpty()) {
            rows.map { DashboardGridCard(section, it) }
        } else listOf(DashboardGridCard(section))
    }
    val candidatesByKey = candidates.associateBy { it.key }
    val savedCards = cardOrder.flatMap { key ->
        val card = candidatesByKey[key]
        when {
            card != null -> listOf(card)
            key == DashboardSection.USAGE.name -> candidates.filter {
                it.section == DashboardSection.USAGE && it.key !in cardOrder
            }
            else -> emptyList()
        }
    }
    val cards = (savedCards + candidates).distinctBy { it.key }
    val gridState = rememberLazyStaggeredGridState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = chartBackdrop.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            PurposeTopBar(if (editingLayout) "调整布局" else "看板", scrollBehavior, gridState, onLayoutBack) {
                if (!editingLayout) {
                    PurposeTopBarButton(onClick = { navigate(Page.SETTINGS) }) {
                        Icon(Icons.Default.Settings, "设置", Modifier.size(24.dp))
                    }
                }
            }
        }
    ) { padding ->
        DashboardGrid(
            state = gridState,
            cards = cards,
            compactCards = compactCards,
            cardRows = cardRows,
            editing = editingLayout,
            modifier = Modifier.fillMaxSize().consumeWindowInsets(padding),
            padding = floatingBarListPadding(padding, contentPadding),
            onOpenSettings = { if (onLayoutBack != null) onLayoutBack() else navigate(Page.DASHBOARD_SETTINGS) },
            onMove = { from, to ->
                val visible = cards.map { it.key }.toMutableList()
                val fromIndex = visible.indexOf(from)
                val toIndex = visible.indexOf(to)
                if (fromIndex >= 0 && toIndex >= 0 && fromIndex != toIndex) {
                    visible.add(toIndex, visible.removeAt(fromIndex))
                    val movingKeys = visible.toSet()
                    val newOrder = visible.iterator()
                    cardOrder = (cardOrder + candidates.map { it.key }).distinct().map {
                        if (it in movingKeys) newOrder.next() else it
                    }
                    PurposeGateStore.setDashboardCardOrder(context, cardOrder)
                }
            },
            onResize = { card, compact, rows ->
                compactCards = if (compact) compactCards + card else compactCards - card
                cardRows = cardRows + (card to rows)
                PurposeGateStore.setDashboardCardSizes(context, compactCards, cardRows)
            }
        ) { card, viewport ->
            when (card.section) {
                DashboardSection.SUMMARY ->
                    DashboardSummary(totalToday, serviceEnabled, uiState.usageAccess, viewport) { navigate(Page.CHECKS) }
                DashboardSection.ACTIVITY -> DailyActivityCard(viewport)
                DashboardSection.LEDGER -> LedgerDashboardCard(viewport)
                DashboardSection.BEDTIME ->
                    BedtimeMonthCard(
                        uiState.bedtimeToday, uiState.bedtimeDays, uiState.bedtimePending,
                        Modifier.fillMaxWidth().clickable(onClickLabel = "查看睡前月历历史") { showBedtimeHistory = true },
                        failedDays = (1..uiState.bedtimeToday.lengthOfMonth()).filter {
                            uiState.bedtimeToday.withDayOfMonth(it).toString() in uiState.bedtimeFailures
                        }.toSet(),
                        viewport = viewport
                    )
                DashboardSection.USAGE -> {
                    val app = card.app
                    when {
                        app != null -> AppUsageCard(
                            app, history[app.packageName] ?: AppUsageHistory(),
                            todayUsedMs = systemUsage.today?.getOrDefault(app.packageName, 0L),
                            previousUsageMs = systemUsage.previousDays.values.map { it[app.packageName] ?: 0L },
                            onShowHistory = {
                                showTodaySessions = false
                                statsPackage = app.packageName
                            },
                            onShowSessions = {
                                showTodaySessions = true
                                statsPackage = app.packageName
                            },
                            selected = statsPackage == app.packageName,
                            viewport = viewport
                        )
                        selected.isNotEmpty() && apps == null ->
                            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                LoadingIndicator()
                            }
                        else -> InfoSurface(Symbols.Apps, "没有可显示的管控应用") { navigate(Page.APP_CONTROL) }
                    }
                }
            }
        }
    }
    if (showBedtimeHistory) {
        BedtimeHistorySheet(uiState.bedtimeToday, uiState.bedtimeConfirmations, uiState.bedtimeFailures) { showBedtimeHistory = false }
    }
    rows.firstOrNull { it.packageName == statsPackage }?.let { app ->
        val stats = history[app.packageName] ?: AppUsageHistory()
        AppUsageDetailsSheet(
            app = app,
            history = stats,
            systemUsage = systemUsage,
            today = uiState.bedtimeToday,
            showSessions = showTodaySessions,
            onShowSessions = { showTodaySessions = it },
            onDismiss = { statsPackage = null }
        )
    }
}

@Composable
private fun DashboardSummary(
    usedMs: Long?, serviceEnabled: Boolean, usageAccess: Boolean,
    viewport: DashboardCardViewport, onPermissions: () -> Unit
) {
    val dense = viewport.short || viewport.narrow
    val missing = !usageAccess || !serviceEnabled
    Card(
        modifier = Modifier.fillMaxWidth().then(
            if (missing) Modifier.clickable(onClickLabel = "查看权限") { onPermissions() } else Modifier
        ),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.fillMaxWidth().padding(viewport.padding), verticalArrangement = Arrangement.spacedBy(viewport.spacing)) {
            DashboardCardTitle(
                if (dense) "管控用量" else "今日管控应用使用",
                dense = dense,
                leadingContent = { Symbol(Symbols.Timer, tint = MaterialTheme.colorScheme.primary, size = if (dense) 18.sp else 24.sp) }
            )
            val status = when {
                !usageAccess -> "缺少用量权限"
                !serviceEnabled -> "无障碍未开启"
                else -> "管控中"
            }
            Text(
                if (viewport.short && usedMs == null) status else usedMs?.let { formatUsageDuration(it) } ?: "—",
                style = when {
                    viewport.short -> MaterialTheme.typography.titleSmall
                    dense -> MaterialTheme.typography.titleLarge
                    else -> MaterialTheme.typography.headlineLarge
                },
                maxLines = 1
            )
            if (!viewport.short) {
                if (missing && viewport.heightBudget >= 164.dp) {
                    FilledTonalButton(onClick = onPermissions) { Text(if (dense) "管理权限" else status) }
                } else {
                    Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}


@Composable
internal fun RulesPage(onBack: () -> Unit, onEditRule: (String?) -> Unit) {
    val model = LocalPurposeGateViewModel.current
    val uiState by model.uiState.collectAsStateWithLifecycle()
    val apps = uiState.apps?.filter { it.packageName in uiState.selected }
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = { PurposeTopBar("专注规则", scrollBehavior, listState, onBack) }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().consumeWindowInsets(padding),
            state = listState, contentPadding = floatingBarListPadding(padding, contentPadding),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            item {
                Column(Modifier.padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    EntryCard(Symbols.Tune, "全局规则", "设置所有未单独配置应用的默认规则", onClick = { onEditRule(null) })
                    SectionHeader("按应用设置边界", "可继续使用全局规则，也可为应用单独设置")
                }
            }
            if (apps == null) item {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
            }
            if (apps?.isEmpty() == true) item {
                IllustratedState(Symbols.Apps, "先选择管控应用", "返回设置，在“管控应用”中添加。")
            }
            itemsIndexed(apps.orEmpty(), key = { _, app -> app.packageName }) { index, app ->
                val hasOwnRule = app.packageName in uiState.ownRules
                PreferenceRow(
                    title = app.label,
                    onClick = { onEditRule(app.packageName) },
                    leadingContent = { InstalledAppIcon(app, 40.dp) },
                    supportingContent = {
                        if (hasOwnRule) {
                            val rule = uiState.ruleFor(app.packageName)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                RuleSummary("单独设置")
                                RuleSummary("进入后 ${rule.entryPromptDelaySeconds.formatRuleSeconds()} 秒提醒")
                                RuleSummary("确认 ${rule.confirmDelaySeconds.formatRuleSeconds()} 秒")
                                RuleSummary("跳过 ${rule.skipDelaySeconds.formatRuleSeconds()} 秒")
                                RuleSummary("退出保留 ${rule.sessionRetentionSeconds.formatRuleSeconds()} 秒")
                            }
                        } else {
                            Text("使用全局")
                        }
                    },
                    index = index,
                    count = apps.orEmpty().size
                )
            }
        }
    }
}

@Composable
private fun RuleSummary(text: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
    ) {
        Text(text, Modifier.padding(horizontal = 8.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun RuleEditorPage(packageName: String?, onBack: () -> Unit) {
    val model = LocalPurposeGateViewModel.current
    val uiState by model.uiState.collectAsStateWithLifecycle()
    val app = uiState.apps?.firstOrNull { it.packageName == packageName }
    val isGlobal = packageName == null
    val useGlobal = !isGlobal && packageName !in uiState.ownRules
    val rule = if (packageName == null) uiState.globalRule else uiState.ruleFor(packageName)
    val editable = !useGlobal
    val defaults = AppFocusRule()

    fun saveChange(change: AppFocusRule.() -> AppFocusRule) {
        val state = model.uiState.value
        val current = if (packageName == null) state.globalRule else state.ruleFor(packageName)
        model.saveRule(packageName, current.change())
    }
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = { PurposeTopBar(if (packageName == null) "全局规则" else app?.label ?: "应用规则", scrollBehavior, listState, onBack) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().consumeWindowInsets(padding).imePadding(),
            state = listState, contentPadding = floatingBarListPadding(padding, contentPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (packageName != null) item {
                SwitchRow(Symbols.Tune, "使用全局规则", "关闭后可为这个应用单独设置", useGlobal) { inherit ->
                    model.saveRule(packageName, if (inherit) null else model.uiState.value.globalRule)
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    RuleNumber(Symbols.Timer, "进入后多久弹窗", "默认 60 秒，0 为立即提醒", "秒",
                        0..MAX_ENTRY_PROMPT_DELAY_SECONDS,
                        rule.entryPromptDelaySeconds.formatRuleSeconds(),
                        { seconds -> saveChange { copy(entryPromptDelaySeconds = seconds) } }, enabled = editable, index = 0, count = 4)
                    RuleNumber(Symbols.PauseCircle, "确认等待", "默认3秒；弹窗出现后开始，0=无需等待", "秒", 0..60,
                        rule.confirmDelaySeconds.formatRuleSeconds(), { seconds -> saveChange { copy(confirmDelaySeconds = seconds) } },
                        enabled = editable, index = 1, count = 4)
                    RuleNumber(Symbols.SkipNext, "跳过等待", "默认6秒；与确认同时开始，0=无需等待", "秒", 0..60,
                        rule.skipDelaySeconds.formatRuleSeconds(), { seconds -> saveChange { copy(skipDelaySeconds = seconds) } },
                        enabled = editable, index = 2, count = 4)
                    RuleNumber(Symbols.Schedule, "退出后保留时间", "保留确认窗与会话；0=退出即结束", "秒", 0..3600,
                        rule.sessionRetentionSeconds.formatRuleSeconds(), { seconds -> saveChange { copy(sessionRetentionSeconds = seconds) } },
                        enabled = editable, index = 3, count = 4)
                }
            }

            item {
                SwitchRow(Symbols.SkipNext, "允许跳过", "关闭后必须确认目的或计时",
                    rule.allowSkip, enabled = editable) { enabled ->
                    saveChange { copy(allowSkip = enabled) }
                }
            }
            item {
                ExpressiveTonalButton(
                    onClick = { model.saveRule(packageName, defaults) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = editable && rule != defaults
                ) { Text("重置默认值") }
            }
        }
    }
}

@Composable
private fun RuleNumber(
    codePoint: Int,
    label: String,
    hint: String,
    unit: String,
    range: IntRange,
    value: String,
    onChange: (Double) -> Unit,
    enabled: Boolean,
    index: Int,
    count: Int
) {
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    OptionRow(
        codePoint, label, "$value $unit",
        onClick = { draft = value },
        subtitle = hint,
        enabled = enabled,
        index = index,
        count = count
    )
    val input = draft
    if (input != null) {
        val parsed = parseRuleSeconds(input, range.last)
        PurposeBottomSheet(title = label, onDismiss = { draft = null }) { close ->
            item {
                TextField(
                    value = input,
                    onValueChange = { draft = it },
                    label = { Text("时长") },
                    suffix = { Text(unit) },
                    supportingText = {
                        Text("范围 ${range.first}–${range.last} $unit，最多一位小数")
                    },
                    isError = input.isNotEmpty() && parsed == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                Button(
                    onClick = {
                        val seconds = parsed ?: return@Button
                        onChange(seconds)
                        close()
                    },
                    enabled = parsed != null,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("确定") }
            }
        }
    }
}

/** A quiet, spring-like breath motif. No raster assets or fixed colors. */
@Composable
internal fun PauseBreath(seconds: Int) {
    val transition = rememberInfiniteTransition(label = "breath")
    val scale by transition.animateFloat(0.82f, 1f,
        infiniteRepeatable(tween(2500), RepeatMode.Reverse), label = "breath size")
    val color = MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxWidth().height(144.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(132.dp).scale(scale)) { drawCircle(color.copy(alpha = .1f)); drawCircle(color.copy(alpha = .45f), style = Stroke(3.dp.toPx())) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (seconds > 0) "$seconds" else "准备好了", style = if (seconds > 0) MaterialTheme.typography.displayMedium else MaterialTheme.typography.titleLarge)
            Text("慢一点，呼吸一下", style = MaterialTheme.typography.labelMedium)
        }
    }
}
