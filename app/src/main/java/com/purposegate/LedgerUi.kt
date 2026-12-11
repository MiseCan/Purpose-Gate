@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.purposegate

import android.content.Context
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.border
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material3.ListItemDefaults
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun <T> observeLedger(read: (Context) -> T): T {
    val context = LocalContext.current
    val flow = remember(context, read) { PurposeGateStore.observeChanges(context, ledger = true).map { read(context) } }
    return flow.collectAsStateWithLifecycle(initialValue = remember(context, read) { read(context) }).value
}

@Composable
private fun observeLedgerRows(): List<LedgerEntry>? {
    val context = LocalContext.current
    val flow = remember(context) {
        PurposeGateStore.observeChanges(context, ledger = true) { it == HistoryRows.Kind.LEDGER.revisionKey }
            .map { PurposeGateStore.ledgerEntries(context) }
            .flowOn(Dispatchers.IO)
    }
    return flow.collectAsStateWithLifecycle(initialValue = null).value
}

@Composable
internal fun LedgerSettingsPage(onBack: () -> Unit, navigate: (Page) -> Unit) {
    val context = LocalContext.current
    val enabled = observeLedger(::ledgerEnabled)
    val ignoreUncertain = observeLedger(::ignoreUncertainLedgerEntries)
    val excluded = observeLedger { PurposeGateStore.excludedLedgerApps(it) }
    val excludedContent = observeLedger { PurposeGateStore.excludedLedgerContent(it) }
    val mergeSeconds = observeLedger(::ledgerMergeSeconds)
    val presetCount by produceState(0, context, observeLedger(::ledgerPlatformPresets)) {
        value = withContext(Dispatchers.IO) {
            AppPickerCache.load(context, AppPickerCache.ListType.PLATFORM)
                .count { it.packageName in ledgerPlatformPresets(context) }
        }
    }
    val pickPresets = rememberAppPickerLauncher { result ->
        setLedgerPlatformPresets(context, result.packages)
    }
    var showContentBlacklist by rememberSaveable { mutableStateOf(false) }
    val state = rememberLazyListState()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { PurposeTopBar("收支", scroll, state, onBack) }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().consumeWindowInsets(padding), state = state,
            contentPadding = floatingBarListPadding(padding, contentPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                SwitchRow(Symbols.ShoppingBag, "通知记账", null, enabled) {
                    PurposeGateStore.ledgerPrefs(context).edit().putBoolean("enabled", it).apply()
                }
            }
            item(key = "ledger_filters") {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SectionHeader("通知识别")
                    SwitchRow(Symbols.Check, "忽略疑似交易", "金额或收支方向不明确时跳过，不提醒",
                        ignoreUncertain, enabled = enabled, index = 0, count = 3) {
                        PurposeGateStore.ledgerPrefs(context).edit().putBoolean(LedgerIgnoreUncertainKey, it).apply()
                    }
                    EntryCard(Symbols.Apps, "通知应用黑名单", "已排除 " + excluded.size + " 个应用",
                        onClick = { navigate(Page.LEDGER_APPS) }, enabled = enabled, index = 1, count = 3)
                    EntryCard(Symbols.Notifications, "通知内容黑名单",
                        if (excludedContent.isEmpty()) "跳过包含指定内容的通知" else "已设置 ${excludedContent.size} 条",
                        onClick = { showContentBlacklist = true }, enabled = enabled, index = 2, count = 3)
                }
            }
            item(key = "ledger_organization") {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SectionHeader("账单整理")
                    StepSliderRow("账单合并窗口", LedgerMergeSeconds, mergeSeconds, enabled,
                        index = 0, count = 2) { seconds ->
                        PurposeGateStore.ledgerPrefs(context).edit().putInt(LedgerMergeSecondsKey, seconds).apply()
                    }
                    EntryCard(Symbols.Apps, "交易平台预设", "已选 $presetCount 个应用",
                        onClick = {
                            pickPresets.launch(AppPickerRequest(AppPickerMode.PLATFORM_PRESETS, "交易平台预设",
                                selected = ledgerPlatformPresets(context)))
                        }, enabled = enabled, index = 1, count = 2)
                }
            }
            item(key = "feature_logic") { FeatureLogicCard(LedgerLogic) }
        }
    }
    if (enabled && showContentBlacklist) {
        var text by rememberSaveable { mutableStateOf(excludedContent.sorted().joinToString("\n")) }
        PurposeBottomSheet(title = "通知内容黑名单", onDismiss = { showContentBlacklist = false }) { close ->
            item {
                OutlinedTextField(
                    text, { text = it }, label = { Text("每行一个词或短语") },
                    supportingText = { Text("通知包含任意一项时，跳过收支判断。") },
                    minLines = 3, maxLines = 6, modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                Button(onClick = {
                    PurposeGateStore.setExcludedLedgerContent(context, text)
                    close()
                }, modifier = Modifier.fillMaxWidth()) { Text("保存") }
            }
        }
    }
}

