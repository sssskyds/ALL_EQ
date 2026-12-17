package com.example

import com.example.audio.PcmDspProcessor
import com.example.data.FileImportHelper
import com.example.model.AgcStrength
import com.example.model.AnalogXLevel
import com.example.model.BassMode
import com.example.model.ClarityMode
import com.example.model.ClassicEnhancersConfig
import com.example.model.CureTechLevel
import com.example.model.DspConfig
import com.example.model.DynamicEqBandParams
import com.example.model.DynamicSystemDevice
import com.example.model.EffectIntensity
import com.example.model.EqMode
import com.example.model.FetCompressorConfig
import com.example.model.ModulationEffect
import com.example.model.ReverbSpace
import com.example.model.defaultMbcBands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

class PcmDspProcessorTest {

    // -------------------------------------------------------------------------
    // Signal Generators & Measurement Helpers
    // -------------------------------------------------------------------------

    private fun baseDryConfig(): DspConfig = DspConfig(
        masterEnabled = true,
        eqMode = EqMode.FIR_10,
        bandGains = List(10) { 0f },
        presetIntensity = EffectIntensity.MODERATE,
        ddcEnabled = false,
        convolverEnabled = false,
        vseEnabled = false,
        bassEnabled = false,
        clarityEnabled = false,
        dynamicSystemEnabled = false,
        tube6n1jEnabled = false,
        analogXEnabled = false,
        classicEnhancers = ClassicEnhancersConfig(),
        virtualizerEnabled = false,
        differentialSurroundEnabled = false,
        vheEnabled = false,
        stereoImagerEnabled = false,
        reverbEnabled = false,
        reverbSpace = ReverbSpace.NONE,
        modulationEffect = ModulationEffect.OFF,
        agcEnabled = false,
        mbcEnabled = false,
        fetCompressor = FetCompressorConfig(enabled = false),
        cureTechEnabled = false,
        speakerOptimizationEnabled = false,
        loudnessEnabled = false,
        outputGainDb = 0f,
        channelPan = 0f,
        limiterEnabled = false,
        autoHeadroomProtection = false,
        masterGateIntensity = EffectIntensity.SLIGHT // 0.0 dB unity gate baseline
    )

