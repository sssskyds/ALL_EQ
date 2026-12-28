package com.example.data

import com.example.model.AgcStrength
import com.example.model.AnalogXLevel
import com.example.model.AppSettings
import com.example.model.BassMode
import com.example.model.ClarityMode
import com.example.model.ClassicEnhancersConfig
import com.example.model.ConvolverPreset
import com.example.model.CureTechLevel
import com.example.model.CurvePoint
import com.example.model.DdcProfile
import com.example.model.DspConfig
import com.example.model.DynamicEqBandParams
import com.example.model.DynamicSystemDevice
import com.example.model.EffectIntensity
import com.example.model.EqMode
import com.example.model.FetCompressorConfig
import com.example.model.FilterType
import com.example.model.HalPrecision
import com.example.model.HiResAudioQuality
import com.example.model.MbcBandConfig
import com.example.model.ModulationEffect
import com.example.model.OutputRoute
import com.example.model.ParametricFilter
import com.example.model.PerAppProfileRule
import com.example.model.PresetCatalog
import com.example.model.PresetCategory
import com.example.model.ReverbSpace
import com.example.model.SosSection
import com.example.model.SoundPreset
import com.example.model.VheQuality
import com.example.model.defaultMbcBands
import org.json.JSONArray
import org.json.JSONObject

/**
 * Turns settings into JSON and back, for storage on the phone and for exported files. Reading never trusts the
 * input: a missing or impossible value becomes the neutral default, and every number is kept within its range,
 * because a damaged or manipulated file must not produce dangerous volume.
 */
object ConfigJson {
    private fun JSONObject.bool(key: String, default: Boolean) = optBoolean(key, default)
    private fun JSONObject.int(key: String, default: Int, range: IntRange = 0..100): Int {
        val v = optDouble(key)
        return if (v.isFinite()) v.coerceIn(range.first.toDouble(), range.last.toDouble()).toInt() else default
    }

    private fun JSONObject.float(key: String, default: Float, min: Float, max: Float): Float {
        val v = optDouble(key)
        return if (v.isFinite()) v.toFloat().coerceIn(min, max) else default
    }

    private inline fun <reified E : Enum<E>> JSONObject.enum(key: String, default: E): E {
        val name = optString(key)
        return enumValues<E>().firstOrNull { it.name == name } ?: default
    }

    private fun JSONObject.text(key: String, default: String = "", maxLength: Int = 200): String =
        if (isNull(key)) default else optString(key, default).take(maxLength)

    private fun Float.json(): Double = toString().toDouble()

    private fun numbers(values: List<Number>) = JSONArray().apply {
        values.forEach { put(if (it is Float) it.json() else it.toDouble()) }
    }

    private fun JSONArray.numbers(): List<Double> = List(length()) { optDouble(it) }
    private fun <T> JSONArray.objects(max: Int, read: (JSONObject) -> T?): List<T> =
        (0 until minOf(length(), max)).mapNotNull { i -> optJSONObject(i)?.let { runCatching { read(it) }.getOrNull() } }

    // region Sound

    fun toJson(c: DspConfig): JSONObject = JSONObject().apply {
        put("version", 3)
        put("eqMode", c.eqMode.name)
        put("activePresetId", c.activePresetId)
        put("bandGains", numbers(c.bandGains))
        put("dynamicEqBands", JSONArray().apply {
            c.dynamicEqBands.forEach { put(JSONObject().put("th", it.thresholdDb.json()).put("at", it.attackMs.json()).put("rl", it.releaseMs.json())) }
        })
        put("parametricFilters", filtersToJson(c.parametricFilters))
        put("parametricPreampDb", c.parametricPreampDb.json())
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
        put("agcMaxOutputDb", c.agcMaxOutputDb.json())
        put("targetLufs", c.targetLufs.json())
        put("mbcEnabled", c.mbcEnabled)
        put("mbcBands", JSONArray().apply {
            c.mbcBands.forEach { b ->
                put(JSONObject().apply {
                    put("label", b.label); put("cutoff", b.cutoffHz.json())
                    put("thresh", b.thresholdDb.json()); put("ratio", b.ratio.json())
                    put("pre", b.preGainDb.json()); put("post", b.postGainDb.json())
                })
            }
        })
        put("fet", JSONObject().apply {
            val f = c.fetCompressor
            put("en", f.enabled); put("th", f.thresholdDb.json()); put("rt", f.ratio.json())
            put("kn", f.kneeDb.json()); put("at", f.attackMs.json())
            put("rl", f.releaseMs.json()); put("mk", f.makeupGainDb.json())
        })
        put("cureTechEnabled", c.cureTechEnabled)
        put("cureTechLevel", c.cureTechLevel.name)
        put("speakerOptimizationEnabled", c.speakerOptimizationEnabled)
        put("outputGainDb", c.outputGainDb.json())
        put("channelPan", c.channelPan.json())
        put("limiterEnabled", c.limiterEnabled)
        put("limiterThresholdDb", c.limiterThresholdDb.json())
        put("autoHeadroomProtection", c.autoHeadroomProtection)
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
    }

