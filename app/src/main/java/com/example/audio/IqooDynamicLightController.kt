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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Dedicated controller for the iQOO 13 Dynamic Light (Monster Halo RGB) music visualizer.
 *
 * Implements a glitch-free, non-root iQOO 13 strategy:
 * 1) **App Notification Beat Mode (Primary Hardware Trigger for iQOO 13)**:
 *    Posts silent, non-vibrating, zero-ducking transient notifications on a dedicated
 *    `IMPORTANCE_DEFAULT` NotificationChannel (`viperfx_iqoo_halo_beat_pulse`) timed to prominent
 *    music beats. When the user enables ViperFX EQ under
 *    `Settings -> Dynamic Effects -> Dynamic Light -> Notifications -> Notification Apps`,
 *    each beat pulse lights up the rear Monster Halo RGB ring without disturbing audio playback.
 * 2) **60-FPS On-Screen Monster Halo Visualizer Telemetry**:
 *    Computes live Bass/Mid/Treble energy and RGB palette transitions for the in-app Halo canvas.
 * 3) **Optional Legacy `vivo_light_service` Binder Bridge & 1-Tap iQOO Dynamic Light Settings Deep-Link**.
 */
class IqooDynamicLightController(private val appContext: Context) {

    companion object {
        const val CHANNEL_BEAT_PULSE = "viperfx_iqoo_halo_beat_pulse"
        private const val BEAT_NOTIFICATION_ID = 4099
    }

    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private val pulseScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var lightServiceBinder: IBinder? = null
    private var lightManagerObj: Any? = null
    private var lastHardwarePushMs: Long = 0L
    private var animationTick: Float = 0f

    private val lastBeatPulseMs = AtomicLong(0L)
    private val totalBeatPulses = AtomicInteger(0)
    private var prevBeatLevel: Float = 0f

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
            model.contains("I2401", ignoreCase = true) || // iQOO 13 Global / India
            model.contains("V2408A", ignoreCase = true)   // iQOO 13 CN

        // Safely probe vivo_light_service Binder via reflection (optional fallback)
        val binder = runCatching {
            val smClass = Class.forName("android.os.ServiceManager")
            val getService = smClass.getMethod("getService", String::class.java)
            getService.invoke(null, "vivo_light_service") as? IBinder
        }.getOrNull()

        val sysObj = runCatching {
            appContext.getSystemService("vivo_light_service")
        }.getOrNull()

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
     *
     * Never blocks the audio thread or causes playback glitches.
     */
    fun onAudioFrame(analysis: AudioFrameAnalysis, config: HaloRgbConfig) {
        if (!config.enabled) {
            prevBeatLevel = 0f
            _telemetry.value = _telemetry.value.copy(
                bassEnergy = 0f,
                midEnergy = 0f,
                trebleEnergy = 0f,
                beatIntensity = 0f
            )
            return
        }

        val sens = (config.sensitivity / 50f).coerceIn(0.35f, 2.2f)
        val bass = (analysis.bassEnergy * sens).coerceIn(0f, 1f)
        val mid = (analysis.midEnergy * sens).coerceIn(0f, 1f)
        val treble = (analysis.trebleEnergy * sens).coerceIn(0f, 1f)
        val beat = (analysis.beatIntensity * sens).coerceIn(0f, 1f)

        animationTick += 0.06f + beat * 0.14f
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
            val isRisingBeat = beat >= threshold && (beat >= prevBeatLevel * 0.92f || bass >= threshold)
            if (isRisingBeat) {
                val now = System.currentTimeMillis()
                val cooldown = config.beatCooldownMs.coerceIn(550, 3500).toLong()
                val prevMs = lastBeatPulseMs.get()
                if (now - prevMs >= cooldown && lastBeatPulseMs.compareAndSet(prevMs, now)) {
                    triggerNotificationBeatPulse(
                        rgbHex = rgbColor,
                        beatStrength = beat,
                        forceTest = false
                    )
                }
            }
        }
        prevBeatLevel = prevBeatLevel * 0.65f + beat * 0.35f

        // 2. Optional legacy vivo_light_service Binder bridge (if explicitly enabled by user)
        if (config.hardwareDynamicLightSync && (lightManagerObj != null || lightServiceBinder != null)) {
            val now = System.currentTimeMillis()
            if (now - lastHardwarePushMs >= 50L) {
                lastHardwarePushMs = now
                pulseScope.launch {
                    pushToVivoLightService(rgbColor, config.brightness, beat)
                }
            }
        }
    }

    /**
     * Fires an asynchronous, completely silent, zero-vibration, auto-expiring notification pulse
     * on `CHANNEL_BEAT_PULSE`. Because iQOO 13's Dynamic Light App Notification mode watches for
     * incoming notifications from selected apps, cancelling & re-posting triggers the rear Halo LED
     * cleanly on beats without interrupting or ducking music audio.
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

        pulseScope.launch {
            runCatching {
                // Clear previous transient pulse briefly so iQOO 13 registers a fresh notification event
                notificationManager.cancel(BEAT_NOTIFICATION_ID)
                delay(28L)

                val title = if (forceTest) "iQOO 13 Halo Test Pulse" else "Monster Halo Beat Pulse"
                val text = if (forceTest) {
                    "Rear Dynamic Light test pulse triggered silently"
                } else {
                    "Beat #$count • Energy $pct% • Silent Hi-Res Sync"
                }

                val builder = NotificationCompat.Builder(appContext, CHANNEL_BEAT_PULSE)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setColor(argbInt)
                    .setSilent(true)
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
        return true
    }

    /**
     * Immediately clears any transient beat pulse notification when playback stops.
     */
    fun cancelBeatNotification() {
        pulseScope.launch {
            runCatching { notificationManager.cancel(BEAT_NOTIFICATION_ID) }
        }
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
        runCatching {
            val rgbInt = (argb and 0x00FFFFFFL).toInt()
            val methods = mgr.javaClass.methods
            val setLightMethod = methods.firstOrNull { m ->
                (m.name.contains("startLight", ignoreCase = true) || m.name.contains("setLight", ignoreCase = true)) &&
                    m.parameterTypes.size == 2 &&
                    m.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    m.parameterTypes[1] == Int::class.javaPrimitiveType
            }
            if (setLightMethod != null) {
                val level = ((brightnessPct * (0.4f + beat * 0.6f)).toInt()).coerceIn(10, 100)
                setLightMethod.invoke(mgr, rgbInt, level)
            }
        }
    }

    fun updateSystemVisualizerStatus(attached: Boolean) {
        _telemetry.value = _telemetry.value.copy(systemVisualizerAttached = attached)
    }

    /**
     * Opens iQOO 13's native Dynamic Light settings menu so the user can add ViperFX EQ under
     * Dynamic Light -> Notifications -> Notification Apps.
     */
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
