package com.example.audio

import com.example.audio.dsp.Biquad
import com.example.audio.dsp.BiquadDesign
import com.example.audio.dsp.ConvolutionKernel
import com.example.audio.dsp.ConvolverMix
import com.example.audio.dsp.ConvolverSlot
import com.example.audio.dsp.Crossfeed
import com.example.audio.dsp.DelayLine
import com.example.audio.dsp.DifferentialSurround
import com.example.audio.dsp.DspMath
import com.example.audio.dsp.DspSetup
import com.example.audio.dsp.DynamicEq
import com.example.audio.dsp.FetCompressor
import com.example.audio.dsp.FilterChain
import com.example.audio.dsp.GraphicBank
import com.example.audio.dsp.HarmonicExciter
import com.example.audio.dsp.HeadphoneSurround
import com.example.audio.dsp.ImpulseData
import com.example.audio.dsp.LookAheadLimiter
import com.example.audio.dsp.LoudnessLeveler
import com.example.audio.dsp.Modulation
import com.example.audio.dsp.MultibandCompressor
import com.example.audio.dsp.Ramp
import com.example.audio.dsp.Reverb
import com.example.audio.dsp.Saturation
import com.example.audio.dsp.SpectrumAnalyzer
import com.example.audio.dsp.StereoImager
import com.example.audio.dsp.StereoWidth
import com.example.audio.dsp.Switched
import com.example.audio.dsp.SyntheticImpulses
import com.example.audio.dsp.ToneCurve
import com.example.audio.dsp.ToneEngine
import com.example.model.BassMode
import com.example.model.DdcProfile
import com.example.model.DspConfig
import com.example.model.EffectIntensity
import com.example.model.ModulationEffect
import com.example.model.ReverbSpace
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class AudioFrameAnalysis(
    val spectrum32: List<Float>,
    val bassEnergy: Float,
    val midEnergy: Float,
    val trebleEnergy: Float,
    val beatIntensity: Float
)

/** Levels at the end of the chain since the previous reading. */
data class OutputLevels(
    val peakDb: Float = -120f,
    val limiterReductionDb: Float = 0f,
    val clippedSamples: Int = 0
)

/**
 * Everything one configuration needs at one sample rate: filters, gains and the prepared impulse response.
 * Building a plan takes a few milliseconds and happens away from the audio thread; using it allocates nothing.
 */
class DspPlan internal constructor(
    val setup: DspSetup,
    val sampleRate: Int,
    internal val kernel: ConvolutionKernel?
) {
    val curve = ToneCurve(setup, ToneEngine.IN_APP)
    internal val exactFilters: List<Biquad> =
        curve.exactFilters.map { BiquadDesign.fromFilter(it, sampleRate.toDouble()) } +
            curve.rawSections.map { BiquadDesign.remap(it, curve.rawSectionsRate, sampleRate.toDouble()) }
    internal val bankFilters: List<Biquad>
    internal val inputGain: Double

    init {
        val bank = curve.solveBank(sampleRate)
        bankFilters = bank.sections
        inputGain = DspMath.dbToLin(curve.headroomDb() + curve.preampDb + bank.gainDb)
    }

    internal val outputGain: Double =
        DspMath.dbToLin((setup.config.outputGainDb + setup.config.masterGateDb).toDouble().coerceIn(-24.0, 24.0))
}

/**
 * The in-app signal chain. It works on stereo float audio at any rate up to 192 kHz and calculates in double
 * precision. With everything switched off, samples pass through bit for bit.
 *
 * Order: headroom, tone curve (parametric EQ, headphone correction, sliders, tone modules), dynamic EQ, harmonics,
 * impulse response, tube, amplifier, modulation, surround, crossfeed, reverb, compressors, automatic gain, output
 * gain and balance, limiter.
 *
 * One thread calls [process]. [prepare] and the impulse functions may be called from any other thread.
 */
class PcmDspProcessor {
    private val impulses = ConcurrentHashMap<String, ImpulseData>()
    private val kernels = LinkedHashMap<Pair<String, Int>, ConvolutionKernel>()

