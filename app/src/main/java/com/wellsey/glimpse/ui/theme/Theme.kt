package com.wellsey.glimpse.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private val LightColors = lightColorScheme(
    primary = Color(0xFF2F5DA8),
    secondary = Color(0xFF5B6478),
    tertiary = Color(0xFFB0672A),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFAAC7FF),
    secondary = Color(0xFFC0C6DC),
    tertiary = Color(0xFFFFB77C),
    background = Color(0xFF111318),
    surface = Color(0xFF111318),
)

/** A full colour scheme built around one accent colour. */
private fun fromAccent(argb: Int, dark: Boolean): ColorScheme {
    val c = Color(com.wellsey.glimpse.Suite.tuned(argb, dark))
    val base = if (dark) DarkColors else LightColors
    val soft = lerp(c, base.surface, if (dark) 0.7f else 0.82f)
    fun tint(amount: Float) = lerp(base.surface, c, amount)
    return base.copy(
        primary = c,
        onPrimary = if (dark) Color(0xFF14161A) else Color.White,
        primaryContainer = soft,
        onPrimaryContainer = base.onSurface,
        secondary = lerp(c, if (dark) Color.White else Color.Black, 0.25f),
        secondaryContainer = soft,
        onSecondaryContainer = base.onSurface,
        tertiaryContainer = lerp(base.tertiary, base.surface, if (dark) 0.7f else 0.82f),
        surfaceTint = c,
        surfaceContainerLowest = tint(if (dark) 0.02f else 0.0f),
        surfaceContainerLow = tint(0.04f),
        surfaceContainer = tint(0.07f),
        surfaceContainerHigh = tint(0.10f),
        surfaceContainerHighest = tint(0.14f),
        surfaceVariant = tint(0.12f),
    )
}

/** Dark scheme with true-black backgrounds. */
private fun ColorScheme.blacked(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0A0A0C),
    surfaceContainer = Color(0xFF111114),
    surfaceContainerHigh = Color(0xFF18181C),
    surfaceContainerHighest = Color(0xFF202025),
)

@Composable
fun GlimpseTheme(content: @Composable () -> Unit) {
    val mode by Look.mode.collectAsStateWithLifecycle()
    val palette by Look.palette.collectAsStateWithLifecycle()
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark, ThemeMode.Black -> true
    }
    val context = LocalContext.current
    val dynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val suiteAccent = com.wellsey.glimpse.Suite.accent(context)

    var colors = when {
        palette.argb != null -> fromAccent(palette.argb!!.toInt(), dark)
        // Auto: the accent picked for every app in Knock-Off wins over the wallpaper
        palette == Palette.Auto && suiteAccent != 0 -> fromAccent(suiteAccent, dark)
        dynamic -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    if (mode == ThemeMode.Black) colors = colors.blacked()

    // Status and navigation bar icons follow the app's theme, not just the phone's.
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = colors, content = content)
}
