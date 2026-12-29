package com.example.audio.player

import com.example.audio.PcmDspProcessor
import com.example.audio.dsp.DspSetup
import com.example.model.DspConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.min

class PlayerCoreTest {
    /** Every sample has the same value, so the tests can see which file is playing. */
    private inner class FakeSource(
        private val value: Float, private val frames: Int, override val sampleRate: Int = 48_000,
        private val failAt: Int = Int.MAX_VALUE, override val title: String? = null
    ) : PcmSource {
        override val durationMs = if (frames == Int.MAX_VALUE) 0L else frames * 1000L / sampleRate
        private var at = 0

        init {
            open.incrementAndGet()
        }

        override fun read(buffer: FloatArray, frames: Int): Int {
            if (at >= failAt) error("broken data")
            if (at >= this.frames) return -1
            val n = min(frames, this.frames - at)
            for (i in 0 until n * 2) buffer[i] = value
            at += n
            return n
        }

        override fun seekTo(positionMs: Long) {
            seeks += positionMs
            at = (positionMs * sampleRate / 1000).toInt()
        }

        override fun close() {
            open.decrementAndGet()
        }
    }

    /** Plays [speed] times faster than real time from a buffer of 100 ms. */
    private inner class FakeSink(override val sampleRate: Int, private val speed: Int) : PcmSink {
        override val isFloat = true
        override val sessionId = 77
        val data = CopyOnWriteArrayList<Float>()

        @Volatile
        var playing = false

        @Volatile
        var closed = false

        @Volatile
        var dead = false
        private var written = 0L
        private var startedAt = 0L
        private var playedBefore = 0L

        init {
            sinks += this
        }

        override val playedFrames: Long
            @Synchronized get() = min(written, playedBefore + if (playing) (System.nanoTime() - startedAt) * speed * sampleRate / 1_000_000_000 else 0)

        @Synchronized
        override fun play() {
            check(!closed)
            if (playing) return
            startedAt = System.nanoTime()
            playing = true
        }

        @Synchronized
        override fun pause() {
            playedBefore = playedFrames
            playing = false
        }

        @Synchronized
        override fun flush() {
            check(!playing)
            written = 0
            playedBefore = 0
        }

        override fun write(data: FloatArray, fromFrame: Int, frames: Int): Int {
            check(!closed)
            if (dead) return -6
            while (written + frames - playedFrames > sampleRate / 10) {
                if (!playing || closed) return 0
                Thread.sleep(1)
            }
            synchronized(this) {
                // An output that ran dry starts again from here.
                if (playing && playedFrames >= written) {
                    playedBefore = written
                    startedAt = System.nanoTime()
                }
                written += frames
            }
            this.data += List(frames) { data[(fromFrame + it) * 2] }
            return frames
        }

        override fun setVolume(volume: Float) {
            volumes += volume
        }

        override fun close() {
            closed = true
        }
    }

    private val open = AtomicInteger()
    private val seeks = CopyOnWriteArrayList<Long>()
    private val sinks = CopyOnWriteArrayList<FakeSink>()
    private val volumes = CopyOnWriteArrayList<Float>()
    private val errors: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val sources = HashMap<String, () -> PcmSource>()
    private var allowedRates: Set<Int>? = null
    private var speed = 20
    private val core = PlayerCore(
        PcmDspProcessor(),
        openTrack = { sources[it.uri]?.invoke() ?: throw PlaybackException("The file is gone.") },
        openSink = { rate, _ -> if (allowedRates?.contains(rate) == false) null else FakeSink(rate, speed) },
        onError = { errors += it }
    )

    init {
        core.setSetup(DspSetup(DspConfig(limiterEnabled = false)))
    }

    @After
    fun tearDown() = core.release()

    private fun tracks(vararg names: String) = names.map { Track(it, it) }
    private fun until(what: String, seconds: Double = 5.0, condition: () -> Boolean) {
        val end = System.nanoTime() + (seconds * 1e9).toLong()
        while (!condition()) {
            if (System.nanoTime() > end) throw AssertionError("Timeout: $what. State: ${core.state.value}, position ${core.positionMs}, errors $errors")
            Thread.sleep(1)
        }
    }

