package com.pixelgig.pixkey

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.ZoneId

private fun sourceLabel(source: String): String = when (source.lowercase()) {
    "live" -> "Live"
    "published" -> "Published"
    "manual" -> "Manual"
    "measured" -> "Measured"
    "unavailable" -> "Unavailable"
    else -> source.replaceFirstChar { it.uppercase() }
}

private fun sourceColor(source: String): Color = when (source.lowercase()) {
    "live" -> OkGreen
    "published" -> BlueAccent
    "manual" -> PurpleAccent
    "measured" -> OrangeAccent
    else -> WarnAmber
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(controller: PixController) {
    val prefs = controller.prefs
    val detailsMap = remember(controller.records) { controller.records.associate { it.id to parseDetails(it.details) } }
    val metrics = prefs.metricsSnapshot()
    val rows = remember(controller.records, controller.usage, prefs.favorites, prefs.pinned, controller.uiTick) {
        buildModelRows(controller.records, { detailsMap[it.id] ?: CredentialDetails() }, prefs.favorites, prefs.pinned, controller.usage)
    }
    var window by rememberSaveable { mutableStateOf(prefs.budgetWindow) }
    var search by rememberSaveable { mutableStateOf("") }
    var alertsOpen by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    val summary = remember(controller.records, controller.usage, window, controller.uiTick, now / 60_000) {
        computeBudget(
            BudgetWindow.valueOf(window.uppercase()),
            controller.records,
            { detailsMap[it.id] ?: CredentialDetails() },
            controller.usage,
            now,
            ZoneId.systemDefault(),
            prefs.quotaAlertPercent.toDouble(),
        )
    }
    val visibleSections = remember(prefs.sectionsOrder, prefs.sectionsHidden, controller.uiTick) {
        val hidden = prefs.sectionsHidden.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val order = prefs.sectionsOrder.split(',').map { it.trim() }.filter { it.isNotBlank() }
        (order + AppPrefs.DEFAULT_SECTIONS.filter { it !in order }).filter { it !in hidden }
    }
    var expandedBudget by rememberSaveable { mutableStateOf(false) }
    var expandedBreakdown by rememberSaveable { mutableStateOf(false) }
    val filterState = ModelFilterStateHolder.state
    val filteredModels = remember(rows, filterState, search, prefs.customModelOrder, metrics, controller.uiTick, detailsMap) {
        val base = filterModels(rows, filterState.filter.copy(query = search))
        sortModelRows(base, filterState.sort, prefs.customModelOrder, metrics, detailsMap)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("header") {
            DashboardHeader(
                controller = controller,
                summary = summary,
                rows = rows,
                onAlerts = { alertsOpen = true },
            )
        }
        if (controller.offline) {
            item("offlineBanner") {
                PixCard { Text("Offline · showing cached data from ${formatTimestamp(controller.lastUpdate)}. Quotas and models are not refreshed.", color = WarnAmber) }
            }
        }
        if (controller.errors.isNotEmpty()) {
            item("errorBanner") {
                PixCard {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Refresh issues", style = MaterialTheme.typography.titleSmall, color = ErrorRed)
                        controller.errors.take(4).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                        if (controller.errors.size > 4) Text("+${controller.errors.size - 4} more", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        if (controller.refreshing && rows.isEmpty() && controller.records.isNotEmpty()) {
            item("loading") { PixCard { Text("Refreshing model lists and quotas…") } }
        }

        for (section in visibleSections) {
            when (section) {
                "budgets" -> {
                    item("budgets") {
                        BudgetSection(
                            controller = controller,
                            summary = summary,
                            window = window,
                            onWindow = { window = it; prefs.budgetWindow = it },
                            expanded = expandedBudget,
                            onExpand = { expandedBudget = !expandedBudget },
                            expandedBreakdown = expandedBreakdown,
                            onExpandBreakdown = { expandedBreakdown = !expandedBreakdown },
                        )
                    }
                    if (controller.records.isNotEmpty()) {
                        item("providersOverview") {
                            ProvidersOverviewSection(
                                controller = controller,
                                detailsMap = detailsMap,
                                summary = summary,
                            )
                        }
                    }
                }
                "routing" -> item("routing") {
                    RoutingSection(controller, rows, metrics)
                }
                "alerts" -> item("alerts") {
                    AlertsSection(controller, summary, onOpen = { alertsOpen = true })
                }
                "usage" -> item("usage") {
                    UsageSection(controller, summary)
                }
                "models" -> {
                    item("modelsHeader") {
                        ModelSectionHeader(controller, rows, detailsMap, search, onSearch = { search = it }, metrics = metrics)
                    }
                    // Model list handled below to keep LazyColumn items stable.
                }
            }
        }

        if ("models" in visibleSections) {
            val filtered = filteredModels
            if (filtered.isEmpty()) {
                item("modelsEmpty") {
                    if (controller.records.isEmpty()) {
                        EmptyState(
                            title = "No keys yet",
                            detail = "Add a provider key in Vault. After a refresh, its models, rates and quotas appear here.",
                        )
                    } else {
                        EmptyState(
                            title = if (rows.isEmpty()) "No models loaded" else "No models match these filters",
                            detail = if (rows.isEmpty()) "Tap Refresh to fetch free model lists from your enabled keys." else "Clear a filter or search for another model ID.",
                        )
                    }
                }
            } else if (filterState.view == "table") {
                item("tableHeader") {
                    TableHeader()
                }
                items(filtered, key = { it.meta.id }) { row ->
                    TableModelRow(controller, row, metrics)
                }
            } else {
                items(filtered, key = { it.meta.id }) { row ->
                    if (filterState.view == "compact") CompactModelRow(controller, row, detailsMap, metrics)
                    else FullModelCard(controller, row, detailsMap, metrics)
                }
            }
        }
    }

    if (alertsOpen) {
        AlertDialog(
            onDismissRequest = { alertsOpen = false },
            title = { Text("Alerts") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val all = summary.alerts + controller.errors
                    if (all.isEmpty()) Text("No low-quota, expiry or refresh alerts.")
                    all.distinct().forEach { Text("• $it") }
                    Text("Threshold: ${prefs.quotaAlertPercent.toInt()}% used. Change it in Settings › Dashboard.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = { alertsOpen = false }) { Text("Close") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DashboardHeader(
    controller: PixController,
    summary: BudgetSummary,
    rows: List<ModelRow>,
    onAlerts: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            "Dashboard",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
        )
        if (summary.alerts.isNotEmpty()) {
            TextButton(onClick = onAlerts) {
                Badge("${summary.alerts.size} alerts", WarnAmber)
            }
        }
    }
}

@Composable
private fun ProvidersOverviewSection(
    controller: PixController,
    detailsMap: Map<String, CredentialDetails>,
    summary: BudgetSummary,
) {
    val grouped = remember(controller.records, detailsMap) {
        controller.records
            .groupBy { it.provider.ifBlank { "Provider" } }
            .entries
            .map { (providerName, creds) ->
                val modelCount = creds.flatMap { rec ->
                    val d = detailsMap[rec.id]
                    (d?.models.orEmpty() + rec.modelIds.split(',', '\n').map { it.trim() })
                        .filter { it.isNotBlank() }
                }.distinct().size
                val anyHealthy = creds.any { detailsMap[it.id]?.statusKind == "ok" }
                val anyIssue = creds.any {
                    val k = detailsMap[it.id]?.statusKind.orEmpty()
                    k == "rejected" || k == "denied" || k == "outage" || k == "throttled"
                }
                val anyEnabled = creds.any { it.enabled }
                val color = providerColor(providerName)
                val line = summary.lines.firstOrNull { it.provider.equals(providerName, ignoreCase = true) }
                val rightText = when {
                    line?.remaining != null -> "${fmtNumber(line.remaining)} left"
                    !anyEnabled -> "Disabled"
                    anyIssue -> "Check key"
                    anyHealthy -> "Healthy"
                    else -> "${creds.size} key${if (creds.size == 1) "" else "s"}"
                }
                val rightColor = when {
                    line?.remaining != null && line.remaining <= 0 -> ErrorRed
                    anyIssue -> WarnAmber
                    line?.remaining != null -> color
                    anyHealthy -> OkGreen
                    else -> null
                }
                Triple(providerName, modelCount, Triple(color, rightText, rightColor))
            }
            .sortedByDescending { it.second }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Providers", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            TextButton(onClick = { controller.requestedTab = "Vault" }) {
                Text("Manage", style = MaterialTheme.typography.labelLarge)
            }
        }
        grouped.forEachIndexed { idx, (providerName, modelCount, visual) ->
            val (color, rightText, rightColor) = visual
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { controller.requestedTab = "Vault" }
                    .padding(vertical = 10.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = providerName.take(1).uppercase(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = color,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        providerName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "$modelCount model${if (modelCount == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    rightText,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = rightColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (idx < grouped.lastIndex) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BudgetSection(
    controller: PixController,
    summary: BudgetSummary,
    window: String,
    onWindow: (String) -> Unit,
    expanded: Boolean,
    onExpand: () -> Unit,
    expandedBreakdown: Boolean,
    onExpandBreakdown: () -> Unit,
) {
    val now = System.currentTimeMillis()
    var windowMenuOpen by remember { mutableStateOf(false) }
    val activeWindow = BudgetWindow.entries.firstOrNull { it.key.equals(window, true) } ?: BudgetWindow.DAILY
    PixCard {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Token budget", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Box {
                    TextButton(onClick = { windowMenuOpen = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text(
                            "${activeWindow.label} ▾",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DropdownMenu(expanded = windowMenuOpen, onDismissRequest = { windowMenuOpen = false }) {
                        BudgetWindow.entries.forEach { w ->
                            DropdownMenuItem(
                                text = { Text(w.label) },
                                onClick = {
                                    windowMenuOpen = false
                                    onWindow(w.key)
                                },
                            )
                        }
                    }
                }
            }
            val tokens = summary.units.firstOrNull { it.unit == "tokens" } ?: summary.units.firstOrNull()
            if (tokens == null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            fmtNumber(summary.measuredTokens.toDouble()),
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "tokens used",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 5.dp),
                        )
                    }
                    Text(
                        "Add quotas in Vault or refresh a key to track limits.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                val remaining = tokens.remaining
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (remaining != null) fmtNumber(remaining) else fmtNumber(tokens.used ?: 0.0),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = if (remaining != null && remaining <= 0) ErrorRed else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        if (remaining != null) "/ ${formatTokens(tokens.total)} left" else "used",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 5.dp),
                    )
                }
                val segs = summary.segments.map { providerColor(it.provider) to it.fraction }
                SegmentedBudgetBar(segments = segs)
                if (summary.segments.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        summary.segments.forEach { seg ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Dot(providerColor(seg.provider))
                                Text(seg.provider, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                if (tokens != null) {
                    Text(
                        "Used ${formatTokens(tokens.used)} of ${formatTokens(tokens.total)} · ${formatPercent(tokens.percentUsed)} · resets ${formatCountdown(summary.resetsAt - now)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "Coverage: ${summary.knownCount} known · ${summary.unknownCount} unknown of ${summary.poolCount} pool(s).",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (summary.unknownCount > 0) WarnAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                summary.currencyBalances.forEach { bal ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("${bal.label} · ${bal.currency} balance", style = MaterialTheme.typography.bodyMedium)
                            Text("${sourceLabel(bal.source)} · ${formatTimestamp(bal.updatedAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(fmtMoney(bal.amount, bal.currency), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
                Text(
                    "Measured app usage: ${fmtNumber(summary.measuredTokens.toDouble())} tokens in this window",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                for (line in summary.lines) {
                    Column(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Dot(providerColor(line.provider))
                            Text(line.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Badge(sourceLabel(line.source), sourceColor(line.source))
                        }
                        Text(
                            "${line.unit}: used ${formatTokens(line.used)} · total ${formatTokens(line.total)} · remaining ${formatTokens(line.remaining)} · ${formatPercent(line.percentUsed)}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "Updated ${formatTimestamp(line.updatedAt)}" + (if (line.shared) " · shared pool counted once" else "") + (if (line.measuredTokens > 0) " · app measured ${fmtNumber(line.measuredTokens.toDouble())} tokens" else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (line.note.isNotBlank()) Text(line.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                TextButton(onClick = onExpandBreakdown) { Text(if (expandedBreakdown) "Hide model breakdown" else "Model breakdown") }
                if (expandedBreakdown) {
                    if (summary.modelBreakdown.isEmpty()) Text("No measured model usage in this window.", style = MaterialTheme.typography.bodySmall)
                    summary.modelBreakdown.take(20).forEach { m ->
                        InfoLine(m.model, "${fmtNumber(m.tokens.toDouble())} tokens · ${m.provider}")
                    }
                }
            }
            if (summary.alerts.isNotEmpty()) {
                Text("Low-quota / expiry alerts", style = MaterialTheme.typography.titleSmall, color = WarnAmber)
                summary.alerts.take(4).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoutingSection(controller: PixController, rows: List<ModelRow>, metrics: Map<String, LocalMetricAgg>) {
    val prefs = controller.prefs
    var routing by remember(controller.uiTick) { mutableStateOf(prefs.routing) }
    val decision = remember(rows, routing, metrics, prefs.selectedModel, controller.uiTick) {
        chooseRoute(rows, metrics, routing, prefs.selectedModel.takeIf { it.isNotBlank() })
    }
    val modes = listOf("manual" to "Manual", "balanced" to "Balanced", "smartest" to "Smartest", "fastest" to "Fastest", "reliable" to "Most reliable", "custom" to "Custom")
    PixCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Routing strategy", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Pick how Playground chooses one model. It never sends a prompt to extra providers and has no side-by-side comparison.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ChipRow {
                modes.forEach { (key, label) ->
                    PillButton(label, routing.mode == key, {
                        routing = routing.copy(mode = key)
                        prefs.routing = routing
                        controller.bump()
                    })
                }
            }
            if (routing.mode == "custom" || routing.mode == "balanced") {
                Text("Weights (missing metrics are excluded, never zero):", style = MaterialTheme.typography.labelMedium)
                WeightSlider("Reliability", routing.wReliability) { routing = routing.copy(wReliability = it); prefs.routing = routing; controller.bump() }
                WeightSlider("Speed", routing.wSpeed) { routing = routing.copy(wSpeed = it); prefs.routing = routing; controller.bump() }
                WeightSlider("Intelligence", routing.wIntelligence) { routing = routing.copy(wIntelligence = it); prefs.routing = routing; controller.bump() }
            }
            var costText by remember(routing.costLimitPerMillion) { mutableStateOf(routing.costLimitPerMillion?.toString() ?: "") }
            OutlinedTextField(
                value = costText,
                onValueChange = {
                    costText = it
                    routing = routing.copy(costLimitPerMillion = it.trim().toDoubleOrNull())
                    prefs.routing = routing
                    controller.bump()
                },
                label = { Text("Cost limit per 1M tokens (USD, optional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(12.dp)) {
                Text("Chosen route", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(decision.modelId ?: "No model available", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(decision.provider?.let { "Provider: $it" } ?: "", style = MaterialTheme.typography.bodySmall)
                if (decision.reason.isNotBlank()) Text(decision.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (prefs.pinned.isNotEmpty() || prefs.customModelOrder.isNotEmpty()) {
                TextButton(onClick = {
                    routing = routing.copy(order = if (routing.order.isEmpty()) prefs.customModelOrder else emptyList())
                    prefs.routing = routing
                    controller.bump()
                }) {
                    Text(if (routing.order.isEmpty()) "Use drag order for routing" else "Use default manual order")
                }
            }
            Button(onClick = { controller.openRoutedPlayground() }, enabled = decision.modelId != null, modifier = Modifier.fillMaxWidth()) {
                Text("Open chosen model in Playground")
            }
            Text("Scores update only from opt-in local Playground metrics. Reliability, speed and intelligence stay unknown until samples exist.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun WeightSlider(label: String, value: Double, onChange: (Double) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(92.dp))
        Slider(value = value.toFloat(), onValueChange = { onChange(it.toDouble()) }, valueRange = 0f..1f, modifier = Modifier.weight(1f))
        Text("%.2f".format(value), style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(36.dp))
    }
}

@Composable
private fun AlertsSection(controller: PixController, summary: BudgetSummary, onOpen: () -> Unit) {
    val items = (summary.alerts + controller.errors).distinct()
    PixCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Alerts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onOpen) { Text("Details") }
            }
            if (items.isEmpty()) {
                Text("No low-quota, expiry or health alerts right now.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                items.take(5).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                if (items.size > 5) Text("+${items.size - 5} more", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun UsageSection(controller: PixController, summary: BudgetSummary) {
    val prefs = controller.prefs
    PixCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Usage", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Badge(if (prefs.localMetrics) "Local metrics on" else "Local metrics off", if (prefs.localMetrics) OkGreen else WarnAmber)
            }
            Text(
                "Measured app usage (${summary.window.label.lowercase()} window): ${fmtNumber(summary.measuredTokens.toDouble())} tokens from ${controller.usage.size} recorded request(s).",
                style = MaterialTheme.typography.bodySmall,
            )
            if (summary.measuredByProvider.isNotEmpty()) {
                summary.measuredByProvider.entries.sortedByDescending { it.value }.take(6).forEach { (provider, tokens) ->
                    InfoLine(provider, "${fmtNumber(tokens.toDouble())} tokens")
                }
            } else {
                Text("No measured app usage yet. Native chat usage is imported when the vault opens.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Account-wide provider balances are separate from measured app usage. Data sources are marked Live, Published, Manual or Unavailable.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// --------------------------- Model section ---------------------------

data class ModelFilterState(
    val filter: ModelFilter,
    val sort: ModelSort,
    val view: String,
)

object ModelFilterStateHolder {
    var state by mutableStateOf(ModelFilterState(ModelFilter(), ModelSort.DRAG_ORDER, "cards"))
    fun resetFor(controller: PixController) {
        state = ModelFilterState(ModelFilter(), ModelSort.DRAG_ORDER, controller.prefs.dashboardView)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelSectionHeader(
    controller: PixController,
    rows: List<ModelRow>,
    detailsMap: Map<String, CredentialDetails>,
    search: String,
    onSearch: (String) -> Unit,
    metrics: Map<String, LocalMetricAgg>,
) {
    val prefs = controller.prefs
    if (ModelFilterStateHolder.state.view != prefs.dashboardView) {
        ModelFilterStateHolder.state = ModelFilterStateHolder.state.copy(view = prefs.dashboardView)
    }
    val state = ModelFilterStateHolder.state
    fun update(newState: ModelFilterState) { ModelFilterStateHolder.state = newState }
    val providers = remember(rows, controller.uiTick) { rows.flatMap { it.offers.map { o -> o.provider } }.distinct().sorted() }
    var sortMenu by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Models (${rows.size})") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf("compact" to "Compact", "cards" to "Cards", "table" to "Table").forEach { (key, label) ->
                    PillButton(label, state.view == key, {
                        prefs.dashboardView = key
                        update(state.copy(view = key))
                        controller.bump()
                    })
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f)) {
                OutlinedButton(onClick = { sortMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Sort: ${state.sort.label}")
                }
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    ModelSort.entries.forEach { sort ->
                        DropdownMenuItem(text = { Text(sort.label) }, onClick = {
                            sortMenu = false
                            update(state.copy(sort = sort))
                        })
                    }
                }
            }
            if (state.filter != ModelFilter()) {
                TextButton(onClick = { update(state.copy(filter = ModelFilter())) }) { Text("Clear filters") }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("All providers", state.filter.provider == null, { update(state.copy(filter = state.filter.copy(provider = null))) })
            providers.forEach { p ->
                PillButton(p, state.filter.provider == p, { update(state.copy(filter = state.filter.copy(provider = if (state.filter.provider == p) null else p))) })
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val categories = listOf(null to "All categories") + listOf("chat" to "Chat", "image" to "Image", "video" to "Video", "audio" to "Audio", "embeddings" to "Embeddings", "search" to "Search")
            categories.forEach { (cat, label) ->
                PillButton(label, state.filter.category == cat, { update(state.copy(filter = state.filter.copy(category = cat))) })
            }
        }
        ChipRow {
            PillButton("★ Favorites", state.filter.favoritesOnly, { update(state.copy(filter = state.filter.copy(favoritesOnly = !state.filter.favoritesOnly))) })
            PillButton("Free", state.filter.freeOnly, { update(state.copy(filter = state.filter.copy(freeOnly = !state.filter.freeOnly, paidOnly = false))) })
            PillButton("Paid", state.filter.paidOnly, { update(state.copy(filter = state.filter.copy(paidOnly = !state.filter.paidOnly, freeOnly = false))) })
            PillButton("Vision", state.filter.vision, { update(state.copy(filter = state.filter.copy(vision = !state.filter.vision))) })
            PillButton("Tools", state.filter.tools, { update(state.copy(filter = state.filter.copy(tools = !state.filter.tools))) })
            PillButton("Reasoning", state.filter.reasoning, { update(state.copy(filter = state.filter.copy(reasoning = !state.filter.reasoning))) })
            PillButton("Coding", state.filter.coding, { update(state.copy(filter = state.filter.copy(coding = !state.filter.coding))) })
            PillButton("Quota known", state.filter.quotaKnownOnly, { update(state.copy(filter = state.filter.copy(quotaKnownOnly = !state.filter.quotaKnownOnly))) })
            CONTEXT_THRESHOLDS.forEach { (min, label) ->
                PillButton(label, state.filter.minContext == min, {
                    update(state.copy(filter = state.filter.copy(minContext = if (state.filter.minContext == min) null else min)))
                })
            }
        }
        if (search.isNotBlank()) {
            Text("Search: \"$search\"", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun sortModelRows(
    rows: List<ModelRow>,
    sort: ModelSort,
    order: List<String>,
    metrics: Map<String, LocalMetricAgg>,
    detailsMap: Map<String, CredentialDetails>,
): List<ModelRow> {
    fun remainingQuota(row: ModelRow): Double? {
        val quotas = row.offers.flatMap { detailsMap[it.credentialId]?.quotas.orEmpty() }
        val remaining = quotas.mapNotNull { q ->
            q.remaining ?: if (q.limit != null && q.used != null) q.limit - q.used else null
        }.filter { it >= 0 }
        return remaining.minOrNull()
    }
    val pinnedFirst = rows.sortedByDescending { if (it.pinned) 1 else 0 }
    return when (sort) {
        ModelSort.DRAG_ORDER -> pinnedFirst.sortedWith(compareBy({ if (it.favorite) 0 else 1 }, { order.indexOf(it.meta.id).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.meta.id }))
        ModelSort.CONTEXT -> pinnedFirst.sortedWith(compareBy({ it.meta.contextLength == null }, { -(it.meta.contextLength ?: 0) }, { it.meta.id }))
        ModelSort.RECENT_USE -> pinnedFirst.sortedWith(compareBy({ it.lastUsedAt <= 0 }, { -it.lastUsedAt }, { it.meta.id }))
        ModelSort.REMAINING_QUOTA -> pinnedFirst.sortedWith(compareBy({ remainingQuota(it) == null }, { -(remainingQuota(it) ?: 0.0) }, { it.meta.id }))
        ModelSort.SPEED -> pinnedFirst.sortedWith(compareBy({ scoresFor(metrics[it.meta.id]).speed == null }, { -(scoresFor(metrics[it.meta.id]).speed ?: 0.0) }, { it.meta.id }))
        ModelSort.RELIABILITY -> pinnedFirst.sortedWith(compareBy({ scoresFor(metrics[it.meta.id]).reliability == null }, { -(scoresFor(metrics[it.meta.id]).reliability ?: 0.0) }, { it.meta.id }))
        ModelSort.INTELLIGENCE -> pinnedFirst.sortedWith(compareBy({ scoresFor(metrics[it.meta.id]).intelligence == null }, { -(scoresFor(metrics[it.meta.id]).intelligence ?: 0.0) }, { it.meta.id }))
    }
}

private fun balancedScore(row: ModelRow, metrics: Map<String, LocalMetricAgg>): Double? {
    val s = scoresFor(metrics[row.meta.id])
    val parts = listOfNotNull(
        s.reliability?.let { minOf(1.0, it / 100.0) },
        s.speed?.let { minOf(1.0, it / 200.0) },
        s.intelligence?.let { minOf(1.0, it / 100.0) },
    )
    if (parts.isEmpty()) return null
    return parts.average()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CapabilityBadges(row: ModelRow, showRateLimits: Boolean = true) {
    val meta = row.meta
    ChipRow {
        meta.contextLength?.let { Badge(fmtNumber(it.toDouble()) + " ctx", BlueAccent) }
        meta.category?.let { if (it != "chat") Badge(it, PurpleAccent) }
        meta.free?.let { Badge(if (it) "Free" else "Paid", if (it) OkGreen else MaterialTheme.colorScheme.onSurfaceVariant) }
        meta.vision?.let { if (it) Badge("Vision", TealAccent) }
        meta.tools?.let { if (it) Badge("Tools", PurpleAccent) }
        meta.reasoning?.let { if (it) Badge("Reasoning", OrangeAccent) }
        meta.coding?.let { if (it) Badge("Coding", PinkAccent) }
        if (showRateLimits) {
            val rates = row.offers.flatMap { it.rateLimits }.distinctBy { it.name to it.value }.take(3)
            rates.forEach { rl -> Badge("${rl.name}: ${rl.value}", BlueAccent) }
        }
        if (meta.contextLength == null && meta.free == null && meta.vision == null && meta.tools == null && meta.reasoning == null && meta.coding == null) {
            Text("Capabilities unknown", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelMetricsRow(row: ModelRow, metrics: Map<String, LocalMetricAgg>) {
    val scores = scoresFor(metrics[row.meta.id])
    ChipRow {
        MetricBadge("Reliability", scores.reliability?.let { "%.0f%%".format(it) } ?: "no data", OkGreen)
        MetricBadge("Speed", scores.speed?.let { "%.0f tok/s".format(it) } ?: "no data", BlueAccent)
        MetricBadge("Intelligence", scores.intelligence?.let { "%.0f".format(it) } ?: "no data", PurpleAccent)
        MetricBadge("Guardrails", scores.guardrails?.let { "%.0f".format(it) } ?: "no data", WarnAmber)
        scores.source?.let { Text("$it · ${formatTimestamp(scores.timestamp)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelActionRow(controller: PixController, row: ModelRow, onExport: () -> Unit, compact: Boolean = false) {
    val id = row.meta.id
    val prefs = controller.prefs
    ChipRow {
        TextButton(onClick = { controller.copyModelId(id) }, modifier = Modifier.semantics { contentDescription = "Copy model ID $id" }) { Text("Copy ID") }
        Button(onClick = {
            val offer = row.offers.firstOrNull { it.enabled } ?: row.offers.firstOrNull()
            val record = controller.records.firstOrNull { it.id == offer?.credentialId }
            if (record != null) controller.openPlayground(record, id) else controller.message = "No provider credential for this model."
        }, enabled = row.enabled) { Text("Test") }
        TextButton(onClick = onExport) { Text("Export") }
        TextButton(onClick = { controller.toggleModelFavorite(id) }) { Text(if (row.favorite) "★ Favorite" else "☆ Favorite") }
        TextButton(onClick = { controller.toggleModelPinned(id) }) { Text(if (row.pinned) "Pinned" else "Pin") }
        if (prefs.customModelOrder.isNotEmpty() || true) {
            TextButton(onClick = { controller.moveModel(id, true) }) { Text("↑") }
            TextButton(onClick = { controller.moveModel(id, false) }) { Text("↓") }
        }
    }
}

@Composable
private fun CompactModelRow(controller: PixController, row: ModelRow, detailsMap: Map<String, CredentialDetails>, metrics: Map<String, LocalMetricAgg>) {
    var expanded by rememberSaveable(row.meta.id) { mutableStateOf(false) }
    var exportOpen by remember { mutableStateOf(false) }
    PixCard(onClick = { expanded = !expanded }) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(row.meta.id, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(row.offers.joinToString(", ") { it.provider }.ifBlank { "provider unknown" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = row.enabled, onCheckedChange = { controller.setModelEnabled(row.meta.id, it) })
            }
            if (!row.enabled) Text("Disabled · routing skips this model", style = MaterialTheme.typography.labelSmall, color = WarnAmber)
            if (expanded) {
                CapabilityBadges(row)
                ModelMetricsRow(row, metrics)
                ModelActionRow(controller, row, onExport = { exportOpen = true })
                val prices = row.meta.inputPricePerM to row.meta.outputPricePerM
                if (prices.first != null || prices.second != null) {
                    Text("Price per 1M tokens: input ${prices.first?.let { "\$${"%.2f".format(it)}" } ?: "unknown"} · output ${prices.second?.let { "\$${"%.2f".format(it)}" } ?: "unknown"}", style = MaterialTheme.typography.labelSmall)
                }
                row.meta.source.takeIf { it.isNotBlank() }?.let {
                    Text("Source: $it · ${formatTimestamp(row.meta.publishedAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    row.meta.contextLength?.let { Text("${fmtNumber(it.toDouble())} ctx", style = MaterialTheme.typography.labelSmall) }
                    if (row.favorite) Text("★", style = MaterialTheme.typography.labelSmall, color = OrangeAccent)
                    if (row.pinned) Text("Pinned", style = MaterialTheme.typography.labelSmall, color = BlueAccent)
                    Text("Tap to expand", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (exportOpen) {
        val offer = row.offers.firstOrNull { it.enabled } ?: row.offers.firstOrNull()
        val record = controller.records.firstOrNull { it.id == offer?.credentialId }
        if (record != null) ExportDialog(controller, record, row.meta.id, onDismiss = { exportOpen = false })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FullModelCard(controller: PixController, row: ModelRow, detailsMap: Map<String, CredentialDetails>, metrics: Map<String, LocalMetricAgg>) {
    var exportOpen by remember { mutableStateOf(false) }
    PixCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(row.meta.id, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("${row.meta.id} · " + row.offers.joinToString(", ") { it.provider }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (row.pinned) Text("Pinned", style = MaterialTheme.typography.labelSmall, color = BlueAccent)
                if (row.favorite) Text("★", color = OrangeAccent)
                Switch(checked = row.enabled, onCheckedChange = { controller.setModelEnabled(row.meta.id, it) })
            }
            if (!row.enabled) Text("Disabled · routing and Playground skip this model", style = MaterialTheme.typography.labelSmall, color = WarnAmber)
            CapabilityBadges(row)
            ModelMetricsRow(row, metrics)
            val rateLines = row.offers.flatMap { o -> detailsMap[o.credentialId]?.rateLimits.orEmpty().map { o.provider to it } }.distinctBy { it.first to it.second.name }.take(4)
            if (rateLines.isNotEmpty()) {
                Text("Rate limits (Live)", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                rateLines.forEach { (provider, rl) -> InfoLine("$provider · ${rl.name}", "${rl.value} · ${formatTimestamp(rl.timestamp)}") }
            }
            val scores = scoresFor(metrics[row.meta.id])
            if (scores.source != null) {
                Text("Provenance: ${scores.source} · updated ${formatTimestamp(scores.timestamp)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("Scores unknown · enable local playground metrics and chat to collect real latency and reliability samples.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ModelActionRow(controller, row, onExport = { exportOpen = true })
        }
    }
    if (exportOpen) {
        val offer = row.offers.firstOrNull { it.enabled } ?: row.offers.firstOrNull()
        val record = controller.records.firstOrNull { it.id == offer?.credentialId }
        if (record != null) ExportDialog(controller, record, row.meta.id, onDismiss = { exportOpen = false })
    }
}

@Composable
private fun TableHeader() {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Model", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(156.dp))
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            listOf("Providers", "Reliability", "Speed", "Intelligence", "Guardrails", "Context", "Score", "On").forEach {
                Text(it, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(if (it == "Providers") 110.dp else 88.dp))
            }
        }
    }
}

@Composable
private fun TableModelRow(controller: PixController, row: ModelRow, metrics: Map<String, LocalMetricAgg>) {
    var detailOpen by remember { mutableStateOf(false) }
    val scores = scoresFor(metrics[row.meta.id])
    val score = balancedScore(row, metrics)
    val hScroll = rememberScrollState()
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // Sticky model name column (does not scroll horizontally).
            Column(
                Modifier.width(156.dp).padding(end = 6.dp),
            ) {
                Text(row.meta.id, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { detailOpen = true }, contentPadding = PaddingValues(0.dp)) { Text("Actions", style = MaterialTheme.typography.labelSmall) }
            }
            Row(Modifier.weight(1f).horizontalScroll(hScroll), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(row.offers.joinToString(", ") { it.provider }, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(110.dp))
                Text(scores.reliability?.let { "%.0f".format(it) } ?: "no data", style = MaterialTheme.typography.labelSmall, color = if (scores.reliability != null) OkGreen else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(88.dp))
                Text(scores.speed?.let { "%.0f".format(it) } ?: "no data", style = MaterialTheme.typography.labelSmall, color = if (scores.speed != null) BlueAccent else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(88.dp))
                Text(scores.intelligence?.let { "%.0f".format(it) } ?: "no data", style = MaterialTheme.typography.labelSmall, color = if (scores.intelligence != null) PurpleAccent else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(88.dp))
                Text(scores.guardrails?.let { "%.0f".format(it) } ?: "no data", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(88.dp))
                Text(row.meta.contextLength?.let { fmtNumber(it.toDouble()) } ?: "unknown", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(88.dp))
                Text(score?.let { "%.2f".format(it) } ?: "no data", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(88.dp))
                Box(Modifier.width(88.dp)) {
                    Switch(checked = row.enabled, onCheckedChange = { controller.setModelEnabled(row.meta.id, it) })
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
    if (detailOpen) {
        var exportOpen by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { detailOpen = false },
            title = { Text(row.meta.id) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Providers: " + row.offers.joinToString(", ") { "${it.provider} (${it.label})" }, style = MaterialTheme.typography.bodySmall)
                    Text("Model ID: ${row.meta.id}", style = MaterialTheme.typography.bodySmall)
                    CapabilityBadges(row)
                    ModelMetricsRow(row, metrics)
                    if (row.meta.source.isNotBlank()) Text("Metadata source: ${row.meta.source} · ${formatTimestamp(row.meta.publishedAt)}", style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { exportOpen = true }) { Text("Export") }
                    TextButton(onClick = { detailOpen = false }) { Text("Close") }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    val offer = row.offers.firstOrNull { it.enabled } ?: row.offers.firstOrNull()
                    val record = controller.records.firstOrNull { it.id == offer?.credentialId }
                    detailOpen = false
                    if (record != null) controller.openPlayground(record, row.meta.id)
                }, enabled = row.enabled) { Text("Test") }
            },
        )
        if (exportOpen) {
            val offer = row.offers.firstOrNull { it.enabled } ?: row.offers.firstOrNull()
            val record = controller.records.firstOrNull { it.id == offer?.credentialId }
            if (record != null) ExportDialog(controller, record, row.meta.id, onDismiss = { exportOpen = false })
        }
    }
}
