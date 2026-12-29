package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.DspController
import com.example.audio.DspState
import com.example.audio.EngineDiagnostics
import com.example.audio.dsp.ToneCurve
import com.example.audio.dsp.ToneEngine
import com.example.audio.player.HybridPlaybackState
import com.example.model.AgcStrength
import com.example.model.AnalogXLevel
import com.example.model.CureTechLevel
import com.example.model.DspConfig
import com.example.model.DynamicEqBandParams
import com.example.model.EffectIntensity
import com.example.model.EqMode
import com.example.model.OutputRoute
import com.example.model.formatFrequency
import com.example.ui.ViperViewModel
import com.example.ui.components.GraphNode
import com.example.ui.components.IntensityModeRow
import com.example.ui.components.LabeledStudioSlider
import com.example.ui.components.LevelMeter
import com.example.ui.components.ModeChip
import com.example.ui.components.NoticeAction
import com.example.ui.components.NoticeBar
import com.example.ui.components.PanelHeader
import com.example.ui.components.PrecisionVerticalFader
import com.example.ui.components.QuietButton
import com.example.ui.components.ResponseGraph
import com.example.ui.components.StudioButton
import com.example.ui.components.StudioPanel
import com.example.ui.components.rememberLiveAudio
import com.example.ui.components.snapGain
import com.example.ui.theme.ViperAmber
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
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun EqualizerScreen(
    state: DspState,
    diagnostics: EngineDiagnostics,
    playback: HybridPlaybackState,
    viewModel: ViperViewModel,
    onOpenSystem: () -> Unit,
    modifier: Modifier = Modifier
) {
    val controller = viewModel.controller
    val config = state.config
    val active = state.settings.masterEnabled
    val engine = if (playback.isPlaying) ToneEngine.IN_APP else ToneEngine.SYSTEM_WIDE
    val curve = remember(state.heard, engine) { ToneCurve(state.heard, engine) }
    val live = rememberLiveAudio(viewModel.player, playback.isPlaying)
    var selectedFilter by rememberSaveable { mutableIntStateOf(0) }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutputRouteStrip(state.route, state.output.route, onSelect = controller::selectRoute)
        Notices(state, diagnostics, controller, onOpenSystem)
        EqModeStrip(config.eqMode, onSelect = controller::selectEqMode)

        if (config.eqMode.isParametric) {
            val filters = config.parametricFilters
            ResponseGraph(
                curve = curve,
                nodes = remember(filters, config.parametricPreampDb) {
                    filters.map { GraphNode(it.frequencyHz, if (it.type.hasGain) it.gainDb else 0f, it.enabled, zeroDb = config.parametricPreampDb) }
                },
                active = active,
                spectrum = { live.spectrum },
                selectedNode = selectedFilter,
                onSelectNode = { selectedFilter = it },
                onMoveNode = { i, hz, db ->
                    controller.edit("filter_$i") { c -> c.withFilter(i) { it.copy(frequencyHz = roundFrequency(hz), gainDb = if (it.type.hasGain) roundGain(db) else it.gainDb) } }
                }
            )
        } else {
            ResponseGraph(
                curve = curve,
                nodes = remember(config.eqMode, config.bandGains) { config.eqMode.frequenciesHz.mapIndexed { i, hz -> GraphNode(hz.toFloat(), config.bandGains.getOrElse(i) { 0f }) } },
                active = active,
                spectrum = { live.spectrum },
                onDraw = { changes ->
                    controller.edit("draw") { c -> c.copy(bandGains = c.bandGains.mapIndexed { i, db -> changes[i]?.let(::snapGain) ?: db }) }
                }
            )
        }
        LevelLine(curve, config, playback.isPlaying) { LevelMeter(live, Modifier.fillMaxWidth()) }
        PresetCarousel(state, onSelect = controller::selectPreset)

        if (config.eqMode.isParametric) {
            ParametricEditor(config, active, selectedFilter, onSelect = { selectedFilter = it }, onEdit = controller::edit, onFlatten = controller::flatten, onImport = viewModel::importFilters)
        } else {
            FaderConsole(config, active, onEdit = controller::edit, onFlatten = controller::flatten)
        }
        StrengthPanel(config, onEdit = controller::edit, onMessage = { controller.message(it) })
        ListenPanel(playback, onOpen = viewModel::playFiles, onDemo = { if (playback.special != null && !playback.isCapture) viewModel.player.stop() else viewModel.playDemo() })
        Spacer(modifier = Modifier.height(4.dp))
    }
}

