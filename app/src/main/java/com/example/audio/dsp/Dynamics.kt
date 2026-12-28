package com.example.audio.dsp

import com.example.model.AgcStrength
import com.example.model.DynamicEqBandParams
import com.example.model.EffectIntensity
import com.example.model.FetCompressorConfig
import com.example.model.MbcBandConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Gain change of a compressor in dB (zero or negative) for a given level, with a rounded transition. */
internal fun compressorGainDb(levelDb: Double, thresholdDb: Double, ratio: Double, kneeDb: Double): Double {
    val over = levelDb - thresholdDb
    val slope = 1.0 / ratio - 1.0
    return when {
        2.0 * over <= -kneeDb -> 0.0
        2.0 * abs(over) < kneeDb -> slope * (over + kneeDb / 2.0) * (over + kneeDb / 2.0) / (2.0 * kneeDb)
        else -> slope * over
    }
}

/** What a compressor does to a steady sound. Both engines take their settings from here. */
internal data class CompressorCurve(val thresholdDb: Double, val ratio: Double, val kneeDb: Double, val makeupDb: Double) {
    fun reductionDb(levelDb: Double): Double = compressorGainDb(levelDb, thresholdDb, ratio, kneeDb)

    companion object {
        private fun ratio(ratio: Float, scale: Double) = (1.0 + (max(1f, ratio) - 1.0) * scale).coerceIn(1.0, 20.0)

        private fun thresholdOffsetDb(intensity: EffectIntensity) = when (intensity) {
            EffectIntensity.SLIGHT -> 4.0
            EffectIntensity.MODERATE -> 0.0
            EffectIntensity.EXTREME -> -6.0
        }

        private fun ratioScale(intensity: EffectIntensity) = when (intensity) {
            EffectIntensity.SLIGHT -> 0.75
            EffectIntensity.MODERATE -> 1.0
            EffectIntensity.EXTREME -> 1.45
        }

        /** Levels are average (RMS) levels. */
        fun multiband(c: MbcBandConfig, intensity: EffectIntensity) = CompressorCurve(
            thresholdDb = c.thresholdDb + thresholdOffsetDb(intensity) - c.preGainDb,
            ratio = ratio(c.ratio, ratioScale(intensity)),
            kneeDb = 4.0,
            makeupDb = c.preGainDb + c.postGainDb.toDouble() * intensity.gainMultiplier
        )

        /** Levels are peak levels. */
        fun fet(c: FetCompressorConfig, intensity: EffectIntensity) = CompressorCurve(
            thresholdDb = c.thresholdDb + thresholdOffsetDb(intensity),
            ratio = ratio(c.ratio, ratioScale(intensity)),
            kneeDb = c.kneeDb.toDouble().coerceIn(0.1, 24.0),
            makeupDb = c.makeupGainDb.toDouble() * intensity.gainMultiplier
        )
    }
}

/**
 * A peak limiter that sees peaks coming. The gain is already down when a peak arrives and returns slowly, so the
 * waveform is turned down instead of bent out of shape. No output sample exceeds the ceiling.
 */
internal class LookAheadLimiter : Stage() {
    private var window = 1
    private var release = 0.0
    private val delayL = DoubleArray(MAX_WINDOW)
    private val delayR = DoubleArray(MAX_WINDOW)
    private val envelope = DoubleArray(MAX_WINDOW) { 1.0 }
    private var pos = 0
    private var held = 1.0
    private var sum = 1.0

    // Sliding minimum: candidates in rising order, oldest first.
    private val queueGain = DoubleArray(MAX_WINDOW + 1)
    private val queueTime = LongArray(MAX_WINDOW + 1)
    private var queueHead = 0
    private var queueSize = 0
    private var time = 0L

    val ceiling = Ramp(1.0)
    override val latency: Int get() = window - 1

    /** Lowest gain since the last call of [takeReductionDb]. */
    private var lowest = 1.0

