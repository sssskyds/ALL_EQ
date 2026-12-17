package com.example.model

import java.util.Locale
import kotlin.math.ln

enum class OutputRoute(val label: String, val shortLabel: String) {
    HEADSET("Wired Headset", "Headset"),
    BLUETOOTH("Bluetooth Audio", "Bluetooth"),
    SPEAKER("Device Speaker", "Speaker"),
    USB_DAC("USB Audio DAC", "USB DAC")
}

enum class EffectIntensity(
    val label: String,
    val shortLabel: String,
    val gainMultiplier: Float,
    val wetMultiplier: Float,
    val description: String
) {
    SLIGHT("Slight", "Slight", 0.55f, 0.55f, "Subtle audiophile polish with wide dynamic headroom"),
    MODERATE("Moderate", "Moderate", 1.10f, 1.05f, "Clearly audible, rich studio-grade punch & clarity"),
    EXTREME("Extreme", "Extreme", 1.65f, 1.60f, "Maximum high-impact bass, width, warmth & loudness")
}

enum class EqMode(
    val label: String,
    val shortLabel: String,
    val bandCount: Int,
    val frequenciesHz: List<Int>,
    val isDynamic: Boolean = false
) {
    FIR_10(
        label = "10-Band FIR",
        shortLabel = "10B FIR",
        bandCount = 10,
        frequenciesHz = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    ),
    IIR_15(
        label = "15-Band IIR",
        shortLabel = "15B IIR",
        bandCount = 15,
        frequenciesHz = listOf(25, 40, 63, 100, 160, 250, 400, 630, 1000, 1600, 2500, 4000, 6300, 10000, 16000)
    ),
    GRAPHIC_20(
        label = "20-Band Plus",
        shortLabel = "20B Plus",
        bandCount = 20,
        frequenciesHz = listOf(
            31, 44, 62, 88, 125, 177, 250, 354, 500, 707,
            1000, 1414, 2000, 2828, 4000, 5657, 8000, 11314, 14000, 16000
        )
    ),
    IIR_25(
        label = "25-Band Pro",
        shortLabel = "25B Pro",
        bandCount = 25,
        frequenciesHz = listOf(
            20, 31, 40, 50, 63, 80, 100, 125, 160, 200, 250, 315, 400,
            500, 630, 800, 1000, 1600, 2500, 3150, 4000, 6300, 8000, 12500, 16000
        )
    ),
    ISO_31(
        label = "31-Band ISO",
        shortLabel = "31B ISO",
        bandCount = 31,
        frequenciesHz = listOf(
            20, 25, 31, 40, 50, 63, 80, 100, 125, 160, 200, 250, 315, 400, 500, 630,
            800, 1000, 1250, 1600, 2000, 2500, 3150, 4000, 5000, 6300, 8000, 10000, 12500, 16000, 20000
        )
    ),
    DYNAMIC_10(
        label = "10-Band Dynamic EQ",
        shortLabel = "DynEQ",
        bandCount = 10,
        frequenciesHz = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000),
        isDynamic = true
    );

    val labels: List<String>
        get() = frequenciesHz.map { hz ->
            when {
                hz >= 10000 -> "${hz / 1000}k"
                hz >= 1000 && hz % 1000 == 0 -> "${hz / 1000}k"
                hz >= 1000 -> String.format(Locale.US, "%.1fk", hz / 1000f)
                else -> "$hz"
            }
        }
}

data class DynamicEqBandParams(
    val thresholdDb: Float = -18f,
    val attackMs: Float = 15f,
    val releaseMs: Float = 120f
)

enum class BassMode(val label: String, val description: String) {
    NATURAL("Natural Bass", "Balanced warm low-end extension"),
    PURE_BASS_PLUS("Pure Bass+", "Tight punchy kick & mid-bass slam"),
    SUBWOOFER("Subwoofer", "Deep sub-60Hz rumble & chest punch")
}

