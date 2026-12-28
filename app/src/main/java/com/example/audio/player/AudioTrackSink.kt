package com.example.audio.player

import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import com.example.audio.OutputMonitor
import kotlin.math.max

/** Plays through Android's audio system: 32-bit float, or 16 bit if the phone offers nothing better. */
class AudioTrackSink private constructor(private val track: AudioTrack, override val isFloat: Boolean) : PcmSink {
    private val dither = Dither16()
    private var shorts = ShortArray(0)

    // Android counts with 32 bits, which is about six hours at 192 kHz.
    private var lastHead = 0L
    private var wrapped = 0L

    override val sampleRate: Int = track.sampleRate
    override val sessionId: Int = track.audioSessionId

    override val playedFrames: Long
        get() {
            val head = track.playbackHeadPosition.toLong() and 0xFFFF_FFFFL
            if (head < lastHead) wrapped += 1L shl 32
            lastHead = head
            return wrapped + head
        }

    override fun play() {
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
    }

    override fun pause() {
        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
    }

    override fun flush() {
        track.flush()
        lastHead = 0
        wrapped = 0
    }

    override fun write(data: FloatArray, fromFrame: Int, frames: Int): Int {
        val written = if (isFloat) track.write(data, fromFrame * 2, frames * 2, AudioTrack.WRITE_BLOCKING)
        else {
            if (shorts.size < frames * 2) shorts = ShortArray(frames * 2)
            dither.convert(data, fromFrame * 2, frames * 2, shorts)
            track.write(shorts, 0, frames * 2, AudioTrack.WRITE_BLOCKING)
        }
        return if (written < 0) written else written / 2
    }

    override fun setVolume(volume: Float) {
        track.setVolume(volume)
    }

    override fun close() {
        runCatching { track.pause() }
        runCatching { track.flush() }
        track.release()
    }

    companion object {
        private const val BUFFER_SECONDS = 0.12

        fun open(sampleRate: Int, lowLatency: Boolean): AudioTrackSink? =
            open(sampleRate, lowLatency, AudioFormat.ENCODING_PCM_FLOAT, 8)?.let { AudioTrackSink(it, true) }
                ?: open(sampleRate, lowLatency, AudioFormat.ENCODING_PCM_16BIT, 4)?.let { AudioTrackSink(it, false) }

        private fun open(sampleRate: Int, lowLatency: Boolean, encoding: Int, frameBytes: Int): AudioTrack? = runCatching {
            val minimum = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, encoding)
            if (minimum <= 0) return null
            val format = AudioFormat.Builder().setEncoding(encoding).setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
            // Short enough that a moved slider is heard at once, long enough to survive a busy phone.
            val bytes = if (lowLatency) minimum else max(minimum * 2, (sampleRate * BUFFER_SECONDS).toInt() * frameBytes)
            val track = AudioTrack.Builder()
                .setAudioAttributes(OutputMonitor.MUSIC)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(bytes / frameBytes * frameBytes)
                .apply {
                    if (lowLatency && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                }
                .build()
            if (track.state == AudioTrack.STATE_INITIALIZED) track else null.also { track.release() }
        }.getOrNull()
    }
}
