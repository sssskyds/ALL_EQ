package com.example.audio.dsp

import com.example.audio.PcmDspProcessor
import com.example.audio.dsp.TestSignals.DRY
import com.example.audio.dsp.TestSignals.amplitude
import com.example.audio.dsp.TestSignals.db
import com.example.audio.dsp.TestSignals.music
import com.example.audio.dsp.TestSignals.rms
import com.example.audio.dsp.TestSignals.run
import com.example.audio.dsp.TestSignals.sine
import com.example.model.AgcStrength
import com.example.model.AnalogXLevel
import com.example.model.BassMode
import com.example.model.ClassicEnhancersConfig
import com.example.model.DspConfig
import com.example.model.EffectIntensity
import com.example.model.EqMode
import com.example.model.FetCompressorConfig
import com.example.model.FilterType
import com.example.model.ModulationEffect
import com.example.model.ParametricFilter
import com.example.model.PresetCatalog
import com.example.model.ReverbSpace
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory
import kotlin.math.abs
import kotlin.math.max

class SignalChainTest {

    private val everything = DspConfig(
        bandGains = List(10) { if (it % 2 == 0) 5f else -3f }, bassEnabled = true, clarityEnabled = true, vseEnabled = true,
        dynamicSystemEnabled = true, tube6n1jEnabled = true, analogXEnabled = true,
        classicEnhancers = ClassicEnhancersConfig(xBassEnabled = true, xWideEnabled = true, bbeEnabled = true),
        virtualizerEnabled = true, differentialSurroundEnabled = true, vheEnabled = true, stereoImagerEnabled = true,
        reverbEnabled = true, modulationEffect = ModulationEffect.SLOW_CHORUS, agcEnabled = true, mbcEnabled = true,
        fetCompressor = FetCompressorConfig(enabled = true), cureTechEnabled = true, convolverEnabled = true
    )

    // region Transparency and level

    @Test
    fun `a new install passes audio through bit for bit`() {
        for (rate in listOf(44_100, 48_000, 192_000)) {
            val x = music(rate, 0.3, 0.1)
            assertArrayEquals(x, run(PcmDspProcessor(), x, rate, DspConfig().copy(limiterEnabled = false)), 0f)
        }
    }

    @Test
    fun `the default limiter only delays quiet audio`() {
        val x = music(48_000, 0.3, 0.05)
        val p = PcmDspProcessor()
        val y = run(p, x, 48_000, DspConfig())
        val delay = p.latencySamples
        assertTrue(delay in 1..400)
        for (i in 0 until x.size / 2 - delay) assertEquals(x[i * 2], y[(i + delay) * 2], 1e-7f)
    }

    @Test
    fun `bypass passes audio through and leaves nothing behind`() {
        val rate = 48_000
        val p = PcmDspProcessor()
        val hall = DRY.copy(reverbEnabled = true, reverbSpace = ReverbSpace.LARGE_HALL, reverbWetSignal = 90)
        run(p, music(rate, 1.0, 0.2), rate, hall)
        val x = music(rate, 0.5, 0.1, seed = 4)
        val bypassed = run(p, x, rate, hall.copy(masterEnabled = false))
        for (i in rate / 10 until x.size / 2) assertEquals(x[i * 2], bypassed[i * 2], 0f)
        val silence = run(p, FloatArray(rate), rate, hall)
        assertTrue("old reverb must be gone, peak ${silence.max()}", silence.all { abs(it) < 1e-6f })
    }

    @Test
    fun `switching bypass does not jump in time or click`() {
        val rate = 48_000
        val p = PcmDspProcessor()
        // The impulse response makes the chain more than ten milliseconds late.
        val on = DRY.copy(convolverEnabled = true, limiterEnabled = true, limiterThresholdDb = 0f, selectedConvolverId = "delta")
        p.loadCustomImpulse("delta", floatArrayOf(1f), floatArrayOf(1f), rate)
        val tone = sine(440.0, rate, rate * 2, 0.4)
        val out = FloatArray(tone.size)
        val plans = listOf(true, false, true, false).map { p.prepare(DspSetup(on.copy(masterEnabled = it)), rate) }
        var pos = 0
        while (pos < rate * 2) {
            val part = tone.copyOfRange(pos * 2, (pos + 1000) * 2)
            p.process(part, 1000, plans[pos * 4 / (rate * 2)])
            part.copyInto(out, pos * 2)
            pos += 1000
        }
        val steepest = 0.4 * 2 * Math.PI * 440 / rate
        for (i in 2000 until rate * 2) assertTrue("click at $i", abs(out[i * 2] - out[(i - 1) * 2]) < steepest * 1.05)
        assertEquals("the level never dips", 0.4 / Math.sqrt(2.0), rms(out, 0, 2000, rate * 2), 0.002)
    }

