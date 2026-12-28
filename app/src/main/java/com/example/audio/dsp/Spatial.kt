package com.example.audio.dsp

import com.example.model.ModulationEffect
import com.example.model.ReverbSpace
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Stereo delay memory, long enough for 80 ms at 192 kHz. */
internal class DelayLine(size: Int = 16_384) {
    private val mask = size - 1
    private val l = FloatArray(size)
    private val r = FloatArray(size)
    private var pos = 0
    val maxDelay = size - 2

    init {
        require(size and mask == 0)
    }

    fun clear() {
        l.fill(0f)
        r.fill(0f)
    }

    fun write(left: Double, right: Double) {
        pos = (pos + 1) and mask
        l[pos] = left.toFloat()
        r[pos] = right.toFloat()
    }

    /** Value written [delay] samples before the latest one; fractions are interpolated. */
    fun left(delay: Double): Double = read(l, delay)
    fun right(delay: Double): Double = read(r, delay)
    fun left(delay: Int): Double = l[(pos - delay) and mask].toDouble()
    fun right(delay: Int): Double = r[(pos - delay) and mask].toDouble()

    private fun read(x: FloatArray, delay: Double): Double {
        val whole = delay.toInt()
        val a = x[(pos - whole) and mask]
        val b = x[(pos - whole - 1) and mask]
        return a + (b - a) * (delay - whole)
    }
}

/** Mid/side width. A factor of 1 leaves the sound untouched. */
internal class StereoWidth : Stage() {
    val side = Ramp(1.0)
    val mid = Ramp(1.0)

    override fun reset() = Unit

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        for (i in 0 until n) {
            val m = (l[i] + r[i]) * 0.5 * mid.next()
            val s = (l[i] - r[i]) * 0.5 * side.next()
            l[i] = m + s
            r[i] = m - s
        }
    }
}

/** Separate width for lows, mids and highs. The gentle filters add up to exactly the original signal. */
internal class StereoImager : Stage() {
    val low = Ramp(1.0)
    val mid = Ramp(1.0)
    val high = Ramp(1.0)
    private var lowCut = 0.0
    private var highCut = 0.0
    private var lowSide = 0.0
    private var midSide = 0.0

    fun configure(sampleRate: Int) {
        lowCut = DspMath.onePole(220.0, sampleRate.toDouble())
        highCut = DspMath.onePole(2600.0, sampleRate.toDouble())
    }

    override fun reset() {
        lowSide = 0.0
        midSide = 0.0
    }

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        for (i in 0 until n) {
            val m = (l[i] + r[i]) * 0.5
            val s = (l[i] - r[i]) * 0.5
            lowSide += lowCut * (s - lowSide)
            midSide += highCut * (s - midSide)
            val wide = lowSide * low.next() + (midSide - lowSide) * mid.next() + (s - midSide) * high.next()
            l[i] = m + wide
            r[i] = m - wide
        }
    }

    companion object {
        /** Slider position (50 = unchanged) and strength to a width factor. The middle stays neutral at every strength. */
        fun width(percent: Int, strength: Double): Double {
            val p = percent.coerceIn(0, 100)
            val width = if (p <= 50) p / 50.0 else 1.0 + (p - 50) / 50.0 * 1.5
            return width.pow(strength).coerceAtMost(3.2)
        }
    }
}

/** Haas effect: one ear hears the sound a few milliseconds later. */
internal class DifferentialSurround : Stage() {
    private val line = DelayLine()
    private var cut = 0.0
    private var lowL = 0.0
    private var lowR = 0.0
    val delay = Ramp(1.0)
    val wet = Ramp(0.0)
    val cross = Ramp(0.0)

    fun configure(sampleRate: Int) {
        cut = DspMath.onePole(280.0, sampleRate.toDouble())
    }

    fun maxDelay(samples: Double): Double = samples.coerceIn(1.0, line.maxDelay.toDouble())

