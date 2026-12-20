package com.pixelgig.pixkey.ui.theme

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.pixelgig.pixkey.AppPrefs
import com.pixelgig.pixkey.LocalPixDark
import kotlinx.serialization.Serializable

private val ExtendLightColors = lightExtendColors()
private val ExtendDarkColors = darkExtendColors()
val LocalExtendColors = compositionLocalOf { ExtendLightColors }

val LocalDarkMode = compositionLocalOf { false }

@Serializable
enum class ColorMode {
    SYSTEM,
    LIGHT,
    DARK
}

/**
 * Single app theme used by the native screens as well as the PixKey shell.
 * Colors, typography, shapes and font scale all come from [AppPrefs], so they match
 * the Dashboard and Settings screens and change live when a preference changes.
 */
@Composable
fun PixKeyNativeTheme(
    colorMode: ColorMode = ColorMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember(context) { AppPrefs(context) }
    val forceDark = when (colorMode) {
        ColorMode.DARK -> true
        ColorMode.LIGHT -> false
        ColorMode.SYSTEM -> null
    }
    com.pixelgig.pixkey.PixKeyTheme(prefs = prefs, forceDark = forceDark) {
        val darkTheme = LocalPixDark.current
        val extendColors = if (darkTheme) ExtendDarkColors else ExtendLightColors
        CompositionLocalProvider(
            LocalDarkMode provides darkTheme,
            LocalExtendColors provides extendColors,
            LocalOverscrollFactory provides null,
        ) {
            content()
        }
    }
}

val MaterialTheme.extendColors
    @Composable
    @ReadOnlyComposable
    get() = LocalExtendColors.current