    private var plan: DspPlan? = null
    private var sampleRate = 0

    private val l = DoubleArray(CHUNK)
    private val r = DoubleArray(CHUNK)

    private val exact = FilterChain(MAX_EXACT_FILTERS, CHUNK)
    private val bank = FilterChain(GraphicBank.MAX_SECTIONS, CHUNK)
    private val inputGain = Ramp(1.0)
    private val dynamicEq = Switched(DynamicEq(), CHUNK)
    private val bassHarmonics = Switched(HarmonicExciter(CHUNK), CHUNK)
    private val trebleHarmonics = Switched(HarmonicExciter(CHUNK), CHUNK)
    private val convolver = ConvolverSlot(CHUNK)
    private val tube = Switched(Saturation(CHUNK), CHUNK)
    private val amplifier = Switched(Saturation(CHUNK), CHUNK)
    private val modulation = Switched(Modulation(), CHUNK)
    private val differential = Switched(DifferentialSurround(), CHUNK)
    private val width = Switched(StereoWidth(), CHUNK)
    private val imager = Switched(StereoImager(), CHUNK)
    private val headphone = Switched(HeadphoneSurround(), CHUNK)
    private val crossfeed = Switched(Crossfeed(), CHUNK)
    private val reverb = Switched(Reverb(), CHUNK)
    private val multiband = Switched(MultibandCompressor(CHUNK), CHUNK)
    private val leveler = Switched(LoudnessLeveler(CHUNK), CHUNK)
    private val fet = Switched(FetCompressor(), CHUNK)
    private val outputL = Ramp(1.0)
    private val outputR = Ramp(1.0)
    private val limiter = Switched(LookAheadLimiter(), CHUNK)
    private val stages = listOf(
        dynamicEq, bassHarmonics, trebleHarmonics, tube, amplifier, modulation, differential, width, imager,
        headphone, crossfeed, reverb, multiband, leveler, fet, limiter
    )

    // Bypass: the untouched input, as late as the processed sound, so switching does not jump in time.
    private val original = DelayLine()
    private var masterOn = true
    private var masterMix = 1.0
    private var masterWarmUp = 0
    private var bypassDelay = 0

    private val analyzer = SpectrumAnalyzer()
    private var bassAverage = 0.08f

    @Volatile
    private var resetRequested = false

    @Volatile
    private var peak = 0f

    @Volatile
    private var clipped = 0

    @Volatile
    private var reductionDb = 0.0

    /** Delay of the current chain in samples. */
    @Volatile
    var latencySamples = 0
        private set

    // region Impulse responses

    fun loadCustomImpulse(id: String, leftIr: FloatArray, rightIr: FloatArray, sampleRate: Int = 48_000) =
        loadImpulse(ImpulseData(id, sampleRate, listOf(leftIr, rightIr)))

    fun loadImpulse(data: ImpulseData) {
        impulses[data.id] = data
        synchronized(kernels) { kernels.keys.removeAll { it.first == data.id } }
    }

    fun hasImpulse(id: String): Boolean = SyntheticImpulses.isBuiltIn(id) || impulses.containsKey(id)

    fun removeCustomImpulse(id: String) {
        impulses.remove(id)
        synchronized(kernels) { kernels.keys.removeAll { it.first == id } }
    }

    private fun kernelFor(id: String, rate: Int): ConvolutionKernel? = synchronized(kernels) {
        val key = id to rate
        kernels[key]?.let { return it }
        val data = impulses[id] ?: SyntheticImpulses.create(id, rate) ?: return null
        while (kernels.size >= MAX_KERNELS) kernels.remove(kernels.keys.first())
        ConvolutionKernel.build(data, rate).also { kernels[key] = it }
    }

    // endregion

    /** Does the slow part of a change. An impulse response that has not been loaded yet is left out. */
    fun prepare(setup: DspSetup, sampleRate: Int): DspPlan {
        val rate = sampleRate.coerceIn(MIN_RATE, MAX_RATE)
        val kernel = if (setup.config.convolverEnabled) kernelFor(setup.config.selectedConvolverId, rate) else null
        return DspPlan(setup, rate, kernel)
    }

