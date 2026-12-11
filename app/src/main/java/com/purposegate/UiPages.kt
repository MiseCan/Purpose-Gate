@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.purposegate

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PageHost(
    target: Page,
    navigate: (Page) -> Unit,
    onBack: () -> Unit,
    rulePackage: String? = null,
    onEditRule: (String?) -> Unit
) {
    when (target) {
        Page.HOME, Page.STATS -> ChartTooltipBackdropHost(MaterialTheme.colorScheme.surface) {
            DashboardPage(navigate, it)
        }
        Page.RULES -> RulesPage(onBack, onEditRule)
        Page.RULE_EDITOR -> RuleEditorPage(rulePackage, onBack)
        Page.APPS -> AppsPage(onBack)
        Page.APP_CONTROL -> AppControlSettingsPage(navigate, onBack)
        Page.ENTERTAINMENT_APPS, Page.LEDGER_APPS, Page.CAPSULE_APPS -> AppsPage(onBack, target)
        Page.LEDGER -> LedgerSettingsPage(onBack, navigate)
        Page.SETTINGS -> SettingsPage(navigate, onBack)
        Page.DASHBOARD_SETTINGS -> DashboardSettingsPage(onBack) { navigate(Page.DASHBOARD_LAYOUT) }
        Page.DASHBOARD_LAYOUT -> ChartTooltipBackdropHost(MaterialTheme.colorScheme.surface) {
            DashboardPage(navigate, it, onLayoutBack = onBack)
        }
        Page.CLOUD_BACKUP -> CloudBackupPage(onBack)
        Page.CHECKS -> ChecksPage(onBack)
        Page.APPEARANCE -> AppearanceSettingsPage(onBack)
        Page.PRESETS -> PresetSettingsPage(onBack)
        Page.ABOUT -> AboutPage(onBack)
        Page.CAPSULE, Page.BEDTIME -> SleepCapsulePage(onBack, navigate)
        Page.DAILY_ACTIVITY, Page.SCREEN_BREAK -> DailyActivitySettingsPage(onBack)
        Page.ACTIVITY_AUTOMATION -> ActivityAutomationPage(onBack, navigate)
        Page.FEATURE_TESTS -> FeatureTestsPage(onBack) { navigate(Page.REHEARSAL) }
        Page.REHEARSAL -> FlowRehearsalPage(onBack)
    }
}

