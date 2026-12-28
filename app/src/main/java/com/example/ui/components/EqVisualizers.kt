package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.audio.HybridAudioPlayer
import com.example.model.EqBands
import com.example.ui.theme.ViperAmber
import com.example.ui.theme.ViperCoral
import com.example.ui.theme.ViperCyan
import com.example.ui.theme.ViperEmerald
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkMuted
import com.example.ui.theme.ViperInkPrimary
import com.example.ui.theme.ViperInkSecondary
import com.example.ui.theme.ViperPanelHigh
import com.example.ui.theme.ViperSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Sliders move in steps of half a decibel. */
fun snapGain(db: Float): Float = ((db * 2f).roundToInt() / 2f).coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)

fun formatDb(db: Float, unit: Boolean = false): String =
    (if (abs(db) < 0.05f) "0.0" else String.format(Locale.US, "%+.1f", db)) + if (unit) " dB" else ""

private val FaderMargin = 12.dp

/** The travel of a fader in pixels. */
private class FaderTrack(height: Float, density: Density) {
    private val top = with(density) { FaderMargin.toPx() }
    private val length = max(1f, height - 2 * top)
    val middle = top + length / 2f
    val dbPerPixel = (EqBands.MAX_DB - EqBands.MIN_DB) / length

    fun y(db: Float) = middle - db.coerceIn(EqBands.MIN_DB, EqBands.MAX_DB) / dbPerPixel
    fun db(y: Float) = (middle - y) * dbPerPixel
}

/**
 * One slider of the equalizer. Only its handle can be dragged, so that swiping over the sliders still scrolls. A tap
 * moves the handle, a double tap sets it to zero.
 */
@Composable
fun PrecisionVerticalFader(
    bandIndex: Int,
    freqLabel: String,
    spokenLabel: String,
    gainDb: Float,
    active: Boolean,
    onGainChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedGain by animateFloatAsState(gainDb, spring(stiffness = 900f, dampingRatio = 0.9f), label = "fader_$bandIndex")
    val currentGain by rememberUpdatedState(gainDb)
    val change by rememberUpdatedState(onGainChange)
    val color = when {
        !active -> ViperInkMuted
        gainDb > 0.1f -> ViperEmerald
        gainDb < -0.1f -> ViperCyan
        else -> ViperInkSecondary
    }

    Column(
        modifier = modifier
            .width(46.dp)
            .testTag("eq_fader_$bandIndex")
            .clearAndSetSemantics {
                contentDescription = spokenLabel
                stateDescription = formatDb(gainDb, unit = true)
                progressBarRangeInfo = ProgressBarRangeInfo(gainDb, EqBands.MIN_DB..EqBands.MAX_DB, steps = 23)
                setProgress { target ->
                    change(snapGain(target))
                    true
                }
                customActions = listOf(CustomAccessibilityAction("Set to zero") { change(0f); true })
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(formatDb(gainDb), style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
        Canvas(
            modifier = Modifier
                .width(46.dp)
                .height(166.dp)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { change(0f) },
                        onTap = { at -> change(snapGain(FaderTrack(size.height.toFloat(), this).db(at.y))) }
                    )
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val track = FaderTrack(size.height.toFloat(), this)
                        if (abs(down.position.y - track.y(currentGain)) > 26.dp.toPx()) return@awaitEachGesture
                        var gain = currentGain
                        fun follow(pixels: Float) {
                            gain = (gain - pixels * track.dbPerPixel).coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)
                            change(snapGain(gain))
                        }
                        val start = awaitVerticalTouchSlopOrCancellation(down.id) { event, over ->
                            event.consume()
                            follow(over)
                        } ?: return@awaitEachGesture
                        verticalDrag(start.id) { event ->
                            follow(event.positionChange().y)
                            event.consume()
                        }
                    }
                }
        ) { drawFader(animatedGain, active) }
        Text(freqLabel, style = MaterialTheme.typography.labelMedium, color = ViperInkPrimary, maxLines = 1)
    }
}

private fun DrawScope.drawFader(gain: Float, active: Boolean) {
    val track = FaderTrack(size.height, this)
    val centerX = size.width / 2f
    val railWidth = 6.dp.toPx()
    val rounded = CornerRadius(railWidth / 2f)
    val gap = railWidth / 2f + 3.dp.toPx()

    listOf(12f, 6f, 0f, -6f, -12f).forEach { db ->
        val y = track.y(db)
        val length = (if (db == 0f) 9.dp else 4.dp).toPx()
        val color = if (db == 0f) ViperInkMuted.copy(alpha = 0.8f) else ViperHairline
        drawLine(color, Offset(centerX - gap - length, y), Offset(centerX - gap, y), 1.2f)
        drawLine(color, Offset(centerX + gap, y), Offset(centerX + gap + length, y), 1.2f)
    }
    val top = track.y(EqBands.MAX_DB)
    drawRoundRect(ViperSlot, Offset(centerX - railWidth / 2f, top), Size(railWidth, track.y(EqBands.MIN_DB) - top), rounded)

    val y = track.y(gain)
    val color = if (!active) ViperInkMuted.copy(alpha = 0.5f) else if (gain >= 0f) ViperEmerald else ViperCyan
    val from = min(track.middle, y)
    val to = max(track.middle, y)
    if (to - from > 1f) drawRoundRect(color, Offset(centerX - railWidth / 2f, from), Size(railWidth, to - from), rounded)

    val handle = Size(28.dp.toPx(), 16.dp.toPx())
    val at = Offset(centerX - handle.width / 2f, y - handle.height / 2f)
    val corner = CornerRadius(4.dp.toPx())
    drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF333D4D), ViperPanelHigh, Color(0xFF161C24)), at.y, at.y + handle.height), at, handle, corner)
    drawRoundRect(ViperInkMuted.copy(alpha = 0.55f), at, handle, corner, style = Stroke(1.dp.toPx()))
    drawLine(color, Offset(centerX - handle.width * 0.28f, y), Offset(centerX + handle.width * 0.28f, y), 2.dp.toPx(), StrokeCap.Round)
}

