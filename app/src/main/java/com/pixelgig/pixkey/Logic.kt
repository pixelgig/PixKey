package com.pixelgig.pixkey

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

// ---------------------------------------------------------------------------
// JSON and records
// ---------------------------------------------------------------------------

val presets: Map<String, String> = linkedMapOf(
    "OpenRouter" to "https://openrouter.ai/api/v1",
    "Groq" to "https://api.groq.com/openai/v1",
    "Gemini" to "https://generativelanguage.googleapis.com/v1beta/openai",
    "Cerebras" to "https://api.cerebras.ai/v1",
    "NVIDIA NIM" to "https://integrate.api.nvidia.com/v1",
    "Mistral" to "https://api.mistral.ai/v1",
    "OpenAI" to "https://api.openai.com/v1",
    "DeepSeek" to "https://api.deepseek.com",
    "Custom" to ""
)

val PKJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

val APP_VERSION_NAME = "0.4.4"
val APP_VERSION_CODE = 208

@Serializable
data class CredentialRecord(
    val id: String,
    val provider: String,
    val label: String = "",
    val apiKey: String = "",
    val tags: String = "",
    val notes: String = "",
    val agents: String = "",
    val expiry: String = "",
    val details: String = "{}",
    val email: String = "",
    val apiFormat: String = "openai",
    val dashboardUrl: String = "",
    val plan: String = "",
    val modelIds: String = "",
    val favorite: Boolean = false,
    val enabled: Boolean = true,
    val pinned: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val linkedProviderId: String = "",
    val poolId: String = "",
)

@Serializable
data class RateLimit(
    val name: String,
    val value: String,
    val timestamp: Long = 0L,
    val source: String = "live",
)

@Serializable
data class QuotaSpec(
    val unit: String = "tokens", // tokens | requests | currency
    val period: String = "monthly", // daily | weekly | monthly | rate
    val rateWindow: String = "", // rpm | tpm | rpd | tpd
    val limit: Double? = null,
    val used: Double? = null,
    val remaining: Double? = null,
    val currency: String = "",
    val source: String = "manual", // live | published | manual | unavailable
    val updatedAt: Long = 0L,
    val poolId: String = "",
    val resetsAt: Long? = null,
    val note: String = "",
)

@Serializable
data class ModelMeta(
    val id: String,
    val providers: List<String> = emptyList(),
    val contextLength: Int? = null,
    val category: String? = null, // chat | image | video | audio | embeddings | search
    val free: Boolean? = null,
    val vision: Boolean? = null,
    val tools: Boolean? = null,
    val reasoning: Boolean? = null,
    val coding: Boolean? = null,
    val inputPricePerM: Double? = null,
    val outputPricePerM: Double? = null,
    val publishedAt: Long = 0L,
    val source: String = "",
)

@Serializable
data class CredentialDetails(
    val url: String = "",
    val headers: String = "",
    val apiFormat: String = "openai",
    val model: String = "",
    val models: List<String> = emptyList(),
    val modelMeta: Map<String, ModelMeta> = emptyMap(),
    val quotas: List<QuotaSpec> = emptyList(),
    val reminders: List<Int> = listOf(30, 7, 3, 1, 0),
    val status: String = "",
    val statusKind: String = "unknown", // verified | accepted | unknown | rejected | denied | throttled | offline | outage | expired | redirect
    val checkedAt: Long = 0L,
    val live: String = "",
    val rateLimits: List<RateLimit> = emptyList(),
    val disabledModels: List<String> = emptyList(),
    val importedFrom: String = "",
    val lastRefresh: Long = 0L,
    val refreshError: String = "",
)

