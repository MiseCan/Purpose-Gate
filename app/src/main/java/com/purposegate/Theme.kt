@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.purposegate

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.materialkolor.rememberDynamicColorScheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal val LocalThemePalette = staticCompositionLocalOf { ThemePalette() }

internal val CountdownFontFamily = FontFamily.Monospace

/** One expressive system for pages and accessibility overlays. Respects system font scaling. */
@Composable
fun PurposeGateTheme(denseTypography: Boolean = false, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val paletteFlow = remember(context) {
        PurposeGateStore.observeChanges(context) { it.startsWith("theme_") }.map { PurposeGateStore.themePalette(context) }.distinctUntilChanged()
    }
    val palette by paletteFlow.collectAsState(
        initial = remember(context) { PurposeGateStore.themePalette(context) }
    )
    val colors = rememberPaletteColors(palette)
    val type = Typography()
    MaterialExpressiveTheme(
        colorScheme = colors,
        motionScheme = MotionScheme.expressive(),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(12.dp),
            small = RoundedCornerShape(16.dp),
            medium = RoundedCornerShape(20.dp),
            large = RoundedCornerShape(28.dp),
            extraLarge = RoundedCornerShape(36.dp)
        ),
        typography = type.copy(
            displayMedium = type.displayMedium.copy(fontWeight = FontWeight.Bold),
            headlineLarge = type.headlineLarge.copy(fontWeight = FontWeight.Bold),
            headlineMedium = type.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
            titleLarge = type.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            titleMedium = type.titleMedium.copy(fontWeight = FontWeight.Medium)
        ),
        content = { CompositionLocalProvider(LocalThemePalette provides palette, content = content) }
    )
}

@Composable
internal fun rememberPaletteColors(palette: ThemePalette): ColorScheme {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val seed = if (palette.dynamic) dynamicLightColorScheme(context).primary else palette.seed.color
    return rememberDynamicColorScheme(
        seedColor = seed, isDark = dark, style = palette.style, specVersion = palette.effectiveSpec
    )
}
