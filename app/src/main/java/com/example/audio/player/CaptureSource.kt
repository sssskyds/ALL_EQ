package com.example.audio.player

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import kotlin.math.abs
import kotlin.math.max

/**
 * The sound of one other app, taken with Android's playback capture. Apps can forbid that; Android then delivers
 * silence. That is why the original is only muted after some sound has arrived.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class CaptureSource(
    projection: MediaProjection,
    uid: Int,
    private val appName: String,
    /** Silences the app itself. False if the phone does not allow it. */
    private val mute: () -> Boolean,
    private val isMusicActive: () -> Boolean,
    isCancelled: () -> Boolean
) : PcmSource {
    override val sampleRate = RATE
    private val record: AudioRecord = open(projection, uid, AudioFormat.ENCODING_PCM_FLOAT, 8)
        ?: open(projection, uid, AudioFormat.ENCODING_PCM_16BIT, 4)
        ?: throw PlaybackException("Android did not allow the capture.")
    private val isFloat = record.audioFormat == AudioFormat.ENCODING_PCM_FLOAT
    private var shorts = ShortArray(0)

    init {
        try {
            record.startRecording()
            waitForSound(isCancelled)
        } catch (e: PlaybackException) {
            close()
            throw e
        } catch (e: Exception) {
            close()
            throw PlaybackException("Android did not allow the capture.")
        }
    }

    // The permission is checked before the capture is offered. Without it Android refuses here, which is handled.
    @SuppressLint("MissingPermission")
    private fun open(projection: MediaProjection, uid: Int, encoding: Int, frameBytes: Int): AudioRecord? = runCatching {
        val rules = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUid(uid)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder().setEncoding(encoding).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, encoding)
        AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(max(minimum * 2, RATE / 12 * frameBytes))
            .setAudioPlaybackCaptureConfig(rules)
            .build()
            .let { if (it.state == AudioRecord.STATE_INITIALIZED) it else null.also { _ -> it.release() } }
    }.getOrNull()

    private fun waitForSound(isCancelled: () -> Boolean) {
        val buffer = FloatArray(RATE / 50 * 2)
        var silentSince = SystemClock.elapsedRealtime()
        while (true) {
            if (isCancelled()) throw PlaybackException("")
            val frames = read(buffer, buffer.size / 2)
            if ((0 until frames * 2).any { abs(buffer[it]) > AUDIBLE }) break
            // While nothing plays there is nothing to wait for.
            val now = SystemClock.elapsedRealtime()
            if (!isMusicActive()) silentSince = now
            else if (now - silentSince > SILENCE_LIMIT_MS) {
                throw PlaybackException("No sound arrives from $appName. It is paused, or it does not let other apps process its sound.")
            }
        }
        if (!mute()) throw PlaybackException("$appName cannot be muted on this phone, so you would hear everything twice.")
        // What has piled up meanwhile would only add delay.
        while (record.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING) > 0) if (isCancelled()) return
    }

    override fun read(buffer: FloatArray, frames: Int): Int {
        val n = if (isFloat) record.read(buffer, 0, frames * 2, AudioRecord.READ_BLOCKING)
        else {
            if (shorts.size < frames * 2) shorts = ShortArray(frames * 2)
            record.read(shorts, 0, frames * 2, AudioRecord.READ_BLOCKING).also { for (i in 0 until it) buffer[i] = shorts[i] / 32_768f }
        }
        if (n < 0) throw PlaybackException("Android has ended the capture.")
        return n / 2
    }

    override fun close() {
        runCatching { record.stop() }
        record.release()
    }

    private companion object {
        const val RATE = 48_000
        const val AUDIBLE = 1e-4f
        const val SILENCE_LIMIT_MS = 8_000
    }
}
