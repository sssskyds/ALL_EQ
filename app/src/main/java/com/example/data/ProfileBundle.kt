package com.example.data

import com.example.model.AppSettings
import com.example.model.ConvolverPreset
import com.example.model.DdcProfile
import com.example.model.DspConfig
import com.example.model.OutputRoute
import com.example.model.PerAppProfileRule
import com.example.model.SoundPreset

/** Content of a `.viperfx` file: one shared profile with what it needs, or a complete backup. */
data class ProfileBundle(
    val presets: List<SoundPreset> = emptyList(),
    val ddcs: List<DdcProfile> = emptyList(),
    val convolvers: List<ConvolverPreset> = emptyList(),
    val rules: List<PerAppProfileRule> = emptyList(),
    /** Only in complete backups. */
    val routes: Map<OutputRoute, DspConfig> = emptyMap(),
    val settings: AppSettings? = null
) {
    val isBackup: Boolean get() = routes.isNotEmpty() || settings != null
}
