package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.model.EqBands
import com.example.ui.theme.ViperAmber
import com.example.ui.theme.ViperCyan
import com.example.ui.theme.ViperEmerald
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkMuted
import com.example.ui.theme.ViperInkPrimary
import com.example.ui.theme.ViperInkSecondary
import com.example.ui.theme.ViperPanelHigh
import com.example.ui.theme.ViperSlot
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Interactive Multi-Band (10/15/20/25/31-band) Frequency Response Curve Canvas
 * with 32-band live FFT spectrum underlay and touch-to-sculpt gestures.
 */
@Composable
fun InteractiveEqCurveCanvas(
    bandGains: List<Float>,
    liveSpectrum32: List<Float>,
    masterEnabled: Boolean,
    isAudioActive: Boolean,
    modeLabel: String,
    onSculptBand: (bandIndex: Int, gainDb: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeAccent = if (masterEnabled) ViperEmerald else ViperInkMuted
    val secondaryAccent = if (masterEnabled) ViperAmber else ViperInkMuted
    val bandCount = bandGains.size.coerceAtLeast(2)
    val latestOnSculpt by rememberUpdatedState(onSculptBand)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(154.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.verticalGradient(listOf(ViperSlot, Color(0xFF10151C))))
            .border(1.dp, ViperHairline, RoundedCornerShape(16.dp))
            .testTag("eq_curve_canvas")
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 14.dp)
                .pointerInput(bandCount) {
                    detectTapGestures { offset ->
                        val idx = ((offset.x / size.width.coerceAtLeast(1)) * (bandCount - 1))
                            .roundToInt()
                            .coerceIn(0, bandCount - 1)
                        val normY = 1f - (offset.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val db = EqBands.MIN_DB + normY * (EqBands.MAX_DB - EqBands.MIN_DB)
                        latestOnSculpt(idx, db)
                    }
                }
                .pointerInput(bandCount) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        val pos = change.position
                        val idx = ((pos.x / size.width.coerceAtLeast(1)) * (bandCount - 1))
                            .roundToInt()
                            .coerceIn(0, bandCount - 1)
                        val normY = 1f - (pos.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val db = EqBands.MIN_DB + normY * (EqBands.MAX_DB - EqBands.MIN_DB)
                        latestOnSculpt(idx, db)
                    }
                }
        ) {
            val w = size.width
            val h = size.height
            val midY = h / 2f
            val stepX = w / (bandCount - 1)

            // Horizontal dB grid lines
            val dashed = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
            listOf(0f, 0.25f, 0.75f, 1f).forEach { frac ->
                drawLine(
                    color = ViperHairline.copy(alpha = 0.52f),
                    start = Offset(0f, h * frac),
                    end = Offset(w, h * frac),
                    strokeWidth = 1f,
                    pathEffect = dashed
                )
            }
            drawLine(
                color = ViperInkMuted.copy(alpha = 0.55f),
                start = Offset(0f, midY),
                end = Offset(w, midY),
                strokeWidth = 1.4f
            )

            // 32-Band live spectrum underlay
            if (isAudioActive && liveSpectrum32.isNotEmpty()) {
                val barSlot = w / liveSpectrum32.size
                val barW = (barSlot * 0.62f).coerceAtLeast(3f)
                liveSpectrum32.forEachIndexed { idx, energy ->
                    if (energy > 0.02f) {
                        val barH = (h * 0.88f * energy).coerceIn(3f, h)
                        val x = idx * barSlot + (barSlot - barW) * 0.5f
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    secondaryAccent.copy(alpha = 0.36f),
                                    activeAccent.copy(alpha = 0.14f),
                                    Color.Transparent
                                ),
                                startY = h - barH,
                                endY = h
                            ),
                            topLeft = Offset(x, h - barH),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(3f, 3f)
                        )
                    }
                }
            }

            // Curve points
            val points = List(bandCount) { i ->
                val gain = bandGains.getOrElse(i) { 0f }.coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)
                val norm = (gain - EqBands.MIN_DB) / (EqBands.MAX_DB - EqBands.MIN_DB)
                Offset(i * stepX, h * (1f - norm))
            }

            val linePath = Path().apply {
                moveTo(points.first().x, points.first().y)
                for (i in 0 until points.lastIndex) {
                    val p0 = points[i]
                    val p1 = points[i + 1]
                    val cx = (p0.x + p1.x) / 2f
                    cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                }
            }

            val fillPath = Path().apply {
                addPath(linePath)
                lineTo(points.last().x, midY)
                lineTo(points.first().x, midY)
                close()
            }

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        activeAccent.copy(alpha = if (masterEnabled) 0.28f else 0.09f),
                        activeAccent.copy(alpha = 0.03f),
                        ViperCyan.copy(alpha = if (masterEnabled) 0.18f else 0.05f)
                    ),
                    startY = 0f,
                    endY = h
                )
            )

            drawPath(
                path = linePath,
                color = activeAccent.copy(alpha = if (masterEnabled) 0.28f else 0.08f),
                style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
            )

            drawPath(
                path = linePath,
                brush = Brush.horizontalGradient(
                    colors = if (masterEnabled) listOf(ViperAmber, ViperEmerald, ViperCyan) else listOf(ViperInkMuted, ViperInkMuted)
                ),
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
            )

            // Draw nodes (smaller when 20-31 bands so it stays clean)
            val nodeOuter = if (bandCount > 15) 3.5.dp.toPx() else 5.5.dp.toPx()
            val nodeCore = if (bandCount > 15) 1.6.dp.toPx() else 2.2.dp.toPx()
            points.forEachIndexed { idx, pt ->
                val gain = bandGains.getOrElse(idx) { 0f }
                val nodeColor = when {
                    !masterEnabled -> ViperInkMuted
                    gain > 0.25f -> ViperEmerald
                    gain < -0.25f -> ViperCyan
                    else -> ViperInkSecondary
                }
                drawCircle(color = nodeColor.copy(alpha = 0.24f), radius = nodeOuter, center = pt)
                drawCircle(color = nodeColor, radius = nodeCore, center = pt)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(start = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text("+12", style = MaterialTheme.typography.labelSmall, color = ViperInkMuted)
            Text("0dB", style = MaterialTheme.typography.labelSmall, color = ViperInkMuted)
            Text("-12", style = MaterialTheme.typography.labelSmall, color = ViperInkMuted)
        }

        Text(
            text = if (masterEnabled) "$modeLabel • DRAG CURVE" else "BYPASSED",
            style = MaterialTheme.typography.labelSmall,
            color = if (masterEnabled) ViperEmerald.copy(alpha = 0.82f) else ViperInkMuted,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 6.dp, end = 8.dp)
        )
    }
}

