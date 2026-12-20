package com.pixelgig.pixkey.data.datastore.migration

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import com.pixelgig.pixkey.data.datastore.SettingsStore
import com.pixelgig.pixkey.utils.LegacyNames

private const val CURRENT_PACKAGE_PREFIX = "com.pixelgig.pixkey."

/**
 * Serialized sealed classes (for example Assistant.avatar) store their fully qualified class name
 * as the polymorphic type. The app package was renamed, so stored JSON from older installs still
 * carries the old package prefix and would fail to decode, which stops the app at startup.
 * Rewrite the prefix in every JSON shaped string value.
 */
internal fun rewriteLegacyClassNames(value: String): String =
    if (value.contains(LegacyNames.PACKAGE_PREFIX)) {
        value.replace(LegacyNames.PACKAGE_PREFIX, CURRENT_PACKAGE_PREFIX)
    } else {
        value
    }

private fun looksLikeJson(value: String): Boolean {
    val trimmed = value.trimStart()
    return trimmed.startsWith("[") || trimmed.startsWith("{")
}

class PreferenceStoreV6Migration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean {
        val version = currentData[SettingsStore.VERSION]
        return version == null || version < 6
    }

    override suspend fun migrate(currentData: Preferences): Preferences {
        val prefs = currentData.toMutablePreferences()
        val changes = mutableListOf<kotlin.Pair<Preferences.Key<String>, String>>()
        for ((key, value) in prefs.asMap()) {
            if (value !is String || !looksLikeJson(value)) continue
            val rewritten = rewriteLegacyClassNames(value)
            if (rewritten != value) {
                @Suppress("UNCHECKED_CAST")
                changes.add(kotlin.Pair(key as Preferences.Key<String>, rewritten))
            }
        }
        changes.forEach { (key, value) -> prefs[key] = value }
        prefs[SettingsStore.VERSION] = 6
        return prefs.toPreferences()
    }

    override suspend fun cleanUp() {}
}
