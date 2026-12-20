package com.pixelgig.pixkey

import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.pixelgig.pixkey.ui.context.LocalASRState
import com.pixelgig.pixkey.ui.context.LocalNavController
import com.pixelgig.pixkey.ui.context.LocalSettings
import com.pixelgig.pixkey.ui.context.LocalSharedTransitionScope
import com.pixelgig.pixkey.ui.context.LocalTTSState
import com.pixelgig.pixkey.ui.context.LocalToaster
import com.pixelgig.pixkey.ui.context.Navigator
import com.pixelgig.pixkey.ui.hooks.rememberCustomAsrState
import com.pixelgig.pixkey.ui.hooks.rememberCustomTtsState
import com.pixelgig.pixkey.ui.pages.chat.ChatPage
import com.pixelgig.pixkey.ui.theme.PixKeyNativeTheme
import me.rerere.ui.toast.Toaster
import me.rerere.ui.toast.rememberToasterState
import kotlin.uuid.Uuid

/**
 * Embeds the full polished native [ChatPage] directly inside PixKey's [MainShell] Playground tab.
 * Styled with [PixKeyNativeTheme] (which tracks [AppPrefs] live) and keeps PixKey's bottom bar
 * visible so Playground feels like a seamless part of PixKey rather than a separate app.
 */
@Composable
fun PlaygroundScreen(controller: PixController) {
    val settings by controller.settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val toastState = rememberToasterState()
    val tts = rememberCustomTtsState()
    val asr = rememberCustomAsrState()
    val chatId = remember(controller.playgroundConversationId) {
        runCatching { Uuid.parse(controller.playgroundConversationId) }.getOrElse { Uuid.random() }
    }

    // Keep the native chat store synced with all enabled Vault credentials (and prioritize the active one).
    LaunchedEffect(controller.playgroundCredentialId, controller.playgroundModelId, controller.records) {
        val credId = controller.playgroundCredentialId
        val selected = if (credId != null) controller.records.firstOrNull { it.id == credId && it.enabled } else null
        runCatching {
            NativeBridge.syncAllRecordsToNative(controller.settingsStore, controller.records)
            if (selected != null) {
                NativeBridge.syncRecordToNative(
                    controller.settingsStore,
                    selected,
                    forceModel = controller.playgroundModelId.takeIf { it.isNotBlank() },
                )
            }
        }
    }

    val backStack = remember { mutableStateListOf<NavKey>(Screen.Chat(id = chatId.toString())) }
    val navigator = remember(controller) {
        Navigator(
            backStack = backStack,
            onExit = { controller.requestedTab = "Dashboard" },
            onNavigateExternal = { screen ->
                when (screen) {
                    is Screen.Chat -> {
                        controller.playgroundConversationId = screen.id
                    }
                    is Screen.Setting -> controller.requestedTab = "Settings"
                    is Screen.SettingProvider -> controller.openNativeScreen("providers")
                    is Screen.SettingWeb -> controller.openNativeScreen("web")
                    is Screen.Backup -> controller.requestedTab = "Settings"
                    is Screen.SettingSearch -> controller.openNativeScreen("search")
                    is Screen.SettingSpeech -> controller.openNativeScreen("speech")
                    is Screen.SettingMedia -> controller.openNativeScreen("media")
                    is Screen.SettingMcp -> controller.openNativeScreen("mcp")
                    is Screen.SettingModels -> controller.openNativeScreen("models")
                    is Screen.SettingFiles -> controller.openNativeScreen("files")
                    is Screen.SettingPreferences -> controller.openNativeScreen("preferences")
                    is Screen.Extensions -> controller.openNativeScreen("extensions")
                    is Screen.Log -> controller.openNativeScreen("logs")
                    is Screen.ImageGen -> controller.openNativeScreen("imagegen")
                    is Screen.MediaCreation -> controller.openNativeScreen("mediacreation")
                    is Screen.Favorite -> controller.openNativeScreen("favorites")
                    is Screen.Stats -> controller.openNativeScreen("stats")
                    else -> Unit
                }
            },
        )
    }

    PixKeyNativeTheme {
        SharedTransitionLayout {
            CompositionLocalProvider(
                LocalNavController provides navigator,
                LocalSharedTransitionScope provides this,
                LocalSettings provides settings,
                LocalToaster provides toastState,
                LocalTTSState provides tts,
                LocalASRState provides asr,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ChatPage(
                        id = chatId,
                        text = null,
                        files = emptyList(),
                        nodeId = null,
                        assistantId = null,
                    )
                    Toaster(state = toastState)
                }
            }
        }
    }
}