    fun config(o: JSONObject): DspConfig {
        val d = DspConfig()
        val m = EffectIntensity.MODERATE
        val mode = o.enum("eqMode", d.eqMode)
        val gains = o.optJSONArray("bandGains")?.numbers()?.takeIf { it.size == EqMode.ofSliders(mode, it.size).bandCount && (mode.isParametric || it.size == mode.bandCount) }
        val ce = o.optJSONObject("classicEnhancers") ?: JSONObject()
        val fet = o.optJSONObject("fet") ?: JSONObject()
        val f = d.fetCompressor
        val mbc = o.optJSONArray("mbcBands")
        val dynamic = o.optJSONArray("dynamicEqBands")
        // Version 1 stored the gain even while its switch was off.
        val gainSwitchedOff = o.has("loudnessEnabled") && !o.optBoolean("loudnessEnabled")

        return DspConfig(
            eqMode = mode,
            activePresetId = o.text("activePresetId", d.activePresetId),
            bandGains = List(gains?.size ?: mode.bandCount) { i -> gains?.get(i)?.takeIf { it.isFinite() }?.toFloat()?.coerceIn(-12f, 12f) ?: 0f },
            dynamicEqBands = List(10) { i ->
                val b = dynamic?.optJSONObject(i) ?: JSONObject()
                DynamicEqBandParams(b.float("th", -18f, -60f, 0f), b.float("at", 15f, 0.5f, 500f), b.float("rl", 120f, 5f, 3000f))
            },
            parametricFilters = filters(o.optJSONArray("parametricFilters"), ParametricFilter.MAX_FILTERS),
            parametricPreampDb = o.float("parametricPreampDb", 0f, -30f, 12f),
            ddcEnabled = o.bool("ddcEnabled", d.ddcEnabled),
            selectedDdcId = o.text("selectedDdcId", d.selectedDdcId),
            convolverEnabled = o.bool("convolverEnabled", d.convolverEnabled),
            selectedConvolverId = o.text("selectedConvolverId", d.selectedConvolverId),
            convolverCrossChannelPct = o.int("convolverCrossChannelPct", d.convolverCrossChannelPct),
            vseEnabled = o.bool("vseEnabled", d.vseEnabled),
            vseStrength = o.int("vseStrength", d.vseStrength),
            bassEnabled = o.bool("bassEnabled", d.bassEnabled),
            bassMode = o.enum("bassMode", d.bassMode),
            bassFrequencyHz = o.int("bassFrequencyHz", d.bassFrequencyHz, 40..100),
            bassStrength = o.int("bassStrength", d.bassStrength),
            clarityEnabled = o.bool("clarityEnabled", d.clarityEnabled),
            clarityMode = o.enum("clarityMode", d.clarityMode),
            clarityBoost = o.int("clarityBoost", d.clarityBoost),
            dynamicSystemEnabled = o.bool("dynamicSystemEnabled", d.dynamicSystemEnabled),
            dynamicSystemDevice = o.enum("dynamicSystemDevice", d.dynamicSystemDevice),
            dynamicBassPct = o.int("dynamicBassPct", d.dynamicBassPct),
            tube6n1jEnabled = o.bool("tube6n1jEnabled", d.tube6n1jEnabled),
            analogXEnabled = o.bool("analogXEnabled", d.analogXEnabled),
            analogXLevel = o.enum("analogXLevel", d.analogXLevel),
            classicEnhancers = ClassicEnhancersConfig(
                xBassEnabled = ce.optBoolean("xBassE"), xBassLevel = ce.int("xBassL", 55), xBassIntensity = ce.enum("xBassI", m),
                xWideEnabled = ce.optBoolean("xWideE"), xWideLevel = ce.int("xWideL", 55), xWideIntensity = ce.enum("xWideI", m),
                bbeEnabled = ce.optBoolean("bbeE"), bbeLevel = ce.int("bbeL", 55), bbeIntensity = ce.enum("bbeI", m),
                bbeVivaEnabled = ce.optBoolean("vivaE"), bbeVivaLevel = ce.int("vivaL", 55), bbeVivaIntensity = ce.enum("vivaI", m),
                crystalizerEnabled = ce.optBoolean("crystE"), crystalizerLevel = ce.int("crystL", 60), crystalizerIntensity = ce.enum("crystI", m),
                am3dEnabled = ce.optBoolean("am3dE"), am3dLevel = ce.int("am3dL", 55), am3dIntensity = ce.enum("am3dI", m),
                bongioviDpsEnabled = ce.optBoolean("bongiE"), bongioviLevel = ce.int("bongiL", 60), bongioviIntensity = ce.enum("bongiI", m)
            ),
            virtualizerEnabled = o.bool("virtualizerEnabled", d.virtualizerEnabled),
            stereoWidth = o.int("stereoWidth", d.stereoWidth),
            midImageStrength = o.int("midImageStrength", d.midImageStrength),
            differentialSurroundEnabled = o.bool("differentialSurroundEnabled", d.differentialSurroundEnabled),
            differentialDelayMs = o.int("differentialDelayMs", d.differentialDelayMs, 1..20),
            vheEnabled = o.bool("vheEnabled", d.vheEnabled),
            vheQuality = o.enum("vheQuality", d.vheQuality),
            stereoImagerEnabled = o.bool("stereoImagerEnabled", d.stereoImagerEnabled),
            imagerLowWidth = o.int("imagerLowWidth", d.imagerLowWidth),
            imagerMidWidth = o.int("imagerMidWidth", d.imagerMidWidth),
            imagerHighWidth = o.int("imagerHighWidth", d.imagerHighWidth),
            reverbEnabled = o.bool("reverbEnabled", d.reverbEnabled),
            reverbSpace = o.enum("reverbSpace", d.reverbSpace),
            reverbRoomSize = o.int("reverbRoomSize", d.reverbRoomSize),
            reverbSoundField = o.int("reverbSoundField", d.reverbSoundField),
            reverbDamping = o.int("reverbDamping", d.reverbDamping),
            reverbWetSignal = o.int("reverbWetSignal", d.reverbWetSignal),
            reverbDrySignal = o.int("reverbDrySignal", d.reverbDrySignal),
            modulationEffect = o.enum("modulationEffect", d.modulationEffect),
            modulationDepth = o.int("modulationDepth", d.modulationDepth),
            modulationRate = o.int("modulationRate", d.modulationRate),
            agcEnabled = o.bool("agcEnabled", d.agcEnabled),
            agcStrength = o.enum("agcStrength", d.agcStrength),
            agcMaxGainX = o.int("agcMaxGainX", d.agcMaxGainX, 1..16),
            agcMaxOutputDb = o.float("agcMaxOutputDb", d.agcMaxOutputDb, -12f, 0f),
            targetLufs = o.float("targetLufs", d.targetLufs, -24f, -9f),
            mbcEnabled = o.bool("mbcEnabled", d.mbcEnabled),
            mbcBands = defaultMbcBands().mapIndexed { i, b ->
                val x = mbc?.takeIf { it.length() == 5 }?.optJSONObject(i) ?: return@mapIndexed b
                MbcBandConfig(
                    b.label, x.float("cutoff", b.cutoffHz, 30f, 20_000f), x.float("thresh", b.thresholdDb, -60f, 0f),
                    x.float("ratio", b.ratio, 1f, 20f), x.float("pre", b.preGainDb, -12f, 12f), x.float("post", b.postGainDb, -12f, 12f)
                )
            },
            fetCompressor = FetCompressorConfig(
                enabled = fet.optBoolean("en"),
                thresholdDb = fet.float("th", f.thresholdDb, -60f, 0f),
                ratio = fet.float("rt", f.ratio, 1f, 20f),
                kneeDb = fet.float("kn", f.kneeDb, 0f, 24f),
                attackMs = fet.float("at", f.attackMs, 0.1f, 200f),
                releaseMs = fet.float("rl", f.releaseMs, 5f, 2000f),
                makeupGainDb = fet.float("mk", f.makeupGainDb, 0f, 12f)
            ),
            cureTechEnabled = o.bool("cureTechEnabled", d.cureTechEnabled),
            cureTechLevel = o.enum("cureTechLevel", d.cureTechLevel),
            speakerOptimizationEnabled = o.bool("speakerOptimizationEnabled", d.speakerOptimizationEnabled),
            outputGainDb = if (gainSwitchedOff) 0f else o.float("outputGainDb", d.outputGainDb, -12f, 10f),
            channelPan = o.float("channelPan", d.channelPan, -1f, 1f),
            limiterEnabled = o.bool("limiterEnabled", d.limiterEnabled),
            limiterThresholdDb = o.float("limiterThresholdDb", d.limiterThresholdDb, -12f, 0f),
            autoHeadroomProtection = o.bool("autoHeadroomProtection", d.autoHeadroomProtection),
            presetIntensity = o.enum("presetIntensity", m),
            ddcIntensity = o.enum("ddcIntensity", m),
            convolverIntensity = o.enum("convolverIntensity", m),
            vseIntensity = o.enum("vseIntensity", m),
            bassIntensity = o.enum("bassIntensity", m),
            clarityIntensity = o.enum("clarityIntensity", m),
            dynamicSystemIntensity = o.enum("dynamicSystemIntensity", m),
            tube6n1jIntensity = o.enum("tube6n1jIntensity", m),
            surroundIntensity = o.enum("surroundIntensity", m),
            differentialIntensity = o.enum("differentialIntensity", m),
            imagerIntensity = o.enum("imagerIntensity", m),
            reverbIntensity = o.enum("reverbIntensity", m),
            modulationIntensity = o.enum("modulationIntensity", m),
            mbcIntensity = o.enum("mbcIntensity", m),
            fetIntensity = o.enum("fetIntensity", m),
            speakerOptIntensity = o.enum("speakerOptIntensity", m),
            masterGateIntensity = o.enum("masterGateIntensity", d.masterGateIntensity)
        )
    }

