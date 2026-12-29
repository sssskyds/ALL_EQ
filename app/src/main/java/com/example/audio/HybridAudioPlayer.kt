package com.example.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.example.audio.dsp.DspSetup
import com.example.audio.player.AudioTrackSink
import com.example.audio.player.DemoSource
import com.example.audio.player.FileSource
import com.example.audio.player.HybridPlaybackState
import com.example.audio.player.PcmSink
import com.example.audio.player.PcmSource
import com.example.audio.player.PlayerCore
import com.example.audio.player.PlayerStatus
import com.example.audio.player.RepeatMode
import com.example.audio.player.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The app's own player. It adds good manners towards other apps to [PlayerCore]: audio focus, and silence when
 * headphones are unplugged. Call it on the main thread.
 */
class HybridAudioPlayer(
    private val context: Context,
    openTrack: (Track) -> PcmSource = { FileSource(context, it.uri.toUri()) },
    openSink: (sampleRate: Int, lowLatency: Boolean) -> PcmSink? = { rate, lowLatency -> AudioTrackSink.open(rate, lowLatency) },
    loadImpulse: (PcmDspProcessor, DspSetup) -> Unit = { _, _ -> }
) {
    val processor = PcmDspProcessor()

    /** Problems, in words for the user. Called on the main thread. */
    var onError: (String) -> Unit = {}

    private val main = Handler(Looper.getMainLooper())
    private val core = PlayerCore(
        processor, openTrack, openSink,
        loadImpulse = { loadImpulse(processor, it) },
        onError = { text -> main.post { onError(text) } },
        onThreadStart = { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
    )
    val state: StateFlow<HybridPlaybackState> get() = core.state
    val positionMs: Long get() = core.positionMs

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var hasFocus = false
    private var resumeOnGain = false
    private var listeningForNoise = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                core.setVolume(1f)
                if (resumeOnGain) core.resume()
                resumeOnGain = false
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> core.setVolume(DUCKED)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnGain = resumeOnGain || state.value.isPlaying
                core.pause()
            }
            AudioManager.AUDIOFOCUS_LOSS -> pause()
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pause()
        }
    }

    init {
        scope.launch {
            core.state.map { it.status to it.isCapture }.distinctUntilChanged().collect { (status, capture) ->
                listenForNoise(status == PlayerStatus.PLAYING && !capture)
                if (status == PlayerStatus.IDLE) {
                    resumeOnGain = false
                    abandonFocus()
                }
            }
        }
    }

    fun setSetup(setup: DspSetup) = core.setSetup(setup)

    fun playFiles(tracks: List<Track>, index: Int = 0) = withFocus { core.playTracks(tracks, index) }

    fun playDemo(sampleRate: Int) = withFocus { core.playSpecial(DEMO_NAME) { DemoSource(sampleRate) } }

    /** Captured sound belongs to another app, which has the focus already. */
    fun playCapture(appName: String, packageName: String, open: (isCancelled: () -> Boolean) -> PcmSource) {
        abandonFocus()
        core.setVolume(1f)
        core.playSpecial(appName, packageName, open)
    }

    fun play() {
        if (state.value.isActive || state.value.queue.isNotEmpty()) withFocus(core::resume)
    }

    fun pause() {
        resumeOnGain = false
        core.pause()
        abandonFocus()
    }

    fun togglePlay() = if (state.value.isPlaying) pause() else play()
    fun next() = withFocus(core::next)
    fun previous() = withFocus(core::previous)
    fun skipTo(index: Int) = withFocus { core.skipTo(index) }
    fun seekTo(ms: Long) = core.seekTo(ms)
    fun setRepeat(mode: RepeatMode) = core.setRepeat(mode)

    /** [clear] also forgets the files. */
    fun stop(clear: Boolean = false) = core.stop(clear)

    private fun withFocus(play: () -> Unit) {
        if (!requestFocus()) return onError("Another app needs the sound right now.")
        core.setVolume(1f)
        resumeOnGain = false
        play()
    }

    @Suppress("DEPRECATION")
    private fun requestFocus(): Boolean {
        if (hasFocus) return true
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(OutputMonitor.MUSIC)
                .setOnAudioFocusChangeListener(focusListener, main)
                .build()
            focusRequest = request
            audioManager.requestAudioFocus(request)
        } else audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        hasFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasFocus
    }

    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        if (!hasFocus) return
        hasFocus = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) focusRequest?.let(audioManager::abandonAudioFocusRequest)
        else audioManager.abandonAudioFocus(focusListener)
    }

    private fun listenForNoise(listen: Boolean) {
        if (listen == listeningForNoise) return
        listeningForNoise = listen
        if (listen) {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            ContextCompat.registerReceiver(context, noisyReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } else context.unregisterReceiver(noisyReceiver)
    }

    companion object {
        const val DEMO_NAME = "Demo music"
        private const val DUCKED = 0.25f
    }
}
