package com.pixelgig.pixkey

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SettingItem(val key: String, val title: String, val action: (() -> Unit)? = null)
private data class SettingCategory(val title: String, val items: List<SettingItem>)

private fun settingsCategories(controller: PixController): List<SettingCategory> = listOf(
    SettingCategory(
        title = "General",
        items = listOf(
            SettingItem("appearance", "Appearance"),
            SettingItem("dashboard", "Dashboard"),
            SettingItem("notifications", "Notifications"),
            SettingItem("chat_prefs", "Chat preferences") { controller.openNativeScreen("preferences") },
        ),
    ),
    SettingCategory(
        title = "AI & Services",
        items = listOf(
            SettingItem("providers", "Providers"),
            SettingItem("models", "Models"),
            SettingItem("playground", "Playground & routing"),
            SettingItem("extensions", "Extensions & workspaces") { controller.openNativeScreen("extensions") },
            SettingItem("mcp", "MCP servers & tools") { controller.openNativeScreen("mcp") },
            SettingItem("search", "Web search") { controller.openNativeScreen("search") },
            SettingItem("speech", "Speech & voice") { controller.openNativeScreen("speech") },
            SettingItem("media", "Media & image generation") { controller.openNativeScreen("media") },
            SettingItem("web", "Web server") { controller.openNativeScreen("web") },
        ),
    ),
    SettingCategory(
        title = "Privacy & Data",
        items = listOf(
            SettingItem("privacy", "Privacy & lock"),
            SettingItem("backups", "Backups"),
            SettingItem("usage", "Usage"),
            SettingItem("export", "Import & export"),
            SettingItem("files", "Storage & files") { controller.openNativeScreen("files") },
            SettingItem("logs", "Request logs") { controller.openNativeScreen("logs") },
        ),
    ),
    SettingCategory(
        title = "About",
        items = listOf(
            SettingItem("about", "About PixKey"),
        ),
    ),
)

private val ALL_SETTING_ITEMS: List<Pair<String, String>> = listOf(
    "appearance" to "Appearance",
    "dashboard" to "Dashboard",
    "providers" to "Providers",
    "models" to "Models",
    "playground" to "Playground & routing",
    "privacy" to "Privacy & lock",
    "backups" to "Backups",
    "notifications" to "Notifications",
    "usage" to "Usage",
    "export" to "Import & export",
    "about" to "About PixKey",
)

@Composable
fun SettingsScreen(controller: PixController) {
    var sub by rememberSaveable { mutableStateOf("root") }
    BackHandler(enabled = sub != "root") { sub = "root" }
    if (sub == "root") {
        val categories = remember(controller) { settingsCategories(controller) }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Settings", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text("PixKey ${APP_VERSION_NAME} · unified vault, dashboard & Playground", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            categories.forEach { category ->
                item(key = "cat_${category.title}") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = category.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        PixCard {
                            Column {
                                category.items.forEachIndexed { idx, entry ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (entry.action != null) entry.action.invoke()
                                                else sub = entry.key
                                            }
                                            .padding(vertical = 10.dp),
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(entry.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                            val summary = groupSummary(controller, entry.key)
                                            if (summary.isNotBlank()) {
                                                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (idx < category.items.lastIndex) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }
    val (_, title) = ALL_SETTING_ITEMS.firstOrNull { it.first == sub } ?: (sub to sub)
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { sub = "root" }) { Text("‹ Back") }
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (sub) {
                "appearance" -> AppearanceSettings(controller)
                "dashboard" -> DashboardSettings(controller)
                "providers" -> ProviderSettings(controller)
                "models" -> ModelSettings(controller)
                "playground" -> PlaygroundSettings(controller)
                "privacy" -> PrivacySettings(controller)
                "backups" -> BackupSettings(controller)
                "notifications" -> NotificationSettings(controller)
                "usage" -> UsageSettings(controller)
                "export" -> ExportSettings(controller)
                "about" -> AboutSettings(controller)
            }
        }
    }
}

private fun groupSummary(controller: PixController, key: String): String {
    val prefs = controller.prefs
    val settings = controller.nativeSettings
    return when (key) {
        "appearance" -> "${prefs.themeMode} theme · ${prefs.accent} accent · font ${"%.2f".format(prefs.fontScale)}×"
        "dashboard" -> "${prefs.dashboardView} view · alert at ${prefs.quotaAlertPercent.toInt()}%"
        "chat_prefs" -> "Behavior, scrolling, network & display"
        "providers" -> "${controller.records.map { it.provider.lowercase() }.distinct().size} providers · ${controller.records.size} credentials"
        "models" -> "Catalog, favorites, pins & local metrics"
        "playground" -> "Routing: ${prefs.routing.mode} · local metrics ${if (prefs.localMetrics) "on" else "off"}"
        "extensions" -> "Skills, workspaces & quick prompts"
        "mcp" -> "External tool servers"
        "search" -> "Search providers for chat"
        "speech" -> "Voice input & text-to-speech"
        "media" -> "Image & media models"
        "web" -> if (settings?.webServerEnabled == true) "Running on port ${settings.webServerPort}" else "Stopped · manual start/stop"
        "privacy" -> "${if (prefs.lockEnabled) "Lock on (${prefs.authMode})" else "Lock off"} · screenshots ${if (prefs.screenSecure) "blocked" else "allowed"}"
        "backups" -> "${prefs.backupDestination} · ${prefs.backupSchedule} · last: ${formatTimestamp(prefs.backupLastSuccess)}"
        "notifications" -> "Reminder days ${prefs.defaultReminders} · ${if (prefs.notificationEnabled) "enabled" else "off"}"
        "usage" -> "${controller.usage.size} measured request rows"
        "export" -> "Placeholder previews · fresh auth for secrets"
        "files" -> "Chat attachments & cache"
        "logs" -> "Recent API request logs"
        "about" -> "Version ${APP_VERSION_NAME} (${APP_VERSION_CODE}) · developer options"
        else -> ""
    }
}

@Composable
private fun RowSwitch(label: String, checked: Boolean, detail: String = "", onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PillGroup(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (key, label) -> PillButton(label, selected == key, { onSelect(key) }) }
    }
}