    @Test
    fun `every preset stays below full scale with automatic headroom`() {
        val rate = 48_000
        for (preset in PresetCatalog.builtInPresets) {
            val config = preset.applyTo(DspConfig()).copy(limiterEnabled = false)
            val curve = ToneCurve(DspSetup(config), ToneEngine.IN_APP)
            val loudest = ToneCurve.GRID.maxBy { curve.db(it) }.coerceIn(30.0, 15_000.0)
            val out = run(PcmDspProcessor(), sine(loudest, rate, rate / 2, 0.5), rate, config)
            val level = db(amplitude(out, loudest, rate, rate / 4, rate / 5) / 0.5) - config.outputGainDb - config.masterGateDb
            assertTrue("${preset.name} adds $level dB at ${loudest.toInt()} Hz", level <= 0.4)
        }
    }

    @Test
    fun `switches that are off are really off`() {
        val rate = 48_000
        val hot = sine(1000.0, rate, 9600, 0.95)
        // Automatic headroom used to switch a limiter on behind the user's back.
        assertArrayEquals(hot, run(PcmDspProcessor(), hot, rate, DspConfig(limiterEnabled = false)), 0f)
    }

    // endregion

    // region Limiter

    @Test
    fun `the limiter keeps its ceiling without distorting`() {
        for (rate in listOf(44_100, 48_000, 96_000, 192_000)) {
            val config = DRY.copy(limiterEnabled = true, limiterThresholdDb = -1f, outputGainDb = 9f)
            val loud = run(PcmDspProcessor(), music(rate, 1.0, 0.25), rate, config)
            val ceiling = DspMath.dbToLin(-1.0)
            assertTrue("peak ${loud.maxOf { abs(it) }}", loud.all { abs(it) <= ceiling + 1e-6 })

            val tone = run(PcmDspProcessor(), sine(1000.0, rate, rate, 0.9), rate, config)
            val from = rate / 2
            val length = rate / 10
            val harmonics = (2..5).sumOf { amplitude(tone, 1000.0 * it, rate, from, length) }
            val thd = harmonics / amplitude(tone, 1000.0, rate, from, length)
            assertTrue("limited sine at $rate Hz has ${thd * 100} % distortion", thd < 0.002)
        }
    }

    @Test
    fun `levels report peak, limiting and clipping`() {
        val rate = 48_000
        val p = PcmDspProcessor()
        run(p, sine(1000.0, rate, rate / 2, 0.5), rate, DRY.copy(outputGainDb = 12f, limiterEnabled = true, limiterThresholdDb = -1f))
        var levels = p.takeLevels()
        assertEquals(-1f, levels.peakDb, 0.1f)
        assertEquals(-6.9f, levels.limiterReductionDb, 0.3f)
        assertEquals(0, levels.clippedSamples)
        run(p, sine(1000.0, rate, rate / 2, 0.5), rate, DRY.copy(outputGainDb = 12f))
        levels = p.takeLevels()
        assertTrue(levels.clippedSamples > 1000)
        assertTrue(levels.peakDb > 5f)
    }

    // endregion

    // region Convolver

    private fun impulse(vararg taps: Pair<Int, Float>, size: Int = 64) = FloatArray(size).also { for ((i, v) in taps) it[i] = v }