    /** Forgets everything that is still ringing, before the next block is processed. */
    fun resetStates() {
        resetRequested = true
    }

    /** Prepares on demand; convenient where a pause of a few milliseconds does not matter. */
    fun processStereoFloat(
        pcm: FloatArray,
        frames: Int,
        sampleRate: Int,
        config: DspConfig,
        ddcCurve10: List<Float>? = null,
        isSpeakerRoute: Boolean = false
    ) {
        val ddc = ddcCurve10?.let { DdcProfile("curve", "", "", "", it) }
        val setup = DspSetup(config, ddc, null, isSpeakerRoute)
        val current = plan
        process(pcm, frames, if (current != null && current.setup == setup && current.sampleRate == sampleRate) current else prepare(setup, sampleRate))
    }

    /** Processes interleaved stereo in place. */
    fun process(pcm: FloatArray, frames: Int, next: DspPlan) {
        if (resetRequested) {
            resetRequested = false
            clearStates()
        }
        if (next !== plan) install(next)
        var from = 0
        while (from < frames) {
            val n = min(CHUNK, frames - from)
            processChunk(pcm, from * 2, n)
            from += n
        }
        reductionDb = min(reductionDb, limiter.stage.takeReductionDb())
        latencySamples = if (masterOn) chainLatency() else bypassDelay
    }

    private fun chainLatency(): Int = convolver.latency + tube.latency + amplifier.latency + limiter.latency

    private fun install(next: DspPlan) {
        val rateChanged = next.sampleRate != sampleRate
        val snap = plan == null || rateChanged
        plan = next
        sampleRate = next.sampleRate
        if (rateChanged) {
            limiter.stage.configure(sampleRate)
            original.clear()
            analyzer.clear()
        }
        val c = next.setup.config
        val rate = sampleRate
        val ramp = (rate * RAMP_SECONDS).toInt()
        fun Ramp.move(value: Double, jump: Boolean) = if (jump) snap(value) else to(value, ramp)

        exact.set(next.exactFilters, rate, snap)
        bank.set(next.bankFilters, rate, snap)
        inputGain.move(next.inputGain, snap)

        dynamicEq.stage.configure(c.eqMode.frequenciesHz, c.dynamicEqBands, rate)
        dynamicEq.set(c.eqMode.isDynamic, snap, rate)
        installHarmonics(c, rate, snap, ramp)

        val mix = when (c.convolverIntensity) {
            EffectIntensity.SLIGHT -> 0.5 to 0.5
            EffectIntensity.MODERATE -> 1.0 to 0.0
            EffectIntensity.EXTREME -> 1.33 to 0.0
        }
        convolver.set(next.kernel, ConvolverMix(mix.first, mix.second, c.convolverCrossChannelPct.coerceIn(0, 100) / 100.0 * 0.45), ramp, snap)

        tube.set(c.tube6n1jEnabled, snap, c.tube6n1jIntensity to rate) { tube.stage.tube(c.tube6n1jIntensity, rate) }
        amplifier.set(c.analogXEnabled, snap, c.analogXLevel to rate) { amplifier.stage.amplifier(c.analogXLevel, rate) }

        val m = modulation.stage
        val jumpModulation = snap || !modulation.isActive
        m.depth.move((c.modulationDepth / 100.0 * c.modulationIntensity.wetMultiplier).coerceIn(0.0, 1.35), jumpModulation)
        m.speedHz.move(0.25 + c.modulationRate / 100.0 * 4.2, jumpModulation)
        modulation.set(c.modulationEffect != ModulationEffect.OFF, snap, c.modulationEffect to rate) { m.configure(c.modulationEffect, rate) }

        installSpace(c, rate, snap, ramp)

        multiband.stage.configure(c.mbcBands, c.mbcIntensity, rate)
        multiband.set(c.mbcEnabled, snap, rate)
        leveler.stage.configure(c.targetLufs.toDouble(), c.agcMaxGainX, c.agcStrength, rate)
        leveler.set(c.agcEnabled, snap, rate)
        fet.stage.configure(c.fetCompressor, c.fetIntensity, rate)
        fet.set(c.fetCompressor.enabled, snap, rate)

        val pan = c.channelPan.coerceIn(-1f, 1f).toDouble()
        outputL.move(next.outputGain * (1.0 - max(0.0, pan) * 0.88), snap)
        outputR.move(next.outputGain * (1.0 + min(0.0, pan) * 0.88), snap)

        // The limiter runs only when asked for: by its own switch, or by automatic gain, which has a maximum output.
        val ceilingDb = when {
            c.agcEnabled && c.limiterEnabled -> min(c.limiterThresholdDb, c.agcMaxOutputDb)
            c.agcEnabled -> c.agcMaxOutputDb
            else -> c.limiterThresholdDb
        }.toDouble().coerceIn(-24.0, 0.0)
        limiter.stage.ceiling.move(DspMath.dbToLin(ceilingDb), snap || !limiter.isActive)
        limiter.set(c.limiterEnabled || c.agcEnabled, snap, rate)

        if (snap) {
            clearStates()
            masterOn = c.masterEnabled
            masterMix = if (masterOn) 1.0 else 0.0
            masterWarmUp = 0
            bypassDelay = 0
        } else if (masterOn != c.masterEnabled) {
            masterOn = c.masterEnabled
            if (masterOn) masterWarmUp = if (masterMix == 0.0) chainLatency() else 0
            else if (masterMix == 1.0) bypassDelay = min(chainLatency(), original.maxDelay - CHUNK)
        }
    }

