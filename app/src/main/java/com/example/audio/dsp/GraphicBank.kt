package com.example.audio.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Filters plus a plain level change that together give a wanted curve. Unused filters stay in the list as identities. */
class BankSolution(val gainDb: Double, val sections: List<Biquad>)

/**
 * A filter bank with [bandsPerOctave] bell filters that reproduces any smooth curve.
 *
 * Neighbouring bell filters add up: ten or thirty sliders at +6 dB used to give anything between +3 and +13 dB.
 * This bank works out how much each filter leaks into its neighbours at this sample rate and solves for the
 * filter gains whose sum is the wanted curve.
 */
class GraphicBank(
    val sampleRate: Int,
    val bandsPerOctave: Int = 3,
    private val bandOctaves: Double = 1.0 / bandsPerOctave * WIDTH,
    private val damping: Double = DAMPING
) {
    private val centers: DoubleArray = centersFor(bandsPerOctave).filter { it < sampleRate * 0.47 }.toDoubleArray()
    private val n = centers.size

    /** Band centres and the points half-way between them. */
    private val control: DoubleArray = DoubleArray(2 * n - 1) { i ->
        if (i % 2 == 0) centers[i / 2] else sqrt(centers[i / 2] * centers[i / 2 + 1])
    }
    private val m = control.size
    private val weight = DoubleArray(m) { if (it % 2 == 0) 1.0 else 0.6 }
    private val c1 = DoubleArray(m) { cos(2.0 * PI * control[it] / sampleRate) }
    private val s1 = DoubleArray(m) { sin(2.0 * PI * control[it] / sampleRate) }
    private val c2 = DoubleArray(m) { cos(4.0 * PI * control[it] / sampleRate) }
    private val s2 = DoubleArray(m) { sin(4.0 * PI * control[it] / sampleRate) }

    /** Least-squares inverse of the leakage matrix, n x m. */
    private val inverse: Array<DoubleArray> = buildInverse()

    fun solve(target: (Double) -> Double): BankSolution {
        val want = DoubleArray(m) { target(control[it]) }
        // The most common level becomes plain gain, so only the parts that differ from it need filters.
        val offset = want.sorted()[m / 2]
        for (j in 0 until m) want[j] -= offset
        if (want.all { abs(it) < 0.01 }) return BankSolution(offset, emptyList())
        val gains = DoubleArray(n)
        var best = gains.copyOf()
        var bestError = Double.MAX_VALUE
        val have = DoubleArray(m)
        repeat(ITERATIONS) {
            response(gains, have)
            var error = 0.0
            for (j in 0 until m) error = max(error, abs(want[j] - have[j]) * weight[j])
            if (error < bestError) {
                bestError = error
                best = gains.copyOf()
            }
            for (i in 0 until n) {
                var d = 0.0
                val row = inverse[i]
                for (j in 0 until m) d += row[j] * (want[j] - have[j])
                gains[i] = (gains[i] + d).coerceIn(-MAX_FILTER_DB, MAX_FILTER_DB)
            }
        }
        return BankSolution(offset, best.mapIndexed { i, g -> if (abs(g) < 0.01) Biquad.IDENTITY else design(i, g) })
    }

    private fun design(i: Int, gainDb: Double) =
        BiquadDesign.peakingOctaves(sampleRate.toDouble(), centers[i], gainDb, bandOctaves)

    private fun response(gains: DoubleArray, out: DoubleArray) {
        out.fill(0.0)
        for (i in 0 until n) if (gains[i] != 0.0) addMagnitude(design(i, gains[i]), 1.0, out)
    }

    private fun addMagnitude(b: Biquad, scale: Double, out: DoubleArray) {
        for (j in 0 until m) {
            val nr = b.b0 + b.b1 * c1[j] + b.b2 * c2[j]
            val ni = b.b1 * s1[j] + b.b2 * s2[j]
            val dr = 1.0 + b.a1 * c1[j] + b.a2 * c2[j]
            val di = b.a1 * s1[j] + b.a2 * s2[j]
            out[j] += scale * 10.0 * log10(max(nr * nr + ni * ni, 1e-30) / max(dr * dr + di * di, 1e-30))
        }
    }

    private fun buildInverse(): Array<DoubleArray> {
        // Column i: how much one dB on filter i changes every control point.
        val b = Array(n) { i -> DoubleArray(m).also { addMagnitude(design(i, PROTOTYPE_DB), 1.0 / PROTOTYPE_DB, it) } }
        // Normal equations with a little damping so opposite neighbours cannot fight each other with huge gains.
        val a = Array(n) { i ->
            DoubleArray(2 * n) { k ->
                if (k < n) {
                    var sum = if (i == k) damping else 0.0
                    for (j in 0 until m) sum += b[i][j] * weight[j] * b[k][j]
                    sum
                } else if (k - n == i) 1.0 else 0.0
            }
        }
        invertInPlace(a)
        return Array(n) { i ->
            DoubleArray(m) { j ->
                var sum = 0.0
                for (k in 0 until n) sum += a[i][n + k] * b[k][j] * weight[j]
                sum
            }
        }
    }

    /** Gauss-Jordan elimination on the augmented matrix [A | I]. */
    private fun invertInPlace(a: Array<DoubleArray>) {
        for (col in 0 until n) {
            var pivot = col
            for (row in col + 1 until n) if (abs(a[row][col]) > abs(a[pivot][col])) pivot = row
            val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp
            val d = a[col][col]
            for (k in 0 until 2 * n) a[col][k] /= d
            for (row in 0 until n) {
                if (row == col) continue
                val f = a[row][col]
                if (f == 0.0) continue
                for (k in 0 until 2 * n) a[row][k] -= f * a[col][k]
            }
        }
    }

    companion object {
        /** Exact fractional-octave centres around 1 kHz, 20 Hz to 20 kHz. */
        fun centersFor(bandsPerOctave: Int): List<Double> {
            val below = (17.0 / 3.0 * bandsPerOctave).toInt()
            val above = (13.0 / 3.0 * bandsPerOctave).toInt()
            return (-below..above).map { 1000.0 * 2.0.pow(it / bandsPerOctave.toDouble()) }
        }

        const val MAX_SECTIONS = 61
        private const val WIDTH = 1.6
        private const val PROTOTYPE_DB = 6.0
        private const val DAMPING = 0.001
        private const val MAX_FILTER_DB = 30.0
        private const val ITERATIONS = 7
        private const val CACHED_BANKS = 6

        private val cache = LinkedHashMap<Pair<Int, Int>, GraphicBank>()

        /** Building a bank takes a few milliseconds, so the last ones used are kept. */
        fun get(sampleRate: Int, bandsPerOctave: Int): GraphicBank = synchronized(cache) {
            cache.getOrPut(sampleRate to bandsPerOctave) {
                if (cache.size >= CACHED_BANKS) cache.remove(cache.keys.first())
                GraphicBank(sampleRate, bandsPerOctave)
            }
        }
    }
}