    override fun reset() {
        line.clear()
        lowL = 0.0
        lowR = 0.0
    }

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        for (i in 0 until n) {
            line.write(l[i], r[i])
            val d = delay.next()
            val w = wet.next()
            val c = cross.next()
            val dl = line.left(d)
            val dr = line.right(d)
            lowL += cut * (dl - lowL)
            lowR += cut * (dr - lowR)
            l[i] -= (dr - lowR) * c
            r[i] = r[i] * (1.0 - w) + dr * w - (dl - lowL) * c * 0.5
        }
    }
}

/** Early reflections that move the sound out of the head on headphones. */
internal class HeadphoneSurround : Stage() {
    private val line = DelayLine()
    private var cut = 0.0
    private var lowL = 0.0
    private var lowR = 0.0
    private var delayL = 24
    private var delayR = 24
    val mix = Ramp(0.0)

    fun configure(level: Int, sampleRate: Int) {
        cut = DspMath.onePole(250.0, sampleRate.toDouble())
        delayL = ((6.5 + level * 1.6) * sampleRate / 1000.0).toInt().coerceIn(1, line.maxDelay)
        delayR = ((9.2 + level * 1.9) * sampleRate / 1000.0).toInt().coerceIn(1, line.maxDelay)
    }

    override fun reset() {
        line.clear()
        lowL = 0.0
        lowR = 0.0
    }

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        for (i in 0 until n) {
            lowL += cut * (l[i] - lowL)
            lowR += cut * (r[i] - lowR)
            line.write(l[i] - lowL, r[i] - lowR)
            val a = line.left(delayL)
            val b = line.right(delayR)
            val m = mix.next()
            l[i] += b * m - a * m * 0.35
            r[i] += a * m - b * m * 0.35
        }
    }
}

/** Lets each ear hear a little of the other side's low end, as with loudspeakers. */
internal class Crossfeed : Stage() {
    private var cut = 0.0
    private var lowL = 0.0
    private var lowR = 0.0
    val amount = Ramp(0.0)

    fun configure(sampleRate: Int) {
        cut = DspMath.onePole(700.0, sampleRate.toDouble())
    }

    override fun reset() {
        lowL = 0.0
        lowR = 0.0
    }

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        for (i in 0 until n) {
            lowL += cut * (l[i] - lowL)
            lowR += cut * (r[i] - lowR)
            val a = amount.next()
            val keep = 1.0 - a * 0.5
            val left = l[i] * keep + lowR * a
            r[i] = r[i] * keep + lowL * a
            l[i] = left
        }
    }
}

/** Damped comb filters followed by all-pass diffusers, all scaled with the sample rate. */
internal class Reverb : Stage() {
    private class Comb(val base: Int, max: Int) {
        val buffer = FloatArray(max)
        var length = 1
        var pos = 0
        var store = 0.0
    }

    private class Diffuser(val base: Int, max: Int) {
        val buffer = FloatArray(max)
        var length = 1
        var pos = 0
    }

    private val combsL = COMB_LENGTHS.map { Comb(it, MAX_COMB) }.toTypedArray()
    private val combsR = COMB_LENGTHS.map { Comb(it + SPREAD, MAX_COMB) }.toTypedArray()
    private val diffusersL = DIFFUSER_LENGTHS.map { Diffuser(it, MAX_DIFFUSER) }.toTypedArray()
    private val diffusersR = DIFFUSER_LENGTHS.map { Diffuser(it + SPREAD, MAX_DIFFUSER) }.toTypedArray()

    val wet = Ramp(0.0)
    val dry = Ramp(1.0)
    val spread = Ramp(1.0)
    val feedback = Ramp(0.0)
    val damping = Ramp(0.0)

    /** Installs the size of a space. Has to happen while the reverb is silent. */
    fun setSpace(space: ReverbSpace, sampleRate: Int) {
        val scale = sampleRate / 44_100.0 * sizeOf(space)
        for (c in combsL + combsR) c.length = (c.base * scale).toInt().coerceIn(16, MAX_COMB)
        for (d in diffusersL + diffusersR) d.length = (d.base * scale).toInt().coerceIn(8, MAX_DIFFUSER)
        reset()
    }

