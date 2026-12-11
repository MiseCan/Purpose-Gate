@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class
)

package com.purposegate

/**
 * 停顿弹窗与悬浮条的界面。
 *
 * 这些界面跑在无障碍服务创建的悬浮层里：服务决定显示哪个状态，这里只负责渲染。
 * 确认与跳过按各自的规则同时倒计时；到时提醒的继续等待期限由服务按本次会话的超时次数提供。
 */

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults

import androidx.compose.material3.MaterialTheme

import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Color

import androidx.compose.ui.platform.LocalContext

import androidx.compose.ui.text.style.TextAlign

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** 到时提醒使用单调时钟期限，重建界面或保留期内返回不会重新开始等待。 */
@Composable
private fun rememberDeadlineCountdown(deadlineElapsedRealtime: Long): Int {
    fun remainingSeconds(): Int =
        ((deadlineElapsedRealtime - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            .let { (it + 999L) / 1_000L }).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    var remaining by androidx.compose.runtime.remember(deadlineElapsedRealtime) { mutableStateOf(remainingSeconds()) }
    LaunchedEffect(deadlineElapsedRealtime) {
        while (true) {
            remaining = remainingSeconds()
            if (remaining == 0) break
            delay((deadlineElapsedRealtime - android.os.SystemClock.elapsedRealtime()).coerceIn(1L, 1_000L))
        }
    }
    return remaining
}

internal fun gateLabel(base: String, remainingSeconds: Int): String =
    if (remainingSeconds > 0) "$base（${remainingSeconds}s）" else base

/** The accessibility window hosts the sheet while the managed app owns the foreground. */
@Composable
internal fun PromptCard(
    title: String,
    icon: Int,
    animateHeight: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.widthIn(max = 640.dp).fillMaxWidth(),
        shape = BottomSheetDefaults.ExpandedShape,
        color = BottomSheetDefaults.ContainerColor
    ) {
        val scroll = androidx.compose.material3.TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
        val bodyScroll = rememberScrollState()
        val density = androidx.compose.ui.platform.LocalDensity.current
        val contentPadding = sheetTitleHeight(scroll) + 14.dp
        Box(
            Modifier.fillMaxWidth().nestedScroll(scroll.nestedScrollConnection)
                .then(if (animateHeight) Modifier.animateContentSize() else Modifier)
                .navigationBarsPadding()
                .imePadding()
                .padding(24.dp)
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(bodyScroll)
                    .padding(top = contentPadding, bottom = sheetTitleCollapseDistance(scroll)),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                content = content
            )
            PurposeSheetTopBar(title, scroll, leadingContent = { SymbolBadge(icon) }, contentTop = {
                with(density) { contentPadding.roundToPx() } - bodyScroll.value
            })
        }
    }
}

@Composable
private fun <T> PromptChoices(
    options: List<T>,
    isSelected: (T) -> Boolean,
    label: (T) -> String,
    enabled: Boolean = true,
    onSelect: (T) -> Unit
) {
    if (options.isEmpty()) return
    Column(
        modifier = Modifier.selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
    ) {
        options.forEachIndexed { index, value ->
            ChoiceListRow(
                label(value), isSelected(value), onClick = { onSelect(value) },
                index = index, count = options.size, enabled = enabled
            )
        }
    }
}

