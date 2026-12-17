package com.example.audio

import com.example.model.AnalogXLevel
import com.example.model.BassMode
import com.example.model.ClarityMode
import com.example.model.DspConfig
import com.example.model.DynamicEqBandParams
import com.example.model.EffectIntensity
import com.example.model.EqBands
import com.example.model.EqMode
import com.example.model.ModulationEffect
import com.example.model.ReverbSpace
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

data class AudioFrameAnalysis(
    val spectrum32: List<Float>,
    val bassEnergy: Float,
    val midEnergy: Float,
    val trebleEnergy: Float,
    val beatIntensity: Float
)

private class ImpulseKernel(
    val id: String,
    val sampleRate: Int,
    val timeL: FloatArray,
    val timeR: FloatArray,
    val timeLength: Int,
    val usePartitionedFft: Boolean,
    val numPartitions: Int,
    val specLRe: Array<FloatArray>,
    val specLIm: Array<FloatArray>,
    val specRRe: Array<FloatArray>,
    val specRIm: Array<FloatArray>
)

/**
 * Zero-allocation 32-bit Floating-Point Studio PCM DSP Processor (8 kHz .. 192 kHz).
 *
 * Implements the full ViPER4Android DSP chain in real-time 32-bit IEEE float:
 * - Up to 31-Band Parametric/Graphic/ISO Biquad EQ + 10-Band True Dynamic EQ
 * - 10-Band Tonal Overlay Stage (ViPER-DDC, ViPER Bass, ViPER Clarity, VSE, Dynamic System,
 *   Classic Enhancers, Speaker Optimization, Cure Tech+ HF Roll)
 * - Partitioned 1024-pt FFT Overlap-Add Stereo/Quad Convolver (.irs / .wav up to 16,384 taps)
 *   plus sample-rate-accurate built-in FIR studio impulses
 * - Tube Simulator (6N1J) & AnalogX Class-A Harmonic Saturation
 * - Fractionally-interpolated Differential Surround (Haas) & 7 Special Modulation FX
 * - Field Surround (Mid-Side + VHE + X-Wide + BBE ViVA) & True 0%-200% 3-Band Stereo Imager
 * - Cure Tech+ Binaural Crossfeed
 * - Sample-rate-scaled Schroeder Reverberation (4 damped combs + 2 series all-pass diffusers)
 * - True-RMS Noise-Gated AGC + LUFS, 5-Band Multiband Compressor (MBC), FET Compressor
 * - Master Output Gain, L/R Channel Pan, DC Blocker & C1-Continuous Soft-Knee Limiter
 * - Real 256-pt Radix-2 Hann-windowed FFT analyzer at ~30 Hz
 */
class PcmDspProcessor {

    companion object {
        private const val MAX_EQ_BANDS = 31
        private const val OVERLAY_BANDS = 10
        private const val MAX_DELAY_SAMPLES = 16384 // Supports 20ms Haas + Chorus cleanly up to 192kHz
        private const val BUILT_IN_TAPS = 64

        // Partitioned FFT Overlap-Add constants (512-sample block, 1024-pt FFT, up to 16,384 IR taps)
        private const val CONV_BLOCK = 512
        private const val CONV_FFT_N = 1024
        private const val MAX_CONV_PARTITIONS = 32
        private const val MAX_IR_SAMPLES = CONV_BLOCK * MAX_CONV_PARTITIONS

        // Increase MAX_AP_LEN so LARGE_HALL all-pass diffusers stay unclipped at 192 kHz
        private const val MAX_COMB_LEN = 16384
        private const val MAX_AP_LEN = 5120
        private const val MAX_VHE_LEN = 4096 // Up to ~21 ms @ 192 kHz

        // Analysis FFT
        private const val ANALYSIS_FFT_N = 256
        private val OVERLAY_FREQS = EqBands.frequenciesHz
        private val ANALYSIS_FREQS_32 = DoubleArray(32) { i ->
            25.0 * (800.0).pow(i / 31.0)
        }
        private val HANN_256 = FloatArray(ANALYSIS_FFT_N) { n ->
            (0.5 * (1.0 - cos(2.0 * PI * n / (ANALYSIS_FFT_N - 1)))).toFloat()
        }
    }

    // 1. User Multi-Band EQ Bank (up to 31 bands) + Dynamic EQ Envelope Followers
    private val eqB0 = FloatArray(MAX_EQ_BANDS) { 1f }
    private val eqB1 = FloatArray(MAX_EQ_BANDS)
    private val eqB2 = FloatArray(MAX_EQ_BANDS)
    private val eqA1 = FloatArray(MAX_EQ_BANDS)
    private val eqA2 = FloatArray(MAX_EQ_BANDS)
    private val eqZ1L = FloatArray(MAX_EQ_BANDS)
    private val eqZ2L = FloatArray(MAX_EQ_BANDS)
    private val eqZ1R = FloatArray(MAX_EQ_BANDS)
    private val eqZ2R = FloatArray(MAX_EQ_BANDS)
    private val eqActive = BooleanArray(MAX_EQ_BANDS)
    private val eqEnv = FloatArray(MAX_EQ_BANDS)
    private val dynBandLp = FloatArray(10)
    private val dynBandCutCoeff = FloatArray(10)
    private val dynAtkCoeff = FloatArray(10)
    private val dynRelCoeff = FloatArray(10)
    private val lastEqGains = FloatArray(MAX_EQ_BANDS) { Float.NaN }
    private var lastEqBandCount = -1
    private var lastEqSampleRate = -1

    // 2. 10-Band Tonal Overlay Stage (DDC + Bass + Clarity + VSE + Dynamic System + Enhancers + Speaker + Cure HF)
    private val ovB0 = FloatArray(OVERLAY_BANDS) { 1f }
    private val ovB1 = FloatArray(OVERLAY_BANDS)
    private val ovB2 = FloatArray(OVERLAY_BANDS)
    private val ovA1 = FloatArray(OVERLAY_BANDS)
    private val ovA2 = FloatArray(OVERLAY_BANDS)
    private val ovZ1L = FloatArray(OVERLAY_BANDS)
    private val ovZ2L = FloatArray(OVERLAY_BANDS)
    private val ovZ1R = FloatArray(OVERLAY_BANDS)
    private val ovZ2R = FloatArray(OVERLAY_BANDS)
    private val ovActive = BooleanArray(OVERLAY_BANDS)
    private val lastOvGains = FloatArray(OVERLAY_BANDS) { Float.NaN }
    private var lastOvSampleRate = -1

    // 3. Dedicated Delay buffers for Modulation FX (Flanger / Chorus) & isolated Haas Differential Surround
    private val delayBufL = FloatArray(MAX_DELAY_SAMPLES)
    private val delayBufR = FloatArray(MAX_DELAY_SAMPLES)
    private var delayWritePos = 0

    private val haasBufL = FloatArray(MAX_DELAY_SAMPLES)
    private val haasBufR = FloatArray(MAX_DELAY_SAMPLES)
    private var haasWritePos = 0
    private var haasCrossLpL = 0f
    private var haasCrossLpR = 0f

    // 4. Convolver: Time-Domain short ring + Partitioned FFT Overlap-Add state + Custom Cache
    private val shortConvRingL = FloatArray(BUILT_IN_TAPS)
    private val shortConvRingR = FloatArray(BUILT_IN_TAPS)
    private var shortConvPos = 0

    private val customImpulses = ConcurrentHashMap<String, ImpulseKernel>()
    @Volatile
    private var activeImpulse: ImpulseKernel = buildEmptyImpulse()

    private val convInBlockL = FloatArray(CONV_BLOCK)
    private val convInBlockR = FloatArray(CONV_BLOCK)
    private val convOutBlockL = FloatArray(CONV_BLOCK)
    private val convOutBlockR = FloatArray(CONV_BLOCK)
    private val convOverlapL = FloatArray(CONV_BLOCK)
    private val convOverlapR = FloatArray(CONV_BLOCK)
    private var convBlockPos = 0

    private val fdlLRe = Array(MAX_CONV_PARTITIONS) { FloatArray(CONV_FFT_N) }
    private val fdlLIm = Array(MAX_CONV_PARTITIONS) { FloatArray(CONV_FFT_N) }
    private val fdlRRe = Array(MAX_CONV_PARTITIONS) { FloatArray(CONV_FFT_N) }
    private val fdlRIm = Array(MAX_CONV_PARTITIONS) { FloatArray(CONV_FFT_N) }
    private var fdlHead = 0

    private val convFftRe = FloatArray(CONV_FFT_N)
    private val convFftIm = FloatArray(CONV_FFT_N)
    private val convAccRe = FloatArray(CONV_FFT_N)
    private val convAccIm = FloatArray(CONV_FFT_N)

    // 5. Sample-Rate-Scaled Schroeder Reverb (4 damped combs + 2 all-pass diffusers per channel)
    private val combL1 = FloatArray(MAX_COMB_LEN)
    private val combL2 = FloatArray(MAX_COMB_LEN)
    private val combR1 = FloatArray(MAX_COMB_LEN)
    private val combR2 = FloatArray(MAX_COMB_LEN)
    private var cL1 = 0; private var cL2 = 0; private var cR1 = 0; private var cR2 = 0
    private var dampL1 = 0f; private var dampL2 = 0f; private var dampR1 = 0f; private var dampR2 = 0f

    private val apL1 = FloatArray(MAX_AP_LEN)
    private val apL2 = FloatArray(MAX_AP_LEN)
    private val apR1 = FloatArray(MAX_AP_LEN)
    private val apR2 = FloatArray(MAX_AP_LEN)
    private var apIdxL1 = 0; private var apIdxL2 = 0; private var apIdxR1 = 0; private var apIdxR2 = 0
    private var reverbBuffersDirty = false

    // 6. 5-Band Multiband Compressor (MBC) 4-crossover one-pole / cascaded states
    private val mbcLp1L = FloatArray(4)
    private val mbcLp1R = FloatArray(4)
    private val mbcLp2L = FloatArray(4)
    private val mbcLp2R = FloatArray(4)
    private val mbcEnv = FloatArray(5)

    // 7. 3-band Stereo Imager crossover states
    private var imgLowL = 0f; private var imgLowR = 0f
    private var imgMidL = 0f; private var imgMidR = 0f

    // 8. VHE+ dedicated early-reflection buffers & 4-stage feedback Phaser states
    private val vheDelayL = FloatArray(MAX_VHE_LEN)
    private val vheDelayR = FloatArray(MAX_VHE_LEN)
    private var vhePos = 0
    private var vheLpL = 0f
    private var vheLpR = 0f

    private val phStageL = FloatArray(4)
    private val phStageR = FloatArray(4)
    private var phPrevOutL = 0f
    private var phPrevOutR = 0f

    private var prevUseHaas = false
    private var prevUseVhe = false
    private var prevModFx = ModulationEffect.OFF

    // 9. DC-blocker & Cure Tech+ states
    private var dcPrevInL = 0f; private var dcPrevOutL = 0f
    private var dcPrevInR = 0f; private var dcPrevOutR = 0f
    private var crossLpL = 0f; private var crossLpR = 0f

