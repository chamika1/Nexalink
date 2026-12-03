package com.nexalink.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val palette = darkColorScheme(
    primary = Color(0xFFD8C9FF),
    onPrimary = Color(0xFF291754),
    primaryContainer = Color(0xFF403062),
    onPrimaryContainer = Color(0xFFEEE5FF),
    secondary = Color(0xFFCEF49F),
    onSecondary = Color(0xFF1B3206),
    background = Color(0xFF100E17),
    onBackground = Color(0xFFF5F0FC),
    surface = Color(0xFF191622),
    onSurface = Color(0xFFF5F0FC),
    surfaceVariant = Color(0xFF2B2537),
    onSurfaceVariant = Color(0xFFC8BED6),
    outline = Color(0xFF847995),
    outlineVariant = Color(0xFF3D344D)
)

private val base = Typography()

@Composable
internal fun NexaLinkTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = palette,
        typography = base.copy(
            headlineLarge = base.headlineLarge.copy(
                fontWeight = FontWeight.SemiBold, letterSpacing = (-1.2).sp
            ),
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold)
        ),
        shapes = Shapes(
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(18.dp),
            large = RoundedCornerShape(24.dp),
            extraLarge = RoundedCornerShape(30.dp)
        ),
        content = content
    )
}
