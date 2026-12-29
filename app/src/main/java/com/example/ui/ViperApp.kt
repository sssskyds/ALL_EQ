package com.example.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.audio.DspController
import com.example.audio.DspState
import com.example.audio.EngineDiagnostics
import com.example.audio.player.HybridPlaybackState
import com.example.ui.components.LimitedTextSize
import com.example.ui.components.ModeChip
import com.example.ui.components.PlayerBar
import com.example.ui.components.QuietButton
import com.example.ui.screens.EqualizerScreen
import com.example.ui.screens.FxRackScreen
import com.example.ui.screens.ProfilesScreen
import com.example.ui.screens.RestoreDialog
import com.example.ui.screens.SavePresetDialog
import com.example.ui.screens.SystemScreen
import com.example.ui.theme.ViperAmber
import com.example.ui.theme.ViperCyan
import com.example.ui.theme.ViperEmerald
import com.example.ui.theme.ViperEmeraldContainer
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkMuted
import com.example.ui.theme.ViperInkPrimary
import com.example.ui.theme.ViperInkSecondary
import com.example.ui.theme.ViperObsidian
import com.example.ui.theme.ViperOnEmerald
import com.example.ui.theme.ViperPanel
import com.example.ui.theme.ViperRack
import com.example.ui.theme.ViperSlot
import kotlinx.coroutines.flow.collectLatest
import java.util.Locale
import kotlin.math.abs

enum class ViperTab(val label: String, val selectedIcon: ImageVector, val icon: ImageVector) {
    EQUALIZER("Equalizer", Icons.Filled.GraphicEq, Icons.Outlined.GraphicEq),
    FX_RACK("FX Rack", Icons.Filled.Tune, Icons.Outlined.Tune),
    PROFILES("Profiles", Icons.Filled.LibraryMusic, Icons.Outlined.LibraryMusic),
    SYSTEM("System", Icons.Filled.Settings, Icons.Outlined.Settings);

    val tag: String get() = "nav_${name.lowercase()}"
}

@Composable
fun ViperApp(viewModel: ViperViewModel = viewModel()) {
    val state by viewModel.controller.state.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val playback by viewModel.player.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val openedBackup by viewModel.openedBackup.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableStateOf(ViperTab.EQUALIZER) }
    var savesPreset by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current

    LaunchedEffect(viewModel) {
        // A new message replaces the one that is shown.
        viewModel.controller.messages.collectLatest { message ->
            val result = snackbar.showSnackbar(
                message = message.text,
                actionLabel = if (message.undo != null) "Undo" else null,
                duration = if (message.undo != null || message.text.length > 60) SnackbarDuration.Long else SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) message.undo?.invoke()
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.screens.collect { screen ->
            try {
                context.startActivity(screen)
            } catch (_: ActivityNotFoundException) {
                viewModel.controller.message("No app on this phone can do that.")
            }
        }
    }

    BackHandler(enabled = tab != ViperTab.EQUALIZER) { tab = ViperTab.EQUALIZER }

    val header = @Composable {
        Column {
            StudioTopHeader(state, diagnostics, playback, onPower = { viewModel.controller.setMaster(it) })
            if (tab != ViperTab.SYSTEM) SoundBar(state, viewModel.controller, onPresets = { tab = ViperTab.PROFILES }, onSave = { savesPreset = true })
            if (state.comparison != null) ComparisonBar(state, viewModel.controller)
            if (busy != null) LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = busy.orEmpty() }, color = ViperCyan, trackColor = ViperRack)
        }
    }
    val tabStates = rememberSaveableStateHolder()
    val content = @Composable { modifier: Modifier ->
        tabStates.SaveableStateProvider(tab) {
            when (tab) {
                ViperTab.EQUALIZER -> EqualizerScreen(state, diagnostics, playback, viewModel, onOpenSystem = { tab = ViperTab.SYSTEM }, modifier = modifier)
                ViperTab.FX_RACK -> FxRackScreen(state, playback, viewModel.controller, onPlayDemo = viewModel::playDemo, modifier = modifier)
                ViperTab.PROFILES -> ProfilesScreen(state, viewModel, onSave = { savesPreset = true }, modifier = modifier)
                ViperTab.SYSTEM -> SystemScreen(state, diagnostics, playback, viewModel, modifier = modifier)
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(ViperObsidian)) {
        if (maxWidth >= 600.dp) {
            Row(modifier = Modifier.fillMaxSize()) {
                Rail(tab) { tab = it }
                Scaffold(
                    modifier = Modifier.weight(1f),
                    containerColor = ViperObsidian,
                    snackbarHost = { SnackbarHost(snackbar) },
                    topBar = header,
                    bottomBar = { PlayerBar(playback, viewModel.player, Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End))) }
                ) { padding ->
                    Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
                        content(Modifier.widthIn(max = 860.dp))
                    }
                }
            }
        } else {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = ViperObsidian,
                snackbarHost = { SnackbarHost(snackbar) },
                topBar = header,
                bottomBar = {
                    Column {
                        PlayerBar(playback, viewModel.player)
                        BottomBar(tab) { tab = it }
                    }
                }
            ) { padding -> content(Modifier.padding(padding)) }
        }
    }

    if (savesPreset) SavePresetDialog(state, viewModel.controller, onDismiss = { savesPreset = false })
    openedBackup?.let { RestoreDialog(it, onRestore = viewModel::restoreBackup, onDismiss = viewModel::dismissBackup) }
}

