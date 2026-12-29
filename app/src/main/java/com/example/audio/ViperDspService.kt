package com.example.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.player.HybridPlaybackState
import com.example.audio.player.PlayerStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Keeps the process alive while the equalizer works in the background or the player is in use, and shows what is going
 * on in a notification. The work itself is done by the [AudioGraph]; it also decides when this service is needed.
 */
class ViperDspService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var graph: AudioGraph
    private var controls: MediaControls? = null
    private var observing = false
    private var shownTypes = 0

    /** What the user sees. Only a change of it leads to a new notification. */
    private data class Content(
        val player: HybridPlaybackState,
        val effectsOn: Boolean,
        val preset: String,
        val status: String,
        val equalizer: Boolean,
        val capture: Boolean
    )

    private val stopPausedPlayer = Runnable { if (!graph.player.state.value.isPlaying) graph.player.stop() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        graph = ViperEngineHolder.get(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android expects a notification for every start, even if there is nothing left to do.
        if (!goForeground(startsCapture = intent?.action == ACTION_CAPTURE)) return stopNow()
        when (intent?.action) {
            ACTION_STOP -> {
                graph.player.stop()
                graph.engine.stopAndResetToIdle()
                graph.scope.launch {
                    graph.controller.awaitLoaded()
                    graph.controller.stopAll()
                }
                return stopNow()
            }
            ACTION_CAPTURE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startCapture(intent)
            ACTION_TOGGLE_EFFECTS -> toggleEffects()
            ACTION_NEXT_PRESET -> graph.controller.nextPreset()
            ACTION_PREVIOUS -> graph.player.previous()
            ACTION_PLAY_PAUSE -> graph.player.togglePlay()
            ACTION_NEXT -> graph.player.next()
            ACTION_CLOSE_PLAYER -> graph.player.stop()
        }
        observe()
        // If Android ends the process because of low memory, the equalizer should come back.
        return if (isForeground && graph.controller.state.value.settings.backgroundEnabled) START_STICKY else START_NOT_STICKY
    }

    private fun toggleEffects() = graph.controller.run { setMaster(!state.value.settings.masterEnabled) }

    private fun stopNow(): Int {
        isForeground = false
        graph.engine.updateForegroundServiceStatus(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isForeground = false
        graph.engine.updateForegroundServiceStatus(false)
        handler.removeCallbacks(stopPausedPlayer)
        scope.cancel()
        controls?.release()
        controls = null
        super.onDestroy()
    }

    private fun observe() {
        if (observing) return
        observing = true
        scope.launch {
            combine(graph.controller.state, graph.player.state, graph.engine.diagnostics, graph.projection) { _, _, _, _ -> content() }
                .distinctUntilChanged()
                .collect(::show)
        }
    }

    private fun content(): Content {
        val s = graph.controller.state.value
        return Content(
            player = graph.player.state.value,
            effectsOn = s.settings.masterEnabled,
            preset = s.presetName + if (s.isPresetChanged) " (changed)" else "",
            status = graph.engine.diagnostics.value.statusMessage,
            equalizer = s.settings.backgroundEnabled && !s.stopped,
            capture = graph.projection.value != null
        )
    }

    private fun show(content: Content) {
        updateControls(content)
        if (!isForeground) return
        if (graph.controller.state.value.loaded && !graph.needsService) stopNow() else goForeground()
    }

    private fun updateControls(content: Content) {
        val state = content.player
        handler.removeCallbacks(stopPausedPlayer)
        if (state.status == PlayerStatus.PAUSED) handler.postDelayed(stopPausedPlayer, PAUSED_LIMIT_MS)
        if (state.isActive) {
            val media = controls ?: MediaControls(this, graph.player, openApp(), ::toggleEffects).also { controls = it }
            media.update(state, content.effectsOn)
        } else {
            controls?.release()
            controls = null
        }
    }

    /** Shows or updates the notification. False if Android does not allow the service at the moment. */
    private fun goForeground(startsCapture: Boolean = false): Boolean = runCatching {
        val content = content()
        val notification = if (content.player.isActive) playerNotification(content) else equalizerNotification(content)
        val types = types(content, startsCapture || content.capture)
        if (isForeground && types == shownTypes) getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification)
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(NOTIFICATION_ID, notification, types)
        else startForeground(NOTIFICATION_ID, notification)
        shownTypes = types
        isForeground = true
        graph.engine.updateForegroundServiceStatus(true)
    }.onFailure { Log.w(TAG, "Android refused the foreground service", it) }.isSuccess

    /** What the service does, in Android's terms. An equalizer plays nothing itself, so it is a special use. */
    private fun types(content: Content, capture: Boolean): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        val playing = content.player.isActive
        var types = 0
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        else {
            if (playing) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            if (content.equalizer || !playing && !capture) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        }
        if (capture) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        return types
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun startCapture(intent: Intent) {
        val app = intent.getStringExtra(EXTRA_PACKAGE)
        val permission = IntentCompat.getParcelableExtra(intent, EXTRA_PERMISSION, Intent::class.java)
        if (app == null || permission == null) return
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = runCatching { manager.getMediaProjection(intent.getIntExtra(EXTRA_RESULT, 0), permission) }.getOrNull()
        if (projection == null) graph.controller.message("Android did not allow the capture.") else graph.startCapture(app, projection)
    }

    // region Notification

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.service_notification_channel), NotificationManager.IMPORTANCE_LOW).apply {
            description = getString(R.string.service_notification_channel_description)
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun builder(): Notification.Builder {
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID)
        else Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return builder
            .setSmallIcon(R.drawable.ic_viper_notification)
            .setContentIntent(openApp())
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
    }

    private fun equalizerNotification(content: Content): Notification = builder()
        .setContentTitle(if (content.effectsOn) content.preset else getString(R.string.service_notification_off))
        .setContentText(content.status)
        .setStyle(Notification.BigTextStyle().bigText(content.status))
        .addAction(action(if (content.effectsOn) R.drawable.ic_effects_on else R.drawable.ic_effects_off, if (content.effectsOn) "Bypass" else "Turn on", ACTION_TOGGLE_EFFECTS))
        .addAction(action(R.drawable.ic_next, "Next preset", ACTION_NEXT_PRESET))
        .addAction(action(R.drawable.ic_stop, "Stop", ACTION_STOP))
        .build()

    private fun playerNotification(content: Content): Notification {
        val state = content.player
        val builder = builder()
            .setContentTitle(state.trackTitle)
            .setContentText(if (state.isCapture) MediaControls.subtitle(state) else state.track?.artist?.ifBlank { null } ?: content.preset)
            .setCategory(Notification.CATEGORY_TRANSPORT)
        val style = Notification.MediaStyle().setMediaSession(controls?.token)
        if (state.isLocalTrack) {
            builder.addAction(action(R.drawable.ic_previous, "Previous", ACTION_PREVIOUS))
            builder.addAction(playPause(state))
            builder.addAction(action(R.drawable.ic_next, "Next", ACTION_NEXT))
            style.setShowActionsInCompactView(0, 1, 2)
        } else {
            if (!state.isCapture) builder.addAction(playPause(state))
            style.setShowActionsInCompactView(0)
        }
        builder.addAction(action(R.drawable.ic_stop, "Stop playing", ACTION_CLOSE_PLAYER))
        return builder.setStyle(style).build()
    }

    private fun playPause(state: HybridPlaybackState) =
        if (state.isPlaying) action(R.drawable.ic_pause, "Pause", ACTION_PLAY_PAUSE) else action(R.drawable.ic_play, "Play", ACTION_PLAY_PAUSE)

    private fun action(@DrawableRes icon: Int, title: String, action: String): Notification.Action {
        val intent = Intent(this, ViperDspService::class.java).setAction(action)
        val pending = PendingIntent.getService(this, action.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(this, icon), title, pending).build()
    }

    private fun openApp(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    // endregion

    companion object {
        private const val TAG = "ViperDspService"
        private const val CHANNEL_ID = "viperfx_dsp_engine"
        private const val NOTIFICATION_ID = 4041
        private const val PAUSED_LIMIT_MS = 10 * 60_000L

        const val ACTION_START = "com.example.audio.ACTION_START"
        const val ACTION_STOP = "com.example.audio.ACTION_STOP"
        private const val ACTION_CAPTURE = "com.example.audio.ACTION_CAPTURE"
        private const val ACTION_TOGGLE_EFFECTS = "com.example.audio.ACTION_TOGGLE_EFFECTS"
        private const val ACTION_NEXT_PRESET = "com.example.audio.ACTION_NEXT_PRESET"
        private const val ACTION_PREVIOUS = "com.example.audio.ACTION_PREVIOUS"
        private const val ACTION_PLAY_PAUSE = "com.example.audio.ACTION_PLAY_PAUSE"
        private const val ACTION_NEXT = "com.example.audio.ACTION_NEXT"
        private const val ACTION_CLOSE_PLAYER = "com.example.audio.ACTION_CLOSE_PLAYER"

        private const val EXTRA_PACKAGE = "package"
        private const val EXTRA_RESULT = "result"
        private const val EXTRA_PERMISSION = "permission"

        /** True from the first notification until the service ends. */
        @Volatile
        private var isForeground = false

        /** Returns false if Android does not allow it, which can happen while the app is in the background. */
        fun start(context: Context): Boolean =
            isForeground || start(context, Intent(context, ViperDspService::class.java).setAction(ACTION_START))

        /** Android keeps no notification from the time before the user has allowed them. */
        fun showNotification(context: Context) {
            if (isForeground) runCatching { context.startService(Intent(context, ViperDspService::class.java).setAction(ACTION_START)) }
        }

        /** [result] and [permission] come from Android's question whether the app may capture sound. */
        fun startCapture(context: Context, packageName: String, result: Int, permission: Intent): Boolean = start(
            context,
            Intent(context, ViperDspService::class.java).setAction(ACTION_CAPTURE)
                .putExtra(EXTRA_PACKAGE, packageName).putExtra(EXTRA_RESULT, result).putExtra(EXTRA_PERMISSION, permission)
        )

        private fun start(context: Context, intent: Intent): Boolean = runCatching { ContextCompat.startForegroundService(context, intent) }
            .onFailure { Log.w(TAG, "Android does not allow the service now", it) }.isSuccess

        /** A service that is still starting has to show its notification first. It then notices that it is not needed. */
        fun stop(context: Context) {
            if (!isForeground) return
            isForeground = false
            context.stopService(Intent(context, ViperDspService::class.java))
        }
    }
}
