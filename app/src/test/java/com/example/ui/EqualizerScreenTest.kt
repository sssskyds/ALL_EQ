package com.example.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.example.model.DspConfig
import com.example.model.EqMode
import com.example.model.FilterType
import com.example.model.OutputRoute
import com.example.model.ParametricFilter
import com.example.model.PresetCatalog
import com.example.ui.components.GraphNode
import com.example.ui.components.GraphScale
import com.example.ui.components.plotArea
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class EqualizerScreenTest : ScreenTest() {
    /** Where things are in the graph while it shows up to 12 dB. */
    private fun TouchInjectionScope.scale() = GraphScale(plotArea(Size(width.toFloat(), height.toFloat())), 12f)

    @Test
    fun `swiping up on the curve or the sliders scrolls and changes nothing`() {
        open()
        val before = config
        val top = node("eq_curve_canvas").fetchSemanticsNode().positionInRoot.y
        node("eq_curve_canvas").performTouchInput { swipe(center, center.copy(y = center.y - 400f), 200) }
        compose.waitForIdle()
        val afterCurve = node("eq_curve_canvas").fetchSemanticsNode().positionInRoot.y
        assertTrue("moved from $top to $afterCurve", afterCurve < top - 200)

        val row = node("fader_row").performScrollTo().fetchSemanticsNode().positionInRoot.y
        // At the upper end of a slider, away from its handle in the middle.
        node("eq_fader_3").performTouchInput { swipe(Offset(centerX, height * 0.2f), Offset(centerX, height * 0.2f - 300f), 200) }
        compose.waitForIdle()
        assertTrue(node("fader_row").fetchSemanticsNode().positionInRoot.y != row)
        assertEquals(before, config)
    }

    @Test
    fun `a quick stroke over the curve skips no band`() {
        open(speaker(DspConfig(eqMode = EqMode.ISO_31, bandGains = List(31) { 0f })))
        node("eq_curve_canvas").performTouchInput {
            val y = height * 0.2f
            // From the edge of the card, left of the curve.
            down(Offset(2f, y))
            // Only three events for 31 bands.
            moveTo(Offset(width * 0.4f, y))
            moveTo(Offset(width * 0.7f, y))
            moveTo(Offset(width - 12f, y))
            up()
        }
        compose.waitForIdle()
        assertTrue("${config.bandGains}", config.bandGains.all { it > 4f })
        // The whole stroke is one step back.
        node("undo_button").performClick()
        assertTrue(config.bandGains.all { it == 0f })
        node("redo_button").performClick()
        assertTrue(config.bandGains.all { it > 4f })
    }

    @Test
    fun `sliders move with their handle, a tap and a double tap`() {
        open()
        node("fader_row").performScrollTo()
        node("eq_fader_2").performTouchInput {
            // The handle is in the middle.
            down(center)
            repeat(10) { moveBy(Offset(0f, -10f)) }
            up()
        }
        val dragged = config.bandGains[2]
        assertTrue("$dragged", dragged in 2f..10f && dragged * 2 % 1 == 0f)
        node("eq_fader_4").performTouchInput { click(Offset(centerX, height * 0.75f)) }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        assertTrue("${config.bandGains[4]}", config.bandGains[4] < -4f)
        node("eq_fader_4").performTouchInput { doubleClick(center) }
        compose.waitForIdle()
        assertEquals(0f, config.bandGains[4])
        assertTrue("others stay", config.bandGains.filterIndexed { i, _ -> i != 2 }.all { it == 0f })
    }

    @Test
    fun `sliders and curve can be used with a screen reader`() {
        open(speaker(DspConfig(bandGains = listOf(3f) + List(9) { 0f })))
        val slider = node("eq_fader_0").fetchSemanticsNode().config
        assertEquals(listOf("31 Hz"), slider.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals("+3.0 dB", slider.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(ProgressBarRangeInfo(3f, -12f..12f, 23), slider.getOrNull(SemanticsProperties.ProgressBarRangeInfo))
        node("eq_fader_0").performSemanticsAction(SemanticsActions.SetProgress) { it(5.2f) }
        assertEquals(5f, config.bandGains[0])
        node("eq_fader_0").performCustomAccessibilityActionWithLabel("Set to zero")
        assertEquals(0f, config.bandGains[0])
        val graph = node("eq_curve_canvas").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)!!.single()
        assertTrue(graph, graph.contains("60 hertz") && graph.contains("4 kilohertz 0 decibels"))
    }

    @Test
    fun `compare two sounds at the same loudness`() {
        open(speaker(DspConfig(bandGains = List(10) { 6f }, autoHeadroomProtection = false, activePresetId = PresetCatalog.CUSTOM_UNSAVED_ID)))
        node("compare_button").performClick()
        node("comparison_bar").assertIsDisplayed()
        node("compare_a").assertIsSelected()
        until("the difference is shown") { shows("A is turned down by 6.0 dB") }
        node("compare_b").performClick().assertIsSelected()
        assertTrue(state.comparison!!.playingOther)
        assertEquals("the settings stay", 6f, config.bandGains[0])
        node("compare_keep").performClick()
        compose.waitForIdle()
        assertNull(state.comparison)
        assertEquals(0f, config.bandGains[0])
        node("undo_button").performClick()
        assertEquals(6f, config.bandGains[0])
    }

    @Test
    fun `parametric filters can be added, moved, changed and deleted`() {
        open()
        compose.runOnIdle { controller.selectEqMode(EqMode.PARAMETRIC) }
        compose.waitForIdle()
        node("add_filter").performScrollTo().performClick()
        assertEquals(1000f, config.parametricFilters.single().frequencyHz)

        // Drag the dot from the middle to the upper right.
        node("eq_curve_canvas").performScrollTo().performTouchInput {
            val dot = scale().at(GraphNode(1000f, 0f))
            swipe(dot, dot + Offset(width * 0.2f, -height * 0.2f), 300)
        }
        compose.waitForIdle()
        val moved = config.parametricFilters.single()
        assertTrue("$moved", moved.frequencyHz > 2500f && moved.gainDb > 3f)

        node("slider_filter_q").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        assertEquals(ParametricFilter.MAX_Q, config.parametricFilters.single().q)
        node("filter_type_high_pass").performScrollTo().performClick()
        assertEquals(FilterType.HIGH_PASS, config.parametricFilters.single().type)
        assertFalse("a high pass has no gain", exists("slider_filter_gain"))
        node("filter_1_switch").performScrollTo().performClick()
        assertFalse(config.parametricFilters.single().enabled)
        node("delete_filter").performScrollTo().performClick()
        assertTrue(config.parametricFilters.isEmpty())
        node("undo_button").performClick()
        assertEquals(1, config.parametricFilters.size)
    }

    @Test
    fun `the dots of parametric filters lie on the curve, also with a preamp`() {
        open(speaker(DspConfig(eqMode = EqMode.PARAMETRIC, parametricPreampDb = -6f, parametricFilters = listOf(ParametricFilter(frequencyHz = 632.5f, gainDb = 6f, q = 4f)))))
        // +6 dB on top of -6 dB is in the middle of the graph.
        node("eq_curve_canvas").performTouchInput { swipe(scale().at(GraphNode(632.5f, 0f)), scale().at(GraphNode(632.5f, -6f)), 300) }
        compose.waitForIdle()
        val filter = config.parametricFilters.single()
        assertTrue("$filter", filter.gainDb in -0.5f..0.5f && filter.frequencyHz in 620f..645f)
        assertEquals("the preamp stays", -6f, config.parametricPreampDb)
    }

    @Test
    fun `swiping up on a filter that is not selected scrolls`() {
        open(speaker(DspConfig(eqMode = EqMode.PARAMETRIC, parametricFilters = listOf(ParametricFilter(frequencyHz = 100f), ParametricFilter(frequencyHz = 632.5f)))))
        node("filter_1").performScrollTo()
        val before = config
        val top = node("eq_curve_canvas").performScrollTo().fetchSemanticsNode().positionInRoot.y
        // The first one is selected.
        node("eq_curve_canvas").performTouchInput {
            val dot = scale().at(GraphNode(632.5f, 0f))
            swipe(dot, dot.copy(y = dot.y - 350f), 200)
        }
        compose.waitForIdle()
        assertEquals(before, config)
        assertTrue(node("eq_curve_canvas").fetchSemanticsNode().positionInRoot.y < top)
    }

    @Test
    fun `a wrong output is pointed out`() {
        open()
        assertFalse(exists("route_banner"))
        node("route_headset").performClick()
        compose.waitForIdle()
        node("route_banner").assertIsDisplayed()
        compose.onNodeWithText("Use Speaker").performClick()
        compose.waitForIdle()
        assertEquals(OutputRoute.SPEAKER, state.route)
        assertFalse(exists("route_banner"))
    }
}
