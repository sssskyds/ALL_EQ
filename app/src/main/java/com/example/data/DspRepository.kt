package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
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
import com.example.model.EqMode
import com.example.model.FetCompressorConfig
import com.example.model.HaloPalette
import com.example.model.HaloPatternMode
import com.example.model.HaloRgbConfig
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
import com.example.model.defaultMbcBands
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.dspDataStore: DataStore<Preferences> by preferencesDataStore(name = "viperfx_pro_store")

data class StoredDspState(
    val routeConfigs: Map<OutputRoute, DspConfig>,
    val customPresets: List<SoundPreset>,
    val customDdcProfiles: List<DdcProfile>,
    val customConvolvers: List<ConvolverPreset>,
    val perAppRules: List<PerAppProfileRule>,
    val haloRgbConfig: HaloRgbConfig
)

class DspRepository(private val context: Context) {

    companion object {
        private val KEY_CUSTOM_PRESETS = stringPreferencesKey("custom_presets_json")
        private val KEY_CUSTOM_DDCS = stringPreferencesKey("custom_ddcs_json")
        private val KEY_CUSTOM_CONVOLVERS = stringPreferencesKey("custom_convolvers_json")
        private val KEY_PER_APP_RULES = stringPreferencesKey("per_app_rules_json")
        private val KEY_HALO_RGB = stringPreferencesKey("halo_rgb_config_json")
        private fun routeKey(route: OutputRoute) = stringPreferencesKey("route_cfg_v2_${route.name}")
    }

    val storedState: Flow<StoredDspState> = context.dspDataStore.data.map { prefs ->
        val configs = OutputRoute.entries.associateWith { route ->
            prefs[routeKey(route)]?.let(::parseConfig) ?: defaultConfigForRoute(route)
        }
        val customPresets = prefs[KEY_CUSTOM_PRESETS]?.let(::parsePresets).orEmpty()
        val customDdcs = prefs[KEY_CUSTOM_DDCS]?.let(::parseDdcs).orEmpty()
        val customConvolvers = prefs[KEY_CUSTOM_CONVOLVERS]?.let(::parseConvolvers).orEmpty()
        val rules = prefs[KEY_PER_APP_RULES]?.let(::parsePerAppRules) ?: PresetCatalog.defaultPerAppRules
        val halo = prefs[KEY_HALO_RGB]?.let(::parseHaloConfig) ?: HaloRgbConfig()
        StoredDspState(
            routeConfigs = configs,
            customPresets = customPresets,
            customDdcProfiles = customDdcs,
            customConvolvers = customConvolvers,
            perAppRules = rules,
            haloRgbConfig = halo
        )
    }

    suspend fun saveConfig(route: OutputRoute, config: DspConfig) {
        context.dspDataStore.edit { it[routeKey(route)] = serializeConfig(config) }
    }

    suspend fun saveCustomPresets(presets: List<SoundPreset>) {
        context.dspDataStore.edit { it[KEY_CUSTOM_PRESETS] = serializePresets(presets) }
    }

    suspend fun saveCustomDdcs(ddcs: List<DdcProfile>) {
        context.dspDataStore.edit { it[KEY_CUSTOM_DDCS] = serializeDdcs(ddcs) }
    }

    suspend fun saveCustomConvolvers(convolvers: List<ConvolverPreset>) {
        context.dspDataStore.edit { it[KEY_CUSTOM_CONVOLVERS] = serializeConvolvers(convolvers) }
    }

    suspend fun savePerAppRules(rules: List<PerAppProfileRule>) {
        context.dspDataStore.edit { it[KEY_PER_APP_RULES] = serializePerAppRules(rules) }
    }

    suspend fun saveHaloRgbConfig(config: HaloRgbConfig) {
        context.dspDataStore.edit { it[KEY_HALO_RGB] = serializeHaloConfig(config) }
    }

