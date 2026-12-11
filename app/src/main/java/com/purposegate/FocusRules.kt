package com.purposegate

import kotlin.math.roundToLong

internal const val DEFAULT_ENTRY_PROMPT_DELAY_SECONDS = 60.0
internal const val MAX_ENTRY_PROMPT_DELAY_SECONDS = 3600

/** Shared defaults and per-app overrides have the same rule shape. */
data class AppFocusRule(
    val confirmDelaySeconds: Double = 3.0,
    val skipDelaySeconds: Double = 6.0,
    val allowSkip: Boolean = true,
    val sessionRetentionSeconds: Double = 30.0,
    val entryPromptDelaySeconds: Double = DEFAULT_ENTRY_PROMPT_DELAY_SECONDS
)

private val ruleSecondsPattern = Regex("""(?:[0-9]{1,4}(?:\.[0-9]?)?|\.[0-9])""")

internal fun parseRuleSeconds(input: String, maxSeconds: Int): Double? {
    val normalized = input.trim().replace(',', '.')
    if (!ruleSecondsPattern.matches(normalized)) return null
    return normalized.toDoubleOrNull()?.takeIf { it in 0.0..maxSeconds.toDouble() }
}

internal fun Double.formatRuleSeconds(): String = toString().removeSuffix(".0")

internal fun Double.toRuleMillis(): Long = (this * 1_000).roundToLong()
