package com.pixelgig.pixkey.ui.hooks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.pixelgig.pixkey.AppPrefs
import com.pixelgig.pixkey.ui.theme.ColorMode

/**
 * Native screens now read and write the PixKey appearance preferences directly,
 * so the theme toggle works the same everywhere and applies without a restart.
 */
@Composable
fun rememberColorMode(): MutableState<ColorMode> {
    val context = LocalContext.current
    val prefs = remember(context) { AppPrefs(context) }
    val revision by prefs.changes.collectAsState()
    return remember(prefs, revision) {
        object : MutableState<ColorMode> {
            override var value: ColorMode
                get() = when (prefs.themeMode) {
                    "light" -> ColorMode.LIGHT
                    "dark", "amoled" -> ColorMode.DARK
                    else -> ColorMode.SYSTEM
                }
                set(value) {
                    prefs.themeMode = when (value) {
                        ColorMode.SYSTEM -> "system"
                        ColorMode.LIGHT -> "light"
                        ColorMode.DARK -> if (prefs.themeMode == "amoled") "amoled" else "dark"
                    }
                }

            override fun component1(): ColorMode = value

            override fun component2(): (ColorMode) -> Unit = { value = it }
        }
    }
}

@Composable
fun rememberCurrentColorMode(): ColorMode {
    return rememberColorMode().value
}

@Composable
fun rememberAmoledDarkMode(): MutableState<Boolean> {
    val context = LocalContext.current
    val prefs = remember(context) { AppPrefs(context) }
    val revision by prefs.changes.collectAsState()
    return remember(prefs, revision) {
        object : MutableState<Boolean> {
            override var value: Boolean
                get() = prefs.themeMode == "amoled"
                set(value) {
                    val wasDark = prefs.themeMode == "amoled" || prefs.themeMode == "dark"
                    prefs.themeMode = when {
                        value -> "amoled"
                        wasDark -> "dark"
                        else -> "system"
                    }
                }

            override fun component1(): Boolean = value

            override fun component2(): (Boolean) -> Unit = { value = it }
        }
    }
}
