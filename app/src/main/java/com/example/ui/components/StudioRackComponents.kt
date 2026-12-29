package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.model.EffectIntensity
import com.example.ui.theme.ViperEmerald
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkMuted
import com.example.ui.theme.ViperInkPrimary
import com.example.ui.theme.ViperInkSecondary
import com.example.ui.theme.ViperOnEmerald
import com.example.ui.theme.ViperPanel
import com.example.ui.theme.ViperRack
import com.example.ui.theme.ViperSlot
import kotlin.math.min

private val PanelShape = RoundedCornerShape(18.dp)
private val ControlShape = RoundedCornerShape(10.dp)

/** The frame around everything that belongs together. */
@Composable
fun StudioPanel(
    modifier: Modifier = Modifier,
    accentColor: Color? = null,
    spacing: Dp = 10.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = PanelShape,
        color = ViperRack,
        border = BorderStroke(1.dp, accentColor?.copy(alpha = 0.45f) ?: ViperHairline)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(spacing), content = content)
    }
}

@Composable
fun PanelHeader(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    badge: String? = null,
    trailing: @Composable () -> Unit = {}
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(if (active) accentColor.copy(alpha = 0.16f) else ViperPanel)
                .border(1.dp, if (active) accentColor.copy(alpha = 0.4f) else ViperHairline, RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = if (active) accentColor else ViperInkMuted, modifier = Modifier.size(20.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = ViperInkPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
            if (badge != null) Badge(badge, accentColor, Modifier.padding(top = 4.dp))
        }
        trailing()
    }
}

@Composable
fun Badge(text: String, color: Color = ViperInkSecondary, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

/** The head of an effect. All of it works as the switch. */
@Composable
fun ModuleHeader(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    enabled: Boolean,
    switchTag: String,
    onToggle: (Boolean) -> Unit,
    badge: String? = null
) {
    PanelHeader(
        title = title,
        subtitle = subtitle,
        icon = icon,
        accentColor = accentColor,
        active = enabled,
        badge = badge,
        modifier = Modifier
            .toggleable(value = enabled, role = Role.Switch, onValueChange = onToggle)
            .testTag(switchTag)
    ) {
        Switch(checked = enabled, onCheckedChange = null, colors = studioSwitchColors(accentColor))
    }
}

/** One effect: a switch, and its settings while it is on. */
@Composable
fun StudioModuleCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    enabled: Boolean,
    switchTag: String,
    onToggle: (Boolean) -> Unit,
    badge: String? = null,
    /** What is different for the sound of other apps. */
    note: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    StudioPanel(accentColor = accentColor.takeIf { enabled }, spacing = 0.dp) {
        ModuleHeader(title, subtitle, icon, accentColor, enabled, switchTag, onToggle, badge)
        AnimatedVisibility(visible = enabled) {
            Column(modifier = Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = ViperInkMuted)
                content()
            }
        }
    }
}

@Composable
fun LabeledStudioSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accentColor: Color,
    testTag: String,
    /** Set where a value can also be typed in. */
    onValueClick: (() -> Unit)? = null,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onValueClick == null) Modifier.clearAndSetSemantics {} else Modifier),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = ViperInkSecondary, modifier = Modifier.weight(1f))
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelLarge,
                color = accentColor,
                modifier = if (onValueClick == null) Modifier else Modifier
                    .clip(ControlShape)
                    .clickable(onClickLabel = "Type a value", role = Role.Button, onClick = onValueClick)
                    .background(ViperSlot)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("${testTag}_value")
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier
                .testTag(testTag)
                .semantics {
                    contentDescription = label
                    stateDescription = valueText
                },
            colors = SliderDefaults.colors(thumbColor = accentColor, activeTrackColor = accentColor, inactiveTrackColor = ViperSlot)
        )
    }
}