@Composable
private fun SubCard(title: String, content: @Composable () -> Unit) {
    PixCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun AppearanceSettings(controller: PixController) {
    val prefs = controller.prefs
    val context = LocalContext.current
    SubCard("Theme") {
        Text("Color mode", style = MaterialTheme.typography.labelMedium)
        PillGroup(listOf("system" to "System", "light" to "Light", "dark" to "Dark", "amoled" to "AMOLED"), prefs.themeMode) { prefs.themeMode = it; controller.bump() }
        Text("Accent", style = MaterialTheme.typography.labelMedium)
        PillGroup(listOf("mint" to "Mint", "blue" to "Blue", "purple" to "Purple", "orange" to "Orange", "custom" to "Custom"), prefs.accent) { prefs.accent = it; controller.bump() }
        if (prefs.accent == "custom") {
            var hex by remember { mutableStateOf(prefs.customAccent) }
            OutlinedTextField(hex, { hex = it.take(9); prefs.customAccent = hex; controller.bump() }, label = { Text("Custom accent hex (#RRGGBB)") }, singleLine = true)
        }
        RowSwitch("Material You", prefs.materialYou, "Use Android dynamic colors when available") { prefs.materialYou = it; controller.bump() }
    }
    SubCard("Typography and layout") {
        Text("Font scale: ${"%.2f".format(prefs.fontScale)}×", style = MaterialTheme.typography.labelMedium)
        Slider(value = prefs.fontScale, onValueChange = { prefs.fontScale = it; controller.bump() }, valueRange = 0.8f..1.5f)
        Text("Density", style = MaterialTheme.typography.labelMedium)
        PillGroup(listOf("compact" to "Compact", "comfortable" to "Comfortable", "spacious" to "Spacious"), prefs.density) { prefs.density = it; controller.bump() }
        Text("Corner rounding", style = MaterialTheme.typography.labelMedium)
        PillGroup(listOf("small" to "Small", "medium" to "Medium", "large" to "Large"), prefs.rounding) { prefs.rounding = it; controller.bump() }
        RowSwitch("Animations", prefs.animations, "Keep transitions and motion") { prefs.animations = it; controller.bump() }
        RowSwitch("Bottom navigation labels", prefs.navLabels, "Show destination names under icons") { prefs.navLabels = it; controller.bump() }
    }
    SubCard("Launcher icon") {
        PillGroup(listOf("default" to "Mint key · navy", "alt" to "Alternate navy"), prefs.launcherIcon) {
            prefs.launcherIcon = it
            val alt = it == "alt"
            val pm = context.packageManager
            val defName = ComponentName(context, "com.pixelgig.pixkey.LauncherDefault")
            val altName = ComponentName(context, "com.pixelgig.pixkey.LauncherAlt")
            runCatching {
                pm.setComponentEnabledSetting(if (alt) altName else defName, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
                pm.setComponentEnabledSetting(if (alt) defName else altName, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            }
            controller.bump()
        }
        Text("The launcher uses the mint pixel key on midnight navy, with no white corners.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SubCard("Language") {
        Text("English is the default. Arabic, German, Japanese, Korean, Russian, Thai and Chinese translations are included and follow the system language.", style = MaterialTheme.typography.bodySmall)
    }
}

private fun parseSections(prefs: AppPrefs): List<String> {
    val order = prefs.sectionsOrder.split(',').map { it.trim() }.filter { it.isNotBlank() }
    return (order + AppPrefs.DEFAULT_SECTIONS.filter { it !in order })
}

@Composable
private fun DashboardSettings(controller: PixController) {
    val prefs = controller.prefs
    SubCard("Model list density") {
        PillGroup(listOf("compact" to "Compact rows", "cards" to "Expandable cards", "table" to "Scrollable table"), prefs.dashboardView) {
            prefs.dashboardView = it
            ModelFilterStateHolder.state = ModelFilterStateHolder.state.copy(view = it)
            controller.bump()
        }
        Text("The table keeps model names fixed while metrics scroll horizontally.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SubCard("Sections") {
        val hidden = prefs.sectionsHidden.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val sections = parseSections(prefs)
        val names = mapOf("budgets" to "Token budgets", "routing" to "Routing strategy", "models" to "Model list", "alerts" to "Alerts", "usage" to "Usage")
        sections.forEachIndexed { index, key ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Checkbox(checked = key !in hidden, onCheckedChange = { checked ->
                    val mutable = hidden.toMutableSet()
                    if (checked) mutable.remove(key) else mutable.add(key)
                    prefs.sectionsHidden = mutable.joinToString(",")
                    controller.bump()
                })
                Text(names[key] ?: key, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    if (index > 0) {
                        val mutable = sections.toMutableList()
                        val prev = mutable[index - 1]; mutable[index - 1] = mutable[index]; mutable[index] = prev
                        prefs.sectionsOrder = mutable.joinToString(",")
                        controller.bump()
                    }
                }, enabled = index > 0) { Text("↑") }
                TextButton(onClick = {
                    if (index < sections.size - 1) {
                        val mutable = sections.toMutableList()
                        val next = mutable[index + 1]; mutable[index + 1] = mutable[index]; mutable[index] = next
                        prefs.sectionsOrder = mutable.joinToString(",")
                        controller.bump()
                    }
                }, enabled = index < sections.size - 1) { Text("↓") }
            }
        }
    }
    SubCard("Quota alerts") {
        Text("Alert threshold: ${prefs.quotaAlertPercent.toInt()}% used", style = MaterialTheme.typography.labelMedium)
        Slider(value = prefs.quotaAlertPercent, onValueChange = { prefs.quotaAlertPercent = it; controller.bump() }, valueRange = 50f..99f)
        RowSwitch("Auto refresh", prefs.autoRefresh, "Refresh on Dashboard open when unlocked") { prefs.autoRefresh = it; controller.bump() }
    }
}

@Composable
private fun ProviderSettings(controller: PixController) {
    val prefs = controller.prefs
    SubCard("Unified credentials") {
        Text("Vault records link to native chat by stable ID. Editing or rotating a key updates the linked chat provider. Native provider keys are imported once during upgrade (and on demand) without deleting the chat copy until you resolve it.", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { controller.importFromNative() }, modifier = Modifier.fillMaxWidth()) { Text("Import providers and usage from native chat") }
        OutlinedButton(onClick = { controller.openNativeScreen("providers") }, modifier = Modifier.fillMaxWidth()) { Text("Open native provider settings") }
    }
    SubCard("Provider capabilities") {
        Text("Discovery fetches free model lists from /models. Health checks use free read-only endpoints only. No paid test calls are made. Public model listings never prove credential validity.", style = MaterialTheme.typography.bodySmall)
        RowSwitch("Auto refresh on open", prefs.autoRefresh, "Optional discovery while unlocked") { prefs.autoRefresh = it; controller.bump() }
        Text("Presets: OpenRouter, Groq, Gemini, Cerebras, NVIDIA NIM, Mistral, OpenAI, DeepSeek and custom OpenAI-compatible endpoints.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SubCard("Saved credentials (${controller.records.size})") {
        controller.records.forEach { rec ->
            val d = parseDetails(rec.details)
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text("${rec.label.ifBlank { rec.provider }} · ${rec.provider}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text("${rec.maskedKey()} · ${d.apiFormat} · ${healthLabel(d.statusKind)} · ${d.models.size} models · linked ${if (rec.linkedProviderId.isNotBlank()) "yes" else "no"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ModelSettings(controller: PixController) {
    val prefs = controller.prefs
    SubCard("Model catalog") {
        Text("Capabilities, context, prices and categories appear only when a provider listing publishes them. Unknown values stay unknown. Rate limits come from live response headers.", style = MaterialTheme.typography.bodySmall)
        Text("Favorites: ${prefs.favorites.size} · Pinned: ${prefs.pinned.size} · Custom order: ${prefs.customModelOrder.size}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { prefs.favorites = emptySet(); prefs.pinned = emptySet(); prefs.customModelOrder = emptyList(); controller.bump() }, modifier = Modifier.fillMaxWidth()) { Text("Clear favorites, pins and custom order") }
    }
    SubCard("Local metrics") {
        RowSwitch("Opt-in local playground metrics", prefs.localMetrics, "Collect real latency, throughput and reliability from your own requests") { prefs.localMetrics = it; controller.bump() }
        OutlinedButton(onClick = { prefs.clearMetrics(); controller.bump() }, modifier = Modifier.fillMaxWidth()) { Text("Clear local metrics") }
        Text("Reliability, speed, intelligence and guardrails show only when meaningful local data exists, with source and timestamp.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PlaygroundSettings(controller: PixController) {
    val prefs = controller.prefs
    SubCard("Routing") {
        Text("Default routing mode", style = MaterialTheme.typography.labelMedium)
        PillGroup(listOf("manual" to "Manual", "balanced" to "Balanced", "smartest" to "Smartest", "fastest" to "Fastest", "reliable" to "Most reliable", "custom" to "Custom"), prefs.routing.mode) {
            prefs.routing = prefs.routing.copy(mode = it)
            controller.bump()
        }
        Text("Custom weights and cost limit are on Dashboard › Routing. Disabled models, missing metrics and cost limits are honored. Prompts go only to the one selected provider.", style = MaterialTheme.typography.bodySmall)
        Button(onClick = { controller.openNativeScreen("chat") }, modifier = Modifier.fillMaxWidth()) { Text("Open full native chat") }
    }
    SubCard("What Playground preserves") {
        Text("Streaming, history, generation controls, system prompt, stop/regenerate/copy, attachments, tools, multimodal input and code rendering stay in the native chat. Available token counts, first-token latency, throughput and estimated cost show with data provenance.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PrivacySettings(controller: PixController) {
    val prefs = controller.prefs
    SubCard("App lock") {
        Text("Status: ${if (prefs.lockEnabled) "On" else "Off"} · method ${prefs.authMode} · lock ${prefs.lockTimeout}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        if (!prefs.lockEnabled) {
            Button(onClick = { controller.enableLock("biometric") }, modifier = Modifier.fillMaxWidth()) { Text("Turn on biometric / device lock") }
            OutlinedButton(onClick = { controller.enableLock("device") }, modifier = Modifier.fillMaxWidth()) { Text("Use device screen lock only") }
            var pin by remember { mutableStateOf("") }
            OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(8) }, label = { Text("New app PIN (4-8 digits)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { controller.enableLock("pin", pin) }, modifier = Modifier.fillMaxWidth()) { Text("Turn on app PIN lock") }
        } else {
            Text("Authentication is required before turning protection off. Storage is rewrapped through a second Keystore slot so an interrupted change stays recoverable.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { controller.disableLock() }, modifier = Modifier.fillMaxWidth()) { Text("Turn off app lock (requires authentication)") }
            Text("Lock timing", style = MaterialTheme.typography.labelMedium)
            PillGroup(listOf("immediate" to "Immediately", "background" to "On background", "30s" to "30 seconds", "1m" to "1 minute", "5m" to "5 minutes", "15m" to "15 minutes", "never" to "Never"), prefs.lockTimeout) {
                controller.changeTimeout(it)
                controller.bump()
            }
            var newPin by remember { mutableStateOf("") }
            OutlinedTextField(newPin, { newPin = it.filter(Char::isDigit).take(8) }, label = { Text("Set or change app PIN (4-8 digits)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { controller.changePin(newPin); newPin = "" }, enabled = newPin.length >= 4, modifier = Modifier.fillMaxWidth()) { Text("Save app PIN") }
            Button(onClick = { controller.lock() }, modifier = Modifier.fillMaxWidth()) { Text("Lock now") }
        }
    }
    SubCard("Privacy & screen capture") {
        RowSwitch("Hide secrets by default", prefs.hideSecrets, "Keys are always masked on screen and in notifications") { prefs.hideSecrets = it; controller.bump() }
        RowSwitch(
            "Block screenshots & screen recording",
            prefs.screenSecure,
            "Auto-enables when app lock is turned on and auto-disables when app lock is turned off. You can toggle it manually here anytime.",
        ) {
            prefs.screenSecure = it
            controller.applySecureFlag()
            controller.bump()
        }
        Text("Copying a key or exporting plaintext requires fresh authentication. Clipboard content is marked sensitive and PixKey clears only its own content when Android permits (30 seconds).", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BackupSettings(controller: PixController) {
    val prefs = controller.prefs
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var includeChats by remember { mutableStateOf(true) }
    var backupStatus by remember { mutableStateOf("") }
    var webdavPass by remember { mutableStateOf("") }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var restoreRaw by remember { mutableStateOf("") }
    var restorePassword by remember { mutableStateOf("") }
    var restorePayload by remember { mutableStateOf<BackupPayload?>(null) }
    var restoreError by remember { mutableStateOf("") }
    var restoreReplace by remember { mutableStateOf(false) }
    var selCred by remember { mutableStateOf(true) }
    var selSettings by remember { mutableStateOf(true) }
    var selUsage by remember { mutableStateOf(true) }
    var selNative by remember { mutableStateOf(true) }
    var confirmRestore by remember { mutableStateOf(false) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            prefs.backupFolderUri = uri.toString()
            controller.bump()
        }
    }
    val pickRestore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            restoreUri = uri
            restorePayload = null
            restoreError = ""
            scope.launch {
                restoreRaw = runCatching {
                    withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }
                }.getOrNull() ?: ""
                if (restoreRaw.isBlank()) restoreError = "Could not read the selected file."
            }
        }
    }
    LaunchedEffect(Unit) { prefs.backupLastStatus }

    SubCard("Destination") {
        Text("Google Drive, OneDrive, Dropbox and Nextcloud use the system folder picker when their app is installed. Direct cloud OAuth is not configured in this build; Nextcloud also works through WebDAV. Report of availability:", style = MaterialTheme.typography.bodySmall)
        PillGroup(listOf("folder" to "Local folder", "webdav" to "WebDAV", "drive" to "Google Drive", "onedrive" to "OneDrive", "dropbox" to "Dropbox", "nextcloud" to "Nextcloud"), prefs.backupDestination) {
            prefs.backupDestination = it
            BackupOps.schedule(context, prefs)
            controller.bump()
        }
        Text(BackupOps.providerAvailability(context, prefs.backupDestination), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (prefs.backupDestination != "webdav") {
            OutlinedButton(onClick = { pickFolder.launch(null) }, modifier = Modifier.fillMaxWidth()) { Text(if (prefs.backupFolderUri.isBlank()) "Choose backup folder" else "Change backup folder") }
            if (prefs.backupFolderUri.isNotBlank()) Text("Folder selected: ${prefs.backupFolderUri}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            var url by remember { mutableStateOf(prefs.webdavUrl) }
            var user by remember { mutableStateOf(prefs.webdavUser) }
            OutlinedTextField(url, { url = it; prefs.webdavUrl = it }, label = { Text("WebDAV folder URL (HTTPS)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(user, { user = it; prefs.webdavUser = it }, label = { Text("WebDAV username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(webdavPass, { webdavPass = it }, label = { Text(if (prefs.webdavPasswordSealed.isBlank()) "WebDAV password" else "Replace WebDAV password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { prefs.setWebdavPassword(webdavPass); webdavPass = ""; controller.message = "WebDAV password stored encrypted with Android Keystore." }, modifier = Modifier.fillMaxWidth()) { Text("Save WebDAV password (encrypted)") }
        }
        Text("Existing 0.3.1 backup folders and native backup destinations are preserved. PixKey backups use a versioned encrypted envelope: PBKDF2-HMAC-SHA256 (600,000 iterations) + AES-256-GCM.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SubCard("Schedule and retention") {
        PillGroup(listOf("manual" to "Manual", "daily" to "Daily", "weekly" to "Weekly", "monthly" to "Monthly"), prefs.backupSchedule) {
            prefs.backupSchedule = it
            BackupOps.schedule(context, prefs)
            controller.bump()
        }
        RowSwitch("Wi-Fi only", prefs.backupWifiOnly, "Skip scheduled backups on mobile data") { prefs.backupWifiOnly = it; BackupOps.schedule(context, prefs); controller.bump() }
        Text("Retention: ${prefs.backupRetention} backup(s)", style = MaterialTheme.typography.labelMedium)
        Slider(value = prefs.backupRetention.toFloat(), onValueChange = { prefs.backupRetention = it.toInt(); controller.bump() }, valueRange = 1f..20f, steps = 18)
        Text("Scheduled backups run only while app lock is off and never weaken vault protection. When app lock is on they skip with a status note.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        RowSwitch("Save backup password for scheduled backups", prefs.backupSavePassword, "Stored encrypted with Android Keystore") { prefs.backupSavePassword = it; controller.bump() }
    }
    SubCard("Encrypted backup") {
        OutlinedTextField(password, { password = it }, label = { Text("Backup password (12+ characters)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        RowSwitch("Include native chats and settings archive", includeChats, "Database archive is encrypted inside the PixKey backup") { includeChats = it }
        Button(
            onClick = {
                if (prefs.backupSavePassword && password.length >= 12) prefs.setBackupPassword(password)
                controller.backupNow(password, includeChats) { backupStatus = it; controller.refreshNativeSettings() }
            },
            enabled = password.length >= 12,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Back up now") }
        Text("Last success: ${formatTimestamp(prefs.backupLastSuccess)}", style = MaterialTheme.typography.labelSmall)
        Text("Status: ${backupStatus.ifBlank { prefs.backupLastStatus }}", style = MaterialTheme.typography.bodySmall)
    }
    SubCard("Restore") {
        OutlinedButton(onClick = { pickRestore.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) { Text("Select backup file (.json)") }
        if (restoreRaw.isNotBlank()) {
            OutlinedTextField(restorePassword, { restorePassword = it }, label = { Text("Backup password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Button(
                onClick = {
                    scope.launch {
                        try {
                            val payload = controller.decryptBackup(restoreRaw, restorePassword)
                            if (payload.version != 2 && payload.version != 1) restoreError = "Unsupported backup version."
                            restorePayload = payload
                            restoreError = ""
                        } catch (e: Exception) {
                            restorePayload = null
                            restoreError = e.message ?: "Could not open backup."
                        }
                    }
                },
                enabled = restorePassword.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Decrypt and preview") }
        }
        if (restoreError.isNotBlank()) Text(restoreError, color = ErrorRed, style = MaterialTheme.typography.bodySmall)
        restorePayload?.let { payload ->
            HorizontalDivider()
            Text("Backup contents: ${payload.credentials.size} credential(s), ${payload.settings.size} settings, ${payload.favorites.size} favorites, ${payload.usage.size} usage row(s), ${if (payload.nativeArchiveBase64.isNotBlank()) "native archive included" else "no native archive"}. Exported ${formatTimestamp(payload.exportedAt)} · v${payload.version}.", style = MaterialTheme.typography.bodySmall)
            RowSwitch("Credentials", selCred) { selCred = it }
            RowSwitch("Settings and favorites", selSettings) { selSettings = it }
            RowSwitch("Usage", selUsage) { selUsage = it }
            RowSwitch("Native chats and settings (restart to apply)", selNative) { selNative = it }
            RowSwitch("Replace instead of merge", restoreReplace, "Merge keeps existing entries; replace clears the vault first") { restoreReplace = it }
            Button(onClick = { confirmRestore = true }, modifier = Modifier.fillMaxWidth()) { Text(if (restoreReplace) "Replace vault with backup…" else "Merge backup into vault…") }
        }
        Text("Legacy PixKey 0.3.1 backups (v1) and current v2 backups are supported. Wrong password or changed files are rejected. Restores run in a database transaction so an interrupted restore keeps existing data.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text(if (restoreReplace) "Replace vault data?" else "Merge backup?") },
            text = { Text(if (restoreReplace) "All local vault credentials will be replaced by the backup after decryption. Native chat history is only replaced if the native archive is selected and you restart." else "Missing credentials are added. Existing credentials with the same ID are kept.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = false
                    val payload = restorePayload ?: return@TextButton
                    controller.restore(payload, restoreReplace, RestoreSelection(selCred, selSettings, selUsage, selNative)) { msg ->
                        controller.message = "Restore: $msg"
                        restorePayload = null
                        restoreRaw = ""
                        restorePassword = ""
                        restoreUri = null
                    }
                }) { Text(if (restoreReplace) "Replace" else "Merge") }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun NotificationSettings(controller: PixController) {
    val prefs = controller.prefs
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        controller.message = if (granted) "Notification permission granted." else "Notification permission not granted."
    }
    SubCard("Reminders") {
        RowSwitch("Key reminders", prefs.notificationEnabled, "Generic reminders for expiry dates, independent of cloud or vault unlock") { prefs.notificationEnabled = it; controller.bump() }
        var days by remember { mutableStateOf(prefs.defaultReminders) }
        OutlinedTextField(days, { days = it }, label = { Text("Default days before expiry (e.g. 30,7,3,1,0)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedButton(onClick = { prefs.defaultReminders = days; controller.message = "Default reminder days saved for new keys." }, modifier = Modifier.fillMaxWidth()) { Text("Save default reminder days") }
        Button(onClick = {
            if (Build.VERSION.SDK_INT >= 33) permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            else sendTestReminder(context)
        }, modifier = Modifier.fillMaxWidth()) { Text("Allow notifications and send test") }
        OutlinedButton(onClick = { sendTestReminder(context); controller.message = "Test reminder posted if notifications are enabled." }, modifier = Modifier.fillMaxWidth()) { Text("Send test reminder") }
        OutlinedButton(onClick = { rescheduleAlertsNow(context); controller.message = "Reminder schedule refreshed." }, modifier = Modifier.fillMaxWidth()) { Text("Reschedule reminders now") }
        Text("Per-key reminder days are set in the Vault editor. WorkManager runs every 6 hours, reschedules on reboot and time-zone changes, deduplicates per day, and shows only an anonymous reminder with no provider name or secret. It uses a hashed schedule index and does not need the vault unlocked.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun UsageSettings(controller: PixController) {
    val byProvider = controller.usage.groupBy { it.provider }.mapValues { (_, e) -> e.sumOf { (it.promptTokens + it.completionTokens).toLong() } }.toList().sortedByDescending { it.second }
    val byModel = controller.usage.groupBy { it.model }.mapValues { (_, e) -> e.sumOf { (it.promptTokens + it.completionTokens).toLong() } }.toList().sortedByDescending { it.second }
    SubCard("Measured app usage") {
        Text("${controller.usage.size} recorded request(s). Measured usage is separate from account-wide provider quotas.", style = MaterialTheme.typography.bodySmall)
        if (byProvider.isEmpty()) Text("No measured usage imported yet. Chat usage is imported from native history when the vault opens.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        byProvider.take(10).forEach { (provider, tokens) -> InfoLine(provider, "${fmtNumber(tokens.toDouble())} tokens") }
        if (byModel.isNotEmpty()) {
            Text("Top models", style = MaterialTheme.typography.labelMedium)
            byModel.take(10).forEach { (model, tokens) -> InfoLine(model, "${fmtNumber(tokens.toDouble())} tokens") }
        }
        OutlinedButton(onClick = { controller.importFromNative() }, modifier = Modifier.fillMaxWidth()) { Text("Import usage from native chat") }
        OutlinedButton(onClick = { controller.clearMeasuredUsage() }, modifier = Modifier.fillMaxWidth()) { Text("Clear measured usage history") }
    }
}

@Composable
private fun ExportSettings(controller: PixController) {
    var target by remember { mutableStateOf<CredentialRecord?>(null) }
    SubCard("Configuration exports") {
        Text("Export one key to .env, JSON, YAML, Bash, PowerShell or versioned client presets: OpenCode, Cline, Roo Code, Continue, Aider and generic. Previews use placeholders; plaintext export requires confirmation and fresh authentication.", style = MaterialTheme.typography.bodySmall)
        if (controller.records.isEmpty()) Text("Add a key in Vault first.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        controller.records.forEach { rec ->
            OutlinedButton(onClick = { target = rec }, modifier = Modifier.fillMaxWidth()) { Text("Export ${rec.label.ifBlank { rec.provider }} (${rec.maskedKey()})") }
        }
        EXPORT_PRESETS.forEach { p ->
            Text("${p.title}: schema verified ${p.verifiedOn} · ${p.source}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    target?.let { rec ->
        ExportDialog(controller, rec, parseDetails(rec.details).model, onDismiss = { target = null })
    }
}

@Composable
private fun AboutSettings(controller: PixController) {
    val context = LocalContext.current
    var showDevOptions by rememberSaveable { mutableStateOf(false) }
    var devTaps by remember { mutableStateOf(0) }

    PixCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    devTaps++
                    if (devTaps >= 5) showDevOptions = true
                }
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Image(
                painter = painterResource(com.pixelgig.pixkey.R.drawable.keymark),
                contentDescription = "PixKey logo",
                modifier = Modifier.size(72.dp),
            )
            Text("PixKey", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("by PixelGig", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(
                "Version ${APP_VERSION_NAME} (code ${APP_VERSION_CODE})",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!showDevOptions) {
                Text(
                    "Tap here ${5 - devTaps.coerceAtMost(5)} more time(s) to unlock Developer options",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }

    SubCard("Developer options") {
        RowSwitch("Show developer options", showDevOptions, "Diagnostics, request logs & recovery tools") { showDevOptions = it }
        if (showDevOptions) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            InfoLine("Package", context.packageName)
            InfoLine("Android SDK", "${Build.VERSION.SDK_INT} (${Build.VERSION.RELEASE})")
            InfoLine("Vault rollback snapshot", if (Vault(context).hasRollbackSnapshot()) "Available" else "None")
            InfoLine("Stored credentials", "${controller.records.size}")
            InfoLine("Measured usage rows", "${controller.usage.size}")
            InfoLine("Screen capture blocked", if (controller.prefs.screenSecure) "Yes (FLAG_SECURE)" else "No")
            OutlinedButton(onClick = { controller.openNativeScreen("logs") }, modifier = Modifier.fillMaxWidth()) { Text("Open request logs") }
            OutlinedButton(
                onClick = {
                    val diag = buildString {
                        appendLine("PixKey ${APP_VERSION_NAME} (${APP_VERSION_CODE})")
                        appendLine("Package: ${context.packageName}")
                        appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                        appendLine("Lock enabled: ${controller.prefs.lockEnabled}")
                        appendLine("FLAG_SECURE: ${controller.prefs.screenSecure}")
                        appendLine("Theme: ${controller.prefs.themeMode} / ${controller.prefs.accent}")
                        appendLine("Credentials: ${controller.records.size}")
                        appendLine("Usage rows: ${controller.usage.size}")
                    }
                    controller.copyText(diag, sensitive = false, notice = "Diagnostics copied (no secrets).")
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Copy diagnostics (no secrets)") }
            OutlinedButton(
                onClick = {
                    controller.prefs.onboardingDone = false
                    controller.onboardingDone = false
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Reset onboarding screen") }
        }
    }

    SubCard("License & storage") {
        Text("Independent AGPL-3.0 project. Original copyright notices and license terms are retained in LICENSE, LICENSE-PixKey and README.md in the source archive.", style = MaterialTheme.typography.bodySmall)
        Text("Palette: mint #00F5C4 and midnight navy #080B24. Adaptive launcher without white corners.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Analytics & crash reporting: off. No model comparison feature.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Credential storage: SQLCipher vault with an Android Keystore-wrapped random key. Backups are encrypted before export.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
