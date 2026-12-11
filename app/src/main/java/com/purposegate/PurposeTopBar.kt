@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.purposegate

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp

private val TitleTravel = 64.dp
internal val LocalTopBarBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }
internal val LocalSheetHeaderScrims = staticCompositionLocalOf<MutableList<State<Float>>?> { null }
internal const val HeaderScrimTopAlpha = .96f

@Composable
internal fun PurposeScaffold(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.background,
    topBar: @Composable () -> Unit,
    snackbarHost: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit
) {
    val backdrop = rememberTitleBarBackdrop()
    CompositionLocalProvider(LocalTopBarBackdrop provides backdrop) {
        Scaffold(modifier = modifier, containerColor = containerColor, topBar = topBar, snackbarHost = snackbarHost) { padding ->
            Box(Modifier.fillMaxSize().captureTitleBarBackdrop(backdrop)) {
                content(padding)
            }
        }
    }
}

@Composable
internal fun floatingBarListPadding(
    scaffold: PaddingValues,
    content: PaddingValues
): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = scaffold.calculateStartPadding(direction) + content.calculateStartPadding(direction),
        top = scaffold.calculateTopPadding() + content.calculateTopPadding(),
        end = scaffold.calculateEndPadding(direction) + content.calculateEndPadding(direction),
        bottom = scaffold.calculateBottomPadding() + content.calculateBottomPadding()
    )
}

/** A single title follows the public app-bar scroll state; Material owns the controls and insets. */
@Composable
internal fun PurposeTopBar(
    title: String,
    scrollBehavior: TopAppBarScrollBehavior,
    listState: LazyListState,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    PurposeTopBar(title, scrollBehavior, onBack, actions) {
        val layout = listState.layoutInfo
        val first = layout.visibleItemsInfo.firstOrNull { it.index == 0 }
        first?.let { layout.beforeContentPadding + it.offset } ?: 0.takeIf { layout.totalItemsCount > 0 }
    }
}

@Composable
internal fun PurposeTopBar(
    title: String,
    scrollBehavior: TopAppBarScrollBehavior,
    gridState: LazyStaggeredGridState,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    PurposeTopBar(title, scrollBehavior, onBack, actions) {
        val layout = gridState.layoutInfo
        val first = layout.visibleItemsInfo.firstOrNull { it.index == 0 }
        first?.let { layout.beforeContentPadding + it.offset.y } ?: 0.takeIf { layout.totalItemsCount > 0 }
    }
}

