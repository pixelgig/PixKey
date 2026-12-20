package com.pixelgig.pixkey

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Result of a free, read-only provider check. No paid inference calls are ever made here. */
data class ProviderCheckResult(
    val statusKind: String,
    val statusText: String,
    val models: List<String> = emptyList(),
    val modelMeta: Map<String, ModelMeta> = emptyMap(),
    val rateLimits: List<RateLimit> = emptyList(),
    val quotas: List<QuotaSpec> = emptyList(),
    val reachable: Boolean = false,
    val modelsFetched: Boolean = false,
)

private val httpClient = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .callTimeout(30, TimeUnit.SECONDS)
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(25, TimeUnit.SECONDS)
    .retryOnConnectionFailure(false)
    .build()

private class HttpResult(val code: Int, val body: String, val headers: Map<String, List<String>>)

private class CheckFailure(val kind: String, message: String) : Exception(message)

private fun CredentialRecord.authHeader(): String = "Bearer $apiKey"

private fun safeGet(record: CredentialRecord, path: String): HttpResult {
    val base = record.baseUrl()
    if (!isValidHttpsUrl(base)) throw CheckFailure("unknown", "Base URL must be HTTPS.")
    val url = (base.trimEnd('/') + "/" + path.trimStart('/'))
    val builder = Request.Builder().url(url).get().header("Authorization", record.authHeader())
    builder.header("Accept", "application/json")
    val headers = parseCustomHeaders(parseDetails(record.details).headers)
    for ((name, value) in headers) builder.header(name, value)
    try {
        httpClient.newCall(builder.build()).execute().use { response ->
            val body = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
            val headerMap = response.headers.toMultimap()
            if (response.isRedirect) {
                throw CheckFailure("redirect", "Unexpected redirect was blocked.")
            }
            return HttpResult(response.code, body, headerMap)
        }
    } catch (e: CheckFailure) {
        throw e
    } catch (e: UnknownHostException) {
        throw CheckFailure("offline", "Offline or host not found.")
    } catch (e: IOException) {
        throw CheckFailure("offline", "Network unavailable.")
    } catch (e: Exception) {
        throw CheckFailure("unknown", "Check failed: ${e.javaClass.simpleName}")
    }
}

private fun classify(code: Int): CheckFailure = when (code) {
    401 -> CheckFailure("rejected", "Credential rejected (HTTP 401).")
    403 -> CheckFailure("denied", "Access denied (HTTP 403).")
    404 -> CheckFailure("unknown", "Endpoint not found (HTTP 404).")
    429 -> CheckFailure("throttled", "Rate limited (HTTP 429).")
    in 300..399 -> CheckFailure("redirect", "Unexpected redirect was blocked.")
    in 500..599 -> CheckFailure("outage", "Provider outage (HTTP $code).")
    else -> CheckFailure("unknown", "Provider returned HTTP $code.")
}

private fun parseMoney(text: String?): Double? = text?.trim()?.toDoubleOrNull()

