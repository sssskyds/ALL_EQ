package com.example.audio.dsp

import com.example.model.FilterType
import com.example.model.ParametricFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class BiquadTest {
    private val shapes = listOf(
        ParametricFilter(FilterType.PEAKING, 105f, -5f, 1.8f), ParametricFilter(FilterType.PEAKING, 3200f, 6f, 4.5f),
        ParametricFilter(FilterType.LOW_SHELF, 105f, 6.5f, 0.7f), ParametricFilter(FilterType.LOW_SHELF, 80f, -4f, 0.5f),
        ParametricFilter(FilterType.HIGH_SHELF, 10000f, -3.5f, 0.7f), ParametricFilter(FilterType.HIGH_SHELF, 4000f, 5f, 1.1f)
    )

    @Test
    fun `bells and shelves are recognised from raw coefficients`() {
        for (rate in listOf(44_100.0, 48_000.0)) for (f in shapes) {
            val back = BiquadDesign.recognise(BiquadDesign.fromFilter(f, rate), rate)
            assertNotNull("$f", back)
            assertEquals(f.type, back!!.type)
            assertEquals(f.frequencyHz, back.frequencyHz, f.frequencyHz * 0.002f)
            assertEquals(f.gainDb, back.gainDb, 0.02f)
            assertEquals(f.q, back.q, f.q * 0.01f)
        }
        assertNull(BiquadDesign.recognise(BiquadDesign.highPass(48_000.0, 100.0, 0.7), 48_000.0))
    }

    @Test
    fun `moving a filter to another rate keeps its frequency and shape`() {
        val highPass = BiquadDesign.highPass(48_000.0, 60.0, 0.7)
        val notch = BiquadDesign.notch(48_000.0, 6000.0, 3.0)
        for (to in listOf(44_100.0, 96_000.0, 192_000.0)) {
            for ((s, points) in listOf(highPass to listOf(20.0, 40.0, 60.0, 200.0, 1000.0), notch to listOf(3000.0, 4500.0, 7000.0))) {
                val moved = BiquadDesign.remap(s, 48_000.0, to)
                assertTrue(moved.isStable)
                for (hz in points) assertEquals("$hz Hz at $to", s.magnitudeDb(hz, 48_000.0), moved.magnitudeDb(hz, to), 0.7)
            }
            assertTrue("notch stays at 6 kHz", BiquadDesign.remap(notch, 48_000.0, to).magnitudeDb(6000.0, to) < -40)
        }
    }

    @Test
    fun `a cascade reproduces the designed gain and changes without clicks`() {
        val rate = 48_000
        val cascade = BiquadCascade(4)
        val boost = listOf(BiquadDesign.peaking(rate.toDouble(), 1000.0, 9.0, 1.0))
        cascade.setSections(emptyList(), rate)
        val n = rate
        val l = DoubleArray(n) { 0.25 * sin(2 * PI * 1000 * it / rate) }
        val r = l.copyOf()
        val block = 256
        var pos = 0
        while (pos < n) {
            if (pos >= n / 2 && pos < n / 2 + block) cascade.setSections(boost, rate)
            val len = minOf(block, n - pos)
            val a = l.copyOfRange(pos, pos + len); val b = r.copyOfRange(pos, pos + len)
            cascade.process(a, b, len)
            a.copyInto(l, pos); b.copyInto(r, pos)
            pos += len
        }
        val peak = (n - 4800 until n).maxOf { abs(l[it]) }
        assertEquals(0.25 * 2.818, peak, 0.01)
        val largestStep = (1 until n).maxOf { abs(l[it] - l[it - 1]) }
        val steadyStep = 0.25 * 2.818 * 2 * PI * 1000 / rate
        assertTrue("step $largestStep must not exceed the tone's own slope $steadyStep", largestStep < steadyStep * 1.05)
    }
}
