package com.example.audio

import com.example.audio.hal.SystemSound
import com.example.data.DspStore
import com.example.data.ProfileBundle
import com.example.data.StoredDspState
import com.example.model.AppSettings
import com.example.model.ConvolverPreset
import com.example.model.DdcProfile
import com.example.model.DspConfig
import com.example.model.EqMode
import com.example.model.OutputRoute
import com.example.model.ParametricFilter
import com.example.model.PerAppProfileRule
import com.example.model.PresetCatalog
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
class DspControllerTest {
    private class FakeStore(var content: StoredDspState = StoredDspState()) : DspStore {
        val writes = ArrayList<StoredDspState>()
        var fail = false
        override suspend fun load() = content
        override suspend fun save(state: StoredDspState, saved: StoredDspState?) {
            if (fail) error("disk full")
            content = state
            writes += state
        }
    }

    private val scope = TestScope(UnconfinedTestDispatcher())
    private val messages = ArrayList<UiMessage>()

    private fun controller(store: FakeStore = FakeStore(), route: OutputRoute = OutputRoute.HEADSET) =
        DspController(store, scope.backgroundScope) { scope.currentTime }.also { c ->
            scope.backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { c.messages.collect { messages += it } }
            c.onOutput(AudioOutput(route))
            c.load()
        }

    @After
    fun tearDown() = scope.advanceUntilIdle()

    private val DspController.config get() = state.value.config
    private val DspController.sound: SystemSound get() = state.value.systemSound
    private fun DspController.band(i: Int, db: Float) = edit("band$i") { c -> c.copy(bandGains = c.bandGains.mapIndexed { n, g -> if (n == i) db else g }) }

    @Test
    fun `a new install changes nothing`() {
        val c = controller()
        assertEquals(DspConfig(), c.config)
        assertEquals("Flat Reference", c.state.value.presetName)
        assertFalse(c.state.value.isPresetChanged)
        assertTrue(c.state.value.stored.perAppRules.isEmpty())
    }

    @Test
    fun `edits before loading cannot overwrite the storage`() {
        val store = FakeStore(StoredDspState(routeConfigs = mapOf(OutputRoute.HEADSET to DspConfig(outputGainDb = -3f))))
        val c = DspController(store, scope.backgroundScope)
        c.band(0, 5f)
        c.setMaster(false)
        c.load()
        scope.advanceTimeBy(1_000)
        assertTrue(store.writes.isEmpty())
        assertTrue(c.state.value.settings.masterEnabled)
    }

    @Test
    fun `an edit on a second output does not lose the first one`() {
        val store = FakeStore()
        val c = controller(store)
        c.band(0, 5f)
        c.onOutput(AudioOutput(OutputRoute.SPEAKER))
        assertEquals("the speaker has its own profile", 0f, c.config.bandGains[0], 0f)
        c.band(1, -4f)
        scope.advanceTimeBy(DspController.SAVE_DELAY_MS + 50)
        assertEquals("one write", 1, store.writes.size)
        assertEquals(5f, store.content.profile(OutputRoute.HEADSET).bandGains[0], 0f)
        assertEquals(-4f, store.content.profile(OutputRoute.SPEAKER).bandGains[1], 0f)
        c.band(2, 1f)
        c.flush()
        assertEquals("flush writes at once", 1f, store.content.profile(OutputRoute.SPEAKER).bandGains[2], 0f)
    }

    @Test
    fun `failed writes are reported and tried again`() {
        val store = FakeStore()
        val c = controller(store)
        store.fail = true
        c.band(0, 5f)
        scope.advanceTimeBy(1_000)
        assertTrue(messages.last().text.contains("disk full"))
        store.fail = false
        c.band(1, 1f)
        scope.advanceTimeBy(1_000)
        assertEquals(5f, store.content.profile(OutputRoute.HEADSET).bandGains[0], 0f)
    }

    // region Outputs

    @Test
    fun `switches profiles with the output`() {
        val c = controller()
        c.selectRoute(OutputRoute.BLUETOOTH)
        c.band(0, 3f)
        c.onOutput(AudioOutput(OutputRoute.HEADSET, "other name"))
        assertEquals("same kind of output, so the choice of the user stays", OutputRoute.BLUETOOTH, c.state.value.route)
        c.onOutput(AudioOutput(OutputRoute.SPEAKER))
        assertEquals(OutputRoute.SPEAKER, c.state.value.route)
        assertTrue(c.sound.current.isSpeakerRoute)
        c.onOutput(AudioOutput(OutputRoute.BLUETOOTH))
        assertEquals(3f, c.sound.current.config.bandGains[0], 0f)
    }

