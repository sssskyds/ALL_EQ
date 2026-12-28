package com.example.model

import java.util.Locale
import kotlin.math.ln

enum class OutputRoute(val label: String, val shortLabel: String) {
    HEADSET("Wired Headset", "Headset"),
    BLUETOOTH("Bluetooth Audio", "Bluetooth"),
    SPEAKER("Phone Speaker", "Speaker"),

    /** Everything with its own amplifier: USB, HDMI, line-out / AUX and docks. Stored by name, so keep the constant. */
    USB_DAC("USB / Line Out", "USB / Line")
}

/** MODERATE is exactly 1.0x, so the dB shown on a control is the dB that is applied. */
enum class EffectIntensity(
    val label: String,
    val shortLabel: String,
    val gainMultiplier: Float,
    val wetMultiplier: Float,
    val description: String
) {
    SLIGHT("Slight", "Slight", 0.5f, 0.5f, "Half of the values shown"),
    MODERATE("Moderate", "Moderate", 1.0f, 1.0f, "Exactly the values shown"),
    EXTREME("Extreme", "Extreme", 1.5f, 1.5f, "One and a half times the values shown")
}

/** "31", "1.25k", "12.5k": short labels that never round a band to the wrong frequency. */
fun formatFrequencyShort(hz: Int): String = when {
    hz < 1000 -> "$hz"
    hz % 1000 == 0 -> "${hz / 1000}k"
    hz % 10 == 0 && hz % 100 != 0 -> String.format(Locale.US, "%.2fk", hz / 1000.0)
    else -> String.format(Locale.US, "%.1fk", hz / 1000.0)
}

fun formatFrequency(hz: Float): String =
    if (hz < 1000f) String.format(Locale.US, "%.0f Hz", hz)
    else String.format(Locale.US, if (hz % 100f == 0f) "%.1f kHz" else "%.2f kHz", hz / 1000f)

/**
 * Constant names are stored on disk, so they stay even where the old name was misleading:
 * FIR_10 has always been an IIR filter bank.
 */
enum class EqMode(
    val label: String,
    val shortLabel: String,
    val bandCount: Int,
    val frequenciesHz: List<Int>,
    val isDynamic: Boolean = false,
    val isParametric: Boolean = false
) {
    FIR_10(
        label = "10-Band",
        shortLabel = "10 Band",
        bandCount = 10,
        frequenciesHz = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    ),
    IIR_15(
        label = "15-Band",
        shortLabel = "15 Band",
        bandCount = 15,
        frequenciesHz = listOf(25, 40, 63, 100, 160, 250, 400, 630, 1000, 1600, 2500, 4000, 6300, 10000, 16000)
    ),
    GRAPHIC_20(
        label = "20-Band",
        shortLabel = "20 Band",
        bandCount = 20,
        frequenciesHz = listOf(
            31, 44, 62, 88, 125, 177, 250, 354, 500, 707,
            1000, 1414, 2000, 2828, 4000, 5657, 8000, 11314, 14000, 16000
        )
    ),
    IIR_25(
        label = "25-Band",
        shortLabel = "25 Band",
        bandCount = 25,
        frequenciesHz = listOf(
            20, 31, 40, 50, 63, 80, 100, 125, 160, 200, 250, 315, 400,
            500, 630, 800, 1000, 1600, 2500, 3150, 4000, 6300, 8000, 12500, 16000
        )
    ),
    ISO_31(
        label = "31-Band ISO",
        shortLabel = "31 Band",
        bandCount = 31,
        frequenciesHz = listOf(
            20, 25, 31, 40, 50, 63, 80, 100, 125, 160, 200, 250, 315, 400, 500, 630,
            800, 1000, 1250, 1600, 2000, 2500, 3150, 4000, 5000, 6300, 8000, 10000, 12500, 16000, 20000
        )
    ),
    DYNAMIC_10(
        label = "10-Band Dynamic",
        shortLabel = "Dynamic",
        bandCount = 10,
        frequenciesHz = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000),
        isDynamic = true
    ),

    /** Free filters instead of sliders. The 10-band layout is only the storage shape for the unused sliders. */
    PARAMETRIC(
        label = "Parametric",
        shortLabel = "Parametric",
        bandCount = 10,
        frequenciesHz = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000),
        isParametric = true
    );

    val labels: List<String> = frequenciesHz.map(::formatFrequencyShort)

    companion object {
        /** The layout of [count] stored sliders. In parametric mode they are still those of the mode used before. */
        fun ofSliders(mode: EqMode, count: Int): EqMode =
            if (mode.bandCount == count) mode else entries.firstOrNull { !it.isParametric && it.bandCount == count } ?: FIR_10
    }
}

