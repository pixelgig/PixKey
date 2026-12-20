package com.pixelgig.pixkey.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.pixelgig.pixkey.AppPrefs
import com.pixelgig.pixkey.R
import com.pixelgig.pixkey.ui.components.nav.BackButton
import com.pixelgig.pixkey.ui.components.ui.CardGroup
import com.pixelgig.pixkey.ui.components.ui.switchItem
import com.pixelgig.pixkey.ui.theme.CustomColors
import com.pixelgig.pixkey.utils.plus

/**
 * Native theme screen now edits the same appearance preferences as the PixKey
 * Settings tab. Changes apply immediately everywhere; there is no second theme store.
 */
@Composable
fun SettingPreferencesThemePage() {
    val context = LocalContext.current
    val prefs = remember(context) { AppPrefs(context) }
    val revision by prefs.changes.collectAsState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val modes = listOf(
        "system" to stringResource(R.string.setting_page_color_mode_system),
        "light" to stringResource(R.string.setting_page_color_mode_light),
        "dark" to stringResource(R.string.setting_page_color_mode_dark),
        "amoled" to stringResource(R.string.setting_display_page_amoled_dark_mode_title),
    )
    val accents = listOf(
        "mint" to "Mint",
        "blue" to "Blue",
        "purple" to "Purple",
        "orange" to "Orange",
        "custom" to "Custom",
    )
    // Reading [revision] keeps this screen in sync with changes made in the PixKey Settings tab.
    revision.let { }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.setting_page_theme_setting)) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                CardGroup(title = { Text("Theme") }) {
                    item {
                        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Color mode", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            ChoiceRow(modes, prefs.themeMode) { prefs.themeMode = it }
                        }
                    }
                    item {
                        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Accent", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            ChoiceRow(accents, prefs.accent) { prefs.accent = it }
                        }
                    }
                    switchItem(
                        checked = prefs.materialYou,
                        onCheckedChange = { prefs.materialYou = it },
                        supportingContent = { Text(stringResource(R.string.setting_page_dynamic_color_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_page_dynamic_color)) },
                    )
                }
            }
            item {
                CardGroup(title = { Text("Typography and motion") }) {
                    item {
                        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Font scale: ${"%.2f".format(prefs.fontScale)}x", style = MaterialTheme.typography.bodyMedium)
                            Text("Change the font scale, density, corner rounding and animations in PixKey Settings > Appearance. Those settings apply here too.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoiceRow(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.chunked(2).forEach { row ->
            androidx.compose.foundation.layout.Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { (value, label) ->
                    FilterChip(
                        selected = selected == value,
                        onClick = { onSelect(value) },
                        label = { Text(label) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            }
        }
    }
}
