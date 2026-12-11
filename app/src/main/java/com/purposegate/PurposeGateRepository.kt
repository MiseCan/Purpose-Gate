package com.purposegate

import android.content.Context
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime

/** UI data access; persistence and service notifications stay in PurposeGateStore. */
internal class PurposeGateRepository(context: Context) {
    private val context = context.applicationContext
    val changes get() = PurposeGateStore.observeChanges(context) { key ->
        key in viewModelSettings || key.startsWith("focus_rule_") || key.startsWith("bedtime_") ||
            key.startsWith("sleep_")
    }

    val usageChanges get() = PurposeGateStore.observeChanges(context) { key ->
        key == "selected_packages" || key.startsWith("history_") ||
            key.startsWith("focus_day") || key.startsWith("focus_used_") ||
            key == "usage_history_start_day" || key == UsageSessionCleanupCutoff
    }

    fun selectedPackages() = PurposeGateStore.selectedPackages(context)

    fun loadHistories(packages: Set<String>, day: java.time.LocalDate) =
        PurposeGateStore.appUsageHistories(context, packages, day)

    fun snapshot(previous: PurposeGateUiState): PurposeGateUiState {
        val selected = PurposeGateStore.selectedPackages(context)
        val now = ZonedDateTime.now()
        val month = YearMonth.from(now)
        val confirmations = PurposeGateStore.bedtimeConfirmations(context)
        val schedule = PurposeGateStore.bedtimeSchedule(context)
        val today = now.toLocalDate()
        val start = schedule.startDate(today).atTime(schedule.start).atZone(now.zone)
        val end = today.atTime(schedule.end).atZone(now.zone)
        val enabledSince = PurposeGateStore.bedtimeEnabledSince(context)
        return previous.copy(
            selected = selected,
            serviceEnabled = isAccessibilityServiceEnabled(context),
            strictExitEnabled = PurposeGateStore.strictExitEnabled(context),
            rootKeepAliveEnabled = PurposeGateStore.rootKeepAliveEnabled(context),
            usageAccess = hasUsageStatsAccess(context),
            globalRule = PurposeGateStore.globalFocusRule(context),
            rules = selected.associateWith { PurposeGateStore.focusRule(context, it) },
            ownRules = selected.filterTo(mutableSetOf()) { PurposeGateStore.hasFocusRule(context, it) },
            alpha = PurposeGateStore.overlayAlpha(context),
            scale = PurposeGateStore.overlayScale(context),
            timerPresets = PurposeGateStore.timerPresets(context),
            purposePresets = PurposeGateStore.purposePresets(context),
            bedtimeToday = now.toLocalDate(),
            bedtimePending = enabledSince != null && enabledSince <= start.toInstant().toEpochMilli() &&
                !now.isBefore(start) && now.isBefore(end),
            bedtimeDays = (1..month.lengthOfMonth()).filter { month.atDay(it).toString() in confirmations },
            bedtimeConfirmations = confirmations,
            bedtimeFailures = PurposeGateStore.bedtimeFailures(context)
        )
    }

    fun refreshBedtime() {
        if (!SleepCapsule.enabled(context)) return
        BedtimeReminder.reschedule(context)
        BedtimeCheck.settle(context)
    }

    fun loadDashboardUsage(): DashboardUsage {
        val today = java.time.LocalDate.now()
        val live = dashboardSystemUsage(context, System.currentTimeMillis())
        val restored = PurposeBackupData.restoredSystemUsage(context)
        val history = restored.filterKeys { it < today && !it.isBefore(today.minusDays(7)) }
        return DashboardUsage(live.today ?: restored[today], history + live.previousDays)
    }

    fun loadApps() = AppPickerCache.load(context, AppPickerCache.ListType.LAUNCHER)
    fun saveStrictExit(enabled: Boolean) = PurposeGateStore.setStrictExitEnabled(context, enabled)

    fun saveRootKeepAlive(enabled: Boolean) = PurposeGateStore.setRootKeepAliveEnabled(context, enabled)
    fun rootKeepAliveNeedsUpdate() = PurposeGateStore.rootKeepAliveNeedsUpdate(context)
    fun selectApp(pkg: String, selected: Boolean) = PurposeGateStore.setSelectedPackages(
        context, PurposeGateStore.selectedPackages(context).setMembership(pkg, selected))
    fun saveRule(pkg: String?, rule: AppFocusRule?) {
        when {
            pkg == null -> PurposeGateStore.setGlobalFocusRule(context, requireNotNull(rule))
            rule == null -> PurposeGateStore.clearFocusRule(context, pkg)
            else -> PurposeGateStore.setFocusRule(context, pkg, rule)
        }
    }
    fun saveAlpha(value: Float) = PurposeGateStore.setOverlayAlpha(context, value)
    fun saveScale(value: Float) = PurposeGateStore.setOverlayScale(context, value)
    fun saveTimers(values: List<Int>) = PurposeGateStore.setTimerPresets(context, values)
    fun savePurposes(values: List<String>) = PurposeGateStore.setPurposePresets(context, values)
}

private val viewModelSettings = setOf(
    "selected_packages", "global_focus_rule", "strict_task_exit", "root_keep_alive",
    "overlay_alpha", "overlay_scale", "timer_presets", "purpose_presets"
)
