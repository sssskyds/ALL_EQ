package com.example

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.audio.AudioFrameAnalysis
import com.example.audio.IqooDynamicLightController
import com.example.audio.ViperDspService
import com.example.model.HaloRgbConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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
    fun `iqoo dynamic light decays smoothly and cancels pending beat pulses`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = IqooDynamicLightController(context)
        val cfg = HaloRgbConfig(
            enabled = true,
            notificationBeatMode = true,
            beatTriggerThresholdPct = 40,
            decaySpeed = 20
        )

        val peakFrame = AudioFrameAnalysis(
            spectrum32 = List(32) { 0.8f },
            bassEnergy = 0.9f,
            midEnergy = 0.5f,
            trebleEnergy = 0.4f,
            beatIntensity = 0.9f
        )
        controller.onAudioFrame(peakFrame, cfg)
        val peakTelemetry = controller.telemetry.value
        assertTrue("Expected beat energy > 0.5", peakTelemetry.beatIntensity > 0.5f)

        val silentFrame = AudioFrameAnalysis(List(32) { 0f }, 0f, 0f, 0f, 0f)
        controller.onAudioFrame(silentFrame, cfg)
        val decayedTelemetry = controller.telemetry.value
        assertTrue(
            "Slow decaySpeed (20%) should preserve partial energy instead of snapping to 0",
            decayedTelemetry.beatIntensity > 0.1f && decayedTelemetry.beatIntensity < peakTelemetry.beatIntensity
        )

        controller.cancelBeatNotification()
    }

    @Test
    fun `viper dsp foreground service starts and stops safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val startIntent = Intent(context, ViperDspService::class.java).apply {
            action = ViperDspService.ACTION_START
            putExtra(ViperDspService.EXTRA_PRESET_NAME, "Studio Flat")
        }
        val controller = Robolectric.buildService(ViperDspService::class.java, startIntent)
            .create()
            .startCommand(0, 0)
        assertNotNull(controller.get())

        ViperDspService.stop(context)
        controller.destroy()
    }
}