data class DynamicEqBandParams(
    val thresholdDb: Float = -18f,
    val attackMs: Float = 15f,
    val releaseMs: Float = 120f
)

/** Filter types as used by AutoEq, Equalizer APO and Peace. [code] is the name written in those files. */
enum class FilterType(val label: String, val code: String, val hasGain: Boolean) {
    PEAKING("Bell", "PK", true),
    LOW_SHELF("Low shelf", "LSC", true),
    HIGH_SHELF("High shelf", "HSC", true),
    LOW_PASS("Low pass", "LPQ", false),
    HIGH_PASS("High pass", "HPQ", false),
    NOTCH("Notch", "NO", false)
}

data class ParametricFilter(
    val type: FilterType = FilterType.PEAKING,
    val frequencyHz: Float = 1000f,
    val gainDb: Float = 0f,
    val q: Float = 1.0f,
    val enabled: Boolean = true
) {
    companion object {
        const val MIN_HZ = 20f
        const val MAX_HZ = 20_000f
        const val MIN_Q = 0.1f
        const val MAX_Q = 12f
        const val MAX_GAIN_DB = 24f
        const val MAX_FILTERS = 24
    }
}

/** A raw second-order section (a0 = 1) as stored in `.vdc` files. Only valid at the sample rate it was made for. */
data class SosSection(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double)

enum class BassMode(val label: String, val description: String) {
    NATURAL("Natural Bass", "Balanced warm low-end extension"),
    PURE_BASS_PLUS("Pure Bass+", "Tight punchy kick & mid-bass slam"),
    SUBWOOFER("Subwoofer", "Deep sub-60Hz rumble & chest punch")
}

enum class ClarityMode(val label: String, val description: String) {
    NATURAL("Natural", "Clean airy vocal and upper-mid sheen"),
    OZONE_PLUS("OZone+", "Harmonic exciter sparkle & crisp transients"),
    XHIFI("XHiFi", "Lifts the top octaves for extra definition")
}

enum class AnalogXLevel(val label: String, val drive: Float) {
    SLIGHT("Slight", 0.30f),
    MODERATE("Moderate", 0.60f),
    EXTREME("Extreme", 0.95f)
}

enum class DynamicSystemDevice(val label: String, val lowBoostDb: Float, val highLiftDb: Float) {
    COMMON_EARPHONE_V2("Common Earphone v2", 2.2f, 1.5f),
    EXTREME_HEADPHONE_V2("Extreme Headphone v2", 3.5f, 2.2f),
    HIGH_END_HEADPHONE_V2("High-End Headphone v2", 1.8f, 2.0f),
    IQOO_TWS("iQOO TWS / Earbuds", 2.8f, 1.8f),
    APPLE_EARPODS("Apple EarPods", 3.0f, 1.2f),
    STUDIO_IEM("Studio Monitor IEM", 1.2f, 1.4f),
    OVER_EAR_PLANAR("Planar / Over-Ear", 2.0f, 1.0f)
}

enum class VheQuality(val label: String, val level: Int) {
    SLIGHT("Slight", 1),
    LEVEL_1("Level 1", 2),
    LEVEL_2("Level 2", 3),
    LEVEL_3("Level 3", 4),
    LEVEL_4("Level 4", 5)
}

enum class ReverbSpace(val label: String, val presetCode: Short) {
    NONE("Dry Studio", 0),
    SMALL_ROOM("Small Room", 1),
    MEDIUM_ROOM("Medium Room", 2),
    MEDIUM_HALL("Studio Hall", 4),
    LARGE_HALL("Concert Hall", 5),
    PLATE_STUDIO("Plate Reverb", 6)
}

enum class ModulationEffect(val label: String, val description: String) {
    OFF("Off", "Bypass special modulation effects"),
    FLANGE("Flange", "Classic sweeping jet-plane comb delay"),
    INVERT_FLANGE("Invert Flange", "Hollow out-of-phase flanger sweep"),
    SLOW_CHORUS("Slow Chorus", "Lush shimmering stereo doubling"),
    PHASE_SHIFT("Phase Shift", "Warm swirling all-pass phaser"),
    INVERT_PHASE_SHIFT("Invert Phase", "Deep inverted stereo phase notch"),
    ROBOT_1("Robot 1", "Metallic 90Hz ring-modulator synth voice"),
    ROBOT_2("Robot 2", "Harmonic dual-carrier vocoder shimmer")
}

