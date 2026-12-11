package com.purposegate

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.blur.Backdrop
import io.github.suqi8.coui.kmp.blur.LayerBackdrop
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.blur.rememberLayerBackdrop
import io.github.suqi8.coui.kmp.blur.blur
import io.github.suqi8.coui.kmp.blur.drawBackdrop
import io.github.suqi8.coui.kmp.blur.highlight.Highlight
import io.github.suqi8.coui.kmp.blur.runtimeShaderEffect

internal val LocalChartTooltipBackdrop = staticCompositionLocalOf<ChartTooltipBackdrop?> { null }

@Composable
internal fun ChartTooltipBackdropHost(background: Color, content: @Composable (Modifier) -> Unit) {
    val layer = rememberLayerBackdrop {
        drawRect(background)
        drawContent()
    }
    val backdrop = remember(layer) { ChartTooltipBackdrop(layer) }
    val sourceModifier = if (backdrop.visibleTooltips > 0) {
        Modifier.onGloballyPositioned { backdrop.source = it }.layerBackdrop(layer)
    } else Modifier
    CompositionLocalProvider(LocalChartTooltipBackdrop provides backdrop) {
        content(sourceModifier)
    }
}

internal class ChartTooltipBackdrop(private val layer: LayerBackdrop) : Backdrop by layer {
    var visibleTooltips by mutableIntStateOf(0)
    var source by mutableStateOf<LayoutCoordinates?>(null)

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Int
    ) {
        val source = source?.takeIf { it.isAttached } ?: return
        val popup = coordinates?.takeIf { it.isAttached } ?: return
        val sourceOnScreen = source.positionOnScreen()
        if (!sourceOnScreen.isSpecified || !popup.positionOnScreen().isSpecified) return

        // TooltipBox uses a separate Android window. Give COUI positions in the source window.
        val screenToSourceWindow = source.positionInWindow() - sourceOnScreen
        val inSourceWindow = object : LayoutCoordinates by popup {
            override fun localToWindow(relativeToLocal: Offset): Offset =
                popup.localToScreen(relativeToLocal) + screenToSourceWindow
        }
        with(layer) {
            drawBackdrop(density, inSourceWindow, layerBlock, downscaleFactor)
        }
    }
}

internal fun Modifier.liquidGlass(
    backdrop: Backdrop,
    tint: Color,
    dark: Boolean,
    highlightAlpha: Float = 1f,
    cornerRadius: Dp? = null
): Modifier {
    val glassShape = cornerRadius?.let { RoundedCornerShape(it) } ?: CircleShape
    return clip(glassShape).drawBackdrop(
        backdrop = backdrop,
        shape = { glassShape },
        effects = {
            val band = 7.dp.toPx()
            val depth = 3.dp.toPx()
            padding = maxOf(padding, band + depth)
            blur(2.dp.toPx())
            val scale = downscaleFactor.coerceAtLeast(1).toFloat()
            val maxRadius = size.minDimension / 2f
            val radius = cornerRadius?.toPx()?.coerceAtMost(maxRadius) ?: maxRadius
            runtimeShaderEffect("PurposeGateRoundedLens", RoundedLens, "content") {
                setFloatUniform("center", (size.width / 2f + padding) / scale, (size.height / 2f + padding) / scale)
                setFloatUniform("radius", radius / scale)
                setFloatUniform("core", (size.width / 2f - radius) / scale, (size.height / 2f - radius) / scale)
                setFloatUniform("band", band / scale)
                setFloatUniform("depth", depth / scale)
            }
        },
        highlight = {
            val preset = if (dark) Highlight.GlassStrokeSmallDark else Highlight.GlassStrokeSmallLight
            preset.copy(alpha = highlightAlpha)
        },
        onDrawSurface = { drawRect(tint) }
    )
}

// The core is the rectangle formed by the four corner centers. A capsule has a zero-size core on one axis.
private const val RoundedLens = """
    uniform shader content;
    uniform float2 center;
    uniform float radius;
    uniform float2 core;
    uniform float band;
    uniform float depth;

    half4 main(float2 pixel) {
        float2 delta = pixel - center;
        float2 normal = delta - clamp(delta, -core, core);
        float r = length(normal);
        float rim = smoothstep(max(radius - band, 0.0), radius, r);
        return content.eval(pixel - normal / max(r, 0.001) * depth * rim * rim);
    }
"""
