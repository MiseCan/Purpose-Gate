package com.purposegate

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId

internal const val BackupLimit = 24 * 1024 * 1024

private val settingStrings = setOf(
    "theme_seed", "theme_palette_style", "theme_color_spec", "daily_activity_presets",
    "daily_activity_settings", "activity_places", "dashboard_section_order", "dashboard_card_order", "timer_presets",
    "purpose_presets", "global_focus_rule", "sleep_reminder_text"
)
private val settingSets = setOf(
    "daily_activity_entertainment_apps", "activity_hidden_address_words",
    "dashboard_hidden_sections", "dashboard_compact_cards", "dashboard_card_rows", "selected_packages", "modes"
)
private val settingBooleans = setOf(
    "theme_dynamic", "enable_predictive_back", "strict_task_exit", "bedtime_enabled", "bedtime_check_enabled", "app_control_enabled",
    "focus_live_timer"
)
private val settingInts = setOf("bedtime_reminder_time", "bedtime_check_start", "bedtime_check_end",
    "sleep_target_minute", "sleep_duration_minutes", "sleep_gray_minutes", "sleep_late_minutes", "sleep_reminder_count", "sleep_reminder_interval", "sleep_reminder_lead_minutes")
private val settingFloats = setOf("overlay_alpha", "overlay_scale")
private val historySets = setOf("bedtime_confirmations", "bedtime_failures")
private val usageLongPrefixes = listOf("history_day_", "history_total_")
private val usageCountPrefixes = listOf("history_entry_", "history_timeout_")
private const val SessionPrefix = "history_prompt_session_"
private const val UsageStart = "usage_history_start_day"
private const val RestoredSystemUsage = "backup_system_usage"
private const val ActivityRecords = "daily_activity_records"
private const val SystemUsageCleanup = "system_usage_cleanup"
internal const val UsageSessionCleanupCutoff = "usage_session_cleanup_cutoff"

internal enum class DashboardHistoryData(val label: String) {
    APP_USAGE("应用用量"), ACTIVITY("今日活动"), BEDTIME("睡前记录"), LEDGER("收支")
}

internal fun InputStream.readBackupBytes(onRead: (Int) -> Unit = {}): ByteArray {
    val output = ByteArrayOutputStream()
    val chunk = ByteArray(16_384)
    while (true) {
        val count = read(chunk)
        if (count < 0) break
        require(output.size() + count <= BackupLimit) { "备份文件过大" }
        output.write(chunk, 0, count)
        onRead(output.size())
    }
    return output.toByteArray()
}

internal object PurposeBackupData {
    fun systemUsageCleanup(context: Context): Map<LocalDate, Long> {
        val stored = PurposeGateStore.backupPreferences(context).getString(SystemUsageCleanup, null)
            ?: return emptyMap()
        val values = JSONObject(stored)
        return values.keys().asSequence().associate {
            LocalDate.parse(it) to values.getLong(it)
        }
    }