    @Test
    fun `without automatic switching the chosen profile stays, also after a restart`() {
        val store = FakeStore()
        val c = controller(store)
        c.changeSettings { it.copy(autoSwitchRoute = false) }
        c.selectRoute(OutputRoute.USB_DAC)
        c.onOutput(AudioOutput(OutputRoute.SPEAKER))
        assertEquals(OutputRoute.USB_DAC, c.state.value.route)
        scope.advanceTimeBy(1_000)
        val again = controller(store, OutputRoute.SPEAKER)
        assertEquals(OutputRoute.USB_DAC, again.state.value.route)
        again.changeSettings { it.copy(autoSwitchRoute = true) }
        assertEquals(OutputRoute.SPEAKER, again.state.value.route)
    }

    @Test
    fun `settings of the phone do not depend on the output`() {
        val c = controller()
        c.changeSettings { it.copy(globalMixMode = false) }
        c.setMaster(false)
        c.onOutput(AudioOutput(OutputRoute.SPEAKER))
        assertFalse(c.sound.globalMix)
        assertFalse(c.sound.enabled)
        assertFalse(c.sound.current.config.masterEnabled)
    }

    // endregion

    // region App rules

    private fun ruled(presetId: String = "vocal_clarity") = FakeStore(
        StoredDspState(
            routeConfigs = mapOf(OutputRoute.HEADSET to DspConfig(bandGains = List(10) { 2f }, activePresetId = "custom_unsaved", ddcEnabled = true)),
            perAppRules = listOf(PerAppProfileRule("r1", "Spotify", "com.spotify.music", presetId))
        )
    )

    @Test
    fun `a rule is a layer that never touches the own profile or the power switch`() {
        val store = ruled()
        val c = controller(store)
        c.setMaster(false)
        val own = c.config
        c.onApps(listOf("com.spotify.music"))
        assertEquals("com.spotify.music", c.state.value.ruleApp)
        assertEquals("Vocal Clarity", c.state.value.presetName)
        assertFalse(c.state.value.isPresetChanged)
        assertFalse("bypass stays", c.sound.enabled)
        assertTrue("the headphone correction stays", c.config.ddcEnabled)
        c.onApps(emptyList())
        assertEquals(own, c.config)
        scope.advanceTimeBy(1_000)
        assertEquals(own, store.content.profile(OutputRoute.HEADSET))
    }

    @Test
    fun `changes while a rule is in use belong to the rule`() {
        val store = ruled()
        val c = controller(store)
        val own = c.config
        c.onApps(listOf("com.spotify.music"))
        c.band(0, 9f)
        c.onApps(emptyList())
        assertEquals(own, c.config)
        c.onApps(listOf("com.spotify.music"))
        assertEquals(9f, c.config.bandGains[0], 0f)
        assertTrue(c.state.value.isPresetChanged)
        c.edit { it.copy(ddcEnabled = false) }
        c.onApps(emptyList())
        assertFalse("the correction belongs to the headphones", c.config.ddcEnabled)
        assertEquals(own.copy(ddcEnabled = false), c.config)
    }

    @Test
    fun `the most recent app decides and its rule can be dismissed`() {
        val c = controller(ruled())
        c.onApps(listOf("com.spotify.music", "com.other.player"))
        assertNull("the app in front has no rule", c.state.value.ruleApp)
        c.onApps(listOf("com.other.player", "com.spotify.music"))
        assertNotNull(c.state.value.ruleApp)
        c.dismissRule()
        assertNull(c.state.value.ruleApp)
        assertTrue("not in the effect of the app either", c.sound.byPackage["com.spotify.music"] != null)
        c.onApps(listOf("com.other.player"))
        c.onApps(listOf("com.other.player", "com.spotify.music"))
        assertNotNull("back after the app was opened again", c.state.value.ruleApp)
        c.changeSettings { it.copy(appRulesEnabled = false) }
        assertNull(c.state.value.ruleApp)
        assertTrue(c.sound.byPackage.isEmpty())
    }

