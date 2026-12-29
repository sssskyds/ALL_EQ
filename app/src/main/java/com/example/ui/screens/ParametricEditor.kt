package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.example.model.DspConfig
import com.example.model.FilterType
import com.example.model.ParametricFilter
import com.example.model.formatFrequency
import com.example.ui.components.ChoiceChips
import com.example.ui.components.LabeledStudioSlider
import com.example.ui.components.QuietButton
import com.example.ui.components.StudioButton
import com.example.ui.components.StudioPanel
import com.example.ui.components.formatDb
import com.example.ui.components.studioFieldColors
import com.example.ui.components.studioSwitchColors
import com.example.ui.theme.ViperAmber
import com.example.ui.theme.ViperCoral
import com.example.ui.theme.ViperCyan
import com.example.ui.theme.ViperEmerald
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkMuted
import com.example.ui.theme.ViperInkPrimary
import com.example.ui.theme.ViperInkSecondary
import com.example.ui.theme.ViperPanel
import com.example.ui.theme.ViperRack
import com.example.ui.theme.ViperSlot
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Rounded the way people write frequencies. Exact ones can be typed. */
internal fun roundFrequency(hz: Float): Float {
    val step = if (hz < 200f) 1f else if (hz < 1000f) 5f else if (hz < 10_000f) 50f else 100f
    return ((hz / step).roundToInt() * step).coerceIn(ParametricFilter.MIN_HZ, ParametricFilter.MAX_HZ)
}

internal fun roundGain(db: Float): Float = ((db * 10f).roundToInt() / 10f).coerceIn(-ParametricFilter.MAX_GAIN_DB, ParametricFilter.MAX_GAIN_DB)

private fun roundQ(q: Float): Float = ((q * 100f).roundToInt() / 100f).coerceIn(ParametricFilter.MIN_Q, ParametricFilter.MAX_Q)

/** The middle of the widest gap, so that a new filter does not hide behind another one. */
internal fun frequencyForNewFilter(filters: List<ParametricFilter>): Float {
    if (filters.isEmpty()) return 1000f
    val points = (listOf(ParametricFilter.MIN_HZ, ParametricFilter.MAX_HZ) + filters.map { it.frequencyHz }).sorted()
    val (low, high) = points.zipWithNext().maxBy { (a, b) -> b / a }
    return roundFrequency(sqrt(low * high))
}

private enum class Field(val label: String, val unit: String, val range: ClosedFloatingPointRange<Float>) {
    FREQUENCY("Frequency", "Hz", ParametricFilter.MIN_HZ..ParametricFilter.MAX_HZ),
    GAIN("Gain", "dB", -ParametricFilter.MAX_GAIN_DB..ParametricFilter.MAX_GAIN_DB),
    WIDTH("Q (higher is narrower)", "", ParametricFilter.MIN_Q..ParametricFilter.MAX_Q),
    PREAMP("Preamp", "dB", -24f..12f)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ParametricEditor(
    config: DspConfig,
    active: Boolean,
    selected: Int,
    onSelect: (Int) -> Unit,
    onEdit: (String?, (DspConfig) -> DspConfig) -> Unit,
    onFlatten: () -> Unit,
    onImport: (Uri) -> Unit
) {
    val filters = config.parametricFilters
    var typing by remember { mutableStateOf<Field?>(null) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) onImport(it) }

    fun set(index: Int, field: Field, value: Float) = onEdit("filter_${index}_$field") { c ->
        when (field) {
            Field.PREAMP -> c.copy(parametricPreampDb = roundGain(value))
            Field.FREQUENCY -> c.withFilter(index) { it.copy(frequencyHz = value) }
            Field.GAIN -> c.withFilter(index) { it.copy(gainDb = roundGain(value)) }
            Field.WIDTH -> c.withFilter(index) { it.copy(q = roundQ(value)) }
        }
    }

