package com.soultechnologies.soulchat.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Green = Color(0xFF1FBF8F)
private val GreenDark = Color(0xFF0E8F6A)
private val Ink = Color(0xFF0B1418)
private val InkSoft = Color(0xFF14222A)

private val Dark = darkColorScheme(
    primary = Green,
    onPrimary = Ink,
    primaryContainer = GreenDark,
    onPrimaryContainer = Color.White,
    secondary = Color(0xFF6ED3B4),
    background = Ink,
    onBackground = Color(0xFFE8F1EE),
    surface = InkSoft,
    onSurface = Color(0xFFE8F1EE),
    surfaceVariant = Color(0xFF1C2C34),
    onSurfaceVariant = Color(0xFFB9C9C4)
)

private val Light = lightColorScheme(
    primary = GreenDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB9F0DF),
    onPrimaryContainer = Ink,
    secondary = Color(0xFF1F8F70),
    background = Color(0xFFF6FBF9),
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFE4EFEB),
    onSurfaceVariant = Color(0xFF3C4B47)
)

@Composable
fun SoulChatTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
