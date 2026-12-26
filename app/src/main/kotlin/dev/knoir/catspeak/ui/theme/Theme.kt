package dev.knoir.catspeak.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = GingerPrimary,
    onPrimary = GingerOnPrimary,
    primaryContainer = GingerContainer,
    onPrimaryContainer = GingerOnContainer,
    secondary = SageSecondary,
    onSecondary = SageOnSecondary,
    secondaryContainer = SageContainer,
    onSecondaryContainer = SageOnContainer,
    background = WarmCream,
    onBackground = WarmInk,
    surface = WarmCream,
    onSurface = WarmInk,
    surfaceVariant = WarmSurfaceVariant,
    onSurfaceVariant = WarmMuted,
)

private val DarkColors = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkContainer,
    onPrimaryContainer = GingerContainer,
    secondary = DarkSecondary,
    onSecondary = Color(0xFF003730),
    secondaryContainer = Color(0xFF154E45),
    onSecondaryContainer = SageContainer,
    background = DarkBg,
    onBackground = Color(0xFFF5EAE2),
    surface = DarkSurface,
    onSurface = Color(0xFFF5EAE2),
    surfaceVariant = Color(0xFF352A22),
    onSurfaceVariant = Color(0xFFD5C3B6),
)

@Composable
fun CatSpeakTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = Typography,
        content = content,
    )
}
