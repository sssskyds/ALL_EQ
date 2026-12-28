package com.example.audio.dsp

import com.example.model.ClassicEnhancersConfig
import com.example.model.DdcProfile
import com.example.model.DspConfig
import com.example.model.EffectIntensity
import com.example.model.EqMode
import com.example.model.FilterType
import com.example.model.ParametricFilter
import com.example.model.PresetCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ToneCurveTest {

    private val rates = listOf(44_100, 48_000, 96_000, 192_000)
    private val graphicModes = EqMode.entries.filter { !it.isDynamic && !it.isParametric }

    private fun solve(curve: ToneCurve, rate: Int): BankSolution = curve.solveBank(rate)

    private fun sumDb(solution: BankSolution, hz: Double, rate: Int) =
        solution.gainDb + solution.sections.sumOf { it.magnitudeDb(hz, rate.toDouble()) }

    private fun worstError(config: DspConfig, rate: Int, from: Double = 25.0, to: Double = 16_000.0): Double {
        val curve = ToneCurve(DspSetup(config), ToneEngine.IN_APP)
        val solution = solve(curve, rate)
        return ToneCurve.GRID.filter { it in from..to }.maxOf { abs(sumDb(solution, it, rate) - curve.db(it)) }
    }

    @Test
    fun `all sliders at plus six give plus six everywhere`() {
        for (mode in graphicModes) for (rate in rates) {
            val error = worstError(DspConfig(eqMode = mode, bandGains = List(mode.bandCount) { 6f }), rate)
            assertTrue("$mode at $rate Hz is off by $error dB", error < 0.05)
        }
    }

    @Test
    fun `one slider gives the gain it shows at its own frequency`() {
        for (mode in graphicModes) for (rate in listOf(48_000, 192_000)) for (band in 0 until mode.bandCount) {
            val hz = mode.frequenciesHz[band].toDouble()
            if (hz > 16_000) continue
            val config = DspConfig(eqMode = mode, bandGains = List(mode.bandCount) { if (it == band) 9f else 0f })
            val curve = ToneCurve(DspSetup(config), ToneEngine.IN_APP)
            val got = sumDb(solve(curve, rate), hz, rate)
            assertEquals("$mode band $hz Hz at $rate Hz", 9.0, got, 1.2)
        }
    }

    @Test
    fun `every built-in preset is reproduced closely`() {
        for (preset in PresetCatalog.builtInPresets) for (rate in rates) {
            val error = worstError(preset.applyTo(DspConfig()), rate)
            assertTrue("${preset.name} at $rate Hz is off by $error dB", error < 0.4)
        }
    }

    @Test
    fun `moderate intensity applies exactly the displayed value`() {
        val config = DspConfig(bandGains = List(10) { if (it == 5) 6f else 0f })
        assertEquals(6.0, ToneCurve(DspSetup(config), ToneEngine.SYSTEM_WIDE).db(1000.0), 1e-6)
        assertEquals(3.0, ToneCurve(DspSetup(config.copy(presetIntensity = EffectIntensity.SLIGHT)), ToneEngine.SYSTEM_WIDE).db(1000.0), 1e-6)
    }

    @Test
    fun `flat reference is flat whatever was active before`() {
        val busy = DspConfig(
            bassEnabled = true, clarityEnabled = true, vseEnabled = true, dynamicSystemEnabled = true, tube6n1jEnabled = true,
            analogXEnabled = true, virtualizerEnabled = true, reverbEnabled = true, outputGainDb = 6f,
            masterGateIntensity = EffectIntensity.EXTREME, classicEnhancers = ClassicEnhancersConfig(xBassEnabled = true, bbeEnabled = true)
        )
        val flat = PresetCatalog.builtInPresets.first { it.id == PresetCatalog.FLAT_ID }.applyTo(busy)
        for (engine in ToneEngine.entries) assertTrue(ToneCurve(DspSetup(flat, isSpeakerRoute = true), engine).isFlat)
        assertEquals(0f, flat.outputGainDb)
        assertEquals(0f, flat.masterGateDb)
        assertTrue(!flat.virtualizerEnabled && !flat.reverbEnabled && !flat.tube6n1jEnabled && !flat.analogXEnabled)
    }

    @Test
    fun `new installs do not change the sound`() {
        for (engine in ToneEngine.entries) assertTrue(ToneCurve(DspSetup(DspConfig(), isSpeakerRoute = true), engine).isFlat)
    }

    @Test
    fun `automatic headroom removes the peak of the combined curve`() {
        for (preset in PresetCatalog.builtInPresets) for (intensity in EffectIntensity.entries) {
            val config = preset.applyTo(DspConfig()).copy(presetIntensity = intensity, bassIntensity = intensity, clarityIntensity = intensity)
            val curve = ToneCurve(DspSetup(config), ToneEngine.SYSTEM_WIDE)
            val loudest = ToneCurve.GRID.maxOf { curve.db(it) } + curve.headroomDb()
            assertTrue("${preset.name} $intensity still peaks at $loudest dB", loudest <= 0.01)
        }
        val off = DspConfig(bandGains = List(10) { 12f }, autoHeadroomProtection = false)
        assertEquals(0.0, ToneCurve(DspSetup(off), ToneEngine.IN_APP).headroomDb(), 0.0)
    }

    @Test
    fun `parametric filters and corrections are part of the curve`() {
        val filter = ParametricFilter(FilterType.PEAKING, 3200f, 6f, 4.5f)
        val parametric = DspConfig(eqMode = EqMode.PARAMETRIC, parametricFilters = listOf(filter), bandGains = List(10) { 12f })
        val curve = ToneCurve(DspSetup(parametric), ToneEngine.IN_APP)
        assertEquals("sliders are ignored in parametric mode", 0.0, curve.db(100.0), 0.05)
        assertEquals(6.0, curve.db(3200.0), 0.01)

        val ddc = DdcProfile("x", "x", "x", "x", List(10) { 0f }, filters = listOf(filter), preampDb = -6f)
        val corrected = ToneCurve(DspSetup(DspConfig(ddcEnabled = true), ddc = ddc), ToneEngine.IN_APP)
        assertEquals(0.0, corrected.db(3200.0), 0.01)
        assertEquals(-6.0, corrected.db(100.0), 0.05)
        assertEquals("the profile's own preamp already covers its peak", 0.0, corrected.headroomDb(), 0.02)
    }

    @Test
    fun `loudness change follows broadband gain`() {
        val config = DspConfig(bandGains = List(10) { -5f })
        assertEquals(-5.0, ToneCurve(DspSetup(config), ToneEngine.IN_APP).loudnessChangeDb, 0.01)
    }
}
