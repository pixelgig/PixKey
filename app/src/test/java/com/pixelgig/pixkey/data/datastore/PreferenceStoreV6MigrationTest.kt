package com.pixelgig.pixkey.data.datastore

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.pixelgig.pixkey.data.datastore.migration.PreferenceStoreV6Migration
import com.pixelgig.pixkey.data.datastore.migration.SettingsJsonMigrator
import com.pixelgig.pixkey.data.model.Assistant
import com.pixelgig.pixkey.data.model.Avatar
import com.pixelgig.pixkey.utils.JsonInstant
import com.pixelgig.pixkey.utils.LegacyNames
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferenceStoreV6MigrationTest {
    private val legacyPrefix = "me.rerere." + "rikkahub."

    private fun oldAssistantsJson(): String {
        val current = JsonInstant.encodeToString(listOf(Assistant(name = "A", avatar = Avatar.Emoji("x"))))
        assertTrue("Avatar type should use the package name: $current", current.contains("com.pixelgig.pixkey."))
        return current.replace("com.pixelgig.pixkey.", legacyPrefix)
    }

    @Test
    fun `old avatar type fails to decode before migration`() {
        val old = oldAssistantsJson()
        val result = runCatching { JsonInstant.decodeFromString<List<Assistant>>(old) }
        assertTrue("Expected decode failure, got $result", result.isFailure)
    }

    @Test
    fun `v6 migration rewrites old class names in assistants json`() = runBlocking {
        val old = oldAssistantsJson()
        val key = stringPreferencesKey("assistants")
        val migrated: Preferences = PreferenceStoreV6Migration().migrate(mutablePreferencesOf(key to old))
        val json = migrated[key]!!
        assertFalse(json.contains(legacyPrefix))
        val assistants = JsonInstant.decodeFromString<List<Assistant>>(json)
        assertEquals("A", assistants.single().name)
        assertEquals(Avatar.Emoji("x"), assistants.single().avatar)
        assertEquals(6, migrated[SettingsStore.VERSION])
    }

    @Test
    fun `plain prompt text is not rewritten`() = runBlocking {
        val key = stringPreferencesKey("title_prompt")
        val text = "Use " + legacyPrefix + "X in prompts"
        val migrated: Preferences = PreferenceStoreV6Migration().migrate(mutablePreferencesOf(key to text))
        assertEquals(text, migrated[key])
    }

    @Test
    fun `backup settings json rewrites old class names`() {
        val old = "{\"assistants\":${oldAssistantsJson()}}"
        val migrated = SettingsJsonMigrator.migrate(old)
        assertFalse(migrated.contains(legacyPrefix))
        assertTrue(migrated.contains("com.pixelgig.pixkey."))
        assertEquals(legacyPrefix, LegacyNames.PACKAGE_PREFIX)
    }
}