/** Changes one filter of the parametric equalizer. */
internal fun DspConfig.withFilter(index: Int, change: (com.example.model.ParametricFilter) -> com.example.model.ParametricFilter): DspConfig =
    copy(parametricFilters = parametricFilters.mapIndexed { i, f -> if (i == index) change(f) else f })

// region Output

@Composable
private fun OutputRouteStrip(selected: OutputRoute, playing: OutputRoute, onSelect: (OutputRoute) -> Unit) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(ViperRack)
            .border(1.dp, ViperHairline, RoundedCornerShape(14.dp))
            .padding(4.dp)
            .selectableGroup()
    ) {
        // Two rows where the names would not fit into one: on narrow screens and with large text.
        val inOneRow = if (maxWidth / LocalDensity.current.fontScale < 300.dp) 2 else 4
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutputRoute.entries.chunked(inOneRow).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { route -> RouteButton(route, isSelected = route == selected, isPlaying = route == playing, Modifier.weight(1f)) { onSelect(route) } }
                }
            }
        }
    }
}

@Composable
private fun RouteButton(route: OutputRoute, isSelected: Boolean, isPlaying: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (isSelected) ViperPanel else ViperRack)
            .then(if (isSelected) Modifier.border(1.dp, ViperEmerald.copy(alpha = 0.5f), RoundedCornerShape(10.dp)) else Modifier)
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onSelect)
            .semantics { contentDescription = route.label + if (isPlaying) ", playing now" else "" }
            .padding(vertical = 8.dp, horizontal = 4.dp)
            .testTag("route_${route.name.lowercase()}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(routeIcon(route), contentDescription = null, tint = if (isSelected) ViperEmerald else ViperInkSecondary, modifier = Modifier.size(18.dp))
            if (isPlaying) Box(Modifier.size(6.dp).clip(CircleShape).background(ViperEmerald))
        }
        Text(
            route.shortLabel, style = MaterialTheme.typography.labelSmall, color = if (isSelected) ViperInkPrimary else ViperInkSecondary,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

internal fun routeIcon(route: OutputRoute): ImageVector = when (route) {
    OutputRoute.HEADSET -> Icons.Filled.Headphones
    OutputRoute.BLUETOOTH -> Icons.Filled.BluetoothAudio
    OutputRoute.SPEAKER -> Icons.Filled.Speaker
    OutputRoute.USB_DAC -> Icons.Filled.Usb
}

/** Only what the user should know right now. */
@Composable
private fun Notices(state: DspState, diagnostics: EngineDiagnostics, controller: DspController, onOpenSystem: () -> Unit) {
    if (diagnostics.hal.blocked && state.settings.masterEnabled) NoticeBar(
        title = "Another equalizer is in control",
        text = "Android lets only one app at a time change a sound. Switch off the other equalizer or the sound effects of your phone (for example Dolby or Dirac, in the sound settings).",
        icon = Icons.Filled.Warning,
        accentColor = ViperAmber,
        modifier = Modifier.testTag("oem_control_alert_banner")
    )
    state.rule?.let { rule ->
        NoticeBar(
            text = "${rule.appLabel} has its own sound. What you change now is kept for this app only.",
            icon = Icons.Filled.Apps,
            accentColor = ViperCyan,
            modifier = Modifier.testTag("rule_banner")
        ) {
            NoticeAction("Use my sound", ViperCyan, onClick = controller::dismissRule)
            NoticeAction("App rules", ViperCyan, onClick = onOpenSystem)
        }
    }
    if (state.loaded && state.route != state.output.route) NoticeBar(
        text = "The sound comes from ${state.output.deviceName}, but the profile for ${state.route.label} is in use.",
        icon = routeIcon(state.output.route),
        accentColor = ViperAmber,
        modifier = Modifier.testTag("route_banner")
    ) {
        NoticeAction("Use ${state.output.route.shortLabel}", ViperAmber) { controller.selectRoute(state.output.route) }
    }
}

// endregion

@Composable
private fun EqModeStrip(selected: EqMode, onSelect: (EqMode) -> Unit) {
    LazyRow(
        modifier = Modifier.selectableGroup(),
        state = rememberLazyListState(initialFirstVisibleItemIndex = max(0, selected.ordinal - 1)),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(EqMode.entries) { mode ->
            ModeChip(
                label = mode.shortLabel,
                selected = selected == mode,
                accentColor = if (mode.isDynamic) ViperAmber else if (mode.isParametric) ViperCyan else ViperEmerald,
                testTag = "eq_mode_${mode.name.lowercase()}",
                onClick = { onSelect(mode) }
            )
        }
    }
}

/** What the settings mean for the level. While the app's own player runs, also what is measured. */
@Composable
private fun LevelLine(curve: ToneCurve, config: DspConfig, isPlaying: Boolean, meter: @Composable () -> Unit) {
    val (text, isWarning) = remember(curve, config) { levelText(curve, config) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (isPlaying) meter()
        Text(text, style = MaterialTheme.typography.bodySmall, color = if (isWarning) ViperAmber else ViperInkMuted, modifier = Modifier.testTag("level_text"))
    }
}

internal fun levelText(curve: ToneCurve, config: DspConfig): Pair<String, Boolean> {
    val boost = max(0.0, curve.peakDb)
    val lowered = -curve.headroomDb()
    val over = boost - lowered + config.outputGainDb + config.masterGateDb
    fun db(value: Double) = String.format(Locale.US, "%.1f dB", value)
    return when {
        over > 0.1 && config.limiterEnabled -> "Up to ${db(over)} louder than the recording. The limiter holds back loud passages." to true
        over > 0.1 -> "Up to ${db(over)} louder than the recording, without a limiter. Loud passages can distort." to true
        lowered > 0.1 -> "Highest boost ${db(boost)}. Auto headroom lowers everything by as much, so nothing clips." to false
        else -> "Nothing is louder than the recording, so nothing clips." to false
    }
}

@Composable
private fun PresetCarousel(state: DspState, onSelect: (String) -> Unit) {
    val presets = state.stored.allPresets
    val activeId = state.config.activePresetId
    val list = rememberLazyListState(initialFirstVisibleItemIndex = max(0, presets.indexOfFirst { it.id == activeId }))
    Column {
        Text("PRESETS", style = MaterialTheme.typography.labelMedium, color = ViperInkSecondary)
        LazyRow(state = list, modifier = Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(end = 4.dp)) {
            items(presets, key = { it.id }) { preset ->
                ModeChip(
                    label = preset.name,
                    selected = preset.id == activeId,
                    accentColor = ViperEmerald,
                    testTag = "quick_preset_${preset.id}",
                    onClick = { onSelect(preset.id) }
                )
            }
        }
    }
}

// region Sliders

@Composable
private fun FaderConsole(config: DspConfig, active: Boolean, onEdit: (String?, (DspConfig) -> DspConfig) -> Unit, onFlatten: () -> Unit) {
    val mode = config.eqMode
    StudioPanel(accentColor = ViperAmber.takeIf { mode.isDynamic }) {
        ConsoleHeader(
            title = mode.label,
            subtitle = if (mode.isDynamic) "The set boost or cut fades in as a band gets louder than its threshold" else "Drag a handle, double-tap it for zero",
            onFlatten = onFlatten
        )
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("fader_row"), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            mode.labels.forEachIndexed { i, label ->
                PrecisionVerticalFader(
                    bandIndex = i,
                    freqLabel = label,
                    spokenLabel = formatFrequency(mode.frequenciesHz[i].toFloat()),
                    gainDb = config.bandGains.getOrElse(i) { 0f },
                    active = active,
                    onGainChange = { db -> onEdit("band_$i") { c -> c.copy(bandGains = c.bandGains.mapIndexed { n, old -> if (n == i) db else old }) } }
                )
            }
        }
        if (mode.isDynamic) DynamicBandPanel(config, onEdit)
    }
}

