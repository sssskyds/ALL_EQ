package com.example.audio.dsp

import com.example.model.AnalogXLevel
import com.example.model.EffectIntensity
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Half-band FIR filter that doubles or halves the sample rate of one channel.
 * Every second coefficient of such a filter is zero, which makes it cheap.
 */
internal class HalfBand(private val pairs: Int, beta: Double, chunk: Int) {
    private val taps = DoubleArray(pairs) { j ->
        val offset = 2 * j + 1
        val x = PI * offset / 2.0
        val u = offset.toDouble() / (2 * pairs)
        0.5 * sin(x) / x * bessel(beta * sqrt(1.0 - u * u)) / bessel(beta)
    }
    private val reach = 2 * pairs - 1
    private val history = DoubleArray(4 * pairs + chunk * 2)
    private val up = DoubleArray(2 * pairs + chunk)

    init {
        // Exactly unity gain at zero frequency.
        val sum = 0.5 + 2.0 * taps.sum()
        for (j in taps.indices) taps[j] *= 0.5 / (sum - 0.5)
    }

    fun reset() {
        history.fill(0.0)
        up.fill(0.0)
    }

    /** Writes 2n samples; the delay is 2 * pairs - 1 output samples. */
    fun upsample(x: DoubleArray, n: Int, out: DoubleArray) {
        val keep = 2 * pairs
        x.copyInto(up, keep, 0, n)
        for (m in 0 until n) {
            val at = keep + m
            var sum = 0.0
            for (j in 0 until pairs) sum += taps[j] * (up[at - (pairs - 1 - j)] + up[at - (pairs + j)])
            out[2 * m] = 2.0 * sum
            out[2 * m + 1] = up[at + 1 - pairs]
        }
        up.copyInto(up, 0, n, n + keep)
    }

    /** Reads 2n samples and writes n; the delay is 2 * pairs - 1 input samples. */
    fun downsample(x: DoubleArray, n: Int, out: DoubleArray) {
        val keep = 4 * pairs
        x.copyInto(history, keep, 0, 2 * n)
        for (m in 0 until n) {
            val center = keep + 2 * m - reach
            var sum = 0.5 * history[center]
            for (j in 0 until pairs) sum += taps[j] * (history[center + 2 * j + 1] + history[center - 2 * j - 1])
            out[m] = sum
        }
        history.copyInto(history, 0, 2 * n, 2 * n + keep)
    }

    private companion object {
        fun bessel(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            for (k in 1..40) {
                term *= (x / (2.0 * k)).pow(2)
                sum += term
            }
            return sum
        }
    }
}

/**
 * Soft saturation. Quiet sounds pass unchanged; louder ones gain harmonics. The curve runs at four times the sample
 * rate (twice at 96 kHz), because harmonics above the limit of the original rate would fold back as wrong notes.
 */
internal class Saturation(private val chunk: Int) : Stage() {
    private var drive = 1.0
    private var bias = 0.0
    private var makeup = 1.0
    private var factor = 4

    private val outerUp = Array(2) { HalfBand(24, 6.5, chunk) }
    private val outerDown = Array(2) { HalfBand(24, 6.5, chunk) }
    private val innerUp = Array(2) { HalfBand(5, 6.0, chunk * 2) }
    private val innerDown = Array(2) { HalfBand(5, 6.0, chunk * 2) }
    private val twice = DoubleArray(chunk * 2)
    private val fourTimes = DoubleArray(chunk * 4)
    private val dcIn = DoubleArray(2)
    private val dcOut = DoubleArray(2)
    private var dcKeep = 0.999

    override val latency: Int get() = when (factor) {
        4 -> 51
        2 -> 47
        else -> 0
    }

    /** Even harmonics from a slightly off-centre curve, like a single-ended tube. */
    fun tube(intensity: EffectIntensity, sampleRate: Int) = when (intensity) {
        EffectIntensity.SLIGHT -> set(0.9, 0.06, sampleRate)
        EffectIntensity.MODERATE -> set(1.4, 0.10, sampleRate)
        EffectIntensity.EXTREME -> set(2.2, 0.16, sampleRate)
    }

    /** Odd harmonics from a symmetrical curve, like a push-pull amplifier. */
    fun amplifier(level: AnalogXLevel, sampleRate: Int) = when (level) {
        AnalogXLevel.SLIGHT -> set(1.0, 0.0, sampleRate)
        AnalogXLevel.MODERATE -> set(1.5, 0.0, sampleRate)
        AnalogXLevel.EXTREME -> set(2.3, 0.0, sampleRate)
    }

