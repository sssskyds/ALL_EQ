package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.components.MiniEqSparkline
import com.example.ui.components.MonsterHaloVisualizerCanvas
import com.example.ui.screens.EqualizerScreen
import com.example.ui.screens.FxRackScreen
import com.example.ui.screens.HaloVisualizerScreen
import com.example.ui.screens.ProfilesScreen
import com.example.ui.theme.ViperAmber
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

private data class NavDestination(
    val tab: ViperTab,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val navDestinations = listOf(
    NavDestination(ViperTab.EQUALIZER, "Equalizer", Icons.Filled.GraphicEq, Icons.Outlined.GraphicEq, "nav_equalizer"),
    NavDestination(ViperTab.FX_RACK, "FX Rack", Icons.Filled.Tune, Icons.Outlined.Tune, "nav_fx_rack"),
    NavDestination(ViperTab.HALO_RGB, "Halo RGB", Icons.Filled.LightMode, Icons.Outlined.LightMode, "nav_halo_rgb"),
    NavDestination(ViperTab.PROFILES, "Profiles", Icons.Filled.LibraryMusic, Icons.Outlined.LibraryMusic, "nav_profiles")
)

@Composable
fun ViperApp(
    viewModel: ViperViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    // Exit full-screen Monster Halo mode on Back press
    BackHandler(enabled = uiState.fullScreenHaloMode) {
        viewModel.setFullScreenHalo(false)
    }

    // Navigate back to Equalizer from secondary tabs
    BackHandler(enabled = !uiState.fullScreenHaloMode && uiState.selectedTab != ViperTab.EQUALIZER) {
        viewModel.selectTab(ViperTab.EQUALIZER)
    }

    if (uiState.fullScreenHaloMode) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ViperObsidian)
        ) {
            MonsterHaloVisualizerCanvas(
                config = uiState.haloRgbConfig,
                telemetry = uiState.haloTelemetry,
                spectrum32 = uiState.liveSpectrum32,
                isAudioPlaying = uiState.playbackState.isPlaying || uiState.haloTelemetry.systemVisualizerAttached,
                fullBleed = true,
                modifier = Modifier.fillMaxSize()
            )
            FilledTonalIconButton(
                onClick = { viewModel.setFullScreenHalo(false) },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(16.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("exit_fullscreen_halo"),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = ViperRack.copy(alpha = 0.85f),
                    contentColor = ViperInkPrimary
                )
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Exit full-screen Halo RGB visualizer")
            }
        }
        return
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ViperObsidian)
    ) {
        val useNavRail = maxWidth >= 600.dp

        if (useNavRail) {
            Row(modifier = Modifier.fillMaxSize()) {
                NavigationRail(
                    modifier = Modifier
                        .fillMaxHeight()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .windowInsetsPadding(WindowInsets.navigationBars),
                    containerColor = ViperRack,
                    contentColor = ViperInkPrimary
                ) {
                    Spacer(modifier = Modifier.height(12.dp))
                    navDestinations.forEach { dest ->
                        val selected = uiState.selectedTab == dest.tab
                        NavigationRailItem(
                            selected = selected,
                            onClick = { viewModel.selectTab(dest.tab) },
                            modifier = Modifier.testTag(dest.testTag),
                            icon = { Icon(if (selected) dest.selectedIcon else dest.unselectedIcon, dest.label) },
                            label = { Text(dest.label, style = MaterialTheme.typography.labelSmall) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = ViperEmerald,
                                selectedTextColor = ViperEmerald,
                                indicatorColor = ViperEmeraldContainer,
                                unselectedIconColor = ViperInkSecondary,
                                unselectedTextColor = ViperInkSecondary
                            )
                        )
                    }
                }

                Scaffold(
                    modifier = Modifier.weight(1f),
                    containerColor = ViperObsidian,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    topBar = { StudioTopHeader(uiState = uiState, onToggleMaster = viewModel::toggleMasterPower) }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        MainTabContent(
                            uiState = uiState,
                            viewModel = viewModel,
                            modifier = Modifier.widthIn(max = 860.dp)
                        )
                    }
                }
            }
        } else {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = ViperObsidian,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = { StudioTopHeader(uiState = uiState, onToggleMaster = viewModel::toggleMasterPower) },
                bottomBar = {
                    NavigationBar(
                        containerColor = ViperRack,
                        tonalElevation = 0.dp,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        navDestinations.forEach { dest ->
                            val selected = uiState.selectedTab == dest.tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(dest.tab) },
                                modifier = Modifier.testTag(dest.testTag),
                                icon = { Icon(if (selected) dest.selectedIcon else dest.unselectedIcon, dest.label) },
                                label = { Text(dest.label, style = MaterialTheme.typography.labelSmall) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = ViperEmerald,
                                    selectedTextColor = ViperEmerald,
                                    indicatorColor = ViperEmeraldContainer,
                                    unselectedIconColor = ViperInkSecondary,
                                    unselectedTextColor = ViperInkSecondary
                                )
                            )
                        }
                    }
                }
            ) { innerPadding ->
                MainTabContent(
                    uiState = uiState,
                    viewModel = viewModel,
                    modifier = Modifier.padding(innerPadding)
                )
            }
        }
    }

    if (uiState.showSavePresetDialog) {
        SavePresetDialog(
            currentBands = uiState.activeConfig.bandGains,
            onDismiss = { viewModel.setSavePresetDialogVisible(false) },
            onSave = { name, subtitle -> viewModel.saveCustomPreset(name, subtitle) }
        )
    }
}

