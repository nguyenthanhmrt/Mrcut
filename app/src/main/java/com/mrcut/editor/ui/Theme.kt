package com.mrcut.editor.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object MrcutColors {
    val Background = Color(0xFF0A0A0D)
    val Surface = Color(0xFF14141A)
    val SurfaceElevated = Color(0xFF1C1C24)
    val SurfaceCard = Color(0xFF24242F)
    val Primary = Color(0xFF00E5FF)
    val OnPrimary = Color(0xFF041318)
    val PrimaryDim = Color(0xFF003B46)
    val Secondary = Color(0xFFFF2E63)
    val OnSecondary = Color(0xFFFFFFFF)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)
    val Border = Color(0xFF2A2A36)
    val BorderLight = Color(0xFF3A3A4A)
    val Success = Color(0xFF10B981)
    val Warning = Color(0xFFF59E0B)
    val Error = Color(0xFFFF4D6D)

    // Timeline track colors
    val TrackVideo = Color(0xFF1D2939)
    val TrackVideoSelected = Color(0xFF00E5FF)
    val TrackText = Color(0xFF7C3AED)
    val TrackSticker = Color(0xFFD97706)
    val TrackAudio = Color(0xFF059669)
    val Playhead = Color(0xFFFFFFFF)
}

internal val MrcutDarkColorScheme = darkColorScheme(
    primary = MrcutColors.Primary,
    onPrimary = MrcutColors.OnPrimary,
    primaryContainer = MrcutColors.PrimaryDim,
    onPrimaryContainer = MrcutColors.Primary,
    secondary = MrcutColors.Secondary,
    onSecondary = MrcutColors.OnSecondary,
    background = MrcutColors.Background,
    onBackground = MrcutColors.TextPrimary,
    surface = MrcutColors.Surface,
    onSurface = MrcutColors.TextPrimary,
    surfaceVariant = MrcutColors.SurfaceElevated,
    onSurfaceVariant = MrcutColors.TextSecondary,
    outline = MrcutColors.Border,
    error = MrcutColors.Error,
    onError = Color.White,
)

internal val MrcutShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun AppTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = MrcutDarkColorScheme,
        typography = AppTypography,
        shapes = MrcutShapes,
        content = content,
    )
}
