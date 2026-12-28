package com.example.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.audiofx.AudioEffect
import android.os.Process
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.audio.hal.AndroidHalChainFactory
import com.example.audio.hal.HalChainFactory
import com.example.audio.hal.HalDirector
import com.example.audio.hal.SystemSound
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Changes the sound of other apps with Android's audio effects. This class listens to Android and reports the state;
 * [HalDirector] decides what is attached where. Effects are only touched on one background thread, because creating
 * one can take a while.
 */
class ViperAudioEngine(
    private val appContext: Context,
    factory: HalChainFactory = AndroidHalChainFactory(),
    private val worker: ScheduledExecutorService = defaultWorker()
) {
    private val _diagnostics = MutableStateFlow(EngineDiagnostics())
    val diagnostics: StateFlow<EngineDiagnostics> = _diagnostics.asStateFlow()

    private val _output = MutableStateFlow(AudioOutput())
    val output: StateFlow<AudioOutput> = _output.asStateFlow()

    private val _announcedApps = MutableStateFlow<List<String>>(emptyList())

    /** Packages with an open audio session, the most recent one last. */
    val announcedApps: StateFlow<List<String>> = _announcedApps.asStateFlow()

    private val director = HalDirector(
        factory = factory,
        later = { delay, work -> post(delay, work) },
        onStatus = { status -> _diagnostics.update { it.copy(hal = status) } }
    )
    private val monitor = OutputMonitor(appContext) { output ->
        _output.value = output
        _diagnostics.update { it.copy(output = output) }
        post { director.setOutput(output.sampleRate, output.isHeadphones) }
    }
    private val nextSound = AtomicReference<SystemSound?>()
    private var listening = false
    private val names = HashMap<String, String>()

    private val sessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // Any app can send this, so nothing in it is trusted beyond a session number and a name.
            val action = intent?.action ?: return
            val session = runCatching { intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0) }.getOrDefault(0)
            val app = runCatching { intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) }.getOrNull()?.takeIf(::isPackageName)
            if (session <= 0 || app == appContext.packageName) return
            when (action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> openSession(session, app)
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> post { director.closeSession(session); publishApps() }
            }
        }
    }

    /** Follows the output and the music apps, without changing any sound yet. */
    fun listen() {
        if (listening) return
        listening = true
        val filter = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        runCatching { ContextCompat.registerReceiver(appContext, sessionReceiver, filter, ContextCompat.RECEIVER_EXPORTED) }
        monitor.start()
    }

    /** Starts or restarts the engine. Safe to call at any time. */
    fun start() {
        listen()
        _diagnostics.update { it.copy(running = true) }
        post { director.start() }
    }

    /** Releases all effects. The engine keeps noting which apps play, so [start] finds them again. */
    fun stopAndResetToIdle() {
        _diagnostics.update { it.copy(running = false, localPcmActive = false, localPcmFormat = "", capturedApp = null) }
        post {
            director.stop()
            director.setOwnPlayerActive(false)
            director.setCapture(null, mute = false)
        }
    }

    /** Uses this sound from now on. Calls in quick succession, as from a slider, are combined. */
    fun setSound(sound: SystemSound) {
        _diagnostics.update { it.copy(processing = sound.enabled) }
        if (nextSound.getAndSet(sound) == null) post { nextSound.getAndSet(null)?.let(director::setSound) }
    }

    fun refreshOutput() = monitor.refresh()

    fun updateForegroundServiceStatus(running: Boolean) = _diagnostics.update { it.copy(foregroundServiceRunning = running) }

    /** The app's own player has its own signal chain; the effect for all apps has to pause meanwhile. */
    fun setLocalPcmBusActive(active: Boolean, sessionId: Int = 0, bitrateLabel: String = "") {
        _diagnostics.update {
            it.copy(localPcmActive = active, localPcmSession = if (active) sessionId else 0, localPcmFormat = if (active) bitrateLabel else "")
        }
        post { director.setOwnPlayerActive(active) }
    }

    /** While [packageName] is captured and processed inside this app, it gets no other effect. [mute] silences the original. */
    fun setCapture(packageName: String?, mute: Boolean = false) {
        _diagnostics.update { it.copy(capturedApp = packageName) }
        post { director.setCapture(packageName, mute) }
    }

    /** For apps that open the equalizer from their own menu and tell their session that way. */
    fun openSession(session: Int, packageName: String?) {
        if (session <= 0 || packageName == appContext.packageName) return
        post {
            // The names come first, so that nobody sees a session without one.
            val app = packageName?.takeIf(::isPackageName)
            if (app != null) _diagnostics.update { it.copy(appNames = it.appNames + namesOf(listOf(app))) }
            director.openSession(session, app)
            publishApps()
        }
    }

    fun destroy() {
        if (listening) {
            listening = false
            runCatching { appContext.unregisterReceiver(sessionReceiver) }
            monitor.stop()
        }
        post { director.stop() }
        runCatching { worker.shutdown() }
    }

    private fun publishApps() {
        _announcedApps.value = director.announcedPackages()
    }

    private fun post(delayMs: Long = 0, work: () -> Unit) {
        val guarded = Runnable { runCatching(work).onFailure { Log.w(TAG, "Audio effect call failed", it) } }
        // After destroy() the worker refuses; there is nothing left to do then.
        runCatching {
            if (delayMs <= 0) worker.execute(guarded) else worker.schedule(guarded, delayMs, TimeUnit.MILLISECONDS)
        }
    }

    /** Runs on the worker thread only. */
    private fun namesOf(packages: List<String>): Map<String, String> = packages.associateWith { app ->
        names.getOrPut(app) {
            runCatching {
                val manager = appContext.packageManager
                manager.getApplicationLabel(manager.getApplicationInfo(app, 0)).toString()
            }.getOrDefault(app.substringAfterLast('.'))
        }
    }

    companion object {
        private const val TAG = "ViperAudioEngine"
        private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")

        fun isPackageName(text: String): Boolean = text.length <= 223 && PACKAGE_NAME.matches(text)

        private fun defaultWorker(): ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { work ->
            Thread({
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
                work.run()
            }, "ViperAudioFx").apply { isDaemon = true }
        }
    }
}
