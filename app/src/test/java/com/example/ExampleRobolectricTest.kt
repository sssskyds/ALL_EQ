package com.example

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.audio.ViperDspService
import com.example.audio.ViperEngineHolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("ViperFX EQ", appName)
    }

    @Test
    fun `viper dsp foreground service starts and stops safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = ViperEngineHolder.getEngine(context)
        engine.setLocalPcmBusActive(true, sessionId = 42, bitrateLabel = "96kHz 32F")

        val startIntent = Intent(context, ViperDspService::class.java).apply {
            action = ViperDspService.ACTION_START
            putExtra(ViperDspService.EXTRA_PRESET_NAME, "Studio Flat")
        }
        val controller = Robolectric.buildService(ViperDspService::class.java, startIntent)
            .create()
            .startCommand(0, 0)
        assertNotNull(controller.get())

        val stopIntent = Intent(context, ViperDspService::class.java).apply {
            action = ViperDspService.ACTION_STOP
        }
        controller.withIntent(stopIntent).startCommand(0, 1)
        assertFalse(engine.diagnostics.value.localPcmActive)
        assertFalse(engine.diagnostics.value.spatialHalActive)
        assertEquals("Stopped", engine.diagnostics.value.sessionLabel)

        ViperDspService.stop(context)
        controller.destroy()
    }
}