private val LedgerTime = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private fun LedgerEntry.timeLabel() = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(LedgerTime)

private fun LedgerEntry.subtitle(source: String): String =
    listOfNotNull(
        timeLabel(),
        expensePurpose?.label?.takeIf { direction == LedgerDirection.EXPENSE },
        source
    ).joinToString(" · ")

@Composable
internal fun LedgerDashboardCard(viewport: DashboardCardViewport) {
    val context = LocalContext.current
    val rows = observeLedgerRows().orEmpty()
    val zone = ZoneId.systemDefault()
    var today by remember { mutableStateOf(LocalDate.now(zone)) }
    LifecycleResumeEffect(zone) {
        today = LocalDate.now(zone)
        onPauseOrDispose { }
    }
    val totalsByDay = remember(rows, zone) {
        val linked = rows.filterNot { it.ignored }.mapNotNull { it.linkedId }.toSet()
        rows.filter {
            !it.needsReview && !it.ignored && it.linkedId == null && it.id !in linked &&
                !it.legacyExcluded && it.currency == LedgerCurrency
        }.groupBy { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
            .mapValues { (_, entries) ->
                LedgerDayTotals(
                    income = entries.filter { it.direction == LedgerDirection.INCOME }
                        .sumOf { it.amount ?: BigDecimal.ZERO },
                    expense = entries.filter { it.direction == LedgerDirection.EXPENSE }
                        .sumOf { it.amount ?: BigDecimal.ZERO }
                )
            }
    }
    val todayTotals = totalsByDay[today]
    val previewCount = viewport.visibleRows(148.dp, 30.dp, if (viewport.naturalHeight) 0 else 6)
    val dense = viewport.short || viewport.narrow
    val reviewCount = rows.count { it.needsReview }
    var open by rememberSaveable { mutableStateOf(false) }
    var reviewId by rememberSaveable { mutableStateOf<String?>(null) }
    var addEntry by rememberSaveable { mutableStateOf(false) }
    Card(onClick = { open = true }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(viewport.padding), verticalArrangement = Arrangement.spacedBy(viewport.spacing)) {
            DashboardCardTitle(
                "收支",
                dense = dense,
                leadingContent = { Symbol(Symbols.ShoppingBag, size = if (dense) 18.sp else 24.sp) },
                trailingContent = {
                    FilledTonalIconButton(
                        onClick = { addEntry = true },
                        modifier = Modifier.size(with(LocalDensity.current) { 24.sp.toDp() })
                    ) {
                        Symbol(Symbols.Add, contentDescription = "手动添加收支", size = 16.sp)
                    }
                }
            )
            if (todayTotals == null) {
                Text(
                    if (viewport.short && reviewCount > 0) "待核对 $reviewCount 笔" else "今天还没有入账记录",
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            } else {
                LedgerTotalsSummary("今日", todayTotals, dense = dense)
            }
            if (!viewport.short && reviewCount > 0 && viewport.heightBudget >= 140.dp) {
                Text("待核对 $reviewCount 笔", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            if (previewCount > 0) {
                val recent = remember(rows, today, zone, previewCount) {
                    rows.asSequence().filter { !it.ignored && !it.needsReview && !it.legacyExcluded &&
                        Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() == today }
                        .sortedByDescending { it.at }.take(previewCount).toList()
                }
                if (recent.isNotEmpty()) HorizontalDivider()
                recent.forEach { entry ->
                    Row(
                        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val app = entry.platformApp ?: entry.displayAccountApp(context) ?: entry.sources.firstOrNull()?.app
                        val appLabel = app?.let(context::appDisplayName)
                            ?: entry.platformLabel() ?: "未识别应用"
                        val icon = rememberAppIcon(app, 24.dp)
                        val direction = entry.direction
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (icon != null) Image(icon, appLabel, Modifier.size(24.dp).clip(CircleShape))
                            else Symbol(Symbols.Apps, appLabel, size = 20.sp, modifier = Modifier.size(24.dp))
                            if (direction == LedgerDirection.EXPENSE) {
                                entry.expensePurpose?.let { purpose ->
                                    Surface(
                                        modifier = Modifier.size(24.dp),
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            LedgerPurposeIcon(purpose, 14.dp, contentDescription = purpose.label)
                                        }
                                    }
                                }
                            }
                        }
                        if (direction != null) {
                            LedgerDirectionAmount(direction, entry.amountLabel(), MaterialTheme.typography.labelMedium)
                        } else {
                            Text(entry.amountLabel(), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
    if (addEntry) ManualLedgerEntrySheet { addEntry = false }
    if (open) {
        val allDays = remember(rows, zone) {
            rows.filterNot { it.ignored }.sortedByDescending { it.at }
                .groupBy { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
        }
        DashboardHistorySheet(today, allDays.keys.minOrNull(), onDismiss = { open = false; reviewId = null }) { window, navigate ->
            val days = allDays.filterKeys { it in window }
            if (window.period != DashboardDetailPeriod.TODAY) {
                item {
                    val totals = totalsByDay.filterKeys { it in window }
                    val income = totals.values.sumOf { it.income }
                    val expense = totals.values.sumOf { it.expense }
                    val buckets = window.buckets()
                    val bucketTotals = buckets.map { bucket ->
                        val entries = totals.filterKeys { it in bucket }.values
                        LedgerDayTotals(entries.sumOf { it.income }, entries.sumOf { it.expense })
                    }
                    fun bucketLabel(index: Int): String {
                        val bucket = buckets[index]
                        return when (window.period) {
                            DashboardDetailPeriod.WEEK -> "周${bucket.label}  ${DashboardDetailPeriod.TODAY.title(bucket.start)}"
                            DashboardDetailPeriod.MONTH -> "${bucket.start.monthValue}月${bucket.label}日"
                            else -> bucket.label
                        }
                    }
                    val drillPeriod = when (window.period) {
                        DashboardDetailPeriod.WEEK -> DashboardDetailPeriod.TODAY
                        DashboardDetailPeriod.MONTH -> DashboardDetailPeriod.WEEK
                        else -> DashboardDetailPeriod.MONTH
                    }
                    HistoryBarChart(
                        buckets.map { it.label },
                        listOf(
                            HistorySeries("收入", ledgerDirectionColor(LedgerDirection.INCOME), bucketTotals.map { it.income.toDouble() }),
                            HistorySeries("支出", ledgerDirectionColor(LedgerDirection.EXPENSE), bucketTotals.map { it.expense.toDouble() })
                        ),
                        abovePlot = { index ->
                            LedgerTotalsSummary(
                                index?.let(::bucketLabel) ?: window.period.title(window.start),
                                index?.let(bucketTotals::get) ?: LedgerDayTotals(income, expense)
                            )
                        },
                        onLongPressBar = { index -> navigate(drillPeriod, buckets[index].start) },
                        longPressBarLabel = "查看${drillPeriod.label}明细",
                        selectedDetail = { index ->
                            val values = bucketTotals[index]
                            "${bucketLabel(index)}，净额 ${ledgerMoney(values.income - values.expense)}，" +
                                "收入 ${ledgerMoney(values.income)}，支出 ${ledgerMoney(values.expense)}"
                        }
                    )
                }
            } else {
                if (days.isEmpty()) item { Text("所选时段没有收支记录") }
                items(days.entries.toList(), key = { it.key.toString() }) { (day, entries) ->
                    val totals = totalsByDay[day] ?: LedgerDayTotals()
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LedgerTotalsSummary(DashboardDetailPeriod.TODAY.title(day), totals)
                        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                            entries.forEachIndexed { index, row ->
                                val source = row.platformLabel()?.takeIf(String::isNotEmpty)
                                    ?: row.sourceLabel(context)
                                val title = row.statusLabel(rows) + " " + row.amountLabel()
                                val theme = MaterialTheme.colorScheme
                                val tint = if (row.refund) null else when (row.direction) {
                                    LedgerDirection.INCOME -> theme.primaryContainer
                                    LedgerDirection.EXPENSE -> theme.errorContainer
                                    else -> null
                                }
                                val colors = if (tint == null) preferenceRowColors() else ListItemDefaults.segmentedColors(
                                    containerColor = lerp(theme.surfaceContainer, tint, .12f),
                                    contentColor = theme.onSurface,
                                    supportingContentColor = theme.onSurfaceVariant
                                )
                                PreferenceRow(title, onClick = { reviewId = row.id },
                                    leadingContent = { LedgerSourceIcons(row.sources, row.platformApp, row.displayAccountApp(context)) },
                                    supportingContent = { Text(row.subtitle(source)) },
                                    index = index, count = entries.size, colors = colors)
                            }
                        }
                    }
                }
            }
        }
        reviewId?.let { id -> LedgerReviewSheet(id) { reviewId = null } }
    }
}

private data class LedgerDayTotals(
    val income: BigDecimal = BigDecimal.ZERO,
    val expense: BigDecimal = BigDecimal.ZERO
)

@Composable
private fun LedgerTotalsSummary(time: String, totals: LedgerDayTotals, dense: Boolean = false) {
    val typography = MaterialTheme.typography
    val amountStyle = if (dense) typography.labelSmall else typography.bodySmall
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(time, style = amountStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("净额 " + ledgerMoney(totals.income - totals.expense),
                modifier = Modifier.weight(1f, fill = false), style = if (dense) typography.labelMedium else typography.titleSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LedgerDirectionAmount(LedgerDirection.INCOME, ledgerMoney(totals.income), amountStyle, Modifier.weight(1f))
            LedgerDirectionAmount(LedgerDirection.EXPENSE, ledgerMoney(totals.expense), amountStyle, Modifier.weight(1f))
        }
    }
}

@Composable
private fun LedgerDirectionAmount(
    direction: LedgerDirection, amount: String, style: TextStyle, modifier: Modifier = Modifier
) {
    val tint = ledgerDirectionColor(direction)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painterResource(R.drawable.ic_ledger_coin),
            contentDescription = direction.label,
            modifier = Modifier.size(18.dp),
            tint = tint
        )
        Text(amount, style = style, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ledgerDirectionColor(direction: LedgerDirection): Color = when (direction) {
    LedgerDirection.INCOME -> if (MaterialTheme.colorScheme.surface.luminance() < .5f) {
        Color(0xFF8CD8A2)
    } else {
        Color(0xFF216738)
    }
    LedgerDirection.EXPENSE -> MaterialTheme.colorScheme.error
}

private fun ledgerMoney(amount: BigDecimal): String = "¥" + amount.setScale(2).toPlainString()

@Composable
private fun LedgerSourceIcons(sources: List<LedgerSource>, platformApp: String?, accountApp: String? = null) {
    val context = LocalContext.current
    val apps = remember(context, sources, platformApp, accountApp) {
        if (accountApp != null && accountApp != platformApp) {
            listOfNotNull(accountApp, platformApp ?: sources.firstOrNull { it.app != accountApp }?.app)
        } else if (platformApp == null) {
            sources.map { it.app }.distinct().take(2)
        } else {
            val otherSources = sources.filterNot { it.app == platformApp }
            val source = otherSources.firstOrNull { it.isBankNotificationSource(context) }
                ?: otherSources.firstOrNull()
            listOfNotNull(source?.app, platformApp)
        }
    }
    val iconSize = if (apps.size == 1) 40.dp else 28.dp
    val icons = apps.map { app -> key(app) { rememberAppIcon(app, iconSize) } }
    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
        apps.forEachIndexed { index, app ->
            val position = when {
                apps.size == 1 -> Alignment.Center
                index == 0 -> Alignment.CenterStart
                else -> Alignment.CenterEnd
            }
            val modifier = Modifier.align(position).size(iconSize).clip(CircleShape)
            val icon = icons[index]
            if (icon == null) {
                Box(modifier, contentAlignment = Alignment.Center) { Symbol(Symbols.Apps) }
            } else {
                Image(
                    bitmap = icon,
                    contentDescription = sources.firstOrNull { it.app == app }?.label ?: context.appDisplayName(app),
                    modifier = modifier,
                    contentScale = ContentScale.Crop
                )
            }
        }
    }
}

private fun LedgerEntry.sourceLabel(context: Context) =
    sources.map { it.label ?: context.appDisplayName(it.app) }.distinct().joinToString("、")

private fun LedgerEntry.statusLabel(rows: List<LedgerEntry>): String {
    reviewReason()?.let { return it }
    val incomingLink = rows.firstOrNull { !it.ignored && it.linkedId == id }
    return when {
        refund && linkedId != null -> "退款 · 已关联"
        possibleRefundMatches(rows).isNotEmpty() -> "疑似退款匹配"
        refund -> "退款 · 未匹配原付款"
        incomingLink?.refund == true -> "支出 · 已匹配退款"
        linkedId != null || incomingLink != null -> "账户内变动"
        legacyExcluded -> "历史记录"
        else -> direction?.label.orEmpty()
    }
}

@Composable
private fun ManualLedgerEntrySheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var amount by rememberSaveable { mutableStateOf("") }
    var platformApp by rememberSaveable { mutableStateOf<String?>(null) }
    var accountApp by rememberSaveable { mutableStateOf<String?>(null) }
    var expensePurpose by rememberSaveable { mutableStateOf<LedgerExpensePurpose?>(null) }
    var pickPlatform by rememberSaveable { mutableStateOf(false) }
    var pickAccount by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val validAmount = normalizedAmount(amount) != null
    PurposeBottomSheet(title = "手动添加收支", onDismiss = onDismiss, animateHeight = true) { close ->
        item {
            LedgerAmountAndPlatformFields(amount, { amount = it }, enabled = !saving) {
                LedgerPlatformIcon(platformApp, platformApp?.let(context::appDisplayName), enabled = !saving) {
                    pickPlatform = true
                }
                LedgerPlatformIcon(accountApp, accountApp?.let(context::appDisplayName),
                    enabled = !saving, field = "支出账户", placeholder = Symbols.AccountBalance) { pickAccount = true }
            }
        }
        item {
            LedgerExpensePurposeRow(expensePurpose, enabled = !saving) { expensePurpose = it }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (failed) Text("未能保存，请重试。", color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LedgerDirection.entries.forEach { direction ->
                        Button(
                            onClick = {
                                saving = true
                                failed = false
                                val amountText = amount
                                val chosenApp = platformApp
                                val chosenAccount = accountApp
                                val chosenPurpose = expensePurpose
                                scope.launch {
                                    val saved = withContext(Dispatchers.IO) {
                                        PurposeGateStore.addManualLedgerEntry(
                                            context, amountText, direction, chosenApp, chosenAccount, chosenPurpose
                                        )
                                    }
                                    saving = false
                                    failed = !saved
                                    if (saved) close()
                                }
                            },
                            enabled = validAmount && !saving,
                            modifier = Modifier.weight(1f)
                        ) { Text("计为${direction.label}") }
                    }
                }
            }
        }
    }
    if (pickPlatform) LedgerPlatformPicker(emptyList(), platformApp, onDismiss = { pickPlatform = false },
        showDeviceRecents = true) {
        platformApp = it
    }
    if (pickAccount) LedgerPlatformPicker(emptyList(), accountApp, onDismiss = { pickAccount = false },
        accountOnly = true, field = "支出账户") { accountApp = it }
}

@Composable
private fun LedgerExpensePurposeRow(
    selected: LedgerExpensePurpose?,
    enabled: Boolean,
    onSelect: (LedgerExpensePurpose?) -> Unit
) {
    val purposes = LedgerExpensePurpose.entries.filterNot { it == LedgerExpensePurpose.LODGING }
    ConnectedChoiceButtons(
        purposes.map { it.label },
        purposes.indexOf(selected),
        onSelect = { index -> onSelect(purposes[index].takeUnless { it == selected }) },
        modifier = Modifier.semantics { contentDescription = "支出用途" },
        enabled = enabled,
        centered = true,
        optionIcon = { index -> LedgerPurposeIcon(purposes[index], 20.dp) }
    )
}

@Composable
private fun LedgerPurposeIcon(purpose: LedgerExpensePurpose, size: Dp, contentDescription: String? = null) {
    val symbolSize = with(LocalDensity.current) { size.toSp() }
    when (purpose) {
        LedgerExpensePurpose.MEAL ->
            Icon(painterResource(R.drawable.ic_ledger_restaurant), contentDescription, Modifier.size(size))
        LedgerExpensePurpose.DRINK ->
            Icon(painterResource(R.drawable.ic_ledger_drink), contentDescription, Modifier.size(size))
        LedgerExpensePurpose.TRANSPORT -> Symbol(Symbols.DirectionsBus, contentDescription, size = symbolSize)
        LedgerExpensePurpose.LIVING -> Symbol(Symbols.ShoppingBag, contentDescription, size = symbolSize)
        LedgerExpensePurpose.STUDY ->
            Icon(painterResource(R.drawable.ic_ledger_study), contentDescription, Modifier.size(size))
        LedgerExpensePurpose.ENTERTAINMENT -> Symbol(Symbols.SportsEsports, contentDescription, size = symbolSize)
        LedgerExpensePurpose.LODGING ->
            Icon(painterResource(R.drawable.ic_ledger_hotel), contentDescription, Modifier.size(size))
    }
}

@Composable
private fun LedgerAmountAndPlatformFields(
    amount: String,
    onAmountChange: (String) -> Unit,
    enabled: Boolean = true,
    platform: @Composable () -> Unit = {}
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            amount, { onAmountChange(it.take(24)) }, label = { Text("交易金额") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            enabled = enabled, singleLine = true, modifier = Modifier.weight(1f)
        )
        platform()
    }
}

@Composable
private fun LedgerPlatformIcon(
    app: String?,
    label: String?,
    enabled: Boolean,
    field: String = "交易平台",
    placeholder: Int = Symbols.Apps,
    onClick: () -> Unit
) {
    FilledTonalIconButton(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.semantics {
            contentDescription = if (label.isNullOrEmpty()) "选择$field" else "$field：$label，点击改选"
        }
    ) {
        if (app == null) Symbol(placeholder)
        else LedgerSourceIcons(emptyList(), app)
    }
}

@Composable
private fun LedgerPlatformPicker(
    candidates: List<String>,
    selectedApp: String?,
    onDismiss: () -> Unit,
    accountOnly: Boolean = false,
    field: String = "交易平台",
    showDeviceRecents: Boolean = false,
    onSelect: (String) -> Unit
) {
    val context = LocalContext.current
    val presets = observeLedger(::ledgerPlatformPresets)
    val mode = if (accountOnly) AppPickerMode.ACCOUNT else AppPickerMode.PLATFORM
    val listType = if (accountOnly) AppPickerCache.ListType.ACCOUNT else AppPickerCache.ListType.PLATFORM
    val picker = rememberAppPickerLauncher { result ->
        result.packages.singleOrNull()?.let {
            onSelect(it)
            onDismiss()
        }
    }
    val installed by produceState(AppPickerCache.cached(context, listType).orEmpty(), context, listType) {
        value = withContext(Dispatchers.IO) { AppPickerCache.load(context, listType) }
    }
    val recent = if (!showDeviceRecents) candidates.distinct() else installed
        .filter { it.lastUsed > 0 }
        .sortedByDescending { it.lastUsed }
        .take(4)
        .map { it.packageName }
    val presetApps = installed.filter { accountOnly || it.packageName in presets }.map { it.packageName }
    val groups = if (accountOnly) listOf("近期账户" to recent, "预设账户" to presetApps)
        else listOf("最近使用" to recent, "预设" to presetApps)

    PurposeBottomSheet(title = "选择$field", onDismiss = onDismiss, animateHeight = true) { close ->
        groups.filter { (_, apps) -> apps.isNotEmpty() }.forEachIndexed { index, (title, apps) ->
            item(key = title) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!accountOnly && index > 0) HorizontalDivider()
                    Text(title, style = MaterialTheme.typography.labelLarge)
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val columns = 6
                        val gap = 4.dp
                        val cellWidth = with(LocalDensity.current) {
                            ((constraints.maxWidth - gap.roundToPx() * (columns - 1)) / columns)
                                .coerceAtLeast(1).toDp()
                        }
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            maxItemsInEachRow = columns
                        ) {
                            apps.forEach { app ->
                                val current = app == selectedApp
                                val label = context.appDisplayName(app)
                                val outline = if (current) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                    else Modifier
                                Box(Modifier.width(cellWidth), contentAlignment = Alignment.Center) {
                                    FilledTonalIconButton(
                                        onClick = { onSelect(app); close() },
                                        modifier = outline.semantics {
                                            contentDescription = if (current) "$label，当前$field" else label
                                        }
                                    ) { LedgerSourceIcons(emptyList(), app) }
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            EntryCard(Symbols.Apps, "自定义选择", null, onClick = {
                picker.launch(AppPickerRequest(mode, "选择$field", selected = setOfNotNull(selectedApp)))
            })
        }
    }
}

@Composable
internal fun LedgerReviewSheet(id: String, onDismiss: () -> Unit) {
    val rows = observeLedgerRows() ?: return
    var detailIds by rememberSaveable(id) { mutableStateOf(arrayListOf(id)) }
    detailIds.forEachIndexed { index, detailId ->
        key(detailId) {
            val selected = rows.firstOrNull { it.id == detailId && !it.ignored }
            PurposeBottomSheet(
                title = when {
                    selected == null -> "收支核对"
                    selected.manualReviewReason(rows) != null -> "账单核对"
                    else -> selected.statusLabel(rows)
                },
                showBack = selected != null,
                onDismiss = {
                    if (index == 0) onDismiss()
                    else detailIds = ArrayList(detailIds.take(index))
                },
                animateHeight = true
            ) { close ->
                if (selected != null) {
                    ledgerReviewContent(selected, rows, onDone = close) { relatedId ->
                        val openIndex = detailIds.indexOf(relatedId)
                        when {
                            openIndex < 0 -> detailIds = ArrayList(detailIds + relatedId)
                            openIndex == index - 1 -> close()
                            openIndex < index -> detailIds = ArrayList(detailIds.take(openIndex + 1))
                        }
                    }
                } else item {
                    Text("这笔交易已处理。")
                }
            }
        }
    }
}

private data class LedgerRelation(
    val entry: LedgerEntry,
    val title: String,
    val actionLabel: String,
    val onAction: () -> Unit
)

private fun LazyListScope.ledgerReviewContent(
    selected: LedgerEntry,
    rows: List<LedgerEntry>,
    onDone: () -> Unit,
    onOpenRelated: (String) -> Unit
) {
    item(key = "review-" + selected.id) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var amount by rememberSaveable(selected.id) { mutableStateOf(selected.amount?.toPlainString().orEmpty()) }
        val direction = selected.direction
        var pickPlatform by rememberSaveable(selected.id) { mutableStateOf(false) }
        var pickAccount by rememberSaveable(selected.id) { mutableStateOf(false) }
        val accountApp = selected.displayAccountApp(context)
        val accountTitle = when (direction) {
            LedgerDirection.INCOME -> "收入账户"
            LedgerDirection.EXPENSE -> "支出账户"
            else -> "账户"
        }
        var busy by remember { mutableStateOf(false) }
        val parsed = normalizedAmount(amount)
        var failed by remember { mutableStateOf(false) }
        val linkOwner = rows.firstOrNull { !it.ignored && it.linkedId == selected.id } ?: selected
        val peer = rows.firstOrNull { it.id == linkOwner.linkedId }
        fun save(
            changedId: String,
            closeOnSuccess: Boolean = true,
            refreshNotification: Boolean = true,
            operation: () -> Boolean
        ) {
            if (busy) return
            busy = true
            failed = false
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    if (!operation()) return@withContext false
                    if (refreshNotification) refreshLedgerReviewNotification(context, changedId)
                    true
                }
                busy = false
                failed = !saved
                if (saved && closeOnSuccess) onDone()
            }
        }
        fun resolve(entry: LedgerEntry, target: String? = null) {
            save(target ?: entry.id) {
                val saved = PurposeGateStore.resolveLedger(context, entry, target)
                if (saved && target != null) cancelLedgerReviewNotification(context, entry.id)
                saved
            }
        }
        val relations = buildList {
            if (peer != null && !peer.ignored) {
                val related = if (selected.id == linkOwner.id) peer else linkOwner
                val title = when {
                    !linkOwner.refund -> "已关联账户内变动"
                    related.refund -> "已关联退款"
                    else -> "已关联原付款"
                }
                add(LedgerRelation(related, title, "解除关联") {
                    save(linkOwner.id) { PurposeGateStore.changeLedgerLink(context, linkOwner.id, null) }
                })
            }
            linkOwner.possibleRefundMatches(rows).sortedByDescending { it.at }.forEach { candidate ->
                add(LedgerRelation(candidate, "疑似原付款", "确认为原付款") {
                    save(linkOwner.id) { PurposeGateStore.changeLedgerLink(context, linkOwner.id, candidate.id) }
                })
            }
            val linkedIds = rows.filter { !it.ignored && it.id != linkOwner.id }.mapNotNull { it.linkedId }.toSet()
            rows.filter {
                it.id != linkOwner.linkedId && it.id !in linkedIds && it.linkedId == null &&
                    !linkOwner.refund && it.id in linkOwner.transferCandidates && linkOwner.canLinkTo(it)
            }.sortedByDescending { it.at }.forEach { candidate ->
                add(LedgerRelation(candidate, "疑似账户内变动", "确认账户内变动") {
                    save(linkOwner.id) { PurposeGateStore.changeLedgerLink(context, linkOwner.id, candidate.id) }
                })
            }
            rows.filter { it.id in selected.reviewIds && !it.needsReview && !it.ignored }.forEach { candidate ->
                add(LedgerRelation(candidate, "疑似重复交易", "确认为同一笔") {
                    resolve(selected, candidate.id)
                })
            }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val possibleDuplicate = selected.reviewIds.isNotEmpty()
            val reason = selected.manualReviewReason(rows)
            if (reason != null) {
                Text(reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
            ) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    selected.sources.forEachIndexed { index, source ->
                        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                LedgerSourceIcons(listOf(source), platformApp = null)
                                Text(source.label ?: context.appDisplayName(source.app),
                                    style = MaterialTheme.typography.titleSmall)
                            }
                            if (source.app != context.packageName) {
                                Text(source.notificationText ?: "这条旧记录未保存通知原文",
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (relations.isNotEmpty()) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    relations.forEachIndexed { index, relation ->
                        val entry = relation.entry
                        PreferenceRow(
                            title = "${relation.title} · ${entry.amountLabel()}",
                            onClick = { onOpenRelated(entry.id) },
                            leadingContent = { LedgerSourceIcons(entry.sources, entry.platformApp, entry.displayAccountApp(context)) },
                            supportingContent = { Text(entry.subtitle(entry.sourceLabel(context))) },
                            enabled = !busy,
                            index = index,
                            count = relations.size
                        )
                    }
                }
            }
            if (failed) Text("记录已变化或无法保存，请重新打开后再试。", color = MaterialTheme.colorScheme.error)
            LedgerAmountAndPlatformFields(amount, { amount = it }, enabled = !busy) {
                if (selected.canSetPlatform) {
                    LedgerPlatformIcon(selected.platformApp, selected.platformLabel(), enabled = !busy) {
                        pickPlatform = true
                    }
                }
                LedgerPlatformIcon(accountApp, selected.accountLabel() ?: accountApp?.let(context::appDisplayName),
                    enabled = !busy, field = accountTitle, placeholder = Symbols.AccountBalance) { pickAccount = true }
            }
            if (direction == LedgerDirection.EXPENSE) {
                LedgerExpensePurposeRow(selected.expensePurpose, enabled = !busy) { purpose ->
                    save(selected.id, closeOnSuccess = false, refreshNotification = false) {
                        PurposeGateStore.setLedgerExpensePurpose(context, selected.id, purpose)
                    }
                }
            }
            fun saveWithDirection(value: LedgerDirection) {
                resolve(selected.copy(
                    amount = parsed,
                    direction = value
                ))
            }
            if (direction == null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LedgerDirection.entries.forEach { value ->
                        Button(
                            onClick = { saveWithDirection(value) },
                            enabled = !busy && parsed != null,
                            modifier = Modifier.weight(1f)
                        ) { Text("计为${value.label}") }
                    }
                }
            } else {
                Button(
                    onClick = { saveWithDirection(direction) },
                    enabled = !busy && parsed != null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (possibleDuplicate) "不是，单独计入" else if (selected.needsReview && !selected.refund) "计入账本" else "保存修正")
                }
            }
            val canSplit = selected.sources.size > 1 && selected.sources.all { it.amount != null }
            val canKeepSeparate = selected.transferCandidates.isNotEmpty()
            val hasRelatedActions = relations.isNotEmpty() || canSplit || canKeepSeparate
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = if (hasRelatedActions) Arrangement.spacedBy(8.dp) else Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasRelatedActions) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                        relations.forEach { relation ->
                            val entry = relation.entry
                            val label = if (relations.size == 1) relation.actionLabel else
                                "${relation.actionLabel} · ${entry.amountLabel()} · ${entry.sourceLabel(context)} ${entry.timeLabel()}"
                            TextButton(onClick = relation.onAction, enabled = !busy) {
                                Text(label, textAlign = TextAlign.Start)
                            }
                        }
                        if (canKeepSeparate) {
                            TextButton(onClick = {
                                save(selected.id) { PurposeGateStore.changeLedgerLink(context, selected.id, null) }
                            }, enabled = !busy) { Text("单独计入") }
                        }
                        if (canSplit) {
                            TextButton(onClick = {
                                save(selected.id) { PurposeGateStore.splitLedger(context, selected.id) }
                            }, enabled = !busy) { Text("拆分合并记录") }
                        }
                    }
                }
                TextButton(onClick = { resolve(selected.copy(ignored = true)) }, enabled = !busy) {
                    Text(if (selected.sources.all { it.app == context.packageName }) "移除这笔记录" else "忽略这条通知")
                }
            }
        }
        fun saveAppChoice(app: String, isAccount: Boolean) {
            save(selected.id, closeOnSuccess = false) {
                if (isAccount) PurposeGateStore.chooseLedgerAccount(context, selected.id, app)
                else PurposeGateStore.chooseLedgerPlatform(context, selected.id, app)
            }
        }
        if (pickPlatform) {
            LedgerPlatformPicker(selected.recentPlatformCandidates(), selected.platformApp,
                onDismiss = { pickPlatform = false }) { saveAppChoice(it, isAccount = false) }
        }
        if (pickAccount) {
            LedgerPlatformPicker(selected.accountAppCandidates(context), accountApp,
                onDismiss = { pickAccount = false }, accountOnly = true, field = accountTitle) {
                saveAppChoice(it, isAccount = true)
            }
        }
    }
}
