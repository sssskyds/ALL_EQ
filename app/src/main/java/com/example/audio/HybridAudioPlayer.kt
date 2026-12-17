package com.example.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Process
import androidx.core.content.ContextCompat
import com.example.model.DspConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.asCoroutineDispatcher
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

data class HybridPlaybackState(
    val isPlaying: Boolean = false,
    val isLocalTrack: Boolean = false,
    val trackTitle: String = "Hi-Res Studio Audition Synth",
    val audioSessionId: Int = 0,
    val activeSampleRateHz: Int = 96_000,
    val is32BitFloat: Boolean = true,
    val bitrateDisplay: String = "96 kHz • 32-bit Float • 6.14 Mbps"
)

/**
 * Glitch-free Hi-Res 32-bit Floating-Point Hybrid Audio Player.
 *
 * - Dedicated real-time `Process.THREAD_PRIORITY_URGENT_AUDIO` thread
 * - 32-bit IEEE Float (`ENCODING_PCM_FLOAT`) output up to 192 kHz
 * - Lock-free `AudioTrack.write` path so UI `stop()` NEVER stalls or deadlocks
 * - Lazy AudioTrack reconfiguration on `MediaCodec.INFO_OUTPUT_FORMAT_CHANGED` for SBR/HE-AAC & multichannel streams
 * - Full Android AudioFocus (Pause/Duck) + `ACTION_AUDIO_BECOMING_NOISY` headphone-unplug pause
 */
class HybridAudioPlayer(context: Context? = null) {

    @Volatile
    private var appContext: Context? = context?.applicationContext