    @Test
    fun `every app gets its own sound in per-app mode`() {
        val c = controller(ruled())
        c.onApps(listOf("com.spotify.music", "com.other.player"))
        val sound = c.sound
        assertEquals(setOf("com.spotify.music"), sound.byPackage.keys)
        assertEquals("vocal_clarity", sound.byPackage.getValue("com.spotify.music").config.activePresetId)
        assertEquals(2f, sound.base.config.bandGains[0], 0f)
    }

    @Test
    fun `the own player always uses the own profile`() {
        val c = controller(ruled())
        c.onApps(listOf("com.spotify.music"))
        c.onPlayer(active = true, captured = null)
        assertNull(c.state.value.ruleApp)
        c.onPlayer(active = true, captured = "com.spotify.music")
        assertEquals("a captured app has its rule", "com.spotify.music", c.state.value.ruleApp)
        c.onPlayer(active = false, captured = null)
        assertEquals("com.spotify.music", c.state.value.ruleApp)
    }

    @Test
    fun `an unsaved sound can be given to an app`() {
        val c = controller()
        c.band(3, 7f)
        c.setRule("", "com.example.player", null)
        c.band(3, 0f)
        assertEquals("Player", c.state.value.stored.perAppRules.single().appLabel.replaceFirstChar { it.uppercase() })
        c.onApps(listOf("com.example.player"))
        assertEquals(7f, c.config.bandGains[3], 0f)
        c.setRule("Player", "COM.example.player", "viper_bass")
        assertEquals("one rule per app", 1, c.state.value.stored.perAppRules.size)
        assertEquals("viper_bass", c.config.activePresetId)
    }

    // endregion

    // region Undo and comparison

    @Test
    fun `a slider movement is one undo step`() {
        val c = controller()
        for (db in 1..8) {
            c.band(0, db.toFloat())
            scope.advanceTimeBy(100)
        }
        c.band(1, 3f)
        scope.advanceTimeBy(2_000)
        c.band(1, 4f)
        val steps = listOf(3f to 8f, 0f to 8f, 0f to 0f)
        for ((second, first) in steps) {
            assertTrue(c.state.value.canUndo)
            c.undo()
            assertEquals(second, c.config.bandGains[1], 0f)
            assertEquals(first, c.config.bandGains[0], 0f)
        }
        assertFalse(c.state.value.canUndo)
        repeat(3) { c.redo() }
        assertEquals(4f, c.config.bandGains[1], 0f)
        assertFalse(c.state.value.canRedo)
        c.undo()
        c.band(5, 1f)
        assertFalse("a new change ends redo", c.state.value.canRedo)
    }

    @Test
    fun `every profile has its own undo`() {
        val c = controller(ruled())
        c.band(0, 5f)
        c.onApps(listOf("com.spotify.music"))
        assertFalse(c.state.value.canUndo)
        c.band(0, 9f)
        c.edit { it.copy(ddcEnabled = false) }
        c.undo()
        c.undo()
        assertEquals("the rule is as it was made", "vocal_clarity", c.config.activePresetId)
        assertFalse(c.state.value.isPresetChanged)
        assertTrue(c.config.ddcEnabled)
        c.onApps(emptyList())
        assertEquals(5f, c.config.bandGains[0], 0f)
        c.undo()
        assertEquals(2f, c.config.bandGains[0], 0f)
    }

    @Test
    fun `comparing turns the louder sound down`() {
        val c = controller()
        c.edit { it.copy(bandGains = List(10) { 6f }, autoHeadroomProtection = false) }
        c.startComparison()
        assertEquals(6.0, c.state.value.comparisonDifferenceDb, 0.1)
        assertEquals("the louder one is quieter now", -6f, c.sound.current.config.outputGainDb, 0.1f)
        assertEquals("what is shown and stored does not change", 0f, c.config.outputGainDb, 0f)
        c.playOther(true)
        assertEquals(0f, c.sound.current.config.bandGains[0], 0f)
        assertEquals(0f, c.sound.current.config.outputGainDb, 0f)
        c.band(0, 3f)
        assertFalse("a change is always heard", c.state.value.comparison!!.playingOther)
        c.rememberForComparison()
        c.selectPreset("viper_bass")
        c.playOther(true)
        assertEquals(3f, c.sound.current.config.bandGains[0], 0f)
        c.keepOther()
        assertNull(c.state.value.comparison)
        assertEquals(3f, c.config.bandGains[0], 0f)
        c.undo()
        assertEquals("viper_bass", c.config.activePresetId)
    }

