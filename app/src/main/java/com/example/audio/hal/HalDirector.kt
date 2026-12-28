package com.example.audio.hal

import com.example.audio.dsp.DspSetup

/**
 * Decides which audio sessions get which effects. It has no Android classes; every call has to come from one thread.
 *
 * - Global: one chain on session 0 for everything. If the phone refuses that, it works per app instead.
 * - Per app: one chain for every session an app has announced, with that app's rule or the user's own profile.
 *
 * If another app takes over an effect, a few attempts are made to get it back. After that the engine waits for the
 * user to change something, so that two equalizers do not fight forever.
 */
class HalDirector(
    private val factory: HalChainFactory,
    private val later: (delayMs: Long, work: () -> Unit) -> Unit,
    private val onStatus: (HalStatus) -> Unit
) {
    /** [setup] is null for a session that is muted. */
    private class Target(val packageName: String?, val setup: DspSetup?)

    private class Active(val packageName: String?, val mutes: Boolean, val chain: HalChain) {
        var hasControl = true
    }

    private class Reclaim {
        var pending = false
        var attempts = 0
    }

    private var running = false
    private var sound: SystemSound? = null
    private var sampleRate = 48_000
    private var headphones = false
    private var ownPlayer = false
    private var captured: String? = null
    private var muteCaptured = false
    private var globalRefused = false

    /** Announced sessions and their apps, the most recent one last. */
    private val sessions = LinkedHashMap<Int, String?>()
    private val refused = HashSet<Int>()
    private val chains = LinkedHashMap<Int, Active>()
    private val reclaims = HashMap<Int, Reclaim>()
    private var published: HalStatus? = null

    fun start() {
        running = true
        globalRefused = false
        refused.clear()
        reclaims.clear()
        update()
    }

    /** Releases every effect. [start] brings them back. */
    fun stop() {
        running = false
        update()
    }

    fun setSound(next: SystemSound) {
        val old = sound
        if (old == next) return
        sound = next
        if (old?.precision != next.precision) releaseAll()
        if (old?.globalMix != next.globalMix) globalRefused = false
        for ((id, active) in chains) if (!active.hasControl) {
            reclaims[id]?.attempts = 0
            reclaimLater(id)
        }
        update()
    }

    /** The phone switched to another output. Effects are rebuilt, because its sample rate decides their bands. */
    fun setOutput(sampleRate: Int, headphones: Boolean) {
        this.sampleRate = sampleRate
        this.headphones = headphones
        releaseAll()
        globalRefused = false
        refused.clear()
        update()
    }

    /** The app's own player has its own signal chain. A global effect would process its sound a second time. */
    fun setOwnPlayerActive(active: Boolean) {
        if (ownPlayer == active) return
        ownPlayer = active
        update()
    }

    /**
     * Capture mode plays one app through this app's own signal chain. The app gets no effect here, and with [mute] its
     * own sound is silenced. A global effect would process the result again, so other apps get one each meanwhile.
     */
    fun setCapture(packageName: String?, mute: Boolean) {
        if (captured == packageName && muteCaptured == mute) return
        captured = packageName
        muteCaptured = mute
        refused.clear()
        update()
    }

    fun openSession(id: Int, packageName: String?) {
        if (id <= 0) return
        refused.remove(id)
        sessions.remove(id)
        sessions[id] = packageName
        // Some players announce a new session for every track and never close the old one.
        if (packageName != null) sessions.filterValues { it == packageName }.keys.toList().dropLast(MAX_PER_APP).forEach(sessions::remove)
        while (sessions.size > MAX_SESSIONS) sessions.remove(sessions.keys.first())
        update()
    }

    fun closeSession(id: Int) {
        refused.remove(id)
        if (sessions.containsKey(id)) {
            sessions.remove(id)
            update()
        }
    }

    /** Apps with an announced session, the most recent one last. */
    fun announcedPackages(): List<String> = sessions.values.filterNotNull().asReversed().distinct().asReversed()

    private fun update() {
        val s = sound
        val wanted = if (running && s != null) targets(s) else emptyMap()
        chains.filter { (id, active) -> wanted[id].let { it == null || (it.setup == null) != active.mutes } }.keys.toList().forEach(::release)

        if (s != null) for ((id, target) in wanted) {
            val enabled = target.setup == null || s.enabled && !(id == GLOBAL && ownPlayer)
            // Nothing is attached before it is needed.
            val active = chains[id] ?: if (enabled) open(id, target, s) else null
            if (active == null) {
                if (enabled) {
                    if (id == GLOBAL) {
                        globalRefused = true
                        return update()
                    }
                    refused.add(id)
                }
                continue
            }
            if (active.hasControl && !active.chain.hasControl()) lost(id, active)
            if (active.hasControl) {
                target.setup?.let { active.chain.apply(it, headphones) }
                active.chain.setEnabled(enabled)
            }
        }
        publish()
    }

    private fun targets(s: SystemSound): Map<Int, Target> {
        if (s.globalMix && !globalRefused && captured == null) return mapOf(GLOBAL to Target(null, s.current))
        val targets = LinkedHashMap<Int, Target>()
        for ((id, app) in sessions) when {
            id in refused -> {}
            captured == null || app != captured -> targets[id] = Target(app, s.byPackage[app] ?: s.base)
            muteCaptured -> targets[id] = Target(app, null)
        }
        return targets
    }

    private fun open(id: Int, target: Target, s: SystemSound): Active? {
        var active: Active? = null
        val chain = factory.create(HalRequest(id, s.precision, sampleRate, target.setup, headphones)) { granted ->
            later(0) { active?.let { if (chains[id] === it) controlChanged(id, it, granted) } }
        } ?: return null
        return Active(target.packageName, target.setup == null, chain).also {
            active = it
            chains[id] = it
        }
    }

    private fun controlChanged(id: Int, active: Active, granted: Boolean) {
        if (granted == active.hasControl) return
        if (granted) {
            // The other app has left its own settings in the effect, so it is set up from scratch.
            release(id)
            update()
        } else {
            lost(id, active)
            publish()
        }
    }

    private fun lost(id: Int, active: Active) {
        active.hasControl = false
        reclaimLater(id)
    }

    private fun reclaimLater(id: Int) {
        val r = reclaims.getOrPut(id) { Reclaim() }
        if (r.pending || r.attempts >= MAX_RECLAIMS) return
        r.pending = true
        later(RECLAIM_DELAY_MS) {
            r.pending = false
            if (reclaims[id] === r && chains[id]?.hasControl == false) {
                r.attempts++
                release(id)
                update()
            }
        }
    }

    private fun release(id: Int) {
        chains.remove(id)?.chain?.release()
    }

    private fun releaseAll() = chains.keys.toList().forEach(::release)

    private fun publish() {
        val status = HalStatus(
            mode = when {
                !running -> HalMode.STOPPED
                sound?.globalMix != false && !globalRefused && captured == null -> HalMode.GLOBAL
                else -> HalMode.SESSIONS
            },
            sessions = chains.map { (id, a) -> HalSession(id, a.packageName, a.chain.info, a.hasControl, a.mutes) },
            globalRefused = globalRefused
        )
        if (status != published) {
            published = status
            onStatus(status)
        }
    }

    companion object {
        const val GLOBAL = 0
        const val RECLAIM_DELAY_MS = 2_500L
        const val MAX_RECLAIMS = 3
        const val MAX_SESSIONS = 8
        const val MAX_PER_APP = 3
    }
}
