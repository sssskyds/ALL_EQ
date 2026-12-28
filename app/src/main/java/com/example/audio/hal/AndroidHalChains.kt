package com.example.audio.hal

import android.media.AudioFormat
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import android.os.Build
import androidx.annotation.RequiresApi
import com.example.audio.dsp.DspSetup
import com.example.audio.dsp.ToneCurve
import com.example.audio.dsp.ToneEngine
import com.example.model.DspConfig
import com.example.model.ReverbSpace
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Other apps use 0. The highest priority on a session controls the effect. */
private const val PRIORITY = 1000

/**
 * Creates the best effect the phone allows: Android's DynamicsProcessing with two equalizer stages, then with one
 * stage, and finally the phone's own simple equalizer. The last one is also what Android 7 and 8 have, and some newer
 * phones refuse DynamicsProcessing.
 */
class AndroidHalChainFactory : HalChainFactory {
    override fun create(request: HalRequest, onControlChange: (granted: Boolean) -> Unit): HalChain? {
        val setup = request.setup
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (setup == null) return MuteChain.open(request.sessionId, onControlChange)
            DynamicsChain.open(request, setup, twoStages = true, onControlChange)?.let { return it }
            DynamicsChain.open(request, setup, twoStages = false, onControlChange)?.let { return it }
        }
        return if (setup == null) null else BasicChain.open(request, onControlChange)
    }
}

private fun AudioEffect.inControl(): Boolean = runCatching { hasControl() }.getOrDefault(false)

/** Surround and reverb, which are separate effects next to the equalizer. */
@Suppress("DEPRECATION")
private class SpaceEffects(private val sessionId: Int) {
    private var virtualizer: Virtualizer? = null
    private var virtualizerUnusable = false
    private var reverb: PresetReverb? = null
    private var reverbUnusable = false
    private var enabled = false

    var method = SpatialMethod.NONE
        private set
    val reverbActive: Boolean get() = reverb != null

    /** Returns how much the equalizer has to widen the sound because the phone's virtualizer cannot do it. */
    fun update(config: DspConfig, headphones: Boolean): Double {
        updateReverb(config)
        val percent = surroundPercent(config)
        // The virtualizer switches itself off for speakers.
        method = when {
            percent == 0 -> SpatialMethod.NONE
            headphones && setVirtualizer(percent) -> SpatialMethod.VIRTUALIZER
            else -> SpatialMethod.WIDENING
        }
        if (method != SpatialMethod.VIRTUALIZER) {
            virtualizer?.let { runCatching { it.release() } }
            virtualizer = null
        }
        return if (method == SpatialMethod.WIDENING) percent / 100.0 * MAX_WIDENING_DB else 0.0
    }

    private fun setVirtualizer(percent: Int): Boolean {
        if (virtualizerUnusable) return false
        val effect = virtualizer ?: runCatching { Virtualizer(PRIORITY, sessionId) }.getOrNull()
        val works = effect != null && runCatching {
            effect.hasControl() && effect.strengthSupported &&
                effect.canVirtualize(AudioFormat.CHANNEL_OUT_STEREO, Virtualizer.VIRTUALIZATION_MODE_BINAURAL).also { can ->
                    if (can) {
                        effect.setStrength((percent * 10).toShort())
                        effect.enabled = enabled
                    }
                }
        }.getOrDefault(false)
        if (works) virtualizer = effect
        else {
            virtualizerUnusable = true
            virtualizer = null
            runCatching { effect?.release() }
        }
        return works
    }

    private fun updateReverb(config: DspConfig) {
        // On session 0 Android only offers a reverb that apps have to connect to themselves, so nobody would hear it.
        val wanted = config.reverbEnabled && config.reverbSpace != ReverbSpace.NONE && config.reverbWetSignal > 0 &&
            sessionId != HalDirector.GLOBAL && !reverbUnusable
        if (!wanted) {
            reverb?.let { runCatching { it.release() } }
            reverb = null
            return
        }
        val effect = reverb ?: runCatching { PresetReverb(PRIORITY, sessionId) }.getOrNull()
        val works = effect != null && runCatching {
            effect.preset = config.reverbSpace.presetCode
            effect.enabled = enabled
            effect.hasControl()
        }.getOrDefault(false)
        if (works) reverb = effect
        else {
            reverbUnusable = true
            reverb = null
            runCatching { effect?.release() }
        }
    }

