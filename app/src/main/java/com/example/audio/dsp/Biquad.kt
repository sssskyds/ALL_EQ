package com.example.audio.dsp

import com.example.model.FilterType
import com.example.model.ParametricFilter
import com.example.model.SosSection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * One second-order filter section (a0 = 1) in double precision. With 32-bit coefficients a 20 Hz filter at
 * 192 kHz is off by almost 2 dB and adds far more rounding noise than 16-bit audio has.
 */
class Biquad(
    @JvmField val b0: Double,
    @JvmField val b1: Double,
    @JvmField val b2: Double,
    @JvmField val a1: Double,
    @JvmField val a2: Double
) {
    fun magnitudeDb(hz: Double, sampleRate: Double): Double {
        val w = 2.0 * PI * min(hz, sampleRate * 0.4999) / sampleRate
        val c1 = cos(w)
        val s1 = sin(w)
        val c2 = cos(2.0 * w)
        val s2 = sin(2.0 * w)
        val nr = b0 + b1 * c1 + b2 * c2
        val ni = b1 * s1 + b2 * s2
        val dr = 1.0 + a1 * c1 + a2 * c2
        val di = a1 * s1 + a2 * s2
        return 10.0 * log10(max(nr * nr + ni * ni, 1e-30) / max(dr * dr + di * di, 1e-30))
    }

    val isStable: Boolean
        get() = abs(a2) < 1.0 && abs(a1) < 1.0 + a2

    val isIdentity: Boolean
        get() = b0 == 1.0 && b1 == a1 && b2 == a2

    companion object {
        val IDENTITY = Biquad(1.0, 0.0, 0.0, 0.0, 0.0)
    }
}

/** Filter design after Robert Bristow-Johnson's "Audio EQ Cookbook". */
object BiquadDesign {
    private const val MAX_FRACTION_OF_RATE = 0.49

    fun peaking(sampleRate: Double, hz: Double, gainDb: Double, q: Double): Biquad {
        if (hz >= sampleRate * MAX_FRACTION_OF_RATE || gainDb == 0.0) return Biquad.IDENTITY
        val w = 2.0 * PI * hz / sampleRate
        return peakingFromAlpha(w, gainDb, sin(w) / (2.0 * q.coerceAtLeast(0.05)))
    }

    /** Peaking filter whose width stays [octaves] wide even close to the top of the band. */
    fun peakingOctaves(sampleRate: Double, hz: Double, gainDb: Double, octaves: Double): Biquad {
        if (hz >= sampleRate * MAX_FRACTION_OF_RATE || gainDb == 0.0) return Biquad.IDENTITY
        val w = 2.0 * PI * hz / sampleRate
        return peakingFromAlpha(w, gainDb, sin(w) * sinh(ln(2.0) / 2.0 * octaves * w / sin(w)))
    }

    private fun peakingFromAlpha(w: Double, gainDb: Double, alpha: Double): Biquad {
        val a = 10.0.pow(gainDb / 40.0)
        val a0 = 1.0 + alpha / a
        val mid = -2.0 * cos(w) / a0
        return Biquad((1.0 + alpha * a) / a0, mid, (1.0 - alpha * a) / a0, mid, (1.0 - alpha / a) / a0)
    }

    fun lowShelf(sampleRate: Double, hz: Double, gainDb: Double, q: Double): Biquad {
        if (gainDb == 0.0) return Biquad.IDENTITY
        val w = 2.0 * PI * min(hz, sampleRate * MAX_FRACTION_OF_RATE) / sampleRate
        val a = 10.0.pow(gainDb / 40.0)
        val c = cos(w)
        val beta = 2.0 * sqrt(a) * sin(w) / (2.0 * q.coerceAtLeast(0.05))
        val a0 = (a + 1) + (a - 1) * c + beta
        return Biquad(
            a * ((a + 1) - (a - 1) * c + beta) / a0,
            2 * a * ((a - 1) - (a + 1) * c) / a0,
            a * ((a + 1) - (a - 1) * c - beta) / a0,
            -2 * ((a - 1) + (a + 1) * c) / a0,
            ((a + 1) + (a - 1) * c - beta) / a0
        )
    }