    // 10. Smooth ramping & dynamics states
    private var masterFade = 1f
    private var smoothOutGain = 1f
    private var smoothPanL = 1f
    private var smoothPanR = 1f
    private var smoothRevWet = 0f
    private var smoothRevDry = 1f
    private var agcRmsSq = 0.02f
    private var agcSmoothGain = 1f
    private var fetEnvelope = 0f
    private var lfoPhase = 0.0
    private var robotPhase1 = 0.0
    private var robotPhase2 = 0.0

    // Additional runtime DSP state & convolver/exciter buffers
    private var prevConvolverEnabled = false
    private var lastLoadedConvolverId = ""
    private var subHarmLpL = 0f
    private var subHarmLpR = 0f
    private var exciterHpPrevInL = 0f
    private var exciterHpPrevOutL = 0f
    private var exciterHpPrevInR = 0f
    private var exciterHpPrevOutR = 0f

    // 11. Real 256-pt Radix-2 FFT Ring Buffer & Spectrum State
    private val fftRing = FloatArray(ANALYSIS_FFT_N)
    private var fftRingPos = 0
    private val analysisRe = FloatArray(ANALYSIS_FFT_N)
    private val analysisIm = FloatArray(ANALYSIS_FFT_N)
    private var bassMovingAvg = 0.08f
    private val smoothedBands = FloatArray(32)
    private var lastSnapshotNs = 0L

    private fun buildEmptyImpulse(): ImpulseKernel {
        val kL = FloatArray(BUILT_IN_TAPS).also { it[0] = 1f }
        val kR = FloatArray(BUILT_IN_TAPS).also { it[0] = 1f }
        return ImpulseKernel(
            id = "",
            sampleRate = 48000,
            timeL = kL,
            timeR = kR,
            timeLength = BUILT_IN_TAPS,
            usePartitionedFft = false,
            numPartitions = 0,
            specLRe = emptyArray(),
            specLIm = emptyArray(),
            specRRe = emptyArray(),
            specRIm = emptyArray()
        )
    }

    private fun clearConvolverFftState() {
        shortConvRingL.fill(0f); shortConvRingR.fill(0f); shortConvPos = 0
        convInBlockL.fill(0f); convInBlockR.fill(0f)
        convOutBlockL.fill(0f); convOutBlockR.fill(0f)
        convOverlapL.fill(0f); convOverlapR.fill(0f)
        convBlockPos = 0; fdlHead = 0
        for (p in 0 until MAX_CONV_PARTITIONS) {
            fdlLRe[p].fill(0f); fdlLIm[p].fill(0f)
            fdlRRe[p].fill(0f); fdlRIm[p].fill(0f)
        }
    }

    private fun clearModBuffers() {
        delayBufL.fill(0f); delayBufR.fill(0f); delayWritePos = 0
        phStageL.fill(0f); phStageR.fill(0f); phPrevOutL = 0f; phPrevOutR = 0f
    }

    private fun clearHaasBuffers() {
        haasBufL.fill(0f); haasBufR.fill(0f); haasWritePos = 0
        haasCrossLpL = 0f; haasCrossLpR = 0f
    }

    private fun clearVheBuffers() {
        vheDelayL.fill(0f); vheDelayR.fill(0f); vhePos = 0
        vheLpL = 0f; vheLpR = 0f
    }

    fun resetStates() {
        eqZ1L.fill(0f); eqZ2L.fill(0f); eqZ1R.fill(0f); eqZ2R.fill(0f); eqEnv.fill(0f)
        dynBandLp.fill(0f)
        ovZ1L.fill(0f); ovZ2L.fill(0f); ovZ1R.fill(0f); ovZ2R.fill(0f)
        clearModBuffers()
        clearHaasBuffers()
        clearVheBuffers()
        clearConvolverFftState()
        clearReverbBuffers()
        mbcLp1L.fill(0f); mbcLp1R.fill(0f); mbcLp2L.fill(0f); mbcLp2R.fill(0f); mbcEnv.fill(0f)
        imgLowL = 0f; imgLowR = 0f; imgMidL = 0f; imgMidR = 0f
        dcPrevInL = 0f; dcPrevOutL = 0f; dcPrevInR = 0f; dcPrevOutR = 0f
        crossLpL = 0f; crossLpR = 0f
        subHarmLpL = 0f; subHarmLpR = 0f
        exciterHpPrevInL = 0f; exciterHpPrevOutL = 0f
        exciterHpPrevInR = 0f; exciterHpPrevOutR = 0f
        agcRmsSq = 0.02f; agcSmoothGain = 1f; fetEnvelope = 0f
        fftRing.fill(0f); fftRingPos = 0
        prevUseHaas = false; prevUseVhe = false; prevModFx = ModulationEffect.OFF
    }

    private fun clearReverbBuffers() {
        combL1.fill(0f); combL2.fill(0f); combR1.fill(0f); combR2.fill(0f)
        cL1 = 0; cL2 = 0; cR1 = 0; cR2 = 0
        dampL1 = 0f; dampL2 = 0f; dampR1 = 0f; dampR2 = 0f
        apL1.fill(0f); apL2.fill(0f); apR1.fill(0f); apR2.fill(0f)
        apIdxL1 = 0; apIdxL2 = 0; apIdxR1 = 0; apIdxR2 = 0
        reverbBuffersDirty = false
    }

    /**
     * Loads a custom full-length (.irs / .wav) impulse into the Partitioned FFT Overlap-Add engine.
     */
    fun loadCustomImpulse(id: String, leftIr: FloatArray, rightIr: FloatArray) {
        val len = minOf(maxOf(leftIr.size, rightIr.size), MAX_IR_SAMPLES).coerceAtLeast(1)
        val normL = FloatArray(len) { idx -> leftIr.getOrElse(idx) { 0f }.let { if (it.isFinite()) it else 0f } }
        val normR = FloatArray(len) { idx -> rightIr.getOrElse(idx) { 0f }.let { if (it.isFinite()) it else 0f } }

        // Normalize total RMS/L1 energy safely so heavy cathedral IRs don't clip
        var l1L = 0.0
        var l1R = 0.0
        for (i in 0 until len) {
            l1L += abs(normL[i].toDouble())
            l1R += abs(normR[i].toDouble())
        }
        val maxEnergy = maxOf(l1L, l1R, 1e-6)
        val targetScale = if (maxEnergy > 2.2) (1.6 / sqrt(maxEnergy)).toFloat().coerceAtMost(1f) else 1f
        for (i in 0 until len) {
            normL[i] *= targetScale
            normR[i] *= targetScale
        }

        val numParts = ((len + CONV_BLOCK - 1) / CONV_BLOCK).coerceIn(1, MAX_CONV_PARTITIONS)
        val specLRe = Array(numParts) { FloatArray(CONV_FFT_N) }
        val specLIm = Array(numParts) { FloatArray(CONV_FFT_N) }
        val specRRe = Array(numParts) { FloatArray(CONV_FFT_N) }
        val specRIm = Array(numParts) { FloatArray(CONV_FFT_N) }

        val tmpRe = FloatArray(CONV_FFT_N)
        val tmpIm = FloatArray(CONV_FFT_N)
        for (p in 0 until numParts) {
            val offset = p * CONV_BLOCK
            tmpRe.fill(0f); tmpIm.fill(0f)
            val count = minOf(CONV_BLOCK, len - offset)
            for (k in 0 until count) tmpRe[k] = normL[offset + k]
            fftRadix2(tmpRe, tmpIm, CONV_FFT_N, inverse = false)
            tmpRe.copyInto(specLRe[p])
            tmpIm.copyInto(specLIm[p])

            tmpRe.fill(0f); tmpIm.fill(0f)
            for (k in 0 until count) tmpRe[k] = normR[offset + k]
            fftRadix2(tmpRe, tmpIm, CONV_FFT_N, inverse = false)
            tmpRe.copyInto(specRRe[p])
            tmpIm.copyInto(specRIm[p])
        }

        val kernel = ImpulseKernel(
            id = id,
            sampleRate = 48000,
            timeL = normL,
            timeR = normR,
            timeLength = len,
            usePartitionedFft = true,
            numPartitions = numParts,
            specLRe = specLRe,
            specLIm = specLIm,
            specRRe = specRRe,
            specRIm = specRIm
        )
        customImpulses[id] = kernel
        activeImpulse = kernel
    }

    fun removeCustomImpulse(id: String) {
        customImpulses.remove(id)
        if (activeImpulse.id == id) {
            activeImpulse = buildEmptyImpulse()
        }
    }

    fun ensureBuiltInImpulse(convolverId: String, sampleRate: Int = 48000) {
        customImpulses[convolverId]?.let { cached ->
            activeImpulse = cached
            return
        }
        val current = activeImpulse
        if (current.id == convolverId && (!current.usePartitionedFft && current.sampleRate == sampleRate)) {
            return
        }

        val srScale = (sampleRate / 48000.0).coerceIn(0.5, 4.0)
        fun tapIdx(base48k: Int): Int = (base48k * srScale).toInt().coerceIn(1, BUILT_IN_TAPS - 1)

        val kL = FloatArray(BUILT_IN_TAPS)
        val kR = FloatArray(BUILT_IN_TAPS)
        kL[0] = 1f
        kR[0] = 1f

        when (convolverId) {
            "irs_studer_tape" -> {
                kL[tapIdx(1)] = 0.22f; kL[tapIdx(2)] = 0.10f; kL[tapIdx(3)] = -0.03f
                kR[tapIdx(1)] = 0.21f; kR[tapIdx(2)] = 0.09f; kR[tapIdx(3)] = -0.03f
            }
            "irs_neve_1073" -> {
                kL[tapIdx(1)] = 0.16f; kL[tapIdx(2)] = -0.08f; kL[tapIdx(4)] = 0.06f; kL[tapIdx(7)] = -0.025f
                kR[tapIdx(1)] = 0.17f; kR[tapIdx(2)] = -0.07f; kR[tapIdx(4)] = 0.05f; kR[tapIdx(7)] = -0.025f
            }
            "irs_dolby_hall" -> {
                val stride = tapIdx(5).coerceAtLeast(2)
                for (i in tapIdx(4) until BUILT_IN_TAPS step stride) {
                    val decay = exp(-i / (18.0 * srScale)).toFloat() * 0.22f
                    kL[i] = decay * if ((i / stride) % 2 == 0) 1f else -0.8f
                    kR[(i + 2).coerceAtMost(BUILT_IN_TAPS - 1)] = decay * if ((i / stride) % 2 == 0) -0.8f else 1f
                }
            }
            "irs_tube_warmth" -> {
                kL[tapIdx(1)] = 0.26f; kL[tapIdx(2)] = 0.13f; kL[tapIdx(3)] = 0.05f
                kR[tapIdx(1)] = 0.26f; kR[tapIdx(2)] = 0.13f; kR[tapIdx(3)] = 0.05f
            }
            "irs_nearfield" -> {
                kL[tapIdx(1)] = -0.06f; kL[tapIdx(5)] = 0.11f; kL[tapIdx(11)] = -0.045f
                kR[tapIdx(1)] = -0.06f; kR[tapIdx(6)] = 0.10f; kR[tapIdx(12)] = -0.045f
            }
            else -> {
                val stride = tapIdx(4).coerceAtLeast(2)
                for (i in tapIdx(3) until BUILT_IN_TAPS step stride) {
                    val decay = exp(-i / (22.0 * srScale)).toFloat() * 0.24f
                    kL[i] = decay
                    kR[(i + 1).coerceAtMost(BUILT_IN_TAPS - 1)] = -decay * 0.9f
                }
            }
        }

        activeImpulse = ImpulseKernel(
            id = convolverId,
            sampleRate = sampleRate,
            timeL = normalizeShortKernel(kL),
            timeR = normalizeShortKernel(kR),
            timeLength = BUILT_IN_TAPS,
            usePartitionedFft = false,
            numPartitions = 0,
            specLRe = emptyArray(),
            specLIm = emptyArray(),
            specRRe = emptyArray(),
            specRIm = emptyArray()
        )
    }

