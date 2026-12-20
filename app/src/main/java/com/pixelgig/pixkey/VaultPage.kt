package com.pixelgig.pixkey

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun VaultScreen(controller: PixController) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var rotating by rememberSaveable { mutableStateOf(false) }
    var draft by remember { mutableStateOf<CredentialRecord?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("All") }
    var pendingDelete by remember { mutableStateOf<CredentialRecord?>(null) }
    var exportTarget by remember { mutableStateOf<Pair<CredentialRecord, String>?>(null) }
    var conflict by remember { mutableStateOf<Pair<CredentialRecord, String>?>(null) }
    val native = controller.nativeSettings

    if (editing) {
        BackHandler { editing = false }
        VaultEditor(
            controller = controller,
            original = draft,
            rotating = rotating,
            onCancel = { editing = false },
            onSave = { record ->
                controller.saveRecord(record, rotating) { editing = false }
                editing = false
            },
        )
        return
    }

    val providers = controller.records.map { it.provider }.distinct().sorted()
    val filtered = controller.records.filter { rec ->
        val d = parseDetails(rec.details)
        val matchesSearch = search.isBlank() || listOf(rec.provider, rec.label, rec.tags, rec.email, rec.plan, rec.agents, rec.notes, d.model, d.models.joinToString(" ")).any { it.contains(search, true) }
        val matchesFilter = when (filter) {
            "Favorites" -> rec.favorite
            "Disabled" -> !rec.enabled
            "Expiring" -> rec.expiry.isNotBlank()
            "With quota" -> d.quotas.isNotEmpty()
            else -> if (filter.startsWith("provider:")) rec.provider == filter.removePrefix("provider:") else true
        }
        matchesSearch && matchesFilter
    }
    val duplicates = remember(controller.records) { duplicateGroups(controller.records) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("vaultHeader") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Vault", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "${controller.records.size} credentials · ${controller.records.map { it.provider.lowercase() }.distinct().size} providers · ${controller.records.count { it.favorite }} favorites",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = { draft = null; rotating = false; editing = true }) { Text("Add key") }
                }
                OutlinedTextField(search, { search = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Search provider, label, tag, email or model") }, singleLine = true)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("All", "Favorites", "Disabled", "Expiring", "With quota").forEach { f ->
                        PillButton(f, filter == f, { filter = f })
                    }
                    providers.forEach { p ->
                        PillButton(p, filter == "provider:$p", { filter = if (filter == "provider:$p") "All" else "provider:$p" })
                    }
                }
                if (controller.lastRefreshNote.isNotBlank()) {
                    Text(controller.lastRefreshNote, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (duplicates.isNotEmpty()) {
                    PixCard {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Possible duplicate keys detected locally", style = MaterialTheme.typography.titleSmall, color = WarnAmber)
                            duplicates.forEach { group ->
                                Text(group.joinToString(" · ") { "${it.provider}/${it.label.ifBlank { it.id.take(6) }} (${it.maskedKey()})" }, style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { controller.mergeDuplicate(group, group.first()) }) { Text("Keep ${group.first().provider}/${group.first().label.ifBlank { group.first().id.take(6) }}") }
                                    if (group.size > 1) TextButton(onClick = { controller.mergeDuplicate(group, group[1]) }) { Text("Keep ${group[1].provider}/${group[1].label.ifBlank { group[1].id.take(6) }}") }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (filtered.isEmpty()) {
            item("vaultEmpty") {
                if (controller.records.isEmpty()) {
                    EmptyState("Your vault is empty", "Add your first provider key. Records are encrypted with SQLCipher and linked to native chat by stable ID.") {
                        Button(onClick = { draft = null; rotating = false; editing = true }) { Text("Add key") }
                    }
                } else {
                    EmptyState("No entries match", "Try another search or filter.")
                }
            }
        }
        items(filtered, key = { it.id }) { rec ->
            VaultCard(
                controller = controller,
                record = rec,
                onEdit = { draft = rec; rotating = false; editing = true },
                onRotate = { draft = rec; rotating = true; editing = true },
                onDelete = { pendingDelete = rec },
                onExport = { model -> exportTarget = rec to model },
                nativeDiffers = nativeDiffers(controller, rec),
                onResolve = { conflict = rec to "differs" },
            )
        }
        item("vaultFooter") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { controller.importFromNative() }, modifier = Modifier.fillMaxWidth()) { Text("Import providers and usage from native chat") }
                Text("One record links native chat, dashboard, discovery, rotation and exports. Copy and plaintext export ask for fresh authentication. Keys are hidden by default.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    pendingDelete?.let { rec ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete vault entry?") },
            text = { Text("This removes the local record and reschedules reminders. It does not revoke the provider key; native chat keeps its own copy.") },
            confirmButton = { TextButton(onClick = { controller.deleteRecord(rec) { pendingDelete = null } }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } },
        )
    }
    exportTarget?.let { (rec, model) ->
        ExportDialog(controller, rec, model, onDismiss = { exportTarget = null })
    }
    conflict?.let { (rec, _) ->
        val nativeProvider = controller.nativeSettings?.let { NativeBridge.findNativeProvider(it, rec) }
        val nativeKey = (nativeProvider as? me.rerere.ai.provider.ProviderSetting.ApiKey)?.apiKey.orEmpty()
        AlertDialog(
            onDismissRequest = { conflict = null },
            title = { Text("Native chat key differs") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Vault key: ${rec.maskedKey()}")
                    Text("Chat key: ${maskSecret(nativeKey)}")
                    Text("Choose which key to keep. Both are stored for the same linked provider.")
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        controller.saveRecord(rec, false) { conflict = null }
                        conflict = null
                    }) { Text("Use vault key in chat") }
                    TextButton(onClick = {
                        val updated = rec.copy(apiKey = nativeKey)
                        controller.saveRecord(updated, false) { conflict = null }
                        conflict = null
                    }, enabled = nativeKey.isNotBlank()) { Text("Import chat key") }
                }
            },
            dismissButton = { TextButton(onClick = { conflict = null }) { Text("Keep both") } },
        )
    }
}

