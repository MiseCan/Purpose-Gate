package com.purposegate

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.DateFormat
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date

private const val NutstoreWebDavUrl = "https://dav.jianguoyun.com/dav/"

@Composable
internal fun WebDavBackupSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val previous = remember(context) { runCatching { PurposeCloudBackup.config(context) }.getOrNull() }
    val previousUrl = previous?.url.orEmpty()
    var usePreset by remember {
        mutableStateOf(previousUrl.isEmpty() || previousUrl.trimEnd('/').equals(NutstoreWebDavUrl.trimEnd('/'), ignoreCase = true))
    }
    var customUrl by remember { mutableStateOf(if (usePreset) "" else previousUrl) }
    val url = if (usePreset) NutstoreWebDavUrl else customUrl
    var user by remember { mutableStateOf(previous?.user.orEmpty()) }
    var password by remember { mutableStateOf(previous?.password.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    PurposeBottomSheet(title = "WebDAV 配置", onDismiss = onDismiss) { close ->
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ConnectedChoiceButtons(listOf("坚果云", "自定义"), if (usePreset) 0 else 1, onSelect = { index ->
                    if (!busy && usePreset != (index == 0)) {
                        usePreset = index == 0
                        password = ""
                        error = null
                    }
                })
                AnimatedSheetContent(usePreset, "WebDAV provider") { preset ->
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (preset) {
                            Text(NutstoreWebDavUrl)
                        } else {
                            OutlinedTextField(customUrl, {
                                if (customUrl != it) password = ""
                                customUrl = it
                            }, label = { Text("HTTPS 服务器地址") },
                                singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !busy)
                        }
                        OutlinedTextField(user, { user = it }, label = { Text(if (preset) "坚果云邮箱" else "账号") },
                            singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !busy)
                    }
                }
                OutlinedTextField(password, { password = it }, label = { Text("应用密码") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !busy,
                    visualTransformation = PasswordVisualTransformation())
                error?.let { Text(it) }
                Button(
                    enabled = !busy && url.isNotBlank() && user.isNotBlank() && password.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                PurposeCloudBackup.configure(context, WebDavBackupConfig(url.trim(), user.trim(), password))
                                close()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                error = if (failure is IllegalArgumentException || failure is IllegalStateException)
                                    failure.message ?: "连接失败" else "连接失败，请检查地址或网络"
                            } finally {
                                busy = false
                            }
                        }
                    }
                ) { Text(if (busy) "正在测试连接…" else "测试连接并保存") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CloudBackupPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember(context) { PurposeCloudBackup.prefs(context) }
    val snackbar = remember { SnackbarHostState() }
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(settings) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        settings.registerOnSharedPreferenceChangeListener(listener)
        onDispose { settings.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val values = remember(settings, revision) { settings.all }
    val configured = "config" in values
    var busy by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<JSONObject?>(null) }
    var confirmUpload by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var showLocalCleanup by rememberSaveable { mutableStateOf(false) }
    val progress by PurposeCloudBackup.progress.collectAsStateWithLifecycle()
    val working = busy || progress != null

    fun runAction(success: String? = null, action: suspend () -> Unit) {
        if (working) return
        busy = true
        scope.launch {
            try {
                action()
                if (success != null) snackbar.showSnackbar(success)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val error = if (failure is IllegalArgumentException || failure is IllegalStateException)
                    failure.message ?: "操作失败" else "操作失败，请检查文件或网络"
                snackbar.showSnackbar(error)
            } finally {
                busy = false
            }
        }
    }

    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runAction("备份已导出") {
            withContext(Dispatchers.IO) {
                val bytes = PurposeBackupData.capture(context)
                    .toString().toByteArray(Charsets.UTF_8)
                require(bytes.size <= BackupLimit) { "备份文件过大" }
                val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("无法写入所选文件")
                output.use { it.write(bytes) }
            }
        }
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runAction {
            preview = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { PurposeBackupData.parse(it.readBackupBytes()) }
                    ?: error("无法读取所选文件")
            }
        }
    }

    val listState = rememberLazyListState()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { PurposeTopBar("云同步与本地备份", scroll, listState, onBack) },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().consumeWindowInsets(padding),
            state = listState,
            contentPadding = floatingBarListPadding(padding, contentPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                val lastBackup = values["last_https_backup"] as? Long
                val status = when {
                    working -> progress?.label ?: "正在处理备份"
                    !configured -> "尚未配置 WebDAV"
                    lastBackup == null -> "还没有上传备份"
                    else -> "上次备份 ${DateFormat.getDateTimeInstance().format(Date(lastBackup))}"
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("云同步", if (working) status else values["error"] as? String ?: status)
                    progress?.let { operation ->
                        val fraction = operation.fraction
                        if (fraction == null) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                            Text("${(fraction * 100).toInt()}%")
                        }
                    }
                    if (configured) {
                        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                            SwitchRow(Symbols.Schedule, "自动云备份", "联网时每天尝试备份一次",
                                values["automatic"] == true, enabled = !working, index = 0, count = 4) {
                                PurposeCloudBackup.schedule(context, it)
                            }
                            EntryCard(Symbols.Apps, "立即备份到云端", "通过 HTTPS 上传备份", onClick = { confirmUpload = true },
                                enabled = !working, index = 1, count = 4)
                            EntryCard(Symbols.Schedule, "从云端恢复", "下载备份并预览", onClick = {
                                runAction { preview = PurposeCloudBackup.download(context) }
                            }, enabled = !working, index = 2, count = 4)
                            EntryCard(Symbols.Delete, "清空云端数据", "删除已上传的 PurposeGate 备份",
                                onClick = { confirmClear = true }, enabled = !working, index = 3, count = 4)
                        }
                    } else Text("云备份需要 WebDAV 配置，可在设置的「权限与配置」中填写。")
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("本地备份", "通过系统文件选择器读写备份")
                    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        EntryCard(Symbols.Apps, "导出备份", "保存含完整历史的 JSON 文件",
                            onClick = { exportFile.launch("PurposeGate-${LocalDate.now()}.json") },
                            enabled = !busy, index = 0, count = 3)
                        EntryCard(Symbols.Schedule, "导入备份", "预览后合并到本机",
                            onClick = { importFile.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) },
                            enabled = !working, index = 1, count = 3)
                        EntryCard(Symbols.Delete, "清理本机数据", "按看板功能和日期删除记录",
                            onClick = { showLocalCleanup = true }, enabled = !working, index = 2, count = 3)
                    }
                }
            }
        }
    }

    if (showLocalCleanup) {
        DashboardCleanupSheet(onDismiss = { showLocalCleanup = false }) { sections, from, through ->
            runAction("所选本机记录已清理") {
                withContext(Dispatchers.IO) {
                    PurposeBackupData.clearDashboardHistory(context, sections, from, through)
                }
            }
        }
    }

    if (confirmUpload) PurposeBottomSheet(title = "备份到云端", onDismiss = { confirmUpload = false }) { close ->
        item { Text("备份通过 HTTPS 上传，包含设置、活动位置、常用地点、睡前判断、收支通知原文及用量会话。云端文件为 JSON，可直接读取。") }
        item {
            Button(onClick = {
                close()
                runAction("云备份已更新") { PurposeCloudBackup.upload(context) }
            }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("备份") }
        }
    }

    if (confirmClear) PurposeBottomSheet(title = "清空云端数据", onDismiss = { confirmClear = false }) { close ->
        item { Text("将删除 WebDAV 上的新旧备份，并暂停自动云备份。本机记录会保留。") }
        item {
            Button(onClick = {
                close()
                runAction("云端备份已清空") { PurposeCloudBackup.clear(context) }
            }, enabled = !working, modifier = Modifier.fillMaxWidth()) { Text("确认清空") }
        }
    }

    preview?.let { backup ->
        val createdAt = Date(backup.getLong("createdAt"))
        val ledgerCount = backup.getJSONObject("ledger").getJSONArray("entries").length()
        PurposeBottomSheet(title = "备份预览", onDismiss = { preview = null }) { close ->
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(DateFormat.getDateTimeInstance().format(createdAt))
                    Text("包含收支记录 $ledgerCount 条，以及已备份的设置和活动历史。")
                    Text("合并时保留本机已有设置和同一条记录，补入备份中缺少的内容。")
                }
            }
            item {
                Button(onClick = {
                    close()
                    runAction("备份已合并") {
                        withContext(Dispatchers.IO) { PurposeBackupData.restore(context, backup) }
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("合并到本机") }
            }
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DashboardCleanupSheet(
    onDismiss: () -> Unit,
    onConfirm: (Set<DashboardHistoryData>, LocalDate?, LocalDate?) -> Unit
) {
    val today = LocalDate.now()
    val categories = DashboardHistoryData.entries
    var selectedNames by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var customDates by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val latest = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val picker = rememberDateRangePickerState(
        yearRange = 2000..today.year,
        selectableDates = remember(latest) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= latest
            }
        }
    )
    val selected = categories.filter { it.name in selectedNames }.toSet()
    val from = picker.selectedStartDateMillis?.let { Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate() }
    val through = picker.selectedEndDateMillis?.let { Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate() }

    PurposeSheetWindow(onDismiss, animateHeight = false) { modifier, close ->
        AnimatedSheetContent(confirming, "local cleanup step", modifier) { showConfirmation ->
            SheetList(Modifier, title = if (showConfirmation) "确认清理" else "清理本机数据") {
                if (showConfirmation) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(selected.joinToString("、") { it.label })
                            Text(if (customDates) "$from 至 $through（含首尾日期）" else "全部时间")
                            Text("删除所选本机历史记录，设置、云端备份和导出的文件会保留。")
                        }
                    }
                    item {
                        Button(
                            onClick = {
                                onConfirm(selected, from.takeIf { customDates }, through.takeIf { customDates })
                                close()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("确认删除") }
                        TextButton(onClick = { confirming = false }, modifier = Modifier.fillMaxWidth()) { Text("返回修改") }
                    }
                } else {
                    item {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            FilterChip(selected = selected.size == categories.size, onClick = {
                                selectedNames = if (selected.size == categories.size) arrayListOf()
                                    else ArrayList(categories.map { it.name })
                            }, label = { Text("全部功能") })
                            categories.forEach { category ->
                                val checked = category in selected
                                FilterChip(selected = checked, onClick = {
                                    selectedNames = ArrayList(if (checked) selectedNames - category.name else selectedNames + category.name)
                                }, label = { Text(category.label) })
                            }
                        }
                    }
                    item {
                        ConnectedChoiceButtons(listOf("全部时间", "选择日期"), if (customDates) 1 else 0,
                            onSelect = { customDates = it == 1 })
                    }
                    item {
                        AnimatedSheetContent(customDates, "local cleanup dates") { showDates ->
                            if (showDates) {
                                DateRangePicker(
                                    state = picker,
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 438.dp).padding(bottom = 18.dp)
                                )
                            }
                        }
                        Button(
                            onClick = { confirming = true },
                            enabled = selected.isNotEmpty() && (!customDates || from != null && through != null),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("检查清理范围") }
                    }
                }
            }
        }
    }
}