/** A small picture of a curve for lists. */
@Composable
fun MiniEqSparkline(
    bandGains: List<Float>,
    isActive: Boolean,
    modifier: Modifier = Modifier,
    accentColor: Color = ViperEmerald
) {
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(ViperSlot)
            .border(1.dp, if (isActive) accentColor.copy(alpha = 0.55f) else ViperHairline, RoundedCornerShape(8.dp))
            .padding(6.dp)
    ) {
        val middle = size.height / 2f
        drawLine(ViperHairline, Offset(0f, middle), Offset(size.width, middle), 1f)
        if (bandGains.size < 2) return@Canvas
        val step = size.width / (bandGains.size - 1)
        val points = bandGains.mapIndexed { i, db -> Offset(i * step, middle * (1f - db.coerceIn(EqBands.MIN_DB, EqBands.MAX_DB) / EqBands.MAX_DB)) }
        val line = Path().apply {
            moveTo(points[0].x, points[0].y)
            points.zipWithNext { a, b ->
                val x = (a.x + b.x) / 2f
                cubicTo(x, a.y, x, b.y, b.x, b.y)
            }
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(points.last().x, middle)
            lineTo(points[0].x, middle)
            close()
        }
        drawPath(fill, accentColor.copy(alpha = if (isActive) 0.25f else 0.12f))
        drawPath(line, accentColor.copy(alpha = if (isActive) 1f else 0.72f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Spectrum and levels of the app's own player, refreshed for the screen. */
@Stable
class LiveAudio {
    var spectrum by mutableStateOf<List<Float>>(emptyList())
        internal set
    var peakDb by mutableFloatStateOf(SILENCE)
        internal set
    var reductionDb by mutableFloatStateOf(0f)
        internal set
    var isClipping by mutableStateOf(false)
        internal set

    internal fun clear() {
        spectrum = emptyList()
        peakDb = SILENCE
        reductionDb = 0f
        isClipping = false
    }

    companion object {
        const val SILENCE = -120f
    }
}

@Composable
fun rememberLiveAudio(player: HybridAudioPlayer, isPlaying: Boolean): LiveAudio {
    val live = remember { LiveAudio() }
    LaunchedEffect(player, isPlaying) {
        if (!isPlaying) return@LaunchedEffect live.clear()
        val processor = player.processor
        processor.takeLevels()
        var clippedFor = 0
        while (true) {
            delay(FRAME_MS)
            live.spectrum = withContext(Dispatchers.Default) { processor.analyze().spectrum32 }
            val now = processor.takeLevels()
            // Falls slowly enough to be read.
            live.peakDb = max(now.peakDb, live.peakDb - 0.8f)
            live.reductionDb = min(now.limiterReductionDb, live.reductionDb + 0.3f).coerceAtMost(0f)
            clippedFor = if (now.clippedSamples > 0) CLIP_HOLD else clippedFor - 1
            live.isClipping = clippedFor > 0
        }
    }
    return live
}

private const val FRAME_MS = 33L

/** Frames a clipped sample stays visible, about two seconds. */
private const val CLIP_HOLD = 60

/** Output level of the app's own player. */
@Composable
fun LevelMeter(live: LiveAudio, modifier: Modifier = Modifier) {
    val peak = live.peakDb
    val text = if (peak <= -60f) "silent" else String.format(Locale.US, "%.1f dB", peak)
    val limiter = if (live.reductionDb < -0.1f) String.format(Locale.US, "Limiter %.1f dB", live.reductionDb) else "Limiter idle"
    Row(
        modifier = modifier
            .testTag("level_meter")
            .clearAndSetSemantics { contentDescription = "Output peak $text. $limiter." + if (live.isClipping) " Clipping." else "" },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(modifier = Modifier.weight(1f).height(8.dp)) {
            val rounded = CornerRadius(size.height / 2f)
            drawRoundRect(ViperSlot, cornerRadius = rounded)
            val part = ((peak + METER_RANGE) / METER_RANGE).coerceIn(0f, 1f)
            if (part > 0f) drawRoundRect(
                Brush.horizontalGradient(0f to ViperEmerald, 0.8f to ViperEmerald, 0.93f to ViperAmber, 1f to ViperCoral, startX = 0f, endX = size.width),
                size = Size(size.width * part, size.height), cornerRadius = rounded
            )
        }
        Text(text, style = MaterialTheme.typography.labelSmall, color = ViperInkPrimary, maxLines = 1, modifier = Modifier.width(56.dp))
        Text(limiter, style = MaterialTheme.typography.labelSmall, color = if (live.reductionDb < -0.1f) ViperAmber else ViperInkMuted, maxLines = 1)
        Text(
            "CLIP",
            style = MaterialTheme.typography.labelSmall,
            color = if (live.isClipping) ViperCoral else ViperInkMuted.copy(alpha = 0.45f),
            maxLines = 1
        )
    }
}

private const val METER_RANGE = 48f

@Composable
fun TelemetryPill(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    accentColor: Color = ViperEmerald
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(if (active) accentColor.copy(alpha = 0.14f) else ViperSlot)
            .border(1.dp, if (active) accentColor.copy(alpha = 0.45f) else ViperHairline, CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(if (active) accentColor else ViperInkMuted))
        Text(label, style = MaterialTheme.typography.labelSmall, color = if (active) accentColor else ViperInkSecondary)
    }
}
