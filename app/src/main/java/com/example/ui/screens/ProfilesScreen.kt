package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SpatialTracking
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.DspController
import com.example.audio.DspState
import com.example.data.ProfileBundle
import com.example.model.ConvolverPreset
import com.example.model.DdcProfile
import com.example.model.DspConfig
import com.example.model.PresetCategory
import com.example.model.ReverbSpace
import com.example.model.SoundPreset
import com.example.ui.ViperViewModel
import com.example.ui.components.Badge
import com.example.ui.components.ChoiceChips
import com.example.ui.components.IntensityModeRow
import com.example.ui.components.LabeledStudioSlider
import com.example.ui.components.MiniEqSparkline
import com.example.ui.components.ModuleHeader
import com.example.ui.components.NoticeBar
import com.example.ui.components.QuietButton
import com.example.ui.components.StudioButton
import com.example.ui.components.StudioPanel
import com.example.ui.components.studioFieldColors
import com.example.ui.theme.ViperAmber
import com.example.ui.theme.ViperCyan
import com.example.ui.theme.ViperEmerald
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkMuted
import com.example.ui.theme.ViperInkPrimary
import com.example.ui.theme.ViperInkSecondary
import com.example.ui.theme.ViperPanel
import com.example.ui.theme.ViperRack
import kotlin.math.roundToInt

private enum class ProfileTab(val label: String) { PRESETS("Presets"), DDC("ViPER-DDC"), CONVOLVER("Convolver") }

@Composable
fun ProfilesScreen(state: DspState, viewModel: ViperViewModel, onSave: () -> Unit, modifier: Modifier = Modifier) {
    var tab by rememberSaveable { mutableStateOf(ProfileTab.PRESETS) }
    var category by rememberSaveable { mutableStateOf(PresetCategory.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    val controller = viewModel.controller

    val presetFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) viewModel.openProfileFile(it) }
    val correctionFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), viewModel::importCorrections)
    val impulseFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), viewModel::importImpulses)

    LazyColumn(modifier = modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "tabs") {
            ChoiceChips(ProfileTab.entries, tab, ProfileTab::label, ViperEmerald, tag = { "profiles_subtab_${it.name.lowercase()}" }) { tab = it }
        }
        when (tab) {
            ProfileTab.PRESETS -> presets(state, viewModel, category, { category = it }, query, { query = it }, onSave) { presetFile.launch(arrayOf("*/*")) }
            ProfileTab.DDC -> corrections(state, viewModel) { correctionFiles.launch(arrayOf("*/*")) }
            ProfileTab.CONVOLVER -> impulses(state, controller) { impulseFiles.launch(arrayOf("audio/*", "application/octet-stream", "*/*")) }
        }
    }
}

private val anyFileHint = "Files are read on your phone and never leave it."

