package com.flaccuesplitter.app.ui.theme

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
import com.flaccuesplitter.app.data.ThemeMode

private val TealPrimaryLight = Color(0xFF0E5E6F)
private val TealOnPrimaryLight = Color(0xFFFFFFFF)
private val TealContainerLight = Color(0xFFCDEEF5)
private val TealOnContainerLight = Color(0xFF002028)

private val SlateSecondaryLight = Color(0xFF4B6269)
private val SlateContainerLight = Color(0xFFCFE7EE)
private val SlateOnContainerLight = Color(0xFF071F25)

private val TealPrimaryDark = Color(0xFF7FD1E2)
private val TealOnPrimaryDark = Color(0xFF003640)
private val TealContainerDark = Color(0xFF004E5C)
private val TealOnContainerDark = Color(0xFFB5ECF8)

private val SlateSecondaryDark = Color(0xFFB3CBD2)
private val SlateContainerDark = Color(0xFF344A51)
private val SlateOnContainerDark = Color(0xFFCFE7EE)

private val LightColors = lightColorScheme(
    primary = TealPrimaryLight,
    onPrimary = TealOnPrimaryLight,
    primaryContainer = TealContainerLight,
    onPrimaryContainer = TealOnContainerLight,
    secondary = SlateSecondaryLight,
    secondaryContainer = SlateContainerLight,
    onSecondaryContainer = SlateOnContainerLight,
    background = Color(0xFFF6F9FA),
    surface = Color(0xFFF6F9FA),
    surfaceVariant = Color(0xFFE3ECEF),
)

private val DarkColors = darkColorScheme(
    primary = TealPrimaryDark,
    onPrimary = TealOnPrimaryDark,
    primaryContainer = TealContainerDark,
    onPrimaryContainer = TealOnContainerDark,
    secondary = SlateSecondaryDark,
    secondaryContainer = SlateContainerDark,
    onSecondaryContainer = SlateOnContainerDark,
    background = Color(0xFF0F1416),
    surface = Color(0xFF0F1416),
    surfaceVariant = Color(0xFF1E272B),
)

@Composable
fun FlacCueSplitterTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val ctx = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