fun parseDetails(raw: String): CredentialDetails {
    val root = runCatching { PKJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return CredentialDetails()
    val legacyUrl = root.str("url") ?: root.str("baseUrl") ?: ""
    val legacyHeaders = root.str("headers") ?: ""
    val legacyQuota = root.str("quota") ?: ""
    val legacyOffsets = root.str("offsets") ?: ""
    val legacyModel = root.str("model") ?: ""
    val legacyStatus = root.str("status") ?: ""
    val legacyLive = root.str("live") ?: ""
    val checked = root.num("checked")?.toLong() ?: root.num("checkedAt")?.toLong() ?: 0L
    val models = root["models"]?.let { el ->
        when (el) {
            is JsonArray -> el.mapNotNull { it.asStringOrNull() }.filter { it.isNotBlank() }
            is JsonPrimitive -> if (el is JsonNull) emptyList() else el.content.split(',', '\n').map { it.trim() }.filter { it.isNotBlank() }
            else -> emptyList()
        }
    } ?: emptyList()
    val meta = root["modelMeta"]?.let { el ->
        runCatching { PKJson.decodeFromJsonElement<Map<String, ModelMeta>>(el) }.getOrNull()
    } ?: emptyMap()
    val quotas = root["quotas"]?.let { el ->
        runCatching { PKJson.decodeFromJsonElement<List<QuotaSpec>>(el) }.getOrNull()
    } ?: emptyList()
    val reminders = root["reminders"]?.let { el ->
        runCatching { PKJson.decodeFromJsonElement<List<Int>>(el) }.getOrNull()
    } ?: legacyOffsets.split(',').mapNotNull { it.trim().toIntOrNull() }.takeIf { it.isNotEmpty() } ?: listOf(30, 7, 3, 1, 0)
    val rates = root["rateLimits"]?.let { el ->
        runCatching { PKJson.decodeFromJsonElement<List<RateLimit>>(el) }.getOrNull()
    } ?: emptyList()
    val disabled = root["disabledModels"]?.let { el ->
        runCatching { PKJson.decodeFromJsonElement<List<String>>(el) }.getOrNull()
    } ?: emptyList()
    val legacyManualQuota = if (legacyQuota.isNotBlank() && quotas.isEmpty()) {
        parseLegacyQuota(legacyQuota)
    } else emptyList()
    return CredentialDetails(
        url = legacyUrl,
        headers = legacyHeaders,
        apiFormat = root.str("apiFormat") ?: "openai",
        model = legacyModel,
        models = models,
        modelMeta = meta,
        quotas = quotas + legacyManualQuota,
        reminders = reminders,
        status = legacyStatus,
        statusKind = root.str("statusKind") ?: if (legacyStatus.contains("accessible", true)) "unknown" else "unknown",
        checkedAt = checked,
        live = legacyLive,
        rateLimits = rates,
        disabledModels = disabled,
        importedFrom = root.str("importedFrom") ?: "",
        lastRefresh = root.num("lastRefresh")?.toLong() ?: checked,
        refreshError = root.str("refreshError") ?: "",
    )
}

private fun parseLegacyQuota(text: String): List<QuotaSpec> {
    // 0.3.1 accepted free text like "daily tokens 100000, RPM 60, reset 00:00".
    // Parse only explicit numeric limits; never invent values.
    val out = mutableListOf<QuotaSpec>()
    val tokens = Regex("(daily|weekly|monthly)\\s+(?:tokens?)?\\s*(\\d[\\d,_]*)", RegexOption.IGNORE_CASE).find(text)
    if (tokens != null) {
        val limit = tokens.groupValues[2].replace("_", "").replace(",", "").toDoubleOrNull()
        if (limit != null) {
            out += QuotaSpec(unit = "tokens", period = tokens.groupValues[1].lowercase(), limit = limit, source = "manual")
        }
    }
    val rpm = Regex("(?:RPM|requests/min)\\s*[:=]?\\s*(\\d[\\d,_]*)|(\\d[\\d_]*)\\s+(?:RPM|requests/min)", RegexOption.IGNORE_CASE).find(text)
    if (rpm != null) {
        val raw = rpm.groupValues[1].ifBlank { rpm.groupValues[2] }
        val limit = raw.replace("_", "").replace(",", "").toDoubleOrNull()
        if (limit != null) out += QuotaSpec(unit = "requests", period = "rate", rateWindow = "rpm", limit = limit, source = "manual")
    }
    return out
}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.let { p -> if (p is JsonNull) null else p.content }
private fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
private fun JsonElement.asStringOrNull(): String? = (this as? JsonPrimitive)?.let { p -> if (p is JsonNull) null else p.content }

fun CredentialDetails.encode(): String = PKJson.encodeToString(CredentialDetails.serializer(), this)

fun CredentialRecord.detailsModel(): CredentialDetails = parseDetails(details)
fun CredentialRecord.baseUrl(): String {
    val d = detailsModel()
    return (d.url.ifBlank { presets[provider].orEmpty() }).trimEnd('/')
}
fun CredentialRecord.allModelIds(): List<String> {
    val d = detailsModel()
    val manual = modelIds.split(',', '\n').map { it.trim() }.filter { it.isNotBlank() }
    return (d.models + manual + d.models.map { it }).distinct()
}
fun CredentialRecord.keyFingerprint(): String = sha256Hex(apiKey).take(16)
fun CredentialRecord.maskedKey(): String = maskSecret(apiKey)

fun maskSecret(secret: String): String {
    if (secret.isBlank()) return "(empty)"
    if (secret.length <= 8) return "•".repeat(secret.length.coerceAtMost(8))
    return secret.take(4) + "…" + secret.takeLast(4)
}

fun redactSecrets(text: String, secrets: List<String>): String {
    var out = text
    for (secret in secrets) {
        if (secret.length >= 4) out = out.replace(secret, "***")
    }
    out = out.replace(Regex("(?i)(bearer\\s+)[A-Za-z0-9._\\-]{6,}"), "$1***")
    out = out.replace(Regex("(?i)(sk-[A-Za-z0-9_\\-]{6,})"), "sk-***")
    return out
}

fun sha256Hex(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

fun isValidHttpsUrl(raw: String): Boolean {
    val value = raw.trim()
    if (!value.startsWith("https://", ignoreCase = true)) return false
    return runCatching {
        val uri = java.net.URI(value)
        uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.query == null && uri.fragment == null
    }.getOrDefault(false)
}

fun parseCustomHeaders(raw: String): List<Pair<String, String>> {
    val blocked = setOf("authorization", "host", "content-length", "connection", "transfer-encoding", "proxy-authorization")
    return raw.lines().mapNotNull { line ->
        val idx = line.indexOf(':')
        if (idx <= 0) return@mapNotNull null
        val name = line.substring(0, idx).trim()
        val value = line.substring(idx + 1).trim()
        if (name.isEmpty() || name.lowercase() in blocked || name.any { it.isWhitespace() || it == '\n' || it == '\r' }) null
        else name to value
    }
}

fun maskHeaders(raw: String): String =
    parseCustomHeaders(raw).joinToString("\n") { (name, value) -> "$name: ${maskSecret(value)}" }

// ---------------------------------------------------------------------------
// Time / reset helpers
// ---------------------------------------------------------------------------

enum class BudgetWindow(val label: String) {
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly");
    val key: String get() = name.lowercase()
}

fun periodStart(period: String, now: Long, zone: ZoneId): Long {
    val date = Instant.ofEpochMilli(now).atZone(zone)
    return when (period) {
        "daily" -> date.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        "weekly" -> date.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(zone).toInstant().toEpochMilli()
        "monthly" -> date.toLocalDate().withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli()
        else -> 0L
    }
}

fun periodEnd(period: String, now: Long, zone: ZoneId): Long {
    val date = Instant.ofEpochMilli(now).atZone(zone)
    val local = date.toLocalDate()
    return when (period) {
        "daily" -> local.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        "weekly" -> local.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).atStartOfDay(zone).toInstant().toEpochMilli()
        "monthly" -> local.withDayOfMonth(1).plusMonths(1).atStartOfDay(zone).toInstant().toEpochMilli()
        else -> now
    }
}

fun formatCountdown(millis: Long): String {
    if (millis <= 0) return "resets soon"
    val totalMinutes = millis / 60_000
    val days = totalMinutes / (60 * 24)
    val hours = (totalMinutes % (60 * 24)) / 60
    val minutes = totalMinutes % 60
    return when {
        days > 0 -> "in ${days}d ${hours}h"
        hours > 0 -> "in ${hours}h ${minutes}m"
        else -> "in ${minutes}m"
    }
}

fun formatTimestamp(ms: Long): String {
    if (ms <= 0) return "never"
    return java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
}

// ---------------------------------------------------------------------------
// Usage events
// ---------------------------------------------------------------------------

@Serializable
data class UsageEvent(
    val key: String,
    val credentialId: String,
    val provider: String,
    val model: String,
    val timestamp: Long,
    val promptTokens: Int,
    val completionTokens: Int,
    val cachedTokens: Int = 0,
    val source: String = "measured",
    val ttftMs: Long? = null,
    val totalMs: Long? = null,
)

// ---------------------------------------------------------------------------
// Budget math
// ---------------------------------------------------------------------------

@Serializable
data class BudgetLine(
    val poolKey: String,
    val provider: String,
    val label: String,
    val unit: String,
    val total: Double?,
    val used: Double?,
    val remaining: Double?,
    val percentUsed: Double?,
    val source: String,
    val updatedAt: Long,
    val resetsAt: Long?,
    val shared: Boolean,
    val measuredTokens: Long = 0L,
    val note: String = "",
)

@Serializable
data class UnitBudget(
    val unit: String,
    val total: Double?,
    val used: Double?,
    val remaining: Double?,
    val percentUsed: Double?,
    val poolCount: Int,
    val unknownCount: Int,
)

@Serializable
data class BudgetSegment(
    val provider: String,
    val amount: Double,
    val fraction: Double,
    val kind: String, // used | remaining | unknown
)

@Serializable
data class ModelUsageLine(val model: String, val provider: String, val tokens: Long)

data class BudgetSummary(
    val window: BudgetWindow,
    val lines: List<BudgetLine>,
    val units: List<UnitBudget>,
    val segments: List<BudgetSegment>,
    val measuredTokens: Long,
    val measuredByProvider: Map<String, Long>,
    val poolCount: Int,
    val unknownCount: Int,
    val knownCount: Int,
    val resetsAt: Long,
    val modelBreakdown: List<ModelUsageLine>,
    val currencyBalances: List<CurrencyBalance>,
    val rateLimits: List<RateLimitLine>,
    val alerts: List<String>,
)

@Serializable
data class CurrencyBalance(
    val provider: String,
    val label: String,
    val currency: String,
    val amount: Double,
    val source: String,
    val updatedAt: Long,
)

data class RateLimitLine(val provider: String, val label: String, val name: String, val value: String, val source: String, val timestamp: Long)

private val sourcePriority = mapOf("live" to 4, "published" to 3, "manual" to 2, "measured" to 1, "unavailable" to 0)

fun computeBudget(
    window: BudgetWindow,
    records: List<CredentialRecord>,
    detailsOf: (CredentialRecord) -> CredentialDetails,
    usage: List<UsageEvent>,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    alertThresholdPercent: Double = 85.0,
): BudgetSummary {
    val period = window.key
    val windowStart = periodStart(period, now, zone)
    val usageInWindow = usage.filter { it.timestamp >= windowStart && it.timestamp <= now }
    val measuredByCredential = usageInWindow.groupBy { it.credentialId }.mapValues { e -> e.value.sumOf { it.promptTokens.toLong() + it.completionTokens.toLong() } }

    data class PoolCandidate(
        val poolKey: String,
        val providerNames: MutableSet<String> = linkedSetOf(),
        val labels: MutableSet<String> = linkedSetOf(),
        val quotas: MutableList<QuotaSpec> = mutableListOf(),
        val credentials: MutableList<CredentialRecord> = mutableListOf(),
        var measuredTokens: Long = 0L,
    )

    val pools = linkedMapOf<String, PoolCandidate>()
    for (record in records) {
        val d = detailsOf(record)
        for (q in d.quotas) {
            if (q.period.lowercase() != period) continue
            if (q.unit == "currency") continue
            val anyPool = if (q.poolId.isNotBlank()) q.poolId else if (record.poolId.isNotBlank()) record.poolId else record.id
            val pool = pools.getOrPut(anyPool) { PoolCandidate(anyPool) }
            pool.providerNames += record.provider
            pool.labels += record.label.ifBlank { record.provider }
            pool.quotas += q
            if (pool.credentials.none { it.id == record.id }) pool.credentials += record
        }
    }
    // Pools that only have measured app usage (never invent a total for them).
    for ((credId, tokens) in measuredByCredential) {
        val record = records.firstOrNull { it.id == credId } ?: continue
        val d = detailsOf(record)
        val poolKey = record.poolId.ifBlank { record.id }
        val hasPool = pools.containsKey(poolKey) || pools.values.any { p -> p.credentials.any { it.id == record.id } }
        if (!hasPool) {
            val pool = pools.getOrPut(poolKey) { PoolCandidate(poolKey) }
            pool.providerNames += record.provider
            pool.labels += record.label.ifBlank { record.provider }
            pool.credentials += record
        }
    }
    // Add measured tokens per pool (once per shared pool).
    for (pool in pools.values) {
        pool.measuredTokens = pool.credentials.distinctBy { it.id }.sumOf { measuredByCredential[it.id] ?: 0L }
    }

    val lines = mutableListOf<BudgetLine>()
    val currency = mutableListOf<CurrencyBalance>()
    val rates = mutableListOf<RateLimitLine>()
    var resetsAt = periodEnd(period, now, zone)

    for (record in records) {
        val d = detailsOf(record)
        for (q in d.quotas) {
            if (q.unit == "currency") {
                val amount = q.remaining ?: q.limit?.let { total -> q.used?.let { total - it } } ?: q.used
                if (amount != null) {
                    currency += CurrencyBalance(
                        provider = record.provider,
                        label = record.label.ifBlank { record.provider },
                        currency = q.currency.ifBlank { "USD" },
                        amount = amount,
                        source = q.source,
                        updatedAt = q.updatedAt,
                    )
                }
            } else if (q.period == "rate") {
                val limit = q.limit
                val used = q.used
                val remaining = q.remaining
                val value = buildString {
                    if (used != null) append(fmtNumber(used)).append(" used")
                    if (used != null && limit != null) append(" / ")
                    if (limit != null) append(fmtNumber(limit))
                    if (remaining != null) {
                        if (isNotEmpty()) append(" · ")
                        append(fmtNumber(remaining)).append(" left")
                    }
                }
                if (value.isNotBlank()) {
                    rates += RateLimitLine(record.provider, record.label.ifBlank { record.provider }, q.rateWindow.ifBlank { q.unit }, value, q.source, q.updatedAt)
                }
            }
        }
        for (rl in d.rateLimits) {
            rates += RateLimitLine(record.provider, record.label.ifBlank { record.provider }, rl.name, rl.value, rl.source, rl.timestamp)
        }
    }

    for (pool in pools.values) {
        val candidates = pool.quotas
        if (candidates.isEmpty()) {
            // Only measured app usage exists. Total and account-wide quota stay unknown.
            lines += BudgetLine(
                poolKey = pool.poolKey,
                provider = pool.providerNames.joinToString(", "),
                label = pool.labels.joinToString(", "),
                unit = "tokens",
                total = null,
                used = null,
                remaining = null,
                percentUsed = null,
                source = "measured",
                updatedAt = usageInWindow.filter { ev -> pool.credentials.any { it.id == ev.credentialId } }.maxOfOrNull { it.timestamp } ?: 0L,
                resetsAt = null,
                shared = pool.credentials.size > 1,
                measuredTokens = pool.measuredTokens,
                note = "Measured app usage only · account quota unknown",
            )
            continue
        }
        // One pool can have several specs (e.g. multiple keys sharing a pool). Pick the most authoritative
        // value per unit; never add a shared pool more than once.
        val byUnit = candidates.groupBy { it.unit.lowercase() }
        for ((unit, specs) in byUnit) {
            val best = specs.sortedByDescending { sourcePriority[it.source.lowercase()] ?: 0 }.first()
            val total = best.limit
            val used = best.used ?: if (total != null && best.remaining != null) total - best.remaining else null
            val remaining = best.remaining ?: if (total != null && used != null) total - used else null
            val percent = if (total != null && total > 0 && used != null) (used / total) * 100.0 else null
            val quotaReset = specs.mapNotNull { it.resetsAt }.filter { it > now }.minOrNull() ?: periodEnd(period, now, zone)
            lines += BudgetLine(
                poolKey = pool.poolKey,
                provider = pool.providerNames.joinToString(", "),
                label = pool.labels.joinToString(", "),
                unit = unit,
                total = total,
                used = used,
                remaining = remaining,
                percentUsed = percent,
                source = best.source.lowercase(),
                updatedAt = specs.maxOfOrNull { it.updatedAt } ?: 0L,
                resetsAt = quotaReset,
                shared = pool.credentials.size > 1 || specs.mapNotNull { it.poolId.ifBlank { null } }.isNotEmpty(),
                measuredTokens = pool.measuredTokens,
                note = best.note,
            )
        }
        // Measured app usage for this pool should not be hidden when quotas exist: surfaced on the line.
    }

    val units = lines.groupBy { it.unit }.map { (unit, unitLines) ->
        computeUnitBudget(unit, unitLines)
    }
    // Segments: prefer used amounts; if used unknown use known totals. Never add different units:
    // segments are computed from the dominant unit only.
    val dominant = units.filter { it.total != null || it.used != null }.maxByOrNull { it.total ?: it.used ?: 0.0 }
    val segments = if (dominant == null) emptyList() else {
        val unitLines = lines.filter { it.unit == dominant.unit }
        val providerAmounts = unitLines.groupBy { it.provider }.mapValues { (_, ls) ->
            val used = ls.sumOf { it.used ?: 0.0 }
            val total = ls.sumOf { it.total ?: 0.0 }
            if (used > 0.0) used else total
        }
        val sum = providerAmounts.values.sum()
        val palette = listOf("mint", "blue", "purple", "orange", "pink", "teal")
        providerAmounts.entries.filter { it.value > 0 }.mapIndexed { index, entry ->
            BudgetSegment(entry.key, entry.value, if (sum > 0) entry.value / sum else 0.0, "used")
        }
    }
    val modelBreakdown = usageInWindow
        .groupBy { it.model to it.provider }
        .map { (key, events) -> ModelUsageLine(key.first, key.second, events.sumOf { (it.promptTokens + it.completionTokens).toLong() }) }
        .sortedByDescending { it.tokens }
    val measuredTotal = measuredByCredential.values.sum()
    val measuredByProvider = usageInWindow.groupBy { it.provider }.mapValues { (_, events) -> events.sumOf { (it.promptTokens + it.completionTokens).toLong() } }

    val threshold = alertThresholdPercent
    val alerts = buildList {
        for (line in lines) {
            val pct = line.percentUsed
            val rem = line.remaining
            if (pct != null && pct >= threshold) add("${line.label}: ${fmtNumber(pct)}% used")
            else if (pct == null && rem != null && line.total != null && line.total > 0) {
                val remPct = rem / line.total * 100.0
                if (remPct <= 100.0 - threshold) add("${line.label}: ${fmtNumber(remPct)}% remaining")
            }
            if (rem != null && rem <= 0.0) add("${line.label}: quota exhausted")
        }
        for (r in records) {
            if (r.expiry.isBlank()) continue
            val date = runCatching { LocalDate.parse(r.expiry.trim()) }.getOrNull() ?: continue
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val days = java.time.temporal.ChronoUnit.DAYS.between(today, date)
            if (days < 0) add("${r.label.ifBlank { r.provider }}: key expired")
            else if (days <= 7) add("${r.label.ifBlank { r.provider }}: expires in ${days}d")
        }
    }

    val unknownCount = lines.count { it.total == null && it.used == null && it.remaining == null }
    return BudgetSummary(
        window = window,
        lines = lines,
        units = units,
        segments = segments,
        measuredTokens = measuredTotal,
        measuredByProvider = measuredByProvider,
        poolCount = pools.size,
        unknownCount = unknownCount,
        knownCount = lines.size - unknownCount,
        resetsAt = minOf(resetsAt, lines.mapNotNull { it.resetsAt }.minOrNull() ?: resetsAt),
        modelBreakdown = modelBreakdown,
        currencyBalances = currency.distinctBy { Triple(it.provider, it.label, it.currency) },
        rateLimits = rates.distinctBy { Triple(it.provider, it.name, it.value) },
        alerts = alerts,
    )
}

private fun computeUnitBudget(unit: String, lines: List<BudgetLine>): UnitBudget {
    // Missing values are excluded, never treated as zero. A partial total is still a known total,
    // but used/remaining/percentage are only shown when every line in the unit has that value.
    val total: Double? = lines.mapNotNull { it.total }.takeIf { it.isNotEmpty() }?.sum()
    val used: Double? = if (total != null && lines.all { it.used != null }) lines.sumOf { it.used ?: 0.0 } else null
    val remaining: Double? = if (total != null && used != null) total - used else null
    val percent: Double? = if (total != null && total > 0 && used != null) used / total * 100.0 else null
    return UnitBudget(
        unit = unit,
        total = total,
        used = used,
        remaining = remaining,
        percentUsed = percent,
        poolCount = lines.size,
        unknownCount = lines.count { it.total == null || it.used == null },
    )
}

fun fmtNumber(value: Double): String {
    val abs = kotlin.math.abs(value)
    return when {
        abs >= 1_000_000_000 -> trimZero(value / 1_000_000_000) + "B"
        abs >= 1_000_000 -> trimZero(value / 1_000_000) + "M"
        abs >= 1_000 -> trimZero(value / 1_000) + "K"
        abs == kotlin.math.floor(abs) -> value.toLong().toString()
        else -> trimZero(value)
    }
}
private fun trimZero(v: Double): String = if (v == kotlin.math.floor(v)) v.toLong().toString() else "%.1f".format(v)
fun fmtMoney(value: Double, currency: String): String = "$currency %.2f".format(value)

// ---------------------------------------------------------------------------
// Model catalog, filters, sorting
// ---------------------------------------------------------------------------

data class ModelOffer(
    val credentialId: String,
    val provider: String,
    val label: String,
    val enabled: Boolean,
    val rateLimits: List<RateLimit>,
    val quotaKnown: Boolean,
)

data class ModelRow(
    val meta: ModelMeta,
    val offers: List<ModelOffer>,
    val enabled: Boolean,
    val favorite: Boolean,
    val pinned: Boolean,
    val lastUsedAt: Long,
    val measuredTokens: Long,
)

enum class ModelSort(val label: String) {
    DRAG_ORDER("Custom order"),
    SPEED("Speed"),
    RELIABILITY("Reliability"),
    INTELLIGENCE("Intelligence"),
    CONTEXT("Context"),
    REMAINING_QUOTA("Remaining quota"),
    RECENT_USE("Recent use"),
}

data class ModelFilter(
    val query: String = "",
    val provider: String? = null,
    val category: String? = null, // chat,image,video,audio,embeddings,search
    val freeOnly: Boolean = false,
    val paidOnly: Boolean = false,
    val vision: Boolean = false,
    val tools: Boolean = false,
    val reasoning: Boolean = false,
    val coding: Boolean = false,
    val minContext: Int? = null,
    val quotaKnownOnly: Boolean = false,
    val favoritesOnly: Boolean = false,
)

val CONTEXT_THRESHOLDS = listOf(32_000 to "32K+", 128_000 to "128K+", 1_000_000 to "1M+")

fun buildModelRows(
    records: List<CredentialRecord>,
    detailsOf: (CredentialRecord) -> CredentialDetails,
    favorites: Set<String>,
    pinned: Set<String>,
    usage: List<UsageEvent>,
): List<ModelRow> {
    data class Acc(
        var meta: ModelMeta,
        val offers: MutableList<ModelOffer> = mutableListOf(),
        val disabledByAll: MutableList<Boolean> = mutableListOf(),
        val providers: MutableSet<String> = linkedSetOf(),
    )

    val byModel = linkedMapOf<String, Acc>()
    for (record in records) {
        val d = detailsOf(record)
        val ids = (d.models + d.modelMeta.keys).distinct()
        val quotaKnown = d.quotas.isNotEmpty() || d.rateLimits.isNotEmpty()
        for (id in ids) {
            val meta = d.modelMeta[id] ?: ModelMeta(id = id, source = "")
            val acc = byModel.getOrPut(id) {
                Acc(meta = meta)
            }
            // Merge known metadata without inventing values.
            val merged = acc.meta.let { m ->
                m.copy(
                    contextLength = m.contextLength ?: meta.contextLength,
                    category = m.category ?: meta.category,
                    free = m.free ?: meta.free,
                    vision = m.vision ?: meta.vision,
                    tools = m.tools ?: meta.tools,
                    reasoning = m.reasoning ?: meta.reasoning,
                    coding = m.coding ?: meta.coding,
                    inputPricePerM = m.inputPricePerM ?: meta.inputPricePerM,
                    outputPricePerM = m.outputPricePerM ?: meta.outputPricePerM,
                    publishedAt = maxOf(m.publishedAt, meta.publishedAt),
                    source = m.source.ifBlank { meta.source },
                    providers = (m.providers + meta.providers + record.provider).distinct(),
                )
            }
            acc.meta = merged
            acc.providers += record.provider
            acc.offers += ModelOffer(
                credentialId = record.id,
                provider = record.provider,
                label = record.label,
                enabled = record.enabled && id !in d.disabledModels,
                rateLimits = d.rateLimits,
                quotaKnown = quotaKnown,
            )
            acc.disabledByAll += (id in d.disabledModels)
        }
    }
    val usageByModel = usage.groupBy { it.model }
    return byModel.map { (id, acc) ->
        val modelUsage = usageByModel[id].orEmpty()
        ModelRow(
            meta = acc.meta.copy(id = id, providers = acc.providers.toList()),
            offers = acc.offers,
            enabled = acc.offers.any { it.enabled },
            favorite = id in favorites,
            pinned = id in pinned,
            lastUsedAt = modelUsage.maxOfOrNull { it.timestamp } ?: 0L,
            measuredTokens = modelUsage.sumOf { (it.promptTokens + it.completionTokens).toLong() },
        )
    }
}

fun filterModels(rows: List<ModelRow>, filter: ModelFilter): List<ModelRow> {
    val q = filter.query.trim()
    return rows.filter { row ->
        val meta = row.meta
        if (q.isNotEmpty() && !meta.id.contains(q, true) && row.offers.none { it.provider.contains(q, true) || it.label.contains(q, true) }) return@filter false
        if (filter.provider != null && row.offers.none { it.provider == filter.provider }) return@filter false
        if (filter.category != null && meta.category != filter.category) return@filter false
        if (filter.freeOnly && meta.free != true) return@filter false
        if (filter.paidOnly && meta.free != false) return@filter false
        if (filter.vision && meta.vision != true) return@filter false
        if (filter.tools && meta.tools != true) return@filter false
        if (filter.reasoning && meta.reasoning != true) return@filter false
        if (filter.coding && meta.coding != true) return@filter false
        if (filter.minContext != null && (meta.contextLength ?: 0) < filter.minContext) return@filter false
        if (filter.quotaKnownOnly && row.offers.none { it.quotaKnown }) return@filter false
        if (filter.favoritesOnly && !row.favorite) return@filter false
        true
    }
}

// ---------------------------------------------------------------------------
// Local metrics (opt-in) and routing
// ---------------------------------------------------------------------------

@Serializable
data class LocalMetricAgg(
    val modelId: String,
    val samples: Int = 0,
    val ok: Int = 0,
    val ttftMsSum: Double = 0.0,
    val totalMsSum: Double = 0.0,
    val completionTokens: Long = 0,
    val promptTokens: Long = 0,
    val lastUsedAt: Long = 0,
)

data class ModelScores(
    val reliability: Double?,
    val speed: Double?, // tokens per second
    val intelligence: Double?,
    val guardrails: Double?,
    val source: String?,
    val timestamp: Long,
)

fun scoresFor(agg: LocalMetricAgg?): ModelScores {
    if (agg == null || agg.samples <= 0) return ModelScores(null, null, null, null, null, 0)
    val reliability = if (agg.samples >= 2) agg.ok.toDouble() / agg.samples * 100.0 else null
    val speed = if (agg.totalMsSum > 0 && agg.completionTokens > 0) agg.completionTokens / (agg.totalMsSum / 1000.0) else null
    // Intelligence and guardrails need benchmark data we do not have locally: stay unknown.
    return ModelScores(reliability, speed, null, null, "Local playground metrics · ${agg.samples} samples", agg.lastUsedAt)
}

@Serializable
data class RoutingConfig(
    val mode: String = "manual", // manual | balanced | smartest | fastest | reliable | custom
    val wReliability: Double = 0.33,
    val wSpeed: Double = 0.33,
    val wIntelligence: Double = 0.33,
    val costLimitPerMillion: Double? = null,
    val order: List<String> = emptyList(),
)

data class RouteDecision(
    val modelId: String?,
    val provider: String?,
    val credentialId: String?,
    val reason: String,
)

fun chooseRoute(
    rows: List<ModelRow>,
    metrics: Map<String, LocalMetricAgg>,
    routing: RoutingConfig,
    preferredModel: String? = null,
): RouteDecision {
    // Only enabled entries can be routed. Unknown metrics never get invented values.
    val enabled = rows.filter { it.enabled && it.offers.any { o -> o.enabled } }
    if (enabled.isEmpty()) return RouteDecision(null, null, null, "No enabled model. Add or enable a model first.")

    fun pick(row: ModelRow): RouteDecision {
        val o = row.offers.firstOrNull { it.enabled } ?: row.offers.firstOrNull()
        return RouteDecision(row.meta.id, o?.provider, o?.credentialId, "")
    }

    val limit = routing.costLimitPerMillion
    val withinCost = if (limit == null) enabled else enabled.filter { row ->
        val inPrice = row.meta.inputPricePerM
        val outPrice = row.meta.outputPricePerM
        // Unknown price cannot be proven under the user cost limit, so it is not routed automatically.
        inPrice != null && outPrice != null && inPrice <= limit && outPrice <= limit
    }
    val pool = if (limit != null) withinCost else enabled
    if (pool.isEmpty()) {
        return RouteDecision(null, null, null, "No enabled model fits the cost limit of $limit per million tokens (unknown prices are excluded).")
    }

    when (routing.mode.lowercase()) {
        "manual" -> {
            val ordered = if (routing.order.isNotEmpty()) {
                pool.sortedBy { row -> routing.order.indexOf(row.meta.id).let { if (it < 0) Int.MAX_VALUE else it } }
            } else if (preferredModel != null) {
                pool.sortedBy { if (it.meta.id == preferredModel) 0 else 1 }
            } else pool
            val chosen = ordered.first()
            return pick(chosen).copy(reason = "Manual order${if (preferredModel != null && chosen.meta.id == preferredModel) " · selected $preferredModel" else ""}")
        }
        "fastest", "reliable", "smartest", "balanced", "custom" -> {
            fun score(row: ModelRow): Double? {
                val s = scoresFor(metrics[row.meta.id])
                val parts = mutableListOf<Pair<Double, Double>>()
                fun add(value: Double?, weight: Double) {
                    if (value != null && weight > 0) parts += value to weight
                }
                when (routing.mode.lowercase()) {
                    "fastest" -> add(s.speed, 1.0)
                    "reliable" -> add(s.reliability, 1.0)
                    "smartest" -> add(s.intelligence, 1.0)
                    "balanced" -> {
                        add(s.reliability, routing.wReliability)
                        add(s.speed, routing.wSpeed)
                        add(s.intelligence, routing.wIntelligence)
                    }
                    "custom" -> {
                        add(s.reliability, routing.wReliability)
                        add(s.speed, routing.wSpeed)
                        add(s.intelligence, routing.wIntelligence)
                    }
                }
                if (parts.isEmpty()) return null
                val totalWeight = parts.sumOf { it.second }
                if (totalWeight <= 0) return null
                // Normalize each metric to 0..1 using fixed sensible ranges: reliability 0..100, speed 0..200 tok/s,
                // intelligence 0..100. Missing metrics are excluded, not counted as zero.
                return parts.sumOf { (v, w) ->
                    val normalized = when {
                        routing.mode.lowercase() == "fastest" || routing.mode.lowercase() == "balanced" || routing.mode.lowercase() == "custom" -> kotlin.math.min(1.0, v / (if (v > 100.0) 200.0 else 100.0))
                        else -> kotlin.math.min(1.0, v / 100.0)
                    }
                    normalized * w / totalWeight
                }
            }
            val withScores = pool.mapNotNull { row -> score(row)?.let { row to it } }
            if (withScores.isEmpty()) {
                // Missing metrics: fall back to manual order and say so instead of inventing scores.
                val ordered = if (routing.order.isNotEmpty()) pool.sortedBy { routing.order.indexOf(it.meta.id).let { i -> if (i < 0) Int.MAX_VALUE else i } } else pool
                return pick(ordered.first()).copy(reason = "No measured scores yet · manual order fallback")
            }
            val best = withScores.maxByOrNull { it.second }!!
            val missing = pool.size - withScores.size
            val reason = buildString {
                append(routing.mode.replaceFirstChar { it.uppercase() })
                append(" · score %.2f".format(best.second))
                if (missing > 0) append(" · $missing model(s) without scores excluded")
            }
            return pick(best.first).copy(reason = reason)
        }
        else -> return pick(pool.first()).copy(reason = "Unknown routing mode · manual fallback")
    }
}

// ---------------------------------------------------------------------------
// Exports
// ---------------------------------------------------------------------------

@Serializable
data class ExportPresetInfo(
    val format: String,
    val title: String,
    val file: String,
    val schemaNote: String,
    val verifiedOn: String,
    val source: String,
)

val EXPORT_PRESETS: List<ExportPresetInfo> = listOf(
    ExportPresetInfo("env", ".env", ".env", "KEY=value lines; double-quoted values with escapes", "2026-12-20", "https://aider.chat/docs/config/dotenv.html"),
    ExportPresetInfo("json", "JSON", "pixkey-provider.json", "JSON object with provider, base URL, model and key", "2026-12-20", "local"),
    ExportPresetInfo("yaml", "YAML", "pixkey-provider.yaml", "YAML mapping with single-quoted scalars", "2026-12-20", "local"),
    ExportPresetInfo("bash", "Bash", "pixkey-provider.sh", "export NAME='value' with safe single-quote escaping", "2026-12-20", "local"),
    ExportPresetInfo("powershell", "PowerShell", "pixkey-provider.ps1", "\$env:NAME='value' with doubled single quotes", "2026-12-20", "local"),
    ExportPresetInfo("opencode", "OpenCode", "opencode.json", "opencode.json provider block (npm @ai-sdk/openai-compatible, options.baseURL, options.apiKey, models)", "2026-12-20", "https://opencode.ai/docs/providers/"),
    ExportPresetInfo("cline", "Cline", "cline-providers.json", "~/.cline/data/settings/providers.json entry: providers.openai-compatible.settings {provider, client, protocol, baseUrl, apiKey, model, updatedAt}", "2026-12-20", "https://docs.cline.bot/getting-started/config"),
    ExportPresetInfo("roo", "Roo Code", "roo-code-settings.json", "Roo Code exported settings fragment: apiProvider=openai, openAiApiKey, openAiBaseUrl, openAiModelId", "2026-12-20", "https://roocodeinc.github.io/Roo-Code/features/settings-management"),
    ExportPresetInfo("continue", "Continue", "continue-config.yaml", "Continue config.yaml model entry (schema v1: name, provider, model, apiBase, apiKey, roles)", "2026-12-20", "https://docs.continue.dev/customize/model-providers/openai"),
    ExportPresetInfo("aider", "Aider", ".aider.conf.yml", "Aider .aider.conf.yml keys openai-api-key/openai-api-base/model=openai/<id>", "2026-12-20", "https://aider.chat/docs/config/aider_conf.html"),
    ExportPresetInfo("generic", "Generic client", "pixkey-provider.txt", "Plain key/value reference sheet for any OpenAI-compatible client", "2026-12-20", "local"),
)

const val PLACEHOLDER_KEY = "YOUR_API_KEY"

private fun yamlQuote(value: String): String = "'" + value.replace("'", "''") + "'"
private fun envQuote(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\$", "\\\$").replace("\n", "\\n").replace("\r", "\\r") + "\""
private fun bashQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
private fun psQuote(value: String): String = "'" + value.replace("'", "''") + "'"

fun buildExport(
    format: String,
    record: CredentialRecord,
    details: CredentialDetails,
    model: String,
    includeSecret: Boolean,
): String {
    val key = if (includeSecret) record.apiKey else PLACEHOLDER_KEY
    val base = (details.url.ifBlank { presets[record.provider].orEmpty() }).trimEnd('/')
    val modelId = model.ifBlank { details.model.ifBlank { details.models.firstOrNull().orEmpty() } }
    val headers = parseCustomHeaders(details.headers)
    val providerName = record.label.ifBlank { record.provider }
    return when (format.lowercase()) {
        "env" -> buildString {
            appendLine("# PixKey export · $providerName · ${EXPORT_PRESETS.first { it.format == "env" }.verifiedOn}")
            appendLine("OPENAI_API_KEY=${envQuote(key)}")
            appendLine("OPENAI_BASE_URL=${envQuote(base)}")
            if (modelId.isNotBlank()) appendLine("OPENAI_MODEL=${envQuote(modelId)}")
            headers.forEach { (name, value) ->
                val envName = "OPENAI_HEADER_" + name.uppercase().replace(Regex("[^A-Z0-9]"), "_")
                appendLine("$envName=${envQuote(value)}")
            }
        }.trimEnd()
        "json" -> buildJsonObject {
            put("provider", record.provider)
            put("label", providerName)
            put("baseUrl", base)
            put("apiKey", key)
            put("model", modelId)
            put("apiFormat", details.apiFormat)
            if (headers.isNotEmpty()) putJsonObject("headers") { headers.forEach { (n, v) -> put(n, v) } }
        }.toString()
        "yaml" -> buildString {
            appendLine("# PixKey export · verified ${EXPORT_PRESETS.first { it.format == "yaml" }.verifiedOn}")
            appendLine("provider: ${yamlQuote(record.provider)}")
            appendLine("base_url: ${yamlQuote(base)}")
            appendLine("api_key: ${yamlQuote(key)}")
            appendLine("model: ${yamlQuote(modelId)}")
            if (headers.isNotEmpty()) {
                appendLine("headers:")
                headers.forEach { (n, v) -> appendLine("  ${yamlQuote(n)}: ${yamlQuote(v)}") }
            }
        }.trimEnd()
        "bash" -> buildString {
            appendLine("# PixKey export · source this file or run it in a shell")
            appendLine("export OPENAI_API_KEY=${bashQuote(key)}")
            appendLine("export OPENAI_BASE_URL=${bashQuote(base)}")
            if (modelId.isNotBlank()) appendLine("export OPENAI_MODEL=${bashQuote(modelId)}")
            headers.forEach { (n, v) ->
                val envName = "OPENAI_HEADER_" + n.uppercase().replace(Regex("[^A-Z0-9]"), "_")
                appendLine("export $envName=${bashQuote(v)}")
            }
        }.trimEnd()
        "powershell" -> buildString {
            appendLine("# PixKey export · PowerShell")
            appendLine("\$env:OPENAI_API_KEY=${psQuote(key)}")
            appendLine("\$env:OPENAI_BASE_URL=${psQuote(base)}")
            if (modelId.isNotBlank()) appendLine("\$env:OPENAI_MODEL=${psQuote(modelId)}")
            headers.forEach { (n, v) ->
                val envName = "OPENAI_HEADER_" + n.uppercase().replace(Regex("[^A-Z0-9]"), "_")
                appendLine("\$env:$envName=${psQuote(v)}")
            }
        }.trimEnd()
        "opencode" -> buildJsonObject {
            put("\$schema", "https://opencode.ai/config.json")
            putJsonObject("provider") {
                putJsonObject("pixkey") {
                    put("npm", "@ai-sdk/openai-compatible")
                    put("name", providerName)
                    putJsonObject("options") {
                        put("baseURL", base)
                        put("apiKey", key)
                        if (headers.isNotEmpty()) putJsonObject("headers") { headers.forEach { (n, v) -> put(n, v) } }
                    }
                    putJsonObject("models") {
                        putJsonObject(modelId.ifBlank { "model" }) { put("name", modelId.ifBlank { providerName }) }
                    }
                }
            }
        }.toString()
        "cline" -> buildJsonObject {
            putJsonObject("providers") {
                putJsonObject("openai-compatible") {
                    putJsonObject("settings") {
                        put("provider", "openai-compatible")
                        put("client", "openai-compatible")
                        put("protocol", "openai-chat")
                        put("baseUrl", base)
                        put("apiKey", key)
                        put("model", modelId)
                    }
                    put("updatedAt", "2026-12-20T00:00:00.000Z")
                    put("tokenSource", "manual")
                }
            }
            put("lastUsedProvider", "openai-compatible")
        }.toString()
        "roo" -> buildJsonObject {
            put("apiProvider", "openai")
            put("openAiApiKey", key)
            put("openAiBaseUrl", base)
            put("openAiModelId", modelId)
        }.toString()
        "continue" -> buildString {
            appendLine("name: PixKey")
            appendLine("version: 1.0.0")
            appendLine("schema: v1")
            appendLine("models:")
            appendLine("  - name: ${yamlQuote(providerName)}")
            appendLine("    provider: openai")
            appendLine("    model: ${yamlQuote(modelId)}")
            appendLine("    apiBase: ${yamlQuote(base)}")
            appendLine("    apiKey: ${yamlQuote(key)}")
            appendLine("    roles:")
            appendLine("      - chat")
            appendLine("      - edit")
            appendLine("      - apply")
            if (headers.isNotEmpty()) {
                appendLine("    requestOptions:")
                appendLine("      headers:")
                headers.forEach { (n, v) -> appendLine("        ${yamlQuote(n)}: ${yamlQuote(v)}") }
            }
        }.trimEnd()
        "aider" -> buildString {
            appendLine("# .aider.conf.yml · keep the key in .env when this file is in a repository")
            appendLine("model: ${yamlQuote(if (modelId.isBlank()) "" else "openai/$modelId")}")
            appendLine("openai-api-base: ${yamlQuote(base)}")
            appendLine("openai-api-key: ${yamlQuote(key)}")
        }.trimEnd()
        else -> buildString {
            appendLine("PixKey provider configuration")
            appendLine("Provider: $providerName")
            appendLine("Base URL: $base")
            appendLine("Model: $modelId")
            appendLine("API key: $key")
            appendLine("API format: ${details.apiFormat}")
            if (headers.isNotEmpty()) appendLine("Custom headers:\n" + headers.joinToString("\n") { "  ${it.first}: ${it.second}" })
        }.trimEnd()
    }
}

fun maskedPreview(text: String, secrets: List<String>): String = redactSecrets(text, secrets)

// ---------------------------------------------------------------------------
// Backup format v2 (encrypted, authenticated, versioned) + legacy v1 import
// ---------------------------------------------------------------------------

@Serializable
data class BackupPayload(
    val version: Int = 2,
    val exportedAt: Long = 0L,
    val appVersion: String = APP_VERSION_NAME,
    val credentials: List<CredentialRecord> = emptyList(),
    val settings: Map<String, String> = emptyMap(),
    val favorites: List<String> = emptyList(),
    val usage: List<UsageEvent> = emptyList(),
    val nativeArchiveBase64: String = "",
)

@Serializable
data class BackupEnvelope(
    val format: String = "pixkey-backup",
    val version: Int = 2,
    val kdf: String = "PBKDF2-HMAC-SHA256",
    val iterations: Int = 600_000,
    val salt: String,
    val cipher: String = "AES-256-GCM",
    val iv: String,
    val data: String,
    val createdAt: Long = 0L,
)

class BackupException(message: String, val kind: Kind) : Exception(message) {
    enum class Kind { WRONG_PASSWORD_OR_TAMPER, BAD_FORMAT, UNSUPPORTED_VERSION, EMPTY_PASSWORD }
}

private fun deriveBackupKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
    val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
    return try {
        SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
    } finally {
        spec.clearPassword()
    }
}

private fun backupAad(iterations: Int): ByteArray = "pixkey-backup|v2|$iterations".toByteArray(Charsets.UTF_8)

fun sealBackup(payload: BackupPayload, password: String, iterations: Int = 600_000): String {
    if (password.length < 12) throw BackupException("Backup password must have at least 12 characters.", BackupException.Kind.EMPTY_PASSWORD)
    val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, deriveBackupKey(password, salt, iterations))
    val aad = backupAad(iterations)
    cipher.updateAAD(aad)
    val plain = PKJson.encodeToString(BackupPayload.serializer(), payload).toByteArray(Charsets.UTF_8)
    val encrypted = cipher.doFinal(plain)
    val b64 = Base64.getEncoder()
    val envelope = BackupEnvelope(
        salt = b64.encodeToString(salt),
        iv = b64.encodeToString(cipher.iv),
        data = b64.encodeToString(encrypted),
        iterations = iterations,
        createdAt = System.currentTimeMillis(),
    )
    return PKJson.encodeToString(BackupEnvelope.serializer(), envelope)
}

