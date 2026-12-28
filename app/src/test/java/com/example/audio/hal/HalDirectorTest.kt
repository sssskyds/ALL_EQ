package com.example.audio.hal

import com.example.audio.dsp.DspSetup
import com.example.model.DspConfig
import com.example.model.HalPrecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HalDirectorTest {
    private class FakeChain(val request: HalRequest, val onControl: (Boolean) -> Unit) : HalChain {
        override val info = HalChainInfo(63, 21)
        var setup = request.setup ?: DspSetup(DspConfig())
        var on = false
        var control = true
        var released = false

        override fun apply(setup: DspSetup, headphones: Boolean) {
            check(!released && control)
            this.setup = setup
        }

        override fun setEnabled(enabled: Boolean) {
            check(!released)
            on = enabled
        }

        override fun hasControl() = control
        override fun release() {
            check(!released)
            released = true
        }

        fun takeOver() {
            control = false
            onControl(false)
        }
    }

    private val all = mutableListOf<FakeChain>()
    private val refuse = mutableSetOf<Int>()
    private var newChainsHaveControl = true
    private val queue = mutableListOf<Pair<Long, () -> Unit>>()
    private var now = 0L
    private var status = HalStatus()

    private val director = HalDirector(
        factory = { request, onControl ->
            if (request.sessionId in refuse) null
            else FakeChain(request, onControl).also {
                all += it
                if (!newChainsHaveControl) it.control = false
            }
        },
        later = { delay, work -> queue += now + delay to work },
        onStatus = { status = it }
    )

    private fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = queue.filter { it.first <= end }.minByOrNull { it.first } ?: break
            queue.remove(next)
            now = next.first
            next.second()
        }
        now = end
    }

    private fun live() = all.filter { !it.released }
    private fun setup(gain: Float) = DspSetup(DspConfig(outputGainDb = gain))
    private fun sound(gain: Float = 0f, enabled: Boolean = true, global: Boolean = true, rules: Map<String, DspSetup> = emptyMap(), base: DspSetup = setup(gain)) =
        SystemSound(enabled, global, HalPrecision.BALANCED, setup(gain), base, rules)

    @Test
    fun `global mode uses one effect for everything`() {
        director.setSound(sound())
        assertTrue("nothing before the engine starts", all.isEmpty())
        director.start()
        director.openSession(17, "music.app")
        director.openSession(18, "video.app")
        assertEquals(listOf(0), live().map { it.request.sessionId })
        assertTrue(live().single().on)
        assertEquals(HalMode.GLOBAL, status.mode)

        director.setSound(sound(gain = 3f))
        assertEquals("changes go to the same effect", 1, all.size)
        assertEquals(3f, live().single().setup.config.outputGainDb, 0f)
    }

    @Test
    fun `bypass keeps the effect but switches it off`() {
        director.setSound(sound(enabled = false))
        director.start()
        assertTrue("no effect is attached for nothing", all.isEmpty())
        director.setSound(sound(enabled = true))
        director.setSound(sound(enabled = false))
        assertFalse(live().single().on)
    }

    @Test
    fun `stopping releases everything and starting brings it back`() {
        director.setSound(sound())
        director.start()
        director.stop()
        assertTrue(live().isEmpty())
        assertEquals(HalMode.STOPPED, status.mode)
        director.setSound(sound(gain = 1f))
        director.openSession(5, "music.app")
        assertTrue("stays stopped", live().isEmpty())
        director.start()
        assertEquals(1f, live().single().setup.config.outputGainDb, 0f)
    }

    @Test
    fun `per-app mode gives every app its own sound`() {
        director.setSound(sound(gain = 9f, global = false, base = setup(1f), rules = mapOf("music.app" to setup(2f))))
        director.start()
        assertEquals(HalMode.SESSIONS, status.mode)
        assertTrue(live().isEmpty())
        director.openSession(17, "music.app")
        director.openSession(18, "video.app")
        director.openSession(19, null)
        assertEquals(mapOf(17 to 2f, 18 to 1f, 19 to 1f), live().associate { it.request.sessionId to it.setup.config.outputGainDb })
        director.closeSession(17)
        assertEquals(listOf(18, 19), live().map { it.request.sessionId })
        assertEquals(listOf("video.app"), director.announcedPackages())
    }

    @Test
    fun `switching between modes never leaves two effects on one app`() {
        director.setSound(sound(global = false))
        director.start()
        director.openSession(17, "music.app")
        director.setSound(sound(global = true))
        assertEquals(listOf(0), live().map { it.request.sessionId })
        director.setSound(sound(global = false))
        assertEquals(listOf(17), live().map { it.request.sessionId })
    }

    @Test
    fun `apps are handled one by one when the phone refuses a global effect`() {
        refuse += 0
        director.setSound(sound())
        director.start()
        director.openSession(17, "music.app")
        assertEquals(listOf(17), live().map { it.request.sessionId })
        assertTrue(status.globalRefused)
        assertEquals(HalMode.SESSIONS, status.mode)
        // Another output may allow it again.
        refuse.clear()
        director.setOutput(48_000, false)
        assertEquals(listOf(0), live().map { it.request.sessionId })
        assertFalse(status.globalRefused)
    }

    @Test
    fun `a session that refuses effects is not asked again and again`() {
        var asked = 0
        val d = HalDirector({ r, _ -> if (r.sessionId == 17) asked++; null }, { _, _ -> }, {})
        d.setSound(sound(global = false))
        d.start()
        d.openSession(17, "music.app")
        d.setSound(sound(gain = 1f, global = false))
        d.setSound(sound(gain = 2f, global = false))
        assertEquals(1, asked)
        d.openSession(17, "music.app")
        assertEquals("a new announcement is a new chance", 2, asked)
    }

    @Test
    fun `players that never close sessions do not pile up effects`() {
        director.setSound(sound(global = false))
        director.start()
        for (id in 1..30) director.openSession(id, "leaky.app")
        assertEquals(listOf(28, 29, 30), live().map { it.request.sessionId })
        for (id in 100..120) director.openSession(id, "app$id")
        assertEquals(HalDirector.MAX_SESSIONS, live().size)
        assertEquals(120, live().last().request.sessionId)
    }

    @Test
    fun `the global effect pauses while the own player runs`() {
        director.setSound(sound())
        director.start()
        director.setOwnPlayerActive(true)
        assertFalse(live().single().on)
        director.setSound(sound(gain = 2f))
        assertFalse(live().single().on)
        director.setOwnPlayerActive(false)
        assertTrue(live().single().on)

        director.setSound(sound(global = false))
        director.openSession(17, "music.app")
        director.setOwnPlayerActive(true)
        assertTrue("other apps keep their sound", live().single().on)
    }

    @Test
    fun `a captured app is muted and other apps get their own effect`() {
        director.setSound(sound())
        director.start()
        director.openSession(5, "music.app")
        director.openSession(6, "video.app")
        director.setCapture("music.app", mute = false)
        assertEquals("no effect touches the captured app, and none the result", listOf(6), live().map { it.request.sessionId })
        director.setCapture("music.app", mute = true)
        assertEquals(setOf(5, 6), live().map { it.request.sessionId }.toSet())
        assertEquals(listOf(5), status.sessions.filter { it.isMuted }.map { it.id })
        director.openSession(7, "music.app")
        assertEquals("a new session of the same app too", listOf(5, 7), status.sessions.filter { it.isMuted }.map { it.id })
        director.setSound(sound(enabled = false))
        assertTrue("bypass does not bring the original back", live().filter { it.request.setup == null }.all { it.on })
        director.setSound(sound())

        director.setCapture(null, mute = false)
        assertEquals("one effect for everything again", listOf(0), live().map { it.request.sessionId })
        assertTrue(status.sessions.none { it.isMuted })
    }

    @Test
    fun `an app that cannot be muted is reported as such and gets its effect back afterwards`() {
        director.setSound(sound(global = false))
        director.start()
        director.openSession(5, "music.app")
        refuse += 5
        director.setCapture("music.app", mute = true)
        assertTrue(status.sessions.none { it.isMuted })
        refuse -= 5
        director.setCapture(null, mute = false)
        assertFalse(status.sessions.single().isMuted)
        assertTrue(live().single().on)
    }

    @Test
    fun `a lost effect is taken back and then set up again`() {
        director.setSound(sound(gain = 4f))
        director.start()
        val first = live().single()
        first.takeOver()
        advance(0)
        assertTrue(status.blocked)
        director.setSound(sound(gain = 5f))
        advance(HalDirector.RECLAIM_DELAY_MS)
        assertTrue(first.released)
        assertFalse(status.blocked)
        assertEquals(5f, live().single().setup.config.outputGainDb, 0f)
        assertTrue(live().single().on)
    }

    @Test
    fun `it gives up after a few attempts and tries again when the user changes something`() {
        director.setSound(sound())
        director.start()
        newChainsHaveControl = false
        live().single().takeOver()
        advance(60_000)
        assertEquals(1 + HalDirector.MAX_RECLAIMS, all.size)
        assertTrue(status.blocked)
        advance(60_000)
        assertEquals("no endless fight", 1 + HalDirector.MAX_RECLAIMS, all.size)
        newChainsHaveControl = true
        director.setSound(sound(gain = 1f))
        advance(HalDirector.RECLAIM_DELAY_MS)
        assertFalse(status.blocked)
    }

    @Test
    fun `control that comes back by itself is used at once`() {
        director.setSound(sound(gain = 2f))
        director.start()
        val chain = live().single()
        chain.takeOver()
        advance(0)
        chain.control = true
        chain.onControl(true)
        advance(0)
        assertFalse(status.blocked)
        assertEquals(2, all.size)
        assertEquals(1, live().size)
    }

    @Test
    fun `another output or precision rebuilds the effects`() {
        director.setSound(sound())
        director.start()
        director.setOutput(96_000, true)
        assertEquals(96_000, live().single().request.sampleRate)
        assertTrue(live().single().request.headphones)
        director.setSound(sound().copy(precision = HalPrecision.LOW_LATENCY))
        assertEquals(HalPrecision.LOW_LATENCY, live().single().request.precision)
        assertEquals(3, all.size)
    }

    @Test
    fun `late messages from released effects are ignored`() {
        director.setSound(sound())
        director.start()
        val old = live().single()
        director.setOutput(44_100, false)
        old.onControl(false)
        advance(10_000)
        assertFalse(status.blocked)
        assertEquals(2, all.size)
    }
}
