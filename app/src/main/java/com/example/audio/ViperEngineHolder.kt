package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.example.audio.dsp.DspSetup
import com.example.audio.player.CaptureSource
import com.example.data.DspRepository
import com.example.data.FileImportHelper
import com.example.data.ImpulseStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The screen, the service, the Quick Settings tile and the boot receiver all use the same [AudioGraph]. */
object ViperEngineHolder {
    // It keeps the application, which lives as long as the process anyway, never a screen.
    @SuppressLint("StaticFieldLeak")
    private var graph: AudioGraph? = null

    fun get(context: Context): AudioGraph = synchronized(this) {
        graph ?: AudioGraph(context.applicationContext).also { graph = it }
    }

    fun getEngine(context: Context): ViperAudioEngine = get(context).engine
}

/** The parts that exist once per process, and how they work together. Runs on the main thread. */
class AudioGraph(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val impulses: ImpulseStore = FileImportHelper.impulseStore(context)
    val controller = DspController(DspRepository(context), scope)
    val engine = ViperAudioEngine(context)
    val player = HybridAudioPlayer(context, loadImpulse = ::loadImpulse)

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val _projection = MutableStateFlow<MediaProjection?>(null)

    /** Android's permission to capture, while it is in use. */
    val projection: StateFlow<MediaProjection?> = _projection.asStateFlow()
    private val missingImpulses = HashSet<String>()

    /** Whether anything has to go on while the app is not on the screen. */
    val needsService: Boolean
        get() {
            val s = controller.state.value
            return s.loaded && (player.state.value.isActive || s.settings.backgroundEnabled && !s.stopped)
        }

    init {
        player.onError = { controller.message(it) }
        engine.listen()
        scope.launch { engine.output.collect(controller::onOutput) }
        scope.launch { engine.announcedApps.collect(controller::onApps) }
        scope.launch {
            player.state.map { it.isActive to it.capturedApp }.distinctUntilChanged().collect { (active, captured) ->
                controller.onPlayer(active, captured)
                if (captured == null) endCapture()
            }
        }
        scope.launch {
            // While it is paused, other apps can be heard and get their effect back.
            player.state.distinctUntilChanged { a, b -> a.isPlaying == b.isPlaying && a.formatLabel == b.formatLabel && a.isCapture == b.isCapture }.collect {
                engine.setLocalPcmBusActive(it.isPlaying && !it.isCapture, it.audioSessionId, it.formatLabel)
            }
        }
        scope.launch {
            controller.state.filter { it.loaded }.collect { s ->
                player.setSetup(s.heard)
                engine.setSound(s.systemSound)
            }
        }
        scope.launch {
            controller.state.filter { it.loaded }.map { it.stopped }.distinctUntilChanged().collect { stopped ->
                if (stopped) engine.stopAndResetToIdle() else engine.start()
            }
        }
        scope.launch {
            combine(controller.state, player.state) { _, _ -> needsService }.distinctUntilChanged().collect { updateService() }
        }
        controller.load()
        scope.launch {
            controller.awaitLoaded()
            val used = controller.state.value.stored.customConvolvers
            if (controller.canSave) launch(Dispatchers.IO) { impulses.removeUnused(used) }
        }
    }

    /**
     * Starts or stops the service as needed. Android may refuse to start it while the app is in the background, so
     * this is called again when the app comes to the screen.
     */
    fun updateService() {
        if (needsService) ViperDspService.start(context) else ViperDspService.stop(context)
    }

    /** The power switch for places outside of the app, where nothing may be left behind when it is off. */
    fun togglePower() {
        scope.launch {
            controller.awaitLoaded()
            if (controller.state.value.settings.masterEnabled) controller.stopAll()
            else {
                controller.changeSettings { it.copy(masterEnabled = true, backgroundEnabled = true) }
                updateService()
            }
        }
    }

    /** Runs on an audio thread. */
    private fun loadImpulse(processor: PcmDspProcessor, setup: DspSetup) {
        val preset = setup.convolver?.takeIf { it.isCustom && !processor.hasImpulse(it.id) } ?: return
        val data = impulses.load(preset)
        if (data != null) processor.loadImpulse(data)
        else if (missingImpulses.add(preset.id)) controller.message("The file of \"${preset.name}\" is missing. Import it again.")
    }

    // region Capture

    @RequiresApi(Build.VERSION_CODES.Q)
    fun startCapture(packageName: String, permission: MediaProjection) {
        val app = runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.getOrNull()
        if (app == null) {
            permission.stop()
            return
        }
        // This comes first, because Android takes the permission away as soon as the service does not name this purpose.
        val previous = _projection.getAndUpdate { permission }
        runCatching { previous?.stop() }
        val name = context.packageManager.getApplicationLabel(app).toString()
        permission.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (projection.value === permission) player.stop()
            }
        }, Handler(Looper.getMainLooper()))
        engine.setCapture(packageName)
        player.playCapture(name, packageName) { isCancelled ->
            CaptureSource(permission, app.uid, name, { muteOriginal(packageName) }, audioManager::isMusicActive, isCancelled)
        }
    }

    /** Runs on the player's thread, because attaching the effect takes a moment. */
    private fun muteOriginal(packageName: String): Boolean {
        engine.setCapture(packageName, mute = true)
        val end = SystemClock.elapsedRealtime() + MUTE_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < end && projection.value != null) {
            val sessions = engine.diagnostics.value.hal.sessions
            if (sessions.any { it.isMuted && it.hasControl && it.packageName == packageName }) return true
            Thread.sleep(10)
        }
        return false
    }

    private fun endCapture() {
        val p = _projection.getAndUpdate { null } ?: return
        engine.setCapture(null)
        runCatching { p.stop() }
    }

    // endregion

    private companion object {
        const val MUTE_TIMEOUT_MS = 6_000
    }
}