    private fun normalizeShortKernel(raw: FloatArray): FloatArray {
        val out = FloatArray(BUILT_IN_TAPS)
        var energy = 0f
        for (i in 0 until BUILT_IN_TAPS) {
            out[i] = raw[i]
            energy += abs(raw[i])
        }
        val scale = if (energy > 1.18f) 1.08f / energy else 1f
        for (i in 0 until BUILT_IN_TAPS) out[i] *= scale
        return out
    }

    /**
     * Recomputes User Multi-Band EQ (10/15/20/25/31 bands) and Tonal Overlay (10 bands).
     * Clears filter delay states whenever a band returns to unity so re-enabling never clicks.
     */
    private fun updateBiquadBanks(
        config: DspConfig,
        sampleRate: Int,
        ddcCurve10: List<Float>?,
        isSpeakerRoute: Boolean
    ): Float {
        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        val freqs = config.eqMode.frequenciesHz
        val bandCount = freqs.size.coerceIn(1, MAX_EQ_BANDS)
        val qFactor = when (config.eqMode) {
            EqMode.FIR_10, EqMode.DYNAMIC_10 -> 1.41
            EqMode.IIR_15 -> 2.05
            EqMode.GRAPHIC_20 -> 2.70
            EqMode.IIR_25 -> 3.35
            EqMode.ISO_31 -> 4.20
        }

        val eqRateOrModeChanged = (lastEqSampleRate != sampleRate || lastEqBandCount != bandCount)
        if (eqRateOrModeChanged) {
            lastEqSampleRate = sampleRate
            lastEqBandCount = bandCount
            lastEqGains.fill(Float.NaN)
            for (b in bandCount until MAX_EQ_BANDS) {
                eqActive[b] = false
                eqZ1L[b] = 0f; eqZ2L[b] = 0f; eqZ1R[b] = 0f; eqZ2R[b] = 0f
            }
        }

        var posSum = 0f
        var posWeightCount = 0

        // A. Direct Multi-Band User EQ (10 / 15 / 20 / 25 / 31 bands) scaled by presetIntensity
        val eqMult = config.presetIntensity.gainMultiplier
        for (i in 0 until bandCount) {
            val rawGain = (config.bandGains.getOrElse(i) { 0f }.coerceIn(EqBands.MIN_DB, EqBands.MAX_DB) * eqMult)
                .coerceIn(EqBands.DSP_MIN_DB, EqBands.DSP_MAX_DB)
            // When Dynamic EQ is active, modulate band gain downward when band energy crosses threshold
            val effectiveGain = if (config.eqMode.isDynamic && i < config.dynamicEqBands.size) {
                val dyn = config.dynamicEqBands[i]
                val envDb = 20.0 * log10(eqEnv[i].coerceAtLeast(1e-5f).toDouble())
                val overDb = (envDb - dyn.thresholdDb).coerceAtLeast(0.0).toFloat()
                if (overDb > 0f) (rawGain - overDb * 0.45f).coerceIn(EqBands.DSP_MIN_DB, EqBands.DSP_MAX_DB) else rawGain
            } else rawGain

            if (effectiveGain > 0f) posSum += effectiveGain
            posWeightCount++

            if (eqRateOrModeChanged || lastEqGains[i].isNaN() || abs(effectiveGain - lastEqGains[i]) >= 0.05f) {
                lastEqGains[i] = effectiveGain
                if (abs(effectiveGain) < 0.06f) {
                    eqActive[i] = false
                    eqB0[i] = 1f; eqB1[i] = 0f; eqB2[i] = 0f; eqA1[i] = 0f; eqA2[i] = 0f
                    eqZ1L[i] = 0f; eqZ2L[i] = 0f; eqZ1R[i] = 0f; eqZ2R[i] = 0f
                } else {
                    computePeakingBiquad(
                        hz = freqs[i].toDouble(),
                        gainDb = effectiveGain.toDouble(),
                        q = qFactor,
                        sampleRate = sr,
                        idx = i,
                        b0Arr = eqB0, b1Arr = eqB1, b2Arr = eqB2, a1Arr = eqA1, a2Arr = eqA2
                    )
                    eqActive[i] = true
                }
            }
        }

        // B. 10-Band Tonal Overlay (DDC + Bass + Clarity + VSE + Dynamic System + Enhancers + Speaker + Cure HF)
        val ce = config.classicEnhancers
        val ovRateChanged = (lastOvSampleRate != sampleRate)
        if (ovRateChanged) {
            lastOvSampleRate = sampleRate
            lastOvGains.fill(Float.NaN)
        }

        for (i in 0 until OVERLAY_BANDS) {
            val hz = OVERLAY_FREQS[i].toDouble()
            var g = 0f

            if (config.ddcEnabled && ddcCurve10 != null && i < ddcCurve10.size) {
                g += ddcCurve10[i] * config.ddcIntensity.gainMultiplier
            }

            if (config.bassEnabled && config.bassStrength > 0) {
                val factor = config.bassStrength / 100f
                val targetHz = config.bassFrequencyHz.toDouble()
                val distOctaves = abs(ln(hz / targetHz) / ln(2.0))
                if (distOctaves < 1.65) {
                    val weight = (1.0 - distOctaves / 1.65).toFloat()
                    val modeBoost = when (config.bassMode) {
                        BassMode.NATURAL -> 5.5f
                        BassMode.PURE_BASS_PLUS -> 7.8f
                        BassMode.SUBWOOFER -> if (hz <= targetHz * 1.25) 10.2f else 4.2f
                    }
                    g += weight * modeBoost * factor * config.bassIntensity.gainMultiplier
                }
            }

            if (config.clarityEnabled && config.clarityBoost > 0) {
                val factor = (config.clarityBoost / 100f) * config.clarityIntensity.gainMultiplier
                g += when (config.clarityMode) {
                    ClarityMode.NATURAL -> when {
                        hz in 1800.0..6500.0 -> 6.2f * factor
                        hz > 6500.0 -> 3.8f * factor
                        else -> 0f
                    }
                    ClarityMode.OZONE_PLUS -> when {
                        hz in 220.0..420.0 -> -1.6f * factor
                        hz >= 3000.0 -> 7.8f * factor
                        else -> 0f
                    }
                    ClarityMode.XHIFI -> when {
                        hz >= 6000.0 -> 9.0f * factor
                        hz >= 2500.0 -> 4.2f * factor
                        else -> 0f
                    }
                }
            }

            if (config.vseEnabled && config.vseStrength > 0 && hz >= 5000.0) {
                val vseFactor = config.vseStrength / 100f
                val slope = ((hz - 5000.0) / 11000.0).coerceIn(0.25, 1.0).toFloat()
                g += 6.8f * vseFactor * slope * config.vseIntensity.gainMultiplier
            }

            if (config.dynamicSystemEnabled) {
                val dev = config.dynamicSystemDevice
                val dynMult = config.dynamicSystemIntensity.gainMultiplier
                val dynFactor = (0.45f + (config.dynamicBassPct / 100f) * 0.75f) * dynMult
                if (hz <= 140.0) g += dev.lowBoostDb * dynFactor
                if (hz >= 4000.0) g += dev.highLiftDb * 0.90f * dynMult
            }

            if (ce.xBassEnabled && hz <= 130.0) {
                g += 4.6f * 1.35f * (ce.xBassLevel / 100f) * ce.xBassIntensity.gainMultiplier
            }
            if (ce.bbeEnabled && (hz in 75.0..160.0 || hz >= 3200.0)) {
                g += 3.6f * 1.35f * (ce.bbeLevel / 100f) * ce.bbeIntensity.gainMultiplier
            }
            if (ce.crystalizerEnabled && (hz <= 90.0 || hz >= 4500.0)) {
                g += 4.0f * 1.35f * (ce.crystalizerLevel / 100f) * ce.crystalizerIntensity.gainMultiplier
            }
            if (ce.am3dEnabled && (hz <= 115.0 || hz in 2000.0..8500.0)) {
                g += 3.2f * 1.35f * (ce.am3dLevel / 100f) * ce.am3dIntensity.gainMultiplier
            }
            if (ce.bongioviDpsEnabled) {
                val b = (ce.bongioviLevel / 100f) * 1.35f * ce.bongioviIntensity.gainMultiplier
                g += when {
                    hz <= 105.0 -> 3.6f * b
                    hz in 1200.0..5000.0 -> 2.8f * b
                    hz >= 8000.0 -> 3.8f * b
                    else -> 0f
                }
            }

            if (config.speakerOptimizationEnabled && isSpeakerRoute) {
                val spkMult = config.speakerOptIntensity.gainMultiplier
                g += when {
                    hz <= 60.0 -> -2.5f * spkMult
                    hz in 100.0..220.0 -> 2.6f * spkMult
                    hz in 2000.0..6000.0 -> 3.2f * spkMult
                    else -> 0.5f * spkMult
                }
            }

            if (config.cureTechEnabled && hz >= 4000.0) {
                g += config.cureTechLevel.hfRollDb
            }

            val clampedG = g.coerceIn(EqBands.DSP_MIN_DB, EqBands.DSP_MAX_DB)
            if (clampedG > 0f) posSum += clampedG

            if (ovRateChanged || lastOvGains[i].isNaN() || abs(clampedG - lastOvGains[i]) >= 0.05f) {
                lastOvGains[i] = clampedG
                if (abs(clampedG) < 0.06f) {
                    ovActive[i] = false
                    ovB0[i] = 1f; ovB1[i] = 0f; ovB2[i] = 0f; ovA1[i] = 0f; ovA2[i] = 0f
                    ovZ1L[i] = 0f; ovZ2L[i] = 0f; ovZ1R[i] = 0f; ovZ2R[i] = 0f
                } else {
                    computePeakingBiquad(
                        hz = hz,
                        gainDb = clampedG.toDouble(),
                        q = 1.41,
                        sampleRate = sr,
                        idx = i,
                        b0Arr = ovB0, b1Arr = ovB1, b2Arr = ovB2, a1Arr = ovA1, a2Arr = ovA2
                    )
                    ovActive[i] = true
                }
            }
        }

        val totalBands = (posWeightCount + OVERLAY_BANDS).coerceAtLeast(1)
        return posSum / totalBands
    }