/** How quickly the automatic gain follows the music. Every strength settles on the same target loudness. */
enum class AgcStrength(val label: String, val windowSeconds: Double, val smoothingSeconds: Double) {
    SLIGHT("Slow", 3.0, 1.2),
    MODERATE("Medium", 1.5, 0.5),
    EXTREME("Fast", 0.6, 0.2)
}

enum class CureTechLevel(val label: String, val crossfeed: Float, val hfRollDb: Float) {
    SLIGHT("Slight", 0.14f, -0.8f),
    MODERATE("Moderate", 0.24f, -1.8f),
    EXTREME("Extreme", 0.36f, -3.2f)
}

enum class PresetCategory(val label: String) {
    ALL("All"),
    STUDIO("Studio"),
    BASS("Bass"),
    VOCAL("Vocal"),
    GENRE("Genre"),
    CUSTOM("Custom")
}

/** Output rate for the built-in test sounds. Local files always play at their own rate. */
enum class HiResAudioQuality(
    val label: String,
    val shortLabel: String,
    val sampleRateHz: Int,
    val bitrateLabel: String
) {
    STUDIO_48K_32F("48 kHz • 32-bit Float", "48k / 32F", 48_000, "3.07 Mbps"),
    HIRES_96K_32F("96 kHz • 32-bit Float", "96k / 32F", 96_000, "6.14 Mbps"),
    ULTRA_192K_32F("192 kHz • 32-bit Float", "192k / 32F", 192_000, "12.29 Mbps")
}

/**
 * Block length of Android's system-wide effect. Longer blocks separate bass bands better and add delay.
 * Measured with AOSP's effect library at 48 kHz: 10 ms leaves 8 of 31 third-octave bands without any effect.
 */
enum class HalPrecision(val label: String, val frameMs: Float, val latencyMs: Int, val description: String) {
    LOW_LATENCY("Low delay", 10f, 5, "Best for games and video calls. Bass bands are coarse."),
    BALANCED("Balanced", 42f, 21, "Recommended. Accurate bass with a delay you won't notice in video."),
    HIGH("Most accurate", 85f, 64, "Finest bass control. Video may look slightly out of sync.")
}

data class MbcBandConfig(
    val label: String,
    val cutoffHz: Float,
    val thresholdDb: Float = -16f,
    val ratio: Float = 2.5f,
    val preGainDb: Float = 0f,
    val postGainDb: Float = 0f
)

data class FetCompressorConfig(
    val enabled: Boolean = false,
    val thresholdDb: Float = -14f,
    val ratio: Float = 4.0f,
    val kneeDb: Float = 6f,
    val attackMs: Float = 5f,
    val releaseMs: Float = 80f,
    val makeupGainDb: Float = 2.0f
)

data class ClassicEnhancersConfig(
    val xBassEnabled: Boolean = false,
    val xBassLevel: Int = 55,
    val xBassIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val xWideEnabled: Boolean = false,
    val xWideLevel: Int = 55,
    val xWideIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val bbeEnabled: Boolean = false,
    val bbeLevel: Int = 55,
    val bbeIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val bbeVivaEnabled: Boolean = false,
    val bbeVivaLevel: Int = 55,
    val bbeVivaIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val crystalizerEnabled: Boolean = false,
    val crystalizerLevel: Int = 60,
    val crystalizerIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val am3dEnabled: Boolean = false,
    val am3dLevel: Int = 55,
    val am3dIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val bongioviDpsEnabled: Boolean = false,
    val bongioviLevel: Int = 60,
    val bongioviIntensity: EffectIntensity = EffectIntensity.MODERATE
) {
    val anyEnabled: Boolean
        get() = xBassEnabled || xWideEnabled || bbeEnabled || bbeVivaEnabled ||
            crystalizerEnabled || am3dEnabled || bongioviDpsEnabled

    fun allOff(): ClassicEnhancersConfig = copy(
        xBassEnabled = false, xWideEnabled = false, bbeEnabled = false, bbeVivaEnabled = false,
        crystalizerEnabled = false, am3dEnabled = false, bongioviDpsEnabled = false
    )
}

/**
 * A headphone correction. Imported profiles keep their real filters ([filters], [sections48k], [sections44k])
 * or their measured curve ([curvePoints]); [correction10BandDb] is a summary for lists and thumbnails,
 * and the actual curve only for the built-in hand-tuned profiles.
 */