    fun configure(sampleRate: Int) {
        window = (sampleRate * LOOK_AHEAD_SECONDS).toInt().coerceIn(1, MAX_WINDOW)
        release = 1.0 - exp(-1.0 / (sampleRate * RELEASE_SECONDS))
        reset()
    }

    override fun reset() {
        delayL.fill(0.0)
        delayR.fill(0.0)
        envelope.fill(1.0)
        sum = window.toDouble()
        pos = 0
        held = 1.0
        queueHead = 0
        queueSize = 0
        lowest = 1.0
    }

    fun takeReductionDb(): Double = DspMath.linToDb(lowest).also { lowest = 1.0 }

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        val slots = queueGain.size
        for (i in 0 until n) {
            val peak = max(abs(l[i]), abs(r[i]))
            val top = ceiling.next()
            val gain = if (peak > top) top / peak else 1.0

            while (queueSize > 0 && queueGain[(queueHead + queueSize - 1) % slots] >= gain) queueSize--
            val tail = (queueHead + queueSize) % slots
            queueGain[tail] = gain
            queueTime[tail] = time
            queueSize++
            if (queueTime[queueHead] <= time - window) {
                queueHead = (queueHead + 1) % slots
                queueSize--
            }
            time++

            val minimum = queueGain[queueHead]
            held = if (minimum < held) minimum else {
                val next = held + (minimum - held) * release
                if (minimum - next < 1e-9) minimum else next
            }
            sum += held - envelope[pos]
            envelope[pos] = held
            delayL[pos] = l[i]
            delayR[pos] = r[i]
            pos++
            if (pos == window) {
                pos = 0
                // Adding and subtracting for hours would let rounding errors pile up.
                sum = 0.0
                for (k in 0 until window) sum += envelope[k]
            }
            val smooth = min(1.0, sum / window)
            if (smooth < lowest) lowest = smooth
            l[i] = delayL[pos] * smooth
            r[i] = delayR[pos] * smooth
        }
    }

    private companion object {
        const val LOOK_AHEAD_SECONDS = 0.004
        const val RELEASE_SECONDS = 0.090
        const val MAX_WINDOW = 1024
    }
}

/** Five-band compressor. The bands add up to the original signal when nothing is being compressed. */
internal class MultibandCompressor(chunk: Int) : Stage() {
    private class Band(chunk: Int) {
        val l = DoubleArray(chunk)
        val r = DoubleArray(chunk)
        val level = LevelFollower()
        var curve = CompressorCurve(0.0, 1.0, 4.0, 0.0)
        var reductionDb = 0.0
        var gain = 1.0
    }

    private val bands = Array(BANDS) { Band(chunk) }
    private val lows = Array(BANDS - 1) { BiquadCascade(2) }
    private val highs = Array(BANDS - 1) { BiquadCascade(2) }

    /** The lower bands take the detour that the higher ones took, so all of them arrive in phase. */
    private val alignment = Array(BANDS - 1) { BiquadCascade(BANDS - 2) }
    private var attack = 0.0
    private var release = 0.0

    fun configure(config: List<MbcBandConfig>, intensity: EffectIntensity, sampleRate: Int) {
        val rate = sampleRate.toDouble()
        val cuts = crossovers(config, rate)
        for (i in 0 until BANDS - 1) {
            lows[i].setSections(List(2) { BiquadDesign.lowPass(rate, cuts[i], BUTTERWORTH) }, sampleRate)
            highs[i].setSections(List(2) { BiquadDesign.highPass(rate, cuts[i], BUTTERWORTH) }, sampleRate)
            alignment[i].setSections((i + 1 until BANDS - 1).map { BiquadDesign.allPass(rate, cuts[it], BUTTERWORTH) }, sampleRate)
        }
        for (i in 0 until BANDS) {
            bands[i].curve = CompressorCurve.multiband(band(config, i), intensity)
            bands[i].level.configure(0.012, rate)
        }
        attack = 1.0 - exp(-CONTROL / (rate * 0.006))
        release = 1.0 - exp(-CONTROL / (rate * 0.110))
    }

