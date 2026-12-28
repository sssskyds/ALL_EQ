package com.example.audio.player

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Endless demo music for trying out effects without a file: kick, sub bass, a wide pad and a panned arpeggio, so that
 * bass, stereo width and treble all have something to work on.
 */
class DemoSource(override val sampleRate: Int) : PcmSource {
    private val beatFrames = sampleRate / 2
    private val stepFrames = sampleRate / 4
    private val barFrames = sampleRate * 2
    private val releaseFrames = sampleRate / 100
    private val attackFrames = sampleRate / 1000
    private var frame = 0L

    // All envelopes fall exponentially, so each only needs one multiplication per frame.
    private class Decay(rate: Double, frames: Int) {
        private val factor = exp(-rate / frames)
        var value = 1.0
            private set

        fun restart() {
            value = 1.0
        }

        fun advance() {
            value *= factor
        }
    }

    private val kick = Decay(10.5, beatFrames)
    private val kickPitch = Decay(22.0, beatFrames)
    private val perBeat = listOf(kick, kickPitch)
    private val bassAttack = Decay(24.0, barFrames)
    private val bassDecay = Decay(1.4, barFrames)
    private val padAttack = Decay(16.0, barFrames)
    private val padDecay = Decay(2.2, barFrames)
    private val perBar = listOf(bassAttack, bassDecay, padAttack, padDecay)
    private val note = Decay(7.5, stepFrames)
    private val hat = Decay(18.0, stepFrames)
    private val sparkle = Decay(24.0, stepFrames)
    private val perStep = listOf(note, hat, sparkle)

    override fun read(buffer: FloatArray, frames: Int): Int {
        for (i in 0 until frames) next(buffer, i * 2)
        return frames
    }

    private fun next(out: FloatArray, at: Int) {
        val inBeat = (frame % beatFrames).toInt()
        val inStep = (frame % stepFrames).toInt()
        val inBar = (frame % barFrames).toInt()
        if (inBeat == 0) perBeat.forEach(Decay::restart)
        if (inStep == 0) perStep.forEach(Decay::restart)
        if (inBar == 0) perBar.forEach(Decay::restart)

        val t = frame.toDouble() / sampleRate
        val bar = ((frame / barFrames) % 4).toInt()
        // The notes of a bar end just before the next one begins, otherwise the change would click.
        val release = min(1.0, (barFrames - inBar) / releaseFrames.toDouble())

        val kickSound = tone((46.0 + 78.0 * kickPitch.value) * inBeat / sampleRate) * kick.value * 0.34
        val bass = (tone(BASS[bar] * t) * 0.24 + tone(BASS[bar] * 2 * t) * 0.08) * (1.0 - bassAttack.value) * bassDecay.value * release

        var padL = 0.0
        var padR = 0.0
        CHORDS[bar].forEachIndexed { n, hz ->
            val detuned = hz * if (n % 2 == 0) 1.0038 else 0.9962
            val phase = (n + 1) * 1.15 / (2 * PI)
            padL += tone(hz * t) + 0.24 * tone(hz * 2 * t)
            padR += tone(detuned * t + phase) + 0.22 * tone(detuned * 2 * t + phase)
        }
        val pad = (1.0 - padAttack.value) * (0.55 + 0.45 * padDecay.value) * release * 0.21 / CHORDS[bar].size

        val step = ((frame / stepFrames) % ARPEGGIO.size).toInt()
        val arpeggio = (tone(ARPEGGIO[step] * t) * 0.085 + tone(ARPEGGIO[step] * 2 * t) * 0.048 +
            tone(6800.0 * t) * hat.value * 0.025 + tone(12_800.0 * t) * sparkle.value * 0.018) * note.value * min(1.0, inStep / attackFrames.toDouble())
        val leftStep = step % 2 == 0

        out[at] = (kickSound + bass + padL * pad + arpeggio * if (leftStep) 1.0 else 0.28).toFloat()
        out[at + 1] = (kickSound + bass + padR * pad + arpeggio * if (leftStep) 0.28 else 1.0).toFloat()

        for (d in perBeat) d.advance()
        for (d in perStep) d.advance()
        for (d in perBar) d.advance()
        frame++
    }

    override fun close() {}

    private companion object {
        val BASS = doubleArrayOf(55.0, 43.65, 73.42, 65.41)
        val CHORDS = arrayOf(
            doubleArrayOf(220.0, 261.63, 329.63, 392.00, 493.88),
            doubleArrayOf(174.61, 220.0, 261.63, 329.63, 440.0),
            doubleArrayOf(146.83, 220.0, 261.63, 329.63, 392.00),
            doubleArrayOf(164.81, 246.94, 293.66, 392.00, 493.88)
        )
        val ARPEGGIO = doubleArrayOf(523.25, 659.25, 783.99, 987.77, 1318.51, 1567.98, 2093.0, 2637.02)

        const val SIZE = 4096
        val SINE = DoubleArray(SIZE + 1) { sin(2 * PI * it / SIZE) }

        /** Sine of [turns] full turns. The table is accurate to about -130 dB and much faster than [sin]. */
        fun tone(turns: Double): Double {
            val x = (turns - floor(turns)) * SIZE
            val i = x.toInt()
            return SINE[i] + (SINE[i + 1] - SINE[i]) * (x - i)
        }
    }
}
