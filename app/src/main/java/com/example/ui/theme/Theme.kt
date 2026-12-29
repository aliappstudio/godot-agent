package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val GodotAiDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = DeepNavy,
    primaryContainer = CyanContainer,
    onPrimaryContainer = CyanSoft,
    secondary = NeonViolet,
    onSecondary = TextPrimary,
    secondaryContainer = VioletContainer,
    onSecondaryContainer = VioletBright,
    tertiary = EmeraldSuccess,
    onTertiary = DeepNavy,
    background = DeepNavy,
    onBackground = TextPrimary,
    surface = MidnightSurface,
    onSurface = TextPrimary,
    surfaceVariant = SlateCard,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLow = MidnightSurface,
    surfaceContainer = SlateCard,
    surfaceContainerHigh = SlateElevated,
    outline = SubtleBorder,
    outlineVariant = ColorTokens.SubtleDivider,
    error = CrimsonError,
    onError = TextPrimary
)

object ColorTokens {
    val SubtleDivider = SubtleBorder.copy(alpha = 0.6f)
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun GodotAiAgentTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = GodotAiDarkColorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