    override fun reset() {
        for (c in lows) c.reset()
        for (c in highs) c.reset()
        for (c in alignment) c.reset()
        for (b in bands) {
            b.level.reset()
            b.reductionDb = 0.0
            b.gain = DspMath.dbToLin(b.curve.makeupDb)
        }
    }

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        for (i in 0 until BANDS - 1) {
            val b = bands[i]
            l.copyInto(b.l, 0, 0, n)
            r.copyInto(b.r, 0, 0, n)
            lows[i].process(b.l, b.r, n)
            highs[i].process(l, r, n)
            alignment[i].process(b.l, b.r, n)
        }
        val top = bands[BANDS - 1]
        l.copyInto(top.l, 0, 0, n)
        r.copyInto(top.r, 0, 0, n)
        l.fill(0.0, 0, n)
        r.fill(0.0, 0, n)
        for (b in bands) {
            var from = 0
            while (from < n) {
                val len = min(CONTROL, n - from)
                val db = b.level.feed(b.l, b.r, from, len)
                val wanted = b.curve.reductionDb(db)
                b.reductionDb += (wanted - b.reductionDb) * if (wanted < b.reductionDb) attack else release
                val next = DspMath.dbToLin(b.reductionDb + b.curve.makeupDb)
                val step = (next - b.gain) / len
                for (i in from until from + len) {
                    b.gain += step
                    l[i] += b.l[i] * b.gain
                    r[i] += b.r[i] * b.gain
                }
                b.gain = next
                from += len
            }
        }
    }

    companion object {
        const val BANDS = 5
        private const val CONTROL = 16
        private const val BUTTERWORTH = 0.7071067811865476
        private val DEFAULT_CUTS = floatArrayOf(90f, 280f, 1200f, 4500f)

        fun band(config: List<MbcBandConfig>, i: Int): MbcBandConfig =
            config.getOrNull(i) ?: MbcBandConfig("", DEFAULT_CUTS.getOrElse(i) { 20_000f })

        /** Upper limits of the first four bands, at least a quarter octave apart. */
        fun crossovers(config: List<MbcBandConfig>, rate: Double): DoubleArray {
            var previous = 20.0
            return DoubleArray(BANDS - 1) { i ->
                max(previous * 1.2, band(config, i).cutoffHz.toDouble()).coerceAtMost(rate * 0.45).also { previous = it }
            }
        }
    }
}

/** Running average power of the louder channel, in dB relative to a full-scale square wave. */
internal class LevelFollower {
    private var keep = 0.0
    private var power = 0.0

    fun configure(seconds: Double, sampleRate: Double) {
        keep = DspMath.timeConstant(seconds, sampleRate)
    }

    fun reset() {
        power = 0.0
    }

    fun feed(l: DoubleArray, r: DoubleArray, from: Int, len: Int): Double {
        for (i in from until from + len) power = power * keep + max(l[i] * l[i], r[i] * r[i]) * (1.0 - keep)
        return 10.0 * log10(max(power, 1e-20))
    }
}

/** Fast single-band compressor in the style of a FET unit: follows peaks. */
internal class FetCompressor : Stage() {
    private var curve = CompressorCurve(0.0, 1.0, 6.0, 0.0)
    private var attack = 0.0
    private var release = 0.0
    private var envelope = 0.0
    private var gain = 1.0

    fun configure(c: FetCompressorConfig, intensity: EffectIntensity, sampleRate: Int) {
        curve = CompressorCurve.fet(c, intensity)
        attack = DspMath.timeConstant(max(0.1f, c.attackMs) / 1000.0, sampleRate.toDouble())
        release = DspMath.timeConstant(max(5f, c.releaseMs) / 1000.0, sampleRate.toDouble())
    }