// region Presets

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.presets(
    state: DspState,
    viewModel: ViperViewModel,
    category: PresetCategory,
    onCategory: (PresetCategory) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    onSave: () -> Unit,
    onImport: () -> Unit
) {
    val controller = viewModel.controller
    val all = state.stored.allPresets
    val found = all.filter { p ->
        val fits = category == PresetCategory.ALL || (if (category == PresetCategory.CUSTOM) p.isCustom else p.category == category)
        fits && query.trim().let { q -> q.isEmpty() || p.name.contains(q, ignoreCase = true) || p.subtitle.contains(q, ignoreCase = true) }
    }
    item(key = "search") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = onQuery,
                modifier = Modifier.fillMaxWidth().testTag("preset_search_input"),
                placeholder = { Text("Search ${all.size} presets", color = ViperInkMuted) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = ViperInkSecondary) },
                trailingIcon = if (query.isEmpty()) null else {
                    { IconButton(onClick = { onQuery("") }) { Icon(Icons.Filled.Close, contentDescription = "Clear", tint = ViperInkSecondary) } }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = studioFieldColors()
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioButton("Save this sound", Modifier.testTag("new_profile_button"), Icons.Filled.Add, onClick = onSave)
                QuietButton("Import", Modifier.testTag("import_preset_button"), Icons.Filled.FileOpen, onClick = onImport)
            }
            ChoiceChips(PresetCategory.entries, category, PresetCategory::label, ViperEmerald, tag = { "category_${it.name.lowercase()}" }, onSelect = onCategory)
        }
    }
    if (found.isEmpty()) item(key = "nothing") {
        Text(
            if (query.isBlank()) "You have no presets of your own yet. Change the sound and choose \"Save this sound\"." else "No preset matches \"${query.trim()}\".",
            style = MaterialTheme.typography.bodyMedium, color = ViperInkSecondary, modifier = Modifier.padding(vertical = 12.dp)
        )
    }
    items(found, key = { it.id }) { preset ->
        val isActive = preset.id == state.config.activePresetId
        PresetCard(
            preset = preset,
            isActive = isActive,
            isChanged = isActive && state.isPresetChanged,
            onApply = { controller.selectPreset(preset.id) },
            actions = buildList {
                add(CardAction("Compare with it") { controller.startComparison(preset.applyTo(state.config), preset.name) })
                if (preset.isCustom) {
                    add(CardAction("Share") { viewModel.sharePreset(preset.id) })
                    add(CardAction("Replace with the current sound") { controller.updatePreset(preset.id) })
                    add(CardAction("Delete", "delete_preset_${preset.id}") { controller.deletePreset(preset.id) })
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetCard(preset: SoundPreset, isActive: Boolean, isChanged: Boolean, onApply: () -> Unit, actions: List<CardAction>) {
    val accent = when (preset.category) {
        PresetCategory.BASS -> ViperAmber
        PresetCategory.VOCAL -> ViperCyan
        else -> ViperEmerald
    }
    ProfileCard("profile_card_${preset.id}", preset.name, preset.subtitle, isActive, ViperEmerald, preset.bandGains, accent, onApply, actions, "preset_menu_${preset.id}") {
        if (isChanged) Badge("CHANGED", ViperAmber)
        Badge(preset.category.label.uppercase())
        if (preset.bassEnabled && preset.bassStrength > 0) Badge("BASS ${preset.bassStrength}%", ViperAmber)
        if (preset.virtualizerEnabled && preset.stereoWidth > 0) Badge("SURROUND ${preset.stereoWidth}%", ViperCyan)
        if (preset.reverbEnabled && preset.reverbSpace != ReverbSpace.NONE) Badge(preset.reverbSpace.label.uppercase(), ViperCyan)
    }
}

// endregion
// region Headphone corrections

private fun LazyListScope.corrections(state: DspState, viewModel: ViperViewModel, onImport: () -> Unit) {
    val controller = viewModel.controller
    val c = state.config
    item(key = "ddc") {
        StudioPanel(accentColor = ViperCyan.takeIf { c.ddcEnabled }) {
            ModuleHeader("ViPER-DDC Headphone Correction", "Evens out the sound of a headphone model", Icons.Filled.Headphones, ViperCyan, c.ddcEnabled, "switch_viper_ddc", { on ->
                controller.edit { it.copy(ddcEnabled = on) }
            })
            IntensityModeRow(c.ddcIntensity, ViperCyan, tagPrefix = "ddc_intensity") { v -> controller.edit { it.copy(ddcIntensity = v) } }
            StudioButton("Import corrections", Modifier.fillMaxWidth().testTag("import_vdc_button"), Icons.Filled.FileOpen, ViperCyan, onClick = onImport)
            Text("AutoEq and Equalizer APO text files, .vdc files and frequency tables. $anyFileHint", style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
        }
    }
    item(key = "ddc_note") {
        NoticeBar(
            text = "The built-in corrections were tuned by ear, not measured. Measured ones for thousands of headphones come from the AutoEq project: open autoeq.app, choose your model, then \"Equalizer APO parametric\", and import the file here.",
            icon = Icons.Filled.Info,
            accentColor = ViperCyan
        )
    }
    items(state.stored.allDdcProfiles, key = { it.id }) { ddc ->
        CorrectionCard(
            ddc,
            isActive = c.ddcEnabled && c.selectedDdcId == ddc.id,
            onSelect = { controller.edit { it.copy(ddcEnabled = true, selectedDdcId = ddc.id) } },
            actions = if (!ddc.isCustom) emptyList() else buildList {
                if (ddc.filters.isNotEmpty()) add(CardAction("Edit as parametric EQ", "edit_ddc_${ddc.id}") { viewModel.editCorrection(ddc.id) })
                add(CardAction("Delete", "delete_ddc_${ddc.id}") { controller.deleteDdc(ddc.id) })
            }
        )
    }
}

@Composable
private fun CorrectionCard(ddc: DdcProfile, isActive: Boolean, onSelect: () -> Unit, actions: List<CardAction>) {
    val about = listOf(ddc.brand, ddc.description).filter { it.isNotBlank() }.joinToString(" • ")
    ProfileCard("ddc_card_${ddc.id}", ddc.modelName, about, isActive, ViperCyan, ddc.correction10BandDb, ViperCyan, onSelect, actions, "ddc_menu_${ddc.id}") {
        Badge(if (ddc.isCustom) "IMPORTED" else "TUNED BY EAR", if (ddc.isCustom) ViperCyan else ViperInkSecondary)
    }
}

// endregion
// region Impulse responses

private fun LazyListScope.impulses(state: DspState, controller: DspController, onImport: () -> Unit) {
    val c = state.config
    fun edit(key: String? = null, change: (DspConfig) -> DspConfig) = controller.edit(key, change)
    item(key = "convolver") {
        StudioPanel(accentColor = ViperAmber.takeIf { c.convolverEnabled }) {
            ModuleHeader("Convolver", "Plays the sound through an impulse response", Icons.Filled.SpatialTracking, ViperAmber, c.convolverEnabled, "switch_convolver", { on ->
                edit { it.copy(convolverEnabled = on) }
            }, badge = "SIMPLER IN OTHER APPS")
            IntensityModeRow(c.convolverIntensity, ViperAmber, tagPrefix = "convolver_intensity", isFactor = false) { v -> edit { it.copy(convolverIntensity = v) } }
            LabeledStudioSlider("Cross channel blend", "${c.convolverCrossChannelPct}%", c.convolverCrossChannelPct.toFloat(), 0f..100f, ViperAmber, "slider_convolver_cross") { v ->
                edit("slider_convolver_cross") { it.copy(convolverCrossChannelPct = v.roundToInt()) }
            }
            StudioButton("Import impulse responses", Modifier.fillMaxWidth().testTag("import_irs_button"), Icons.Filled.FileOpen, ViperAmber, onClick = onImport)
            Text(".irs and .wav files with one, two or four channels. $anyFileHint", style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
        }
    }
    item(key = "convolver_note") {
        NoticeBar(
            text = "The built-in ones are short filters made for this app, not recordings of the devices they are named after. In other apps you hear their tone only; the full convolver works in this app's player and in capture mode.",
            icon = Icons.Filled.Info,
            accentColor = ViperAmber
        )
    }
    items(state.stored.allConvolvers, key = { it.id }) { preset ->
        ImpulseCard(
            preset,
            isActive = c.convolverEnabled && c.selectedConvolverId == preset.id,
            onSelect = { edit { it.copy(convolverEnabled = true, selectedConvolverId = preset.id) } },
            actions = if (preset.isCustom) listOf(CardAction("Delete", "delete_convolver_${preset.id}") { controller.deleteConvolver(preset.id) }) else emptyList()
        )
    }
}

@Composable
private fun ImpulseCard(preset: ConvolverPreset, isActive: Boolean, onSelect: () -> Unit, actions: List<CardAction>) {
    ProfileCard("convolver_card_${preset.id}", preset.name, preset.subtitle, isActive, ViperAmber, preset.eqSignature10Band, ViperAmber, onSelect, actions, "convolver_menu_${preset.id}") {
        Badge(when (preset.channels) { 1 -> "MONO"; 2 -> "STEREO"; else -> "TRUE STEREO" }, ViperAmber)
        if (preset.isCustom) Badge("IMPORTED")
    }
}

// endregion
// region Cards

private class CardAction(val label: String, val tag: String = "", val run: () -> Unit)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileCard(
    tag: String,
    title: String,
    subtitle: String,
    isActive: Boolean,
    activeColor: Color,
    curve: List<Float>,
    curveColor: Color,
    onSelect: () -> Unit,
    actions: List<CardAction>,
    menuTag: String,
    badges: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (isActive) ViperPanel else ViperRack,
        border = BorderStroke(if (isActive) 1.5.dp else 1.dp, if (isActive) activeColor else ViperHairline)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .selectable(selected = isActive, role = Role.RadioButton, onClick = onSelect)
                    .testTag(tag)
                    .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = if (actions.isEmpty()) 14.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (isActive) Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = activeColor, modifier = Modifier.size(16.dp))
                        Text(title, style = MaterialTheme.typography.titleMedium, color = if (isActive) activeColor else ViperInkPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { badges() }
                }
                MiniEqSparkline(curve, isActive, Modifier.width(80.dp).height(42.dp), curveColor)
            }
            if (actions.isNotEmpty()) CardMenu(title, actions, menuTag)
        }
    }
}

@Composable
private fun CardMenu(title: String, actions: List<CardAction>, tag: String) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isOpen = true }, modifier = Modifier.testTag(tag)) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More for $title", tint = ViperInkSecondary)
        }
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }, containerColor = ViperPanel) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(action.label, color = ViperInkPrimary) },
                    onClick = {
                        isOpen = false
                        action.run()
                    },
                    modifier = Modifier.testTag(action.tag)
                )
            }
        }
    }
}