@Composable
internal fun ConsoleHeader(title: String, subtitle: String, onFlatten: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = ViperInkPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
        }
        QuietButton("Flatten", Modifier.testTag("flatten_eq_button"), Icons.Filled.RestartAlt, accentColor = ViperInkSecondary, onClick = onFlatten)
    }
}

@Composable
private fun DynamicBandPanel(config: DspConfig, onEdit: (String?, (DspConfig) -> DspConfig) -> Unit) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val mode = config.eqMode
    val band = config.dynamicEqBands.getOrElse(selected) { DynamicEqBandParams() }
    fun change(key: String, change: (DynamicEqBandParams) -> DynamicEqBandParams) = onEdit("dynamic_${selected}_$key") { c ->
        c.copy(dynamicEqBands = c.dynamicEqBands.mapIndexed { i, b -> if (i == selected) change(b) else b })
    }
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ViperSlot).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text("REACTION OF ONE BAND", style = MaterialTheme.typography.labelMedium, color = ViperAmber)
        LazyRow(modifier = Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(mode.labels) { i, label ->
                ModeChip(label, selected == i, ViperAmber, testTag = "dynamic_band_$i") { selected = i }
            }
        }
        LabeledStudioSlider("Threshold", "${band.thresholdDb.roundToInt()} dB", band.thresholdDb, -36f..0f, ViperAmber, "slider_dyneq_threshold") { v ->
            change("threshold") { it.copy(thresholdDb = v.roundToInt().toFloat()) }
        }
        LabeledStudioSlider("Attack", "${band.attackMs.roundToInt()} ms", band.attackMs, 1f..100f, ViperEmerald, "slider_dyneq_attack") { v ->
            change("attack") { it.copy(attackMs = v.roundToInt().toFloat()) }
        }
        LabeledStudioSlider("Release", "${band.releaseMs.roundToInt()} ms", band.releaseMs, 10f..400f, ViperCyan, "slider_dyneq_release") { v ->
            change("release") { it.copy(releaseMs = v.roundToInt().toFloat()) }
        }
    }
}

