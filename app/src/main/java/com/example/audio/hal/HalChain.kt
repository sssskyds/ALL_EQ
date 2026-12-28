package com.example.audio.hal

import com.example.audio.dsp.DspSetup
import com.example.model.HalPrecision

/** How surround effects reach other apps. */
enum class SpatialMethod(val label: String) {
    NONE("off"),
    VIRTUALIZER("phone's virtualizer"),
    WIDENING("stereo widening")
}

data class HalChainInfo(
    val bandCount: Int,
    val latencyMs: Int,
    /** Only the phone's own simple equalizer is available: a few bands and no dynamics. */
    val isBasic: Boolean = false,
    val spatial: SpatialMethod = SpatialMethod.NONE,
    val reverb: Boolean = false
)

/** The Android effects on one audio session. All calls come from the engine's thread. */
interface HalChain {
    val info: HalChainInfo

    /** Sends what has changed since the last call. */
    fun apply(setup: DspSetup, headphones: Boolean)

    fun setEnabled(enabled: Boolean)

    /** False while another app holds the same effect on this session. */
    fun hasControl(): Boolean

    fun release()
}

data class HalRequest(
    /** 0 is everything the phone plays. */
    val sessionId: Int,
    val precision: HalPrecision,
    val sampleRate: Int,
    /** Null for an effect that only mutes the session. */
    val setup: DspSetup?,
    val headphones: Boolean
)

fun interface HalChainFactory {
    /** Null if the phone allows no effect on this session. [onControlChange] may be called from any thread. */
    fun create(request: HalRequest, onControlChange: (granted: Boolean) -> Unit): HalChain?
}

/** What other apps should sound like. */
data class SystemSound(
    /** False is bypass: effects stay attached but do nothing. */
    val enabled: Boolean,
    /** One effect for everything the phone plays, instead of one per announced audio session. */
    val globalMix: Boolean,
    val precision: HalPrecision,
    /** The sound that is heard and edited now, including the rule of the app that is playing. */
    val current: DspSetup,
    /** The user's own profile for this output, for apps without a rule. */
    val base: DspSetup = current,
    val byPackage: Map<String, DspSetup> = emptyMap()
)

enum class HalMode { STOPPED, GLOBAL, SESSIONS }

data class HalSession(
    val id: Int,
    val packageName: String?,
    val info: HalChainInfo,
    val hasControl: Boolean,
    /** Silent, because the app is captured and heard through this app instead. */
    val isMuted: Boolean = false
)

data class HalStatus(
    val mode: HalMode = HalMode.STOPPED,
    val sessions: List<HalSession> = emptyList(),
    /** The phone refused one effect for everything, so each app gets its own. */
    val globalRefused: Boolean = false
) {
    /** An effect exists, but another app controls it. */
    val blocked: Boolean get() = sessions.any { !it.hasControl }
}