    private fun refreshDynamicEqCoeffs(config: DspConfig, sampleRate: Int) {
        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        val freqs = config.eqMode.frequenciesHz
        val bandCount = freqs.size.coerceIn(1, 10)
        val eqMult = config.presetIntensity.gainMultiplier
        for (i in 0 until bandCount) {
            val rawGain = (config.bandGains.getOrElse(i) { 0f }.coerceIn(EqBands.MIN_DB, EqBands.MAX_DB) * eqMult)
                .coerceIn(EqBands.DSP_MIN_DB, EqBands.DSP_MAX_DB)
            val dyn = config.dynamicEqBands.getOrNull(i) ?: DynamicEqBandParams()
            val envDb = 20.0 * log10(eqEnv[i].coerceAtLeast(1e-5f).toDouble())
            val overDb = (envDb - dyn.thresholdDb).coerceAtLeast(0.0).toFloat()
            val effectiveGain = if (overDb > 0f) {
                (rawGain - overDb * 0.45f).coerceIn(EqBands.DSP_MIN_DB, EqBands.DSP_MAX_DB)
            } else rawGain

            if (lastEqGains[i].isNaN() || abs(effectiveGain - lastEqGains[i]) >= 0.05f) {
                lastEqGains[i] = effectiveGain
                if (abs(effectiveGain) < 0.06f) {
                    eqActive[i] = false
                    eqB0[i] = 1f; eqB1[i] = 0f; eqB2[i] = 0f; eqA1[i] = 0f; eqA2[i] = 0f
                    eqZ1L[i] = 0f; eqZ2L[i] = 0f; eqZ1R[i] = 0f; eqZ2R[i] = 0f
                } else {
                    computePeakingBiquad(
                        hz = freqs[i].toDouble(),
                        gainDb = effectiveGain.toDouble(),
                        q = 1.41,
                        sampleRate = sr,
                        idx = i,
                        b0Arr = eqB0, b1Arr = eqB1, b2Arr = eqB2, a1Arr = eqA1, a2Arr = eqA2
                    )
                    eqActive[i] = true
                }
            }
        }
    }

    private fun computePeakingBiquad(
        hz: Double,
        gainDb: Double,
        q: Double,
        sampleRate: Double,
        idx: Int,
        b0Arr: FloatArray,
        b1Arr: FloatArray,
        b2Arr: FloatArray,
        a1Arr: FloatArray,
        a2Arr: FloatArray
    ) {
        val safeFreq = hz.coerceAtMost(sampleRate * 0.44)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * safeFreq / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        val a0 = 1.0 + alpha / a
        b0Arr[idx] = ((1.0 + alpha * a) / a0).toFloat()
        b1Arr[idx] = ((-2.0 * cosW0) / a0).toFloat()
        b2Arr[idx] = ((1.0 - alpha * a) / a0).toFloat()
        a1Arr[idx] = ((-2.0 * cosW0) / a0).toFloat()
        a2Arr[idx] = ((1.0 - alpha / a) / a0).toFloat()
    }