// endregion

@Composable
private fun StrengthPanel(config: DspConfig, onEdit: (String?, (DspConfig) -> DspConfig) -> Unit, onMessage: (String) -> Unit) {
    val level = config.presetIntensity
    StudioPanel {
        IntensityModeRow(level, ViperEmerald, "Strength of the equalizer", "eq_preset_intensity") { v -> onEdit(null) { it.copy(presetIntensity = v) } }
        Text(level.description, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)
        QuietButton("Use ${level.label} for all effects", Modifier.fillMaxWidth().testTag("apply_global_intensity_button")) {
            onEdit(null) { it.withStrength(level) }
            onMessage("All effects are set to ${level.label}")
        }
    }
}

/** The same strength for every effect. */
internal fun DspConfig.withStrength(level: EffectIntensity): DspConfig = copy(
    presetIntensity = level, ddcIntensity = level, convolverIntensity = level, vseIntensity = level, bassIntensity = level,
    clarityIntensity = level, dynamicSystemIntensity = level, tube6n1jIntensity = level, surroundIntensity = level,
    differentialIntensity = level, imagerIntensity = level, reverbIntensity = level, modulationIntensity = level,
    mbcIntensity = level, fetIntensity = level, speakerOptIntensity = level, masterGateIntensity = level,
    analogXLevel = AnalogXLevel.entries[level.ordinal],
    agcStrength = AgcStrength.entries[level.ordinal],
    cureTechLevel = CureTechLevel.entries[level.ordinal],
    classicEnhancers = classicEnhancers.copy(
        xBassIntensity = level, xWideIntensity = level, bbeIntensity = level, bbeVivaIntensity = level,
        crystalizerIntensity = level, am3dIntensity = level, bongioviIntensity = level
    )
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListenPanel(playback: HybridPlaybackState, onOpen: (List<android.net.Uri>) -> Unit, onDemo: () -> Unit) {
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), onOpen)
    val demoPlays = playback.special != null && !playback.isCapture
    StudioPanel {
        PanelHeader(
            title = "Player with all effects",
            subtitle = "Your own files play in the best quality here, with every effect of this app",
            icon = Icons.Filled.GraphicEq,
            accentColor = ViperEmerald,
            active = playback.isPlaying
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioButton("Open files", Modifier.testTag("load_local_audio_button"), Icons.Filled.AudioFile) { files.launch(arrayOf("audio/*", "application/ogg")) }
            QuietButton(
                if (demoPlays) "Stop the demo" else "Play a demo",
                Modifier.testTag("audition_toggle_card"),
                if (demoPlays) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                onClick = onDemo
            )
        }
    }
}
