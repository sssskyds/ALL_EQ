package com.example.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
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
import android.os.Build
import android.os.Process
import androidx.core.content.ContextCompat
import com.example.model.BassMode
import com.example.model.ClarityMode
import com.example.model.ConvolverPreset
import com.example.model.DdcProfile
import com.example.model.DspConfig
import com.example.model.EffectIntensity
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
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Real-Time, Glitch-Free Non-Root ViPER4Android Audio DSP Engine backed by Android's AudioEffect HAL.
 *
 * Runtime Stability & Accuracy Architecture:
 * 1. Recursion-guarded control reclamation (`RECLAIM_COOLDOWN_MS`) prevents StackOverflowError when
 *    OEM audio services refuse control handoff on Session #0.
 * 2. True single-path processing: `setLocalPcmBusActive(true)` explicitly disables HAL effects on
 *    `audioFxExecutor` so HybridAudioPlayer's 32-bit float DSP never double-processes through Session #0.
 * 3. Multi-session `LinkedHashMap` tracking with `audioFxExecutor`-confined access and guarded `dp` IPC.
 * 4. Eliminates compounded bass clipping by keeping `BassBoost` for API < 28 / no-DP fallback only.
 */
class ViperAudioEngine(private val appContext: Context) {

    companion object {
        private const val AUDIO_EFFECT_PRIORITY = 1000
        private const val RECLAIM_COOLDOWN_MS = 2500L
        private const val SLIDER_COALESCE_MS = 16L

        private val FIXED_HW_FREQS_31 = EqMode.ISO_31.frequenciesHz
        private val FIXED_HW_CUTOFFS_31: FloatArray = FloatArray(FIXED_HW_FREQS_31.size) { i ->
            if (i < FIXED_HW_FREQS_31.lastIndex) {
                sqrt(FIXED_HW_FREQS_31[i].toDouble() * FIXED_HW_FREQS_31[i + 1].toDouble()).toFloat()
            } else {
                20000f
            }
        }
        private val MEDIA_AUDIO_ATTRS: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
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
    private val lastSentEq31L = FloatArray(FIXED_HW_FREQS_31.size) { Float.NaN }
    private val lastSentEq31R = FloatArray(FIXED_HW_FREQS_31.size) { Float.NaN }
    private var lastSentMasterEnabled: Boolean? = null

    private var legacyEqualizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var presetReverb: PresetReverb? = null

    private var currentSessionId: Int = -1
    private val latestConfigRef = AtomicReference(DspConfig())
    private val latestDdcCurveRef = AtomicReference<List<Float>?>(null)
    private val latestConvolverCurveRef = AtomicReference<List<Float>?>(null)
    private val pendingParamApply = AtomicBoolean(false)
    private val lastApplyTimeMs = AtomicLong(0L)
    private val lastControlReclaimMs = AtomicLong(0L)
    @Volatile private var lastAppliedGlobalMix: Boolean = true

    // Guarded exclusively on audioFxExecutor
    private val activeExternalSessions = LinkedHashMap<Int, String>()
    @Volatile private var localPcmBusActive: Boolean = false
    private var isReceiversRegistered = false

    var onExternalAppOpened: ((packageName: String) -> Unit)? = null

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
                    val pkgName = pkg ?: "Media Player"
                    if (!audioFxExecutor.isShutdown) {
                        audioFxExecutor.execute {
                            activeExternalSessions.remove(sessionId)
                            activeExternalSessions[sessionId] = pkgName
                            if (!localPcmBusActive) {
                                attachToBestSessionOnFxThread(forceReclaim = true)
                            }
                        }
                    }
                    if (pkg != null) {
                        onExternalAppOpened?.invoke(pkg)
                    }
                }
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                    if (!audioFxExecutor.isShutdown) {
                        audioFxExecutor.execute {
                            val removed = activeExternalSessions.remove(sessionId)
                            if (removed != null && currentSessionId == sessionId && !localPcmBusActive) {
                                attachToBestSessionOnFxThread(forceReclaim = false)
                            }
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
     * When the built-in 32-bit Float HybridAudioPlayer is playing, disable any Session #0
     * HAL effects on `audioFxExecutor` so DSP runs strictly once inside PcmDspProcessor.
     */
    fun setLocalPcmBusActive(active: Boolean, sessionId: Int = 0, bitrateLabel: String = "") {
        localPcmBusActive = active
        if (active) {
            if (!audioFxExecutor.isShutdown) {
                audioFxExecutor.execute {
                    bypassAllHalEffectsOnFxThread()
                }
            }
            _diagnostics.value = _diagnostics.value.copy(
                isAttached = true,
                hasControl = true,
                localPcmActive = true,
                spatialHalActive = false,
                dpPseudoStereoActive = false,
                reverbHalActive = false,
                attachedSessionId = sessionId,
                sessionLabel = "32-bit Hi-Res PCM Bus #$sessionId",
                activeEngineType = "Native 32-bit Float DSP ($bitrateLabel)",
                statusMessage = "Direct 32-bit Float DSP active — full Spatial, Reverb & Modulation live"
            )
        } else {
            _diagnostics.value = _diagnostics.value.copy(localPcmActive = false)
            scheduleAttachToBestSession(forceReclaim = true)
        }
    }

    fun stopAndResetToIdle() {
        localPcmBusActive = false
        if (!audioFxExecutor.isShutdown) {
            audioFxExecutor.execute { releaseEffectsOnFxThread() }
        }
        _diagnostics.value = _diagnostics.value.copy(
            isAttached = false,
            attachedSessionId = -1,
            localPcmActive = false,
            spatialHalActive = false,
            dpPseudoStereoActive = false,
            reverbHalActive = false,
            hasControl = true,
            activeExternalApp = null,
            sessionLabel = "Stopped",
            activeEngineType = "Idle (Stopped)",
            statusMessage = "Engine stopped"
        )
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
        latestDdcCurveRef.set(ddcProfile?.correction10BandDb)
        latestConvolverCurveRef.set(convolverPreset?.eqSignature10Band)

        if (localPcmBusActive) return

        // Fix Bug #2: always inspect activeExternalSessions on audioFxExecutor (never on Main thread)
        if (globalModeChanged) {
            if (!audioFxExecutor.isShutdown) {
                audioFxExecutor.execute {
                    if (activeExternalSessions.isEmpty()) {
                        attachToBestSessionOnFxThread(forceReclaim = true)
                    } else {
                        applyAllParametersOnFxThread(allowControlReclaim = true)
                    }
                }
            }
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
                    applyAllParametersOnFxThread(allowControlReclaim = true)
                }
            }
        } else if (pendingParamApply.compareAndSet(false, true)) {
            val waitMs = (SLIDER_COALESCE_MS - elapsed).coerceIn(4L, SLIDER_COALESCE_MS)
            audioFxExecutor.schedule(
                {
                    pendingParamApply.set(false)
                    lastApplyTimeMs.set(System.currentTimeMillis())
                    applyAllParametersOnFxThread(allowControlReclaim = true)
                },
                waitMs,
                TimeUnit.MILLISECONDS
            )
        }
    }