@Composable
internal fun SupportingText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** 悬浮条统一外观：M3 大圆角卡片 + 图标 + 文本。 */
@Composable
internal fun BarCard(scale: Float, content: @Composable RowScope.() -> Unit) {
    Card(
        modifier = Modifier.padding((12 * scale).dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Row(
            modifier = Modifier.padding((14 * scale).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((10 * scale).dp),
            content = content
        )
    }
}

private const val DEFAULT_PROMPT_MINUTES = 5

internal class EntryPromptState(
    val confirmDeadline: Long,
    val skipDeadline: Long,
    val rehearsalSeconds: Long? = null
) {
    var expanded by mutableStateOf(false)
    var minutes by mutableStateOf<Int?>(DEFAULT_PROMPT_MINUTES)
    var purpose by mutableStateOf<String?>(null)
}

@Composable
private fun PromptDurationOptions(selection: EntryPromptState, allowDeselection: Boolean = false) {
    selection.rehearsalSeconds?.let { seconds ->
        PromptChoices(listOf(DEFAULT_PROMPT_MINUTES), isSelected = { true }, label = { "$seconds 秒（演练）" }) {}
        return
    }
    val presets = PurposeGateStore.timerPresets(LocalContext.current)
    PromptChoices(
        (listOf(DEFAULT_PROMPT_MINUTES) + presets).distinct(),
        isSelected = { selection.minutes == it },
        label = { "$it 分钟" }
    ) { minutes ->
        selection.minutes = if (selection.minutes == minutes && allowDeselection) null else minutes
    }
}

@Composable
private fun EntryPromptCard(
    icon: Int,
    title: String,
    confirmCountdown: Int,
    prompt: EntryPromptState,
    onLeave: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    OverlaySurface {
        PromptCard(title, icon, animateHeight = true) {
            PauseBreath(confirmCountdown)
            ExpressiveTonalButton(onClick = onLeave, modifier = Modifier.fillMaxWidth()) {
                Text(if (PurposeGateStore.strictExitEnabled(LocalContext.current)) "关闭应用" else "先不打开，回到桌面")
            }
            TextButton(onClick = { prompt.expanded = !prompt.expanded }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(if (prompt.expanded) "收起使用选项" else "展开使用选项")
                Symbol(if (prompt.expanded) Symbols.KeyboardArrowUp else Symbols.KeyboardArrowDown)
            }
            if (prompt.expanded) content()
        }
    }
}

@Composable
internal fun TimerPromptContent(appName: String, onStart: (Int) -> Unit, onDismiss: () -> Unit, prompt: EntryPromptState, allowSkip: Boolean, onLeave: () -> Unit) {
    val confirmCountdown = rememberDeadlineCountdown(prompt.confirmDeadline)
    val skipCountdown = rememberDeadlineCountdown(prompt.skipDeadline)
    EntryPromptCard(Symbols.Timer, "这次，想用多久？", confirmCountdown, prompt, onLeave) {
        SupportingText("你正在打开 $appName。设置一段专注时间后继续使用。")
        PromptDurationOptions(prompt)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ExpressiveButton(
                onClick = { prompt.minutes?.let(onStart) },
                enabled = confirmCountdown == 0 && prompt.minutes != null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(gateLabel("确认并开始", confirmCountdown))
            }
            ExpressiveTonalButton(onClick = onDismiss, enabled = allowSkip && skipCountdown == 0, modifier = Modifier.fillMaxWidth()) {
                Text(gateLabel("跳过", skipCountdown))
            }
        }
    }
}

@Composable
internal fun TimerBarContent(remainingSeconds: Long, scale: Float) {
    val minutes = remainingSeconds / 60
    val seconds = remainingSeconds % 60
    OverlaySurface(fullScreen = false) {
        BarCard(scale) {
            Symbol(
                Symbols.Timer,
                contentDescription = null,
                size = (20 * scale).sp,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                "专注计时  %02d:%02d".format(minutes, seconds),
                Modifier
                    // 固定最小宽度：秒数变化时文本盒宽度不变，窗口尺寸也就不会每秒重算。
                    .widthIn(min = (128 * scale).dp),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = CountdownFontFamily,
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize * scale
                )
            )
        }
    }
}

