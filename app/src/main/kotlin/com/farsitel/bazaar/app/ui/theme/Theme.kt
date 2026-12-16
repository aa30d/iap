package com.farsitel.bazaar.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

// Bazaar green brand palette.
private val BazaarGreen = Color(0xFF0F5132)
private val BazaarGreenLight = Color(0xFF2E7D5B)
private val BazaarMint = Color(0xFF8FD9B6)
private val BazaarAmber = Color(0xFFB4690E)
private val SurfaceLight = Color(0xFFF6F8F6)
private val SurfaceDark = Color(0xFF101412)

private val LightColors = lightColorScheme(
    primary = BazaarGreen,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC9EEDB),
    onPrimaryContainer = Color(0xFF00210F),
    secondary = BazaarGreenLight,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6F2E3),
    onSecondaryContainer = Color(0xFF08251A),
    tertiary = BazaarAmber,
    onTertiary = Color.White,
    background = SurfaceLight,
    onBackground = Color(0xFF141A17),
    surface = Color.White,
    onSurface = Color(0xFF141A17),
    surfaceVariant = Color(0xFFE4EAE6),
    onSurfaceVariant = Color(0xFF3F4A44),
    error = Color(0xFFB3261E),
    onError = Color.White,
    outline = Color(0xFF7A8A81),
)

private val DarkColors = darkColorScheme(
    primary = BazaarMint,
    onPrimary = Color(0xFF00391F),
    primaryContainer = Color(0xFF0F5132),
    onPrimaryContainer = Color(0xFFC9EEDB),
    secondary = Color(0xFF9BD5B8),
    onSecondary = Color(0xFF0A3423),
    secondaryContainer = Color(0xFF1E4F3B),
    onSecondaryContainer = Color(0xFFD6F2E3),
    tertiary = Color(0xFFE9B979),
    onTertiary = Color(0xFF4A2A00),
    background = SurfaceDark,
    onBackground = Color(0xFFE1E6E2),
    surface = Color(0xFF181D1A),
    onSurface = Color(0xFFE1E6E2),
    surfaceVariant = Color(0xFF2A322E),
    onSurfaceVariant = Color(0xFFBFCBC4),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    outline = Color(0xFF88968E),
)

@Composable
fun LocalIapTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Dynamic color is intentionally OFF by default: brand colors make the billing states
    // (owned / consumed / refunded / invalid) instantly recognizable.
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
