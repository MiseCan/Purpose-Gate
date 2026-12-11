package com.purposegate

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val capsuleDateTime = DateTimeFormatter.ofPattern("M月d日 HH:mm")

private fun capsuleTime(minute: Int) = LocalTime.ofSecondOfDay(minute * 60L).toString()
private fun capsuleStamp(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(capsuleDateTime)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SleepCapsulePage(onBack: () -> Unit, navigate: (Page) -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) { SleepCapsule.prefs(context) }
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val targetMinute = PurposeGateStore.sleepTargetMinute(context)
    val durationMinutes = PurposeGateStore.sleepDurationMinutes(context)
    val grayMinutes = PurposeGateStore.sleepGrayMinutes(context)
    val lateMinutes = PurposeGateStore.sleepLateMinutes(context)
    val reminderEnabled = PurposeGateStore.bedtimeEnabled(context)
    val checkEnabled = PurposeGateStore.bedtimeCheckEnabled(context)
    val reminderLead = PurposeGateStore.sleepReminderLeadMinutes(context)
    val reminderText = PurposeGateStore.sleepReminderText(context)
    val strength = SleepCapsule.strength(context)
    val history = remember(revision) { SleepCapsule.history(context) }
    val enabled = remember(revision) { SleepCapsule.enabled(context) }
    val active = remember(revision) { SleepCapsule.active(context) }
    val frozen = SleepCapsule.editsFrozen(context)
    val selectedApps = remember(revision) { SleepCapsule.allowed(context) }
    var showingHistory by rememberSaveable { mutableStateOf(false) }
    var editingTime by rememberSaveable { mutableStateOf(false) }
    var editingText by rememberSaveable { mutableStateOf(false) }

    fun changePlan(
        target: Int = targetMinute,
        gray: Int = grayMinutes,
        late: Int = lateMinutes,
        duration: Int = durationMinutes
    ) {
        if (!SleepCapsule.enabled(context) || SleepCapsule.editsFrozen(context)) return
        PurposeGateStore.setSleepPlan(context, target, gray, late, duration)
        revision++
        scope.launch(Dispatchers.IO) {
            SleepCapsule.schedule(context)
            BedtimeReminder.reschedule(context)
        }
    }
    var action by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun runAction(operation: () -> String?) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            message = withContext(Dispatchers.IO) {
                runCatching(operation).getOrElse { "操作未完成，请重试" }
            }
            busy = false
            revision++
        }
    }
    val configurable = enabled && !busy
    val planEditable = configurable && !frozen
    val reminderEditable = configurable && reminderEnabled

    fun rescheduleReminder() {
        revision++
        scope.launch(Dispatchers.IO) { BedtimeReminder.reschedule(context) }
    }

    val list = rememberLazyListState()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    PurposeScaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { PurposeTopBar("入眠胶囊", scroll, list, onBack) }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(padding), state = list,
            contentPadding = floatingBarListPadding(padding, contentPadding),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                SwitchRow(Symbols.Schedule, "入眠胶囊", null, enabled, enabled = !busy && !frozen) { next ->
                    runAction { "无法更新入眠胶囊设置".takeUnless { SleepCapsule.enable(context, next) } }
                }
            }
            message?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            if (active != null) item {
                val testing = preferences.getBoolean("locked_test", false)
                val title = when {
                    busy -> "正在应用限制"
                    testing -> "体验锁定已生效"
                    preferences.getBoolean("locked_apps", false) -> "限制已生效"
                    else -> "黑白屏已生效"
                }
                val earlyEnds = SleepCapsule.remainingOverrides(context)
                val summary = "预计 ${capsuleStamp(active.end)} 恢复"
                EntryCard(Symbols.Shield, title,
                    if (testing) summary else "$summary · 本月剩余 $earlyEnds 次提前结束",
                    onClick = { action = "end" }, enabled = !busy && (testing || earlyEnds > 0))
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    OptionRow(Symbols.Timer, "目标睡眠时间", capsuleTime(targetMinute),
                        { editingTime = true }, enabled = planEditable, index = 0, count = 2)
                    StepSliderRow("持续时间", SleepDurationMinutes, durationMinutes, planEditable,
                        unit = "小时", index = 1, count = 2,
                        formatValue = { minutes -> (minutes / 60).toString() + if (minutes % 60 == 0) "" else ".5" }
                    ) { changePlan(duration = it) }
                }
            }
            item(key = "bedtime_reminders") {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SectionHeader("睡前提醒")
                    SwitchRow(Symbols.Notifications, "睡前倒计时", null, enabled && reminderEnabled,
                        enabled = configurable, index = 0, count = 3) {
                        PurposeGateStore.setBedtimeEnabled(context, it)
                        rescheduleReminder()
                    }
                    StepSliderRow("提前多久显示倒计时", SleepReminderLeadMinutes, reminderLead, reminderEditable,
                        unit = "分钟", index = 1, count = 3) {
                        PurposeGateStore.setSleepReminder(context, leadMinutes = it)
                        rescheduleReminder()
                    }
                    OptionRow(Symbols.Notifications, "提醒文案", "编辑", { editingText = true },
                        subtitle = reminderText, enabled = reminderEditable, index = 2, count = 3)
                }
            }
            item(key = "sleep_calendar") {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SectionHeader("睡前月历")
                    SwitchRow(Symbols.Insights, "判断熬夜", null, enabled && checkEnabled,
                        enabled = configurable, index = 0, count = 2) {
                        PurposeGateStore.setBedtimeCheckEnabled(context, it)
                        rescheduleReminder()
                    }
                    StepSliderRow("目标时间后多久开始判断熬夜", SleepLateMinutes, lateMinutes,
                        planEditable && checkEnabled, unit = "分钟", index = 1, count = 2) { changePlan(late = it) }
                }
            }
            item(key = "scheduled_lock") {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    SectionHeader("屏幕与应用管控")
                    StepSliderRow("提前多久变黑白", SleepGrayMinutes, grayMinutes,
                        planEditable && strength != SleepStrength.REMINDER_ONLY, unit = "分钟", index = 0, count = 4) {
                        changePlan(gray = it)
                    }
                    EntryCard(Symbols.Apps, "锁定白名单", "已选择 ${selectedApps.size} 个应用",
                        { navigate(Page.CAPSULE_APPS) }, enabled = planEditable && strength == SleepStrength.LOCK_APPS,
                        index = 1, count = 4)
                    EntryCard(Symbols.Timer, "体验管控 1 分钟", null, { action = "test" },
                        enabled = configurable && active == null && strength != SleepStrength.REMINDER_ONLY,
                        index = 2, count = 4)
                    EntryCard(Symbols.Insights, "锁定记录", "${history.size} 条", { showingHistory = true },
                        enabled = configurable, index = 3, count = 4)
                }
            }
            item(key = "feature_logic") { FeatureLogicCard(SleepLogic) }
        }
    }
    if (editingTime && planEditable) {
        val time = timeAtMinute(targetMinute)
        val picker = rememberTimePickerState(time.hour, time.minute, is24Hour = true)
        PurposeBottomSheet(title = "目标睡眠时间", onDismiss = { editingTime = false }) { close ->
            item { TimeInput(picker) }
            item {
                Button(onClick = { changePlan(target = picker.hour * 60 + picker.minute); close() },
                    modifier = Modifier.fillMaxWidth()) { Text("保存") }
            }
        }
    }
    if (editingText && reminderEditable) {
        var text by rememberSaveable { mutableStateOf(reminderText) }
        PurposeBottomSheet(title = "提醒文案", onDismiss = { editingText = false }) { close ->
            item {
                OutlinedTextField(text, { text = it.take(120) }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("通知内容") }, maxLines = 4)
            }
            item {
                Button(onClick = {
                    PurposeGateStore.setSleepReminder(context, text = text.trim())
                    close()
                    rescheduleReminder()
                }, modifier = Modifier.fillMaxWidth(), enabled = text.isNotBlank()) { Text("保存") }
            }
        }
    }
    if (showingHistory && configurable) CapsuleHistorySheet(history) { showingHistory = false }
    action?.let { selected ->
        val ending = selected == "end"
        val title = if (ending) "提前结束" else "体验管控 1 分钟"
        val explanation = when {
            ending -> "本次会恢复暂停的应用和系统颜色。"
            strength == SleepStrength.GRAYSCALE -> "需要准时提醒与 Root。屏幕将切为黑白，1 分钟后恢复。"
            else -> "需要准时提醒与 Root。屏幕将切为黑白，并暂停非白名单的用户应用，1 分钟后恢复。"
        }
        PurposeBottomSheet(title = title, onDismiss = { action = null }) { close ->
            item { Text(explanation) }
            item {
                Button(onClick = {
                    close()
                    runAction {
                        if (ending) "未能立即恢复，系统会继续重试".takeUnless { SleepCapsule.endEarly(context) }
                        else SleepCapsule.startTest(context)
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("确认") }
            }
        }
    }
}

@Composable
private fun CapsuleHistorySheet(history: List<CapsuleSession>, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dates = remember(history) {
        val today = LocalDate.now()
        (6L downTo 0L).map(today::minusDays)
    }
    val zone = ZoneId.systemDefault()
    val grouped = remember(history, zone) { history.groupBy { Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() } }
    val normal = dates.map { day -> grouped[day].orEmpty().count { it.result == "准时结束" }.toDouble() }
    val early = dates.map { day -> grouped[day].orEmpty().count { it.result == "提前结束" }.toDouble() }
    val other = dates.mapIndexed { index, day -> grouped[day].orEmpty().size - normal[index] - early[index] }
    PurposeBottomSheet(title = "锁定记录", onDismiss = onDismiss) {
        if (history.isEmpty()) {
            item { Text("还没有锁定记录") }
        } else {
            item {
                HistoryBarChart(
                    labels = dates.map { "${it.monthValue}/${it.dayOfMonth}" },
                    series = listOf(
                        HistorySeries("准时结束", colors.primary, normal),
                        HistorySeries("提前结束", colors.tertiary, early),
                        HistorySeries("其他结果", colors.outline, other)
                    ),
                    stacked = true,
                    valueText = { "${it.toInt()} 次" },
                    abovePlot = { index ->
                        if (index == null) {
                            Text("近七天", style = MaterialTheme.typography.titleSmall)
                        } else {
                            Text(DashboardDetailPeriod.TODAY.title(dates[index]), style = MaterialTheme.typography.titleSmall)
                            Text("准时结束 ${normal[index].toInt()} 次 · 提前结束 ${early[index].toInt()} 次 · 其他 ${other[index].toInt()} 次")
                        }
                    }
                )
            }
            val zoneFormat = DateTimeFormatter.ofPattern("M月d日")
            history.groupBy { Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() }.forEach { (date, records) ->
                item(key = date.toString()) {
                    Text(date.format(zoneFormat), style = MaterialTheme.typography.titleSmall)
                    records.forEach {
                        Text("${capsuleStamp(it.start)} · ${it.result} · ${formatUsageDuration((it.endedAt - it.start).coerceAtLeast(0L))}",
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
