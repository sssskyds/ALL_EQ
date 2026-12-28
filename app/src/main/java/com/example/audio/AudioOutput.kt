package com.example.audio

import com.example.model.OutputRoute

/** Where music is playing right now. */
data class AudioOutput(
    val route: OutputRoute = OutputRoute.SPEAKER,
    val deviceName: String = "Phone speaker",
    /** Surround effects for two ears only make sense here. */
    val isHeadphones: Boolean = false,
    val sampleRate: Int = 48_000
)