@Composable
private fun Rail(tab: ViperTab, onSelect: (ViperTab) -> Unit) {
    NavigationRail(
        modifier = Modifier.fillMaxHeight(),
        containerColor = ViperRack,
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        ViperTab.entries.forEach { t ->
            NavigationRailItem(
                selected = tab == t,
                onClick = { onSelect(t) },
                modifier = Modifier.testTag(t.tag),
                icon = { Icon(if (tab == t) t.selectedIcon else t.icon, contentDescription = null) },
                label = { LimitedTextSize { Text(t.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) } },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = ViperEmerald, selectedTextColor = ViperEmerald, indicatorColor = ViperEmeraldContainer,
                    unselectedIconColor = ViperInkSecondary, unselectedTextColor = ViperInkSecondary
                )
            )
        }
    }
}

@Composable
private fun BottomBar(tab: ViperTab, onSelect: (ViperTab) -> Unit) {
    NavigationBar(containerColor = ViperRack, tonalElevation = 0.dp, windowInsets = WindowInsets.navigationBars) {
        ViperTab.entries.forEach { t ->
            NavigationBarItem(
                selected = tab == t,
                onClick = { onSelect(t) },
                modifier = Modifier.testTag(t.tag),
                icon = { Icon(if (tab == t) t.selectedIcon else t.icon, contentDescription = null) },
                label = { LimitedTextSize { Text(t.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) } },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = ViperEmerald, selectedTextColor = ViperEmerald, indicatorColor = ViperEmeraldContainer,
                    unselectedIconColor = ViperInkSecondary, unselectedTextColor = ViperInkSecondary
                )
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StudioTopHeader(state: DspState, diagnostics: EngineDiagnostics, playback: HybridPlaybackState, onPower: (Boolean) -> Unit) {
    val active = state.settings.masterEnabled
    Surface(color = ViperRack, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Brush.linearGradient(listOf(ViperEmeraldContainer, ViperSlot)))
                        .border(1.dp, if (active) ViperEmerald.copy(alpha = 0.65f) else ViperHairline, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = if (active) ViperEmerald else ViperInkMuted, modifier = Modifier.size(22.dp))
                }
                // The title takes the space that is left, so nothing can push the power button away.
                Column(modifier = Modifier.weight(1f)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center, maxLines = 1) {
                        Text("ViperFX", style = MaterialTheme.typography.titleLarge, color = ViperInkPrimary, maxLines = 1)
                        Text(
                            "NON-ROOT PRO",
                            style = MaterialTheme.typography.labelSmall,
                            color = ViperAmber,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .align(Alignment.CenterVertically)
                                .clip(RoundedCornerShape(4.dp))
                                .background(ViperAmber.copy(alpha = 0.16f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                    Text(
                        text = when {
                            !active -> "Bypassed: original sound"
                            !diagnostics.hasControl -> "Another equalizer is in control"
                            else -> "${state.route.shortLabel} • ${diagnostics.sessionLabel}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ViperInkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("header_status")
                    )
                }
                PowerButton(active, onPower)
            }
            val playing = active && playback.isPlaying
            Box(Modifier.fillMaxWidth().height(if (playing) 2.dp else 1.dp).background(if (playing) ViperEmerald.copy(alpha = 0.75f) else ViperHairline))
        }
    }
}

@Composable
private fun PowerButton(active: Boolean, onPower: (Boolean) -> Unit) {
    val content = if (active) ViperOnEmerald else ViperInkSecondary
    Row(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .background(if (active) ViperEmerald else ViperPanel)
            .border(BorderStroke(1.dp, if (active) ViperEmerald else ViperInkMuted), CircleShape)
            .toggleable(value = active, role = Role.Switch, onValueChange = onPower)
            .testTag("master_power_button")
            .semantics { contentDescription = "All effects" }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.PowerSettingsNew, contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
        Text(if (active) "DSP ON" else "BYPASS", style = MaterialTheme.typography.labelMedium, color = content, maxLines = 1, softWrap = false)
    }
}

/** What is being changed, and the ways back. */
@Composable
private fun SoundBar(state: DspState, controller: DspController, onPresets: () -> Unit, onSave: () -> Unit) {
    Surface(color = ViperObsidian, modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClickLabel = "Choose a preset", role = Role.Button, onClick = onPresets)
                    .heightIn(min = 48.dp)
                    .testTag("current_preset"),
                verticalArrangement = Arrangement.Center
            ) {
                Text(state.presetName, style = MaterialTheme.typography.titleSmall, color = ViperInkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val rule = state.rule
                val note = listOfNotNull(if (rule != null) "Only for ${rule.appLabel}" else null, if (state.isPresetChanged) "changed" else null)
                if (note.isNotEmpty()) Text(
                    note.joinToString(" • "), style = MaterialTheme.typography.labelSmall, color = ViperAmber, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            BarButton(Icons.AutoMirrored.Filled.Undo, "Undo", "undo_button", state.canUndo, onClick = controller::undo)
            BarButton(Icons.AutoMirrored.Filled.Redo, "Redo", "redo_button", state.canRedo, onClick = controller::redo)
            BarButton(Icons.Filled.Compare, "Compare", "compare_button", state.loaded, active = state.comparison != null) {
                if (state.comparison == null) controller.startComparison() else controller.endComparison()
            }
            BarButton(Icons.Filled.BookmarkAdd, "Save as preset", "save_preset_button", state.loaded, onClick = onSave)
        }
    }
}

@Composable
private fun BarButton(icon: ImageVector, label: String, tag: String, enabled: Boolean, active: Boolean = false, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.testTag(tag),
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = if (active) ViperCyan else ViperInkSecondary, disabledContentColor = ViperInkMuted.copy(alpha = 0.35f)
        )
    ) { Icon(icon, contentDescription = label, modifier = Modifier.size(22.dp)) }
}

/** Switches between two sounds at the same loudness. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComparisonBar(state: DspState, controller: DspController) {
    val c = state.comparison ?: return
    Surface(color = ViperPanel, modifier = Modifier.fillMaxWidth().testTag("comparison_bar")) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ModeChip("A  Your sound", !c.playingOther, ViperEmerald, Modifier.weight(1f), "compare_a") { controller.playOther(false) }
                ModeChip("B  ${c.otherName}", c.playingOther, ViperCyan, Modifier.weight(1f), "compare_b") { controller.playOther(true) }
                IconButton(onClick = controller::endComparison, modifier = Modifier.testTag("compare_close")) {
                    Icon(Icons.Filled.Close, contentDescription = "End the comparison", tint = ViperInkSecondary)
                }
            }
            val difference = state.comparisonDifferenceDb
            val louder = if (difference > 0) "A" else "B"
            val text = if (abs(difference) < 0.3) "Both are equally loud."
            else String.format(Locale.US, "%s is turned down by %.1f dB, so both are equally loud.", louder, abs(difference))
            Text(
                text + if (state.isComparisonRough) " This is an estimate, because compressors react to the music." else "",
                style = MaterialTheme.typography.bodySmall,
                color = ViperInkSecondary,
                modifier = Modifier.padding(end = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton("Current sound as B", Modifier.testTag("compare_remember"), accentColor = ViperCyan, onClick = controller::rememberForComparison)
                QuietButton("Keep B", Modifier.testTag("compare_keep"), accentColor = ViperCyan, onClick = controller::keepOther)
            }
        }
    }
}
