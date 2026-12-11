package com.purposegate

import android.content.Context
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppUsageHistoryTest {
    @Test fun carriesOldUsageAndCombinesNormalAndExtendedTimeInOneSession() {
        val context = RuntimeEnvironment.getApplication()
        val today = LocalDate.now()
        val yesterday = today.minusDays(1)
        val pkg = "com.example.target_app"
        context.getSharedPreferences("purpose_gate", Context.MODE_PRIVATE).edit()
            .clear()
            .putString("focus_day", yesterday.toString())
            .putLong("focus_used_$pkg", 15_000L)
            .apply()
        val session = UsageSessionId.now()

        PurposeGateStore.recordAppPrompt(context, pkg)
        PurposeGateStore.addFocusUsage(context, pkg, 3_000L, session, extended = false)
        PurposeGateStore.recordAppPrompt(context, pkg, timeout = true)
        PurposeGateStore.recordAppPrompt(context, pkg, timeout = true)
        PurposeGateStore.addFocusUsage(context, pkg, 2_000L, session, extended = true)

        val history = PurposeGateStore.appUsageHistories(context, setOf(pkg), today).getValue(pkg)
        assertEquals(5_000L, history.today.usedMs)
        assertEquals(UsageTrend.UNKNOWN, history.trend { it.usedMs })
        assertEquals(1, history.today.prompts)
        assertEquals(2, history.today.timeouts)
        assertEquals(listOf(AppUsageSession(session.startedAtMs, 3_000L, 2_000L)), history.sessions)
    }
    @Test fun todaysMetricsUsePastDaysAsBaselineAndSessionRowsOnlyShowToday() {
        val context = RuntimeEnvironment.getApplication()
        val today = LocalDate.now()
        val pkg = "com.example.target_app"
        val editor = context.getSharedPreferences("purpose_gate", Context.MODE_PRIVATE).edit().clear()
        for (offset in 7L downTo 1L) {
            val day = today.minusDays(offset)
            editor.putLong("history_day_$day/$pkg", (8 - offset) * 1_000L)
            editor.putInt("history_entry_$day/$pkg", offset.toInt())
            editor.putInt("history_timeout_$day/$pkg", 1)
        }
        editor.putLong("history_day_$today/$pkg", 999_000L)
        editor.putInt("history_entry_$today/$pkg", 2)
        editor.putInt("history_timeout_$today/$pkg", 1)
        editor.putString("history_session_${today.minusDays(1)}/$pkg/1/old", "8000:0")
        editor.putString("history_prompt_session_$today/$pkg/2/new", "10000:4000")
        editor.putString("history_session_$today/$pkg/3/unverified", "8000:0")
        editor.apply()

        val history = PurposeGateStore.appUsageHistories(context, setOf(pkg), today).getValue(pkg)
        assertEquals(UsageTrend.UP, history.trend { it.usedMs })
        assertEquals(UsageTrend.DOWN, history.trend { it.prompts.toLong() })
        assertEquals(UsageTrend.STEADY, history.trend { it.timeouts.toLong() })
        assertEquals(UsageAmounts(999_000L, 2, 1), history.today)
        assertEquals(7, history.previousDays.size)
        assertEquals(UsageTrend.UP, listOf(history, history).combinedUsageTrend(1_998_000L))
        assertEquals(listOf(AppUsageSession(2L, 10_000L, 4_000L)), history.sessions)
    }
}
