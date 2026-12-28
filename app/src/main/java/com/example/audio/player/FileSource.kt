package com.example.audio.player

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import com.example.audio.dsp.StreamResampler
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/** Decodes an audio file with the phone's own decoders, in 32-bit float where they offer it. */
class FileSource(context: Context, uri: Uri) : PcmSource {
    private val extractor = MediaExtractor()
    private var codec: MediaCodec? = null
    private val info = MediaCodec.BufferInfo()
    private lateinit var converter: PcmConverter

    /** Only for files that change their sample rate on the way. */
    private var resampler: StreamResampler? = null
    private var rate = 0
    private var inputDone = false
    private var outputDone = false
    private var skipUntilUs = 0L

    // Decoded frames that have not been read yet.
    private var pending = FloatArray(0)
    private var pendingFrom = 0
    private var pendingTo = 0
    private var raw: ByteBuffer? = null

    override var sampleRate = 0
        private set
    override var durationMs = 0L
        private set
    override var title: String? = null
        private set
    override var artist: String? = null
        private set

    init {
        try {
            open(context, uri)
            readTags(context, uri)
        } catch (e: PlaybackException) {
            close()
            throw e
        } catch (e: SecurityException) {
            close()
            throw PlaybackException("The app may not read it anymore. Open it again.")
        } catch (e: Exception) {
            close()
            throw PlaybackException("The phone does not support this format.")
        }
    }

    private fun open(context: Context, uri: Uri) {
        try {
            extractor.setDataSource(context, uri, null)
        } catch (e: java.io.IOException) {
            throw PlaybackException("The file cannot be opened or is not an audio file.")
        }
        val track = (0 until extractor.trackCount).firstOrNull { mimeOf(extractor.getTrackFormat(it)).startsWith("audio/") }
            ?: throw PlaybackException("The file contains no audio.")
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        if (format.containsKey(MediaFormat.KEY_DURATION)) durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000
        val mime = mimeOf(format)
        useFormat(format)
        if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
            // Already decoded. A decoder would only copy it, and could mistake one sample format for another.
            raw = ByteBuffer.allocateDirect(max(format.int(MediaFormat.KEY_MAX_INPUT_SIZE, 0), 65_536))
        } else {
            codec = createDecoder(mime, track)
        }
        // The real format is only known once something has been decoded.
        if (!decode()) throw PlaybackException("The file contains no audio.")
        sampleRate = rate
    }

    private fun createDecoder(mime: String, track: Int): MediaCodec {
        for (float in listOf(true, false)) {
            val decoder = MediaCodec.createDecoderByType(mime)
            try {
                val format = extractor.getTrackFormat(track)
                if (float) format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_FLOAT)
                decoder.configure(format, null, null, 0)
                decoder.start()
                return decoder
            } catch (e: Exception) {
                runCatching { decoder.release() }
                if (!float) throw e
            }
        }
        error("unreachable")
    }

    private fun mimeOf(format: MediaFormat) = format.getString(MediaFormat.KEY_MIME).orEmpty()
    private fun MediaFormat.int(key: String, default: Int) = if (containsKey(key)) getInteger(key) else default

    private fun useFormat(format: MediaFormat) {
        rate = format.int(MediaFormat.KEY_SAMPLE_RATE, 48_000)
        val channels = format.int(MediaFormat.KEY_CHANNEL_COUNT, 2)
        val encoding = PcmEncoding.of(format.int(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT))
        if (encoding == null || channels !in 1..24 || rate !in 4_000..768_000) throw PlaybackException("The phone does not support this format.")
        converter = PcmConverter(encoding, channels)
        resampler = if (sampleRate == 0 || rate == sampleRate) null else StreamResampler(rate, sampleRate)
    }

    override fun read(buffer: FloatArray, frames: Int): Int {
        while (pendingFrom == pendingTo) if (!decode()) return -1
        val n = min(frames, pendingTo - pendingFrom)
        pending.copyInto(buffer, 0, pendingFrom * 2, (pendingFrom + n) * 2)
        pendingFrom += n
        return n
    }

    /** Fills [pending]. Returns false at the end of the file. */
    private fun decode(): Boolean {
        val decoder = codec ?: return readRaw()
        val deadline = SystemClock.elapsedRealtime() + DECODER_TIMEOUT_MS
        while (!outputDone) {
            if (!inputDone) feed(decoder)
            val index = decoder.dequeueOutputBuffer(info, 10_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) useFormat(decoder.outputFormat)
            if (index < 0) {
                if (SystemClock.elapsedRealtime() > deadline) throw PlaybackException("The phone's decoder does not respond.")
                continue
            }
            val data = decoder.getOutputBuffer(index)
            if (data != null && info.size > 0) {
                data.position(info.offset)
                data.limit(info.offset + info.size)
                store(data, info.presentationTimeUs)
            }
            decoder.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            if (pendingFrom < pendingTo) return true
        }
        return false
    }

    private fun feed(decoder: MediaCodec) {
        val index = decoder.dequeueInputBuffer(5_000)
        if (index < 0) return
        val size = decoder.getInputBuffer(index)?.let { extractor.readSampleData(it, 0) } ?: -1
        if (size < 0) {
            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            inputDone = true
        } else {
            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
            extractor.advance()
        }
    }

    private fun readRaw(): Boolean {
        val buffer = raw ?: return false
        while (true) {
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) return false
            val time = extractor.sampleTime
            extractor.advance()
            buffer.position(0)
            buffer.limit(size)
            store(buffer, time)
            if (pendingFrom < pendingTo) return true
        }
    }

    private fun store(data: ByteBuffer, timeUs: Long) {
        val frames = data.remaining() / converter.frameBytes
        // After a seek the file starts a little early. Those frames are dropped.
        val skip = ((skipUntilUs - timeUs) * rate / 1_000_000).coerceIn(0, frames.toLong()).toInt()
        data.position(data.position() + skip * converter.frameBytes)
        if (pending.size < (frames - skip) * 2) pending = FloatArray((frames - skip) * 2)
        pendingFrom = 0
        pendingTo = converter.convert(data, pending)
        resampler?.let {
            pending = it.process(pending, pendingTo)
            pendingTo = pending.size / 2
        }
    }

    override fun seekTo(positionMs: Long) {
        extractor.seekTo(max(0, positionMs * 1000 - RUN_UP_US), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        codec?.flush()
        resampler?.reset()
        inputDone = false
        outputDone = false
        pendingFrom = 0
        pendingTo = 0
        skipUntilUs = positionMs * 1000
    }

    private fun readTags(context: Context, uri: Uri) {
        val tags = MediaMetadataRetriever()
        runCatching {
            tags.setDataSource(context, uri)
            fun tag(key: Int) = tags.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
            title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE)
            artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            if (durationMs <= 0) durationMs = tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        }
        runCatching { tags.release() }
    }

    override fun close() {
        codec?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        codec = null
        runCatching { extractor.release() }
    }

    private companion object {
        const val DECODER_TIMEOUT_MS = 5_000

        /** MP3, AAC and Opus frames build on the ones before, so the first ones after a jump are not usable. */
        const val RUN_UP_US = 120_000L
    }
}