    fun highShelf(sampleRate: Double, hz: Double, gainDb: Double, q: Double): Biquad {
        if (gainDb == 0.0) return Biquad.IDENTITY
        val w = 2.0 * PI * min(hz, sampleRate * MAX_FRACTION_OF_RATE) / sampleRate
        val a = 10.0.pow(gainDb / 40.0)
        val c = cos(w)
        val beta = 2.0 * sqrt(a) * sin(w) / (2.0 * q.coerceAtLeast(0.05))
        val a0 = (a + 1) - (a - 1) * c + beta
        return Biquad(
            a * ((a + 1) + (a - 1) * c + beta) / a0,
            -2 * a * ((a - 1) + (a + 1) * c) / a0,
            a * ((a + 1) + (a - 1) * c - beta) / a0,
            2 * ((a - 1) - (a + 1) * c) / a0,
            ((a + 1) - (a - 1) * c - beta) / a0
        )
    }

    fun lowPass(sampleRate: Double, hz: Double, q: Double): Biquad {
        val w = 2.0 * PI * min(hz, sampleRate * MAX_FRACTION_OF_RATE) / sampleRate
        val alpha = sin(w) / (2.0 * q.coerceAtLeast(0.05))
        val c = cos(w)
        val a0 = 1.0 + alpha
        return Biquad((1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, -2 * c / a0, (1 - alpha) / a0)
    }

    fun highPass(sampleRate: Double, hz: Double, q: Double): Biquad {
        val w = 2.0 * PI * min(hz, sampleRate * MAX_FRACTION_OF_RATE) / sampleRate
        val alpha = sin(w) / (2.0 * q.coerceAtLeast(0.05))
        val c = cos(w)
        val a0 = 1.0 + alpha
        return Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - alpha) / a0)
    }

    fun notch(sampleRate: Double, hz: Double, q: Double): Biquad {
        if (hz >= sampleRate * MAX_FRACTION_OF_RATE) return Biquad.IDENTITY
        val w = 2.0 * PI * hz / sampleRate
        val alpha = sin(w) / (2.0 * q.coerceAtLeast(0.05))
        val c = cos(w)
        val a0 = 1.0 + alpha
        return Biquad(1 / a0, -2 * c / a0, 1 / a0, -2 * c / a0, (1 - alpha) / a0)
    }

    /** The phase of a 4th-order Linkwitz-Riley crossover, without its level change. */
    fun allPass(sampleRate: Double, hz: Double, q: Double): Biquad {
        val w = 2.0 * PI * min(hz, sampleRate * MAX_FRACTION_OF_RATE) / sampleRate
        val alpha = sin(w) / (2.0 * q)
        val c = cos(w)
        val a0 = 1.0 + alpha
        return Biquad((1 - alpha) / a0, -2 * c / a0, 1.0, -2 * c / a0, (1 - alpha) / a0)
    }

    fun fromFilter(filter: ParametricFilter, sampleRate: Double, gainScale: Double = 1.0): Biquad {
        if (!filter.enabled) return Biquad.IDENTITY
        val hz = filter.frequencyHz.toDouble()
        val gain = filter.gainDb * gainScale
        val q = filter.q.toDouble()
        return when (filter.type) {
            FilterType.PEAKING -> peaking(sampleRate, hz, gain, q)
            FilterType.LOW_SHELF -> lowShelf(sampleRate, hz, gain, q)
            FilterType.HIGH_SHELF -> highShelf(sampleRate, hz, gain, q)
            FilterType.LOW_PASS -> if (hz >= sampleRate * MAX_FRACTION_OF_RATE) Biquad.IDENTITY else lowPass(sampleRate, hz, q)
            FilterType.HIGH_PASS -> highPass(sampleRate, hz, q)
            FilterType.NOTCH -> notch(sampleRate, hz, q)
        }
    }

    /**
     * Moves a section designed for [from] Hz to [to] Hz. The bilinear frequency axis is stretched so that the
     * section's own resonance stays where it was; without that a 10 kHz filter would land near 11 kHz at 96 kHz.
     */
    fun remap(s: Biquad, from: Double, to: Double): Biquad {
        if (from == to || s.isIdentity) return s
        val anchor = dominantFrequency(s, from).coerceIn(20.0, min(from, to) * 0.45)
        val k = tan(PI * anchor / from) / tan(PI * anchor / to)
        // z1 -> (1 - s)/(1 + s) with s = k (1 - z)/(1 + z): substitute z1 = (z + r) / (1 + r z)
        val r = (1.0 - k) / (1.0 + k)
        fun sub(c0: Double, c1: Double, c2: Double) = doubleArrayOf(
            c0 + c1 * r + c2 * r * r,
            2.0 * c0 * r + c1 * (1.0 + r * r) + 2.0 * c2 * r,
            c0 * r * r + c1 * r + c2
        )
        val n = sub(s.b0, s.b1, s.b2)
        val d = sub(1.0, s.a1, s.a2)
        return Biquad(n[0] / d[0], n[1] / d[0], n[2] / d[0], d[1] / d[0], d[2] / d[0])
    }

    private fun dominantFrequency(s: Biquad, sampleRate: Double): Double {
        val a2 = s.a2
        if (a2 > 1e-9) {
            val c = -s.a1 / (2.0 * sqrt(a2))
            if (abs(c) < 1.0) return acos(c) * sampleRate / (2.0 * PI)
        }
        return 1000.0
    }

    /**
     * Recognises bells and shelves in raw `.vdc` coefficients so they can be scaled and moved to any sample
     * rate without error. Returns null for anything else.
     */
    fun recognise(s: Biquad, sampleRate: Double): ParametricFilter? {
        val dcDen = 1.0 + s.a1 + s.a2
        val nyDen = 1.0 - s.a1 + s.a2
        if (dcDen <= 0.0 || nyDen <= 0.0) return null
        val dc = (s.b0 + s.b1 + s.b2) / dcDen
        val ny = (s.b0 - s.b1 + s.b2) / nyDen
        if (dc <= 0.0 || ny <= 0.0) return null
        val r = (1.0 - s.a2) / (1.0 + s.a2)
        if (r <= 0.0) return null
        val near = { x: Double -> abs(20.0 * log10(x)) < 0.02 }

        val candidate: ParametricFilter? = when {
            near(dc) && near(ny) -> {
                val cosW = -s.a1 * (1.0 + r) / 2.0
                val alphaA = s.b0 * (1.0 + r) - 1.0
                if (abs(cosW) >= 1.0 || alphaA <= 0.0) null else {
                    val w = acos(cosW)
                    val a = sqrt(alphaA / r)
                    filter(FilterType.PEAKING, w, a, sin(w) / (2.0 * r * a), sampleRate)
                }
            }
            near(ny) -> {
                val a = sqrt(dc)
                val m = s.a1 * (1.0 + r)
                val c = -(2.0 * (a - 1.0) + m * (a + 1.0)) / (m * (a - 1.0) + 2.0 * (a + 1.0))
                if (abs(c) >= 1.0) null else {
                    val w = acos(c)
                    val alpha = r * ((a + 1.0) + (a - 1.0) * c) / (2.0 * sqrt(a))
                    filter(FilterType.LOW_SHELF, w, a, sin(w) / (2.0 * alpha), sampleRate)
                }
            }
            near(dc) -> {
                val a = sqrt(ny)
                val m = s.a1 * (1.0 + r)
                val c = (2.0 * (a - 1.0) - m * (a + 1.0)) / (2.0 * (a + 1.0) - m * (a - 1.0))
                if (abs(c) >= 1.0) null else {
                    val w = acos(c)
                    val alpha = r * ((a + 1.0) - (a - 1.0) * c) / (2.0 * sqrt(a))
                    filter(FilterType.HIGH_SHELF, w, a, sin(w) / (2.0 * alpha), sampleRate)
                }
            }
            else -> null
        }
        candidate ?: return null
        // Trust the recognition only if it rebuilds the same response.
        val rebuilt = fromFilter(candidate, sampleRate)
        var hz = 25.0
        while (hz < sampleRate * 0.45) {
            if (abs(rebuilt.magnitudeDb(hz, sampleRate) - s.magnitudeDb(hz, sampleRate)) > 0.1) return null
            hz *= 1.3
        }
        return candidate
    }

    private fun filter(type: FilterType, w: Double, a: Double, q: Double, sampleRate: Double): ParametricFilter? {
        if (!q.isFinite() || q <= 0.0 || q > 100.0 || !a.isFinite()) return null
        return ParametricFilter(type, (w * sampleRate / (2.0 * PI)).toFloat(), (40.0 * log10(a)).toFloat(), q.toFloat())
    }
}