enum class ClarityMode(val label: String, val description: String) {
    NATURAL("Natural", "Clean airy vocal and upper-mid sheen"),
    OZONE_PLUS("OZone+", "Harmonic exciter sparkle & crisp transients"),
    XHIFI("XHiFi", "Restores ultra-high studio definition")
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

enum class AgcStrength(val label: String, val factor: Float) {
    SLIGHT("Slight", 0.35f),
    MODERATE("Moderate", 0.65f),
    EXTREME("Extreme", 1.0f)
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

enum class HaloPatternMode(val label: String, val description: String) {
    MONSTER_PULSE("Monster Pulse", "Bass-reactive breathing halo ring"),
    SPECTRUM_COMET("Spectrum Comet", "Orbiting RGB comet trails driven by beat"),
    CYBER_WAVE("Cyber Wave", "Smooth frequency wave wrapping all LED zones"),
    DUAL_SPLIT("Bass / Treble Split", "Amber low-end vs Cyan highs split halo"),
    FLUID_RAINBOW("Fluid Rainbow", "High-energy motorsport spectrum cycle"),
    BEAT_STROBE("Beat Strobe", "Sharp transient flashes on kick & snare hits")
}

enum class HaloPalette(val label: String, val colorsArgb: List<Long>) {
    IQOO_MOTORSPORT("iQOO Motorsport", listOf(0xFF2979FF, 0xFFFF1744, 0xFFFFFFFF, 0xFF00E5FF)),
    VIPER_EMERALD("ViPER Emerald", listOf(0xFF00E676, 0xFF69F0AE, 0xFF00BFA5, 0xFFFFB300)),
    CYBER_CYAN("Cyber Neon", listOf(0xFF00E5FF, 0xFF7C4DFF, 0xFFFF2E93, 0xFF00E676)),
    VACUUM_AMBER("Tube Amber", listOf(0xFFFFB300, 0xFFFF6D00, 0xFFFF3D00, 0xFFFFEA00)),
    AURORA_RGB("Aurora RGB", listOf(0xFF00E676, 0xFF2979FF, 0xFFD500F9, 0xFFFF2E93))
}

enum class HiResAudioQuality(
    val label: String,
    val shortLabel: String,
    val sampleRateHz: Int,
    val bitrateLabel: String
) {
    STUDIO_48K_32F("48 kHz • 32-bit Float", "48k / 32F", 48_000, "3.07 Mbps"),
    HIRES_96K_32F("96 kHz • 32-bit Float Hi-Res", "96k / 32F", 96_000, "6.14 Mbps"),
    ULTRA_192K_32F("192 kHz • 32-bit Float Master", "192k / 32F", 192_000, "12.29 Mbps")
}

data class HaloRgbConfig(
    val enabled: Boolean = true,
    val notificationBeatMode: Boolean = true,
    val beatTriggerThresholdPct: Int = 58,
    val beatCooldownMs: Int = 1100,
    val hardwareDynamicLightSync: Boolean = false,
    val patternMode: HaloPatternMode = HaloPatternMode.MONSTER_PULSE,
    val palette: HaloPalette = HaloPalette.IQOO_MOTORSPORT,
    val sensitivity: Int = 72,
    val brightness: Int = 88,
    val decaySpeed: Int = 65,
    val useSystemVisualizer: Boolean = false
)

data class HaloRgbTelemetry(
    val isIqooOrVivoDevice: Boolean = false,
    val deviceModel: String = "",
    val vivoLightServiceDetected: Boolean = false,
    val hardwareSyncActive: Boolean = false,
    val notificationChannelReady: Boolean = false,
    val beatPulseCount: Int = 0,
    val lastPulseTimestampMs: Long = 0L,
    val hardwareStatusText: String = "iQOO App Notification Beat Trigger ready",
    val activeRgbHex: Long = 0xFF00E676,
    val bassEnergy: Float = 0f,
    val midEnergy: Float = 0f,
    val trebleEnergy: Float = 0f,
    val beatIntensity: Float = 0f,
    val systemVisualizerAttached: Boolean = false
)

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
)

data class DdcProfile(
    val id: String,
    val modelName: String,
    val brand: String,
    val description: String,
    val correction10BandDb: List<Float>,
    val isCustom: Boolean = false
)

data class ConvolverPreset(
    val id: String,
    val name: String,
    val subtitle: String,
    val channels: Int = 2,
    val isCustom: Boolean = false,
    val filePath: String? = null,
    val eqSignature10Band: List<Float> = List(10) { 0f }
)

data class PerAppProfileRule(
    val id: String,
    val appLabel: String,
    val packageName: String,
    val presetId: String
)

data class SoundPreset(
    val id: String,
    val name: String,
    val subtitle: String,
    val category: PresetCategory,
    val bandGains: List<Float>, // Canonical anchor curve matching eqMode (default 10-band FIR)
    val bassEnabled: Boolean = false,
    val bassMode: BassMode = BassMode.NATURAL,
    val bassStrength: Int = 35,
    val virtualizerEnabled: Boolean = false,
    val stereoWidth: Int = 30,
    val clarityBoost: Int = 20,
    val loudnessEnabled: Boolean = false,
    val outputGainDb: Float = 0f,
    val reverbEnabled: Boolean = false,
    val reverbSpace: ReverbSpace = ReverbSpace.NONE,
    val isCustom: Boolean = false,
    val eqMode: EqMode = EqMode.FIR_10
)

data class DspConfig(
    val masterEnabled: Boolean = true,
    val eqMode: EqMode = EqMode.FIR_10,
    val activePresetId: String = "viper_bass",
    val bandGains: List<Float> = PresetCatalog.defaultBands10,
    val dynamicEqBands: List<DynamicEqBandParams> = List(10) { DynamicEqBandParams() },

    // DDC & Convolver
    val ddcEnabled: Boolean = false,
    val selectedDdcId: String = "ddc_iqoo_tws",
    val convolverEnabled: Boolean = false,
    val selectedConvolverId: String = "irs_studer_tape",
    val convolverCrossChannelPct: Int = 25,

    // Tone, Bass, Clarity & Analog
    val vseEnabled: Boolean = false,
    val vseStrength: Int = 45,
    val bassEnabled: Boolean = true,
    val bassMode: BassMode = BassMode.PURE_BASS_PLUS,
    val bassFrequencyHz: Int = 60,
    val bassStrength: Int = 55,
    val clarityEnabled: Boolean = true,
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
    val virtualizerEnabled: Boolean = true,
    val stereoWidth: Int = 40,
    val midImageStrength: Int = 35,
    val differentialSurroundEnabled: Boolean = false,
    val differentialDelayMs: Int = 8,
    val vheEnabled: Boolean = false,
    val vheQuality: VheQuality = VheQuality.LEVEL_2,
    val stereoImagerEnabled: Boolean = false,
    val imagerLowWidth: Int = 15,
    val imagerMidWidth: Int = 45,
    val imagerHighWidth: Int = 65,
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
    val speakerOptimizationEnabled: Boolean = true,
    val loudnessEnabled: Boolean = false,
    val outputGainDb: Float = 1.5f,
    val channelPan: Float = 0f, // -1.0 Left .. 0.0 Center .. +1.0 Right
    val limiterEnabled: Boolean = true,
    val limiterThresholdDb: Float = -1.0f,

    // Hi-Res Processing & Non-Root Routing
    val audioQuality: HiResAudioQuality = HiResAudioQuality.HIRES_96K_32F,
    val autoHeadroomProtection: Boolean = true,
    val globalMixMode: Boolean = true,
    val autoSwitchRoute: Boolean = true,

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
    val masterGateIntensity: EffectIntensity = EffectIntensity.MODERATE
)

fun defaultMbcBands(): List<MbcBandConfig> = listOf(
    MbcBandConfig("Sub", 90f, thresholdDb = -18f, ratio = 2.5f, preGainDb = 0f, postGainDb = 1.0f),
    MbcBandConfig("Low", 280f, thresholdDb = -16f, ratio = 2.2f, preGainDb = 0f, postGainDb = 0.5f),
    MbcBandConfig("Mid", 1200f, thresholdDb = -15f, ratio = 2.0f, preGainDb = 0f, postGainDb = 0.0f),
    MbcBandConfig("Hi-Mid", 4500f, thresholdDb = -16f, ratio = 2.2f, preGainDb = 0f, postGainDb = 0.5f),
    MbcBandConfig("Air", 16000f, thresholdDb = -18f, ratio = 2.0f, preGainDb = 0f, postGainDb = 0.5f)
)

data class EngineDiagnostics(
    val isAttached: Boolean = false,
    val attachedSessionId: Int = 0,
    val sessionLabel: String = "Global Output Mix",
    val activeEngineType: String = "Initializing...",
    val activeRoute: OutputRoute = OutputRoute.HEADSET,
    val detectedDeviceName: String = "System Output",
    val dynamicsProcessingAvailable: Boolean = false,
    val mbcAvailable: Boolean = false,
    val bassBoostAvailable: Boolean = false,
    val virtualizerAvailable: Boolean = false,
    val loudnessAvailable: Boolean = false,
    val reverbAvailable: Boolean = false,
    val foregroundServiceRunning: Boolean = false,
    val activeExternalApp: String? = null,
    val hasControl: Boolean = true,
    val statusMessage: String = "Non-root AudioFX ready"
)

object EqBands {
    val frequenciesHz = EqMode.FIR_10.frequenciesHz
    val labels = EqMode.FIR_10.labels
    const val MIN_DB = -12f
    const val MAX_DB = 12f
    const val DSP_MIN_DB = -15f
    const val DSP_MAX_DB = 15f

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
        return targetFreqs.map { hz ->
            interpolateAtFrequency(hz.toDouble(), sourceFreqs, sourceGains)
        }
    }

    fun interpolateAtFrequency(
        freqHz: Double,
        freqs: List<Int>,
        gains: List<Float>
    ): Float {
        if (freqs.isEmpty() || gains.isEmpty()) return 0f
        if (freqHz <= freqs.first()) return gains.first()
        if (freqHz >= freqs.last()) return gains.last()
        val logF = ln(freqHz)
        for (i in 0 until freqs.lastIndex) {
            val f1 = freqs[i].toDouble()
            val f2 = freqs[i + 1].toDouble()
            if (freqHz in f1..f2) {
                val denom = (ln(f2) - ln(f1)).takeIf { it > 0.0 } ?: 1.0
                val t = ((logF - ln(f1)) / denom).toFloat()
                val g1 = gains.getOrElse(i) { 0f }
                val g2 = gains.getOrElse(i + 1) { 0f }
                return (g1 + (g2 - g1) * t).coerceIn(MIN_DB, MAX_DB)
            }
        }
        return 0f
    }
}
