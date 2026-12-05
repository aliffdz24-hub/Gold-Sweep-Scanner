package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

private val GoldDarkColorScheme = darkColorScheme(
    primary = GoldPrimary,
    onPrimary = OnGoldDark,
    primaryContainer = GoldDeep,
    onPrimaryContainer = TextPrimary,
    secondary = DawnBlue,
    onSecondary = ObsidianBg,
    secondaryContainer = NavySurfaceElevated,
    onSecondaryContainer = TextPrimary,
    tertiary = BullGreen,
    onTertiary = ObsidianBg,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = NavySurface,
    onSurface = TextPrimary,
    surfaceVariant = NavySurfaceElevated,
    onSurfaceVariant = TextSecondary,
    outline = NavyBorder,
    outlineVariant = NavyBorderGold,
    error = BearCoral,
    onError = TextPrimary
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun GoldSweepTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = GoldDarkColorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