@Composable
internal fun SettingsPage(navigate: (Page) -> Unit, onBack: () -> Unit) {
    val groups = remember {
        listOf(
            "软件功能" to listOf(
                SettingsDestination(Page.APP_CONTROL, Symbols.Shield, "应用管控", "目标应用、专注规则和悬浮窗"),
                SettingsDestination(Page.CAPSULE, Symbols.Schedule, "入眠胶囊", "睡眠计划、睡前提醒与月历"),
                SettingsDestination(Page.DAILY_ACTIVITY, Symbols.Schedule, "今日活动", "应用切换、连续使用与常用地点"),
                SettingsDestination(Page.LEDGER, Symbols.ShoppingBag, "收支", "通知记账、账单合并和交易平台")
            ),
            "偏好" to listOf(
                SettingsDestination(Page.APPEARANCE, Symbols.Visibility, "主题与外观", "配色与返回手势"),
                SettingsDestination(Page.DASHBOARD_SETTINGS, Symbols.Insights, "看板设置", "显示卡片与调整布局")
            ),
            "运行与诊断" to listOf(
                SettingsDestination(Page.CHECKS, Symbols.VerifiedUser, "权限与配置", "查看系统授权和地图服务配置"),
                SettingsDestination(Page.FEATURE_TESTS, Symbols.Timer, "功能测试", "手动验证通知等功能"),
                SettingsDestination(Page.CLOUD_BACKUP, Symbols.Apps, "云同步与本地备份", "云端备份、导入与导出")
            ),
            "关于" to listOf(
                SettingsDestination(Page.ABOUT, Symbols.Info, "了解 PurposeGate", "功能规则、隐私与设计参考")
            )
        )
    }
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = { PurposeTopBar("设置", scrollBehavior, listState, onBack) }
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().consumeWindowInsets(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                state = listState,
                contentPadding = floatingBarListPadding(padding, PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp)),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                groups.forEach { (title, destinations) ->
                    item(key = destinations.first().page.name) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                title,
                                modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.titleSmall
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                                destinations.forEachIndexed { index, destination ->
                                    EntryCard(
                                        destination.icon, destination.title, destination.summary,
                                        onClick = { navigate(destination.page) },
                                        index = index, count = destinations.size
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class SettingsDestination(val page: Page, val icon: Int, val title: String, val summary: String)

@Composable
private fun FeatureTestsPage(onBack: () -> Unit, onRehearsal: () -> Unit) {
    var showLocationTest by rememberSaveable { mutableStateOf(false) }
    if (showLocationTest) ActivityLocationTestSheet { showLocationTest = false }
    val model = LocalPurposeGateViewModel.current
    val uiState by model.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var runningCheck by remember { mutableStateOf<String?>(null) }
    val results = remember { mutableStateMapOf<String, String>() }

    fun runCheck(key: String, read: () -> String) {
        if (runningCheck != null) return
        runningCheck = key
        scope.launch {
            try {
                results[key] = withContext(Dispatchers.IO) {
                    runCatching(read).getOrDefault("检查失败，可重试")
                }
            } finally {
                runningCheck = null
            }
        }
    }
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = { PurposeTopBar("功能测试", scrollBehavior, listState, onBack) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().consumeWindowInsets(padding),
            state = listState,
            contentPadding = floatingBarListPadding(padding, contentPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "standalone_feature_tests") {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    EntryCard(Symbols.Timer, "管控流程演练", "用临时规则验证提醒、恢复和超时上限",
                        onClick = onRehearsal, index = 0, count = 2)
                    EntryCard(Symbols.Flag, "地点识别测试", "查看当前坐标、常用地点与系统地名",
                        onClick = { showLocationTest = true }, index = 1, count = 2)
                }
            }
            item(key = "live_notification_tests") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("实况通知测试", "发送后展开系统卡片，查看图标和计时。测试通知约 1 分钟后收起")
                    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        FeatureCheckRow(Symbols.Shield, "应用管控倒计时",
                            results["focus_live"] ?: "预览剩余使用时间",
                            enabled = runningCheck == null, running = runningCheck == "focus_live",
                            index = 0, count = 3) {
                            runCheck("focus_live") { FocusLiveTimer.sendTestNotification(context) }
                        }
                        FeatureCheckRow(Symbols.Notifications, "睡前倒计时",
                            results["bedtime_live"] ?: "预览距离目标睡眠时间",
                            enabled = runningCheck == null, running = runningCheck == "bedtime_live",
                            index = 1, count = 3) {
                            runCheck("bedtime_live") {
                                if (BedtimeReminder.sendTestNotification(context)) "已发送，请查看系统通知"
                                else "发送失败，请检查睡前通知权限"
                            }
                        }
                        FeatureCheckRow(Symbols.Timer, "寸止提醒",
                            results["screen_break_live"] ?: "预览本轮亮屏使用时间",
                            enabled = runningCheck == null, running = runningCheck == "screen_break_live",
                            index = 2, count = 3) {
                            runCheck("screen_break_live") {
                                if (ScreenBreak.sendTestNotification(context)) "已发送，请查看系统通知"
                                else "发送失败，请检查寸止通知权限"
                            }
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("管控检查", "检查授权和系统数据读取")
                    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        FeatureCheckRow(
                            Symbols.VerifiedUser, "检查无障碍授权",
                            results["accessibility"] ?: "确认 PurposeGate 是否已获授权",
                            enabled = runningCheck == null, running = runningCheck == "accessibility",
                            index = 0, count = 3
                        ) {
                            runCheck("accessibility") {
                                if (isAccessibilityServiceEnabled(context)) "无障碍已授权" else "无障碍尚未授权"
                            }
                        }
                        FeatureCheckRow(
                            Symbols.Insights, "读取今日系统用量",
                            results["usage"] ?: "验证看板和通知能否读取系统使用情况",
                            enabled = runningCheck == null, running = runningCheck == "usage",
                            index = 1, count = 3
                        ) {
                            runCheck("usage") {
                                if (!hasUsageStatsAccess(context)) "尚未授予使用情况访问"
                                else todaySystemUsage(context, System.currentTimeMillis())?.let { usage ->
                                    "读取成功，找到 ${usage.count { it.value > 0 }} 个有使用记录的应用"
                                } ?: "系统暂未返回用量数据"
                            }
                        }
                        FeatureCheckRow(
                            Symbols.Shield, "检查严格模式支持",
                            results["strict"] ?: "检查 Root 授权和系统任务移除命令",
                            enabled = runningCheck == null, running = runningCheck == "strict",
                            index = 2, count = 3
                        ) {
                            runCheck("strict") {
                                if (!PurposeGateStore.strictExitEnabled(context)) "请先在「设置 → 应用管控」开启严格模式"
                                else if (StrictTaskExit.isSupported()) "Root 已授权，系统提供任务移除命令"
                                else "未获得 Root 授权，或系统不支持移除任务"
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureCheckRow(
    icon: Int,
    title: String,
    summary: String,
    enabled: Boolean,
    running: Boolean,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    PreferenceRow(
        title = title,
        onClick = onClick,
        leadingContent = { SymbolBadge(icon) },
        supportingContent = { Text(if (running) "检查中…" else summary) },
        trailingContent = { Symbol(Symbols.PlaylistAdd) },
        enabled = enabled,
        index = index,
        count = count
    )
}

@Composable
internal fun AboutPage(onBack: () -> Unit) {
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = { PurposeTopBar("关于", scrollBehavior, listState, onBack) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(padding), state = listState, contentPadding = floatingBarListPadding(padding, contentPadding),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            item {
                Surface(shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.primaryContainer) {
                    Column(Modifier.fillMaxWidth().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        PauseIllustration(Modifier.fillMaxWidth().height(112.dp),
                            accent = MaterialTheme.colorScheme.surface)
                        Text("PurposeGate", style = MaterialTheme.typography.headlineMedium)
                        Text(ABOUT_INTRO, style = MaterialTheme.typography.bodyLarge)
                        Surface(shape = MaterialTheme.shapes.extraLarge,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = .6f)) {
                            Text("$ABOUT_VERSION_PREFIX ${BuildConfig.VERSION_NAME}",
                                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            ABOUT_SECTIONS.forEach { section ->
                item(key = section.title) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        )
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            DashboardCardTitle(section.title,
                                leadingContent = { Symbol(section.icon, tint = MaterialTheme.colorScheme.primary) })
                            section.points.forEach { point ->
                                Text(point, style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppsPage(
    onBack: () -> Unit,
    target: Page = Page.APPS,
    picker: AppPickerRequest? = null,
    onPickerResult: (Set<String>) -> Unit = {}
) {
    val context = LocalContext.current
    val model = LocalPurposeGateViewModel.current
    val uiState by model.uiState.collectAsStateWithLifecycle()
    var retry by remember { mutableIntStateOf(0) }
    val whitelist = target == Page.CAPSULE_APPS
    val loadSeparateList = picker != null || whitelist || target == Page.LEDGER_APPS
    val cacheType = when {
        whitelist -> AppPickerCache.ListType.WHITELIST
        picker?.mode == AppPickerMode.ACCOUNT -> AppPickerCache.ListType.ACCOUNT
        picker?.mode == AppPickerMode.PLATFORM || picker?.mode == AppPickerMode.PLATFORM_PRESETS ->
            AppPickerCache.ListType.PLATFORM
        else -> null
    }
    val cachedApps = remember(context, cacheType) { cacheType?.let { AppPickerCache.cached(context, it) } }
    val allApps by produceState<Result<List<InstalledApp>>?>(cachedApps?.let { Result.success(it) }, target, picker, context, retry) {
        if (loadSeparateList && value?.isSuccess != true) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    when {
                        cacheType != null -> AppPickerCache.load(context, cacheType)
                        picker?.mode == AppPickerMode.REHEARSAL -> {
                            val allowed = picker.candidates.toSet()
                            loadInstalledApps(context.applicationContext) { pkg, _ -> pkg in allowed }
                        }
                        else -> loadInstalledApps(context.applicationContext, includeNonLauncher = true)
                    }
                }
            }
        }
    }
    val apps = if (loadSeparateList) allApps?.getOrNull() else uiState.apps
    val error = if (loadSeparateList) allApps?.isFailure == true else uiState.appsError
    var whitelistSelection by remember { mutableStateOf(if (whitelist) SleepCapsule.allowed(context) else emptySet()) }
    var whitelistLocked by remember { mutableStateOf(whitelist && SleepCapsule.editsFrozen(context)) }
    val usageAccess = uiState.usageAccess
    val multiPicker = picker?.mode == AppPickerMode.PLATFORM_PRESETS
    var pickerSelection by rememberSaveable(picker) { mutableStateOf(ArrayList(picker?.selected.orEmpty())) }
    val selected = if (picker != null) {
        val saved = pickerSelection.toSet()
        if (multiPicker) {
            val available = remember(apps) { apps.orEmpty().mapTo(mutableSetOf()) { it.packageName } }
            saved.intersect(available)
        } else saved
    } else when (target) {
        Page.ENTERTAINMENT_APPS -> {
            val changes = remember(context) {
                PurposeGateStore.observeChanges(context) { it == "daily_activity_entertainment_apps" }.map { PurposeGateStore.entertainmentApps(context) }
            }
            changes.collectAsStateWithLifecycle(initialValue = PurposeGateStore.entertainmentApps(context)).value
        }
        Page.LEDGER_APPS -> observeLedger { PurposeGateStore.excludedLedgerApps(it) }
        Page.CAPSULE_APPS -> whitelistSelection
        else -> uiState.selected
    }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val query = rememberTextFieldState()
    val keyboard = LocalSoftwareKeyboardController.current
    val closeSearch = {
        keyboard?.hide()
        query.edit { replace(0, length, "") }
        searchOpen = false
    }
    BackHandler(enabled = searchOpen, onBack = closeSearch)
    var filter by rememberSaveable { mutableStateOf(AppFilter.ALL) }
    val filters = if (whitelist || picker != null) listOf(AppFilter.ALL) else listOf(AppFilter.ALL, AppFilter.SYSTEM, AppFilter.USER)
    val activeFilter = if (filter in filters) filter else AppFilter.ALL
    val keyword = if (searchOpen) query.text.toString().trim() else ""
    val priorities = remember(picker) {
        picker?.candidates.orEmpty().withIndex().associate { it.value to it.index }
    }
    val visible = remember(apps, activeFilter, selected, keyword, priorities) {
        val ordered = if (priorities.isEmpty()) apps.orEmpty()
        else apps.orEmpty().sortedBy { priorities[it.packageName] ?: Int.MAX_VALUE }
        filteredPickerApps(ordered, activeFilter, selected).filter { app ->
            app.label.contains(keyword, ignoreCase = true) || app.packageName.contains(keyword, ignoreCase = true)
        }
    }

    val listState = rememberLazyListState()
    val searchListState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    LaunchedEffect(searchOpen, keyword) {
        if (searchOpen) searchListState.scrollToItem(0)
    }
    val motion = MaterialTheme.motionScheme
    PurposeScaffold(
        modifier = if (searchOpen) Modifier else Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            AnimatedContent(
                targetState = searchOpen,
                contentAlignment = Alignment.TopStart,
                transitionSpec = {
                    (fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()))
                        .using(SizeTransform(clip = true) { _, _ -> motion.defaultSpatialSpec() })
                },
                label = "App picker search bar"
            ) { searching ->
                if (searching) {
                    AppPickerSearchBar(query, closeSearch)
                } else {
                    val title = picker?.title ?: when (target) {
                        Page.ENTERTAINMENT_APPS -> "娱乐应用"
                        Page.LEDGER_APPS -> "通知黑名单"
                        Page.CAPSULE_APPS -> "锁定白名单"
                        else -> "选择应用"
                    }
                    PurposeTopBar(title, scrollBehavior, listState, onBack) {
                        PurposeTopBarButton(onClick = { searchOpen = true }) {
                            Symbol(Symbols.Search, contentDescription = "搜索应用", size = 24.sp)
                        }
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().consumeWindowInsets(padding).imePadding(),
            state = if (searchOpen) searchListState else listState,
            contentPadding = floatingBarListPadding(
                padding, PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp)
            ),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            item(key = "app-controls") {
                Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (filters.size > 1) ConnectedChoiceButtons(
                        filters.map { it.label }, filters.indexOf(activeFilter),
                        onSelect = { filter = filters[it] }
                    )
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${visible.size} 个应用", style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (target == Page.LEDGER_APPS) "已排除 ${selected.size}" else "已选择 ${selected.size}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    if (!usageAccess) InfoSurface(Symbols.Insights, "使用情况访问关闭时，按应用名称排序。")
                    if (whitelistLocked) InfoSurface(Symbols.Shield, "当前锁定计划期间无法修改白名单。")
                }
            }
            if (multiPicker) item(key = "save-app-presets") {
                Button(onClick = { onPickerResult(selected) }, enabled = apps != null,
                    modifier = Modifier.fillMaxWidth()) { Text("保存预设") }
            }
            appPickerResults(apps, error, visible, selected, keyword.isNotEmpty(), enabled = !whitelistLocked,
                singleChoice = picker != null && !multiPicker, onRetry = {
                if (loadSeparateList) retry++ else model.onResume()
            }) { appPackage, checked ->
                when {
                    multiPicker -> pickerSelection = ArrayList(if (checked) selected + appPackage else selected - appPackage)
                    picker != null -> onPickerResult(setOf(appPackage))
                    target == Page.ENTERTAINMENT_APPS -> PurposeGateStore.selectEntertainmentApp(context, appPackage, checked)
                    target == Page.LEDGER_APPS -> PurposeGateStore.excludeLedgerApp(context, appPackage, checked)
                    target == Page.CAPSULE_APPS -> {
                        val next = if (checked) whitelistSelection + appPackage else whitelistSelection - appPackage
                        if (SleepCapsule.setAllowed(context, next)) whitelistSelection = next else whitelistLocked = true
                    }
                    else -> model.selectApp(appPackage, checked)
                }
            }
        }
    }
}

@Composable
private fun AppPickerSearchBar(
    query: androidx.compose.foundation.text.input.TextFieldState,
    onClose: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val searchState = rememberSearchBarState()
    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
    TopAppBar(
        title = {
            SearchBarDefaults.InputField(
                textFieldState = query,
                searchBarState = searchState,
                onSearch = { keyboard?.hide() },
                modifier = Modifier.fillMaxWidth().padding(end = 16.dp).focusRequester(focus),
                placeholder = { Text("搜索应用名称或包名") },
                trailingIcon = {
                    if (query.text.isNotEmpty()) {
                        IconButton(onClick = { query.edit { replace(0, length, "") } }) {
                            Symbol(Symbols.Close, contentDescription = "清除搜索")
                        }
                    }
                }
            )
        },
        navigationIcon = {
            PurposeTopBarButton(onClick = onClose) {
                Symbol(Symbols.ArrowBack, contentDescription = "退出搜索")
            }
        },
        expandedHeight = 72.dp,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
    )
}

private fun filteredPickerApps(apps: List<InstalledApp>, filter: AppFilter, selected: Set<String>) =
    apps.filter { app ->
        when (filter) {
            AppFilter.SYSTEM -> app.isSystem
            AppFilter.USER -> !app.isSystem
            AppFilter.ALL, AppFilter.SELECTED -> true
        }
    }.sortedByDescending { it.packageName in selected }

private fun LazyListScope.appPickerResults(
    apps: List<InstalledApp>?,
    appsError: Boolean,
    visible: List<InstalledApp>,
    selected: Set<String>,
    isSearching: Boolean,
    enabled: Boolean,
    singleChoice: Boolean,
    onRetry: () -> Unit,
    onSelect: (String, Boolean) -> Unit,
) {
    when {
        appsError && apps.isNullOrEmpty() -> item { Column(
            Modifier.fillMaxWidth().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            InfoSurface(Symbols.Error, "应用列表读取失败，请重试。")
            ExpressiveTonalButton(onClick = onRetry) { Text("重新读取") }
        } }
        apps == null -> item { Box(Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center) { LoadingIndicator() } }
        visible.isEmpty() -> item { Box(Modifier.fillMaxWidth().padding(32.dp),
            contentAlignment = Alignment.Center) {
            IllustratedState(Symbols.Search, "没有匹配的应用",
                if (!isSearching) "换个筛选条件试试。" else "试试其它关键字。")
        } }
        else -> itemsIndexed(visible, key = { _, app -> app.packageName },
                contentType = { _, _ -> "installed-app" }) { index, app ->
                if (singleChoice) {
                    ChoiceListRow(
                        title = app.label,
                        selected = app.packageName in selected,
                        onClick = { onSelect(app.packageName, true) },
                        index = index, count = visible.size, enabled = enabled,
                        leadingContent = { InstalledAppIcon(app, 40.dp) }
                    )
                } else SwitchRow(
                    title = app.label,
                    subtitle = if (app.isSystem) "系统应用" else "用户应用",
                    checked = app.packageName in selected,
                    enabled = enabled,
                    leadingContent = { InstalledAppIcon(app, 40.dp) },
                    index = index, count = visible.size,
                    onCheckedChange = { onSelect(app.packageName, it) }
                )
            }
    }
}

@Composable
internal fun ChecksPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val model = LocalPurposeGateViewModel.current
    val uiState by model.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showWebDav by rememberSaveable { mutableStateOf(false) }
    var showMapConfig by rememberSaveable { mutableStateOf(false) }
    var useAmap by remember { mutableStateOf(activeAmapKey(context) != null) }
    val serviceEnabled = uiState.serviceEnabled
    val usageAccess = uiState.usageAccess
    var locationAllowed by remember { mutableStateOf(hasActivityLocationPermission(context)) }
    var backgroundLocation by remember { mutableStateOf(hasBackgroundActivityLocationPermission(context)) }
    var notificationAccess by remember { mutableStateOf(context.ledgerListenerEnabled()) }
    var notificationsAllowed by remember { mutableStateOf(androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    var liveTimerUnavailable by remember { mutableStateOf(FocusLiveTimer.unavailableReason(context)) }
    val liveTimerRowCount = if (FocusLiveTimer.supported) 1 else 0
    val permissionsCount = 8 + liveTimerRowCount
    var exactAlarms by remember { mutableStateOf(BedtimeReminder.canScheduleExactly(context)) }
    LifecycleResumeEffect(context) {
        notificationAccess = context.ledgerListenerEnabled()
        liveTimerUnavailable = FocusLiveTimer.unavailableReason(context)
        notificationsAllowed = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
        exactAlarms = BedtimeReminder.canScheduleExactly(context)
        locationAllowed = hasActivityLocationPermission(context)
        backgroundLocation = hasBackgroundActivityLocationPermission(context)
        onPauseOrDispose { }
    }
    val powerManager = remember(context) { context.getSystemService(android.os.PowerManager::class.java) }
    var batteryExempt by remember { mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName)) }
    LifecycleResumeEffect(context, powerManager) {
        batteryExempt = powerManager.isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose { }
    }

    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = { PurposeTopBar("权限与配置", scrollBehavior, listState, onBack) },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().consumeWindowInsets(padding),
            state = listState,
            contentPadding = floatingBarListPadding(padding, contentPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    PermissionStatusRow(Symbols.VerifiedUser, "无障碍服务",
                        "应用管控、今日活动记录前台应用", serviceEnabled, index = 0, count = permissionsCount) {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                    PermissionStatusRow(Symbols.Insights, "使用情况访问",
                        "看板应用用量、睡前自动确认", usageAccess, index = 1, count = permissionsCount) {
                        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    }
                    PermissionStatusRow(Symbols.Notifications, "发送通知",
                        "应用管控倒计时、睡前提醒、收支和云备份", notificationsAllowed, index = 2, count = permissionsCount) {
                        context.openNotificationSettings()
                    }
                    if (FocusLiveTimer.supported) {
                        PermissionStatusRow(Symbols.Timer, "实况通知",
                            liveTimerUnavailable ?: "显示本次管控的剩余时间",
                            liveTimerUnavailable == null, index = 3, count = permissionsCount) {
                            FocusLiveTimer.openSettings(context)
                        }
                    }
                    PermissionStatusRow(Symbols.ShoppingBag, "通知访问",
                        "读取交易通知并自动记账", notificationAccess, index = 3 + liveTimerRowCount, count = permissionsCount) {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                    PermissionStatusRow(Symbols.Timer, "准时提醒",
                        "定时睡前提醒与今日活动定位", exactAlarms, index = 4 + liveTimerRowCount, count = permissionsCount) {
                        context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.fromParts("package", context.packageName, null)))
                    }
                    PermissionStatusRow(Symbols.Flag, "位置权限",
                        "今日活动记录地点、地图定位", backgroundLocation, index = 5 + liveTimerRowCount, count = permissionsCount,
                        partial = locationAllowed && !backgroundLocation) {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)))
                    }
                    PermissionStatusRow(Symbols.Shield, "电池优化豁免",
                        "减少系统对后台管控和提醒的限制", batteryExempt, index = 6 + liveTimerRowCount, count = permissionsCount) {
                        runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    }
                    EntryCard(Symbols.Apps, "设备应用列表", when {
                        uiState.appsError -> "读取失败，点此重试"
                        uiState.apps == null -> "正在读取"
                        else -> "已读取 ${uiState.apps?.size ?: 0}  个应用，用于管控应用选择"
                    }, onClick = model::onResume, index = 7 + liveTimerRowCount, count = permissionsCount)
                }
            }
            item(key = "map_service") {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    EntryCard(Symbols.Flag, "地图服务", if (useAmap) "高德地图" else "OpenStreetMap",
                        onClick = { showMapConfig = true }, index = 0, count = 2)
                    EntryCard(Symbols.Apps, "WebDAV 配置", if (PurposeCloudBackup.configured(context)) "已配置" else "未配置",
                        onClick = { showWebDav = true }, index = 1, count = 2)
                }
            }
            item(key = "root_keep_alive") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("后台运行", "无障碍恢复")
                    SwitchRow(
                        Symbols.Shield, "Root 保活",
                        if (uiState.rootKeepAliveBusy) "正在配置 Root 保活…"
                        else "需要 Root 授权。自动恢复无障碍开关，重启后继续检查。",
                        checked = uiState.rootKeepAliveEnabled,
                        enabled = !uiState.rootKeepAliveBusy
                    ) { enabled ->
                        model.setRootKeepAlive(enabled) { success ->
                            scope.launch {
                                snackbar.showSnackbar(when {
                                    !success -> "配置失败，请检查 Root 授权和开机脚本支持"
                                    enabled -> "Root 保活已开启"
                                    else -> "Root 保活已关闭"
                                })
                            }
                        }
                    }
                }
            }
        }
    }
    if (showWebDav) WebDavBackupSheet { showWebDav = false }
    if (showMapConfig) {
        var key by remember { mutableStateOf(configuredAmapKey(context)) }
        var accepted by remember { mutableStateOf(activeAmapKey(context) != null) }
        PurposeBottomSheet(title = "地图服务", onDismiss = { showMapConfig = false }) { close ->
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("OpenStreetMap 免配置，用于选点和本机常用地点匹配。高德还可联网查询建筑物和附近店铺。")
                    OutlinedTextField(key, { key = it.trim() }, label = { Text("高德 Android Key") },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                    TextButton(onClick = {
                        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(AmapPrivacyUrl)))
                    }) { Text("高德开放平台隐私政策") }
                    SwitchRow(Symbols.VerifiedUser, "同意使用高德服务", "启用后会向高德发送用于查地名的坐标", accepted) {
                        accepted = it
                    }
                    Button(onClick = {
                        saveActivityMap(context, key.trim(), true)
                        useAmap = true
                        close()
                    }, enabled = accepted && key.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("使用高德地图") }
                    FilledTonalButton(onClick = {
                        saveActivityMap(context, null, false)
                        useAmap = false
                        close()
                    }, modifier = Modifier.fillMaxWidth()) { Text("使用 OpenStreetMap") }
                }
            }
        }
    }
}

