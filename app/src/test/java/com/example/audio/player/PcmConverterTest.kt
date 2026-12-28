package com.example.audio.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class PcmConverterTest {
    private fun bytes(encoding: PcmEncoding, values: List<Double>): ByteBuffer {
        val b = ByteBuffer.allocate(values.size * encoding.bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (v in values) when (encoding) {
            PcmEncoding.PCM_16 -> b.putShort((v * 32768).toInt().toShort())
            PcmEncoding.PCM_8 -> b.put((v * 128 + 128).toInt().toByte())
            PcmEncoding.PCM_24 -> (v * 8388608).toInt().let { b.put(it.toByte()).put((it shr 8).toByte()).put((it shr 16).toByte()) }
            PcmEncoding.PCM_32 -> b.putInt((v * 2147483648.0).toLong().toInt())
            PcmEncoding.FLOAT -> b.putFloat(v.toFloat())
        }
        b.flip()
        return b
    }

    @Test
    fun `reads all sample formats`() {
        for (encoding in PcmEncoding.entries) {
            val out = FloatArray(6)
            assertEquals(2, PcmConverter(encoding, 2).convert(bytes(encoding, listOf(0.5, -0.25, -1.0, 0.75)), out, 1))
            assertEquals("$encoding", listOf(0f, 0f, 0.5f, -0.25f, -1f, 0.75f), out.toList())
        }
    }

    @Test
    fun `mono goes to both sides at full level`() {
        val out = FloatArray(2)
        PcmConverter(PcmEncoding.PCM_16, 1).convert(bytes(PcmEncoding.PCM_16, listOf(0.5)), out)
        assertEquals(listOf(0.5f, 0.5f), out.toList())
    }

    @Test
    fun `surround sound keeps its sides and cannot clip`() {
        for (channels in 3..12) {
            val c = PcmConverter(PcmEncoding.FLOAT, channels)
            val out = FloatArray(2)
            c.convert(bytes(PcmEncoding.FLOAT, List(channels) { 1.0 }), out)
            assertTrue("$channels channels: ${out.toList()}", out.all { it in 0.4f..1.00001f })
            c.convert(bytes(PcmEncoding.FLOAT, List(channels) { if (it == 0) 1.0 else 0.0 }), out)
            assertTrue("left stays left", out[0] > 0.35f && out[1] == 0f)
        }
        // In 5.1 the third channel is the voice in the centre, in quadraphonic sound it is behind the listener.
        val out = FloatArray(2)
        PcmConverter(PcmEncoding.FLOAT, 6).convert(bytes(PcmEncoding.FLOAT, listOf(0.0, 0.0, 1.0, 0.0, 0.0, 0.0)), out)
        assertEquals(out[0], out[1], 0f)
        PcmConverter(PcmEncoding.FLOAT, 6).convert(bytes(PcmEncoding.FLOAT, listOf(0.0, 0.0, 0.0, 1.0, 0.0, 0.0)), out)
        assertEquals("no subwoofer", 0f, out[0], 0f)
        PcmConverter(PcmEncoding.FLOAT, 4).convert(bytes(PcmEncoding.FLOAT, listOf(0.0, 0.0, 1.0, 0.0)), out)
        assertEquals(0f, out[1], 0f)
    }

    @Test
    fun `invalid samples become silence`() {
        val out = FloatArray(2)
        PcmConverter(PcmEncoding.FLOAT, 2).convert(bytes(PcmEncoding.FLOAT, listOf(Double.NaN, Double.POSITIVE_INFINITY)), out)
        assertEquals(listOf(0f, 0f), out.toList())
    }

    @Test
    fun `sixteen bit output keeps sounds below its smallest step`() {
        // A tone of a third of a step would vanish with plain rounding.
        val n = 48_000
        val quiet = FloatArray(n) { (sin(2 * PI * 1000 * it / 48_000) / 3 / 32_767).toFloat() }
        val out = ShortArray(n)
        Dither16().convert(quiet, 0, n, out)
        var re = 0.0
        var im = 0.0
        for (i in 0 until n) {
            re += out[i] * cos(2 * PI * 1000 * i / 48_000)
            im += out[i] * sin(2 * PI * 1000 * i / 48_000)
        }
        assertEquals("the tone is still there", 1.0 / 3, 2 * sqrt(re * re + im * im) / n, 0.03)
        Dither16().convert(floatArrayOf(3f, -3f), 0, 2, out)
        assertEquals("no overflow", listOf(Short.MAX_VALUE, Short.MIN_VALUE), out.take(2))
    }

    @Test
    fun `the demo sounds the same at every rate and does not click`() {
        val levels = listOf(48_000, 96_000, 192_000).map { rate ->
            val source = DemoSource(rate)
            val buffer = FloatArray(rate * 2)
            var sum = 0.0
            var peak = 0f
            var jump = 0f
            var last = 0f
            repeat(8) {
                assertEquals(rate, source.read(buffer, rate))
                for (i in 0 until rate) {
                    val v = buffer[i * 2]
                    sum += v * v
                    peak = maxOf(peak, abs(v), abs(buffer[i * 2 + 1]))
                    jump = maxOf(jump, abs(v - last))
                    last = v
                }
            }
            assertTrue("peak $peak", peak in 0.4f..0.95f)
            assertTrue("largest step at $rate: $jump", jump * rate < 9_000)
            10 * log10(sum / rate / 8)
        }
        assertEquals(levels[0], levels[1], 0.05)
        assertEquals(levels[0], levels[2], 0.05)
    }
}
