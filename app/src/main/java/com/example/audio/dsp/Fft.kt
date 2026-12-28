package com.example.audio.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** In-place complex FFT for sizes that are a power of two. The tables are read-only, so one instance can be shared. */
class Fft(val size: Int) {
    private val cosTable = DoubleArray(size / 2) { cos(2.0 * PI * it / size) }
    private val sinTable = DoubleArray(size / 2) { -sin(2.0 * PI * it / size) }
    private val reversed = IntArray(size)

    init {
        require(size >= 2 && size and (size - 1) == 0) { "FFT size must be a power of two, was $size" }
        val bits = Integer.numberOfTrailingZeros(size)
        for (i in 0 until size) reversed[i] = Integer.reverse(i) ushr (32 - bits)
    }

    fun forward(re: DoubleArray, im: DoubleArray) {
        for (i in 0 until size) {
            val j = reversed[i]
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var half = 1
        while (half < size) {
            val stride = size / (2 * half)
            for (k in 0 until half) {
                val wr = cosTable[k * stride]
                val wi = sinTable[k * stride]
                var a = k
                while (a < size) {
                    val b = a + half
                    val xr = re[b] * wr - im[b] * wi
                    val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr
                    im[b] = im[a] - xi
                    re[a] += xr
                    im[a] += xi
                    a += 2 * half
                }
            }
            half *= 2
        }
    }

    fun inverse(re: DoubleArray, im: DoubleArray) {
        // Swapping real and imaginary parts turns the forward transform into the inverse one.
        forward(im, re)
        val scale = 1.0 / size
        for (i in 0 until size) {
            re[i] *= scale
            im[i] *= scale
        }
    }
}
