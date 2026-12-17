package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.SpatialAudio
import androidx.compose.material.icons.filled.SpeakerGroup
import androidx.compose.material.icons.filled.SpeakerPhone
import androidx.compose.material.icons.filled.SurroundSound
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.filled.Whatshot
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.AgcStrength
import com.example.model.AnalogXLevel
import com.example.model.BassMode
import com.example.model.ClarityMode
import com.example.model.CureTechLevel
import com.example.model.DynamicSystemDevice
import com.example.model.EffectIntensity
import com.example.model.HiResAudioQuality
import com.example.model.ModulationEffect
import com.example.model.ReverbSpace
import com.example.model.VheQuality
import com.example.ui.ViperUiState
import com.example.ui.ViperViewModel
import com.example.ui.components.IntensityModeRow
import com.example.ui.components.LabeledStudioSlider
import com.example.ui.components.ModeChip
import com.example.ui.components.SettingToggleRow
import com.example.ui.components.StudioModuleCard
import com.example.ui.components.studioSwitchColors
import com.example.ui.theme.ViperAmber
import com.example.ui.theme.ViperCoral
import com.example.ui.theme.ViperCyan
import com.example.ui.theme.ViperEmerald
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkMuted
import com.example.ui.theme.ViperInkPrimary
import com.example.ui.theme.ViperInkSecondary
import com.example.ui.theme.ViperOnEmerald
import com.example.ui.theme.ViperPanel
import com.example.ui.theme.ViperRack
import com.example.ui.theme.ViperSlot
import java.util.Locale
import kotlin.math.roundToInt

private enum class FxCategory(val label: String) {
    TONE("Tone & Analog"),
    SPATIAL("Spatial & FX"),
    DYNAMICS("Dynamics & Gate"),
    ROUTING("Non-Root & Apps")
}