    private fun filtersToJson(filters: List<ParametricFilter>) = JSONArray().apply {
        filters.forEach { put(JSONObject().put("type", it.type.name).put("hz", it.frequencyHz.json()).put("db", it.gainDb.json()).put("q", it.q.json()).put("on", it.enabled)) }
    }

    private fun filters(a: JSONArray?, max: Int): List<ParametricFilter> = a?.objects(max) {
        ParametricFilter(
            it.enum("type", FilterType.PEAKING), it.float("hz", 1000f, 1f, 96_000f), it.float("db", 0f, -60f, 60f),
            it.float("q", 1f, 0.05f, 100f), it.optBoolean("on", true)
        )
    }.orEmpty()

    // endregion

    // region Library

    fun presetsToJson(presets: List<SoundPreset>) = JSONArray().apply {
        presets.forEach { p ->
            put(JSONObject().apply {
                put("id", p.id); put("name", p.name); put("subtitle", p.subtitle)
                put("eqMode", p.eqMode.name)
                put("bandGains", numbers(p.bandGains))
                put("bassEnabled", p.bassEnabled); put("bassMode", p.bassMode.name); put("bassStrength", p.bassStrength)
                put("virtualizerEnabled", p.virtualizerEnabled); put("stereoWidth", p.stereoWidth); put("clarityBoost", p.clarityBoost)
                put("loudnessEnabled", p.loudnessEnabled); put("outputGainDb", p.outputGainDb.json())
                put("reverbEnabled", p.reverbEnabled); put("reverbSpace", p.reverbSpace.name)
                put("presetIntensity", p.presetIntensity.name)
                put("bassIntensity", p.bassIntensity.name)
                put("clarityIntensity", p.clarityIntensity.name)
                put("surroundIntensity", p.surroundIntensity.name)
                put("reverbIntensity", p.reverbIntensity.name)
                put("masterGateIntensity", p.masterGateIntensity.name)
                p.fullConfig?.let { put("config", toJson(it)) }
            })
        }
    }

