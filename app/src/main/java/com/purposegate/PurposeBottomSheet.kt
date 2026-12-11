@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.purposegate

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.layout.BottomSheetDefaults
import io.github.suqi8.coui.kmp.window.WindowBottomSheet

@Composable
internal fun PurposeBottomSheet(
    title: String,
    onDismiss: () -> Unit,
    animateHeight: Boolean = false,
    showBack: Boolean = false,
    content: LazyListScope.(close: () -> Unit) -> Unit
) {
    PurposeSheetWindow(onDismiss, animateHeight) { modifier, close ->
        SheetList(modifier, title = title, onBack = close.takeIf { showBack }) { content(close) }
    }
}

@Composable
internal fun PurposeSheetWindow(
    onDismiss: () -> Unit,
    animateHeight: Boolean,
    allowHandlePanel: Boolean = true,
    content: @Composable (Modifier, close: () -> Unit) -> Unit
) {
    val windowSize = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    var handlePanel by remember { mutableStateOf<Boolean?>(null) }
    var show by remember { mutableStateOf(true) }

    val panelMode = if (allowHandlePanel) handlePanel else false
    if (panelMode == null) {
        if (windowSize.width > 0 && windowSize.height > 0) {
            val width = minOf(windowSize.width, with(density) { BottomSheetDefaults.PanelMaxWidth.roundToPx() })
            val topInset = maxOf(
                WindowInsets.statusBars.getTop(density),
                WindowInsets.captionBar.getTop(density),
                WindowInsets.displayCutout.getTop(density)
            )
            val handleHeight = with(density) { BottomSheetDefaults.DragHandleShownHeight.roundToPx() }
            val availableBodyHeight = (windowSize.height - topInset - handleHeight).coerceAtLeast(0)
            // Measure without placing the list so the window opens with its final COUI mode.
            Layout(content = { content(Modifier) {} }) { measurables, _ ->
                val body = measurables.single().measure(
                    Constraints.fixedWidth(width).copy(maxHeight = availableBodyHeight + 1)
                )
                handlePanel = body.height > availableBodyHeight
                layout(0, 0) {}
            }
        }
        return
    }

    val colors = MaterialTheme.colorScheme
    val headerScrims = remember { mutableStateListOf<State<Float>>() }
    val scrimTint = headerScrimTint(colors.surfaceContainerLow)
    WindowBottomSheet(
        show = show,
        backgroundModifier = Modifier.drawBehind {
            // Continue the title scrim across COUI's separate, clipped drag-handle area.
            val strength = headerScrims.maxOfOrNull { it.value } ?: 0f
            if (strength > 0f) {
                drawRect(
                    color = scrimTint.copy(alpha = HeaderScrimTopAlpha * strength),
                    size = Size(size.width, minOf(size.height, BottomSheetDefaults.DragHandleShownHeight.toPx()))
                )
            }
        },
        onDismissRequest = { show = false },
        onDismissFinished = onDismiss,
        backgroundColor = colors.surfaceContainerLow,
        dragHandleColor = colors.onSurfaceVariant,
        showDragHandle = true,
        handlePanel = panelMode
    ) {
        val modifier = if (animateHeight) Modifier.animateContentSize() else Modifier
        ChartTooltipBackdropHost(colors.surfaceContainerLow) { backdrop ->
            CompositionLocalProvider(
                LocalTopBarBackdrop provides null,
                LocalSheetHeaderScrims provides headerScrims
            ) {
                content(modifier.then(backdrop)) { show = false }
            }
        }
    }
}

@Composable
internal fun SheetList(
    modifier: Modifier,
    topPadding: Dp = 8.dp,
    title: String? = null,
    extraBottomPadding: Dp = 0.dp,
    onBack: (() -> Unit)? = null,
    state: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit
) {
    if (title == null) {
        LazyColumn(
            modifier = modifier.fillMaxWidth(), state = state,
            contentPadding = PaddingValues(start = 24.dp, top = topPadding, end = 24.dp, bottom = 24.dp + extraBottomPadding),
            verticalArrangement = Arrangement.spacedBy(18.dp), content = content
        )
        return
    }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    WithTitleBarBackdrop { capture ->
        Box(modifier.fillMaxWidth().nestedScroll(scroll.nestedScrollConnection)) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().then(capture), state = state,
                // Keep the wrap-content sheet anchored while the header frees space above the first row.
                contentPadding = PaddingValues(
                    start = 24.dp, top = topPadding + sheetTitleHeight(scroll), end = 24.dp,
                    bottom = 24.dp + sheetTitleCollapseDistance(scroll)
                ),
                verticalArrangement = Arrangement.spacedBy(18.dp), content = content
            )
            PurposeSheetTopBar(title, scroll, onBack = onBack, contentTop = {
                sheetListContentTop(state)
            })
        }
    }
}


internal fun sheetListContentTop(state: LazyListState): Int? {
    val layout = state.layoutInfo
    val first = layout.visibleItemsInfo.firstOrNull { it.index == 0 }
    return first?.let { layout.beforeContentPadding + it.offset } ?: 0.takeIf { layout.totalItemsCount > 0 }
}
