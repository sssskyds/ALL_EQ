package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SpatialAudio
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.SpeakerGroup
import androidx.compose.material.icons.filled.SpeakerPhone
import androidx.compose.material.icons.filled.SurroundSound
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.audio.DspController
import com.example.audio.DspState
import com.example.audio.player.HybridPlaybackState
import com.example.model.AgcStrength
import com.example.model.AnalogXLevel
import com.example.model.BassMode
import com.example.model.ClarityMode
import com.example.model.ClassicEnhancersConfig
import com.example.model.CureTechLevel
import com.example.model.DspConfig
import com.example.model.DynamicSystemDevice
import com.example.model.EffectIntensity
import com.example.model.FetCompressorConfig
import com.example.model.MbcBandConfig
import com.example.model.ModulationEffect
import com.example.model.OutputRoute
import com.example.model.ReverbSpace
import com.example.model.VheQuality
import com.example.model.formatFrequency
import com.example.ui.components.ChoiceChips
import com.example.ui.components.IntensityModeRow
import com.example.ui.components.LabeledStudioSlider
import com.example.ui.components.NoticeBar
import com.example.ui.components.PanelHeader
import com.example.ui.components.QuietButton
import com.example.ui.components.SettingToggleRow
import com.example.ui.components.StudioModuleCard
import com.example.ui.components.StudioPanel
import com.example.ui.components.formatDb
import com.example.ui.theme.ViperAmber
import com.example.ui.theme.ViperCyan
import com.example.ui.theme.ViperEmerald
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkSecondary
import com.example.ui.theme.ViperSlot
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class FxSection(val label: String) {
    TONE("Tone & Analog"),
    SPATIAL("Spatial & FX"),
    DYNAMICS("Dynamics & Output")
}

private const val PLAYER_ONLY = "PLAYER ONLY"
private const val SIMPLER = "SIMPLER IN OTHER APPS"

/** Changes the sound. All changes with the same key that follow each other quickly are one step for "Undo". */
private typealias Edit = (key: String?, change: (DspConfig) -> DspConfig) -> Unit

