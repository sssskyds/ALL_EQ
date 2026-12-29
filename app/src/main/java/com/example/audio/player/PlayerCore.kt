package com.example.audio.player

import com.example.audio.DspPlan
import com.example.audio.PcmDspProcessor
import com.example.audio.dsp.DspSetup
import com.example.audio.dsp.StreamResampler
import com.example.model.DspConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class PlayerStatus { IDLE, PLAYING, PAUSED }

enum class RepeatMode(val label: String) { OFF("Repeat off"), ALL("Repeat all"), ONE("Repeat one") }

data class Track(val uri: String, val title: String, val artist: String = "")

data class HybridPlaybackState(
    val status: PlayerStatus = PlayerStatus.IDLE,
    /** Files that were opened together. They stay here after playback, so it can be started again. */
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val repeat: RepeatMode = RepeatMode.OFF,
    /** Name of the demo or the captured app, if that is what plays. */
    val special: String? = null,
    /** Package of the captured app. */
    val capturedApp: String? = null,
    /** Goes up whenever the position jumps. */
    val seeks: Int = 0,
    val durationMs: Long = 0,
    val audioSessionId: Int = 0,
    val activeSampleRateHz: Int = 0,
    val is32BitFloat: Boolean = true
) {
    val isPlaying: Boolean get() = status == PlayerStatus.PLAYING
    val isActive: Boolean get() = status != PlayerStatus.IDLE
    val isCapture: Boolean get() = capturedApp != null
    val track: Track? get() = if (special != null) null else queue.getOrNull(index)
    val isLocalTrack: Boolean get() = track != null
    val trackTitle: String get() = special ?: track?.title ?: ""
    val hasNext: Boolean get() = isLocalTrack && (index < queue.lastIndex || repeat == RepeatMode.ALL)

    /** For example "96 kHz, 32-bit float". */
    val formatLabel: String
        get() {
            if (activeSampleRateHz == 0) return ""
            val khz = if (activeSampleRateHz % 1000 == 0) "${activeSampleRateHz / 1000}" else String.format(Locale.US, "%.1f", activeSampleRateHz / 1000.0)
            return "$khz kHz, " + if (is32BitFloat) "32-bit float" else "16-bit"
        }
}

/**
 * Plays files, test sounds and captured audio through the app's own effects.
 *
 * Every playback has its own thread, which reads, processes and writes; nothing on it waits for the user interface.
 * The other functions may be called from any thread and return at once.
 */