@Composable
private fun PermissionStatusRow(
    icon: Int,
    title: String,
    features: String,
    granted: Boolean,
    index: Int,
    partial: Boolean = false,
    count: Int,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val status = when {
        partial -> "仅使用时允许"
        granted -> "已授权"
        else -> "未授权"
    }
    val colors = when {
        partial -> ListItemDefaults.segmentedColors(containerColor = scheme.tertiaryContainer)
        granted -> preferenceRowColors()
        else -> ListItemDefaults.segmentedColors(containerColor = scheme.errorContainer)
    }
    PreferenceRow(
        title = title,
        onClick = onClick,
        leadingContent = { SymbolBadge(icon) },
        supportingContent = { Text("$status · $features") },
        index = index,
        count = count,
        colors = colors
    )
}

@Composable
private fun AppControlSettingsPage(navigate: (Page) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(PurposeGateStore.appControlEnabled(context)) }
    val model = LocalPurposeGateViewModel.current
    val uiState by model.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showOverlaySettings by rememberSaveable { mutableStateOf(false) }
    var liveTimer by remember { mutableStateOf(PurposeGateStore.prefersLiveTimer(context)) }
    var liveTimerMenu by remember { mutableStateOf(false) }
    var liveTimerUnavailable by remember { mutableStateOf(FocusLiveTimer.displayUnavailableReason(context)) }
    LifecycleResumeEffect(context) {
        liveTimer = PurposeGateStore.prefersLiveTimer(context)
        liveTimerUnavailable = FocusLiveTimer.displayUnavailableReason(context)
        onPauseOrDispose { }
    }
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = { PurposeTopBar("应用管控", scrollBehavior, listState, onBack) },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().consumeWindowInsets(padding),
            state = listState,
            contentPadding = floatingBarListPadding(padding, contentPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "control_enabled") {
                SwitchRow(Symbols.Shield, "应用管控", null, enabled) {
                    enabled = it
                    PurposeGateStore.setAppControlEnabled(context, it)
                }
            }
            item(key = "control_settings") {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SectionHeader("管控规则")
                    EntryCard(Symbols.Apps, "管控应用", "选择需要管控的应用",
                        onClick = { navigate(Page.APPS) }, index = 0, count = 4, enabled = enabled)
                    EntryCard(Symbols.Tune, "专注规则", "全局与单独设置",
                        onClick = { navigate(Page.RULES) }, index = 1, count = 4, enabled = enabled)
                    EntryCard(Symbols.PlaylistAdd, "时间与目的预设", "管理提醒里的快捷选项",
                        onClick = { navigate(Page.PRESETS) }, index = 2, count = 4, enabled = enabled)
                    SwitchRow(
                        Symbols.Shield, "严格模式",
                        if (uiState.strictExitBusy) "正在检查 Root 授权…" else "关闭目标应用并从最近任务移除，需要 Root",
                        checked = uiState.strictExitEnabled,
                        enabled = enabled && !uiState.strictExitBusy, index = 3, count = 4
                    ) { enabled ->
                        model.setStrictExit(enabled) { success ->
                            if (!success) scope.launch { snackbar.showSnackbar("未获得 Root 授权，或系统不支持移除任务") }
                        }
                    }
                }
            }
            item(key = "control_presentation") {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SectionHeader("剩余时间与悬浮窗")
                    Box {
                        OptionRow(
                            Symbols.Timer, "剩余时间显示", if (liveTimer) "实况通知" else "悬浮条",
                            onClick = { liveTimerMenu = true },
                            subtitle = if (liveTimer) liveTimerUnavailable?.let { "使用悬浮条 · $it" } else null,
                            enabled = enabled, index = 0, count = 2
                        )
                        DropdownMenu(liveTimerMenu && enabled, { liveTimerMenu = false }) {
                            listOf(false to "悬浮条", true to "实况通知").forEach { (useLiveTimer, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = {
                                        liveTimerMenu = false
                                        liveTimer = useLiveTimer
                                        liveTimerUnavailable = FocusLiveTimer.displayUnavailableReason(context)
                                        PurposeGateStore.setPrefersLiveTimer(context, useLiveTimer)
                                    },
                                    trailingIcon = if (liveTimer == useLiveTimer) { { Symbol(Symbols.Check) } } else null
                                )
                            }
                        }
                    }
                    EntryCard(Symbols.PictureInPictureAlt, "悬浮窗设置", "预览、透明度和大小",
                        onClick = { showOverlaySettings = true }, index = 1, count = 2, enabled = enabled)
                }
            }
            item(key = "feature_logic") { FeatureLogicCard(AppControlLogic) }
        }
    }
    if (enabled && showOverlaySettings) {
        PurposeBottomSheet(title = "悬浮窗设置", onDismiss = { showOverlaySettings = false }) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.extraLarge
                ) {
                    Box(Modifier.fillMaxWidth().padding(16.dp)) { OverlayPreview(uiState.alpha, uiState.scale) }
                }
            }
            item {
                PreferenceSliderRow(Symbols.Opacity, "透明度", uiState.alpha, .4f..1f, 5, onValueChange = model::saveAlpha)
            }
            item {
                PreferenceSliderRow(Symbols.FormatSize, "大小", uiState.scale, .75f..1.5f, 2, onValueChange = model::saveScale)
            }
        }
    }
}