    override fun reset() {
        for (c in combsL + combsR) {
            c.buffer.fill(0f)
            c.pos = 0
            c.store = 0.0
        }
        for (d in diffusersL + diffusersR) {
            d.buffer.fill(0f)
            d.pos = 0
        }
    }

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        for (i in 0 until n) {
            val fb = feedback.next()
            val damp = damping.next()
            val wl = side(l[i], combsL, diffusersL, fb, damp)
            val wr = side(r[i], combsR, diffusersR, fb, damp)
            val s = spread.next()
            val w = wet.next()
            val d = dry.next()
            l[i] = l[i] * d + (wl * s + wr * (1.0 - s)) * w
            r[i] = r[i] * d + (wr * s + wl * (1.0 - s)) * w
        }
    }

    private fun side(x: Double, combs: Array<Comb>, diffusers: Array<Diffuser>, fb: Double, damp: Double): Double {
        var sum = 0.0
        for (c in combs) {
            val out = c.buffer[c.pos].toDouble()
            c.store = out * (1.0 - damp) + c.store * damp
            c.buffer[c.pos] = (x + c.store * fb + ANTI_DENORMAL).toFloat()
            if (++c.pos >= c.length) c.pos = 0
            sum += out
        }
        var v = sum * (1.0 / COMB_LENGTHS.size)
        for (d in diffusers) {
            val delayed = d.buffer[d.pos].toDouble()
            val out = delayed - 0.5 * v
            d.buffer[d.pos] = (v + 0.5 * out).toFloat()
            if (++d.pos >= d.length) d.pos = 0
            v = out
        }
        return v
    }

    companion object {
        private val COMB_LENGTHS = intArrayOf(1116, 1277, 1356, 1491)
        private val DIFFUSER_LENGTHS = intArrayOf(556, 341)
        private const val SPREAD = 23
        private const val MAX_COMB = 16_384
        private const val MAX_DIFFUSER = 5120
        private const val ANTI_DENORMAL = 1e-18

        fun sizeOf(space: ReverbSpace): Double = when (space) {
            ReverbSpace.SMALL_ROOM, ReverbSpace.NONE -> 0.68
            ReverbSpace.MEDIUM_ROOM -> 0.96
            ReverbSpace.MEDIUM_HALL -> 1.30
            ReverbSpace.LARGE_HALL -> 1.72
            ReverbSpace.PLATE_STUDIO -> 0.92
        }

        fun feedbackOf(space: ReverbSpace): Double = when (space) {
            ReverbSpace.NONE -> 0.60
            ReverbSpace.SMALL_ROOM -> 0.66
            ReverbSpace.MEDIUM_ROOM -> 0.72
            ReverbSpace.MEDIUM_HALL -> 0.78
            ReverbSpace.LARGE_HALL -> 0.82
            ReverbSpace.PLATE_STUDIO -> 0.80
        }
    }
}

/** Flanger, chorus, phaser and ring modulation. */
internal class Modulation : Stage() {
    private val line = DelayLine()
    private val stagesL = DoubleArray(4)
    private val stagesR = DoubleArray(4)
    private var feedbackL = 0.0
    private var feedbackR = 0.0
    private var lfoPhase = 0.0
    private var carrier1 = 0.0
    private var carrier2 = 0.0
    private var rate = 48_000.0

    var effect = ModulationEffect.OFF
    val depth = Ramp(0.0)
    val speedHz = Ramp(1.0)

    fun configure(newEffect: ModulationEffect, sampleRate: Int) {
        effect = newEffect
        rate = sampleRate.toDouble()
    }

    override fun reset() {
        line.clear()
        stagesL.fill(0.0)
        stagesR.fill(0.0)
        feedbackL = 0.0
        feedbackR = 0.0
    }