fun openBackup(raw: String, password: String): BackupPayload {
    if (password.isEmpty()) throw BackupException("Enter the backup password.", BackupException.Kind.EMPTY_PASSWORD)
    val root = runCatching { PKJson.parseToJsonElement(raw).jsonObject }.getOrNull()
        ?: throw BackupException("This file is not a PixKey backup.", BackupException.Kind.BAD_FORMAT)
    val version = (root["version"] as? JsonPrimitive)?.intOrNull ?: 1
    return when (version) {
        1 -> openLegacyBackupV1(raw, password)
        2 -> {
            val env = runCatching { PKJson.decodeFromJsonElement(BackupEnvelope.serializer(), root) }.getOrNull()
                ?: throw BackupException("Backup header is damaged.", BackupException.Kind.BAD_FORMAT)
            if (env.kdf != "PBKDF2-HMAC-SHA256" || env.cipher != "AES-256-GCM" || env.iterations < 100_000) {
                throw BackupException("Unsupported backup encryption parameters.", BackupException.Kind.UNSUPPORTED_VERSION)
            }
            try {
                val salt = Base64.getDecoder().decode(env.salt)
                val iv = Base64.getDecoder().decode(env.iv)
                if (iv.size != 12) throw BackupException("Backup IV is invalid.", BackupException.Kind.BAD_FORMAT)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, deriveBackupKey(password, salt, env.iterations), GCMParameterSpec(128, iv))
                cipher.updateAAD(backupAad(env.iterations))
                val plain = cipher.doFinal(Base64.getDecoder().decode(env.data))
                PKJson.decodeFromString(BackupPayload.serializer(), String(plain, Charsets.UTF_8))
            } catch (e: BackupException) {
                throw e
            } catch (e: AEADBadTagException) {
                throw BackupException("Wrong backup password or the file was changed.", BackupException.Kind.WRONG_PASSWORD_OR_TAMPER)
            } catch (e: Exception) {
                throw BackupException("Wrong backup password or the file is damaged.", BackupException.Kind.WRONG_PASSWORD_OR_TAMPER)
            }
        }
        else -> throw BackupException("Backup version $version is not supported by this app.", BackupException.Kind.UNSUPPORTED_VERSION)
    }
}