    private fun set(newDrive: Double, newBias: Double, sampleRate: Int) {
        drive = newDrive
        bias = newBias
        factor = if (sampleRate <= 50_000) 4 else if (sampleRate <= 100_000) 2 else 1
        dcKeep = 1.0 - 2.0 * PI * 5.0 / sampleRate
        makeup = 1.0
        // A tone at -12 dBFS keeps its level, so switching this on is not simply "louder" or "quieter".
        var fundamental = 0.0
        val steps = 256
        for (i in 0 until steps) {
            val s = sin(2.0 * PI * (i + 0.5) / steps)
            fundamental += shape(0.25 * s) * s
        }
        makeup = 0.25 / (2.0 * fundamental / steps)
    }

    private fun shape(x: Double): Double {
        val u = x * drive + bias
        val slope = 1.0 + bias * bias
        val atRest = bias / sqrt(slope)
        return (u / sqrt(1.0 + u * u) - atRest) * slope * sqrt(slope) / drive * makeup
    }

    override fun reset() {
        for (c in 0..1) {
            outerUp[c].reset(); outerDown[c].reset(); innerUp[c].reset(); innerDown[c].reset()
            dcIn[c] = 0.0
            dcOut[c] = 0.0
        }
    }

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        channel(0, l, n)
        channel(1, r, n)
    }

    private fun channel(c: Int, x: DoubleArray, n: Int) {
        when (factor) {
            4 -> {
                outerUp[c].upsample(x, n, twice)
                innerUp[c].upsample(twice, 2 * n, fourTimes)
                shapeAll(fourTimes, 4 * n)
                innerDown[c].downsample(fourTimes, 2 * n, twice)
                outerDown[c].downsample(twice, n, x)
            }
            2 -> {
                outerUp[c].upsample(x, n, twice)
                shapeAll(twice, 2 * n)
                outerDown[c].downsample(twice, n, x)
            }
            else -> shapeAll(x, n)
        }
        if (bias == 0.0) return
        var last = dcIn[c]
        var out = dcOut[c]
        for (i in 0 until n) {
            out = x[i] - last + dcKeep * out
            last = x[i]
            x[i] = out
        }
        dcIn[c] = last
        dcOut[c] = if (abs(out) < 1e-30) 0.0 else out
    }

    private fun shapeAll(x: DoubleArray, n: Int) {
        val slope = 1.0 + bias * bias
        val atRest = bias / sqrt(slope)
        val scale = slope * sqrt(slope) / drive * makeup
        for (i in 0 until n) {
            val u = x[i] * drive + bias
            x[i] = (u / sqrt(1.0 + u * u) - atRest) * scale
        }
    }
}

/**
 * Adds second and third harmonics of one frequency range at a fixed proportion, whatever the volume. It adds nothing
 * at the original frequencies, so the tone curve stays exactly as shown.
 */
internal class HarmonicExciter(private val chunk: Int) : Stage() {
    private val source = BiquadCascade(3)
    private val cleanup = BiquadCascade(1)
    private val hl = DoubleArray(chunk)
    private val hr = DoubleArray(chunk)
    private val envelope = DoubleArray(2)
    private var release = 0.0

    val amount = Ramp(0.0)

    fun configure(fromHz: Double, toHz: Double, sampleRate: Int) {
        val rate = sampleRate.toDouble()
        source.setSections(
            listOf(
                BiquadDesign.highPass(rate, fromHz, 0.7),
                BiquadDesign.lowPass(rate, toHz, 0.54),
                BiquadDesign.lowPass(rate, toHz, 1.31)
            ),
            sampleRate
        )
        cleanup.setSections(listOf(BiquadDesign.highPass(rate, fromHz * 1.2, 0.7)), sampleRate)
        release = DspMath.timeConstant(3.0 / fromHz, rate)
    }

    override fun reset() {
        source.reset()
        cleanup.reset()
        envelope.fill(0.0)
    }

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        l.copyInto(hl, 0, 0, n)
        r.copyInto(hr, 0, 0, n)
        source.process(hl, hr, n)
        generate(hl, 0, n)
        generate(hr, 1, n)
        cleanup.process(hl, hr, n)
        for (i in 0 until n) {
            val a = amount.next()
            l[i] += hl[i] * a
            r[i] += hr[i] * a
        }
    }

    private fun generate(x: DoubleArray, c: Int, n: Int) {
        var e = envelope[c]
        for (i in 0 until n) {
            val v = x[i]
            e = max(abs(v), e * release)
            // Chebyshev polynomials turn a sine of height e into its pure second and third harmonic.
            x[i] = if (e < 1e-7) 0.0 else {
                val u = v / e
                e * ((2.0 * u * u - 1.0) + u * (4.0 * u * u - 3.0))
            }
        }
        envelope[c] = e
    }
}