    fun presets(a: JSONArray): List<SoundPreset> = a.objects(MAX_ITEMS) { o ->
        val mode = o.enum("eqMode", EqMode.FIR_10)
        val raw = o.optJSONArray("bandGains")?.numbers()?.map { if (it.isFinite()) it.toFloat().coerceIn(-12f, 12f) else 0f }
        val bands = raw?.takeIf { it.size == mode.bandCount || it.size == 10 } ?: List(mode.bandCount) { 0f }
        val m = EffectIntensity.MODERATE
        SoundPreset(
            id = o.getString("id"),
            name = o.getString("name").take(80),
            subtitle = o.text("subtitle", "Custom profile"),
            category = PresetCategory.CUSTOM,
            eqMode = if (bands.size == mode.bandCount) mode else EqMode.FIR_10,
            bandGains = bands,
            bassEnabled = o.optBoolean("bassEnabled"),
            bassMode = o.enum("bassMode", BassMode.NATURAL),
            bassStrength = o.int("bassStrength", 35),
            virtualizerEnabled = o.optBoolean("virtualizerEnabled"),
            stereoWidth = o.int("stereoWidth", 30),
            clarityBoost = o.int("clarityBoost", 0),
            loudnessEnabled = o.optBoolean("loudnessEnabled"),
            outputGainDb = o.float("outputGainDb", 0f, -12f, 10f),
            reverbEnabled = o.optBoolean("reverbEnabled"),
            reverbSpace = o.enum("reverbSpace", ReverbSpace.NONE),
            presetIntensity = o.enum("presetIntensity", m),
            bassIntensity = o.enum("bassIntensity", m),
            clarityIntensity = o.enum("clarityIntensity", m),
            surroundIntensity = o.enum("surroundIntensity", m),
            reverbIntensity = o.enum("reverbIntensity", m),
            masterGateIntensity = o.enum("masterGateIntensity", EffectIntensity.SLIGHT),
            isCustom = true,
            fullConfig = o.optJSONObject("config")?.let(::config)
        )
    }.distinctBy { it.id }

