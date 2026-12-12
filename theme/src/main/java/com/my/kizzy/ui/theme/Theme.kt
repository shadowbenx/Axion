package com.my.kizzy.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.google.accompanist.systemuicontroller.rememberSystemUiController

private tailrec fun Context.findWindow(): Window? =
    when (this) {
        is Activity -> window
        is ContextWrapper -> baseContext.findWindow()
        else -> null
    }

private val AxionDarkColors = darkColorScheme(
    primary = Color(0xFFA78BFA),
    onPrimary = Color(0xFF24134A),
    primaryContainer = Color(0xFF38236B),
    onPrimaryContainer = Color(0xFFE9DDFF),
    secondary = Color(0xFFC4B5FD),
    onSecondary = Color(0xFF302052),
    secondaryContainer = Color(0xFF29213D),
    onSecondaryContainer = Color(0xFFE8DFFF),
    tertiary = Color(0xFF8B5CF6),
    tertiaryContainer = Color(0xFF2E1F57),
    onTertiaryContainer = Color(0xFFE9DDFF),
    surfaceContainer = Color(0xFF17132A),
    surfaceContainerHigh = Color(0xFF1E1833),
    surfaceContainerHighest = Color(0xFF261E3D),
    inverseSurface = Color(0xFFEDE7FF),
    inverseOnSurface = Color(0xFF15121F),
    background = Color(0xFF09090F),
    onBackground = Color(0xFFF4F0FF),
    surface = Color(0xFF15121F),
    onSurface = Color(0xFFF4F0FF),
    surfaceVariant = Color(0xFF211B30),
    onSurfaceVariant = Color(0xFFC5BBD8),
    outline = Color(0xFF514765)
)

private val AxionLightColors = lightColorScheme(
    primary = Color(0xFF6D28D9),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE9DDFF),
    onPrimaryContainer = Color(0xFF281052),
    secondary = Color(0xFF7C3AED),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF0E9FF),
    onSecondaryContainer = Color(0xFF302052),
    tertiary = Color(0xFF4F46A5),
    background = Color(0xFFFAF8FF),
    onBackground = Color(0xFF191322),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF191322),
    surfaceVariant = Color(0xFFF0ECF7),
    onSurfaceVariant = Color(0xFF625A70),
    outline = Color(0xFFB8AEC8)
)

@Composable
fun getColorScheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    isHighContrastModeEnabled: Boolean = false,
    isDynamicColorEnabled: Boolean = false
): ColorScheme {
    val scheme = if (darkTheme) AxionDarkColors else AxionLightColors
    return if (isHighContrastModeEnabled && darkTheme) {
        scheme.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceVariant = Color(0xFF17121F)
        )
    } else scheme
}

@Composable
fun KizzyTheme(
    @Suppress("UNUSED_PARAMETER")
    darkTheme: Boolean = isSystemInDarkTheme(),
    isHighContrastModeEnabled: Boolean = false,
    isDynamicColorEnabled: Boolean,
    content: @Composable () -> Unit
) {
    // AXION always uses its dark purple and black look.
    val colorScheme = getColorScheme(true, isHighContrastModeEnabled, false)
    val window = LocalView.current.context.findWindow()
    val view = LocalView.current

    window?.let {
        WindowCompat.getInsetsController(it, view).isAppearanceLightStatusBars = false
    }
    rememberSystemUiController(window).setSystemBarsColor(Color.Transparent, false)

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        content = content
    )
}