@Composable
internal fun TimerFinishedContent(
    minutes: Int,
    timeoutCount: Int,
    closeOnly: Boolean,
    rehearsal: Boolean,
    continueAtElapsedRealtime: Long,
    onContinue: () -> Unit,
    onLeave: () -> Unit
) {
    val gateCountdown = if (closeOnly) 0 else rememberDeadlineCountdown(continueAtElapsedRealtime)
    OverlaySurface {
        PromptCard(
            title = if (closeOnly) "本次会话已达续用上限" else "时间到了",
            icon = Symbols.Hourglass,
            modifier = if (closeOnly) Modifier else Modifier.fillMaxHeight(.75f)
        ) {
            if (closeOnly) {
                SupportingText("本次会话只能关闭应用。退出保留时间到期后，可以重新开始。")
                ExpressiveButton(onClick = onLeave, modifier = Modifier.fillMaxWidth()) { Text("关闭应用") }
            } else {
                PauseBreath(gateCountdown)
                SupportingText(if (rehearsal) "演练计时已结束。" else
                    "这段 $minutes 分钟的专注时间已经结束，先停一下，再决定是否继续。")
                if (timeoutCount >= 3 && !rehearsal) {
                    SupportingText("本次已续用 ${timeoutCount - 1} 次。")
                }
                val label = if (rehearsal) "再次使用 ${FlowRehearsal.EXTENSION_SECONDS} 秒"
                    else "再次使用 $TIMEOUT_EXTENSION_MINUTES 分钟"
                ExpressiveButton(onClick = onLeave, modifier = Modifier.fillMaxWidth()) { Text("退出应用") }
                if (timeoutCount >= 2 && gateCountdown == 0) {
                    HoldToContinue(label, onContinue)
                } else {
                    ExpressiveTonalButton(onClick = onContinue, enabled = gateCountdown == 0,
                        modifier = Modifier.fillMaxWidth()) {
                        Text(gateLabel(label, gateCountdown))
                    }
                }
            }
        }
    }
}

@Composable
private fun HoldToContinue(label: String, onContinue: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    var progress by remember { mutableFloatStateOf(0f) }
    val onConfirmed by rememberUpdatedState(onContinue)
    var submitted by remember { mutableStateOf(false) }
    fun submit() {
        if (submitted) return
        submitted = true
        onConfirmed()
    }
    LaunchedEffect(pressed) {
        progress = 0f
        if (pressed && !submitted) {
            val start = withFrameNanos { it }
            while (progress < 1f && pressed) {
                progress = withFrameNanos { ((it - start) / 1_000_000_000f).coerceIn(0f, 1f) }
            }
            if (!pressed) return@LaunchedEffect
            submit()
        }
    }
    ExpressiveButton(
        onClick = {},
        enabled = !submitted,
        interactionSource = interactions,
        modifier = Modifier.fillMaxWidth().semantics {
            onLongClick(label = label) { submit(); true }
        }
    ) { Text("长按 1 秒 · $label") }
    if (pressed || submitted) {
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
internal fun PurposePromptContent(
    appName: String,
    onPurpose: (String) -> Unit,
    onDismiss: () -> Unit,
    prompt: EntryPromptState,
    allowSkip: Boolean,
    onLeave: () -> Unit
) {
    val confirmCountdown = rememberDeadlineCountdown(prompt.confirmDeadline)
    val skipCountdown = rememberDeadlineCountdown(prompt.skipDeadline)
    val purposePresets = PurposeGateStore.purposePresets(LocalContext.current)
        .ifEmpty { PurposeGateStore.DEFAULT_PURPOSE_PRESETS }
    EntryPromptCard(Symbols.Flag, "这次，为了什么？", confirmCountdown, prompt, onLeave) {
        SupportingText("你正在打开 $appName。选择这次使用的目的。")
        PromptChoices(purposePresets, isSelected = { false }, label = { it }, enabled = confirmCountdown == 0) {
            if (confirmCountdown == 0) onPurpose(it)
        }
        ExpressiveTonalButton(
            onClick = onDismiss,
            enabled = allowSkip && skipCountdown == 0,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(gateLabel("跳过", skipCountdown))
        }
    }
}

@Composable
internal fun CombinedPromptContent(
    appName: String,
    onConfirm: (minutes: Int?, purpose: String?) -> Unit,
    onDismiss: () -> Unit,
    prompt: EntryPromptState,
    allowSkip: Boolean,
    onLeave: () -> Unit
) {
    val hasTimer = prompt.minutes != null
    val purposePresets = PurposeGateStore.purposePresets(LocalContext.current)
        .ifEmpty { PurposeGateStore.DEFAULT_PURPOSE_PRESETS }
    val confirmCountdown = rememberDeadlineCountdown(prompt.confirmDeadline)
    val skipCountdown = rememberDeadlineCountdown(prompt.skipDeadline)
    EntryPromptCard(Symbols.PauseCircle, "先停顿，再选择。", confirmCountdown, prompt, onLeave) {
        SupportingText("你正在打开 $appName。选择本次使用的定时或目的。")

        Text(
            "定时",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary
        )
        PromptDurationOptions(prompt, allowDeselection = true)

        Text(
            "选择目的",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary
        )
        PromptChoices(
            purposePresets,
            isSelected = { prompt.purpose == it },
            label = { it }
        ) { purpose ->
            prompt.purpose = purpose
        }
        SupportingText(
            when {
                hasTimer && prompt.purpose != null -> "已选择定时和目的"
                hasTimer -> "已选择定时"
                prompt.purpose != null -> "已选择目的"
                else -> "请选择定时或目的"
            }
        )
        ExpressiveButton(
            onClick = {
                onConfirm(prompt.minutes, prompt.purpose)
            },
            enabled = confirmCountdown == 0 && (hasTimer || prompt.purpose != null),
            modifier = Modifier.fillMaxWidth()
        ) { Text(gateLabel("确认", confirmCountdown)) }
        ExpressiveTonalButton(
            onClick = onDismiss,
            enabled = allowSkip && skipCountdown == 0,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(gateLabel("跳过", skipCountdown))
        }
    }
}

@Composable
internal fun CombinedBarContent(purpose: String, remainingSeconds: Long, scale: Float) {
    val minutes = remainingSeconds / 60
    val seconds = remainingSeconds % 60
    OverlaySurface(fullScreen = false) {
        BarCard(scale) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy((4 * scale).dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy((6 * scale).dp)
                ) {
                    Symbol(
                        Symbols.Flag,
                        contentDescription = null,
                        size = (18 * scale).sp,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "目的：$purpose",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = MaterialTheme.typography.bodyLarge.fontSize * scale
                        )
                    )
                }
                Text(
                    "专注计时  %02d:%02d".format(minutes, seconds),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .widthIn(min = (128 * scale).dp),
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = CountdownFontFamily,
                        fontSize = MaterialTheme.typography.bodyLarge.fontSize * scale
                    )
                )
            }
        }
    }
}

