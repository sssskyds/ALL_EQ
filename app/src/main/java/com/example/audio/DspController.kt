package com.example.audio

import com.example.audio.dsp.DspSetup
import com.example.audio.dsp.ToneCurve
import com.example.audio.dsp.ToneEngine
import com.example.audio.hal.SystemSound
import com.example.data.DspStore
import com.example.data.ProfileBundle
import com.example.data.StoredDspState
import com.example.model.AppSettings
import com.example.model.ConvolverPreset
import com.example.model.DdcProfile
import com.example.model.DspConfig
import com.example.model.EqBands
import com.example.model.EqMode
import com.example.model.OutputRoute
import com.example.model.PerAppProfileRule
import com.example.model.PresetCatalog
import com.example.model.PresetCategory
import com.example.model.SoundPreset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import kotlin.math.abs

class UiMessage(val text: String, val undo: (() -> Unit)? = null)

/** A second sound to compare the current one with. */
data class Comparison(val other: DspConfig, val otherName: String, val playingOther: Boolean = false)

data class DspState(
    val loaded: Boolean = false,
    val stored: StoredDspState = StoredDspState(),
    /** The output whose profile is in use. */
    val route: OutputRoute = OutputRoute.SPEAKER,
    val output: AudioOutput = AudioOutput(),
    /** Apps with an open audio session, the most recent one last. */
    val apps: List<String> = emptyList(),
    /** The app whose rule is in use. */
    val ruleApp: String? = null,
    val comparison: Comparison? = null,
    /** Nothing of the app is active, after "Stop" or because the power was off when it started. Turning it on starts it again. */
    val stopped: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false
) {
    val settings: AppSettings get() = stored.settings

    /** The user's own profile for the output in use. */
    val profile: DspConfig get() = stored.profile(route)
    val rule: PerAppProfileRule? get() = ruleApp?.let(stored::rule)

    /** What all controls show and change: the rule of the app that is playing, or else the user's own profile. */
    val config: DspConfig get() = rule?.let { stored.configOf(it, profile) } ?: profile

    val activePreset: SoundPreset? get() = stored.allPresets.firstOrNull { it.id == config.activePresetId }

    /** The preset has been changed since it was chosen. */
    val isPresetChanged: Boolean
        get() {
            val now = config
            val original = activePreset?.applyTo(now) ?: return false
            return !sameSound(if (rule == null) original else original.withDeviceSettingsOf(now), now)
        }
    val presetName: String get() = activePreset?.name ?: "Custom sound"

    /** Adds the data the configuration refers to. */
    fun setup(config: DspConfig): DspSetup = DspSetup(
        config = config.copy(masterEnabled = settings.masterEnabled),
        ddc = if (config.ddcEnabled) stored.allDdcProfiles.firstOrNull { it.id == config.selectedDdcId } else null,
        convolver = if (config.convolverEnabled) stored.allConvolvers.firstOrNull { it.id == config.selectedConvolverId } else null,
        isSpeakerRoute = route == OutputRoute.SPEAKER
    )

    /** How much louder the current sound is than the one it is compared with, in dB. */
    val comparisonDifferenceDb: Double by lazy { comparison?.let { levelDb(setup(config)) - levelDb(setup(it.other)) } ?: 0.0 }

    /** Compressors and automatic gain react to the music, so their loudness cannot be calculated. */
    val isComparisonRough: Boolean
        get() = comparison?.let { c -> listOf(config, c.other).any { it.agcEnabled || it.mbcEnabled || it.fetCompressor.enabled || it.eqMode.isDynamic } } ?: false

    /** What is heard. While comparing, the louder sound is turned down, because louder always seems better. */
    val heard: DspSetup by lazy {
        val c = comparison ?: return@lazy setup(config)
        val sound = if (c.playingOther) c.other else config
        val tooLoud = if (c.playingOther) -comparisonDifferenceDb else comparisonDifferenceDb
        setup(if (tooLoud > 0) sound.copy(outputGainDb = sound.outputGainDb - tooLoud.toFloat()) else sound)
    }

    val systemSound: SystemSound
        get() {
            val rules = if (!settings.appRulesEnabled) emptyMap() else apps.mapNotNull { app -> stored.rule(app)?.let { app to setup(stored.configOf(it, profile)) } }.toMap()
            return SystemSound(
                enabled = settings.masterEnabled,
                globalMix = settings.globalMixMode,
                precision = settings.halPrecision,
                current = heard,
                base = if (ruleApp == null) heard else setup(profile),
                byPackage = if (ruleApp == null) rules else rules + (ruleApp to heard)
            )
        }

    companion object {
        private fun levelDb(setup: DspSetup): Double {
            val curve = ToneCurve(setup, ToneEngine.SYSTEM_WIDE)
            return curve.loudnessChangeDb + curve.headroomDb() + setup.config.outputGainDb + setup.config.masterGateDb
        }

        private fun sameSound(first: DspConfig, second: DspConfig): Boolean {
            val a = first.normalized()
            val b = second.normalized()
            // Switching between numbers of bands and back rounds a little.
            val sameCurve = a.bandGains.size == b.bandGains.size && a.bandGains.indices.all { abs(a.bandGains[it] - b.bandGains[it]) < 0.45f }
            return sameCurve && a.copy(bandGains = b.bandGains, masterEnabled = b.masterEnabled) == b
        }
    }
}

