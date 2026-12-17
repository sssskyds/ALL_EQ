package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.DynamicEqBandParams
import com.example.model.EffectIntensity
import com.example.model.EqMode
import com.example.model.HiResAudioQuality
import com.example.model.OutputRoute
import com.example.model.SoundPreset
import com.example.ui.ViperUiState
import com.example.ui.components.IntensityModeRow
import com.example.ui.components.InteractiveEqCurveCanvas
import com.example.ui.components.LabeledStudioSlider
import com.example.ui.components.ModeChip
import com.example.ui.components.PrecisionVerticalFader
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.ViperAmber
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

@Composable
fun EqualizerScreen(
    uiState: ViperUiState,
    onSelectRoute: (OutputRoute) -> Unit,
    onSelectEqMode: (EqMode) -> Unit,
    onUpdateBand: (Int, Float) -> Unit,
    onUpdateDynamicEqBand: (Int, DynamicEqBandParams) -> Unit,
    onApplyPreset: (SoundPreset) -> Unit,
    onSelectPresetIntensity: (EffectIntensity) -> Unit,
    onApplyGlobalIntensity: (EffectIntensity) -> Unit,
    onFlatten: () -> Unit,
    onOpenSavePreset: () -> Unit,
    onToggleAudition: () -> Unit,
    onPickLocalAudio: (Uri) -> Unit,
    onStopLocalAudio: () -> Unit,
    onSelectAudioQuality: (HiResAudioQuality) -> Unit,
    onToggleAutoHeadroom: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val cfg = uiState.activeConfig
    val scrollState = rememberScrollState()
    var selectedDynBand by remember { mutableIntStateOf(0) }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onPickLocalAudio(uri)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Output Route Switcher (Headset / Bluetooth / Speaker / USB DAC)
        OutputRouteStrip(
            selectedRoute = uiState.selectedRoute,
            detectedRoute = uiState.diagnostics.activeRoute,
            onSelectRoute = onSelectRoute
        )

        // OEM Control Alert Banner when system sound effects hold priority over DynamicsProcessing
        AnimatedVisibility(visible = !uiState.diagnostics.hasControl && cfg.masterEnabled) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("oem_control_alert_banner"),
                shape = RoundedCornerShape(14.dp),
                color = ViperAmber.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, ViperAmber.copy(alpha = 0.65f))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = "OEM audio effect priority conflict",
                        tint = ViperAmber,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "OEM Sound Effect Holds HAL Priority",
                            style = MaterialTheme.typography.titleSmall,
                            color = ViperAmber
                        )
                        Text(
                            text = "Switch iQOO DeepX / Monster Sound / Dolby to Off (Original) in System Sound settings for external players, or play local files / Audition Synth for direct 32-bit Float DSP.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ViperInkPrimary
                        )
                    }
                }
            }
        }

        // 2. Multi-Band EQ Mode Strip (10B FIR / 15B / 20B / 25B / 31B ISO / DynEQ)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 4.dp)
        ) {
            items(EqMode.entries) { mode ->
                ModeChip(
                    label = mode.shortLabel,
                    selected = cfg.eqMode == mode,
                    accentColor = if (mode.isDynamic) ViperAmber else ViperEmerald,
                    testTag = "eq_mode_${mode.name.lowercase()}",
                    onClick = { onSelectEqMode(mode) }
                )
            }
        }

        // 3. Interactive Multi-Band Frequency Response Curve + 32-Band FFT Underlay
        InteractiveEqCurveCanvas(
            bandGains = cfg.bandGains,
            liveSpectrum32 = uiState.liveSpectrum32,
            masterEnabled = cfg.masterEnabled,
            isAudioActive = uiState.playbackState.isPlaying || uiState.haloTelemetry.systemVisualizerAttached,
            modeLabel = cfg.eqMode.label.uppercase(),
            onSculptBand = onUpdateBand
        )

        // 4. Quick 32+ Sound Profiles Carousel
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "SOUND PROFILES (${uiState.allPresets.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = ViperInkSecondary
                )
                Text(
                    text = uiState.activePresetName,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (cfg.masterEnabled) ViperEmerald else ViperInkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(end = 4.dp)
            ) {
                items(uiState.allPresets, key = { it.id }) { preset ->
                    QuickPresetChip(
                        preset = preset,
                        isSelected = preset.id == cfg.activePresetId,
                        onClick = { onApplyPreset(preset) }
                    )
                }
            }
        }

        // Master Preset & EQ Intensity (Slight / Moderate / Extreme) + 1-Tap Apply to All FX
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = ViperRack,
            border = BorderStroke(1.dp, ViperHairline)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IntensityModeRow(
                    selected = cfg.presetIntensity,
                    accentColor = ViperEmerald,
                    label = "Master Preset & EQ Intensity",
                    tagPrefix = "eq_preset_intensity",
                    onSelect = onSelectPresetIntensity
                )
                OutlinedButton(
                    onClick = { onApplyGlobalIntensity(cfg.presetIntensity) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("apply_global_intensity_button"),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ViperEmerald.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "Apply ${cfg.presetIntensity.label} Mode to All FX Modules",
                        style = MaterialTheme.typography.labelLarge,
                        color = ViperEmerald
                    )
                }
            }
        }

        // 5. Precision Vertical Hardware Fader Console (10..31 bands)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = ViperRack,
            border = BorderStroke(1.dp, ViperHairline)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = cfg.eqMode.label,
                            style = MaterialTheme.typography.titleMedium,
                            color = ViperInkPrimary
                        )
                        Text(
                            text = "Double-tap fader to zero • ±12.0 dB • Swipe horizontally for all ${cfg.eqMode.bandCount} bands",
                            style = MaterialTheme.typography.bodySmall,
                            color = ViperInkMuted
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalIconButton(
                            onClick = onFlatten,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("flatten_eq_button"),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = ViperPanel,
                                contentColor = ViperInkSecondary
                            )
                        ) {
                            Icon(Icons.Filled.RestartAlt, contentDescription = "Flatten equalizer")
                        }

                        FilledTonalIconButton(
                            onClick = onOpenSavePreset,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("save_preset_button"),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = ViperEmeraldContainer,
                                contentColor = ViperEmerald
                            )
                        ) {
                            Icon(Icons.Filled.BookmarkAdd, contentDescription = "Save custom preset")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    cfg.eqMode.labels.forEachIndexed { idx, label ->
                        PrecisionVerticalFader(
                            bandIndex = idx,
                            freqLabel = label,
                            gainDb = cfg.bandGains.getOrElse(idx) { 0f },
                            masterEnabled = cfg.masterEnabled,
                            onGainChange = { newDb -> onUpdateBand(idx, newDb) }
                        )
                    }
                }

                // Dynamic EQ Per-Band Threshold / Attack / Release Controls
                AnimatedVisibility(visible = cfg.eqMode.isDynamic) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(ViperSlot)
                            .border(1.dp, ViperAmber.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "DYNAMIC EQ — BAND DYNAMICS",
                            style = MaterialTheme.typography.labelMedium,
                            color = ViperAmber
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(cfg.eqMode.labels.indices.toList()) { idx ->
                                ModeChip(
                                    label = "${cfg.eqMode.labels[idx]}Hz",
                                    selected = selectedDynBand == idx,
                                    accentColor = ViperAmber,
                                    onClick = { selectedDynBand = idx }
                                )
                            }
                        }
                        val dyn = cfg.dynamicEqBands.getOrElse(selectedDynBand) { DynamicEqBandParams() }
                        LabeledStudioSlider(
                            label = "Band Threshold",
                            valueText = "${dyn.thresholdDb.roundToInt()} dB",
                            value = dyn.thresholdDb,
                            valueRange = -36f..0f,
                            accentColor = ViperAmber,
                            testTag = "slider_dyneq_threshold",
                            onValueChange = { onUpdateDynamicEqBand(selectedDynBand, dyn.copy(thresholdDb = it)) }
                        )
                        LabeledStudioSlider(
                            label = "Attack Time",
                            valueText = "${dyn.attackMs.roundToInt()} ms",
                            value = dyn.attackMs,
                            valueRange = 1f..100f,
                            accentColor = ViperEmerald,
                            testTag = "slider_dyneq_attack",
                            onValueChange = { onUpdateDynamicEqBand(selectedDynBand, dyn.copy(attackMs = it)) }
                        )
                        LabeledStudioSlider(
                            label = "Release Time",
                            valueText = "${dyn.releaseMs.roundToInt()} ms",
                            value = dyn.releaseMs,
                            valueRange = 10f..400f,
                            accentColor = ViperCyan,
                            testTag = "slider_dyneq_release",
                            onValueChange = { onUpdateDynamicEqBand(selectedDynBand, dyn.copy(releaseMs = it)) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TelemetryPill("DDC ${if (cfg.ddcEnabled) "ON" else "OFF"}", cfg.masterEnabled && cfg.ddcEnabled, ViperCyan)
                    TelemetryPill("IRS ${if (cfg.convolverEnabled) "ON" else "OFF"}", cfg.masterEnabled && cfg.convolverEnabled, ViperAmber)
                    TelemetryPill("BASS ${if (cfg.bassEnabled) "${cfg.bassStrength}%" else "OFF"}", cfg.masterEnabled && cfg.bassEnabled, ViperAmber)
                    TelemetryPill("32-BIT FLOAT", cfg.masterEnabled, ViperEmerald)
                }
            }
        }

        // 6. Hi-Res 32-Bit Float Audio Bus Bar (Audition Synth, Local FLAC/WAV/MP3 & Bitrate Selector)
        HybridAudioPlayerBar(
            uiState = uiState,
            onToggleAudition = {
                if (uiState.playbackState.isPlaying && uiState.playbackState.isLocalTrack) {
                    onStopLocalAudio()
                } else {
                    onToggleAudition()
                }
            },
            onLoadLocalFile = { audioPickerLauncher.launch(arrayOf("audio/*")) },
            onSelectAudioQuality = onSelectAudioQuality,
            onToggleAutoHeadroom = onToggleAutoHeadroom
        )

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun OutputRouteStrip(
    selectedRoute: OutputRoute,
    detectedRoute: OutputRoute,
    onSelectRoute: (OutputRoute) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(ViperRack)
            .border(1.dp, ViperHairline, RoundedCornerShape(14.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        OutputRoute.entries.forEach { route ->
            val selected = route == selectedRoute
            val isLiveDevice = route == detectedRoute
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) ViperPanel else ViperRack)
                    .border(
                        width = if (selected) 1.dp else 0.dp,
                        color = if (selected) ViperEmerald.copy(alpha = 0.5f) else ViperRack,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .clickable { onSelectRoute(route) }
                    .minimumInteractiveComponentSize()
                    .padding(vertical = 8.dp, horizontal = 4.dp)
                    .testTag("route_${route.name.lowercase()}"),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = routeIcon(route),
                            contentDescription = route.label,
                            tint = if (selected) ViperEmerald else ViperInkSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        if (isLiveDevice) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(ViperEmerald)
                            )
                        }
                    }
                    Text(
                        text = route.shortLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) ViperInkPrimary else ViperInkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun routeIcon(route: OutputRoute): ImageVector = when (route) {
    OutputRoute.HEADSET -> Icons.Filled.Headphones
    OutputRoute.BLUETOOTH -> Icons.Filled.BluetoothAudio
    OutputRoute.SPEAKER -> Icons.Filled.Speaker
    OutputRoute.USB_DAC -> Icons.Filled.Usb
}

