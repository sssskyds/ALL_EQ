package com.example.audio

import com.example.audio.hal.HalMode
import com.example.audio.hal.HalStatus
import com.example.audio.hal.SpatialMethod

/** Everything the app knows about how sound is processed right now, and the words for it. */
data class EngineDiagnostics(
    val running: Boolean = false,
    /** False while the master switch is off. */
    val processing: Boolean = true,
    val hal: HalStatus = HalStatus(),
    val output: AudioOutput = AudioOutput(),
    val localPcmActive: Boolean = false,
    val localPcmSession: Int = 0,
    val localPcmFormat: String = "",
    /** The app whose sound is processed inside this app. */
    val capturedApp: String? = null,
    val foregroundServiceRunning: Boolean = false,
    /** Names of the apps in [hal], by package. */
    val appNames: Map<String, String> = emptyMap()
) {
    /** False only if an effect exists and another app controls it. Without any effect there is nothing to control. */
    val hasControl: Boolean get() = !hal.blocked

    private val direct: Boolean get() = localPcmActive || capturedApp != null
    private val info get() = hal.sessions.firstOrNull { it.hasControl && !it.isMuted }?.info

    val isAttached: Boolean get() = direct || info != null
    val spatialHalActive: Boolean get() = !direct && (info?.spatial ?: SpatialMethod.NONE) != SpatialMethod.NONE
    val reverbHalActive: Boolean get() = !direct && info?.reverb == true

    /** The phone only offers its own simple equalizer for other apps. */
    val isBasicEqualizer: Boolean get() = !direct && info?.isBasic == true

    private fun name(packageName: String?): String =
        packageName?.let { appNames[it] ?: it.substringAfterLast('.') } ?: "Unknown app"

    /** What is being processed. */
    val sessionLabel: String
        get() = when {
            capturedApp != null -> name(capturedApp)
            localPcmActive -> "Player in this app"
            !running -> "Stopped"
            hal.sessions.any { it.id == 0 } -> "All apps"
            hal.sessions.isNotEmpty() -> hal.sessions.map { name(it.packageName) }.distinct().joinToString()
            hal.mode == HalMode.SESSIONS -> "Waiting for a music app"
            else -> "All apps"
        }

    /** What does the processing. */
    val activeEngineType: String
        get() {
            val i = info
            return when {
                direct -> "Full effects" + if (localPcmFormat.isEmpty()) "" else " ($localPcmFormat)"
                !running -> "Off"
                i == null -> "Standby"
                i.isBasic -> "Phone equalizer, ${i.bandCount} bands"
                else -> "Android effects, ${i.bandCount} bands"
            }
        }

    val latencyMs: Int? get() = if (direct) null else info?.latencyMs

    val statusMessage: String
        get() = when {
            capturedApp != null -> "${name(capturedApp)} plays through all effects of this app"
            localPcmActive -> "Your file plays through all effects of this app"
            !running -> "Engine stopped. Turn the power on to start it."
            !processing -> "Bypassed. You hear the original sound."
            hal.blocked -> "Another equalizer controls the sound. Close it or switch it off there."
            hal.sessions.isEmpty() && hal.mode == HalMode.SESSIONS && hal.globalRefused ->
                "This phone does not allow one effect for all apps. Start music in an app that supports equalizers."
            hal.sessions.isEmpty() && hal.mode == HalMode.SESSIONS -> "Start music in an app that supports equalizers."
            isBasicEqualizer -> "This phone only allows its own ${info?.bandCount}-band equalizer for other apps."
            else -> "Active for ${sessionLabel.replaceFirstChar { if (sessionLabel == "All apps") it.lowercase() else it.toString() }}"
        }
}
