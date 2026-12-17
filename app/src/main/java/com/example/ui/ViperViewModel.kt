package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.HybridPlaybackState
import com.example.audio.ViperDspService
import com.example.audio.ViperEngineHolder
import com.example.data.DspRepository
import com.example.data.FileImportHelper
import com.example.model.AgcStrength
import com.example.model.AnalogXLevel
import com.example.model.BassMode
import com.example.model.ClarityMode
import com.example.model.ClassicEnhancersConfig
import com.example.model.ConvolverPreset
import com.example.model.CureTechLevel
import com.example.model.DdcProfile
import com.example.model.DspConfig
import com.example.model.DynamicEqBandParams
import com.example.model.DynamicSystemDevice
import com.example.model.EffectIntensity
import com.example.model.EngineDiagnostics
import com.example.model.EqBands
import com.example.model.EqMode
import com.example.model.FetCompressorConfig
import com.example.model.HaloPalette
import com.example.model.HaloPatternMode
import com.example.model.HaloRgbConfig
import com.example.model.HaloRgbTelemetry
import com.example.model.HiResAudioQuality
import com.example.model.MbcBandConfig
import com.example.model.ModulationEffect
import com.example.model.OutputRoute
import com.example.model.PerAppProfileRule
import com.example.model.PresetCatalog
import com.example.model.PresetCategory
import com.example.model.ReverbSpace
import com.example.model.SoundPreset
import com.example.model.VheQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt

enum class ViperTab {
    EQUALIZER,
    FX_RACK,
    HALO_RGB,
    PROFILES
}

data class ViperUiState(
    val selectedTab: ViperTab = ViperTab.EQUALIZER,
    val selectedRoute: OutputRoute = OutputRoute.HEADSET,
    val routeConfigs: Map<OutputRoute, DspConfig> = OutputRoute.entries.associateWith { DspConfig() },
    val customPresets: List<SoundPreset> = emptyList(),
    val customDdcProfiles: List<DdcProfile> = emptyList(),
    val customConvolvers: List<ConvolverPreset> = emptyList(),
    val perAppRules: List<PerAppProfileRule> = PresetCatalog.defaultPerAppRules,
    val haloRgbConfig: HaloRgbConfig = HaloRgbConfig(),
    val haloTelemetry: HaloRgbTelemetry = HaloRgbTelemetry(),
    val diagnostics: EngineDiagnostics = EngineDiagnostics(),
    val playbackState: HybridPlaybackState = HybridPlaybackState(),
    val liveSpectrum32: List<Float> = List(32) { 0f },
    val selectedCategory: PresetCategory = PresetCategory.ALL,
    val searchQuery: String = "",
    val showSavePresetDialog: Boolean = false,
    val fullScreenHaloMode: Boolean = false,
    val snackbarMessage: String? = null
) {
    val activeConfig: DspConfig
        get() = routeConfigs[selectedRoute] ?: DspConfig()

    val allPresets: List<SoundPreset>
        get() = customPresets + PresetCatalog.builtInPresets

    val allDdcProfiles: List<DdcProfile>
        get() = customDdcProfiles + PresetCatalog.builtInDdcProfiles

    val allConvolvers: List<ConvolverPreset>
        get() = customConvolvers + PresetCatalog.builtInConvolvers

    val activePresetName: String
        get() = allPresets.firstOrNull { it.id == activeConfig.activePresetId }?.name ?: "Custom Curve"
}

class ViperViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = DspRepository(appContext)
    private val engine = ViperEngineHolder.getEngine(appContext)
    private val hybridPlayer = ViperEngineHolder.getHybridPlayer(appContext)
    private val iqooLight = ViperEngineHolder.getIqooLightController(appContext)

    private val _uiState = MutableStateFlow(ViperUiState())
    val uiState: StateFlow<ViperUiState> = _uiState.asStateFlow()

    private var saveDebounceJob: Job? = null

    init {
        engine.onExternalAppOpened = { pkg ->
            viewModelScope.launch(Dispatchers.Main.immediate) {
                val rule = _uiState.value.perAppRules.firstOrNull { it.packageName.equals(pkg, ignoreCase = true) }
                val preset = rule?.let { r -> _uiState.value.allPresets.firstOrNull { it.id == r.presetId } }
                if (preset != null) {
                    applyPreset(preset, silent = true, persist = false)
                    emitMessage("Per-App rule active: ${preset.name} for ${rule.appLabel}")
                }
            }
        }

        engine.onSystemAudioFrame = { frame ->
            viewModelScope.launch(Dispatchers.Main.immediate) {
                if (!_uiState.value.playbackState.isPlaying) {
                    _uiState.update { it.copy(liveSpectrum32 = frame.spectrum32) }
                    iqooLight.onAudioFrame(frame, _uiState.value.haloRgbConfig)
                }
            }
        }

        viewModelScope.launch {
            val stored = repository.storedState.first()
            engine.refreshOutputRoute()
            val detected = engine.detectedRoute.value
            val initialCfg = stored.routeConfigs[detected] ?: DspConfig()

            _uiState.update {
                it.copy(
                    selectedRoute = detected,
                    routeConfigs = stored.routeConfigs,
                    customPresets = stored.customPresets,
                    customDdcProfiles = stored.customDdcProfiles,
                    customConvolvers = stored.customConvolvers,
                    perAppRules = stored.perAppRules,
                    haloRgbConfig = stored.haloRgbConfig
                )
            }

            val ddc = _uiState.value.allDdcProfiles.firstOrNull { it.id == initialCfg.selectedDdcId }
            val conv = _uiState.value.allConvolvers.firstOrNull { it.id == initialCfg.selectedConvolverId }
            hybridPlayer.updateConfig(
                config = initialCfg,
                ddcCurve10 = ddc?.correction10BandDb,
                isSpeakerRoute = detected == OutputRoute.SPEAKER
            )
            loadConvolverKernelIfCustom(conv)
            engine.initialize(initialCfg, ddc, conv)
        }

        viewModelScope.launch {
            engine.diagnostics.collect { diag -> _uiState.update { it.copy(diagnostics = diag) } }
        }

        viewModelScope.launch {
            iqooLight.telemetry.collect { t -> _uiState.update { it.copy(haloTelemetry = t) } }
        }

        viewModelScope.launch {
            engine.detectedRoute.collect { route ->
                val state = _uiState.value
                if (state.activeConfig.autoSwitchRoute && state.selectedRoute != route) {
                    val target = state.routeConfigs[route] ?: DspConfig()
                    _uiState.update { it.copy(selectedRoute = route) }
                    pushConfigToEngines(target)
                }
            }
        }

        viewModelScope.launch {
            hybridPlayer.playbackState.collect { pb ->
                _uiState.update { it.copy(playbackState = pb) }
            }
        }

        viewModelScope.launch {
            hybridPlayer.analysis.collect { frame ->
                if (_uiState.value.playbackState.isPlaying) {
                    _uiState.update { it.copy(liveSpectrum32 = frame.spectrum32) }
                    iqooLight.onAudioFrame(frame, _uiState.value.haloRgbConfig)
                } else if (!_uiState.value.haloRgbConfig.useSystemVisualizer) {
                    _uiState.update { it.copy(liveSpectrum32 = List(32) { 0f }) }
                    iqooLight.onAudioFrame(frame, _uiState.value.haloRgbConfig)
                }
            }
        }
    }

    fun selectTab(tab: ViperTab) = _uiState.update { it.copy(selectedTab = tab) }

    fun setFullScreenHalo(enabled: Boolean) = _uiState.update { it.copy(fullScreenHaloMode = enabled) }

    fun selectOutputRoute(route: OutputRoute) {
        val target = _uiState.value.routeConfigs[route] ?: DspConfig()
        _uiState.update { it.copy(selectedRoute = route) }
        pushConfigToEngines(target)
    }

    fun toggleMasterPower() = mutateActiveConfig { it.copy(masterEnabled = !it.masterEnabled) }

    fun selectEqMode(newMode: EqMode) {
        mutateActiveConfig { cfg ->
            if (cfg.eqMode == newMode) return@mutateActiveConfig cfg
            val resampled = EqBands.resampleCurve(
                sourceFreqs = cfg.eqMode.frequenciesHz,
                sourceGains = cfg.bandGains,
                targetFreqs = newMode.frequenciesHz
            )
            cfg.copy(eqMode = newMode, bandGains = resampled)
        }
        emitMessage("Switched equalizer to ${newMode.label}")
    }

    fun updateBandGain(bandIndex: Int, gainDb: Float) {
        mutateActiveConfig { cfg ->
            if (bandIndex !in cfg.bandGains.indices) return@mutateActiveConfig cfg
            val snapped = ((gainDb * 2f).roundToInt() / 2f).coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)
            val updated = cfg.bandGains.toMutableList().apply { this[bandIndex] = snapped }
            cfg.copy(bandGains = updated, activePresetId = "custom_unsaved")
        }
    }

    fun updateDynamicEqBand(bandIndex: Int, params: DynamicEqBandParams) {
        mutateActiveConfig { cfg ->
            if (bandIndex !in cfg.dynamicEqBands.indices) return@mutateActiveConfig cfg
            val updated = cfg.dynamicEqBands.toMutableList().apply { this[bandIndex] = params }
            cfg.copy(dynamicEqBands = updated)
        }
    }

    fun flattenEqualizer() {
        mutateActiveConfig { cfg ->
            cfg.copy(bandGains = List(cfg.eqMode.bandCount) { 0f }, activePresetId = "flat_reference")
        }
        emitMessage("Equalizer reset to flat 0.0 dB")
    }

    fun applyPreset(preset: SoundPreset, silent: Boolean = false, persist: Boolean = true) {
        mutateActiveConfig(persist = persist) { cfg ->
            val targetMode = if (preset.isCustom && preset.bandGains.size == preset.eqMode.bandCount) {
                preset.eqMode
            } else {
                cfg.eqMode
            }
            val targetBands = if (preset.bandGains.size == targetMode.bandCount) {
                preset.bandGains
            } else {
                EqBands.resampleCurve(
                    sourceFreqs = preset.eqMode.frequenciesHz,
                    sourceGains = preset.bandGains,
                    targetFreqs = targetMode.frequenciesHz
                )
            }
            cfg.copy(
                masterEnabled = true,
                eqMode = targetMode,
                activePresetId = preset.id,
                bandGains = targetBands,
                bassEnabled = preset.bassEnabled,
                bassMode = preset.bassMode,
                bassStrength = preset.bassStrength,
                virtualizerEnabled = preset.virtualizerEnabled,
                stereoWidth = preset.stereoWidth,
                clarityEnabled = preset.clarityBoost > 0,
                clarityBoost = preset.clarityBoost,
                loudnessEnabled = preset.loudnessEnabled,
                outputGainDb = preset.outputGainDb,
                reverbEnabled = preset.reverbEnabled,
                reverbSpace = preset.reverbSpace
            )
        }
        if (!silent) emitMessage("Applied \"${preset.name}\"")
    }

    fun setPresetIntensity(intensity: EffectIntensity) {
        mutateActiveConfig { it.copy(presetIntensity = intensity) }
        emitMessage("Preset & EQ Intensity: ${intensity.label}")
    }

    fun applyGlobalIntensity(intensity: EffectIntensity) {
        val analogLvl = when (intensity) {
            EffectIntensity.SLIGHT -> AnalogXLevel.SLIGHT
            EffectIntensity.MODERATE -> AnalogXLevel.MODERATE
            EffectIntensity.EXTREME -> AnalogXLevel.EXTREME
        }
        val agcLvl = when (intensity) {
            EffectIntensity.SLIGHT -> AgcStrength.SLIGHT
            EffectIntensity.MODERATE -> AgcStrength.MODERATE
            EffectIntensity.EXTREME -> AgcStrength.EXTREME
        }
        val cureLvl = when (intensity) {
            EffectIntensity.SLIGHT -> CureTechLevel.SLIGHT
            EffectIntensity.MODERATE -> CureTechLevel.MODERATE
            EffectIntensity.EXTREME -> CureTechLevel.EXTREME
        }
        mutateActiveConfig { cfg ->
            cfg.copy(
                presetIntensity = intensity,
                ddcIntensity = intensity,
                convolverIntensity = intensity,
                vseIntensity = intensity,
                bassIntensity = intensity,
                clarityIntensity = intensity,
                dynamicSystemIntensity = intensity,
                tube6n1jIntensity = intensity,
                analogXLevel = analogLvl,
                classicEnhancers = cfg.classicEnhancers.copy(
                    xBassIntensity = intensity,
                    xWideIntensity = intensity,
                    bbeIntensity = intensity,
                    bbeVivaIntensity = intensity,
                    crystalizerIntensity = intensity,
                    am3dIntensity = intensity,
                    bongioviIntensity = intensity
                ),
                surroundIntensity = intensity,
                differentialIntensity = intensity,
                imagerIntensity = intensity,
                reverbIntensity = intensity,
                modulationIntensity = intensity,
                agcStrength = agcLvl,
                mbcIntensity = intensity,
                fetIntensity = intensity,
                cureTechLevel = cureLvl,
                speakerOptIntensity = intensity,
                masterGateIntensity = intensity
            )
        }
        emitMessage("All DSP modules set to ${intensity.label} mode")
    }

    fun setDdcIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(ddcIntensity = v) }
    fun setConvolverIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(convolverIntensity = v) }
    fun setVseIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(vseIntensity = v) }
    fun setBassIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(bassIntensity = v) }
    fun setClarityIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(clarityIntensity = v) }
    fun setDynamicSystemIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(dynamicSystemIntensity = v) }
    fun setTube6n1jIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(tube6n1jIntensity = v) }
    fun setSurroundIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(surroundIntensity = v) }
    fun setDifferentialIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(differentialIntensity = v) }
    fun setImagerIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(imagerIntensity = v) }
    fun setReverbIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(reverbIntensity = v) }
    fun setModulationIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(modulationIntensity = v) }
    fun setMbcIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(mbcIntensity = v) }
    fun setFetIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(fetIntensity = v) }
    fun setSpeakerOptIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(speakerOptIntensity = v) }
    fun setMasterGateIntensity(v: EffectIntensity) = mutateActiveConfig { it.copy(masterGateIntensity = v) }

    // --- DDC & Convolver ---
    fun setDdcEnabled(enabled: Boolean) = mutateActiveConfig { it.copy(ddcEnabled = enabled) }
    fun selectDdcProfile(id: String) {
        mutateActiveConfig { it.copy(selectedDdcId = id, ddcEnabled = true) }
        val name = _uiState.value.allDdcProfiles.firstOrNull { it.id == id }?.modelName ?: "DDC"
        emitMessage("ViPER-DDC active: $name")
    }

    fun deleteCustomDdc(id: String) {
        val updated = _uiState.value.customDdcProfiles.filterNot { it.id == id }
        _uiState.update { it.copy(customDdcProfiles = updated) }
        if (_uiState.value.activeConfig.selectedDdcId == id) {
            mutateActiveConfig { it.copy(selectedDdcId = "ddc_iqoo_tws", ddcEnabled = false) }
        }
        viewModelScope.launch { repository.saveCustomDdcs(updated) }
        emitMessage("Deleted custom DDC profile")
    }

    fun setConvolverEnabled(enabled: Boolean) = mutateActiveConfig { it.copy(convolverEnabled = enabled) }
    fun setConvolverCrossChannel(pct: Int) = mutateActiveConfig { it.copy(convolverCrossChannelPct = pct.coerceIn(0, 100)) }
    fun selectConvolverPreset(preset: ConvolverPreset) {
        loadConvolverKernelIfCustom(preset)
        mutateActiveConfig { it.copy(selectedConvolverId = preset.id, convolverEnabled = true) }
        emitMessage("Convolver loaded: ${preset.name}")
    }

    fun deleteCustomConvolver(id: String) {
        val target = _uiState.value.customConvolvers.firstOrNull { it.id == id }
        val updated = _uiState.value.customConvolvers.filterNot { it.id == id }
        hybridPlayer.pcmProcessor.removeCustomImpulse(id)
        _uiState.update { it.copy(customConvolvers = updated) }
        if (_uiState.value.activeConfig.selectedConvolverId == id) {
            hybridPlayer.pcmProcessor.ensureBuiltInImpulse("irs_studer_tape")
            mutateActiveConfig { it.copy(selectedConvolverId = "irs_studer_tape", convolverEnabled = false) }
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { FileImportHelper.deleteSavedIrsFile(target?.filePath) }
            repository.saveCustomConvolvers(updated)
        }
        emitMessage("Deleted custom IRS impulse")
    }

    fun importIrsUri(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { FileImportHelper.importIrsFile(appContext, uri) }
            result.onSuccess { imported ->
                hybridPlayer.pcmProcessor.loadCustomImpulse(imported.preset.id, imported.leftKernel, imported.rightKernel)
                val updated = listOf(imported.preset) + _uiState.value.customConvolvers
                _uiState.update { it.copy(customConvolvers = updated) }
                repository.saveCustomConvolvers(updated)
                mutateActiveConfig { it.copy(selectedConvolverId = imported.preset.id, convolverEnabled = true) }
                emitMessage("Imported IRS: ${imported.preset.name}")
            }.onFailure { err ->
                emitMessage(err.localizedMessage ?: "Failed to import IRS file")
            }
        }
    }

    fun importVdcUri(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { FileImportHelper.importVdcFile(appContext, uri) }
            result.onSuccess { ddc ->
                val updated = listOf(ddc) + _uiState.value.customDdcProfiles
                _uiState.update { it.copy(customDdcProfiles = updated) }
                repository.saveCustomDdcs(updated)
                mutateActiveConfig { it.copy(selectedDdcId = ddc.id, ddcEnabled = true) }
                emitMessage("Imported DDC: ${ddc.modelName}")
            }.onFailure { err ->
                emitMessage(err.localizedMessage ?: "Failed to import .vdc file")
            }
        }
    }

    // --- Tone, Bass, Clarity, Analog & Classic Enhancers ---
    fun setVseEnabled(en: Boolean) = mutateActiveConfig { it.copy(vseEnabled = en) }
    fun setVseStrength(v: Int) = mutateActiveConfig { it.copy(vseStrength = v.coerceIn(0, 100), vseEnabled = v > 0 || it.vseEnabled) }
    fun setBassEnabled(en: Boolean) = mutateActiveConfig { it.copy(bassEnabled = en) }
    fun setBassMode(m: BassMode) = mutateActiveConfig { it.copy(bassMode = m, bassEnabled = true) }
    fun setBassFrequency(hz: Int) = mutateActiveConfig { it.copy(bassFrequencyHz = hz.coerceIn(40, 100), bassEnabled = true) }
    fun setBassStrength(s: Int) = mutateActiveConfig { it.copy(bassStrength = s.coerceIn(0, 100), bassEnabled = s > 0 || it.bassEnabled) }
    fun setClarityEnabled(en: Boolean) = mutateActiveConfig { it.copy(clarityEnabled = en) }
    fun setClarityMode(m: ClarityMode) = mutateActiveConfig { it.copy(clarityMode = m, clarityEnabled = true) }
    fun setClarityBoost(v: Int) = mutateActiveConfig { it.copy(clarityBoost = v.coerceIn(0, 100), clarityEnabled = v > 0 || it.clarityEnabled) }
    fun setDynamicSystemEnabled(en: Boolean) = mutateActiveConfig { it.copy(dynamicSystemEnabled = en) }
    fun setDynamicSystemDevice(d: DynamicSystemDevice) = mutateActiveConfig { it.copy(dynamicSystemDevice = d, dynamicSystemEnabled = true) }
    fun setDynamicBassPct(v: Int) = mutateActiveConfig { it.copy(dynamicBassPct = v.coerceIn(0, 100), dynamicSystemEnabled = true) }
    fun setTube6n1jEnabled(en: Boolean) = mutateActiveConfig { it.copy(tube6n1jEnabled = en) }
    fun setAnalogXEnabled(en: Boolean) = mutateActiveConfig { it.copy(analogXEnabled = en) }
    fun setAnalogXLevel(lvl: AnalogXLevel) = mutateActiveConfig { it.copy(analogXLevel = lvl, analogXEnabled = true) }
    fun updateClassicEnhancers(transform: (ClassicEnhancersConfig) -> ClassicEnhancersConfig) =
        mutateActiveConfig { it.copy(classicEnhancers = transform(it.classicEnhancers)) }

    // --- Spatial, Reverb & Modulation ---
    fun setVirtualizerEnabled(en: Boolean) = mutateActiveConfig { it.copy(virtualizerEnabled = en) }
    fun setStereoWidth(v: Int) = mutateActiveConfig { it.copy(stereoWidth = v.coerceIn(0, 100), virtualizerEnabled = v > 0 || it.virtualizerEnabled) }
    fun setMidImageStrength(v: Int) = mutateActiveConfig { it.copy(midImageStrength = v.coerceIn(0, 100), virtualizerEnabled = true) }
    fun setDifferentialSurroundEnabled(en: Boolean) = mutateActiveConfig { it.copy(differentialSurroundEnabled = en) }
    fun setDifferentialDelayMs(ms: Int) = mutateActiveConfig { it.copy(differentialDelayMs = ms.coerceIn(1, 20), differentialSurroundEnabled = true) }
    fun setVheEnabled(en: Boolean) = mutateActiveConfig { it.copy(vheEnabled = en) }
    fun setVheQuality(q: VheQuality) = mutateActiveConfig { it.copy(vheQuality = q, vheEnabled = true) }
    fun setStereoImagerEnabled(en: Boolean) = mutateActiveConfig { it.copy(stereoImagerEnabled = en) }
    fun setImagerBands(low: Int, mid: Int, high: Int) = mutateActiveConfig {
        it.copy(
            imagerLowWidth = low.coerceIn(0, 100),
            imagerMidWidth = mid.coerceIn(0, 100),
            imagerHighWidth = high.coerceIn(0, 100),
            stereoImagerEnabled = true
        )
    }
    fun setReverbEnabled(en: Boolean) = mutateActiveConfig {
        it.copy(
            reverbEnabled = en,
            reverbSpace = if (en && it.reverbSpace == ReverbSpace.NONE) ReverbSpace.SMALL_ROOM else it.reverbSpace
        )
    }
    fun setReverbSpace(space: ReverbSpace) = mutateActiveConfig { it.copy(reverbSpace = space, reverbEnabled = space != ReverbSpace.NONE) }
    fun setReverbRoomSize(v: Int) = mutateActiveConfig { it.copy(reverbRoomSize = v.coerceIn(0, 100)) }
    fun setReverbSoundField(v: Int) = mutateActiveConfig { it.copy(reverbSoundField = v.coerceIn(0, 100)) }
    fun setReverbDamping(v: Int) = mutateActiveConfig { it.copy(reverbDamping = v.coerceIn(0, 100)) }
    fun setReverbWetSignal(v: Int) = mutateActiveConfig { it.copy(reverbWetSignal = v.coerceIn(0, 100), reverbEnabled = v > 0 || it.reverbEnabled) }
    fun setReverbDrySignal(v: Int) = mutateActiveConfig { it.copy(reverbDrySignal = v.coerceIn(0, 100)) }
    fun setModulationEffect(fx: ModulationEffect) = mutateActiveConfig { it.copy(modulationEffect = fx) }
    fun setModulationDepth(v: Int) = mutateActiveConfig { it.copy(modulationDepth = v.coerceIn(0, 100)) }
    fun setModulationRate(v: Int) = mutateActiveConfig { it.copy(modulationRate = v.coerceIn(0, 100)) }

    // --- Dynamics, Protection & Master Gate ---
    fun setAgcEnabled(en: Boolean) = mutateActiveConfig { it.copy(agcEnabled = en) }
    fun setAgcStrength(s: AgcStrength) = mutateActiveConfig { it.copy(agcStrength = s, agcEnabled = true) }
    fun setAgcMaxGainX(x: Int) = mutateActiveConfig { it.copy(agcMaxGainX = x.coerceIn(1, 16), agcEnabled = true) }
    fun setAgcMaxOutputDb(db: Float) = mutateActiveConfig { it.copy(agcMaxOutputDb = ((db * 2f).roundToInt() / 2f).coerceIn(-12f, 0f), agcEnabled = true) }
    fun setTargetLufs(lufs: Float) = mutateActiveConfig { it.copy(targetLufs = ((lufs * 2f).roundToInt() / 2f).coerceIn(-18f, -9f), agcEnabled = true) }
    fun setMbcEnabled(en: Boolean) = mutateActiveConfig { it.copy(mbcEnabled = en) }
    fun updateMbcBand(idx: Int, transform: (MbcBandConfig) -> MbcBandConfig) = mutateActiveConfig { cfg ->
        if (idx !in cfg.mbcBands.indices) return@mutateActiveConfig cfg
        val list = cfg.mbcBands.toMutableList().apply { this[idx] = transform(this[idx]) }
        cfg.copy(mbcBands = list)
    }
    fun updateFetCompressor(transform: (FetCompressorConfig) -> FetCompressorConfig) =
        mutateActiveConfig { it.copy(fetCompressor = transform(it.fetCompressor)) }
    fun setCureTechEnabled(en: Boolean) = mutateActiveConfig { it.copy(cureTechEnabled = en) }
    fun setCureTechLevel(l: CureTechLevel) = mutateActiveConfig { it.copy(cureTechLevel = l, cureTechEnabled = true) }
    fun setSpeakerOptimization(en: Boolean) = mutateActiveConfig { it.copy(speakerOptimizationEnabled = en) }
    fun setLoudnessEnabled(en: Boolean) = mutateActiveConfig { it.copy(loudnessEnabled = en) }
    fun setOutputGainDb(db: Float) = mutateActiveConfig { it.copy(outputGainDb = ((db * 2f).roundToInt() / 2f).coerceIn(-12f, 10f)) }
    fun setChannelPan(pan: Float) = mutateActiveConfig { it.copy(channelPan = ((pan * 20f).roundToInt() / 20f).coerceIn(-1f, 1f)) }
    fun setLimiterEnabled(en: Boolean) = mutateActiveConfig { it.copy(limiterEnabled = en) }
    fun setLimiterThresholdDb(db: Float) = mutateActiveConfig { it.copy(limiterThresholdDb = ((db * 2f).roundToInt() / 2f).coerceIn(-12f, 0f)) }
    fun setGlobalMixMode(en: Boolean) {
        mutateActiveConfig { it.copy(globalMixMode = en) }
        emitMessage(if (en) "Global Output Mix (#0) active" else "Media Session Hook mode active")
    }
    fun setAutoSwitchRoute(en: Boolean) = mutateActiveConfig { it.copy(autoSwitchRoute = en) }

    fun setAudioQuality(quality: HiResAudioQuality) {
        mutateActiveConfig { it.copy(audioQuality = quality) }
        val pb = _uiState.value.playbackState
        if (pb.isPlaying && !pb.isLocalTrack) {
            hybridPlayer.stop {
                hybridPlayer.toggleAuditionSynth(
                    onSessionReady = { sid, bitrate ->
                        viewModelScope.launch(Dispatchers.Main.immediate) {
                            engine.setLocalPcmBusActive(true, sid, bitrate)
                        }
                    },
                    onStopped = {
                        viewModelScope.launch(Dispatchers.Main.immediate) {
                            engine.setLocalPcmBusActive(false)
                            iqooLight.cancelBeatNotification()
                        }
                    }
                )
            }
        }
        val msg = if (pb.isPlaying && pb.isLocalTrack) {
            "Hi-Res Synth target set to ${quality.label} (local track uses native ${pb.activeSampleRateHz / 1000} kHz)"
        } else {
            "Hi-Res Engine: ${quality.label} (${quality.bitrateLabel})"
        }
        emitMessage(msg)
    }

    fun setAutoHeadroomProtection(en: Boolean) {
        mutateActiveConfig { it.copy(autoHeadroomProtection = en) }
        emitMessage(
            if (en) "Auto Headroom Clarity Protection ON (zero-clipping)"
            else "Auto Headroom Protection OFF (raw gain)"
        )
    }

    // --- Hybrid Audio Player (Synth + Local File SAF) ---
    fun toggleAuditionSynth() {
        hybridPlayer.toggleAuditionSynth(
            onSessionReady = { sid, bitrate ->
                viewModelScope.launch(Dispatchers.Main.immediate) {
                    engine.setLocalPcmBusActive(true, sid, bitrate)
                }
            },
            onStopped = {
                viewModelScope.launch(Dispatchers.Main.immediate) {
                    engine.setLocalPcmBusActive(false)
                    iqooLight.cancelBeatNotification()
                }
            }
        )
    }

    fun playLocalAudioUri(uri: Uri) {
        val title = FileImportHelper.queryDisplayName(appContext, uri).substringBeforeLast('.')
        hybridPlayer.playLocalTrack(
            context = appContext,
            uri = uri,
            title = title,
            onSessionReady = { sid, bitrate ->
                viewModelScope.launch(Dispatchers.Main.immediate) {
                    engine.setLocalPcmBusActive(true, sid, bitrate)
                }
            },
            onError = { msg ->
                viewModelScope.launch(Dispatchers.Main.immediate) {
                    engine.setLocalPcmBusActive(false)
                    iqooLight.cancelBeatNotification()
                    emitMessage(msg)
                }
            },
            onStopped = {
                viewModelScope.launch(Dispatchers.Main.immediate) {
                    engine.setLocalPcmBusActive(false)
                    iqooLight.cancelBeatNotification()
                }
            }
        )
        emitMessage("Playing \"$title\" through 32-bit Hi-Res PCM DSP")
    }

    fun stopLocalPlayback() {
        iqooLight.cancelBeatNotification()
        hybridPlayer.stop {
            viewModelScope.launch(Dispatchers.Main.immediate) {
                engine.setLocalPcmBusActive(false)
            }
        }
    }

    // --- iQOO 13 Dynamic Light / Halo RGB Controls ---
    fun refreshHaloPermissions() {
        iqooLight.refreshPermissionStatus()
    }

    fun updateHaloConfig(transform: (HaloRgbConfig) -> HaloRgbConfig) {
        val updated = transform(_uiState.value.haloRgbConfig)
        _uiState.update { it.copy(haloRgbConfig = updated) }
        viewModelScope.launch { repository.saveHaloRgbConfig(updated) }
    }

    fun setNotificationBeatMode(enabled: Boolean) {
        if (enabled) {
            iqooLight.ensureSilentBeatChannel()
        } else {
            iqooLight.cancelBeatNotification()
        }
        updateHaloConfig { it.copy(notificationBeatMode = enabled) }
        emitMessage(
            if (enabled) "iQOO App Notification Beat Mode enabled (silent, zero audio ducking)"
            else "iQOO App Notification Beat Mode paused"
        )
    }

    fun triggerTestHaloPulse() {
        val sent = iqooLight.triggerNotificationBeatPulse(
            rgbHex = _uiState.value.haloTelemetry.activeRgbHex,
            beatStrength = 0.95f,
            forceTest = true
        )
        emitMessage(
            if (sent) "Silent Halo pulse fired — check your iQOO 13 rear Dynamic Light!"
            else "Allow Notifications permission to fire iQOO 13 Dynamic Light pulses"
        )
    }

    fun setSystemVisualizerCapture(enabled: Boolean) {
        engine.setSystemVisualizerEnabled(enabled) { ok ->
            viewModelScope.launch(Dispatchers.Main.immediate) {
                iqooLight.updateSystemVisualizerStatus(ok)
                updateHaloConfig { it.copy(useSystemVisualizer = ok) }
                emitMessage(
                    if (ok) "Live external-app FFT capture active for iQOO Halo beats"
                    else if (!enabled) "Switched Halo RGB to zero-permission in-app audio bus"
                    else "System Visualizer unavailable on this session; using in-app audio bus"
                )
            }
        }
    }

    fun openIqooDynamicLightSettings() {
        val msg = iqooLight.openIqooDynamicLightSettings(appContext)
        emitMessage(msg)
    }

    // --- Presets & Per-App Rules ---
    fun toggleForegroundService() {
        val running = _uiState.value.diagnostics.foregroundServiceRunning
        if (running) {
            ViperDspService.stop(appContext)
            emitMessage("Background DSP service stopped")
        } else {
            ViperDspService.start(appContext, _uiState.value.activePresetName)
            emitMessage("Background DSP service started")
        }
    }

    fun setCategoryFilter(c: PresetCategory) = _uiState.update { it.copy(selectedCategory = c) }
    fun setSearchQuery(q: String) = _uiState.update { it.copy(searchQuery = q) }
    fun setSavePresetDialogVisible(v: Boolean) = _uiState.update { it.copy(showSavePresetDialog = v) }

    fun saveCustomPreset(name: String, subtitle: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val cfg = _uiState.value.activeConfig
        val preset = SoundPreset(
            id = "custom_${UUID.randomUUID().toString().take(8)}",
            name = trimmed,
            subtitle = subtitle.trim().ifBlank { "Custom ${_uiState.value.selectedRoute.shortLabel} (${cfg.eqMode.shortLabel}) profile" },
            category = PresetCategory.CUSTOM,
            eqMode = cfg.eqMode,
            bandGains = cfg.bandGains.toList(),
            bassEnabled = cfg.bassEnabled,
            bassMode = cfg.bassMode,
            bassStrength = cfg.bassStrength,
            virtualizerEnabled = cfg.virtualizerEnabled,
            stereoWidth = cfg.stereoWidth,
            clarityBoost = cfg.clarityBoost,
            loudnessEnabled = cfg.loudnessEnabled,
            outputGainDb = cfg.outputGainDb,
            reverbEnabled = cfg.reverbEnabled,
            reverbSpace = cfg.reverbSpace,
            isCustom = true
        )
        val updated = listOf(preset) + _uiState.value.customPresets
        _uiState.update { it.copy(customPresets = updated, showSavePresetDialog = false) }
        mutateActiveConfig { it.copy(activePresetId = preset.id) }
        viewModelScope.launch { repository.saveCustomPresets(updated) }
        emitMessage("Saved custom profile \"$trimmed\"")
    }

    fun deleteCustomPreset(id: String) {
        val updated = _uiState.value.customPresets.filterNot { it.id == id }
        _uiState.update { it.copy(customPresets = updated) }
        viewModelScope.launch { repository.saveCustomPresets(updated) }
        emitMessage("Deleted custom profile")
    }

    fun addOrUpdatePerAppRule(appLabel: String, packageName: String, presetId: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val label = appLabel.trim().ifBlank { pkg.substringAfterLast('.') }
        val newRule = PerAppProfileRule(UUID.randomUUID().toString().take(8), label, pkg, presetId)
        val updated = _uiState.value.perAppRules.filterNot { it.packageName.equals(pkg, ignoreCase = true) } + newRule
        _uiState.update { it.copy(perAppRules = updated) }
        viewModelScope.launch { repository.savePerAppRules(updated) }
        emitMessage("Saved per-app rule for $label")
    }

    fun deletePerAppRule(id: String) {
        val updated = _uiState.value.perAppRules.filterNot { it.id == id }
        _uiState.update { it.copy(perAppRules = updated) }
        viewModelScope.launch { repository.savePerAppRules(updated) }
    }

    fun clearSnackbar() = _uiState.update { it.copy(snackbarMessage = null) }

    private fun emitMessage(message: String) = _uiState.update { it.copy(snackbarMessage = message) }

    private fun loadConvolverKernelIfCustom(preset: ConvolverPreset?) {
        if (preset == null) return
        val path = preset.filePath
        if (preset.isCustom && path != null) {
            viewModelScope.launch(Dispatchers.IO) {
                FileImportHelper.loadSavedIrsKernels(path)?.let { (l, r) ->
                    hybridPlayer.pcmProcessor.loadCustomImpulse(preset.id, l, r)
                }
            }
        } else {
            hybridPlayer.pcmProcessor.ensureBuiltInImpulse(preset.id)
        }
    }

    private fun pushConfigToEngines(config: DspConfig) {
        val ddc = _uiState.value.allDdcProfiles.firstOrNull { it.id == config.selectedDdcId }
        val conv = _uiState.value.allConvolvers.firstOrNull { it.id == config.selectedConvolverId }
        hybridPlayer.updateConfig(
            config = config,
            ddcCurve10 = ddc?.correction10BandDb,
            isSpeakerRoute = _uiState.value.selectedRoute == OutputRoute.SPEAKER
        )
        engine.applyConfig(config, ddc, conv)
    }

    private fun mutateActiveConfig(persist: Boolean = true, transform: (DspConfig) -> DspConfig) {
        val route = _uiState.value.selectedRoute
        val updated = transform(_uiState.value.activeConfig)
        _uiState.update { state -> state.copy(routeConfigs = state.routeConfigs + (route to updated)) }
        pushConfigToEngines(updated)
        if (persist) {
            saveDebounceJob?.cancel()
            saveDebounceJob = viewModelScope.launch {
                delay(220)
                repository.saveConfig(route, updated)
            }
        }
    }

    override fun onCleared() {
        iqooLight.cancelBeatNotification()
        hybridPlayer.stop()
        engine.setLocalPcmBusActive(false)
        super.onCleared()
    }
}
