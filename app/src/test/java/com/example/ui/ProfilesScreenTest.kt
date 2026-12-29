package com.example.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilesScreenTest : ScreenTest() {
    @Test
    fun `save, change, update, delete and take back a preset`() {
        open()
        edit { it.copy(reverbEnabled = true, convolverEnabled = true) }
        compose.runOnIdle { controller.savePreset("My sound", "") }
        compose.waitForIdle()
        val id = state.stored.customPresets.single().id
        assertEquals(id, config.activePresetId)
        assertFalse(state.isPresetChanged)

        edit { it.copy(reverbWetSignal = 70) }
        assertTrue(state.isPresetChanged)
        compose.onAllNodesWithText("changed").assertCountEquals(1)
        compose.runOnIdle { controller.updatePreset(id) }
        compose.waitForIdle()
        assertEquals(70, state.stored.customPresets.single().fullConfig!!.reverbWetSignal)
        assertFalse(state.isPresetChanged)

        node("nav_profiles").performClick()
        node("category_custom").performScrollTo().performClick()
        node("profile_card_$id").assertIsSelected()
        node("preset_menu_$id").performClick()
        node("delete_preset_$id").performClick()
        compose.waitForIdle()
        assertTrue(state.stored.customPresets.isEmpty())
        until("it is confirmed") { shows("Deleted \"My sound\"") }
        compose.onNodeWithText("Undo").performClick()
        compose.waitForIdle()
        assertEquals(id, state.stored.customPresets.single().id)
        assertEquals(id, config.activePresetId)
    }

    @Test
    fun `search finds presets`() {
        open()
        node("nav_profiles").performClick()
        node("preset_search_input").performTextInput("vocal")
        compose.waitForIdle()
        val found = state.stored.allPresets.filter { it.name.contains("vocal", true) || it.subtitle.contains("vocal", true) }
        assertTrue(found.isNotEmpty())
        node("profile_card_${found.first().id}").assertIsDisplayed().performClick()
        assertEquals(found.first().id, config.activePresetId)
        node("preset_search_input").performTextReplacement("no such thing")
        until("it says so") { shows("No preset matches") }
    }

    @Test
    fun `a file that is no correction is refused`() {
        open()
        val before = state.stored
        val picture = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(4000) { (it * 31).toByte() }
        compose.runOnIdle { viewModel.importCorrections(listOf(file("photo.vdc", picture))) }
        until("the reason is shown") { viewModel.busy.value == null && shows("No equalizer curve found") }
        compose.runOnIdle { viewModel.importImpulses(listOf(file("photo.irs", picture))) }
        until("the reason is shown") { viewModel.busy.value == null && shows("This is not a WAV or IRS file") }
        assertEquals(before, state.stored)
    }

    @Test
    fun `AutoEq corrections are imported and can be edited`() {
        open()
        val text = "Preamp: -6.1 dB\nFilter 1: ON LSC Fc 105 Hz Gain 5.5 dB Q 0.70\nFilter 2: ON PK Fc 2400 Hz Gain -3.2 dB Q 1.80\n"
        compose.runOnIdle { viewModel.importCorrections(listOf(file("My%20Headphones.txt", text.toByteArray()))) }
        until("it is imported") { state.stored.customDdcProfiles.isNotEmpty() && viewModel.busy.value == null }
        val ddc = state.stored.customDdcProfiles.single()
        assertEquals("My Headphones", ddc.modelName)
        assertEquals(2, ddc.filters.size)
        assertTrue(config.ddcEnabled && config.selectedDdcId == ddc.id)

        node("nav_profiles").performClick()
        node("profiles_subtab_ddc").performClick()
        node("ddc_menu_${ddc.id}").performClick()
        node("edit_ddc_${ddc.id}").performClick()
        until("the filters are there") { config.eqMode.isParametric }
        assertEquals(ddc.filters, config.parametricFilters)
        assertEquals(-6.1f, config.parametricPreampDb)
        assertFalse("not applied twice", config.ddcEnabled)
    }

    @Test
    fun `several files are imported in order`() {
        open()
        fun eq(gain: Int) = "Filter 1: ON PK Fc 1000 Hz Gain $gain dB Q 1.0\n".toByteArray()
        compose.runOnIdle { viewModel.importCorrections(listOf(file("one.txt", eq(1)), file("bad.txt", "Hello".toByteArray()), file("two.txt", eq(2)))) }
        until("they are imported") { viewModel.busy.value == null && state.stored.customDdcProfiles.size == 2 }
        until("the result is shown") { shows("Imported 2 of 3 files") }
        assertEquals("the last one is used", "two", state.stored.customDdcProfiles.single { it.id == config.selectedDdcId }.modelName)
    }
}
