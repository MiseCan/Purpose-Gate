package com.purposegate

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

internal enum class RehearsalCheck(val label: String, val instruction: String) {
    ENTRY("首次提醒", "在测试应用等待首次提醒"),
    CONFIRM("开始使用计时", "展开选项，确认使用 12 秒"),
    TIMER_RESUME("使用计时暂停与恢复", "计时中回桌面，随后重新打开"),
    TIMEOUT_RESUME("再次使用等待暂停与恢复", "首次超时后点退出，趁等待未结束时重新打开"),
    LIMIT("第 4 次超时仅可关闭", "前三次选择再次使用，等待第 4 次超时"),
    LIMIT_RESUME("关闭弹窗恢复", "第 4 次超时后点关闭，并在 30 秒内重新打开"),
    STRICT_EXIT("严格模式移除任务", "启用演练的严格退出后，点超时弹窗中的关闭按钮")
}

internal data class RehearsalResult(val passed: Boolean, val detail: String)
internal data class RehearsalRun(val packageName: String, val strict: Boolean, val expiresAt: Long)
internal data class RehearsalReport(
    val active: RehearsalRun? = null,
    val results: Map<RehearsalCheck, RehearsalResult> = emptyMap(),
    val endReason: String? = null
)

internal object FlowRehearsal {
    const val INITIAL_SECONDS = 12L
    const val EXTENSION_SECONDS = 4L
    const val WAIT_STEP_MS = 7_000L
    val rule = AppFocusRule(
        entryPromptDelaySeconds = 2.0,
        confirmDelaySeconds = 1.0,
        skipDelaySeconds = 1.0,
        allowSkip = false,
        sessionRetentionSeconds = 30.0
    )

    private val mutable = MutableStateFlow(RehearsalReport())
    val state = mutable.asStateFlow()

    fun start(packageName: String, strict: Boolean) {
        mutable.value = RehearsalReport(
            active = RehearsalRun(packageName, strict, SystemClock.elapsedRealtime() + 300_000L)
        )
    }

    fun record(packageName: String, check: RehearsalCheck, passed: Boolean, detail: String) {
        val report = mutable.value
        if (report.active?.packageName != packageName) return
        if (report.results[check]?.passed == true && passed) return
        mutable.value = report.copy(results = report.results + (check to RehearsalResult(passed, detail)))
    }

    fun finish(context: Context, reason: String) {
        val report = mutable.value
        if (report.active == null) return
        val finalReport = report.copy(active = null, endReason = reason)
        mutable.value = finalReport
        val encoded = JSONObject().put("reason", reason)
        finalReport.results.forEach { (check, result) ->
            encoded.put(check.name, JSONObject().put("passed", result.passed).put("detail", result.detail))
        }
        context.getSharedPreferences("purposegate_rehearsal", Context.MODE_PRIVATE)
            .edit().putString("last_report", encoded.toString()).apply()
    }

    fun loadLast(context: Context) {
        if (mutable.value.active != null || mutable.value.endReason != null) return
        val raw = context.getSharedPreferences("purposegate_rehearsal", Context.MODE_PRIVATE)
            .getString("last_report", null) ?: return
        runCatching {
            val json = JSONObject(raw)
            val results = RehearsalCheck.entries.mapNotNull { check ->
                val entry = json.optJSONObject(check.name) ?: return@mapNotNull null
                check to RehearsalResult(entry.getBoolean("passed"), entry.getString("detail"))
            }.toMap()
            mutable.value = RehearsalReport(results = results, endReason = json.optString("reason"))
        }
    }
}
