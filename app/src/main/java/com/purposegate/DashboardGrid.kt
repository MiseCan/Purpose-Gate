package com.purposegate

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.draggable2D
import androidx.compose.foundation.gestures.rememberDraggable2DState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyStaggeredGridState
import kotlin.math.roundToInt

internal data class DashboardGridCard(val section: DashboardSection, val app: InstalledApp? = null) {
    val key: String get() = app?.let { DashboardUsageCardPrefix + it.packageName } ?: section.name
    val title: String get() = app?.label ?: section.label
    val defaultRows: Int get() = when (section) {
        DashboardSection.ACTIVITY, DashboardSection.BEDTIME -> 3
        DashboardSection.USAGE -> if (app != null) 3 else 2
        DashboardSection.SUMMARY, DashboardSection.LEDGER -> 2
    }
}

private const val DashboardUsageCardPrefix = "usage:"
private val DashboardGridGap = 8.dp
internal fun dashboardSectionForCard(key: String): DashboardSection? =
    if (key.startsWith(DashboardUsageCardPrefix)) DashboardSection.USAGE
    else DashboardSection.entries.firstOrNull { it.name == key }

internal data class DashboardCardViewport(val width: Dp, val height: Dp, val fontScale: Float) {
    val heightBudget get() = height / fontScale
    val narrow get() = width / fontScale < 264.dp
    val short get() = heightBudget < 112.dp
    val naturalHeight get() = height == Dp.Infinity
    val padding get() = if (short) 8.dp else if (narrow) 10.dp else 16.dp
    val spacing get() = if (short) 4.dp else 8.dp

    fun visibleRows(header: Dp, row: Dp, limit: Int): Int =
        if (naturalHeight) limit else ((heightBudget - header) / row).toInt().coerceIn(0, limit)
}

private data class DashboardCardSize(val compact: Boolean, val rows: Int) {
    val columns get() = if (compact) 2 else 4
}