    private fun installHarmonics(c: DspConfig, rate: Int, snap: Boolean, ramp: Int) {
        val bass = if (!c.bassEnabled) 0.0 else c.bassStrength / 100.0 * c.bassIntensity.wetMultiplier * when (c.bassMode) {
            BassMode.NATURAL -> 0.08
            BassMode.PURE_BASS_PLUS -> 0.16
            BassMode.SUBWOOFER -> 0.28
        }
        val bassStage = bassHarmonics.stage
        if (bassHarmonics.isActive && !snap) bassStage.amount.to(bass, ramp) else bassStage.amount.snap(bass)
        bassHarmonics.set(bass > 0.0, snap, c.bassFrequencyHz to rate) {
            bassStage.configure(max(20.0, c.bassFrequencyHz * 0.5), c.bassFrequencyHz * 1.5, rate)
        }

        // The third harmonic has to stay below half the sample rate.
        val top = min(6500.0, rate / 6.4)
        val treble = if (top < 3000.0) 0.0 else {
            (if (c.clarityEnabled) c.clarityBoost / 100.0 * 0.14 * c.clarityIntensity.wetMultiplier else 0.0) +
                (if (c.vseEnabled) c.vseStrength / 100.0 * 0.12 * c.vseIntensity.wetMultiplier else 0.0)
        }
        val trebleStage = trebleHarmonics.stage
        if (trebleHarmonics.isActive && !snap) trebleStage.amount.to(treble, ramp) else trebleStage.amount.snap(treble)
        trebleHarmonics.set(treble > 0.0, snap, rate) { trebleStage.configure(2500.0, top, rate) }
    }