fun SosSection.toBiquad(): Biquad = Biquad(b0, b1, b2, a1, a2)

/**
 * A stereo chain of [Biquad]s. New coefficients are blended in over a few milliseconds; a straight line between two
 * stable second-order filters is itself stable, so sliders can move while music plays.
 *
 * Sections keep their place in the list. A section that is switched off first becomes a flat version of itself (same
 * poles, no gain), rings out and then costs nothing. Fading to a plain wire instead would click. For the same reason
 * the memory holds past inputs and outputs (direct form I): it stays valid when the coefficients change.
 */
class BiquadCascade(private val maxSections: Int) {
    private val cur = DoubleArray(maxSections * 5)
    private val step = DoubleArray(maxSections * 5)
    private val target = DoubleArray(maxSections * 5)
    private val z = DoubleArray(maxSections * STATES)
    private val active = BooleanArray(maxSections)
    private val wanted = BooleanArray(maxSections)
    private var rampBlocksLeft = 0
    private var primed = false

    fun setSections(sections: List<Biquad>, sampleRate: Int, snap: Boolean = !primed) {
        primed = true
        rampBlocksLeft = if (snap) 0 else max(1, (sampleRate * RAMP_SECONDS / RAMP_BLOCK).toInt())
        for (i in 0 until maxSections) {
            val s = if (i < sections.size) sections[i] else Biquad.IDENTITY
            wanted[i] = !s.isIdentity
            if (snap) {
                write(cur, i, s.b0, s.b1, s.b2, s.a1, s.a2)
                write(target, i, s.b0, s.b1, s.b2, s.a1, s.a2)
                clearSection(i)
                active[i] = wanted[i]
                continue
            }
            if (wanted[i]) {
                if (!active[i]) write(cur, i, 1.0, s.a1, s.a2, s.a1, s.a2)
                active[i] = true
                write(target, i, s.b0, s.b1, s.b2, s.a1, s.a2)
            } else if (active[i]) {
                val a1 = cur[i * 5 + 3]
                val a2 = cur[i * 5 + 4]
                write(target, i, 1.0, a1, a2, a1, a2)
            }
        }
        if (!snap) for (i in cur.indices) step[i] = (target[i] - cur[i]) / rampBlocksLeft
    }

