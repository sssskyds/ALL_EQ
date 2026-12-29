package com.example.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import com.example.data.StoredDspState
import com.example.model.DspConfig
import com.example.model.EqMode
import com.example.model.OutputRoute
import com.example.model.PerAppProfileRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class LayoutTest : ScreenTest() {
    @Test
    fun `the power button keeps its size next to long names`() {
        open()
        edit { it.copy(bassEnabled = true) }
        compose.runOnIdle { controller.savePreset("Late night listening on the couch with IEMs", "") }
        for (route in OutputRoute.entries) {
            compose.runOnIdle { controller.selectRoute(route) }
            compose.waitForIdle()
            val button = node("master_power_button").assertIsDisplayed().fetchSemanticsNode()
            val density = button.layoutInfo.density.density
            val bounds = button.boundsInRoot
            assertTrue("$route: ${bounds.width / density} x ${bounds.height / density} dp", bounds.width / density > 85 && bounds.height / density in 36f..56f)
            assertTrue("$route: on the screen", bounds.right <= 360 * density)
        }
    }

    @Test
    fun `power button and tabs`() {
        open()
        node("master_power_button").assertIsOn().performClick()
        node("master_power_button").assertIsOff()
        assertFalse(state.settings.masterEnabled)
        node("header_status").assertIsDisplayed()
        for (tab in ViperTab.entries) node(tab.tag).performClick().assertIsSelected()
        node("master_power_button").performClick()
        assertTrue(state.settings.masterEnabled)
    }

    /** Looks at every text of a screen, also at those further down. */
    private fun cutTexts(): List<String> {
        val texts = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
        return texts.mapNotNull { text ->
            val layouts = mutableListOf<TextLayoutResult>()
            text.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.firstOrNull() ?: return@mapNotNull null
            val letters = layout.layoutInput.text.text
            val lines = 0 until layout.lineCount
            val isShortened = layout.multiParagraph.didExceedMaxLines || lines.any(layout::isLineEllipsized) || lines.any { layout.getLineRight(it) > layout.size.width + 1f }
            val isWordBroken = lines.map(layout::getLineEnd).any { it in 1 until letters.length && letters[it - 1].isLetterOrDigit() && letters[it].isLetterOrDigit() }
            letters.takeIf { isShortened || isWordBroken }
        }
    }

    private fun checkAllScreens() {
        open(StoredDspState(routeConfigs = mapOf(OutputRoute.SPEAKER to DspConfig(bassEnabled = true, virtualizerEnabled = true, mbcEnabled = true, activePresetId = "viper_bass")),
            perAppRules = listOf(PerAppProfileRule("r1", "Good Music", "org.example.music", "vocal_clarity", null))))
        val cut = mutableMapOf<String, List<String>>()
        fun check(name: String) {
            compose.waitForIdle()
            cutTexts().takeIf { it.isNotEmpty() }?.let { cut[name] = it }
        }
        check("Equalizer")
        compose.runOnIdle { controller.selectEqMode(EqMode.PARAMETRIC) }
        node("add_filter").performScrollTo().performClick()
        check("Parametric equalizer")
        node("nav_fx_rack").performClick()
        for (section in listOf("tone", "spatial", "dynamics")) {
            node("fx_section_$section").performScrollTo().performClick()
            check("Effects, $section")
        }
        node("nav_profiles").performClick()
        for (kind in listOf("presets", "ddc", "convolver")) {
            node("profiles_subtab_$kind").performClick()
            check("Profiles, $kind")
        }
        node("nav_system").performClick()
        check("System")
        // Names of presets can be longer than the screen is wide.
        val names = state.stored.allPresets.map { it.name } + state.presetName
        assertEquals(emptyMap<String, List<String>>(), cut.mapValues { (_, texts) -> texts - names.toSet() }.filterValues { it.isNotEmpty() })
    }

    @Test
    fun `no text is cut off`() = checkAllScreens()

    @Test
    fun `no text is cut off with large letters`() {
        RuntimeEnvironment.setFontScale(1.5f)
        checkAllScreens()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun `no text is cut off on a small phone`() = checkAllScreens()

    @Test
    @Config(qualifiers = "w900dp-h420dp-land-xhdpi")
    fun `no text is cut off in landscape`() = checkAllScreens()
}
