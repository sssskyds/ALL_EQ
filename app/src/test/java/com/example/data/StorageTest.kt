package com.example.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.audio.DspState
import com.example.model.AgcStrength
import com.example.model.AnalogXLevel
import com.example.model.AppSettings
import com.example.model.BassMode
import com.example.model.ClarityMode
import com.example.model.ClassicEnhancersConfig
import com.example.model.ConvolverPreset
import com.example.model.CureTechLevel
import com.example.model.CurvePoint
import com.example.model.DdcProfile
import com.example.model.DspConfig
import com.example.model.DynamicEqBandParams
import com.example.model.DynamicSystemDevice
import com.example.model.EffectIntensity
import com.example.model.EqMode
import com.example.model.FetCompressorConfig
import com.example.model.FilterType
import com.example.model.HalPrecision
import com.example.model.HiResAudioQuality
import com.example.model.ModulationEffect
import com.example.model.OutputRoute
import com.example.model.ParametricFilter
import com.example.model.PerAppProfileRule
import com.example.model.PresetCatalog
import com.example.model.PresetCategory
import com.example.model.ReverbSpace
import com.example.model.SosSection
import com.example.model.SoundPreset
import com.example.model.VheQuality
import com.example.model.defaultMbcBands
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.Modifier
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StorageTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val job = Job()
    private val file by lazy { File(folder.root, "test.preferences_pb") }
    private val store: DataStore<Preferences> by lazy { PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file } }
    private val repository by lazy { DspRepository(store) }

    @After
    fun tearDown() = runBlocking { job.cancelAndJoin() }

    private val e = EffectIntensity.EXTREME

    /** Every single value differs from the default. The first test makes sure that this stays so. */
    private val unusual = DspConfig(
        masterEnabled = false, eqMode = EqMode.IIR_15, activePresetId = "custom_1", bandGains = List(15) { it * 0.7f - 5f },
        dynamicEqBands = List(10) { DynamicEqBandParams(-20f - it, 10.5f, 100.25f) },
        parametricFilters = FilterType.entries.map { ParametricFilter(it, 123.4f, 3.3f, 0.71f, enabled = false) }, parametricPreampDb = -4.4f,
        ddcEnabled = true, selectedDdcId = "custom_ddc", convolverEnabled = true, selectedConvolverId = "custom_irs", convolverCrossChannelPct = 40,
        vseEnabled = true, vseStrength = 66, bassEnabled = true, bassMode = BassMode.SUBWOOFER, bassFrequencyHz = 75, bassStrength = 81,
        clarityEnabled = true, clarityMode = ClarityMode.XHIFI, clarityBoost = 22,
        dynamicSystemEnabled = true, dynamicSystemDevice = DynamicSystemDevice.STUDIO_IEM, dynamicBassPct = 11,
        tube6n1jEnabled = true, analogXEnabled = true, analogXLevel = AnalogXLevel.EXTREME,
        classicEnhancers = ClassicEnhancersConfig(true, 1, e, true, 2, e, true, 3, e, true, 4, e, true, 5, e, true, 6, e, true, 7, e),
        virtualizerEnabled = true, stereoWidth = 33, midImageStrength = 12, differentialSurroundEnabled = true, differentialDelayMs = 13,
        vheEnabled = true, vheQuality = VheQuality.LEVEL_4, stereoImagerEnabled = true, imagerLowWidth = 1, imagerMidWidth = 2, imagerHighWidth = 3,
        reverbEnabled = true, reverbSpace = ReverbSpace.PLATE_STUDIO, reverbRoomSize = 4, reverbSoundField = 5, reverbDamping = 6, reverbWetSignal = 7, reverbDrySignal = 8,
        modulationEffect = ModulationEffect.ROBOT_2, modulationDepth = 9, modulationRate = 10,
        agcEnabled = true, agcStrength = AgcStrength.EXTREME, agcMaxGainX = 7, agcMaxOutputDb = -3.5f, targetLufs = -11.5f,
        mbcEnabled = true, mbcBands = defaultMbcBands().map { it.copy(cutoffHz = it.cutoffHz * 0.9f, thresholdDb = -21f, ratio = 3.3f, preGainDb = 1.1f, postGainDb = -1.2f) },
        fetCompressor = FetCompressorConfig(true, -20f, 6.5f, 3f, 7.5f, 90f, 3.5f), cureTechEnabled = true, cureTechLevel = CureTechLevel.EXTREME,
        speakerOptimizationEnabled = true, outputGainDb = 4.5f, channelPan = -0.25f, limiterEnabled = false, limiterThresholdDb = -2.5f,
        autoHeadroomProtection = false, presetIntensity = e, ddcIntensity = e, convolverIntensity = e, vseIntensity = e, bassIntensity = e,
        clarityIntensity = e, dynamicSystemIntensity = e, tube6n1jIntensity = e, surroundIntensity = e, differentialIntensity = e,
        imagerIntensity = e, reverbIntensity = e, modulationIntensity = e, mbcIntensity = e, fetIntensity = e, speakerOptIntensity = e, masterGateIntensity = e
    )

    private fun fields(o: Any) = o.javaClass.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.onEach { it.isAccessible = true }

    private fun assertAllDiffer(a: Any, b: Any) = fields(a).forEach { assertNotEquals("${a.javaClass.simpleName}.${it.name} is not tested", it.get(a), it.get(b)) }

    private fun state() = StoredDspState(
        routeConfigs = OutputRoute.entries.associateWith { r -> unusual.copy(masterEnabled = true, vseStrength = 10 + r.ordinal) },
        customPresets = listOf(
            SoundPreset("custom_1", "Mein \"Klang\" ♪", "sub", PresetCategory.CUSTOM, List(15) { 1.1f }, isCustom = true, eqMode = EqMode.IIR_15, fullConfig = unusual.copy(masterEnabled = true)),
            SoundPreset("custom_2", "Old", "sub", PresetCategory.CUSTOM, List(10) { -1f }, true, BassMode.SUBWOOFER, 44, true, 55, 66, true, 3f, true, ReverbSpace.LARGE_HALL, e, e, e, e, e, e, true)
        ),
        customDdcProfiles = listOf(
            DdcProfile("d1", "HD 600", "AutoEq", "text", List(10) { it * 0.5f }, true, listOf(ParametricFilter(FilterType.LOW_SHELF, 105f, 5.5f, 0.7f)), -6.2f),
            DdcProfile("d2", "vdc", "Viper", "", List(10) { 0f }, true, sections48k = listOf(SosSection(1.0000001, -1.9, 0.95, -1.8, 0.85)), sections44k = listOf(SosSection(1.0, -1.7, 0.75, -1.6, 0.65))),
            DdcProfile("d3", "curve", "GraphicEQ", "", List(10) { 0f }, true, curvePoints = listOf(CurvePoint(20f, 1.5f), CurvePoint(20_000f, -3.25f)))
        ),
        customConvolvers = listOf(ConvolverPreset("i1", "Room", "Stereo", 2, true, "irs_abc.irs", List(10) { 0.5f })),
        perAppRules = listOf(PerAppProfileRule("r1", "Player", "com.example.player", "viper_bass", unusual.copy(masterEnabled = true)), PerAppProfileRule("r2", "Other", "com.other", "rock_classic")),
        settings = AppSettings(false, false, false, false, HalPrecision.HIGH, HiResAudioQuality.ULTRA_192K_32F, true, true, OutputRoute.USB_DAC)
    )

    @Test
    fun `every setting survives being saved`() {
        assertAllDiffer(unusual, DspConfig())
        assertAllDiffer(unusual.classicEnhancers, ClassicEnhancersConfig())
        assertAllDiffer(unusual.fetCompressor, FetCompressorConfig())
        assertAllDiffer(unusual.dynamicEqBands[0], DynamicEqBandParams())
        assertAllDiffer(state().settings, AppSettings())
        // The power switch is not part of a sound.
        assertEquals(unusual.copy(masterEnabled = true), ConfigJson.config(JSONObject(ConfigJson.toJson(unusual).toString())))

        val state = state()
        runBlocking {
            repository.save(state, null)
            assertEquals(state, repository.load())
        }
    }

    @Test
    fun `only changes are written`() = runBlocking {
        val state = state()
        repository.save(state, null)
        // Something else has changed another entry meanwhile. It must not be overwritten.
        val key = stringPreferencesKey("custom_presets_json")
        store.edit { it[key] = "[]" }
        val changed = state.withProfile(OutputRoute.SPEAKER, DspConfig())
        repository.save(changed, state)
        assertEquals(changed.copy(customPresets = emptyList()), repository.load())
    }

    @Test
    fun `reads the data of version 1`() = runBlocking {
        file.writeBytes(javaClass.getResourceAsStream("/version1.preferences_pb")!!.readBytes())
        val s = repository.load()
        val c = s.profile(OutputRoute.HEADSET)
        assertEquals(EqMode.IIR_15, c.eqMode)
        assertEquals(List(15) { it - 7f }, c.bandGains)
        assertEquals("the gain was switched off", 0f, c.outputGainDb, 0f)
        assertEquals("the gain was switched on", 2f, s.profile(OutputRoute.SPEAKER).outputGainDb, 0f)
        assertEquals(unusual.classicEnhancers.copy(xBassEnabled = false).bbeIntensity, c.classicEnhancers.bbeIntensity)
        assertEquals(71, c.classicEnhancers.bbeLevel)
        assertEquals(-21f, c.mbcBands[2].thresholdDb, 0f)
        assertEquals(6.5f, c.fetCompressor.ratio, 0f)
        assertEquals("settings of the phone are shared by all outputs now", AppSettings(masterEnabled = true, globalMixMode = false, autoSwitchRoute = false, synthQuality = HiResAudioQuality.ULTRA_192K_32F), s.settings)

        assertEquals("My \"sound\"", s.customPresets.single().name)
        assertFalse("the preset still describes this sound", DspState(stored = s, route = OutputRoute.HEADSET).activePreset == null)
        assertEquals("the full path became a file name", "irs_1700000000000.irs", s.customConvolvers.single().filePath)
        assertEquals(4.5f, s.customDdcProfiles.single().correction10BandDb.last(), 0f)
        assertEquals(listOf("Spotify", "YouTube Music", "YouTube"), s.perAppRules.map { it.appLabel })
        assertEquals(DspConfig(), s.profile(OutputRoute.BLUETOOTH))

        repository.save(s, null)
        assertEquals("saving does not change anything", s, repository.load())
    }

    @Test
    fun `damaged entries do not take others with them`() = runBlocking {
        val state = state()
        repository.save(state, null)
        store.edit {
            it[stringPreferencesKey("route_cfg_v2_SPEAKER")] = "{broken"
            it[stringPreferencesKey("custom_ddcs_json")] = "42"
            it[stringPreferencesKey("custom_presets_json")] = """[{"name":"no id"}, 7, {"id":"ok","name":"Fine","bandGains":[1,"x",null,900,-900,1e999]}]"""
        }
        val s = repository.load()
        assertEquals(DspConfig(), s.profile(OutputRoute.SPEAKER))
        assertEquals(state.profile(OutputRoute.USB_DAC), s.profile(OutputRoute.USB_DAC))
        assertTrue(s.customDdcProfiles.isEmpty())
        assertEquals(listOf("Fine"), s.customPresets.map { it.name })
        assertEquals(state.perAppRules, s.perAppRules)
        file.writeBytes(ByteArray(100) { it.toByte() })
    }

    @Test
    fun `values from files cannot leave their range`() {
        val o = ConfigJson.toJson(DspConfig())
        for (key in o.keys().asSequence().toList()) if (o.get(key) is Number) o.put(key, 1e12)
        val c = ConfigJson.config(o)
        assertEquals(10f, c.outputGainDb, 0f)
        assertEquals(1f, c.channelPan, 0f)
        assertEquals(100, c.bassStrength)
        assertEquals(20, c.differentialDelayMs)
        assertEquals(0f, c.limiterThresholdDb, 0f)
        for (key in o.keys().asSequence().toList()) o.put(key, JSONArray("[null]"))
        assertEquals(DspConfig(activePresetId = c.activePresetId), ConfigJson.config(o).copy(activePresetId = c.activePresetId, selectedDdcId = DspConfig().selectedDdcId, selectedConvolverId = DspConfig().selectedConvolverId))
    }

    // region Impulse responses and files to share

    private val impulses by lazy { ImpulseStore(File(folder.root, "irs")) }
    private val bytes = wav(listOf(FloatArray(240) { if (it == 0) 0.5f else 0f }, FloatArray(240) { if (it == 3) -0.25f else 0f }), bits = 24)

    @Test
    fun `impulse responses are kept until nothing uses them`() {
        val (preset, data) = impulses.add(bytes, "Room")
        assertEquals("Stereo, 48 kHz, 5 ms", preset.subtitle)
        assertEquals(data.channels[0].toList(), impulses.load(preset)!!.channels[0].toList())
        assertNull("only files in the folder", impulses.load(preset.copy(filePath = "../test.preferences_pb")))
        assertNull(impulses.load(preset.copy(filePath = "missing.irs")))
        val (other, _) = impulses.add(bytes, "Other")
        impulses.removeUnused(listOf(other))
        assertNull(impulses.load(preset))
        assertTrue(impulses.load(other) != null)
        assertThrows(ImportException::class.java) { impulses.add(ByteArray(50), "Broken") }
        assertEquals("a refused file leaves nothing behind", 1, File(folder.root, "irs").list()!!.size)
    }

    private fun bundle(state: StoredDspState) =
        ProfileBundle(state.customPresets, state.customDdcProfiles, state.customConvolvers, state.perAppRules, state.routeConfigs, state.settings)

    private fun write(bundle: ProfileBundle) = ByteArrayOutputStream().also { BackupFile.write(it, bundle, impulses::file) }.toByteArray()
    private fun read(data: ByteArray) = BackupFile.read(ByteArrayInputStream(data), File(folder.root, "temp")) { c, wav -> impulses.add(wav, c.name, c.id).first }

    @Test
    fun `a backup contains everything`() {
        val (preset, _) = impulses.add(bytes, "Room", "i1")
        val state = state().copy(customConvolvers = listOf(preset, preset.copy(id = "gone", filePath = "gone.irs")))
        val data = write(bundle(state))
        impulses.removeUnused(emptyList())
        val back = read(data)
        assertTrue(back.isBackup)
        assertEquals(state.customPresets, back.presets)
        assertEquals(state.customDdcProfiles, back.ddcs)
        assertEquals(state.perAppRules, back.rules)
        assertEquals(state.routeConfigs, back.routes)
        assertEquals(state.settings, back.settings)
        assertEquals("an entry without its file is of no use", listOf("i1"), back.convolvers.map { it.id })
        assertTrue(impulses.load(back.convolvers.single()) != null)
        assertFalse("temporary files are removed", File(folder.root, "temp").exists())
        val shared = read(write(ProfileBundle(presets = state.customPresets.take(1))))
        assertFalse(shared.isBackup)
        assertEquals(state.customPresets.take(1), shared.presets)
    }

    private fun zip(vararg entries: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> entries.forEach { (name, data) -> z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() } }
    }.toByteArray()

    private fun refused(data: ByteArray): String = assertThrows(ImportException::class.java) { read(data) }.message!!

    @Test
    fun `other files are refused with a reason`() {
        assertEquals("This is not a ViperFX file.", refused(ByteArray(0)))
        assertEquals("This is not a ViperFX file.", refused("hello".toByteArray()))
        assertEquals("This is not a ViperFX file.", refused(zip("a.txt" to ByteArray(10))))
        assertEquals("The file is damaged.", refused(zip("data.json" to "{".toByteArray())))
        assertTrue(refused(zip("data.json" to """{"format":"viperfx","version":99}""".toByteArray())).contains("newer version"))
        val good = write(bundle(state()))
        for (cut in listOf(good.size / 4, good.size / 2, good.size - 200)) refused(good.copyOf(cut))
    }

    @Test
    fun `an archive cannot write outside its folder or fill the memory`() {
        val data = """{"format":"viperfx","version":1,"convolvers":[
            {"id":"a","name":"A","path":"../../evil.irs"},{"id":"b","name":"B","path":"ok.irs"},{"id":"c","name":"C","path":"bad.irs"}]}""".toByteArray()
        val result = read(zip("data.json" to data, "irs/../../evil.irs" to bytes, "../evil.irs" to bytes, "irs/ok.irs" to bytes, "irs/bad.irs" to ByteArray(99)))
        assertEquals("only valid impulse responses with a plain name", listOf("b"), result.convolvers.map { it.id })
        assertFalse(folder.root.parentFile!!.resolve("evil.irs").exists())
        assertFalse(folder.root.resolve("evil.irs").exists())
        // 200 MB of zeros become a small archive.
        val bomb = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry("irs/bomb.irs")); val b = ByteArray(1 shl 20); repeat(200) { z.write(b) }; z.closeEntry() }
        }.toByteArray()
        assertTrue(bomb.size < 1_000_000)
        assertEquals("The file is larger than 16 MB.", refused(bomb))
        assertTrue(ZipInputStream(ByteArrayInputStream(bomb)).nextEntry != null)
    }

    // endregion
}