private fun parseOpenRouterModels(body: String, now: Long): Pair<List<String>, Map<String, ModelMeta>> {
    val root = runCatching { PKJson.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList<String>() to emptyMap()
    val data = (root["data"] as? JsonArray) ?: return emptyList<String>() to emptyMap()
    val ids = mutableListOf<String>()
    val meta = linkedMapOf<String, ModelMeta>()
    for (el in data) {
        val obj = el as? JsonObject ?: continue
        val id = (obj["id"] as? JsonPrimitive)?.content ?: continue
        if (id.isBlank()) continue
        ids += id
        val context = (obj["context_length"] as? JsonPrimitive)?.intOrNull
        val arch = obj["architecture"] as? JsonObject
        val inputs = (arch?.get("input_modalities") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.lowercase() } ?: emptyList()
        val outputs = (arch?.get("output_modalities") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.lowercase() } ?: emptyList()
        val params = (obj["supported_parameters"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.lowercase() } ?: emptyList()
        val pricing = obj["pricing"] as? JsonObject
        val promptPrice = parseMoney((pricing?.get("prompt") as? JsonPrimitive)?.content)?.let { it * 1_000_000.0 }
        val completionPrice = parseMoney((pricing?.get("completion") as? JsonPrimitive)?.content)?.let { it * 1_000_000.0 }
        val lowerId = id.lowercase()
        val category = when {
            outputs.any { it.contains("image") } -> "image"
            outputs.any { it.contains("video") } -> "video"
            outputs.any { it.contains("audio") || it.contains("speech") } && !outputs.any { it.contains("text") } -> "audio"
            lowerId.contains("embed") || (arch?.get("modality") as? JsonPrimitive)?.content?.lowercase()?.contains("embedding") == true -> "embeddings"
            else -> "chat"
        }
        val free = if (promptPrice != null && completionPrice != null) promptPrice == 0.0 && completionPrice == 0.0 else null
        val vision = if (inputs.isNotEmpty()) inputs.any { it.contains("image") } else null
        val tools = if (params.isNotEmpty()) params.any { it == "tools" || it == "tool_choice" || it == "function_calling" } else null
        val reasoning = if (params.isNotEmpty()) params.any { it.contains("reasoning") } else null
        meta[id] = ModelMeta(
            id = id,
            contextLength = context,
            category = category,
            free = free,
            vision = vision,
            tools = tools,
            reasoning = reasoning,
            coding = null, // not published by the listing; stays unknown
            inputPricePerM = promptPrice,
            outputPricePerM = completionPrice,
            publishedAt = now,
            source = "OpenRouter model listing",
        )
    }
    return ids.distinct().sorted() to meta
}

private fun parseGenericModels(body: String): List<String> {
    val root = runCatching { PKJson.parseToJsonElement(body) }.getOrNull()
    val array = when (root) {
        is JsonObject -> (root["data"] as? JsonArray) ?: (root["models"] as? JsonArray)
        is JsonArray -> root
        else -> null
    } ?: return emptyList()
    return array.mapNotNull { el ->
        when (el) {
            is JsonPrimitive -> el.content
            is JsonObject -> (el["id"] as? JsonPrimitive)?.content ?: (el["name"] as? JsonPrimitive)?.content
            else -> null
        }?.takeIf { it.isNotBlank() }
    }.distinct().sorted()
}

private fun rateLimitsFrom(headers: Map<String, List<String>>, now: Long): List<RateLimit> {
    val out = mutableListOf<RateLimit>()
    for ((rawName, values) in headers) {
        val name = rawName.lowercase()
        if (!name.startsWith("x-ratelimit-") && !name.startsWith("ratelimit-")) continue
        val value = values.joinToString(", ")
        val short = name.removePrefix("x-ratelimit-").removePrefix("ratelimit-")
        out += RateLimit(name = short, value = value, timestamp = now, source = "live")
    }
    return out.sortedBy { it.name }
}

private fun parseCurrencyQuota(record: CredentialRecord, body: String, now: Long): List<QuotaSpec> {
    val root = runCatching { PKJson.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
    return when (record.provider.lowercase()) {
        "openrouter" -> {
            val data = root["data"] as? JsonObject ?: return emptyList()
            val total = (data["total_credits"] as? JsonPrimitive)?.doubleOrNull
            val usage = (data["total_usage"] as? JsonPrimitive)?.doubleOrNull
            if (total != null && usage != null) {
                listOf(
                    QuotaSpec(
                        unit = "currency", period = "balance", currency = "USD",
                        limit = total, used = usage, remaining = total - usage,
                        source = "live", updatedAt = now, resetsAt = null,
                        note = "Account-wide credits from OpenRouter /credits",
                    )
                )
            } else emptyList()
        }
        "deepseek" -> {
            val infos = root["balance_infos"] as? JsonArray ?: return emptyList()
            infos.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val currency = (obj["currency"] as? JsonPrimitive)?.content ?: "CNY"
                val total = (obj["total_balance"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: return@mapNotNull null
                QuotaSpec(
                    unit = "currency", period = "balance", currency = currency.uppercase(),
                    limit = null, used = null, remaining = total,
                    source = "live", updatedAt = now,
                    note = "Account-wide balance from DeepSeek /user/balance",
                )
            }
        }
        else -> emptyList()
    }
}

/**
 * Free read-only credential check: model list, optional account quota and rate-limit headers.
 * Public model listings never prove credential validity, so only provider-specific authenticated
 * endpoints (OpenRouter /key, DeepSeek balance) report "verified".
 */
suspend fun checkCredential(record: CredentialRecord, checkQuota: Boolean = true): ProviderCheckResult = withContext(Dispatchers.IO) {
    val details = parseDetails(record.details)
    val now = System.currentTimeMillis()
    if (record.expiry.isNotBlank()) {
        val date = runCatching { java.time.LocalDate.parse(record.expiry.trim()) }.getOrNull()
        if (date != null && date.isBefore(java.time.LocalDate.now())) {
            return@withContext ProviderCheckResult("expired", "Saved expiry date has passed.")
        }
    }
    try {
        val providerKey = record.provider.lowercase()
        var verifiedText: String? = null
        // Authenticated, free endpoint checks (no paid calls).
        if (providerKey == "openrouter") {
            val res = safeGet(record, "key")
            if (res.code == 200) {
                verifiedText = "Credential accepted by OpenRouter /key"
            } else throw classify(res.code)
        } else if (providerKey == "deepseek" && checkQuota) {
            val res = safeGet(record, "user/balance")
            if (res.code != 200) throw classify(res.code)
            verifiedText = "Credential accepted by DeepSeek /user/balance"
        }
        val fresh = record.copy(details = details.copy(rateLimits = emptyList()).encode())
        val modelsRes = safeGet(fresh, "models")
        if (modelsRes.code != 200) throw classify(modelsRes.code)
        val (ids, meta) = if (providerKey == "openrouter") parseOpenRouterModels(modelsRes.body, now) else parseGenericModels(modelsRes.body) to emptyMap()
        val rates = rateLimitsFrom(modelsRes.headers, now)
        val quotas = mutableListOf<QuotaSpec>()
        if (checkQuota) {
            when (providerKey) {
                "openrouter" -> runCatching { safeGet(fresh, "credits") }.getOrNull()?.takeIf { it.code == 200 }?.let { quotas += parseCurrencyQuota(record, it.body, now) }
                "deepseek" -> runCatching { safeGet(fresh, "user/balance") }.getOrNull()?.takeIf { it.code == 200 }?.let { quotas += parseCurrencyQuota(record, it.body, now) }
                else -> Unit
            }
        }
        val statusKind: String
        val statusText: String
        if (verifiedText != null) {
            statusKind = "verified"
            statusText = verifiedText
        } else {
            statusKind = "unknown"
            statusText = "Model list reachable (${ids.size} models). Public listings cannot prove credential validity."
        }
        ProviderCheckResult(
            statusKind = statusKind,
            statusText = statusText,
            models = ids,
            modelMeta = meta,
            rateLimits = rates,
            quotas = quotas,
            reachable = true,
            modelsFetched = true,
        )
    } catch (e: CheckFailure) {
        ProviderCheckResult(statusKind = e.kind, statusText = redactSecrets(e.message ?: "Check failed.", listOf(record.apiKey)))
    } catch (e: Exception) {
        ProviderCheckResult(statusKind = "unknown", statusText = redactSecrets("Check failed: ${e.javaClass.simpleName}", listOf(record.apiKey)))
    }
}

/** Merge a check result into the credential's encrypted details. Never invents data. */
fun applyCheckResult(record: CredentialRecord, result: ProviderCheckResult, now: Long = System.currentTimeMillis()): CredentialRecord {
    val d = parseDetails(record.details)
    val mergedMeta = d.modelMeta.toMutableMap()
    for ((id, meta) in result.modelMeta) {
        val old = mergedMeta[id]
        mergedMeta[id] = if (old == null) meta else meta.copy(
            coding = meta.coding ?: old.coding,
            contextLength = meta.contextLength ?: old.contextLength,
        )
    }
    val liveQuotas = result.quotas
    val kept = d.quotas.filter { it.source.lowercase() != "live" }
    val models = if (result.modelsFetched) result.models else d.models
    val newDetails = d.copy(
        models = models,
        modelMeta = mergedMeta,
        quotas = kept + liveQuotas,
        status = result.statusText,
        statusKind = result.statusKind,
        checkedAt = now,
        lastRefresh = if (result.reachable) now else d.lastRefresh,
        refreshError = if (result.reachable) "" else result.statusText,
        live = if (result.quotas.isNotEmpty()) result.quotas.joinToString("\n") { q ->
            (if (q.unit == "currency") "${q.currency} " else "") + fmtNumber(q.remaining ?: q.limit ?: 0.0)
        } else d.live,
        rateLimits = if (result.rateLimits.isNotEmpty()) result.rateLimits else d.rateLimits,
    )
    return record.copy(details = newDetails.encode(), updatedAt = now)
}

fun healthLabel(statusKind: String): String = when (statusKind) {
    "verified" -> "Verified"
    "unknown" -> "Unknown"
    "rejected" -> "Credential rejected"
    "denied" -> "Access denied"
    "throttled" -> "Throttled"
    "offline" -> "Offline"
    "outage" -> "Provider outage"
    "expired" -> "Expired"
    "redirect" -> "Redirect blocked"
    else -> "Unknown"
}

fun healthColorKey(statusKind: String): String = when (statusKind) {
    "verified" -> "ok"
    "unknown" -> "muted"
    "rejected", "denied", "expired", "outage", "redirect" -> "error"
    "throttled", "offline" -> "warn"
    else -> "muted"
}
