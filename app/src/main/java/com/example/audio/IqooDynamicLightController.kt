package com.example.audio

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.model.HaloPalette
import com.example.model.HaloPatternMode
import com.example.model.HaloRgbConfig
import com.example.model.HaloRgbTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Dedicated controller for the iQOO 13 Dynamic Light (Monster Halo RGB) music visualizer.
 */
class IqooDynamicLightController(private val appContext: Context) {

    companion object {
        const val CHANNEL_BEAT_PULSE = "viperfx_iqoo_halo_beat_pulse"
        private const val BEAT_NOTIFICATION_ID = 4099
    }

    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private val pulseScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val pulseLock = Any()
    private var activePulseJob: Job? = null

    @Volatile
    private var lightServiceBinder: IBinder? = null

    @Volatile
    private var lightManagerObj: Any? = null

    @Volatile
    private var cachedLightMethod: Method? = null

    private val lastHardwarePushMs = AtomicLong(0L)
    private val lastFrameTimeNs = AtomicLong(0L)

    @Volatile
    private var animationTick: Float = 0f

    private val lastBeatPulseMs = AtomicLong(0L)
    private val totalBeatPulses = AtomicInteger(0)

    @Volatile
    private var prevBeatLevel: Float = 0f

    @Volatile
    private var smoothedBass: Float = 0f

    @Volatile
    private var smoothedMid: Float = 0f

    @Volatile
    private var smoothedTreble: Float = 0f

    @Volatile
    private var smoothedBeat: Float = 0f

    private val _telemetry = MutableStateFlow(HaloRgbTelemetry())
    val telemetry: StateFlow<HaloRgbTelemetry> = _telemetry.asStateFlow()

    init {
        ensureSilentBeatChannel()
    }