    /**
     * Processes stereo 32-bit floating-point PCM in-place with zero heap allocations.
     * Returns a real 256-pt FFT AudioFrameAnalysis snapshot at ~30 Hz (null on intermediate buffers).
     */
    fun processStereoFloat(
        pcm: FloatArray,
        frames: Int,
        sampleRate: Int,
        config: DspConfig,
        ddcCurve10: List<Float>? = null,
        isSpeakerRoute: Boolean = false
    ): AudioFrameAnalysis? {
        // Fix Bug #5: flush FDL & ring buffers cleanly whenever convolver toggles or impulse changes
        if (!config.convolverEnabled && prevConvolverEnabled) {
            clearConvolverFftState()
        }
        prevConvolverEnabled = config.convolverEnabled
        if (config.convolverEnabled && activeImpulse.id != config.selectedConvolverId) {
            ensureBuiltInImpulse(config.selectedConvolverId, sampleRate)
            clearConvolverFftState()
        }
        if (lastLoadedConvolverId != activeImpulse.id) {
            clearConvolverFftState()
            lastLoadedConvolverId = activeImpulse.id
        }
        if (config.modulationEffect != prevModFx) {
            clearModBuffers()
            prevModFx = config.modulationEffect
        }
        if (!config.differentialSurroundEnabled && prevUseHaas) {
            clearHaasBuffers()
        }
        prevUseHaas = config.differentialSurroundEnabled
        if (!config.vheEnabled && prevUseVhe) {
            clearVheBuffers()
        }
        prevUseVhe = config.vheEnabled

        val avgPosBoostDb = updateBiquadBanks(config, sampleRate, ddcCurve10, isSpeakerRoute)

        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        val srScale = (sr / 44100.0).toFloat()
        val targetMaster = if (config.masterEnabled) 1f else 0f
        val rampStep = (1.0 / (sr * 0.010)).toFloat().coerceIn(0.0002f, 0.015f)

        val dcCoeff = (1.0 - (2.0 * PI * 7.0 / sr)).toFloat().coerceIn(0.990f, 0.9999f)
        val imgLowCoeff = (1.0 - exp(-2.0 * PI * 220.0 / sr)).toFloat().coerceIn(0.003f, 0.18f)
        val imgMidCoeff = (1.0 - exp(-2.0 * PI * 2600.0 / sr)).toFloat().coerceIn(0.02f, 0.55f)
        val crossLpCoeff = (1.0 - exp(-2.0 * PI * 700.0 / sr)).toFloat().coerceIn(0.008f, 0.25f)

        // Linkwitz-Riley / cascaded 5-band MBC crossover coefficients (90, 280, 1200, 4500 Hz)
        val useMbc = config.mbcEnabled
        val mbcCut0 = (1.0 - exp(-2.0 * PI * 90.0 / sr)).toFloat().coerceIn(0.001f, 0.45f)
        val mbcCut1 = (1.0 - exp(-2.0 * PI * 280.0 / sr)).toFloat().coerceIn(0.002f, 0.55f)
        val mbcCut2 = (1.0 - exp(-2.0 * PI * 1200.0 / sr)).toFloat().coerceIn(0.01f, 0.70f)
        val mbcCut3 = (1.0 - exp(-2.0 * PI * 4500.0 / sr)).toFloat().coerceIn(0.03f, 0.85f)
        val mbcEnvCoeff = exp(-1.0 / (sr * 0.025)).toFloat()

        val eqBandCount = config.eqMode.bandCount.coerceIn(1, MAX_EQ_BANDS)
        val isDynEq = config.eqMode.isDynamic
        if (isDynEq) {
            val freqs = config.eqMode.frequenciesHz
            val dynCount = freqs.size.coerceAtMost(10)
            for (b in 0 until dynCount) {
                dynBandCutCoeff[b] = (1.0 - exp(-2.0 * PI * freqs[b].toDouble() / sr)).toFloat().coerceIn(0.0005f, 0.98f)
                val dyn = config.dynamicEqBands.getOrNull(b) ?: DynamicEqBandParams()
                dynAtkCoeff[b] = exp(-1.0 / (sr * (dyn.attackMs.coerceAtLeast(0.5f) / 1000.0))).toFloat()
                dynRelCoeff[b] = exp(-1.0 / (sr * (dyn.releaseMs.coerceAtLeast(5f) / 1000.0))).toFloat()
            }
        }

        val fet = config.fetCompressor
        val (fetThreshOff, fetRatioScale, fetMkScale) = when (config.fetIntensity) {
            EffectIntensity.SLIGHT -> Triple(4.0f, 0.75f, 0.60f)
            EffectIntensity.MODERATE -> Triple(0.0f, 1.0f, 1.15f)
            EffectIntensity.EXTREME -> Triple(-6.0f, 1.45f, 1.55f)
        }
        val fetThreshLin = 10.0.pow((fet.thresholdDb + fetThreshOff) / 20.0).toFloat()
        val fetRatioEff = (1.0f + (fet.ratio.coerceAtLeast(1.0f) - 1.0f) * fetRatioScale).coerceIn(1.1f, 16.0f)
        val fetAttackCoeff = exp(-1.0 / (sr * (fet.attackMs.coerceAtLeast(0.5f) / 1000.0))).toFloat()
        val fetReleaseCoeff = exp(-1.0 / (sr * (fet.releaseMs.coerceAtLeast(5f) / 1000.0))).toFloat()
        val fetMakeup = 10.0.pow((fet.makeupGainDb * fetMkScale) / 20.0).toFloat()

        val haasDelaySamplesF = ((config.differentialDelayMs.coerceIn(1, 20) / 1000.0) * sr)
            .toFloat()
            .coerceIn(1f, (MAX_DELAY_SAMPLES - 3).toFloat())
        val haasWet = when (config.differentialIntensity) {
            EffectIntensity.SLIGHT -> 0.52f
            EffectIntensity.MODERATE -> 0.78f
            EffectIntensity.EXTREME -> 1.00f
        }
        val haasCrossAmt = when (config.differentialIntensity) {
            EffectIntensity.SLIGHT -> 0.08f
            EffectIntensity.MODERATE -> 0.14f
            EffectIntensity.EXTREME -> 0.22f
        }

        val lfoFreq = 0.25 + (config.modulationRate / 100.0) * 4.2
        val lfoInc = (2.0 * PI * lfoFreq) / sr
        val modDepth = ((config.modulationDepth / 100f) * config.modulationIntensity.wetMultiplier).coerceIn(0f, 1.35f)
        val crossCh = (config.convolverCrossChannelPct / 100f).coerceIn(0f, 1f)
        val convWet = when (config.convolverIntensity) {
            EffectIntensity.SLIGHT -> 0.48f
            EffectIntensity.MODERATE -> 0.88f
            EffectIntensity.EXTREME -> 1.0f
        }
        val convExtremeDrive = if (config.convolverIntensity == EffectIntensity.EXTREME) 1.22f else 1.0f

        // True Freeverb-scale room/hall comb lengths (RT60 ~0.45s Small Room -> ~3.0s Large Hall @ Moderate)
        val (spaceScale, baseSpaceFb) = when (config.reverbSpace) {
            ReverbSpace.SMALL_ROOM -> 0.68f to 0.66f
            ReverbSpace.MEDIUM_ROOM -> 0.96f to 0.72f
            ReverbSpace.MEDIUM_HALL -> 1.30f to 0.78f
            ReverbSpace.LARGE_HALL -> 1.72f to 0.82f
            ReverbSpace.PLATE_STUDIO -> 0.92f to 0.80f
            ReverbSpace.NONE -> 0.68f to 0.60f
        }
        val lenL1 = (1116 * srScale * spaceScale).toInt().coerceIn(96, MAX_COMB_LEN - 1)
        val lenL2 = (1356 * srScale * spaceScale).toInt().coerceIn(96, MAX_COMB_LEN - 1)
        val lenR1 = (1188 * srScale * spaceScale).toInt().coerceIn(96, MAX_COMB_LEN - 1)
        val lenR2 = (1422 * srScale * spaceScale).toInt().coerceIn(96, MAX_COMB_LEN - 1)
        val lenAp1 = (341 * srScale * spaceScale).toInt().coerceIn(48, MAX_AP_LEN - 1)
        val lenAp2 = (556 * srScale * spaceScale).toInt().coerceIn(48, MAX_AP_LEN - 1)

        val revMult = config.reverbIntensity.wetMultiplier
        val revFeedback = (baseSpaceFb + (config.reverbRoomSize / 100f) * 0.14f * revMult.coerceAtMost(1.25f))
            .coerceIn(0.45f, 0.94f)
        val revDamp = ((config.reverbDamping / 100f) * 0.58f * if (config.reverbSpace == ReverbSpace.PLATE_STUDIO) 0.50f else 1f)
            .coerceIn(0.02f, 0.80f)
        // Fix: 0% soundField = mono (0.50), 100% = full stereo (1.00)
        val revFieldSpread = 0.50f + (config.reverbSoundField / 100f) * 0.50f
        val targetRevWet = if (config.reverbEnabled && config.reverbSpace != ReverbSpace.NONE) {
            ((config.reverbWetSignal / 100f) * 0.78f * revMult).coerceIn(0f, 0.95f)
        } else 0f
        val targetRevDry = if (config.reverbEnabled) (config.reverbDrySignal / 100f).coerceIn(0.25f, 1.0f) else 1f

        // Clear stale reverb tails once fade-out completes
        if (targetRevWet == 0f && smoothRevWet <= 0.0005f && reverbBuffersDirty) {
            clearReverbBuffers()
        }

        // Sub-harmonic bass synthesizer + HF harmonic exciter
        val bassSubHarmAmt = if (config.bassEnabled && config.bassStrength > 0) {
            val modeScale = when (config.bassMode) {
                BassMode.NATURAL -> 0.08f
                BassMode.PURE_BASS_PLUS -> 0.16f
                BassMode.SUBWOOFER -> 0.28f
            }
            modeScale * (config.bassStrength / 100f) * config.bassIntensity.wetMultiplier
        } else 0f
        val subLpCoeff = (1.0 - exp(-2.0 * PI * (config.bassFrequencyHz * 1.4) / sr)).toFloat().coerceIn(0.002f, 0.15f)

        val hfExciterAmt = (
            (if (config.clarityEnabled) (config.clarityBoost / 100f) * 0.14f * config.clarityIntensity.wetMultiplier else 0f) +
                (if (config.vseEnabled) (config.vseStrength / 100f) * 0.12f * config.vseIntensity.wetMultiplier else 0f)
            ).coerceIn(0f, 0.42f)
        val hpCoeff = (1.0 - exp(-2.0 * PI * 3200.0 / sr)).toFloat().coerceIn(0.05f, 0.75f)

        // Master Gate Output Gain + gentle headroom (only engages above +6 dB average boost)
        val gateBoostDb = when (config.masterGateIntensity) {
            EffectIntensity.SLIGHT -> 0f
            EffectIntensity.MODERATE -> 1.0f
            EffectIntensity.EXTREME -> 2.8f
        }
        val explicitGainDb = (if (config.loudnessEnabled) config.outputGainDb else 0f) + gateBoostDb
        val gentleHeadroomDb = if (config.autoHeadroomProtection && avgPosBoostDb > 6.0f) {
            -((avgPosBoostDb - 6.0f) * 0.30f).coerceIn(0f, 1.8f)
        } else 0f
        val targetOutGain = 10.0.pow((explicitGainDb + gentleHeadroomDb).coerceIn(-12f, 12f) / 20.0).toFloat()

        // L/R Channel Pan
        val pan = config.channelPan.coerceIn(-1f, 1f)
        val targetPanL = if (pan > 0f) 1f - pan * 0.88f else 1f
        val targetPanR = if (pan < 0f) 1f + pan * 0.88f else 1f

        // True-RMS Noise-Gated AGC + LUFS parameters (full 1..16x gain honored!)
        val useAgc = config.agcEnabled
        val agcTargetRms = 10.0.pow(((config.targetLufs + 2f).coerceIn(-18f, -6f)) / 20.0).toFloat()
        val agcMaxLin = config.agcMaxGainX.coerceIn(1, 16).toFloat()
        val agcStrength = config.agcStrength.factor
        val agcEnvCoeff = exp(-1.0 / (sr * 0.085)).toFloat()
        val agcGainAttackCoeff = exp(-1.0 / (sr * 0.015)).toFloat()
        val agcGainReleaseCoeff = exp(-1.0 / (sr * 0.250)).toFloat()
        val agcGateFloorSq = 0.00316f * 0.00316f // -50 dBFS noise gate

        // Limiter ceiling + C1 continuous soft knee
        val ceilingDb = when {
            config.agcEnabled && config.limiterEnabled -> minOf(config.limiterThresholdDb, config.agcMaxOutputDb)
            config.agcEnabled -> config.agcMaxOutputDb
            config.limiterEnabled -> config.limiterThresholdDb
            config.autoHeadroomProtection -> -0.5f
            else -> -0.1f
        }.coerceIn(-12f, -0.1f)
        val ceilingLin = 10.0.pow(ceilingDb / 20.0).toFloat()
        val limiterKnee = ceilingLin * 0.84f
        val limiterSoftSpan = (ceilingLin - limiterKnee).coerceAtLeast(1e-4f)

        val useConv = config.convolverEnabled
        val useTube = config.tube6n1jEnabled
        val (tubeDrive, tubeAsym, tubeMakeup) = when (config.tube6n1jIntensity) {
            EffectIntensity.SLIGHT -> Triple(1.9f, 0.25f, 1.08f)
            EffectIntensity.MODERATE -> Triple(3.2f, 0.55f, 1.18f)
            EffectIntensity.EXTREME -> Triple(5.2f, 0.95f, 1.44f)
        }
        val tubeNorm = tubeDrive.toDouble().pow(0.88).toFloat()

        val useAnalogX = config.analogXEnabled
        val (axDrive, axMakeup) = when (config.analogXLevel) {
            AnalogXLevel.SLIGHT -> 1.8f to 1.06f
            AnalogXLevel.MODERATE -> 3.0f to 1.16f
            AnalogXLevel.EXTREME -> 4.8f to 1.38f
        }
        val axNorm = axDrive.toDouble().pow(0.88).toFloat()

        val useHaas = config.differentialSurroundEnabled
        val haasHpCoeff = (1.0 - exp(-2.0 * PI * 280.0 / sr)).toFloat().coerceIn(0.01f, 0.45f)
        val modFx = config.modulationEffect
        val useModDelay = modFx != ModulationEffect.OFF
        val useCure = config.cureTechEnabled
        val cureCf = config.cureTechLevel.crossfeed
        val useFet = fet.enabled
        val useLimiter = config.limiterEnabled || config.agcEnabled || config.autoHeadroomProtection

        // Spatial: Field Surround / X-Wide / BBE ViVA now COEXIST with 3-Band Stereo Imager
        val ce = config.classicEnhancers
        val surroundMult = config.surroundIntensity.wetMultiplier
        val combinedWidthPct = maxOf(
            if (config.virtualizerEnabled) (config.stereoWidth * surroundMult).toInt() else 0,
            if (ce.xWideEnabled) (ce.xWideLevel * ce.xWideIntensity.wetMultiplier).toInt() else 0,
            if (ce.bbeVivaEnabled) (ce.bbeVivaLevel * ce.bbeVivaIntensity.wetMultiplier).toInt() else 0
        ).coerceIn(0, 165)
        val widthFactor = if (combinedWidthPct > 0) (1.0f + (combinedWidthPct / 100f) * 1.15f).coerceAtMost(2.5f) else 1f
        val midGain = if (config.virtualizerEnabled) 1.0f + (config.midImageStrength / 100f) * 0.30f * surroundMult else 1f
        val useMidSide = (widthFactor != 1f || midGain != 1f)
        val use3BandImager = config.stereoImagerEnabled
        val imgMult = config.imagerIntensity.wetMultiplier
        val imgLowW = (mapWidth0To2(config.imagerLowWidth) * imgMult).coerceIn(0f, 2.6f)
        val imgMidW = (mapWidth0To2(config.imagerMidWidth) * imgMult).coerceIn(0f, 2.6f)
        val imgHighW = (mapWidth0To2(config.imagerHighWidth) * imgMult).coerceIn(0f, 2.8f)

        // VHE+ dedicated early-reflection room width parameters (high-passed >250 Hz)
        val useVhe = config.vheEnabled
        val vheHpCoeff = (1.0 - exp(-2.0 * PI * 250.0 / sr)).toFloat().coerceIn(0.01f, 0.40f)
        val vheLenL = ((6.5f + config.vheQuality.level * 1.6f) * sr * 0.001).toInt().coerceIn(24, MAX_VHE_LEN - 1)
        val vheLenR = ((9.2f + config.vheQuality.level * 1.9f) * sr * 0.001).toInt().coerceIn(24, MAX_VHE_LEN - 1)
        val vheMix = ((0.14f + config.vheQuality.level * 0.07f) * surroundMult).coerceIn(0.08f, 0.55f)

        val impulse = activeImpulse

        for (f in 0 until frames) {
            if (isDynEq && f > 0 && (f and 127) == 0) {
                refreshDynamicEqCoeffs(config, sampleRate)
            }

            val idx = f * 2
            val dryL = pcm[idx]
            val dryR = pcm[idx + 1]

            // Smooth click-free parameter transitions
            masterFade += (targetMaster - masterFade) * rampStep * 4f
            smoothOutGain += (targetOutGain - smoothOutGain) * rampStep * 2.5f
            smoothPanL += (targetPanL - smoothPanL) * rampStep * 2.5f
            smoothPanR += (targetPanR - smoothPanR) * rampStep * 2.5f
            smoothRevWet += (targetRevWet - smoothRevWet) * rampStep * 6f
            smoothRevDry += (targetRevDry - smoothRevDry) * rampStep * 6f

            var l = dryL
            var r = dryR

            if (masterFade > 0.001f) {
                // 1A. Multi-Band User EQ (10 / 15 / 20 / 25 / 31 bands)
                val dynMonoIn = (l + r) * 0.5f
                for (b in 0 until eqBandCount) {
                    if (isDynEq && b < 10) {
                        val prevLp = dynBandLp[b]
                        dynBandLp[b] = prevLp + dynBandCutCoeff[b] * (dynMonoIn - prevLp)
                        val bandEnergy = abs(if (b == 0) dynBandLp[b] else (dynBandLp[b] - dynBandLp[b - 1]))
                        val eCoeff = if (bandEnergy > eqEnv[b]) dynAtkCoeff[b] else dynRelCoeff[b]
                        eqEnv[b] = eCoeff * eqEnv[b] + (1f - eCoeff) * bandEnergy
                    }
                    if (eqActive[b]) {
                        val b0 = eqB0[b]; val b1 = eqB1[b]; val b2 = eqB2[b]
                        val a1 = eqA1[b]; val a2 = eqA2[b]

                        val outL = b0 * l + eqZ1L[b]
                        eqZ1L[b] = b1 * l - a1 * outL + eqZ2L[b]
                        eqZ2L[b] = b2 * l - a2 * outL
                        l = outL

                        val outR = b0 * r + eqZ1R[b]
                        eqZ1R[b] = b1 * r - a1 * outR + eqZ2R[b]
                        eqZ2R[b] = b2 * r - a2 * outR
                        r = outR
                    }
                }

                // 1B. 10-Band Tonal Overlay Stage (DDC + Bass + Clarity + VSE + Dynamic System + Enhancers)
                for (b in 0 until OVERLAY_BANDS) {
                    if (ovActive[b]) {
                        val b0 = ovB0[b]; val b1 = ovB1[b]; val b2 = ovB2[b]
                        val a1 = ovA1[b]; val a2 = ovA2[b]

                        val outL = b0 * l + ovZ1L[b]
                        ovZ1L[b] = b1 * l - a1 * outL + ovZ2L[b]
                        ovZ2L[b] = b2 * l - a2 * outL
                        l = outL

                        val outR = b0 * r + ovZ1R[b]
                        ovZ1R[b] = b1 * r - a1 * outR + ovZ2R[b]
                        ovZ2R[b] = b2 * r - a2 * outR
                        r = outR
                    }
                }

                // 1C. Sub-harmonic bass synthesizer (right after EQ/Overlay)
                if (bassSubHarmAmt > 0.001f) {
                    subHarmLpL += subLpCoeff * (l - subHarmLpL)
                    subHarmLpR += subLpCoeff * (r - subHarmLpR)
                    l += tanh((subHarmLpL * 2.4f).toDouble()).toFloat() * bassSubHarmAmt
                    r += tanh((subHarmLpR * 2.4f).toDouble()).toFloat() * bassSubHarmAmt
                }

                // 1D. High-frequency Clarity/VSE harmonic exciter
                if (hfExciterAmt > 0.001f) {
                    val hpL = (1f - hpCoeff) * (exciterHpPrevOutL + l - exciterHpPrevInL)
                    exciterHpPrevInL = l; exciterHpPrevOutL = hpL
                    val hpR = (1f - hpCoeff) * (exciterHpPrevOutR + r - exciterHpPrevInR)
                    exciterHpPrevInR = r; exciterHpPrevOutR = hpR
                    l += tanh((hpL * 2.5f).toDouble()).toFloat() * hfExciterAmt
                    r += tanh((hpR * 2.5f).toDouble()).toFloat() * hfExciterAmt
                }

                // 2. Convolver (Partitioned FFT Overlap-Add for real .irs/.wav OR short FIR for built-in)
                if (useConv) {
                    val wetConvL: Float
                    val wetConvR: Float
                    if (impulse.usePartitionedFft) {
                        convInBlockL[convBlockPos] = l
                        convInBlockR[convBlockPos] = r
                        val cOutL = convOutBlockL[convBlockPos]
                        val cOutR = convOutBlockR[convBlockPos]
                        convBlockPos++
                        if (convBlockPos >= CONV_BLOCK) {
                            processConvolverPartitionBlock(impulse)
                            convBlockPos = 0
                        }
                        wetConvL = cOutL * (1f - crossCh * 0.45f) + cOutR * (crossCh * 0.45f)
                        wetConvR = cOutR * (1f - crossCh * 0.45f) + cOutL * (crossCh * 0.45f)
                    } else {
                        val kL = impulse.timeL
                        val kR = impulse.timeR
                        shortConvRingL[shortConvPos] = l
                        shortConvRingR[shortConvPos] = r
                        var sumL = 0f
                        var sumR = 0f
                        var p = shortConvPos
                        for (t in 0 until BUILT_IN_TAPS) {
                            sumL += shortConvRingL[p] * kL[t]
                            sumR += shortConvRingR[p] * kR[t]
                            p = if (p == 0) BUILT_IN_TAPS - 1 else p - 1
                        }
                        shortConvPos = (shortConvPos + 1) % BUILT_IN_TAPS
                        wetConvL = sumL * (1f - crossCh * 0.45f) + sumR * (crossCh * 0.45f)
                        wetConvR = sumR * (1f - crossCh * 0.45f) + sumL * (crossCh * 0.45f)
                    }
                    l = l * (1f - convWet) + wetConvL * convWet * convExtremeDrive
                    r = r * (1f - convWet) + wetConvR * convWet * convExtremeDrive
                }

                // 3. Tube Simulator (6N1J) unity-referenced calibrated triode warmth
                if (useTube) {
                    l = (tanh((l * tubeDrive + tubeAsym * l * l).toDouble()).toFloat() / tubeNorm) * tubeMakeup
                    r = (tanh((r * tubeDrive + tubeAsym * r * r).toDouble()).toFloat() / tubeNorm) * tubeMakeup
                }

                // 4. AnalogX calibrated pure Class-A amplifier saturation
                if (useAnalogX) {
                    l = (tanh((l * axDrive).toDouble()).toFloat() / axNorm) * axMakeup
                    r = (tanh((r * axDrive).toDouble()).toFloat() / axNorm) * axMakeup
                }

                // 5A. Modulation FX (Resonant Flanger / Slow Chorus / 4-Stage Phaser / Robot)
                if (useModDelay) {
                    val rawL = l
                    val rawR = r
                    var fbInL = rawL
                    var fbInR = rawR

                    val lfo = sin(lfoPhase).toFloat()
                    lfoPhase += lfoInc
                    if (lfoPhase > 2.0 * PI) lfoPhase -= 2.0 * PI

                    when (modFx) {
                        ModulationEffect.FLANGE, ModulationEffect.INVERT_FLANGE -> {
                            val delaySamps = ((16f + (lfo * 0.5f + 0.5f) * 210f * modDepth.coerceAtMost(1.0f)) * srScale)
                                .coerceIn(1f, (MAX_DELAY_SAMPLES - 3).toFloat())
                            val sign = if (modFx == ModulationEffect.INVERT_FLANGE) -1f else 1f
                            val dL = readDelayLinear(delayBufL, delaySamps)
                            val dR = readDelayLinear(delayBufR, delaySamps)
                            val fb = (0.45f * modDepth.coerceAtMost(1.1f)).coerceIn(0f, 0.52f)
                            fbInL = (rawL + sign * fb * dL).coerceIn(-1.4f, 1.4f)
                            fbInR = (rawR + sign * fb * dR).coerceIn(-1.4f, 1.4f)
                            val wetAmt = (0.72f * modDepth.coerceIn(0.25f, 1.25f))
                            l = (rawL + sign * wetAmt * dL) * 0.68f
                            r = (rawR + sign * wetAmt * dR) * 0.68f
                        }
                        ModulationEffect.SLOW_CHORUS -> {
                            val dLF = ((380f + (lfo * 0.5f + 0.5f) * 340f * modDepth.coerceAtMost(1.1f)) * srScale)
                                .coerceIn(1f, (MAX_DELAY_SAMPLES - 3).toFloat())
                            val dRF = ((460f + (-lfo * 0.5f + 0.5f) * 340f * modDepth.coerceAtMost(1.1f)) * srScale)
                                .coerceIn(1f, (MAX_DELAY_SAMPLES - 3).toFloat())
                            val chL = readDelayLinear(delayBufL, dLF)
                            val chR = readDelayLinear(delayBufR, dRF)
                            val wetAmt = (0.62f * modDepth.coerceIn(0.25f, 1.25f))
                            l = rawL * 0.62f + chL * wetAmt
                            r = rawR * 0.62f + chR * wetAmt
                        }
                        ModulationEffect.PHASE_SHIFT, ModulationEffect.INVERT_PHASE_SHIFT -> {
                            val coeff = (0.18f + (lfo * 0.5f + 0.5f) * 0.70f * modDepth).coerceIn(0.08f, 0.90f)
                            val fb = (0.50f * modDepth.coerceAtMost(1.15f)).coerceIn(0f, 0.62f)
                            var vL = rawL + fb * phPrevOutL
                            var vR = rawR + fb * phPrevOutR
                            for (st in 0 until 4) {
                                val yL = -coeff * vL + phStageL[st]; phStageL[st] = vL + coeff * yL; vL = yL
                                val yR = -coeff * vR + phStageR[st]; phStageR[st] = vR + coeff * yR; vR = yR
                            }
                            phPrevOutL = vL.coerceIn(-1.4f, 1.4f)
                            phPrevOutR = vR.coerceIn(-1.4f, 1.4f)
                            val sign = if (modFx == ModulationEffect.INVERT_PHASE_SHIFT) -1f else 1f
                            val wetAmt = (0.78f * modDepth.coerceIn(0.25f, 1.20f))
                            l = (rawL * 0.68f + sign * vL * wetAmt) * 0.72f
                            r = (rawR * 0.68f + sign * vR * wetAmt) * 0.72f
                        }
                        ModulationEffect.ROBOT_1 -> {
                            robotPhase1 += (2.0 * PI * 92.0) / sr
                            if (robotPhase1 > 2.0 * PI) robotPhase1 -= 2.0 * PI
                            val carrier = sin(robotPhase1).toFloat()
                            val dryMix = (1f - modDepth * 0.68f).coerceAtLeast(0.05f)
                            val wetMix = (modDepth * 0.72f).coerceAtMost(0.95f)
                            l = rawL * dryMix + (rawL * carrier) * wetMix
                            r = rawR * dryMix + (rawR * carrier) * wetMix
                        }
                        ModulationEffect.ROBOT_2 -> {
                            robotPhase1 += (2.0 * PI * 138.0) / sr
                            robotPhase2 += (2.0 * PI * 276.0) / sr
                            if (robotPhase1 > 2.0 * PI) robotPhase1 -= 2.0 * PI
                            if (robotPhase2 > 2.0 * PI) robotPhase2 -= 2.0 * PI
                            val carrier = 0.65f * sin(robotPhase1).toFloat() + 0.35f * cos(robotPhase2).toFloat()
                            val dryMix = (1f - modDepth * 0.65f).coerceAtLeast(0.05f)
                            val wetMix = (modDepth * 0.72f).coerceAtMost(0.95f)
                            l = rawL * dryMix + (rawL * carrier) * wetMix
                            r = rawR * dryMix + (rawR * carrier) * wetMix
                        }
                        ModulationEffect.OFF -> Unit
                    }

                    delayBufL[delayWritePos] = fbInL
                    delayBufR[delayWritePos] = fbInR
                    delayWritePos = (delayWritePos + 1) % MAX_DELAY_SAMPLES
                }

                // 5B. Isolated Haas Differential Surround with ~280 Hz High-Pass Cross-Subtraction
                if (useHaas) {
                    haasBufL[haasWritePos] = l
                    haasBufR[haasWritePos] = r
                    val intD = haasDelaySamplesF.toInt()
                    val frac = haasDelaySamplesF - intD
                    val rp0 = (haasWritePos - intD + MAX_DELAY_SAMPLES) % MAX_DELAY_SAMPLES
                    val rp1 = (rp0 - 1 + MAX_DELAY_SAMPLES) % MAX_DELAY_SAMPLES
                    val delL = haasBufL[rp0] + (haasBufL[rp1] - haasBufL[rp0]) * frac
                    val delR = haasBufR[rp0] + (haasBufR[rp1] - haasBufR[rp0]) * frac
                    haasWritePos = (haasWritePos + 1) % MAX_DELAY_SAMPLES

                    haasCrossLpL += haasHpCoeff * (delL - haasCrossLpL)
                    haasCrossLpR += haasHpCoeff * (delR - haasCrossLpR)
                    val hpDelL = delL - haasCrossLpL
                    val hpDelR = delR - haasCrossLpR
                    l -= hpDelR * haasCrossAmt
                    r = r * (1f - haasWet) + delR * haasWet - hpDelL * (haasCrossAmt * 0.5f)
                }

                // 6A. Field Surround / X-Wide / BBE ViVA Mid-Side Stage (now coexists with 3-Band Imager!)
                if (useMidSide) {
                    val mid = (l + r) * 0.5f * midGain
                    val side = (l - r) * 0.5f * widthFactor
                    l = mid + side
                    r = mid - side
                }

                // 6B. True 3-Band Stereo Imager
                if (use3BandImager) {
                    imgLowL += imgLowCoeff * (l - imgLowL)
                    imgLowR += imgLowCoeff * (r - imgLowR)
                    imgMidL += imgMidCoeff * (l - imgMidL)
                    imgMidR += imgMidCoeff * (r - imgMidR)

                    val lowL = imgLowL; val lowR = imgLowR
                    val midBandL = imgMidL - imgLowL; val midBandR = imgMidR - imgLowR
                    val hiL = l - imgMidL; val hiR = r - imgMidR

                    val lowM = (lowL + lowR) * 0.5f; val lowS = (lowL - lowR) * 0.5f * imgLowW
                    val midM = (midBandL + midBandR) * 0.5f; val midS = (midBandL - midBandR) * 0.5f * imgMidW
                    val hiM = (hiL + hiR) * 0.5f; val hiS = (hiL - hiR) * 0.5f * imgHighW

                    l = (lowM + lowS) + (midM + midS) + (hiM + hiS)
                    r = (lowM - lowS) + (midM - midS) + (hiM - hiS)
                }

                // 6C. Independent VHE+ Headphone Surround Early Reflections (high-passed >250 Hz)
                if (useVhe) {
                    val rpL = (vhePos - vheLenL + MAX_VHE_LEN) % MAX_VHE_LEN
                    val rpR = (vhePos - vheLenR + MAX_VHE_LEN) % MAX_VHE_LEN
                    val refL = vheDelayL[rpL]
                    val refR = vheDelayR[rpR]
                    vheLpL += vheHpCoeff * (l - vheLpL)
                    vheLpR += vheHpCoeff * (r - vheLpR)
                    vheDelayL[vhePos] = l - vheLpL
                    vheDelayR[vhePos] = r - vheLpR
                    vhePos = (vhePos + 1) % MAX_VHE_LEN
                    l += refR * vheMix - refL * (vheMix * 0.35f)
                    r += refL * vheMix - refR * (vheMix * 0.35f)
                }

                // 7. Cure Tech+ Auditory Protection Crossfeed
                if (useCure) {
                    crossLpL += crossLpCoeff * (l - crossLpL)
                    crossLpR += crossLpCoeff * (r - crossLpR)
                    l = l * (1f - cureCf * 0.5f) + crossLpR * cureCf
                    r = r * (1f - cureCf * 0.5f) + crossLpL * cureCf
                }

                // 8. Sample-Rate-Scaled Schroeder Reverberation + 2 Series All-Pass Diffusers
                if (smoothRevWet > 0.0005f) {
                    reverbBuffersDirty = true
                    if (cL1 >= lenL1) cL1 = 0
                    if (cL2 >= lenL2) cL2 = 0
                    if (cR1 >= lenR1) cR1 = 0
                    if (cR2 >= lenR2) cR2 = 0
                    if (apIdxL1 >= lenAp1) apIdxL1 = 0
                    if (apIdxL2 >= lenAp2) apIdxL2 = 0
                    if (apIdxR1 >= lenAp1) apIdxR1 = 0
                    if (apIdxR2 >= lenAp2) apIdxR2 = 0
                    val oL1 = combL1[cL1]; dampL1 = oL1 * (1f - revDamp) + dampL1 * revDamp
                    combL1[cL1] = l + dampL1 * revFeedback
                    cL1 = (cL1 + 1) % lenL1

                    val oL2 = combL2[cL2]; dampL2 = oL2 * (1f - revDamp) + dampL2 * revDamp
                    combL2[cL2] = l + dampL2 * revFeedback * 0.94f
                    cL2 = (cL2 + 1) % lenL2

                    val oR1 = combR1[cR1]; dampR1 = oR1 * (1f - revDamp) + dampR1 * revDamp
                    combR1[cR1] = r + dampR1 * revFeedback
                    cR1 = (cR1 + 1) % lenR1

                    val oR2 = combR2[cR2]; dampR2 = oR2 * (1f - revDamp) + dampR2 * revDamp
                    combR2[cR2] = r + dampR2 * revFeedback * 0.94f
                    cR2 = (cR2 + 1) % lenR2

                    var wetL = (oL1 + oL2) * 0.5f
                    var wetR = (oR1 + oR2) * 0.5f

                    // 2 series Schroeder all-pass diffusers for lush natural density
                    val apOutL1 = -0.5f * wetL + apL1[apIdxL1]
                    apL1[apIdxL1] = wetL + 0.5f * apOutL1
                    apIdxL1 = (apIdxL1 + 1) % lenAp1
                    val apOutL2 = -0.5f * apOutL1 + apL2[apIdxL2]
                    apL2[apIdxL2] = apOutL1 + 0.5f * apOutL2
                    apIdxL2 = (apIdxL2 + 1) % lenAp2
                    wetL = apOutL2

                    val apOutR1 = -0.5f * wetR + apR1[apIdxR1]
                    apR1[apIdxR1] = wetR + 0.5f * apOutR1
                    apIdxR1 = (apIdxR1 + 1) % lenAp1
                    val apOutR2 = -0.5f * apOutR1 + apR2[apIdxR2]
                    apR2[apIdxR2] = apOutR1 + 0.5f * apOutR2
                    apIdxR2 = (apIdxR2 + 1) % lenAp2
                    wetR = apOutR2

                    val spreadL = wetL * revFieldSpread + wetR * (1f - revFieldSpread)
                    val spreadR = wetR * revFieldSpread + wetL * (1f - revFieldSpread)
                    l = l * smoothRevDry + spreadL * smoothRevWet
                    r = r * smoothRevDry + spreadR * smoothRevWet
                }

                // 9A. 5-Band Multiband Compressor (MBC) in 32-bit float PCM
                if (useMbc) {
                    val outPair = process5BandMbc(l, r, config, mbcCut0, mbcCut1, mbcCut2, mbcCut3, mbcEnvCoeff)
                    l = outPair.first
                    r = outPair.second
                }

                // 9B. Noise-Gated True-RMS Playback Gain Control (AGC + LUFS)
                if (useAgc) {
                    val sq = 0.5f * (l * l + r * r)
                    agcRmsSq = agcEnvCoeff * agcRmsSq + (1f - agcEnvCoeff) * sq
                    val targetGain = if (agcRmsSq > agcGateFloorSq) {
                        val rms = sqrt(agcRmsSq.toDouble()).toFloat()
                        val rawDesired = (agcTargetRms / rms.coerceAtLeast(0.003f)).coerceIn(0.45f, agcMaxLin)
                        1f + (rawDesired - 1f) * agcStrength
                    } else {
                        // Below -50 dBFS noise gate: freeze/hold current gain cleanly without pumping silence
                        agcSmoothGain
                    }
                    val gCoeff = if (targetGain < agcSmoothGain) agcGainAttackCoeff else agcGainReleaseCoeff
                    agcSmoothGain = gCoeff * agcSmoothGain + (1f - gCoeff) * targetGain
                    l *= agcSmoothGain
                    r *= agcSmoothGain
                }

                // 10. FET Compressor
                if (useFet) {
                    val peak = maxOf(abs(l), abs(r))
                    fetEnvelope = if (peak > fetEnvelope) {
                        fetAttackCoeff * fetEnvelope + (1f - fetAttackCoeff) * peak
                    } else {
                        fetReleaseCoeff * fetEnvelope + (1f - fetReleaseCoeff) * peak
                    }
                    val compGain = if (fetEnvelope > fetThreshLin && fetEnvelope > 1e-5f) {
                        val over = fetEnvelope / fetThreshLin
                        over.toDouble().pow(1.0 / fetRatioEff - 1.0).toFloat() * fetMakeup
                    } else fetMakeup
                    l *= compGain
                    r *= compGain
                }

                // 11. DC Blocker
                val dcOutL = l - dcPrevInL + dcCoeff * dcPrevOutL
                dcPrevInL = l; dcPrevOutL = dcOutL; l = dcOutL
                val dcOutR = r - dcPrevInR + dcCoeff * dcPrevOutR
                dcPrevInR = r; dcPrevOutR = dcOutR; r = dcOutR

                // 12. Click-free Master Output Gain + L/R Pan + C1-Continuous Soft-Knee Limiter
                l *= smoothOutGain * smoothPanL
                r *= smoothOutGain * smoothPanR
                if (useLimiter) {
                    val absL = abs(l)
                    if (absL > limiterKnee) {
                        val shaped = limiterKnee + limiterSoftSpan * tanh(((absL - limiterKnee) / limiterSoftSpan).toDouble()).toFloat()
                        l = if (l >= 0f) shaped else -shaped
                    }
                    val absR = abs(r)
                    if (absR > limiterKnee) {
                        val shaped = limiterKnee + limiterSoftSpan * tanh(((absR - limiterKnee) / limiterSoftSpan).toDouble()).toFloat()
                        r = if (r >= 0f) shaped else -shaped
                    }
                }

                if (masterFade < 0.999f) {
                    l = dryL * (1f - masterFade) + l * masterFade
                    r = dryR * (1f - masterFade) + r * masterFade
                }

                pcm[idx] = if (l.isFinite()) l.coerceIn(-0.99f, 0.99f) else 0f
                pcm[idx + 1] = if (r.isFinite()) r.coerceIn(-0.99f, 0.99f) else 0f
            }

            // Collect mono sample for real 256-pt Radix-2 FFT spectrum analyzer
            fftRing[fftRingPos] = (l + r) * 0.5f
            fftRingPos = (fftRingPos + 1) % ANALYSIS_FFT_N
        }

        // Flush reverb buffers immediately once a disable fade-out completes
        if (targetRevWet == 0f && smoothRevWet <= 0.0005f && reverbBuffersDirty) {
            clearReverbBuffers()
        }

        val nowNs = System.nanoTime()
        if (nowNs - lastSnapshotNs < 33_000_000L) return null
        lastSnapshotNs = nowNs

        return computeRealFftAnalysis(sampleRate)
    }