@Composable
private fun PurposeTopBar(
    title: String,
    scrollBehavior: TopAppBarScrollBehavior,
    onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit,
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    leadingContent: @Composable (() -> Unit)? = null,
    scrimSurface: Color = MaterialTheme.colorScheme.surface,
    contentTop: () -> Int?,
) {
    val density = LocalDensity.current
    val state = scrollBehavior.state
    val limit = with(density) { -TitleTravel.toPx() }
    SideEffect {
        if (state.heightOffsetLimit != limit) {
            val fraction = state.collapsedFraction
            state.heightOffsetLimit = limit
            state.heightOffset = limit * fraction
        }
    }
    val progress = state.collapsedFraction
    val rowHeight = TopAppBarDefaults.TopAppBarExpandedHeight
    var navigationWidth by remember { mutableIntStateOf(0) }
    var actionsWidth by remember { mutableIntStateOf(0) }
    // Clear affordances before the title reaches their row.
    val insetProgress = (progress * 2f).coerceIn(0f, 1f)
    val collapsedStart = if (onBack == null && leadingContent == null) 16.dp else with(density) { navigationWidth.toDp() } + 12.dp
    val collapsedEnd = maxOf(16.dp, with(density) { actionsWidth.toDp() } + 12.dp)
    val style = lerp(MaterialTheme.typography.headlineMedium, MaterialTheme.typography.titleLarge, progress)
    Box(
        Modifier.fillMaxWidth().floatingBarScrim(scrimSurface, contentTop)
            .windowInsetsPadding(windowInsets),
    ) {
        TopAppBar(
            title = {},
            windowInsets = WindowInsets(0, 0, 0, 0),
            navigationIcon = {
                if (onBack != null || leadingContent != null) {
                    Row(
                        Modifier.onSizeChanged { navigationWidth = it.width },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onBack != null) {
                            PurposeTopBarButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", Modifier.size(24.dp)) }
                        }
                        leadingContent?.invoke()
                    }
                }
            },
            actions = {
                Row(
                    Modifier.padding(end = 4.dp).onSizeChanged { actionsWidth = it.width },
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    content = actions,
                )
            },
            colors = transparentTopBarColors(),
        )
        Box(
            Modifier.fillMaxWidth().padding(
                start = lerp(16.dp, collapsedStart, insetProgress),
                end = lerp(16.dp, collapsedEnd, insetProgress),
                top = lerp(TitleTravel, 0.dp, progress),
            ).heightIn(min = rowHeight),
            contentAlignment = Alignment.CenterStart,
        ) {
            ProvideTextStyle(style.copy(color = MaterialTheme.colorScheme.onSurface)) {
                Text(title, modifier = Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun transparentTopBarColors(): TopAppBarColors = TopAppBarDefaults.topAppBarColors(
    containerColor = Color.Transparent,
    scrolledContainerColor = Color.Transparent,
    titleContentColor = MaterialTheme.colorScheme.onSurface,
)

@Composable
internal fun headerScrimTint(surface: Color): Color =
    Color.Black.copy(alpha = if (surface.luminance() > .5f) .07f else .16f).compositeOver(surface)

@Composable
private fun Modifier.floatingBarScrim(surface: Color, contentTop: () -> Int?): Modifier {
    val tint = headerScrimTint(surface)
    return drawWithContent {
        val overlap = contentTop()?.let { size.height - it } ?: 0f
        val strength = (overlap / 40.dp.toPx()).coerceIn(0f, 1f)
        if (strength > 0f && size.height > 0f) {
            drawRect(Brush.verticalGradient(
                0f to tint.copy(alpha = HeaderScrimTopAlpha * strength),
                .55f to tint.copy(alpha = .82f * strength),
                1f to tint.copy(alpha = 0f),
                endY = size.height,
            ))
        }
        drawContent()
    }
}

internal fun sheetTitleCollapseDistance(scrollBehavior: TopAppBarScrollBehavior): Dp =
    TitleTravel * scrollBehavior.state.collapsedFraction

internal fun sheetTitleHeight(scrollBehavior: TopAppBarScrollBehavior): Dp =
    TopAppBarDefaults.TopAppBarExpandedHeight + TitleTravel - sheetTitleCollapseDistance(scrollBehavior)

@Composable
internal fun PurposeSheetTopBar(
    title: String,
    scrollBehavior: TopAppBarScrollBehavior,
    leadingContent: @Composable (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    contentTop: () -> Int? = { null },
) {
    val scrims = LocalSheetHeaderScrims.current
    if (scrims != null) {
        val density = LocalDensity.current
        val latestContentTop by rememberUpdatedState(contentTop)
        val strength = remember(scrollBehavior, density) {
            derivedStateOf {
                val bodyTop = latestContentTop() ?: return@derivedStateOf 0f
                val overlap = with(density) { sheetTitleHeight(scrollBehavior).roundToPx() } - bodyTop
                (overlap / with(density) { 40.dp.toPx() }).coerceIn(0f, 1f)
            }
        }
        DisposableEffect(scrims, strength) {
            scrims.add(strength)
            onDispose { scrims.remove(strength) }
        }
    }
    PurposeTopBar(
        title, scrollBehavior, onBack, actions,
        windowInsets = WindowInsets(0, 0, 0, 0),
        leadingContent = leadingContent,
        scrimSurface = MaterialTheme.colorScheme.surfaceContainerLow,
        contentTop = contentTop
    )
}

@Composable
internal fun WithTitleBarBackdrop(content: @Composable (Modifier) -> Unit) {
    val backdrop = rememberTitleBarBackdrop(MaterialTheme.colorScheme.surfaceContainerLow)
    CompositionLocalProvider(LocalTopBarBackdrop provides backdrop) {
        content(Modifier.captureTitleBarBackdrop(backdrop))
    }
}

@Composable
internal fun PurposeTopBarButton(
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    WhiteGlassTitleBarButton(onClick, backdrop = LocalTopBarBackdrop.current, content = content)
}