    override fun reset() {
        envelope = 0.0
        gain = DspMath.dbToLin(curve.makeupDb)
    }

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        var from = 0
        while (from < n) {
            val len = min(CONTROL, n - from)
            for (i in from until from + len) {
                val peak = max(abs(l[i]), abs(r[i]))
                val keep = if (peak > envelope) attack else release
                envelope = keep * envelope + (1.0 - keep) * peak
            }
            val next = DspMath.dbToLin(curve.reductionDb(DspMath.linToDb(envelope)) + curve.makeupDb)
            val step = (next - gain) / len
            for (i in from until from + len) {
                gain += step
                l[i] *= gain
                r[i] *= gain
            }
            gain = next
            from += len
        }
    }

    private companion object {
        const val CONTROL = 8
    }
}

/**
 * Automatic gain control on perceived loudness (ITU-R BS.1770). Every strength ends at the same target;
 * the strength decides how quickly.
 */
internal class LoudnessLeveler(chunk: Int) : Stage() {
    private val weighting = BiquadCascade(2)
    private val kl = DoubleArray(chunk)
    private val kr = DoubleArray(chunk)
    private var targetLufs = -14.0
    private var maxGainDb = 12.0
    private var hop = 480
    private var keep = 0.0
    private var approach = 0.0

    private var filled = 0
    private var energy = 0.0
    private var average = 0.0
    private var weight = 0.0
    private var gainDb = 0.0
    private var gain = 1.0
    private var step = 0.0

    fun configure(target: Double, maxGain: Int, strength: AgcStrength, sampleRate: Int) {
        targetLufs = target
        maxGainDb = DspMath.linToDb(maxGain.coerceIn(1, 16).toDouble())
        hop = max(1, sampleRate / 100)
        keep = exp(-0.01 / strength.windowSeconds)
        approach = 1.0 - exp(-0.01 / strength.smoothingSeconds)
        weighting.setSections(KWeighting.sections(sampleRate.toDouble()), sampleRate)
    }

    override fun reset() {
        weighting.reset()
        filled = 0
        energy = 0.0
        average = 0.0
        weight = 0.0
        gainDb = 0.0
        gain = 1.0
        step = 0.0
    }

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        l.copyInto(kl, 0, 0, n)
        r.copyInto(kr, 0, 0, n)
        weighting.process(kl, kr, n)
        for (i in 0 until n) {
            energy += kl[i] * kl[i] + kr[i] * kr[i]
            if (++filled == hop) update()
            gain += step
            l[i] *= gain
            r[i] *= gain
        }
    }

    private fun update() {
        val block = energy / hop
        energy = 0.0
        filled = 0
        // Below the gate there is no music to judge, so the gain stays where it is instead of pulling up noise.
        if (LoudnessMeter.lufs(block) > GATE_LUFS) {
            average = average * keep + block * (1.0 - keep)
            weight = weight * keep + (1.0 - keep)
            val wanted = (targetLufs - LoudnessMeter.lufs(average / weight)).coerceIn(-MAX_CUT_DB, maxGainDb)
            gainDb += (wanted - gainDb) * approach
        }
        step = (DspMath.dbToLin(gainDb) - gain) / hop
    }

    private companion object {
        const val GATE_LUFS = -58.0
        const val MAX_CUT_DB = 18.0
    }
}

/** Integrated loudness of a stereo recording with both gates of ITU-R BS.1770-4. */
class LoudnessMeter(private val sampleRate: Int) {
    private val weighting = BiquadCascade(2).apply { setSections(KWeighting.sections(sampleRate.toDouble()), sampleRate) }
    private val hop = sampleRate / 10
    private val hops = ArrayList<Double>()
    private var energy = 0.0
    private var filled = 0

    fun add(pcm: FloatArray, frames: Int) {
        val l = DoubleArray(frames) { pcm[it * 2].toDouble() }
        val r = DoubleArray(frames) { pcm[it * 2 + 1].toDouble() }
        weighting.process(l, r, frames)
        for (i in 0 until frames) {
            energy += l[i] * l[i] + r[i] * r[i]
            if (++filled == hop) {
                hops += energy / hop
                energy = 0.0
                filled = 0
            }
        }
    }

