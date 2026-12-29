package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.audio.DspController
import com.example.audio.DspState
import com.example.data.InstalledApp
import com.example.data.InstalledApps
import com.example.model.PerAppProfileRule
import com.example.ui.components.Badge
import com.example.ui.components.PanelHeader
import com.example.ui.components.SettingToggleRow
import com.example.ui.components.StudioButton
import com.example.ui.components.StudioPanel
import com.example.ui.components.studioFieldColors
import com.example.ui.theme.ViperCoral
import com.example.ui.theme.ViperCyan
import com.example.ui.theme.ViperEmerald
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkMuted
import com.example.ui.theme.ViperInkPrimary
import com.example.ui.theme.ViperInkSecondary
import com.example.ui.theme.ViperObsidian
import com.example.ui.theme.ViperRack
import com.example.ui.theme.ViperSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The app a sound is being chosen for. */
private data class RuleTarget(val packageName: String, val label: String)

@Composable
internal fun AppRulesPanel(state: DspState, controller: DspController) {
    var picksApp by rememberSaveable { mutableStateOf(false) }
    var target by remember { mutableStateOf<RuleTarget?>(null) }
    val rules = state.stored.perAppRules

    StudioPanel {
        PanelHeader("Per-App Sounds", "An app can have a sound of its own. Your other settings come back when it ends", Icons.Filled.Apps, ViperCyan)
        SettingToggleRow(
            "Use these rules", "While one is in use, your changes are kept for that app only", state.settings.appRulesEnabled, "switch_app_rules", ViperCyan
        ) { on -> controller.changeSettings { it.copy(appRulesEnabled = on) } }
        rules.forEach { rule ->
            HorizontalDivider(color = ViperHairline)
            RuleRow(rule, soundOf(rule, state), isPlaying = state.apps.any { it.equals(rule.packageName, ignoreCase = true) }, { target = RuleTarget(rule.packageName, rule.appLabel) }) {
                controller.deleteRule(rule.id)
            }
        }
        StudioButton("Add an app", Modifier.fillMaxWidth().testTag("add_per_app_rule_button"), Icons.Filled.Add, ViperCyan) { picksApp = true }
        Text("It works for apps that announce their audio session to Android. Most music players do, many video apps and games do not.", style = MaterialTheme.typography.bodySmall, color = ViperInkMuted)
    }

    if (picksApp) AppPicker(playing = state.apps, onSelect = { app ->
        picksApp = false
        target = RuleTarget(app.packageName, app.label)
    }, onDismiss = { picksApp = false })
    target?.let { t ->
        SoundPicker(t.label, state, onSelect = { presetId ->
            target = null
            controller.setRule(t.label, t.packageName, presetId)
        }, onDismiss = { target = null })
    }
}

private fun soundOf(rule: PerAppProfileRule, state: DspState): String {
    val preset = state.stored.allPresets.firstOrNull { it.id == rule.presetId }?.name
    return when {
        rule.customConfig == null -> preset ?: "Preset was deleted"
        preset == null -> "Own sound"
        else -> "Own sound, based on $preset"
    }
}

@Composable
private fun RuleRow(rule: PerAppProfileRule, sound: String, isPlaying: Boolean, onChange: () -> Unit, onDelete: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClickLabel = "Choose another sound", role = Role.Button, onClick = onChange)
                .heightIn(min = 52.dp)
                .testTag("rule_${rule.packageName}"),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIcon(rule.packageName, 36.dp)
            Column(modifier = Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(rule.appLabel, style = MaterialTheme.typography.titleSmall, color = ViperInkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (isPlaying) Badge("OPEN NOW", ViperEmerald)
                }
                Text(sound, style = MaterialTheme.typography.bodySmall, color = ViperCyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_rule_${rule.packageName}")) {
            Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete the rule for ${rule.appLabel}", tint = ViperCoral)
        }
    }
}

@Composable
internal fun AppIcon(packageName: String, size: Dp) {
    val context = LocalContext.current
    val pixels = with(LocalDensity.current) { size.roundToPx() }
    var isMissing by remember(packageName) { mutableStateOf(false) }
    val icon by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) { InstalledApps.icon(context, packageName, pixels) }?.asImageBitmap()
        isMissing = value == null
    }
    val bitmap = icon
    if (bitmap != null) Image(bitmap, contentDescription = null, modifier = Modifier.size(size))
    else Box(Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(ViperSlot), contentAlignment = Alignment.Center) {
        // The app was removed from the phone.
        if (isMissing) Icon(Icons.Filled.Android, contentDescription = null, tint = ViperInkMuted, modifier = Modifier.size(size * 0.6f))
    }
}

/** All apps of the phone. The ones that play something are at the top. */
@Composable
private fun AppPicker(playing: List<String>, onSelect: (InstalledApp) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val apps by produceState<List<InstalledApp>?>(null) { value = withContext(Dispatchers.IO) { InstalledApps.list(context) } }
    var query by rememberSaveable { mutableStateOf("") }
    val text = query.trim()
    val found = apps?.filter { it.label.contains(text, ignoreCase = true) || it.packageName.contains(text, ignoreCase = true) }?.sortedByDescending { it.packageName in playing }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = ViperObsidian) {
            Column(modifier = Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Choose an app", style = MaterialTheme.typography.titleLarge, color = ViperInkPrimary, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Close", tint = ViperInkSecondary) }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search", color = ViperInkMuted) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = ViperInkSecondary) },
                    singleLine = true,
                    colors = studioFieldColors(),
                    modifier = Modifier.fillMaxWidth().testTag("app_search_input")
                )
                if (found == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = ViperEmerald) }
                else LazyColumn(modifier = Modifier.fillMaxSize().testTag("app_list")) {
                    items(found, key = { it.packageName }) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) { onSelect(app) }
                                .padding(vertical = 10.dp)
                                .testTag("app_${app.packageName}"),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppIcon(app.packageName, 40.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, style = MaterialTheme.typography.titleSmall, color = ViperInkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = ViperInkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (app.packageName in playing) Badge("OPEN NOW", ViperEmerald)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SoundPicker(appLabel: String, state: DspState, onSelect: (presetId: String?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ViperRack,
        title = { Text("Sound for $appLabel") },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                item {
                    SoundRow("The current sound", state.presetName + if (state.isPresetChanged) ", with your changes" else "", "rule_current_sound") { onSelect(null) }
                    HorizontalDivider(color = ViperHairline)
                }
                items(state.stored.allPresets, key = { it.id }) { preset -> SoundRow(preset.name, preset.subtitle, "rule_preset_${preset.id}") { onSelect(preset.id) } }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun SoundRow(title: String, subtitle: String, tag: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(vertical = 6.dp).testTag(tag),
        verticalArrangement = Arrangement.Center
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = ViperInkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
