package com.example.audio.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Windowed-sinc sample rate conversion with about 100 dB of alias rejection.
 * Used for impulse responses and for files whose rate the phone cannot play directly.
 */
class SincResampler(val fromRate: Int, val toRate: Int) {
    private val ratio = toRate.toDouble() / fromRate
    private val cutoff = min(1.0, ratio) * 0.96

    /** Filter length on either side, in input samples. */
    val reach: Int = ceil(ZERO_CROSSINGS / cutoff).toInt()
    private val table = DoubleArray(reach * PHASES + 2) { i ->
        val t = i.toDouble() / PHASES
        val x = PI * t * cutoff
        val sinc = if (abs(x) < 1e-9) 1.0 else sin(x) / x
        val u = t / reach
        if (u >= 1.0) 0.0 else cutoff * sinc * bessel(BETA * sqrt(1.0 - u * u)) / bessel(BETA)
    }

    /** Weight of the input sample that lies [distance] input samples away. */
    fun weight(distance: Double): Double {
        val p = abs(distance) * PHASES
        val i = p.toInt()
        if (i >= table.size - 1) return 0.0
        return table[i] + (table[i + 1] - table[i]) * (p - i)
    }

    /** Output samples before time zero that the filter needs for a sound that starts abruptly. */
    val leadIn: Int = if (fromRate == toRate) 0 else ceil(reach * ratio).toInt()

    /** Converts a complete signal. The result starts [leadIn] samples early, so nothing of a sudden start is lost. */
    fun convert(x: FloatArray): FloatArray {
        if (fromRate == toRate) return x.copyOf()
        val out = FloatArray(leadIn + ceil(x.size * ratio).toInt() + leadIn)
        for (n in out.indices) {
            val center = (n - leadIn) / ratio
            var sum = 0.0
            val first = maxOf(0, ceil(center - reach).toInt())
            val last = min(x.size - 1, floor(center + reach).toInt())
            for (k in first..last) sum += x[k] * weight(center - k)
            out[n] = sum.toFloat()
        }
        return out
    }

    private companion object {
        const val ZERO_CROSSINGS = 32.0
        const val PHASES = 512
        const val BETA = 10.0

        fun bessel(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            var k = 1
            while (term > sum * 1e-14) {
                term *= (x / (2.0 * k)) * (x / (2.0 * k))
                sum += term
                k++
            }
            return sum
        }
    }
}

/** Converts interleaved stereo piece by piece, keeping the filter's history between calls. */
class StreamResampler(fromRate: Int, val toRate: Int) {
    private val sinc = SincResampler(fromRate, toRate)
    private val step = fromRate.toDouble() / toRate
    private var history = FloatArray(0)
    private var historyFrames = 0

    /** Position of the next output frame, counted in input frames from the start of [history]. */
    private var position = 0.0

    init {
        reset()
    }

    fun reset() {
        historyFrames = sinc.reach
        history = FloatArray(historyFrames * 2)
        position = sinc.reach.toDouble()
    }

    /** Returns the frames that can be computed so far. The result may be empty for very short inputs. */
    fun process(input: FloatArray, frames: Int): FloatArray {
        val total = historyFrames + frames
        val x = history.copyOf(total * 2)
        input.copyInto(x, historyFrames * 2, 0, frames * 2)
        val available = total - 1 - sinc.reach - position
        val count = if (available < 0) 0 else (available / step).toInt() + 1
        val out = FloatArray(count * 2)
        for (n in 0 until count) {
            val center = position + n * step
            var l = 0.0
            var r = 0.0
            for (k in ceil(center - sinc.reach).toInt()..floor(center + sinc.reach).toInt()) {
                val w = sinc.weight(center - k)
                l += x[k * 2] * w
                r += x[k * 2 + 1] * w
            }
            out[n * 2] = l.toFloat()
            out[n * 2 + 1] = r.toFloat()
        }
        position += count * step
        val drop = maxOf(0, floor(position).toInt() - sinc.reach)
        history = x.copyOfRange(drop * 2, total * 2)
        historyFrames = total - drop
        position -= drop
        return out
    }

    /** The frames still inside the filter when the input has ended. */
    fun drain(): FloatArray = process(FloatArray(sinc.reach * 2), sinc.reach)
}
