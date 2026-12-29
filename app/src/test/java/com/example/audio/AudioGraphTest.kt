package com.example.audio

import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.os.Binder
import android.os.Bundle
import android.os.IInterface
import android.os.Looper
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import com.example.MainActivity
import com.example.audio.player.PlayerStatus
import com.example.data.DspRepository
import com.example.data.StoredDspState
import com.example.model.AppSettings
import com.example.model.DspConfig
import com.example.model.OutputRoute
import com.example.model.PerAppProfileRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowService
import java.lang.reflect.Proxy
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Starts the process from scratch, as Android would. */
internal fun forgetProcess() {
    ViperEngineHolder.javaClass.getDeclaredField("graph").apply { isAccessible = true }.let { f ->
        (f.get(null) as AudioGraph?)?.run {
            player.stop(clear = true)
            engine.destroy()
        }
        f.set(null, null)
    }
    val store = Class.forName("com.example.data.DspRepositoryKt").getDeclaredField("dspDataStore\$delegate").apply { isAccessible = true }.get(null)!!
    store.javaClass.getDeclaredField("INSTANCE").apply { isAccessible = true }.set(store, null)
    Class.forName("com.example.audio.ViperDspService").getDeclaredField("isForeground").apply { isAccessible = true }.setBoolean(null, false)
}

