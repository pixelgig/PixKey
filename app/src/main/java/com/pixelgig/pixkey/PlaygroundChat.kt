package com.pixelgig.pixkey

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** A single message in the built-in PixKey Playground chat. */
data class PlaygroundMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String, // "user" | "assistant"
    val content: String,
    val modelId: String = "",
    val provider: String = "",
    val ttftMs: Long? = null,
    val totalMs: Long? = null,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val error: String = "",
    val streaming: Boolean = false,
)

data class PlaygroundRequestOptions(
    val systemPrompt: String = "",
    val temperature: Float = 0.7f,
    val maxTokens: Int = 0, // 0 = provider default
)

data class PlaygroundStreamResult(
    val text: String,
    val ttftMs: Long?,
    val totalMs: Long,
    val promptTokens: Int,
    val completionTokens: Int,
)

private val playgroundHttpClient = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(120, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .retryOnConnectionFailure(false)
    .build()

private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

/**
 * Streams a chat completion directly using the given Vault [CredentialRecord] and [modelId].
 * Supports OpenAI-compatible (`/chat/completions`), Anthropic (`/messages`), and Google Gemini
 * native (`streamGenerateContent?alt=sse`) formats without launching any external activity.
 */
suspend fun streamPlaygroundChat(
    record: CredentialRecord,
    modelId: String,
    history: List<PlaygroundMessage>,
    options: PlaygroundRequestOptions,
    onDelta: suspend (String) -> Unit,
): Result<PlaygroundStreamResult> = withContext(Dispatchers.IO) {
    val apiKey = record.apiKey
    if (!record.enabled) return@withContext Result.failure(IllegalStateException("This credential is disabled. Enable it in Vault first."))
    if (apiKey.isBlank()) return@withContext Result.failure(IllegalStateException("This credential has no API key."))
    if (modelId.isBlank()) return@withContext Result.failure(IllegalStateException("Select a model before sending a message."))

    val details = parseDetails(record.details)
    val format = details.apiFormat.ifBlank { record.apiFormat }.lowercase()
    val customHeaders = parseCustomHeaders(details.headers)

    val (url, requestBody, headerSetup) = when (format) {
        "anthropic" -> buildAnthropicRequest(record, modelId, history, options)
        "google" -> buildGeminiRequest(record, modelId, history, options)
        else -> buildOpenAiRequest(record, modelId, history, options)
    } ?: return@withContext Result.failure(IllegalStateException("Enter a valid HTTPS base URL in Vault before chatting."))

    val reqBuilder = Request.Builder()
        .url(url)
        .post(requestBody.toRequestBody(JSON_MEDIA_TYPE))
        .header("Accept", "text/event-stream, application/json")
    headerSetup(reqBuilder)
    for ((name, value) in customHeaders) {
        if (name.isNotBlank()) reqBuilder.header(name, value)
    }

    val call = playgroundHttpClient.newCall(reqBuilder.build())
    val startedAt = System.currentTimeMillis()
    var ttftMs: Long? = null
    var promptTokens = 0
    var completionTokens = 0
    val accumulated = StringBuilder()

    try {
        call.execute().use { response ->
            val contentType = response.header("Content-Type").orEmpty().lowercase()
            if (response.isRedirect) {
                return@withContext Result.failure(IllegalStateException("Unexpected redirect was blocked (HTTP ${response.code})."))
            }
            if (!response.isSuccessful) {
                val errBody = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                val detail = extractErrorMessage(errBody)
                val msg = when (response.code) {
                    401 -> "Authentication failed (HTTP 401)."
                    403 -> "Access denied (HTTP 403)."
                    404 -> "Endpoint or model not found (HTTP 404)."
                    429 -> "Rate limited (HTTP 429)."
                    in 500..599 -> "Provider error (HTTP ${response.code})."
                    else -> "Request failed (HTTP ${response.code})."
                }
                val combined = if (detail.isNotBlank()) "$msg $detail" else msg
                return@withContext Result.failure(IllegalStateException(redactSecrets(combined, listOf(apiKey))))
            }

            val body = response.body ?: return@withContext Result.failure(IllegalStateException("Empty response body from provider."))

            if (contentType.contains("application/json") && !contentType.contains("text/event-stream")) {
                val raw = body.string()
                val parsed = parseNonStreamingResponse(format, raw)
                if (parsed.text.isNotEmpty()) {
                    ttftMs = System.currentTimeMillis() - startedAt
                    accumulated.append(parsed.text)
                    onDelta(parsed.text)
                }
                promptTokens = parsed.promptTokens
                completionTokens = parsed.completionTokens
            } else {
                val reader = body.charStream().buffered()
                while (coroutineContext.isActive) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith(":") || trimmed.startsWith("event:")) continue
                    if (!trimmed.startsWith("data:")) continue
                    val data = trimmed.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") {
                        if (data == "[DONE]") break
                        continue
                    }
                    val chunk = parseStreamChunk(format, data)
                    if (chunk.promptTokens > 0) promptTokens = chunk.promptTokens
                    if (chunk.completionTokens > 0) completionTokens = chunk.completionTokens
                    if (chunk.error.isNotBlank()) {
                        return@withContext Result.failure(IllegalStateException(redactSecrets(chunk.error, listOf(apiKey))))
                    }
                    if (chunk.delta.isNotEmpty()) {
                        if (ttftMs == null) ttftMs = System.currentTimeMillis() - startedAt
                        accumulated.append(chunk.delta)
                        onDelta(chunk.delta)
                    }
                }
                if (!coroutineContext.isActive) {
                    call.cancel()
                }
            }
        }
        val totalMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
        Result.success(
            PlaygroundStreamResult(
                text = accumulated.toString(),
                ttftMs = ttftMs,
                totalMs = totalMs,
                promptTokens = promptTokens,
                completionTokens = completionTokens,
            )
        )
    } catch (e: UnknownHostException) {
        Result.failure(IllegalStateException("Offline or host not found."))
    } catch (e: IOException) {
        if (!coroutineContext.isActive) {
            val totalMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
            Result.success(PlaygroundStreamResult(accumulated.toString(), ttftMs, totalMs, promptTokens, completionTokens))
        } else {
            Result.failure(IllegalStateException(redactSecrets("Network error: ${e.message ?: e.javaClass.simpleName}", listOf(apiKey))))
        }
    } catch (e: Exception) {
        Result.failure(IllegalStateException(redactSecrets("Request failed: ${e.message ?: e.javaClass.simpleName}", listOf(apiKey))))
    }
}

