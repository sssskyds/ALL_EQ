package com.example

import android.Manifest
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.audiofx.Visualizer
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.audio.dsp.DspSetup
import com.example.audio.hal.AndroidHalChainFactory
import com.example.audio.hal.HalChain
import com.example.audio.hal.HalRequest
import com.example.audio.player.AudioTrackSink
import com.example.audio.player.FileSource
import com.example.audio.player.PcmSource
import com.example.audio.player.PlaybackException
import com.example.model.DspConfig
import com.example.model.EqMode
import com.example.model.HalPrecision
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What only a real Android can show: its decoders, its output and its effects. Run it on a phone with
 * `./gradlew connectedDebugAndroidTest`. It plays quiet tones for a few seconds.
 */
@RunWith(AndroidJUnit4::class)
class DeviceAudioTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val closeables = ArrayList<() -> Unit>()

    @After
    fun tearDown() = closeables.reversed().forEach { runCatching(it) }

    // region Decoding

    private fun file(name: String, data: ByteArray): Uri = Uri.fromFile(File(context.cacheDir, name).apply { writeBytes(data) })
    private fun asset(name: String): Uri = file(name, instrumentation.context.assets.open(name).use { it.readBytes() })

    /** Half a second each of 500, 1000 and 2000 Hz; the right side has half the level of the left. */
    private fun tone(seconds: Double) = 0.5 * sin(2 * PI * seconds * 500 * (1 shl (seconds * 2).toInt()))

    private fun wav(rate: Int, bits: Int, channels: Int = 2, float: Boolean = false): ByteArray {
        val frames = rate * 3 / 2
        val size = frames * channels * bits / 8
        val b = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(if (float) 3 else 1).putShort(channels.toShort())
        b.putInt(rate).putInt(rate * channels * bits / 8).putShort((channels * bits / 8).toShort()).putShort(bits.toShort())
        b.put("data".toByteArray()).putInt(size)
        for (i in 0 until frames) for (c in 0 until channels) {
            val v = tone(i.toDouble() / rate) * if (c % 2 == 0) 1.0 else 0.5
            when {
                float -> b.putFloat(v.toFloat())
                bits == 8 -> b.put((v * 127 + 128).toInt().toByte())
                bits == 16 -> b.putShort((v * 32767).toInt().toShort())
                else -> (v * 8388607).toInt().let { b.put(it.toByte()).put((it shr 8).toByte()).put((it shr 16).toByte()) }
            }
        }
        return b.array()
    }

    /** Reads up to [frames] frames of stereo sound. */
    private fun PcmSource.take(frames: Int): FloatArray {
        val out = FloatArray(frames * 2)
        val chunk = FloatArray(1000 * 2)
        var n = 0
        while (n < frames) {
            val got = read(chunk, minOf(1000, frames - n))
            if (got < 0) break
            chunk.copyInto(out, n * 2, 0, got * 2)
            n += got
        }
        return out.copyOf(n * 2)
    }

    /** Level of a tone on one side, between two moments. */
    private fun level(data: FloatArray, rate: Int, hz: Int, from: Double, to: Double, side: Int = 0): Double {
        var re = 0.0
        var im = 0.0
        val range = (from * rate).toInt() until (to * rate).toInt()
        for (i in range) {
            re += data[i * 2 + side] * cos(2 * PI * hz * i / rate)
            im += data[i * 2 + side] * sin(2 * PI * hz * i / rate)
        }
        return 2 * sqrt(re * re + im * im) / range.count()
    }

    private fun checkTones(uri: Uri, rate: Int, rightLevel: Double = 0.25, lossy: Boolean = false) {
        FileSource(context, uri).use { source ->
            assertEquals("sample rate", rate, source.sampleRate)
            assertEquals("duration", 1500.0, source.durationMs.toDouble(), 80.0)
            val all = source.take(rate * 5)
            assertEquals("seconds", 1.5, all.size / 2.0 / rate, 0.08)
            for ((i, hz) in listOf(500, 1000, 2000).withIndex()) {
                val left = level(all, rate, hz, i * 0.5 + 0.1, i * 0.5 + 0.4)
                val right = level(all, rate, hz, i * 0.5 + 0.1, i * 0.5 + 0.4, side = 1)
                assertEquals("$hz Hz left", 0.5, left, 0.03)
                assertEquals("$hz Hz right", rightLevel, right, 0.03)
            }
            // Backwards and forwards, also after the end has been reached.
            for ((ms, hz) in listOf(1150L to 2000, 100L to 500, 650L to 1000)) {
                source.seekTo(ms)
                val part = source.take(rate * 3 / 10)
                assertEquals("$hz Hz after a jump to $ms ms", 0.5, level(part, rate, hz, 0.02, 0.28), 0.04)
            }
            // The tone changes at exactly one second, which shows how exact a jump is.
            source.seekTo(900)
            val part = source.take(rate / 5)
            val change = (0 until 200).first { ms -> level(part, rate, 2000, ms / 1000.0 - 0.0, ms / 1000.0 + 0.004).let { ms < 196 && it > 0.25 } || ms == 195 }
            assertEquals("the jump is exact", 100.0, change.toDouble(), if (lossy) 60.0 else 6.0)
        }
    }

    @Test fun mp3() = checkTones(asset("tones.mp3"), 44_100, lossy = true)
    @Test fun aac() = checkTones(asset("tones.m4a"), 48_000, lossy = true)
    @Test fun flac96k() = checkTones(asset("tones.flac"), 96_000)
    @Test fun vorbis() = checkTones(asset("tones.ogg"), 44_100, lossy = true)
    @Test fun opus() = checkTones(asset("tones.opus"), 48_000, lossy = true)
    @Test fun wav8() = checkTones(file("a.wav", wav(44_100, 8)), 44_100)
    @Test fun wav16() = checkTones(file("b.wav", wav(22_050, 16)), 22_050)
    @Test fun wav24() = checkTones(file("c.wav", wav(192_000, 24)), 192_000)
    @Test fun wavFloat() = checkTones(file("d.wav", wav(48_000, 32, float = true)), 48_000)
    @Test fun wavMono() = checkTones(file("e.wav", wav(48_000, 16, channels = 1)), 48_000, rightLevel = 0.5)

    @Test
    fun readsTitleAndArtist() = FileSource(context, asset("tones.mp3")).use {
        assertEquals("Three tones", it.title)
        assertEquals("ViperFX", it.artist)
    }

    @Test
    fun otherFilesAreRefusedWithAReason() {
        for (data in listOf(ByteArray(0), "just text".toByteArray(), ByteArray(50_000) { (it * 31).toByte() })) {
            assertThrows(PlaybackException::class.java) { FileSource(context, file("x.mp3", data)) }
        }
        val missing = assertThrows(PlaybackException::class.java) { FileSource(context, Uri.fromFile(File(context.cacheDir, "missing.mp3"))) }
        assertTrue(missing.message!!, missing.message!!.contains("cannot be opened"))
    }

    // endregion

    // region Output

    @Test
    fun outputPlaysInRealTime() {
        val sink = AudioTrackSink.open(48_000, lowLatency = false)
        assertNotNull(sink)
        closeables += sink!!::close
        val silence = FloatArray(4_800 * 2)
        sink.play()
        val start = System.nanoTime()
        repeat(15) { assertEquals(4_800, sink.write(silence, 0, 4_800)) }
        val seconds = (System.nanoTime() - start) / 1e9
        assertEquals("writing waits for the output", 1.4, seconds, 0.35)
        assertTrue("position ${sink.playedFrames}", sink.playedFrames in 48_000..72_000)
        sink.pause()
        Thread.sleep(100)
        val at = sink.playedFrames
        Thread.sleep(200)
        assertEquals(at, sink.playedFrames)
        sink.flush()
        assertEquals(0, sink.playedFrames)
    }

    // endregion

    // region Effects on other apps' sound

    private val rate = 48_000

    private fun allowRecording() {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        // Muted phones have nothing to measure.
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 2, 0)
    }

    /** Plays a tone in a loop, like another app would. */
    private fun playTone(hz: Int): AudioTrack {
        val data = ShortArray(rate * 2) { i -> (sin(2 * PI * hz * (i / 2) / rate) * 3277).toInt().toShort() }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(data.size * 2)
            .build()
        track.write(data, 0, data.size)
        track.setLoopPoints(0, rate, -1)
        track.play()
        closeables += { track.stop(); track.release() }
        return track
    }

    /** Level of everything the phone plays, behind all effects of single apps, in dB below full scale. */
    private fun measure(): Double {
        val meter = Visualizer(0)
        try {
            meter.measurementMode = Visualizer.MEASUREMENT_MODE_PEAK_RMS
            meter.enabled = true
            val result = Visualizer.MeasurementPeakRms()
            val levels = ArrayList<Double>()
            // Until the level is steady, because a tone, an effect or the meter may just be starting.
            while (levels.size < 25) {
                Thread.sleep(200)
                meter.getMeasurementPeakRms(result)
                levels += result.mRms / 100.0
                val last = levels.takeLast(4)
                if (last.size == 4 && last.max() - last.min() < 0.3) return last.average()
            }
            error("The level does not settle: $levels")
        } finally {
            meter.release()
        }
    }

    private fun attach(session: Int, setup: DspSetup?): HalChain {
        val chain = AndroidHalChainFactory().create(HalRequest(session, HalPrecision.BALANCED, rate, setup, headphones = true)) {}
        assertNotNull("this phone offers no effects", chain)
        closeables += chain!!::release
        setup?.let { chain.apply(it, true) }
        chain.setEnabled(true)
        return chain
    }

    /** One octave band changed, with everything that could react to the level switched off. */
    private fun setup(band: Int, db: Float) = DspSetup(
        DspConfig(eqMode = EqMode.FIR_10, bandGains = List(10) { if (it == band) db else 0f }, limiterEnabled = false, autoHeadroomProtection = false)
    )

    private fun levelOf(track: AudioTrack): Double {
        check(track.playState == AudioTrack.PLAYSTATE_PLAYING)
        return measure().also { assumeTrue("the level cannot be measured here: $it dB", it > -70) }
    }

    @Test
    fun equalizerChangesTheSoundAsShown() {
        allowRecording()
        val track = playTone(1000)
        val before = levelOf(track)
        val chain = attach(track.audioSessionId, setup(5, -9f))
        assertTrue(chain.hasControl())
        assumeTrue("only the phone's own equalizer", !chain.info.isBasic)
        assertEquals("1 kHz down", -9.0, measure() - before, 1.0)
        chain.apply(setup(5, 6f), true)
        assertEquals("1 kHz up", 6.0, measure() - before, 1.0)
        chain.apply(setup(0, 12f), true)
        assertEquals("bass up does not change 1 kHz", 0.0, measure() - before, 0.7)
        chain.setEnabled(false)
        assertEquals("bypass", 0.0, measure() - before, 0.5)
    }

    @Test
    fun muteSilencesOnlyItsSession() {
        allowRecording()
        val muted = playTone(700)
        levelOf(muted)
        val chain = attach(muted.audioSessionId, null)
        assertTrue(chain.hasControl())
        val silence = measure()
        assertTrue("muted: $silence dB", silence < -85)
        val alone = playTone(1000)
        assertTrue("other sessions are heard", levelOf(alone) > silence + 20)
        alone.pause()
        chain.setEnabled(false)
        assertTrue("and the muted one again afterwards", levelOf(muted) > silence + 20)
    }

    // endregion
}