    private fun untilIdle() = until("playback ends") { !core.state.value.isActive }

    @Test
    fun `plays a queue without interruption and ends`() {
        sources["a"] = { FakeSource(0.25f, 48_000, title = "Song A") }
        sources["b"] = { FakeSource(0.5f, 48_000) }
        core.playTracks(tracks("a", "b"))
        until("the second file") { core.state.value.index == 1 }
        assertEquals("Song A", core.state.value.queue[0].title)
        assertEquals(77, core.state.value.audioSessionId)
        assertEquals("48 kHz, 32-bit float", core.state.value.formatLabel)
        untilIdle()
        assertEquals("one output for both files", 1, sinks.size)
        assertTrue(sinks[0].closed)
        val sound = sinks[0].data
        assertEquals("nothing between the files", 0, sound.subList(480, 96_000).count { it < 0.2f })
        assertEquals("files are closed", 0, open.get())
        assertEquals("the queue can be played again", 2, core.state.value.queue.size)
        assertEquals(0, core.positionMs)
        assertTrue(errors.isEmpty())
        core.resume()
        until("the first file again") { core.state.value.isPlaying && core.positionMs > 100 }
    }

    @Test
    fun `pause stops at once and resume continues where it was`() {
        sources["a"] = { FakeSource(0.25f, 48_000 * 60) }
        core.playTracks(tracks("a"))
        until("sound") { core.positionMs > 500 }
        core.pause()
        assertEquals(PlayerStatus.PAUSED, core.state.value.status)
        assertFalse(sinks[0].playing)
        val at = sinks[0].playedFrames * 1000 / 48_000
        until("the exact position") { core.positionMs == at }
        val frames = sinks[0].data.size
        Thread.sleep(60)
        assertEquals(at, core.positionMs)
        assertTrue("at most one more block", sinks[0].data.size - frames <= 1024)
        assertFalse(sinks[0].playing)
        core.resume()
        until("more sound") { core.positionMs > at + 200 }
        assertEquals("no second output", 1, sinks.size)
    }

    @Test
    fun `seeks while playing and while paused`() {
        sources["a"] = { FakeSource(0.25f, 48_000 * 60) }
        core.playTracks(tracks("a"))
        until("sound") { core.positionMs > 100 }
        core.seekTo(30_000)
        until("the new position") { core.positionMs in 30_050..40_000 }
        core.pause()
        core.seekTo(50_000)
        until("the file has moved") { seeks.lastOrNull() == 50_000L }
        Thread.sleep(30)
        assertEquals(50_000, core.positionMs)
        assertFalse("still paused", sinks[0].playing)
        core.resume()
        until("goes on from there") { core.positionMs > 50_050 }
        core.seekTo(99_999_999)
        untilIdle()
        assertEquals("not beyond the end", 59_800L, seeks.last())
    }

    @Test
    fun `next previous and repeat`() {
        for (name in listOf("a", "b", "c")) sources[name] = { FakeSource(0.25f, 48_000 * 60) }
        core.playTracks(tracks("a", "b", "c"), 1)
        until("b") { core.positionMs > 50 }
        assertEquals(1, core.state.value.index)
        core.pause()
        core.next()
        assertEquals("shows the choice at once", 2, core.state.value.index)
        assertTrue("and plays", core.state.value.isPlaying)
        until("c") { core.positionMs > 50 }
        assertFalse(core.state.value.hasNext)
        core.next()
        assertEquals("the end of the queue", 2, core.state.value.index)
        core.setRepeat(RepeatMode.ALL)
        core.next()
        assertEquals(0, core.state.value.index)
        core.previous()
        assertEquals(2, core.state.value.index)
        until("c again") { core.positionMs in 50..2_000 }
        core.seekTo(20_000)
        until("later in c") { core.positionMs > 20_050 }
        core.previous()
        until("the start of c") { core.positionMs in 1..3_000 }
        assertEquals("first goes to the start of the same file", 2, core.state.value.index)
    }

