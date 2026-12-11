package com.purposegate

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import androidx.compose.foundation.shape.RoundedCornerShape
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.highlight.Highlight
import top.yukonga.miuix.kmp.blur.runtimeShaderEffect

@Composable
internal fun rememberTitleBarBackdrop(surface: Color = MaterialTheme.colorScheme.surface): LayerBackdrop? {
    if (!isRuntimeShaderSupported()) return null
    val density = LocalDensity.current
    val captureHeight = WindowInsets.statusBars.getTop(density) + with(density) { 88.dp.toPx() }
    return rememberLayerBackdrop capture@ {
        clipRect(bottom = minOf(size.height, captureHeight)) {
            drawRect(surface)
            this@capture.drawContent()
        }
    }
}

internal fun Modifier.captureTitleBarBackdrop(backdrop: LayerBackdrop?): Modifier =
    if (backdrop == null) this else layerBackdrop(backdrop)

@Composable
internal fun WhiteGlassTitleBarButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    backdrop: LayerBackdrop? = null,
    content: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() <= .5f
    val fill = if (dark) colors.surfaceContainerHighest else Color.White
    val iconColor = if (dark) colors.onSurface else Color(0xFF222222)
    val outline = colors.outline.copy(alpha = .32f)
    val glassAlpha = if (dark) .84f else .60f
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp),
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = iconColor,
            disabledContentColor = iconColor.copy(alpha = .38f)
        )
    ) {
        val circle = Modifier.requiredSize(40.dp)
        val style = if (backdrop == null) {
            circle.background(fill, CircleShape)
        } else {
            circle.whiteTitleGlass(backdrop, fill, surfaceAlpha = glassAlpha)
        }
        Box(style.border(.65.dp, outline, CircleShape).padding(8.dp), contentAlignment = Alignment.Center) {
            content()
        }
    }
}

private fun Modifier.whiteTitleGlass(
    backdrop: LayerBackdrop,
    surface: Color,
    surfaceAlpha: Float
): Modifier =
    drawBackdrop(
        backdrop = backdrop,
        shape = { RoundedCornerShape(50.dp) },
        effects = {
            blur(6.dp.toPx())
            val bend = 10.dp.toPx()
            padding = maxOf(padding, bend)
            val scale = downscaleFactor.coerceAtLeast(1).toFloat()
            val width = size.width / scale
            val height = size.height / scale
            val inset = padding / scale
            val radius = minOf(50.dp.toPx() / scale, width / 2f, height / 2f)
            val rim = 18.dp.toPx() / scale
            runtimeShaderEffect("CleanSweepNavigationLens", NavigationLens, "backdrop") {
                setFloatUniform("viewport", width, height)
                setFloatUniform("inset", inset)
                setFloatUniform("radius", radius)
                setFloatUniform("rimWidth", rim)
                setFloatUniform("refraction", bend / scale)
            }
        },
        highlight = { Highlight(alpha = .7f) },
        onDrawSurface = { drawRect(surface.copy(alpha = surfaceAlpha)) }
    )

private const val NavigationLens = """
    uniform shader backdrop;
    uniform float2 viewport;
    uniform float inset;
    uniform float radius;
    uniform float rimWidth;
    uniform float refraction;

    half4 main(float2 position) {
        float2 center = position - float2(inset) - viewport * 0.5;
        float2 core = max(viewport * 0.5 - float2(radius), float2(0.0));
        float2 normal = center - clamp(center, -core, core);
        float distanceToCore = length(normal);
        float rim = smoothstep(max(0.0, radius - rimWidth), radius, distanceToCore);
        float2 bend = normal / max(distanceToCore, 0.001) * rim * refraction;
        return backdrop.eval(position - bend);
    }
"""
