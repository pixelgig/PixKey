package com.pixelgig.pixkey.ui.context

import androidx.compose.runtime.compositionLocalOf
import com.pixelgig.pixkey.ui.hooks.CustomAsrState

val LocalASRState = compositionLocalOf<CustomAsrState> { error("Not provided yet") }