    fun refreshOutputRoute() {
        val activeOutputs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { audioManager.getAudioDevicesForAttributes(MEDIA_AUDIO_ATTRS) }
                .getOrNull()
                .orEmpty()
        } else emptyList()

        val outputs = activeOutputs.ifEmpty {
            runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }
                .getOrNull()
                .orEmpty()
        }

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

        return OutputRoute.SPEAKER to "Internal Stereo Speaker"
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
        if (localPcmBusActive) return

        val cfg = latestConfigRef.get()
        val latestExtEntry = activeExternalSessions.entries.lastOrNull()
        val extSid = latestExtEntry?.key
        val extPkg = latestExtEntry?.value

        val targetSession: Int
        val label: String

        when {
            extSid != null && extSid > 0 -> {
                targetSession = extSid
                val cleanPkg = extPkg?.substringAfterLast('.') ?: "Media Player"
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
                    activeExternalApp = null,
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
                activeExternalApp = extPkg
            )
            applyAllParametersOnFxThread(allowControlReclaim = false)
            return
        }

        attachToSessionOnFxThread(targetSession, label, extPkg)
    }

    private fun attachToSessionOnFxThread(sessionId: Int, label: String, extPkg: String?) {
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
                val dp = DynamicsProcessing(AUDIO_EFFECT_PRIORITY, sessionId, builder.build())
                dynamicsProcessing = dp
                dpStagesInitialized = false
                lastSentEq31L.fill(Float.NaN)
                lastSentEq31R.fill(Float.NaN)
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

        val revReady = runCatching {
            presetReverb = PresetReverb(AUDIO_EFFECT_PRIORITY, sessionId)
            true
        }.getOrDefault(false)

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
                activeExternalApp = extPkg,
                statusMessage = if (attached) {
                    "Live non-root DSP active on $label"
                } else {
                    "HAL restricted session #$sessionId; play local track or Synth for 32-bit Float DSP"
                }
            )
        }

        // allowControlReclaim = false guarantees zero recursive loops!
        applyAllParametersOnFxThread(allowControlReclaim = false)
    }

    private fun bypassAllHalEffectsOnFxThread() {
        runCatching { dynamicsProcessing?.enabled = false }
        lastSentMasterEnabled = false
        runCatching { legacyEqualizer?.enabled = false }
        runCatching { bassBoost?.enabled = false }
        runCatching { virtualizer?.enabled = false }
        runCatching { loudnessEnhancer?.enabled = false }
        runCatching { presetReverb?.enabled = false }
    }

    private fun decorrelationOffsetDb(freqHz: Int, index: Int, widthDb: Float): Float {
        if (widthDb <= 0f || freqHz !in 250..12500) return 0f
        return if ((index / 2) % 2 == 0) widthDb else -widthDb
    }

    private fun applyAllParametersOnFxThread(allowControlReclaim: Boolean) {
        if (localPcmBusActive) {
            bypassAllHalEffectsOnFxThread()
            return
        }

        val cfg = latestConfigRef.get()
        val active = cfg.masterEnabled
        val effectiveGains31 = computeCompositeEqCurve(cfg, FIXED_HW_FREQS_31)

        var posSum = 0f
        for (g in effectiveGains31) {
            if (g > 0f) posSum += g
        }
        val avgPosBoostDb = posSum / effectiveGains31.size

        val ce = cfg.classicEnhancers
        val surrMult = cfg.surroundIntensity.wetMultiplier
        val anySpatialOn = active && (
            cfg.virtualizerEnabled || cfg.vheEnabled || cfg.differentialSurroundEnabled ||
                cfg.stereoImagerEnabled || ce.xWideEnabled || ce.bbeVivaEnabled
            )
        val combinedWidthPct = maxOf(
            if (cfg.virtualizerEnabled) (cfg.stereoWidth * surrMult).roundToInt() else 0,
            if (ce.xWideEnabled) (ce.xWideLevel * ce.xWideIntensity.wetMultiplier).roundToInt() else 0,
            if (ce.bbeVivaEnabled) (ce.bbeVivaLevel * ce.bbeVivaIntensity.wetMultiplier).roundToInt() else 0,
            if (cfg.vheEnabled) (cfg.vheQuality.level * 20 * surrMult).roundToInt() else 0,
            if (cfg.stereoImagerEnabled) (((cfg.imagerMidWidth + cfg.imagerHighWidth) * 0.5f) * cfg.imagerIntensity.wetMultiplier).roundToInt() else 0,
            if (cfg.differentialSurroundEnabled) (cfg.differentialDelayMs * 5 * cfg.differentialIntensity.wetMultiplier).roundToInt().coerceAtMost(100) else 0
        ).coerceIn(0, 100)

        // 1. Hardware Virtualizer (evaluated first so DP pseudo-stereo softens when Virtualizer is active)
        var virtActiveOk = false
        var virtStrengthOk = false
        virtualizer?.let { virt ->
            runCatching {
                @Suppress("DEPRECATION")
                virtStrengthOk = virt.strengthSupported
                val enableVirt = active && anySpatialOn && combinedWidthPct > 1 && virt.hasControl()
                val enableRc = virt.setEnabled(enableVirt)
                if (enableVirt && enableRc == AudioEffect.SUCCESS) {
                    val mode = when (_detectedRoute.value) {
                        OutputRoute.HEADSET, OutputRoute.BLUETOOTH -> {
                            @Suppress("DEPRECATION")
                            Virtualizer.VIRTUALIZATION_MODE_BINAURAL
                        }
                        else -> {
                            @Suppress("DEPRECATION")
                            Virtualizer.VIRTUALIZATION_MODE_AUTO
                        }
                    }
                    @Suppress("DEPRECATION")
                    runCatching { virt.forceVirtualizationMode(mode) }
                    val strengthRc = if (virtStrengthOk) {
                        @Suppress("DEPRECATION")
                        virt.setStrength((combinedWidthPct * 10).coerceIn(0, 1000).toShort())
                    } else AudioEffect.SUCCESS
                    virtActiveOk = (strengthRc == AudioEffect.SUCCESS)
                }
            }
        }

        // Zero-sum L/R complementary pseudo-stereo tilt (250 Hz .. 12.5 kHz) for external apps;
        // soften to +/-2.0 dB when Hardware Virtualizer is active, +/-3.0 dB as sole widener.
        val pseudoStereoDb = if (anySpatialOn && combinedWidthPct > 5) {
            val maxTiltDb = if (virtActiveOk && virtStrengthOk) 2.0f else 3.0f
            ((combinedWidthPct / 100f) * maxTiltDb).coerceIn(0f, 3.8f)
        } else 0f

        // 2. DynamicsProcessing (Live Per-Band 31B Post-EQ + Pseudo-Stereo + 5B MBC + Gain/Pan + Limiter)
        var dpHasControl = false
        var dpPseudoActive = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            var dp = dynamicsProcessing
            if (dp != null && active) {
                dpHasControl = runCatching { dp.hasControl() }.getOrDefault(false)
                if (!dpHasControl) {
                    val now = System.currentTimeMillis()
                    if (allowControlReclaim && now - lastControlReclaimMs.get() >= RECLAIM_COOLDOWN_MS) {
                        lastControlReclaimMs.set(now)
                        attachToSessionOnFxThread(
                            currentSessionId.coerceAtLeast(0),
                            _diagnostics.value.sessionLabel,
                            activeExternalSessions[currentSessionId]
                        )
                        return
                    }
                }
            }

            dp = dynamicsProcessing
            dp?.takeIf { !active || dpHasControl }?.let { effect ->
                val result = runCatching {
                    if (!active) {
                        if (lastSentMasterEnabled != false || effect.enabled) {
                            effect.enabled = false
                            lastSentMasterEnabled = false
                        }
                    } else {
                        if (!dpStagesInitialized) {
                            val initEqL = DynamicsProcessing.Eq(true, true, FIXED_HW_FREQS_31.size)
                            val initEqR = DynamicsProcessing.Eq(true, true, FIXED_HW_FREQS_31.size)
                            for (i in FIXED_HW_FREQS_31.indices) {
                                val off = decorrelationOffsetDb(FIXED_HW_FREQS_31[i], i, pseudoStereoDb)
                                val gL = (effectiveGains31[i] + off).coerceIn(EqBands.DSP_MIN_DB, EqBands.DSP_MAX_DB)
                                val gR = (effectiveGains31[i] - off).coerceIn(EqBands.DSP_MIN_DB, EqBands.DSP_MAX_DB)
                                initEqL.setBand(i, DynamicsProcessing.EqBand(true, FIXED_HW_CUTOFFS_31[i], gL))
                                initEqR.setBand(i, DynamicsProcessing.EqBand(true, FIXED_HW_CUTOFFS_31[i], gR))
                                lastSentEq31L[i] = gL
                                lastSentEq31R[i] = gR
                            }
                            effect.setPostEqByChannelIndex(0, initEqL)
                            effect.setPostEqByChannelIndex(1, initEqR)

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
                            dpPseudoActive = pseudoStereoDb > 0.2f
                        } else {
                            if (!effect.enabled || lastSentMasterEnabled != true) {
                                effect.enabled = true
                                lastSentMasterEnabled = true
                            }

                            for (i in FIXED_HW_FREQS_31.indices) {
                                val off = decorrelationOffsetDb(FIXED_HW_FREQS_31[i], i, pseudoStereoDb)
                                val gL = (effectiveGains31[i] + off).coerceIn(EqBands.DSP_MIN_DB, EqBands.DSP_MAX_DB)
                                val gR = (effectiveGains31[i] - off).coerceIn(EqBands.DSP_MIN_DB, EqBands.DSP_MAX_DB)
                                if (lastSentEq31L[i].isNaN() || abs(gL - lastSentEq31L[i]) >= 0.05f) {
                                    effect.setPostEqBandByChannelIndex(
                                        0,
                                        i,
                                        DynamicsProcessing.EqBand(true, FIXED_HW_CUTOFFS_31[i], gL)
                                    )
                                    lastSentEq31L[i] = gL
                                }
                                if (lastSentEq31R[i].isNaN() || abs(gR - lastSentEq31R[i]) >= 0.05f) {
                                    effect.setPostEqBandByChannelIndex(
                                        1,
                                        i,
                                        DynamicsProcessing.EqBand(true, FIXED_HW_CUTOFFS_31[i], gR)
                                    )
                                    lastSentEq31R[i] = gR
                                }
                            }

                            for (i in 0 until 5) {
                                effect.setMbcBandAllChannelsTo(i, buildMbcBand(cfg, i))
                            }

                            applyChannelGainsAndPan(effect, cfg, avgPosBoostDb)
                            effect.setLimiterAllChannelsTo(buildLimiter(cfg))
                            dpPseudoActive = pseudoStereoDb > 0.2f
                        }
                    }
                }
                if (result.isFailure && active) {
                    dpStagesInitialized = false
                    lastSentEq31L.fill(Float.NaN)
                    lastSentEq31R.fill(Float.NaN)
                }
            }
        }

        // 2. Fallback Legacy Hardware Equalizer (API 24-27 or when DynamicsProcessing lacks control)
        if (!dpHasControl && active && legacyEqualizer == null && currentSessionId >= 0) {
            runCatching { legacyEqualizer = Equalizer(AUDIO_EFFECT_PRIORITY, currentSessionId) }
        }
        val legacyCtrl = legacyEqualizer?.let { runCatching { it.hasControl() }.getOrDefault(false) } ?: false
        legacyEqualizer?.let { eq ->
            runCatching {
                val useLegacyEq = active && !dpHasControl
                eq.enabled = useLegacyEq
                if (useLegacyEq) {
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

        // 3. Hardware BassBoost — full fallback when DP lacks control, plus complementary punch for Moderate Subwoofer / Extreme Bass
        bassBoost?.let { bb ->
            runCatching {
                val dpHandlesBass = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && dynamicsProcessing != null && dpHasControl)
                val xBass = if (cfg.classicEnhancers.xBassEnabled) cfg.classicEnhancers.xBassLevel * cfg.classicEnhancers.xBassIntensity.gainMultiplier else 0f
                val dynBass = if (cfg.dynamicSystemEnabled) cfg.dynamicBassPct * 0.5f * cfg.dynamicSystemIntensity.gainMultiplier else 0f
                val vBass = if (cfg.bassEnabled) cfg.bassStrength * cfg.bassIntensity.gainMultiplier else 0f
                val combinedBass = (vBass + xBass * 0.45f + dynBass * 0.40f).coerceIn(0f, 140f)
                val scale = when (cfg.bassMode) {
                    BassMode.NATURAL -> 0.45f
                    BassMode.PURE_BASS_PLUS -> 0.62f
                    BassMode.SUBWOOFER -> 0.78f
                }

                if (dpHandlesBass) {
                    val complementaryStrength = when {
                        !active -> 0
                        cfg.bassEnabled && cfg.bassIntensity == EffectIntensity.EXTREME ->
                            (combinedBass * 5.0f).roundToInt().coerceIn(0, 650)
                        cfg.bassEnabled && cfg.bassIntensity == EffectIntensity.MODERATE && cfg.bassMode == BassMode.SUBWOOFER ->
                            (combinedBass * 3.0f).roundToInt().coerceIn(0, 350)
                        else -> 0
                    }
                    if (complementaryStrength > 1) {
                        bb.enabled = true
                        if (bb.strengthSupported) {
                            bb.setStrength(complementaryStrength.toShort())
                        }
                    } else if (bb.enabled) {
                        bb.enabled = false
                    }
                } else {
                    val enableBass = active && combinedBass > 1f
                    bb.enabled = enableBass
                    if (enableBass && bb.strengthSupported) {
                        bb.setStrength((combinedBass * 8.5f * scale).roundToInt().coerceIn(0, 900).toShort())
                    }
                }
            }
        }

        // 5. Fallback LoudnessEnhancer (when DynamicsProcessing unavailable or lacks control)
        loudnessEnhancer?.let { le ->
            runCatching {
                val dpActiveAndInControl = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && dynamicsProcessing != null && dpHasControl)
                val gateBoostDb = when (cfg.masterGateIntensity) {
                    EffectIntensity.SLIGHT -> 0f
                    EffectIntensity.MODERATE -> 1.0f
                    EffectIntensity.EXTREME -> 2.8f
                }
                val targetGainDb = (if (cfg.loudnessEnabled) cfg.outputGainDb else 0f) + gateBoostDb
                val useLoud = active && !dpActiveAndInControl && targetGainDb > 0.1f
                le.enabled = useLoud
                if (useLoud) {
                    le.setTargetGain((targetGainDb * 100f).roundToInt().coerceIn(0, 1000))
                }
            }
        }

        // 6. Hardware PresetReverb (with real hasControl() and return code verification)
        var revActiveOk = false
        presetReverb?.let { rev ->
            runCatching {
                val enableRev = active && cfg.reverbEnabled && cfg.reverbSpace != ReverbSpace.NONE && cfg.reverbWetSignal > 0 && rev.hasControl()
                val rc = rev.setEnabled(enableRev)
                if (enableRev && rc == AudioEffect.SUCCESS) {
                    rev.preset = cfg.reverbSpace.presetCode
                    revActiveOk = true
                }
            }
        }

        val effectiveCtrl = !active || dpHasControl || legacyCtrl
        _diagnostics.value = _diagnostics.value.copy(
            hasControl = effectiveCtrl,
            virtualizerStrengthSupported = virtStrengthOk,
            spatialHalActive = virtActiveOk || dpPseudoActive,
            dpPseudoStereoActive = dpPseudoActive,
            reverbHalActive = revActiveOk,
            statusMessage = when {
                !effectiveCtrl ->
                    "OEM audio effect holds Session #$currentSessionId priority; use local player/Synth for direct 32F DSP"
                else ->
                    "Live non-root DSP active on ${_diagnostics.value.sessionLabel}"
            }
        )
    }

    private fun buildMbcBand(cfg: DspConfig, index: Int): DynamicsProcessing.MbcBand {
        val band = cfg.mbcBands.getOrElse(index) {
            com.example.model.defaultMbcBands()[index.coerceIn(0, 4)]
        }
        val mbcActive = cfg.mbcEnabled || cfg.eqMode.isDynamic || cfg.agcEnabled || cfg.fetCompressor.enabled
        if (!mbcActive) {
            return DynamicsProcessing.MbcBand(
                true, band.cutoffHz, 10f, 100f, 1.0f, 0.0f, 0.0f, -90.0f, 1.0f, 0.0f, 0.0f
            )
        }

        // Combine both even and odd adjacent Dynamic EQ bands into this MBC band so no band is ignored
        val dynEven = if (cfg.eqMode.isDynamic) cfg.dynamicEqBands.getOrNull(index * 2) else null
        val dynOdd = if (cfg.eqMode.isDynamic) cfg.dynamicEqBands.getOrNull(index * 2 + 1) else null
        val dynThresh = when {
            dynEven != null && dynOdd != null -> (dynEven.thresholdDb + dynOdd.thresholdDb) * 0.5f
            dynEven != null -> dynEven.thresholdDb
            dynOdd != null -> dynOdd.thresholdDb
            else -> 0f
        }
        val dynAttack = when {
            dynEven != null && dynOdd != null -> (dynEven.attackMs + dynOdd.attackMs) * 0.5f
            dynEven != null -> dynEven.attackMs
            dynOdd != null -> dynOdd.attackMs
            else -> 15f
        }
        val dynRelease = when {
            dynEven != null && dynOdd != null -> (dynEven.releaseMs + dynOdd.releaseMs) * 0.5f
            dynEven != null -> dynEven.releaseMs
            dynOdd != null -> dynOdd.releaseMs
            else -> 120f
        }

        val mbcThreshOffset = when (cfg.mbcIntensity) {
            EffectIntensity.SLIGHT -> 4f
            EffectIntensity.MODERATE -> 0f
            EffectIntensity.EXTREME -> -6f
        }
        val mbcRatioScale = when (cfg.mbcIntensity) {
            EffectIntensity.SLIGHT -> 0.75f
            EffectIntensity.MODERATE -> 1.0f
            EffectIntensity.EXTREME -> 1.45f
        }
        val mbcPostScale = when (cfg.mbcIntensity) {
            EffectIntensity.SLIGHT -> 0.60f
            EffectIntensity.MODERATE -> 1.15f
            EffectIntensity.EXTREME -> 1.55f
        }
        val mbcExtraDb = if (cfg.mbcEnabled && cfg.mbcIntensity == EffectIntensity.EXTREME) 2.0f else 0f

        val fetThreshOffset = when (cfg.fetIntensity) {
            EffectIntensity.SLIGHT -> 4f
            EffectIntensity.MODERATE -> 0f
            EffectIntensity.EXTREME -> -6f
        }
        val fetRatioScale = when (cfg.fetIntensity) {
            EffectIntensity.SLIGHT -> 0.75f
            EffectIntensity.MODERATE -> 1.0f
            EffectIntensity.EXTREME -> 1.45f
        }
        val fetMakeupScale = when (cfg.fetIntensity) {
            EffectIntensity.SLIGHT -> 0.60f
            EffectIntensity.MODERATE -> 1.0f
            EffectIntensity.EXTREME -> 1.55f
        }

        val baseThresh = if (cfg.mbcEnabled) (band.thresholdDb + mbcThreshOffset) else 0f
        val agcThresh = if (cfg.agcEnabled) (cfg.agcMaxOutputDb - 14f - cfg.agcStrength.factor * 6f) else 0f
        val fetThresh = if (cfg.fetCompressor.enabled) (cfg.fetCompressor.thresholdDb + fetThreshOffset) else 0f

        val thresh = minOf(baseThresh, dynThresh, agcThresh, fetThresh).coerceIn(-40f, -1f)
        val ratio = maxOf(
            if (cfg.mbcEnabled) band.ratio * mbcRatioScale else 1.0f,
            if (cfg.eqMode.isDynamic) 2.4f else 1.0f,
            if (cfg.agcEnabled) 1.8f + cfg.agcStrength.factor * 3.5f else 1.0f,
            if (cfg.fetCompressor.enabled) cfg.fetCompressor.ratio * fetRatioScale else 1.0f
        ).coerceIn(1.0f, 12.0f)

        val attackMs = when {
            cfg.fetCompressor.enabled -> cfg.fetCompressor.attackMs
            cfg.eqMode.isDynamic -> dynAttack
            else -> 8f
        }.coerceIn(0.5f, 100f)

        val releaseMs = when {
            cfg.fetCompressor.enabled -> cfg.fetCompressor.releaseMs
            cfg.eqMode.isDynamic -> dynRelease
            else -> 100f
        }.coerceIn(10f, 400f)

        val agcGainDb = if (cfg.agcEnabled) {
            val maxDb = (20.0 * log10(cfg.agcMaxGainX.coerceIn(1, 16).toDouble())).toFloat()
            (maxDb * 0.35f * cfg.agcStrength.factor).coerceIn(0f, 8.5f)
        } else 0f

        val postGain = (
            (if (cfg.mbcEnabled) band.postGainDb * mbcPostScale + mbcExtraDb else 0f) +
                (if (cfg.fetCompressor.enabled) cfg.fetCompressor.makeupGainDb * 0.70f * fetMakeupScale else 0f) +
                agcGainDb
            ).coerceIn(-6f, 12f)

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
            true, true, 0, 1.2f, 55f, 14f, threshold, 0f
        )
    }

    private fun applyChannelGainsAndPan(
        effect: DynamicsProcessing,
        cfg: DspConfig,
        avgPosBoostDb: Float
    ) {
        val gateBoostDb = when (cfg.masterGateIntensity) {
            EffectIntensity.SLIGHT -> 0f
            EffectIntensity.MODERATE -> 1.0f
            EffectIntensity.EXTREME -> 2.8f
        }
        val lufsOffset = if (cfg.agcEnabled) ((cfg.targetLufs + 14f) * 0.55f) else 0f
        val explicitGain = (if (cfg.loudnessEnabled) cfg.outputGainDb else 0f) + gateBoostDb
        val gentleHeadroom = if (cfg.autoHeadroomProtection && avgPosBoostDb > 6.0f) {
            -((avgPosBoostDb - 6.0f) * 0.30f).coerceIn(0f, 1.8f)
        } else 0f

        val baseGainDb = (explicitGain + lufsOffset + gentleHeadroom).coerceIn(-12f, 12f)
        val pan = cfg.channelPan.coerceIn(-1f, 1f)
        val leftPanDb = if (pan > 0.02f) -(pan * 18f) else 0f
        val rightPanDb = if (pan < -0.02f) -(-pan * 18f) else 0f

        effect.setInputGainbyChannel(0, (baseGainDb + leftPanDb).coerceIn(-24f, 12f))
        effect.setInputGainbyChannel(1, (baseGainDb + rightPanDb).coerceIn(-24f, 12f))
    }

    private fun computeCompositeEqCurve(cfg: DspConfig, targetFreqs: List<Int>): List<Float> {
        val userFreqs = cfg.eqMode.frequenciesHz
        val anchor10 = EqBands.frequenciesHz
        val ddc = latestDdcCurveRef.get()
        val conv = latestConvolverCurveRef.get()
        val ce = cfg.classicEnhancers
        val isSpeakerRoute = _detectedRoute.value == OutputRoute.SPEAKER
        val presetMult = cfg.presetIntensity.gainMultiplier

        return List(targetFreqs.size) { idx ->
            val hz = targetFreqs[idx].toDouble()
            var g = if (userFreqs.size == targetFreqs.size) {
                cfg.bandGains.getOrElse(idx) { 0f } * presetMult
            } else {
                EqBands.interpolateAtFrequency(hz, userFreqs, cfg.bandGains) * presetMult
            }

            if (cfg.ddcEnabled && ddc != null) {
                g += EqBands.interpolateAtFrequency(hz, anchor10, ddc) * cfg.ddcIntensity.gainMultiplier
            }

            if (cfg.convolverEnabled && conv != null) {
                g += EqBands.interpolateAtFrequency(hz, anchor10, conv) * cfg.convolverIntensity.gainMultiplier
            }

            if (cfg.bassEnabled && cfg.bassStrength > 0) {
                val factor = (cfg.bassStrength / 100f) * cfg.bassIntensity.gainMultiplier
                val targetHz = cfg.bassFrequencyHz.toDouble()
                val distOctaves = abs(ln(hz / targetHz) / ln(2.0))
                if (distOctaves < 1.65) {
                    val weight = (1.0 - distOctaves / 1.65).toFloat()
                    val modeBoost = when (cfg.bassMode) {
                        BassMode.NATURAL -> 5.5f
                        BassMode.PURE_BASS_PLUS -> 7.8f
                        BassMode.SUBWOOFER -> if (hz <= targetHz * 1.25) 10.2f else 4.2f
                    }
                    g += weight * modeBoost * factor
                }
            }

            if (cfg.clarityEnabled && cfg.clarityBoost > 0) {
                val factor = (cfg.clarityBoost / 100f) * cfg.clarityIntensity.gainMultiplier
                g += when (cfg.clarityMode) {
                    ClarityMode.NATURAL -> when {
                        hz in 1800.0..6500.0 -> 6.2f * factor
                        hz > 6500.0 -> 3.8f * factor
                        else -> 0f
                    }
                    ClarityMode.OZONE_PLUS -> when {
                        hz in 220.0..420.0 -> -1.6f * factor
                        hz >= 3000.0 -> 7.8f * factor
                        else -> 0f
                    }
                    ClarityMode.XHIFI -> when {
                        hz >= 6000.0 -> 9.0f * factor
                        hz >= 2500.0 -> 4.2f * factor
                        else -> 0f
                    }
                }
            }

            if (cfg.vseEnabled && cfg.vseStrength > 0 && hz >= 5000.0) {
                val vseFactor = (cfg.vseStrength / 100f) * cfg.vseIntensity.gainMultiplier
                val slope = ((hz - 5000.0) / 11000.0).coerceIn(0.25, 1.0).toFloat()
                g += 6.8f * vseFactor * slope
            }

            if (cfg.dynamicSystemEnabled) {
                val dev = cfg.dynamicSystemDevice
                val dynMult = cfg.dynamicSystemIntensity.gainMultiplier
                val dynFactor = (0.45f + (cfg.dynamicBassPct / 100f) * 0.75f) * dynMult
                if (hz <= 140.0) g += dev.lowBoostDb * dynFactor
                if (hz >= 4000.0) g += dev.highLiftDb * 0.90f * dynMult
            }

            if (cfg.tube6n1jEnabled) {
                val tMult = cfg.tube6n1jIntensity.gainMultiplier
                g += when {
                    hz in 100.0..380.0 -> 2.4f * tMult
                    hz in 800.0..2000.0 -> 0.9f * tMult
                    hz >= 8000.0 -> -1.4f * tMult
                    else -> 0f
                }
            }

            if (cfg.analogXEnabled) {
                val drive = cfg.analogXLevel.drive
                g += when {
                    hz in 60.0..240.0 -> 3.4f * drive
                    hz in 1500.0..4500.0 -> 1.5f * drive
                    hz >= 10000.0 -> -0.9f * drive
                    else -> 0f
                }
            }

            if (ce.xBassEnabled && hz <= 130.0) {
                g += 4.6f * (ce.xBassLevel / 100f) * ce.xBassIntensity.gainMultiplier * 1.35f
            }
            if (ce.bbeEnabled && (hz in 75.0..160.0 || hz >= 3200.0)) {
                g += 3.6f * (ce.bbeLevel / 100f) * ce.bbeIntensity.gainMultiplier * 1.35f
            }
            if (ce.crystalizerEnabled && (hz <= 90.0 || hz >= 4500.0)) {
                g += 4.0f * (ce.crystalizerLevel / 100f) * ce.crystalizerIntensity.gainMultiplier * 1.35f
            }
            if (ce.am3dEnabled && (hz <= 115.0 || hz in 2000.0..8500.0)) {
                g += 3.2f * (ce.am3dLevel / 100f) * ce.am3dIntensity.gainMultiplier * 1.35f
            }
            if (ce.bongioviDpsEnabled) {
                val b = (ce.bongioviLevel / 100f) * ce.bongioviIntensity.gainMultiplier * 1.35f
                g += when {
                    hz <= 105.0 -> 3.6f * b
                    hz in 1200.0..5000.0 -> 2.8f * b
                    hz >= 8000.0 -> 3.8f * b
                    else -> 0f
                }
            }

            if (cfg.speakerOptimizationEnabled && isSpeakerRoute) {
                val spkMult = cfg.speakerOptIntensity.gainMultiplier
                g += when {
                    hz <= 60.0 -> -2.5f * spkMult
                    hz in 100.0..220.0 -> 2.8f * spkMult
                    hz in 2000.0..6000.0 -> 3.2f * spkMult
                    else -> 0.5f * spkMult
                }
            }

            if (cfg.cureTechEnabled && hz >= 4000.0) {
                g += configCureRoll(cfg)
            }

            g.coerceIn(EqBands.DSP_MIN_DB, EqBands.DSP_MAX_DB)
        }
    }

    private fun configCureRoll(cfg: DspConfig): Float = cfg.cureTechLevel.hfRollDb

    private fun releaseEffectsOnFxThread() {
        runCatching { dynamicsProcessing?.release() }
        dynamicsProcessing = null
        dpStagesInitialized = false
        lastSentEq31L.fill(Float.NaN)
        lastSentEq31R.fill(Float.NaN)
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