data class DdcProfile(
    val id: String,
    val modelName: String,
    val brand: String,
    val description: String,
    val correction10BandDb: List<Float>,
    val isCustom: Boolean = false,
    val filters: List<ParametricFilter> = emptyList(),
    val preampDb: Float = 0f,
    val sections48k: List<SosSection> = emptyList(),
    val sections44k: List<SosSection> = emptyList(),
    val curvePoints: List<CurvePoint> = emptyList()
) {
    val hasExactData: Boolean
        get() = filters.isNotEmpty() || sections48k.isNotEmpty() || sections44k.isNotEmpty() || curvePoints.isNotEmpty()

    /** The curve to draw or interpolate when there are no exact filters. */
    val points: List<CurvePoint>
        get() = when {
            curvePoints.isNotEmpty() -> curvePoints
            filters.isNotEmpty() || sections48k.isNotEmpty() || sections44k.isNotEmpty() -> emptyList()
            else -> EqBands.frequenciesHz.mapIndexed { i, hz ->
                CurvePoint(hz.toFloat(), correction10BandDb.getOrElse(i) { 0f })
            }
        }
}

data class CurvePoint(val hz: Float, val db: Float)

data class ConvolverPreset(
    val id: String,
    val name: String,
    val subtitle: String,
    val channels: Int = 2,
    val isCustom: Boolean = false,
    /** File name inside the app's `irs` folder. Older versions stored an absolute path. */
    val filePath: String? = null,
    /** Tone of the impulse response at the 10 EQ frequencies, used where only an EQ is available. */
    val eqSignature10Band: List<Float> = List(10) { 0f }
)

/** [customConfig] holds the changes the user made while this app was playing. It never touches their own profiles. */
data class PerAppProfileRule(
    val id: String,
    val appLabel: String,
    val packageName: String,
    val presetId: String,
    val customConfig: DspConfig? = null
)

data class SoundPreset(
    val id: String,
    val name: String,
    val subtitle: String,
    val category: PresetCategory,
    val bandGains: List<Float>, // Canonical anchor curve matching eqMode (default 10-band)
    val bassEnabled: Boolean = false,
    val bassMode: BassMode = BassMode.NATURAL,
    val bassStrength: Int = 35,
    val virtualizerEnabled: Boolean = false,
    val stereoWidth: Int = 30,
    val clarityBoost: Int = 0,
    val loudnessEnabled: Boolean = false,
    val outputGainDb: Float = 0f,
    val reverbEnabled: Boolean = false,
    val reverbSpace: ReverbSpace = ReverbSpace.NONE,
    val presetIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val bassIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val clarityIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val surroundIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val reverbIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val masterGateIntensity: EffectIntensity = EffectIntensity.SLIGHT,
    val isCustom: Boolean = false,
    val eqMode: EqMode = EqMode.FIR_10,
    /** Complete snapshot. Set for every profile saved by the user; null for built-in presets and old saves. */
    val fullConfig: DspConfig? = null
) {
    /**
     * The configuration this preset stands for. A preset defines the whole sound, so nothing left over from
     * the previous one can colour it. Settings that belong to the device rather than the sound (headphone
     * correction, speaker tuning, limiter, headroom, balance) are kept from [current] for built-in presets.
     */
    fun applyTo(current: DspConfig): DspConfig {
        fullConfig?.let { return it.copy(masterEnabled = current.masterEnabled, activePresetId = id) }

        val mode = when {
            isCustom && bandGains.size == eqMode.bandCount -> eqMode
            current.eqMode.isParametric -> EqMode.FIR_10
            else -> current.eqMode
        }
        val gains = if (bandGains.size == mode.bandCount && mode.frequenciesHz == eqMode.frequenciesHz) bandGains
        else EqBands.resampleCurve(eqMode.frequenciesHz, bandGains, mode.frequenciesHz)
        return DspConfig(
            masterEnabled = current.masterEnabled,
            eqMode = mode,
            activePresetId = id,
            bandGains = gains,
            dynamicEqBands = current.dynamicEqBands,
            parametricFilters = current.parametricFilters,
            parametricPreampDb = current.parametricPreampDb,
            ddcEnabled = current.ddcEnabled,
            selectedDdcId = current.selectedDdcId,
            ddcIntensity = current.ddcIntensity,
            selectedConvolverId = current.selectedConvolverId,
            bassEnabled = bassEnabled,
            bassMode = bassMode,
            bassStrength = bassStrength,
            clarityEnabled = clarityBoost > 0,
            clarityBoost = clarityBoost,
            virtualizerEnabled = virtualizerEnabled,
            stereoWidth = stereoWidth,
            midImageStrength = 0,
            outputGainDb = if (loudnessEnabled) outputGainDb else 0f,
            reverbEnabled = reverbEnabled && reverbSpace != ReverbSpace.NONE,
            reverbSpace = if (reverbSpace == ReverbSpace.NONE) ReverbSpace.SMALL_ROOM else reverbSpace,
            speakerOptimizationEnabled = current.speakerOptimizationEnabled,
            speakerOptIntensity = current.speakerOptIntensity,
            channelPan = current.channelPan,
            limiterEnabled = current.limiterEnabled,
            limiterThresholdDb = current.limiterThresholdDb,
            autoHeadroomProtection = current.autoHeadroomProtection,
            presetIntensity = presetIntensity,
            bassIntensity = bassIntensity,
            clarityIntensity = clarityIntensity,
            surroundIntensity = surroundIntensity,
            reverbIntensity = reverbIntensity,
            masterGateIntensity = masterGateIntensity
        )
    }
}

