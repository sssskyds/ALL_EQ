package com.example.audio

import android.app.PendingIntent
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import com.example.R
import com.example.audio.player.HybridPlaybackState
import com.example.audio.player.PlayerStatus

/** Connects the player with headset buttons, the lock screen and Android's media controls. */
class MediaControls(
    context: Context,
    private val player: HybridAudioPlayer,
    openApp: PendingIntent,
    private val toggleEffects: () -> Unit
) {
    private val session = MediaSession(context, "ViperFX")
    val token: MediaSession.Token get() = session.sessionToken

    init {
        @Suppress("DEPRECATION") // Still needed before Android 8.
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
        session.setSessionActivity(openApp)
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = player.play()
            override fun onPause() = player.pause()
            override fun onStop() = player.stop()
            override fun onSkipToNext() = player.next()
            override fun onSkipToPrevious() = player.previous()
            override fun onSeekTo(pos: Long) = player.seekTo(pos)
            override fun onCustomAction(action: String, extras: Bundle?) {
                if (action == TOGGLE_EFFECTS) toggleEffects()
            }
        })
        session.isActive = true
    }

    fun update(state: HybridPlaybackState, effectsOn: Boolean) {
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, state.trackTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle(state))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, if (state.isLocalTrack && state.durationMs > 0) state.durationMs else -1)
                .build()
        )
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
        if (state.isLocalTrack) actions = actions or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (state.hasNext) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
        val status = when (state.status) {
            PlayerStatus.PLAYING -> PlaybackState.STATE_PLAYING
            PlayerStatus.PAUSED -> PlaybackState.STATE_PAUSED
            PlayerStatus.IDLE -> PlaybackState.STATE_STOPPED
        }
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(status, player.positionMs, if (state.isPlaying) 1f else 0f)
                .addCustomAction(TOGGLE_EFFECTS, if (effectsOn) "Turn effects off" else "Turn effects on", if (effectsOn) R.drawable.ic_effects_on else R.drawable.ic_effects_off)
                .build()
        )
    }

    fun release() {
        session.isActive = false
        session.release()
    }

    companion object {
        private const val TOGGLE_EFFECTS = "com.example.audio.TOGGLE_EFFECTS"

        fun subtitle(state: HybridPlaybackState): String = when {
            state.isCapture -> "Through the effects of ViperFX EQ"
            else -> state.track?.artist.orEmpty().ifBlank { "ViperFX EQ" }
        }
    }
}