    private fun readDelayLinear(buf: FloatArray, delaySamples: Float): Float {
        val intDelay = delaySamples.toInt()
        val frac = delaySamples - intDelay
        val rp0 = (delayWritePos - intDelay + MAX_DELAY_SAMPLES) % MAX_DELAY_SAMPLES
        val rp1 = (rp0 - 1 + MAX_DELAY_SAMPLES) % MAX_DELAY_SAMPLES
        return buf[rp0] + (buf[rp1] - buf[rp0]) * frac
    }

    private fun mapWidth0To2(pct: Int): Float {
        val p = pct.coerceIn(0, 100)
        return if (p <= 50) (p / 50f) else 1f + ((p - 50) / 50f)
    }

    private fun process5BandMbc(
        inL: Float,
        inR: Float,
        config: DspConfig,
        c0: Float,
        c1: Float,
        c2: Float,
        c3: Float,
        envCoeff: Float
    ): Pair<Float, Float> {
        // 4 cascaded 2nd-order crossovers -> 5 bands
        mbcLp1L[0] += c0 * (inL - mbcLp1L[0]); mbcLp2L[0] += c0 * (mbcLp1L[0] - mbcLp2L[0])
        mbcLp1R[0] += c0 * (inR - mbcLp1R[0]); mbcLp2R[0] += c0 * (mbcLp1R[0] - mbcLp2R[0])
        mbcLp1L[1] += c1 * (inL - mbcLp1L[1]); mbcLp2L[1] += c1 * (mbcLp1L[1] - mbcLp2L[1])
        mbcLp1R[1] += c1 * (inR - mbcLp1R[1]); mbcLp2R[1] += c1 * (mbcLp1R[1] - mbcLp2R[1])
        mbcLp1L[2] += c2 * (inL - mbcLp1L[2]); mbcLp2L[2] += c2 * (mbcLp1L[2] - mbcLp2L[2])
        mbcLp1R[2] += c2 * (inR - mbcLp1R[2]); mbcLp2R[2] += c2 * (mbcLp1R[2] - mbcLp2R[2])
        mbcLp1L[3] += c3 * (inL - mbcLp1L[3]); mbcLp2L[3] += c3 * (mbcLp1L[3] - mbcLp2L[3])
        mbcLp1R[3] += c3 * (inR - mbcLp1R[3]); mbcLp2R[3] += c3 * (mbcLp1R[3] - mbcLp2R[3])

        val b0L = mbcLp2L[0]; val b0R = mbcLp2R[0]
        val b1L = mbcLp2L[1] - mbcLp2L[0]; val b1R = mbcLp2R[1] - mbcLp2R[0]
        val b2L = mbcLp2L[2] - mbcLp2L[1]; val b2R = mbcLp2R[2] - mbcLp2R[1]
        val b3L = mbcLp2L[3] - mbcLp2L[2]; val b3R = mbcLp2R[3] - mbcLp2R[2]
        val b4L = inL - mbcLp2L[3]; val b4R = inR - mbcLp2R[3]

        val (threshOffsetDb, ratioScale, postGainScale) = when (config.mbcIntensity) {
            EffectIntensity.SLIGHT -> Triple(4.0f, 0.75f, 0.60f)
            EffectIntensity.MODERATE -> Triple(0.0f, 1.0f, 1.15f)
            EffectIntensity.EXTREME -> Triple(-6.0f, 1.45f, 1.55f)
        }

        var outL = 0f
        var outR = 0f
        for (bandIdx in 0 until 5) {
            val bl = when (bandIdx) { 0 -> b0L; 1 -> b1L; 2 -> b2L; 3 -> b3L; else -> b4L }
            val br = when (bandIdx) { 0 -> b0R; 1 -> b1R; 2 -> b2R; 3 -> b3R; else -> b4R }
            val cfgBand = config.mbcBands.getOrNull(bandIdx)
            val preLin = if (cfgBand != null && cfgBand.preGainDb != 0f) 10.0.pow(cfgBand.preGainDb / 20.0).toFloat() else 1f
            val postDb = (cfgBand?.postGainDb ?: 0f) * postGainScale
            val postLin = if (postDb != 0f) 10.0.pow(postDb / 20.0).toFloat() else 1f
            val threshLin = 10.0.pow(((cfgBand?.thresholdDb ?: -16f) + threshOffsetDb) / 20.0).toFloat()
            val baseRatio = (cfgBand?.ratio ?: 2.2f).coerceAtLeast(1.0f)
            val ratio = (1.0f + (baseRatio - 1.0f) * ratioScale).coerceIn(1.05f, 16.0f)

            val pL = bl * preLin
            val pR = br * preLin
            val peak = maxOf(abs(pL), abs(pR))
            mbcEnv[bandIdx] = envCoeff * mbcEnv[bandIdx] + (1f - envCoeff) * peak
            val comp = if (mbcEnv[bandIdx] > threshLin && mbcEnv[bandIdx] > 1e-5f) {
                (mbcEnv[bandIdx] / threshLin).toDouble().pow(1.0 / ratio - 1.0).toFloat()
            } else 1f
            val totalGain = comp * postLin
            outL += pL * totalGain
            outR += pR * totalGain
        }
        return outL to outR
    }