private data class BuiltRequest(
    val url: String,
    val body: String,
    val applyHeaders: (Request.Builder) -> Unit,
)

private fun buildOpenAiRequest(
    record: CredentialRecord,
    modelId: String,
    history: List<PlaygroundMessage>,
    options: PlaygroundRequestOptions,
): BuiltRequest? {
    val base = record.baseUrl().ifBlank { presets[record.provider] ?: presets["Custom"].orEmpty() }.trimEnd('/')
    if (!isValidHttpsUrl(base)) return null
    val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"

    val payload = buildJsonObject {
        put("model", modelId)
        put("stream", true)
        put("temperature", options.temperature.toDouble())
        if (options.maxTokens > 0) put("max_tokens", options.maxTokens)
        putJsonArray("messages") {
            if (options.systemPrompt.isNotBlank()) {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", options.systemPrompt.trim())
                })
            }
            for (msg in history) {
                if (msg.error.isNotBlank() && msg.content.isBlank()) continue
                add(buildJsonObject {
                    put("role", msg.role)
                    put("content", msg.content)
                })
            }
        }
    }.toString()

    return BuiltRequest(url, payload) { req ->
        req.header("Authorization", "Bearer ${record.apiKey}")
    }
}

private fun buildAnthropicRequest(
    record: CredentialRecord,
    modelId: String,
    history: List<PlaygroundMessage>,
    options: PlaygroundRequestOptions,
): BuiltRequest? {
    val base = record.baseUrl().ifBlank { "https://api.anthropic.com/v1" }.trimEnd('/')
    if (!isValidHttpsUrl(base)) return null
    val url = if (base.endsWith("/messages")) base else "$base/messages"

    val payload = buildJsonObject {
        put("model", modelId)
        put("stream", true)
        put("max_tokens", if (options.maxTokens > 0) options.maxTokens else 2048)
        put("temperature", options.temperature.toDouble())
        if (options.systemPrompt.isNotBlank()) put("system", options.systemPrompt.trim())
        putJsonArray("messages") {
            for (msg in history) {
                if (msg.error.isNotBlank() && msg.content.isBlank()) continue
                add(buildJsonObject {
                    put("role", if (msg.role == "assistant") "assistant" else "user")
                    put("content", msg.content)
                })
            }
        }
    }.toString()

    return BuiltRequest(url, payload) { req ->
        req.header("x-api-key", record.apiKey)
        req.header("anthropic-version", "2023-06-01")
    }
}

