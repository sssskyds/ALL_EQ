package com.example.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.example.model.DspConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectsScreenTest : ScreenTest() {
    @Test
    fun `every effect has its own switch`() {
        open()
        node("nav_fx_rack").performClick()
        fun toggle(section: String, tag: String, isOn: (DspConfig) -> Boolean) {
            node("fx_section_$section").performScrollTo().performClick()
            val before = config
            node(tag).performScrollTo().performClick()
            compose.waitForIdle()
            assertTrue("$tag turns on", isOn(config))
            node(tag).performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals("$tag changes nothing else", before, config)
        }
        toggle("tone", "switch_viper_clarity") { it.clarityEnabled }
        toggle("tone", "switch_vse") { it.vseEnabled }
        toggle("tone", "switch_dynamic_system") { it.dynamicSystemEnabled }
        toggle("tone", "switch_tube_6n1j") { it.tube6n1jEnabled && !it.analogXEnabled }
        toggle("tone", "switch_analogx") { it.analogXEnabled && !it.tube6n1jEnabled }
        toggle("spatial", "switch_field_surround") { it.virtualizerEnabled && !it.vheEnabled }
        toggle("spatial", "switch_vhe") { it.vheEnabled && !it.virtualizerEnabled }
        toggle("spatial", "switch_haas") { it.differentialSurroundEnabled }
        toggle("spatial", "switch_imager") { it.stereoImagerEnabled }
        toggle("spatial", "switch_reverb") { it.reverbEnabled }
        toggle("spatial", "switch_modulation_fx") { it.modulationEffect.name != "OFF" }
        toggle("dynamics", "switch_agc") { it.agcEnabled }
        toggle("dynamics", "switch_mbc") { it.mbcEnabled }
        toggle("dynamics", "switch_fet") { it.fetCompressor.enabled }
        toggle("dynamics", "switch_cure_tech") { it.cureTechEnabled && !it.speakerOptimizationEnabled }
        toggle("dynamics", "switch_speaker_opt") { it.speakerOptimizationEnabled && !it.cureTechEnabled }
        node("switch_limiter").performScrollTo().assertIsOn().performClick()
        assertFalse(config.limiterEnabled)
        node("switch_auto_headroom").performScrollTo().assertIsOn().performClick()
        assertFalse(config.autoHeadroomProtection)
    }

    @Test
    fun `the classic enhancers have no common switch that turns all of them on`() {
        open()
        node("nav_fx_rack").performClick()
        node("classic_enhancers").performScrollTo()
        assertNull(node("classic_enhancers").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
        assertFalse(exists("classic_enhancers_off"))
        node("switch_bbe").performScrollTo().performClick()
        assertEquals(DspConfig().classicEnhancers.copy(bbeEnabled = true), config.classicEnhancers)
        node("slider_bbe").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(80f) }
        assertEquals(80, config.classicEnhancers.bbeLevel)
        node("classic_enhancers_off").performScrollTo().performClick()
        assertFalse(config.classicEnhancers.anyEnabled)
        assertEquals("the settings stay", 80, config.classicEnhancers.bbeLevel)
    }

    @Test
    fun `the strength of all effects at once`() {
        open()
        node("eq_preset_intensity_extreme").performScrollTo().performClick()
        assertEquals("EXTREME", config.presetIntensity.name)
        assertEquals("MODERATE", config.bassIntensity.name)
        node("apply_global_intensity_button").performScrollTo().performClick()
        assertEquals(setOf("EXTREME"), config.strengths())
        until("it is confirmed") { shows("All effects are set to Extreme") }
    }

    private fun DspConfig.strengths(): Set<String> {
        val effects = listOf(
            presetIntensity, ddcIntensity, convolverIntensity, vseIntensity, bassIntensity, clarityIntensity, dynamicSystemIntensity, tube6n1jIntensity,
            surroundIntensity, differentialIntensity, imagerIntensity, reverbIntensity, modulationIntensity, mbcIntensity, fetIntensity, speakerOptIntensity,
            masterGateIntensity, analogXLevel, agcStrength, cureTechLevel
        )
        val enhancers = classicEnhancers.run {
            listOf(xBassIntensity, xWideIntensity, bbeIntensity, bbeVivaIntensity, crystalizerIntensity, am3dIntensity, bongioviIntensity)
        }
        return (effects + enhancers).map { it.name }.toSet()
    }

    @Test
    fun `choices, switches and sliders tell what they are`() {
        open()
        val chip = node("eq_mode_fir_10").fetchSemanticsNode().config
        assertEquals(true, chip.getOrNull(SemanticsProperties.Selected))
        assertEquals(Role.RadioButton, chip.getOrNull(SemanticsProperties.Role))
        assertEquals(false, node("eq_mode_iso_31").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
        assertEquals(listOf("Phone Speaker, playing now"), node("route_speaker").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription))

        node("nav_fx_rack").performClick()
        val switch = node("switch_viper_bass").assertIsOff().fetchSemanticsNode().config
        assertEquals(Role.Switch, switch.getOrNull(SemanticsProperties.Role))
        assertTrue("the whole head is the switch", switch.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "ViPER Bass" })
        node("switch_viper_bass").performClick().assertIsOn()
        val slider = node("slider_bass_strength").performScrollTo().fetchSemanticsNode().config
        assertEquals(listOf("Bass boost"), slider.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals("55%", slider.getOrNull(SemanticsProperties.StateDescription))
    }
}