/** Settings from an earlier start. Has to come before the first use of the storage. */
internal fun storeSettings(context: Context, stored: StoredDspState) = runBlocking {
    val job = Job()
    val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { context.preferencesDataStoreFile("viperfx_pro_store") }
    DspRepository(store).save(stored, null)
    job.cancelAndJoin()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AudioGraphTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val looper = shadowOf(Looper.getMainLooper())
    private var service: ServiceController<ViperDspService>? = null

    @After
    fun tearDown() = forgetProcess()

    private fun idle(ms: Long = 50) = looper.idleFor(Duration.ofMillis(ms))

    /** Storage, effects and the player have their own threads. */
    private fun until(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "Timed out: $what" }
            idle(1)
            Thread.sleep(2)
        }
    }

    private fun start(stored: StoredDspState? = null): AudioGraph {
        if (stored != null) storeSettings(app, stored)
        return ViperEngineHolder.get(app).also { g ->
            until("settings are loaded") { g.controller.state.value.loaded }
            idle()
        }
    }

    private fun settings(change: AppSettings) = StoredDspState(settings = change)

    /** Runs the service the way Android would after `startForegroundService`. Null if nothing was started. */
    private fun runService(): ViperDspService? {
        idle()
        while (true) {
            val intent = shadowOf(app).nextStartedService ?: break
            val c = service?.withIntent(intent) ?: Robolectric.buildService(ViperDspService::class.java, intent).create().also { service = it }
            c.startCommand(0, 0)
            idle()
        }
        return service?.get()
    }

    /** Android was asked to stop the service and does so. */
    private fun endService() {
        assertNotNull("Android was told to stop it", shadowOf(app).nextStoppedService)
        service!!.destroy()
        service = null
    }

    private fun press(title: String) {
        val action = shown()!!.actions.first { it.title.toString() == title }
        action.actionIntent.send()
        idle()
        runService()
        idle()
    }

    private fun shown(): Notification? = shadowOf(notifications).getNotification(4041)
    private fun Notification.text(key: String) = extras.getCharSequence(key)?.toString()
    private val Notification.title get() = text(Notification.EXTRA_TITLE)
    private val Notification.buttons get() = actions.orEmpty().map { it.title.toString() }

    private fun music(open: Boolean, session: Int, packageName: String) {
        val action = if (open) AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION else AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION
        app.sendBroadcast(Intent(action).putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session).putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName))
        idle()
    }

    private fun connect(vararg types: Int) {
        shadowOf(audio).setOutputDevices(types.map { AudioDeviceInfoBuilder.newBuilder().setType(it).build() })
        ViperEngineHolder.getEngine(app).refreshOutput()
        idle()
    }

    @Test
    fun `without background mode there is no service`() {
        val g = start()
        assertNull(runService())
        assertTrue(g.engine.diagnostics.value.running)
        g.controller.stopAll()
        assertFalse(g.engine.diagnostics.value.running)
    }

    @Test
    fun `after a start with the power off nothing runs until it is turned on`() {
        val g = start(settings(AppSettings(masterEnabled = false, backgroundEnabled = true)))
        assertNull(runService())
        assertFalse(g.engine.diagnostics.value.running)
        g.controller.setMaster(true)
        assertTrue(g.engine.diagnostics.value.running)
        assertNotNull(runService())
    }

    @Test
    fun `the notification always shows and controls the current sound`() {
        val g = start(settings(AppSettings(backgroundEnabled = true)))
        val service = runService()!!
        assertTrue(g.engine.diagnostics.value.foregroundServiceRunning)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, service.foregroundServiceType)
        assertEquals("Flat Reference", shown()!!.title)
        assertEquals(listOf("Bypass", "Next preset", "Stop"), shown()!!.buttons)

        g.controller.selectPreset("viper_bass")
        idle()
        assertEquals(g.controller.state.value.presetName, shown()!!.title)
        press("Next preset")
        assertEquals(g.controller.state.value.presetName, shown()!!.title)
        assertFalse(g.controller.state.value.config.activePresetId == "viper_bass")

        press("Bypass")
        assertFalse(g.controller.state.value.settings.masterEnabled)
        assertEquals("Effects are off", shown()!!.title)
        assertTrue("the service stays, so that it can be turned on again", shadowOf(service).isForegroundStopped.not())
        press("Turn on")
        assertTrue(g.controller.state.value.settings.masterEnabled)

        press("Stop")
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertTrue(shadowOf(service).isForegroundStopped)
        assertEquals("Stopped", g.engine.diagnostics.value.sessionLabel)
        assertTrue(g.controller.state.value.stopped)
    }

    @Test
    fun `the notification appears when the user allows it later`() {
        start(settings(AppSettings(backgroundEnabled = true)))
        runService()
        // This is what Android does before it is allowed.
        notifications.cancel(4041)
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        runService()
        assertNotNull(shown())
        activity.close()
    }

    @Test
    fun `switching the background mode off ends the service`() {
        val g = start(settings(AppSettings(backgroundEnabled = true)))
        runService()
        g.controller.changeSettings { it.copy(backgroundEnabled = false) }
        idle()
        endService()
        assertTrue("the effects go on while the app is open", g.engine.diagnostics.value.running)
        // And it can start again at once.
        g.controller.changeSettings { it.copy(backgroundEnabled = true) }
        idle()
        assertNotNull(shadowOf(app).peekNextStartedService())
    }

    @Test
    fun `a service that is not needed anymore shows its notification before it ends`() {
        val g = start(settings(AppSettings(backgroundEnabled = true)))
        val intent = shadowOf(app).nextStartedService
        g.controller.stopAll()
        idle()
        val c = Robolectric.buildService(ViperDspService::class.java, intent).create().startCommand(0, 0)
        idle()
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
    }

    @Test
    fun `the demo can be controlled from the notification`() {
        val g = start()
        assertNull(shown())
        g.player.playDemo(48_000)
        val service = runService()!!
        until("media controls") { shown()?.buttons == listOf("Pause", "Stop playing") }
        assertEquals("Demo music", shown()!!.title)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, service.foregroundServiceType)
        assertNotNull(shown()!!.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, android.media.session.MediaSession.Token::class.java))
        assertTrue("the effect for all apps would be applied twice", g.engine.diagnostics.value.localPcmActive)
        press("Pause")
        assertEquals(PlayerStatus.PAUSED, g.player.state.value.status)
        assertFalse("other apps get their effect back", g.engine.diagnostics.value.localPcmActive)
        press("Play")
        assertTrue(g.player.state.value.isPlaying)
        press("Pause")
        idle(11 * 60_000L)
        assertEquals("a forgotten player does not stay forever", PlayerStatus.IDLE, g.player.state.value.status)
        endService()
        assertFalse(g.engine.diagnostics.value.foregroundServiceRunning)
    }

    @Test
    fun `stopping playback leaves the equalizer running`() {
        val g = start(settings(AppSettings(backgroundEnabled = true)))
        val service = runService()!!
        g.player.playDemo(48_000)
        idle()
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, service.foregroundServiceType)
        press("Stop playing")
        assertEquals("Flat Reference", shown()!!.title)
        assertFalse(shadowOf(service).isStoppedBySelf)
    }

    /** Notes the purposes that a service names to Android. */
    @Implements(Service::class)
    class PurposeShadow : ShadowService() {
        @Implementation(minSdk = 29)
        override fun startForeground(id: Int, notification: Notification, foregroundServiceType: Int) {
            purposes += foregroundServiceType
            super.startForeground(id, notification, foregroundServiceType)
        }

        companion object {
            val purposes = ArrayList<Int>()
        }
    }

    /** Android ends a capture as soon as the service that does it does not name it as a purpose anymore. */
    @Test
    @Config(shadows = [PurposeShadow::class])
    fun `the service names the capture as its purpose for as long as it lasts`() {
        PurposeShadow.purposes.clear()
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = "org.example.music"
            applicationInfo = ApplicationInfo().also { it.packageName = packageName }
        })
        val calls = CopyOnWriteArrayList<String>()
        val permission = Class.forName("android.media.projection.IMediaProjection")
        val projection = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(permission)) { _, method, _ ->
            calls += method.name
            when (method.returnType) {
                Boolean::class.java -> true
                Int::class.java -> 0
                else -> null
            }
        }
        val answer = Bundle().apply {
            putBinder("android.media.projection.extra.EXTRA_MEDIA_PROJECTION", Binder().also { it.attachInterface(projection as IInterface, permission.name) })
        }
        val g = start(settings(AppSettings(backgroundEnabled = true)))
        runService()
        assertTrue(ViperDspService.startCapture(app, "org.example.music", Activity.RESULT_OK, Intent().putExtras(answer)))
        runService()
        // It does not last long here, because Robolectric cannot capture.
        until("the permission is given back") { "stop" in calls }
        idle()
        assertNull(g.projection.value)
        val capturing = PurposeShadow.purposes.map { it and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION != 0 }
        assertEquals("without a gap", listOf(false, true, false), capturing.filterIndexed { i, it -> i == 0 || it != capturing[i - 1] })
    }

    @Test
    fun `the player is polite to other apps`() {
        val g = start()
        val shadow = shadowOf(audio)
        g.player.playDemo(48_000)
        idle()
        val listener = shadow.lastAudioFocusRequest.audioFocusRequest.let { request ->
            AudioFocusRequest::class.java.getMethod("getOnAudioFocusChangeListener").invoke(request) as AudioManager.OnAudioFocusChangeListener
        }
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals("a phone call", PlayerStatus.PAUSED, g.player.state.value.status)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertTrue("goes on by itself", g.player.state.value.isPlaying)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertTrue(g.player.state.value.isPlaying)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        idle()
        assertEquals("headphones were unplugged", PlayerStatus.PAUSED, g.player.state.value.status)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertFalse("does not start by itself", g.player.state.value.isPlaying)
        g.player.play()
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertFalse("another app plays music now", g.player.state.value.isPlaying)

        g.player.stop()
        idle()
        val texts = ArrayList<String>()
        g.player.onError = { texts += it }
        shadow.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        g.player.playDemo(48_000)
        assertFalse(g.player.state.value.isActive)
        assertEquals(1, texts.size)
    }

    @Test
    fun `outputs and apps switch the sound without the screen`() {
        val stored = StoredDspState(
            routeConfigs = mapOf(OutputRoute.SPEAKER to DspConfig(outputGainDb = 1f), OutputRoute.BLUETOOTH to DspConfig(outputGainDb = 2f)),
            perAppRules = listOf(PerAppProfileRule("r", "Player", "com.example.player", "viper_bass"))
        )
        val g = start(stored)
        assertEquals(1f, g.controller.state.value.config.outputGainDb, 0f)
        connect(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        assertEquals(2f, g.controller.state.value.config.outputGainDb, 0f)
        music(open = true, session = 77, packageName = "com.example.player")
        until("the rule is used") { g.controller.state.value.ruleApp == "com.example.player" }
        assertEquals("viper_bass", g.controller.state.value.config.activePresetId)
        music(open = true, session = 78, packageName = "not a package name; rm -rf")
        music(open = true, session = -5, packageName = "com.example.evil")
        until("unknown apps have no rule") { g.engine.announcedApps.value.none { it.contains("evil") } }
        music(open = false, session = 78, packageName = "")
        music(open = false, session = 77, packageName = "com.example.player")
        until("the rule ends") { g.controller.state.value.ruleApp == null }
        connect(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        assertEquals(1f, g.controller.state.value.config.outputGainDb, 0f)
    }

    @Test
    fun `the tile is a power switch that works without the app`() {
        val g = start()
        val tile = Robolectric.buildService(ViperTileService::class.java).create().get()
        tile.onStartListening()
        tile.onClick()
        assertFalse(g.controller.state.value.settings.masterEnabled)
        assertFalse(g.engine.diagnostics.value.running)
        assertNull(runService())
        tile.onClick()
        assertTrue(g.engine.diagnostics.value.running)
        assertTrue("it has to go on without the app", g.controller.state.value.settings.backgroundEnabled)
        assertNotNull(runService())
        tile.onStopListening()
    }

    private fun startsOnBoot(settings: AppSettings): Boolean {
        storeSettings(app, settings(settings))
        app.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(app.packageName))
        repeat(40) {
            idle(5)
            Thread.sleep(5)
        }
        return runService() != null
    }

    @Test
    fun `starts on boot if the user wants it`() = assertTrue(startsOnBoot(AppSettings(backgroundEnabled = true, startOnBoot = true)))

    @Test
    fun `background mode alone does not start on boot`() = assertFalse(startsOnBoot(AppSettings(backgroundEnabled = true, startOnBoot = false)))

    @Test
    fun `does not start on boot with the power off`() = assertFalse(startsOnBoot(AppSettings(masterEnabled = false, backgroundEnabled = true, startOnBoot = true)))
}