private fun buildGeminiRequest(
    record: CredentialRecord,
    modelId: String,
    history: List<PlaygroundMessage>,
    options: PlaygroundRequestOptions,
): BuiltRequest? {
    val rawBase = record.baseUrl().ifBlank { "https://generativelanguage.googleapis.com/v1beta" }.trimEnd('/')
    val base = rawBase.removeSuffix("/openai").trimEnd('/')
    if (!isValidHttpsUrl(base)) return null
    val cleanModel = modelId.removePrefix("models/")
    val url = "$base/models/$cleanModel:streamGenerateContent?alt=sse"

    val payload = buildJsonObject {
        if (options.systemPrompt.isNotBlank()) {
            putJsonObject("systemInstruction") {
                putJsonArray("parts") {
                    add(buildJsonObject { put("text", options.systemPrompt.trim()) })
                }
            }
        }
        putJsonArray("contents") {
            for (msg in history) {
                if (msg.error.isNotBlank() && msg.content.isBlank()) continue
                add(buildJsonObject {
                    put("role", if (msg.role == "assistant") "model" else "user")
                    putJsonArray("parts") {
                        add(buildJsonObject { put("text", msg.content) })
                    }
                })
            }
        }
        putJsonObject("generationConfig") {
            put("temperature", options.temperature.toDouble())
            if (options.maxTokens > 0) put("maxOutputTokens", options.maxTokens)
        }
    }.toString()

    return BuiltRequest(url, payload) { req ->
        req.header("x-goog-api-key", record.apiKey)
    }
}

private data class ParsedChunk(
    val delta: String = "",
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val error: String = "",
)