    private fun defaultConfigForRoute(route: OutputRoute): DspConfig = when (route) {
        OutputRoute.SPEAKER -> DspConfig(
            activePresetId = "iqoo_speaker_boost",
            bandGains = listOf(-1f, 2f, 3.5f, 1.5f, 0.5f, 1.5f, 2.5f, 3f, 2.5f, 2f),
            bassEnabled = true,
            bassMode = BassMode.NATURAL,
            bassStrength = 40,
            speakerOptimizationEnabled = true,
            loudnessEnabled = true,
            outputGainDb = 2.0f
        )
        OutputRoute.BLUETOOTH -> DspConfig(
            activePresetId = "viper_bass",
            bandGains = PresetCatalog.defaultBands10,
            ddcEnabled = true,
            selectedDdcId = "ddc_iqoo_tws",
            bassEnabled = true,
            bassStrength = 60,
            virtualizerEnabled = true,
            stereoWidth = 45
        )
        OutputRoute.USB_DAC -> DspConfig(
            activePresetId = "acoustic_studio",
            bandGains = listOf(1.5f, 2f, 1.5f, 0.5f, 0f, 1f, 2.5f, 3.5f, 4f, 2.5f),
            bassEnabled = false,
            clarityEnabled = true,
            clarityMode = ClarityMode.NATURAL,
            clarityBoost = 30
        )
        OutputRoute.HEADSET -> DspConfig()
    }

