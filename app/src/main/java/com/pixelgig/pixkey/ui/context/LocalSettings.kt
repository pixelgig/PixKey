package com.pixelgig.pixkey.ui.context

import androidx.compose.runtime.compositionLocalOf
import com.pixelgig.pixkey.data.datastore.Settings

val LocalSettings = compositionLocalOf<Settings> {
    error("No SettingsStore provided")
}