@Composable
private fun MainTabContent(
    uiState: ViperUiState,
    viewModel: ViperViewModel,
    modifier: Modifier = Modifier
) {
    when (uiState.selectedTab) {
        ViperTab.EQUALIZER -> EqualizerScreen(
            uiState = uiState,
            onSelectRoute = viewModel::selectOutputRoute,
            onSelectEqMode = viewModel::selectEqMode,
            onUpdateBand = viewModel::updateBandGain,
            onUpdateDynamicEqBand = viewModel::updateDynamicEqBand,
            onApplyPreset = viewModel::applyPreset,
            onSelectPresetIntensity = viewModel::setPresetIntensity,
            onApplyGlobalIntensity = viewModel::applyGlobalIntensity,
            onFlatten = viewModel::flattenEqualizer,
            onOpenSavePreset = { viewModel.setSavePresetDialogVisible(true) },
            onToggleAudition = viewModel::toggleAuditionSynth,
            onPickLocalAudio = viewModel::playLocalAudioUri,
            onStopLocalAudio = viewModel::stopLocalPlayback,
            onSelectAudioQuality = viewModel::setAudioQuality,
            onToggleAutoHeadroom = viewModel::setAutoHeadroomProtection,
            modifier = modifier
        )

        ViperTab.FX_RACK -> FxRackScreen(
            uiState = uiState,
            viewModel = viewModel,
            modifier = modifier
        )

        ViperTab.HALO_RGB -> HaloVisualizerScreen(
            uiState = uiState,
            viewModel = viewModel,
            modifier = modifier
        )

        ViperTab.PROFILES -> ProfilesScreen(
            uiState = uiState,
            onSelectCategory = viewModel::setCategoryFilter,
            onSearchChange = viewModel::setSearchQuery,
            onApplyPreset = { preset ->
                viewModel.applyPreset(preset)
                viewModel.selectTab(ViperTab.EQUALIZER)
            },
            onSelectPresetIntensity = viewModel::setPresetIntensity,
            onDeleteCustomPreset = viewModel::deleteCustomPreset,
            onOpenSavePreset = { viewModel.setSavePresetDialogVisible(true) },
            onSetDdcEnabled = viewModel::setDdcEnabled,
            onSelectDdcIntensity = viewModel::setDdcIntensity,
            onSelectDdc = viewModel::selectDdcProfile,
            onDeleteCustomDdc = viewModel::deleteCustomDdc,
            onImportVdc = viewModel::importVdcUri,
            onSetConvolverEnabled = viewModel::setConvolverEnabled,
            onSelectConvolverIntensity = viewModel::setConvolverIntensity,
            onSetConvolverCrossChannel = viewModel::setConvolverCrossChannel,
            onSelectConvolver = viewModel::selectConvolverPreset,
            onDeleteCustomConvolver = viewModel::deleteCustomConvolver,
            onImportIrs = viewModel::importIrsUri,
            modifier = modifier
        )
    }
}