    private fun serializeConfig(c: DspConfig): String = JSONObject().apply {
        put("masterEnabled", c.masterEnabled)
        put("eqMode", c.eqMode.name)
        put("activePresetId", c.activePresetId)
        put("bandGains", JSONArray().apply { c.bandGains.forEach { put(it.toDouble()) } })
        put("dynamicEqBands", JSONArray().apply {
            c.dynamicEqBands.forEach { d ->
                put(JSONObject().apply {
                    put("th", d.thresholdDb.toDouble())
                    put("at", d.attackMs.toDouble())
                    put("rl", d.releaseMs.toDouble())
                })
            }
        })
        put("ddcEnabled", c.ddcEnabled)
        put("selectedDdcId", c.selectedDdcId)
        put("convolverEnabled", c.convolverEnabled)
        put("selectedConvolverId", c.selectedConvolverId)
        put("convolverCrossChannelPct", c.convolverCrossChannelPct)
        put("vseEnabled", c.vseEnabled)
        put("vseStrength", c.vseStrength)
        put("bassEnabled", c.bassEnabled)
        put("bassMode", c.bassMode.name)
        put("bassFrequencyHz", c.bassFrequencyHz)
        put("bassStrength", c.bassStrength)
        put("clarityEnabled", c.clarityEnabled)
        put("clarityMode", c.clarityMode.name)
        put("clarityBoost", c.clarityBoost)
        put("dynamicSystemEnabled", c.dynamicSystemEnabled)
        put("dynamicSystemDevice", c.dynamicSystemDevice.name)
        put("dynamicBassPct", c.dynamicBassPct)
        put("tube6n1jEnabled", c.tube6n1jEnabled)
        put("analogXEnabled", c.analogXEnabled)
        put("analogXLevel", c.analogXLevel.name)
        put("classicEnhancers", JSONObject().apply {
            val e = c.classicEnhancers
            put("xBassE", e.xBassEnabled); put("xBassL", e.xBassLevel); put("xBassI", e.xBassIntensity.name)
            put("xWideE", e.xWideEnabled); put("xWideL", e.xWideLevel); put("xWideI", e.xWideIntensity.name)
            put("bbeE", e.bbeEnabled); put("bbeL", e.bbeLevel); put("bbeI", e.bbeIntensity.name)
            put("vivaE", e.bbeVivaEnabled); put("vivaL", e.bbeVivaLevel); put("vivaI", e.bbeVivaIntensity.name)
            put("crystE", e.crystalizerEnabled); put("crystL", e.crystalizerLevel); put("crystI", e.crystalizerIntensity.name)
            put("am3dE", e.am3dEnabled); put("am3dL", e.am3dLevel); put("am3dI", e.am3dIntensity.name)
            put("bongiE", e.bongioviDpsEnabled); put("bongiL", e.bongioviLevel); put("bongiI", e.bongioviIntensity.name)
        })
        put("virtualizerEnabled", c.virtualizerEnabled)
        put("stereoWidth", c.stereoWidth)
        put("midImageStrength", c.midImageStrength)
        put("differentialSurroundEnabled", c.differentialSurroundEnabled)
        put("differentialDelayMs", c.differentialDelayMs)
        put("vheEnabled", c.vheEnabled)
        put("vheQuality", c.vheQuality.name)
        put("stereoImagerEnabled", c.stereoImagerEnabled)
        put("imagerLowWidth", c.imagerLowWidth)
        put("imagerMidWidth", c.imagerMidWidth)
        put("imagerHighWidth", c.imagerHighWidth)
        put("reverbEnabled", c.reverbEnabled)
        put("reverbSpace", c.reverbSpace.name)
        put("reverbRoomSize", c.reverbRoomSize)
        put("reverbSoundField", c.reverbSoundField)
        put("reverbDamping", c.reverbDamping)
        put("reverbWetSignal", c.reverbWetSignal)
        put("reverbDrySignal", c.reverbDrySignal)
        put("modulationEffect", c.modulationEffect.name)
        put("modulationDepth", c.modulationDepth)
        put("modulationRate", c.modulationRate)
        put("agcEnabled", c.agcEnabled)
        put("agcStrength", c.agcStrength.name)
        put("agcMaxGainX", c.agcMaxGainX)
        put("agcMaxOutputDb", c.agcMaxOutputDb.toDouble())
        put("targetLufs", c.targetLufs.toDouble())
        put("mbcEnabled", c.mbcEnabled)
        put("mbcBands", JSONArray().apply {
            c.mbcBands.forEach { b ->
                put(JSONObject().apply {
                    put("label", b.label); put("cutoff", b.cutoffHz.toDouble())
                    put("thresh", b.thresholdDb.toDouble()); put("ratio", b.ratio.toDouble())
                    put("pre", b.preGainDb.toDouble()); put("post", b.postGainDb.toDouble())
                })
            }
        })
        put("fet", JSONObject().apply {
            val f = c.fetCompressor
            put("en", f.enabled); put("th", f.thresholdDb.toDouble()); put("rt", f.ratio.toDouble())
            put("kn", f.kneeDb.toDouble()); put("at", f.attackMs.toDouble())
            put("rl", f.releaseMs.toDouble()); put("mk", f.makeupGainDb.toDouble())
        })
        put("cureTechEnabled", c.cureTechEnabled)
        put("cureTechLevel", c.cureTechLevel.name)
        put("speakerOptimizationEnabled", c.speakerOptimizationEnabled)
        put("loudnessEnabled", c.loudnessEnabled)
        put("outputGainDb", c.outputGainDb.toDouble())
        put("channelPan", c.channelPan.toDouble())
        put("limiterEnabled", c.limiterEnabled)
        put("limiterThresholdDb", c.limiterThresholdDb.toDouble())
        put("audioQuality", c.audioQuality.name)
        put("autoHeadroomProtection", c.autoHeadroomProtection)
        put("globalMixMode", c.globalMixMode)
        put("autoSwitchRoute", c.autoSwitchRoute)
        put("presetIntensity", c.presetIntensity.name)
        put("ddcIntensity", c.ddcIntensity.name)
        put("convolverIntensity", c.convolverIntensity.name)
        put("vseIntensity", c.vseIntensity.name)
        put("bassIntensity", c.bassIntensity.name)
        put("clarityIntensity", c.clarityIntensity.name)
        put("dynamicSystemIntensity", c.dynamicSystemIntensity.name)
        put("tube6n1jIntensity", c.tube6n1jIntensity.name)
        put("surroundIntensity", c.surroundIntensity.name)
        put("differentialIntensity", c.differentialIntensity.name)
        put("imagerIntensity", c.imagerIntensity.name)
        put("reverbIntensity", c.reverbIntensity.name)
        put("modulationIntensity", c.modulationIntensity.name)
        put("mbcIntensity", c.mbcIntensity.name)
        put("fetIntensity", c.fetIntensity.name)
        put("speakerOptIntensity", c.speakerOptIntensity.name)
        put("masterGateIntensity", c.masterGateIntensity.name)
    }.toString()

