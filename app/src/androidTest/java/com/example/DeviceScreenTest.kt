package com.example

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.IdlingPolicies
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.audio.ViperEngineHolder
import com.example.data.ProfileBundle
import com.example.model.DspConfig
import com.example.model.EqMode
import com.example.model.ParametricFilter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/**
 * The dialogs with text fields, which only a real Android can show. Everything else of the interface is tested without
 * a device, in `src/test`.
 */
@RunWith(AndroidJUnit4::class)
class DeviceScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val controller get() = ViperEngineHolder.get(compose.activity).controller
    private val state get() = controller.state.value
    private lateinit var before: ProfileBundle

    @Before
    fun start() {
        // Emulators can be very slow.
        IdlingPolicies.setMasterPolicyTimeout(5, TimeUnit.MINUTES)
        compose.waitUntil("the settings are loaded", 60_000) { state.loaded }
        before = controller.backup()
        compose.runOnIdle { controller.restore(ProfileBundle()) }
    }

    /** The settings of the phone's user come back. */
    @After
    fun tearDown() = compose.runOnIdle { controller.restore(before) }

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    @Test
    fun saveAndUpdateAPreset() {
        compose.runOnIdle { controller.edit { it.copy(reverbEnabled = true, bandGains = List(10) { 3f }) } }
        node("save_preset_button").performClick()
        node("dialog_confirm_save_preset").assertIsNotEnabled()
        node("dialog_preset_name_input").performTextInput("My sound")
        node("dialog_preset_notes_input").performTextInput("For the evening")
        node("dialog_confirm_save_preset").assertIsEnabled().performClick()
        compose.waitForIdle()
        val preset = state.stored.customPresets.single()
        assertEquals("My sound", preset.name)
        assertEquals("For the evening", preset.subtitle)
        assertTrue(preset.fullConfig!!.reverbEnabled)
        assertFalse(state.isPresetChanged)

        compose.runOnIdle { controller.edit { it.copy(reverbWetSignal = 70) } }
        node("save_preset_button").performClick()
        node("dialog_update_preset").performClick()
        compose.waitForIdle()
        assertEquals(70, state.stored.customPresets.single().fullConfig!!.reverbWetSignal)
        assertFalse(state.isPresetChanged)
    }

    @Test
    fun typeTheValuesOfAFilter() {
        compose.runOnIdle { controller.edit { DspConfig(eqMode = EqMode.PARAMETRIC, parametricFilters = listOf(ParametricFilter())) } }
        node("slider_filter_frequency_value").performScrollTo().performClick()
        node("number_input").performTextReplacement("30000")
        node("number_done").assertIsNotEnabled()
        node("number_input").performTextReplacement("3456")
        node("number_done").assertIsEnabled().performClick()
        assertEquals(3456f, state.config.parametricFilters.single().frequencyHz)

        node("slider_filter_gain_value").performScrollTo().performClick()
        node("number_input").performTextReplacement("-4,5")
        node("number_done").performClick()
        assertEquals(-4.5f, state.config.parametricFilters.single().gainDb)

        node("slider_preamp_value").performScrollTo().performClick()
        node("number_input").performTextReplacement("-3")
        node("number_done").performClick()
        assertEquals(-3f, state.config.parametricPreampDb)
    }

    @Test
    fun chooseAnAppForARule() {
        val settings = "com.android.settings"
        compose.runOnIdle { controller.edit { it.copy(bandGains = List(10) { 2f }) } }
        node("nav_system").performClick()
        node("add_per_app_rule_button").performScrollTo().performClick()
        compose.waitUntil("the apps are listed", 60_000) { compose.onAllNodesWithTag("app_list").fetchSemanticsNodes().isNotEmpty() }
        node("app_search_input").performTextInput(settings)
        compose.waitUntil("the app is found", 60_000) { compose.onAllNodesWithTag("app_$settings").fetchSemanticsNodes().isNotEmpty() }
        node("app_$settings").performClick()
        node("rule_current_sound").performClick()
        compose.waitForIdle()
        val rule = state.stored.perAppRules.single()
        assertEquals(settings, rule.packageName)
        assertTrue(rule.appLabel.isNotBlank() && rule.appLabel != settings)
        assertEquals(List(10) { 2f }, rule.customConfig!!.bandGains)
        node("rule_$settings").performScrollTo()
    }
}
