package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon as AndroidIcon
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MultipleStop
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhonelinkSetup
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.audio.DspController
import com.example.audio.DspState
import com.example.audio.EngineDiagnostics
import com.example.audio.ViperDspService
import com.example.audio.ViperTileService
import com.example.audio.player.HybridPlaybackState
import com.example.model.AppSettings
import com.example.model.HalPrecision
import com.example.model.HiResAudioQuality
import com.example.ui.ViperViewModel
import com.example.ui.components.ChoiceChips
import com.example.ui.components.NoticeBar
import com.example.ui.components.PanelHeader
import com.example.ui.components.QuietButton
import com.example.ui.components.SettingToggleRow
import com.example.ui.components.StudioButton
import com.example.ui.components.StudioPanel
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.ViperAmber
import com.example.ui.theme.ViperCyan
import com.example.ui.theme.ViperEmerald
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkMuted
import com.example.ui.theme.ViperInkPrimary
import com.example.ui.theme.ViperInkSecondary
import com.example.ui.theme.ViperRack
import com.example.ui.theme.ViperSlot

/** How the app works together with the phone and other apps. */
@Composable
fun SystemScreen(state: DspState, diagnostics: EngineDiagnostics, playback: HybridPlaybackState, viewModel: ViperViewModel, modifier: Modifier = Modifier) {
    val controller = viewModel.controller
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state.loaded && !controller.canSave) NoticeBar(
            title = "Changes are not saved",
            text = "The settings on this phone could not be read, so the app does not overwrite them. Restart the app to try again.",
            icon = Icons.Filled.Warning, accentColor = ViperAmber
        )
        StatusPanel(diagnostics)
        OtherAppsPanel(state.settings, controller::changeSettings)
        BackgroundPanel(state.settings, controller)
        AppRulesPanel(state, controller)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) CapturePanel(state, diagnostics, playback, controller) { viewModel.player.stop() }
        BackupPanel(viewModel)
        AboutPanel(state.settings, controller::changeSettings)
        Spacer(modifier = Modifier.height(8.dp))
    }
}

