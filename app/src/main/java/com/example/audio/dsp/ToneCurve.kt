package com.example.audio.dsp

import com.example.model.BassMode
import com.example.model.ClarityMode
import com.example.model.ConvolverPreset
import com.example.model.DdcProfile
import com.example.model.DspConfig
import com.example.model.EqBands
import com.example.model.EqMode
import com.example.model.FilterType
import com.example.model.ParametricFilter
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tanh

/** A configuration together with the data its ids point to. */
data class DspSetup(
    val config: DspConfig,
    val ddc: DdcProfile? = null,
    val convolver: ConvolverPreset? = null,
    val isSpeakerRoute: Boolean = false
)

enum class ToneEngine {
    /** The app's own signal chain: runs tube, amp and impulse responses for real. */
    IN_APP,

    /** Android's effect, which can only equalise: those stages are approximated by their tone. */
    SYSTEM_WIDE
}

/**
 * The one place that decides how loud each frequency should be. Both engines, the response graph, the automatic
 * headroom and the level-matched comparison all read this curve, so they cannot drift apart.
 */
class ToneCurve(setup: DspSetup, private val engine: ToneEngine) {
    private val cfg = setup.config
    private val speaker = setup.isSpeakerRoute && cfg.speakerOptimizationEnabled

    private val graphic: LogCurve? =
        if (cfg.eqMode.isParametric || cfg.bandGains.all { it == 0f }) null
        else LogCurve(
            DoubleArray(cfg.eqMode.bandCount) { cfg.eqMode.frequenciesHz[it].toDouble() },
            DoubleArray(cfg.eqMode.bandCount) {
                cfg.bandGains.getOrElse(it) { 0f }.coerceIn(EqBands.MIN_DB, EqBands.MAX_DB).toDouble() * cfg.presetIntensity.gainMultiplier
            }
        )

    private val ddc = setup.ddc?.takeIf { cfg.ddcEnabled }
    private val ddcScale = cfg.ddcIntensity.gainMultiplier.toDouble()

    /** Raw `.vdc` sections that are neither bells nor shelves, with the rate they were designed for. */
    val rawSections: List<Biquad>
    val rawSectionsRate: Double
    private val ddcPoints: LogCurve?

    init {
        val use48 = ddc?.sections48k.orEmpty()
        val sections = use48.ifEmpty { ddc?.sections44k.orEmpty() }.map { it.toBiquad() }
        rawSectionsRate = if (use48.isNotEmpty()) 48_000.0 else 44_100.0
        // Raw sections cannot be made stronger or weaker, but the curve they draw can.
        val asCurve = sections.isNotEmpty() && ddcScale != 1.0
        rawSections = if (asCurve) emptyList() else sections
        val points = ddc?.points.orEmpty()
        ddcPoints = when {
            asCurve -> LogCurve(GRID, DoubleArray(GRID.size) { i ->
                ddcScale * sections.sumOf { it.magnitudeDb(GRID[i], rawSectionsRate) }
            })
            points.isNotEmpty() -> LogCurve(DoubleArray(points.size) { points[it].hz.toDouble() }, DoubleArray(points.size) { points[it].db * ddcScale })
            else -> null
        }
    }

    private val convolverTone: LogCurve? = setup.convolver
        ?.takeIf { cfg.convolverEnabled && engine == ToneEngine.SYSTEM_WIDE }
        ?.let { c ->
            LogCurve(
                DoubleArray(10) { EqBands.frequenciesHz[it].toDouble() },
                DoubleArray(10) { c.eqSignature10Band.getOrElse(it) { 0f } * cfg.convolverIntensity.wetMultiplier.coerceAtMost(1f).toDouble() }
            )
        }

    /** Filters that must be applied exactly as given: the user's parametric EQ and imported corrections. */
    val exactFilters: List<ParametricFilter> = buildList {
        if (cfg.eqMode.isParametric) {
            val scale = cfg.presetIntensity.gainMultiplier
            cfg.parametricFilters.filter { it.enabled }.forEach { add(it.copy(gainDb = it.gainDb * scale)) }
        }
        ddc?.filters?.filter { it.enabled }?.forEach { add(it.copy(gainDb = (it.gainDb * ddcScale).toFloat())) }
    }

    /** Level change that comes with the filters themselves, such as AutoEq's "Preamp" line. */
    val preampDb: Double =
        (if (cfg.eqMode.isParametric) cfg.parametricPreampDb.toDouble() else 0.0) + (ddc?.preampDb?.toDouble() ?: 0.0) * ddcScale

    /** Frequencies the user sets directly. An engine that works in steps should be exact here. */
    val anchorsHz: List<Double> =
        (if (cfg.eqMode.isParametric || graphic == null) emptyList() else cfg.eqMode.frequenciesHz.map { it.toDouble() }) +
            exactFilters.filter { it.type == FilterType.PEAKING || it.type == FilterType.NOTCH }.map { it.frequencyHz.toDouble() }

