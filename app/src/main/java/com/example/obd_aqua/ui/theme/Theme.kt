package com.example.obd_aqua.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Dark and high-contrast: the phone sits in a car mount and is read at a glance.
private val AquaDark = darkColorScheme(
    primary = Color(0xFF4FD8EB),
    onPrimary = Color(0xFF00363D),
    primaryContainer = Color(0xFF004F58),
    onPrimaryContainer = Color(0xFFA2EEFF),
    secondary = Color(0xFFB1CBD0),
    onSecondary = Color(0xFF1C3438),
    secondaryContainer = Color(0xFF1F4247),
    onSecondaryContainer = Color(0xFFCDE7EC),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF2F2F2),
    surface = Color(0xFF0B0F10),
    onSurface = Color(0xFFF2F2F2),
    surfaceVariant = Color(0xFF1A2224),
    onSurfaceVariant = Color(0xFFBFC8CA),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0B0F10),
    surfaceContainer = Color(0xFF111718),
    surfaceContainerHigh = Color(0xFF171E20),
    surfaceContainerHighest = Color(0xFF1D2628),
    error = Color(0xFFFF6B5E),
    onError = Color(0xFF410002),
)

/** Severity colours, used by alerts and the dashboard status strip. */
object AlertColors {
    val info = Color(0xFF8AB4F8)
    val watch = Color(0xFFFDD663)
    val warning = Color(0xFFFFA24D)
    val critical = Color(0xFFFF5A4E)
    val ok = Color(0xFF6DD58C)
}

@Composable
fun AquaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AquaDark, content = content)
}