/** One of several choices. */
@Composable
fun ModeChip(
    label: String,
    selected: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier,
    testTag: String = "",
    sidePadding: Dp = 11.dp,
    onClick: () -> Unit
) {
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = modifier
            .semantics { role = Role.RadioButton }
            .then(if (testTag.isEmpty()) Modifier else Modifier.testTag(testTag)),
        shape = ControlShape,
        color = if (selected) accentColor.copy(alpha = 0.16f) else ViperSlot,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) accentColor else ViperHairline)
    ) {
        Box(modifier = Modifier.padding(horizontal = sidePadding, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) accentColor else ViperInkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceChips(
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    tag: (T) -> String = { "" },
    onSelect: (T) -> Unit
) {
    FlowRow(modifier = modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            ModeChip(label(option), option == selected, accentColor, testTag = tag(option)) { onSelect(option) }
        }
    }
}

@Composable
fun SettingToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    testTag: String,
    accentColor: Color = ViperEmerald,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .testTag(testTag),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = ViperInkPrimary)
            Text(description, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
        }
        Switch(checked = checked, onCheckedChange = null, colors = studioSwitchColors(accentColor))
    }
}

@Composable
fun studioSwitchColors(accent: Color) = SwitchDefaults.colors(
    checkedThumbColor = ViperOnEmerald,
    checkedTrackColor = accent,
    uncheckedThumbColor = ViperInkSecondary,
    uncheckedTrackColor = ViperSlot,
    uncheckedBorderColor = ViperInkMuted
)

@Composable
fun studioFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ViperEmerald,
    unfocusedBorderColor = ViperInkMuted,
    focusedLabelColor = ViperEmerald,
    cursorColor = ViperEmerald,
    focusedTextColor = ViperInkPrimary,
    unfocusedTextColor = ViperInkPrimary
)

/** The strength of one effect. */
@Composable
fun IntensityModeRow(
    selected: EffectIntensity,
    accentColor: Color,
    label: String = "Strength",
    tagPrefix: String = "intensity",
    /** False where a level means more than multiplying the values. */
    isFactor: Boolean = true,
    onSelect: (EffectIntensity) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = ViperInkSecondary, modifier = Modifier.weight(1f))
            if (isFactor) Text(factor(selected), style = MaterialTheme.typography.labelLarge, color = accentColor)
        }
        Row(modifier = Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EffectIntensity.entries.forEach { level ->
                ModeChip(
                    label = level.shortLabel,
                    selected = selected == level,
                    accentColor = accentColor,
                    modifier = Modifier.weight(1f),
                    testTag = "${tagPrefix}_${level.name.lowercase()}",
                    sidePadding = 4.dp,
                    onClick = { onSelect(level) }
                )
            }
        }
    }
}

private fun factor(level: EffectIntensity): String {
    val m = level.gainMultiplier
    return (if (m % 1f == 0f) "${m.toInt()}" else "$m") + "×"
}

/** For labels in places that cannot grow, such as the tabs. There, the text size of the phone counts up to a limit. */
@Composable
fun LimitedTextSize(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, min(density.fontScale, 1.25f)), content = content)
}

/** A short explanation or warning, with up to two answers. */
@Composable
fun NoticeBar(
    text: String,
    icon: ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier,
    title: String? = null,
    actions: (@Composable () -> Unit)? = null
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = accentColor.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.5f))
    ) {
        Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (title != null) Text(title, style = MaterialTheme.typography.titleSmall, color = accentColor)
                Text(text, style = MaterialTheme.typography.bodySmall, color = ViperInkPrimary)
                if (actions != null) Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) { actions() }
            }
        }
    }
}

/** An answer to a [NoticeBar]. It starts exactly below the text. */
@Composable
fun NoticeAction(text: String, color: Color, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(vertical = 8.dp)) { Text(text, color = color) }
}

@Composable
fun StudioButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accentColor: Color = ViperEmerald,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = ViperOnEmerald)
    ) {
        ButtonContent(text, icon)
    }
}

/** For actions that are not the main one. */
@Composable
fun QuietButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accentColor: Color = ViperEmerald,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        border = BorderStroke(1.dp, if (enabled) accentColor.copy(alpha = 0.6f) else ViperHairline),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = accentColor)
    ) {
        ButtonContent(text, icon)
    }
}

@Composable
private fun ButtonContent(text: String, icon: ImageVector?) {
    if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 6.dp).size(18.dp))
    Text(text, style = MaterialTheme.typography.titleSmall)
}