    private val evaluated: List<Biquad> = exactFilters.map { BiquadDesign.fromFilter(it, EVALUATION_RATE) }

    /** Contribution of the sliders and tone modules. Smooth enough for a third-octave filter bank. */
    fun broadDb(hz: Double, includeGraphicEq: Boolean = true): Double {
        var g = 0.0
        if (includeGraphicEq) graphic?.let { g += it.at(hz) }
        ddcPoints?.let { g += it.at(hz) }
        convolverTone?.let { g += it.at(hz) }
        g += modulesDb(hz)
        return g
    }

    /** The filters for the in-app engine that produce [broadDb]. */
    fun solveBank(sampleRate: Int, includeGraphicEq: Boolean = true): BankSolution {
        // Half-octave sliders and dense imported curves fall between third-octave filters.
        val fine = (graphic != null && cfg.eqMode == EqMode.GRAPHIC_20) || (ddcPoints?.size ?: 0) > 31
        return GraphicBank.get(sampleRate, if (fine) 6 else 3).solve { broadDb(it, includeGraphicEq) }
    }

    fun exactDb(hz: Double): Double {
        var g = 0.0
        for (b in evaluated) g += b.magnitudeDb(hz, EVALUATION_RATE)
        for (b in rawSections) g += b.magnitudeDb(hz, rawSectionsRate)
        return g
    }

    /** The complete intended response in dB, before headroom. */
    fun db(hz: Double): Double = broadDb(hz) + exactDb(hz) + preampDb

    /** Highest point of the curve between 20 Hz and 20 kHz. */
    val peakDb: Double by lazy {
        var peak = Double.NEGATIVE_INFINITY
        for (hz in GRID) peak = max(peak, db(hz))
        for (f in exactFilters) peak = max(peak, db(f.frequencyHz.toDouble().coerceIn(20.0, 20_000.0)))
        peak
    }

    /** What automatic headroom takes off, always zero or negative. */
    fun headroomDb(extraPeakDb: Double = 0.0): Double =
        if (cfg.autoHeadroomProtection) -max(0.0, peakDb + extraPeakDb) else 0.0

    /**
     * How much louder music sounds with this curve, in dB. Uses equal energy per octave (close to real programme
     * material) and the ear weighting of the loudness standard ITU-R BS.1770.
     */
    val loudnessChangeDb: Double by lazy {
        var before = 0.0
        var after = 0.0
        for (hz in GRID) {
            val w = 10.0.pow(kWeightDb(hz) / 10.0)
            before += w
            after += w * 10.0.pow(db(hz) / 10.0)
        }
        10.0 * log10(after / before)
    }

    val isFlat: Boolean by lazy { GRID.all { abs(db(it)) < 0.05 } }

    private fun modulesDb(hz: Double): Double {
        var g = 0.0
        if (cfg.bassEnabled && cfg.bassStrength > 0) {
            g += bassDb(hz) * (cfg.bassStrength / 100.0) * cfg.bassIntensity.gainMultiplier
        }
        if (cfg.clarityEnabled && cfg.clarityBoost > 0) {
            val f = (cfg.clarityBoost / 100.0) * cfg.clarityIntensity.gainMultiplier
            g += f * when (cfg.clarityMode) {
                ClarityMode.NATURAL -> 3.8 * above(hz, 1900.0) + 2.4 * bell(hz, 3400.0, 0.8)
                ClarityMode.OZONE_PLUS -> 7.8 * above(hz, 2700.0, 0.6) - 1.6 * bell(hz, 300.0, 0.45)
                ClarityMode.XHIFI -> 4.2 * above(hz, 2400.0) + 4.8 * above(hz, 5600.0)
            }
        }
        if (cfg.vseEnabled && cfg.vseStrength > 0) {
            val slope = (DspMath.octaves(hz, 4500.0) / DspMath.octaves(16_000.0, 4500.0)).coerceIn(0.0, 1.0)
            g += 6.8 * slope * (cfg.vseStrength / 100.0) * cfg.vseIntensity.gainMultiplier
        }
        if (cfg.dynamicSystemEnabled) {
            val dev = cfg.dynamicSystemDevice
            val mult = cfg.dynamicSystemIntensity.gainMultiplier.toDouble()
            g += dev.lowBoostDb * (0.45 + (cfg.dynamicBassPct / 100.0) * 0.75) * mult * below(hz, 150.0)
            g += dev.highLiftDb * 0.9 * mult * above(hz, 3700.0)
        }
        g += enhancersDb(hz)
        if (speaker) {
            val m = cfg.speakerOptIntensity.gainMultiplier.toDouble()
            g += m * (-3.0 * below(hz, 62.0, 0.4) + 2.6 * bell(hz, 150.0, 0.6) + 3.2 * bell(hz, 3500.0, 0.85))
        }
        if (cfg.cureTechEnabled) g += cfg.cureTechLevel.hfRollDb * above(hz, 4000.0, 0.6)

        if (engine == ToneEngine.SYSTEM_WIDE) {
            if (cfg.tube6n1jEnabled) {
                val m = cfg.tube6n1jIntensity.gainMultiplier.toDouble()
                g += m * (1.8 * bell(hz, 200.0, 0.8) - 1.2 * above(hz, 8000.0, 0.8))
            }
            if (cfg.analogXEnabled) {
                val d = cfg.analogXLevel.drive.toDouble()
                g += d * (2.6 * bell(hz, 120.0, 0.9) + 1.2 * bell(hz, 2600.0, 0.7) - 0.9 * above(hz, 10_000.0, 0.8))
            }
        }
        return g
    }