@Composable
fun FxRackScreen(
    uiState: ViperUiState,
    viewModel: ViperViewModel,
    modifier: Modifier = Modifier
) {
    var selectedSection by remember { mutableStateOf(FxCategory.TONE) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 4.dp)
        ) {
            items(FxCategory.entries) { cat ->
                ModeChip(
                    label = cat.label,
                    selected = selectedSection == cat,
                    accentColor = ViperEmerald,
                    testTag = "fx_section_${cat.name.lowercase()}",
                    onClick = { selectedSection = cat }
                )
            }
        }

        when (selectedSection) {
            FxCategory.TONE -> ToneAndAnalogSection(uiState, viewModel)
            FxCategory.SPATIAL -> SpatialAndModulationSection(uiState, viewModel)
            FxCategory.DYNAMICS -> DynamicsAndGateSection(uiState, viewModel)
            FxCategory.ROUTING -> NonRootRoutingSection(uiState, viewModel)
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToneAndAnalogSection(uiState: ViperUiState, vm: ViperViewModel) {
    val cfg = uiState.activeConfig
    val ce = cfg.classicEnhancers

    // 1. ViPER Bass
    StudioModuleCard(
        title = "ViPER Bass",
        subtitle = "Natural Bass, Pure Bass+ & Subwoofer frequency synthesis",
        icon = Icons.Filled.SpeakerGroup,
        accentColor = ViperAmber,
        enabled = cfg.bassEnabled,
        switchTag = "switch_viper_bass",
        onToggle = vm::setBassEnabled
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BassMode.entries.forEach { mode ->
                ModeChip(mode.label, cfg.bassMode == mode, ViperAmber) { vm.setBassMode(mode) }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        IntensityModeRow(cfg.bassIntensity, ViperAmber, "Bass Intensity", "bass_intensity", vm::setBassIntensity)
        Spacer(modifier = Modifier.height(4.dp))
        LabeledStudioSlider("Bass Boost", "${cfg.bassStrength}%", cfg.bassStrength.toFloat(), 0f..100f, ViperAmber, "slider_bass_strength") {
            vm.setBassStrength(it.roundToInt())
        }
        LabeledStudioSlider("Target Frequency", "${cfg.bassFrequencyHz} Hz", cfg.bassFrequencyHz.toFloat(), 40f..100f, ViperAmber, "slider_bass_freq") {
            vm.setBassFrequency((it / 5f).roundToInt() * 5)
        }
    }

    // 2. ViPER Clarity (Natural, OZone+, XHiFi)
    StudioModuleCard(
        title = "ViPER Clarity",
        subtitle = "Treble precision & vocal micro-detail enhancer",
        icon = Icons.Filled.AutoAwesome,
        accentColor = ViperCyan,
        enabled = cfg.clarityEnabled,
        switchTag = "switch_viper_clarity",
        onToggle = vm::setClarityEnabled
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ClarityMode.entries.forEach { mode ->
                ModeChip(mode.label, cfg.clarityMode == mode, ViperCyan) { vm.setClarityMode(mode) }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        IntensityModeRow(cfg.clarityIntensity, ViperCyan, "Clarity Intensity", "clarity_intensity", vm::setClarityIntensity)
        Spacer(modifier = Modifier.height(4.dp))
        Text(cfg.clarityMode.description, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
        Spacer(modifier = Modifier.height(8.dp))
        LabeledStudioSlider("Clarity Gain", String.format(Locale.US, "+%.1f dB", cfg.clarityBoost * 0.12f), cfg.clarityBoost.toFloat(), 0f..100f, ViperCyan, "slider_clarity_boost") {
            vm.setClarityBoost(it.roundToInt())
        }
    }

    // 3. Spectrum Extension (VSE)
    StudioModuleCard(
        title = "Spectrum Extension (VSE)",
        subtitle = "Restores upper harmonics on lossy MP3, AAC & OGG streams",
        icon = Icons.Filled.GraphicEq,
        accentColor = ViperEmerald,
        enabled = cfg.vseEnabled,
        switchTag = "switch_vse",
        onToggle = vm::setVseEnabled
    ) {
        IntensityModeRow(cfg.vseIntensity, ViperEmerald, "VSE Intensity", "vse_intensity", vm::setVseIntensity)
        Spacer(modifier = Modifier.height(4.dp))
        LabeledStudioSlider("Extension Strength", "${cfg.vseStrength}%", cfg.vseStrength.toFloat(), 0f..100f, ViperEmerald, "slider_vse_strength") {
            vm.setVseStrength(it.roundToInt())
        }
    }

    // 4. Dynamic System (Listening Device + Dynamic Bass)
    StudioModuleCard(
        title = "Dynamic System",
        subtitle = "Tailors transducer punch to your listening device profile",
        icon = Icons.Filled.HeadsetMic,
        accentColor = ViperEmerald,
        enabled = cfg.dynamicSystemEnabled,
        switchTag = "switch_dynamic_system",
        onToggle = vm::setDynamicSystemEnabled
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DynamicSystemDevice.entries.forEach { dev ->
                ModeChip(dev.label, cfg.dynamicSystemDevice == dev, ViperEmerald) { vm.setDynamicSystemDevice(dev) }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        IntensityModeRow(cfg.dynamicSystemIntensity, ViperEmerald, "Dynamic System Intensity", "dynsys_intensity", vm::setDynamicSystemIntensity)
        Spacer(modifier = Modifier.height(4.dp))
        LabeledStudioSlider("Dynamic Bass", "${cfg.dynamicBassPct}%", cfg.dynamicBassPct.toFloat(), 0f..100f, ViperEmerald, "slider_dynamic_bass") {
            vm.setDynamicBassPct(it.roundToInt())
        }
    }

    // 5. Tube Simulator (6N1J) & AnalogX Class-A
    StudioModuleCard(
        title = "Tube 6N1J & AnalogX",
        subtitle = "Vacuum tube even harmonics + pure Class-A amp warmth",
        icon = Icons.Filled.Whatshot,
        accentColor = ViperAmber,
        enabled = cfg.tube6n1jEnabled || cfg.analogXEnabled,
        switchTag = "switch_analog_tube",
        badge = "PCM DSP",
        onToggle = { en -> vm.setTube6n1jEnabled(en); vm.setAnalogXEnabled(en) }
    ) {
        SettingToggleRow("Tube Simulator (6N1J)", "Warm 2nd-order vacuum tube harmonic stage", cfg.tube6n1jEnabled, "switch_tube_6n1j", ViperAmber, vm::setTube6n1jEnabled)
        if (cfg.tube6n1jEnabled) {
            Spacer(modifier = Modifier.height(4.dp))
            IntensityModeRow(cfg.tube6n1jIntensity, ViperAmber, "Tube 6N1J Warmth", "tube_intensity", vm::setTube6n1jIntensity)
        }
        Spacer(modifier = Modifier.height(10.dp))
        SettingToggleRow("AnalogX Class-A Amp", "Rich warm Class-A analog saturation", cfg.analogXEnabled, "switch_analogx", ViperAmber, vm::setAnalogXEnabled)
        if (cfg.analogXEnabled) {
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AnalogXLevel.entries.forEach { lvl ->
                    ModeChip(lvl.label, cfg.analogXLevel == lvl, ViperAmber) { vm.setAnalogXLevel(lvl) }
                }
            }
        }
    }

    // 6. Classic Pro Audio Enhancers (X-Bass, X-Wide, BBE, BBE ViVA, Crystalizer, AM3D, Bongiovi DPS)
    StudioModuleCard(
        title = "Classic Sound Enhancers",
        subtitle = "X-Bass, X-Wide, BBE, BBE ViVA, Crystalizer, AM3D & Bongiovi DPS",
        icon = Icons.Filled.Tune,
        accentColor = ViperCyan,
        enabled = ce.xBassEnabled || ce.xWideEnabled || ce.bbeEnabled || ce.bbeVivaEnabled || ce.crystalizerEnabled || ce.am3dEnabled || ce.bongioviDpsEnabled,
        switchTag = "switch_classic_enhancers",
        badge = "UNLOCKED",
        onToggle = { en ->
            vm.updateClassicEnhancers {
                it.copy(
                    xBassEnabled = en,
                    xWideEnabled = en,
                    bbeEnabled = en,
                    bbeVivaEnabled = en,
                    crystalizerEnabled = en,
                    am3dEnabled = en,
                    bongioviDpsEnabled = en
                )
            }
        }
    ) {
        EnhancerToggleSlider("X-Bass", ce.xBassEnabled, ce.xBassLevel, ce.xBassIntensity, ViperAmber, "xbass", { e -> vm.updateClassicEnhancers { it.copy(xBassEnabled = e) } }, { v -> vm.updateClassicEnhancers { it.copy(xBassLevel = v) } }) { i -> vm.updateClassicEnhancers { it.copy(xBassIntensity = i) } }
        EnhancerToggleSlider("X-Wide", ce.xWideEnabled, ce.xWideLevel, ce.xWideIntensity, ViperCyan, "xwide", { e -> vm.updateClassicEnhancers { it.copy(xWideEnabled = e) } }, { v -> vm.updateClassicEnhancers { it.copy(xWideLevel = v) } }) { i -> vm.updateClassicEnhancers { it.copy(xWideIntensity = i) } }
        EnhancerToggleSlider("BBE Exciter", ce.bbeEnabled, ce.bbeLevel, ce.bbeIntensity, ViperEmerald, "bbe", { e -> vm.updateClassicEnhancers { it.copy(bbeEnabled = e) } }, { v -> vm.updateClassicEnhancers { it.copy(bbeLevel = v) } }) { i -> vm.updateClassicEnhancers { it.copy(bbeIntensity = i) } }
        EnhancerToggleSlider("BBE ViVA Spatializer", ce.bbeVivaEnabled, ce.bbeVivaLevel, ce.bbeVivaIntensity, ViperCyan, "bbe_viva", { e -> vm.updateClassicEnhancers { it.copy(bbeVivaEnabled = e) } }, { v -> vm.updateClassicEnhancers { it.copy(bbeVivaLevel = v) } }) { i -> vm.updateClassicEnhancers { it.copy(bbeVivaIntensity = i) } }
        EnhancerToggleSlider("Crystalizer", ce.crystalizerEnabled, ce.crystalizerLevel, ce.crystalizerIntensity, ViperEmerald, "crystalizer", { e -> vm.updateClassicEnhancers { it.copy(crystalizerEnabled = e) } }, { v -> vm.updateClassicEnhancers { it.copy(crystalizerLevel = v) } }) { i -> vm.updateClassicEnhancers { it.copy(crystalizerIntensity = i) } }
        EnhancerToggleSlider("AM3D Audio Enhancer", ce.am3dEnabled, ce.am3dLevel, ce.am3dIntensity, ViperAmber, "am3d", { e -> vm.updateClassicEnhancers { it.copy(am3dEnabled = e) } }, { v -> vm.updateClassicEnhancers { it.copy(am3dLevel = v) } }) { i -> vm.updateClassicEnhancers { it.copy(am3dIntensity = i) } }
        EnhancerToggleSlider("Bongiovi DPS", ce.bongioviDpsEnabled, ce.bongioviLevel, ce.bongioviIntensity, ViperEmerald, "bongiovi", { e -> vm.updateClassicEnhancers { it.copy(bongioviDpsEnabled = e) } }, { v -> vm.updateClassicEnhancers { it.copy(bongioviLevel = v) } }) { i -> vm.updateClassicEnhancers { it.copy(bongioviIntensity = i) } }
    }
}

@Composable
private fun EnhancerToggleSlider(
    label: String,
    enabled: Boolean,
    level: Int,
    intensity: EffectIntensity,
    accent: androidx.compose.ui.graphics.Color,
    tagPrefix: String,
    onToggle: (Boolean) -> Unit,
    onLevel: (Int) -> Unit,
    onIntensity: (EffectIntensity) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.titleSmall, color = if (enabled) ViperInkPrimary else ViperInkSecondary)
            Switch(checked = enabled, onCheckedChange = onToggle, colors = studioSwitchColors(accent))
        }
        if (enabled) {
            IntensityModeRow(intensity, accent, "$label Mode", "${tagPrefix}_intensity", onIntensity)
            LabeledStudioSlider("$label Intensity", "$level%", level.toFloat(), 0f..100f, accent, "slider_$label") {
                onLevel(it.roundToInt())
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpatialAndModulationSection(uiState: ViperUiState, vm: ViperViewModel) {
    val cfg = uiState.activeConfig
    val diag = uiState.diagnostics
    val isPcmLive = uiState.playbackState.isPlaying || diag.localPcmActive

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("spatial_routing_banner"),
        shape = RoundedCornerShape(14.dp),
        color = if (isPcmLive) ViperEmerald.copy(alpha = 0.12f) else ViperCyan.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, if (isPcmLive) ViperEmerald.copy(alpha = 0.45f) else ViperCyan.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (isPcmLive) {
                    "32-bit Float PCM Bus Active — Full Haas, VHE+, 3-Band Imager, Reverb & Modulation FX live."
                } else {
                    "External App Mode — Field Surround uses DynamicsProcessing L/R Pseudo-Stereo${if (diag.virtualizerStrengthSupported) " + HAL Virtualizer" else ""}. Modulation FX, Haas delay & full Wet/Dry Reverb run on the in-app 32-bit PCM player/synth."
                },
                style = MaterialTheme.typography.bodySmall,
                color = ViperInkPrimary
            )
            if (!isPcmLive) {
                Button(
                    onClick = vm::toggleAuditionSynth,
                    colors = ButtonDefaults.buttonColors(containerColor = ViperCyan, contentColor = ViperOnEmerald),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("spatial_preview_synth_button")
                ) {
                    Text("Preview Full Spatial & FX on Synth", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }

    // 1. Field Surround & Headphone Surround+ (VHE)
    StudioModuleCard(
        title = "Field Surround & VHE+",
        subtitle = "Stereo soundstage width, mid image & independent early-reflection surround",
        icon = Icons.Filled.SpatialAudio,
        accentColor = ViperCyan,
        enabled = cfg.virtualizerEnabled || cfg.vheEnabled,
        switchTag = "switch_field_surround",
        onToggle = { en -> vm.setVirtualizerEnabled(en); if (!en) vm.setVheEnabled(false) }
    ) {
        IntensityModeRow(cfg.surroundIntensity, ViperCyan, "Surround & VHE Intensity", "surround_intensity", vm::setSurroundIntensity)
        Spacer(modifier = Modifier.height(4.dp))
        LabeledStudioSlider("Field Surround Strength", "${cfg.stereoWidth}%", cfg.stereoWidth.toFloat(), 0f..100f, ViperCyan, "slider_stereo_width") {
            vm.setStereoWidth(it.roundToInt())
        }
        LabeledStudioSlider("Mid Image Strength", "${cfg.midImageStrength}%", cfg.midImageStrength.toFloat(), 0f..100f, ViperCyan, "slider_mid_image") {
            vm.setMidImageStrength(it.roundToInt())
        }
        Spacer(modifier = Modifier.height(6.dp))
        SettingToggleRow("Headphone Surround+ (VHE)", "Virtual HRTF acoustic stage", cfg.vheEnabled, "switch_vhe", ViperCyan, vm::setVheEnabled)
        if (cfg.vheEnabled) {
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VheQuality.entries.forEach { q ->
                    ModeChip(q.label, cfg.vheQuality == q, ViperCyan) { vm.setVheQuality(q) }
                }
            }
        }
    }

    // 2A. Differential Surround (Haas ms Delay)
    StudioModuleCard(
        title = "Differential Surround (Haas)",
        subtitle = "Millisecond L/R Haas delay for ultra-wide 3D stereo imaging",
        icon = Icons.Filled.SurroundSound,
        accentColor = ViperEmerald,
        enabled = cfg.differentialSurroundEnabled,
        switchTag = "switch_haas",
        badge = "PCM DSP",
        onToggle = vm::setDifferentialSurroundEnabled
    ) {
        IntensityModeRow(cfg.differentialIntensity, ViperEmerald, "Haas Intensity", "haas_intensity", vm::setDifferentialIntensity)
        LabeledStudioSlider("Channel Delay", "${cfg.differentialDelayMs} ms", cfg.differentialDelayMs.toFloat(), 1f..20f, ViperEmerald, "slider_haas_ms") {
            vm.setDifferentialDelayMs(it.roundToInt())
        }
    }

    // 2B. Independent 3-Band Stereo Imager
    StudioModuleCard(
        title = "3-Band Stereo Imager",
        subtitle = "Independent width sculpting for Low, Mid & High bands (coexists with Field Surround)",
        icon = Icons.Filled.GraphicEq,
        accentColor = ViperCyan,
        enabled = cfg.stereoImagerEnabled,
        switchTag = "switch_imager",
        badge = "3-BAND",
        onToggle = vm::setStereoImagerEnabled
    ) {
        IntensityModeRow(cfg.imagerIntensity, ViperCyan, "Imager Intensity", "imager_intensity", vm::setImagerIntensity)
        LabeledStudioSlider("Low Band Width", "${cfg.imagerLowWidth}%", cfg.imagerLowWidth.toFloat(), 0f..100f, ViperAmber, "slider_imager_low") {
            vm.setImagerBands(it.roundToInt(), cfg.imagerMidWidth, cfg.imagerHighWidth)
        }
        LabeledStudioSlider("Mid Band Width", "${cfg.imagerMidWidth}%", cfg.imagerMidWidth.toFloat(), 0f..100f, ViperEmerald, "slider_imager_mid") {
            vm.setImagerBands(cfg.imagerLowWidth, it.roundToInt(), cfg.imagerHighWidth)
        }
        LabeledStudioSlider("High Band Width", "${cfg.imagerHighWidth}%", cfg.imagerHighWidth.toFloat(), 0f..100f, ViperCyan, "slider_imager_high") {
            vm.setImagerBands(cfg.imagerLowWidth, cfg.imagerMidWidth, it.roundToInt())
        }
    }

    // 3. Full Reverberation (Room Size, Sound Field, Damping, Wet, Dry)
    StudioModuleCard(
        title = "Reverberation",
        subtitle = "Acoustic room simulation with Room Size, Damping, Wet & Dry",
        icon = Icons.Filled.BlurOn,
        accentColor = ViperCyan,
        enabled = cfg.reverbEnabled,
        switchTag = "switch_reverb",
        onToggle = vm::setReverbEnabled
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ReverbSpace.entries.forEach { space ->
                ModeChip(space.label, cfg.reverbSpace == space, ViperCyan) { vm.setReverbSpace(space) }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        IntensityModeRow(cfg.reverbIntensity, ViperCyan, "Reverb Intensity", "reverb_intensity", vm::setReverbIntensity)
        Spacer(modifier = Modifier.height(4.dp))
        LabeledStudioSlider("Room Size", "${cfg.reverbRoomSize}%", cfg.reverbRoomSize.toFloat(), 0f..100f, ViperCyan, "slider_rev_room") { vm.setReverbRoomSize(it.roundToInt()) }
        LabeledStudioSlider("Sound Field", "${cfg.reverbSoundField}%", cfg.reverbSoundField.toFloat(), 0f..100f, ViperCyan, "slider_rev_field") { vm.setReverbSoundField(it.roundToInt()) }
        LabeledStudioSlider("Damping Factor", "${cfg.reverbDamping}%", cfg.reverbDamping.toFloat(), 0f..100f, ViperCyan, "slider_rev_damp") { vm.setReverbDamping(it.roundToInt()) }
        LabeledStudioSlider("Wet Signal", "${cfg.reverbWetSignal}%", cfg.reverbWetSignal.toFloat(), 0f..100f, ViperEmerald, "slider_rev_wet") { vm.setReverbWetSignal(it.roundToInt()) }
        LabeledStudioSlider("Dry Signal", "${cfg.reverbDrySignal}%", cfg.reverbDrySignal.toFloat(), 0f..100f, ViperAmber, "slider_rev_dry") { vm.setReverbDrySignal(it.roundToInt()) }
    }

    // 4. Special Modulation Effects (Flange, Invert Flange, Slow Chorus, Phase Shift, Invert Phase, Robot 1 & 2)
    StudioModuleCard(
        title = "Special Modulation FX",
        subtitle = "Flange, Invert Flange, Slow Chorus, Phase Shift & Robot 1/2",
        icon = Icons.Filled.Waves,
        accentColor = ViperAmber,
        enabled = cfg.modulationEffect != ModulationEffect.OFF,
        switchTag = "switch_modulation_fx",
        badge = "PCM DSP",
        onToggle = { en -> vm.setModulationEffect(if (en) ModulationEffect.FLANGE else ModulationEffect.OFF) }
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ModulationEffect.entries.filter { it != ModulationEffect.OFF }.forEach { fx ->
                ModeChip(fx.label, cfg.modulationEffect == fx, ViperAmber) { vm.setModulationEffect(fx) }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        IntensityModeRow(cfg.modulationIntensity, ViperAmber, "Modulation Intensity", "modulation_intensity", vm::setModulationIntensity)
        Spacer(modifier = Modifier.height(4.dp))
        Text(cfg.modulationEffect.description, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
        Spacer(modifier = Modifier.height(6.dp))
        LabeledStudioSlider("Modulation Depth", "${cfg.modulationDepth}%", cfg.modulationDepth.toFloat(), 0f..100f, ViperAmber, "slider_mod_depth") { vm.setModulationDepth(it.roundToInt()) }
        LabeledStudioSlider("LFO Sweep Rate", "${cfg.modulationRate}%", cfg.modulationRate.toFloat(), 0f..100f, ViperCyan, "slider_mod_rate") { vm.setModulationRate(it.roundToInt()) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DynamicsAndGateSection(uiState: ViperUiState, vm: ViperViewModel) {
    val cfg = uiState.activeConfig
    val fet = cfg.fetCompressor

    // 1. Playback Gain Control (AGC) & LUFS Target
    StudioModuleCard(
        title = "Playback Gain Control (AGC) & LUFS",
        subtitle = "Steady loudness across tracks with LUFS normalization",
        icon = Icons.Filled.VolumeUp,
        accentColor = ViperEmerald,
        enabled = cfg.agcEnabled,
        switchTag = "switch_agc",
        onToggle = vm::setAgcEnabled
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AgcStrength.entries.forEach { s ->
                ModeChip(s.label, cfg.agcStrength == s, ViperEmerald) { vm.setAgcStrength(s) }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        LabeledStudioSlider("Max Gain", "${cfg.agcMaxGainX}x", cfg.agcMaxGainX.toFloat(), 1f..16f, ViperEmerald, "slider_agc_gain") { vm.setAgcMaxGainX(it.roundToInt()) }
        LabeledStudioSlider("Max Output Ceiling", String.format(Locale.US, "%.1f dB", cfg.agcMaxOutputDb), cfg.agcMaxOutputDb, -12f..0f, ViperAmber, "slider_agc_out") { vm.setAgcMaxOutputDb(it) }
        LabeledStudioSlider("Target Loudness", String.format(Locale.US, "%.1f LUFS", cfg.targetLufs), cfg.targetLufs, -18f..-9f, ViperCyan, "slider_target_lufs") { vm.setTargetLufs(it) }
    }

    // 2. 5-Band Hardware Multiband Compressor (MBC)
    StudioModuleCard(
        title = "5-Band Multiband Compressor",
        subtitle = "Hardware DynamicsProcessing MBC across Sub, Low, Mid, Hi-Mid & Air",
        icon = Icons.Filled.Compress,
        accentColor = ViperAmber,
        enabled = cfg.mbcEnabled,
        switchTag = "switch_mbc",
        badge = "5-BAND",
        onToggle = vm::setMbcEnabled
    ) {
        IntensityModeRow(cfg.mbcIntensity, ViperAmber, "MBC Intensity", "mbc_intensity", vm::setMbcIntensity)
        Spacer(modifier = Modifier.height(6.dp))
        cfg.mbcBands.forEachIndexed { idx, band ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ViperSlot)
                    .padding(10.dp)
            ) {
                Text("${band.label} (≤${band.cutoffHz.roundToInt()}Hz)", style = MaterialTheme.typography.labelMedium, color = ViperAmber)
                LabeledStudioSlider("Threshold", "${band.thresholdDb.roundToInt()} dB", band.thresholdDb, -36f..0f, ViperAmber, "slider_mbc_th_$idx") { v ->
                    vm.updateMbcBand(idx) { it.copy(thresholdDb = v) }
                }
                LabeledStudioSlider("Post Gain", String.format(Locale.US, "%+.1f dB", band.postGainDb), band.postGainDb, -6f..6f, ViperEmerald, "slider_mbc_gn_$idx") { v ->
                    vm.updateMbcBand(idx) { it.copy(postGainDb = v) }
                }
            }
        }
    }

    // 3. FET Compressor
    StudioModuleCard(
        title = "FET Compressor",
        subtitle = "Analog field-effect transistor dynamic range & peak control",
        icon = Icons.Filled.Compress,
        accentColor = ViperCyan,
        enabled = fet.enabled,
        switchTag = "switch_fet",
        onToggle = { en -> vm.updateFetCompressor { it.copy(enabled = en) } }
    ) {
        IntensityModeRow(cfg.fetIntensity, ViperCyan, "FET Intensity", "fet_intensity", vm::setFetIntensity)
        Spacer(modifier = Modifier.height(4.dp))
        LabeledStudioSlider("Threshold", "${fet.thresholdDb.roundToInt()} dB", fet.thresholdDb, -36f..0f, ViperCyan, "slider_fet_th") { v -> vm.updateFetCompressor { it.copy(thresholdDb = v) } }
        LabeledStudioSlider("Ratio", String.format(Locale.US, "%.1f : 1", fet.ratio), fet.ratio, 1.5f..12f, ViperCyan, "slider_fet_rt") { v -> vm.updateFetCompressor { it.copy(ratio = v) } }
        LabeledStudioSlider("Attack", "${fet.attackMs.roundToInt()} ms", fet.attackMs, 1f..50f, ViperEmerald, "slider_fet_at") { v -> vm.updateFetCompressor { it.copy(attackMs = v) } }
        LabeledStudioSlider("Release", "${fet.releaseMs.roundToInt()} ms", fet.releaseMs, 20f..300f, ViperEmerald, "slider_fet_rl") { v -> vm.updateFetCompressor { it.copy(releaseMs = v) } }
        LabeledStudioSlider("Makeup Gain", String.format(Locale.US, "+%.1f dB", fet.makeupGainDb), fet.makeupGainDb, 0f..10f, ViperAmber, "slider_fet_mk") { v -> vm.updateFetCompressor { it.copy(makeupGainDb = v) } }
    }

    // 4. Auditory System Protection (Cure Tech+) & Speaker Optimization
    StudioModuleCard(
        title = "Cure Tech+ & Speaker Optimization",
        subtitle = "Crossfeed ear-fatigue protection + iQOO 13 speaker clarity filter",
        icon = Icons.Filled.Hearing,
        accentColor = ViperEmerald,
        enabled = cfg.cureTechEnabled || cfg.speakerOptimizationEnabled,
        switchTag = "switch_protection",
        onToggle = { en -> vm.setCureTechEnabled(en); vm.setSpeakerOptimization(en) }
    ) {
        SettingToggleRow("Auditory System Protection (Cure Tech+)", "Binaural crossfeed + HF fatigue protection for headphones", cfg.cureTechEnabled, "switch_cure_tech", ViperEmerald, vm::setCureTechEnabled)
        if (cfg.cureTechEnabled) {
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CureTechLevel.entries.forEach { lvl ->
                    ModeChip(lvl.label, cfg.cureTechLevel == lvl, ViperEmerald) { vm.setCureTechLevel(lvl) }
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        SettingToggleRow("Speaker Optimization", "Dedicated anti-resonance clarity boost on phone stereo speakers", cfg.speakerOptimizationEnabled, "switch_speaker_opt", ViperAmber, vm::setSpeakerOptimization)
        if (cfg.speakerOptimizationEnabled) {
            Spacer(modifier = Modifier.height(4.dp))
            IntensityModeRow(cfg.speakerOptIntensity, ViperAmber, "Speaker Opt Intensity", "speaker_opt_intensity", vm::setSpeakerOptIntensity)
        }
    }

    // 5. Master Gate / Output Limiter & L/R Channel Panning
    StudioModuleCard(
        title = "Master Gate, Pan & Output Limiter",
        subtitle = "Output volume gain, Left/Right panning & brickwall limiter",
        icon = Icons.Filled.SpeakerPhone,
        accentColor = ViperAmber,
        enabled = cfg.loudnessEnabled || cfg.limiterEnabled || cfg.channelPan != 0f,
        switchTag = "switch_master_gate",
        onToggle = { en ->
            vm.setLoudnessEnabled(en)
            vm.setLimiterEnabled(en)
            if (!en) vm.setChannelPan(0f)
        }
    ) {
        IntensityModeRow(cfg.masterGateIntensity, ViperAmber, "Master Gate Punch", "master_gate_intensity", vm::setMasterGateIntensity)
        Spacer(modifier = Modifier.height(4.dp))
        LabeledStudioSlider("Output Volume Gain", String.format(Locale.US, "%+.1f dB", cfg.outputGainDb), cfg.outputGainDb, -12f..10f, ViperEmerald, "slider_output_gain") {
            if (!cfg.loudnessEnabled) vm.setLoudnessEnabled(true)
            vm.setOutputGainDb(it)
        }
        val panLabel = when {
            cfg.channelPan < -0.04f -> "L ${(kotlin.math.abs(cfg.channelPan) * 100).roundToInt()}%"
            cfg.channelPan > 0.04f -> "R ${(cfg.channelPan * 100).roundToInt()}%"
            else -> "Center"
        }
        LabeledStudioSlider("L / R Channel Pan", panLabel, cfg.channelPan, -1f..1f, ViperCyan, "slider_channel_pan") { vm.setChannelPan(it) }
        LabeledStudioSlider("Peak Limiter Threshold", String.format(Locale.US, "%.1f dB", cfg.limiterThresholdDb), cfg.limiterThresholdDb, -12f..0f, ViperAmber, "slider_limiter_threshold") {
            if (!cfg.limiterEnabled) vm.setLimiterEnabled(true)
            vm.setLimiterThresholdDb(it)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NonRootRoutingSection(uiState: ViperUiState, vm: ViperViewModel) {
    val cfg = uiState.activeConfig
    val diag = uiState.diagnostics
    var newAppLabel by remember { mutableStateOf("") }
    var newAppPkg by remember { mutableStateOf("") }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) vm.toggleForegroundService()
    }

    // Hi-Res Audio Bitrate & Zero-Glitch Engine Card
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = ViperRack,
        border = BorderStroke(1.dp, ViperCyan.copy(alpha = 0.4f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Filled.HighQuality, contentDescription = null, tint = ViperCyan)
                Column {
                    Text("Hi-Res 32-Bit Audio & Zero-Glitch Engine", style = MaterialTheme.typography.titleMedium, color = ViperInkPrimary)
                    Text(
                        "${cfg.audioQuality.label} • ${cfg.audioQuality.bitrateLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = ViperCyan
                    )
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HiResAudioQuality.entries.forEach { quality ->
                    ModeChip(
                        label = "${quality.shortLabel} (${quality.bitrateLabel})",
                        selected = cfg.audioQuality == quality,
                        accentColor = ViperCyan,
                        testTag = "routing_hires_${quality.name.lowercase()}",
                        onClick = { vm.setAudioQuality(quality) }
                    )
                }
            }

            SettingToggleRow(
                title = "Auto Headroom Clarity Protection",
                description = "Prevents digital clipping and distortion when heavy EQ or Bass boosts are active.",
                checked = cfg.autoHeadroomProtection,
                testTag = "switch_auto_headroom",
                accentColor = ViperEmerald,
                onCheckedChange = vm::setAutoHeadroomProtection
            )
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = ViperRack,
        border = BorderStroke(1.dp, ViperHairline)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Filled.HighQuality, contentDescription = null, tint = ViperEmerald)
                Column {
                    Text("Non-Root AudioFX Engine", style = MaterialTheme.typography.titleMedium, color = ViperInkPrimary)
                    Text("Fixed 31-band zero-rebuild HAL pipeline without root", style = MaterialTheme.typography.bodySmall, color = ViperInkMuted)
                }
            }

            SettingToggleRow("Global Output Mix (Session #0)", "Process Spotify, YouTube Music & games globally without root.", cfg.globalMixMode, "switch_global_mix", ViperEmerald, vm::setGlobalMixMode)
            SettingToggleRow("Auto-Switch Per-Device Profiles", "Automatically recall Headset, Bluetooth, Speaker, or USB DAC config.", cfg.autoSwitchRoute, "switch_auto_route", ViperEmerald, vm::setAutoSwitchRoute)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ViperPanel)
                    .border(1.dp, ViperHairline, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.NotificationsActive, contentDescription = null, tint = if (diag.foregroundServiceRunning) ViperEmerald else ViperInkSecondary)
                    Column {
                        Text("Persistent Background DSP", style = MaterialTheme.typography.titleSmall, color = ViperInkPrimary)
                        Text(if (diag.foregroundServiceRunning) "Foreground service active" else "Keeps DSP & session hook alive across apps", style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
                    }
                }
                Switch(
                    checked = diag.foregroundServiceRunning,
                    onCheckedChange = { want ->
                        if (want && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            vm.toggleForegroundService()
                        }
                    },
                    modifier = Modifier.testTag("switch_foreground_service"),
                    colors = studioSwitchColors(ViperEmerald)
                )
            }
        }
    }

    // Per-App Processing Rules Card
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = ViperRack,
        border = BorderStroke(1.dp, ViperHairline)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Per-App Auto Profiles", style = MaterialTheme.typography.titleMedium, color = ViperInkPrimary)
            Text("Automatically switches sound profile when an external media app starts an audio session.", style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)

            uiState.perAppRules.forEach { rule ->
                val presetName = uiState.allPresets.firstOrNull { it.id == rule.presetId }?.name ?: rule.presetId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ViperSlot)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(rule.appLabel, style = MaterialTheme.typography.titleSmall, color = ViperInkPrimary)
                        Text("${rule.packageName} → $presetName", style = MaterialTheme.typography.labelSmall, color = ViperEmerald)
                    }
                    IconButton(onClick = { vm.deletePerAppRule(rule.id) }) {
                        Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete per-app rule", tint = ViperCoral)
                    }
                }
            }

            OutlinedTextField(
                value = newAppLabel,
                onValueChange = { newAppLabel = it },
                label = { Text("App Name (e.g. Apple Music)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = ViperEmerald, unfocusedBorderColor = ViperHairline, focusedTextColor = ViperInkPrimary, unfocusedTextColor = ViperInkPrimary)
            )
            OutlinedTextField(
                value = newAppPkg,
                onValueChange = { newAppPkg = it },
                label = { Text("Package Name (e.g. com.apple.android.music)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = ViperEmerald, unfocusedBorderColor = ViperHairline, focusedTextColor = ViperInkPrimary, unfocusedTextColor = ViperInkPrimary)
            )
            Button(
                onClick = {
                    vm.addOrUpdatePerAppRule(newAppLabel, newAppPkg, uiState.activeConfig.activePresetId)
                    newAppLabel = ""
                    newAppPkg = ""
                },
                enabled = newAppPkg.trim().isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = ViperEmerald, contentColor = ViperOnEmerald),
                modifier = Modifier.fillMaxWidth().testTag("add_per_app_rule_button")
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Text("Bind Current Profile (${uiState.activePresetName})")
            }
        }
    }
}
