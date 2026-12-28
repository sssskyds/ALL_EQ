package com.example.audio.hal

import com.example.audio.dsp.CompressorCurve
import com.example.audio.dsp.DspMath
import com.example.audio.dsp.DspSetup
import com.example.audio.dsp.DynamicEq
import com.example.audio.dsp.MultibandCompressor
import com.example.audio.dsp.ToneCurve
import com.example.audio.dsp.ToneEngine
import com.example.model.AgcStrength
import com.example.model.DspConfig
import com.example.model.DynamicEqBandParams
import com.example.model.HalPrecision
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * How Android's DynamicsProcessing effect divides the frequency range.
 *
 * The effect cuts the sound into blocks and changes the volume of each frequency step ("bin") of a block. A band
 * between two bins has no bin of its own and does nothing. So the bands follow the bins in the bass, and above that
 * they are a sixth of an octave wide.
 *
 * That needs more bands than some phones support in one equalizer stage. The effect has two stages, so the first one
 * shapes the whole range in larger steps and the second one adds the detail in the upper part.
 */
data class HalLayout(val precision: HalPrecision, val sampleRate: Int) {
    val frameMs: Float get() = precision.frameMs

    /** The effect rounds the block up to the next power of two. */
    val blockSize: Int = run {
        var n = 8
        while (n < frameMs * sampleRate / 1000f) n *= 2
        n
    }
    val binHz: Double = sampleRate.toDouble() / blockSize

    /** First and last bin of every step that can be set on its own. */
    val steps: List<IntRange> = buildList {
        val last = min(blockSize / 2, (0.5 + MAX_HZ / binHz).toInt())
        var start = 0
        while (start <= last) {
            var end = start
            while (end < last && end + 0.5 < (start - 0.5) * STEP_RATIO) end++
            add(start..end)
            start = end + 1
        }
    }

    /** The steps that share one band in the first and in the second equalizer stage. */
    val first: List<IntRange>
    val second: List<IntRange>

    init {
        val refined = if (steps.size <= MAX_BANDS) 0 else MAX_BANDS - 1
        val plain = steps.size - refined
        var group = 1
        while (plain + (refined + group - 1) / group > MAX_BANDS) group++
        first = List(plain) { it..it } + (plain until steps.size step group).map { it..min(it + group - 1, steps.lastIndex) }
        second = listOf(0 until plain) + List(refined) { plain + it..plain + it }
    }

    val firstCutoffsHz: FloatArray = cutoffs(first)
    val secondCutoffsHz: FloatArray = cutoffs(second)

    /** Upper limits in Hz. A quarter bin of margin keeps the effect's rounding from moving a limit. */
    private fun cutoffs(bands: List<IntRange>) = FloatArray(bands.size) { i ->
        if (i == bands.lastIndex) MAX_HZ.toFloat() else ((steps[bands[i].last].last + 0.25) * binHz).toFloat()
    }

    companion object {
        /** Some phones accept more bands but only use the first 32 of a stage. */
        const val MAX_BANDS = 32
        private const val MAX_HZ = 20_000.0
        private val STEP_RATIO = 2.0.pow(1.0 / 6.0)
    }
}

data class HalCompressorBand(
    val cutoffHz: Float,
    val attackMs: Float,
    val releaseMs: Float,
    val ratio: Float,
    val thresholdDb: Float,
    val kneeDb: Float,
    val postGainDb: Float
)

/**
 * Strength of all surround effects together, 0 to 100 percent. Android offers one control for them, so the strongest
 * one decides. An imager band at 50 percent is neutral.
 */
fun surroundPercent(c: DspConfig): Int {
    val ce = c.classicEnhancers
    val surround = c.surroundIntensity.wetMultiplier
    return maxOf(
        if (c.virtualizerEnabled) c.stereoWidth * surround else 0f,
        if (c.vheEnabled) c.vheQuality.level * 20 * surround else 0f,
        if (c.differentialSurroundEnabled) c.differentialDelayMs * 5 * c.differentialIntensity.wetMultiplier else 0f,
        if (c.stereoImagerEnabled) (c.imagerMidWidth + c.imagerHighWidth - 100) * c.imagerIntensity.wetMultiplier else 0f,
        if (ce.xWideEnabled) ce.xWideLevel * ce.xWideIntensity.wetMultiplier else 0f,
        if (ce.bbeVivaEnabled) ce.bbeVivaLevel * ce.bbeVivaIntensity.wetMultiplier else 0f
    ).roundToInt().coerceIn(0, 100)
}

data class HalLimiter(val attackMs: Float, val releaseMs: Float, val ratio: Float, val thresholdDb: Float)