    fun setEnabled(value: Boolean) {
        enabled = value
        virtualizer?.let { runCatching { it.enabled = value } }
        reverb?.let { runCatching { it.enabled = value } }
    }

    fun release() {
        virtualizer?.let { runCatching { it.release() } }
        reverb?.let { runCatching { it.release() } }
        virtualizer = null
        reverb = null
    }

    private companion object {
        const val MAX_WIDENING_DB = 3.0
    }
}

@RequiresApi(Build.VERSION_CODES.P)
private class DynamicsChain private constructor(
    private val effect: DynamicsProcessing,
    private val layout: HalLayout,
    private val twoStages: Boolean,
    private val space: SpaceEffects,
    private var latencyMs: Int
) : HalChain {
    private val channels = runCatching { effect.channelCount }.getOrDefault(2)

    // What the effect was told last. The first two channels are part of its creation, others would be copies of the right one.
    private var sent: HalPlan? = null
    private var enabled = false

    override val info: HalChainInfo
        get() = HalChainInfo(
            bandCount = if (twoStages) layout.steps.size else layout.first.size,
            latencyMs = latencyMs,
            spatial = space.method,
            reverb = space.reverbActive
        )

    override fun hasControl(): Boolean = effect.inControl()

    override fun apply(setup: DspSetup, headphones: Boolean) {
        val plan = HalPlan.build(setup, layout, space.update(setup.config, headphones))
        runCatching { send(plan) }.onSuccess { sent = plan }.onFailure { sent = null }
    }

    private fun send(plan: HalPlan) {
        val old = sent
        for (channel in 0 until channels) {
            val lower = old == null || plan.inputGainDb < old.inputGainDb
            // Make room before raising a band, and raise the level only after the bands have come down.
            if (lower) effect.setInputGainbyChannel(channel, plan.inputGainDb)
            for (stage in 0..1) {
                val now = stageDb(plan, stage, channel) ?: continue
                val before = if (old == null) null else stageDb(old, stage, channel)
                val cutoffs = stageCutoffs(layout, twoStages, stage)
                for (band in now.indices) {
                    if (before != null && abs(now[band] - before[band]) < 0.01f) continue
                    val value = DynamicsProcessing.EqBand(true, cutoffs[band], now[band])
                    if (stage == 0 && twoStages) effect.setPreEqBandByChannelIndex(channel, band, value)
                    else effect.setPostEqBandByChannelIndex(channel, band, value)
                }
            }
            if (!lower && plan.inputGainDb != old.inputGainDb) effect.setInputGainbyChannel(channel, plan.inputGainDb)
        }
        if (old == null || plan.compressor != old.compressor) sendCompressor(plan, old)
        if (old == null || plan.limiter != old.limiter) effect.setLimiterAllChannelsTo(limiter(plan))
    }

    private fun sendCompressor(plan: HalPlan, old: HalPlan?) {
        if (old == null || plan.compressor.size != old.compressor.size) {
            effect.setMbcAllChannelsTo(compressor(plan))
        } else {
            plan.compressor.forEachIndexed { i, band ->
                if (band != old.compressor[i]) effect.setMbcBandAllChannelsTo(i, compressorBand(band))
            }
        }
    }

    private fun stageDb(plan: HalPlan, stage: Int, channel: Int): FloatArray? {
        val sides = stageDb(plan, twoStages, stage) ?: return null
        return when {
            channels == 1 || channel > 1 -> FloatArray(sides[0].size) { (sides[0][it] + sides[1][it]) / 2 }
            else -> sides[channel]
        }
    }

    override fun setEnabled(enabled: Boolean) {
        space.setEnabled(enabled)
        if (this.enabled == enabled) return
        runCatching { if (effect.setEnabled(enabled) == AudioEffect.SUCCESS) this.enabled = enabled }
    }

    override fun release() {
        space.release()
        runCatching { effect.release() }
    }

    companion object {
        /** Gains of one equalizer stage for both sides, or null if this layout does not use the stage. */
        private fun stageDb(plan: HalPlan, twoStages: Boolean, stage: Int): Array<FloatArray>? = when {
            stage == 0 && twoStages -> plan.firstEqDb
            stage == 0 -> null
            twoStages -> plan.secondEqDb
            else -> Array(2) { side -> FloatArray(plan.firstEqDb[side].size) { plan.firstEqDb[side][it] + plan.outputDb[side] } }
        }

        private fun stageCutoffs(layout: HalLayout, twoStages: Boolean, stage: Int): FloatArray =
            if (stage == 0 || !twoStages) layout.firstCutoffsHz else layout.secondCutoffsHz

        private fun equalizer(gains: FloatArray, cutoffs: FloatArray) = DynamicsProcessing.Eq(true, true, gains.size).apply {
            for (i in gains.indices) setBand(i, DynamicsProcessing.EqBand(true, cutoffs[i], gains[i]))
        }

        private fun compressorBand(b: HalCompressorBand) = DynamicsProcessing.MbcBand(
            true, b.cutoffHz, b.attackMs, b.releaseMs, b.ratio, b.thresholdDb, b.kneeDb, -90f, 1f, 0f, b.postGainDb
        )

        private fun compressor(plan: HalPlan) =
            DynamicsProcessing.Mbc(true, plan.compressor.isNotEmpty(), HalPlan.COMPRESSOR_BANDS).apply {
                val unused = DynamicsProcessing.MbcBand(false, 20_000f, 6f, 110f, 1f, 0f, 0f, -90f, 1f, 0f, 0f)
                for (i in 0 until HalPlan.COMPRESSOR_BANDS) setBand(i, plan.compressor.getOrNull(i)?.let(::compressorBand) ?: unused)
            }

        private fun limiter(plan: HalPlan): DynamicsProcessing.Limiter {
            val l = plan.limiter
            return if (l == null) DynamicsProcessing.Limiter(true, false, 0, 1f, 60f, 20f, 0f, 0f)
            else DynamicsProcessing.Limiter(true, true, 0, l.attackMs, l.releaseMs, l.ratio, l.thresholdDb, 0f)
        }

        fun open(request: HalRequest, setup: DspSetup, twoStages: Boolean, onControlChange: (Boolean) -> Unit): DynamicsChain? {
            val space = SpaceEffects(request.sessionId)
            var effect: DynamicsProcessing? = null
            return runCatching {
                val layout = HalLayout(request.precision, request.sampleRate)
                val plan = HalPlan.build(setup, layout, space.update(setup.config, request.headphones))
                val last = stageDb(plan, twoStages, 1)!!
                val config = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                    twoStages, if (twoStages) layout.first.size else 0,
                    true, HalPlan.COMPRESSOR_BANDS,
                    true, last[0].size,
                    true
                ).setPreferredFrameDuration(layout.frameMs)
                for (side in 0..1) {
                    config.setInputGainByChannelIndex(side, plan.inputGainDb)
                    if (twoStages) config.setPreEqByChannelIndex(side, equalizer(plan.firstEqDb[side], layout.firstCutoffsHz))
                    config.setMbcByChannelIndex(side, compressor(plan))
                    config.setPostEqByChannelIndex(side, equalizer(last[side], stageCutoffs(layout, twoStages, 1)))
                    config.setLimiterByChannelIndex(side, limiter(plan))
                }
                val created = DynamicsProcessing(PRIORITY, request.sessionId, config.build())
                effect = created
                created.setControlStatusListener { _, granted -> onControlChange(granted) }
                // Some phones accept more than they can do and forget the rest.
                val band = last[0].lastIndex
                val kept = created.getPostEqBandByChannelIndex(0, band)
                check(abs(kept.gain - last[0][band]) < 0.1f && kept.cutoffFrequency > 19_000f) { "The effect lost its settings" }

                DynamicsChain(created, layout, twoStages, space, request.precision.latencyMs).apply {
                    if (channels == 2) sent = plan
                }
            }.onFailure {
                space.release()
                runCatching { effect?.release() }
            }.getOrNull()
        }
    }
}

