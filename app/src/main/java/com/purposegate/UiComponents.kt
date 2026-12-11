@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class
)

package com.purposegate

/** Shared Material 3 Expressive components for the app and its child pages. */

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Connected list groups use broad outer corners and tighter adjoining corners. */
internal fun ExpressiveGroupShape(index: Int, count: Int): RoundedCornerShape =
    RoundedCornerShape(
        topStart = if (index == 0 || count <= 1) 28.dp else 8.dp,
        topEnd = if (index == 0 || count <= 1) 28.dp else 8.dp,
        bottomStart = if (index == count - 1 || count <= 1) 28.dp else 8.dp,
        bottomEnd = if (index == count - 1 || count <= 1) 28.dp else 8.dp
    )

@Composable
internal fun ExpressiveButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: androidx.compose.foundation.interaction.MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit
) {
    val height = ButtonDefaults.MediumContainerHeight
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = height),
        enabled = enabled,
        interactionSource = interactionSource,
        shapes = ButtonDefaults.shapesFor(height),
        contentPadding = ButtonDefaults.contentPaddingFor(height)
    ) {
        ProvideTextStyle(ButtonDefaults.textStyleFor(height)) { content() }
    }
}

@Composable
internal fun ExpressiveTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val height = ButtonDefaults.MediumContainerHeight
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = height),
        enabled = enabled,
        shapes = ButtonDefaults.shapesFor(height),
        contentPadding = ButtonDefaults.contentPaddingFor(height)
    ) {
        ProvideTextStyle(ButtonDefaults.textStyleFor(height)) { content() }
    }
}

@Composable
internal fun ExpressiveOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val height = ButtonDefaults.MediumContainerHeight
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = height),
        enabled = enabled,
        shapes = ButtonDefaults.shapesFor(height),
        contentPadding = ButtonDefaults.contentPaddingFor(height)
    ) {
        ProvideTextStyle(ButtonDefaults.textStyleFor(height)) { content() }
    }
}

@Composable
internal fun ExpressiveIconButton(
    codePoint: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    FilledTonalIconButton(
        onClick = onClick,
        modifier = modifier.size(48.dp),
        enabled = enabled,
        shapes = IconButtonDefaults.shapes()
    ) {
        Symbol(codePoint, contentDescription = contentDescription)
    }
}

@Composable
internal fun DashboardCardTitle(
    title: String,
    modifier: Modifier = Modifier,
    dense: Boolean = false,
    leadingContent: @Composable () -> Unit,
    trailingContent: @Composable () -> Unit = {}
) {
    val titleHeight = with(LocalDensity.current) { 24.sp.toDp() }
    Row(
        modifier.fillMaxWidth().heightIn(min = titleHeight),
        horizontalArrangement = Arrangement.spacedBy(if (dense) 6.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        leadingContent()
        Text(
            title,
            modifier = Modifier.weight(1f).semantics { heading() },
            style = if (dense) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
            maxLines = if (dense) 1 else 2,
            overflow = TextOverflow.Ellipsis
        )
        trailingContent()
    }
}

@Composable
internal fun SectionHeader(title: String, subtitle: String? = null) {
    Column(
        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
internal fun preferenceRowColors() = ListItemDefaults.segmentedColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer
)

@Composable
internal fun PreferenceRow(
    title: String,
    onClick: () -> Unit,
    leadingContent: @Composable () -> Unit,
    supportingContent: (@Composable () -> Unit)? = null,
    trailingContent: @Composable () -> Unit = { Symbol(Symbols.ChevronRight) },
    enabled: Boolean = true,
    index: Int = 0,
    count: Int = 1,
    colors: ListItemColors = preferenceRowColors()
) {
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = colors,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        verticalAlignment = Alignment.CenterVertically,
        leadingContent = leadingContent,
        supportingContent = supportingContent,
        trailingContent = trailingContent
    ) { Text(title) }
}

@Composable
internal fun EntryCard(
    codePoint: Int,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    badgeCount: Int? = null,
    index: Int = 0,
    count: Int = 1,
    enabled: Boolean = true
) {
    PreferenceRow(
        title = title,
        onClick = onClick,
        leadingContent = {
            if (badgeCount == null) SymbolBadge(codePoint, Modifier.alpha(if (enabled) 1f else .38f))
            else BadgedBox(badge = { Badge { Text(badgeCount.toString()) } }) {
                SymbolBadge(codePoint, Modifier.alpha(if (enabled) 1f else .38f))
            }
        },
        supportingContent = subtitle?.let { { Text(it) } },
        enabled = enabled,
        index = index,
        count = count
    )
}

@Composable
internal fun OptionRow(
    codePoint: Int,
    title: String,
    value: String,
    onClick: () -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true,
    index: Int = 0,
    count: Int = 1
) {
    PreferenceRow(
        title = title,
        onClick = onClick,
        leadingContent = { SymbolBadge(codePoint, Modifier.alpha(if (enabled) 1f else .38f)) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = {
            Text(value, color = if (enabled) MaterialTheme.colorScheme.primary else Color.Unspecified)
        },
        enabled = enabled,
        index = index,
        count = count
    )
}

@Composable
internal fun ChoiceListRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    index: Int,
    count: Int,
    enabled: Boolean = true,
    leadingContent: (@Composable () -> Unit)? = null
) {
    SegmentedListItem(
        selected = selected,
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = preferenceRowColors(),
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        leadingContent = leadingContent,
        trailingContent = { RadioButton(selected, onClick = null, enabled = enabled) }
    ) { Text(title) }
}

@Composable
internal fun SwitchRow(
    codePoint: Int,
    title: String,
    subtitle: String?,
    checked: Boolean,
    enabled: Boolean = true,
    index: Int = 0,
    count: Int = 1,
    highlightCheckedRow: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    SwitchRow(title, subtitle, checked, { SymbolBadge(codePoint, Modifier.alpha(if (enabled) 1f else .38f)) }, enabled, index, count,
        highlightCheckedRow, onCheckedChange = onCheckedChange)
}

@Composable
internal fun SwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    leadingContent: @Composable () -> Unit,
    enabled: Boolean = true,
    index: Int = 0,
    count: Int = 1,
    highlightCheckedRow: Boolean = true,
    modifier: Modifier = Modifier,
    onCheckedChange: (Boolean) -> Unit
) {
    val rowShapes = ListItemDefaults.segmentedShapes(index, count)
    val rowColors = preferenceRowColors()
    SegmentedListItem(
        checked = checked,
        onCheckedChange = onCheckedChange,
        shapes = if (highlightCheckedRow) rowShapes else rowShapes.copy(selectedShape = rowShapes.shape),
        colors = if (highlightCheckedRow) rowColors else rowColors.copy(
            selectedContainerColor = rowColors.containerColor,
            selectedContentColor = rowColors.contentColor,
            selectedLeadingContentColor = rowColors.leadingContentColor,
            selectedSupportingContentColor = rowColors.supportingContentColor,
            selectedTrailingContentColor = rowColors.trailingContentColor
        ),
        modifier = modifier.fillMaxWidth().semantics { role = Role.Switch },
        enabled = enabled,
        verticalAlignment = Alignment.CenterVertically,
        leadingContent = leadingContent,
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = {
            Switch(
                checked = checked,
                enabled = enabled,
                onCheckedChange = null,
                thumbContent = { Symbol(if (checked) Symbols.Check else Symbols.Close, size = 16.sp) }
            )
        }
    ) { Text(title) }
}

