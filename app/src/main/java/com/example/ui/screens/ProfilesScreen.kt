package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SpatialTracking
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.ConvolverPreset
import com.example.model.DdcProfile
import com.example.model.EffectIntensity
import com.example.model.EngineDiagnostics
import com.example.model.PresetCategory
import com.example.model.ReverbSpace
import com.example.model.SoundPreset
import com.example.ui.ViperUiState
import com.example.ui.components.IntensityModeRow
import com.example.ui.components.LabeledStudioSlider
import com.example.ui.components.MiniEqSparkline
import com.example.ui.components.ModeChip
import com.example.ui.components.TelemetryPill
import com.example.ui.components.studioSwitchColors
import com.example.ui.theme.ViperAmber
import com.example.ui.theme.ViperCoral
import com.example.ui.theme.ViperCyan
import com.example.ui.theme.ViperEmerald
import com.example.ui.theme.ViperEmeraldContainer
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkMuted
import com.example.ui.theme.ViperInkPrimary
import com.example.ui.theme.ViperInkSecondary
import com.example.ui.theme.ViperOnEmerald
import com.example.ui.theme.ViperPanel
import com.example.ui.theme.ViperRack
import com.example.ui.theme.ViperSlot
import kotlin.math.roundToInt

private enum class ProfileSubTab(val label: String) {
    PRESETS("32+ Presets"),
    DDC("ViPER-DDC"),
    CONVOLVER("Convolver .irs")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilesScreen(
    uiState: ViperUiState,
    onSelectCategory: (PresetCategory) -> Unit,
    onSearchChange: (String) -> Unit,
    onApplyPreset: (SoundPreset) -> Unit,
    onSelectPresetIntensity: (EffectIntensity) -> Unit,
    onDeleteCustomPreset: (String) -> Unit,
    onOpenSavePreset: () -> Unit,
    onSetDdcEnabled: (Boolean) -> Unit,
    onSelectDdcIntensity: (EffectIntensity) -> Unit,
    onSelectDdc: (String) -> Unit,
    onDeleteCustomDdc: (String) -> Unit,
    onImportVdc: (Uri) -> Unit,
    onSetConvolverEnabled: (Boolean) -> Unit,
    onSelectConvolverIntensity: (EffectIntensity) -> Unit,
    onSetConvolverCrossChannel: (Int) -> Unit,
    onSelectConvolver: (ConvolverPreset) -> Unit,
    onDeleteCustomConvolver: (String) -> Unit,
    onImportIrs: (Uri) -> Unit,
    modifier: Modifier = Modifier
) {
    var subTab by remember { mutableStateOf(ProfileSubTab.PRESETS) }

    val vdcPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportVdc(uri)
    }
    val irsPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportIrs(uri)
    }

    val cfg = uiState.activeConfig
    val filteredPresets = remember(uiState.allPresets, uiState.selectedCategory, uiState.searchQuery) {
        uiState.allPresets.filter { preset ->
            val matchesCategory = when (uiState.selectedCategory) {
                PresetCategory.ALL -> true
                PresetCategory.CUSTOM -> preset.isCustom
                else -> preset.category == uiState.selectedCategory
            }
            val q = uiState.searchQuery.trim()
            val matchesQuery = q.isEmpty() ||
                preset.name.contains(q, ignoreCase = true) ||
                preset.subtitle.contains(q, ignoreCase = true)
            matchesCategory && matchesQuery
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Sub-Tab Selector (Presets / ViPER-DDC / Convolver)
        item {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(ProfileSubTab.entries) { tab ->
                    ModeChip(
                        label = tab.label,
                        selected = subTab == tab,
                        accentColor = when (tab) {
                            ProfileSubTab.PRESETS -> ViperEmerald
                            ProfileSubTab.DDC -> ViperCyan
                            ProfileSubTab.CONVOLVER -> ViperAmber
                        },
                        testTag = "profiles_subtab_${tab.name.lowercase()}",
                        onClick = { subTab = tab }
                    )
                }
            }
        }

        when (subTab) {
            ProfileSubTab.PRESETS -> {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = ViperRack,
                        border = BorderStroke(1.dp, ViperHairline)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            IntensityModeRow(
                                selected = cfg.presetIntensity,
                                accentColor = ViperEmerald,
                                label = "Preset & EQ Intensity",
                                tagPrefix = "profiles_preset_intensity",
                                onSelect = onSelectPresetIntensity
                            )
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = uiState.searchQuery,
                            onValueChange = onSearchChange,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("preset_search_input"),
                            placeholder = {
                                Text("Search ${uiState.allPresets.size} profiles...", style = MaterialTheme.typography.bodyMedium, color = ViperInkMuted)
                            },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Search", tint = ViperInkSecondary) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ViperEmerald,
                                unfocusedBorderColor = ViperHairline,
                                focusedContainerColor = ViperRack,
                                unfocusedContainerColor = ViperRack,
                                cursorColor = ViperEmerald,
                                focusedTextColor = ViperInkPrimary,
                                unfocusedTextColor = ViperInkPrimary
                            )
                        )

                        Button(
                            onClick = onOpenSavePreset,
                            modifier = Modifier
                                .height(54.dp)
                                .testTag("new_profile_button"),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = ViperEmerald, contentColor = ViperOnEmerald),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Save profile", modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Save", style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }

                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(PresetCategory.entries) { cat ->
                            ModeChip(
                                label = cat.label,
                                selected = cat == uiState.selectedCategory,
                                accentColor = ViperEmerald,
                                testTag = "category_${cat.name.lowercase()}",
                                onClick = { onSelectCategory(cat) }
                            )
                        }
                    }
                }

                items(filteredPresets, key = { it.id }) { preset ->
                    PresetProfileCard(
                        preset = preset,
                        isActive = preset.id == cfg.activePresetId,
                        onApply = { onApplyPreset(preset) },
                        onDelete = if (preset.isCustom) { { onDeleteCustomPreset(preset.id) } } else null
                    )
                }
            }

            ProfileSubTab.DDC -> {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = ViperRack,
                        border = BorderStroke(1.dp, if (cfg.ddcEnabled) ViperCyan.copy(alpha = 0.5f) else ViperHairline)
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Headphones, contentDescription = null, tint = ViperCyan)
                                    Column {
                                        Text("ViPER-DDC Headphone Correction", style = MaterialTheme.typography.titleMedium, color = ViperInkPrimary)
                                        Text("Model-specific IEM & headphone calibration + .vdc files", style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
                                    }
                                }
                                Switch(
                                    checked = cfg.ddcEnabled,
                                    onCheckedChange = onSetDdcEnabled,
                                    modifier = Modifier.testTag("switch_viper_ddc"),
                                    colors = studioSwitchColors(ViperCyan)
                                )
                            }

                            IntensityModeRow(
                                selected = cfg.ddcIntensity,
                                accentColor = ViperCyan,
                                label = "DDC Correction Strength",
                                tagPrefix = "ddc_intensity",
                                onSelect = onSelectDdcIntensity
                            )

                            Button(
                                onClick = { vdcPicker.launch(arrayOf("*/*")) },
                                modifier = Modifier.fillMaxWidth().testTag("import_vdc_button"),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = ViperCyan, contentColor = ViperOnEmerald)
                            ) {
                                Icon(Icons.Filled.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Import Custom .vdc File", style = MaterialTheme.typography.titleSmall)
                            }
                        }
                    }
                }

                items(uiState.allDdcProfiles, key = { it.id }) { ddc ->
                    DdcProfileCard(
                        profile = ddc,
                        isSelected = cfg.ddcEnabled && cfg.selectedDdcId == ddc.id,
                        onSelect = { onSelectDdc(ddc.id) },
                        onDelete = if (ddc.isCustom) { { onDeleteCustomDdc(ddc.id) } } else null
                    )
                }
            }

            ProfileSubTab.CONVOLVER -> {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = ViperRack,
                        border = BorderStroke(1.dp, if (cfg.convolverEnabled) ViperAmber.copy(alpha = 0.5f) else ViperHairline)
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.SpatialTracking, contentDescription = null, tint = ViperAmber)
                                    Column {
                                        Text("Convolver (.irs / .wav)", style = MaterialTheme.typography.titleMedium, color = ViperInkPrimary)
                                        Text("Stereo & quad-channel impulse convolution + Cross Channel", style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
                                    }
                                }
                                Switch(
                                    checked = cfg.convolverEnabled,
                                    onCheckedChange = onSetConvolverEnabled,
                                    modifier = Modifier.testTag("switch_convolver"),
                                    colors = studioSwitchColors(ViperAmber)
                                )
                            }

                            IntensityModeRow(
                                selected = cfg.convolverIntensity,
                                accentColor = ViperAmber,
                                label = "Convolver Wet Strength",
                                tagPrefix = "convolver_intensity",
                                onSelect = onSelectConvolverIntensity
                            )

                            LabeledStudioSlider(
                                label = "Cross Channel Blend",
                                valueText = "${cfg.convolverCrossChannelPct}%",
                                value = cfg.convolverCrossChannelPct.toFloat(),
                                valueRange = 0f..100f,
                                accentColor = ViperAmber,
                                testTag = "slider_convolver_cross",
                                onValueChange = { onSetConvolverCrossChannel(it.roundToInt()) }
                            )

                            Button(
                                onClick = { irsPicker.launch(arrayOf("audio/*", "application/octet-stream", "*/*")) },
                                modifier = Modifier.fillMaxWidth().testTag("import_irs_button"),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = ViperAmber, contentColor = ViperOnEmerald)
                            ) {
                                Icon(Icons.Filled.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Load Custom .irs / .wav Impulse", style = MaterialTheme.typography.titleSmall)
                            }
                        }
                    }
                }

                items(uiState.allConvolvers, key = { it.id }) { conv ->
                    ConvolverCard(
                        preset = conv,
                        isSelected = cfg.convolverEnabled && cfg.selectedConvolverId == conv.id,
                        onSelect = { onSelectConvolver(conv) },
                        onDelete = if (conv.isCustom) { { onDeleteCustomConvolver(conv.id) } } else null
                    )
                }
            }
        }

        // Non-Root Hardware Driver Diagnostics Panel
        item {
            Spacer(modifier = Modifier.height(4.dp))
            DriverDiagnosticsCard(diagnostics = uiState.diagnostics)
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetProfileCard(
    preset: SoundPreset,
    isActive: Boolean,
    onApply: () -> Unit,
    onDelete: (() -> Unit)?
) {
    val accent = when (preset.category) {
        PresetCategory.BASS -> ViperAmber
        PresetCategory.VOCAL -> ViperCyan
        else -> ViperEmerald
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onApply)
            .testTag("profile_card_${preset.id}"),
        shape = RoundedCornerShape(16.dp),
        color = if (isActive) ViperPanel else ViperRack,
        border = BorderStroke(if (isActive) 1.5.dp else 1.dp, if (isActive) ViperEmerald else ViperHairline)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (isActive) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = "Active", tint = ViperEmerald, modifier = Modifier.size(16.dp))
                        }
                        Text(preset.name, style = MaterialTheme.typography.titleMedium, color = if (isActive) ViperEmerald else ViperInkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(preset.subtitle, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }

                MiniEqSparkline(
                    bandGains = preset.bandGains,
                    isActive = isActive,
                    accentColor = accent,
                    modifier = Modifier.width(90.dp).height(44.dp)
                )

                if (onDelete != null) {
                    IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_preset_${preset.id}")) {
                        Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete profile", tint = ViperCoral)
                    }
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ProfileSpecBadge(preset.category.label.uppercase())
                if (preset.bassEnabled && preset.bassStrength > 0) ProfileSpecBadge("BASS ${preset.bassStrength}%", ViperAmber)
                if (preset.virtualizerEnabled && preset.stereoWidth > 0) ProfileSpecBadge("SURROUND ${preset.stereoWidth}%", ViperCyan)
                if (preset.reverbEnabled && preset.reverbSpace != ReverbSpace.NONE) ProfileSpecBadge(preset.reverbSpace.label.uppercase(), ViperCyan)
            }
        }
    }
}

