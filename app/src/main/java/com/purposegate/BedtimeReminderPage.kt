@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.purposegate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.material3.SegmentedListItem
import androidx.compose.foundation.layout.Column
import kotlin.math.roundToInt
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private val BedtimeTimeFormat = DateTimeFormatter.ofPattern("HH:mm")
internal const val MinutesPerDay = 24 * 60

internal fun timeAtMinute(minute: Int): LocalTime =
    LocalTime.ofSecondOfDay((minute % MinutesPerDay) * 60L)

private fun timeRangeLabel(minute: Int): String =
    (if (minute >= MinutesPerDay) "次日 " else "") + timeAtMinute(minute).format(BedtimeTimeFormat)

@Composable
internal fun TimeRangeRow(
    title: String,
    start: Int,
    end: Int,
    track: IntRange,
    stepMinutes: Int,
    index: Int,
    count: Int,
    sameDay: Boolean = false,
    enabled: Boolean = true,
    onChange: (LocalTime, LocalTime) -> Unit
) {
    val inRange = start in track && end in track && start < end
    val stepCount = (track.last - track.first + stepMinutes - 1) / stepMinutes
    val lastTick = track.first + stepCount * stepMinutes
    fun limit(minute: Float) = minute.roundToInt().coerceAtMost(track.last)
    fun label(minute: Int) = if (sameDay && minute == MinutesPerDay) "24:00" else timeRangeLabel(minute)
    val initialStart = if (inRange) start.toFloat() else track.first.toFloat()
    val initialEnd = if (inRange && end < track.last) end.toFloat() else lastTick.toFloat()
    val slider = remember(start, end, track, stepMinutes) {
        RangeSliderState(
            startValue = initialStart,
            endValue = initialEnd,
            steps = stepCount - 1,
            trackRange = track.first.toFloat()..lastTick.toFloat()
        )
    }
    var invalid by remember(start, end, track, stepMinutes) { mutableStateOf(false) }
    SegmentedListItem(
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = preferenceRowColors(),
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        supportingContent = {
            Column {
                Text(
                    label(limit(slider.startValue)) + " – " +
                        label(limit(slider.endValue)),
                    color = if (enabled) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Unspecified
                )
                RangeSlider(
                    state = slider,
                    enabled = enabled,
                    onValueChange = { selection ->
                        invalid = false
                        slider.startValue = selection.start
                        slider.endValue = selection.endInclusive
                    },
                    onValueChangeFinished = {
                        val selectedStart = limit(slider.startValue)
                        val selectedEnd = limit(slider.endValue)
                        if (selectedStart >= selectedEnd) {
                            invalid = true
                            slider.startValue = minOf(initialStart, slider.endValue)
                            slider.endValue = initialEnd
                            slider.startValue = initialStart
                        } else {
                            onChange(timeAtMinute(selectedStart), timeAtMinute(selectedEnd))
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label(track.first))
                    Text(label(track.last))
                }
                if (!inRange) {
                    Text(
                        "当前仍使用原时段 ${timeRangeLabel(start)}–${timeRangeLabel(end)}，拖动滑块后更新。",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (invalid) {
                    Text("结束时间须晚于开始时间", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    ) { Text(title) }
}