    @Test
    fun `quick choices are shown at once, however long files take to open`() {
        val opened = CountDownLatch(1)
        val tenMinutes = 48_000 * 600
        for (name in listOf("a", "d")) sources[name] = { FakeSource(0.25f, tenMinutes) }
        sources["b"] = { opened.await(); FakeSource(0.25f, tenMinutes) }
        sources["c"] = { Thread.sleep(100); FakeSource(0.25f, tenMinutes) }
        core.playTracks(tracks("a", "b", "c", "d"))
        until("a plays") { core.positionMs > 50 }
        core.seekTo(300_000)
        until("the middle of a") { core.positionMs > 300_050 }
        core.next()
        Thread.sleep(20)
        assertEquals(1, core.state.value.index)
        assertEquals("not the position in the file before", 0, core.positionMs)
        core.next()
        opened.countDown()
        until("c plays") {
            assertEquals("b was skipped", 2, core.state.value.index)
            assertTrue("at ${core.positionMs}", core.positionMs < 300_000)
            core.positionMs > 50
        }
        core.next()
        assertEquals(3, core.state.value.index)
        core.seekTo(30_000)
        until("later in d") {
            assertTrue("at ${core.positionMs}", core.positionMs >= 30_000)
            core.positionMs > 30_050
        }
    }

    @Test
    fun `repeats one file`() {
        val opened = AtomicInteger()
        sources["a"] = { opened.incrementAndGet(); FakeSource(0.25f, 9_600) }
        core.setRepeat(RepeatMode.ONE)
        core.playTracks(tracks("a"))
        until("several rounds") { opened.get() >= 4 }
        assertEquals(1, sinks.size)
        core.stop()
        assertFalse(core.state.value.isActive)
    }

    @Test
    fun `an unplayable file is reported and skipped`() {
        sources["good"] = { FakeSource(0.25f, 24_000) }
        sources["breaks"] = { FakeSource(0.5f, 48_000, failAt = 24_000) }
        core.playTracks(tracks("missing", "breaks", "good"))
        untilIdle()
        assertEquals(listOf("\"missing\" cannot be played. The file is gone.", "\"breaks\" cannot be played."), errors)
        for (level in listOf(0.5f, 0.25f)) {
            assertTrue("half a second of $level was played", sinks[0].data.count { abs(it - level) < 0.001f } > 23_000)
        }
    }

    @Test
    fun `a single unplayable file ends playback`() {
        core.setRepeat(RepeatMode.ONE)
        core.playTracks(tracks("missing"))
        untilIdle()
        assertEquals(1, errors.size)
    }

    @Test
    fun `gives up if nothing in a repeating queue can be played`() {
        core.setRepeat(RepeatMode.ALL)
        core.playTracks(tracks("x", "y", "z"))
        untilIdle()
        assertEquals(3, errors.size)
    }