    fun ddcsToJson(ddcs: List<DdcProfile>) = JSONArray().apply {
        ddcs.forEach { d ->
            put(JSONObject().apply {
                put("id", d.id); put("modelName", d.modelName); put("brand", d.brand); put("desc", d.description)
                put("curve", numbers(d.correction10BandDb))
                if (d.filters.isNotEmpty()) put("filters", filtersToJson(d.filters))
                if (d.preampDb != 0f) put("preamp", d.preampDb.json())
                if (d.sections48k.isNotEmpty()) put("sos48", numbers(d.sections48k.flatMap { listOf(it.b0, it.b1, it.b2, it.a1, it.a2) }))
                if (d.sections44k.isNotEmpty()) put("sos44", numbers(d.sections44k.flatMap { listOf(it.b0, it.b1, it.b2, it.a1, it.a2) }))
                if (d.curvePoints.isNotEmpty()) put("points", numbers(d.curvePoints.flatMap { listOf(it.hz, it.db) }))
            })
        }
    }

    fun ddcs(a: JSONArray): List<DdcProfile> = a.objects(MAX_ITEMS) { o ->
        fun sections(key: String) = o.optJSONArray(key)?.numbers()?.takeIf { v -> v.size % 5 == 0 && v.size <= 320 && v.all { it.isFinite() } }
            ?.chunked(5) { SosSection(it[0], it[1], it[2], it[3], it[4]) }.orEmpty()
        val points = o.optJSONArray("points")?.numbers()?.takeIf { v -> v.size % 2 == 0 && v.size <= 40_000 && v.all { it.isFinite() } }
            ?.chunked(2) { CurvePoint(it[0].toFloat(), it[1].toFloat().coerceIn(-60f, 60f)) }?.filter { it.hz > 0f }?.sortedBy { it.hz }.orEmpty()
        val curve = o.optJSONArray("curve")?.numbers()?.takeIf { it.size == 10 }
        DdcProfile(
            id = o.getString("id"),
            modelName = o.getString("modelName").take(80),
            brand = o.text("brand", "Imported", 40),
            description = o.text("desc"),
            correction10BandDb = curve?.map { if (it.isFinite()) it.toFloat().coerceIn(-12f, 12f) else 0f } ?: PresetCatalog.flatBands10,
            isCustom = true,
            filters = filters(o.optJSONArray("filters"), 64),
            preampDb = o.float("preamp", 0f, -40f, 20f),
            sections48k = sections("sos48"),
            sections44k = sections("sos44"),
            curvePoints = points
        )
    }.distinctBy { it.id }