@Composable
fun PrecisionVerticalFader(
    bandIndex: Int,
    freqLabel: String,
    gainDb: Float,
    masterEnabled: Boolean,
    onGainChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedGain by animateFloatAsState(
        targetValue = gainDb,
        animationSpec = spring(stiffness = 700f, dampingRatio = 0.85f),
        label = "fader_$bandIndex"
    )
    var trackHeightPx by remember { mutableFloatStateOf(1f) }
    val latestOnGainChange by rememberUpdatedState(onGainChange)
    val padVPx = with(LocalDensity.current) { 12.dp.toPx() }

    val formattedDb = when {
        gainDb > 0.05f -> String.format(Locale.US, "+%.1f", gainDb)
        gainDb < -0.05f -> String.format(Locale.US, "%.1f", gainDb)
        else -> "0.0"
    }
    val readoutColor = when {
        !masterEnabled -> ViperInkMuted
        gainDb > 0.1f -> ViperEmerald
        gainDb < -0.1f -> ViperCyan
        else -> ViperInkSecondary
    }

    Column(
        modifier = modifier
            .width(46.dp)
            .testTag("eq_fader_$bandIndex"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = formattedDb,
            style = MaterialTheme.typography.labelSmall,
            color = readoutColor,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .width(46.dp)
                .height(166.dp)
                .onSizeChanged { trackHeightPx = it.height.toFloat().coerceAtLeast(1f) }
                .pointerInput(bandIndex, padVPx) {
                    detectTapGestures(
                        onDoubleTap = { latestOnGainChange(0f) },
                        onTap = { offset ->
                            val usableH = (trackHeightPx - padVPx * 2f).coerceAtLeast(1f)
                            val norm = 1f - ((offset.y - padVPx) / usableH).coerceIn(0f, 1f)
                            latestOnGainChange(EqBands.MIN_DB + norm * (EqBands.MAX_DB - EqBands.MIN_DB))
                        }
                    )
                }
                .pointerInput(bandIndex, padVPx) {
                    detectVerticalDragGestures { change, _ ->
                        change.consume()
                        val usableH = (trackHeightPx - padVPx * 2f).coerceAtLeast(1f)
                        val norm = 1f - ((change.position.y - padVPx) / usableH).coerceIn(0f, 1f)
                        latestOnGainChange(EqBands.MIN_DB + norm * (EqBands.MAX_DB - EqBands.MIN_DB))
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val centerX = size.width / 2f
                val padV = 12.dp.toPx()
                val usableH = (size.height - padV * 2f).coerceAtLeast(1f)
                val midY = padV + usableH / 2f
                val railW = 6.dp.toPx()

                for (step in 0..4) {
                    val ty = padV + usableH * (step / 4f)
                    val tickW = if (step == 2) 9.dp.toPx() else 4.dp.toPx()
                    val tickColor = if (step == 2) ViperInkMuted.copy(alpha = 0.7f) else ViperHairline
                    drawLine(tickColor, Offset(centerX - railW / 2f - 3.dp.toPx() - tickW, ty), Offset(centerX - railW / 2f - 3.dp.toPx(), ty), 1.2f)
                    drawLine(tickColor, Offset(centerX + railW / 2f + 3.dp.toPx(), ty), Offset(centerX + railW / 2f + 3.dp.toPx() + tickW, ty), 1.2f)
                }

                drawRoundRect(
                    color = ViperSlot,
                    topLeft = Offset(centerX - railW / 2f, padV),
                    size = Size(railW, usableH),
                    cornerRadius = CornerRadius(railW / 2f, railW / 2f)
                )

                val norm = ((animatedGain - EqBands.MIN_DB) / (EqBands.MAX_DB - EqBands.MIN_DB)).coerceIn(0f, 1f)
                val thumbY = padV + usableH * (1f - norm)
                val fillTop = minOf(midY, thumbY)
                val fillBottom = maxOf(midY, thumbY)
                val fillColor = when {
                    !masterEnabled -> ViperInkMuted.copy(alpha = 0.4f)
                    animatedGain >= 0f -> ViperEmerald
                    else -> ViperCyan
                }
                if (fillBottom - fillTop > 1f) {
                    drawRoundRect(
                        color = fillColor,
                        topLeft = Offset(centerX - railW / 2f, fillTop),
                        size = Size(railW, fillBottom - fillTop),
                        cornerRadius = CornerRadius(railW / 2f, railW / 2f)
                    )
                }

                val capW = 26.dp.toPx()
                val capH = 15.dp.toPx()
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(Color(0xFF333D4D), ViperPanelHigh, Color(0xFF161C24)),
                        startY = thumbY - capH / 2f,
                        endY = thumbY + capH / 2f
                    ),
                    topLeft = Offset(centerX - capW / 2f, thumbY - capH / 2f),
                    size = Size(capW, capH),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
                drawRoundRect(
                    color = ViperHairline,
                    topLeft = Offset(centerX - capW / 2f, thumbY - capH / 2f),
                    size = Size(capW, capH),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    style = Stroke(width = 1.dp.toPx())
                )
                drawLine(
                    color = if (masterEnabled) fillColor else ViperInkMuted,
                    start = Offset(centerX - capW * 0.28f, thumbY),
                    end = Offset(centerX + capW * 0.28f, thumbY),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = freqLabel,
            style = MaterialTheme.typography.labelMedium,
            color = ViperInkPrimary,
            maxLines = 1
        )
        Text(text = "Hz", style = MaterialTheme.typography.labelSmall, color = ViperInkMuted)
    }
}

@Composable
fun MiniEqSparkline(
    bandGains: List<Float>,
    isActive: Boolean,
    accentColor: Color = ViperEmerald,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(ViperSlot)
            .border(
                width = 1.dp,
                color = if (isActive) accentColor.copy(alpha = 0.55f) else ViperHairline,
                shape = RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 6.dp, vertical = 6.dp)
    ) {
        val w = size.width
        val h = size.height
        val midY = h / 2f
        val count = bandGains.size.coerceAtLeast(2)
        val stepX = w / (count - 1)

        drawLine(ViperHairline.copy(alpha = 0.6f), Offset(0f, midY), Offset(w, midY), 1f)

        val pts = List(count) { i ->
            val g = bandGains.getOrElse(i) { 0f }.coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)
            val norm = (g - EqBands.MIN_DB) / (EqBands.MAX_DB - EqBands.MIN_DB)
            Offset(i * stepX, h * (1f - norm))
        }

        val path = Path().apply {
            moveTo(pts.first().x, pts.first().y)
            for (i in 0 until pts.lastIndex) {
                val p0 = pts[i]
                val p1 = pts[i + 1]
                val cx = (p0.x + p1.x) / 2f
                cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
            }
        }
        val fill = Path().apply {
            addPath(path)
            lineTo(pts.last().x, midY)
            lineTo(pts.first().x, midY)
            close()
        }
        val strokeColor = if (isActive) accentColor else accentColor.copy(alpha = 0.72f)
        drawPath(fill, strokeColor.copy(alpha = if (isActive) 0.25f else 0.12f))
        drawPath(path, strokeColor, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
fun TelemetryPill(
    label: String,
    active: Boolean,
    accentColor: Color = ViperEmerald,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(if (active) accentColor.copy(alpha = 0.14f) else ViperSlot)
            .border(
                width = 1.dp,
                color = if (active) accentColor.copy(alpha = 0.45f) else ViperHairline,
                shape = RoundedCornerShape(50)
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .width(6.dp)
                .height(6.dp)
                .clip(RoundedCornerShape(50))
                .background(if (active) accentColor else ViperInkMuted)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) accentColor else ViperInkSecondary
        )
    }
}
