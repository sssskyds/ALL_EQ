package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.model.HaloPatternMode
import com.example.model.HaloRgbConfig
import com.example.model.HaloRgbTelemetry
import com.example.ui.theme.ViperHairline
import com.example.ui.theme.ViperInkMuted
import com.example.ui.theme.ViperInkPrimary
import com.example.ui.theme.ViperObsidian
import com.example.ui.theme.ViperSlot
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Interactive iQOO 13 Monster Halo Squircle RGB + Radial 32-Band FFT Spectrum + Screen Edge Glow Canvas.
 * Mirrors the signature rounded-square camera halo LED strip of the iQOO 13 in real time.
 */
@Composable
fun MonsterHaloVisualizerCanvas(
    config: HaloRgbConfig,
    telemetry: HaloRgbTelemetry,
    spectrum32: List<Float>,
    isAudioPlaying: Boolean,
    height: Dp = 270.dp,
    fullBleed: Boolean = false,
    modifier: Modifier = Modifier
) {
    val orbitAngle: Float
    val idleBreath: Float
    if (config.enabled) {
        val infiniteTransition = rememberInfiniteTransition(label = "halo_orbit")
        val animatedOrbit by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "orbit_angle"
        )
        val animatedBreath by infiniteTransition.animateFloat(
            initialValue = 0.25f,
            targetValue = 0.65f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "idle_breath"
        )
        orbitAngle = animatedOrbit
        idleBreath = animatedBreath
    } else {
        orbitAngle = 0f
        idleBreath = 0f
    }

    val paletteColors = config.palette.colorsArgb.map { Color(it) }
    val primaryColor = Color(telemetry.activeRgbHex)
    val secondaryColor = paletteColors.getOrElse(1) { primaryColor }
    val tertiaryColor = paletteColors.getOrElse(2) { primaryColor }
    val brightness = (config.brightness / 100f).coerceIn(0.15f, 1f)
    val energyPulse = if (config.enabled) {
        if (isAudioPlaying || telemetry.systemVisualizerAttached) {
            (telemetry.beatIntensity * 0.85f + telemetry.bassEnergy * 0.35f).coerceIn(0.15f, 1f)
        } else {
            idleBreath * 0.45f
        }
    } else 0f

    val shape = if (fullBleed) RoundedCornerShape(0.dp) else RoundedCornerShape(22.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .let { if (fullBleed) it.fillMaxSize() else it.height(height) }
            .clip(shape)
            .background(ViperObsidian)
            .let { if (!fullBleed) it.border(1.dp, ViperHairline, shape) else it }
            .testTag("iqoo_halo_visualizer_canvas"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h / 2f
            val minDim = minOf(w, h)

            // 1. Ambient Edge Light Glow (iQOO Dynamic Light screen-edge illumination)
            if (config.enabled && energyPulse > 0.02f) {
                val edgeAlpha = (0.14f + energyPulse * 0.48f) * brightness
                val edgeStroke = (6.dp.toPx() + energyPulse * 14.dp.toPx())
                drawRoundRect(
                    brush = Brush.sweepGradient(
                        colors = paletteColors + paletteColors.first(),
                        center = Offset(cx, cy)
                    ),
                    topLeft = Offset(edgeStroke * 0.5f, edgeStroke * 0.5f),
                    size = Size(w - edgeStroke, h - edgeStroke),
                    cornerRadius = CornerRadius(if (fullBleed) 40f else 56f),
                    alpha = edgeAlpha,
                    style = Stroke(width = edgeStroke)
                )
            }

            // 2. Ambient radial glow bloom behind the Monster Halo camera island
            if (config.enabled) {
                val glowRadius = minDim * (0.36f + energyPulse * 0.16f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            primaryColor.copy(alpha = 0.32f * brightness * energyPulse),
                            secondaryColor.copy(alpha = 0.14f * brightness * energyPulse),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = glowRadius
                    ),
                    radius = glowRadius,
                    center = Offset(cx, cy)
                )
            }

            // 3. Radial 32-band FFT Spectrum Ring surrounding the Monster Halo
            val ringBaseRadius = minDim * 0.30f
            val maxBarLen = minDim * 0.15f
            val barCount = 32
            for (i in 0 until barCount) {
                val angleDeg = (i * (360f / barCount)) + if (config.patternMode == HaloPatternMode.SPECTRUM_COMET) orbitAngle * 0.4f else 0f
                val rad = angleDeg * (PI / 180.0)
                val rawMag = if (config.enabled) {
                    val v = spectrum32.getOrElse(i) { 0f }
                    if (isAudioPlaying || telemetry.systemVisualizerAttached) v else (0.08f + 0.06f * sin(rad * 3 + orbitAngle * 0.04).toFloat().coerceAtLeast(0f))
                } else 0.02f

                val barLen = (4.dp.toPx() + rawMag * maxBarLen * (config.sensitivity / 65f)).coerceIn(3f, maxBarLen * 1.25f)
                val startX = cx + cos(rad).toFloat() * ringBaseRadius
                val startY = cy + sin(rad).toFloat() * ringBaseRadius
                val endX = cx + cos(rad).toFloat() * (ringBaseRadius + barLen)
                val endY = cy + sin(rad).toFloat() * (ringBaseRadius + barLen)

                val barColor = when (config.patternMode) {
                    HaloPatternMode.DUAL_SPLIT -> if (i < 16) Color(0xFFFF6D00) else Color(0xFF00E5FF)
                    else -> paletteColors[i % paletteColors.size]
                }

                drawLine(
                    color = if (config.enabled) barColor.copy(alpha = (0.35f + rawMag * 0.65f) * brightness) else ViperHairline,
                    start = Offset(startX, startY),
                    end = Offset(endX, endY),
                    strokeWidth = 3.2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            // 4. Iconic iQOO 13 Rounded-Square (Squircle) Monster Halo Camera Island & LED Strip
            val haloSize = minDim * (0.42f + energyPulse * 0.03f)
            val haloLeft = cx - haloSize / 2f
            val haloTop = cy - haloSize / 2f
            val haloRadius = haloSize * 0.27f

            // Inner dark titanium camera module island
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFF191F28), ViperSlot, Color(0xFF0E1218)),
                    start = Offset(haloLeft, haloTop),
                    end = Offset(haloLeft + haloSize, haloTop + haloSize)
                ),
                topLeft = Offset(haloLeft, haloTop),
                size = Size(haloSize, haloSize),
                cornerRadius = CornerRadius(haloRadius, haloRadius)
            )

            // Outer glowing diffused LED halo bloom
            if (config.enabled) {
                val rotationDegrees = when (config.patternMode) {
                    HaloPatternMode.SPECTRUM_COMET, HaloPatternMode.FLUID_RAINBOW, HaloPatternMode.CYBER_WAVE -> orbitAngle
                    else -> orbitAngle * 0.2f
                }
                rotate(degrees = rotationDegrees, pivot = Offset(cx, cy)) {
                    val haloBrush = Brush.sweepGradient(
                        colors = listOf(primaryColor, secondaryColor, tertiaryColor, primaryColor),
                        center = Offset(cx, cy)
                    )
                    // Soft wide halo aura
                    drawRoundRect(
                        brush = haloBrush,
                        topLeft = Offset(haloLeft, haloTop),
                        size = Size(haloSize, haloSize),
                        cornerRadius = CornerRadius(haloRadius, haloRadius),
                        alpha = (0.32f + energyPulse * 0.45f) * brightness,
                        style = Stroke(width = (10.dp.toPx() + energyPulse * 6.dp.toPx()))
                    )
                    // Crisp neon Monster Halo LED tube
                    drawRoundRect(
                        brush = haloBrush,
                        topLeft = Offset(haloLeft, haloTop),
                        size = Size(haloSize, haloSize),
                        cornerRadius = CornerRadius(haloRadius, haloRadius),
                        alpha = (0.72f + energyPulse * 0.28f) * brightness,
                        style = Stroke(width = 4.dp.toPx())
                    )
                }
            } else {
                drawRoundRect(
                    color = ViperHairline,
                    topLeft = Offset(haloLeft, haloTop),
                    size = Size(haloSize, haloSize),
                    cornerRadius = CornerRadius(haloRadius, haloRadius),
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            // Subtle triple-lens geometric detail inside the iQOO 13 island
            val lensR = haloSize * 0.135f
            val offset = haloSize * 0.21f
            listOf(
                Offset(cx - offset, cy - offset),
                Offset(cx + offset, cy - offset),
                Offset(cx - offset, cy + offset)
            ).forEach { center ->
                drawCircle(color = Color(0xFF07090C), radius = lensR, center = center)
                drawCircle(
                    color = if (config.enabled) primaryColor.copy(alpha = 0.25f) else ViperHairline,
                    radius = lensR,
                    center = center,
                    style = Stroke(width = 1.2.dp.toPx())
                )
                drawCircle(color = Color(0xFF1A2433), radius = lensR * 0.45f, center = center)
            }
            // Flash / RGB accent dot in 4th corner
            drawCircle(
                color = if (config.enabled) primaryColor.copy(alpha = 0.85f * brightness) else ViperInkMuted,
                radius = lensR * 0.42f,
                center = Offset(cx + offset, cy + offset)
            )
        }

        // Top-left live tag
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(14.dp)
        ) {
            Text(
                text = "iQOO 13 MONSTER HALO",
                style = MaterialTheme.typography.labelSmall,
                color = if (config.enabled) primaryColor else ViperInkMuted
            )
            Text(
                text = config.patternMode.label,
                style = MaterialTheme.typography.titleSmall,
                color = ViperInkPrimary
            )
        }
    }
}
