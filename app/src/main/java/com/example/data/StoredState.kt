package com.example.data

import com.example.model.AppSettings
import com.example.model.ConvolverPreset
import com.example.model.DdcProfile
import com.example.model.DspConfig
import com.example.model.OutputRoute
import com.example.model.PerAppProfileRule
import com.example.model.PresetCatalog
import com.example.model.SoundPreset

/** Everything the app remembers. */
data class StoredDspState(
    val routeConfigs: Map<OutputRoute, DspConfig> = OutputRoute.entries.associateWith { DspConfig() },
    val customPresets: List<SoundPreset> = emptyList(),
    val customDdcProfiles: List<DdcProfile> = emptyList(),
    val customConvolvers: List<ConvolverPreset> = emptyList(),
    val perAppRules: List<PerAppProfileRule> = emptyList(),
    val settings: AppSettings = AppSettings()
) {
    val allPresets: List<SoundPreset> get() = customPresets + PresetCatalog.builtInPresets
    val allDdcProfiles: List<DdcProfile> get() = customDdcProfiles + PresetCatalog.builtInDdcProfiles
    val allConvolvers: List<ConvolverPreset> get() = customConvolvers + PresetCatalog.builtInConvolvers

    fun profile(route: OutputRoute): DspConfig = routeConfigs[route] ?: DspConfig()

    fun withProfile(route: OutputRoute, config: DspConfig) = copy(routeConfigs = routeConfigs + (route to config))

    fun rule(packageName: String): PerAppProfileRule? = perAppRules.firstOrNull { it.packageName.equals(packageName, ignoreCase = true) }

    /** Replaces the rule for the same app, or adds one. */
    fun withRule(rule: PerAppProfileRule): StoredDspState {
        val at = perAppRules.indexOfFirst { it.packageName.equals(rule.packageName, ignoreCase = true) }
        return copy(perAppRules = if (at < 0) perAppRules + rule else perAppRules.toMutableList().apply { this[at] = rule })
    }

    /**
     * What an app with this rule sounds like. A rule is about the sound of the app; the headphone correction and the
     * other settings of the output always come from [base], the profile of the output in use.
     */
    fun configOf(rule: PerAppProfileRule, base: DspConfig): DspConfig {
        val sound = rule.customConfig ?: allPresets.firstOrNull { it.id == rule.presetId }?.applyTo(base) ?: return base
        return sound.withDeviceSettingsOf(base)
    }

    // region Deleting. Whatever used the deleted entry goes on without it, so no broken references are left.

    fun withoutPreset(id: String): StoredDspState {
        val preset = customPresets.firstOrNull { it.id == id } ?: return this
        fun forget(c: DspConfig) = if (c.activePresetId == id) c.copy(activePresetId = PresetCatalog.CUSTOM_UNSAVED_ID) else c
        return copy(customPresets = customPresets.filterNot { it.id == id }).mapConfigs(::forget).let { s ->
            // Apps keep the sound they had.
            s.copy(perAppRules = s.perAppRules.map { r ->
                if (r.presetId != id) r
                else r.copy(presetId = PresetCatalog.CUSTOM_UNSAVED_ID, customConfig = r.customConfig ?: forget(preset.applyTo(DspConfig())))
            })
        }
    }

    fun withoutDdc(id: String): StoredDspState = copy(customDdcProfiles = customDdcProfiles.filterNot { it.id == id })
        .mapConfigs { if (it.selectedDdcId == id) it.copy(selectedDdcId = PresetCatalog.DEFAULT_DDC_ID, ddcEnabled = false) else it }

    fun withoutConvolver(id: String): StoredDspState = copy(customConvolvers = customConvolvers.filterNot { it.id == id })
        .mapConfigs { if (it.selectedConvolverId == id) it.copy(selectedConvolverId = PresetCatalog.DEFAULT_CONVOLVER_ID, convolverEnabled = false) else it }

    fun withoutRule(id: String): StoredDspState = copy(perAppRules = perAppRules.filterNot { it.id == id })

    private fun mapConfigs(change: (DspConfig) -> DspConfig): StoredDspState = copy(
        routeConfigs = routeConfigs.mapValues { change(it.value) },
        customPresets = customPresets.map { p -> p.copy(fullConfig = p.fullConfig?.let(change)) },
        perAppRules = perAppRules.map { r -> r.copy(customConfig = r.customConfig?.let(change)) }
    )

    // endregion

    /**
     * Takes back the step from [before] to [after]. What the user has changed since then is kept.
     */
    fun revert(before: StoredDspState, after: StoredDspState): StoredDspState = StoredDspState(
        routeConfigs = routeConfigs.mapValues { (route, c) -> if (c == after.routeConfigs[route]) before.routeConfigs[route] ?: c else c },
        customPresets = revert(before.customPresets, after.customPresets, customPresets) { it.id },
        customDdcProfiles = revert(before.customDdcProfiles, after.customDdcProfiles, customDdcProfiles) { it.id },
        customConvolvers = revert(before.customConvolvers, after.customConvolvers, customConvolvers) { it.id },
        perAppRules = revert(before.perAppRules, after.perAppRules, perAppRules) { it.id },
        settings = if (settings == after.settings) before.settings else settings
    )

    private fun <T> revert(before: List<T>, after: List<T>, now: List<T>, id: (T) -> String): List<T> {
        val old = before.associateBy(id)
        val changed = after.associateBy(id)
        val current = now.associateBy(id)
        val kept = before.mapNotNull { b ->
            val a = changed[id(b)]
            val n = current[id(b)]
            when {
                a == null -> n ?: b
                n == null -> null
                n == a -> b
                else -> n
            }
        }
        // Added by the step: gone again, unless changed since. Added later: stays.
        return now.filter { id(it) !in old && changed[id(it)] != it } + kept
    }
}

interface DspStore {
    suspend fun load(): StoredDspState

    /** Writes what differs from [saved], all of it or nothing. */
    suspend fun save(state: StoredDspState, saved: StoredDspState?)
}