@Composable
private fun DdcProfileCard(
    profile: DdcProfile,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onSelect)
            .testTag("ddc_card_${profile.id}"),
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) ViperPanel else ViperRack,
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, if (isSelected) ViperCyan else ViperHairline)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isSelected) Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = ViperCyan, modifier = Modifier.size(16.dp))
                    Text(profile.modelName, style = MaterialTheme.typography.titleMedium, color = if (isSelected) ViperCyan else ViperInkPrimary)
                }
                Text("${profile.brand} • ${profile.description}", style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
            }
            MiniEqSparkline(
                bandGains = profile.correction10BandDb,
                isActive = isSelected,
                accentColor = ViperCyan,
                modifier = Modifier.width(86.dp).height(42.dp)
            )
            if (onDelete != null) {
                IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_ddc_${profile.id}")) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete custom DDC", tint = ViperCoral)
                }
            }
        }
    }
}

@Composable
private fun ConvolverCard(
    preset: ConvolverPreset,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onDelete: (() -> Unit)? = null
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onSelect)
            .testTag("convolver_card_${preset.id}"),
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) ViperPanel else ViperRack,
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, if (isSelected) ViperAmber else ViperHairline)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isSelected) Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = ViperAmber, modifier = Modifier.size(16.dp))
                    Text(preset.name, style = MaterialTheme.typography.titleMedium, color = if (isSelected) ViperAmber else ViperInkPrimary)
                }
                Text(preset.subtitle, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
                Spacer(modifier = Modifier.height(4.dp))
                ProfileSpecBadge(
                    text = if (preset.channels >= 4) "QUAD-CH 4.0 IRS" else "${preset.channels}-CH IRS",
                    highlightColor = ViperAmber
                )
            }
            MiniEqSparkline(
                bandGains = preset.eqSignature10Band,
                isActive = isSelected,
                accentColor = ViperAmber,
                modifier = Modifier.width(84.dp).height(42.dp)
            )
            if (onDelete != null) {
                IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_convolver_${preset.id}")) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete custom IRS", tint = ViperCoral)
                }
            }
        }
    }
}