@Composable
internal fun PurposeBarContent(purpose: String, scale: Float) {
    OverlaySurface(fullScreen = false) {
        BarCard(scale) {
            Symbol(
                Symbols.Flag,
                contentDescription = null,
                size = (20 * scale).sp,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                "目的：$purpose",
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = MaterialTheme.typography.bodyLarge.fontSize * scale
                )
            )
        }
    }
}

/** 跳过本次目的与计时后，仍提示管控服务正在运行。 */
@Composable
internal fun RunningBarContent(scale: Float) {
    OverlaySurface(fullScreen = false) {
        BarCard(scale) {
            Symbol(Symbols.Tune, size = (20 * scale).sp, tint = MaterialTheme.colorScheme.primary)
            Text("PurposeGate 运行中", style = MaterialTheme.typography.bodyLarge.copy(
                fontSize = MaterialTheme.typography.bodyLarge.fontSize * scale
            ))
        }
    }
}

/** Only user actions supply a completion callback; foreground loss removes the window immediately. */
internal val LocalOverlayExit = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun OverlaySurface(fullScreen: Boolean = true, content: @Composable () -> Unit) {
    val surfaceModifier = if (fullScreen) Modifier.fillMaxSize() else Modifier.wrapContentSize()
    Surface(modifier = surfaceModifier, color = Color.Transparent) {
        val boxModifier = if (fullScreen) Modifier.fillMaxSize().statusBarsPadding() else Modifier.wrapContentSize()
        Box(boxModifier, contentAlignment = if (fullScreen) Alignment.BottomCenter else Alignment.Center) {
            if (fullScreen) {
                val onExit = LocalOverlayExit.current
                val visibility = remember { MutableTransitionState(false) }
                val slide = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.IntOffset>()
                LaunchedEffect(onExit) {
                    visibility.targetState = onExit == null
                    if (onExit != null) {
                        snapshotFlow { visibility.isIdle && !visibility.currentState }.first { it }
                        onExit()
                    }
                }
                AnimatedVisibility(
                    visibleState = visibility,
                    enter = slideInVertically(
                        animationSpec = slide,
                        initialOffsetY = { it }
                    ),
                    exit = slideOutVertically(animationSpec = slide, targetOffsetY = { it }),
                    content = { content() }
                )
            } else {
                content()
            }
        }
    }
}