    /**
     * Creates a silent, non-vibrating NotificationChannel with IMPORTANCE_DEFAULT so iQOO 13
     * Dynamic Light catches each notification event to glow the rear Halo LED while guaranteed
     * NEVER to duck audio, play a chime, or vibrate the phone.
     */
    fun ensureSilentBeatChannel(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val existing = notificationManager.getNotificationChannel(CHANNEL_BEAT_PULSE)
                if (existing == null) {
                    val channel = NotificationChannel(
                        CHANNEL_BEAT_PULSE,
                        "iQOO 13 Halo Beat Pulses (Silent)",
                        NotificationManager.IMPORTANCE_DEFAULT
                    ).apply {
                        description = "Triggers iQOO 13 Dynamic Light rear Halo RGB on music beats without sound or vibration"
                        setSound(null, null)
                        enableVibration(false)
                        vibrationPattern = longArrayOf(0L)
                        setShowBadge(false)
                        enableLights(true)
                        lightColor = Color.rgb(0, 230, 118)
                        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    }
                    notificationManager.createNotificationChannel(channel)
                }
            }
        }
        val ready = hasNotificationPermission()
        _telemetry.value = _telemetry.value.copy(notificationChannelReady = ready)
        return ready
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun refreshPermissionStatus() {
        val ready = hasNotificationPermission()
        _telemetry.value = _telemetry.value.copy(
            notificationChannelReady = ready,
            hardwareSyncActive = ready || (lightManagerObj != null || lightServiceBinder != null)
        )
    }

    @SuppressLint("PrivateApi")
    fun probeHardware() {
        ensureSilentBeatChannel()
        val brand = Build.BRAND.orEmpty()
        val manufacturer = Build.MANUFACTURER.orEmpty()
        val model = Build.MODEL.orEmpty()
        val isIqooVivo = brand.contains("iqoo", ignoreCase = true) ||
            brand.contains("vivo", ignoreCase = true) ||
            manufacturer.contains("vivo", ignoreCase = true) ||
            model.contains("iqoo", ignoreCase = true) ||
            model.contains("I2401", ignoreCase = true) ||
            model.contains("V2408A", ignoreCase = true)

        val binder = runCatching {
            val smClass = Class.forName("android.os.ServiceManager")
            val getService = smClass.getMethod("getService", String::class.java)
            getService.invoke(null, "vivo_light_service") as? IBinder
        }.getOrNull()

        val sysObj = runCatching {
            @SuppressLint("WrongConstant")
            appContext.getSystemService("vivo_light_service")
        }.getOrNull()

        cachedLightMethod = sysObj?.javaClass?.methods?.firstOrNull { m ->
            (m.name.contains("startLight", ignoreCase = true) || m.name.contains("setLight", ignoreCase = true)) &&
                m.parameterTypes.size == 2 &&
                m.parameterTypes[0] == Int::class.javaPrimitiveType &&
                m.parameterTypes[1] == Int::class.javaPrimitiveType
        }

        lightServiceBinder = binder
        lightManagerObj = sysObj
        val detected = binder != null || sysObj != null
        val notifReady = hasNotificationPermission()

        val status = when {
            isIqooVivo && notifReady ->
                "iQOO 13 App Notification Beat Mode ready (zero-sound, zero-ducking)"
            isIqooVivo ->
                "iQOO / Vivo detected — grant Notifications & enable ViperFX EQ in Dynamic Light Apps"
            else ->
                "App Notification Beat Mode + Monster Halo Screen Sync ($model)"
        }

        _telemetry.value = _telemetry.value.copy(
            isIqooOrVivoDevice = isIqooVivo,
            deviceModel = "$brand $model".trim(),
            vivoLightServiceDetected = detected,
            hardwareSyncActive = notifReady || detected,
            notificationChannelReady = notifReady,
            hardwareStatusText = status
        )
    }

    /**
     * Feeds real-time audio analysis frames into the Monster Halo RGB color engine and fires
     * asynchronous, rate-limited silent notifications on prominent music beats for iQOO 13.
     */
    fun onAudioFrame(analysis: AudioFrameAnalysis, config: HaloRgbConfig) {
        if (!config.enabled) {
            prevBeatLevel = 0f
            smoothedBass = 0f
            smoothedMid = 0f
            smoothedTreble = 0f
            smoothedBeat = 0f
            lastFrameTimeNs.set(0L)
            _telemetry.value = _telemetry.value.copy(
                bassEnergy = 0f,
                midEnergy = 0f,
                trebleEnergy = 0f,
                beatIntensity = 0f
            )
            return
        }

        val sens = (config.sensitivity / 50f).coerceIn(0.35f, 2.2f)
        val rawBass = (analysis.bassEnergy * sens).coerceIn(0f, 1f)
        val rawMid = (analysis.midEnergy * sens).coerceIn(0f, 1f)
        val rawTreble = (analysis.trebleEnergy * sens).coerceIn(0f, 1f)
        val rawBeat = (analysis.beatIntensity * sens).coerceIn(0f, 1f)

        // Apply user-configured Pulse Decay Speed (10% = slow lingering glow, 100% = crisp fast decay)
        val decayRate = (0.14f + (config.decaySpeed.coerceIn(10, 100) / 100f) * 0.72f)
        val bass = if (rawBass >= smoothedBass) rawBass else smoothedBass * (1f - decayRate) + rawBass * decayRate
        val mid = if (rawMid >= smoothedMid) rawMid else smoothedMid * (1f - decayRate) + rawMid * decayRate
        val treble = if (rawTreble >= smoothedTreble) rawTreble else smoothedTreble * (1f - decayRate) + rawTreble * decayRate
        val beat = if (rawBeat >= smoothedBeat) rawBeat else smoothedBeat * (1f - decayRate) + rawBeat * decayRate
        smoothedBass = bass
        smoothedMid = mid
        smoothedTreble = treble
        smoothedBeat = beat

        // Time-normalized animation phase advancement (independent of 43Hz Synth vs 20Hz System Visualizer)
        val nowNs = System.nanoTime()
        val prevNs = lastFrameTimeNs.getAndSet(nowNs)
        val dtSec = if (prevNs == 0L) 0.022f else ((nowNs - prevNs) * 1e-9f).coerceIn(0.004f, 0.1f)
        animationTick = (animationTick + dtSec * (2.6f + beat * 5.2f)) % 10_000f

        val rgbColor = computeHaloColor(config.patternMode, config.palette, bass, mid, treble, beat, animationTick)

        _telemetry.value = _telemetry.value.copy(
            activeRgbHex = rgbColor,
            bassEnergy = bass,
            midEnergy = mid,
            trebleEnergy = treble,
            beatIntensity = beat
        )

        // 1. Primary iQOO 13 Hardware Trigger: App Notification Beat Mode
        if (config.notificationBeatMode) {
            val threshold = (config.beatTriggerThresholdPct / 100f).coerceIn(0.25f, 0.95f)
            val isRisingBeat = rawBeat >= threshold && (rawBeat >= prevBeatLevel * 0.92f || rawBass >= threshold)
            if (isRisingBeat) {
                val now = System.currentTimeMillis()
                val cooldown = config.beatCooldownMs.coerceIn(550, 3500).toLong()
                val prevMs = lastBeatPulseMs.get()
                if (now - prevMs >= cooldown && lastBeatPulseMs.compareAndSet(prevMs, now)) {
                    triggerNotificationBeatPulse(
                        rgbHex = rgbColor,
                        beatStrength = rawBeat,
                        forceTest = false
                    )
                }
            }
        }
        prevBeatLevel = prevBeatLevel * 0.65f + rawBeat * 0.35f

        // 2. Optional vivo_light_service Manager bridge (only if reflective light method exists)
        if (config.hardwareDynamicLightSync && lightManagerObj != null && cachedLightMethod != null) {
            val now = System.currentTimeMillis()
            val prevPush = lastHardwarePushMs.get()
            if (now - prevPush >= 50L && lastHardwarePushMs.compareAndSet(prevPush, now)) {
                pulseScope.launch {
                    pushToVivoLightService(rgbColor, config.brightness, beat)
                }
            }
        }
    }

    /**
     * Fires an asynchronous, silent, zero-vibration, auto-expiring notification pulse on
     * `CHANNEL_BEAT_PULSE`. Notice we intentionally do NOT set `.setSilent(true)` on individual
     * notifications while keeping the NotificationChannel silent & non-vibrating: this ensures
     * OriginOS / FuntouchOS registers the event to light the rear Dynamic Light without audio ducking.
     */
    fun triggerNotificationBeatPulse(
        rgbHex: Long = _telemetry.value.activeRgbHex,
        beatStrength: Float = 0.85f,
        forceTest: Boolean = false
    ): Boolean {
        if (!hasNotificationPermission()) {
            _telemetry.value = _telemetry.value.copy(notificationChannelReady = false)
            return false
        }
        ensureSilentBeatChannel()
        if (forceTest) {
            lastBeatPulseMs.set(System.currentTimeMillis())
        }

        val argbInt = (rgbHex and 0xFFFFFFFFL).toInt()
        val pct = (beatStrength * 100f).roundToInt().coerceIn(10, 100)
        val count = totalBeatPulses.incrementAndGet()
        val ts = System.currentTimeMillis()

        _telemetry.value = _telemetry.value.copy(
            notificationChannelReady = true,
            hardwareSyncActive = true,
            beatPulseCount = count,
            lastPulseTimestampMs = ts
        )

        synchronized(pulseLock) {
            activePulseJob?.cancel()
            activePulseJob = pulseScope.launch {
                runCatching {
                    notificationManager.cancel(BEAT_NOTIFICATION_ID)
                    delay(28L)

                    val title = if (forceTest) "iQOO 13 Halo Test Pulse" else "Monster Halo Beat Pulse"
                    val text = if (forceTest) {
                        "Rear Dynamic Light test pulse triggered silently"
                    } else {
                        "Beat #$count • Energy $pct% • Silent Hi-Res Sync"
                    }

                    val builder = NotificationCompat.Builder(appContext, CHANNEL_BEAT_PULSE)
                        .setSmallIcon(R.drawable.ic_viper_notification)
                        .setContentTitle(title)
                        .setContentText(text)
                        .setColor(argbInt)
                        .setSound(null)
                        .setVibrate(longArrayOf(0L))
                        .setOngoing(false)
                        .setAutoCancel(true)
                        .setOnlyAlertOnce(false)
                        .setTimeoutAfter(750L)
                        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                        .setCategory(NotificationCompat.CATEGORY_STATUS)
                        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

                    notificationManager.notify(BEAT_NOTIFICATION_ID, builder.build())
                }
            }
        }
        return true
    }

    /**
     * Cancels any queued beat pulse coroutine and immediately clears any transient beat notification.
     */
    fun cancelBeatNotification() {
        synchronized(pulseLock) {
            activePulseJob?.cancel()
            activePulseJob = null
        }
        runCatching { notificationManager.cancel(BEAT_NOTIFICATION_ID) }
    }

    private fun computeHaloColor(
        mode: HaloPatternMode,
        palette: HaloPalette,
        bass: Float,
        mid: Float,
        treble: Float,
        beat: Float,
        phase: Float
    ): Long {
        val colors = palette.colorsArgb
        if (colors.isEmpty()) return 0xFF00E676

        return when (mode) {
            HaloPatternMode.MONSTER_PULSE -> {
                val c0 = colors[0]
                val c1 = colors.getOrElse(1) { c0 }
                lerpArgb(c0, c1, beat)
            }
            HaloPatternMode.SPECTRUM_COMET -> {
                val pos = ((phase * 0.35f) % colors.size + colors.size) % colors.size
                val idx = pos.toInt() % colors.size
                val next = (idx + 1) % colors.size
                lerpArgb(colors[idx], colors[next], pos - idx)
            }
            HaloPatternMode.CYBER_WAVE -> {
                val t = (sin(phase.toDouble()).toFloat() * 0.5f + 0.5f) * 0.5f + mid * 0.5f
                lerpArgb(colors[0], colors.last(), t.coerceIn(0f, 1f))
            }
            HaloPatternMode.DUAL_SPLIT -> {
                val ratio = (treble / (bass + treble + 0.01f)).coerceIn(0f, 1f)
                lerpArgb(0xFFFF6D00, 0xFF00E5FF, ratio)
            }
            HaloPatternMode.FLUID_RAINBOW -> {
                val hue = ((phase * 28f + bass * 90f) % 360f + 360f) % 360f
                val argb = Color.HSVToColor(floatArrayOf(hue, 0.92f, (0.65f + beat * 0.35f).coerceIn(0f, 1f)))
                argb.toLong() and 0xFFFFFFFFL
            }
            HaloPatternMode.BEAT_STROBE -> {
                if (beat > 0.62f) 0xFFFFFFFF else lerpArgb(colors[0], colors.getOrElse(1) { colors[0] }, bass)
            }
        }
    }

    private fun lerpArgb(a: Long, b: Long, t: Float): Long {
        val clamped = t.coerceIn(0f, 1f)
        val rA = ((a shr 16) and 0xFF).toInt()
        val gA = ((a shr 8) and 0xFF).toInt()
        val bA = (a and 0xFF).toInt()
        val rB = ((b shr 16) and 0xFF).toInt()
        val gB = ((b shr 8) and 0xFF).toInt()
        val bB = (b and 0xFF).toInt()
        val r = (rA + (rB - rA) * clamped).toInt().coerceIn(0, 255)
        val g = (gA + (gB - gA) * clamped).toInt().coerceIn(0, 255)
        val bl = (bA + (bB - bA) * clamped).toInt().coerceIn(0, 255)
        return (0xFFL shl 24) or (r.toLong() shl 16) or (g.toLong() shl 8) or bl.toLong()
    }

    private fun pushToVivoLightService(argb: Long, brightnessPct: Int, beat: Float) {
        val mgr = lightManagerObj ?: return
        val method = cachedLightMethod ?: return
        runCatching {
            val rgbInt = (argb and 0x00FFFFFFL).toInt()
            val level = ((brightnessPct * (0.4f + beat * 0.6f)).toInt()).coerceIn(10, 100)
            method.invoke(mgr, rgbInt, level)
        }
    }

    fun updateSystemVisualizerStatus(attached: Boolean) {
        _telemetry.value = _telemetry.value.copy(systemVisualizerAttached = attached)
    }

    fun openIqooDynamicLightSettings(context: Context): String {
        val candidateIntents = listOf(
            Intent().setComponent(ComponentName("com.android.settings", "com.vivo.settings.vlight.VivoLightSettingsActivity")),
            Intent().setComponent(ComponentName("com.android.settings", "com.vivo.settings.ambientlight.AmbientLightActivity")),
            Intent().setComponent(ComponentName("com.android.settings", "com.vivo.settings.dynamiceffects.DynamicEffectsActivity")),
            Intent("com.vivo.settings.DYNAMIC_LIGHT_SETTINGS"),
            Intent("com.vivo.settings.AMBIENT_LIGHT_SETTINGS"),
            Intent(Settings.ACTION_DISPLAY_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )

        for (intent in candidateIntents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val launched = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (launched) {
                return if (intent.action == Settings.ACTION_DISPLAY_SETTINGS || intent.action == Settings.ACTION_SETTINGS) {
                    "Go to Dynamic Effects → Dynamic Light → Notifications → Notification Apps → Enable ViperFX EQ"
                } else {
                    "Opened iQOO Dynamic Light — enable ViperFX EQ under Notifications → Notification Apps"
                }
            }
        }
        return "Open Settings → Dynamic Effects → Dynamic Light → Notifications → Notification Apps → ViperFX EQ"
    }
}
