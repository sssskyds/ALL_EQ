package com.example

import com.example.audio.PcmDspProcessor
import com.example.model.BassMode
import com.example.model.DspConfig
import com.example.model.EqMode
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
}