@Composable
internal fun AppearanceSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = { PurposeTopBar("主题与外观", scrollBehavior, listState, onBack) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(padding), state = listState, contentPadding = floatingBarListPadding(padding, contentPadding),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {

            item(key = "theme_palette") { ThemePaletteSettings() }
            if (SystemPredictiveBack.isSupported) {
                item(key = "predictive_back") {
                    SwitchRow(Symbols.MenuOpen, "预测性返回手势",
                        "控制系统侧滑返回的预览动画", SystemPredictiveBack.enabled) { enabled ->
                        SystemPredictiveBack.setFromSettings(context, enabled)
                    }
                }
            }
        }
    }

}

@Composable
private fun OverlayPreview(alpha: Float, scale: Float) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("显示预览", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(
            Modifier.widthIn(max = 320.dp).fillMaxWidth().graphicsLayer(alpha = alpha),
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Column(
                Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("查资料", style = MaterialTheme.typography.labelLarge, fontSize = (14 * scale).sp)
                Text("05:00", style = MaterialTheme.typography.headlineMedium,
                    fontSize = (28 * scale).sp, fontFamily = CountdownFontFamily)
            }
        }
        Text("示意内容，不会启动计时", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun PreferenceSliderRow(
    codePoint: Int,
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    index: Int = 0,
    count: Int = 1,
    valueLabel: (Float) -> String = { "${(it * 100).toInt()}%" },
    onValueChangeFinished: (() -> Unit)? = null,
    onValueChange: (Float) -> Unit
) {
    val sliderState = remember(steps, range) {
        SliderState(value = value, steps = steps, trackRange = range)
    }
    SideEffect { sliderState.value = value }
    SegmentedListItem(
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = preferenceRowColors(),
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        leadingContent = { SymbolBadge(codePoint) },
        trailingContent = {
            Text(valueLabel(value), color = MaterialTheme.colorScheme.primary)
        },
        supportingContent = {
            Slider(
                state = sliderState,
                onValueChangeFinished = onValueChangeFinished,
                onValueChange = {
                    sliderState.value = it
                    onValueChange(it)
                },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = title }
            )
        }
    ) { Text(title) }
}

@Composable
internal fun PresetSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val model = LocalPurposeGateViewModel.current
    val uiState by model.uiState.collectAsStateWithLifecycle()
    val timerPresets = uiState.timerPresets
    val purposePresets = uiState.purposePresets
    var minuteInput by rememberSaveable { mutableStateOf("") }
    var purposeInput by rememberSaveable { mutableStateOf("") }
    fun saveTimers(next: List<Int>) {
        model.saveTimers(next)
    }
    fun savePurposes(next: List<String>) {
        model.savePurposes(next)
    }
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = { PurposeTopBar("预设管理", scrollBehavior, listState, onBack) },
        snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(padding).imePadding(),
            state = listState, contentPadding = floatingBarListPadding(padding, contentPadding), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            item { SectionHeader("定时预设", "按这里的顺序显示在停顿弹窗中") }
            item {
                PresetCard(timerPresets.map { "$it 分钟" }, "暂无自定义定时预设，弹窗保留 5 分钟。",
                    "添加分钟数", "1–9999 分钟，不能与已有预设重复", minuteInput,
                    { minuteInput = it.filter(Char::isDigit).take(4) }, true,
                    minuteInput.toIntOrNull()?.let { it in 1..9999 && it !in timerPresets } == true,
                    onAdd = {
                        val value = minuteInput.toIntOrNull()
                        if (value != null && value in 1..9999 && value !in timerPresets) {
                            saveTimers(timerPresets + value); minuteInput = ""
                            scope.launch { snackbar.showSnackbar("已添加 $value 分钟") }
                        }
                    }, onMove = { from, to -> saveTimers(timerPresets.moved(from, to)) },
                    onDelete = { index -> saveTimers(timerPresets.filterIndexed { i, _ -> i != index }) })
            }
            item { SectionHeader("目的预设", "常用目的可以添加、删除和调整顺序") }
            item {
                PresetCard(purposePresets, "暂无自定义目的预设，弹窗保留「查资料」和「娱乐」。",
                    "添加目的", "最多 12 个字，不能与已有预设重复", purposeInput,
                    { purposeInput = it.take(12) }, false,
                    purposeInput.trim().isNotEmpty() && purposeInput.trim() !in purposePresets,
                    onAdd = {
                        val value = purposeInput.trim()
                        if (value.isNotEmpty() && value !in purposePresets) {
                            savePurposes(purposePresets + value); purposeInput = ""
                            scope.launch { snackbar.showSnackbar("已添加「$value」") }
                        }
                    }, onMove = { from, to -> savePurposes(purposePresets.moved(from, to)) },
                    onDelete = { index -> savePurposes(purposePresets.filterIndexed { i, _ -> i != index }) })
            }
        }
    }
}

