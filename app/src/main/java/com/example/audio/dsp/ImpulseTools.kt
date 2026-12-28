package com.example.audio.dsp

import java.util.Random
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** An impulse response at the playback rate. Its time zero is [leadIn] samples after the first one. */
class PreparedImpulse(val channels: List<FloatArray>, val leadIn: Int)

/** Gets impulse responses ready for playback. */
object ImpulseTools {
    const val MAX_SECONDS = 4.0
    private const val TAIL_FLOOR = 1e-4 // -80 dB

    /** Resamples, trims the silent end and matches the level, so switching between files does not change the volume. */
    fun prepare(impulse: ImpulseData, sampleRate: Int): PreparedImpulse {
        val limit = (MAX_SECONDS * impulse.sampleRate).toInt()
        val source = impulse.channels.map { channel ->
            val cut = if (channel.size > limit) fadeOut(channel.copyOf(limit), impulse.sampleRate / 20) else channel
            FloatArray(cut.size) { i -> cut[i].takeIf { it.isFinite() } ?: 0f }
        }
        var leadIn = 0
        val converted = if (impulse.sampleRate == sampleRate) source else {
            // A filter kernel keeps its response only if it is scaled along with the number of samples.
            val scale = impulse.sampleRate.toFloat() / sampleRate
            val resampler = SincResampler(impulse.sampleRate, sampleRate)
            leadIn = resampler.leadIn
            source.map { x -> resampler.convert(x).also { y -> for (i in y.indices) y[i] *= scale } }
        }
        val peak = converted.maxOf { x -> x.maxOfOrNull { abs(it) } ?: 0f }
        if (peak <= 0f) return PreparedImpulse(listOf(floatArrayOf(1f)), 0)
        val end = converted.maxOf { x -> x.indexOfLast { abs(it) > peak * TAIL_FLOOR } } + 1
        val gain = levelMatch(converted, sampleRate).toFloat()
        return PreparedImpulse(converted.map { x -> FloatArray(end) { i -> x.getOrElse(i) { 0f } * gain } }, leadIn)
    }

    private fun fadeOut(x: FloatArray, samples: Int): FloatArray {
        for (i in 0 until min(samples, x.size)) x[x.size - 1 - i] *= i / samples.toFloat()
        return x
    }

    /** Gain that makes music through this impulse response as loud as without it. */
    fun levelMatch(channels: List<FloatArray>, sampleRate: Int): Double {
        val reference = weightedEnergy(floatArrayOf(1f), sampleRate)
        // For true stereo each ear receives two paths, whose energies add up.
        val perEar = channels.sumOf { weightedEnergy(it, sampleRate) } / min(2, channels.size)
        return if (perEar <= 0.0) 1.0 else sqrt(reference / perEar)
    }

    /** Energy after weighting like music (equal per octave) and like the ear (ITU-R BS.1770). */
    private fun weightedEnergy(x: FloatArray, sampleRate: Int): Double {
        val rate = sampleRate.toDouble()
        val k = KWeighting.sections(rate)
        val poles = DoubleArray(6) { DspMath.onePole(20.0 * 4.0.pow(it), rate) }
        val gains = DoubleArray(6) { 2.0.pow(-it) }
        val low = DoubleArray(6)
        val z = DoubleArray(4)
        var energy = 0.0
        for (n in 0 until x.size + sampleRate / 10) {
            val input = if (n < x.size) x[n].toDouble() else 0.0
            var v = 0.0
            for (p in poles.indices) {
                low[p] += poles[p] * (input - low[p])
                v += low[p] * gains[p]
            }
            for (s in 0 until 2) {
                val b = k[s]
                val y = b.b0 * v + z[s * 2]
                z[s * 2] = b.b1 * v - b.a1 * y + z[s * 2 + 1]
                z[s * 2 + 1] = b.b2 * v - b.a2 * y
                v = y
            }
            energy += v * v
        }
        return energy
    }

    /** Tone of an impulse response at the given frequencies in dB, relative to its average. */
    fun signature(channels: List<FloatArray>, sampleRate: Int, frequencies: List<Int>): List<Float> {
        val length = min(channels.maxOf { it.size }, sampleRate)
        var size = 1024
        while (size < max(length, sampleRate / 8) && size < 131_072) size *= 2
        val fft = Fft(size)
        val power = DoubleArray(size / 2 + 1)
        for (channel in channels) {
            val re = DoubleArray(size)
            val im = DoubleArray(size)
            for (i in 0 until min(size, channel.size)) re[i] = channel[i].toDouble()
            fft.forward(re, im)
            for (k in power.indices) power[k] += re[k] * re[k] + im[k] * im[k]
        }
        val gain = levelMatch(channels, sampleRate)
        val ears = min(2, channels.size)
        return frequencies.map { hz ->
            val from = (hz / 1.3 * size / sampleRate).toInt().coerceIn(0, size / 2)
            val to = (hz * 1.3 * size / sampleRate).toInt().coerceIn(from, size / 2)
            var sum = 0.0
            for (k in from..to) sum += power[k]
            val mean = sum / (to - from + 1) / ears * gain * gain
            (10.0 * log10(max(mean, 1e-6))).toFloat().coerceIn(-15f, 15f)
        }
    }
}