// endregion
// region Dialogs

@Composable
fun SavePresetDialog(state: DspState, controller: DspController, onDismiss: () -> Unit) {
    val own = state.activePreset?.takeIf { it.isCustom }
    var name by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ViperRack,
        title = { Text("Save this sound") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("The preset keeps everything: equalizer, effects, correction and impulse response.", style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
                if (own != null && state.isPresetChanged) QuietButton("Save changes to \"${own.name}\"", Modifier.fillMaxWidth().testTag("dialog_update_preset")) {
                    controller.updatePreset(own.id)
                    onDismiss()
                }
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, label = { Text("Name of the new preset") }, singleLine = true, colors = studioFieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("dialog_preset_name_input")
                )
                OutlinedTextField(
                    value = notes, onValueChange = { notes = it }, label = { Text("Notes (optional)") }, maxLines = 3, colors = studioFieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("dialog_preset_notes_input")
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    controller.savePreset(name, notes)
                    onDismiss()
                },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("dialog_confirm_save_preset")
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** A backup can replace everything, which should not happen by accident. */
@Composable
fun RestoreDialog(bundle: ProfileBundle, onRestore: (everything: Boolean) -> Unit, onDismiss: () -> Unit) {
    fun count(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"
    val content = listOf(
        count(bundle.presets.size, "preset", "presets"), count(bundle.ddcs.size, "correction", "corrections"),
        count(bundle.convolvers.size, "impulse response", "impulse responses"), count(bundle.rules.size, "app rule", "app rules")
    ).joinToString()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ViperRack,
        title = { Text("Restore the backup?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("It contains $content, the sound of every output and the settings.", style = MaterialTheme.typography.bodyMedium, color = ViperInkPrimary)
                QuietButton("Replace everything", Modifier.fillMaxWidth().testTag("restore_everything"), accentColor = ViperAmber) { onRestore(true) }
                QuietButton("Only add the presets and rules", Modifier.fillMaxWidth().testTag("restore_add")) { onRestore(false) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// endregion