/**
 * Holds all settings and decides which sound is in use. There is one instance per process, shared by the screen, the
 * background service, the Quick Settings tile and the notification, so everything also works while the app is closed.
 *
 * App rules are a layer on top of the user's profile. While a rule is in use, changes are kept with the rule.
 */
class DspController(
    private val store: DspStore,
    private val scope: CoroutineScope,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    private val _state = MutableStateFlow(DspState())
    val state: StateFlow<DspState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    private val loading = CompletableDeferred<Unit>()

    /** Null as long as the state of the storage is unknown. */
    private var saved: StoredDspState? = null
    private var saveJob: Job? = null
    private val saveLock = Mutex()

    private data class Target(val route: OutputRoute, val app: String?)
    private class Step(val profile: DspConfig, val ruleConfig: DspConfig?)
    private class History {
        val undo = ArrayDeque<Step>()
        val redo = ArrayDeque<Step>()
        var lastKey: String? = null
        var lastTime = 0L
    }

    private val histories = HashMap<Target, History>()

    /** Rules the user has switched off until the app opens a new session. */
    private val dismissed = HashSet<String>()
    private var ownPlayer = false
    private var capturedApp: String? = null

    fun load() {
        scope.launch {
            val result = runCatching { store.load() }
            // If the storage cannot be read, nothing is written either. The settings in it may still be fine.
            saved = result.getOrNull()
            val stored = saved ?: StoredDspState()
            mutate { s ->
                val route = if (stored.settings.autoSwitchRoute) s.output.route else stored.settings.manualRoute ?: s.output.route
                s.copy(loaded = true, stored = stored, route = route, stopped = !stored.settings.masterEnabled)
            }
            loading.complete(Unit)
            if (result.isFailure) message("Your settings could not be read. Changes are not kept until the app starts again.")
        }
    }

    /** False if the storage could not be read. */
    val canSave: Boolean get() = saved != null

    suspend fun awaitLoaded() = loading.await()

    /** All changes go through here, so that they are saved and depending values stay correct. */
    private fun mutate(change: (DspState) -> DspState): Unit = synchronized(this) {
        val before = _state.value
        val next = change(before)
        val app = appWithRule(next)
        val history = histories[Target(next.route, app)]
        val sameTarget = next.route == before.route && app == before.ruleApp
        val after = next.copy(
            ruleApp = app,
            comparison = next.comparison?.takeIf { sameTarget },
            stopped = next.stopped && !next.settings.masterEnabled,
            canUndo = history?.undo?.isNotEmpty() == true,
            canRedo = history?.redo?.isNotEmpty() == true
        )
        _state.value = after
        if (saved != null && after.stored != before.stored) saveLater()
    }

    private fun DspState.withConfig(config: DspConfig): StoredDspState {
        val r = rule ?: return stored.withProfile(route, config)
        return stored.withProfile(route, profile.withDeviceSettingsOf(config)).withRule(r.copy(customConfig = config))
    }

    private fun appWithRule(s: DspState): String? {
        if (!s.settings.appRulesEnabled) return null
        val app = capturedApp ?: (if (ownPlayer) null else s.apps.lastOrNull()) ?: return null
        return app.takeIf { it !in dismissed && s.stored.rule(it) != null }
    }

    private fun saveLater() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(SAVE_DELAY_MS)
            // A write that has begun is not interrupted by the next change.
            scope.launch { save() }
        }
    }

    private suspend fun save(): Unit = saveLock.withLock {
        val stored = _state.value.stored
        val old = saved ?: return
        if (stored == old) return
        runCatching { store.save(stored, old) }
            .onSuccess { saved = stored }
            .onFailure { message("The settings could not be saved: ${it.message ?: it.javaClass.simpleName}") }
    }

    /** Writes at once, for example before the app goes to the background. */
    fun flush() {
        if (!_state.value.loaded) return
        saveJob?.cancel()
        scope.launch { save() }
    }

    fun message(text: String, undo: (() -> Unit)? = null) {
        _messages.tryEmit(UiMessage(text, undo))
    }

    // region What the phone reports

    fun onOutput(output: AudioOutput) = mutate { s ->
        val changed = output.route != s.output.route
        s.copy(output = output, route = if (changed && s.settings.autoSwitchRoute) output.route else s.route)
    }

    fun onApps(apps: List<String>) = mutate { s ->
        dismissed.retainAll(apps.toSet())
        s.copy(apps = apps)
    }

    /** The app's own player uses the user's own profile, whatever other apps are open. */
    fun onPlayer(active: Boolean, captured: String?) = mutate { s ->
        ownPlayer = active
        capturedApp = captured
        s
    }

    // endregion

    // region Sound

    /**
     * Changes the sound in use. Changes with the same [key] in quick succession, as from a slider, are one undo step.
     */
    fun edit(key: String? = null, change: (DspConfig) -> DspConfig): Unit = synchronized(this) {
        val s = _state.value
        if (!s.loaded) return
        val before = s.config
        val after = change(before)
        // Whoever changes something wants to hear it.
        val comparison = s.comparison?.copy(playingOther = false)
        if (after == before) {
            if (comparison != s.comparison) mutate { it.copy(comparison = comparison) }
            return
        }
        val history = histories.getOrPut(Target(s.route, s.ruleApp), ::History)
        val time = now()
        if (key == null || key != history.lastKey || time - history.lastTime > MERGE_MS) {
            history.undo.addLast(Step(s.profile, s.rule?.customConfig))
            if (history.undo.size > MAX_UNDO) history.undo.removeFirst()
        }
        history.lastKey = key
        history.lastTime = time
        history.redo.clear()
        mutate { it.copy(stored = it.withConfig(after), comparison = comparison) }
    }

    fun undo() = step { it.undo to it.redo }
    fun redo() = step { it.redo to it.undo }

    private fun step(stacks: (History) -> Pair<ArrayDeque<Step>, ArrayDeque<Step>>): Unit = synchronized(this) {
        val s = _state.value
        val history = histories[Target(s.route, s.ruleApp)] ?: return
        val (from, to) = stacks(history)
        val step = from.removeLastOrNull() ?: return
        to.addLast(Step(s.profile, s.rule?.customConfig))
        history.lastKey = null
        var stored = s.stored.withProfile(s.route, step.profile)
        s.rule?.let { stored = stored.withRule(it.copy(customConfig = step.ruleConfig)) }
        mutate { it.copy(stored = stored, comparison = it.comparison?.copy(playingOther = false)) }
    }

    fun selectPreset(id: String) {
        val preset = _state.value.stored.allPresets.firstOrNull { it.id == id } ?: return
        edit { preset.applyTo(it) }
    }

    /** For the notification, where presets can only be stepped through. */
    fun nextPreset(): String? {
        val s = _state.value
        if (!s.loaded) return null
        val presets = s.stored.allPresets
        val next = presets[(presets.indexOfFirst { it.id == s.config.activePresetId } + 1) % presets.size]
        selectPreset(next.id)
        return next.name
    }

    /** Keeps the curve. The parametric mode has its own filters; the sliders wait there until they are used again. */
    fun selectEqMode(mode: EqMode) = edit { c ->
        when {
            c.eqMode == mode -> c
            mode.isParametric -> c.copy(eqMode = mode)
            else -> c.copy(eqMode = mode, bandGains = EqBands.resampleCurve(EqMode.ofSliders(c.eqMode, c.bandGains.size).frequenciesHz, c.bandGains, mode.frequenciesHz))
        }
    }

    /** Sets the equalizer in use to zero. The other effects are left alone, so the result is only called "flat" without them. */
    fun flatten() {
        edit { c ->
            val flat = if (c.eqMode.isParametric) c.copy(parametricFilters = emptyList(), parametricPreampDb = 0f) else c.copy(bandGains = List(c.eqMode.bandCount) { 0f })
            flat.copy(activePresetId = if (flat.hasEffects) PresetCatalog.CUSTOM_UNSAVED_ID else PresetCatalog.FLAT_ID)
        }
        message(if (_state.value.config.hasEffects) "Equalizer is flat. Other effects are still on." else "Equalizer is flat")
    }

    // endregion

    // region Comparison

    /** Compares the current sound with [other], or without any effects. */
    fun startComparison(other: DspConfig = DspConfig(limiterEnabled = false), name: String = "No effects") =
        mutate { it.copy(comparison = Comparison(other, name, playingOther = false)) }

    /** Remembers the current sound as the other side, so that further changes can be compared with it. */
    fun rememberForComparison() {
        val s = _state.value
        startComparison(s.config, "${s.presetName} (remembered)")
    }

    fun playOther(other: Boolean) = mutate { it.copy(comparison = it.comparison?.copy(playingOther = other)) }

    /** Continues with the other sound. */
    fun keepOther() {
        val other = _state.value.comparison?.other ?: return
        edit { other }
        endComparison()
    }

    fun endComparison() = mutate { it.copy(comparison = null) }

    // endregion

    // region Settings

    fun setMaster(on: Boolean) = settings { it.copy(masterEnabled = on) }

    fun changeSettings(change: (AppSettings) -> AppSettings) = settings(change)

    private fun settings(change: (AppSettings) -> AppSettings) = mutate { s ->
        val old = s.settings
        var new = change(old)
        var route = s.route
        if (new.autoSwitchRoute && !old.autoSwitchRoute) route = s.output.route
        if (!new.autoSwitchRoute && old.autoSwitchRoute) new = new.copy(manualRoute = route)
        // Starting on boot only makes sense for something that runs in the background.
        if (new.startOnBoot && !old.startOnBoot) new = new.copy(backgroundEnabled = true)
        if (!new.backgroundEnabled) new = new.copy(startOnBoot = false)
        s.copy(stored = s.stored.copy(settings = new), route = route)
    }

    /** Power off, and nothing of the app stays active. */
    fun stopAll() = mutate { it.copy(stored = it.stored.copy(settings = it.settings.copy(masterEnabled = false)), stopped = true) }

    fun selectRoute(route: OutputRoute) = mutate { s ->
        val settings = if (s.settings.autoSwitchRoute) s.settings else s.settings.copy(manualRoute = route)
        s.copy(route = route, stored = s.stored.copy(settings = settings))
    }

    // endregion

    // region Library

    fun savePreset(name: String, subtitle: String) {
        val title = name.trim().take(80)
        val s = _state.value
        if (title.isEmpty() || !s.loaded) return
        val id = "custom_" + UUID.randomUUID().toString().take(8)
        val config = s.config.copy(activePresetId = id, masterEnabled = true)
        val preset = presetOf(id, title, subtitle.trim().ifBlank { "Saved with ${s.config.eqMode.label}, ${s.route.shortLabel}" }, config)
        mutate { it.copy(stored = it.withConfig(it.config.copy(activePresetId = id)).let { st -> st.copy(customPresets = listOf(preset) + st.customPresets) }) }
        message("Saved \"$title\"")
    }

    /** Overwrites the user's own preset with the current sound. */
    fun updatePreset(id: String) = undoable("Changes saved") { s ->
        val config = s.config.copy(masterEnabled = true)
        s.stored.copy(customPresets = s.stored.customPresets.map { if (it.id == id) presetOf(id, it.name, it.subtitle, config.copy(activePresetId = id)) else it })
    }

    private fun presetOf(id: String, name: String, subtitle: String, c: DspConfig) = SoundPreset(
        id = id, name = name, subtitle = subtitle, category = PresetCategory.CUSTOM,
        eqMode = c.eqMode, bandGains = c.bandGains, bassEnabled = c.bassEnabled, bassMode = c.bassMode, bassStrength = c.bassStrength,
        virtualizerEnabled = c.virtualizerEnabled, stereoWidth = c.stereoWidth, clarityBoost = if (c.clarityEnabled) c.clarityBoost else 0,
        loudnessEnabled = c.outputGainDb != 0f, outputGainDb = c.outputGainDb,
        reverbEnabled = c.reverbEnabled, reverbSpace = c.reverbSpace, isCustom = true, fullConfig = c
    )

    fun deletePreset(id: String) = delete({ s -> s.customPresets.firstOrNull { it.id == id }?.name }) { it.withoutPreset(id) }
    fun deleteDdc(id: String) = delete({ s -> s.customDdcProfiles.firstOrNull { it.id == id }?.modelName }) { it.withoutDdc(id) }
    fun deleteConvolver(id: String) = delete({ s -> s.customConvolvers.firstOrNull { it.id == id }?.name }) { it.withoutConvolver(id) }
    fun deleteRule(id: String) = delete({ s -> s.perAppRules.firstOrNull { it.id == id }?.let { "Rule for ${it.appLabel}" } }) { it.withoutRule(id) }

    private fun delete(name: (StoredDspState) -> String?, change: (StoredDspState) -> StoredDspState) {
        val title = name(_state.value.stored) ?: return
        undoable("Deleted \"$title\"") { change(it.stored) }
    }

    /** A change that is not part of the sound and is taken back from the message that reports it. */
    private fun undoable(text: String, change: (DspState) -> StoredDspState) {
        val before = _state.value
        if (!before.loaded) return
        val after = change(before)
        if (after == before.stored) return
        mutate { it.copy(stored = after) }
        message(text) { mutate { it.copy(stored = it.stored.revert(before.stored, after)) } }
    }

    fun addDdc(profile: DdcProfile, use: Boolean = true) {
        mutate { it.copy(stored = it.stored.copy(customDdcProfiles = listOf(profile) + it.stored.customDdcProfiles.filterNot { d -> d.id == profile.id })) }
        if (use) edit { it.copy(selectedDdcId = profile.id, ddcEnabled = true) }
    }

    fun addConvolver(preset: ConvolverPreset, use: Boolean = true) {
        mutate { it.copy(stored = it.stored.copy(customConvolvers = listOf(preset) + it.stored.customConvolvers.filterNot { c -> c.id == preset.id })) }
        if (use) edit { it.copy(selectedConvolverId = preset.id, convolverEnabled = true) }
    }

    /** Gives an app its own sound: a preset, or without [presetId] the sound that is in use now. */
    fun setRule(appLabel: String, packageName: String, presetId: String?) {
        val app = packageName.trim()
        val s = _state.value
        if (app.isEmpty() || !s.loaded) return
        val old = s.stored.rule(app)
        val rule = PerAppProfileRule(
            id = old?.id ?: UUID.randomUUID().toString().take(8),
            appLabel = appLabel.trim().ifBlank { app.substringAfterLast('.') },
            packageName = old?.packageName ?: app,
            presetId = presetId ?: s.config.activePresetId,
            customConfig = if (presetId == null) s.config else null
        )
        mutate {
            histories.keys.removeAll { target -> target.app.equals(app, ignoreCase = true) }
            dismissed.removeAll { name -> name.equals(app, ignoreCase = true) }
            it.copy(stored = it.stored.withRule(rule))
        }
        message("${rule.appLabel} has its own sound now")
    }

    /** Uses the user's own profile for the app that is playing, until it is opened again. */
    fun dismissRule() = mutate { s ->
        s.ruleApp?.let(dismissed::add)
        s
    }

    /** Adds shared profiles. An entry that already exists is replaced. */
    fun addBundle(bundle: ProfileBundle) = undoable(describe(bundle)) { s ->
        fun <T> merge(new: List<T>, old: List<T>, id: (T) -> String): List<T> {
            val ids = new.map(id).toSet()
            return new + old.filterNot { id(it) in ids }
        }
        s.stored.copy(
            customPresets = merge(bundle.presets, s.stored.customPresets) { it.id },
            customDdcProfiles = merge(bundle.ddcs, s.stored.customDdcProfiles) { it.id },
            customConvolvers = merge(bundle.convolvers, s.stored.customConvolvers) { it.id },
            perAppRules = merge(bundle.rules, s.stored.perAppRules) { it.packageName.lowercase() }
        )
    }

    /** Replaces everything with a backup. */
    fun restore(bundle: ProfileBundle) = undoable("Backup restored") { s ->
        StoredDspState(
            routeConfigs = OutputRoute.entries.associateWith { bundle.routes[it] ?: DspConfig() },
            customPresets = bundle.presets,
            customDdcProfiles = bundle.ddcs,
            customConvolvers = bundle.convolvers,
            perAppRules = bundle.rules,
            settings = bundle.settings ?: s.settings
        )
    }

    private fun describe(b: ProfileBundle): String {
        val parts = listOf(b.presets.size to "preset", b.ddcs.size to "correction", b.convolvers.size to "impulse response", b.rules.size to "app rule")
            .filter { it.first > 0 }.map { (n, name) -> if (n == 1) "1 $name" else "$n ${name}s" }
        return if (parts.isEmpty()) "Nothing to import" else "Imported " + parts.joinToString()
    }

    /** One preset with the correction and the impulse response it uses. */
    fun bundleOf(presetId: String): ProfileBundle? {
        val s = _state.value.stored
        val preset = s.customPresets.firstOrNull { it.id == presetId } ?: return null
        val c = preset.fullConfig
        return ProfileBundle(
            presets = listOf(preset),
            ddcs = s.customDdcProfiles.filter { it.id == c?.selectedDdcId },
            convolvers = s.customConvolvers.filter { it.id == c?.selectedConvolverId }
        )
    }

    fun backup(): ProfileBundle = _state.value.stored.let {
        ProfileBundle(it.customPresets, it.customDdcProfiles, it.customConvolvers, it.perAppRules, it.routeConfigs, it.settings)
    }

    // endregion

    companion object {
        const val MERGE_MS = 800L
        const val MAX_UNDO = 50
        const val SAVE_DELAY_MS = 400L
    }
}
