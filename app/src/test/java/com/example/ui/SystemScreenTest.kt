package com.example.ui

import android.content.Intent
import android.media.audiofx.AudioEffect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

class SystemScreenTest : ScreenTest() {
    @Test
    fun `a rule from a sound that was never saved`() {
        open()
        edit { it.copy(bandGains = List(10) { i -> if (i == 0) 8f else 0f }) }
        compose.runOnIdle { controller.setRule("Good Music", "org.example.music", null) }
        val rule = state.stored.perAppRules.single()
        assertEquals(8f, rule.customConfig!!.bandGains[0])

        // It is used while the app plays, and changes are kept with it.
        edit { it.copy(bandGains = List(10) { 0f }) }
        app.sendBroadcast(Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).putExtra(AudioEffect.EXTRA_AUDIO_SESSION, 77).putExtra(AudioEffect.EXTRA_PACKAGE_NAME, "org.example.music"))
        until("the app is noticed") { state.rule != null }
        assertEquals(8f, config.bandGains[0])
        node("nav_equalizer").performClick()
        node("rule_banner").assertIsDisplayed()
        compose.onNodeWithText("Use my sound").performClick()
        compose.waitForIdle()
        assertEquals(0f, config.bandGains[0])

        // Messages lie over the lower end of the screen for some seconds.
        compose.mainClock.advanceTimeBy(12_000)
        node("nav_system").performClick()
        node("delete_rule_org.example.music").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(state.stored.perAppRules.isEmpty())
    }

    @Test
    fun `the equalizer entry of a music app opens this app with its session`() {
        val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).setClass(app, MainActivity::class.java)
            .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, 321).putExtra(AudioEffect.EXTRA_PACKAGE_NAME, "org.example.music")
        assertNotNull("other apps find it", app.packageManager.resolveActivity(Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).setPackage(app.packageName), 0))
        open(intent = intent)
        until("the app is known") { state.apps == listOf("org.example.music") }
        scenario!!.recreate()
        compose.waitForIdle()
        assertEquals(listOf("org.example.music"), state.apps)
    }

    @Test
    fun `the background mode does not depend on the notification permission`() {
        shadowOf(app).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        open()
        node("nav_system").performClick()
        node("switch_foreground_service").performScrollTo().assertIsOff().performClick()
        compose.waitForIdle()
        assertTrue(state.settings.backgroundEnabled)
        node("switch_foreground_service").assertIsOn()
        node("switch_start_on_boot").performScrollTo().performClick()
        assertTrue(state.settings.startOnBoot)
        node("switch_foreground_service").performScrollTo().performClick()
        assertFalse("needs the background mode", state.settings.startOnBoot)
    }

    @Test
    fun `the player bar controls the demo`() {
        open()
        assertFalse(exists("player_bar"))
        node("audition_toggle_card").performScrollTo().performClick()
        until("it plays") { graph.player.state.value.isPlaying }
        compose.mainClock.advanceTimeBy(500)
        node("player_bar").assertIsDisplayed()
        node("player_play_pause").performClick()
        until("it pauses") { !graph.player.state.value.isPlaying }
        assertTrue("paused, not gone", graph.player.state.value.isActive)
        node("nav_fx_rack").performClick()
        node("player_play_pause").performClick()
        until("it plays") { graph.player.state.value.isPlaying }
        node("player_close").performClick()
        until("it ends") { !graph.player.state.value.isActive }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        assertFalse(exists("player_bar"))
    }
}