    private fun installSpace(c: DspConfig, rate: Int, snap: Boolean, ramp: Int) {
        fun Ramp.move(value: Double, stage: Switched<*>) = if (snap || !stage.isActive) snap(value) else to(value, ramp)

        val d = differential.stage
        d.delay.move(d.maxDelay(c.differentialDelayMs.coerceIn(1, 20) / 1000.0 * rate), differential)
        d.wet.move(when (c.differentialIntensity) { EffectIntensity.SLIGHT -> 0.52; EffectIntensity.MODERATE -> 0.78; EffectIntensity.EXTREME -> 1.0 }, differential)
        d.cross.move(when (c.differentialIntensity) { EffectIntensity.SLIGHT -> 0.08; EffectIntensity.MODERATE -> 0.14; EffectIntensity.EXTREME -> 0.22 }, differential)
        differential.set(c.differentialSurroundEnabled, snap, rate) { d.configure(rate) }

        val ce = c.classicEnhancers
        val surround = c.surroundIntensity.wetMultiplier
        val percent = maxOf(
            if (c.virtualizerEnabled) c.stereoWidth * surround else 0f,
            if (ce.xWideEnabled) ce.xWideLevel * ce.xWideIntensity.wetMultiplier else 0f,
            if (ce.bbeVivaEnabled) ce.bbeVivaLevel * ce.bbeVivaIntensity.wetMultiplier else 0f
        )
        val mid = if (c.virtualizerEnabled) 1.0 + c.midImageStrength / 100.0 * 0.30 * surround else 1.0
        width.stage.side.move(min(2.6, 1.0 + percent / 100.0 * 1.15), width)
        width.stage.mid.move(mid, width)
        width.set(percent > 0f || mid != 1.0, snap)

        val strength = c.imagerIntensity.wetMultiplier.toDouble()
        val i = imager.stage
        i.low.move(StereoImager.width(c.imagerLowWidth, strength), imager)
        i.mid.move(StereoImager.width(c.imagerMidWidth, strength), imager)
        i.high.move(StereoImager.width(c.imagerHighWidth, strength), imager)
        imager.set(c.stereoImagerEnabled, snap, rate) { i.configure(rate) }

        headphone.stage.mix.move(((0.14 + c.vheQuality.level * 0.07) * surround).coerceIn(0.08, 0.55), headphone)
        headphone.set(c.vheEnabled, snap, c.vheQuality to rate) { headphone.stage.configure(c.vheQuality.level, rate) }

        crossfeed.stage.amount.move(c.cureTechLevel.crossfeed.toDouble(), crossfeed)
        crossfeed.set(c.cureTechEnabled, snap, rate) { crossfeed.stage.configure(rate) }

        val v = reverb.stage
        val amount = c.reverbIntensity.wetMultiplier.toDouble()
        v.wet.move((c.reverbWetSignal / 100.0 * 0.78 * amount).coerceIn(0.0, 0.95), reverb)
        v.dry.move((c.reverbDrySignal / 100.0).coerceIn(0.0, 1.0), reverb)
        v.spread.move(0.5 + c.reverbSoundField.coerceIn(0, 100) / 200.0, reverb)
        v.feedback.move((Reverb.feedbackOf(c.reverbSpace) + c.reverbRoomSize / 100.0 * 0.14).coerceIn(0.45, 0.94), reverb)
        v.damping.move((c.reverbDamping / 100.0 * 0.58 * if (c.reverbSpace == ReverbSpace.PLATE_STUDIO) 0.5 else 1.0).coerceIn(0.02, 0.8), reverb)
        reverb.set(c.reverbEnabled && c.reverbSpace != ReverbSpace.NONE, snap, c.reverbSpace to rate) { v.setSpace(c.reverbSpace, rate) }
    }

    private fun clearStates() {
        exact.reset()
        bank.reset()
        convolver.reset()
        for (s in stages) s.reset()
    }

    private fun processChunk(pcm: FloatArray, offset: Int, n: Int) {
        for (i in 0 until n) {
            val a = pcm[offset + 2 * i]
            val b = pcm[offset + 2 * i + 1]
            l[i] = if (a.isFinite()) a.toDouble() else 0.0
            r[i] = if (b.isFinite()) b.toDouble() else 0.0
            original.write(l[i], r[i])
        }

        if (masterOn || masterMix > 0.0) {
            runChain(n)
            if (!masterOn || masterMix < 1.0) blendWithOriginal(n)
        } else {
            for (i in 0 until n) {
                l[i] = original.left(bypassDelay + n - 1 - i)
                r[i] = original.right(bypassDelay + n - 1 - i)
            }
        }

        var top = peak
        var over = 0
        var broken = false
        for (i in 0 until n) {
            val high = max(abs(l[i]), abs(r[i]))
            if (!(high <= Double.MAX_VALUE)) broken = true
            if (high > top) top = high.toFloat()
            if (high > 1.0) over++
        }
        if (broken) {
            // One invalid number would echo in the filters forever.
            clearStates()
            l.fill(0.0, 0, n)
            r.fill(0.0, 0, n)
        } else {
            peak = top
            if (over > 0) clipped += over
        }
        for (i in 0 until n) {
            pcm[offset + 2 * i] = l[i].coerceIn(-1.0, 1.0).toFloat()
            pcm[offset + 2 * i + 1] = r[i].coerceIn(-1.0, 1.0).toFloat()
        }
        analyzer.write(l, r, n, sampleRate)
    }

