package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val DragoDarkColorScheme = darkColorScheme(
    primary = EmeraldPrimary,
    onPrimary = EmeraldOnPrimary,
    primaryContainer = EmeraldContainer,
    onPrimaryContainer = EmeraldOnContainer,
    secondary = CyanInfo,
    onSecondary = CyanOnInfo,
    secondaryContainer = CyanContainer,
    onSecondaryContainer = CyanOnContainer,
    tertiary = AmberWarning,
    onTertiary = LabVoid,
    tertiaryContainer = AmberContainer,
    onTertiaryContainer = AmberOnContainer,
    error = CrimsonError,
    onError = CrimsonOnError,
    errorContainer = CrimsonContainer,
    onErrorContainer = CrimsonOnContainer,
    background = LabVoid,
    onBackground = TextPrimary,
    surface = LabSurfaceLow,
    onSurface = TextPrimary,
    surfaceVariant = LabSurfaceHigh,
    onSurfaceVariant = TextSecondary,
    outline = LabOutline,
    outlineVariant = LabOutlineSubtle,
    surfaceContainerLowest = LabSurfaceLowest,
    surfaceContainerLow = LabSurfaceLow,
    surfaceContainer = LabSurface,
    surfaceContainerHigh = LabSurfaceHigh,
    surfaceContainerHighest = LabSurfaceHighest,
)

private val DragoLightColorScheme = lightColorScheme(
    primary = LightEmeraldPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6F5E1),
    onPrimaryContainer = Color(0xFF063A1A),
    secondary = LightCyanSecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCFF3FA),
    onSecondaryContainer = Color(0xFF05333E),
    tertiary = Color(0xFFB45309),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFEF3C7),
    onTertiaryContainer = Color(0xFF451A03),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF450A0A),
    background = LightLabBackground,
    onBackground = LightTextPrimary,
    surface = LightLabSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightLabSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    outline = LightLabOutline,
    outlineVariant = Color(0xFFD7E2DC),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FAF9),
    surfaceContainer = LightLabSurface,
    surfaceContainerHigh = Color(0xFFEEF3F0),
    surfaceContainerHighest = LightLabSurfaceVariant,
)

val DragoShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Immutable
data class DragoSpacing(
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
)

@Immutable
data class DragoSemanticColors(
    val ready: Color,
    val readyContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val danger: Color,
    val dangerContainer: Color,
    val neutral: Color,
    val neutralContainer: Color,
    val info: Color,
    val infoContainer: Color,
)

val LocalDragoSpacing = staticCompositionLocalOf { DragoSpacing() }
val LocalDragoSemanticColors = staticCompositionLocalOf {
    DragoSemanticColors(
        ready = EmeraldPrimary,
        readyContainer = EmeraldContainer,
        warning = AmberWarning,
        warningContainer = AmberContainer,
        danger = CrimsonError,
        dangerContainer = CrimsonContainer,
        neutral = TextMuted,
        neutralContainer = LabSurfaceHigh,
        info = CyanInfo,
        infoContainer = CyanContainer,
    )
}

@Composable
fun DragoDinoTheme(
    // Clean hacker-lab dark theme is the primary aesthetic per specification.
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DragoDarkColorScheme else DragoLightColorScheme
    val semanticColors = if (darkTheme) {
        DragoSemanticColors(
            ready = EmeraldPrimary,
            readyContainer = EmeraldContainer,
            warning = AmberWarning,
            warningContainer = AmberContainer,
            danger = CrimsonError,
            dangerContainer = CrimsonContainer,
            neutral = TextMuted,
            neutralContainer = LabSurfaceHigh,
            info = CyanInfo,
            infoContainer = CyanContainer,
        )
    } else {
        DragoSemanticColors(
            ready = LightEmeraldPrimary,
            readyContainer = Color(0xFFD6F5E1),
            warning = Color(0xFFB45309),
            warningContainer = Color(0xFFFEF3C7),
            danger = Color(0xFFDC2626),
            dangerContainer = Color(0xFFFEE2E2),
            neutral = Color(0xFF64748B),
            neutralContainer = Color(0xFFE2E8F0),
            info = LightCyanSecondary,
            infoContainer = Color(0xFFCFF3FA),
        )
    }

    CompositionLocalProvider(
        LocalDragoSpacing provides DragoSpacing(),
        LocalDragoSemanticColors provides semanticColors,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = DragoTypography,
            shapes = DragoShapes,
            content = content,
        )
    }
}