@Composable
private fun StudioTopHeader(
    uiState: ViperUiState,
    onToggleMaster: () -> Unit
) {
    val active = uiState.activeConfig.masterEnabled
    val haloAccent = Color(uiState.haloTelemetry.activeRgbHex)
    val rgbStripAlpha = if (uiState.haloRgbConfig.enabled && uiState.playbackState.isPlaying) {
        (0.35f + uiState.haloTelemetry.beatIntensity * 0.65f).coerceIn(0.25f, 1f)
    } else 0f

    Surface(color = ViperRack, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 16.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Brush.linearGradient(listOf(ViperEmeraldContainer, ViperSlot)))
                            .border(
                                1.dp,
                                if (active) ViperEmerald.copy(alpha = 0.65f) else ViperHairline,
                                RoundedCornerShape(10.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.GraphicEq,
                            contentDescription = "ViperFX Emblem",
                            tint = if (active) ViperEmerald else ViperInkMuted,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("ViperFX", style = MaterialTheme.typography.titleLarge, color = ViperInkPrimary)
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(ViperAmber.copy(alpha = 0.16f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            ) {
                                Text("NON-ROOT PRO", style = MaterialTheme.typography.labelSmall, color = ViperAmber)
                            }
                        }
                        Text(
                            text = "${uiState.selectedRoute.shortLabel} • ${uiState.activeConfig.eqMode.shortLabel} • ${uiState.activePresetName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = ViperInkSecondary
                        )
                    }
                }

                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onToggleMaster)
                        .minimumInteractiveComponentSize()
                        .testTag("master_power_button"),
                    shape = RoundedCornerShape(50),
                    color = if (active) ViperEmerald else ViperPanel,
                    border = BorderStroke(1.dp, if (active) ViperEmerald else ViperHairline)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PowerSettingsNew,
                            contentDescription = "Toggle Master DSP Power",
                            tint = if (active) ViperOnEmerald else ViperInkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (active) "DSP ON" else "BYPASS",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (active) ViperOnEmerald else ViperInkSecondary
                        )
                    }
                }
            }

            // Hairline divider illuminated dynamically by the iQOO Halo beat color when playing!
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (rgbStripAlpha > 0f) 2.dp else 1.dp)
                    .background(
                        if (rgbStripAlpha > 0f) haloAccent.copy(alpha = rgbStripAlpha) else ViperHairline
                    )
            )
        }
    }
}

@Composable
private fun SavePresetDialog(
    currentBands: List<Float>,
    onDismiss: () -> Unit,
    onSave: (name: String, subtitle: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var subtitle by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ViperRack,
        titleContentColor = ViperInkPrimary,
        textContentColor = ViperInkSecondary,
        shape = RoundedCornerShape(20.dp),
        title = { Text("Save Sound Profile", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MiniEqSparkline(
                    bandGains = currentBands,
                    isActive = true,
                    accentColor = ViperEmerald,
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Profile Name") },
                    placeholder = { Text("e.g. iQOO 13 IEM Bass") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("dialog_preset_name_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ViperEmerald,
                        unfocusedBorderColor = ViperHairline,
                        focusedLabelColor = ViperEmerald,
                        focusedTextColor = ViperInkPrimary,
                        unfocusedTextColor = ViperInkPrimary
                    )
                )
                OutlinedTextField(
                    value = subtitle,
                    onValueChange = { subtitle = it },
                    label = { Text("Notes (optional)") },
                    placeholder = { Text("e.g. Sub punch + wide treble") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("dialog_preset_notes_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ViperEmerald,
                        unfocusedBorderColor = ViperHairline,
                        focusedLabelColor = ViperEmerald,
                        focusedTextColor = ViperInkPrimary,
                        unfocusedTextColor = ViperInkPrimary
                    )
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, subtitle) },
                enabled = name.trim().isNotEmpty(),
                modifier = Modifier.testTag("dialog_confirm_save_preset"),
                colors = ButtonDefaults.buttonColors(containerColor = ViperEmerald, contentColor = ViperOnEmerald)
            ) {
                Text("Save Profile")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = ViperInkSecondary)
            }
        }
    )
}