    private val audioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            runnable.run()
        }.apply { name = "ViperHiResAudioThread" }
    }
    private val audioDispatcher = audioExecutor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + audioDispatcher)

    @Volatile
    private var playbackJob: Job? = null

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var stopRequested: Boolean = false

    @Volatile
    private var focusDuckScale: Float = 1f

    @Volatile
    private var activeOnStoppedCallback: (() -> Unit)? = null

    private var workFloatBuf = FloatArray(8192)
    private var fallbackShortBuf = ShortArray(8192)

    val pcmProcessor = PcmDspProcessor()

    @Volatile
    private var latestConfig: DspConfig = DspConfig()

    @Volatile
    private var latestDdcCurve10: List<Float>? = null

    @Volatile
    private var latestIsSpeakerRoute: Boolean = false

    private val _playbackState = MutableStateFlow(HybridPlaybackState())
    val playbackState: StateFlow<HybridPlaybackState> = _playbackState.asStateFlow()

    private val _analysis = MutableStateFlow(
        AudioFrameAnalysis(List(32) { 0f }, 0f, 0f, 0f, 0f)
    )
    val analysis: StateFlow<AudioFrameAnalysis> = _analysis.asStateFlow()

    private var focusRequest: AudioFocusRequest? = null
    private var noisyReceiverRegistered = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> focusDuckScale = 1f
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> focusDuckScale = 0.25f
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                val cb = activeOnStoppedCallback
                stop { cb?.invoke() }
            }
        }
    }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && _playbackState.value.isPlaying) {
                val cb = activeOnStoppedCallback
                stop { cb?.invoke() }
            }
        }
    }

    fun attachContext(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
        }
    }

    fun updateConfig(
        config: DspConfig,
        ddcCurve10: List<Float>? = latestDdcCurve10,
        isSpeakerRoute: Boolean = latestIsSpeakerRoute
    ) {
        latestConfig = config
        latestDdcCurve10 = ddcCurve10
        latestIsSpeakerRoute = isSpeakerRoute
    }

    fun toggleAuditionSynth(
        onSessionReady: (sessionId: Int, bitrateDisplay: String) -> Unit,
        onStopped: () -> Unit
    ) {
        val state = _playbackState.value
        if (state.isPlaying && !state.isLocalTrack) {
            stop(onStopped)
        } else {
            startSynth(onSessionReady, onStopped)
        }
    }

    fun playLocalTrack(
        context: Context,
        uri: Uri,
        title: String,
        onSessionReady: (sessionId: Int, bitrateDisplay: String) -> Unit,
        onError: (String) -> Unit,
        onStopped: () -> Unit = {}
    ) {
        attachContext(context)
        stop()
        val ctx = context.applicationContext
        activeOnStoppedCallback = onStopped
        focusDuckScale = 1f
        stopRequested = false

        if (!requestAudioFocus(ctx)) {
            onError("Audio focus denied by system")
            return
        }
        registerNoisyReceiver(ctx)

        _playbackState.value = HybridPlaybackState(
            isPlaying = true,
            isLocalTrack = true,
            trackTitle = title,
            audioSessionId = 0
        )

        playbackJob = scope.launch {
            var extractor: MediaExtractor? = null
            var codec: MediaCodec? = null
            var track: AudioTrack? = null
            var isFloatTrack = true
            try {
                pcmProcessor.resetStates()
                extractor = MediaExtractor().apply { setDataSource(ctx, uri, null) }
                var audioTrackIndex = -1
                var format: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val tf = extractor.getTrackFormat(i)
                    val mime = tf.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) {
                        audioTrackIndex = i
                        format = tf
                        break
                    }
                }
                if (audioTrackIndex < 0 || format == null) {
                    onError("Selected file does not contain a playable audio track")
                    stopPlaybackFromAudioThread(track)
                    onStopped()
                    return@launch
                }

                extractor.selectTrack(audioTrackIndex)
                val mime = format.getString(MediaFormat.KEY_MIME)!!
                var currentSampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 192_000)
                } else 48_000
                var currentChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                } else 2

                codec = createConfiguredDecoder(mime, format)

                val bufferInfo = MediaCodec.BufferInfo()
                var decoderEncoding = AudioFormat.ENCODING_PCM_16BIT
                var inputEosSent = false

                fun ensureTrackForRate(rateHz: Int): Boolean {
                    if (track != null && track!!.sampleRate == rateHz) return true
                    releaseTrackQuietly(track)
                    val (newTrack, newIsFloat) = buildHiResAudioTrack(rateHz)
                    if (newTrack == null) return false
                    track = newTrack
                    isFloatTrack = newIsFloat
                    activeTrack = newTrack
                    newTrack.play()
                    val sessionId = newTrack.audioSessionId
                    val bitrateText = formatBitrateDisplay(newTrack.sampleRate, isFloatTrack)
                    _playbackState.value = _playbackState.value.copy(
                        audioSessionId = sessionId,
                        activeSampleRateHz = newTrack.sampleRate,
                        is32BitFloat = isFloatTrack,
                        bitrateDisplay = bitrateText
                    )
                    onSessionReady(sessionId, bitrateText)
                    return true
                }

                while (isActive && !stopRequested && _playbackState.value.isPlaying) {
                    if (!inputEosSent) {
                        val inIdx = codec.dequeueInputBuffer(8_000)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                val sampleSize = extractor.readSampleData(inBuf, 0)
                                if (sampleSize < 0) {
                                    codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputEosSent = true
                                } else {
                                    codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                    extractor.advance()
                                }
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 8_000)
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val outFmt = codec.outputFormat
                        decoderEncoding = if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        } else AudioFormat.ENCODING_PCM_16BIT
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            currentSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 192_000)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            currentChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                        if (!ensureTrackForRate(currentSampleRate)) {
                            onError("Unable to initialize Hi-Res AudioTrack")
                            break
                        }
                    } else if (outIdx >= 0) {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            if (track == null && !ensureTrackForRate(currentSampleRate)) {
                                codec.releaseOutputBuffer(outIdx, false)
                                onError("Unable to initialize Hi-Res AudioTrack")
                                break
                            }
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            outBuf.order(ByteOrder.LITTLE_ENDIAN)

                            val frames = decodePcmToStereoFloat(outBuf, decoderEncoding, currentChannels)
                            val curTrack = track
                            if (frames > 0 && curTrack != null) {
                                val duck = focusDuckScale
                                if (duck < 0.99f) {
                                    val n = frames * 2
                                    for (i in 0 until n) workFloatBuf[i] *= duck
                                }
                                val stats = pcmProcessor.processStereoFloat(
                                    pcm = workFloatBuf,
                                    frames = frames,
                                    sampleRate = curTrack.sampleRate,
                                    config = latestConfig,
                                    ddcCurve10 = latestDdcCurve10,
                                    isSpeakerRoute = latestIsSpeakerRoute
                                )
                                if (stats != null) _analysis.value = stats
                                val written = writeToTrack(curTrack, isFloatTrack, workFloatBuf, frames * 2)
                                if (written < 0) {
                                    codec.releaseOutputBuffer(outIdx, false)
                                    break
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                            codec.flush()
                            inputEosSent = false
                        }
                    }
                }
            } catch (e: Exception) {
                if (!stopRequested && _playbackState.value.isPlaying) {
                    onError("Playback error: ${e.localizedMessage ?: "unsupported format"}")
                }
            } finally {
                runCatching { codec?.stop(); codec?.release() }
                runCatching { extractor?.release() }
                stopPlaybackFromAudioThread(track)
            }
        }
    }

    private fun decodePcmToStereoFloat(
        buf: java.nio.ByteBuffer,
        encoding: Int,
        channels: Int
    ): Int {
        val ch = channels.coerceAtLeast(1)
        return when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val fb = buf.asFloatBuffer()
                val totalSamples = fb.remaining()
                val frames = totalSamples / ch
                if (frames <= 0) return 0
                ensureWorkBuffer(frames * 2)
                if (ch == 2) {
                    fb.get(workFloatBuf, 0, frames * 2)
                } else {
                    for (i in 0 until frames) {
                        var l = 0f
                        var r = 0f
                        for (c in 0 until ch) {
                            val s = fb.get()
                            when {
                                ch == 1 -> {
                                    l = s; r = s
                                }
                                c == 0 -> l += s
                                c == 1 -> r += s
                                c == 2 -> { // Center
                                    l += s * 0.707f
                                    r += s * 0.707f
                                }
                                c != 3 -> { // Surrounds (skip LFE ch 3 fold or keep light)
                                    if (c % 2 == 0) l += s * 0.5f else r += s * 0.5f
                                }
                            }
                        }
                        workFloatBuf[i * 2] = l
                        workFloatBuf[i * 2 + 1] = r
                    }
                }
                frames
            }

            AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                val bytes = buf.remaining()
                val frames = bytes / (3 * ch)
                if (frames <= 0) return 0
                ensureWorkBuffer(frames * 2)
                val norm = 1f / 8_388_608f
                for (i in 0 until frames) {
                    var l = 0f
                    var r = 0f
                    for (c in 0 until ch) {
                        val b0 = buf.get().toInt() and 0xFF
                        val b1 = buf.get().toInt() and 0xFF
                        val b2 = buf.get().toInt() // signed high byte
                        val sample24 = (b2 shl 16) or (b1 shl 8) or b0
                        val s = sample24 * norm
                        when {
                            ch == 1 -> { l = s; r = s }
                            c == 0 -> l += s
                            c == 1 -> r += s
                            c == 2 -> { l += s * 0.707f; r += s * 0.707f }
                            c != 3 -> if (c % 2 == 0) l += s * 0.5f else r += s * 0.5f
                        }
                    }
                    workFloatBuf[i * 2] = l
                    workFloatBuf[i * 2 + 1] = r
                }
                frames
            }

            AudioFormat.ENCODING_PCM_32BIT -> {
                val ib = buf.asIntBuffer()
                val totalSamples = ib.remaining()
                val frames = totalSamples / ch
                if (frames <= 0) return 0
                ensureWorkBuffer(frames * 2)
                val norm = 1f / 2_147_483_648f
                for (i in 0 until frames) {
                    var l = 0f
                    var r = 0f
                    for (c in 0 until ch) {
                        val s = ib.get() * norm
                        when {
                            ch == 1 -> { l = s; r = s }
                            c == 0 -> l += s
                            c == 1 -> r += s
                            c == 2 -> { l += s * 0.707f; r += s * 0.707f }
                            c != 3 -> if (c % 2 == 0) l += s * 0.5f else r += s * 0.5f
                        }
                    }
                    workFloatBuf[i * 2] = l
                    workFloatBuf[i * 2 + 1] = r
                }
                frames
            }

            else -> {
                // ENCODING_PCM_16BIT default
                val sb = buf.asShortBuffer()
                val totalSamples = sb.remaining()
                val frames = totalSamples / ch
                if (frames <= 0) return 0
                ensureWorkBuffer(frames * 2)
                val norm = 1f / 32_768f
                for (i in 0 until frames) {
                    var l = 0f
                    var r = 0f
                    for (c in 0 until ch) {
                        val s = sb.get() * norm
                        when {
                            ch == 1 -> { l = s; r = s }
                            c == 0 -> l += s
                            c == 1 -> r += s
                            c == 2 -> { l += s * 0.707f; r += s * 0.707f }
                            c != 3 -> if (c % 2 == 0) l += s * 0.5f else r += s * 0.5f
                        }
                    }
                    workFloatBuf[i * 2] = l
                    workFloatBuf[i * 2 + 1] = r
                }
                frames
            }
        }
    }

    /**
     * API 24+ compatible format clone requesting 32-bit float output first, then falling back cleanly.
     */
    private fun createConfiguredDecoder(mime: String, originalFormat: MediaFormat): MediaCodec {
        val floatAttempt = runCatching {
            val floatFmt = cloneMediaFormatWithFloatPcm(originalFormat)
            MediaCodec.createDecoderByType(mime).apply {
                configure(floatFmt, null, null, 0)
                start()
            }
        }.getOrNull()
        if (floatAttempt != null) return floatAttempt

        return MediaCodec.createDecoderByType(mime).apply {
            configure(originalFormat, null, null, 0)
            start()
        }
    }

    private fun cloneMediaFormatWithFloatPcm(src: MediaFormat): MediaFormat {
        val mime = src.getString(MediaFormat.KEY_MIME) ?: "audio/mp4a-latm"
        val sampleRate = if (src.containsKey(MediaFormat.KEY_SAMPLE_RATE)) src.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 48_000
        val channels = if (src.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) src.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
        return MediaFormat.createAudioFormat(mime, sampleRate, channels).apply {
            if (src.containsKey(MediaFormat.KEY_BIT_RATE)) {
                setInteger(MediaFormat.KEY_BIT_RATE, src.getInteger(MediaFormat.KEY_BIT_RATE))
            }
            if (src.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, src.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
            }
            if (src.containsKey(MediaFormat.KEY_IS_ADTS)) {
                setInteger(MediaFormat.KEY_IS_ADTS, src.getInteger(MediaFormat.KEY_IS_ADTS))
            }
            if (src.containsKey(MediaFormat.KEY_AAC_PROFILE)) {
                setInteger(MediaFormat.KEY_AAC_PROFILE, src.getInteger(MediaFormat.KEY_AAC_PROFILE))
            }
            for (idx in 0..3) {
                val csdKey = "csd-$idx"
                if (src.containsKey(csdKey)) {
                    src.getByteBuffer(csdKey)?.let { bb ->
                        val dup = bb.duplicate()
                        setByteBuffer(csdKey, dup)
                    }
                }
            }
            setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_FLOAT)
        }
    }

    private fun startSynth(
        onSessionReady: (sessionId: Int, bitrateDisplay: String) -> Unit,
        onStopped: () -> Unit
    ) {
        stop()
        activeOnStoppedCallback = onStopped
        focusDuckScale = 1f
        stopRequested = false

        appContext?.let { ctx ->
            if (!requestAudioFocus(ctx)) {
                onStopped()
                return
            }
            registerNoisyReceiver(ctx)
        }

        val requestedRate = latestConfig.audioQuality.sampleRateHz
        val (track, isFloatTrack) = buildHiResAudioTrack(requestedRate)
        if (track == null) {
            unregisterNoisyReceiver()
            abandonAudioFocus()
            onStopped()
            return
        }

        val actualRate = track.sampleRate
        val bitrateText = formatBitrateDisplay(actualRate, isFloatTrack)
        activeTrack = track
        val sessionId = track.audioSessionId
        _playbackState.value = HybridPlaybackState(
            isPlaying = true,
            isLocalTrack = false,
            trackTitle = "Hi-Res Studio Audition Synth",
            audioSessionId = sessionId,
            activeSampleRateHz = actualRate,
            is32BitFloat = isFloatTrack,
            bitrateDisplay = bitrateText
        )

        pcmProcessor.resetStates()
        runCatching { track.play() }
        onSessionReady(sessionId, bitrateText)

        playbackJob = scope.launch {
            try {
                val framesPerChunk = (actualRate / 45).coerceIn(1024, 4096)
                ensureWorkBuffer(framesPerChunk * 2)
                var sampleIndex = 0L

                val bassNotes = doubleArrayOf(55.0, 43.65, 73.42, 65.41)
                val chordRoots = arrayOf(
                    doubleArrayOf(220.0, 261.63, 329.63, 392.00, 493.88),
                    doubleArrayOf(174.61, 220.0, 261.63, 329.63, 440.0),
                    doubleArrayOf(146.83, 220.0, 261.63, 329.63, 392.00),
                    doubleArrayOf(164.81, 246.94, 293.66, 392.00, 493.88)
                )
                val arpNotes = doubleArrayOf(523.25, 659.25, 783.99, 987.77, 1318.51, 1567.98, 2093.0, 2637.02)

                val beatDurationSec = 0.50
                val barDurationSec = beatDurationSec * 4.0

                while (isActive && !stopRequested && _playbackState.value.isPlaying) {
                    val duck = focusDuckScale
                    for (i in 0 until framesPerChunk) {
                        val t = sampleIndex.toDouble() / actualRate.toDouble()
                        val barIdx = ((t / barDurationSec).toInt()) % 4
                        val beatPhase = (t % beatDurationSec) / beatDurationSec
                        val eighthPhase = (t % (beatDurationSec * 0.5)) / (beatDurationSec * 0.5)
                        val barPhase = (t % barDurationSec) / barDurationSec

                        val kickEnv = exp(-beatPhase * 10.5)
                        val kickFreq = 46.0 + 78.0 * exp(-beatPhase * 22.0)
                        val kick = sin(2.0 * PI * kickFreq * beatPhase * beatDurationSec) * kickEnv * 0.34

                        val bassFreq = bassNotes[barIdx]
                        val bassEnv = (1.0 - exp(-barPhase * 24.0)) * exp(-barPhase * 1.4)
                        val subBass = (
                            sin(2.0 * PI * bassFreq * t) * 0.24 +
                                sin(2.0 * PI * bassFreq * 2.0 * t) * 0.08
                            ) * bassEnv

                        val chord = chordRoots[barIdx]
                        val chordEnv = (1.0 - exp(-barPhase * 16.0)) * (0.55 + 0.45 * exp(-barPhase * 2.2))
                        var padLeft = 0.0
                        var padRight = 0.0
                        for (n in chord.indices) {
                            val freq = chord[n]
                            val detune = if (n % 2 == 0) 1.0038 else 0.9962
                            val phaseR = (n + 1) * 1.15
                            padLeft += sin(2.0 * PI * freq * t) + 0.24 * sin(2.0 * PI * freq * 2.0 * t)
                            padRight += sin(2.0 * PI * freq * detune * t + phaseR) + 0.22 * sin(2.0 * PI * freq * 2.0 * detune * t + phaseR)
                        }
                        padLeft = (padLeft / chord.size) * chordEnv * 0.21
                        padRight = (padRight / chord.size) * chordEnv * 0.21

                        val stepIdx = ((t / (beatDurationSec * 0.5)).toInt()) % arpNotes.size
                        val arpFreq = arpNotes[stepIdx]
                        val arpEnv = exp(-eighthPhase * 7.5)
                        val panL = if (stepIdx % 2 == 0) 1.0 else 0.28
                        val panR = if (stepIdx % 2 == 0) 0.28 else 1.0
                        val arpCore = (
                            sin(2.0 * PI * arpFreq * t) * 0.085 +
                                sin(2.0 * PI * arpFreq * 2.0 * t) * 0.048 +
                                sin(2.0 * PI * 6800.0 * t) * exp(-eighthPhase * 18.0) * 0.025 +
                                sin(2.0 * PI * 12800.0 * t) * exp(-eighthPhase * 24.0) * 0.018
                            ) * arpEnv
                        val shimmerL = arpCore * panL
                        val shimmerR = arpCore * panR

                        workFloatBuf[i * 2] = ((kick + subBass + padLeft + shimmerL).toFloat() * duck).coerceIn(-0.92f, 0.92f)
                        workFloatBuf[i * 2 + 1] = ((kick + subBass + padRight + shimmerR).toFloat() * duck).coerceIn(-0.92f, 0.92f)
                        sampleIndex++
                    }

                    val stats = pcmProcessor.processStereoFloat(
                        pcm = workFloatBuf,
                        frames = framesPerChunk,
                        sampleRate = actualRate,
                        config = latestConfig,
                        ddcCurve10 = latestDdcCurve10,
                        isSpeakerRoute = latestIsSpeakerRoute
                    )
                    if (stats != null) _analysis.value = stats

                    val written = writeToTrack(track, isFloatTrack, workFloatBuf, framesPerChunk * 2)
                    if (written < 0) break
                }
            } finally {
                stopPlaybackFromAudioThread(track)
            }
        }
    }

    private fun ensureWorkBuffer(requiredSize: Int) {
        if (workFloatBuf.size < requiredSize) {
            workFloatBuf = FloatArray(requiredSize)
        }
        if (fallbackShortBuf.size < requiredSize) {
            fallbackShortBuf = ShortArray(requiredSize)
        }
    }

    /**
     * Lock-free `AudioTrack.write` path: `stop()` unblocks pending writes via `track.pause()`,
     * and the single-threaded audio coroutine releases the track exclusively in `finally`.
     */
    private fun writeToTrack(track: AudioTrack, isFloat: Boolean, floatData: FloatArray, sampleCount: Int): Int {
        if (stopRequested || activeTrack !== track || !_playbackState.value.isPlaying) return -1
        return runCatching {
            if (isFloat) {
                track.write(floatData, 0, sampleCount, AudioTrack.WRITE_BLOCKING)
            } else {
                for (i in 0 until sampleCount) {
                    fallbackShortBuf[i] = (floatData[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }
                track.write(fallbackShortBuf, 0, sampleCount, AudioTrack.WRITE_BLOCKING)
            }
        }.getOrDefault(-1)
    }

    private fun buildHiResAudioTrack(requestedRate: Int): Pair<AudioTrack?, Boolean> {
        val ratesToTry = listOf(requestedRate, 96_000, 48_000).distinct()
        for (rate in ratesToTry) {
            val floatTrack = tryCreateTrack(rate, AudioFormat.ENCODING_PCM_FLOAT, bytesPerFrame = 8)
            if (floatTrack != null) return floatTrack to true
        }
        val pcm16 = tryCreateTrack(requestedRate.coerceIn(8_000, 192_000), AudioFormat.ENCODING_PCM_16BIT, bytesPerFrame = 4)
            ?: tryCreateTrack(48_000, AudioFormat.ENCODING_PCM_16BIT, bytesPerFrame = 4)
        return pcm16 to false
    }

    private fun tryCreateTrack(sampleRate: Int, encoding: Int, bytesPerFrame: Int): AudioTrack? {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            encoding
        )
        if (minBuf <= 0) return null
        val targetBytes = maxOf(minBuf * 3, (sampleRate * bytesPerFrame * 110) / 1000)
        val alignedBytes = ((targetBytes + bytesPerFrame - 1) / bytesPerFrame) * bytesPerFrame

        return runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(encoding)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(alignedBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()
    }

    private fun formatBitrateDisplay(sampleRateHz: Int, isFloat32: Boolean): String {
        val bits = if (isFloat32) 32 else 16
        val mbps = (sampleRateHz.toDouble() * bits * 2.0) / 1_000_000.0
        val khz = if (sampleRateHz % 1000 == 0) "${sampleRateHz / 1000}" else String.format(Locale.US, "%.1f", sampleRateHz / 1000.0)
        val fmt = if (isFloat32) "32-bit Float" else "16-bit PCM"
        return String.format(Locale.US, "%s kHz • %s • %.2f Mbps", khz, fmt, mbps)
    }

    private fun stopPlaybackFromAudioThread(track: AudioTrack?) {
        releaseTrackQuietly(track)
        if (activeTrack === track) {
            activeTrack = null
        }
    }

    private fun releaseTrackQuietly(track: AudioTrack?) {
        if (track == null) return
        runCatching {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.pause()
            }
            track.flush()
            track.release()
        }
    }

    private fun requestAudioFocus(ctx: Context): Boolean {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            focusRequest = req
            am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        val ctx = appContext ?: return
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(focusChangeListener) }
        }
    }

    private fun registerNoisyReceiver(ctx: Context) {
        if (noisyReceiverRegistered) return
        runCatching {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            ContextCompat.registerReceiver(ctx, becomingNoisyReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            noisyReceiverRegistered = true
        }
    }

    private fun unregisterNoisyReceiver() {
        val ctx = appContext ?: return
        if (!noisyReceiverRegistered) return
        runCatching { ctx.unregisterReceiver(becomingNoisyReceiver) }
        noisyReceiverRegistered = false
    }

    fun stop(onStopped: () -> Unit = {}) {
        stopRequested = true
        activeOnStoppedCallback = null
        _playbackState.value = _playbackState.value.copy(
            isPlaying = false,
            isLocalTrack = false,
            trackTitle = "Hi-Res Studio Audition Synth",
            audioSessionId = 0
        )
        // Pause & flush outside locks to immediately unblock any pending AudioTrack.write()
        val trackSnapshot = activeTrack
        activeTrack = null
        runCatching {
            trackSnapshot?.pause()
            trackSnapshot?.flush()
        }
        playbackJob?.cancel()
        playbackJob = null
        // Guaranteed serial release on audioDispatcher strictly after the coroutine exits
        if (trackSnapshot != null) {
            scope.launch { releaseTrackQuietly(trackSnapshot) }
        }
        unregisterNoisyReceiver()
        abandonAudioFocus()
        _analysis.value = AudioFrameAnalysis(List(32) { 0f }, 0f, 0f, 0f, 0f)
        onStopped()
    }

    fun destroy() {
        stopRequested = true
        activeOnStoppedCallback = null
        val trackSnapshot = activeTrack
        activeTrack = null
        runCatching {
            trackSnapshot?.pause()
            trackSnapshot?.flush()
        }
        playbackJob?.cancel()
        playbackJob = null
        scope.cancel()
        audioExecutor.shutdown()
        releaseTrackQuietly(trackSnapshot)
        unregisterNoisyReceiver()
        abandonAudioFocus()
        _playbackState.value = _playbackState.value.copy(
            isPlaying = false,
            isLocalTrack = false,
            trackTitle = "Hi-Res Studio Audition Synth",
            audioSessionId = 0
        )
        _analysis.value = AudioFrameAnalysis(List(32) { 0f }, 0f, 0f, 0f, 0f)
    }
}