    fun clearDashboardHistory(
        context: Context, sections: Set<DashboardHistoryData>, from: LocalDate?, through: LocalDate?
    ) = synchronized(PurposeGateStore) {
        require(sections.isNotEmpty())
        require(from == null && through == null || from != null && through != null && from <= through)
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        require(through == null || through <= today)
        val fromMs = from?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: Long.MIN_VALUE
        val untilMs = through?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: Long.MAX_VALUE
        fun includes(day: LocalDate): Boolean = from == null || day >= from && day <= checkNotNull(through)
        fun includes(date: String): Boolean =
            runCatching { LocalDate.parse(date) }.getOrNull()?.let { includes(it) } == true

        val prefs = PurposeGateStore.backupPreferences(context)
        val values = prefs.all
        val edit = prefs.edit()
        if (DashboardHistoryData.ACTIVITY in sections) {
            TimelineHistoryWriter.discardCleared(context, fromMs, untilMs)
            HistoryRows.clearActivity(context, fromMs, untilMs)
        }
        if (DashboardHistoryData.BEDTIME in sections) {
            historySets.forEach { key ->
                edit.putStringSet(key, prefs.getStringSet(key, emptySet()).orEmpty()
                    .filterNot { includes(it) }.toSet())
            }
            values.keys.filter { it.startsWith("bedtime_evidence_") && includes(it.removePrefix("bedtime_evidence_")) }
                .forEach(edit::remove)
        }
        if (DashboardHistoryData.APP_USAGE in sections) {
            val dailyPrefixes = listOf("history_day_", SessionPrefix, "history_session_") + usageCountPrefixes
            val removedUsage = mutableMapOf<String, Long>()
            values.forEach { (key, value) ->
                val prefix = dailyPrefixes.firstOrNull(key::startsWith)
                if (prefix != null && includes(key.removePrefix(prefix).substringBefore('/'))) {
                    edit.remove(key)
                    if (prefix == "history_day_" && value is Long) {
                        removedUsage.merge(key.substringAfter('/'), value, Long::plus)
                    }
                }
            }
            val legacyDate = values["focus_day"] as? String
            if (legacyDate != null && includes(legacyDate)) {
                values.forEach { (key, value) ->
                    if (key.startsWith("focus_used_") && value is Long) {
                        val pkg = key.removePrefix("focus_used_")
                        if (!values.containsKey("history_day_$legacyDate/$pkg")) removedUsage.merge(pkg, value, Long::plus)
                        edit.remove(key)
                    }
                    if (key.startsWith("focus_count_")) edit.remove(key)
                }
            }
            values.forEach { (key, value) ->
                if (key.startsWith("history_total_") && value is Long) {
                    if (from == null) edit.remove(key)
                    else edit.putLong(key, (value - removedUsage.getOrDefault(key.removePrefix("history_total_"), 0L)).coerceAtLeast(0L))
                }
            }
            if (from == null) edit.remove(UsageStart)
            if (includes(today)) edit.putLong(UsageSessionCleanupCutoff, now)
            val firstVisible = today.minusDays(7)
            val masks = systemUsageCleanup(context).filterKeys { it >= firstVisible }.toMutableMap()
            (0L..7L).map(today::minusDays).filter { includes(it) }.forEach { day ->
                masks[day] = if (day == today) now else day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            }
            edit.putString(SystemUsageCleanup, JSONObject(masks.mapKeys { it.key.toString() }).toString())
            val archived = restoredSystemUsage(context).filterKeys { !includes(it) }
            val archiveJson = JSONObject()
            archived.forEach { (date, apps) -> archiveJson.put(date.toString(), JSONObject(apps)) }
            edit.putString(RestoredSystemUsage, archiveJson.toString())
        }
        if (sections.any { it != DashboardHistoryData.LEDGER }) {
            check(edit.commit()) { "本机历史未能完整清理" }
        }
        if (DashboardHistoryData.LEDGER in sections) {
            try {
                PurposeGateStore.clearLedgerHistory(context, fromMs, untilMs)
            } catch (error: IllegalStateException) {
                if (sections.size == 1) throw error
                throw IllegalStateException("已清理其他选中记录，收支记录未能清理，可单独重试", error)
            }
        }
        Unit
    }

    fun capture(context: Context): JSONObject {
        val now = System.currentTimeMillis()
        val today = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val system = dashboardSystemUsage(context, now)
        val archived = restoredSystemUsage(context)
        val systemUsage = JSONObject()
        val days = archived + system.previousDays + listOfNotNull(system.today?.let { today to it }).toMap()
        val packages = PurposeGateStore.selectedPackages(context)
        days.filterKeys { !it.isBefore(today.minusDays(7)) && !it.isAfter(today) }
            .forEach { (date, amounts) -> systemUsage.put(date.toString(), JSONObject(amounts.filterKeys { it in packages })) }
        return synchronized(PurposeGateStore) {
            TimelineHistoryWriter.flush(context)
            val data = JSONObject()
            PurposeGateStore.backupPreferences(context).all.forEach { (name, value) ->
                when {
                    name == UsageStart || name.startsWith(SessionPrefix) ||
                        usageLongPrefixes.any(name::startsWith) || usageCountPrefixes.any(name::startsWith) ->
                        data.put(name, value)
                    name in settingStrings || name.startsWith("focus_rule_") ||
                        name in settingBooleans || name in settingInts || name in settingFloats ->
                        data.put(name, value)
                    name in settingSets || name in historySets || name.startsWith("bedtime_evidence_") ->
                        if (value is Set<*>) data.put(name, JSONArray(value.filterIsInstance<String>().sorted()))
                }
            }
            data.put(ActivityRecords, HistoryRows.rows(context, HistoryRows.Kind.ACTIVITY).toString())
            data.put(PurposeGateStore.ScreenUseRecords, HistoryRows.rows(context, HistoryRows.Kind.SCREEN).toString())
            val ledger = PurposeGateStore.ledgerPrefs(context)
            val rows = HistoryRows.rows(context, HistoryRows.Kind.LEDGER)
            JSONObject().put("format", "PurposeGate").put("version", 1)
                .put("createdAt", System.currentTimeMillis()).put("data", data)
                .put("systemUsage", systemUsage)
                .put("ledger", JSONObject().put("entries", rows)
                    .put("enabled", ledger.getBoolean("enabled", false))
                    .put(LedgerIgnoreUncertainKey, ignoreUncertainLedgerEntries(context))
                    .put(LedgerMergeSecondsKey, ledgerMergeSeconds(context))
                    .put(LedgerPlatformPresetsKey, JSONArray(ledgerPlatformPresets(context).sorted()))
                    .put("excluded_apps", JSONArray(ledger.getStringSet("excluded_apps", emptySet()).orEmpty().sorted()))
                    .put(LedgerExcludedContentKey, JSONArray(PurposeGateStore.excludedLedgerContent(context).sorted())))
        }
    }

