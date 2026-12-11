@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.purposegate

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec.SpecVersion

internal enum class ThemeSeed(val label: String, val color: Color) {
    TEAL("青绿", Color(0xFF009688)), BLUE("蓝色", Color(0xFF2196F3)),
    PURPLE("紫色", Color(0xFF673AB7)), ORANGE("橙色", Color(0xFFFF9800))
}

internal data class ThemePalette(
    val seed: ThemeSeed = ThemeSeed.TEAL,
    val dynamic: Boolean = true,
    val style: PaletteStyle = PaletteStyle.TonalSpot,
    val spec: SpecVersion = SpecVersion.SPEC_2025,
) {
    val supports2025: Boolean get() = style in compatible2025Styles
    val effectiveSpec: SpecVersion get() = if (supports2025) spec else SpecVersion.SPEC_2021
}

private val compatible2025Styles = setOf(
    PaletteStyle.TonalSpot, PaletteStyle.Neutral, PaletteStyle.Vibrant, PaletteStyle.Expressive
)

private val paletteLabels = mapOf(
    PaletteStyle.TonalSpot to "柔和", PaletteStyle.Neutral to "低饱和",
    PaletteStyle.Vibrant to "鲜艳", PaletteStyle.Expressive to "多彩",
    PaletteStyle.Rainbow to "彩虹", PaletteStyle.FruitSalad to "撞色",
    PaletteStyle.Monochrome to "黑白", PaletteStyle.Fidelity to "忠于基色",
    PaletteStyle.Content to "内容配色"
)

@Composable
internal fun ThemePaletteSettings() {
    val context = LocalContext.current
    val palette = LocalThemePalette.current
    fun update(change: (ThemePalette) -> ThemePalette) {
        PurposeGateStore.setThemePalette(context, change(PurposeGateStore.themePalette(context)))
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PaletteSwatch(
                label = "动态取色",
                colors = rememberPaletteColors(palette.copy(dynamic = true)),
                selected = palette.dynamic,
                onSelect = { update { it.copy(dynamic = true) } }
            )
            ThemeSeed.entries.forEach { seed ->
                PaletteSwatch(
                    label = seed.label,
                    colors = rememberPaletteColors(palette.copy(dynamic = false, seed = seed)),
                    selected = !palette.dynamic && palette.seed == seed,
                    onSelect = { update { it.copy(dynamic = false, seed = seed) } }
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            SwitchRow(Symbols.Style, "动态取色", "使用当前系统主题色作为调色基色", palette.dynamic,
                index = 0, count = 3) { value -> update { it.copy(dynamic = value) } }
            PaletteOption(
                icon = Symbols.Style, title = "调色风格", current = palette.style, options = paletteLabels.keys.toList(),
                label = { paletteLabels.getValue(it) }, index = 1
            ) { style -> update { it.copy(style = style) } }
            PaletteOption(
                icon = Symbols.DesignServices, title = "色彩规格", current = palette.effectiveSpec,
                options = listOf(SpecVersion.SPEC_2021, SpecVersion.SPEC_2025),
                label = { if (it == SpecVersion.SPEC_2025) "2025" else "2021" },
                index = 2, enabled = palette.supports2025,
                subtitle = if (palette.supports2025) null else "当前调色风格使用 2021 规格"
            ) { spec -> update { it.copy(spec = spec) } }
        }
    }
}

@Composable
private fun PaletteSwatch(
    label: String,
    colors: ColorScheme,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Surface(
        selected = selected,
        onClick = onSelect,
        modifier = Modifier.size(72.dp).semantics { contentDescription = label },
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainer,
        border = if (selected) BorderStroke(2.dp, colors.primary) else null
    ) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(48.dp)) {
                drawArc(colors.primaryContainer, 180f, 180f, useCenter = true)
                drawArc(colors.tertiaryContainer, 0f, 180f, useCenter = true)
            }
            Box(
                Modifier.size(26.dp).background(colors.primary, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (selected) Symbol(Symbols.Check, size = 17.sp, tint = colors.onPrimary)
            }
        }
    }
}

@Composable
private fun <T> PaletteOption(
    icon: Int,
    title: String,
    current: T,
    options: List<T>,
    label: (T) -> String,
    index: Int,
    enabled: Boolean = true,
    subtitle: String? = null,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OptionRow(icon, title, label(current), { expanded = true },
            subtitle = subtitle, enabled = enabled, index = index, count = 3)
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option)) },
                    trailingIcon = { RadioButton(current == option, onClick = null) },
                    onClick = { expanded = false; onSelect(option) }
                )
            }
        }
    }
}