/** Everything Android's effect is told, as plain numbers. Index 0 is the left channel, 1 the right one. */
class HalPlan(
    val inputGainDb: Float,
    val firstEqDb: Array<FloatArray>,
    val compressor: List<HalCompressorBand>,
    /** Fine steps of the equalizer together with output gain and balance. */
    val secondEqDb: Array<FloatArray>,
    val limiter: HalLimiter?,
    /** Output gain and balance alone, for phones where only one equalizer stage works. */
    val outputDb: FloatArray
) {
    companion object {
        /** Bands reserved in the compressor stage; how many of them work depends on the settings. */
        const val COMPRESSOR_BANDS = DynamicEq.BANDS
        private const val MAX_HZ = 20_000f

        /**
         * Translates a sound to what the effect can do. The order matches the in-app chain: headroom, tone, compressor,
         * output gain and balance, limiter.
         *
         * [widenDb] raises alternating frequency ranges on one side and lowers them on the other. It stands in for
         * the surround effects where Android's virtualizer is not available.
         */
        fun build(setup: DspSetup, layout: HalLayout, widenDb: Double = 0.0): HalPlan {
            val cfg = setup.config
            val curve = ToneCurve(setup, ToneEngine.SYSTEM_WIDE)
            val pan = cfg.channelPan.coerceIn(-1f, 1f).toDouble()
            val output = (cfg.outputGainDb + cfg.masterGateDb).toDouble().coerceIn(-24.0, 24.0)
            val tone = DoubleArray(layout.steps.size) { meanDb(curve, layout.steps[it], layout.binHz) - curve.preampDb }

            val first = Array(2) { FloatArray(layout.first.size) }
            val second = Array(2) { FloatArray(layout.second.size) }
            val outputDb = FloatArray(2)
            for (channel in 0..1) {
                val side = if (channel == 0) 1.0 else -1.0
                val level = output + DspMath.linToDb(1.0 - max(0.0, pan * side) * 0.88)
                outputDb[channel] = level.toFloat()
                val wanted = DoubleArray(tone.size) { i ->
                    val middle = (layout.steps[i].first + layout.steps[i].last) / 2.0 * layout.binHz
                    (tone[i] + side * widenDb * wideningSign(middle)).coerceIn(-60.0, 40.0)
                }
                val coarse = DoubleArray(tone.size)
                layout.first.forEachIndexed { band, steps ->
                    val mean = steps.sumOf { wanted[it] } / (steps.last - steps.first + 1)
                    first[channel][band] = mean.toFloat()
                    for (i in steps) coarse[i] = mean
                }
                layout.second.forEachIndexed { band, steps ->
                    val detail = steps.sumOf { wanted[it] - coarse[it] } / (steps.last - steps.first + 1)
                    second[channel][band] = (detail + level).toFloat()
                }
            }
            val headroom = curve.headroomDb(abs(widenDb))
            val compressor = compressor(cfg, layout.sampleRate)
            val boost = headroom + curve.peakDb + abs(widenDb) + output + (compressor.maxOfOrNull { it.postGainDb } ?: 0f)
            return HalPlan(
                inputGainDb = (headroom + curve.preampDb).toFloat(),
                firstEqDb = first,
                compressor = compressor,
                secondEqDb = second,
                limiter = limiter(cfg, boost),
                outputDb = outputDb
            )
        }

        /** The curve within one step: exact where the user set a value, otherwise the average. */
        private fun meanDb(curve: ToneCurve, bins: IntRange, binHz: Double): Double {
            val low = (bins.first - 0.5) * binHz
            val high = (bins.last + 0.5) * binHz
            val anchors = curve.anchorsHz.filter { it >= low && it < high }
            if (anchors.isNotEmpty()) return anchors.sumOf { curve.db(it) } / anchors.size
            var sum = 0.0
            for (k in 0 until SAMPLES) sum += curve.db((low + (high - low) * (k + 0.5) / SAMPLES).coerceIn(20.0, 20_000.0))
            return sum / SAMPLES
        }

        private const val SAMPLES = 16

        private fun wideningSign(hz: Double): Double {
            if (hz < 250.0 || hz > 12_500.0) return 0.0
            return if ((DspMath.octaves(hz, 250.0) * 1.5).toInt() % 2 == 0) 1.0 else -1.0
        }

        /**
         * The effect's limiter looks at the average level of a block, which is about 9 dB below the peaks of loud
         * music. Without a [boostDb] nothing can exceed full scale, so it then stays out of the way.
         */
        private fun limiter(cfg: DspConfig, boostDb: Double): HalLimiter? {
            if (!cfg.limiterEnabled && !cfg.agcEnabled) return null
            val ceiling = when {
                cfg.agcEnabled && cfg.limiterEnabled -> min(cfg.limiterThresholdDb, cfg.agcMaxOutputDb)
                cfg.agcEnabled -> cfg.agcMaxOutputDb
                else -> cfg.limiterThresholdDb
            }.toDouble().coerceIn(-24.0, 0.0)
            val needed = boostDb - ceiling - 1.0
            return HalLimiter(attackMs = 1f, releaseMs = 60f, ratio = 20f, thresholdDb = (ceiling - (needed * 3.0).coerceIn(0.0, 9.0)).toFloat())
        }

        private class Step(val curve: CompressorCurve, val attackMs: Float, val releaseMs: Float)

        private fun compressor(cfg: DspConfig, sampleRate: Int): List<HalCompressorBand> {
            val dynamic = cfg.eqMode.isDynamic
            val fet = if (!cfg.fetCompressor.enabled) null else {
                val c = CompressorCurve.fet(cfg.fetCompressor, cfg.fetIntensity)
                Step(c.copy(thresholdDb = c.thresholdDb - PEAK_TO_AVERAGE_DB), cfg.fetCompressor.attackMs, cfg.fetCompressor.releaseMs)
            }
            val cuts = MultibandCompressor.crossovers(cfg.mbcBands, sampleRate.toDouble())
            fun multiband(i: Int) = Step(CompressorCurve.multiband(MultibandCompressor.band(cfg.mbcBands, i), cfg.mbcIntensity), 6f, 110f)
            // One band out of several carries only a part of the sound.
            fun share(step: Step, db: Double) = Step(step.curve.copy(thresholdDb = step.curve.thresholdDb - db), step.attackMs, step.releaseMs)

            return when {
                dynamic -> {
                    val hz = cfg.eqMode.frequenciesHz
                    hz.indices.map { i ->
                        val p = cfg.dynamicEqBands.getOrElse(i) { DynamicEqBandParams() }
                        // The dynamic EQ calls a full-scale sine 0 dB; its average level is 3 dB lower.
                        val own = Step(CompressorCurve(p.thresholdDb - 3.0, 1.0 / (1.0 - DynamicEq.AMOUNT), 2.0, 0.0), p.attackMs, p.releaseMs)
                        val steps = listOfNotNull(
                            own,
                            if (cfg.mbcEnabled) multiband(cuts.count { it < hz[i] }) else null,
                            fet?.let { share(it, 7.0) }
                        )
                        band(if (i == hz.lastIndex) MAX_HZ else sqrt(hz[i].toFloat() * hz[i + 1]), steps)
                    }
                }
                cfg.mbcEnabled -> List(MultibandCompressor.BANDS) { i ->
                    band(if (i < cuts.size) cuts[i].toFloat() else MAX_HZ, listOfNotNull(multiband(i), fet?.let { share(it, 5.0) }))
                }
                cfg.agcEnabled || fet != null -> listOf(band(MAX_HZ, listOfNotNull(if (cfg.agcEnabled) automaticGain(cfg) else null, fet)))
                else -> emptyList()
            }
        }

        /**
         * Automatic gain as a slow compressor: everything above "target minus maximum gain" ends up at the target.
         * It is left out when several bands are compressed, because it would then flatten the tone instead of the level.
         */
        private fun automaticGain(cfg: DspConfig): Step {
            val gain = DspMath.linToDb(cfg.agcMaxGainX.coerceIn(1, 16).toDouble())
            // A faster release lets the level rise more between beats, so the threshold has to be lower.
            val offset = when (cfg.agcStrength) {
                AgcStrength.SLIGHT -> 1.4
                AgcStrength.MODERATE -> 2.0
                AgcStrength.EXTREME -> 3.1
            }
            return Step(
                CompressorCurve(cfg.targetLufs - gain - offset, 20.0, 6.0, gain),
                attackMs = 150f,
                releaseMs = (cfg.agcStrength.windowSeconds * 1000.0).toFloat()
            )
        }

        private const val PEAK_TO_AVERAGE_DB = 5.5

        /** Several compressors in a row become one that treats full-scale sound the same way. */
        private fun band(cutoffHz: Float, steps: List<Step>): HalCompressorBand {
            var threshold = 0.0
            var makeup = 0.0
            var level = 0.0
            for (s in steps) {
                threshold = min(threshold, s.curve.thresholdDb - makeup)
                level += s.curve.reductionDb(level) + s.curve.makeupDb
                makeup += s.curve.makeupDb
            }
            val reduction = max(0.0, makeup - level)
            val only = steps.singleOrNull()
            val ratio = only?.curve?.ratio ?: if (threshold > -0.5) 1.0 else 1.0 / max(0.05, 1.0 - reduction / -threshold)
            return HalCompressorBand(
                cutoffHz = cutoffHz,
                attackMs = steps.minOf { it.attackMs },
                releaseMs = steps.maxOf { it.releaseMs },
                ratio = ratio.coerceIn(1.0, 20.0).toFloat(),
                thresholdDb = threshold.coerceIn(-80.0, 0.0).toFloat(),
                kneeDb = steps.maxOf { it.curve.kneeDb }.toFloat(),
                postGainDb = makeup.toFloat()
            )
        }
    }
}