    fun integratedLufs(): Double {
        val blocks = hops.windowed(4) { it.average() }.filter { lufs(it) > -70.0 }
        if (blocks.isEmpty()) return Double.NEGATIVE_INFINITY
        val gate = lufs(blocks.average()) - 10.0
        return lufs(blocks.filter { lufs(it) > gate }.average())
    }

    companion object {
        fun lufs(meanSquareSum: Double): Double = -0.691 + 10.0 * log10(max(meanSquareSum, 1e-20))
    }
}

/** Turns single EQ bands down while they are louder than their threshold. */
internal class DynamicEq : Stage() {
    private val frequencies = DoubleArray(BANDS)
    private val detectors = Array(BANDS) { Biquad.IDENTITY }
    private val z = DoubleArray(BANDS * 2)
    private val power = DoubleArray(BANDS)
    private val attack = DoubleArray(BANDS)
    private val release = DoubleArray(BANDS)
    private val threshold = DoubleArray(BANDS)
    private val cut = DoubleArray(BANDS)
    private val filters = BiquadCascade(BANDS)
    private var rate = 48_000.0
    private var bands = 0

    fun configure(frequenciesHz: List<Int>, params: List<DynamicEqBandParams>, sampleRate: Int) {
        rate = sampleRate.toDouble()
        bands = min(BANDS, frequenciesHz.count { it < rate * 0.45 })
        for (b in 0 until bands) {
            val p = params.getOrElse(b) { DynamicEqBandParams() }
            frequencies[b] = frequenciesHz[b].toDouble()
            detectors[b] = bandPass(frequencies[b])
            attack[b] = 1.0 - DspMath.timeConstant(max(0.5f, p.attackMs) / 1000.0, rate)
            release[b] = 1.0 - DspMath.timeConstant(max(5f, p.releaseMs) / 1000.0, rate)
            threshold[b] = p.thresholdDb.toDouble()
        }
    }

    private fun bandPass(hz: Double): Biquad {
        val w = 2.0 * PI * hz / rate
        val alpha = sin(w) / (2.0 * Q)
        val a0 = 1.0 + alpha
        return Biquad(alpha / a0, 0.0, -alpha / a0, -2.0 * cos(w) / a0, (1.0 - alpha) / a0)
    }

    override fun reset() {
        z.fill(0.0)
        power.fill(0.0)
        cut.fill(0.0)
        for (b in 0 until BANDS) filters.setSectionNow(b, Biquad.IDENTITY)
        filters.reset()
    }

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        for (b in 0 until bands) {
            val d = detectors[b]
            var z1 = z[b * 2]
            var z2 = z[b * 2 + 1]
            var p = power[b]
            for (i in 0 until n) {
                val x = (l[i] + r[i]) * 0.5
                val y = d.b0 * x + z1
                z1 = -d.a1 * y + z2
                z2 = d.b2 * x - d.a2 * y
                val e = y * y
                p += (e - p) * if (e > p) attack[b] else release[b]
            }
            z[b * 2] = z1
            z[b * 2 + 1] = z2
            power[b] = p
            // Level of a full-scale sine is 0 dB.
            val over = 10.0 * log10(max(2.0 * p, 1e-20)) - threshold[b]
            val wanted = (max(0.0, over) * AMOUNT).coerceAtMost(MAX_CUT_DB)
            if (abs(wanted - cut[b]) > 0.05) {
                cut[b] = wanted
                filters.setSectionNow(b, BiquadDesign.peakingOctaves(rate, frequencies[b], -wanted, 1.0))
            }
        }
        filters.process(l, r, n)
    }

    companion object {
        const val BANDS = 10
        private const val Q = 1.41

        /** Part of the excess over the threshold that is taken away. */
        const val AMOUNT = 0.45
        private const val MAX_CUT_DB = 18.0
    }
}

