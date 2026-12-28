package com.example.audio.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Spectrum with [BARS] logarithmic bars. The audio thread only copies samples; the transforms run on the thread that
 * draws. Bass is analysed at a sixteenth of the rate, because telling 25 Hz from 31 Hz needs a long stretch of sound.
 */
class SpectrumAnalyzer {
    private val fast = FloatArray(FAST_SIZE)
    private val slow = FloatArray(SLOW_SIZE)
    private var fastPos = 0
    private var slowPos = 0

    @Volatile
    private var fastRate = 48_000.0
    private var inputRate = 0
    private var divide = 1
    private var divideCount = 0
    private var divideSum = 0.0
    private var slowCount = 0
    private val antiAlias = BiquadCascade(2)
    private val one = DoubleArray(CHUNK)
    private val two = DoubleArray(CHUNK)

    private val fastFft = Fft(FAST_SIZE)
    private val slowFft = Fft(SLOW_SIZE)
    private val re = DoubleArray(FAST_SIZE)
    private val im = DoubleArray(FAST_SIZE)
    private val smooth = FloatArray(BARS)

    /** Called from the audio thread. */
    fun write(l: DoubleArray, r: DoubleArray, n: Int, sampleRate: Int) {
        if (sampleRate != inputRate) {
            inputRate = sampleRate
            divide = max(1, sampleRate / 44_100)
            fastRate = sampleRate.toDouble() / divide
            divideCount = 0
            divideSum = 0.0
            antiAlias.setSections(
                listOf(BiquadDesign.lowPass(fastRate, 900.0, 0.54), BiquadDesign.lowPass(fastRate, 900.0, 1.31)), sampleRate, snap = true
            )
        }
        var from = 0
        while (from < n) {
            val len = minOf(CHUNK, n - from)
            var count = 0
            for (i in from until from + len) {
                divideSum += (l[i] + r[i]) * 0.5
                if (++divideCount == divide) {
                    val v = divideSum / divide
                    one[count] = v
                    count++
                    fast[fastPos] = v.toFloat()
                    fastPos = (fastPos + 1) and (FAST_SIZE - 1)
                    divideCount = 0
                    divideSum = 0.0
                }
            }
            one.copyInto(two, 0, 0, count)
            antiAlias.process(one, two, count)
            for (i in 0 until count) {
                if (++slowCount == SLOW_DIVIDE) {
                    slowCount = 0
                    slow[slowPos] = one[i].toFloat()
                    slowPos = (slowPos + 1) and (SLOW_SIZE - 1)
                }
            }
            from += len
        }
    }

    fun clear() {
        fast.fill(0f)
        slow.fill(0f)
        smooth.fill(0f)
    }

    /** Height of each bar from 0 to 1, covering [RANGE_DB]. Bars rise at once and fall gently. */
    fun read(): FloatArray {
        val rate = fastRate
        val low = power(slow, slowPos, SLOW_SIZE, slowFft)
        val high = power(fast, fastPos, FAST_SIZE, fastFft)
        for (b in 0 until BARS) {
            val from = EDGES[b]
            val to = EDGES[b + 1]
            val sum = if (to < SPLIT_HZ) band(low, from, to, rate / SLOW_DIVIDE / SLOW_SIZE)
            else band(high, from, to, rate / FAST_SIZE)
            val height = ((10.0 * log10(max(sum, 1e-12)) + RANGE_DB) / RANGE_DB).coerceIn(0.0, 1.0).toFloat()
            smooth[b] = if (height > smooth[b]) smooth[b] + (height - smooth[b]) * 0.7f else smooth[b] + (height - smooth[b]) * 0.22f
        }
        return smooth.copyOf()
    }

    /** Power per bin, normalised so that a full-scale sine adds up to 1. */
    private fun power(ring: FloatArray, start: Int, size: Int, fft: Fft): DoubleArray {
        for (i in 0 until size) {
            re[i] = ring[(start + i) and (size - 1)] * 0.5 * (1.0 - cos(2.0 * PI * i / size))
            im[i] = 0.0
        }
        fft.forward(re, im)
        val scale = 4.0 / (size.toDouble() * size) * 4.0 / 1.5
        return DoubleArray(size / 2) { (re[it] * re[it] + im[it] * im[it]) * scale }
    }

    private fun band(power: DoubleArray, from: Double, to: Double, binHz: Double): Double {
        // Bins are counted by how much of them lies inside the band, so narrow bands do not jump between bins.
        val a = from / binHz + 0.5
        val b = to / binHz + 0.5
        var sum = 0.0
        for (k in a.toInt()..b.toInt()) {
            if (k !in 1 until power.size) continue
            val inside = minOf(b, k + 1.0) - max(a, k.toDouble())
            if (inside > 0) sum += power[k] * inside
        }
        return sum
    }

    companion object {
        const val BARS = 32
        const val RANGE_DB = 66.0
        private const val FAST_SIZE = 2048
        private const val SLOW_SIZE = 1024
        private const val SLOW_DIVIDE = 16
        private const val SPLIT_HZ = 500.0
        private const val CHUNK = 256
        val CENTERS_HZ = DoubleArray(BARS) { 25.0 * 800.0.pow(it / 31.0) }
        private val EDGES = DoubleArray(BARS + 1) { i ->
            when (i) {
                0 -> 22.0
                BARS -> 21_000.0
                else -> sqrt(CENTERS_HZ[i - 1] * CENTERS_HZ[i])
            }
        }
    }
}
