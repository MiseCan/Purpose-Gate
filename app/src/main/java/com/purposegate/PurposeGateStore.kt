package com.purposegate

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate


object PurposeGateStore {
    private const val PREFS = "purpose_gate"
    private const val KEY_SELECTED = "selected_packages"
    private const val KEY_MODES = "modes"
    private const val KEY_OVERLAY_ALPHA = "overlay_alpha"
    private const val KEY_OVERLAY_SCALE = "overlay_scale"
    private const val KEY_TIMER_PRESETS = "timer_presets"
    private const val KEY_PURPOSE_PRESETS = "purpose_presets"

    const val MODE_TIMER = "timer"
    const val MODE_PURPOSE = "purpose"



    val DEFAULT_TIMER_PRESETS = listOf(5, 15, 30)
    val DEFAULT_PURPOSE_PRESETS = listOf("查资料", "娱乐")

    internal fun ledgerPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences("notification_ledger", Context.MODE_PRIVATE)

    internal fun backupPreferences(context: Context) = prefs(context)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    internal fun themePalette(context: Context): ThemePalette {
        val data = prefs(context)
        return ThemePalette(
            dynamic = data.getBoolean("theme_dynamic", true),
            seed = ThemeSeed.entries.firstOrNull { it.name == data.getString("theme_seed", null) }
                ?: ThemeSeed.TEAL,
            style = com.materialkolor.PaletteStyle.entries.firstOrNull {
                it.name == data.getString("theme_palette_style", null)
            } ?: com.materialkolor.PaletteStyle.TonalSpot,
            spec = com.materialkolor.dynamiccolor.ColorSpec.SpecVersion.entries.firstOrNull {
                it.name == data.getString("theme_color_spec", null)
            } ?: com.materialkolor.dynamiccolor.ColorSpec.SpecVersion.SPEC_2025
        )
    }

    internal fun setThemePalette(context: Context, palette: ThemePalette) {
        prefs(context).edit()
            .putString("theme_seed", palette.seed.name)
            .putBoolean("theme_dynamic", palette.dynamic)
            .putString("theme_palette_style", palette.style.name)
            .putString("theme_color_spec", palette.spec.name)
            .apply()
    }

    internal fun predictiveBackEnabled(context: Context): Boolean =
        prefs(context).getBoolean("enable_predictive_back", true)