@Composable
fun FxRackScreen(
    state: DspState,
    playback: HybridPlaybackState,
    controller: DspController,
    onPlayDemo: () -> Unit,
    modifier: Modifier = Modifier
) {
    var section by rememberSaveable { mutableStateOf(FxSection.TONE) }
    val config = state.config
    key(section) {
        Column(
            modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ChoiceChips(FxSection.entries, section, FxSection::label, ViperEmerald, tag = { "fx_section_${it.name.lowercase()}" }) { section = it }
            when (section) {
                FxSection.TONE -> ToneSection(config, controller::edit)
                FxSection.SPATIAL -> {
                    if (!playback.isPlaying) ReachNotice(onPlayDemo)
                    SpatialSection(config, state.settings.globalMixMode, controller::edit)
                }
                FxSection.DYNAMICS -> DynamicsSection(config, state.route, controller::edit)
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ReachNotice(onPlayDemo: () -> Unit) {
    NoticeBar(
        text = "Android offers other apps only simple surround and reverb. The full effects work in this app's player, and for apps you capture (System tab).",
        icon = Icons.Filled.Info,
        accentColor = ViperCyan,
        modifier = Modifier.testTag("spatial_routing_banner")
    ) {
        QuietButton("Hear them with a demo", Modifier.testTag("spatial_preview_synth_button"), Icons.Filled.PlayArrow, ViperCyan, onClick = onPlayDemo)
    }
}

@Composable
private fun PercentSlider(label: String, value: Int, color: Color, tag: String, edit: Edit, change: (DspConfig, Int) -> DspConfig) {
    LabeledStudioSlider(label, "$value%", value.toFloat(), 0f..100f, color, tag) { v -> edit(tag) { change(it, v.roundToInt()) } }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary)

private fun halves(value: Float): Float = (value * 2f).roundToInt() / 2f

// region Tone

@Composable
private fun ToneSection(c: DspConfig, edit: Edit) {
    StudioModuleCard(
        "ViPER Bass", "More weight in the bass, in three characters", Icons.Filled.SpeakerGroup, ViperAmber, c.bassEnabled, "switch_viper_bass",
        { on -> edit(null) { it.copy(bassEnabled = on) } }
    ) {
        ChoiceChips(BassMode.entries, c.bassMode, BassMode::label, ViperAmber, tag = { "bass_mode_${it.name.lowercase()}" }) { v -> edit(null) { it.copy(bassMode = v) } }
        Hint(c.bassMode.description)
        IntensityModeRow(c.bassIntensity, ViperAmber, tagPrefix = "bass_intensity") { v -> edit(null) { it.copy(bassIntensity = v) } }
        PercentSlider("Bass boost", c.bassStrength, ViperAmber, "slider_bass_strength", edit) { s, v -> s.copy(bassStrength = v) }
        LabeledStudioSlider("Frequency", "${c.bassFrequencyHz} Hz", c.bassFrequencyHz.toFloat(), 40f..100f, ViperAmber, "slider_bass_freq") { v ->
            edit("slider_bass_freq") { it.copy(bassFrequencyHz = (v / 5f).roundToInt() * 5) }
        }
    }

    StudioModuleCard(
        "ViPER Clarity", "Clearer voices and treble", Icons.Filled.AutoAwesome, ViperCyan, c.clarityEnabled, "switch_viper_clarity",
        { on -> edit(null) { it.copy(clarityEnabled = on) } }
    ) {
        ChoiceChips(ClarityMode.entries, c.clarityMode, ClarityMode::label, ViperCyan, tag = { "clarity_mode_${it.name.lowercase()}" }) { v -> edit(null) { it.copy(clarityMode = v) } }
        Hint(c.clarityMode.description)
        IntensityModeRow(c.clarityIntensity, ViperCyan, tagPrefix = "clarity_intensity") { v -> edit(null) { it.copy(clarityIntensity = v) } }
        PercentSlider("Clarity", c.clarityBoost, ViperCyan, "slider_clarity_boost", edit) { s, v -> s.copy(clarityBoost = v) }
    }

    StudioModuleCard(
        "Spectrum Extension (VSE)", "Adds overtones that MP3, AAC and OGG files lose", Icons.Filled.GraphicEq, ViperEmerald, c.vseEnabled, "switch_vse",
        { on -> edit(null) { it.copy(vseEnabled = on) } }, badge = SIMPLER, note = "Other apps get more treble instead of new overtones."
    ) {
        IntensityModeRow(c.vseIntensity, ViperEmerald, tagPrefix = "vse_intensity") { v -> edit(null) { it.copy(vseIntensity = v) } }
        PercentSlider("Extension", c.vseStrength, ViperEmerald, "slider_vse_strength", edit) { s, v -> s.copy(vseStrength = v) }
    }

    StudioModuleCard(
        "Dynamic System", "Bass and treble for a type of headphone, tuned by ear", Icons.Filled.HeadsetMic, ViperEmerald, c.dynamicSystemEnabled, "switch_dynamic_system",
        { on -> edit(null) { it.copy(dynamicSystemEnabled = on) } }
    ) {
        ChoiceChips(DynamicSystemDevice.entries, c.dynamicSystemDevice, DynamicSystemDevice::label, ViperEmerald) { v -> edit(null) { it.copy(dynamicSystemDevice = v) } }
        IntensityModeRow(c.dynamicSystemIntensity, ViperEmerald, tagPrefix = "dynsys_intensity") { v -> edit(null) { it.copy(dynamicSystemIntensity = v) } }
        PercentSlider("Dynamic bass", c.dynamicBassPct, ViperEmerald, "slider_dynamic_bass", edit) { s, v -> s.copy(dynamicBassPct = v) }
    }

    StudioModuleCard(
        "Tube Simulator (6N1J)", "Warm overtones like a tube amplifier", Icons.Filled.Whatshot, ViperAmber, c.tube6n1jEnabled, "switch_tube_6n1j",
        { on -> edit(null) { it.copy(tube6n1jEnabled = on) } }, badge = SIMPLER, note = "Other apps get its tone, without the overtones."
    ) {
        IntensityModeRow(c.tube6n1jIntensity, ViperAmber, "Warmth", "tube_intensity", isFactor = false) { v -> edit(null) { it.copy(tube6n1jIntensity = v) } }
    }

    StudioModuleCard(
        "AnalogX Class-A Amp", "Rich saturation like an analog amplifier", Icons.Filled.Whatshot, ViperAmber, c.analogXEnabled, "switch_analogx",
        { on -> edit(null) { it.copy(analogXEnabled = on) } }, badge = SIMPLER, note = "Other apps get its tone, without the saturation."
    ) {
        ChoiceChips(AnalogXLevel.entries, c.analogXLevel, AnalogXLevel::label, ViperAmber, tag = { "analogx_${it.name.lowercase()}" }) { v -> edit(null) { it.copy(analogXLevel = v) } }
    }

    ClassicEnhancers(c.classicEnhancers) { key, change -> edit(key) { it.copy(classicEnhancers = change(it.classicEnhancers)) } }
}

/** One of the seven enhancers, as a view on the settings they share. */
private class Enhancer(
    val name: String,
    val description: String,
    val tag: String,
    val color: Color,
    val isOn: (ClassicEnhancersConfig) -> Boolean,
    val level: (ClassicEnhancersConfig) -> Int,
    val intensity: (ClassicEnhancersConfig) -> EffectIntensity,
    val set: (ClassicEnhancersConfig, on: Boolean, level: Int, intensity: EffectIntensity) -> ClassicEnhancersConfig
)

private val enhancers = listOf(
    Enhancer("X-Bass", "Deep bass", "xbass", ViperAmber, { it.xBassEnabled }, { it.xBassLevel }, { it.xBassIntensity }) { c, on, l, i ->
        c.copy(xBassEnabled = on, xBassLevel = l, xBassIntensity = i)
    },
    Enhancer("X-Wide", "Wider stereo", "xwide", ViperCyan, { it.xWideEnabled }, { it.xWideLevel }, { it.xWideIntensity }) { c, on, l, i ->
        c.copy(xWideEnabled = on, xWideLevel = l, xWideIntensity = i)
    },
    Enhancer("BBE Exciter", "Fresher treble, firmer bass", "bbe", ViperEmerald, { it.bbeEnabled }, { it.bbeLevel }, { it.bbeIntensity }) { c, on, l, i ->
        c.copy(bbeEnabled = on, bbeLevel = l, bbeIntensity = i)
    },
    Enhancer("BBE ViVA Spatializer", "Wider stereo with more presence", "bbe_viva", ViperCyan, { it.bbeVivaEnabled }, { it.bbeVivaLevel }, { it.bbeVivaIntensity }) { c, on, l, i ->
        c.copy(bbeVivaEnabled = on, bbeVivaLevel = l, bbeVivaIntensity = i)
    },
    Enhancer("Crystalizer", "Livelier attacks. Other apps get its tone only", "crystalizer", ViperEmerald, { it.crystalizerEnabled }, { it.crystalizerLevel }, { it.crystalizerIntensity }) { c, on, l, i ->
        c.copy(crystalizerEnabled = on, crystalizerLevel = l, crystalizerIntensity = i)
    },
    Enhancer("AM3D Audio Enhancer", "Fuller sound", "am3d", ViperAmber, { it.am3dEnabled }, { it.am3dLevel }, { it.am3dIntensity }) { c, on, l, i ->
        c.copy(am3dEnabled = on, am3dLevel = l, am3dIntensity = i)
    },
    Enhancer("Bongiovi DPS", "More punch and brilliance", "bongiovi", ViperEmerald, { it.bongioviDpsEnabled }, { it.bongioviLevel }, { it.bongioviIntensity }) { c, on, l, i ->
        c.copy(bongioviDpsEnabled = on, bongioviLevel = l, bongioviIntensity = i)
    }
)

@Composable
private fun ClassicEnhancers(c: ClassicEnhancersConfig, edit: (key: String?, (ClassicEnhancersConfig) -> ClassicEnhancersConfig) -> Unit) {
    val count = enhancers.count { it.isOn(c) }
    StudioPanel(accentColor = ViperCyan.takeIf { count > 0 }) {
        PanelHeader(
            "Classic Sound Enhancers", if (count == 0) "Seven finished sounds. All are off" else "$count of ${enhancers.size} on. They add up, so start with one",
            Icons.Filled.Tune, ViperCyan, Modifier.testTag("classic_enhancers"), active = count > 0
        ) {
            if (count > 0) QuietButton("All off", Modifier.testTag("classic_enhancers_off"), accentColor = ViperCyan) { edit(null) { it.allOff() } }
        }
        enhancers.forEach { e ->
            HorizontalDivider(color = ViperHairline)
            fun set(key: String?, on: Boolean? = null, level: Int? = null, intensity: EffectIntensity? = null) =
                edit(key) { e.set(it, on ?: e.isOn(it), level ?: e.level(it), intensity ?: e.intensity(it)) }
            SettingToggleRow(e.name, e.description, e.isOn(c), "switch_${e.tag}", e.color) { set(null, on = it) }
            if (e.isOn(c)) {
                IntensityModeRow(e.intensity(c), e.color, tagPrefix = "${e.tag}_intensity") { set(null, intensity = it) }
                LabeledStudioSlider(e.name, "${e.level(c)}%", e.level(c).toFloat(), 0f..100f, e.color, "slider_${e.tag}") { set("slider_${e.tag}", level = it.roundToInt()) }
            }
        }
    }
}

// endregion
// region Spatial

private const val VIRTUALIZER = "Other apps use the phone's virtualizer, or a simple widening if there is none."

@Composable
private fun SpatialSection(c: DspConfig, globalMix: Boolean, edit: Edit) {
    StudioModuleCard(
        "Field Surround", "A wider stage", Icons.Filled.SpatialAudio, ViperCyan, c.virtualizerEnabled, "switch_field_surround",
        { on -> edit(null) { it.copy(virtualizerEnabled = on) } }, badge = SIMPLER, note = "$VIRTUALIZER They ignore the mid image."
    ) {
        IntensityModeRow(c.surroundIntensity, ViperCyan, tagPrefix = "surround_intensity") { v -> edit(null) { it.copy(surroundIntensity = v) } }
        PercentSlider("Width", c.stereoWidth, ViperCyan, "slider_stereo_width", edit) { s, v -> s.copy(stereoWidth = v) }
        PercentSlider("Mid image", c.midImageStrength, ViperCyan, "slider_mid_image", edit) { s, v -> s.copy(midImageStrength = v) }
    }

    StudioModuleCard(
        "Headphone Surround+ (VHE)", "Reflections of a small room, for headphones", Icons.Filled.Headphones, ViperCyan, c.vheEnabled, "switch_vhe",
        { on -> edit(null) { it.copy(vheEnabled = on) } }, badge = SIMPLER, note = VIRTUALIZER
    ) {
        ChoiceChips(VheQuality.entries, c.vheQuality, VheQuality::label, ViperCyan, tag = { "vhe_${it.name.lowercase()}" }) { v -> edit(null) { it.copy(vheQuality = v) } }
        IntensityModeRow(c.surroundIntensity, ViperCyan, "Strength (shared with Field Surround)", "vhe_intensity") { v -> edit(null) { it.copy(surroundIntensity = v) } }
    }

    StudioModuleCard(
        "Differential Surround (Haas)", "Delays one side by a few milliseconds", Icons.Filled.SurroundSound, ViperEmerald, c.differentialSurroundEnabled, "switch_haas",
        { on -> edit(null) { it.copy(differentialSurroundEnabled = on) } }, badge = SIMPLER, note = VIRTUALIZER
    ) {
        IntensityModeRow(c.differentialIntensity, ViperEmerald, tagPrefix = "haas_intensity", isFactor = false) { v -> edit(null) { it.copy(differentialIntensity = v) } }
        LabeledStudioSlider("Delay", "${c.differentialDelayMs} ms", c.differentialDelayMs.toFloat(), 1f..20f, ViperEmerald, "slider_haas_ms") { v ->
            edit("slider_haas_ms") { it.copy(differentialDelayMs = v.roundToInt()) }
        }
    }

    StudioModuleCard(
        "3-Band Stereo Imager", "Width of bass, mids and treble. 50% leaves a band as it is", Icons.Filled.GraphicEq, ViperCyan, c.stereoImagerEnabled, "switch_imager",
        { on -> edit(null) { it.copy(stereoImagerEnabled = on) } }, badge = SIMPLER, note = "$VIRTUALIZER They cannot make the stage narrower."
    ) {
        IntensityModeRow(c.imagerIntensity, ViperCyan, tagPrefix = "imager_intensity") { v -> edit(null) { it.copy(imagerIntensity = v) } }
        PercentSlider("Bass width", c.imagerLowWidth, ViperAmber, "slider_imager_low", edit) { s, v -> s.copy(imagerLowWidth = v) }
        PercentSlider("Mid width", c.imagerMidWidth, ViperEmerald, "slider_imager_mid", edit) { s, v -> s.copy(imagerMidWidth = v) }
        PercentSlider("Treble width", c.imagerHighWidth, ViperCyan, "slider_imager_high", edit) { s, v -> s.copy(imagerHighWidth = v) }
    }

    StudioModuleCard(
        "Reverberation", "The sound of a room", Icons.Filled.BlurOn, ViperCyan, c.reverbEnabled, "switch_reverb",
        { on -> edit(null) { it.copy(reverbEnabled = on, reverbSpace = if (it.reverbSpace == ReverbSpace.NONE) ReverbSpace.SMALL_ROOM else it.reverbSpace) } },
        badge = SIMPLER,
        note = if (globalMix) "Other apps have no reverb while \"All apps at once\" is on (System tab), because Android does not allow it."
        else "Other apps use the phone's own reverb with the chosen room. The sliders do not change it."
    ) {
        ChoiceChips(ReverbSpace.entries - ReverbSpace.NONE, c.reverbSpace, ReverbSpace::label, ViperCyan, tag = { "reverb_${it.name.lowercase()}" }) { v -> edit(null) { it.copy(reverbSpace = v) } }
        IntensityModeRow(c.reverbIntensity, ViperCyan, tagPrefix = "reverb_intensity") { v -> edit(null) { it.copy(reverbIntensity = v) } }
        PercentSlider("Room size", c.reverbRoomSize, ViperCyan, "slider_rev_room", edit) { s, v -> s.copy(reverbRoomSize = v) }
        PercentSlider("Width", c.reverbSoundField, ViperCyan, "slider_rev_field", edit) { s, v -> s.copy(reverbSoundField = v) }
        PercentSlider("Damping", c.reverbDamping, ViperCyan, "slider_rev_damp", edit) { s, v -> s.copy(reverbDamping = v) }
        PercentSlider("Reverb level", c.reverbWetSignal, ViperEmerald, "slider_rev_wet", edit) { s, v -> s.copy(reverbWetSignal = v) }
        PercentSlider("Original level", c.reverbDrySignal, ViperAmber, "slider_rev_dry", edit) { s, v -> s.copy(reverbDrySignal = v) }
    }

    StudioModuleCard(
        "Special Modulation FX", "Flanger, chorus, phaser and robot voices", Icons.Filled.Waves, ViperAmber, c.modulationEffect != ModulationEffect.OFF, "switch_modulation_fx",
        { on -> edit(null) { it.copy(modulationEffect = if (on) ModulationEffect.FLANGE else ModulationEffect.OFF) } }, badge = PLAYER_ONLY
    ) {
        ChoiceChips(ModulationEffect.entries - ModulationEffect.OFF, c.modulationEffect, ModulationEffect::label, ViperAmber, tag = { "modulation_${it.name.lowercase()}" }) { v ->
            edit(null) { it.copy(modulationEffect = v) }
        }
        Hint(c.modulationEffect.description)
        IntensityModeRow(c.modulationIntensity, ViperAmber, tagPrefix = "modulation_intensity") { v -> edit(null) { it.copy(modulationIntensity = v) } }
        PercentSlider("Depth", c.modulationDepth, ViperAmber, "slider_mod_depth", edit) { s, v -> s.copy(modulationDepth = v) }
        PercentSlider("Speed", c.modulationRate, ViperCyan, "slider_mod_rate", edit) { s, v -> s.copy(modulationRate = v) }
    }
}

// endregion
// region Dynamics

@Composable
private fun DynamicsSection(c: DspConfig, route: OutputRoute, edit: Edit) {
    OutputPanel(c, edit)

    StudioModuleCard(
        "Output Limiter", "Turns loud peaks down before they distort", Icons.Filled.Shield, ViperAmber, c.limiterEnabled, "switch_limiter",
        { on -> edit(null) { it.copy(limiterEnabled = on) } }
    ) {
        LabeledStudioSlider("Highest level", formatDb(c.limiterThresholdDb, unit = true), c.limiterThresholdDb, -12f..0f, ViperAmber, "slider_limiter_threshold") { v ->
            edit("slider_limiter_threshold") { it.copy(limiterThresholdDb = halves(v)) }
        }
    }

    StudioModuleCard(
        "Playback Gain Control (AGC)", "Plays quiet and loud tracks equally loud", Icons.AutoMirrored.Filled.VolumeUp, ViperEmerald, c.agcEnabled, "switch_agc",
        { on -> edit(null) { it.copy(agcEnabled = on) } }, badge = SIMPLER,
        note = if (c.mbcEnabled || c.eqMode.isDynamic) "Other apps do without it while the multiband compressor or the dynamic equalizer is on."
        else "Other apps use a slow compressor for it, which is less exact."
    ) {
        ChoiceChips(AgcStrength.entries, c.agcStrength, AgcStrength::label, ViperEmerald, tag = { "agc_${it.name.lowercase()}" }) { v -> edit(null) { it.copy(agcStrength = v) } }
        LabeledStudioSlider("Target loudness", String.format(Locale.US, "%.1f LUFS", c.targetLufs), c.targetLufs, -18f..-9f, ViperCyan, "slider_target_lufs") { v ->
            edit("slider_target_lufs") { it.copy(targetLufs = halves(v)) }
        }
        LabeledStudioSlider("Highest gain", "${c.agcMaxGainX}×", c.agcMaxGainX.toFloat(), 1f..16f, ViperEmerald, "slider_agc_gain") { v ->
            edit("slider_agc_gain") { it.copy(agcMaxGainX = v.roundToInt()) }
        }
        LabeledStudioSlider("Highest output", formatDb(c.agcMaxOutputDb, unit = true), c.agcMaxOutputDb, -12f..0f, ViperAmber, "slider_agc_out") { v ->
            edit("slider_agc_out") { it.copy(agcMaxOutputDb = halves(v)) }
        }
    }

    StudioModuleCard(
        "5-Band Multiband Compressor", "Evens out loudness in five frequency ranges", Icons.Filled.Compress, ViperAmber, c.mbcEnabled, "switch_mbc",
        { on -> edit(null) { it.copy(mbcEnabled = on) } }
    ) {
        IntensityModeRow(c.mbcIntensity, ViperAmber, tagPrefix = "mbc_intensity", isFactor = false) { v -> edit(null) { it.copy(mbcIntensity = v) } }
        MultibandSettings(c.mbcBands, edit)
    }

    val fet = c.fetCompressor
    fun fet(key: String?, change: (FetCompressorConfig) -> FetCompressorConfig) = edit(key) { it.copy(fetCompressor = change(it.fetCompressor)) }
    StudioModuleCard(
        "FET Compressor", "Fast compressor in the style of studio units", Icons.Filled.Compress, ViperCyan, fet.enabled, "switch_fet",
        { on -> fet(null) { it.copy(enabled = on) } }
    ) {
        IntensityModeRow(c.fetIntensity, ViperCyan, tagPrefix = "fet_intensity", isFactor = false) { v -> edit(null) { it.copy(fetIntensity = v) } }
        LabeledStudioSlider("Threshold", "${fet.thresholdDb.roundToInt()} dB", fet.thresholdDb, -36f..0f, ViperCyan, "slider_fet_th") { v ->
            fet("slider_fet_th") { it.copy(thresholdDb = v.roundToInt().toFloat()) }
        }
        LabeledStudioSlider("Ratio", String.format(Locale.US, "%.1f : 1", fet.ratio), fet.ratio, 1.5f..12f, ViperCyan, "slider_fet_rt") { v -> fet("slider_fet_rt") { it.copy(ratio = halves(v)) } }
        LabeledStudioSlider("Knee", "${fet.kneeDb.roundToInt()} dB", fet.kneeDb, 0f..18f, ViperCyan, "slider_fet_kn") { v -> fet("slider_fet_kn") { it.copy(kneeDb = v.roundToInt().toFloat()) } }
        LabeledStudioSlider("Attack", "${fet.attackMs.roundToInt()} ms", fet.attackMs, 1f..50f, ViperEmerald, "slider_fet_at") { v -> fet("slider_fet_at") { it.copy(attackMs = v.roundToInt().toFloat()) } }
        LabeledStudioSlider("Release", "${fet.releaseMs.roundToInt()} ms", fet.releaseMs, 20f..300f, ViperEmerald, "slider_fet_rl") { v ->
            fet("slider_fet_rl") { it.copy(releaseMs = v.roundToInt().toFloat()) }
        }
        LabeledStudioSlider("Makeup gain", formatDb(fet.makeupGainDb, unit = true), fet.makeupGainDb, 0f..10f, ViperAmber, "slider_fet_mk") { v -> fet("slider_fet_mk") { it.copy(makeupGainDb = halves(v)) } }
    }

    StudioModuleCard(
        "Auditory System Protection (Cure Tech+)", "Softer treble and crossfeed for long listening with headphones", Icons.Filled.Hearing, ViperEmerald, c.cureTechEnabled, "switch_cure_tech",
        { on -> edit(null) { it.copy(cureTechEnabled = on) } }, badge = SIMPLER, note = "Other apps get the softer treble only."
    ) {
        ChoiceChips(CureTechLevel.entries, c.cureTechLevel, CureTechLevel::label, ViperEmerald, tag = { "cure_tech_${it.name.lowercase()}" }) { v -> edit(null) { it.copy(cureTechLevel = v) } }
    }

    StudioModuleCard(
        "Speaker Optimization", "Clearer sound from the phone's speaker", Icons.Filled.Speaker, ViperAmber, c.speakerOptimizationEnabled, "switch_speaker_opt",
        { on -> edit(null) { it.copy(speakerOptimizationEnabled = on) } },
        note = if (route == OutputRoute.SPEAKER) null else "It only works while the sound comes from the phone's speaker."
    ) {
        IntensityModeRow(c.speakerOptIntensity, ViperAmber, tagPrefix = "speaker_opt_intensity") { v -> edit(null) { it.copy(speakerOptIntensity = v) } }
    }
}

@Composable
private fun OutputPanel(c: DspConfig, edit: Edit) {
    StudioPanel {
        PanelHeader("Output Level & Balance", "How loud everything is in the end", Icons.Filled.SpeakerPhone, ViperAmber)
        LabeledStudioSlider("Output gain", formatDb(c.outputGainDb, unit = true), c.outputGainDb, -12f..10f, ViperEmerald, "slider_output_gain") { v ->
            edit("slider_output_gain") { it.copy(outputGainDb = halves(v)) }
        }
        Text("Master Gate Punch", style = MaterialTheme.typography.bodyMedium, color = ViperInkSecondary)
        ChoiceChips(EffectIntensity.entries, c.masterGateIntensity, { formatDb(c.copy(masterGateIntensity = it).masterGateDb, unit = true) }, ViperAmber, tag = { "master_gate_intensity_${it.name.lowercase()}" }) { v ->
            edit(null) { it.copy(masterGateIntensity = v) }
        }
        val percent = (abs(c.channelPan) * 100).roundToInt()
        LabeledStudioSlider(
            "Left / right balance", if (percent == 0) "Center" else if (c.channelPan < 0) "Left $percent%" else "Right $percent%", c.channelPan, -1f..1f, ViperCyan, "slider_channel_pan"
        ) { v -> edit("slider_channel_pan") { it.copy(channelPan = (v * 20f).roundToInt() / 20f) } }
        HorizontalDivider(color = ViperHairline)
        SettingToggleRow(
            "Auto Headroom", "Lowers everything by the highest boost, so that boosts cannot clip", c.autoHeadroomProtection, "switch_auto_headroom"
        ) { on -> edit(null) { it.copy(autoHeadroomProtection = on) } }
    }
}

@Composable
private fun MultibandSettings(bands: List<MbcBandConfig>, edit: Edit) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val i = selected.coerceIn(0, bands.lastIndex)
    val band = bands[i]
    fun change(key: String, change: (MbcBandConfig) -> MbcBandConfig) = edit(key) { c -> c.copy(mbcBands = c.mbcBands.mapIndexed { n, b -> if (n == i) change(b) else b }) }
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ViperSlot).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ChoiceChips(bands.indices.toList(), i, { bands[it].label }, ViperAmber, tag = { "mbc_band_$it" }) { selected = it }
        Hint(if (i == 0) "Up to ${formatFrequency(band.cutoffHz)}" else "${formatFrequency(bands[i - 1].cutoffHz)} to ${formatFrequency(band.cutoffHz)}")
        LabeledStudioSlider("Threshold", "${band.thresholdDb.roundToInt()} dB", band.thresholdDb, -36f..0f, ViperAmber, "slider_mbc_th_$i") { v ->
            change("slider_mbc_th_$i") { it.copy(thresholdDb = v.roundToInt().toFloat()) }
        }
        LabeledStudioSlider("Ratio", String.format(Locale.US, "%.1f : 1", band.ratio), band.ratio, 1f..8f, ViperCyan, "slider_mbc_rt_$i") { v ->
            change("slider_mbc_rt_$i") { it.copy(ratio = (v * 10f).roundToInt() / 10f) }
        }
        LabeledStudioSlider("Gain", formatDb(band.postGainDb, unit = true), band.postGainDb, -6f..6f, ViperEmerald, "slider_mbc_gn_$i") { v ->
            change("slider_mbc_gn_$i") { it.copy(postGainDb = halves(v)) }
        }
    }
}

// endregion
