package com.example.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import android.media.audiofx.Visualizer
import android.os.Build
import android.os.Process
import androidx.core.content.ContextCompat
import com.example.model.BassMode
import com.example.model.ClarityMode
import com.example.model.ConvolverPreset
import com.example.model.DdcProfile
import com.example.model.DspConfig
import com.example.model.EngineDiagnostics
import com.example.model.EqBands
import com.example.model.EqMode
import com.example.model.OutputRoute
import com.example.model.ReverbSpace
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Real-Time, Glitch-Free Non-Root ViPER4Android Audio DSP Engine backed by Android's AudioEffect HAL.
 *
 * Key Runtime Fixes:
 * 1. High AudioEffect priority (`1000`) + automatic `hasControl()` recovery prevents OEM system
 *    effects (e.g. iQOO DeepX / Monster Sound at priority 0) from stealing control.
 * 2. Instant live parameter updates via `setPostEqBandAllChannelsTo`, `setMbcBandAllChannelsTo`,
 *    and per-channel `setInputGainbyChannel(0/1)` — changes take effect IMMEDIATELY at runtime
 *    without ever needing to toggle DSP OFF/ON.
 * 3. True geometric upper cutoff frequencies for `DynamicsProcessing.EqBand` so every EQ band
 *    maps to its exact musical frequency center.
 * 4. Stages (`PostEq`, `Mbc`, `Limiter`) remain enabled with unity transparent values when inactive,
 *    eliminating Qualcomm/Vivo stage-toggle stalls.
 * 5. Immediate (0 ms) dispatch on first change + 16 ms coalescing for rapid slider drags.
 */
class ViperAudioEngine(private val appContext: Context) {