@Composable
internal fun InfoSurface(codePoint: Int, text: String, action: (@Composable () -> Unit)? = null) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.56f),
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Column(
            Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Symbol(codePoint, contentDescription = null, size = 22.sp)
                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            if (action != null) {
                Box(Modifier.align(Alignment.End)) { action() }
            }
        }
    }
}

@Composable
internal fun StatusCard(title: String, detail: String, ok: Boolean, okText: String, badText: String) {
    val contentColor = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onErrorContainer
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (ok) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.errorContainer,
            contentColor = contentColor
        )
    ) {
        Row(
            Modifier.fillMaxWidth().padding(20.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Surface(
                modifier = Modifier.size(44.dp),
                shape = MaterialTheme.shapes.medium,
                color = if (ok) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.error,
                contentColor = if (ok) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onError
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Symbol(if (ok) Symbols.TaskAlt else Symbols.Error, contentDescription = null, size = 24.sp)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = contentColor.copy(alpha = 0.78f))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (ok) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.error,
                    contentColor = if (ok) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onError
                ) {
                    Text(
                        if (ok) okText else badText,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun ConnectedChoiceButtons(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    optionIcon: (@Composable (Int) -> Unit)? = null,
    centered: Boolean = false,
) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(
            ButtonGroupDefaults.ConnectedSpaceBetween,
            if (centered) Alignment.CenterHorizontally else Alignment.Start
        )
    ) {
        labels.forEachIndexed { index, label ->
            ToggleButton(
                checked = selectedIndex == index,
                onCheckedChange = { onSelect(index) },
                enabled = enabled,
                contentPadding = if (optionIcon == null) ToggleButtonDefaults.contentPaddingFor(ToggleButtonDefaults.size)
                    else PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                modifier = Modifier.heightIn(min = 52.dp)
                    .then(if (optionIcon != null) Modifier.widthIn(min = 48.dp) else Modifier)
                    .semantics { role = Role.RadioButton }
            ) {
                if (optionIcon == null) {
                    Text(label, style = MaterialTheme.typography.labelLarge)
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        optionIcon(index)
                        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
internal fun FeatureLogicCard(details: String) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    )) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DashboardCardTitle("使用逻辑", leadingContent = { Symbol(Symbols.Insights) })
            Text(details, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun StepSliderRow(
    title: String,
    options: List<Int>,
    value: Int,
    enabled: Boolean,
    unit: String = "秒",
    index: Int = 0,
    count: Int = 1,
    formatValue: (Int) -> String = Int::toString,
    onValueChange: (Int) -> Unit
) {
    val slider = remember(value, options) {
        SliderState(
            value = options.indexOf(value).toFloat(),
            steps = options.size - 2,
            trackRange = 0f..options.lastIndex.toFloat()
        )
    }
    val selected = formatValue(options[slider.value.roundToInt()])
    SegmentedListItem(
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = preferenceRowColors(),
        enabled = enabled,
        supportingContent = {
            Column {
                Text("$selected $unit", color = if (enabled) MaterialTheme.colorScheme.primary else Color.Unspecified)
                Slider(
                    state = slider,
                    modifier = Modifier.fillMaxWidth().semantics { stateDescription = "$selected $unit" },
                    enabled = enabled,
                    onValueChange = { slider.value = it },
                    onValueChangeFinished = { onValueChange(options[slider.value.roundToInt()]) }
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    options.forEach { Text(formatValue(it), style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    ) { Text(title) }
}