    fun convolversToJson(list: List<ConvolverPreset>) = JSONArray().apply {
        list.forEach { c ->
            put(JSONObject().apply {
                put("id", c.id); put("name", c.name); put("sub", c.subtitle)
                put("ch", c.channels); put("path", c.filePath ?: "")
                put("sig", numbers(c.eqSignature10Band))
            })
        }
    }

    fun convolvers(a: JSONArray): List<ConvolverPreset> = a.objects(MAX_ITEMS) { o ->
        val signature = o.optJSONArray("sig")?.numbers()?.takeIf { it.size == 10 }
        ConvolverPreset(
            id = o.getString("id"),
            name = o.getString("name").take(80),
            subtitle = o.text("sub", "Imported"),
            channels = o.int("ch", 2, 1..4),
            isCustom = true,
            // Version 1 stored the full path, which changes when the app moves to another phone or user.
            filePath = o.text("path", maxLength = 1000).substringAfterLast('/').takeIf { ImpulseStore.isSafeName(it) },
            eqSignature10Band = signature?.map { if (it.isFinite()) it.toFloat().coerceIn(-15f, 15f) else 0f } ?: PresetCatalog.flatBands10
        )
    }.distinctBy { it.id }

    fun rulesToJson(list: List<PerAppProfileRule>) = JSONArray().apply {
        list.forEach { r ->
            put(JSONObject().apply {
                put("id", r.id); put("label", r.appLabel); put("pkg", r.packageName); put("preset", r.presetId)
                r.customConfig?.let { put("config", toJson(it)) }
            })
        }
    }

    fun rules(a: JSONArray): List<PerAppProfileRule> = a.objects(MAX_ITEMS) { o ->
        val app = o.getString("pkg").take(223)
        val label = o.getString("label").take(80)
        PerAppProfileRule(
            id = o.getString("id"),
            // Version 1 came with a wrong name for this app.
            appLabel = if (app == "com.google.android.youtube" && label == "Podcasts & Talk") "YouTube" else label,
            packageName = app,
            presetId = o.getString("preset"),
            customConfig = o.optJSONObject("config")?.let(::config)
        )
    }.distinctBy { it.packageName.lowercase() }

    // endregion

    fun toJson(s: AppSettings): JSONObject = JSONObject().apply {
        put("masterEnabled", s.masterEnabled)
        put("globalMixMode", s.globalMixMode)
        put("autoSwitchRoute", s.autoSwitchRoute)
        put("appRulesEnabled", s.appRulesEnabled)
        put("halPrecision", s.halPrecision.name)
        put("synthQuality", s.synthQuality.name)
        put("backgroundEnabled", s.backgroundEnabled)
        put("startOnBoot", s.startOnBoot)
        s.manualRoute?.let { put("manualRoute", it.name) }
    }

    fun settings(o: JSONObject): AppSettings {
        val d = AppSettings()
        return AppSettings(
            masterEnabled = o.bool("masterEnabled", d.masterEnabled),
            globalMixMode = o.bool("globalMixMode", d.globalMixMode),
            autoSwitchRoute = o.bool("autoSwitchRoute", d.autoSwitchRoute),
            appRulesEnabled = o.bool("appRulesEnabled", d.appRulesEnabled),
            halPrecision = o.enum("halPrecision", HalPrecision.BALANCED),
            synthQuality = o.enum("synthQuality", o.enum("audioQuality", HiResAudioQuality.STUDIO_48K_32F)),
            backgroundEnabled = o.bool("backgroundEnabled", d.backgroundEnabled),
            startOnBoot = o.bool("startOnBoot", d.startOnBoot),
            manualRoute = OutputRoute.entries.firstOrNull { it.name == o.optString("manualRoute") }
        )
    }

    private const val MAX_ITEMS = 1000
}
