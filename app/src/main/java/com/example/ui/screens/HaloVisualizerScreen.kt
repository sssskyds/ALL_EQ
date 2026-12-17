package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.model.HaloPalette
import com.example.model.HaloPatternMode
import com.example.ui.ViperUiState
import com.example.ui.ViperViewModel
import com.example.ui.components.LabeledStudioSlider
import com.example.ui.components.ModeChip
import com.example.ui.components.MonsterHaloVisualizerCanvas
import com.example.ui.components.SettingToggleRow
import com.example.ui.components.TelemetryPill
import com.example.ui.components.studioSwitchColors
import com.example.ui.theme.ViperAmber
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HaloVisualizerScreen(
    uiState: ViperUiState,
    viewModel: ViperViewModel,
    modifier: Modifier = Modifier
) {
    val cfg = uiState.haloRgbConfig
    val tel = uiState.haloTelemetry
    val accent = Color(tel.activeRgbHex)
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshHaloPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var pendingPulseTest by remember { mutableStateOf(false) }

    val audioCapturePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.setSystemVisualizerCapture(granted)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (pendingPulseTest) {
                viewModel.triggerTestHaloPulse()
            } else {
                viewModel.setNotificationBeatMode(true)
            }
        }
        pendingPulseTest = false
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Live Monster Halo Squircle RGB Visualizer Canvas
        Box(modifier = Modifier.fillMaxWidth()) {
            MonsterHaloVisualizerCanvas(
                config = cfg,
                telemetry = tel,
                spectrum32 = uiState.liveSpectrum32,
                isAudioPlaying = uiState.playbackState.isPlaying || tel.systemVisualizerAttached,
                height = 256.dp
            )

            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = { viewModel.toggleAuditionSynth() },
                    modifier = Modifier.testTag("halo_quick_play_button"),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ViperRack.copy(alpha = 0.88f),
                        contentColor = ViperEmerald
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = if (uiState.playbackState.isPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (uiState.playbackState.isPlaying) "Stop Audio" else "Test Beat", style = MaterialTheme.typography.labelMedium)
                }

                FilledTonalButton(
                    onClick = { viewModel.setFullScreenHalo(true) },
                    modifier = Modifier.testTag("halo_fullscreen_button"),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = ViperRack.copy(alpha = 0.88f),
                        contentColor = accent
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Filled.Fullscreen, contentDescription = "Full screen halo mode", modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Desk Mode", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        // Live Bass / Mid / Treble RGB Energy Meters
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BandEnergyMeter("BASS", tel.bassEnergy, ViperAmber, Modifier.weight(1f))
            BandEnergyMeter("MID", tel.midEnergy, ViperEmerald, Modifier.weight(1f))
            BandEnergyMeter("TREBLE", tel.trebleEnergy, ViperCyan, Modifier.weight(1f))
        }

        // 2. iQOO 13 App Notification Beat Mode Card (Primary Hardware Trigger)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = ViperRack,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.50f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.LightMode, contentDescription = null, tint = accent)
                        }
                        Column {
                            Text("iQOO 13 Dynamic Light (Notification Mode)", style = MaterialTheme.typography.titleMedium, color = ViperInkPrimary)
                            Text(tel.hardwareStatusText, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
                        }
                    }

                    Switch(
                        checked = cfg.enabled,
                        onCheckedChange = { en -> viewModel.updateHaloConfig { it.copy(enabled = en) } },
                        modifier = Modifier.testTag("switch_halo_master"),
                        colors = studioSwitchColors(accent)
                    )
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TelemetryPill(
                        label = if (tel.notificationChannelReady) "SILENT PULSE READY" else "GRANT NOTIFICATIONS",
                        active = tel.notificationChannelReady && cfg.notificationBeatMode,
                        accentColor = ViperEmerald
                    )
                    TelemetryPill(
                        label = "PULSES FIRED: ${tel.beatPulseCount}",
                        active = tel.beatPulseCount > 0,
                        accentColor = ViperAmber
                    )
                    TelemetryPill(
                        label = "ZERO AUDIO DUCKING",
                        active = cfg.notificationBeatMode,
                        accentColor = ViperCyan
                    )
                }

                SettingToggleRow(
                    title = "App Notification Beat Mode",
                    description = "Fires a completely silent, non-vibrating notification pulse on strong music beats so iQOO 13 Dynamic Light glows the rear Halo without disturbing playback.",
                    checked = cfg.notificationBeatMode,
                    testTag = "switch_iqoo_notification_beat_mode",
                    accentColor = ViperEmerald,
                    onCheckedChange = { want ->
                        if (want && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !tel.notificationChannelReady) {
                            pendingPulseTest = false
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.setNotificationBeatMode(want)
                        }
                    }
                )

                if (cfg.notificationBeatMode) {
                    LabeledStudioSlider(
                        label = "Beat Trigger Threshold",
                        valueText = "${cfg.beatTriggerThresholdPct}%",
                        value = cfg.beatTriggerThresholdPct.toFloat(),
                        valueRange = 30f..90f,
                        accentColor = ViperAmber,
                        testTag = "slider_beat_trigger_threshold"
                    ) { v ->
                        viewModel.updateHaloConfig { it.copy(beatTriggerThresholdPct = v.roundToInt()) }
                    }

                    LabeledStudioSlider(
                        label = "Pulse Cooldown Interval",
                        valueText = String.format(Locale.US, "%.1fs", cfg.beatCooldownMs / 1000f),
                        value = cfg.beatCooldownMs.toFloat(),
                        valueRange = 600f..3000f,
                        accentColor = ViperCyan,
                        testTag = "slider_beat_cooldown_ms"
                    ) { v ->
                        val snappedMs = ((v / 100f).roundToInt() * 100).coerceIn(600, 3000)
                        viewModel.updateHaloConfig { it.copy(beatCooldownMs = snappedMs) }
                    }
                }

                SettingToggleRow(
                    title = "Sync External Music Apps (Spotify / YT Music)",
                    description = "Reads low-overhead FFT beats from external players so the rear Halo pulses to all music.",
                    checked = cfg.useSystemVisualizer,
                    testTag = "switch_system_visualizer",
                    accentColor = ViperCyan,
                    onCheckedChange = { want ->
                        if (want) {
                            audioCapturePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        } else {
                            viewModel.setSystemVisualizerCapture(false)
                        }
                    }
                )

                if (tel.vivoLightServiceDetected) {
                    SettingToggleRow(
                        title = "Legacy vivo_light_service Hardware Bridge",
                        description = "Optional direct Binder LED mirror for Vivo/iQOO ROM builds with public service access.",
                        checked = cfg.hardwareDynamicLightSync,
                        testTag = "switch_vivo_light_bridge",
                        accentColor = ViperAmber,
                        onCheckedChange = { en -> viewModel.updateHaloConfig { it.copy(hardwareDynamicLightSync = en) } }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !tel.notificationChannelReady) {
                                pendingPulseTest = true
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                viewModel.triggerTestHaloPulse()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("test_halo_pulse_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = ViperPanel,
                            contentColor = ViperAmber
                        )
                    ) {
                        Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Test Halo Pulse", style = MaterialTheme.typography.titleSmall)
                    }

                    Button(
                        onClick = { viewModel.openIqooDynamicLightSettings() },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("open_iqoo_dynamic_light_settings"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ViperEmerald,
                            contentColor = ViperOnEmerald
                        )
                    ) {
                        Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("iQOO Light Setup", style = MaterialTheme.typography.titleSmall)
                    }
                }

                // Clear 3-step setup guide specifically for iQOO 13 Notification Light Mode
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ViperSlot)
                        .border(1.dp, ViperHairline, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("iQOO 13 Setup (3 Steps)", style = MaterialTheme.typography.labelMedium, color = ViperEmerald)
                    Text(
                        "1. Tap \"iQOO Light Setup\" → Dynamic Effects → Dynamic Light → Notifications.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ViperInkSecondary
                    )
                    Text(
                        "2. Open \"Notification Apps\" and switch ON \"ViperFX EQ\" (pick your Halo effect & color).",
                        style = MaterialTheme.typography.bodySmall,
                        color = ViperInkSecondary
                    )
                    Text(
                        "3. Tap \"Test Halo Pulse\" to confirm the rear LED glows silently, then play music!",
                        style = MaterialTheme.typography.bodySmall,
                        color = ViperInkSecondary
                    )
                }
            }
        }

        // 3. Pattern Mode & Color Palette Controls
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = ViperRack,
            border = BorderStroke(1.dp, ViperHairline)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("On-Screen Halo Pattern", style = MaterialTheme.typography.titleMedium, color = ViperInkPrimary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HaloPatternMode.entries.forEach { mode ->
                        ModeChip(
                            label = mode.label,
                            selected = cfg.patternMode == mode,
                            accentColor = accent,
                            testTag = "halo_mode_${mode.name.lowercase()}",
                            onClick = { viewModel.updateHaloConfig { it.copy(patternMode = mode) } }
                        )
                    }
                }
                Text(cfg.patternMode.description, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)

                Text("RGB Color Theme", style = MaterialTheme.typography.titleMedium, color = ViperInkPrimary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HaloPalette.entries.forEach { pal ->
                        val selected = cfg.palette == pal
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { viewModel.updateHaloConfig { it.copy(palette = pal) } }
                                .minimumInteractiveComponentSize()
                                .testTag("halo_palette_${pal.name.lowercase()}"),
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) ViperPanel else ViperSlot,
                            border = BorderStroke(1.dp, if (selected) Color(pal.colorsArgb.first()) else ViperHairline)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy((-3).dp)) {
                                    pal.colorsArgb.take(3).forEach { hex ->
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(Color(hex))
                                        )
                                    }
                                }
                                Text(pal.label, style = MaterialTheme.typography.labelMedium, color = if (selected) ViperInkPrimary else ViperInkSecondary)
                            }
                        }
                    }
                }

                LabeledStudioSlider("Beat Sensitivity", "${cfg.sensitivity}%", cfg.sensitivity.toFloat(), 15f..100f, accent, "slider_halo_sens") { v ->
                    viewModel.updateHaloConfig { it.copy(sensitivity = v.roundToInt()) }
                }
                LabeledStudioSlider("LED Brightness", "${cfg.brightness}%", cfg.brightness.toFloat(), 20f..100f, ViperAmber, "slider_halo_bright") { v ->
                    viewModel.updateHaloConfig { it.copy(brightness = v.roundToInt()) }
                }
                LabeledStudioSlider("Pulse Decay Speed", "${cfg.decaySpeed}%", cfg.decaySpeed.toFloat(), 10f..100f, ViperCyan, "slider_halo_decay") { v ->
                    viewModel.updateHaloConfig { it.copy(decaySpeed = v.roundToInt()) }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun BandEnergyMeter(
    label: String,
    level: Float,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(ViperRack)
            .border(1.dp, ViperHairline, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = ViperInkSecondary)
            Text("${(level * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = color)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(50))
                .background(ViperSlot)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(level.coerceIn(0.03f, 1f))
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(color)
            )
        }
    }
}
