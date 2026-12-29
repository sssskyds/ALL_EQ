package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val ViperDarkColorScheme = darkColorScheme(
    primary = ViperEmerald,
    onPrimary = ViperOnEmerald,
    primaryContainer = ViperEmeraldContainer,
    onPrimaryContainer = ViperEmeraldGlow,
    secondary = ViperAmber,
    onSecondary = ViperOnAmber,
    secondaryContainer = ViperAmberContainer,
    onSecondaryContainer = ViperAmber,
    tertiary = ViperCyan,
    onTertiary = ViperObsidian,
    tertiaryContainer = ViperCyanContainer,
    onTertiaryContainer = ViperCyan,
    background = ViperObsidian,
    onBackground = ViperInkPrimary,
    surface = ViperRack,
    onSurface = ViperInkPrimary,
    surfaceVariant = ViperPanel,
    onSurfaceVariant = ViperInkSecondary,
    surfaceContainerLowest = ViperSlot,
    surfaceContainerLow = ViperRack,
    surfaceContainer = ViperPanel,
    surfaceContainerHigh = ViperPanelHigh,
    // Messages at the bottom of the screen.
    inverseSurface = ViperPanelHigh,
    inverseOnSurface = ViperInkPrimary,
    inversePrimary = ViperEmerald,
    outline = ViperHairline,
    outlineVariant = ViperHairline,
    error = ViperCoral,
    onError = ViperObsidian,
    errorContainer = ViperCoralContainer,
    onErrorContainer = ViperCoral
)

private val ViperShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun ViperFxTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = ViperDarkColorScheme,
        typography = Typography,
        shapes = ViperShapes,
        content = content
    )
}