    private fun bassDb(hz: Double): Double {
        val f0 = cfg.bassFrequencyHz.toDouble()
        val triangle = max(0.0, 1.0 - abs(DspMath.octaves(hz, f0)) / 1.65)
        return when (cfg.bassMode) {
            BassMode.NATURAL -> 5.5 * triangle
            BassMode.PURE_BASS_PLUS -> 7.8 * triangle
            BassMode.SUBWOOFER -> 10.2 * below(hz, f0 * 1.4)
        }
    }

    private fun enhancersDb(hz: Double): Double {
        val ce = cfg.classicEnhancers
        if (!ce.anyEnabled) return 0.0
        var g = 0.0
        if (ce.xBassEnabled) g += 6.2 * (ce.xBassLevel / 100.0) * ce.xBassIntensity.gainMultiplier * below(hz, 135.0)
        if (ce.bbeEnabled) {
            g += 4.9 * (ce.bbeLevel / 100.0) * ce.bbeIntensity.gainMultiplier * (bell(hz, 110.0, 0.5) + above(hz, 3000.0))
        }
        if (ce.crystalizerEnabled) {
            g += 5.4 * (ce.crystalizerLevel / 100.0) * ce.crystalizerIntensity.gainMultiplier * (below(hz, 95.0) + above(hz, 4300.0))
        }
        if (ce.am3dEnabled) {
            g += 4.3 * (ce.am3dLevel / 100.0) * ce.am3dIntensity.gainMultiplier * (below(hz, 120.0) + bell(hz, 4100.0, 0.9))
        }
        if (ce.bongioviDpsEnabled) {
            val m = 1.35 * (ce.bongioviLevel / 100.0) * ce.bongioviIntensity.gainMultiplier
            g += m * (3.6 * below(hz, 110.0) + 2.8 * bell(hz, 2450.0, 0.75) + 3.8 * above(hz, 6800.0))
        }
        return g
    }

    companion object {
        /** Exact filters are evaluated the way they sound at the most common playback rate. */
        private const val EVALUATION_RATE = 48_000.0

        /** 1/12-octave steps from 20 Hz to 20 kHz. */
        val GRID: DoubleArray = DoubleArray(121) { 20.0 * 1000.0.pow(it / 120.0) }

        /** 0 below [hz0], 1 above it, with a smooth transition about [width] octaves wide. */
        private fun above(hz: Double, hz0: Double, width: Double = 0.5): Double =
            0.5 * (1.0 + tanh(DspMath.octaves(hz, hz0) / width))

        private fun below(hz: Double, hz0: Double, width: Double = 0.5): Double = 1.0 - above(hz, hz0, width)

        private fun bell(hz: Double, hz0: Double, sigmaOctaves: Double): Double {
            val x = DspMath.octaves(hz, hz0) / sigmaOctaves
            return exp(-0.5 * x * x)
        }

        /** Close fit of the BS.1770 K-weighting curve. */
        fun kWeightDb(hz: Double): Double {
            val shelf = 4.0 / (1.0 + (1500.0 / hz).pow(2.6))
            val lowCut = -10.0 * log10(1.0 + (38.0 / hz).pow(4.0))
            return shelf + lowCut - 0.7
        }
    }
}

/** Straight lines between points on a logarithmic frequency axis; flat outside the first and last point. */
class LogCurve(hz: DoubleArray, private val db: DoubleArray) {
    private val x = DoubleArray(hz.size) { ln(max(hz[it], 1.0)) }
    val size: Int get() = x.size

    fun at(hz: Double): Double {
        val lx = ln(hz)
        if (lx <= x[0]) return db[0]
        val last = x.size - 1
        if (lx >= x[last]) return db[last]
        var lo = 0
        var hi = last
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (x[mid] <= lx) lo = mid else hi = mid
        }
        val span = x[hi] - x[lo]
        return if (span <= 0.0) db[hi] else db[lo] + (db[hi] - db[lo]) * (lx - x[lo]) / span
    }
}