/** Silences one session. Android's capture takes the sound before effects, so it still arrives there. */
@RequiresApi(Build.VERSION_CODES.P)
private class MuteChain private constructor(private val effect: DynamicsProcessing) : HalChain {
    override val info = HalChainInfo(bandCount = 0, latencyMs = 0)
    override fun apply(setup: DspSetup, headphones: Boolean) {}
    override fun setEnabled(enabled: Boolean) {
        runCatching { effect.enabled = enabled }
    }

    override fun hasControl(): Boolean = effect.inControl()
    override fun release() {
        runCatching { effect.release() }
    }

    companion object {
        private const val SILENCE_DB = -120f

        fun open(sessionId: Int, onControlChange: (Boolean) -> Unit): MuteChain? {
            var effect: DynamicsProcessing? = null
            return runCatching {
                // Android's own implementation does not know the other variant.
                val config = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, false, 0, false, 0, false, 0, false)
                    .setPreferredFrameDuration(10f)
                    .setInputGainAllChannelsTo(SILENCE_DB)
                    .build()
                val created = DynamicsProcessing(PRIORITY, sessionId, config)
                effect = created
                created.setControlStatusListener { _, granted -> onControlChange(granted) }
                check(created.getInputGainByChannelIndex(0) < -80f) { "The phone does not mute" }
                MuteChain(created)
            }.onFailure { runCatching { effect?.release() } }.getOrNull()
        }
    }
}