    @Test
    fun `mixing dry and convolved sound does not hollow it out`() {
        val rate = 48_000
        val p = PcmDspProcessor()
        p.loadCustomImpulse("delta", impulse(0 to 1f), impulse(0 to 1f), rate)
        val config = DRY.copy(convolverEnabled = true, selectedConvolverId = "delta", convolverIntensity = EffectIntensity.SLIGHT)
        for (hz in listOf(47.0, 94.0, 1000.0, 5000.0)) {
            val out = run(PcmDspProcessor().also { it.loadCustomImpulse("delta", impulse(0 to 1f), impulse(0 to 1f), rate) }, sine(hz, rate, rate, 0.5), rate, config)
            assertEquals("$hz Hz", 0.0, db(amplitude(out, hz, rate, rate / 2, rate / 4) / 0.5), 0.05)
        }
    }

    @Test
    fun `partitioned convolution equals direct convolution`() {
        val rate = 48_000
        val random = java.util.Random(3)
        for (length in listOf(1, 511, 512, 513, 5000, 40_000)) {
            val h = FloatArray(length) { (random.nextGaussian() * Math.exp(-4.0 * it / length)).toFloat() }
            val ready = ImpulseTools.prepare(ImpulseData("x", rate, listOf(h)), rate).channels[0]
            val convolver = Convolver(ConvolutionKernel.build(ImpulseData("x", rate, listOf(h)), rate))
            val n = length + 3000
            val at = 777
            val l = DoubleArray(n + convolver.latency)
            val r = DoubleArray(n + convolver.latency)
            l[at] = 0.5
            r[at + 5] = -0.25
            for (from in l.indices step 256) {
                val len = minOf(256, l.size - from)
                val a = l.copyOfRange(from, from + len)
                val b = r.copyOfRange(from, from + len)
                convolver.process(a, b, len, Ramp(1.0), Ramp(0.0), Ramp(0.0))
                a.copyInto(l, from)
                b.copyInto(r, from)
            }
            var worst = 0.0
            for (i in ready.indices) {
                worst = max(worst, abs(l[convolver.latency + at + i] - 0.5 * ready[i]))
                worst = max(worst, abs(r[convolver.latency + at + 5 + i] + 0.25 * ready[i]))
            }
            assertTrue("length $length differs by $worst", worst < 1e-6)
        }
    }

    @Test
    fun `true stereo files send each path to the right ear`() {
        val rate = 48_000
        // Order: left to left, left to right, right to left, right to right.
        val data = ImpulseData("quad", rate, listOf(impulse(0 to 1f), impulse(10 to 0.5f), impulse(20 to 0.25f), impulse(30 to 0.125f)))
        val convolver = Convolver(ConvolutionKernel.build(data, rate))
        val l = DoubleArray(1024).also { it[0] = 1.0 }
        val r = DoubleArray(1024)
        for (from in 0 until 1024 step 256) {
            val a = l.copyOfRange(from, from + 256)
            val b = r.copyOfRange(from, from + 256)
            convolver.process(a, b, 256, Ramp(1.0), Ramp(0.0), Ramp(0.0))
            a.copyInto(l, from)
            b.copyInto(r, from)
        }
        val direct = l[512]
        assertTrue(direct > 0.1)
        assertEquals("left input reaches the right ear after 10 samples", direct * 0.5, r[512 + 10], 1e-6)
        assertEquals("the right-to-left path stays silent", 0.0, l[512 + 20], 1e-6)
        assertEquals("the right-to-right path stays silent", 0.0, r[512 + 30], 1e-6)
    }

    @Test
    fun `an impulse response sounds the same at every sample rate`() {
        val source = 44_100
        val h = FloatArray(2000).also { h ->
            val x = DoubleArray(2000).also { it[0] = 1.0 }
            val c = BiquadCascade(1)
            c.setSections(listOf(BiquadDesign.peaking(source.toDouble(), 3000.0, 9.0, 2.0)), source)
            c.process(x, DoubleArray(2000), 2000)
            for (i in h.indices) h[i] = x[i].toFloat()
        }
        for (rate in listOf(44_100, 48_000, 96_000, 192_000)) {
            fun level(hz: Double): Double {
                val p = PcmDspProcessor().also { it.loadCustomImpulse("bell", h, h, source) }
                val out = run(p, sine(hz, rate, rate / 2, 0.1), rate, DRY.copy(convolverEnabled = true, selectedConvolverId = "bell"))
                return db(amplitude(out, hz, rate, rate / 4, rate / 5) / 0.1)
            }
            assertEquals("bell stays at 3 kHz, played at $rate Hz", 9.0, level(3000.0) - level(300.0), 0.2)
            assertEquals("no bell at 6 kHz, played at $rate Hz", 0.9, level(6000.0) - level(300.0), 0.6)
        }
    }