    private fun processConvolverPartitionBlock(impulse: ImpulseKernel) {
        val numParts = impulse.numPartitions.coerceIn(1, MAX_CONV_PARTITIONS)

        // Left channel FFT + FDL accumulate
        convFftRe.fill(0f); convFftIm.fill(0f)
        convInBlockL.copyInto(convFftRe, endIndex = CONV_BLOCK)
        fftRadix2(convFftRe, convFftIm, CONV_FFT_N, inverse = false)
        convFftRe.copyInto(fdlLRe[fdlHead])
        convFftIm.copyInto(fdlLIm[fdlHead])

        convAccRe.fill(0f); convAccIm.fill(0f)
        for (p in 0 until numParts) {
            val fdlIdx = (fdlHead - p + MAX_CONV_PARTITIONS) % MAX_CONV_PARTITIONS
            val xRe = fdlLRe[fdlIdx]; val xIm = fdlLIm[fdlIdx]
            val hRe = impulse.specLRe[p]; val hIm = impulse.specLIm[p]
            for (k in 0 until CONV_FFT_N) {
                convAccRe[k] += xRe[k] * hRe[k] - xIm[k] * hIm[k]
                convAccIm[k] += xRe[k] * hIm[k] + xIm[k] * hRe[k]
            }
        }
        fftRadix2(convAccRe, convAccIm, CONV_FFT_N, inverse = true)
        for (i in 0 until CONV_BLOCK) {
            convOutBlockL[i] = convAccRe[i] + convOverlapL[i]
            convOverlapL[i] = convAccRe[i + CONV_BLOCK]
        }

        // Right channel FFT + FDL accumulate
        convFftRe.fill(0f); convFftIm.fill(0f)
        convInBlockR.copyInto(convFftRe, endIndex = CONV_BLOCK)
        fftRadix2(convFftRe, convFftIm, CONV_FFT_N, inverse = false)
        convFftRe.copyInto(fdlRRe[fdlHead])
        convFftIm.copyInto(fdlRIm[fdlHead])

        convAccRe.fill(0f); convAccIm.fill(0f)
        for (p in 0 until numParts) {
            val fdlIdx = (fdlHead - p + MAX_CONV_PARTITIONS) % MAX_CONV_PARTITIONS
            val xRe = fdlRRe[fdlIdx]; val xIm = fdlRIm[fdlIdx]
            val hRe = impulse.specRRe[p]; val hIm = impulse.specRIm[p]
            for (k in 0 until CONV_FFT_N) {
                convAccRe[k] += xRe[k] * hRe[k] - xIm[k] * hIm[k]
                convAccIm[k] += xRe[k] * hIm[k] + xIm[k] * hRe[k]
            }
        }
        fftRadix2(convAccRe, convAccIm, CONV_FFT_N, inverse = true)
        for (i in 0 until CONV_BLOCK) {
            convOutBlockR[i] = convAccRe[i] + convOverlapR[i]
            convOverlapR[i] = convAccRe[i + CONV_BLOCK]
        }

        fdlHead = (fdlHead + 1) % MAX_CONV_PARTITIONS
    }

