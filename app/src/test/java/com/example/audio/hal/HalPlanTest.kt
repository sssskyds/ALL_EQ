package com.example.audio.hal

import com.example.audio.dsp.DspSetup
import com.example.audio.dsp.Fft
import com.example.audio.dsp.ToneCurve
import com.example.audio.dsp.ToneEngine
import com.example.model.DspConfig
import com.example.model.EqMode
import com.example.model.FetCompressorConfig
import com.example.model.FilterType
import com.example.model.HalPrecision
import com.example.model.ParametricFilter
import com.example.model.PresetCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The equalizer stages of Android's DynamicsProcessing effect as implemented in AOSP: half-overlapping blocks, faded
 * in and out with a sine window before and after, and one gain per FFT bin without smoothing. The first test pins it to numbers from the real library.
 */
private class EffectModel(private val sampleRate: Int, frameMs: Float) {
    private val n = Integer.highestOneBit((frameMs * sampleRate / 1000f).toInt() - 1) * 2
    private val gain = DoubleArray(n / 2 + 1) { 1.0 }
    private val fft = Fft(n)
    private val window = DoubleArray(n) { sin(PI * (it + 0.5) / n) }

    fun stage(cutoffsHz: FloatArray, db: FloatArray) = apply {
        var next = 0
        for (band in cutoffsHz.indices) {
            val stop = min(n / 2, (0.5 + cutoffsHz[band] * n / sampleRate).toInt())
            for (bin in next..stop) gain[bin] *= 10.0.pow(db[band] / 20.0)
            next = max(next, stop + 1)
        }
    }

    /** Gain for a steady tone in dB. */
    fun db(hz: Double): Double {
        // Working in blocks adds faint side tones; bass needs a longer look to tell them apart.
        val blocks = max(7, (if (hz < 400) 0.7 * sampleRate / (n / 2) else 0.0).toInt())
        val out = DoubleArray(n * (blocks + 1) / 2)
        val w = 2.0 * PI * hz / sampleRate
        for (b in 0 until blocks) {
            val re = DoubleArray(n) { sin(w * (it + b * n / 2)) * window[it] }
            val im = DoubleArray(n)
            fft.forward(re, im)
            for (k in 0 until n) {
                val g = gain[min(k, n - k)]
                re[k] *= g
                im[k] *= g
            }
            fft.inverse(re, im)
            for (i in 0 until n) out[i + b * n / 2] += re[i] * window[i]
        }
        // Whole periods, windowed, from the part where all blocks overlap.
        var c = 0.0
        var s = 0.0
        var weight = 0.0
        val from = n / 2
        val length = out.size - n
        for (i in 0 until length) {
            val h = 0.5 - 0.5 * cos(2.0 * PI * i / length)
            c += out[from + i] * h * cos(w * (from + i))
            s += out[from + i] * h * sin(w * (from + i))
            weight += h
        }
        return 20.0 * log10(hypot(c, s) * 2.0 / weight + 1e-12)
    }
}

class HalPlanTest {
    private val dry = DspConfig(limiterEnabled = false, autoHeadroomProtection = false)

    private fun effect(config: DspConfig, precision: HalPrecision, rate: Int, widenDb: Double = 0.0, channel: Int = 0): EffectModel {
        val layout = HalLayout(precision, rate)
        val plan = HalPlan.build(DspSetup(config), layout, widenDb)
        return EffectModel(rate, layout.frameMs)
            .stage(layout.firstCutoffsHz, plan.firstEqDb[channel])
            .stage(layout.secondCutoffsHz, plan.secondEqDb[channel])
    }

    private fun slider(band: Int) = dry.copy(eqMode = EqMode.ISO_31, bandGains = List(31) { if (it == band) 12f else 0f })