@Composable
internal fun DashboardGrid(
    state: LazyStaggeredGridState,
    cards: List<DashboardGridCard>,
    compactCards: Set<String>,
    cardRows: Map<String, Int>,
    editing: Boolean,
    modifier: Modifier,
    padding: PaddingValues,
    onOpenSettings: () -> Unit,
    onMove: (String, String) -> Unit,
    onResize: (String, Boolean, Int) -> Unit,
    content: @Composable (DashboardGridCard, DashboardCardViewport) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var resizePreview by remember { mutableStateOf<Pair<String, DashboardCardSize>?>(null) }
    val reorder = rememberReorderableLazyStaggeredGridState(state) { from, to ->
        onMove(from.key as String, to.key as String)
        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }
    val direction = LocalLayoutDirection.current
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val cellStep = (maxWidth - padding.calculateStartPadding(direction) -
            padding.calculateEndPadding(direction) + DashboardGridGap) / 4
        val stepPx = with(density) { cellStep.roundToPx().coerceAtLeast(1) }
        val gapPx = with(density) { DashboardGridGap.roundToPx() }
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = padding,
            horizontalArrangement = Arrangement.spacedBy(DashboardGridGap),
            verticalItemSpacing = DashboardGridGap
        ) {
            if (cards.isEmpty()) {
                item("dashboard_hidden", span = StaggeredGridItemSpan.FullLine) {
                    InfoSurface(Symbols.Insights, "看板卡片已全部隐藏，可在看板设置中重新显示。") { onOpenSettings() }
                }
            }
            items(cards, key = { it.key }, contentType = { it.section }, span = { card ->
                val compact = resizePreview?.takeIf { it.first == card.key }?.second?.compact
                    ?: (card.key in compactCards)
                if (compact) StaggeredGridItemSpan.SingleLane else StaggeredGridItemSpan.FullLine
            }) { card ->
                val savedCompact = card.key in compactCards
                val preview = resizePreview?.takeIf { it.first == card.key }?.second
                val compact = preview?.compact ?: savedCompact
                val savedRows = cardRows[card.key] ?: card.defaultRows
                val rows = preview?.rows ?: savedRows
                val height = (rows.toLong() * stepPx - gapPx)
                    .coerceIn(1L, Constraints.Infinity.toLong() - 1).toInt()
                val shape = MaterialTheme.shapes.large
                ReorderableItem(reorder, key = card.key, enabled = editing) {
                    Box(
                        Modifier.fillMaxWidth()
                            .clip(shape)
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .then(if (editing) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
                    ) {
                        BoxWithConstraints(
                            Modifier.fillMaxWidth()
                                .layout { measurable, constraints ->
                                    val child = measurable.measure(Constraints.fitPrioritizingWidth(
                                        minWidth = constraints.minWidth,
                                        maxWidth = constraints.maxWidth,
                                        minHeight = height,
                                        maxHeight = height
                                    ))
                                    layout(child.width, child.height) { child.placeRelative(0, 0) }
                                }
                                .then(if (editing) Modifier.clearAndSetSemantics { } else Modifier),
                            propagateMinConstraints = true
                        ) {
                            content(card, DashboardCardViewport(maxWidth, maxHeight, density.fontScale.coerceAtLeast(1f)))
                        }

                        if (editing) {
                            val index = cards.indexOf(card)
                            Box(
                                Modifier.matchParentSize()
                                    .longPressDraggableHandle(
                                        onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) },
                                        onDragStopped = { haptics.performHapticFeedback(HapticFeedbackType.GestureEnd) }
                                    )
                                    .clickable(interactionSource = null, indication = null, onClick = {})
                                    .clearAndSetSemantics {
                                        contentDescription = card.title
                                        customActions = buildList {
                                            cards.getOrNull(index - 1)?.let { previous ->
                                                add(CustomAccessibilityAction("向前移动") {
                                                    onMove(card.key, previous.key)
                                                    true
                                                })
                                            }
                                            cards.getOrNull(index + 1)?.let { next ->
                                                add(CustomAccessibilityAction("向后移动") {
                                                    onMove(card.key, next.key)
                                                    true
                                                })
                                            }
                                        }
                                    }
                            )
                            DashboardResizeHandle(
                                modifier = Modifier.align(Alignment.BottomEnd),
                                size = DashboardCardSize(savedCompact, savedRows),
                                stepPx = stepPx,
                                onPreview = { next -> resizePreview = next?.let { card.key to it } },
                                onResize = { next ->
                                    onResize(card.key, next.compact, next.rows)
                                    resizePreview = null
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardResizeHandle(
    modifier: Modifier,
    size: DashboardCardSize,
    stepPx: Int,
    onPreview: (DashboardCardSize?) -> Unit,
    onResize: (DashboardCardSize) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val horizontalDirection = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    var startingSize by remember { mutableStateOf(size) }
    var nextSize by remember { mutableStateOf(size) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    val drag = rememberDraggable2DState { delta ->
        dragOffset += delta
        val columnPairs = ((startingSize.columns + dragOffset.x * horizontalDirection / stepPx) / 2f).roundToInt()
        val rowDelta = (dragOffset.y / stepPx).roundToInt()
        val rows = (startingSize.rows + rowDelta).coerceAtLeast(1)
        val candidate = DashboardCardSize(compact = columnPairs <= 1, rows = rows)
        if (candidate != nextSize) {
            nextSize = candidate
            onPreview(candidate)
            haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        }
    }
    Box(
        modifier.size(48.dp)
            .draggable2D(
                state = drag,
                startDragImmediately = true,
                onDragStarted = {
                    startingSize = size
                    nextSize = size
                    dragOffset = Offset.Zero
                    haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                },
                onDragStopped = {
                    if (nextSize != startingSize) onResize(nextSize) else onPreview(null)
                    haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                }
            )
            .semantics {
                contentDescription = "调整卡片宽高"
                stateDescription = "${size.columns} 列 × ${size.rows} 行"
                customActions = buildList {
                    add(CustomAccessibilityAction(if (size.compact) "扩大到四列" else "缩小到两列") {
                        onResize(size.copy(compact = !size.compact))
                        true
                    })
                    add(CustomAccessibilityAction("增加一行") {
                        onResize(size.copy(rows = size.rows + 1))
                        true
                    })
                    if (size.rows > 1) add(CustomAccessibilityAction("减少一行") {
                        onResize(size.copy(rows = size.rows - 1))
                        true
                    })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(32.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Symbol(Symbols.OpenInNew, modifier = Modifier.rotate(90f), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}