    @Test
    fun `a comparison ends when another profile comes into use`() {
        val c = controller(ruled())
        c.startComparison()
        c.playOther(true)
        c.onApps(listOf("com.spotify.music"))
        assertNull(c.state.value.comparison)
        c.startComparison()
        c.onOutput(AudioOutput(OutputRoute.SPEAKER))
        assertNull(c.state.value.comparison)
    }

    // endregion

    // region Equalizer and presets

    @Test
    fun `presets define the whole sound`() {
        val c = controller()
        c.selectPreset("cinema_surround")
        assertTrue(c.config.reverbEnabled)
        c.edit { it.copy(tube6n1jEnabled = true, ddcEnabled = true) }
        assertTrue(c.state.value.isPresetChanged)
        c.selectPreset(PresetCatalog.FLAT_ID)
        assertFalse("nothing is left of the last sound", c.config.hasEffects)
        assertTrue("but the headphone correction is", c.config.ddcEnabled)
    }

    @Test
    fun `changing the number of bands is not a change of the preset`() {
        val c = controller()
        c.selectPreset("rock_classic")
        for (mode in listOf(EqMode.ISO_31, EqMode.IIR_15, EqMode.GRAPHIC_20, EqMode.FIR_10)) {
            c.selectEqMode(mode)
            assertEquals(mode.bandCount, c.config.bandGains.size)
            assertFalse("$mode", c.state.value.isPresetChanged)
        }
        c.band(4, 11f)
        assertTrue(c.state.value.isPresetChanged)
    }

    @Test
    fun `sliders survive a visit to the parametric mode`() {
        val c = controller()
        c.selectEqMode(EqMode.ISO_31)
        c.band(17, 6f)
        val gains = c.config.bandGains
        c.selectEqMode(EqMode.PARAMETRIC)
        c.edit { it.copy(parametricFilters = listOf(ParametricFilter(frequencyHz = 100f, gainDb = 3f))) }
        c.flatten()
        assertTrue(c.config.parametricFilters.isEmpty())
        c.selectEqMode(EqMode.ISO_31)
        assertEquals(gains, c.config.bandGains)
    }

    @Test
    fun `flatten says if other effects stay on`() {
        val c = controller()
        c.selectPreset("viper_bass")
        c.flatten()
        assertTrue(c.config.bandGains.all { it == 0f })
        assertTrue(messages.last().text.contains("still on"))
        assertEquals("Custom sound", c.state.value.presetName)
        c.selectPreset(PresetCatalog.FLAT_ID)
        c.band(0, 3f)
        c.flatten()
        assertEquals(PresetCatalog.FLAT_ID, c.config.activePresetId)
        assertFalse(c.state.value.isPresetChanged)
    }

    @Test
    fun `next preset walks through the list`() {
        val c = controller()
        val names = (1..PresetCatalog.builtInPresets.size).map { c.nextPreset() }
        assertEquals("each of them once", names.size, names.toSet().size)
        assertEquals("Flat Reference", names.last())
    }

    @Test
    fun `own presets hold the complete sound and can be updated`() {
        val c = controller()
        c.edit { it.copy(convolverEnabled = true, tube6n1jEnabled = true, limiterThresholdDb = -3f, eqMode = EqMode.PARAMETRIC, parametricFilters = listOf(ParametricFilter())) }
        val before = c.config
        c.savePreset("  Mine ", "")
        assertEquals("Mine", c.state.value.presetName)
        assertFalse(c.state.value.isPresetChanged)
        val id = c.config.activePresetId
        c.selectPreset(PresetCatalog.FLAT_ID)
        c.selectPreset(id)
        assertEquals(before.copy(activePresetId = id), c.config)
        c.edit { it.copy(outputGainDb = -2f) }
        assertTrue(c.state.value.isPresetChanged)
        c.updatePreset(id)
        assertFalse(c.state.value.isPresetChanged)
        messages.last().undo!!()
        assertTrue(c.state.value.isPresetChanged)
        c.savePreset("   ", "")
        assertEquals("a name is needed", 1, c.state.value.stored.customPresets.size)
    }

    // endregion

    // region Deleting, importing

