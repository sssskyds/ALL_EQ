package com.example.audio

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** The power switch in Android's Quick Settings. */
class ViperTileService : TileService() {
    private var scope: CoroutineScope? = null

    override fun onStartListening() {
        val controller = ViperEngineHolder.get(this).controller
        scope?.cancel()
        scope = MainScope().also { it.launch { controller.state.collect { s -> if (s.loaded) show(s) } } }
    }

    override fun onStopListening() {
        scope?.cancel()
        scope = null
    }

    override fun onClick() = ViperEngineHolder.get(this).togglePower()

    private fun show(s: DspState) {
        val tile = qsTile ?: return
        val on = s.settings.masterEnabled
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = if (on) s.presetName else "Off"
        tile.updateTile()
    }
}