    private fun parseConfig(json: String): DspConfig = runCatching {
        val o = JSONObject(json)
        fun optIntensity(obj: JSONObject, key: String): EffectIntensity =
            runCatching { EffectIntensity.valueOf(obj.optString(key)) }.getOrDefault(EffectIntensity.MODERATE)

        val mode = runCatching { EqMode.valueOf(o.optString("eqMode")) }.getOrDefault(EqMode.FIR_10)
        val arr = o.optJSONArray("bandGains")
        val bands = if (arr != null && arr.length() == mode.bandCount) {
            List(mode.bandCount) { idx -> arr.optDouble(idx, 0.0).toFloat() }
        } else {
            List(mode.bandCount) { 0f }
        }
        val ceObj = o.optJSONObject("classicEnhancers")
        val enhancers = if (ceObj != null) ClassicEnhancersConfig(
            xBassEnabled = ceObj.optBoolean("xBassE"),
            xBassLevel = ceObj.optInt("xBassL", 55),
            xBassIntensity = optIntensity(ceObj, "xBassI"),
            xWideEnabled = ceObj.optBoolean("xWideE"),
            xWideLevel = ceObj.optInt("xWideL", 55),
            xWideIntensity = optIntensity(ceObj, "xWideI"),
            bbeEnabled = ceObj.optBoolean("bbeE"),
            bbeLevel = ceObj.optInt("bbeL", 55),
            bbeIntensity = optIntensity(ceObj, "bbeI"),
            bbeVivaEnabled = ceObj.optBoolean("vivaE"),
            bbeVivaLevel = ceObj.optInt("vivaL", 55),
            bbeVivaIntensity = optIntensity(ceObj, "vivaI"),
            crystalizerEnabled = ceObj.optBoolean("crystE"),
            crystalizerLevel = ceObj.optInt("crystL", 60),
            crystalizerIntensity = optIntensity(ceObj, "crystI"),
            am3dEnabled = ceObj.optBoolean("am3dE"),
            am3dLevel = ceObj.optInt("am3dL", 55),
            am3dIntensity = optIntensity(ceObj, "am3dI"),
            bongioviDpsEnabled = ceObj.optBoolean("bongiE"),
            bongioviLevel = ceObj.optInt("bongiL", 60),
            bongioviIntensity = optIntensity(ceObj, "bongiI")
        ) else ClassicEnhancersConfig()

        val fetObj = o.optJSONObject("fet")
        val fet = if (fetObj != null) FetCompressorConfig(
            enabled = fetObj.optBoolean("en"),
            thresholdDb = fetObj.optDouble("th", -14.0).toFloat(),
            ratio = fetObj.optDouble("rt", 4.0).toFloat(),
            kneeDb = fetObj.optDouble("kn", 6.0).toFloat(),
            attackMs = fetObj.optDouble("at", 5.0).toFloat(),
            releaseMs = fetObj.optDouble("rl", 80.0).toFloat(),
            makeupGainDb = fetObj.optDouble("mk", 2.0).toFloat()
        ) else FetCompressorConfig()

        val mbcArr = o.optJSONArray("mbcBands")
        val mbcBands = if (mbcArr != null && mbcArr.length() == 5) {
            List(5) { idx ->
                val b = mbcArr.getJSONObject(idx)
                MbcBandConfig(
                    label = b.optString("label", "Band"),
                    cutoffHz = b.optDouble("cutoff", 1000.0).toFloat(),
                    thresholdDb = b.optDouble("thresh", -16.0).toFloat(),
                    ratio = b.optDouble("ratio", 2.2).toFloat(),
                    preGainDb = b.optDouble("pre", 0.0).toFloat(),
                    postGainDb = b.optDouble("post", 0.0).toFloat()
                )
            }
        } else defaultMbcBands()

        val dynArr = o.optJSONArray("dynamicEqBands")
        val dynBands = if (dynArr != null && dynArr.length() == 10) {
            List(10) { idx ->
                val d = dynArr.getJSONObject(idx)
                DynamicEqBandParams(
                    thresholdDb = d.optDouble("th", -18.0).toFloat(),
                    attackMs = d.optDouble("at", 15.0).toFloat(),
                    releaseMs = d.optDouble("rl", 120.0).toFloat()
                )
            }
        } else List(10) { DynamicEqBandParams() }

        DspConfig(
            masterEnabled = o.optBoolean("masterEnabled", true),
            eqMode = mode,
            activePresetId = o.optString("activePresetId", "viper_bass"),
            bandGains = bands,
            dynamicEqBands = dynBands,
            ddcEnabled = o.optBoolean("ddcEnabled", false),
            selectedDdcId = o.optString("selectedDdcId", "ddc_iqoo_tws"),
            convolverEnabled = o.optBoolean("convolverEnabled", false),
            selectedConvolverId = o.optString("selectedConvolverId", "irs_studer_tape"),
            convolverCrossChannelPct = o.optInt("convolverCrossChannelPct", 25),
            vseEnabled = o.optBoolean("vseEnabled", false),
            vseStrength = o.optInt("vseStrength", 45),
            bassEnabled = o.optBoolean("bassEnabled", true),
            bassMode = runCatching { BassMode.valueOf(o.optString("bassMode")) }.getOrDefault(BassMode.PURE_BASS_PLUS),
            bassFrequencyHz = o.optInt("bassFrequencyHz", 60),
            bassStrength = o.optInt("bassStrength", 55),
            clarityEnabled = o.optBoolean("clarityEnabled", true),
            clarityMode = runCatching { ClarityMode.valueOf(o.optString("clarityMode")) }.getOrDefault(ClarityMode.OZONE_PLUS),
            clarityBoost = o.optInt("clarityBoost", 35),
            dynamicSystemEnabled = o.optBoolean("dynamicSystemEnabled", false),
            dynamicSystemDevice = runCatching { DynamicSystemDevice.valueOf(o.optString("dynamicSystemDevice")) }.getOrDefault(DynamicSystemDevice.COMMON_EARPHONE_V2),
            dynamicBassPct = o.optInt("dynamicBassPct", 35),
            tube6n1jEnabled = o.optBoolean("tube6n1jEnabled", false),
            analogXEnabled = o.optBoolean("analogXEnabled", false),
            analogXLevel = runCatching { AnalogXLevel.valueOf(o.optString("analogXLevel")) }.getOrDefault(AnalogXLevel.SLIGHT),
            classicEnhancers = enhancers,
            virtualizerEnabled = o.optBoolean("virtualizerEnabled", true),
            stereoWidth = o.optInt("stereoWidth", 40),
            midImageStrength = o.optInt("midImageStrength", 35),
            differentialSurroundEnabled = o.optBoolean("differentialSurroundEnabled", false),
            differentialDelayMs = o.optInt("differentialDelayMs", 8),
            vheEnabled = o.optBoolean("vheEnabled", false),
            vheQuality = runCatching { VheQuality.valueOf(o.optString("vheQuality")) }.getOrDefault(VheQuality.LEVEL_2),
            stereoImagerEnabled = o.optBoolean("stereoImagerEnabled", false),
            imagerLowWidth = o.optInt("imagerLowWidth", 15),
            imagerMidWidth = o.optInt("imagerMidWidth", 45),
            imagerHighWidth = o.optInt("imagerHighWidth", 65),
            reverbEnabled = o.optBoolean("reverbEnabled", false),
            reverbSpace = runCatching { ReverbSpace.valueOf(o.optString("reverbSpace")) }.getOrDefault(ReverbSpace.SMALL_ROOM),
            reverbRoomSize = o.optInt("reverbRoomSize", 45),
            reverbSoundField = o.optInt("reverbSoundField", 50),
            reverbDamping = o.optInt("reverbDamping", 40),
            reverbWetSignal = o.optInt("reverbWetSignal", 28),
            reverbDrySignal = o.optInt("reverbDrySignal", 82),
            modulationEffect = runCatching { ModulationEffect.valueOf(o.optString("modulationEffect")) }.getOrDefault(ModulationEffect.OFF),
            modulationDepth = o.optInt("modulationDepth", 50),
            modulationRate = o.optInt("modulationRate", 40),
            agcEnabled = o.optBoolean("agcEnabled", false),
            agcStrength = runCatching { AgcStrength.valueOf(o.optString("agcStrength")) }.getOrDefault(AgcStrength.MODERATE),
            agcMaxGainX = o.optInt("agcMaxGainX", 4),
            agcMaxOutputDb = o.optDouble("agcMaxOutputDb", -1.5).toFloat(),
            targetLufs = o.optDouble("targetLufs", -14.0).toFloat(),
            mbcEnabled = o.optBoolean("mbcEnabled", false),
            mbcBands = mbcBands,
            fetCompressor = fet,
            cureTechEnabled = o.optBoolean("cureTechEnabled", false),
            cureTechLevel = runCatching { CureTechLevel.valueOf(o.optString("cureTechLevel")) }.getOrDefault(CureTechLevel.SLIGHT),
            speakerOptimizationEnabled = o.optBoolean("speakerOptimizationEnabled", true),
            loudnessEnabled = o.optBoolean("loudnessEnabled", false),
            outputGainDb = o.optDouble("outputGainDb", 1.5).toFloat(),
            channelPan = o.optDouble("channelPan", 0.0).toFloat(),
            limiterEnabled = o.optBoolean("limiterEnabled", true),
            limiterThresholdDb = o.optDouble("limiterThresholdDb", -1.0).toFloat(),
            audioQuality = runCatching { HiResAudioQuality.valueOf(o.optString("audioQuality")) }.getOrDefault(HiResAudioQuality.HIRES_96K_32F),
            autoHeadroomProtection = o.optBoolean("autoHeadroomProtection", true),
            globalMixMode = o.optBoolean("globalMixMode", true),
            autoSwitchRoute = o.optBoolean("autoSwitchRoute", true),
            presetIntensity = optIntensity(o, "presetIntensity"),
            ddcIntensity = optIntensity(o, "ddcIntensity"),
            convolverIntensity = optIntensity(o, "convolverIntensity"),
            vseIntensity = optIntensity(o, "vseIntensity"),
            bassIntensity = optIntensity(o, "bassIntensity"),
            clarityIntensity = optIntensity(o, "clarityIntensity"),
            dynamicSystemIntensity = optIntensity(o, "dynamicSystemIntensity"),
            tube6n1jIntensity = optIntensity(o, "tube6n1jIntensity"),
            surroundIntensity = optIntensity(o, "surroundIntensity"),
            differentialIntensity = optIntensity(o, "differentialIntensity"),
            imagerIntensity = optIntensity(o, "imagerIntensity"),
            reverbIntensity = optIntensity(o, "reverbIntensity"),
            modulationIntensity = optIntensity(o, "modulationIntensity"),
            mbcIntensity = optIntensity(o, "mbcIntensity"),
            fetIntensity = optIntensity(o, "fetIntensity"),
            speakerOptIntensity = optIntensity(o, "speakerOptIntensity"),
            masterGateIntensity = optIntensity(o, "masterGateIntensity")
        )
    }.getOrDefault(DspConfig())