/** The sound for one output. The defaults are neutral: a new install does not change what you hear. */
data class DspConfig(
    val masterEnabled: Boolean = true,
    val eqMode: EqMode = EqMode.FIR_10,
    val activePresetId: String = PresetCatalog.FLAT_ID,
    val bandGains: List<Float> = PresetCatalog.flatBands10,
    val dynamicEqBands: List<DynamicEqBandParams> = List(10) { DynamicEqBandParams() },
    val parametricFilters: List<ParametricFilter> = emptyList(),
    val parametricPreampDb: Float = 0f,

    // DDC & Convolver
    val ddcEnabled: Boolean = false,
    val selectedDdcId: String = PresetCatalog.DEFAULT_DDC_ID,
    val convolverEnabled: Boolean = false,
    val selectedConvolverId: String = PresetCatalog.DEFAULT_CONVOLVER_ID,
    val convolverCrossChannelPct: Int = 0,

    // Tone, Bass, Clarity & Analog
    val vseEnabled: Boolean = false,
    val vseStrength: Int = 45,
    val bassEnabled: Boolean = false,
    val bassMode: BassMode = BassMode.PURE_BASS_PLUS,
    val bassFrequencyHz: Int = 60,
    val bassStrength: Int = 55,
    val clarityEnabled: Boolean = false,
    val clarityMode: ClarityMode = ClarityMode.OZONE_PLUS,
    val clarityBoost: Int = 35,
    val dynamicSystemEnabled: Boolean = false,
    val dynamicSystemDevice: DynamicSystemDevice = DynamicSystemDevice.COMMON_EARPHONE_V2,
    val dynamicBassPct: Int = 35,
    val tube6n1jEnabled: Boolean = false,
    val analogXEnabled: Boolean = false,
    val analogXLevel: AnalogXLevel = AnalogXLevel.SLIGHT,
    val classicEnhancers: ClassicEnhancersConfig = ClassicEnhancersConfig(),

    // Spatial, Surround, Reverb & Modulation
    val virtualizerEnabled: Boolean = false,
    val stereoWidth: Int = 40,
    val midImageStrength: Int = 0,
    val differentialSurroundEnabled: Boolean = false,
    val differentialDelayMs: Int = 8,
    val vheEnabled: Boolean = false,
    val vheQuality: VheQuality = VheQuality.LEVEL_2,
    val stereoImagerEnabled: Boolean = false,
    val imagerLowWidth: Int = 50,
    val imagerMidWidth: Int = 50,
    val imagerHighWidth: Int = 50,
    val reverbEnabled: Boolean = false,
    val reverbSpace: ReverbSpace = ReverbSpace.SMALL_ROOM,
    val reverbRoomSize: Int = 45,
    val reverbSoundField: Int = 50,
    val reverbDamping: Int = 40,
    val reverbWetSignal: Int = 28,
    val reverbDrySignal: Int = 82,
    val modulationEffect: ModulationEffect = ModulationEffect.OFF,
    val modulationDepth: Int = 50,
    val modulationRate: Int = 40,

    // Gain, Dynamics, Protection & Master Gate
    val agcEnabled: Boolean = false,
    val agcStrength: AgcStrength = AgcStrength.MODERATE,
    val agcMaxGainX: Int = 4,
    val agcMaxOutputDb: Float = -1.5f,
    val targetLufs: Float = -14.0f,
    val mbcEnabled: Boolean = false,
    val mbcBands: List<MbcBandConfig> = defaultMbcBands(),
    val fetCompressor: FetCompressorConfig = FetCompressorConfig(),
    val cureTechEnabled: Boolean = false,
    val cureTechLevel: CureTechLevel = CureTechLevel.SLIGHT,
    val speakerOptimizationEnabled: Boolean = false,
    val outputGainDb: Float = 0f,
    val channelPan: Float = 0f, // -1.0 Left .. 0.0 Center .. +1.0 Right
    val limiterEnabled: Boolean = true,
    val limiterThresholdDb: Float = -1.0f,

    /** Lowers the level by the highest point of the combined curve, so boosts cannot clip. */
    val autoHeadroomProtection: Boolean = true,

    // Master Preset & EQ Intensity (Slight / Moderate / Extreme)
    val presetIntensity: EffectIntensity = EffectIntensity.MODERATE,

    // Per-Module Intensity Modes (Slight / Moderate / Extreme)
    val ddcIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val convolverIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val vseIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val bassIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val clarityIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val dynamicSystemIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val tube6n1jIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val surroundIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val differentialIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val imagerIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val reverbIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val modulationIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val mbcIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val fetIntensity: EffectIntensity = EffectIntensity.MODERATE,
    val speakerOptIntensity: EffectIntensity = EffectIntensity.MODERATE,

    /** Extra output level: Slight 0 dB, Moderate +1 dB, Extreme +2.8 dB. */
    val masterGateIntensity: EffectIntensity = EffectIntensity.SLIGHT
) {
    val masterGateDb: Float
        get() = when (masterGateIntensity) {
            EffectIntensity.SLIGHT -> 0f
            EffectIntensity.MODERATE -> 1.0f
            EffectIntensity.EXTREME -> 2.8f
        }

    /** Whether anything besides the equalizer and the headphone correction changes the sound. */
    val hasEffects: Boolean
        get() = convolverEnabled || vseEnabled || bassEnabled || clarityEnabled || dynamicSystemEnabled || tube6n1jEnabled ||
            analogXEnabled || classicEnhancers.anyEnabled || virtualizerEnabled || differentialSurroundEnabled || vheEnabled ||
            stereoImagerEnabled || reverbEnabled || modulationEffect != ModulationEffect.OFF || agcEnabled || mbcEnabled ||
            fetCompressor.enabled || cureTechEnabled || speakerOptimizationEnabled || outputGainDb != 0f || masterGateDb != 0f

    /** Everything that is switched off gets its default settings, so that configurations that sound the same are equal. */
    fun normalized(): DspConfig {
        val d = DspConfig()
        val e = classicEnhancers
        val n = ClassicEnhancersConfig()
        return copy(
            dynamicEqBands = if (eqMode.isDynamic) dynamicEqBands else d.dynamicEqBands,
            bandGains = if (eqMode.isParametric) d.bandGains else bandGains,
            parametricFilters = if (eqMode.isParametric) parametricFilters else d.parametricFilters,
            parametricPreampDb = if (eqMode.isParametric) parametricPreampDb else d.parametricPreampDb,
            selectedDdcId = if (ddcEnabled) selectedDdcId else d.selectedDdcId,
            ddcIntensity = if (ddcEnabled) ddcIntensity else d.ddcIntensity,
            selectedConvolverId = if (convolverEnabled) selectedConvolverId else d.selectedConvolverId,
            convolverCrossChannelPct = if (convolverEnabled) convolverCrossChannelPct else d.convolverCrossChannelPct,
            convolverIntensity = if (convolverEnabled) convolverIntensity else d.convolverIntensity,
            vseStrength = if (vseEnabled) vseStrength else d.vseStrength,
            vseIntensity = if (vseEnabled) vseIntensity else d.vseIntensity,
            bassMode = if (bassEnabled) bassMode else d.bassMode,
            bassFrequencyHz = if (bassEnabled) bassFrequencyHz else d.bassFrequencyHz,
            bassStrength = if (bassEnabled) bassStrength else d.bassStrength,
            bassIntensity = if (bassEnabled) bassIntensity else d.bassIntensity,
            clarityMode = if (clarityEnabled) clarityMode else d.clarityMode,
            clarityBoost = if (clarityEnabled) clarityBoost else d.clarityBoost,
            clarityIntensity = if (clarityEnabled) clarityIntensity else d.clarityIntensity,
            dynamicSystemDevice = if (dynamicSystemEnabled) dynamicSystemDevice else d.dynamicSystemDevice,
            dynamicBassPct = if (dynamicSystemEnabled) dynamicBassPct else d.dynamicBassPct,
            dynamicSystemIntensity = if (dynamicSystemEnabled) dynamicSystemIntensity else d.dynamicSystemIntensity,
            tube6n1jIntensity = if (tube6n1jEnabled) tube6n1jIntensity else d.tube6n1jIntensity,
            analogXLevel = if (analogXEnabled) analogXLevel else d.analogXLevel,
            classicEnhancers = e.copy(
                xBassLevel = if (e.xBassEnabled) e.xBassLevel else n.xBassLevel,
                xBassIntensity = if (e.xBassEnabled) e.xBassIntensity else n.xBassIntensity,
                xWideLevel = if (e.xWideEnabled) e.xWideLevel else n.xWideLevel,
                xWideIntensity = if (e.xWideEnabled) e.xWideIntensity else n.xWideIntensity,
                bbeLevel = if (e.bbeEnabled) e.bbeLevel else n.bbeLevel,
                bbeIntensity = if (e.bbeEnabled) e.bbeIntensity else n.bbeIntensity,
                bbeVivaLevel = if (e.bbeVivaEnabled) e.bbeVivaLevel else n.bbeVivaLevel,
                bbeVivaIntensity = if (e.bbeVivaEnabled) e.bbeVivaIntensity else n.bbeVivaIntensity,
                crystalizerLevel = if (e.crystalizerEnabled) e.crystalizerLevel else n.crystalizerLevel,
                crystalizerIntensity = if (e.crystalizerEnabled) e.crystalizerIntensity else n.crystalizerIntensity,
                am3dLevel = if (e.am3dEnabled) e.am3dLevel else n.am3dLevel,
                am3dIntensity = if (e.am3dEnabled) e.am3dIntensity else n.am3dIntensity,
                bongioviLevel = if (e.bongioviDpsEnabled) e.bongioviLevel else n.bongioviLevel,
                bongioviIntensity = if (e.bongioviDpsEnabled) e.bongioviIntensity else n.bongioviIntensity
            ),
            stereoWidth = if (virtualizerEnabled) stereoWidth else d.stereoWidth,
            midImageStrength = if (virtualizerEnabled) midImageStrength else d.midImageStrength,
            surroundIntensity = if (virtualizerEnabled || vheEnabled) surroundIntensity else d.surroundIntensity,
            differentialDelayMs = if (differentialSurroundEnabled) differentialDelayMs else d.differentialDelayMs,
            differentialIntensity = if (differentialSurroundEnabled) differentialIntensity else d.differentialIntensity,
            vheQuality = if (vheEnabled) vheQuality else d.vheQuality,
            imagerLowWidth = if (stereoImagerEnabled) imagerLowWidth else d.imagerLowWidth,
            imagerMidWidth = if (stereoImagerEnabled) imagerMidWidth else d.imagerMidWidth,
            imagerHighWidth = if (stereoImagerEnabled) imagerHighWidth else d.imagerHighWidth,
            imagerIntensity = if (stereoImagerEnabled) imagerIntensity else d.imagerIntensity,
            reverbSpace = if (reverbEnabled) reverbSpace else d.reverbSpace,
            reverbRoomSize = if (reverbEnabled) reverbRoomSize else d.reverbRoomSize,
            reverbSoundField = if (reverbEnabled) reverbSoundField else d.reverbSoundField,
            reverbDamping = if (reverbEnabled) reverbDamping else d.reverbDamping,
            reverbWetSignal = if (reverbEnabled) reverbWetSignal else d.reverbWetSignal,
            reverbDrySignal = if (reverbEnabled) reverbDrySignal else d.reverbDrySignal,
            reverbIntensity = if (reverbEnabled) reverbIntensity else d.reverbIntensity,
            modulationDepth = if (modulationEffect != ModulationEffect.OFF) modulationDepth else d.modulationDepth,
            modulationRate = if (modulationEffect != ModulationEffect.OFF) modulationRate else d.modulationRate,
            modulationIntensity = if (modulationEffect != ModulationEffect.OFF) modulationIntensity else d.modulationIntensity,
            agcStrength = if (agcEnabled) agcStrength else d.agcStrength,
            agcMaxGainX = if (agcEnabled) agcMaxGainX else d.agcMaxGainX,
            agcMaxOutputDb = if (agcEnabled) agcMaxOutputDb else d.agcMaxOutputDb,
            targetLufs = if (agcEnabled) targetLufs else d.targetLufs,
            mbcBands = if (mbcEnabled) mbcBands else d.mbcBands,
            mbcIntensity = if (mbcEnabled) mbcIntensity else d.mbcIntensity,
            fetCompressor = if (fetCompressor.enabled) fetCompressor else d.fetCompressor,
            fetIntensity = if (fetCompressor.enabled) fetIntensity else d.fetIntensity,
            cureTechLevel = if (cureTechEnabled) cureTechLevel else d.cureTechLevel,
            speakerOptIntensity = if (speakerOptimizationEnabled) speakerOptIntensity else d.speakerOptIntensity,
            limiterThresholdDb = if (limiterEnabled) limiterThresholdDb else d.limiterThresholdDb
        )
    }

    /** Takes over what belongs to the output instead of the sound: correction, protection and balance. */
    fun withDeviceSettingsOf(other: DspConfig): DspConfig = copy(
        ddcEnabled = other.ddcEnabled,
        selectedDdcId = other.selectedDdcId,
        ddcIntensity = other.ddcIntensity,
        speakerOptimizationEnabled = other.speakerOptimizationEnabled,
        speakerOptIntensity = other.speakerOptIntensity,
        channelPan = other.channelPan,
        limiterEnabled = other.limiterEnabled,
        limiterThresholdDb = other.limiterThresholdDb,
        autoHeadroomProtection = other.autoHeadroomProtection
    )
}