    override fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        when (effect) {
            ModulationEffect.OFF -> Unit
            ModulationEffect.FLANGE -> flange(l, r, n, 1.0)
            ModulationEffect.INVERT_FLANGE -> flange(l, r, n, -1.0)
            ModulationEffect.SLOW_CHORUS -> chorus(l, r, n)
            ModulationEffect.PHASE_SHIFT -> phase(l, r, n, 1.0)
            ModulationEffect.INVERT_PHASE_SHIFT -> phase(l, r, n, -1.0)
            ModulationEffect.ROBOT_1 -> ring(l, r, n, 92.0, second = false)
            ModulationEffect.ROBOT_2 -> ring(l, r, n, 138.0, second = true)
        }
    }

    /** Slow oscillator between 0 and 1. */
    private fun advance(): Double {
        lfoPhase += 2.0 * PI * speedHz.next() / rate
        if (lfoPhase > 2.0 * PI) lfoPhase -= 2.0 * PI
        return sin(lfoPhase) * 0.5 + 0.5
    }

    private fun flange(l: DoubleArray, r: DoubleArray, n: Int, sign: Double) {
        val scale = rate / 44_100.0
        for (i in 0 until n) {
            val m = depth.next()
            val delay = (15.0 + advance() * 210.0 * min(1.0, m)) * scale
            val dl = line.left(delay)
            val dr = line.right(delay)
            val fb = sign * min(0.52, 0.45 * m)
            line.write((l[i] + fb * dl).coerceIn(-1.4, 1.4), (r[i] + fb * dr).coerceIn(-1.4, 1.4))
            val wet = sign * 0.72 * m.coerceIn(0.0, 1.25)
            l[i] = (l[i] + wet * dl) * 0.68
            r[i] = (r[i] + wet * dr) * 0.68
        }
    }

    private fun chorus(l: DoubleArray, r: DoubleArray, n: Int) {
        val scale = rate / 44_100.0
        for (i in 0 until n) {
            val m = depth.next()
            val sweep = advance()
            val swing = 340.0 * min(1.1, m)
            line.write(l[i], r[i])
            val cl = line.left((380.0 + sweep * swing) * scale)
            val cr = line.right((460.0 + (1.0 - sweep) * swing) * scale)
            val wet = 0.62 * m.coerceIn(0.0, 1.25)
            l[i] = l[i] * 0.62 + cl * wet
            r[i] = r[i] * 0.62 + cr * wet
        }
    }

    private fun phase(l: DoubleArray, r: DoubleArray, n: Int, sign: Double) {
        for (i in 0 until n) {
            val m = depth.next()
            val c = (0.18 + advance() * 0.70 * m).coerceIn(0.08, 0.90)
            val fb = min(0.62, 0.50 * m)
            var vl = l[i] + fb * feedbackL
            var vr = r[i] + fb * feedbackR
            for (s in 0 until 4) {
                val yl = -c * vl + stagesL[s]
                stagesL[s] = vl + c * yl
                vl = yl
                val yr = -c * vr + stagesR[s]
                stagesR[s] = vr + c * yr
                vr = yr
            }
            feedbackL = vl.coerceIn(-1.4, 1.4)
            feedbackR = vr.coerceIn(-1.4, 1.4)
            val wet = sign * 0.78 * m.coerceIn(0.0, 1.20)
            l[i] = (l[i] * 0.68 + vl * wet) * 0.72
            r[i] = (r[i] * 0.68 + vr * wet) * 0.72
        }
    }

    private fun ring(l: DoubleArray, r: DoubleArray, n: Int, hz: Double, second: Boolean) {
        for (i in 0 until n) {
            val m = depth.next()
            carrier1 += 2.0 * PI * hz / rate
            if (carrier1 > 2.0 * PI) carrier1 -= 2.0 * PI
            var c = sin(carrier1)
            if (second) {
                carrier2 += 4.0 * PI * hz / rate
                if (carrier2 > 2.0 * PI) carrier2 -= 2.0 * PI
                c = 0.65 * c + 0.35 * cos(carrier2)
            }
            val gain = max(0.05, 1.0 - m * 0.67) + c * min(0.95, m * 0.72)
            l[i] *= gain
            r[i] *= gain
        }
    }
}