    companion object {
        private const val AUDIO_EFFECT_PRIORITY = 1000
        private val FIXED_HW_FREQS_31 = EqMode.ISO_31.frequenciesHz

        // Android DynamicsProcessing.EqBand expects the UPPER cutoff frequency of each band.
        // Computing geometric midpoints centers each band precisely on its ISO frequency.
        private val FIXED_HW_CUTOFFS_31: FloatArray = FloatArray(FIXED_HW_FREQS_31.size) { i ->
            if (i < FIXED_HW_FREQS_31.lastIndex) {
                sqrt(FIXED_HW_FREQS_31[i].toDouble() * FIXED_HW_FREQS_31[i + 1].toDouble()).toFloat()
            } else {
                20000f
            }
        }

        private const val SLIDER_COALESCE_MS = 16L
    }

    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val audioFxExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            runnable.run()
        }, "ViperAudioFxThread").apply { isDaemon = true }
    }

    private var dynamicsProcessing: DynamicsProcessing? = null
    private var dpStagesInitialized = false
    private val lastSentEq31 = FloatArray(FIXED_HW_FREQS_31.size) { Float.NaN }
    private var lastSentMasterEnabled: Boolean? = null

    private var legacyEqualizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var presetReverb: PresetReverb? = null
    private var systemVisualizer: Visualizer? = null

    private var currentSessionId: Int = -1
    private val latestConfigRef = AtomicReference(DspConfig())
    private val latestDdcCurveRef = AtomicReference<List<Float>?>(null)
    private val latestConvolverCurveRef = AtomicReference<List<Float>?>(null)
    private val pendingParamApply = AtomicBoolean(false)
    private val lastApplyTimeMs = AtomicLong(0L)
    private var lastAppliedGlobalMix: Boolean = true

    @Volatile private var externalSessionId: Int? = null
    @Volatile private var externalPackageName: String? = null
    @Volatile private var localPcmBusActive: Boolean = false
    private var isReceiversRegistered = false
    @Volatile private var wantSystemVisualizer = false
    private var prevSysBass = 0f

    var onExternalAppOpened: ((packageName: String) -> Unit)? = null
    var onSystemAudioFrame: ((AudioFrameAnalysis) -> Unit)? = null

    private val _diagnostics = MutableStateFlow(EngineDiagnostics())
    val diagnostics: StateFlow<EngineDiagnostics> = _diagnostics.asStateFlow()

    private val _detectedRoute = MutableStateFlow(OutputRoute.SPEAKER)
    val detectedRoute: StateFlow<OutputRoute> = _detectedRoute.asStateFlow()

    private val sessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val sessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR)
            val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)
            if (sessionId <= 0 || pkg == appContext.packageName) return

            when (action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                    externalSessionId = sessionId
                    externalPackageName = pkg
                    if (pkg != null) {
                        onExternalAppOpened?.invoke(pkg)
                    }
                    if (!localPcmBusActive) {
                        scheduleAttachToBestSession(forceReclaim = true)
                    }
                }
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                    if (externalSessionId == sessionId) {
                        externalSessionId = null
                        externalPackageName = null
                        if (!localPcmBusActive) {
                            scheduleAttachToBestSession(forceReclaim = false)
                        }
                    }
                }
            }
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshOutputRoute()
            scheduleParameterApply()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshOutputRoute()
            scheduleParameterApply()
        }
    }

    fun initialize(
        initialConfig: DspConfig,
        ddcProfile: DdcProfile?,
        convolverPreset: ConvolverPreset?
    ) {
        latestConfigRef.set(initialConfig)
        lastAppliedGlobalMix = initialConfig.globalMixMode
        latestDdcCurveRef.set(ddcProfile?.correction10BandDb)
        latestConvolverCurveRef.set(convolverPreset?.eqSignature10Band)
        registerListeners()
        refreshOutputRoute()
        scheduleAttachToBestSession(forceReclaim = false)
    }

    fun updateForegroundServiceStatus(running: Boolean) {
        _diagnostics.value = _diagnostics.value.copy(foregroundServiceRunning = running)
    }

    /**
     * When the built-in 32-bit Float HybridAudioPlayer is playing, its own PcmDspProcessor
     * handles 100% of EQ, Bass, Clarity, Convolver, Reverb, Spatial, and Dynamics in-line.
     * We avoid attaching duplicate HAL effects onto the local track session (preventing both
     * double-processing and 96/192 kHz Direct-output HAL bypasses).
     */
    fun setLocalPcmBusActive(active: Boolean, sessionId: Int = 0, bitrateLabel: String = "") {
        localPcmBusActive = active
        if (active) {
            _diagnostics.value = _diagnostics.value.copy(
                isAttached = true,
                attachedSessionId = sessionId,
                sessionLabel = "32-bit Hi-Res PCM Bus #$sessionId",
                activeEngineType = "Native 32-bit Float DSP ($bitrateLabel)",
                statusMessage = "Direct 32-bit Float DSP active — zero latency, zero double-processing"
            )
        } else {
            scheduleAttachToBestSession(forceReclaim = true)
        }
    }

    fun setSystemVisualizerEnabled(enabled: Boolean): Boolean {
        wantSystemVisualizer = enabled
        val sid = currentSessionId
        if (!enabled) {
            audioFxExecutor.execute { releaseSystemVisualizer() }
            return false
        }
        return if (sid >= 0) {
            attachSystemVisualizer(sid)
        } else {
            attachSystemVisualizer(0)
        }
    }

    /**
     * Applies any DSP config update immediately at runtime on the audio-priority thread.
     */
    fun applyConfig(
        config: DspConfig,
        ddcProfile: DdcProfile? = null,
        convolverPreset: ConvolverPreset? = null
    ) {
        val globalModeChanged = lastAppliedGlobalMix != config.globalMixMode
        lastAppliedGlobalMix = config.globalMixMode
        latestConfigRef.set(config)
        if (ddcProfile != null) latestDdcCurveRef.set(ddcProfile.correction10BandDb)
        if (convolverPreset != null) latestConvolverCurveRef.set(convolverPreset.eqSignature10Band)

        if (globalModeChanged && !localPcmBusActive && externalSessionId == null) {
            scheduleAttachToBestSession(forceReclaim = true)
            return
        }
        scheduleParameterApply()
    }

    private fun scheduleAttachToBestSession(forceReclaim: Boolean) {
        if (audioFxExecutor.isShutdown) return
        audioFxExecutor.execute { attachToBestSessionOnFxThread(forceReclaim) }
    }

    private fun scheduleParameterApply() {
        if (audioFxExecutor.isShutdown) return
        val now = System.currentTimeMillis()
        val elapsed = now - lastApplyTimeMs.get()
        if (elapsed >= SLIDER_COALESCE_MS) {
            if (pendingParamApply.compareAndSet(false, true)) {
                audioFxExecutor.execute {
                    pendingParamApply.set(false)
                    lastApplyTimeMs.set(System.currentTimeMillis())
                    applyAllParametersOnFxThread()
                }
            }
        } else if (pendingParamApply.compareAndSet(false, true)) {
            val waitMs = (SLIDER_COALESCE_MS - elapsed).coerceIn(4L, SLIDER_COALESCE_MS)
            audioFxExecutor.schedule(
                {
                    pendingParamApply.set(false)
                    lastApplyTimeMs.set(System.currentTimeMillis())
                    applyAllParametersOnFxThread()
                },
                waitMs,
                TimeUnit.MILLISECONDS
            )
        }
    }

    fun refreshOutputRoute() {
        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        }.getOrNull().orEmpty()

        val (route, deviceName) = resolveActiveRoute(outputs)
        _detectedRoute.value = route
        _diagnostics.value = _diagnostics.value.copy(
            activeRoute = route,
            detectedDeviceName = deviceName
        )
    }

    private fun resolveActiveRoute(devices: List<AudioDeviceInfo>): Pair<OutputRoute, String> {
        devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }?.let { return OutputRoute.USB_DAC to (it.productName?.toString().orEmpty().ifBlank { "USB Audio DAC" }) }

        devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }?.let { return OutputRoute.BLUETOOTH to (it.productName?.toString().orEmpty().ifBlank { "Bluetooth Audio" }) }

        devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        }?.let { return OutputRoute.HEADSET to (it.productName?.toString().orEmpty().ifBlank { "Wired Headphones" }) }

        val speakerName = if (Build.MODEL.contains("iqoo", ignoreCase = true) || Build.BRAND.contains("iqoo", ignoreCase = true)) {
            "iQOO Dual Stereo Speakers"
        } else {
            "Internal Stereo Speaker"
        }
        return OutputRoute.SPEAKER to speakerName
    }

    private fun registerListeners() {
        if (isReceiversRegistered) return
        val filter = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                sessionReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            audioManager.registerAudioDeviceCallback(audioDeviceCallback, null)
            isReceiversRegistered = true
        }
    }

    private fun attachToBestSessionOnFxThread(forceReclaim: Boolean) {
        val cfg = latestConfigRef.get()
        val extSid = externalSessionId
        val targetSession: Int
        val label: String

        when {
            extSid != null && extSid > 0 -> {
                targetSession = extSid
                val cleanPkg = externalPackageName?.substringAfterLast('.') ?: "Media Player"
                label = "App Session ($cleanPkg #$targetSession)"
            }
            cfg.globalMixMode -> {
                targetSession = 0
                label = "Global Output Mix (#0)"
            }
            else -> {
                releaseEffectsOnFxThread()
                _diagnostics.value = _diagnostics.value.copy(
                    isAttached = false,
                    attachedSessionId = -1,
                    sessionLabel = "Waiting for Media Player",
                    activeEngineType = "Standby (Session Hook)",
                    statusMessage = "Play music in any app or load a local track"
                )
                return
            }
        }

        val hasLiveControl = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            dynamicsProcessing?.let { runCatching { it.hasControl() }.getOrDefault(false) } ?: false
        } else {
            legacyEqualizer?.let { runCatching { it.hasControl() }.getOrDefault(false) } ?: false
        }

        if (!forceReclaim && targetSession == currentSessionId && hasLiveControl) {
            _diagnostics.value = _diagnostics.value.copy(
                sessionLabel = label,
                activeExternalApp = externalPackageName
            )
            applyAllParametersOnFxThread()
            return
        }

        attachToSessionOnFxThread(targetSession, label)
    }

    private fun attachToSessionOnFxThread(sessionId: Int, label: String) {
        releaseEffectsOnFxThread()
        currentSessionId = sessionId

        var dpReady = false
        var mbcReady = false
        var eqReady = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val builder = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2,
                    false, 0,
                    true, 5,                       // Hardware 5-band Multiband Compressor
                    true, FIXED_HW_FREQS_31.size,  // Fixed 31-band ISO Post-EQ
                    true                           // Hardware Master Limiter
                )
                // High priority ensures OEM system effects at priority 0 cannot steal control
                val dp = DynamicsProcessing(AUDIO_EFFECT_PRIORITY, sessionId, builder.build())
                dynamicsProcessing = dp
                dpStagesInitialized = false
                lastSentEq31.fill(Float.NaN)
                lastSentMasterEnabled = null
                dpReady = true
                mbcReady = true
            }
        }

        if (!dpReady) {
            runCatching {
                legacyEqualizer = Equalizer(AUDIO_EFFECT_PRIORITY, sessionId)
                eqReady = true
            }
        }

        val bbReady = runCatching {
            bassBoost = BassBoost(AUDIO_EFFECT_PRIORITY, sessionId)
            true
        }.getOrDefault(false)

        val virtReady = runCatching {
            @Suppress("DEPRECATION")
            virtualizer = Virtualizer(AUDIO_EFFECT_PRIORITY, sessionId)
            true
        }.getOrDefault(false)

        val loudReady = runCatching {
            loudnessEnhancer = LoudnessEnhancer(sessionId)
            true
        }.getOrDefault(false)

        // PresetReverb is only safely usable on non-zero sessions or HALs supporting output-mix reverb
        val revReady = runCatching {
            presetReverb = PresetReverb(AUDIO_EFFECT_PRIORITY, sessionId)
            true
        }.getOrDefault(false)

        if (wantSystemVisualizer) {
            attachSystemVisualizer(sessionId)
        }

        val engineLabel = when {
            dpReady -> "Live 31B DP + 5B MBC (Priority $AUDIO_EFFECT_PRIORITY)"
            eqReady -> "Hardware Equalizer (${legacyEqualizer?.numberOfBands ?: 5}-Band)"
            else -> "32-bit Hi-Res Float PCM"
        }

        val attached = dpReady || eqReady || bbReady || virtReady || loudReady
        if (!localPcmBusActive) {
            _diagnostics.value = _diagnostics.value.copy(
                isAttached = attached,
                attachedSessionId = sessionId,
                sessionLabel = label,
                activeEngineType = engineLabel,
                dynamicsProcessingAvailable = dpReady,
                mbcAvailable = mbcReady,
                bassBoostAvailable = bbReady,
                virtualizerAvailable = virtReady,
                loudnessAvailable = loudReady,
                reverbAvailable = revReady,
                activeExternalApp = externalPackageName,
                statusMessage = if (attached) {
                    "Live non-root DSP active on $label"
                } else {
                    "HAL restricted session #$sessionId; play local track or Synth for 32-bit Float DSP"
                }
            )
        }

        applyAllParametersOnFxThread()
    }

    private fun attachSystemVisualizer(sessionId: Int): Boolean {
        releaseSystemVisualizer()
        if (sessionId < 0) return false
        return runCatching {
            val vis = Visualizer(sessionId)
            val range = Visualizer.getCaptureSizeRange()
            vis.captureSize = 512.coerceIn(range[0], range[1])
            val safeCaptureRate = minOf(Visualizer.getMaxCaptureRate() / 4, 20000).coerceAtLeast(5000)
            vis.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) = Unit
                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                        if (fft != null && fft.size >= 64) {
                            processSystemFft(fft)
                        }
                    }
                },
                safeCaptureRate,
                false,
                true
            )
            vis.enabled = true
            systemVisualizer = vis
            true
        }.getOrDefault(false)
    }

    private fun processSystemFft(fft: ByteArray) {
        val bins = fft.size / 2
        val spectrum = FloatArray(32)
        var bassSum = 0f
        var midSum = 0f
        var trebleSum = 0f

        for (i in 0 until 32) {
            val startBin = ((i.toFloat() / 32f) * (i.toFloat() / 32f) * (bins - 2)).toInt().coerceIn(1, bins - 2)
            val endBin = (((i + 1).toFloat() / 32f) * ((i + 1).toFloat() / 32f) * (bins - 1)).toInt().coerceIn(startBin + 1, bins - 1)
            var magSum = 0f
            var count = 0
            for (b in startBin until endBin) {
                val re = fft[b * 2].toFloat()
                val im = fft[b * 2 + 1].toFloat()
                magSum += hypot(re, im)
                count++
            }
            val avg = if (count > 0) magSum / count else 0f
            val norm = (ln(1.0 + avg.toDouble()).toFloat() / 4.2f).coerceIn(0f, 1f)
            spectrum[i] = norm
            when {
                i < 8 -> bassSum += norm
                i < 20 -> midSum += norm
                else -> trebleSum += norm
            }
        }

        val bass = (bassSum / 8f).coerceIn(0f, 1f)
        val mid = (midSum / 12f).coerceIn(0f, 1f)
        val treble = (trebleSum / 12f).coerceIn(0f, 1f)
        val beat = maxOf(((bass - prevSysBass) * 3.0f).coerceIn(0f, 1f), bass * 0.85f)
        prevSysBass = prevSysBass * 0.7f + bass * 0.3f

        onSystemAudioFrame?.invoke(
            AudioFrameAnalysis(
                spectrum32 = spectrum.toList(),
                bassEnergy = bass,
                midEnergy = mid,
                trebleEnergy = treble,
                beatIntensity = beat
            )
        )
    }

    private fun releaseSystemVisualizer() {
        runCatching {
            systemVisualizer?.enabled = false
            systemVisualizer?.release()
        }
        systemVisualizer = null
    }

    private fun applyAllParametersOnFxThread() {
        val cfg = latestConfigRef.get()
        val active = cfg.masterEnabled
        val effectiveGains31 = computeCompositeEqCurve(cfg, FIXED_HW_FREQS_31)

        // Compute gentle average positive boost for non-destructive auto headroom
        var posSum = 0f
        for (g in effectiveGains31) {
            if (g > 0f) posSum += g
        }
        val avgPosBoostDb = posSum / effectiveGains31.size

        // 1. DynamicsProcessing (Live Per-Band 31B Post-EQ + Live 5B MBC + Per-Channel Gain/Pan + Limiter)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            var dp = dynamicsProcessing
            if (dp != null && active) {
                val hasCtrl = runCatching { dp.hasControl() }.getOrDefault(false)
                if (!hasCtrl) {
                    // System effect stole control — immediately reclaim transparently!
                    attachToSessionOnFxThread(currentSessionId.coerceAtLeast(0), _diagnostics.value.sessionLabel)
                    return
                }
            }

            dp = dynamicsProcessing
            dp?.let { effect ->
                val result = runCatching {
                    if (!active) {
                        if (lastSentMasterEnabled != false || effect.enabled) {
                            effect.enabled = false
                            lastSentMasterEnabled = false
                        }
                    } else {
                        // First-time stage initialization (all 3 stages permanently enabled so runtime
                        // band updates commit immediately on Qualcomm/Vivo HALs without toggling DSP!)
                        if (!dpStagesInitialized) {
                            val initEq = DynamicsProcessing.Eq(true, true, FIXED_HW_FREQS_31.size)
                            for (i in FIXED_HW_FREQS_31.indices) {
                                val g = effectiveGains31[i].coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)
                                initEq.setBand(i, DynamicsProcessing.EqBand(true, FIXED_HW_CUTOFFS_31[i], g))
                                lastSentEq31[i] = g
                            }
                            effect.setPostEqAllChannelsTo(initEq)

                            val initMbc = DynamicsProcessing.Mbc(true, true, 5)
                            for (i in 0 until 5) {
                                initMbc.setBand(i, buildMbcBand(cfg, i))
                            }
                            effect.setMbcAllChannelsTo(initMbc)
                            effect.setLimiterAllChannelsTo(buildLimiter(cfg))
                            applyChannelGainsAndPan(effect, cfg, avgPosBoostDb)
                            effect.enabled = true
                            dpStagesInitialized = true
                            lastSentMasterEnabled = true
                        } else {
                            // Ensure enabled before pushing live band updates
                            if (!effect.enabled || lastSentMasterEnabled != true) {
                                effect.enabled = true
                                lastSentMasterEnabled = true
                            }

                            // Push LIVE per-band Post-EQ updates directly to HAL (commits immediately!)
                            for (i in FIXED_HW_FREQS_31.indices) {
                                val g = effectiveGains31[i].coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)
                                val prev = lastSentEq31[i]
                                if (prev.isNaN() || abs(g - prev) >= 0.05f) {
                                    effect.setPostEqBandAllChannelsTo(
                                        i,
                                        DynamicsProcessing.EqBand(true, FIXED_HW_CUTOFFS_31[i], g)
                                    )
                                    lastSentEq31[i] = g
                                }
                            }

                            // Push LIVE per-band 5-Band MBC updates (unity transparent when inactive)
                            for (i in 0 until 5) {
                                effect.setMbcBandAllChannelsTo(i, buildMbcBand(cfg, i))
                            }

                            // Push LIVE per-channel Output Gain + AGC + L/R Pan
                            applyChannelGainsAndPan(effect, cfg, avgPosBoostDb)

                            // Push LIVE Master Gate Limiter
                            effect.setLimiterAllChannelsTo(buildLimiter(cfg))
                        }
                    }
                }
                if (result.isFailure && active) {
                    // Recover cleanly if mediaserver invalidated the native AudioEffect handle
                    dpStagesInitialized = false
                    lastSentEq31.fill(Float.NaN)
                }
            }
        }

        // 2. Fallback Legacy Hardware Equalizer (API 24-27 or HALs without DynamicsProcessing)
        legacyEqualizer?.let { eq ->
            runCatching {
                eq.enabled = active
                if (active) {
                    val numBands = eq.numberOfBands.toInt()
                    val minMb = eq.bandLevelRange[0].toFloat()
                    val maxMb = eq.bandLevelRange[1].toFloat()
                    for (band in 0 until numBands) {
                        val centerHz = eq.getCenterFreq(band.toShort()) / 1000.0
                        val db = EqBands.interpolateAtFrequency(centerHz, FIXED_HW_FREQS_31, effectiveGains31)
                        val mb = (db * 100f).coerceIn(minMb, maxMb).roundToInt().toShort()
                        eq.setBandLevel(band.toShort(), mb)
                    }
                }
            }
        }

        // 3. Hardware BassBoost (complementary tactile low-end weight — scaled cleanly to avoid clipping)
        bassBoost?.let { bb ->
            runCatching {
                val xBass = if (cfg.classicEnhancers.xBassEnabled) cfg.classicEnhancers.xBassLevel else 0
                val dynBass = if (cfg.dynamicSystemEnabled) cfg.dynamicBassPct / 2 else 0
                val vBass = if (cfg.bassEnabled) cfg.bassStrength else 0
                val combinedBass = (vBass + xBass * 0.45f + dynBass * 0.40f).coerceIn(0f, 100f)
                val enableBass = active && combinedBass > 1f
                bb.enabled = enableBass
                if (enableBass && bb.strengthSupported) {
                    val scale = when (cfg.bassMode) {
                        BassMode.NATURAL -> 0.45f
                        BassMode.PURE_BASS_PLUS -> 0.58f
                        BassMode.SUBWOOFER -> 0.72f
                    }
                    bb.setStrength((combinedBass * 10f * scale).roundToInt().coerceIn(0, 800).toShort())
                }
            }
        }

        // 4. Hardware Virtualizer (Field Surround + X-Wide + BBE ViVA + VHE + 3-Band Imager + Haas cue)
        virtualizer?.let { virt ->
            runCatching {
                val baseWidth = if (cfg.virtualizerEnabled) cfg.stereoWidth else 0
                val xWide = if (cfg.classicEnhancers.xWideEnabled) cfg.classicEnhancers.xWideLevel else 0
                val viva = if (cfg.classicEnhancers.bbeVivaEnabled) cfg.classicEnhancers.bbeVivaLevel else 0
                val vhe = if (cfg.vheEnabled) cfg.vheQuality.level * 18 else 0
                val imager = if (cfg.stereoImagerEnabled) (cfg.imagerMidWidth + cfg.imagerHighWidth) / 2 else 0
                val haas = if (cfg.differentialSurroundEnabled) (cfg.differentialDelayMs * 4).coerceAtMost(85) else 0
                val combinedWidth = maxOf(baseWidth, xWide, viva, vhe, imager, haas).coerceIn(0, 100)
                val enableVirt = active && combinedWidth > 1
                virt.enabled = enableVirt
                if (enableVirt && virt.strengthSupported) {
                    @Suppress("DEPRECATION")
                    virt.setStrength((combinedWidth * 10).coerceIn(0, 1000).toShort())
                }
            }
        }

        // 5. Fallback LoudnessEnhancer (only used if DynamicsProcessing is unavailable)
        loudnessEnhancer?.let { le ->
            runCatching {
                val useLoud = active && cfg.loudnessEnabled && cfg.outputGainDb > 0.1f && dynamicsProcessing == null
                le.enabled = useLoud
                if (useLoud) {
                    le.setTargetGain((cfg.outputGainDb * 100f).roundToInt().coerceIn(0, 1000))
                }
            }
        }

        // 6. Hardware PresetReverb (respects ReverbSpace & Wet Signal level)
        presetReverb?.let { rev ->
            runCatching {
                val enableRev = active && cfg.reverbEnabled && cfg.reverbSpace != ReverbSpace.NONE && cfg.reverbWetSignal > 0
                rev.enabled = enableRev
                if (enableRev) {
                    rev.preset = cfg.reverbSpace.presetCode
                }
            }
        }
    }

    private fun buildMbcBand(cfg: DspConfig, index: Int): DynamicsProcessing.MbcBand {
        val band = cfg.mbcBands.getOrElse(index) {
            com.example.model.defaultMbcBands()[index.coerceIn(0, 4)]
        }
        val mbcActive = cfg.mbcEnabled || cfg.eqMode.isDynamic || cfg.agcEnabled || cfg.fetCompressor.enabled
        if (!mbcActive) {
            // Transparent unity pass-through (keeps MBC stage live without causing HAL toggle stalls)
            return DynamicsProcessing.MbcBand(
                true,
                band.cutoffHz,
                10f,
                100f,
                1.0f,
                0.0f,
                0.0f,
                -90.0f,
                1.0f,
                0.0f,
                0.0f
            )
        }

        val dynBand = if (cfg.eqMode.isDynamic) cfg.dynamicEqBands.getOrNull(index * 2) else null
        val baseThresh = if (cfg.mbcEnabled) band.thresholdDb else 0f
        val dynThresh = dynBand?.thresholdDb ?: 0f
        val agcThresh = if (cfg.agcEnabled) (cfg.agcMaxOutputDb - 14f - cfg.agcStrength.factor * 6f) else 0f
        val fetThresh = if (cfg.fetCompressor.enabled) cfg.fetCompressor.thresholdDb else 0f

        val thresh = minOf(baseThresh, dynThresh, agcThresh, fetThresh).coerceIn(-40f, -1f)
        val ratio = maxOf(
            if (cfg.mbcEnabled) band.ratio else 1.0f,
            if (cfg.eqMode.isDynamic) 2.4f else 1.0f,
            if (cfg.agcEnabled) 1.8f + cfg.agcStrength.factor * 3.5f else 1.0f,
            if (cfg.fetCompressor.enabled) cfg.fetCompressor.ratio else 1.0f
        ).coerceIn(1.0f, 12.0f)

        val attackMs = when {
            cfg.fetCompressor.enabled -> cfg.fetCompressor.attackMs
            dynBand != null -> dynBand.attackMs
            else -> 8f
        }.coerceIn(0.5f, 100f)

        val releaseMs = when {
            cfg.fetCompressor.enabled -> cfg.fetCompressor.releaseMs
            dynBand != null -> dynBand.releaseMs
            else -> 100f
        }.coerceIn(10f, 400f)

        val agcGainDb = if (cfg.agcEnabled) {
            val maxDb = (20.0 * log10(cfg.agcMaxGainX.coerceIn(1, 16).toDouble())).toFloat()
            (maxDb * 0.35f * cfg.agcStrength.factor).coerceIn(0f, 6.5f)
        } else 0f

        val postGain = (
            (if (cfg.mbcEnabled) band.postGainDb else 0f) +
                (if (cfg.fetCompressor.enabled) cfg.fetCompressor.makeupGainDb * 0.65f else 0f) +
                agcGainDb
            ).coerceIn(-6f, 10f)

        return DynamicsProcessing.MbcBand(
            true,
            band.cutoffHz,
            attackMs,
            releaseMs,
            ratio,
            thresh,
            if (cfg.fetCompressor.enabled) cfg.fetCompressor.kneeDb else 6f,
            -90f,
            1.0f,
            if (cfg.mbcEnabled) band.preGainDb else 0f,
            postGain
        )
    }

    private fun buildLimiter(cfg: DspConfig): DynamicsProcessing.Limiter {
        val limActive = cfg.limiterEnabled || cfg.agcEnabled || cfg.autoHeadroomProtection
        if (!limActive) {
            return DynamicsProcessing.Limiter(true, true, 0, 1.5f, 50f, 1.0f, 0.0f, 0.0f)
        }
        val threshold = when {
            cfg.agcEnabled && cfg.limiterEnabled -> minOf(cfg.limiterThresholdDb, cfg.agcMaxOutputDb)
            cfg.agcEnabled -> cfg.agcMaxOutputDb
            cfg.limiterEnabled -> cfg.limiterThresholdDb
            else -> -0.5f
        }.coerceIn(-12f, -0.2f)

        return DynamicsProcessing.Limiter(
            true,
            true,
            0,
            1.2f,
            55f,
            14f,
            threshold,
            0f
        )
    }

    private fun applyChannelGainsAndPan(
        effect: DynamicsProcessing,
        cfg: DspConfig,
        avgPosBoostDb: Float
    ) {
        val lufsOffset = if (cfg.agcEnabled) ((cfg.targetLufs + 14f) * 0.55f) else 0f
        val explicitGain = if (cfg.loudnessEnabled) cfg.outputGainDb else 0f
        // Gentle headroom only when overall spectral boost is very heavy — never cancels out bass/EQ punch!
        val gentleHeadroom = if (cfg.autoHeadroomProtection && avgPosBoostDb > 3.5f) {
            -((avgPosBoostDb - 3.5f) * 0.40f).coerceIn(0f, 2.5f)
        } else 0f

        val baseGainDb = (explicitGain + lufsOffset + gentleHeadroom).coerceIn(-12f, 10f)
        val pan = cfg.channelPan.coerceIn(-1f, 1f)
        // Smooth stereo balance attenuation in dB (0 dB on dominant side, up to -18 dB on opposite side)
        val leftPanDb = if (pan > 0.02f) -(pan * 18f) else 0f
        val rightPanDb = if (pan < -0.02f) -(-pan * 18f) else 0f

        effect.setInputGainbyChannel(0, (baseGainDb + leftPanDb).coerceIn(-24f, 10f))
        effect.setInputGainbyChannel(1, (baseGainDb + rightPanDb).coerceIn(-24f, 10f))
    }

    /**
     * Composes the unified target frequency curve onto the fixed 31-band ISO grid so EVERY tonal
     * module (EQ, DDC, Convolver, ViPER Bass, ViPER Clarity, VSE, Dynamic System, Tube 6N1J,
     * AnalogX, Classic Enhancers, Speaker Opt, Cure Tech+) reflects accurately and audibly at runtime.
     */
    private fun computeCompositeEqCurve(cfg: DspConfig, targetFreqs: List<Int>): List<Float> {
        val userFreqs = cfg.eqMode.frequenciesHz
        val anchor10 = EqBands.frequenciesHz
        val ddc = latestDdcCurveRef.get()
        val conv = latestConvolverCurveRef.get()
        val ce = cfg.classicEnhancers
        val isSpeakerRoute = _detectedRoute.value == OutputRoute.SPEAKER

        return List(targetFreqs.size) { idx ->
            val hz = targetFreqs[idx].toDouble()
            var g = if (userFreqs.size == targetFreqs.size) {
                cfg.bandGains.getOrElse(idx) { 0f }
            } else {
                EqBands.interpolateAtFrequency(hz, userFreqs, cfg.bandGains)
            }

            // ViPER-DDC headphone correction
            if (cfg.ddcEnabled && ddc != null) {
                g += EqBands.interpolateAtFrequency(hz, anchor10, ddc)
            }

            // Convolver impulse tonal signature
            if (cfg.convolverEnabled && conv != null) {
                g += EqBands.interpolateAtFrequency(hz, anchor10, conv)
            }

            // ViPER Bass (distinct Natural / Pure Bass+ / Subwoofer response centered on bassFrequencyHz)
            if (cfg.bassEnabled && cfg.bassStrength > 0) {
                val factor = cfg.bassStrength / 100f
                val targetHz = cfg.bassFrequencyHz.toDouble()
                val distOctaves = abs(ln(hz / targetHz) / ln(2.0))
                if (distOctaves < 1.65) {
                    val weight = (1.0 - distOctaves / 1.65).toFloat()
                    val modeBoost = when (cfg.bassMode) {
                        BassMode.NATURAL -> 4.2f
                        BassMode.PURE_BASS_PLUS -> 6.2f
                        BassMode.SUBWOOFER -> if (hz <= targetHz * 1.25) 8.2f else 3.2f
                    }
                    g += weight * modeBoost * factor
                }
            }

            // ViPER Clarity (distinct Natural vocal / OZone+ sparkle / XHiFi ultra-detail curves)
            if (cfg.clarityEnabled && cfg.clarityBoost > 0) {
                val factor = cfg.clarityBoost / 100f
                g += when (cfg.clarityMode) {
                    ClarityMode.NATURAL -> when {
                        hz in 1800.0..6500.0 -> 4.8f * factor
                        hz > 6500.0 -> 2.8f * factor
                        else -> 0f
                    }
                    ClarityMode.OZONE_PLUS -> when {
                        hz in 220.0..420.0 -> -1.2f * factor // De-mud lower mids for crispness
                        hz >= 3000.0 -> 6.2f * factor
                        else -> 0f
                    }
                    ClarityMode.XHIFI -> when {
                        hz >= 6000.0 -> 7.4f * factor
                        hz >= 2500.0 -> 3.0f * factor
                        else -> 0f
                    }
                }
            }

            // Spectrum Extension (VSE) upper-harmonic air restoration
            if (cfg.vseEnabled && cfg.vseStrength > 0 && hz >= 5000.0) {
                val vseFactor = cfg.vseStrength / 100f
                val slope = ((hz - 5000.0) / 11000.0).coerceIn(0.25, 1.0).toFloat()
                g += 5.2f * vseFactor * slope
            }

            // Dynamic System listening device profile
            if (cfg.dynamicSystemEnabled) {
                val dev = cfg.dynamicSystemDevice
                val dynFactor = 0.45f + (cfg.dynamicBassPct / 100f) * 0.75f
                if (hz <= 140.0) g += dev.lowBoostDb * dynFactor
                if (hz >= 4000.0) g += dev.highLiftDb * 0.85f
            }

            // Tube Simulator (6N1J) psychoacoustic vacuum-tube warmth on external apps
            if (cfg.tube6n1jEnabled) {
                g += when {
                    hz in 100.0..380.0 -> 2.2f
                    hz in 800.0..2000.0 -> 0.8f
                    hz >= 8000.0 -> -1.4f
                    else -> 0f
                }
            }

            // AnalogX Class-A amp tonal warmth on external apps
            if (cfg.analogXEnabled) {
                val drive = cfg.analogXLevel.drive
                g += when {
                    hz in 60.0..240.0 -> 3.2f * drive
                    hz in 1500.0..4500.0 -> 1.4f * drive
                    hz >= 10000.0 -> -0.9f * drive
                    else -> 0f
                }
            }

            // Classic Enhancers (X-Bass, BBE Exciter, Crystalizer, AM3D, Bongiovi DPS)
            if (ce.xBassEnabled && hz <= 130.0) g += 4.6f * (ce.xBassLevel / 100f)
            if (ce.bbeEnabled && (hz in 75.0..160.0 || hz >= 3200.0)) g += 3.6f * (ce.bbeLevel / 100f)
            if (ce.crystalizerEnabled && (hz <= 90.0 || hz >= 4500.0)) g += 4.0f * (ce.crystalizerLevel / 100f)
            if (ce.am3dEnabled && (hz <= 115.0 || hz in 2000.0..8500.0)) g += 3.2f * (ce.am3dLevel / 100f)
            if (ce.bongioviDpsEnabled) {
                val b = ce.bongioviLevel / 100f
                g += when {
                    hz <= 105.0 -> 3.6f * b
                    hz in 1200.0..5000.0 -> 2.8f * b
                    hz >= 8000.0 -> 3.8f * b
                    else -> 0f
                }
            }

            // Speaker Optimization (dedicated clarity & micro-speaker protection)
            if (cfg.speakerOptimizationEnabled && isSpeakerRoute) {
                g += when {
                    hz <= 60.0 -> -2.5f
                    hz in 100.0..220.0 -> 2.6f
                    hz in 2000.0..6000.0 -> 3.0f
                    else -> 0.5f
                }
            }

            // Cure Tech+ Auditory System Protection (softens ear-fatiguing highs)
            if (cfg.cureTechEnabled && hz >= 4000.0) {
                g += cfg.cureTechLevel.hfRollDb
            }

            g.coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)
        }
    }

    private fun releaseEffectsOnFxThread() {
        releaseSystemVisualizer()
        runCatching { dynamicsProcessing?.release() }
        dynamicsProcessing = null
        dpStagesInitialized = false
        lastSentEq31.fill(Float.NaN)
        lastSentMasterEnabled = null
        runCatching { legacyEqualizer?.release() }
        legacyEqualizer = null
        runCatching { bassBoost?.release() }
        bassBoost = null
        runCatching { virtualizer?.release() }
        virtualizer = null
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        runCatching { presetReverb?.release() }
        presetReverb = null
        currentSessionId = -1
    }

    fun releaseEffects() {
        if (!audioFxExecutor.isShutdown) {
            audioFxExecutor.execute { releaseEffectsOnFxThread() }
        }
    }

    fun destroy() {
        releaseEffects()
        if (isReceiversRegistered) {
            runCatching { appContext.unregisterReceiver(sessionReceiver) }
            runCatching { audioManager.unregisterAudioDeviceCallback(audioDeviceCallback) }
            isReceiversRegistered = false
        }
        runCatching { audioFxExecutor.shutdown() }
    }
}