@Composable
private fun ProfileSpecBadge(text: String, highlightColor: Color = ViperInkSecondary) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(ViperSlot)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(text = text, style = MaterialTheme.typography.labelSmall, color = highlightColor)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DriverDiagnosticsCard(diagnostics: EngineDiagnostics) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("driver_diagnostics_card"),
        shape = RoundedCornerShape(18.dp),
        color = ViperRack,
        border = BorderStroke(1.dp, ViperHairline)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(ViperEmeraldContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Memory, contentDescription = null, tint = ViperEmerald, modifier = Modifier.size(20.dp))
                }
                Column {
                    Text("Non-Root Driver Diagnostics", style = MaterialTheme.typography.titleMedium, color = ViperInkPrimary)
                    Text(diagnostics.statusMessage, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
                }
            }

            DiagnosticRow("DSP Engine", diagnostics.activeEngineType)
            DiagnosticRow("Attached Bus", diagnostics.sessionLabel)
            DiagnosticRow("Output Hardware", diagnostics.detectedDeviceName)
            DiagnosticRow("Root Access", "Not Required (Native AudioFX + PCM)")

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TelemetryPill("31B DP", diagnostics.dynamicsProcessingAvailable, ViperEmerald)
                TelemetryPill("5B MBC", diagnostics.mbcAvailable, ViperAmber)
                TelemetryPill("BASS HAL", diagnostics.bassBoostAvailable, ViperAmber)
                TelemetryPill("SPATIAL HAL", diagnostics.spatialHalActive, ViperCyan)
                TelemetryPill("DP STEREO", diagnostics.dpPseudoStereoActive, ViperEmerald)
                TelemetryPill("REVERB HAL", diagnostics.reverbHalActive, ViperCyan)
            }
        }
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(ViperSlot)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = ViperInkMuted)
        Text(value, style = MaterialTheme.typography.labelMedium, color = ViperInkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