/**
 * The built-in impulse responses. They are computed, not recorded: a tone curve, and for the two rooms a pattern of
 * reflections with a decaying tail. They are created at the playback rate, so they sound the same at every rate.
 */
object SyntheticImpulses {
    private class Tone(vararg val filters: DoubleArray)
    private class Room(val seconds: Double, val tail: Double, val firstMs: Double, val spreadMs: Double, val reflections: Int, val cross: Double)

    private fun shelfLow(hz: Double, db: Double) = doubleArrayOf(0.0, hz, db, 0.7)
    private fun bell(hz: Double, db: Double, q: Double) = doubleArrayOf(1.0, hz, db, q)
    private fun shelfHigh(hz: Double, db: Double) = doubleArrayOf(2.0, hz, db, 0.7)

    private val tones = mapOf(
        "irs_studer_tape" to Tone(bell(70.0, 2.2, 0.9), shelfHigh(9000.0, -2.8), bell(2500.0, 0.6, 0.7)),
        "irs_neve_1073" to Tone(shelfLow(110.0, 1.8), bell(1600.0, 1.4, 0.8), shelfHigh(11_000.0, 2.2)),
        "irs_dolby_hall" to Tone(shelfLow(80.0, 2.4), shelfHigh(9000.0, 0.8)),
        "irs_tube_warmth" to Tone(shelfLow(220.0, 1.8), bell(3200.0, -0.8, 0.8), shelfHigh(8000.0, -2.0)),
        "irs_nearfield" to Tone(bell(350.0, -1.4, 0.9), bell(3000.0, 1.8, 0.9), shelfLow(60.0, -0.8)),
        "irs_quad_surround" to Tone(shelfHigh(8000.0, -1.5))
    )

    private val rooms = mapOf(
        "irs_dolby_hall" to Room(seconds = 0.45, tail = 0.05, firstMs = 7.0, spreadMs = 48.0, reflections = 9, cross = 0.7),
        "irs_quad_surround" to Room(seconds = 1.8, tail = 0.06, firstMs = 17.0, spreadMs = 95.0, reflections = 12, cross = 0.85)
    )

    fun isBuiltIn(id: String): Boolean = id in tones

    fun create(id: String, sampleRate: Int): ImpulseData? {
        val tone = tones[id] ?: return null
        val room = rooms[id]
        if (room == null) {
            val x = DoubleArray((sampleRate * 0.12).toInt()).also { it[0] = 1.0 }
            return ImpulseData(id, sampleRate, listOf(shape(x, tone, sampleRate)))
        }
        return ImpulseData(id, sampleRate, List(4) { path ->
            val direct = path == 0 || path == 3
            val x = roomPath(room, direct, seed = 31L * (path + 1) + id.hashCode(), sampleRate)
            shape(x, tone, sampleRate)
        })
    }

    private fun roomPath(room: Room, direct: Boolean, seed: Long, sampleRate: Int): DoubleArray {
        val random = Random(seed)
        val x = DoubleArray((room.seconds * sampleRate).toInt())
        val share = if (direct) 1.0 else room.cross
        for (i in 0 until room.reflections) {
            val ms = room.firstMs + room.spreadMs * (i + random.nextDouble() * 0.8) / room.reflections
            val at = (ms / 1000.0 * sampleRate).toInt().coerceIn(1, x.size - 1)
            x[at] += share * 0.32 * exp(-1.6 * i / room.reflections) * if (random.nextBoolean()) 1.0 else -1.0
        }
        // Diffuse tail: noise that gets darker and quieter, 60 dB down at the end. Scaled so that the energy per
        // second is the same at every rate.
        val density = sqrt(48_000.0 / sampleRate)
        val from = (room.firstMs / 1000.0 * sampleRate).toInt()
        var low = 0.0
        for (i in from until x.size) {
            val t = (i - from).toDouble() / (x.size - from)
            val a = DspMath.onePole(9000.0 * (1.0 - 0.75 * t), sampleRate.toDouble())
            low += a * (random.nextGaussian() - low)
            x[i] += low * share * room.tail * density * exp(-6.9 * t) * min(1.0, (i - from) / (0.012 * sampleRate))
        }
        if (direct) x[0] += 1.0
        return x
    }

    private fun shape(x: DoubleArray, tone: Tone, sampleRate: Int): FloatArray {
        val rate = sampleRate.toDouble()
        val sections = tone.filters.map { (kind, hz, db, q) ->
            when (kind) {
                0.0 -> BiquadDesign.lowShelf(rate, hz, db, q)
                1.0 -> BiquadDesign.peaking(rate, hz, db, q)
                else -> BiquadDesign.highShelf(rate, hz, db, q)
            }
        }
        val cascade = BiquadCascade(sections.size)
        cascade.setSections(sections, sampleRate)
        cascade.process(x, DoubleArray(x.size), x.size)
        return FloatArray(x.size) { x[it].toFloat() }
    }
}
