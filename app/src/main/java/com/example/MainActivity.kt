package com.example

import android.content.Intent
import android.graphics.Color
import android.media.audiofx.AudioEffect
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.audio.AudioGraph
import com.example.audio.ViperDspService
import com.example.audio.ViperEngineHolder
import com.example.ui.ViperApp
import com.example.ui.theme.ViperFxTheme

class MainActivity : ComponentActivity() {
    private val graph: AudioGraph by lazy { ViperEngineHolder.get(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        // After a rotation the intent is the same one again.
        if (savedInstanceState == null) openFromMusicApp(intent)
        setContent {
            ViperFxTheme {
                ViperApp()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFromMusicApp(intent)
    }

    override fun onStart() {
        super.onStart()
        // Android may have refused both while the app was in the background.
        graph.updateService()
        graph.engine.refreshOutput()
    }

    override fun onResume() {
        super.onResume()
        // The user may just have allowed notifications.
        ViperDspService.showNotification(this)
    }

    override fun onStop() {
        graph.controller.flush()
        super.onStop()
    }

    /** The "Equalizer" entry of a music app tells which sound it is about. */
    private fun openFromMusicApp(intent: Intent?) {
        if (intent?.action != AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL) return
        // Any app can send this. A malformed one must not stop this app from opening.
        runCatching { graph.engine.openSession(intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0), intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)) }
    }
}
