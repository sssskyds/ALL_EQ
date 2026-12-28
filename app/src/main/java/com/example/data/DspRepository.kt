package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppSettings
import com.example.model.DspConfig
import com.example.model.OutputRoute
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

private val Context.dspDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "viperfx_pro_store",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

class DspRepository(private val store: DataStore<Preferences>) : DspStore {
    constructor(context: Context) : this(context.dspDataStore)

    private companion object {
        val PRESETS = stringPreferencesKey("custom_presets_json")
        val DDCS = stringPreferencesKey("custom_ddcs_json")
        val CONVOLVERS = stringPreferencesKey("custom_convolvers_json")
        val RULES = stringPreferencesKey("per_app_rules_json")
        val SETTINGS = stringPreferencesKey("settings_v1_json")
        fun routeKey(route: OutputRoute) = stringPreferencesKey("route_cfg_v2_${route.name}")
    }

    /** Reads everything. What is damaged falls back to its own default and leaves the rest alone. */
    override suspend fun load(): StoredDspState {
        val prefs = store.data.first()
        fun json(key: Preferences.Key<String>) = prefs[key]?.let { runCatching { JSONObject(it) }.getOrNull() }
        fun <T> list(key: Preferences.Key<String>, read: (JSONArray) -> List<T>): List<T> =
            prefs[key]?.let { runCatching { read(JSONArray(it)) }.getOrNull() }.orEmpty()

        val routes = OutputRoute.entries.associateWith { json(routeKey(it)) }
        return StoredDspState(
            routeConfigs = routes.mapValues { (_, o) -> o?.let(ConfigJson::config) ?: DspConfig() },
            customPresets = list(PRESETS, ConfigJson::presets),
            customDdcProfiles = list(DDCS, ConfigJson::ddcs),
            customConvolvers = list(CONVOLVERS, ConfigJson::convolvers),
            perAppRules = list(RULES, ConfigJson::rules),
            settings = json(SETTINGS)?.let(ConfigJson::settings) ?: settingsOfVersion1(routes)
        )
    }

    /** Version 1 kept these settings separately for each output. */
    private fun settingsOfVersion1(routes: Map<OutputRoute, JSONObject?>): AppSettings {
        val old = routes.values.filterNotNull()
        val main = routes[OutputRoute.HEADSET] ?: old.firstOrNull() ?: return AppSettings()
        return ConfigJson.settings(main).copy(masterEnabled = old.any { it.optBoolean("masterEnabled", true) })
    }

    /** Writes what differs from [saved], all of it or nothing. */
    override suspend fun save(state: StoredDspState, saved: StoredDspState?) {
        store.edit { prefs ->
            for ((route, config) in state.routeConfigs) {
                if (config != saved?.routeConfigs?.get(route)) prefs[routeKey(route)] = ConfigJson.toJson(config).toString()
            }
            if (state.customPresets != saved?.customPresets) prefs[PRESETS] = ConfigJson.presetsToJson(state.customPresets).toString()
            if (state.customDdcProfiles != saved?.customDdcProfiles) prefs[DDCS] = ConfigJson.ddcsToJson(state.customDdcProfiles).toString()
            if (state.customConvolvers != saved?.customConvolvers) prefs[CONVOLVERS] = ConfigJson.convolversToJson(state.customConvolvers).toString()
            if (state.perAppRules != saved?.perAppRules) prefs[RULES] = ConfigJson.rulesToJson(state.perAppRules).toString()
            if (state.settings != saved?.settings) prefs[SETTINGS] = ConfigJson.toJson(state.settings).toString()
        }
    }
}
