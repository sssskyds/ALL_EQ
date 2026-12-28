package com.example.data

import com.example.audio.dsp.BiquadDesign
import com.example.model.FilterType
import com.example.model.ParametricFilter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/** Builds WAV files. */
internal fun wav(
    channels: List<FloatArray>, rate: Int = 48_000, bits: Int = 16, float: Boolean = false, extensible: Boolean = false,
    formatTag: Int = if (float) 3 else 1, before: ByteArray = ByteArray(0), declaredSize: Int? = null
): ByteArray {
    val frames = channels[0].size
    val width = bits / 8
    val size = frames * channels.size * width
    val fmt = if (extensible) 40 else 16
    val b = ByteBuffer.allocate(12 + 8 + fmt + before.size + 8 + size).order(ByteOrder.LITTLE_ENDIAN)
    b.put("RIFF".toByteArray()).putInt(b.capacity() - 8).put("WAVE".toByteArray())
    b.put("fmt ".toByteArray()).putInt(fmt).putShort((if (extensible) 0xFFFE else formatTag).toShort()).putShort(channels.size.toShort())
    b.putInt(rate).putInt(rate * channels.size * width).putShort((channels.size * width).toShort()).putShort(bits.toShort())
    if (extensible) b.putShort(22).putShort(bits.toShort()).putInt(3).putShort(formatTag.toShort()).put(ByteArray(14))
    b.put(before)
    b.put("data".toByteArray()).putInt(declaredSize ?: size)
    for (i in 0 until frames) for (c in channels) when {
        float && bits == 64 -> b.putDouble(c[i].toDouble())
        float -> b.putFloat(c[i])
        bits == 8 -> b.put((c[i] * 128 + 128).toInt().toByte())
        bits == 16 -> b.putShort((c[i] * 32768).toInt().toShort())
        bits == 24 -> (c[i] * 8388608).toInt().let { b.put(it.toByte()).put((it shr 8).toByte()).put((it shr 16).toByte()) }
        else -> b.putInt((c[i] * 2147483648.0).toLong().coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    }
    return b.array()
}

class ImportParsersTest {
    private val left = floatArrayOf(0.5f, -0.25f, 0.125f, 0f)
    private val right = floatArrayOf(-0.5f, 0.25f, 0f, 0.0625f)

    private fun refused(message: String, work: () -> Unit) {
        val e = assertThrows(ImportException::class.java) { work() }
        assertTrue("\"${e.message}\" should mention \"$message\"", e.message!!.contains(message))
    }

    @Test
    fun `reads every common sample format`() {
        for ((bits, float) in listOf(8 to false, 16 to false, 24 to false, 32 to false, 32 to true, 64 to true)) for (extensible in listOf(false, true)) {
            val r = WavReader.read(wav(listOf(left, right), 44_100, bits, float, extensible))
            assertEquals(44_100, r.sampleRate)
            val tolerance = if (bits == 8) 0.01f else 1e-4f
            assertArrayEquals("$bits bit float=$float", left, r.channels[0], tolerance)
            assertArrayEquals("$bits bit float=$float", right, r.channels[1], tolerance)
        }
    }

    @Test
    fun `keeps true stereo channels apart and values above one`() {
        val four = List(4) { c -> FloatArray(8) { if (it == c) 1.5f else 0f } }
        val r = WavReader.read(wav(four, bits = 32, float = true))
        for (c in 0..3) assertArrayEquals(four[c], r.channels[c], 0f)
    }

    @Test
    fun `finds the audio behind other chunks and with a wrong length`() {
        val list = ByteBuffer.allocate(8 + 6).order(ByteOrder.LITTLE_ENDIAN).put("LIST".toByteArray()).putInt(5).array()
        assertArrayEquals(left, WavReader.read(wav(listOf(left), before = list)).channels[0], 1e-4f)
        assertArrayEquals(left, WavReader.read(wav(listOf(left), declaredSize = -1)).channels[0], 1e-4f)
    }

    @Test
    fun `refuses files that are not impulse responses`() {
        refused("not a WAV") { WavReader.read("ID3 some mp3 file with more than forty-four bytes of content".toByteArray()) }
        refused("not a WAV") { WavReader.read(ByteArray(0)) }
        refused("Compressed") { WavReader.read(wav(listOf(left), formatTag = 0x11)) }
        refused("silent") { WavReader.read(wav(listOf(FloatArray(100)))) }
        refused("no audio") { WavReader.read(wav(listOf(FloatArray(0)))) }
        refused("6 channels") { WavReader.read(wav(List(6) { left })) }
        refused("song") { WavReader.read(wav(listOf(FloatArray(8_000 * 21) { 0.1f }), rate = 8_000)) }
        refused("invalid") { WavReader.read(wav(listOf(floatArrayOf(1f, Float.NaN)), bits = 32, float = true)) }
        refused("damaged") { WavReader.read(wav(listOf(left), rate = 0)) }
    }

    @Test
    fun `never crashes on damaged files`() {
        val random = Random(5)
        val good = wav(listOf(left, right), before = ByteArray(8), extensible = true)
        repeat(3000) {
            val bytes = good.copyOf(random.nextInt(good.size + 1))
            repeat(random.nextInt(6)) { if (bytes.isNotEmpty()) bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() }
            try { WavReader.read(bytes) } catch (_: ImportException) { }
        }
    }

    // region Equalizer files

    private fun vdc(rate: Int, filters: List<ParametricFilter>, negate: Boolean = true) = "SR_$rate:" + filters.joinToString(",") { f ->
        val b = BiquadDesign.fromFilter(f, rate.toDouble())
        val sign = if (negate) -1 else 1
        listOf(b.b0, b.b1, b.b2, sign * b.a1, sign * b.a2).joinToString(",")
    }

    private val filters = listOf(
        ParametricFilter(FilterType.PEAKING, 32f, 5.5f, 0.9f),
        ParametricFilter(FilterType.PEAKING, 210f, -3.8f, 0.7f),
        ParametricFilter(FilterType.LOW_SHELF, 105f, 4f, 0.7f),
        ParametricFilter(FilterType.PEAKING, 9200f, -6.2f, 4.1f)
    )

    @Test
    fun `vdc files give back the filters they were made of`() {
        for (negate in listOf(true, false)) {
            val r = EqTextReader.read(vdc(44_100, filters, negate) + "\n" + vdc(48_000, filters, negate))
            assertEquals(4, r.filters.size)
            for ((want, got) in filters.zip(r.filters)) {
                assertEquals(want.type, got.type)
                assertEquals(want.frequencyHz, got.frequencyHz, want.frequencyHz * 0.002f)
                assertEquals(want.gainDb, got.gainDb, 0.02f)
                assertEquals(want.q, got.q, want.q * 0.01f)
            }
        }
    }

    @Test
    fun `other vdc filters are kept as they are`() {
        val odd = "SR_44100:1,0,0,0,0\nSR_48000:0.2,0.1,0.05,1.2,-0.5"
        val r = EqTextReader.read(odd)
        assertTrue(r.filters.isEmpty())
        assertEquals(1, r.sections48k.size)
        assertEquals("signs are turned to the usual form", -1.2, r.sections48k[0].a1, 0.0)
        assertEquals(1, r.sections44k.size)
    }

    @Test
    fun `damaged vdc files are refused`() {
        refused("incomplete") { EqTextReader.read("SR_48000:1,0,0,0") }
        refused("not a number") { EqTextReader.read("SR_48000:1,0,0,0,abc") }
        refused("unstable") { EqTextReader.read("SR_48000:1,0,0,0,3") }
        refused("no filters") { EqTextReader.read("SR_48000:") }
    }

    @Test
    fun `reads AutoEq parametric files`() {
        val r = EqTextReader.read(
            """
            Preamp: -6.4 dB
            Filter 1: ON LSC Fc 105 Hz Gain 6.2 dB Q 0.70
            Filter 2: ON PK Fc 2200.5 Hz Gain -2,5 dB Q 1.41
            Filter 3: ON HSC Fc 10000 Hz Gain -3.0 dB Q 0.70
            Filter 4: OFF PK Fc 50 Hz Gain 12.0 dB Q 1.00
            """.trimIndent()
        )
        assertEquals(-6.4f, r.preampDb, 0f)
        assertEquals(
            listOf(
                ParametricFilter(FilterType.LOW_SHELF, 105f, 6.2f, 0.7f),
                ParametricFilter(FilterType.PEAKING, 2200.5f, -2.5f, 1.41f),
                ParametricFilter(FilterType.HIGH_SHELF, 10_000f, -3f, 0.7f)
            ),
            r.filters
        )
        assertTrue(r.notes.isEmpty())
    }

    @Test
    fun `reads files of other programs and says what is missing`() {
        val r = EqTextReader.read(
            """
            Filter Settings file
            Room EQ V5.20
            Channel: L
            Filter  1: ON  PK       Fc   63,10 Hz  Gain -5,00 dB  Q  4,320
            Filter  2: ON  Modal    Fc   100 Hz  Gain -2.0 dB  BW Oct 1
            Filter  3: ON  BP       Fc   100 Hz  Q 1
            Filter  4: ON  None
            Filter  5: ON  HPQ      Fc   20 Hz  Q 0.8
            Channel: R
            Filter  1: ON  PK       Fc   80 Hz  Gain -5.0 dB  Q  4
            """.trimIndent()
        )
        assertEquals(listOf(63.1f, 100f, 20f), r.filters.map { it.frequencyHz })
        assertEquals("one octave wide", 1.414f, r.filters[1].q, 0.001f)
        assertEquals(FilterType.HIGH_PASS, r.filters[2].type)
        assertEquals(2, r.notes.size)
    }

    @Test
    fun `reads graphic curves and tables`() {
        val g = EqTextReader.read("GraphicEQ: 20 -5.1; 21 -4.9; 1000 0.0; 20000 -12.4")
        assertEquals(listOf(20f, 21f, 1000f, 20_000f), g.points.map { it.hz })
        assertEquals(-12.4f, g.points.last().db, 0f)

        val csv = EqTextReader.read("frequency,raw,error,smoothed,error_smoothed,equalization,target\n20,1,2,3,4,5.5,6\n1000,1,2,3,4,-1.5,6\n20000,1,2,3,4,0,6")
        assertEquals(listOf(5.5f, -1.5f, 0f), csv.points.map { it.db })

        for (text in listOf("31 2.5\n1000 -1\n16000 3", "31;2,5\n1000;-1\n16000;3", "31: 2.5\n1000: -1\n16000: 3", "31, 2.5\n1000, -1\n16000, 3", "31\t2.5\n1000\t-1\n16000\t3", "# note\n31,2.5\n1000,-1.0\n16000,3.0")) {
            assertEquals(text, listOf(2.5f, -1f, 3f), EqTextReader.read(text).points.map { it.db })
        }
    }

    @Test
    fun `refuses text without a curve`() {
        for (text in listOf("", "Hello world", "1. Buy milk\n2. Call home\n3. Sleep", "{\"a\": 1}", "frequency,raw\n20,81.2\n1000,75.0\n20000,60.1", "\u0000\u0001\u0002")) {
            assertThrows(text, ImportException::class.java) { EqTextReader.read(text) }
        }
        refused("GraphicEQ line is damaged") { EqTextReader.read("GraphicEQ: 20 -5; 30") }
        refused("impossible") { EqTextReader.read("Filter 1: ON PK Fc 100 Hz Gain 900 dB Q 1") }
    }

    @Test
    fun `the summary shows the real curve`() {
        val r = EqTextReader.read("Preamp: -5 dB\nFilter 1: ON PK Fc 1000 Hz Gain 5 dB Q 1")
        assertEquals(5f, r.summary()[5], 0.01f)
        assertEquals(0f, r.summary()[0], 0.05f)
        assertEquals("1 filter, preamp -5.0 dB, AutoEq / Equalizer APO", r.describe())
        assertEquals(1, r.toDdcProfile("x", "HD 600").filters.size)
    }

    // endregion
}