    private fun generateStereoSine(
        freqHz: Double,
        sampleRate: Int,
        frames: Int,
        ampL: Float = 0.25f,
        ampR: Float = ampL
    ): FloatArray {
        val pcm = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val s = sin(2.0 * PI * freqHz * i / sampleRate).toFloat()
            pcm[i * 2] = s * ampL
            pcm[i * 2 + 1] = s * ampR
        }
        return pcm
    }

    private fun generateDecorrelatedStereo(
        sampleRate: Int,
        frames: Int,
        amp: Float = 0.25f
    ): FloatArray {
        val pcm = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toDouble() / sampleRate
            val mid = sin(2.0 * PI * 1000.0 * t) * 0.65
            val side = sin(2.0 * PI * 1450.0 * t) * 0.35
            pcm[i * 2] = ((mid + side) * amp).toFloat()
            pcm[i * 2 + 1] = ((mid - side) * amp).toFloat()
        }
        return pcm
    }

    private fun generateBurstFollowedBySilence(
        freqHz: Double,
        sampleRate: Int,
        burstFrames: Int,
        totalFrames: Int,
        amp: Float = 0.40f
    ): FloatArray {
        val pcm = FloatArray(totalFrames * 2)
        for (i in 0 until burstFrames.coerceAtMost(totalFrames)) {
            val s = (sin(2.0 * PI * freqHz * i / sampleRate) * amp).toFloat()
            pcm[i * 2] = s
            pcm[i * 2 + 1] = s
        }
        return pcm
    }

    private fun rmsChannel(
        pcm: FloatArray,
        channel: Int,
        startFrame: Int = 512,
        endFrame: Int = pcm.size / 2
    ): Float {
        var sum = 0.0
        var count = 0
        for (i in startFrame until endFrame.coerceAtMost(pcm.size / 2)) {
            val v = pcm[i * 2 + channel].toDouble()
            sum += v * v
            count++
        }
        return sqrt(sum / count.coerceAtLeast(1)).toFloat()
    }

    private fun rmsMidSide(
        pcm: FloatArray,
        startFrame: Int = 512,
        endFrame: Int = pcm.size / 2
    ): Pair<Float, Float> {
        var midSq = 0.0
        var sideSq = 0.0
        var count = 0
        for (i in startFrame until endFrame.coerceAtMost(pcm.size / 2)) {
            val l = pcm[i * 2].toDouble()
            val r = pcm[i * 2 + 1].toDouble()
            val m = (l + r) * 0.5
            val s = (l - r) * 0.5
            midSq += m * m
            sideSq += s * s
            count++
        }
        val n = count.coerceAtLeast(1)
        return sqrt(midSq / n).toFloat() to sqrt(sideSq / n).toFloat()
    }

    /**
     * Exact single-bin Goertzel / DFT magnitude at `targetHz` on channel 0.
     */
    private fun dftMagnitudeAtHz(
        pcm: FloatArray,
        targetHz: Double,
        sampleRate: Int,
        startFrame: Int = 1024,
        length: Int = 2400
    ): Float {
        val end = (startFrame + length).coerceAtMost(pcm.size / 2)
        val n = (end - startFrame).coerceAtLeast(1)
        val w = 2.0 * PI * targetHz / sampleRate
        var re = 0.0
        var im = 0.0
        for (k in 0 until n) {
            val x = pcm[(startFrame + k) * 2].toDouble()
            val ang = w * k
            re += x * cos(ang)
            im -= x * sin(ang)
        }
        return (hypot(re, im) / n).toFloat()
    }

    private fun measureThdRatio(
        pcm: FloatArray,
        fundamentalHz: Double,
        sampleRate: Int
    ): Float {
        val f1 = dftMagnitudeAtHz(pcm, fundamentalHz, sampleRate).coerceAtLeast(1e-6f)
        val f2 = dftMagnitudeAtHz(pcm, fundamentalHz * 2.0, sampleRate)
        val f3 = dftMagnitudeAtHz(pcm, fundamentalHz * 3.0, sampleRate)
        val f4 = dftMagnitudeAtHz(pcm, fundamentalHz * 4.0, sampleRate)
        return sqrt((f2 * f2 + f3 * f3 + f4 * f4).toDouble()).toFloat() / f1
    }

    private fun assertCleanOutput(pcm: FloatArray, label: String) {
        var peak = 0f
        for (sample in pcm) {
            assertTrue("$label produced non-finite sample ($sample)", sample.isFinite())
            val a = abs(sample)
            if (a > peak) peak = a
        }
        assertTrue("$label exceeded safe output ceiling (peak=$peak)", peak <= 1.0f)
    }

    private fun assertStrictlyIncreasing(
        label: String,
        slight: Float,
        moderate: Float,
        extreme: Float,
        minStepRatio: Float = 1.08f
    ) {
        assertTrue(
            "$label: expected MODERATE ($moderate) > SLIGHT ($slight) * $minStepRatio",
            moderate > slight * minStepRatio
        )
        assertTrue(
            "$label: expected EXTREME ($extreme) > MODERATE ($moderate) * $minStepRatio",
            extreme > moderate * minStepRatio
        )
    }

    // -------------------------------------------------------------------------
    // 1. Core EQ, Preset Intensity & 31-Band / Per-Band Dynamic EQ Tests
    // -------------------------------------------------------------------------

    @Test
    fun eqBoostAndCutReflectImmediatelyAtRuntime() {
        val dsp = PcmDspProcessor()
        val sr = 96_000
        val frames = 4096
        val flatCfg = baseDryConfig()

        val flatBuf = generateStereoSine(62.0, sr, frames)
        dsp.processStereoFloat(flatBuf, frames, sr, flatCfg)
        val flatRms = rmsChannel(flatBuf, 0)

        // Immediate +10 dB boost without toggling masterEnabled
        val boostBuf = generateStereoSine(62.0, sr, frames)
        dsp.processStereoFloat(
            boostBuf, frames, sr,
            flatCfg.copy(bandGains = listOf(0f, 10f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f))
        )
        val boostRms = rmsChannel(boostBuf, 0)

        // Immediate -10 dB cut without toggling masterEnabled
        val cutBuf = generateStereoSine(62.0, sr, frames)
        dsp.processStereoFloat(
            cutBuf, frames, sr,
            flatCfg.copy(bandGains = listOf(0f, -10f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f))
        )
        val cutRms = rmsChannel(cutBuf, 0)

        assertCleanOutput(boostBuf, "EQ +10dB")
        assertCleanOutput(cutBuf, "EQ -10dB")
        assertTrue("Expected +10 dB boost ($boostRms) > flat ($flatRms)", boostRms > flatRms * 1.8f)
        assertTrue("Expected -10 dB cut ($cutRms) < flat ($flatRms)", cutRms < flatRms * 0.55f)
    }

    @Test
    fun presetIntensityScalesEqCurveAcrossSlightModerateExtreme() {
        val sr = 48_000
        val frames = 4096
        val presetGains = listOf(0f, 0f, 0f, 0f, 0f, 6.0f, 0f, 0f, 0f, 0f) // +6 dB @ 1 kHz

        val results = EffectIntensity.entries.associateWith { intensity ->
            val dsp = PcmDspProcessor()
            val buf = generateStereoSine(1000.0, sr, frames, ampL = 0.12f)
            dsp.processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(bandGains = presetGains, presetIntensity = intensity)
            )
            assertCleanOutput(buf, "Preset EQ $intensity")
            rmsChannel(buf, 0)
        }

        val dryBuf = generateStereoSine(1000.0, sr, frames, ampL = 0.12f)
        PcmDspProcessor().processStereoFloat(dryBuf, frames, sr, baseDryConfig())
        val dryRms = rmsChannel(dryBuf, 0)

        assertTrue("Expected SLIGHT (${results[EffectIntensity.SLIGHT]}) > dry ($dryRms)", results[EffectIntensity.SLIGHT]!! > dryRms * 1.15f)
        assertStrictlyIncreasing(
            "Preset EQ Intensity",
            results[EffectIntensity.SLIGHT]!!,
            results[EffectIntensity.MODERATE]!!,
            results[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.18f
        )
    }

    @Test
    fun thirtyOneBandIsoAndPerBandDynamicEqIsolateBandsCorrectly() {
        val sr = 48_000
        val frames = 4096

        // 31-band ISO 1 kHz (index 17)
        val dsp31 = PcmDspProcessor()
        val gains31 = MutableList(31) { 0f }.apply { this[17] = 8.0f }
        val cfg31 = baseDryConfig().copy(eqMode = EqMode.ISO_31, bandGains = gains31)

        val flat31 = generateStereoSine(1000.0, sr, frames, ampL = 0.15f)
        dsp31.processStereoFloat(flat31, frames, sr, cfg31.copy(bandGains = List(31) { 0f }))
        val flatRms = rmsChannel(flat31, 0)

        val boost31 = generateStereoSine(1000.0, sr, frames, ampL = 0.15f)
        dsp31.processStereoFloat(boost31, frames, sr, cfg31)
        val boostRms = rmsChannel(boost31, 0)
        assertCleanOutput(boost31, "31-Band ISO")
        assertTrue("Expected 31-band 1kHz boost ($boostRms) > flat ($flatRms)", boostRms > flatRms * 1.7f)

        // Per-band Dynamic EQ: loud 1 kHz compresses 1 kHz band relative to quiet 1 kHz
        val dynCfg = baseDryConfig().copy(
            eqMode = EqMode.DYNAMIC_10,
            bandGains = List(10) { if (it == 5 || it == 8) 8.0f else 0f },
            dynamicEqBands = List(10) { DynamicEqBandParams(thresholdDb = -28f, attackMs = 2f, releaseMs = 60f) }
        )
        val quietDsp = PcmDspProcessor()
        val dynQuiet = generateStereoSine(1000.0, sr, frames, ampL = 0.01f)
        quietDsp.processStereoFloat(dynQuiet, frames, sr, dynCfg)
        val quietRatio = rmsChannel(dynQuiet, 0) / (0.01f * 0.7071f)

        val loudDsp = PcmDspProcessor()
        val dynLoud = generateStereoSine(1000.0, sr, frames, ampL = 0.40f)
        loudDsp.processStereoFloat(dynLoud, frames, sr, dynCfg)
        val loudRatio = rmsChannel(dynLoud, 0) / (0.40f * 0.7071f)
        assertTrue("Expected Dynamic EQ loud ratio ($loudRatio) < quiet ratio ($quietRatio)", loudRatio < quietRatio * 0.92f)

        // Per-band isolation: loud 62 Hz sub-bass must NOT collapse quiet 8 kHz treble boost
        val mixed = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val bass = sin(2.0 * PI * 62.0 * i / sr) * 0.45
            val treble = sin(2.0 * PI * 8000.0 * i / sr) * 0.012
            val s = (bass + treble).toFloat()
            mixed[i * 2] = s
            mixed[i * 2 + 1] = s
        }
        val trebleOnly = generateStereoSine(8000.0, sr, frames, ampL = 0.012f)
        PcmDspProcessor().processStereoFloat(mixed, frames, sr, dynCfg)
        PcmDspProcessor().processStereoFloat(trebleOnly, frames, sr, dynCfg)
        val mixed8kMag = dftMagnitudeAtHz(mixed, 8000.0, sr)
        val solo8kMag = dftMagnitudeAtHz(trebleOnly, 8000.0, sr)
        assertTrue(
            "Loud 62 Hz bass should not crush 8 kHz band (mixed=$mixed8kMag vs solo=$solo8kMag)",
            mixed8kMag > solo8kMag * 0.78f
        )
    }

    // -------------------------------------------------------------------------
    // 2. Tone, Bass, Clarity, VSE, DDC, Dynamic System & Speaker Opt Intensities
    // -------------------------------------------------------------------------

    @Test
    fun viperBassClarityAndVseScaleAcrossSlightModerateExtreme() {
        val sr = 48_000
        val frames = 4096

        // ViPER Bass (Subwoofer @ 55 Hz)
        val bassRms = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateStereoSine(55.0, sr, frames, ampL = 0.12f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(
                    bassEnabled = true,
                    bassMode = BassMode.SUBWOOFER,
                    bassFrequencyHz = 55,
                    bassStrength = 65,
                    bassIntensity = intensity
                )
            )
            assertCleanOutput(buf, "ViPER Bass $intensity")
            rmsChannel(buf, 0)
        }
        assertStrictlyIncreasing(
            "ViPER Bass",
            bassRms[EffectIntensity.SLIGHT]!!,
            bassRms[EffectIntensity.MODERATE]!!,
            bassRms[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.20f
        )

        // ViPER Clarity (XHiFi @ 8 kHz)
        val clarityRms = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateStereoSine(8000.0, sr, frames, ampL = 0.12f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(
                    clarityEnabled = true,
                    clarityMode = ClarityMode.XHIFI,
                    clarityBoost = 65,
                    clarityIntensity = intensity
                )
            )
            assertCleanOutput(buf, "ViPER Clarity $intensity")
            rmsChannel(buf, 0)
        }
        assertStrictlyIncreasing(
            "ViPER Clarity",
            clarityRms[EffectIntensity.SLIGHT]!!,
            clarityRms[EffectIntensity.MODERATE]!!,
            clarityRms[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.15f
        )

        // Spectrum Extension (VSE @ 12 kHz)
        val vseRms = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateStereoSine(12000.0, sr, frames, ampL = 0.12f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(
                    vseEnabled = true,
                    vseStrength = 70,
                    vseIntensity = intensity
                )
            )
            assertCleanOutput(buf, "VSE $intensity")
            rmsChannel(buf, 0)
        }
        assertStrictlyIncreasing(
            "Spectrum Extension (VSE)",
            vseRms[EffectIntensity.SLIGHT]!!,
            vseRms[EffectIntensity.MODERATE]!!,
            vseRms[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.12f
        )
    }

    @Test
    fun ddcDynamicSystemAndSpeakerOptimizationScaleAcrossSlightModerateExtreme() {
        val sr = 48_000
        val frames = 4096

        // ViPER-DDC (+4.5 dB @ 1 kHz correction curve)
        val ddcCurve = listOf(0f, 0f, 0f, 0f, 0f, 4.5f, 0f, 0f, 0f, 0f)
        val ddcRms = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateStereoSine(1000.0, sr, frames, ampL = 0.12f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(ddcEnabled = true, ddcIntensity = intensity),
                ddcCurve10 = ddcCurve
            )
            assertCleanOutput(buf, "ViPER-DDC $intensity")
            rmsChannel(buf, 0)
        }
        assertStrictlyIncreasing(
            "ViPER-DDC",
            ddcRms[EffectIntensity.SLIGHT]!!,
            ddcRms[EffectIntensity.MODERATE]!!,
            ddcRms[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.15f
        )

        // Dynamic System (Extreme Headphone v2 @ 80 Hz)
        val dynSysRms = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateStereoSine(80.0, sr, frames, ampL = 0.12f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(
                    dynamicSystemEnabled = true,
                    dynamicSystemDevice = DynamicSystemDevice.EXTREME_HEADPHONE_V2,
                    dynamicBassPct = 70,
                    dynamicSystemIntensity = intensity
                )
            )
            assertCleanOutput(buf, "Dynamic System $intensity")
            rmsChannel(buf, 0)
        }
        assertStrictlyIncreasing(
            "Dynamic System",
            dynSysRms[EffectIntensity.SLIGHT]!!,
            dynSysRms[EffectIntensity.MODERATE]!!,
            dynSysRms[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.12f
        )

        // Speaker Optimization (4 kHz presence on speaker route)
        val spkRms = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateStereoSine(4000.0, sr, frames, ampL = 0.12f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(
                    speakerOptimizationEnabled = true,
                    speakerOptIntensity = intensity
                ),
                isSpeakerRoute = true
            )
            assertCleanOutput(buf, "Speaker Opt $intensity")
            rmsChannel(buf, 0)
        }
        assertStrictlyIncreasing(
            "Speaker Optimization",
            spkRms[EffectIntensity.SLIGHT]!!,
            spkRms[EffectIntensity.MODERATE]!!,
            spkRms[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.10f
        )
    }

    @Test
    fun allSevenClassicEnhancersScaleAcrossSlightModerateExtreme() {
        val sr = 48_000
        val frames = 4096

        val tonalCases: List<Triple<String, Double, (EffectIntensity) -> ClassicEnhancersConfig>> = listOf(
            Triple("X-Bass", 80.0) { i -> ClassicEnhancersConfig(xBassEnabled = true, xBassLevel = 65, xBassIntensity = i) },
            Triple("BBE Exciter", 6000.0) { i -> ClassicEnhancersConfig(bbeEnabled = true, bbeLevel = 65, bbeIntensity = i) },
            Triple("Crystalizer", 8000.0) { i -> ClassicEnhancersConfig(crystalizerEnabled = true, crystalizerLevel = 65, crystalizerIntensity = i) },
            Triple("AM3D", 4000.0) { i -> ClassicEnhancersConfig(am3dEnabled = true, am3dLevel = 65, am3dIntensity = i) },
            Triple("Bongiovi DPS", 8000.0) { i -> ClassicEnhancersConfig(bongioviDpsEnabled = true, bongioviLevel = 65, bongioviIntensity = i) }
        )

        for ((name, hz, builder) in tonalCases) {
            val rmsByIntensity = EffectIntensity.entries.associateWith { intensity ->
                val buf = generateStereoSine(hz, sr, frames, ampL = 0.12f)
                PcmDspProcessor().processStereoFloat(
                    buf, frames, sr,
                    baseDryConfig().copy(classicEnhancers = builder(intensity))
                )
                assertCleanOutput(buf, "$name $intensity")
                rmsChannel(buf, 0)
            }
            assertStrictlyIncreasing(
                name,
                rmsByIntensity[EffectIntensity.SLIGHT]!!,
                rmsByIntensity[EffectIntensity.MODERATE]!!,
                rmsByIntensity[EffectIntensity.EXTREME]!!,
                minStepRatio = 1.10f
            )
        }

        val spatialCases: List<Pair<String, (EffectIntensity) -> ClassicEnhancersConfig>> = listOf(
            "X-Wide" to { i -> ClassicEnhancersConfig(xWideEnabled = true, xWideLevel = 65, xWideIntensity = i) },
            "BBE ViVA" to { i -> ClassicEnhancersConfig(bbeVivaEnabled = true, bbeVivaLevel = 65, bbeVivaIntensity = i) }
        )

        for ((name, builder) in spatialCases) {
            val sideByIntensity = EffectIntensity.entries.associateWith { intensity ->
                val buf = generateDecorrelatedStereo(sr, frames, amp = 0.18f)
                PcmDspProcessor().processStereoFloat(
                    buf, frames, sr,
                    baseDryConfig().copy(classicEnhancers = builder(intensity))
                )
                assertCleanOutput(buf, "$name $intensity")
                rmsMidSide(buf).second
            }
            assertStrictlyIncreasing(
                "$name Side Width",
                sideByIntensity[EffectIntensity.SLIGHT]!!,
                sideByIntensity[EffectIntensity.MODERATE]!!,
                sideByIntensity[EffectIntensity.EXTREME]!!,
                minStepRatio = 1.10f
            )
        }
    }

    // -------------------------------------------------------------------------
    // 3. Analog Saturation (Tube 6N1J & AnalogX) — Harmonic THD Separation
    // -------------------------------------------------------------------------

    @Test
    fun tube6n1jAndAnalogXGenerateIncreasingHarmonicWarmthWithoutClipping() {
        val sr = 48_000
        val frames = 4096

        val dryBuf = generateStereoSine(1000.0, sr, frames, ampL = 0.30f)
        PcmDspProcessor().processStereoFloat(dryBuf, frames, sr, baseDryConfig())
        val dryThd = measureThdRatio(dryBuf, 1000.0, sr)
        assertTrue("Expected clean dry sine THD < 0.005, got $dryThd", dryThd < 0.005f)

        // Tube 6N1J (Slight / Moderate / Extreme)
        val tubeThd = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateStereoSine(1000.0, sr, frames, ampL = 0.30f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(tube6n1jEnabled = true, tube6n1jIntensity = intensity)
            )
            assertCleanOutput(buf, "Tube 6N1J $intensity")
            measureThdRatio(buf, 1000.0, sr)
        }
        assertTrue("Expected Tube SLIGHT THD (${tubeThd[EffectIntensity.SLIGHT]}) > dry ($dryThd)", tubeThd[EffectIntensity.SLIGHT]!! > 0.01f)
        assertStrictlyIncreasing(
            "Tube 6N1J THD",
            tubeThd[EffectIntensity.SLIGHT]!!,
            tubeThd[EffectIntensity.MODERATE]!!,
            tubeThd[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.40f
        )

        // AnalogX Class-A (Slight / Moderate / Extreme)
        val analogThd = AnalogXLevel.entries.associateWith { level ->
            val buf = generateStereoSine(1000.0, sr, frames, ampL = 0.30f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(analogXEnabled = true, analogXLevel = level)
            )
            assertCleanOutput(buf, "AnalogX $level")
            measureThdRatio(buf, 1000.0, sr)
        }
        assertTrue("Expected AnalogX SLIGHT THD (${analogThd[AnalogXLevel.SLIGHT]}) > dry ($dryThd)", analogThd[AnalogXLevel.SLIGHT]!! > 0.01f)
        assertStrictlyIncreasing(
            "AnalogX Class-A THD",
            analogThd[AnalogXLevel.SLIGHT]!!,
            analogThd[AnalogXLevel.MODERATE]!!,
            analogThd[AnalogXLevel.EXTREME]!!,
            minStepRatio = 1.40f
        )
    }

    // -------------------------------------------------------------------------
    // 4. Spatial, Haas, 3-Band Imager, Reverb & Modulation Intensities
    // -------------------------------------------------------------------------

    @Test
    fun fieldSurroundHaasAndThreeBandImagerScaleStereoWidthCorrectly() {
        val sr = 48_000
        val frames = 4096

        val dryStereo = generateDecorrelatedStereo(sr, frames, amp = 0.18f)
        PcmDspProcessor().processStereoFloat(dryStereo, frames, sr, baseDryConfig())
        val (dryMid, drySide) = rmsMidSide(dryStereo)

        // Field Surround: side expands across Slight -> Moderate -> Extreme without cutting Mid vocals
        val surroundSide = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateDecorrelatedStereo(sr, frames, amp = 0.18f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(
                    virtualizerEnabled = true,
                    stereoWidth = 60,
                    midImageStrength = 40,
                    surroundIntensity = intensity
                )
            )
            assertCleanOutput(buf, "Field Surround $intensity")
            val (mid, side) = rmsMidSide(buf)
            assertTrue("Field Surround $intensity should not attenuate Mid ($mid vs dry $dryMid)", mid >= dryMid * 0.98f)
            side
        }
        assertTrue("Field Surround SLIGHT ($surroundSide) > dry ($drySide)", surroundSide[EffectIntensity.SLIGHT]!! > drySide * 1.15f)
        assertStrictlyIncreasing(
            "Field Surround Side Width",
            surroundSide[EffectIntensity.SLIGHT]!!,
            surroundSide[EffectIntensity.MODERATE]!!,
            surroundSide[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.12f
        )

        // Differential Surround (Haas): converts mono input into widening stereo difference
        val haasSide = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateStereoSine(500.0, sr, frames, ampL = 0.22f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(
                    differentialSurroundEnabled = true,
                    differentialDelayMs = 11,
                    differentialIntensity = intensity
                )
            )
            assertCleanOutput(buf, "Haas $intensity")
            rmsMidSide(buf, startFrame = 1024).second
        }
        assertStrictlyIncreasing(
            "Differential Haas Side Energy",
            haasSide[EffectIntensity.SLIGHT]!!,
            haasSide[EffectIntensity.MODERATE]!!,
            haasSide[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.25f
        )

        // 3-Band Imager: 0% width collapses stereo cleanly to mono, and intensity scales wide separation
        val monoBuf = generateDecorrelatedStereo(sr, frames, amp = 0.20f)
        PcmDspProcessor().processStereoFloat(
            monoBuf, frames, sr,
            baseDryConfig().copy(
                stereoImagerEnabled = true,
                imagerLowWidth = 0,
                imagerMidWidth = 0,
                imagerHighWidth = 0
            )
        )
        assertTrue("0% 3-Band Imager should collapse stereo to mono", rmsMidSide(monoBuf).second < 0.005f)

        val imagerSide = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateDecorrelatedStereo(sr, frames, amp = 0.16f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(
                    stereoImagerEnabled = true,
                    imagerLowWidth = 60,
                    imagerMidWidth = 75,
                    imagerHighWidth = 85,
                    imagerIntensity = intensity
                )
            )
            assertCleanOutput(buf, "3-Band Imager $intensity")
            rmsMidSide(buf).second
        }
        assertStrictlyIncreasing(
            "3-Band Imager Side Width",
            imagerSide[EffectIntensity.SLIGHT]!!,
            imagerSide[EffectIntensity.MODERATE]!!,
            imagerSide[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.25f
        )
    }

    @Test
    fun reverbScalesWetTailAcrossIntensitiesAndClearsTailWhenDisabled() {
        val sr = 48_000
        val burstFrames = 1024
        val totalFrames = 6144

        val tailByIntensity = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateBurstFollowedBySilence(600.0, sr, burstFrames, totalFrames, amp = 0.35f)
            PcmDspProcessor().processStereoFloat(
                buf, totalFrames, sr,
                baseDryConfig().copy(
                    reverbEnabled = true,
                    reverbSpace = ReverbSpace.LARGE_HALL,
                    reverbRoomSize = 65,
                    reverbWetSignal = 45,
                    reverbDrySignal = 85,
                    reverbIntensity = intensity
                )
            )
            assertCleanOutput(buf, "Reverb $intensity")
            rmsChannel(buf, 0, startFrame = 2048, endFrame = totalFrames)
        }
        assertTrue("Expected audible SLIGHT reverb tail", tailByIntensity[EffectIntensity.SLIGHT]!! > 0.01f)
        assertStrictlyIncreasing(
            "Reverb Wet Tail",
            tailByIntensity[EffectIntensity.SLIGHT]!!,
            tailByIntensity[EffectIntensity.MODERATE]!!,
            tailByIntensity[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.25f
        )

        // Verify stale reverb comb/all-pass buffers clear after disable fade-out
        val dsp = PcmDspProcessor()
        val revOnCfg = baseDryConfig().copy(
            reverbEnabled = true,
            reverbSpace = ReverbSpace.LARGE_HALL,
            reverbRoomSize = 80,
            reverbWetSignal = 75,
            reverbIntensity = EffectIntensity.EXTREME
        )
        val prime = generateStereoSine(500.0, sr, 4096, ampL = 0.4f)
        dsp.processStereoFloat(prime, 4096, sr, revOnCfg)

        // Disable and flush through fade-out
        val fadeOutSilence = FloatArray(8192 * 2)
        dsp.processStereoFloat(fadeOutSilence, 8192, sr, revOnCfg.copy(reverbEnabled = false))

        // Re-enable on pure silence: zero residual tail from earlier burst
        val reEnableSilence = FloatArray(2048 * 2)
        dsp.processStereoFloat(reEnableSilence, 2048, sr, revOnCfg)
        val residualPeak = reEnableSilence.maxOfOrNull { abs(it) } ?: 0f
        assertTrue("Expected cleared reverb buffers (residualPeak=$residualPeak < 1e-4)", residualPeak < 1e-4f)
    }

    @Test
    fun modulationEffectsScaleDepthCleanlyAcrossSlightModerateExtreme() {
        val sr = 48_000
        val frames = 4096

        // Robot 1 ring modulation generates deterministic sidebands at 1000 +/- 92 Hz
        val sidebandByIntensity = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateStereoSine(1000.0, sr, frames, ampL = 0.25f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(
                    modulationEffect = ModulationEffect.ROBOT_1,
                    modulationDepth = 55,
                    modulationRate = 50,
                    modulationIntensity = intensity
                )
            )
            assertCleanOutput(buf, "Modulation Robot 1 $intensity")
            dftMagnitudeAtHz(buf, 1092.0, sr) + dftMagnitudeAtHz(buf, 908.0, sr)
        }
        assertStrictlyIncreasing(
            "Modulation Robot 1 Sideband Depth",
            sidebandByIntensity[EffectIntensity.SLIGHT]!!,
            sidebandByIntensity[EffectIntensity.MODERATE]!!,
            sidebandByIntensity[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.25f
        )

        // Fractional-delay Flanger runs cleanly with zero NaN/clipping at 96 kHz
        val flangeBuf = generateStereoSine(440.0, 96_000, 4096, ampL = 0.25f)
        PcmDspProcessor().processStereoFloat(
            flangeBuf, 4096, 96_000,
            baseDryConfig().copy(
                modulationEffect = ModulationEffect.FLANGE,
                modulationDepth = 80,
                modulationRate = 65,
                modulationIntensity = EffectIntensity.EXTREME
            )
        )
        assertCleanOutput(flangeBuf, "Flanger 96kHz EXTREME")
    }

    // -------------------------------------------------------------------------
    // 5. Dynamics (5-Band MBC, FET, AGC, Cure Tech+, Master Gate & C1 Limiter)
    // -------------------------------------------------------------------------

    @Test
    fun mbcFetAgcAndCureTechScaleAcrossSlightModerateExtreme() {
        val sr = 48_000
        val frames = 4096

        // 5-Band MBC: with postGainDb = 0, higher intensity compresses loud sub-bass deeper (SLIGHT > MODERATE > EXTREME)
        val zeroPostBands = defaultMbcBands().map { it.copy(thresholdDb = -18f, ratio = 4.0f, postGainDb = 0f) }
        val mbcRms = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateStereoSine(80.0, sr, frames, ampL = 0.55f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(mbcEnabled = true, mbcBands = zeroPostBands, mbcIntensity = intensity)
            )
            assertCleanOutput(buf, "5-Band MBC $intensity")
            rmsChannel(buf, 0, startFrame = 1024)
        }
        assertTrue("MBC MODERATE (${mbcRms[EffectIntensity.MODERATE]}) < SLIGHT (${mbcRms[EffectIntensity.SLIGHT]})",
            mbcRms[EffectIntensity.MODERATE]!! < mbcRms[EffectIntensity.SLIGHT]!! * 0.94f)
        assertTrue("MBC EXTREME (${mbcRms[EffectIntensity.EXTREME]}) < MODERATE (${mbcRms[EffectIntensity.MODERATE]})",
            mbcRms[EffectIntensity.EXTREME]!! < mbcRms[EffectIntensity.MODERATE]!! * 0.90f)

        // FET Compressor: with makeupGainDb = 0, tighter intensity compresses loud 1 kHz deeper
        val fetRms = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateStereoSine(1000.0, sr, frames, ampL = 0.55f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(
                    fetCompressor = FetCompressorConfig(
                        enabled = true,
                        thresholdDb = -18f,
                        ratio = 4.0f,
                        attackMs = 2f,
                        releaseMs = 60f,
                        makeupGainDb = 0f
                    ),
                    fetIntensity = intensity
                )
            )
            assertCleanOutput(buf, "FET $intensity")
            rmsChannel(buf, 0, startFrame = 1024)
        }
        assertTrue("FET MODERATE < SLIGHT", fetRms[EffectIntensity.MODERATE]!! < fetRms[EffectIntensity.SLIGHT]!! * 0.92f)
        assertTrue("FET EXTREME < MODERATE", fetRms[EffectIntensity.EXTREME]!! < fetRms[EffectIntensity.MODERATE]!! * 0.88f)

        // AGC: boosts quiet signal progressively across Slight / Moderate / Extreme while noise-gating near-silence
        val agcRms = AgcStrength.entries.associateWith { strength ->
            val buf = generateStereoSine(1000.0, sr, 8192, ampL = 0.04f)
            PcmDspProcessor().processStereoFloat(
                buf, 8192, sr,
                baseDryConfig().copy(
                    agcEnabled = true,
                    agcStrength = strength,
                    agcMaxGainX = 12,
                    targetLufs = -12f
                )
            )
            assertCleanOutput(buf, "AGC $strength")
            rmsChannel(buf, 0, startFrame = 4096)
        }
        assertStrictlyIncreasing(
            "AGC Boost",
            agcRms[AgcStrength.SLIGHT]!!,
            agcRms[AgcStrength.MODERATE]!!,
            agcRms[AgcStrength.EXTREME]!!,
            minStepRatio = 1.12f
        )

        // Noise gate check: -66 dBFS floor should NOT be pumped by Extreme AGC
        val quietFloor = generateStereoSine(1000.0, sr, 8192, ampL = 0.0005f)
        PcmDspProcessor().processStereoFloat(
            quietFloor, 8192, sr,
            baseDryConfig().copy(agcEnabled = true, agcStrength = AgcStrength.EXTREME, agcMaxGainX = 16)
        )
        assertTrue("AGC noise gate must freeze below -50 dBFS", rmsChannel(quietFloor, 0, startFrame = 4096) < 0.002f)

        // Cure Tech+: progressive HF fatigue softening + binaural crossfeed (right-only input bleeding cleanly to left)
        val cureCrossfeedL = CureTechLevel.entries.associateWith { lvl ->
            val buf = generateStereoSine(300.0, sr, frames, ampL = 0f, ampR = 0.30f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(cureTechEnabled = true, cureTechLevel = lvl)
            )
            assertCleanOutput(buf, "Cure Tech+ $lvl")
            rmsChannel(buf, 0, startFrame = 1024)
        }
        assertStrictlyIncreasing(
            "Cure Tech+ Crossfeed",
            cureCrossfeedL[CureTechLevel.SLIGHT]!!,
            cureCrossfeedL[CureTechLevel.MODERATE]!!,
            cureCrossfeedL[CureTechLevel.EXTREME]!!,
            minStepRatio = 1.25f
        )
    }

    @Test
    fun masterGatePanAndC1SoftKneeLimiterOperateAccurately() {
        val sr = 48_000
        val frames = 4096

        // Master Gate Intensity output scaling
        val gateRms = EffectIntensity.entries.associateWith { intensity ->
            val buf = generateStereoSine(1000.0, sr, frames, ampL = 0.12f)
            PcmDspProcessor().processStereoFloat(
                buf, frames, sr,
                baseDryConfig().copy(masterGateIntensity = intensity)
            )
            assertCleanOutput(buf, "Master Gate $intensity")
            rmsChannel(buf, 0, startFrame = 1500)
        }
        assertStrictlyIncreasing(
            "Master Gate Output Gain",
            gateRms[EffectIntensity.SLIGHT]!!,
            gateRms[EffectIntensity.MODERATE]!!,
            gateRms[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.08f
        )

        // Right channel pan attenuation
        val panBuf = generateStereoSine(1000.0, sr, frames)
        PcmDspProcessor().processStereoFloat(panBuf, frames, sr, baseDryConfig().copy(channelPan = 1.0f))
        val leftRms = rmsChannel(panBuf, 0, startFrame = 1500)
        val rightRms = rmsChannel(panBuf, 1, startFrame = 1500)
        assertTrue("Expected right pan attenuation (R=$rightRms > 3x L=$leftRms)", rightRms > leftRms * 3.0f)

        // C1-continuous soft-knee limiter across 0.0 -> 1.4 ramp
        val rampFrames = 2048
        val ramp = FloatArray(rampFrames * 2)
        for (i in 0 until rampFrames) {
            val s = (i.toFloat() / rampFrames) * 1.4f
            ramp[i * 2] = s
            ramp[i * 2 + 1] = s
        }
        PcmDspProcessor().processStereoFloat(
            ramp, rampFrames, sr,
            baseDryConfig().copy(limiterEnabled = true, limiterThresholdDb = -1.0f)
        )
        var maxDelta = 0f
        for (i in 1 until rampFrames) {
            val d = abs(ramp[i * 2] - ramp[(i - 1) * 2])
            if (d > maxDelta) maxDelta = d
        }
        assertTrue("Expected C1 smooth limiter without discontinuity (maxDelta=$maxDelta < 0.01)", maxDelta < 0.01f)
        assertTrue("Expected brickwall ceiling <= 0.90", ramp.maxOrNull()!! <= 0.90f)
    }

    // -------------------------------------------------------------------------
    // 6. Partitioned FFT Convolver Intensity, FDL Flush & ViPER-DDC SOS Parser
    // -------------------------------------------------------------------------

    @Test
    fun convolverIntensityScalesWetMixFlushesFdlAndParsesVdcBiquads() {
        val sr = 48_000
        val totalFrames = 2560
        // Pure delayed tap so wet output appears inside the silent region [512..1536] with zero dry interference
        val customIr = FloatArray(256) { if (it == 16) 0.85f else 0f }

        val wetRmsByIntensity = EffectIntensity.entries.associateWith { intensity ->
            val dsp = PcmDspProcessor()
            dsp.loadCustomImpulse("custom_delay_ir", customIr, customIr)
            val buf = generateBurstFollowedBySilence(800.0, sr, burstFrames = 256, totalFrames = totalFrames, amp = 0.30f)
            dsp.processStereoFloat(
                buf, totalFrames, sr,
                baseDryConfig().copy(
                    convolverEnabled = true,
                    selectedConvolverId = "custom_delay_ir",
                    convolverCrossChannelPct = 0,
                    convolverIntensity = intensity
                )
            )
            assertCleanOutput(buf, "Convolver $intensity")
            rmsChannel(buf, 0, startFrame = 512, endFrame = 1024)
        }
        assertTrue("Expected audible SLIGHT convolver output", wetRmsByIntensity[EffectIntensity.SLIGHT]!! > 0.02f)
        assertStrictlyIncreasing(
            "Convolver Wet Intensity",
            wetRmsByIntensity[EffectIntensity.SLIGHT]!!,
            wetRmsByIntensity[EffectIntensity.MODERATE]!!,
            wetRmsByIntensity[EffectIntensity.EXTREME]!!,
            minStepRatio = 1.25f
        )

        // Verify FDL flushes cleanly when switching impulses (no leaked tail from previous IR)
        val switchDsp = PcmDspProcessor()
        val longTailIr = FloatArray(1536) { if (it == 1024) 0.90f else 0f }
        val deltaIr = FloatArray(64) { if (it == 0) 1.0f else 0f }
        switchDsp.loadCustomImpulse("custom_long", longTailIr, longTailIr)
        switchDsp.loadCustomImpulse("custom_delta", deltaIr, deltaIr)

        val prime = generateStereoSine(600.0, sr, 2048, ampL = 0.40f)
        switchDsp.processStereoFloat(
            prime, 2048, sr,
            baseDryConfig().copy(convolverEnabled = true, selectedConvolverId = "custom_long")
        )
        // Immediately switch to custom_delta and feed pure silence
        val silenceAfterSwitch = FloatArray(2048 * 2)
        switchDsp.processStereoFloat(
            silenceAfterSwitch, 2048, sr,
            baseDryConfig().copy(convolverEnabled = true, selectedConvolverId = "custom_delta")
        )
        // Preserve continuous DC-blocker state across IR switches, so exclude its slow 0.9993^n
        // decay by checking frame-to-frame AC deltas across [1..2047] (leaked 600 Hz tail would be ~0.015f).
        val leakedAcStep = (1 until 2048).maxOf { frame ->
            maxOf(
                abs(silenceAfterSwitch[frame * 2] - silenceAfterSwitch[(frame - 1) * 2]),
                abs(silenceAfterSwitch[frame * 2 + 1] - silenceAfterSwitch[(frame - 1) * 2 + 1])
            )
        }
        assertTrue(
            "Expected zero leaked FDL tail after impulse switch (leakedAcStep=$leakedAcStep)",
            leakedAcStep < 1e-4f
        )

        // Verify ViPER-DDC .vdc SOS biquad magnitude evaluation (+6.02 dB flat gain section)
        val vdcText = """
            SR_48000:2.0,0.0,0.0,0.0,0.0
            SR_44100:2.0,0.0,0.0,0.0,0.0
        """.trimIndent()
        val curve = FileImportHelper.parseVdcTo10BandCurve(vdcText)
        assertEquals(10, curve.size)
        assertTrue("Expected ~+6.02 dB across bands, got ${curve[4]}", curve[4] in 5.8f..6.2f)
    }

    @Test
    fun vheWorksIndependentlyAndCoexistsWithFieldSurroundAndThreeBandImager() {
        val sr = 48_000
        val frames = 4096

        val baseWithImager = baseDryConfig().copy(
            virtualizerEnabled = true,
            stereoWidth = 70,
            surroundIntensity = EffectIntensity.MODERATE,
            stereoImagerEnabled = true,
            imagerLowWidth = 40,
            imagerMidWidth = 65,
            imagerHighWidth = 75,
            imagerIntensity = EffectIntensity.MODERATE
        )

        // Turning ON VHE+ with Field Surround + 3-Band Imager already active must measurably change side energy
        val withoutVhe = generateDecorrelatedStereo(sr, frames, amp = 0.14f)
        PcmDspProcessor().processStereoFloat(withoutVhe, frames, sr, baseWithImager.copy(vheEnabled = false))
        val sideWithoutVhe = rmsMidSide(withoutVhe, startFrame = 1024).second

        val withVhe = generateDecorrelatedStereo(sr, frames, amp = 0.14f)
        PcmDspProcessor().processStereoFloat(
            withVhe, frames, sr,
            baseWithImager.copy(vheEnabled = true, vheQuality = com.example.model.VheQuality.LEVEL_4)
        )
        assertCleanOutput(withVhe, "VHE+ + Field Surround + Imager")
        val sideWithVhe = rmsMidSide(withVhe, startFrame = 1024).second

        assertTrue(
            "Expected VHE+ to remain audible alongside Field Surround & 3-Band Imager (with=$sideWithVhe vs without=$sideWithoutVhe)",
            abs(sideWithVhe - sideWithoutVhe) > 0.005f
        )

        // Field Surround must not be disabled when 3-Band Imager is enabled
        val imagerOnly = generateDecorrelatedStereo(sr, frames, amp = 0.14f)
        PcmDspProcessor().processStereoFloat(imagerOnly, frames, sr, baseWithImager.copy(virtualizerEnabled = false))
        assertTrue(
            "Field Surround should add width even when 3-Band Imager is ON",
            sideWithoutVhe > rmsMidSide(imagerOnly, startFrame = 1024).second * 1.15f
        )
    }

    @Test
    fun reverbSpacesProduceDistinctTailsAndFourStagePhaserRemainsStable() {
        val sr = 48_000
        val burstFrames = 1024
        val totalFrames = 16_384

        val smallHall = generateBurstFollowedBySilence(500.0, sr, burstFrames, totalFrames, amp = 0.35f)
        PcmDspProcessor().processStereoFloat(
            smallHall, totalFrames, sr,
            baseDryConfig().copy(reverbEnabled = true, reverbSpace = ReverbSpace.SMALL_ROOM, reverbRoomSize = 50, reverbWetSignal = 55)
        )
        val largeHall = generateBurstFollowedBySilence(500.0, sr, burstFrames, totalFrames, amp = 0.35f)
        PcmDspProcessor().processStereoFloat(
            largeHall, totalFrames, sr,
            baseDryConfig().copy(reverbEnabled = true, reverbSpace = ReverbSpace.LARGE_HALL, reverbRoomSize = 50, reverbWetSignal = 55)
        )
        assertCleanOutput(smallHall, "SMALL_ROOM")
        assertCleanOutput(largeHall, "LARGE_HALL")
        val smallTail = rmsChannel(smallHall, 0, startFrame = 8192, endFrame = totalFrames)
        val largeTail = rmsChannel(largeHall, 0, startFrame = 8192, endFrame = totalFrames)
        assertTrue("Expected LARGE_HALL tail ($largeTail) > SMALL_ROOM tail ($smallTail)", largeTail > smallTail * 2.0f)

        // 4-stage feedback phaser + resonant flanger stability at EXTREME depth
        for (fx in listOf(ModulationEffect.PHASE_SHIFT, ModulationEffect.INVERT_PHASE_SHIFT, ModulationEffect.FLANGE, ModulationEffect.INVERT_FLANGE)) {
            val buf = generateStereoSine(600.0, sr, 8192, ampL = 0.30f)
            PcmDspProcessor().processStereoFloat(
                buf, 8192, sr,
                baseDryConfig().copy(modulationEffect = fx, modulationDepth = 100, modulationRate = 80, modulationIntensity = EffectIntensity.EXTREME)
            )
            assertCleanOutput(buf, "Modulation $fx EXTREME")
        }
    }

    @Test
    fun switchingConvolverPreservesDcBlockerAndDoesNotClickOnSilentDc() {
        val dsp = PcmDspProcessor()
        val sr = 48_000
        val dcTone = FloatArray(1024 * 2) { 0.08f } // Constant small DC offset
        val cfg = baseDryConfig().copy(convolverEnabled = false)
        dsp.processStereoFloat(dcTone, 1024, sr, cfg)
        val afterToggle = FloatArray(1024 * 2) { 0.08f }
        dsp.processStereoFloat(afterToggle, 1024, sr, cfg.copy(convolverEnabled = true))
        val jump = abs(afterToggle[0] - dcTone[dcTone.lastIndex])
        assertTrue("Convolver toggle should not reset DC blocker and jump (jump=$jump)", jump < 0.03f)
    }

    @Test
    fun isolatedHaasFlangerTransitionFlushAndReverbShrinkStayClean() {
        val dsp = PcmDspProcessor()
        val sr = 48_000
        val frames = 4096

        // 1. Concurrent Flanger + Haas EXTREME must stay isolated and clean
        val flgHaas = generateStereoSine(500.0, sr, frames, ampL = 0.35f)
        dsp.processStereoFloat(
            flgHaas, frames, sr,
            baseDryConfig().copy(
                modulationEffect = ModulationEffect.FLANGE,
                modulationDepth = 100,
                modulationIntensity = EffectIntensity.EXTREME,
                differentialSurroundEnabled = true,
                differentialDelayMs = 11,
                differentialIntensity = EffectIntensity.EXTREME
            )
        )
        assertCleanOutput(flgHaas, "Flanger + Isolated Haas")

        // 2. Disabling Haas & switching modulationEffect -> OFF -> PHASE_SHIFT flushes old delay tails
        val offSilence = FloatArray(512 * 2)
        dsp.processStereoFloat(
            offSilence, 512, sr,
            baseDryConfig().copy(modulationEffect = ModulationEffect.OFF, differentialSurroundEnabled = false)
        )
        val reenabledHaasSilence = FloatArray(1024 * 2)
        dsp.processStereoFloat(
            reenabledHaasSilence, 1024, sr,
            baseDryConfig().copy(differentialSurroundEnabled = true, differentialDelayMs = 10)
        )
        assertCleanOutput(reenabledHaasSilence, "Re-enabled Haas after flush")
        val staleAcStep = (1 until 1024).maxOf { f ->
            abs(reenabledHaasSilence[f * 2 + 1] - reenabledHaasSilence[(f - 1) * 2 + 1])
        }
        assertTrue("Expected flushed Haas buffer (staleAcStep=$staleAcStep)", staleAcStep < 1e-4f)

        // 3. Shrinking Reverb from LARGE_HALL to SMALL_ROOM wraps indices safely with no spikes
        val hallCfg = baseDryConfig().copy(
            reverbEnabled = true,
            reverbSpace = ReverbSpace.LARGE_HALL,
            reverbWetSignal = 65
        )
        val hallBuf = generateStereoSine(440.0, sr, frames, ampL = 0.25f)
        dsp.processStereoFloat(hallBuf, frames, sr, hallCfg)
        val smallBuf = generateStereoSine(440.0, sr, frames, ampL = 0.25f)
        dsp.processStereoFloat(smallBuf, frames, sr, hallCfg.copy(reverbSpace = ReverbSpace.SMALL_ROOM))
        assertCleanOutput(smallBuf, "Reverb LARGE_HALL -> SMALL_ROOM shrink")
    }
}