class PlayerCore(
    private val processor: PcmDspProcessor,
    private val openTrack: (Track) -> PcmSource,
    /** Null if the phone does not offer this rate. */
    private val openSink: (sampleRate: Int, lowLatency: Boolean) -> PcmSink?,
    /** Loads an imported impulse response if the setup needs one that is not in memory yet. */
    private val loadImpulse: (DspSetup) -> Unit = {},
    /** Called on the audio thread. */
    private val onError: (String) -> Unit = {},
    private val onThreadStart: () -> Unit = {}
) {
    private val _state = MutableStateFlow(HybridPlaybackState())
    val state: StateFlow<HybridPlaybackState> = _state.asStateFlow()

    /** Position in the current file. */
    @Volatile
    var positionMs = 0L
        private set

    private val planner: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "ViperPlanner").apply { isDaemon = true } }
    private val setup = AtomicReference(DspSetup(DspConfig()))
    private val plan = AtomicReference<DspPlan?>()

    @Volatile
    private var session: Session? = null

    /** The last thread that was started. It may still be ending. */
    private var lastThread: Thread? = null

    @Volatile
    private var volume = 1f

    // region Commands

    /** Uses this sound from now on. Preparing it happens in the background; quick changes are combined. */
    fun setSetup(next: DspSetup) {
        if (setup.getAndSet(next) == next) return
        val rate = session?.sinkRate ?: 0
        if (rate > 0) runCatching { planner.execute { if (setup.get() === next) plan.set(prepare(next, rate)) } }
    }

    fun playTracks(tracks: List<Track>, index: Int = 0) {
        if (tracks.isEmpty()) return
        val at = index.coerceIn(0, tracks.lastIndex)
        start(Session(tracks, null, at, lowLatency = false)) {
            HybridPlaybackState(PlayerStatus.PLAYING, tracks, at, it.repeat)
        }
    }

    /**
     * Plays something that is not a file. A queue that was open before is kept for later. [open] may take as long as it
     * wants, but has to give up when its argument returns true.
     */
    fun playSpecial(name: String, capturedApp: String? = null, open: (isCancelled: () -> Boolean) -> PcmSource) {
        start(Session(emptyList(), open, 0, lowLatency = capturedApp != null)) {
            HybridPlaybackState(PlayerStatus.PLAYING, it.queue, it.index, it.repeat, name, capturedApp)
        }
    }

    private fun start(next: Session, state: (HybridPlaybackState) -> HybridPlaybackState): Unit = synchronized(this) {
        session?.quit()
        next.previous = lastThread
        lastThread = next
        session = next
        positionMs = 0
        _state.update(state)
        next.start()
    }

    fun pause() {
        val s = session ?: return
        // Pausing captured audio would make it lag behind for good.
        if (_state.value.isCapture) return stop()
        s.setPaused(true)
        updateIfCurrent(s) { if (it.isPlaying) it.copy(status = PlayerStatus.PAUSED) else it }
    }

    /** Continues, or plays the queue again after it has ended. */
    fun resume() {
        val s = session
        val state = _state.value
        if (s == null) return playTracks(state.queue, state.index)
        updateIfCurrent(s) { if (it.isActive) it.copy(status = PlayerStatus.PLAYING) else it }
        s.setPaused(false)
    }

    fun seekTo(ms: Long) {
        val s = session ?: return
        if (!_state.value.isLocalTrack) return
        s.seek(max(0, ms))
        _state.update { it.copy(seeks = it.seeks + 1) }
    }

    fun next() = skipBy(1)

    /** Back to the start of the file, or to the previous one if this one has just begun. */
    fun previous() {
        val state = _state.value
        if (positionMs > RESTART_AFTER_MS || state.index == 0 && state.repeat != RepeatMode.ALL) seekTo(0) else skipBy(-1)
    }

    private fun skipBy(step: Int) {
        val state = _state.value
        if (!state.isLocalTrack) return
        val next = state.index + step
        if (next in state.queue.indices) skipTo(next)
        else if (state.repeat == RepeatMode.ALL) skipTo((next + state.queue.size) % state.queue.size)
    }

    /** Plays this file of the queue, also when playback was paused or has ended. */
    fun skipTo(index: Int) {
        val state = _state.value
        if (index !in state.queue.indices) return
        val s = session
        if (s == null || state.special != null) return playTracks(state.queue, index)
        s.jump(index)
        updateIfCurrent(s) { it.copy(status = PlayerStatus.PLAYING, index = index) }
    }

    fun setRepeat(mode: RepeatMode) = _state.update { it.copy(repeat = mode) }

    /** Ends playback. The queue is kept unless [clear] is set. */
    fun stop(clear: Boolean = false): Unit = synchronized(this) {
        session?.quit()
        session = null
        positionMs = 0
        _state.update {
            if (clear) HybridPlaybackState(repeat = it.repeat)
            else HybridPlaybackState(queue = it.queue, index = it.index, repeat = it.repeat)
        }
    }

    /** Used to be quieter while another app says something short. */
    fun setVolume(value: Float) {
        volume = value
        session?.applyVolume()
    }

    fun release() {
        stop(clear = true)
        planner.shutdown()
    }

    // endregion

    private fun prepare(next: DspSetup, rate: Int): DspPlan {
        runCatching { loadImpulse(next) }
        return processor.prepare(next, rate)
    }

    /** The planner may still deliver a plan for the rate of the previous file. */
    private fun planFor(rate: Int): DspPlan =
        plan.get()?.takeIf { it.sampleRate == rate } ?: prepare(setup.get(), rate).also(plan::set)

    private fun updateIfCurrent(s: Session, change: (HybridPlaybackState) -> HybridPlaybackState) {
        _state.update { if (session === s) change(it) else it }
    }

    private enum class Next { END, JUMP, QUIT, FAILED }

    private inner class Session(
        private val tracks: List<Track>,
        private val special: ((() -> Boolean) -> PcmSource)?,
        private var index: Int,
        private val lowLatency: Boolean
    ) : Thread("ViperPlayer") {
        var previous: Thread? = null

        @Volatile
        var sinkRate = 0
            private set

        // Requests from other threads. All of them, and starting or pausing the sink, are guarded by the lock.
        private val lock = ReentrantLock()
        private val changed = lock.newCondition()
        private var quit = false
        private var paused = false
        private var seekMs = -1L
        private var jumpTo = -1

        @Volatile
        private var sink: PcmSink? = null
        private val buffer = FloatArray(CHUNK * 2)
        private var fadeIn = 0
        private var hasPlayed = false

        // The frame [baseFrame] of the output belongs to the position [baseMs] in the file.
        private var written = 0L
        private var baseFrame = 0L
        private var baseMs = 0L
        private var durationMs = 0L

        init {
            isDaemon = true
        }

        private inline fun request(change: () -> Unit) = lock.withLock {
            change()
            changed.signalAll()
        }

        fun quit() = request {
            quit = true
            runCatching { sink?.pause() }
        }

        /** Takes effect at once, not after the sound that is already buffered. */
        fun setPaused(value: Boolean) = request {
            paused = value
            if (value) runCatching { sink?.pause() }
        }

        fun seek(ms: Long) = request {
            seekMs = ms
            positionMs = ms
        }

        fun jump(to: Int) = request {
            jumpTo = to
            seekMs = -1
            paused = false
            positionMs = 0
        }

        fun applyVolume() {
            runCatching { sink?.setVolume(volume) }
        }

        private fun isQuit() = lock.withLock { quit }
        private fun wantsToGoOn() = lock.withLock { !quit && (jumpTo >= 0 || seekMs >= 0) }

        override fun run() {
            // The processor belongs to one thread at a time, and two sounds at once would be confusing.
            runCatching { previous?.join(3_000) }
            previous = null
            runCatching(onThreadStart)
            var failures = 0
            try {
                while (!isQuit()) {
                    hasPlayed = false
                    val result = runCatching { playOne() }.getOrElse {
                        if (!isQuit()) report(it)
                        Next.FAILED
                    }
                    if (result == Next.QUIT) return
                    if (result == Next.JUMP) {
                        failures = 0
                        continue
                    }
                    failures = if (result == Next.FAILED && !hasPlayed) failures + 1 else 0
                    // Files that cannot be played are skipped, but not in circles.
                    val next = if (special != null || failures >= tracks.size) null else following(result == Next.FAILED)
                    if (next != null) {
                        index = next
                        continue
                    }
                    if (result != Next.FAILED) runCatching { finishSound() }
                    // Somebody may go back during the last moments.
                    if (special != null || !wantsToGoOn()) return
                }
            } finally {
                lock.withLock {
                    runCatching { sink?.close() }
                    sink = null
                }
                synchronized(this@PlayerCore) {
                    if (session === this) {
                        session = null
                        positionMs = 0
                        _state.update { HybridPlaybackState(queue = it.queue, repeat = it.repeat) }
                    }
                }
            }
        }

        private fun report(error: Throwable) {
            val reason = (error as? PlaybackException)?.message
            val name = tracks.getOrNull(index)?.title
            onError(
                when {
                    name == null -> reason ?: "This sound cannot be played."
                    reason == null -> "\"$name\" cannot be played."
                    else -> "\"$name\" cannot be played. $reason"
                }
            )
        }

        private fun following(skipping: Boolean): Int? {
            val repeat = _state.value.repeat
            return when {
                repeat == RepeatMode.ONE && !skipping -> index
                index < tracks.lastIndex -> index + 1
                repeat == RepeatMode.OFF -> null
                else -> 0
            }
        }

        private fun playOne(): Next = (special?.invoke(::isQuit) ?: openTrack(tracks[index])).use { source ->
            // Opening can take long, for example if the file is in a cloud folder.
            if (isQuit()) return Next.QUIT
            useSink(source.sampleRate)
            baseFrame = written
            baseMs = 0
            durationMs = source.durationMs
            publish(source)
            val rate = sinkRate
            val resampler = if (source.sampleRate == rate) null else StreamResampler(source.sampleRate, rate)
            while (true) {
                handleRequests(source, resampler)?.let { return it }
                val n = source.read(buffer, CHUNK)
                when {
                    resampler == null -> output(buffer, n)
                    n < 0 -> resampler.drain().let { output(it, it.size / 2) }
                    n > 0 -> resampler.process(buffer, n).let { output(it, it.size / 2) }
                }
                if (n > 0) hasPlayed = true
                if (n < 0 && !wantsToGoOn()) return Next.END
            }
            @Suppress("UNREACHABLE_CODE")
            Next.END
        }

        private fun publish(source: PcmSource) = lock.withLock {
            val out = sink
            // Files can take long to open. If another one was chosen meanwhile, that one is shown already.
            if (jumpTo < 0 && out != null) updateIfCurrent(this) { s ->
                s.copy(
                    queue = if (special != null) s.queue else s.queue.mapIndexed { i, t ->
                        if (i == index) t.copy(title = source.title ?: t.title, artist = source.artist ?: t.artist) else t
                    },
                    index = if (special != null) s.index else index,
                    durationMs = durationMs,
                    audioSessionId = out.sessionId,
                    activeSampleRateHz = source.sampleRate,
                    is32BitFloat = out.isFloat
                )
            }
        }

        /** Handles pause, seek, jump and stop. Returns why the file has to end, or null to go on. */
        private fun handleRequests(source: PcmSource, resampler: StreamResampler?): Next? {
            while (true) {
                val target = lock.withLock {
                    if (quit) return Next.QUIT
                    if (jumpTo >= 0) {
                        index = jumpTo
                        jumpTo = -1
                        restartSink()
                        return Next.JUMP
                    }
                    if (seekMs < 0) {
                        if (!paused) return null
                        awaitRequest()
                    }
                    seekMs.also { seekMs = -1 }
                }
                if (target < 0) continue
                val ms = if (durationMs > 0) min(target, max(0, durationMs - 200)) else target
                source.seekTo(ms)
                resampler?.reset()
                lock.withLock { restartSink() }
                baseMs = ms
                showPosition(ms)
            }
        }

        /** For the time of a pause, with the exact position where the sound has stopped. The lock has to be held. */
        private fun awaitRequest() {
            sink?.let(::updatePosition)
            changed.await()
        }

        /** Drops the buffered sound, so that a jump is heard at once. */
        private fun restartSink() {
            sink?.let {
                it.pause()
                it.flush()
            }
            processor.resetStates()
            written = 0
            baseFrame = 0
            fadeIn = FADE_FRAMES
        }

        private fun useSink(sourceRate: Int) {
            val wanted = min(sourceRate, MAX_RATE)
            if (sink?.sampleRate == wanted) return
            if (written > 0) finishSound()
            openSinkAt(wanted)
            processor.resetStates()
            plan.set(prepare(setup.get(), sinkRate))
        }

        private fun openSinkAt(wanted: Int) {
            lock.withLock {
                runCatching { sink?.close() }
                sink = null
            }
            val rates = (listOf(wanted) + listOf(96_000, 48_000).filter { it < wanted || it == 48_000 }).distinct()
            val opened = rates.firstNotNullOfOrNull { openSink(it, lowLatency) } ?: throw PlaybackException("The phone's audio output is not available.")
            opened.setVolume(volume)
            sinkRate = opened.sampleRate
            written = 0
            baseFrame = 0
            fadeIn = FADE_FRAMES
            lock.withLock { sink = opened }
        }

        /** Processes and writes. A request ends it early; what was left is not needed then. */
        private fun output(data: FloatArray, frames: Int) {
            if (frames <= 0) return
            processor.process(data, frames, planFor(sinkRate))
            if (fadeIn > 0) {
                for (i in 0 until min(frames, fadeIn)) {
                    val gain = 1f - (fadeIn - i) / FADE_FRAMES.toFloat()
                    data[i * 2] *= gain
                    data[i * 2 + 1] *= gain
                }
                fadeIn = max(0, fadeIn - frames)
            }
            var done = 0
            var reopened = false
            while (done < frames) {
                val out = lock.withLock {
                    while (paused && !quit && seekMs < 0 && jumpTo < 0) awaitRequest()
                    if (quit || seekMs >= 0 || jumpTo >= 0) return
                    sink!!.also { it.play() }
                }
                val n = out.write(data, done, frames - done)
                if (n < 0) {
                    // Happens when the output device disappears. A new output usually works.
                    if (reopened) throw PlaybackException("The phone's audio output has stopped.")
                    reopened = true
                    val at = positionMs
                    val rate = sinkRate
                    openSinkAt(rate)
                    if (sinkRate != rate) throw PlaybackException("The phone's audio output has changed.")
                    baseMs = at
                    continue
                }
                done += n
                written += n
                updatePosition(out)
                if (n == 0) sleep(2)
            }
        }

        private fun updatePosition(out: PcmSink) {
            val ms = baseMs + max(0, out.playedFrames - baseFrame) * 1000 / out.sampleRate
            showPosition(if (durationMs > 0) min(ms, durationMs) else ms)
        }

        /** Whoever asked for a jump, or for another sound, has set the new position already. */
        private fun showPosition(ms: Long) = lock.withLock { if (!quit && seekMs < 0 && jumpTo < 0) positionMs = ms }

        /** Lets echoes end naturally and waits until everything has been heard, by playing silence meanwhile. */
        private fun finishSound() {
            var lastSound = written + processor.latencySamples
            val end = written + TAIL_SECONDS * sinkRate
            // On a busy phone the output can run dry. That does not mean that the echo is over.
            var echo = true
            while (!isQuit() && !wantsToGoOn() && (echo || (sink ?: return).playedFrames < lastSound)) {
                buffer.fill(0f)
                output(buffer, CHUNK)
                echo = written < end && buffer.any { abs(it) > 1e-4f }
                if (echo) lastSound = written
            }
        }
    }

    companion object {
        const val MAX_RATE = 192_000
        const val RESTART_AFTER_MS = 3_000
        private const val CHUNK = 1024
        private const val FADE_FRAMES = 480
        private const val TAIL_SECONDS = 4
    }
}