@Composable
private fun PresetCard(
    items: List<String>, emptyHint: String, fieldLabel: String, fieldSupporting: String,
    fieldValue: String, onFieldValueChange: (String) -> Unit, numberOnly: Boolean,
    addEnabled: Boolean, onAdd: () -> Unit, onMove: (Int, Int) -> Unit, onDelete: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        if (items.isEmpty()) InfoSurface(Symbols.PlaylistAdd, emptyHint)
        items.forEachIndexed { index, label ->
            SegmentedListItem(
                shapes = ListItemDefaults.segmentedShapes(index, items.size),
                colors = preferenceRowColors(),
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                leadingContent = { Text((index + 1).toString()) },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { onMove(index, index - 1) }, enabled = index > 0) {
                            Symbol(Symbols.KeyboardArrowUp, "上移 $label")
                        }
                        IconButton(onClick = { onMove(index, index + 1) }, enabled = index < items.lastIndex) {
                            Symbol(Symbols.KeyboardArrowDown, "下移 $label")
                        }
                        IconButton(onClick = { onDelete(index) }) {
                            Symbol(Symbols.Delete, "删除 $label", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            ) { Text(label) }
        }
        Surface(Modifier.padding(top = 12.dp), shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(fieldValue, onFieldValueChange, label = { Text(fieldLabel) },
                    supportingText = { Text(fieldSupporting) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (numberOnly) KeyboardType.Number else KeyboardType.Text),
                    shape = MaterialTheme.shapes.large, colors = childFieldColors(),
                    modifier = Modifier.fillMaxWidth())
                ExpressiveTonalButton(onClick = onAdd, enabled = addEnabled,
                    modifier = Modifier.fillMaxWidth()) {
                    Symbol(Symbols.Add, size = 20.sp)
                    Spacer(Modifier.width(8.dp)); Text("添加预设")
                }
            }
        }
    }
}

@Composable
private fun ChildSection(icon: Int, title: String, subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SymbolBadge(icon, size = 40.dp, iconSize = 22.sp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
    }
}

@Composable
private fun childFieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent)

private fun <T> List<T>.moved(from: Int, to: Int): List<T> {
    if (from == to || from !in indices || to !in indices) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}