/** Settings that belong to the phone, not to one output. */
data class AppSettings(
    val masterEnabled: Boolean = true,
    /** One effect for everything the phone plays. Off = one effect per app that announces its audio session. */
    val globalMixMode: Boolean = true,
    val autoSwitchRoute: Boolean = true,
    val appRulesEnabled: Boolean = true,
    val halPrecision: HalPrecision = HalPrecision.BALANCED,
    val synthQuality: HiResAudioQuality = HiResAudioQuality.STUDIO_48K_32F,
    val backgroundEnabled: Boolean = false,
    val startOnBoot: Boolean = false,
    /** The profile in use while [autoSwitchRoute] is off. */
    val manualRoute: OutputRoute? = null
)

fun defaultMbcBands(): List<MbcBandConfig> = listOf(
    MbcBandConfig("Sub", 90f, thresholdDb = -18f, ratio = 2.5f, preGainDb = 0f, postGainDb = 1.0f),
    MbcBandConfig("Low", 280f, thresholdDb = -16f, ratio = 2.2f, preGainDb = 0f, postGainDb = 0.5f),
    MbcBandConfig("Mid", 1200f, thresholdDb = -15f, ratio = 2.0f, preGainDb = 0f, postGainDb = 0.0f),
    MbcBandConfig("Hi-Mid", 4500f, thresholdDb = -16f, ratio = 2.2f, preGainDb = 0f, postGainDb = 0.5f),
    MbcBandConfig("Air", 20000f, thresholdDb = -18f, ratio = 2.0f, preGainDb = 0f, postGainDb = 0.5f)
)

