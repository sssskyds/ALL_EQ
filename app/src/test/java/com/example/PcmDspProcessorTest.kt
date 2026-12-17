package com.example

import com.example.audio.PcmDspProcessor
import com.example.data.FileImportHelper
import com.example.model.BassMode
import com.example.model.DspConfig
import com.example.model.DynamicEqBandParams
import com.example.model.EqMode
import com.example.model.ReverbSpace
import com.example.model.defaultMbcBands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class PcmDspProcessorTest {

    private fun generateStereoSine(freqHz: Double, sampleRate: Int, frames: Int, amp: Float = 0.25f): FloatArray {
        val pcm = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * freqHz * i / sampleRate) * amp).toFloat()
            pcm[i * 2] = s
            pcm[i * 2 + 1] = s
        }
        return pcm
    }

    private fun rmsChannel(pcm: FloatArray, channel: Int, skipFrames: Int = 512): Float {
        var sum = 0.0
        var count = 0
        val totalFrames = pcm.size / 2
        for (i in skipFrames until totalFrames) {
            val v = pcm[i * 2 + channel].toDouble()
            sum += v * v
            count++
        }
        return sqrt(sum / count.coerceAtLeast(1)).toFloat()
    }

    @Test
    fun eqBoostAndCutReflectImmediatelyAtRuntime() {
        val dsp = PcmDspProcessor()
        val sr = 96_000
        val frames = 4096

        val flatCfg = DspConfig(
            masterEnabled = true,
            eqMode = EqMode.FIR_10,
            bandGains = List(10) { 0f },
            bassEnabled = false,
            clarityEnabled = false,
            virtualizerEnabled = false,
            speakerOptimizationEnabled = false,
            autoHeadroomProtection = false,
            limiterEnabled = false
        )
        val flatBuf = generateStereoSine(62.0, sr, frames)
        dsp.processStereoFloat(flatBuf, frames, sr, flatCfg)
        val flatRms = rmsChannel(flatBuf, 0)

        // Immediately boost 62 Hz band to +10 dB WITHOUT toggling masterEnabled
        val boostedCfg = flatCfg.copy(bandGains = listOf(0f, 10f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f))
        val boostBuf = generateStereoSine(62.0, sr, frames)
        dsp.processStereoFloat(boostBuf, frames, sr, boostedCfg)
        val boostRms = rmsChannel(boostBuf, 0)

        // Immediately cut 62 Hz band to -10 dB WITHOUT toggling masterEnabled
        val cutCfg = flatCfg.copy(bandGains = listOf(0f, -10f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f))
        val cutBuf = generateStereoSine(62.0, sr, frames)
        dsp.processStereoFloat(cutBuf, frames, sr, cutCfg)
        val cutRms = rmsChannel(cutBuf, 0)

        assertTrue("Expected +10 dB 62Hz boost ($boostRms) > flat ($flatRms)", boostRms > flatRms * 1.8f)
        assertTrue("Expected -10 dB 62Hz cut ($cutRms) < flat ($flatRms)", cutRms < flatRms * 0.55f)
    }

    @Test
    fun thirtyOneBandIsoAndDynamicEqAndFiveBandMbcOperateDirectly() {
        val dsp = PcmDspProcessor()
        val sr = 48_000
        val frames = 4096

        val gains31 = MutableList(31) { 0f }.apply { this[17] = 9.0f } // 1000 Hz index in 31-band ISO
        val cfg31 = DspConfig(
            masterEnabled = true,
            eqMode = EqMode.ISO_31,
            bandGains = gains31,
            bassEnabled = false,
            clarityEnabled = false,
            virtualizerEnabled = false,
            speakerOptimizationEnabled = false,
            autoHeadroomProtection = false,
            limiterEnabled = false
        )
        val flat31 = generateStereoSine(1000.0, sr, frames)
        dsp.processStereoFloat(flat31, frames, sr, cfg31.copy(bandGains = List(31) { 0f }))
        val flatRms = rmsChannel(flat31, 0)

        val boost31 = generateStereoSine(1000.0, sr, frames)
        dsp.processStereoFloat(boost31, frames, sr, cfg31)
        val boostRms = rmsChannel(boost31, 0)
        assertTrue("Expected 31-band 1kHz boost ($boostRms) > flat ($flatRms)", boostRms > flatRms * 1.8f)

        // Dynamic EQ should pull down excess boost when loud 1kHz exceeds low threshold
        val dynCfg = cfg31.copy(
            eqMode = EqMode.DYNAMIC_10,
            bandGains = List(10) { if (it == 5) 9.0f else 0f },
            dynamicEqBands = List(10) { DynamicEqBandParams(thresholdDb = -30f, attackMs = 2f, releaseMs = 50f) }
        )
        val dynQuiet = generateStereoSine(1000.0, sr, frames, amp = 0.01f)
        dsp.processStereoFloat(dynQuiet, frames, sr, dynCfg)
        val quietGainRatio = rmsChannel(dynQuiet, 0) / (0.01f * 0.7071f)

        dsp.resetStates()
        val dynLoud = generateStereoSine(1000.0, sr, frames, amp = 0.5f)
        dsp.processStereoFloat(dynLoud, frames, sr, dynCfg)
        val loudGainRatio = rmsChannel(dynLoud, 0) / (0.5f * 0.7071f)
        assertTrue("Expected Dynamic EQ loud ratio ($loudGainRatio) < quiet ratio ($quietGainRatio)", loudGainRatio < quietGainRatio)

        // 5-Band MBC with -30 dB threshold compresses loud sub bass
        dsp.resetStates()
        val mbcOff = generateStereoSine(80.0, sr, frames, amp = 0.6f)
        dsp.processStereoFloat(mbcOff, frames, sr, cfg31.copy(bandGains = List(31) { 0f }, mbcEnabled = false))
        val mbcOffRms = rmsChannel(mbcOff, 0)

        val tightBands = defaultMbcBands().map { it.copy(thresholdDb = -32f, ratio = 6f, postGainDb = 0f) }
        val mbcOn = generateStereoSine(80.0, sr, frames, amp = 0.6f)
        dsp.processStereoFloat(mbcOn, frames, sr, cfg31.copy(bandGains = List(31) { 0f }, mbcEnabled = true, mbcBands = tightBands))
        val mbcOnRms = rmsChannel(mbcOn, 0)
        assertTrue("Expected 5-band MBC ($mbcOnRms) < uncompressed ($mbcOffRms)", mbcOnRms < mbcOffRms * 0.85f)
    }

    @Test
    fun channelPanAndViperBassReflectAccurately() {
        val dsp = PcmDspProcessor()
        val sr = 48_000
        val frames = 4096

        val panRightCfg = DspConfig(
            masterEnabled = true,
            bandGains = List(10) { 0f },
            bassEnabled = false,
            clarityEnabled = false,
            virtualizerEnabled = false,
            speakerOptimizationEnabled = false,
            channelPan = 1.0f,
            limiterEnabled = false
        )
        val panBuf = generateStereoSine(1000.0, sr, frames)
        dsp.processStereoFloat(panBuf, frames, sr, panRightCfg)
        val leftRms = rmsChannel(panBuf, 0, skipFrames = 1500)
        val rightRms = rmsChannel(panBuf, 1, skipFrames = 1500)
        assertTrue("Expected right pan to attenuate left ($leftRms) vs right ($rightRms)", rightRms > leftRms * 3.0f)

        val bassOffBuf = generateStereoSine(55.0, sr, frames)
        dsp.processStereoFloat(bassOffBuf, frames, sr, panRightCfg.copy(channelPan = 0f, bassEnabled = false))
        val drySubRms = rmsChannel(bassOffBuf, 0)

        val bassOnBuf = generateStereoSine(55.0, sr, frames)
        dsp.processStereoFloat(
            bassOnBuf,
            frames,
            sr,
            panRightCfg.copy(channelPan = 0f, bassEnabled = true, bassMode = BassMode.SUBWOOFER, bassFrequencyHz = 55, bassStrength = 90)
        )
        val wetSubRms = rmsChannel(bassOnBuf, 0)
        assertTrue("Expected Subwoofer ViPER Bass ($wetSubRms) > dry ($drySubRms)", wetSubRms > drySubRms * 1.5f)
        assertTrue("No NaN/Infinite outputs", bassOnBuf.all { it.isFinite() && abs(it) <= 1.0f })
    }

    @Test
    fun softKneeLimiterIsSmoothAcrossThresholdWithoutDiscontinuity() {
        val dsp = PcmDspProcessor()
        val sr = 48_000
        val frames = 2048
        val ramp = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val s = (i.toFloat() / frames) * 1.4f
            ramp[i * 2] = s
            ramp[i * 2 + 1] = s
        }
        val cfg = DspConfig(
            masterEnabled = true,
            bandGains = List(10) { 0f },
            bassEnabled = false,
            clarityEnabled = false,
            virtualizerEnabled = false,
            speakerOptimizationEnabled = false,
            autoHeadroomProtection = false,
            limiterEnabled = true,
            limiterThresholdDb = -1.0f
        )
        dsp.processStereoFloat(ramp, frames, sr, cfg)

        // Verify adjacent sample step delta stays bounded (no 18% jump discontinuity at 0.84*ceiling)
        var maxDelta = 0f
        for (i in 1 until frames) {
            val d = abs(ramp[i * 2] - ramp[(i - 1) * 2])
            if (d > maxDelta) maxDelta = d
        }
        assertTrue("Expected smooth limiter curve (maxDelta=$maxDelta < 0.01)", maxDelta < 0.01f)
        assertTrue("Expected brickwall ceiling respected", ramp.maxOrNull()!! <= 0.90f)
    }

    @Test
    fun customFftConvolverSwitchesCleanlyAndVdcParserDecodesBiquadSections() {
        val dsp = PcmDspProcessor()
        val sr = 48_000
        val frames = 2048

        // Inverted impulse response (-0.5 at sample 0) to verify real convolution math
        val invertedIr = FloatArray(256) { if (it == 0) -0.5f else 0f }
        dsp.loadCustomImpulse("custom_inv", invertedIr, invertedIr)
        val cfg = DspConfig(
            masterEnabled = true,
            bandGains = List(10) { 0f },
            bassEnabled = false,
            clarityEnabled = false,
            virtualizerEnabled = false,
            speakerOptimizationEnabled = false,
            autoHeadroomProtection = false,
            limiterEnabled = false,
            convolverEnabled = true,
            selectedConvolverId = "custom_inv",
            convolverCrossChannelPct = 0,
            reverbEnabled = false,
            reverbSpace = ReverbSpace.NONE
        )
        val buf = generateStereoSine(500.0, sr, frames, amp = 0.2f)
        dsp.processStereoFloat(buf, frames, sr, cfg)
        assertTrue("Custom convolver output finite", buf.all { it.isFinite() })

        // Switch immediately to built-in convolver without custom lock-in
        dsp.ensureBuiltInImpulse("irs_studer_tape")
        val buf2 = generateStereoSine(500.0, sr, frames, amp = 0.2f)
        dsp.processStereoFloat(buf2, frames, sr, cfg.copy(selectedConvolverId = "irs_studer_tape"))
        assertTrue("Built-in convolver active after switching", rmsChannel(buf2, 0) > 0.05f)

        // Parse ViPER-DDC biquad SOS coefficients (gain = 2.0 flat section: b0=2,b1=0,b2=0,a1=0,a2=0 -> +6.02 dB)
        val vdcText = """
            SR_48000:2.0,0.0,0.0,0.0,0.0
            SR_44100:2.0,0.0,0.0,0.0,0.0
        """.trimIndent()
        val curve = FileImportHelper.parseVdcTo10BandCurve(vdcText)
        assertEquals(10, curve.size)
        assertTrue("Expected ~+6dB evaluated across bands, got ${curve[4]}", curve[4] in 5.5f..6.5f)
    }
}