    @Test
    fun `deleting leaves no broken references and can be undone`() {
        val c = controller()
        c.addDdc(DdcProfile("d1", "My headphones", "", "", List(10) { 0f }, isCustom = true))
        c.addConvolver(ConvolverPreset("i1", "Room", "", isCustom = true, filePath = "a.irs"))
        c.band(0, 4f)
        c.savePreset("Mine", "")
        val id = c.config.activePresetId
        c.setRule("App", "com.app.one", id)
        c.setRule("Other", "com.app.two", null)
        val before = c.state.value.stored

        c.deleteDdc("d1")
        c.deleteConvolver("i1")
        c.deletePreset(id)
        val s = c.state.value.stored
        val configs = s.routeConfigs.values + s.customPresets.mapNotNull { it.fullConfig } + s.perAppRules.mapNotNull { it.customConfig }
        assertTrue(configs.none { it.selectedDdcId == "d1" || it.selectedConvolverId == "i1" || it.activePresetId == id })
        assertFalse(c.config.ddcEnabled)
        assertTrue(s.perAppRules.none { it.presetId == id })
        assertEquals("the app keeps its sound", 4f, s.configOf(s.rule("com.app.one")!!, DspConfig()).bandGains[0], 0f)

        messages.takeLast(3).reversed().forEach { it.undo!!() }
        assertEquals(before, c.state.value.stored)
    }

    @Test
    fun `undoing a deletion keeps what was changed since`() {
        val c = controller()
        c.addDdc(DdcProfile("d1", "My headphones", "", "", List(10) { 0f }, isCustom = true))
        c.deleteDdc("d1")
        val undo = messages.last().undo!!
        c.band(0, 4f)
        c.savePreset("New", "")
        undo()
        assertEquals(4f, c.config.bandGains[0], 0f)
        assertEquals(1, c.state.value.stored.customPresets.size)
        assertEquals(1, c.state.value.stored.customDdcProfiles.size)
    }

    @Test
    fun `shared profiles are added and replace older versions`() {
        val c = controller()
        c.savePreset("Mine", "")
        val id = c.config.activePresetId
        val bundle = c.bundleOf(id)!!
        c.addBundle(bundle.copy(presets = bundle.presets.map { it.copy(name = "Newer") }))
        assertEquals(listOf("Newer"), c.state.value.stored.customPresets.map { it.name })
        assertEquals("Imported 1 preset", messages.last().text)
        messages.last().undo!!()
        assertEquals(listOf("Mine"), c.state.value.stored.customPresets.map { it.name })
        c.addBundle(ProfileBundle())
        assertEquals(listOf("Mine"), c.state.value.stored.customPresets.map { it.name })
    }

    @Test
    fun `a backup brings everything back`() {
        val c = controller()
        c.band(0, 4f)
        c.savePreset("Mine", "")
        c.setRule("App", "com.app.one", null)
        c.changeSettings { it.copy(globalMixMode = false) }
        val all = c.state.value.stored
        val backup = c.backup()
        assertTrue(backup.isBackup)
        val fresh = controller(FakeStore())
        fresh.band(5, 1f)
        fresh.restore(backup)
        assertEquals(all, fresh.state.value.stored)
        messages.last().undo!!()
        assertEquals(1f, fresh.config.bandGains[5], 0f)
    }

    // endregion

    @Test
    fun `power and background settings`() {
        val c = controller()
        c.changeSettings { it.copy(startOnBoot = true) }
        assertTrue("starting on boot needs the background mode", c.state.value.settings.backgroundEnabled)
        c.stopAll()
        assertTrue(c.state.value.stopped)
        assertFalse(c.sound.enabled)
        c.setMaster(true)
        assertFalse(c.state.value.stopped)
        c.changeSettings { it.copy(backgroundEnabled = false) }
        assertFalse(c.state.value.settings.startOnBoot)
        assertEquals(AppSettings(), c.state.value.settings)
    }

    @Test
    fun `matching levels is close to what is heard`() {
        val c = controller()
        for (preset in PresetCatalog.builtInPresets) {
            c.selectPreset(preset.id)
            c.startComparison()
            assertTrue("${preset.id}: ${c.state.value.comparisonDifferenceDb}", abs(c.state.value.comparisonDifferenceDb) < 15)
            assertTrue("never louder than before", c.sound.current.config.outputGainDb <= c.config.outputGainDb)
        }
    }
}