    /** Whether every filter is close enough to its new setting to move there directly. */
    fun canGlideTo(sections: List<Biquad>): Boolean {
        for (i in 0 until maxSections) {
            if (!active[i] || i >= sections.size || sections[i].isIdentity) continue
            if (abs(sections[i].a1 - target[i * 5 + 3]) + abs(sections[i].a2 - target[i * 5 + 4]) > MAX_GLIDE) return false
        }
        return true
    }

    /** Replaces one section immediately; for filters that already move in small steps, like the dynamic EQ. */
    fun setSectionNow(index: Int, s: Biquad) {
        write(cur, index, s.b0, s.b1, s.b2, s.a1, s.a2)
        write(target, index, s.b0, s.b1, s.b2, s.a1, s.a2)
        active[index] = true
        wanted[index] = true
        primed = true
    }

    private fun write(to: DoubleArray, i: Int, b0: Double, b1: Double, b2: Double, a1: Double, a2: Double) {
        val o = i * 5
        to[o] = b0; to[o + 1] = b1; to[o + 2] = b2; to[o + 3] = a1; to[o + 4] = a2
    }

    fun reset() {
        z.fill(0.0)
        target.copyInto(cur)
        rampBlocksLeft = 0
        wanted.copyInto(active)
    }

    fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        var pos = 0
        while (pos < n && rampBlocksLeft > 0) {
            rampBlocksLeft--
            if (rampBlocksLeft == 0) target.copyInto(cur) else for (i in cur.indices) cur[i] += step[i]
            val len = min(RAMP_BLOCK, n - pos)
            for (i in 0 until maxSections) if (active[i]) run(i, l, r, pos, len)
            pos += len
        }
        if (pos < n) for (i in 0 until maxSections) if (active[i]) run(i, l, r, pos, n - pos)
        for (i in 0 until maxSections) {
            if (!active[i]) continue
            val s = i * STATES
            for (k in s until s + STATES) if (abs(z[k]) < SILENCE) z[k] = 0.0
            if (!wanted[i] && rampBlocksLeft == 0 && ringing(s) < RUNG_OUT) {
                active[i] = false
                clearSection(i)
            }
        }
    }

    /** What a flat section still adds to its input. */
    private fun ringing(s: Int): Double =
        abs(z[s] - z[s + 2]) + abs(z[s + 1] - z[s + 3]) + abs(z[s + 4] - z[s + 6]) + abs(z[s + 5] - z[s + 7])

    private fun clearSection(i: Int) = z.fill(0.0, i * STATES, (i + 1) * STATES)

    private fun run(i: Int, l: DoubleArray, r: DoubleArray, from: Int, len: Int) {
        runChannel(i * 5, i * STATES, l, from, len)
        runChannel(i * 5, i * STATES + 4, r, from, len)
    }

    private fun runChannel(c: Int, s: Int, v: DoubleArray, from: Int, len: Int) {
        val b0 = cur[c]; val b1 = cur[c + 1]; val b2 = cur[c + 2]; val a1 = cur[c + 3]; val a2 = cur[c + 4]
        var x1 = z[s]; var x2 = z[s + 1]; var y1 = z[s + 2]; var y2 = z[s + 3]
        for (k in from until from + len) {
            val x = v[k]
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            v[k] = y
        }
        z[s] = x1; z[s + 1] = x2; z[s + 2] = y1; z[s + 3] = y2
    }

    private companion object {
        const val STATES = 8
        const val RAMP_BLOCK = 32
        const val RAMP_SECONDS = 0.008
        const val MAX_GLIDE = 0.10
        const val RUNG_OUT = 1e-7

        /** Silence decays into denormal numbers, which are very slow on some processors. */
        const val SILENCE = 1e-30
    }
}