    private fun blendWithOriginal(n: Int) {
        val step = 1.0 / (sampleRate * RAMP_SECONDS)
        for (i in 0 until n) {
            when {
                !masterOn -> masterMix = max(0.0, masterMix - step)
                masterWarmUp > 0 -> masterWarmUp--
                else -> masterMix = min(1.0, masterMix + step)
            }
            val a = original.left(bypassDelay + n - 1 - i)
            val b = original.right(bypassDelay + n - 1 - i)
            l[i] = a + (l[i] - a) * masterMix
            r[i] = b + (r[i] - b) * masterMix
        }
        if (!masterOn && masterMix == 0.0) clearStates()
    }

    private fun runChain(n: Int) {
        val step = 1.0 / (sampleRate * RAMP_SECONDS)
        if (!inputGain.isIdle || inputGain.target != 1.0) for (i in 0 until n) {
            val g = inputGain.next()
            l[i] *= g
            r[i] *= g
        }
        exact.process(l, r, n)
        bank.process(l, r, n)
        dynamicEq.process(l, r, n, step)
        bassHarmonics.process(l, r, n, step)
        trebleHarmonics.process(l, r, n, step)
        convolver.process(l, r, n)
        tube.process(l, r, n, step)
        amplifier.process(l, r, n, step)
        modulation.process(l, r, n, step)
        differential.process(l, r, n, step)
        width.process(l, r, n, step)
        imager.process(l, r, n, step)
        headphone.process(l, r, n, step)
        crossfeed.process(l, r, n, step)
        reverb.process(l, r, n, step)
        multiband.process(l, r, n, step)
        leveler.process(l, r, n, step)
        fet.process(l, r, n, step)
        if (!outputL.isIdle || !outputR.isIdle || outputL.target != 1.0 || outputR.target != 1.0) for (i in 0 until n) {
            l[i] *= outputL.next()
            r[i] *= outputR.next()
        }
        limiter.process(l, r, n, step)
    }

    /** Peak, limiting and clipping since the last call. For the screen that shows them; any thread. */
    fun takeLevels(): OutputLevels {
        val levels = OutputLevels(DspMath.linToDb(peak.toDouble()).toFloat().coerceAtLeast(-120f), reductionDb.toFloat(), clipped)
        peak = 0f
        reductionDb = 0.0
        clipped = 0
        return levels
    }

    /** The current spectrum. For the screen that draws it, about 30 times per second; not the audio thread. */
    fun analyze(): AudioFrameAnalysis {
        val bars = analyzer.read()
        fun mean(from: Int, to: Int): Float {
            var sum = 0f
            for (i in from until to) sum += bars[i]
            return sum / (to - from)
        }
        val bass = mean(0, 8)
        val onset = ((bass - bassAverage * 1.06f) * 5f).coerceIn(0f, 1f)
        bassAverage = bassAverage * 0.86f + bass * 0.14f
        return AudioFrameAnalysis(bars.asList(), bass, mean(8, 20), mean(20, 32), max(onset, bass * 0.6f).coerceIn(0f, 1f))
    }

    private companion object {
        const val CHUNK = 256
        const val RAMP_SECONDS = 0.008
        const val MAX_EXACT_FILTERS = 96
        const val MAX_KERNELS = 3
        const val MIN_RATE = 4_000
        const val MAX_RATE = 192_000
    }
}
