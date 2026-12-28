package com.example.audio.player

import java.io.Closeable

/** Playback is impossible. The message is written for the user. */
class PlaybackException(message: String) : Exception(message)

/** Stereo audio from a file, a generator or another app. Used by one thread at a time. */
interface PcmSource : Closeable {
    val sampleRate: Int

    /** 0 if there is no end. */
    val durationMs: Long get() = 0

    /** Better names than the file name, once the source is open. */
    val title: String? get() = null
    val artist: String? get() = null

    /** Writes up to [frames] interleaved stereo frames. Returns their number, or -1 at the end. */
    fun read(buffer: FloatArray, frames: Int): Int

    fun seekTo(positionMs: Long) {}
}

/** Where sound goes. [pause] and [setVolume] may be called from any thread, everything else from the audio thread. */
interface PcmSink : Closeable {
    val sampleRate: Int
    val isFloat: Boolean
    val sessionId: Int

    /** Frames that have left the buffer since the start or the last [flush]. */
    val playedFrames: Long

    /** Does nothing if it is playing already. */
    fun play()
    fun pause()

    /** Throws away what has not been heard yet. Only while paused. */
    fun flush()

    /** Waits until there is room. Returns the frames taken, fewer if paused meanwhile, or a negative number if the output is gone. */
    fun write(data: FloatArray, fromFrame: Int, frames: Int): Int

    fun setVolume(volume: Float)
}