    @Test
    fun `the model behaves like the library on real phones`() {
        // Measured with libdynproc.so from Android 13 at 48 kHz.
        for ((hz, db) in listOf(31.0 to 2.43, 40.0 to 4.53, 50.0 to 5.0, 63.0 to 2.36, 80.0 to 0.01)) {
            assertEquals("50 Hz slider at $hz Hz", db, effect(slider(4), HalPrecision.BALANCED, 48_000).db(hz), 0.1)
        }
        assertEquals(9.9, effect(slider(7), HalPrecision.BALANCED, 48_000).db(100.0), 0.1)
        assertEquals(4.3, effect(slider(11), HalPrecision.LOW_LATENCY, 48_000).db(250.0), 0.1)
        // The old layout, one third-octave band per slider at 10 ms: the 100 Hz slider did nothing.
        val old = EqMode.ISO_31.frequenciesHz
        val cutoffs = FloatArray(31) { if (it < 30) sqrt(old[it].toFloat() * old[it + 1]) else 20_000f }
        val gains = FloatArray(31) { if (it == 7) 12f else 0f }
        assertEquals(0.0, EffectModel(48_000, 10f).stage(cutoffs, gains).db(100.0), 0.01)
    }

    @Test
    fun `every slider has an effect at every precision and rate`() {
        for (precision in HalPrecision.entries) for (rate in listOf(44_100, 48_000, 96_000)) for (band in 0 until 31) {
            val hz = EqMode.ISO_31.frequenciesHz
            val fx = effect(slider(band), precision, rate)
            val loudest = (max(0, band - 2)..min(30, band + 2)).maxOf { fx.db(hz[it].toDouble()) }
            assertTrue("$precision at $rate Hz: ${hz[band]} Hz reaches only $loudest dB", loudest > 0.5)
        }
    }

    @Test
    fun `sliders are exact where the effect is fine enough`() {
        for (rate in listOf(44_100, 48_000)) for (band in 13 until 30) {
            val hz = EqMode.ISO_31.frequenciesHz[band].toDouble()
            assertEquals("$hz Hz", 12.0, effect(slider(band), HalPrecision.BALANCED, rate).db(hz), 1.0)
        }
    }

    @Test
    fun `presets and imported corrections keep their shape`() {
        val autoEq = dry.copy(
            eqMode = EqMode.PARAMETRIC, parametricPreampDb = -6f,
            parametricFilters = listOf(
                ParametricFilter(FilterType.LOW_SHELF, 105f, 5.5f, 0.7f), ParametricFilter(FilterType.PEAKING, 180f, -3.2f, 0.8f),
                ParametricFilter(FilterType.PEAKING, 1350f, 2.1f, 1.8f), ParametricFilter(FilterType.PEAKING, 2900f, -4.4f, 2.6f),
                ParametricFilter(FilterType.PEAKING, 5600f, 5.1f, 4.2f), ParametricFilter(FilterType.HIGH_SHELF, 10_000f, -2.5f, 0.7f)
            )
        )
        val presets = PresetCatalog.builtInPresets.map { it.applyTo(dry).copy(outputGainDb = 0f, limiterEnabled = false, virtualizerEnabled = false) }
        for ((name, config, limit) in listOf(Triple("AutoEq", autoEq, 0.6)) + presets.map { Triple(it.activePresetId, it, 0.8) }) {
            val curve = ToneCurve(DspSetup(config), ToneEngine.SYSTEM_WIDE)
            val fx = effect(config, HalPrecision.BALANCED, 48_000)
            var sum = 0.0
            val hz = EqMode.ISO_31.frequenciesHz.map { it.toDouble() }.filter { it < 19_000 }
            for (f in hz) sum += (fx.db(f) - (curve.db(f) - curve.preampDb)).pow(2)
            assertTrue("$name is off by ${sqrt(sum / hz.size)} dB", sqrt(sum / hz.size) < limit)
        }
    }

    @Test
    fun `no stage uses more bands than phones support`() {
        for (precision in HalPrecision.entries) for (rate in listOf(32_000, 44_100, 48_000, 88_200, 96_000, 192_000)) {
            val layout = HalLayout(precision, rate)
            for ((bands, cutoffs) in listOf(layout.first to layout.firstCutoffsHz, layout.second to layout.secondCutoffsHz)) {
                assertTrue("$precision at $rate Hz: ${bands.size} bands", bands.size in 1..32)
                assertEquals("bands leave no gap", layout.steps.indices.toList(), bands.flatten())
                assertTrue("limits rise", cutoffs.toList().zipWithNext().all { (a, b) -> b > a })
                assertEquals(20_000f, cutoffs.last(), 0f)
            }
        }
    }

