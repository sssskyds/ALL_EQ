package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.HybridAudioPlayer
import com.example.audio.player.HybridPlaybackState
import com.example.audio.player.RepeatMode
import com.example.ui.theme.ViperCyan
import com.example.ui.theme.ViperEmerald
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkMuted
import com.example.ui.theme.ViperInkPrimary
import com.example.ui.theme.ViperInkSecondary
import com.example.ui.theme.ViperOnEmerald
import com.example.ui.theme.ViperPanel
import com.example.ui.theme.ViperRack
import com.example.ui.theme.ViperSlot
import kotlinx.coroutines.delay
import java.util.Locale

/** The player's controls. They stay in place on all tabs, so that a sound can be changed while it is heard. */
@Composable
fun PlayerBar(playback: HybridPlaybackState, player: HybridAudioPlayer, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible = playback.isActive || playback.queue.isNotEmpty(), modifier = modifier) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        var showsQueue by rememberSaveable { mutableStateOf(false) }
        var position by remember { mutableLongStateOf(0L) }
        LaunchedEffect(playback.isPlaying, playback.seeks, playback.index, playback.special) {
            do {
                position = player.positionMs
                delay(250)
            } while (playback.isPlaying)
        }
        val duration = playback.durationMs

        Surface(color = ViperPanel, modifier = Modifier.fillMaxWidth().testTag("player_bar")) {
            Column {
                Box(
                    Modifier.fillMaxWidth().height(2.dp).drawBehind {
                        drawRect(ViperHairline)
                        if (duration > 0) drawRect(ViperEmerald, size = Size(size.width * (position.toFloat() / duration).coerceIn(0f, 1f), size.height))
                    }
                )
                Row(modifier = Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 56.dp)
                            .clickable(onClickLabel = if (expanded) "Show less" else "Show more", role = Role.Button) { expanded = !expanded }
                            .testTag("player_title"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(if (expanded) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess, contentDescription = null, tint = ViperInkMuted, modifier = Modifier.size(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(playback.trackTitle, style = MaterialTheme.typography.titleSmall, color = ViperInkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(subtitle(playback), style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (playback.isLocalTrack) PlayerButton(Icons.Filled.SkipPrevious, "Previous", "player_previous", onClick = player::previous)
                    if (!playback.isCapture) FilledIconButton(
                        onClick = player::togglePlay,
                        modifier = Modifier.testTag("player_play_pause"),
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = ViperEmerald, contentColor = ViperOnEmerald)
                    ) { Icon(if (playback.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (playback.isPlaying) "Pause" else "Play") }
                    if (playback.isLocalTrack) PlayerButton(Icons.Filled.SkipNext, "Next", "player_next", enabled = playback.hasNext, onClick = player::next)
                    PlayerButton(Icons.Filled.Close, "Stop and close", "player_close") { player.stop(clear = playback.special == null) }
                }
                AnimatedVisibility(visible = expanded) {
                    Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, bottom = 4.dp)) {
                        if (duration > 0) SeekSlider(position, duration, onSeek = player::seekTo)
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                listOf(playback.formatLabel, if (playback.queue.size > 1 && playback.isLocalTrack) "${playback.index + 1} of ${playback.queue.size}" else "")
                                    .filter { it.isNotEmpty() }.joinToString(" • "),
                                style = MaterialTheme.typography.labelSmall, color = ViperCyan, modifier = Modifier.weight(1f)
                            )
                            if (playback.isLocalTrack) {
                                val repeat = playback.repeat
                                PlayerButton(
                                    if (repeat == RepeatMode.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat, repeat.label, "player_repeat",
                                    tint = if (repeat == RepeatMode.OFF) ViperInkMuted else ViperEmerald
                                ) { player.setRepeat(RepeatMode.entries[(repeat.ordinal + 1) % RepeatMode.entries.size]) }
                                PlayerButton(Icons.AutoMirrored.Filled.QueueMusic, "Queue", "player_queue") { showsQueue = true }
                            }
                        }
                    }
                }
            }
        }
        if (showsQueue) QueueDialog(playback, onSelect = player::skipTo, onDismiss = { showsQueue = false })
    }
}

private fun subtitle(playback: HybridPlaybackState): String = when {
    playback.isCapture -> "Plays through this app"
    playback.special != null -> "Built-in test sound"
    else -> playback.track?.artist?.ifBlank { null } ?: playback.formatLabel.ifEmpty { "Your file" }
}

@Composable
private fun PlayerButton(
    icon: ImageVector,
    label: String,
    tag: String,
    enabled: Boolean = true,
    tint: Color = ViperInkSecondary,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.testTag(tag),
        colors = IconButtonDefaults.iconButtonColors(contentColor = tint, disabledContentColor = ViperInkMuted.copy(alpha = 0.35f))
    ) { Icon(icon, contentDescription = label) }
}

@Composable
private fun SeekSlider(positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit) {
    // While the finger is on it, the slider shows where it would go.
    var target by remember { mutableStateOf<Float?>(null) }
    val shown = target ?: positionMs.toFloat()
    Slider(
        value = shown.coerceIn(0f, durationMs.toFloat()),
        onValueChange = { target = it },
        onValueChangeFinished = {
            target?.let { onSeek(it.toLong()) }
            target = null
        },
        valueRange = 0f..durationMs.toFloat(),
        modifier = Modifier
            .height(36.dp)
            .testTag("player_seek")
            .semantics {
                contentDescription = "Position"
                stateDescription = "${formatTime(shown.toLong())} of ${formatTime(durationMs)}"
            },
        colors = SliderDefaults.colors(thumbColor = ViperEmerald, activeTrackColor = ViperEmerald, inactiveTrackColor = ViperSlot)
    )
    Row(modifier = Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatTime(shown.toLong()), style = MaterialTheme.typography.labelSmall, color = ViperInkSecondary)
        Text(formatTime(durationMs), style = MaterialTheme.typography.labelSmall, color = ViperInkSecondary)
    }
}

internal fun formatTime(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

@Composable
private fun QueueDialog(playback: HybridPlaybackState, onSelect: (Int) -> Unit, onDismiss: () -> Unit) {
    val current = playback.index.takeIf { playback.isLocalTrack } ?: -1
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ViperRack,
        title = { Text("Queue") },
        text = {
            LazyColumn(state = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceAtLeast(0)), modifier = Modifier.heightIn(max = 380.dp)) {
                itemsIndexed(playback.queue) { i, track ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = i == current, role = Role.Button) { onSelect(i) }
                            .background(if (i == current) ViperPanel else Color.Transparent)
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(track.title, style = MaterialTheme.typography.titleSmall, color = if (i == current) ViperEmerald else ViperInkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (track.artist.isNotEmpty()) Text(track.artist, style = MaterialTheme.typography.bodySmall, color = ViperInkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
