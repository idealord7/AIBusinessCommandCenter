package com.royenterprise.aibusiness.ui.theme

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

private val DarkColors = darkColorScheme(
    primary = PrimaryBlue,
    secondary = SecondaryTeal,
    tertiary = TertiaryAmber,
    background = DarkBackground,
    surface = DarkSurface,
    surfaceVariant = DarkSurfaceVariant,
    onPrimary = Color.White,
    onSecondary = Color(0xFF00201C),
    onBackground = Color(0xFFE5EDF8),
    onSurface = Color(0xFFE5EDF8),
    onSurfaceVariant = Color(0xFFB8C7DD),
    error = DangerRed
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1F6AE1),
    secondary = Color(0xFF0F766E),
    tertiary = Color(0xFFB45309),
    background = LightBackground,
    surface = LightSurface,
    surfaceVariant = Color(0xFFEAF0F8),
    onPrimary = Color.White,
    onSecondary = Color.White,
    onBackground = Color(0xFF102033),
    onSurface = Color(0xFF102033),
    onSurfaceVariant = Color(0xFF475569)
)

@Composable
fun AIBusinessTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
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
        typography = AppTypography,
        content = content
    )
}