fun openLegacyBackupV1(raw: String, password: String): BackupPayload {
    val root = runCatching { PKJson.parseToJsonElement(raw).jsonObject }.getOrNull()
        ?: throw BackupException("This file is not a PixKey backup.", BackupException.Kind.BAD_FORMAT)
    val version = (root["version"] as? JsonPrimitive)?.intOrNull ?: 1
    if (version != 1) return openBackup(raw, password)
    try {
        val salt = Base64.getDecoder().decode(root.getValue("salt").jsonPrimitive.content)
        val iv = Base64.getDecoder().decode(root.getValue("iv").jsonPrimitive.content)
        val data = Base64.getDecoder().decode(root.getValue("data").jsonPrimitive.content)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveBackupKey(password, salt, 600_000), GCMParameterSpec(128, iv))
        val rows = PKJson.parseToJsonElement(String(cipher.doFinal(data), Charsets.UTF_8)).jsonArray
        val credentials = rows.map { rowEl ->
            val row = rowEl.jsonArray
            CredentialRecord(
                id = row.getOrNull(0)?.jsonPrimitive?.content ?: "",
                provider = row.getOrNull(1)?.jsonPrimitive?.content ?: "",
                label = row.getOrNull(2)?.jsonPrimitive?.content ?: "",
                apiKey = row.getOrNull(3)?.jsonPrimitive?.content ?: "",
                tags = row.getOrNull(4)?.jsonPrimitive?.content ?: "",
                notes = row.getOrNull(5)?.jsonPrimitive?.content ?: "",
                agents = row.getOrNull(6)?.jsonPrimitive?.content ?: "",
                expiry = row.getOrNull(7)?.jsonPrimitive?.content ?: "",
                details = row.getOrNull(8)?.jsonPrimitive?.content ?: "{}",
            )
        }
        return BackupPayload(version = 2, exportedAt = System.currentTimeMillis(), credentials = credentials)
    } catch (e: AEADBadTagException) {
        throw BackupException("Wrong backup password or the file was changed.", BackupException.Kind.WRONG_PASSWORD_OR_TAMPER)
    } catch (e: Exception) {
        throw BackupException("Wrong backup password or the file is damaged.", BackupException.Kind.WRONG_PASSWORD_OR_TAMPER)
    }
}