    @Test
    fun `convolver keeps the loudness of music`() {
        val rate = 48_000
        val x = music(rate, 2.0, 0.1)
        val before = LoudnessMeter(rate).apply { add(x, x.size / 2) }.integratedLufs()
        for (preset in PresetCatalog.builtInConvolvers) {
            val y = run(PcmDspProcessor(), x, rate, DRY.copy(convolverEnabled = true, selectedConvolverId = preset.id))
            val after = LoudnessMeter(rate).apply { add(y, y.size / 2) }.integratedLufs()
            assertEquals(preset.name, before, after, 1.0)
        }
    }

    @Test
    fun `only the impulse responses used last stay in memory`() {
        val p = PcmDspProcessor()
        repeat(12) { p.loadCustomImpulse("file $it", floatArrayOf(1f), floatArrayOf(1f)) }
        val kept = (0 until 12).filter { p.hasImpulse("file $it") }
        assertEquals((12 - kept.size until 12).toList(), kept)
        assertTrue("enough for a comparison while a rule is in use", kept.size in 3..6)
        assertTrue(p.hasImpulse(PresetCatalog.DEFAULT_CONVOLVER_ID))
    }

    @Test
    fun `an impulse response that is not loaded changes nothing`() {
        val x = music(48_000, 0.2, 0.1)
        assertArrayEquals(x, run(PcmDspProcessor(), x, 48_000, DRY.copy(convolverEnabled = true, selectedConvolverId = "gone")), 0f)
    }

    // endregion

    // region Saturation

    @Test
    fun `tube and amplifier add warmth, not distortion`() {
        val rate = 48_000
        val cases = EffectIntensity.entries.map { "tube $it" to DRY.copy(tube6n1jEnabled = true, tube6n1jIntensity = it) } +
            AnalogXLevel.entries.map { "amplifier $it" to DRY.copy(analogXEnabled = true, analogXLevel = it) }
        for ((name, config) in cases) {
            fun measure(amp: Double, hz: Double = 1000.0): Pair<Double, Double> {
                val y = run(PcmDspProcessor(), sine(hz, rate, rate, amp), rate, config)
                val f = amplitude(y, hz, rate, rate / 2, 4800)
                return db(f / amp) to (2..5).sumOf { amplitude(y, hz * it, rate, rate / 2, 4800) } / f
            }
            val (gain, thd) = measure(0.25)
            assertEquals("$name keeps the level at -12 dBFS", 0.0, gain, 0.1)
            assertTrue("$name has ${thd * 100} % distortion at -12 dBFS", thd in 0.004..0.09)
            assertTrue("$name is clean on quiet sounds", measure(0.01).second < 0.005)

            // 15 kHz: the third harmonic (45 kHz) would fold back to 3 kHz without oversampling.
            val y = run(PcmDspProcessor(), sine(15_000.0, rate, rate, 0.5), rate, config)
            val alias = db(amplitude(y, 3000.0, rate, rate / 2, 4800) / amplitude(y, 15_000.0, rate, rate / 2, 4800))
            assertTrue("$name folds back at $alias dB", alias < -70)
        }
    }

    // endregion

    // region Dynamics

    @Test
    fun `loudness meter matches the standard`() {
        // EBU Tech 3341, test 1: a stereo 1 kHz sine at -23 dBFS reads -23 LUFS.
        for (rate in listOf(44_100, 48_000, 96_000)) {
            val meter = LoudnessMeter(rate).apply { add(sine(1000.0, rate, rate * 5, DspMath.dbToLin(-23.0)), rate * 5) }
            assertEquals(-23.0, meter.integratedLufs(), 0.1)
        }
    }