    private fun computeRealFftAnalysis(sampleRate: Int): AudioFrameAnalysis {
        var rp = fftRingPos
        for (i in 0 until ANALYSIS_FFT_N) {
            analysisRe[i] = fftRing[rp] * HANN_256[i]
            analysisIm[i] = 0f
            rp = (rp + 1) % ANALYSIS_FFT_N
        }
        fftRadix2(analysisRe, analysisIm, ANALYSIS_FFT_N, inverse = false)

        val nyquistBins = ANALYSIS_FFT_N / 2
        val binHz = sampleRate.toDouble() / ANALYSIS_FFT_N.toDouble()

        var bassAccum = 0f
        var midAccum = 0f
        var trebleAccum = 0f

        for (i in 0 until 32) {
            val fLow = if (i == 0) 20.0 else sqrt(ANALYSIS_FREQS_32[i - 1] * ANALYSIS_FREQS_32[i])
            val fHigh = if (i == 31) sampleRate * 0.48 else sqrt(ANALYSIS_FREQS_32[i] * ANALYSIS_FREQS_32[i + 1])
            val bStart = (fLow / binHz).toInt().coerceIn(1, nyquistBins - 1)
            val bEnd = (fHigh / binHz).toInt().coerceIn(bStart + 1, nyquistBins)

            var peakMag = 0f
            for (b in bStart until bEnd) {
                val mag = hypot(analysisRe[b], analysisIm[b]) / (ANALYSIS_FFT_N * 0.25f)
                if (mag > peakMag) peakMag = mag
            }
            val norm = (ln(1.0 + peakMag * 12.0).toFloat() / 2.6f).coerceIn(0.02f, 1f)
            smoothedBands[i] = smoothedBands[i] * 0.42f + norm * 0.58f

            when {
                i < 8 -> bassAccum += smoothedBands[i]
                i < 20 -> midAccum += smoothedBands[i]
                else -> trebleAccum += smoothedBands[i]
            }
        }

        val bass = (bassAccum / 8f).coerceIn(0f, 1f)
        val mid = (midAccum / 12f).coerceIn(0f, 1f)
        val treble = (trebleAccum / 12f).coerceIn(0f, 1f)
        val onset = ((bass - bassMovingAvg * 1.12f) * 3.6f).coerceIn(0f, 1f)
        val beat = maxOf(onset, bass * 0.78f).coerceIn(0f, 1f)
        bassMovingAvg = bassMovingAvg * 0.86f + bass * 0.14f

        return AudioFrameAnalysis(
            spectrum32 = smoothedBands.toList(),
            bassEnergy = bass,
            midEnergy = mid,
            trebleEnergy = treble,
            beatIntensity = beat
        )
    }

    /**
     * In-place Cooley-Tukey Radix-2 FFT (power-of-two n, zero allocations).
     */
    private fun fftRadix2(re: FloatArray, im: FloatArray, n: Int, inverse: Boolean) {
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        val sign = if (inverse) 1.0 else -1.0
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val ang = sign * (2.0 * PI / len)
            val wLenRe = cos(ang).toFloat()
            val wLenIm = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until half) {
                    val idx1 = i + k
                    val idx2 = idx1 + half
                    val uRe = re[idx1]; val uIm = im[idx1]
                    val vRe = re[idx2] * wRe - im[idx2] * wIm
                    val vIm = re[idx2] * wIm + im[idx2] * wRe
                    re[idx1] = uRe + vRe; im[idx1] = uIm + vIm
                    re[idx2] = uRe - vRe; im[idx2] = uIm - vIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) {
            val invN = 1f / n
            for (i in 0 until n) {
                re[i] *= invN
                im[i] *= invN
            }
        }
    }
}