    fun parse(bytes: ByteArray): JSONObject {
        val backup = JSONObject(bytes.toString(Charsets.UTF_8))
        require(backup.optString("format") == "PurposeGate" && backup.optInt("version") == 1) {
            "不支持的 PurposeGate 备份格式"
        }
        require(backup.getLong("createdAt") > 0) { "备份缺少有效日期" }
        val data = backup.getJSONObject("data")
        val ledger = backup.getJSONObject("ledger")
        JSONArray(data.optString(ActivityRecords, "[]")).forEachObject { it.getLong("id"); it.getLong("at") }
        JSONArray(data.optString("activity_places", "[]")).forEachObject {
            it.getLong("id"); it.getString("name"); it.getDouble("lat"); it.getDouble("lng"); it.getInt("radius")
        }
        ledger.getJSONArray("entries").forEachObject { row ->
            row.getString("id"); row.getLong("at"); row.getJSONArray("review")
            row.getJSONArray("sources").forEachObject { it.getString("app"); it.getString("event") }
        }
        return backup
    }

    private fun readSystemUsage(json: JSONObject): Map<java.time.LocalDate, Map<String, Long>> =
        json.keys().asSequence().associate { key ->
            val day = java.time.LocalDate.parse(key)
            val packages = json.getJSONObject(key)
            day to packages.keys().asSequence().associateWith { packages.getLong(it).coerceAtLeast(0L) }
        }

    internal fun restoredSystemUsage(context: Context): Map<java.time.LocalDate, Map<String, Long>> {
        val stored = PurposeGateStore.backupPreferences(context).getString(RestoredSystemUsage, null)
        return if (stored == null) emptyMap() else readSystemUsage(JSONObject(stored))
    }

    private fun sessionTotal(value: String): Long {
        val parts = value.substringBefore('|').split(':', limit = 2)
        require(parts.size == 2)
        return Math.addExact(parts[0].toLong().also { require(it >= 0) },
            parts[1].toLong().also { require(it >= 0) })
    }