    internal fun setPredictiveBackEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("enable_predictive_back", enabled).apply()
    }

    private const val KEY_ENTERTAINMENT_APPS = "daily_activity_entertainment_apps"

    internal fun entertainmentApps(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_ENTERTAINMENT_APPS, emptySet())?.toSet().orEmpty()

    @Synchronized
    internal fun selectEntertainmentApp(context: Context, packageName: String, selected: Boolean) {
        val apps = entertainmentApps(context)
        val next = if (selected) apps + packageName else apps - packageName
        prefs(context).edit().putStringSet(KEY_ENTERTAINMENT_APPS, next).apply()
    }

    internal val defaultActivityPresets = listOf("工作", "娱乐", "通勤", "休息")

    internal fun customActivityPresets(context: Context): List<String> =
        prefs(context).getString("daily_activity_presets", null).orEmpty().lineSequence()
            .map(String::trim).filter { it.isNotEmpty() && it !in defaultActivityPresets }.distinct().toList()

    @Synchronized
    internal fun updateCustomActivityPresets(context: Context, change: (List<String>) -> List<String>) {
        val presets = change(customActivityPresets(context)).map(String::trim)
            .filter { it.isNotEmpty() && it !in defaultActivityPresets }.distinct()
        prefs(context).edit().putString("daily_activity_presets", presets.joinToString("\n")).apply()
    }

    private val defaultActivitySettings = DailyActivitySettings()
    @Volatile private var cachedActivitySettings: Pair<String, DailyActivitySettings>? = null

    internal fun dailyActivitySettings(context: Context): DailyActivitySettings {
        val stored = prefs(context).getString("daily_activity_settings", null) ?: return defaultActivitySettings
        cachedActivitySettings?.let { (raw, settings) -> if (raw == stored) return settings }
        val settings = runCatching {
            val json = org.json.JSONObject(stored)
            DailyActivitySettings(
                json.getBoolean("enabled"), json.getInt("interval"),
                java.time.LocalTime.parse(json.getString("start")),
                java.time.LocalTime.parse(json.getString("end")),
                autoEntertainment = json.optBoolean("autoEntertainment"),
                switchSeconds = json.optInt("switchSeconds").takeIf { it in ActivitySwitchSeconds }
                    ?: DefaultActivitySwitchSeconds,
                interruptionSeconds = json.optInt("interruptionSeconds", DefaultActivityInterruptionSeconds)
                    .takeIf { it in ActivityInterruptionSeconds } ?: DefaultActivityInterruptionSeconds
            )
        }.getOrDefault(defaultActivitySettings)
        cachedActivitySettings = stored to settings
        return settings
    }

    internal fun setDailyActivitySettings(context: Context, value: DailyActivitySettings) {
        val json = org.json.JSONObject()
            .put("enabled", value.enabled).put("interval", value.interval)
            .put("start", value.start.toString()).put("end", value.end.toString())
            .put("autoEntertainment", value.autoEntertainment)
            .put("switchSeconds", value.switchSeconds)
            .put("interruptionSeconds", value.interruptionSeconds)
        prefs(context).edit().putString("daily_activity_settings", json.toString()).apply()
    }

    internal fun pendingActivityReminder(context: Context): PendingActivityReminder? {
        val data = prefs(context)
        val id = data.getLong("daily_activity_pending_id", 0L)
        if (id == 0L) return null
        return PendingActivityReminder(id, data.getLong("daily_activity_pending_after", 0L),
            data.getLong("daily_activity_pending_expiry", 0L),
            data.getBoolean("daily_activity_pending_automatic", false))
    }

    internal fun setPendingActivityReminder(context: Context, reminder: PendingActivityReminder?) {
        prefs(context).edit()
            .putLong("daily_activity_pending_id", reminder?.id ?: 0L)
            .putLong("daily_activity_pending_after", reminder?.shownAfter ?: 0L)
            .putLong("daily_activity_pending_expiry", reminder?.expiresAt ?: 0L)
            .putBoolean("daily_activity_pending_automatic", reminder?.automatic == true)
            .apply()
    }

    internal fun activityHiddenAddressWords(context: Context): Set<String> =
        prefs(context).getStringSet("activity_hidden_address_words", emptySet()).orEmpty()

    internal fun setActivityHiddenAddressWords(context: Context, words: Set<String>) {
        prefs(context).edit().putStringSet("activity_hidden_address_words", words).apply()
    }

    internal fun activityPlaces(context: Context): List<ActivityPlace> {
        val rows = org.json.JSONArray(prefs(context).getString("activity_places", "[]"))
        return List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            ActivityPlace(row.getLong("id"), row.getString("name"),
                ActivityCoordinates(row.getDouble("lat"), row.getDouble("lng")), row.getInt("radius"))
        }
    }

    @Synchronized
    internal fun updateActivityPlaces(context: Context, change: (List<ActivityPlace>) -> List<ActivityPlace>) {
        val rows = org.json.JSONArray()
        change(activityPlaces(context)).forEach { place ->
            rows.put(org.json.JSONObject().put("id", place.id).put("name", place.name)
                .put("lat", place.location.latitude).put("lng", place.location.longitude)
                .put("radius", place.radiusMeters))
        }
        prefs(context).edit().putString("activity_places", rows.toString()).apply()
    }

    internal const val ScreenUseRecords = "continuous_screen_use"

    internal fun screenUseSessions(context: Context): List<ScreenUseSession> {
        val rows = HistoryRows.rows(context, HistoryRows.Kind.SCREEN)
        return List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            ScreenUseSession(row.getLong("at"), row.getLong("end"), row.getLong("usedMs"))
        }
    }

    private fun screenUseJson(session: ScreenUseSession) = org.json.JSONObject()
        .put("id", session.start).put("at", session.start).put("end", session.end).put("usedMs", session.usedMs)

    internal fun didRepairScreenUseHistory(context: Context): Boolean =
        prefs(context).getBoolean("screen_use_history_repaired", false)

    @Synchronized
    internal fun finishScreenUseHistoryRepair(context: Context, systemPeriods: List<ScreenUseSession>) {
        if (didRepairScreenUseHistory(context)) return
        val recordedApps = dailyActivityRecords(context).filter { (it.usedMs ?: 0L) > 0L && it.endedAt != null }
        val original = screenUseSessions(context)
        val recovered = systemPeriods.flatMap { period ->
            val apps = recordedApps.filter { it.at < period.end && checkNotNull(it.endedAt) > period.start }
            if (apps.isEmpty()) return@flatMap emptyList()
            var start = maxOf(period.start, apps.minOf { it.at })
            val end = minOf(period.end, apps.maxOf { checkNotNull(it.endedAt) })
            buildList {
                original.asSequence().filter { it.start < end && it.end > start }
                    .sortedBy { it.start }.forEach { saved ->
                        if (saved.start > start) add(ScreenUseSession(start, saved.start, saved.start - start))
                        start = maxOf(start, saved.end)
                    }
                if (start < end) add(ScreenUseSession(start, end, end - start))
            }
        }.sortedByDescending { it.start }.take((4000 - original.size).coerceAtLeast(0))
        if (recovered.isNotEmpty()) {
            // Keep existing session IDs intact so the accessibility service can still update them.
            HistoryRows.merge(context, HistoryRows.Kind.SCREEN, org.json.JSONArray(recovered.map(::screenUseJson)))
        }
        prefs(context).edit().putBoolean("screen_use_history_repaired", true).apply()
        android.util.Log.i("ScreenUseHistory", "Repaired periods: ${recovered.size}")
    }

    internal fun dailyActivityRecords(context: Context): List<DailyActivityRecord> {
        val rows = HistoryRows.rows(context, HistoryRows.Kind.ACTIVITY)
        return List(rows.length()) { activityRecord(rows.getJSONObject(it)) }
    }

    internal fun dailyActivityRecord(context: Context, id: Long): DailyActivityRecord? =
        HistoryRows.row(context, HistoryRows.Kind.ACTIVITY, id.toString())?.let(::activityRecord)

    private fun activityRecord(row: org.json.JSONObject): DailyActivityRecord =
        DailyActivityRecord(
            row.getLong("id"), row.getLong("at"), row.optString("app").ifEmpty { null },
            row.optString("category").ifEmpty { null }, row.optString("note"),
            row.optString("appPackage").ifEmpty { null },
            if (row.has("lat") && row.has("lng"))
                ActivityCoordinates(row.getDouble("lat"), row.getDouble("lng")) else null,
            row.optString("placeName").ifEmpty { null },
            row.optString("systemPlaceName").ifEmpty { null },
            row.optString("systemFullAddress").ifEmpty { null },
            row.optLong("usedMs", -1).takeIf { it >= 0 },
            row.optBoolean("locationSample"),
            row.optLong("endedAt", -1L).takeIf { it >= row.getLong("at") }
        )

    internal fun pendingActivityRecord(context: Context, id: Long): DailyActivityRecord? {
        val pending = pendingActivityReminder(context)
        if (pending?.id != id || pending.expiresAt <= System.currentTimeMillis()) return null
        return dailyActivityRecord(context, id)?.takeIf { it.category == null }
    }

    @Synchronized
    internal fun saveReminderApp(context: Context, id: Long, packageName: String) {
        val record = pendingActivityRecord(context, id) ?: return
        if (record.appPackage != null) return
        saveDailyActivity(context, record.copy(app = context.appDisplayName(packageName), appPackage = packageName))
    }

    @Synchronized
    internal fun saveReminderLocation(context: Context, id: Long, point: ActivityCoordinates) {
        val record = pendingActivityRecord(context, id) ?: return
        if (record.location != null) return
        saveDailyActivity(context, record.copy(
            location = point,
            placeName = matchActivityPlace(point, activityPlaces(context))
        ))
    }

    @Synchronized
    internal fun markActivityReminderAutomatic(context: Context, id: Long): Boolean {
        val pending = pendingActivityReminder(context) ?: return false
        if (pending.id != id || pendingActivityRecord(context, id) == null) return false
        setPendingActivityReminder(context, pending.copy(automatic = true))
        return true
    }

    @Synchronized
    internal fun completeActivityReminder(
        context: Context, id: Long, category: String, automatic: Boolean = false
    ): Boolean {
        val record = if (automatic) {
            val pending = pendingActivityReminder(context)
            if (pending?.id != id || !pending.automatic) return false
            dailyActivityRecord(context, id)?.takeIf { it.category == null }
        } else {
            pendingActivityRecord(context, id)
        } ?: return false
        return saveDailyActivity(context, record.copy(category = category, note = ""))
    }

    @Synchronized
    internal fun saveSystemActivityPlace(
        context: Context, id: Long, point: ActivityCoordinates, place: SystemActivityPlace
    ) {
        val current = dailyActivityRecord(context, id)?.takeIf { it.location == point } ?: return
        if (current.systemPlaceName == null) {
            saveDailyActivity(context, current.copy(
                systemPlaceName = place.shortName,
                systemFullAddress = place.fullAddress
            ))
        }
    }

    @Synchronized
    internal fun saveDailyActivity(
        context: Context, record: DailyActivityRecord, onlyNew: Boolean = false, onlyExisting: Boolean = false
    ): Boolean {
        return HistoryRows.put(context, HistoryRows.Kind.ACTIVITY, activityRecordJson(record), onlyNew, onlyExisting)
    }

    private fun activityRecordJson(record: DailyActivityRecord): org.json.JSONObject =
        org.json.JSONObject().put("id", record.id).put("at", record.at)
                .put("app", record.app).put("category", record.category).put("note", record.note)
                .put("appPackage", record.appPackage).put("placeName", record.placeName)
                .put("systemPlaceName", record.systemPlaceName)
                .put("systemFullAddress", record.systemFullAddress)
                .put("usedMs", record.usedMs).put("locationSample", record.locationSample).put("endedAt", record.endedAt)
                .put("lat", record.location?.latitude).put("lng", record.location?.longitude)

    @Synchronized
    internal fun saveTimelineCheckpoints(
        context: Context, activity: List<Pair<DailyActivityRecord, Boolean>>,
        screen: List<Pair<ScreenUseSession, Boolean>>
    ): Pair<List<Boolean>, List<Boolean>> {
        val labels = mutableMapOf<String, String>()
        val apps = activity.map { (row, existing) ->
            val named = if (row.app == null && row.appPackage != null) {
                val previous = if (existing) dailyActivityRecord(context, row.id)?.app else null
                row.copy(app = previous ?: labels.getOrPut(row.appPackage) { context.appDisplayName(row.appPackage) })
            } else row
            activityRecordJson(named) to existing
        }
        return HistoryRows.putTimeline(context, apps, screen.map { (row, existing) -> screenUseJson(row) to existing })
    }

    internal fun strictExitEnabled(context: Context): Boolean =
        prefs(context).getBoolean("strict_task_exit", false)

    internal fun setStrictExitEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("strict_task_exit", enabled).apply()
    }

    internal fun rootKeepAliveEnabled(context: Context) =
        prefs(context).getBoolean("root_keep_alive", false)

    internal fun setRootKeepAliveEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit()
            .putBoolean("root_keep_alive", enabled)
            .putInt("root_keep_alive_script_version", RootKeepAlive.SCRIPT_VERSION)
            .apply()
    }

    internal fun rootKeepAliveNeedsUpdate(context: Context): Boolean =
        rootKeepAliveEnabled(context) &&
            prefs(context).getInt("root_keep_alive_script_version", 1) < RootKeepAlive.SCRIPT_VERSION

    internal fun bedtimeEnabled(context: Context) = prefs(context).getBoolean("bedtime_enabled", false)

    internal fun setBedtimeEnabled(context: Context, enabled: Boolean) {
        // Save the legacy calendar opt-in before editing the former combined switch.
        val check = bedtimeCheckEnabled(context)
        prefs(context).edit().putBoolean("bedtime_check_enabled", check)
            .putBoolean("bedtime_enabled", enabled).apply()
    }

    internal fun bedtimeCheckEnabled(context: Context): Boolean =
        prefs(context).getBoolean("bedtime_check_enabled", bedtimeEnabled(context))

    @Synchronized
    internal fun setBedtimeCheckEnabled(context: Context, enabled: Boolean) {
        val editor = prefs(context).edit().putBoolean("bedtime_check_enabled", enabled)
        if (enabled) editor.putLong("bedtime_enabled_since", System.currentTimeMillis())
        else editor.remove("bedtime_enabled_since")
        editor.apply()
    }

    internal fun restartBedtimeCheck(context: Context) {
        if (bedtimeCheckEnabled(context)) {
            prefs(context).edit().putLong("bedtime_enabled_since", System.currentTimeMillis()).apply()
        }
    }

    @Synchronized
    internal fun bedtimeEnabledSince(context: Context): Long? {
        if (!SleepCapsule.enabled(context) || !bedtimeCheckEnabled(context)) return null
        val preferences = prefs(context)
        if (preferences.contains("bedtime_enabled_since")) {
            return preferences.getLong("bedtime_enabled_since", Long.MAX_VALUE)
        }
        val now = System.currentTimeMillis()
        preferences.edit().putLong("bedtime_enabled_since", now).apply()
        return now
    }

    internal fun bedtimeEvaluated(context: Context, date: LocalDate) =
        prefs(context).getLong("bedtime_evaluated_day", Long.MIN_VALUE) == date.toEpochDay()

    @Synchronized
    internal fun finishBedtimeCheck(context: Context, enabledSince: Long, date: LocalDate, assessment: BedtimeAssessment) {
        if (bedtimeEnabledSince(context) != enabledSince) return
        val editor = prefs(context).edit().putLong("bedtime_evaluated_day", date.toEpochDay())
        when (assessment.result) {
            BedtimeCheckResult.IDLE ->
                editor.putStringSet("bedtime_confirmations", bedtimeConfirmations(context) + date.toString())
            BedtimeCheckResult.USED -> editor
                .putStringSet("bedtime_failures", bedtimeFailures(context) + date.toString())
                .putStringSet("bedtime_evidence_$date", assessment.signals.map {
                    "${it.timestamp}:${it.type}"
                }.toSet())
        }
        editor.apply()
    }

    internal fun bedtimeConfirmations(context: Context): Set<String> =
        prefs(context).getStringSet("bedtime_confirmations", emptySet()).orEmpty()

    internal fun bedtimeFailures(context: Context): Set<String> =
        prefs(context).getStringSet("bedtime_failures", emptySet()).orEmpty()

    internal fun bedtimeUsageSignals(context: Context, date: LocalDate): List<BedtimeUsageSignal> =
        prefs(context).getStringSet("bedtime_evidence_$date", emptySet()).orEmpty().mapNotNull { signal ->
            val timestamp = signal.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
            val type = signal.substringAfter(':', "").toIntOrNull() ?: return@mapNotNull null
            BedtimeUsageSignal(timestamp, type)
        }.sortedBy(BedtimeUsageSignal::timestamp)

    internal fun lastBedtimeCountdown(context: Context): Long =
        prefs(context).getLong("sleep_countdown_target", Long.MIN_VALUE)

    internal fun markBedtimeCountdownSent(context: Context, target: Long) {
        prefs(context).edit().putLong("sleep_countdown_target", target).apply()
    }

    internal fun sleepReminderLeadMinutes(context: Context): Int =
        prefs(context).getInt("sleep_reminder_lead_minutes", 15).takeIf { it in SleepReminderLeadMinutes } ?: 15

    internal fun sleepReminderText(context: Context): String =
        prefs(context).getString("sleep_reminder_text", null)?.takeIf(String::isNotBlank)
            ?: "准备上床了，把手机留在床外吧。"

    internal fun setSleepReminder(
        context: Context,
        leadMinutes: Int = sleepReminderLeadMinutes(context),
        text: String = sleepReminderText(context)
    ) {
        val editor = prefs(context).edit().putInt("sleep_reminder_lead_minutes", leadMinutes)
            .putString("sleep_reminder_text", text)
        if (leadMinutes != sleepReminderLeadMinutes(context)) editor.remove("sleep_countdown_target")
        editor.apply()
    }

    internal fun hasSleepTarget(context: Context): Boolean =
        prefs(context).contains("sleep_target_minute") || SleepCapsule.legacyTarget(context) != null

    internal fun sleepTargetMinute(context: Context): Int =
        prefs(context).getInt("sleep_target_minute", -1).takeIf { it in 0 until MinutesPerDay }
            ?: SleepCapsule.legacyTarget(context)
            ?: prefs(context).getInt("bedtime_reminder_time", -1).takeIf { it in 0..86_399 }?.div(60)
            ?: 23 * 60

    internal fun sleepGrayMinutes(context: Context): Int =
        prefs(context).getInt("sleep_gray_minutes", -1).takeIf { it in SleepGrayMinutes }
            ?: if (SleepCapsule.prefs(context).getBoolean("gray", false)) 10 else 0

    internal fun sleepLateMinutes(context: Context): Int =
        prefs(context).getInt("sleep_late_minutes", 30).takeIf { it in SleepLateMinutes } ?: 30

    internal fun sleepDurationMinutes(context: Context): Int =
        prefs(context).getInt("sleep_duration_minutes", DefaultSleepDurationMinutes)
            .takeIf { it in SleepDurationMinutes } ?: DefaultSleepDurationMinutes

    internal fun bedtimeSchedule(context: Context): BedtimeSchedule {
        val target = timeAtMinute(sleepTargetMinute(context))
        return BedtimeSchedule(
            reminder = target,
            start = target.plusMinutes(sleepLateMinutes(context).toLong()),
            end = target.plusMinutes(sleepDurationMinutes(context).toLong())
        )
    }

    @Synchronized
    internal fun setSleepPlan(
        context: Context,
        targetMinute: Int = sleepTargetMinute(context),
        grayMinutes: Int = sleepGrayMinutes(context),
        lateMinutes: Int = sleepLateMinutes(context),
        durationMinutes: Int = sleepDurationMinutes(context)
    ) {
        val adjustCheck = targetMinute != sleepTargetMinute(context) ||
            lateMinutes != sleepLateMinutes(context) || durationMinutes != sleepDurationMinutes(context)
        val editor = prefs(context).edit().putInt("sleep_target_minute", targetMinute)
            .putInt("sleep_gray_minutes", grayMinutes).putInt("sleep_late_minutes", lateMinutes)
            .putInt("sleep_duration_minutes", durationMinutes)
        if (adjustCheck && bedtimeCheckEnabled(context)) editor.putLong("bedtime_enabled_since", System.currentTimeMillis())
        editor.apply()
    }

    /** Bridge service writes and UI writes into a lifecycle-cancelled observation stream. */
    internal fun observeChanges(
        context: Context,
        ledger: Boolean = false,
        accepts: (String) -> Boolean = { true }
    ): Flow<Unit> = callbackFlow {
        val preferences = if (ledger) ledgerPrefs(context) else prefs(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || accepts(key)) trySend(Unit)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate()

    internal fun dashboardOrder(context: Context): List<DashboardSection> {
        val saved = prefs(context).getString("dashboard_section_order", "").orEmpty().split(',')
        val sections = DashboardSection.entries.associateBy { it.name }
        return (saved.mapNotNull(sections::get) + DashboardSection.entries).distinct()
    }

    internal fun dashboardCardOrder(context: Context): List<String> =
        prefs(context).getString("dashboard_card_order", "").orEmpty()
            .split(',').filter(String::isNotBlank).distinct()

    internal fun setDashboardCardOrder(context: Context, order: List<String>) {
        val sectionOrder = (order.mapNotNull(::dashboardSectionForCard) + dashboardOrder(context)).distinct()
        prefs(context).edit()
            .putString("dashboard_card_order", order.joinToString(","))
            .putString("dashboard_section_order", sectionOrder.joinToString(",") { it.name }).apply()
    }

    internal fun compactDashboardCards(context: Context): Set<String> =
        prefs(context).getStringSet("dashboard_compact_cards", emptySet()).orEmpty()

    internal fun dashboardCardRows(context: Context): Map<String, Int> =
        prefs(context).getStringSet("dashboard_card_rows", emptySet()).orEmpty().mapNotNull { entry ->
            val key = entry.substringBefore('=')
            val rows = entry.substringAfter('=', "").toIntOrNull()?.takeIf { it > 0 }
            rows?.let { key to it }
        }.toMap()

    internal fun setDashboardCardSizes(context: Context, compactCards: Set<String>, cardRows: Map<String, Int>) {
        prefs(context).edit()
            .putStringSet("dashboard_compact_cards", compactCards)
            .putStringSet("dashboard_card_rows", cardRows.map { (id, rows) -> "$id=$rows" }.toSet())
            .apply()
    }

    internal fun hiddenDashboardSections(context: Context): Set<DashboardSection> {
        val hidden = prefs(context).getStringSet("dashboard_hidden_sections", emptySet()).orEmpty()
        return DashboardSection.entries.filter { it.name in hidden }.toSet()
    }

    internal fun setHiddenDashboardSections(context: Context, sections: Set<DashboardSection>) {
        prefs(context).edit().putStringSet("dashboard_hidden_sections", sections.map { it.name }.toSet()).apply()
    }

    fun appControlEnabled(context: Context): Boolean =
        prefs(context).getBoolean("app_control_enabled", true)

    fun setAppControlEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("app_control_enabled", enabled).apply()
        notifyFocusRules(context)
    }

    internal fun prefersLiveTimer(context: Context): Boolean =
        prefs(context).getBoolean("focus_live_timer", false)

    internal fun setPrefersLiveTimer(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("focus_live_timer", enabled).apply()
    }

    fun selectedPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_SELECTED, emptySet())?.toSet().orEmpty()

    internal fun hasSelectedPackages(context: Context): Boolean =
        !prefs(context).getStringSet(KEY_SELECTED, null).isNullOrEmpty()

    internal fun isSelectedPackage(context: Context, pkg: String): Boolean =
        prefs(context).getStringSet(KEY_SELECTED, null)?.contains(pkg) == true

    fun setSelectedPackages(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet(KEY_SELECTED, packages).apply()
        notifyFocusRules(context)
    }

    fun modes(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_MODES, setOf(MODE_TIMER, MODE_PURPOSE))?.toSet().orEmpty()

    fun setModes(context: Context, modes: Set<String>) {
        prefs(context).edit().putStringSet(KEY_MODES, modes).apply()
        notifyFocusRules(context)
    }

    fun overlayAlpha(context: Context): Float =
        prefs(context).getFloat(KEY_OVERLAY_ALPHA, 1f).coerceIn(0.4f, 1f)

    fun setOverlayAlpha(context: Context, alpha: Float) {
        prefs(context).edit().putFloat(KEY_OVERLAY_ALPHA, alpha.coerceIn(0.4f, 1f)).apply()
    }

    fun overlayScale(context: Context): Float =
        prefs(context).getFloat(KEY_OVERLAY_SCALE, 1f).coerceIn(0.75f, 1.5f)

    fun setOverlayScale(context: Context, scale: Float) {
        prefs(context).edit().putFloat(KEY_OVERLAY_SCALE, scale.coerceIn(0.75f, 1.5f)).apply()
    }

    /**
     * 弹窗里的快捷选项。顺序就是显示顺序，用户可以增删和调整顺序；
     * 没有存过时用默认值，存成空表示用户把这些预设全删了（仍然可以现场自定义输入）。
     */
    fun timerPresets(context: Context): List<Int> {
        val raw = prefs(context).getString(KEY_TIMER_PRESETS, null) ?: return DEFAULT_TIMER_PRESETS
        if (raw.isEmpty()) return emptyList()
        return raw.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..9999 }
    }

    fun setTimerPresets(context: Context, values: List<Int>) {
        prefs(context).edit()
            .putString(KEY_TIMER_PRESETS, values.filter { it in 1..9999 }.joinToString(","))
            .apply()
    }

    fun purposePresets(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_PURPOSE_PRESETS, null) ?: return DEFAULT_PURPOSE_PRESETS
        if (raw.isEmpty()) return emptyList()
        return raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun setPurposePresets(context: Context, values: List<String>) {
        prefs(context).edit()
            .putString(KEY_PURPOSE_PRESETS, values.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n"))
            .apply()
    }

    // All new rules and statistics use the existing single persistence entry point.
    private fun notifyFocusRules(context: Context) {
        context.sendBroadcast(android.content.Intent(PurposeAccessibilityService.ACTION_RULES_CHANGED).setPackage(context.packageName))
    }
    fun globalFocusRule(context: Context): AppFocusRule =
        storedFocusRule(context, "global_focus_rule", AppFocusRule())

    fun hasFocusRule(context: Context, pkg: String): Boolean =
        prefs(context).contains("focus_rule_" + pkg)

    fun focusRule(context: Context, pkg: String): AppFocusRule {
        val key = "focus_rule_" + pkg
        return if (hasFocusRule(context, pkg)) storedFocusRule(context, key, AppFocusRule())
        else globalFocusRule(context)
    }

    private fun storedFocusRule(context: Context, key: String, fallback: AppFocusRule): AppFocusRule {
        val p = prefs(context)
        val raw = p.getString(key, null) ?: return fallback
        return runCatching {
            val o = org.json.JSONObject(raw)
            // Split the legacy shared delay without losing deliberate non-default settings.
            if (o.has("pause")) {
                val legacyPause = o.optInt("pause", 5).coerceIn(0, 60)
                if (!o.has("confirm_delay")) {
                    o.put("confirm_delay", if (legacyPause == 5) fallback.confirmDelaySeconds else legacyPause)
                }
                if (!o.has("skip_delay")) o.put("skip_delay", fallback.skipDelaySeconds)
                o.remove("pause")
                p.edit().putString(key, o.toString()).apply()
            }
            // Drop retired features while preserving the other global/app settings.
            if (o.has("allow") || o.has("skip_grace") || o.has("budget")) {
                o.remove("allow")
                o.remove("skip_grace")
                o.remove("budget")
                p.edit().putString(key, o.toString()).apply()
            }
            AppFocusRule(
                confirmDelaySeconds = o.optDouble("confirm_delay", fallback.confirmDelaySeconds).coerceIn(0.0, 60.0),
                skipDelaySeconds = o.optDouble("skip_delay", fallback.skipDelaySeconds).coerceIn(0.0, 60.0),
                entryPromptDelaySeconds = o.optDouble("entry_prompt_delay", fallback.entryPromptDelaySeconds)
                    .coerceIn(0.0, MAX_ENTRY_PROMPT_DELAY_SECONDS.toDouble()),
                allowSkip = o.optBoolean("skip", fallback.allowSkip),
                sessionRetentionSeconds = o.optDouble("session_retention", fallback.sessionRetentionSeconds).coerceIn(0.0, 3600.0)
            )
        }.getOrDefault(fallback)
    }

    private fun focusRuleJson(rule: AppFocusRule): String =
        org.json.JSONObject()
            .put("entry_prompt_delay", rule.entryPromptDelaySeconds.coerceIn(0.0, MAX_ENTRY_PROMPT_DELAY_SECONDS.toDouble()))
            .put("confirm_delay", rule.confirmDelaySeconds.coerceIn(0.0, 60.0))
            .put("skip_delay", rule.skipDelaySeconds.coerceIn(0.0, 60.0))
            .put("skip", rule.allowSkip)
            .put("session_retention", rule.sessionRetentionSeconds.coerceIn(0.0, 3600.0))
            .toString()

    fun setGlobalFocusRule(context: Context, rule: AppFocusRule) {
        prefs(context).edit().putString("global_focus_rule", focusRuleJson(rule)).apply()
        notifyFocusRules(context)
    }

    fun setFocusRule(context: Context, pkg: String, rule: AppFocusRule) {
        prefs(context).edit().putString("focus_rule_" + pkg, focusRuleJson(rule)).apply()
        notifyFocusRules(context)
    }

    fun clearFocusRule(context: Context, pkg: String) {
        prefs(context).edit().remove("focus_rule_" + pkg).apply()
        notifyFocusRules(context)
    }


    private fun focusDate(): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())

    fun focusUsageMs(context: Context, pkg: String): Long {
        val p = prefs(context)
        return if (p.getString("focus_day", null) == focusDate()) p.getLong("focus_used_" + pkg, 0L) else 0L
    }

    fun focusCount(context: Context, name: String): Int {
        val p = prefs(context)
        return if (p.getString("focus_day", null) == focusDate()) p.getInt("focus_count_" + name, 0) else 0
    }

    private fun dayUsageKey(day: LocalDate, pkg: String) = "history_day_$day/$pkg"
    private fun totalUsageKey(pkg: String) = "history_total_$pkg"
    private fun entryCountKey(day: LocalDate, pkg: String) = "history_entry_$day/$pkg"
    private fun timeoutCountKey(day: LocalDate, pkg: String) = "history_timeout_$day/$pkg"
    private const val SESSION_PREFIX = "history_prompt_session_"
    private const val LEGACY_SESSION_PREFIX = "history_session_"
    private const val HISTORY_START = "usage_history_start_day"
    private val dailyHistoryPrefixes = listOf("history_day_", "history_entry_", "history_timeout_")

    private fun historyStart(values: Map<String, *>): LocalDate? {
        val existing = values[HISTORY_START] as? String
        val oldest = existing ?: values.keys.asSequence()
            .mapNotNull { key -> dailyHistoryPrefixes.firstOrNull(key::startsWith)?.let(key::removePrefix) }
            .map { it.substringBefore('/') }
            .minOrNull()
        return oldest?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    }

    internal fun appUsageHistories(
        context: Context,
        packages: Set<String>,
        today: LocalDate
    ): Map<String, AppUsageHistory> {
        if (packages.isEmpty()) return emptyMap()
        val values = prefs(context).all
        val start = historyStart(values)
        val completedDays = (1L..7L).map(today::minusDays)
        val todayKey = today.toString()
        val legacyDay = values["focus_day"] as? String
        val sessions = values.asSequence()
            .filter { (key, _) -> key.startsWith(SESSION_PREFIX) }
            .mapNotNull { (key, value) ->
                val parts = key.removePrefix(SESSION_PREFIX).split('/', limit = 4)
                if (parts.size != 4 || parts[0] != todayKey || parts[1] !in packages) return@mapNotNull null
                val startedAt = parts[2].toLongOrNull() ?: return@mapNotNull null
                val stored = value as? String
                val (normal, extended) = decodeUsageParts(stored)
                val extensions = stored.orEmpty().split('|').drop(1).mapNotNull { segment ->
                    val parts = segment.split(',')
                    val number = parts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
                    val usedMs = parts.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
                    val confirmedAt = parts.getOrNull(2)?.toLongOrNull() ?: return@mapNotNull null
                    UsageExtension(number, usedMs, confirmedAt)
                }
                parts[1] to AppUsageSession(startedAt, normal, extended, extensions)
            }
            .groupBy({ it.first }, { it.second })

        return packages.associateWith { pkg ->
            val legacyUsage = values["focus_used_$pkg"] as? Long ?: 0L
            fun amounts(day: LocalDate) = UsageAmounts(
                usedMs = values[dayUsageKey(day, pkg)] as? Long
                    ?: if (legacyDay == day.toString()) legacyUsage else 0L,
                prompts = values[entryCountKey(day, pkg)] as? Int ?: 0,
                timeouts = values[timeoutCountKey(day, pkg)] as? Int ?: 0
            )
            AppUsageHistory(
                today = amounts(today),
                previousDays = completedDays.map { day ->
                    UsageDay(day, if (start != null && day >= start) amounts(day) else null)
                },
                sessions = sessions[pkg].orEmpty().sortedByDescending { it.startedAtMs }
            )
        }
    }

    @Synchronized
    internal fun recordAppPrompt(context: Context, pkg: String, timeout: Boolean = false, session: UsageSessionId? = null) {
        val day = LocalDate.now()
        val key = if (timeout) timeoutCountKey(day, pkg) else entryCountKey(day, pkg)
        val p = prefs(context)
        val editor = focusEditor(context, day.toString())
        editor.putInt(key, p.getInt(key, 0) + 1)
        if (!timeout) {
            val pauses = if (p.getString("focus_day", null) == day.toString()) p.getInt("focus_count_pauses", 0) else 0
            editor.putInt("focus_count_pauses", pauses + 1)
            if (session != null) editor.putString(sessionUsageKey(day, pkg, session), "0:0")
        }
        editor.apply()
    }

    private fun decodeUsageParts(value: String?): Pair<Long, Long> {
        val normal = value?.substringBefore(':')?.toLongOrNull() ?: 0L
        val extended = value?.substringBefore('|')?.substringAfter(':', "")?.toLongOrNull() ?: 0L
        return normal to extended
    }

    @Synchronized
    internal fun recordUsageExtension(
        context: Context, pkg: String, session: UsageSessionId, number: Int, confirmedAtMs: Long
    ) {
        if (session.startedAtMs < prefs(context).getLong(UsageSessionCleanupCutoff, 0L)) return
        val date = java.time.Instant.ofEpochMilli(confirmedAtMs).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val key = sessionUsageKey(date, pkg, session)
        val preferences = prefs(context)
        val stored = preferences.getString(key, null) ?: "0:0"
        val (normal, extended) = decodeUsageParts(stored)
        preferences.edit().putString(key, "$stored|$number,${normal + extended},$confirmedAtMs").apply()
    }

    private fun focusEditor(context: Context, day: String = focusDate()): SharedPreferences.Editor {
        val p = prefs(context)
        val edit = p.edit()
        if (!p.contains(HISTORY_START)) {
            edit.putString(HISTORY_START, historyStart(p.all)?.toString() ?: day)
        }
        val previousDay = p.getString("focus_day", null)
        if (previousDay != day) {
            val previousDate = previousDay?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            val oldestKept = LocalDate.parse(day).minusDays(7).toString()
            p.all.forEach { (key, value) ->
                when {
                    key.startsWith("focus_used_") -> {
                        val pkg = key.removePrefix("focus_used_")
                        if (previousDate != null && value is Long) {
                            val daily = dayUsageKey(previousDate, pkg)
                            if (previousDate.toString() >= oldestKept && !p.contains(daily)) edit.putLong(daily, value)
                            if (!p.contains(totalUsageKey(pkg))) edit.putLong(totalUsageKey(pkg), value)
                        }
                        edit.remove(key)
                    }
                    key.startsWith("focus_count_") -> edit.remove(key)
                    key.startsWith(LEGACY_SESSION_PREFIX) ||
                        (key.startsWith(SESSION_PREFIX) && key.removePrefix(SESSION_PREFIX).substringBefore('/') < oldestKept) ->
                        edit.remove(key)
                    key.startsWith("history_day_") && key.removePrefix("history_day_").substringBefore('/') < oldestKept ->
                        edit.remove(key)
                    key.startsWith("history_entry_") && key.removePrefix("history_entry_").substringBefore('/') < oldestKept ->
                        edit.remove(key)
                    key.startsWith("history_timeout_") && key.removePrefix("history_timeout_").substringBefore('/') < oldestKept ->
                        edit.remove(key)
                }
            }
            edit.putString("focus_day", day)
        }
        return edit
    }

    private fun sessionUsageKey(day: LocalDate, pkg: String, session: UsageSessionId) =
        "$SESSION_PREFIX$day/$pkg/${session.startedAtMs}/${session.id}"

    @Synchronized
    internal fun addFocusUsage(
        context: Context,
        pkg: String,
        elapsedMs: Long,
        session: UsageSessionId?,
        extended: Boolean
    ) {
        if (elapsedMs <= 0L) return
        val now = java.time.ZonedDateTime.now()
        val today = now.toLocalDate()
        val day = today.toString()
        val sinceMidnight = java.time.Duration.between(today.atStartOfDay(now.zone), now).toMillis()
        val todayDelta = minOf(elapsedMs, sinceMidnight.coerceAtLeast(0L))
        val yesterdayDelta = elapsedMs - todayDelta
        val p = prefs(context)
        val legacyDay = p.getString("focus_day", null)
        val oldUsage = p.getLong("focus_used_$pkg", 0L)
        val currentUsage = if (legacyDay == day) oldUsage else 0L
        val editor = focusEditor(context, day)
        editor.putLong("focus_used_$pkg", currentUsage + todayDelta)
        editor.putLong(totalUsageKey(pkg), p.getLong(totalUsageKey(pkg), oldUsage) + elapsedMs)
        val todayKey = dayUsageKey(today, pkg)
        editor.putLong(todayKey, p.getLong(todayKey, currentUsage) + todayDelta)
        if (yesterdayDelta > 0L) {
            val yesterday = today.minusDays(1)
            val yesterdayKey = dayUsageKey(yesterday, pkg)
            val fallback = if (legacyDay == yesterday.toString()) oldUsage else 0L
            editor.putLong(yesterdayKey, p.getLong(yesterdayKey, fallback) + yesterdayDelta)
        }
        fun addSessionUsage(bucket: LocalDate, delta: Long) {
            if (delta <= 0L || session == null || session.startedAtMs < p.getLong(UsageSessionCleanupCutoff, 0L)) return
            val sessionKey = sessionUsageKey(bucket, pkg, session)
            val stored = p.getString(sessionKey, null)
            val (normal, extra) = decodeUsageParts(stored)
            val updatedNormal = normal + if (extended) 0L else delta
            val updatedExtra = extra + if (extended) delta else 0L
            val markers = stored?.substringAfter('|', "").orEmpty()
            val usage = "$updatedNormal:$updatedExtra"
            editor.putString(sessionKey, if (markers.isEmpty()) usage else "$usage|$markers")
        }
        addSessionUsage(today, todayDelta)
        addSessionUsage(today.minusDays(1), yesterdayDelta)
        editor.apply()
    }

    fun recordFocusEvent(context: Context, name: String) {
        addFocusCount(context, name, 1)
    }

    private fun addFocusCount(context: Context, name: String, amount: Int) {
        val day = focusDate()
        val key = "focus_count_$name"
        val preferences = prefs(context)
        val previous = if (preferences.getString("focus_day", null) == day) preferences.getInt(key, 0) else 0
        focusEditor(context, day).putInt(key, previous + amount).apply()
    }
}