    @Test
    fun `flat settings leave the effect neutral`() {
        val plan = HalPlan.build(DspSetup(DspConfig()), HalLayout(HalPrecision.BALANCED, 48_000))
        assertEquals(0f, plan.inputGainDb, 0f)
        assertTrue((plan.firstEqDb + plan.secondEqDb).all { stage -> stage.all { it == 0f } })
        assertTrue(plan.compressor.isEmpty())
        // The average level of full-scale music never comes near this.
        assertTrue(plan.limiter!!.thresholdDb >= -1f)
        assertNull(HalPlan.build(DspSetup(DspConfig(limiterEnabled = false)), HalLayout(HalPrecision.BALANCED, 48_000)).limiter)
    }

    @Test
    fun `automatic headroom keeps every boost below full scale`() {
        val layout = HalLayout(HalPrecision.BALANCED, 48_000)
        for (preset in PresetCatalog.builtInPresets) {
            val config = preset.applyTo(DspConfig()).copy(outputGainDb = 0f)
            val plan = HalPlan.build(DspSetup(config), layout, widenDb = 2.0)
            for (c in 0..1) {
                val second = DoubleArray(layout.steps.size)
                layout.second.forEachIndexed { b, steps -> steps.forEach { second[it] = plan.secondEqDb[c][b].toDouble() } }
                layout.first.forEachIndexed { b, steps ->
                    for (i in steps) assertTrue(preset.name, plan.inputGainDb + plan.firstEqDb[c][b] + second[i] <= 0.01)
                }
            }
        }
    }

    @Test
    fun `balance turns down the other side`() {
        val right = dry.copy(channelPan = 1f)
        assertEquals(-18.4, effect(right, HalPrecision.BALANCED, 48_000, channel = 0).db(1000.0), 0.1)
        assertEquals(0.0, effect(right, HalPrecision.BALANCED, 48_000, channel = 1).db(1000.0), 0.01)
    }

    @Test
    fun `widening moves sides apart without changing the balance`() {
        val left = effect(dry, HalPrecision.BALANCED, 48_000, widenDb = 3.0, channel = 0)
        val right = effect(dry, HalPrecision.BALANCED, 48_000, widenDb = 3.0, channel = 1)
        val hz = List(60) { 260.0 * 45.0.pow(it / 59.0) }
        val difference = hz.map { left.db(it) - right.db(it) }
        assertTrue(difference.maxOf { abs(it) } > 5.0)
        assertEquals(0.0, difference.average(), 1.0)
        assertEquals("bass stays centred", 0.0, left.db(100.0) - right.db(100.0), 0.01)
    }

    @Test
    fun `compressor stages follow the settings`() {
        val layout = HalLayout(HalPrecision.BALANCED, 48_000)
        fun bands(c: DspConfig) = HalPlan.build(DspSetup(c), layout).compressor
        assertEquals(5, bands(dry.copy(mbcEnabled = true)).size)
        assertEquals(10, bands(dry.copy(eqMode = EqMode.DYNAMIC_10)).size)
        val fet = bands(dry.copy(fetCompressor = FetCompressorConfig(enabled = true, thresholdDb = -20f, ratio = 4f, makeupGainDb = 3f)))
        assertEquals(1, fet.size)
        assertEquals(4f, fet[0].ratio, 0f)
        assertEquals(3f, fet[0].postGainDb, 0f)
        assertEquals(20_000f, fet[0].cutoffHz, 0f)

        val gain = bands(dry.copy(agcEnabled = true, targetLufs = -14f, agcMaxGainX = 4)).single()
        assertEquals("quiet music is raised by the maximum gain", 12f, gain.postGainDb, 0.1f)
        assertTrue(gain.thresholdDb < -26f)

        for (c in listOf(dry.copy(mbcEnabled = true), dry.copy(eqMode = EqMode.DYNAMIC_10, mbcEnabled = true, fetCompressor = FetCompressorConfig(enabled = true)))) {
            val cutoffs = bands(c).map { it.cutoffHz }
            assertTrue("limits rise", cutoffs.zipWithNext().all { (a, b) -> b > a })
            assertTrue(bands(c).all { it.ratio in 1f..20f && it.thresholdDb in -80f..0f })
        }
    }
}