private fun parseStreamChunk(format: String, json: String): ParsedChunk {
    val root = runCatching { PKJson.parseToJsonElement(json).jsonObject }.getOrNull() ?: return ParsedChunk()
    (root["error"] as? JsonObject)?.let { err ->
        val msg = (err["message"] as? JsonPrimitive)?.content.orEmpty()
        if (msg.isNotBlank()) return ParsedChunk(error = msg)
    }
    return when (format) {
        "anthropic" -> {
            val type = (root["type"] as? JsonPrimitive)?.content.orEmpty()
            val deltaText = if (type == "content_block_delta") {
                ((root["delta"] as? JsonObject)?.get("text") as? JsonPrimitive)?.content.orEmpty()
            } else ""
            val usage = (root["usage"] as? JsonObject) ?: ((root["message"] as? JsonObject)?.get("usage") as? JsonObject)
            val inTok = (usage?.get("input_tokens") as? JsonPrimitive)?.intOrNull ?: 0
            val outTok = (usage?.get("output_tokens") as? JsonPrimitive)?.intOrNull ?: 0
            ParsedChunk(delta = deltaText, promptTokens = inTok, completionTokens = outTok)
        }
        "google" -> {
            val candidates = root["candidates"] as? JsonArray
            val first = candidates?.firstOrNull() as? JsonObject
            val parts = (first?.get("content") as? JsonObject)?.get("parts") as? JsonArray
            val text = parts?.mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.content }?.joinToString("").orEmpty()
            val usage = root["usageMetadata"] as? JsonObject
            val inTok = (usage?.get("promptTokenCount") as? JsonPrimitive)?.intOrNull ?: 0
            val outTok = (usage?.get("candidatesTokenCount") as? JsonPrimitive)?.intOrNull ?: 0
            ParsedChunk(delta = text, promptTokens = inTok, completionTokens = outTok)
        }
        else -> {
            val choices = root["choices"] as? JsonArray
            val first = choices?.firstOrNull() as? JsonObject
            val deltaObj = first?.get("delta") as? JsonObject
            val content = (deltaObj?.get("content") as? JsonPrimitive)?.content.orEmpty()
            val usage = root["usage"] as? JsonObject
            val inTok = (usage?.get("prompt_tokens") as? JsonPrimitive)?.intOrNull ?: 0
            val outTok = (usage?.get("completion_tokens") as? JsonPrimitive)?.intOrNull ?: 0
            ParsedChunk(delta = content, promptTokens = inTok, completionTokens = outTok)
        }
    }
}

private data class NonStreamResult(val text: String, val promptTokens: Int, val completionTokens: Int)

private fun parseNonStreamingResponse(format: String, json: String): NonStreamResult {
    val root = runCatching { PKJson.parseToJsonElement(json).jsonObject }.getOrNull() ?: return NonStreamResult("", 0, 0)
    return when (format) {
        "anthropic" -> {
            val content = root["content"] as? JsonArray
            val text = content?.mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.content }?.joinToString("").orEmpty()
            val usage = root["usage"] as? JsonObject
            NonStreamResult(
                text = text,
                promptTokens = (usage?.get("input_tokens") as? JsonPrimitive)?.intOrNull ?: 0,
                completionTokens = (usage?.get("output_tokens") as? JsonPrimitive)?.intOrNull ?: 0,
            )
        }
        "google" -> {
            val candidates = root["candidates"] as? JsonArray
            val first = candidates?.firstOrNull() as? JsonObject
            val parts = (first?.get("content") as? JsonObject)?.get("parts") as? JsonArray
            val text = parts?.mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.content }?.joinToString("").orEmpty()
            val usage = root["usageMetadata"] as? JsonObject
            NonStreamResult(
                text = text,
                promptTokens = (usage?.get("promptTokenCount") as? JsonPrimitive)?.intOrNull ?: 0,
                completionTokens = (usage?.get("candidatesTokenCount") as? JsonPrimitive)?.intOrNull ?: 0,
            )
        }
        else -> {
            val choices = root["choices"] as? JsonArray
            val first = choices?.firstOrNull() as? JsonObject
            val message = first?.get("message") as? JsonObject
            val text = (message?.get("content") as? JsonPrimitive)?.content.orEmpty()
            val usage = root["usage"] as? JsonObject
            NonStreamResult(
                text = text,
                promptTokens = (usage?.get("prompt_tokens") as? JsonPrimitive)?.intOrNull ?: 0,
                completionTokens = (usage?.get("completion_tokens") as? JsonPrimitive)?.intOrNull ?: 0,
            )
        }
    }
}

private fun extractErrorMessage(body: String): String {
    if (body.isBlank()) return ""
    val root = runCatching { PKJson.parseToJsonElement(body).jsonObject }.getOrNull()
    val nested = (root?.get("error") as? JsonObject)?.get("message") as? JsonPrimitive
    val top = root?.get("message") as? JsonPrimitive
    val errStr = root?.get("error") as? JsonPrimitive
    return (nested?.content ?: top?.content ?: errStr?.content ?: "").take(220)
}
