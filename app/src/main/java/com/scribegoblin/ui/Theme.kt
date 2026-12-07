package com.scribegoblin.ui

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

// Branded fallbacks for API < 31 (no dynamic color): deep brick red + bronze, warm paper.
private val LightColors = lightColorScheme(
    primary = Color(0xFF8B3A2D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDAD4),
    onPrimaryContainer = Color(0xFF3B0903),
    secondary = Color(0xFF775A31),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFFFF8F6),
    surface = Color(0xFFFFF8F6),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFB4A9),
    onPrimary = Color(0xFF690100),
    primaryContainer = Color(0xFF8B1A0C),
    onPrimaryContainer = Color(0xFFFFDAD4),
    secondary = Color(0xFFE6C091),
    onSecondary = Color(0xFF432C0A),
    background = Color(0xFF201A19),
    surface = Color(0xFF201A19),
)

/** Material You on API 31+, branded light/dark fallbacks below; follows the system dark setting. */
@Composable
fun ScribeGoblinTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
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
    MaterialTheme(colorScheme = colorScheme, content = content)
}