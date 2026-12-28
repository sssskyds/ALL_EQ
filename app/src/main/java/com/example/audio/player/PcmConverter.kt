package com.example.audio.player

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt

/** [androidCode] is the value of the matching `AudioFormat.ENCODING_PCM_*` constant. */
enum class PcmEncoding(val androidCode: Int, val bytes: Int) {
    PCM_16(2, 2), PCM_8(3, 1), FLOAT(4, 4), PCM_24(21, 3), PCM_32(22, 4);

    companion object {
        fun of(androidCode: Int): PcmEncoding? = entries.firstOrNull { it.androidCode == androidCode }
    }
}

/**
 * Turns decoded audio into stereo floats. More than two channels are mixed down as usual (centre at -3 dB, surround
 * at -6 dB, no subwoofer channel) and scaled, so that the result cannot clip even if all channels are at full level.
 */
class PcmConverter(val encoding: PcmEncoding, val channels: Int) {
    private val left = FloatArray(channels)
    private val right = FloatArray(channels)
    val frameBytes = encoding.bytes * channels

    init {
        require(channels >= 1)
        // Android's channel order: front left, front right, centre, subwoofer, back left, back right, ...
        val layout = when (channels) {
            1 -> listOf(BOTH_FULL)
            2 -> listOf(LEFT, RIGHT)
            3 -> listOf(LEFT, RIGHT, CENTRE)
            4 -> listOf(LEFT, RIGHT, SURROUND_LEFT, SURROUND_RIGHT)
            5 -> listOf(LEFT, RIGHT, CENTRE, SURROUND_LEFT, SURROUND_RIGHT)
            7 -> listOf(LEFT, RIGHT, CENTRE, SILENT, SURROUND_LEFT, SURROUND_RIGHT, SURROUND_BOTH)
            else -> listOf(LEFT, RIGHT, CENTRE, SILENT, SURROUND_LEFT, SURROUND_RIGHT, SURROUND_LEFT, SURROUND_RIGHT)
        }
        for (c in 0 until channels) layout.getOrNull(c)?.let { (l, r) ->
            left[c] = l
            right[c] = r
        }
        val scale = 1f / max(1f, max(left.sum(), right.sum()))
        for (c in 0 until channels) {
            left[c] *= scale
            right[c] *= scale
        }
    }

    /** Appends everything in [data] to [out] from [at], a frame index, and returns the number of frames. */
    fun convert(data: ByteBuffer, out: FloatArray, at: Int = 0): Int {
        data.order(ByteOrder.LITTLE_ENDIAN)
        val frames = data.remaining() / frameBytes
        var pos = data.position()
        for (i in at until at + frames) {
            if (channels == 2) {
                out[i * 2] = sample(data, pos)
                out[i * 2 + 1] = sample(data, pos + encoding.bytes)
            } else {
                var l = 0f
                var r = 0f
                for (c in 0 until channels) {
                    val v = sample(data, pos + c * encoding.bytes)
                    l += v * left[c]
                    r += v * right[c]
                }
                out[i * 2] = l
                out[i * 2 + 1] = r
            }
            pos += frameBytes
        }
        data.position(pos)
        return frames
    }

    private fun sample(b: ByteBuffer, at: Int): Float = when (encoding) {
        PcmEncoding.PCM_16 -> b.getShort(at) / 32_768f
        PcmEncoding.PCM_8 -> ((b.get(at).toInt() and 0xFF) - 128) / 128f
        PcmEncoding.PCM_24 -> ((b.get(at + 2).toInt() shl 16) or ((b.get(at + 1).toInt() and 0xFF) shl 8) or (b.get(at).toInt() and 0xFF)) / 8_388_608f
        PcmEncoding.PCM_32 -> (b.getInt(at) / 2_147_483_648.0).toFloat()
        PcmEncoding.FLOAT -> b.getFloat(at).let { if (it.isFinite()) it else 0f }
    }

    private companion object {
        val BOTH_FULL = 1f to 1f
        val LEFT = 1f to 0f
        val RIGHT = 0f to 1f
        val CENTRE = 0.7071f to 0.7071f
        val SURROUND_LEFT = 0.5f to 0f
        val SURROUND_RIGHT = 0f to 0.5f
        val SURROUND_BOTH = 0.3536f to 0.3536f
        val SILENT = 0f to 0f
    }
}

/** For phones without float output. Rounds with a little noise, so that quiet passages do not distort. */
class Dither16 {
    private var seed = 0x2545F491

    fun convert(data: FloatArray, from: Int, count: Int, out: ShortArray) {
        for (i in 0 until count) {
            val v = data[from + i] * 32_767f + random() - random()
            out[i] = v.coerceIn(-32_768f, 32_767f).roundToInt().toShort()
        }
    }

    private fun random(): Float {
        seed = seed xor (seed shl 13)
        seed = seed xor (seed ushr 17)
        seed = seed xor (seed shl 5)
        return (seed ushr 8) / 16_777_216f
    }
}