    @Test
    fun `automatic gain reaches the target loudness at every strength`() {
        val rate = 48_000
        for (strength in AgcStrength.entries) for (target in listOf(-14f, -20f)) for (level in listOf(0.02, 0.15)) {
            val config = DRY.copy(agcEnabled = true, agcStrength = strength, targetLufs = target, agcMaxGainX = 16, agcMaxOutputDb = -0.1f)
            val y = run(PcmDspProcessor(), music(rate, 14.0, level), rate, config)
            val settled = y.copyOfRange(7 * rate * 2, y.size)
            val got = LoudnessMeter(rate).apply { add(settled, settled.size / 2) }.integratedLufs()
            assertEquals("$strength, target $target, input $level", target.toDouble(), got, 1.5)
        }
    }

    @Test
    fun `multiband compressor is flat when nothing is compressed`() {
        val rate = 48_000
        val config = DRY.copy(mbcEnabled = true, mbcBands = DRY.mbcBands.map { it.copy(thresholdDb = 0f, postGainDb = 0f) })
        for (hz in listOf(30.0, 90.0, 160.0, 280.0, 600.0, 1200.0, 2500.0, 4500.0, 12_000.0)) {
            val y = run(PcmDspProcessor(), sine(hz, rate, rate, 0.05), rate, config)
            assertEquals("$hz Hz", 0.0, db(amplitude(y, hz, rate, rate / 2, rate / 4) / 0.05), 0.05)
        }
    }

    // endregion

    // region Precision and resources

    @Test
    fun `bass filters stay accurate and quiet at high sample rates`() {
        for (rate in listOf(48_000, 96_000, 192_000)) {
            val config = DRY.copy(
                eqMode = EqMode.PARAMETRIC,
                parametricFilters = listOf(ParametricFilter(FilterType.PEAKING, 25f, 6f, 1f), ParametricFilter(FilterType.PEAKING, 60f, -6f, 2f))
            )
            val y = run(PcmDspProcessor(), sine(1000.0, rate, rate, 0.5), rate, config)
            // Remove the tone itself (the EQ shifts its phase a little); what remains is noise and distortion.
            var a = 0.0
            var b = 0.0
            for (i in rate / 2 until rate) {
                a += y[i * 2] * kotlin.math.sin(2.0 * Math.PI * 1000.0 * i / rate) * 4 / rate
                b += y[i * 2] * kotlin.math.cos(2.0 * Math.PI * 1000.0 * i / rate) * 4 / rate
            }
            var noise = 0.0
            for (i in rate / 2 until rate) {
                val w = 2.0 * Math.PI * 1000.0 * i / rate
                val e = y[i * 2] - a * kotlin.math.sin(w) - b * kotlin.math.cos(w)
                noise += e * e
            }
            val residual = db(kotlin.math.sqrt(noise / (rate / 2)))
            assertTrue("residual at $rate Hz: $residual dB", residual < -125)
            val tone = kotlin.math.hypot(a, b)
            assertEquals(0.5, tone, 0.002)
        }
    }

    @Test
    fun `processing allocates nothing`() {
        val rate = 48_000
        val p = PcmDspProcessor()
        val plan = p.prepare(DspSetup(everything, isSpeakerRoute = true), rate)
        val block = music(rate, 0.1, 0.1)
        val frames = block.size / 2
        repeat(50) { p.process(block.copyOf(), frames, plan) }
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val work = block.copyOf()
        val id = Thread.currentThread().id
        val before = threads.getThreadAllocatedBytes(id)
        repeat(100) { p.process(work, frames, plan) }
        val used = threads.getThreadAllocatedBytes(id) - before
        assertTrue("allocated $used bytes for ten seconds of audio", used < 20_000)
    }

    @Test
    fun `everything at once is stable at every rate and leaves room on the processor`() {
        for (rate in listOf(8_000, 22_050, 44_100, 96_000, 192_000)) {
            val x = music(rate, 2.0, 0.2)
            val p = PcmDspProcessor()
            run(p, x, rate, everything, speaker = true)
            val start = System.nanoTime()
            val y = run(p, x, rate, everything, speaker = true)
            val load = (System.nanoTime() - start) / 2e9
            println("LOAD everything on at $rate Hz: %.1f %% of one core".format(load * 100))
            assertTrue(y.all { it.isFinite() && abs(it) <= 1f })
            assertTrue("load at $rate Hz is $load", load < 0.6)
            assertTrue("sound must not collapse", rms(y, 0, rate, 2 * rate) > 0.02)
        }
    }