/** The equalizer built into the phone's audio driver, usually five bands. */
private class BasicChain private constructor(
    private val equalizer: Equalizer,
    private val loudness: LoudnessEnhancer?,
    private val space: SpaceEffects
) : HalChain {
    private val bands = equalizer.numberOfBands.toInt()
    private var enabled = false
    private var boost = false

    override val info: HalChainInfo
        get() = HalChainInfo(
            bandCount = bands,
            latencyMs = 0,
            isBasic = true,
            // Widening needs a gain per side, which this equalizer does not have.
            spatial = if (space.method == SpatialMethod.VIRTUALIZER) space.method else SpatialMethod.NONE,
            reverb = space.reverbActive
        )

    override fun hasControl(): Boolean = equalizer.inControl()

    override fun apply(setup: DspSetup, headphones: Boolean) {
        space.update(setup.config, headphones)
        val curve = ToneCurve(setup, ToneEngine.SYSTEM_WIDE)
        val output = (setup.config.outputGainDb + setup.config.masterGateDb).toDouble()
        runCatching {
            val range = equalizer.bandLevelRange
            for (band in 0 until bands) {
                val hz = equalizer.getCenterFreq(band.toShort()) / 1000.0
                // The driver makes room for boosts by itself, so the automatic headroom is not applied here.
                val level = ((curve.db(hz) + min(0.0, output)) * 100).roundToInt()
                equalizer.setBandLevel(band.toShort(), level.coerceIn(range[0].toInt(), range[1].toInt()).toShort())
            }
        }
        boost = output > 0.05
        loudness?.let {
            runCatching {
                it.setTargetGain((max(0.0, output) * 100).roundToInt())
                it.enabled = enabled && boost
            }
        }
    }

    override fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        space.setEnabled(enabled)
        runCatching { equalizer.enabled = enabled }
        loudness?.let { runCatching { it.enabled = enabled && boost } }
    }

    override fun release() {
        space.release()
        runCatching { equalizer.release() }
        loudness?.let { runCatching { it.release() } }
    }

    companion object {
        fun open(request: HalRequest, onControlChange: (Boolean) -> Unit): BasicChain? = runCatching {
            val equalizer = Equalizer(PRIORITY, request.sessionId)
            equalizer.setControlStatusListener { _, granted -> onControlChange(granted) }
            BasicChain(equalizer, runCatching { LoudnessEnhancer(request.sessionId) }.getOrNull(), SpaceEffects(request.sessionId))
        }.getOrNull()
    }
}