// ---------------------------------------------------------------------------
// Migration verification and duplicate detection (v2 -> v3, idempotent)
// ---------------------------------------------------------------------------

data class MigrationReport(
    val sourceCount: Int,
    val targetCount: Int,
    val missingIds: List<String>,
    val changedSecrets: List<String>,
    val ok: Boolean,
)

fun upgradeRecordV2ToV3(old: CredentialRecord): CredentialRecord {
    val d = parseDetails(old.details)
    return old.copy(
        email = old.email,
        apiFormat = old.apiFormat.ifBlank { d.apiFormat.ifBlank { "openai" } },
        dashboardUrl = old.dashboardUrl,
        plan = old.plan,
        modelIds = old.modelIds,
        createdAt = old.createdAt,
        updatedAt = old.updatedAt,
        details = d.encode(),
    )
}

fun verifyMigration(source: List<CredentialRecord>, target: List<CredentialRecord>): MigrationReport {
    val targetById = target.associateBy { it.id }
    val missing = source.filter { it.id !in targetById }.map { it.id }
    val changed = source.filter { rec -> targetById[rec.id]?.apiKey != rec.apiKey }.map { it.id }
    return MigrationReport(
        sourceCount = source.size,
        targetCount = target.size,
        missingIds = missing,
        changedSecrets = changed,
        ok = missing.isEmpty() && changed.isEmpty() && target.size >= source.size,
    )
}

