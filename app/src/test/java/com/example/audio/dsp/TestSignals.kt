package com.example.audio.dsp

import com.example.audio.PcmDspProcessor
import com.example.model.DspConfig
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Signals and measurements shared by the audio tests. Stereo is interleaved. */
object TestSignals {
    fun sine(hz: Double, rate: Int, frames: Int, amplitude: Double): FloatArray =
        stereo(frames) { (sin(2.0 * PI * hz * it / rate) * amplitude).toFloat() }

    inline fun stereo(frames: Int, value: (Int) -> Float): FloatArray {
        val x = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val v = value(i)
            x[i * 2] = v
            x[i * 2 + 1] = v
        }
        return x
    }

    /** Pink-ish noise with a musical crest factor; left and right differ. */
    fun music(rate: Int, seconds: Double, rms: Double, seed: Long = 1): FloatArray {
        val random = Random(seed)
        val frames = (rate * seconds).toInt()
        val x = FloatArray(frames * 2)
        val low = DoubleArray(12)
        val a = DoubleArray(6) { DspMath.onePole(30.0 * Math.pow(4.0, it.toDouble()), rate.toDouble()) }
        for (i in 0 until frames) {
            // A beat twice per second makes the level move like music does.
            val beat = 0.35 + 0.65 * Math.exp(-6.0 * ((i.toDouble() / rate * 2.0) % 1.0))
            for (c in 0..1) {
                val white = random.nextGaussian()
                var v = 0.0
                for (p in 0 until 6) {
                    low[c * 6 + p] += a[p] * (white - low[c * 6 + p])
                    v += low[c * 6 + p] * Math.pow(0.5, p.toDouble())
                }
                x[i * 2 + c] = (v * beat).toFloat()
            }
        }
        val scale = (rms / rms(x, 0, 0, frames)).toFloat()
        for (i in x.indices) x[i] = (x[i] * scale).coerceIn(-1f, 1f)
        return x
    }

    fun rms(x: FloatArray, channel: Int, from: Int, to: Int): Double {
        var sum = 0.0
        for (i in from until to) sum += x[i * 2 + channel].toDouble() * x[i * 2 + channel]
        return sqrt(sum / (to - from))
    }

    /** Amplitude of one frequency, measured with a Hann window. */
    fun amplitude(x: FloatArray, hz: Double, rate: Int, from: Int, length: Int, channel: Int = 0): Double {
        var re = 0.0
        var im = 0.0
        for (k in 0 until length) {
            val w = 0.5 * (1.0 - cos(2.0 * PI * k / length))
            val v = x[(from + k) * 2 + channel] * w
            re += v * cos(2.0 * PI * hz * k / rate)
            im -= v * sin(2.0 * PI * hz * k / rate)
        }
        return 4.0 * sqrt(re * re + im * im) / length
    }

    fun db(x: Double): Double = 20.0 * log10(max(x, 1e-15))

    /** Feeds [x] through a processor in blocks of the size Android uses. */
    fun run(p: PcmDspProcessor, x: FloatArray, rate: Int, config: DspConfig, block: Int = 1024, speaker: Boolean = false): FloatArray {
        val plan = p.prepare(DspSetup(config, isSpeakerRoute = speaker), rate)
        val out = x.copyOf()
        var pos = 0
        while (pos < x.size / 2) {
            val n = minOf(block, x.size / 2 - pos)
            val part = out.copyOfRange(pos * 2, (pos + n) * 2)
            p.process(part, n, plan)
            part.copyInto(out, pos * 2)
            pos += n
        }
        return out
    }

    val DRY = DspConfig(limiterEnabled = false, autoHeadroomProtection = false)
}
