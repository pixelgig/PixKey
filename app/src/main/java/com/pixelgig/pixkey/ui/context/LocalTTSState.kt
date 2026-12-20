package com.pixelgig.pixkey.ui.context

import androidx.compose.runtime.compositionLocalOf
import com.pixelgig.pixkey.ui.hooks.CustomTtsState

val LocalTTSState = compositionLocalOf<CustomTtsState> { error("Not provided yet") }