    fun restore(context: Context, backup: JSONObject) = synchronized(PurposeGateStore) {
        val source = backup.getJSONObject("data")
        val prefs = PurposeGateStore.backupPreferences(context)
        val saved = prefs.all
        val edit = prefs.edit()
        source.keys().forEach { key ->
            when {
                usageLongPrefixes.any(key::startsWith) ->
                    edit.putLong(key, maxOf(saved[key] as? Long ?: 0L, source.getLong(key)))
                usageCountPrefixes.any(key::startsWith) ->
                    edit.putInt(key, maxOf(saved[key] as? Int ?: 0, source.getInt(key)))
                key.startsWith(SessionPrefix) -> {
                    val incoming = source.getString(key)
                    val existing = saved[key] as? String
                    if (existing == null || sessionTotal(incoming) > sessionTotal(existing) ||
                        (sessionTotal(incoming) == sessionTotal(existing) &&
                            incoming.count { it == '|' } > existing.count { it == '|' })) {
                        edit.putString(key, incoming)
                    }
                }
                key == UsageStart -> {
                    val incoming = source.getString(key)
                    java.time.LocalDate.parse(incoming)
                    edit.putString(key, minOf(saved[key] as? String ?: incoming, incoming))
                }
                key == ActivityRecords || key == PurposeGateStore.ScreenUseRecords -> {
                    val kind = if (key == ActivityRecords) HistoryRows.Kind.ACTIVITY else HistoryRows.Kind.SCREEN
                    HistoryRows.merge(context, kind, JSONArray(source.getString(key)))
                }
                key == "activity_places" -> {
                    val existing = JSONArray(saved[key] as? String ?: "[]")
                    edit.putString(key, mergeRows(existing, JSONArray(source.getString(key))).toString())
                }
                key in historySets || key.startsWith("bedtime_evidence_") ->
                    edit.putStringSet(key, prefs.getStringSet(key, emptySet()).orEmpty() + source.getJSONArray(key).strings())
                key !in saved -> when {
                    key in settingStrings || key.startsWith("focus_rule_") -> edit.putString(key, source.getString(key))
                    key in settingBooleans -> edit.putBoolean(key, source.getBoolean(key))
                    key in settingSets -> edit.putStringSet(key, source.getJSONArray(key).strings())
                    key in settingInts -> edit.putInt(key, source.getInt(key))
                    key in settingFloats -> edit.putFloat(key, source.getDouble(key).toFloat())
                }
            }
        }
        backup.optJSONObject("systemUsage")?.let { snapshot ->
            val days = readSystemUsage(snapshot) + restoredSystemUsage(context)
            val recent = JSONObject()
            val today = java.time.LocalDate.now()
            days.filterKeys { !it.isBefore(today.minusDays(7)) && !it.isAfter(today) }
                .forEach { (date, amounts) -> recent.put(date.toString(), JSONObject(amounts)) }
            edit.putString(RestoredSystemUsage, recent.toString())
        }
        val ledger = PurposeGateStore.ledgerPrefs(context)
        val ledgerSource = backup.getJSONObject("ledger")
        val ledgerEdit = ledger.edit()
        HistoryRows.merge(context, HistoryRows.Kind.LEDGER, ledgerSource.getJSONArray("entries"))
        if (!ledger.contains("enabled")) ledgerEdit.putBoolean("enabled", ledgerSource.getBoolean("enabled"))
        if (!ledger.contains(LedgerIgnoreUncertainKey) && ledgerSource.has(LedgerIgnoreUncertainKey)) {
            ledgerEdit.putBoolean(LedgerIgnoreUncertainKey, ledgerSource.getBoolean(LedgerIgnoreUncertainKey))
        }
        if (!ledger.contains("excluded_apps")) ledgerEdit.putStringSet("excluded_apps", ledgerSource.getJSONArray("excluded_apps").strings())
        if (!ledger.contains(LedgerMergeSecondsKey)) {
            ledgerSource.optInt(LedgerMergeSecondsKey).takeIf { it in LedgerMergeSeconds }?.let {
                ledgerEdit.putInt(LedgerMergeSecondsKey, it)
            }
        }
        if (!ledger.contains(LedgerPlatformPresetsKey)) {
            ledgerSource.optJSONArray(LedgerPlatformPresetsKey)?.let {
                ledgerEdit.putStringSet(LedgerPlatformPresetsKey, it.strings())
            }
        }
        if (!ledger.contains(LedgerExcludedContentKey)) {
            ledgerSource.optJSONArray(LedgerExcludedContentKey)?.let {
                ledgerEdit.putStringSet(LedgerExcludedContentKey, it.strings())
            }
        }
        check(edit.commit() && ledgerEdit.commit()) { "备份未能完整写入，请重试" }
        BedtimeReminder.reschedule(context)
        SleepCapsule.schedule(context)
        DailyActivityReminder.reschedule(context)
    }

    private fun mergeRows(existing: JSONArray, incoming: JSONArray): JSONArray {
        val rows = linkedMapOf<String, JSONObject>()
        existing.forEachObject { rows.putIfAbsent(it.getString("id"), it) }
        incoming.forEachObject { rows.putIfAbsent(it.getString("id"), it) }
        return JSONArray(rows.values.toList())
    }

    private fun JSONArray.strings(): Set<String> = (0 until length()).map(::getString).toSet()

    private inline fun JSONArray.forEachObject(action: (JSONObject) -> Unit) {
        for (index in 0 until length()) action(getJSONObject(index))
    }
}
