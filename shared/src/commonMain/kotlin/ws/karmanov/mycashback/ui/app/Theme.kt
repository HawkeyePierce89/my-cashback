package ws.karmanov.mycashback.ui.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF1B6B4A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFA6F2C8),
    onPrimaryContainer = Color(0xFF002113),
    secondary = Color(0xFF4E6356),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD0E8D7),
    onSecondaryContainer = Color(0xFF0B1F15),
    tertiary = Color(0xFF3C6472),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF6FBF5),
    onBackground = Color(0xFF181D19),
    surface = Color(0xFFF6FBF5),
    onSurface = Color(0xFF181D19),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8AD6AD),
    onPrimary = Color(0xFF003824),
    primaryContainer = Color(0xFF005236),
    onPrimaryContainer = Color(0xFFA6F2C8),
    secondary = Color(0xFFB4CCBB),
    onSecondary = Color(0xFF203529),
    secondaryContainer = Color(0xFF364B3F),
    onSecondaryContainer = Color(0xFFD0E8D7),
    tertiary = Color(0xFFA4CDDD),
    onTertiary = Color(0xFF053542),
    background = Color(0xFF101511),
    onBackground = Color(0xFFDFE4DE),
    surface = Color(0xFF101511),
    onSurface = Color(0xFFDFE4DE),
)

/** The app's Material 3 theme: light or dark, following the system setting. */
@Composable
fun AppTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
}