    private fun serializePresets(presets: List<SoundPreset>): String = JSONArray().apply {
        presets.forEach { p ->
            put(JSONObject().apply {
                put("id", p.id); put("name", p.name); put("subtitle", p.subtitle)
                put("eqMode", p.eqMode.name)
                put("bandGains", JSONArray().apply { p.bandGains.forEach { put(it.toDouble()) } })
                put("bassEnabled", p.bassEnabled); put("bassMode", p.bassMode.name); put("bassStrength", p.bassStrength)
                put("virtualizerEnabled", p.virtualizerEnabled); put("stereoWidth", p.stereoWidth); put("clarityBoost", p.clarityBoost)
                put("loudnessEnabled", p.loudnessEnabled); put("outputGainDb", p.outputGainDb.toDouble())
                put("reverbEnabled", p.reverbEnabled); put("reverbSpace", p.reverbSpace.name)
            })
        }
    }.toString()

    private fun parsePresets(json: String): List<SoundPreset> = runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                val eqMode = runCatching { EqMode.valueOf(o.optString("eqMode")) }.getOrDefault(EqMode.FIR_10)
                val bArr = o.optJSONArray("bandGains")
                val bands = if (bArr != null && bArr.length() == eqMode.bandCount) {
                    List(eqMode.bandCount) { bArr.optDouble(it, 0.0).toFloat() }
                } else if (bArr != null && bArr.length() == 10) {
                    List(10) { bArr.optDouble(it, 0.0).toFloat() }
                } else {
                    List(eqMode.bandCount) { 0f }
                }
                SoundPreset(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    subtitle = o.optString("subtitle", "Custom user curve"),
                    category = PresetCategory.CUSTOM,
                    eqMode = if (bands.size == eqMode.bandCount) eqMode else EqMode.FIR_10,
                    bandGains = bands,
                    bassEnabled = o.optBoolean("bassEnabled"),
                    bassMode = runCatching { BassMode.valueOf(o.optString("bassMode")) }.getOrDefault(BassMode.NATURAL),
                    bassStrength = o.optInt("bassStrength", 35),
                    virtualizerEnabled = o.optBoolean("virtualizerEnabled"),
                    stereoWidth = o.optInt("stereoWidth", 30),
                    clarityBoost = o.optInt("clarityBoost", 20),
                    loudnessEnabled = o.optBoolean("loudnessEnabled"),
                    outputGainDb = o.optDouble("outputGainDb", 0.0).toFloat(),
                    reverbEnabled = o.optBoolean("reverbEnabled"),
                    reverbSpace = runCatching { ReverbSpace.valueOf(o.optString("reverbSpace")) }.getOrDefault(ReverbSpace.NONE),
                    isCustom = true
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    private fun serializeDdcs(ddcs: List<DdcProfile>): String = JSONArray().apply {
        ddcs.forEach { d ->
            put(JSONObject().apply {
                put("id", d.id); put("modelName", d.modelName); put("brand", d.brand); put("desc", d.description)
                put("curve", JSONArray().apply { d.correction10BandDb.forEach { put(it.toDouble()) } })
            })
        }
    }.toString()

    private fun parseDdcs(json: String): List<DdcProfile> = runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                val cArr = o.optJSONArray("curve")
                val curve = if (cArr != null && cArr.length() == 10) List(10) { cArr.optDouble(it, 0.0).toFloat() } else PresetCatalog.flatBands10
                DdcProfile(o.getString("id"), o.getString("modelName"), o.optString("brand", "Custom"), o.optString("desc", ""), curve, isCustom = true)
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    private fun serializeConvolvers(list: List<ConvolverPreset>): String = JSONArray().apply {
        list.forEach { c ->
            put(JSONObject().apply {
                put("id", c.id); put("name", c.name); put("sub", c.subtitle)
                put("ch", c.channels); put("path", c.filePath ?: "")
                put("sig", JSONArray().apply { c.eqSignature10Band.forEach { put(it.toDouble()) } })
            })
        }
    }.toString()

    private fun parseConvolvers(json: String): List<ConvolverPreset> = runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                val sArr = o.optJSONArray("sig")
                val sig = if (sArr != null && sArr.length() == 10) List(10) { sArr.optDouble(it, 0.0).toFloat() } else PresetCatalog.flatBands10
                ConvolverPreset(o.getString("id"), o.getString("name"), o.optString("sub", "Imported IRS"), o.optInt("ch", 2), true, o.optString("path").ifBlank { null }, sig)
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    private fun serializePerAppRules(list: List<PerAppProfileRule>): String = JSONArray().apply {
        list.forEach { r ->
            put(JSONObject().apply {
                put("id", r.id); put("label", r.appLabel); put("pkg", r.packageName); put("preset", r.presetId)
            })
        }
    }.toString()

    private fun parsePerAppRules(json: String): List<PerAppProfileRule> = runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                PerAppProfileRule(o.getString("id"), o.getString("label"), o.getString("pkg"), o.getString("preset"))
            }.getOrNull()
        }
    }.getOrDefault(PresetCatalog.defaultPerAppRules)

    private fun serializeHaloConfig(c: HaloRgbConfig): String = JSONObject().apply {
        put("en", c.enabled); put("notif", c.notificationBeatMode)
        put("bth", c.beatTriggerThresholdPct); put("bcd", c.beatCooldownMs)
        put("hw", c.hardwareDynamicLightSync)
        put("mode", c.patternMode.name); put("pal", c.palette.name)
        put("sens", c.sensitivity); put("br", c.brightness)
        put("dec", c.decaySpeed); put("sys", c.useSystemVisualizer)
    }.toString()

    private fun parseHaloConfig(json: String): HaloRgbConfig = runCatching {
        val o = JSONObject(json)
        HaloRgbConfig(
            enabled = o.optBoolean("en", true),
            notificationBeatMode = o.optBoolean("notif", true),
            beatTriggerThresholdPct = o.optInt("bth", 58),
            beatCooldownMs = o.optInt("bcd", 1100),
            hardwareDynamicLightSync = o.optBoolean("hw", false),
            patternMode = runCatching { HaloPatternMode.valueOf(o.optString("mode")) }.getOrDefault(HaloPatternMode.MONSTER_PULSE),
            palette = runCatching { HaloPalette.valueOf(o.optString("pal")) }.getOrDefault(HaloPalette.IQOO_MOTORSPORT),
            sensitivity = o.optInt("sens", 72),
            brightness = o.optInt("br", 88),
            decaySpeed = o.optInt("dec", 65),
            useSystemVisualizer = o.optBoolean("sys", false)
        )
    }.getOrDefault(HaloRgbConfig())
}