private fun nativeDiffers(controller: PixController, record: CredentialRecord): Boolean {
    val settings = controller.nativeSettings ?: return false
    val provider = NativeBridge.findNativeProvider(settings, record) as? me.rerere.ai.provider.ProviderSetting.ApiKey ?: return false
    return provider.apiKey != record.apiKey || provider.name != record.label.ifBlank { record.provider }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VaultCard(
    controller: PixController,
    record: CredentialRecord,
    onEdit: () -> Unit,
    onRotate: () -> Unit,
    onDelete: () -> Unit,
    onExport: (String) -> Unit,
    nativeDiffers: Boolean,
    onResolve: () -> Unit,
) {
    var expanded by rememberSaveable(record.id) { mutableStateOf(false) }
    val d = parseDetails(record.details)
    val statusColor = when (healthColorKey(d.statusKind)) {
        "ok" -> OkGreen
        "warn" -> WarnAmber
        "error" -> ErrorRed
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    PixCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Dot(providerColor(record.provider), 12.dp)
                Column(Modifier.weight(1f)) {
                    Text(record.label.ifBlank { record.provider }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(record.provider + (if (record.email.isNotBlank()) " · ${record.email}" else "") + (if (record.plan.isNotBlank()) " · ${record.plan}" else ""), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { controller.toggleCredentialFavorite(record) }) { Text(if (record.favorite) "★" else "☆", modifier = Modifier.semantics { contentDescription = "Favorite ${record.provider}" }) }
                Switch(checked = record.enabled, onCheckedChange = { controller.toggleEnabled(record) })
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(record.maskedKey(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                if (record.pinned) Badge("Pinned", BlueAccent)
                if (record.linkedProviderId.isNotBlank()) Badge("Linked to chat", OkGreen)
                if (d.importedFrom.isNotBlank()) Badge("Imported · ${d.importedFrom}", BlueAccent)
            }
            ChipRow {
                if (record.expiry.isNotBlank()) Badge("Expires ${record.expiry}", WarnAmber)
                else Badge("No expiry", MaterialTheme.colorScheme.onSurfaceVariant)
                if (d.models.isNotEmpty()) Badge("${d.models.size} models", BlueAccent)
                if (d.quotas.isNotEmpty()) Badge("${d.quotas.size} quota value(s)", PurpleAccent)
                d.status.takeIf { it.isNotBlank() }?.let { Badge(healthLabel(d.statusKind), statusColor) }
                if (record.poolId.isNotBlank()) Badge("Shared pool", OrangeAccent)
            }
            if (d.status.isNotBlank() || d.checkedAt > 0) {
                Text("${healthLabel(d.statusKind)} · ${formatTimestamp(d.checkedAt)}" + (if (d.refreshError.isNotBlank()) " · ${d.refreshError}" else ""), style = MaterialTheme.typography.labelSmall, color = statusColor)
            }
            if (d.live.isNotBlank()) Text("Live at last refresh · ${d.live.take(160)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (nativeDiffers) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Native chat key differs", style = MaterialTheme.typography.labelSmall, color = WarnAmber, modifier = Modifier.weight(1f))
                    TextButton(onClick = onResolve) { Text("Resolve") }
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    controller.authenticateFresh("Copy API key") { controller.copyText(record.apiKey, sensitive = true, notice = "API key copied.") }
                }) { Text("Copy") }
                TextButton(onClick = { controller.refreshCredential(record, true) }) { Text(if (controller.refreshing) "Working…" else "Validate & discover") }
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Less" else "More") }
            }
            if (expanded) {
                capHeader("Details")
                InfoLine("API format", d.apiFormat)
                InfoLine("Base URL", (d.url.ifBlank { presets[record.provider].orEmpty() }).ifBlank { "(none)" })
                if (d.headers.isNotBlank()) InfoLine("Headers", maskHeaders(d.headers))
                if (record.dashboardUrl.isNotBlank()) InfoLine("Dashboard", record.dashboardUrl)
                if (record.tags.isNotBlank()) InfoLine("Tags", record.tags)
                if (record.agents.isNotBlank()) InfoLine("Connected agents", record.agents)
                if (record.notes.isNotBlank()) InfoLine("Notes", record.notes)
                InfoLine("Reminder days", d.reminders.joinToString(", "))
                InfoLine("Created", formatTimestamp(record.createdAt))
                InfoLine("Updated", formatTimestamp(record.updatedAt))
                val allModels = (d.models + record.modelIds.split(',', '\n').map { it.trim() }).filter { it.isNotBlank() }.distinct()
                if (allModels.isNotEmpty()) {
                    capHeader("Models (${allModels.size})")
                    allModels.take(12).forEach { id -> InfoLine(id, "Test / Export below") }
                    if (allModels.size > 12) Text("+${allModels.size - 12} more", style = MaterialTheme.typography.labelSmall)
                }
                if (d.quotas.isNotEmpty()) {
                    capHeader("Quotas and balances")
                    d.quotas.forEach { q ->
                        InfoLine(
                            "${q.period} ${q.unit}" + if (q.period == "rate") " (${q.rateWindow})" else "",
                            "limit ${q.limit?.let { fmtNumber(it) } ?: "unknown"} · used ${q.used?.let { fmtNumber(it) } ?: "unknown"} · remaining ${q.remaining?.let { fmtNumber(it) } ?: "unknown"} · ${q.currency.ifBlank { "" }} · ${q.source}",
                        )
                    }
                }
                if (d.rateLimits.isNotEmpty()) {
                    capHeader("Live rate limits")
                    d.rateLimits.take(8).forEach { rl -> InfoLine(rl.name, "${rl.value} · ${formatTimestamp(rl.timestamp)}") }
                }
                capHeader("Actions")
                ChipRow {
                    Button(onClick = {
                        val model = d.model.ifBlank { allModels.firstOrNull().orEmpty() }
                        controller.openPlayground(record, model)
                    }, enabled = record.enabled) { Text("Test in Playground") }
                    TextButton(onClick = { onExport(d.model.ifBlank { allModels.firstOrNull().orEmpty() }) }) { Text("Export") }
                    TextButton(onClick = onRotate) { Text("Rotate key") }
                    TextButton(onClick = onEdit) { Text("Edit") }
                    TextButton(onClick = { controller.toggleCredentialFavorite(record) }) { Text("Favorite") }
                    TextButton(onClick = onDelete) { Text("Delete", color = ErrorRed) }
                }
            }
        }
    }
}

