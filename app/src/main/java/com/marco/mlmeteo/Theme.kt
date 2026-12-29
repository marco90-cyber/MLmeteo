package com.marco.mlmeteo

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** Colore del tema: dallo sfondo (Android 12+) o scelto a mano. */
@Composable
fun themeAccent(s: Settings, dark: Boolean): Color {
    val ctx = LocalContext.current
    if (s.useWallpaper && Build.VERSION.SDK_INT >= 31) {
        return if (dark) dynamicDarkColorScheme(ctx).primary else dynamicLightColorScheme(ctx).primary
    }
    return Color(s.manualColor)
}

@Composable
fun MLTheme(s: Settings, weather: Current?, content: @Composable () -> Unit) {
    val c = themeColors(s, isDarkMode(s), themeAccent(s, true), weather)
    val st = uiStyleOf(s.uiStyle, c)
    val switchStyle = com.marco.mltheme.MLThemeSettings.get(LocalContext.current).switchStyle
    CompositionLocalProvider(LocalAppColors provides c, LocalUiStyle provides st, com.marco.mltheme.LocalSwitchStyle provides switchStyle) {
        MaterialTheme(colorScheme = materialColors(c, surface = c.bg), content = content)
    }
}