fun mergeCredentialRecords(existing: List<CredentialRecord>, incoming: List<CredentialRecord>, replace: Boolean): List<CredentialRecord> {
    if (replace) return incoming.distinctBy { it.id }
    val out = existing.toMutableList()
    val ids = existing.map { it.id }.toMutableSet()
    for (record in incoming) {
        if (ids.add(record.id)) out += record
    }
    return out
}

fun duplicateGroups(records: List<CredentialRecord>): List<List<CredentialRecord>> {
    val groups = linkedMapOf<String, MutableList<CredentialRecord>>()
    for (r in records) {
        if (r.apiKey.isBlank()) continue
        val key = sha256Hex(r.provider.trim().lowercase() + "|" + r.apiKey)
        groups.getOrPut(key) { mutableListOf() } += r
    }
    return groups.values.filter { it.size > 1 }
}

// ---------------------------------------------------------------------------
// Client-side secret box encryption for non-vault preferences (WebDAV password)
// ---------------------------------------------------------------------------

fun aesGcmSeal(key: ByteArray, plain: String, aad: String = "pixkey-prefs"): String {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    val secret = SecretKeySpec(key.copyOf(32), "AES")
    cipher.init(Cipher.ENCRYPT_MODE, secret)
    cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
    val out = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    return Base64.getEncoder().encodeToString(out)
}

fun aesGcmOpen(key: ByteArray, sealed: String, aad: String = "pixkey-prefs"): String {
    val bytes = Base64.getDecoder().decode(sealed)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    val secret = SecretKeySpec(key.copyOf(32), "AES")
    cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
    cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
    return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
}

fun parseReminderOffsets(raw: String): List<Int> =
    raw.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 0..3650 }.distinct().sortedDescending()

