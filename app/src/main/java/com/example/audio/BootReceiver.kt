package com.example.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.DspRepository
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** Brings the equalizer back after the phone or the app was restarted, if the user wants that. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val app = context.applicationContext
        MainScope().launch {
            try {
                val settings = DspRepository(app).load().settings
                // Everything else follows from the settings, as if the app had been opened.
                if (settings.startOnBoot && settings.masterEnabled) ViperEngineHolder.get(app).controller.awaitLoaded()
            } catch (_: Exception) {
                // Without settings there is nothing to start.
            } finally {
                pending.finish()
            }
        }
    }
}
