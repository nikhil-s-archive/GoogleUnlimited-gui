package com.googleunlimited.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Solid Google Photos Dark Mode palette — matches desktop Rust GUI 1:1
val BgChrome = Color(0xFF131314)
val BgSurface = Color(0xFF1B1C1D)
val BgSearch = Color(0xFF282A2C)
val BgCard = Color(0xFF242628)
val BgControl = Color(0xFF303236)
val BgControlHover = Color(0xFF40444A)
val BgNavActive = Color(0xFF004A77)
val BgBadge = Color(0xFF141518)
val BorderSubtle = Color(0xFF383A3E)
val BorderOutline = Color(0xFF70757A)

val TextPrimary = Color(0xFFE8EAED)
val TextSecondary = Color(0xFFC4C7C5)
val TextMuted = Color(0xFF9AA0A6)
val TextNavActive = Color(0xFFC2E7FF)

val AccentBlue = Color(0xFFA8C7FA)
val AccentBlueSolid = Color(0xFF0B57D0)
val AccentGreenBg = Color(0xFF163A24)
val AccentGreen = Color(0xFF81C995)
val AccentAmberBg = Color(0xFF403010)
val AccentAmber = Color(0xFFFDD663)
val AccentRedBg = Color(0xFF481C1C)
val AccentRed = Color(0xFFF28B82)

private val GooglePhotosColorScheme = darkColorScheme(
    primary = AccentBlue,
    onPrimary = Color(0xFF062E6F),
    primaryContainer = BgNavActive,
    onPrimaryContainer = TextNavActive,
    secondary = TextSecondary,
    onSecondary = BgChrome,
    secondaryContainer = BgCard,
    onSecondaryContainer = TextPrimary,
    background = BgChrome,
    onBackground = TextPrimary,
    surface = BgSurface,
    onSurface = TextPrimary,
    surfaceVariant = BgCard,
    onSurfaceVariant = TextSecondary,
    outline = BorderOutline,
    outlineVariant = BorderSubtle,
    error = AccentRed,
    errorContainer = AccentRedBg,
    onErrorContainer = AccentRed
)

@Composable
fun GooglePhotosDarkTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = GooglePhotosColorScheme,
        content = content
    )
}
