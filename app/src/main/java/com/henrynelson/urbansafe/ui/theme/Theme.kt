package com.henrynelson.urbansafe.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Navy = Color(0xFF0F2A3D)
val Teal = Color(0xFF2EC4B6)
val EmergencyRed = Color(0xFFC62828)
val EmergencyRedDark = Color(0xFFFF6B6B)

private val LightColors = lightColorScheme(
    primary = Color(0xFF00696F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB6F0EA),
    onPrimaryContainer = Color(0xFF00201F),
    secondary = Navy,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD3E4F2),
    onSecondaryContainer = Navy,
    error = EmergencyRed,
    background = Color(0xFFF7FAFA),
    surface = Color(0xFFF7FAFA),
)

private val DarkColors = darkColorScheme(
    primary = Teal,
    onPrimary = Color(0xFF003735),
    primaryContainer = Color(0xFF00504F),
    onPrimaryContainer = Color(0xFFB6F0EA),
    secondary = Color(0xFFB7C9D9),
    onSecondary = Navy,
    secondaryContainer = Color(0xFF1E3A4F),
    onSecondaryContainer = Color(0xFFD3E4F2),
    error = EmergencyRedDark,
    background = Color(0xFF0B1A25),
    surface = Color(0xFF0B1A25),
)

/** S-07: follows the system dark theme. */
@Composable
fun UrbanSafeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