    StudioPanel(accentColor = ViperCyan) {
        ConsoleHeader("Parametric", "Tap a dot in the graph to select its filter, then move it", onFlatten)
        LabeledStudioSlider(
            Field.PREAMP.label, formatDb(config.parametricPreampDb, unit = true), config.parametricPreampDb, Field.PREAMP.range, ViperAmber, "slider_preamp",
            onValueClick = { typing = Field.PREAMP }
        ) { set(0, Field.PREAMP, it) }

        filters.forEachIndexed { i, filter ->
            FilterRow(
                number = i + 1,
                filter = filter,
                isSelected = i == selected,
                active = active,
                onSelect = { onSelect(if (i == selected) -1 else i) },
                onEnable = { on -> onEdit(null) { c -> c.withFilter(i) { it.copy(enabled = on) } } }
            ) {
                ChoiceChips(FilterType.entries, filter.type, FilterType::label, ViperCyan, tag = { "filter_type_${it.name.lowercase()}" }) { type ->
                    onEdit(null) { c -> c.withFilter(i) { it.copy(type = type) } }
                }
                LabeledStudioSlider(
                    Field.FREQUENCY.label, formatFrequency(filter.frequencyHz), toSlider(filter.frequencyHz, Field.FREQUENCY.range), 0f..1f, ViperCyan, "slider_filter_frequency",
                    onValueClick = { typing = Field.FREQUENCY }
                ) { set(i, Field.FREQUENCY, roundFrequency(fromSlider(it, Field.FREQUENCY.range))) }
                if (filter.type.hasGain) LabeledStudioSlider(
                    Field.GAIN.label, formatDb(filter.gainDb, unit = true), filter.gainDb, Field.GAIN.range, ViperEmerald, "slider_filter_gain",
                    onValueClick = { typing = Field.GAIN }
                ) { set(i, Field.GAIN, it) }
                LabeledStudioSlider(
                    Field.WIDTH.label, String.format(Locale.US, "%.2f", filter.q), toSlider(filter.q, Field.WIDTH.range), 0f..1f, ViperAmber, "slider_filter_q",
                    onValueClick = { typing = Field.WIDTH }
                ) { set(i, Field.WIDTH, fromSlider(it, Field.WIDTH.range)) }
                QuietButton("Delete filter", Modifier.testTag("delete_filter"), Icons.Filled.DeleteOutline, ViperCoral) {
                    onEdit(null) { c -> c.copy(parametricFilters = c.parametricFilters.filterIndexed { n, _ -> n != i }) }
                    onSelect(-1)
                }
            }
        }
        if (filters.isEmpty()) Text(
            "No filters yet. Add one, or import a correction made for your headphones: autoeq.app and the AutoEq project offer them for thousands of models (choose \"Parametric EQ\").",
            style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioButton("Add filter", Modifier.testTag("add_filter"), Icons.Filled.Add, ViperCyan, enabled = filters.size < ParametricFilter.MAX_FILTERS) {
                onEdit(null) { it.copy(parametricFilters = it.parametricFilters + ParametricFilter(frequencyHz = frequencyForNewFilter(it.parametricFilters))) }
                onSelect(filters.size)
            }
            QuietButton("Import filters", Modifier.testTag("import_filters"), Icons.Filled.FileOpen, ViperCyan) { file.launch(arrayOf("text/plain", "*/*")) }
        }
    }

    typing?.let { field ->
        val filter = filters.getOrNull(selected)
        val value = when (field) {
            Field.PREAMP -> config.parametricPreampDb
            Field.FREQUENCY -> filter?.frequencyHz
            Field.GAIN -> filter?.gainDb
            Field.WIDTH -> filter?.q
        }
        if (value != null) NumberDialog(field, value, onDone = { set(selected, field, it) }, onDismiss = { typing = null })
    }
}

/** Frequencies and widths feel even on a logarithmic slider. */
private fun toSlider(value: Float, range: ClosedFloatingPointRange<Float>) = ln(value.coerceIn(range) / range.start) / ln(range.endInclusive / range.start)
private fun fromSlider(at: Float, range: ClosedFloatingPointRange<Float>) = range.start * (range.endInclusive / range.start).pow(at)

@Composable
private fun FilterRow(
    number: Int,
    filter: ParametricFilter,
    isSelected: Boolean,
    active: Boolean,
    onSelect: () -> Unit,
    onEnable: (Boolean) -> Unit,
    settings: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    val ink = if (filter.enabled && active) ViperInkPrimary else ViperInkMuted
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (isSelected) ViperPanel else ViperSlot)
            .border(1.dp, if (isSelected) ViperCyan.copy(alpha = 0.6f) else ViperHairline, shape)
    ) {
        Row(modifier = Modifier.padding(end = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .selectable(selected = isSelected, role = Role.Button, onClick = onSelect)
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("filter_$number"),
                verticalArrangement = Arrangement.Center
            ) {
                Text("$number  ${filter.type.label}", style = MaterialTheme.typography.titleSmall, color = ink)
                val values = listOfNotNull(
                    formatFrequency(filter.frequencyHz), if (filter.type.hasGain) formatDb(filter.gainDb, unit = true) else null, String.format(Locale.US, "Q %.2f", filter.q)
                )
                Text(values.joinToString("  "), style = MaterialTheme.typography.labelMedium, color = if (filter.enabled) ViperCyan else ViperInkMuted)
            }
            Switch(
                checked = filter.enabled,
                onCheckedChange = onEnable,
                modifier = Modifier.testTag("filter_${number}_switch").semantics { contentDescription = "Filter $number" },
                colors = studioSwitchColors(ViperCyan)
            )
        }
        if (isSelected) Column(modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { settings() }
    }
}

@Composable
private fun NumberDialog(field: Field, value: Float, onDone: (Float) -> Unit, onDismiss: () -> Unit) {
    val old = remember { String.format(Locale.US, if (value % 1f == 0f) "%.0f" else "%.2f", value) }
    var text by remember { mutableStateOf(TextFieldValue(old, TextRange(0, old.length))) }
    val number = text.text.trim().replace(',', '.').toFloatOrNull()?.takeIf { it in field.range }
    val focus = remember { FocusRequester() }
    fun done() {
        onDone(number ?: return)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ViperRack,
        title = { Text(field.label) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                isError = number == null,
                suffix = if (field.unit.isEmpty()) null else { { Text(field.unit) } },
                supportingText = { Text(String.format(Locale.US, "%s to %s", limit(field.range.start), limit(field.range.endInclusive))) },
                // Not every number keyboard offers a minus sign.
                keyboardOptions = KeyboardOptions(keyboardType = if (field.range.start < 0f) KeyboardType.Text else KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { done() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("number_input"),
                colors = studioFieldColors()
            )
            // In here, because the window of a dialog gets its content later than the screen behind it.
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton(onClick = ::done, enabled = number != null, modifier = Modifier.testTag("number_done")) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

private fun limit(value: Float): String = if (value % 1f == 0f) String.format(Locale.US, "%.0f", value) else String.format(Locale.US, "%.1f", value)