/**
 * A [BiquadCascade] whose filters may also jump. If a new set is too far away to glide to, it runs along unheard until
 * its bass has settled and is then blended in.
 */
internal class FilterChain(maxSections: Int, chunk: Int) {
    private var current = BiquadCascade(maxSections)
    private var spare = BiquadCascade(maxSections)
    private var blending = false
    private var settle = 0
    private var blend = 0.0
    private var waiting: List<Biquad>? = null
    private var rate = 48_000
    private val otherL = DoubleArray(chunk)
    private val otherR = DoubleArray(chunk)

    fun set(sections: List<Biquad>, sampleRate: Int, snap: Boolean) {
        rate = sampleRate
        when {
            snap -> {
                blending = false
                waiting = null
                current.setSections(sections, sampleRate, snap = true)
            }
            blending -> if (spare.canGlideTo(sections)) {
                spare.setSections(sections, sampleRate, snap = false)
                waiting = null
            } else waiting = sections
            current.canGlideTo(sections) -> current.setSections(sections, sampleRate, snap = false)
            else -> exchange(sections)
        }
    }

    private fun exchange(sections: List<Biquad>) {
        spare.setSections(sections, rate, snap = true)
        blending = true
        settle = (rate * SETTLE_SECONDS).toInt()
        blend = 0.0
    }

