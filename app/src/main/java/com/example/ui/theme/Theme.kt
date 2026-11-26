package com.example.ui.theme

import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme = darkColorScheme(
    primary = ElectricSky,
    secondary = IndigoLaser,
    tertiary = EmeraldBeam,
    background = SpaceSlateDark,
    surface = CardSlate,
    onPrimary = SpaceSlateDark,
    onSecondary = TechWhite,
    onTertiary = SpaceSlateDark,
    onBackground = TechWhite,
    onSurface = TechWhite,
    outline = BorderSlate
)

private val LightColorScheme = lightColorScheme(
    primary = ElectricSky,
    secondary = IndigoLaser,
    tertiary = EmeraldBeam,
    background = Color(0xFFF1F5F9),
    surface = Color.White,
    onPrimary = Color.White,
    onSecondary = SpaceSlateDark,
    onBackground = SpaceSlateDark,
    onSurface = SpaceSlateDark,
    outline = Color(0xFFCBD5E1)
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = true, // Direct dark-mode first focus
    dynamicColor: Boolean = false, // Enforce unified brand colors
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