    @Test
    fun `changes the output rate between files and converts what the phone cannot play`() {
        sources["cd"] = { FakeSource(0.25f, 22_050, 44_100) }
        sources["hires"] = { FakeSource(0.25f, 384_000 / 2, 384_000) }
        sources["odd"] = { FakeSource(0.25f, 11_025, 22_050) }
        allowedRates = setOf(44_100, 48_000, 192_000)
        core.playTracks(tracks("cd", "hires", "odd"))
        untilIdle()
        assertEquals(listOf(44_100, 192_000, 48_000), sinks.map { it.sampleRate })
        for (sink in sinks) {
            assertTrue(sink.closed)
            val loud = sink.data.count { abs(it - 0.25f) < 0.01f }
            assertEquals("half a second at ${sink.sampleRate}", 0.5, loud / sink.sampleRate.toDouble(), 0.02)
        }
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `starting something else stops the first sound first`() {
        sources["a"] = { FakeSource(0.25f, Int.MAX_VALUE) }
        core.playTracks(tracks("a"))
        until("sound") { sinks.size == 1 && sinks[0].data.size > 10_000 }
        core.playSpecial("Test sound") { FakeSource(0.5f, Int.MAX_VALUE) }
        until("the second sound") { sinks.size == 2 && sinks[1].data.size > 10_000 }
        assertTrue(sinks[0].closed)
        assertEquals("Test sound", core.state.value.trackTitle)
        assertNull(core.state.value.track)
        assertEquals("the queue is kept", 1, core.state.value.queue.size)
        core.stop()
        core.resume()
        until("the file again") { sinks.size == 3 && sinks[2].data.size > 10_000 }
        assertTrue(sinks[1].closed)
        assertTrue(core.state.value.isLocalTrack)
        core.stop(clear = true)
        assertTrue(core.state.value.queue.isEmpty())
        until("everything is closed") { open.get() == 0 && sinks.all { it.closed } }
    }

    @Test
    fun `quick commands never leave two sounds or a wrong state`() {
        for (name in listOf("a", "b")) sources[name] = { FakeSource(0.25f, 48_000 * 60) }
        repeat(60) {
            core.playTracks(tracks("a", "b"))
            if (it % 2 == 0) core.pause()
            if (it % 3 == 0) core.next()
            if (it % 5 == 0) core.stop()
            if (it % 7 == 0) core.seekTo(10_000)
            if (it % 4 == 0) core.resume()
        }
        core.playTracks(tracks("a", "b"), 1)
        until("the last command counts") { core.state.value.isPlaying && core.state.value.index == 1 && core.positionMs > 100 }
        assertEquals("one output is left", 1, sinks.count { !it.closed })
        core.stop()
        until("nothing is left") { sinks.all { it.closed } && open.get() == 0 }
    }

    @Test
    fun `the sound changes while playing`() {
        sources["a"] = { FakeSource(0.1f, Int.MAX_VALUE) }
        core.playTracks(tracks("a"))
        until("sound") { sinks.size == 1 && sinks[0].data.size > 5_000 }
        core.setSetup(DspSetup(DspConfig(limiterEnabled = false, outputGainDb = 6f)))
        until("twice as loud") { abs(sinks[0].data.last() - 0.1995f) < 0.001f }
        core.setVolume(0.25f)
        assertEquals(0.25f, volumes.last(), 0f)
    }

    @Test
    fun `opens a new output if the old one is gone`() {
        sources["a"] = { FakeSource(0.25f, 48_000 * 60) }
        core.playTracks(tracks("a"))
        until("sound") { core.positionMs > 400 }
        sinks[0].dead = true
        until("a second output") { sinks.size == 2 && sinks[1].data.size > 5_000 }
        assertTrue(sinks[0].closed)
        assertTrue("goes on in the file", core.positionMs in 400..3_000)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `echoes end naturally`() = checkEcho()

    @Test
    fun `an output that runs dry does not cut echoes off`() {
        speed = 100_000
        checkEcho()
    }

    private fun checkEcho() {
        sources["a"] = { FakeSource(0.25f, 24_000) }
        core.setSetup(DspSetup(DspConfig(limiterEnabled = false, reverbEnabled = true, reverbWetSignal = 100)))
        core.playTracks(tracks("a"))
        untilIdle()
        val tail = sinks[0].data.size - 24_000
        assertTrue("tail of $tail frames", tail > 9_600)
        assertTrue("fades out", abs(sinks[0].data[sinks[0].data.size - 1]) < 1e-3f)
    }

    @Test
    fun `stopping ends a source that is still waiting`() {
        core.playSpecial("App", capturedApp = "music.app") { isCancelled ->
            while (!isCancelled()) Thread.sleep(1)
            throw PlaybackException("nothing came")
        }
        until("it waits") { core.state.value.isActive }
        Thread.sleep(20)
        core.stop()
        core.playSpecial("Demo") { FakeSource(0.5f, Int.MAX_VALUE) }
        until("the next sound") { sinks.size == 1 && sinks[0].data.size > 2_000 }
        assertTrue("giving up on request is not an error", errors.isEmpty())
    }

    @Test
    fun `capture is stopped instead of paused`() {
        core.playSpecial("App", capturedApp = "music.app") { FakeSource(0.5f, Int.MAX_VALUE) }
        until("sound") { sinks.size == 1 && sinks[0].data.size > 2_000 }
        assertTrue(core.state.value.isCapture)
        core.pause()
        assertFalse(core.state.value.isActive)
        assertFalse(core.state.value.isCapture)
    }
}