object EqBands {
    val frequenciesHz = EqMode.FIR_10.frequenciesHz
    val labels = EqMode.FIR_10.labels
    const val MIN_DB = -12f
    const val MAX_DB = 12f

    /**
     * Smooth logarithmic resampling so switching between 10/15/20/25/31 bands
     * preserves the user's exact tonal curve without losing any adjustments.
     */
    fun resampleCurve(
        sourceFreqs: List<Int>,
        sourceGains: List<Float>,
        targetFreqs: List<Int>
    ): List<Float> {
        if (sourceFreqs.isEmpty() || sourceGains.isEmpty()) return List(targetFreqs.size) { 0f }
        return targetFreqs.map { hz -> interpolateAtFrequency(hz.toDouble(), sourceFreqs, sourceGains) }
    }

    /** Straight lines on a logarithmic frequency axis; flat below the first and above the last band. */
    fun interpolateAtFrequency(
        freqHz: Double,
        freqs: List<Int>,
        gains: List<Float>
    ): Float {
        if (freqs.isEmpty() || gains.isEmpty()) return 0f
        if (freqHz <= freqs.first()) return gains.first()
        if (freqHz >= freqs.last()) return gains.getOrElse(freqs.lastIndex) { gains.last() }
        for (i in 0 until freqs.lastIndex) {
            val f1 = freqs[i].toDouble()
            val f2 = freqs[i + 1].toDouble()
            if (freqHz in f1..f2) {
                val t = ((ln(freqHz) - ln(f1)) / (ln(f2) - ln(f1))).toFloat()
                val g1 = gains.getOrElse(i) { 0f }
                val g2 = gains.getOrElse(i + 1) { 0f }
                return g1 + (g2 - g1) * t
            }
        }
        return 0f
    }
}