    @Test
    fun `invalid input does not silence the chain for good`() {
        val rate = 48_000
        val p = PcmDspProcessor()
        val x = music(rate, 0.5, 0.1)
        x[5000] = Float.NaN
        x[5001] = Float.POSITIVE_INFINITY
        x[6000] = 1e30f
        val y = run(p, x, rate, everything)
        assertTrue(y.all { it.isFinite() })
        assertTrue(rms(run(p, music(rate, 1.0, 0.1), rate, everything), 0, rate / 2, rate) > 0.01)
    }

    // endregion

    // region Analyser

    @Test
    fun `all 32 bars are distinct at every rate`() {
        for (rate in listOf(44_100, 48_000, 96_000, 192_000)) for (bar in 0 until SpectrumAnalyzer.BARS) {
            val hz = SpectrumAnalyzer.CENTERS_HZ[bar].coerceAtMost(19_500.0)
            val p = PcmDspProcessor()
            run(p, sine(hz, rate, rate / 2, 0.5), rate, DRY)
            var bars = p.spectrum()
            repeat(8) { bars = p.spectrum() }
            assertEquals("$hz Hz at $rate Hz lights bar", bar, bars.indexOf(bars.max()))
            assertEquals("height at $hz Hz", (66.0 - 6.0) / 66.0, bars.max().toDouble(), 0.05)
        }
    }

    // endregion

    private fun parametric(vararg filters: ParametricFilter) = DRY.copy(eqMode = EqMode.PARAMETRIC, parametricFilters = filters.toList())

    @Test
    fun `turning every control while music plays never clicks`() {
        val rate = 48_000
        val p = PcmDspProcessor()
        val tone = sine(100.0, rate, rate * 6, 0.2)
        val steps = listOf(
            DRY, DRY.copy(bandGains = List(10) { 12f }), DRY.copy(bandGains = List(10) { -12f }), DRY.copy(eqMode = EqMode.ISO_31, bandGains = List(31) { 6f }),
            DRY.copy(bassEnabled = true, bassMode = BassMode.SUBWOOFER, bassStrength = 100), DRY.copy(outputGainDb = 6f), DRY.copy(channelPan = 1f),
            DRY.copy(tube6n1jEnabled = true), DRY.copy(limiterEnabled = true), DRY.copy(convolverEnabled = true),
            DRY.copy(convolverEnabled = true, selectedConvolverId = "irs_quad_surround"), DRY.copy(virtualizerEnabled = true, midImageStrength = 50),
            parametric(ParametricFilter(FilterType.LOW_SHELF, 60f, 9f, 0.7f)), parametric(ParametricFilter(FilterType.HIGH_SHELF, 5000f, 9f, 0.7f)),
            parametric(ParametricFilter(FilterType.PEAKING, 90f, 12f, 4f)), parametric(ParametricFilter(FilterType.HIGH_PASS, 60f, 0f, 0.7f)),
            parametric(ParametricFilter(FilterType.PEAKING, 8000f, 12f, 1f), ParametricFilter(FilterType.PEAKING, 50f, 10f, 1f)), DRY
        )
        val plans = steps.map { p.prepare(DspSetup(it), rate) }
        val out = FloatArray(tone.size)
        val block = 1200
        for (from in 0 until rate * 6 step block) {
            val part = tone.copyOfRange(from * 2, (from + block) * 2)
            p.process(part, block, plans[(from.toLong() * plans.size / (rate * 6)).toInt()])
            part.copyInto(out, from * 2)
        }
        // A click is a jump that is far larger than its neighbours: look at the second difference.
        var worst = 0f
        var at = 0
        for (i in 2 until rate * 6) {
            val kink = abs(out[i * 2] - 2 * out[(i - 1) * 2] + out[(i - 2) * 2])
            if (kink > worst) {
                worst = kink
                at = i
            }
        }
        assertTrue("largest kink $worst in step ${at.toLong() * plans.size / (rate * 6)}", worst < 0.008f)
    }
}