@Composable
private fun capHeader(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VaultEditor(
    controller: PixController,
    original: CredentialRecord?,
    rotating: Boolean,
    onCancel: () -> Unit,
    onSave: (CredentialRecord) -> Unit,
) {
    val originalDetails = remember { original?.let { parseDetails(it.details) } ?: CredentialDetails() }
    var provider by rememberSaveable { mutableStateOf(original?.provider.orEmpty()) }
    var label by rememberSaveable { mutableStateOf(original?.label.orEmpty()) }
    var email by rememberSaveable { mutableStateOf(original?.email.orEmpty()) }
    var apiKey by rememberSaveable { mutableStateOf(if (rotating) "" else original?.apiKey.orEmpty()) }
    var apiFormat by rememberSaveable { mutableStateOf(original?.apiFormat?.takeIf { it.isNotBlank() } ?: originalDetails.apiFormat.ifBlank { "openai" }) }
    var baseUrl by rememberSaveable { mutableStateOf(originalDetails.url.ifBlank { presets[original?.provider].orEmpty() }) }
    var headers by rememberSaveable { mutableStateOf(originalDetails.headers) }
    var dashboardUrl by rememberSaveable { mutableStateOf(original?.dashboardUrl.orEmpty()) }
    var plan by rememberSaveable { mutableStateOf(original?.plan.orEmpty()) }
    var modelIds by rememberSaveable { mutableStateOf((originalDetails.models + original?.modelIds?.split(',', '\n')?.map { it.trim() }.orEmpty()).filter { it.isNotBlank() }.distinct().joinToString("\n")) }
    var preferredModel by rememberSaveable { mutableStateOf(originalDetails.model) }
    var tags by rememberSaveable { mutableStateOf(original?.tags.orEmpty()) }
    var notes by rememberSaveable { mutableStateOf(original?.notes.orEmpty()) }
    var agents by rememberSaveable { mutableStateOf(original?.agents.orEmpty()) }
    var expiry by rememberSaveable { mutableStateOf(original?.expiry.orEmpty()) }
    var reminders by rememberSaveable { mutableStateOf(originalDetails.reminders.joinToString(",")) }
    var poolId by rememberSaveable { mutableStateOf(original?.poolId.orEmpty()) }
    var favorite by rememberSaveable { mutableStateOf(original?.favorite ?: false) }
    var enabled by rememberSaveable { mutableStateOf(original?.enabled ?: true) }
    var pinned by rememberSaveable { mutableStateOf(original?.pinned ?: false) }
    val quotas = remember { mutableStateListOf<QuotaSpec>().apply { addAll(originalDetails.quotas) } }
    var error by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            if (rotating) "Rotate API key" else if (original == null) "Add API key" else "Edit API key",
            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
        )
        if (rotating) Text("Provider, label, notes, quotas, tags and connected agents are preserved. Health is reset and reminders are rescheduled.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Provider presets", style = MaterialTheme.typography.labelMedium)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { (name, endpoint) ->
                PillButton(name, provider == name, {
                    provider = name
                    if (endpoint.isNotBlank()) baseUrl = endpoint
                })
            }
        }
        OutlinedTextField(provider, { provider = it }, Modifier.fillMaxWidth(), label = { Text("Provider *") }, singleLine = true)
        OutlinedTextField(label, { label = it }, Modifier.fillMaxWidth(), label = { Text("Label") }, singleLine = true)
        OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Account email") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        OutlinedTextField(
            apiKey,
            { apiKey = it },
            Modifier.fillMaxWidth(),
            label = { Text(if (rotating) "Replacement API key *" else "API key *") },
            singleLine = true,
            visualTransformation = if (showKey) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
        )
        TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Hide key" else "Show key while editing") }
        Text("API format", style = MaterialTheme.typography.labelMedium)
        ChipRow {
            listOf("openai" to "OpenAI-compatible", "google" to "Google Gemini", "anthropic" to "Anthropic").forEach { (key, title) ->
                PillButton(title, apiFormat == key, { apiFormat = key })
            }
        }
        OutlinedTextField(baseUrl, { baseUrl = it }, Modifier.fillMaxWidth(), label = { Text("HTTPS base URL" + if (apiFormat == "openai") " *" else "") }, singleLine = true)
        OutlinedTextField(headers, { headers = it }, Modifier.fillMaxWidth(), label = { Text("Custom headers · Name: value per line (masked)") }, visualTransformation = PasswordVisualTransformation())
        OutlinedTextField(dashboardUrl, { dashboardUrl = it }, Modifier.fillMaxWidth(), label = { Text("Dashboard link (HTTPS)") }, singleLine = true)
        OutlinedTextField(plan, { plan = it }, Modifier.fillMaxWidth(), label = { Text("Plan") }, singleLine = true)
        OutlinedTextField(modelIds, { modelIds = it }, Modifier.fillMaxWidth(), label = { Text("Model IDs (one per line or comma)") })
        OutlinedTextField(preferredModel, { preferredModel = it }, Modifier.fillMaxWidth(), label = { Text("Preferred model ID") }, singleLine = true)
        OutlinedTextField(tags, { tags = it }, Modifier.fillMaxWidth(), label = { Text("Tags") }, singleLine = true)
        OutlinedTextField(agents, { agents = it }, Modifier.fillMaxWidth(), label = { Text("Connected agents") }, singleLine = true)
        OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text("Notes") })
        OutlinedTextField(expiry, { expiry = it }, Modifier.fillMaxWidth(), label = { Text("Expiry date (YYYY-MM-DD, optional)") }, singleLine = true)
        OutlinedTextField(reminders, { reminders = it }, Modifier.fillMaxWidth(), label = { Text("Reminder days before expiry (comma separated)") }, singleLine = true)
        OutlinedTextField(poolId, { poolId = it }, Modifier.fillMaxWidth(), label = { Text("Shared pool ID (optional · counted once across keys)") }, singleLine = true)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("Favorite"); Switch(favorite, { favorite = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("Enabled"); Switch(enabled, { enabled = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("Pinned"); Switch(pinned, { pinned = it })
        }

        HorizontalDivider()
        Text("Quotas and balances", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text("Values are marked Manual unless a key refresh reports live or published data. Missing values stay unknown.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        quotas.forEachIndexed { index, q ->
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("${q.period} ${q.unit}" + if (q.period == "rate") " · ${q.rateWindow}" else "", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { quotas.removeAt(index) }) { Text("Remove") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NumField("Limit", q.limit, Modifier.weight(1f)) { quotas[index] = q.copy(limit = it) }
                    NumField("Used", q.used, Modifier.weight(1f)) { quotas[index] = q.copy(used = it) }
                    NumField("Remaining", q.remaining, Modifier.weight(1f)) { quotas[index] = q.copy(remaining = it) }
                }
                if (q.unit == "currency") {
                    OutlinedTextField(q.currency, { quotas[index] = q.copy(currency = it.uppercase().take(6)) }, Modifier.fillMaxWidth(), label = { Text("Currency (e.g. USD)") }, singleLine = true)
                }
                ChipRow {
                    listOf("manual" to "Manual", "published" to "Published").forEach { (src, title) ->
                        PillButton(title, q.source.lowercase() == src, { quotas[index] = q.copy(source = src) })
                    }
                }
            }
        }
        ChipRow {
            TextButton(onClick = { quotas.add(QuotaSpec(unit = "tokens", period = "daily", source = "manual")) }) { Text("+ Daily tokens") }
            TextButton(onClick = { quotas.add(QuotaSpec(unit = "tokens", period = "weekly", source = "manual")) }) { Text("+ Weekly tokens") }
            TextButton(onClick = { quotas.add(QuotaSpec(unit = "tokens", period = "monthly", source = "manual")) }) { Text("+ Monthly tokens") }
            TextButton(onClick = { quotas.add(QuotaSpec(unit = "currency", period = "balance", currency = "USD", source = "manual")) }) { Text("+ Currency balance") }
            TextButton(onClick = { quotas.add(QuotaSpec(unit = "requests", period = "rate", rateWindow = "rpm", source = "manual")) }) { Text("+ Rate limit") }
        }

        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        Button(
            modifier = Modifier.fillMaxWidth(),
            enabled = !controller.busy,
            onClick = {
                error = when {
                    provider.isBlank() -> "Provider is required."
                    apiKey.isBlank() -> if (rotating) "Enter a replacement key." else "API key is required."
                    apiFormat == "openai" && !isValidHttpsUrl(baseUrl) -> "Enter an HTTPS base URL without credentials or query."
                    baseUrl.isNotBlank() && apiFormat != "openai" && !isValidHttpsUrl(baseUrl) -> "Base URL must be HTTPS."
                    dashboardUrl.isNotBlank() && !dashboardUrl.trim().startsWith("https://", true) -> "Dashboard link must use HTTPS."
                    expiry.isNotBlank() && runCatching { java.time.LocalDate.parse(expiry.trim()) }.isFailure -> "Enter a valid YYYY-MM-DD expiry date."
                    parseReminderOffsets(reminders).isEmpty() -> "Enter at least one reminder day (0-3650)."
                    headers.isNotBlank() && parseCustomHeaders(headers).size < headers.lines().count { it.isNotBlank() } -> "Headers must be Name: value lines. Authorization/Host headers are blocked."
                    else -> ""
                }
                if (error.isEmpty()) {
                    val keptModels = originalDetails.models
                    val enteredModels = modelIds.split(',', '\n').map { it.trim() }.filter { it.isNotBlank() }.distinct()
                    val combinedModels = (keptModels + enteredModels).distinct()
                    val newDetails = originalDetails.copy(
                        url = baseUrl.trim().trimEnd('/'),
                        headers = headers,
                        apiFormat = apiFormat,
                        model = preferredModel.trim().ifBlank { combinedModels.firstOrNull().orEmpty() },
                        models = combinedModels,
                        quotas = quotas.toList(),
                        reminders = parseReminderOffsets(reminders),
                    )
                    onSave(
                        CredentialRecord(
                            id = original?.id ?: java.util.UUID.randomUUID().toString(),
                            provider = provider.trim(),
                            label = label.trim(),
                            apiKey = apiKey.trim(),
                            tags = tags.trim(),
                            notes = notes,
                            agents = agents.trim(),
                            expiry = expiry.trim(),
                            details = newDetails.encode(),
                            email = email.trim(),
                            apiFormat = apiFormat,
                            dashboardUrl = dashboardUrl.trim(),
                            plan = plan.trim(),
                            modelIds = combinedModels.joinToString("\n"),
                            favorite = favorite,
                            enabled = enabled,
                            pinned = pinned,
                            createdAt = original?.createdAt ?: 0L,
                            updatedAt = System.currentTimeMillis(),
                            linkedProviderId = original?.linkedProviderId.orEmpty(),
                            poolId = poolId.trim(),
                        )
                    )
                }
            },
        ) { Text(if (rotating) "Replace saved key" else "Save key") }
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun NumField(label: String, value: Double?, modifier: Modifier = Modifier, onChange: (Double?) -> Unit) {
    var text by remember(value) { mutableStateOf(value?.let { if (it == Math.floor(it)) it.toLong().toString() else it.toString() } ?: "") }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; onChange(it.trim().toDoubleOrNull()) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}

// --------------------------- Export dialog ---------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportDialog(controller: PixController, record: CredentialRecord, defaultModel: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val details = remember(record) { parseDetails(record.details) }
    var format by remember { mutableStateOf("env") }
    var model by remember { mutableStateOf(defaultModel.ifBlank { details.model.ifBlank { details.models.firstOrNull().orEmpty() } }) }
    var confirmPlain by remember { mutableStateOf(false) }
    var pendingFile by remember { mutableStateOf<Pair<String, String>?>(null) } // filename/content
    val preset = EXPORT_PRESETS.firstOrNull { it.format == format } ?: EXPORT_PRESETS.first()
    val preview = remember(format, record, details, model) { buildExport(format, record, details, model, includeSecret = false) }
    val createFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val pending = pendingFile
        pendingFile = null
        if (uri != null && pending != null) {
            scope.launch {
                val ok = runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(pending.second.toByteArray(Charsets.UTF_8)) }
                    }
                }.isSuccess
                controller.message = if (ok) "Configuration exported to file." else "Could not write the export file."
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export configuration") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${record.label.ifBlank { record.provider }} · ${record.provider} · key ${record.maskedKey()}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChipRow {
                    EXPORT_PRESETS.forEach { p ->
                        PillButton(p.title, format == p.format, { format = p.format })
                    }
                }
                Text("${preset.title} · ${preset.file} · schema checked ${preset.verifiedOn}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                Text(preset.schemaNote, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(model, { model = it }, label = { Text("Model ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Masked preview (placeholder key)", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)).padding(10.dp)) {
                    Text(preview.take(1500) + if (preview.length > 1500) "\n…" else "", style = MaterialTheme.typography.bodySmall)
                }
                Text("Plaintext exports include the real key. Never share them. Clipboard content is marked sensitive and clears after 30 seconds when Android allows.", style = MaterialTheme.typography.labelSmall, color = WarnAmber)
            }
        },
        confirmButton = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { controller.copyText(preview, sensitive = false, notice = "Placeholder configuration copied.") }) { Text("Copy placeholder") }
                    TextButton(onClick = { confirmPlain = true }) { Text("Copy with key…") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        pendingFile = preset.file to preview
                        createFile.launch(preset.file)
                    }) { Text("Save placeholder file") }
                    TextButton(onClick = { confirmPlain = true }) { Text("Save with key…") }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        },
    )
    if (confirmPlain) {
        AlertDialog(
            onDismissRequest = { confirmPlain = false },
            title = { Text("Export plaintext secret?") },
            text = { Text("The export will contain the full API key for ${record.provider}. Fresh authentication is required. Delete the file or clear the clipboard after use.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmPlain = false
                    controller.authenticateFresh("Export plaintext key") {
                        val plain = buildExport(format, record, details, model, includeSecret = true)
                        controller.copyText(plain, sensitive = true, notice = "Plaintext configuration copied.")
                    }
                }) { Text("Confirm") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        confirmPlain = false
                        controller.authenticateFresh("Export plaintext key to file") {
                            val plain = buildExport(format, record, details, model, includeSecret = true)
                            pendingFile = preset.file to plain
                            createFile.launch(preset.file)
                        }
                    }) { Text("Save file") }
                    TextButton(onClick = { confirmPlain = false }) { Text("Cancel") }
                }
            },
        )
    }
}
