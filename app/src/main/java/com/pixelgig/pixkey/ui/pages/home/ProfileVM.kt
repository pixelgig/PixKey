package com.pixelgig.pixkey.ui.pages.home

import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import com.pixelgig.pixkey.data.datastore.DisplaySetting
import com.pixelgig.pixkey.data.datastore.SettingsStore
import com.pixelgig.pixkey.data.files.FilesManager
import com.pixelgig.pixkey.data.model.Avatar

class ProfileVM(
    private val settingsStore: SettingsStore,
    private val filesManager: FilesManager,
) : ViewModel() {
    fun updateDisplaySetting(transform: (DisplaySetting) -> DisplaySetting) {
        viewModelScope.launch {
            var oldAvatar: Avatar? = null
            var newAvatar: Avatar? = null
            settingsStore.update { old ->
                old.copy(displaySetting = transform(old.displaySetting)).also { new ->
                    oldAvatar = old.displaySetting.userAvatar
                    newAvatar = new.displaySetting.userAvatar
                }
            }
            // 换了用户头像图片时删掉旧图片文件，和抽屉里的逻辑一致
            val previous = oldAvatar
            if (previous is Avatar.Image && previous != newAvatar) {
                filesManager.deleteChatFiles(listOf(previous.url.toUri()))
            }
        }
    }
}