    fun reset() {
        if (blending) finish()
        waiting?.let { current.setSections(it, rate, snap = true) }
        waiting = null
        blending = false
        current.reset()
    }

    private fun finish() {
        val old = current
        current = spare
        spare = old
        blending = false
        waiting?.let { next ->
            waiting = null
            if (current.canGlideTo(next)) current.setSections(next, rate, snap = false) else exchange(next)
        }
    }

    fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        if (!blending) {
            current.process(l, r, n)
            return
        }
        l.copyInto(otherL, 0, 0, n)
        r.copyInto(otherR, 0, 0, n)
        current.process(l, r, n)
        spare.process(otherL, otherR, n)
        val step = 1.0 / (rate * BLEND_SECONDS)
        for (i in 0 until n) {
            if (settle > 0) settle-- else blend = min(1.0, blend + step)
            l[i] += (otherL[i] - l[i]) * blend
            r[i] += (otherR[i] - r[i]) * blend
        }
        if (blend >= 1.0) finish()
    }

    private companion object {
        const val SETTLE_SECONDS = 0.05
        const val BLEND_SECONDS = 0.012
    }
}

/** The ear weighting of the loudness standard ITU-R BS.1770, for any sample rate. */
object KWeighting {
    fun sections(sampleRate: Double): List<Biquad> {
        val shelfK = tan(PI * 1681.974450955533 / sampleRate)
        val q = 0.7071752369554196
        val vh = 10.0.pow(3.999843853973347 / 20.0)
        val vb = vh.pow(0.4996667741545416)
        val a0 = 1.0 + shelfK / q + shelfK * shelfK
        val shelf = Biquad(
            (vh + vb * shelfK / q + shelfK * shelfK) / a0,
            2.0 * (shelfK * shelfK - vh) / a0,
            (vh - vb * shelfK / q + shelfK * shelfK) / a0,
            2.0 * (shelfK * shelfK - 1.0) / a0,
            (1.0 - shelfK / q + shelfK * shelfK) / a0
        )
        val cutK = tan(PI * 38.13547087602444 / sampleRate)
        val cutQ = 0.5003270373238773
        val c0 = 1.0 + cutK / cutQ + cutK * cutK
        val lowCut = Biquad(1.0, -2.0, 1.0, 2.0 * (cutK * cutK - 1.0) / c0, (1.0 - cutK / cutQ + cutK * cutK) / c0)
        return listOf(shelf, lowCut)
    }
}

/** Conversions shared by the DSP stages. */
internal object DspMath {
    fun dbToLin(db: Double): Double = 10.0.pow(db / 20.0)
    fun linToDb(lin: Double): Double = 20.0 * log10(max(lin, 1e-15))
    fun onePole(hz: Double, sampleRate: Double): Double = 1.0 - exp(-2.0 * PI * hz / sampleRate)
    fun timeConstant(seconds: Double, sampleRate: Double): Double = exp(-1.0 / (sampleRate * max(seconds, 1e-6)))
    fun octaves(hz: Double, reference: Double): Double = ln(hz / reference) / ln(2.0)

}