// region Status

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusPanel(diagnostics: EngineDiagnostics) {
    StudioPanel(modifier = Modifier.testTag("driver_diagnostics_card"), spacing = 8.dp) {
        PanelHeader("Status", diagnostics.statusMessage, Icons.Filled.Memory, if (diagnostics.hasControl) ViperEmerald else ViperAmber, active = diagnostics.running)
        StatusRow("Works for", diagnostics.sessionLabel)
        StatusRow("Done by", diagnostics.activeEngineType)
        StatusRow("Output", "${diagnostics.output.deviceName}, ${diagnostics.output.sampleRate / 1000f} kHz")
        diagnostics.latencyMs?.let { StatusRow("Added delay", "$it ms") }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TelemetryPill("EFFECTS", diagnostics.isAttached && diagnostics.processing, accentColor = ViperEmerald)
            TelemetryPill("PHONE SURROUND", diagnostics.spatialHalActive, accentColor = ViperCyan)
            TelemetryPill("PHONE REVERB", diagnostics.reverbHalActive, accentColor = ViperCyan)
            TelemetryPill("BACKGROUND", diagnostics.foregroundServiceRunning, accentColor = ViperAmber)
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ViperSlot).padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = ViperInkMuted)
        Text(value, style = MaterialTheme.typography.labelMedium, color = ViperInkPrimary, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

// endregion
// region Other apps and background

@Composable
private fun OtherAppsPanel(settings: AppSettings, change: ((AppSettings) -> AppSettings) -> Unit) {
    StudioPanel {
        PanelHeader("Sound of Other Apps", "Works without root, with Android's own effects", Icons.Filled.PhonelinkSetup, ViperEmerald)
        SettingToggleRow(
            "All apps at once",
            if (settings.globalMixMode) "One effect for everything you hear. If your phone does not allow it, each music app gets its own."
            else "Each music app that announces its audio session gets its own effect. Other apps stay as they are.",
            settings.globalMixMode, "switch_global_mix"
        ) { on -> change { it.copy(globalMixMode = on) } }
        SettingToggleRow(
            "Own sound for each output", "Changes to the profile of the headset, Bluetooth, speaker or USB device in use", settings.autoSwitchRoute, "switch_auto_route"
        ) { on -> change { it.copy(autoSwitchRoute = on) } }
        HorizontalDivider(color = ViperHairline)
        Text("Precision", style = MaterialTheme.typography.titleSmall, color = ViperInkPrimary)
        ChoiceChips(HalPrecision.entries, settings.halPrecision, HalPrecision::label, ViperEmerald, tag = { "precision_${it.name.lowercase()}" }) { v -> change { it.copy(halPrecision = v) } }
        Text("${settings.halPrecision.description} Adds about ${settings.halPrecision.latencyMs} ms.", style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
    }
}

@Composable
private fun BackgroundPanel(settings: AppSettings, controller: DspController) {
    val context = LocalContext.current
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) controller.message("It works without the notification, too. You only miss its buttons.")
    }
    fun change(on: Boolean, change: (AppSettings) -> AppSettings) {
        controller.changeSettings(change)
        val mayAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (on && mayAsk) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    StudioPanel {
        PanelHeader("Background", "Keep your sound while you use other apps", Icons.Filled.NotificationsActive, ViperAmber, active = settings.backgroundEnabled)
        SettingToggleRow(
            "Keep working in the background", "A notification shows that it is on and lets you switch it off", settings.backgroundEnabled, "switch_foreground_service", ViperAmber
        ) { on -> change(on) { it.copy(backgroundEnabled = on) } }
        SettingToggleRow("Start with the phone", "Also after an update of this app. Needs the background mode", settings.startOnBoot, "switch_start_on_boot", ViperAmber) { on ->
            change(on) { it.copy(startOnBoot = on) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) QuietButton("Add a switch to Quick Settings", Modifier.testTag("add_tile_button"), accentColor = ViperAmber) { requestTile(context, controller) }
        else Text("Tip: edit your Quick Settings to add the ViperFX switch.", style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun requestTile(context: Context, controller: DspController) {
    val manager = context.getSystemService(StatusBarManager::class.java) ?: return
    manager.requestAddTileService(
        ComponentName(context, ViperTileService::class.java),
        context.getString(R.string.app_name),
        AndroidIcon.createWithResource(context, R.drawable.ic_viper_notification),
        context.mainExecutor
    ) { result -> if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) controller.message("The switch is already in your Quick Settings.") }
}

// endregion
// region Capture

@OptIn(ExperimentalLayoutApi::class)
@RequiresApi(Build.VERSION_CODES.Q)
@Composable
private fun CapturePanel(state: DspState, diagnostics: EngineDiagnostics, playback: HybridPlaybackState, controller: DspController, onStop: () -> Unit) {
    val context = LocalContext.current
    var app by rememberSaveable { mutableStateOf<String?>(null) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val permission = result.data
        val target = app
        if (result.resultCode == Activity.RESULT_OK && permission != null && target != null && !ViperDspService.startCapture(context, target, result.resultCode, permission)) {
            controller.message("Android did not allow the capture.")
        }
    }
    val recording = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) consent.launch(captureRequest(context)) else controller.message("For Android, captured sound counts as a recording. Capture needs this permission.")
    }
    StudioPanel(accentColor = ViperCyan.takeIf { playback.isCapture }) {
        PanelHeader(
            "Capture Mode", "Sends another app through the full effects of this app", Icons.Filled.MultipleStop, ViperCyan, active = playback.isCapture, badge = "EXPERIMENTAL"
        )
        Text(
            "Convolver, reverb and modulation then work for that app, too. The sound arrives a little later, so it is for music, not for videos. Android asks whether the app may record the screen; it only uses the sound and keeps nothing.",
            style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary
        )
        if (playback.isCapture) QuietButton("Stop capturing", Modifier.testTag("stop_capture"), Icons.Filled.Stop, ViperCyan, onClick = onStop)
        else if (state.apps.isEmpty()) Text(
            "Start music in the other app first. Apps that do not announce their audio session cannot be captured, and some forbid it.",
            style = MaterialTheme.typography.bodySmall, color = ViperInkMuted
        )
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.apps.asReversed().forEach { name ->
                StudioButton("Capture ${diagnostics.appNames[name] ?: name.substringAfterLast('.')}", Modifier.testTag("capture_$name"), accentColor = ViperCyan) {
                    app = name
                    val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (allowed) consent.launch(captureRequest(context)) else recording.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }
    }
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun captureRequest(context: Context): Intent {
    val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    // Sound can only be captured together with the whole screen, not with a single app's window.
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
    else manager.createScreenCaptureIntent()
}

// endregion
// region Backup and about

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackupPanel(viewModel: ViperViewModel) {
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { if (it != null) viewModel.saveBackup(it) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) viewModel.openProfileFile(it) }
    StudioPanel {
        PanelHeader("Backup", "Presets, corrections, impulse responses, rules and settings in one file", Icons.Filled.SettingsBackupRestore, ViperEmerald)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioButton("Save backup", Modifier.testTag("save_backup_button"), Icons.Filled.Save) { save.launch(viewModel.backupName()) }
            QuietButton("Open backup", Modifier.testTag("open_backup_button"), Icons.Filled.FileOpen) { open.launch(arrayOf("*/*")) }
        }
    }
}

private val fonts = listOf("Inter" to "inter", "JetBrains Mono" to "jetbrains_mono", "Space Grotesk" to "space_grotesk")

@Composable
private fun AboutPanel(settings: AppSettings, change: ((AppSettings) -> AppSettings) -> Unit) {
    val context = LocalContext.current
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
    var showsLicenses by rememberSaveable { mutableStateOf(false) }
    StudioPanel {
        PanelHeader("Demo Quality", "Sample rate of the built-in demo. Your files always play at their own", Icons.Filled.HighQuality, ViperCyan)
        ChoiceChips(HiResAudioQuality.entries, settings.synthQuality, HiResAudioQuality::shortLabel, ViperCyan, tag = { "hires_quality_${it.name.lowercase()}" }) { v -> change { it.copy(synthQuality = v) } }
    }
    StudioPanel {
        PanelHeader("${context.getString(R.string.app_name)} $version", "No account, no ads, no internet access", Icons.Filled.Info, ViperEmerald)
        QuietButton("Font licences", Modifier.testTag("licenses_button")) { showsLicenses = true }
    }
    if (showsLicenses) LicensesDialog { showsLicenses = false }
}

@Composable
private fun LicensesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val texts = remember { fonts.map { (name, file) -> name to runCatching { context.assets.open("licenses/$file.txt").bufferedReader().use { it.readText() } }.getOrDefault("") } }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ViperRack,
        title = { Text("Font licences") },
        text = {
            Column(modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                texts.forEach { (name, text) ->
                    Text(name, style = MaterialTheme.typography.titleSmall, color = ViperEmerald)
                    Text(text, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

// endregion
