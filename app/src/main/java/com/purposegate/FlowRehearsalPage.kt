@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.purposegate

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun FlowRehearsalPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val controlEnabled = PurposeGateStore.appControlEnabled(context)
    val model = LocalPurposeGateViewModel.current
    val uiState by model.uiState.collectAsStateWithLifecycle()
    val report by FlowRehearsal.state.collectAsStateWithLifecycle()
    val active = report.active
    val candidates = remember(uiState.apps, uiState.selected, context.packageName) {
        uiState.apps.orEmpty()
            .filter { it.isSystem && it.packageName != context.packageName && it.packageName !in uiState.selected }
            .sortedWith(compareByDescending<InstalledApp> { it.packageName.contains("calculator", ignoreCase = true) }
                .thenBy { it.label })
    }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val pickTestApp = rememberAppPickerLauncher { chosen = it.packages.singleOrNull() ?: chosen }
    var strict by rememberSaveable { mutableStateOf(false) }
    var launchError by remember { mutableStateOf<String?>(null) }
    val target = candidates.firstOrNull { it.packageName == chosen } ?: candidates.firstOrNull()
    val listState = rememberLazyListState()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    LaunchedEffect(context) { FlowRehearsal.loadLast(context) }

    fun launchTarget(pkg: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    PurposeScaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { PurposeTopBar("管控流程演练", scroll, listState, onBack) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().consumeWindowInsets(padding),
            state = listState,
            contentPadding = floatingBarListPadding(padding, contentPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text(
                    "演练使用临时秒级规则，不写入日常管控统计。回到此页查看结果、重开测试应用或结束演练。",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            if (active == null) {
                item {
                    OptionRow(Symbols.Apps, "测试应用", target?.label ?: "暂无可用应用",
                        onClick = {
                            pickTestApp.launch(AppPickerRequest(AppPickerMode.REHEARSAL, "选择测试应用",
                                setOfNotNull(target?.packageName), candidates.map { it.packageName }))
                        }, enabled = candidates.isNotEmpty())
                }
                item {
                    SwitchRow(Symbols.Shield, "演练严格退出", "需要 Root，会实际关闭选中的测试应用", strict) {
                        strict = it
                    }
                }
                item {
                    ExpressiveButton(
                        onClick = {
                            val pkg = target?.packageName ?: return@ExpressiveButton
                            launchError = null
                            FlowRehearsal.start(pkg, strict)
                            if (!launchTarget(pkg)) FlowRehearsal.finish(context, "无法启动测试应用")
                        },
                        enabled = controlEnabled && uiState.serviceEnabled && target != null,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("开始演练") }
                }
                if (!controlEnabled) item { Text("请先在「设置 → 应用管控」开启应用管控") }
                else if (!uiState.serviceEnabled) item { Text("请先开启 PurposeGate 无障碍服务") }
            } else {
                item {
                    ExpressiveButton(onClick = {
                        launchError = if (launchTarget(active.packageName)) null else "无法启动测试应用"
                    }, modifier = Modifier.fillMaxWidth()) { Text("重新打开测试应用") }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ExpressiveTonalButton(onClick = { FlowRehearsal.finish(context, "演练已结束") },
                            modifier = Modifier.weight(1f)) { Text("结束并保存结果") }
                        ExpressiveOutlinedButton(onClick = { FlowRehearsal.finish(context, "演练已取消") },
                            modifier = Modifier.weight(1f)) { Text("取消演练") }
                    }
                }
            }
            (launchError ?: report.endReason)?.let { message ->
                item { Text(message, color = MaterialTheme.colorScheme.primary) }
            }
            item {
                SectionHeader("流程与结果", "未执行的步骤显示未测")
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    RehearsalCheck.entries.forEachIndexed { index, check ->
                        val result = report.results[check]
                        SegmentedListItem(
                            shapes = ListItemDefaults.segmentedShapes(index, RehearsalCheck.entries.size),
                            colors = preferenceRowColors(),
                            modifier = Modifier.fillMaxWidth(),
                            supportingContent = { Text(result?.detail ?: check.instruction) },
                            trailingContent = {
                                Text(when (result?.passed) { true -> "通过"; false -> "失败"; null -> "未测" })
                            }
                        ) { Text(check.label) }
                    }
                }
            }
        }
    }
}
