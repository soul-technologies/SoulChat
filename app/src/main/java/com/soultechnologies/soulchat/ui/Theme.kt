package com.soultechnologies.soulchat.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// One accent, a deep base, and a lot of air.
private val Mint = Color(0xFF2EE6A8)
private val Void = Color(0xFF060A0C)
private val Panel = Color(0xFF0E161A)
private val PanelHigh = Color(0xFF16232A)
private val Mist = Color(0xFFE6F3EF)
private val Dim = Color(0xFF8FA7A1)

private val Dark = darkColorScheme(
    primary = Mint,
    onPrimary = Void,
    primaryContainer = Color(0xFF10352B),
    onPrimaryContainer = Mint,
    secondary = Color(0xFF7FE7C6),
    onSecondary = Void,
    tertiary = Color(0xFF9BB7FF),
    background = Void,
    onBackground = Mist,
    surface = Panel,
    onSurface = Mist,
    surfaceVariant = PanelHigh,
    onSurfaceVariant = Dim,
    outline = Color(0xFF26403A),
    error = Color(0xFFFF6B6B),
    errorContainer = Color(0xFF3A1414),
    onErrorContainer = Color(0xFFFFD9D9)
)

private val SoulShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun SoulChatTheme(content: @Composable () -> Unit) {
    // dark-first: the same palette in light and dark keeps the identity the same everywhere
    MaterialTheme(colorScheme = Dark, shapes = SoulShapes, content = content)
}