@Composable
private fun QuickPresetChip(
    preset: SoundPreset,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("quick_preset_${preset.id}"),
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) ViperEmeraldContainer else ViperPanel,
        border = BorderStroke(1.dp, if (isSelected) ViperEmerald else ViperHairline)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (isSelected) {
                Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(ViperEmerald))
            }
            Text(
                text = preset.name,
                style = MaterialTheme.typography.titleSmall,
                color = if (isSelected) ViperEmerald else ViperInkPrimary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun HybridAudioPlayerBar(
    uiState: ViperUiState,
    onToggleAudition: () -> Unit,
    onLoadLocalFile: () -> Unit,
    onSelectAudioQuality: (HiResAudioQuality) -> Unit,
    onToggleAutoHeadroom: (Boolean) -> Unit
) {
    val pb = uiState.playbackState
    val cfg = uiState.activeConfig
    val bitrateText = if (pb.isPlaying) {
        pb.bitrateDisplay
    } else {
        "${cfg.audioQuality.label} • ${cfg.audioQuality.bitrateLabel}"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.horizontalGradient(
                    if (pb.isPlaying) listOf(ViperEmeraldContainer, ViperRack) else listOf(ViperPanel, ViperRack)
                )
            )
            .border(
                width = 1.dp,
                color = if (pb.isPlaying) ViperEmerald.copy(alpha = 0.6f) else ViperHairline,
                shape = RoundedCornerShape(16.dp)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (pb.isPlaying) ViperEmerald else ViperSlot)
                    .border(1.dp, if (pb.isPlaying) ViperEmerald else ViperHairline, CircleShape)
                    .clickable(onClick = onToggleAudition)
                    .testTag("audition_toggle_card"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (pb.isPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                    contentDescription = if (pb.isPlaying) "Stop playback" else "Play audition synth",
                    tint = if (pb.isPlaying) ViperOnEmerald else ViperEmerald,
                    modifier = Modifier.size(26.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.GraphicEq,
                        contentDescription = null,
                        tint = if (pb.isPlaying) ViperEmerald else ViperAmber,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = if (pb.isPlaying) pb.trackTitle else "Hi-Res 32-Bit Audio Bus",
                        style = MaterialTheme.typography.titleSmall,
                        color = ViperInkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = bitrateText,
                    style = MaterialTheme.typography.labelSmall,
                    color = ViperCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${uiState.diagnostics.activeEngineType} • ${uiState.diagnostics.sessionLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = ViperInkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            FilledTonalIconButton(
                onClick = onLoadLocalFile,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("load_local_audio_button"),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = ViperSlot,
                    contentColor = ViperAmber
                )
            ) {
                Icon(
                    imageVector = Icons.Filled.AudioFile,
                    contentDescription = "Open local audio file for 32-bit Hi-Res PCM DSP"
                )
            }
        }

        // Hi-Res Processing Bitrate Selector + Zero-Clip Headroom Toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HiResAudioQuality.entries.forEach { quality ->
                ModeChip(
                    label = quality.shortLabel,
                    selected = cfg.audioQuality == quality,
                    accentColor = ViperCyan,
                    testTag = "hires_quality_${quality.name.lowercase()}",
                    onClick = { onSelectAudioQuality(quality) }
                )
            }
            ModeChip(
                label = if (cfg.autoHeadroomProtection) "Zero-Clip ON" else "Zero-Clip OFF",
                selected = cfg.autoHeadroomProtection,
                accentColor = ViperEmerald,
                testTag = "eq_auto_headroom_chip",
                onClick = { onToggleAutoHeadroom(!cfg.autoHeadroomProtection) }
            )
        }
    }
}
