package com.pixelgig.pixkey

import android.content.Context
import android.content.Intent
import me.rerere.ai.provider.CustomHeader
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.ProviderSetting
import com.pixelgig.pixkey.RouteActivity
import com.pixelgig.pixkey.data.datastore.Settings
import com.pixelgig.pixkey.data.datastore.SettingsStore
import com.pixelgig.pixkey.data.db.AppDatabase
import java.util.UUID
import kotlin.uuid.Uuid

/**
 * Links one credential record to the native chat client by stable ID. The vault record is the
 * single source of truth for key/base URL/model metadata; native chat providers are updated from it.
 */
object NativeBridge {
    fun nativeProviderUuid(record: CredentialRecord): Uuid =
        Uuid.parse(UUID.nameUUIDFromBytes("pixkey-cred:${record.id}".toByteArray()).toString())

    fun linkedNativeProviderUuid(record: CredentialRecord): Uuid? =
        record.linkedProviderId.takeIf { it.isNotBlank() }?.let { runCatching { Uuid.parse(it) }.getOrNull() }

    fun findNativeProvider(settings: Settings, record: CredentialRecord): ProviderSetting.ApiKey? {
        val linked = linkedNativeProviderUuid(record)?.let { id -> settings.providers.firstOrNull { it.id == id } }
        val byId = linked ?: settings.providers.firstOrNull { it.id == nativeProviderUuid(record) }
        val candidate = byId ?: settings.providers.filterIsInstance<ProviderSetting.ApiKey>().firstOrNull {
            it.apiKey.isNotBlank() && it.apiKey == record.apiKey
        }
        return candidate as? ProviderSetting.ApiKey
    }

    /** Idempotent import of native chat provider keys into the vault (records are linked by ID). */
    suspend fun importNativeProviders(settingsStore: SettingsStore, dao: CredentialDao, now: Long = System.currentTimeMillis()): Int {
        val settings = settingsStore.awaitLoaded()
        var inserted = 0
        for (provider in settings.providers.filterIsInstance<ProviderSetting.ApiKey>()) {
            if (provider.apiKey.isBlank()) continue
            val id = UUID.nameUUIDFromBytes("pixkey-native:${provider.id}".toByteArray()).toString()
            if (dao.get(id) != null) continue
            val apiFormat = when (provider) {
                is ProviderSetting.Google -> "google"
                is ProviderSetting.Claude -> "anthropic"
                else -> "openai"
            }
            val headers = provider.customHeaders.joinToString("\n") { "${it.name}: ${it.value}" }
            val models = provider.models.map { it.modelId }.filter { it.isNotBlank() }.distinct()
            val details = CredentialDetails(
                url = provider.baseUrl,
                headers = headers,
                apiFormat = apiFormat,
                model = models.firstOrNull().orEmpty(),
                models = models,
                importedFrom = "0.3.1-native",
                lastRefresh = now,
            )
            val record = CredentialRecord(
                id = id,
                provider = provider.name.ifBlank { "Provider" },
                label = provider.name.ifBlank { "Provider" },
                apiKey = provider.apiKey,
                email = "",
                apiFormat = apiFormat,
                modelIds = models.joinToString("\n"),
                createdAt = now,
                updatedAt = now,
                linkedProviderId = provider.id.toString(),
                details = details.encode(),
            )
            dao.put(record.toEntity())
            inserted++
        }
        return inserted
    }

    /** Import native chat usage history into measured usage (idempotent). */
    suspend fun importNativeUsage(db: AppDatabase, usageDao: UsageDao, credentials: List<CredentialRecord>): Int {
        val linked = credentials.mapNotNull { rec ->
            linkedNativeProviderUuid(rec)?.let { id -> id.toString() to rec }
        }.toMap()
        if (linked.isEmpty()) return 0
        val records = runCatching { db.usageRecordDao().since(0L) }.getOrDefault(emptyList())
        val entities = records.mapNotNull { u ->
            val providerId = u.providerId ?: return@mapNotNull null
            val cred = linked[providerId] ?: return@mapNotNull null
            UsageEntity(
                externalKey = "native:${u.id}",
                credentialId = cred.id,
                provider = cred.provider,
                model = u.modelName ?: u.modelId ?: "",
                timestamp = u.createdAt,
                promptTokens = u.promptTokens,
                completionTokens = u.completionTokens,
                cachedTokens = u.cachedTokens,
                source = "measured-native-chat",
                ttftMs = null,
                totalMs = null,
            )
        }
        if (entities.isNotEmpty()) usageDao.insertIgnore(entities)
        return entities.size
    }

    /** Update the linked native chat provider after a vault credential edit or rotation. */
    suspend fun syncRecordToNative(
        settingsStore: SettingsStore,
        record: CredentialRecord,
        forceModel: String? = null,
        now: Long = System.currentTimeMillis(),
    ): Uuid? {
        val d = parseDetails(record.details)
        val providerId = linkedNativeProviderUuid(record) ?: nativeProviderUuid(record)
        val metaModel = forceModel?.takeIf { it.isNotBlank() }
            ?: d.model.ifBlank { d.models.firstOrNull().orEmpty() }
        var resultUuid: Uuid? = null
        settingsStore.update { s ->
            val existing = s.providers.firstOrNull { it.id == providerId }
            if (existing == null && record.apiKey.isBlank()) return@update s
            val models = buildModels(existing?.models.orEmpty(), d, metaModel, forceModel = forceModel)
            val provider: ProviderSetting.ApiKey = buildProvider(record, d, providerId, models, existing)
            val providers = if (existing == null) s.providers + provider else s.providers.map { if (it.id == providerId) provider else it }
            val targetModel = models.firstOrNull { it.modelId == metaModel } ?: models.firstOrNull()
            resultUuid = targetModel?.id
            s.copy(
                providers = providers,
                chatModelId = targetModel?.id ?: s.chatModelId,
                fastModelId = targetModel?.id ?: s.fastModelId,
                assistants = s.assistants.map { assistant ->
                    if (assistant.id == s.assistantId && targetModel != null) {
                        assistant.copy(chatModelId = targetModel.id)
                    } else assistant
                },
            )
        }
        return resultUuid
    }

    /**
     * Syncs all enabled Vault credentials (including anonymous/keyless HTTPS endpoints like Kilo)
     * into [SettingsStore] so Playground always authenticates with the user's real entries.
     */
    suspend fun syncAllRecordsToNative(settingsStore: SettingsStore, records: List<CredentialRecord>) {
        val usable = records.filter {
            it.enabled && (it.apiKey.isNotBlank() || isValidHttpsUrl(it.baseUrl().trim()))
        }
        if (usable.isEmpty()) return
        settingsStore.update { s ->
            var providers = s.providers.map { p ->
                // Never leave the legacy built-in trial provider enabled when real Vault entries exist.
                if (p.id == com.pixelgig.pixkey.data.datastore.SEAN_AI_PROVIDER_ID && p is ProviderSetting.OpenAI) {
                    p.copy(enabled = false, apiKey = "")
                } else p
            }
            var firstPreferredModelId: Uuid? = null
            for (record in usable) {
                val d = parseDetails(record.details)
                val providerId = linkedNativeProviderUuid(record) ?: nativeProviderUuid(record)
                val existing = providers.firstOrNull { it.id == providerId }
                val metaModel = d.model.ifBlank { d.models.firstOrNull().orEmpty() }
                val models = buildModels(existing?.models.orEmpty(), d, metaModel)
                val provider = buildProvider(record, d, providerId, models, existing)
                providers = if (existing == null) providers + provider else providers.map { if (it.id == providerId) provider else it }
                if (firstPreferredModelId == null) {
                    firstPreferredModelId = (models.firstOrNull { it.modelId == metaModel } ?: models.firstOrNull())?.id
                }
            }
            val currentIsUsable = providers.any { p ->
                p.enabled && p is ProviderSetting.ApiKey &&
                    (p.apiKey.isNotBlank() || isValidHttpsUrl(p.baseUrl)) &&
                    p.models.any { it.id == s.chatModelId }
            }
            val targetModelId = if (currentIsUsable) s.chatModelId else (firstPreferredModelId ?: s.chatModelId)
            val fastIsUsable = providers.any { p ->
                p.enabled && p is ProviderSetting.ApiKey &&
                    (p.apiKey.isNotBlank() || isValidHttpsUrl(p.baseUrl)) &&
                    p.models.any { it.id == s.fastModelId }
            }
            s.copy(
                providers = providers,
                chatModelId = targetModelId,
                fastModelId = if (fastIsUsable) s.fastModelId else targetModelId,
                assistants = s.assistants.map { assistant ->
                    if (assistant.id == s.assistantId) {
                        val aCurrentOk = assistant.chatModelId != null && providers.any { p ->
                            p.enabled && p is ProviderSetting.ApiKey &&
                                (p.apiKey.isNotBlank() || isValidHttpsUrl(p.baseUrl)) &&
                                p.models.any { it.id == assistant.chatModelId }
                        }
                        if (!aCurrentOk) assistant.copy(chatModelId = targetModelId) else assistant
                    } else assistant
                },
            )
        }
    }

    private fun buildModels(existing: List<Model>, d: CredentialDetails, preferredModel: String, forceModel: String? = null): List<Model> {
        val wanted = buildList {
            forceModel?.takeIf { it.isNotBlank() }?.let(::add)
            preferredModel.takeIf { it.isNotBlank() }?.let(::add)
            d.models.filter { it.isNotBlank() }.take(200).forEach(::add)
        }.distinct()
        val out = existing.toMutableList()
        for (modelId in wanted) {
            val current = out.firstOrNull { it.modelId == modelId }
            val meta = d.modelMeta[modelId]
            if (current == null) {
                val abilities = buildList {
                    if (meta?.tools == true) add(ModelAbility.TOOL)
                    if (meta?.reasoning == true) add(ModelAbility.REASONING)
                }
                val inputs = buildList {
                    add(Modality.TEXT)
                    if (meta?.vision == true) add(Modality.IMAGE)
                }
                out += Model(
                    modelId = modelId,
                    displayName = modelId,
                    inputModalities = inputs,
                    abilities = abilities,
                    contextLength = meta?.contextLength ?: 1_000_000,
                )
            } else if (meta?.contextLength != null && current.contextLength != meta.contextLength) {
                out[out.indexOf(current)] = current.copy(contextLength = meta.contextLength)
            }
        }
        return out.ifEmpty { listOf(Model(modelId = preferredModel.ifBlank { "default" }, displayName = preferredModel.ifBlank { "default" })) }
    }

    private fun buildProvider(
        record: CredentialRecord,
        d: CredentialDetails,
        providerId: Uuid,
        models: List<Model>,
        existing: ProviderSetting?,
    ): ProviderSetting.ApiKey {
        val name = record.label.ifBlank { record.provider }
        val headers = parseCustomHeaders(d.headers).map { CustomHeader(it.first, it.second) }
        val base = record.baseUrl().trim()
        val cleanKey = record.apiKey.trim()
        val format = d.apiFormat.ifBlank { record.apiFormat }.lowercase()
        return when (format) {
            "google" -> {
                val old = existing as? ProviderSetting.Google ?: ProviderSetting.Google()
                old.copy(id = providerId, name = name, enabled = record.enabled, apiKey = cleanKey, baseUrl = "https://generativelanguage.googleapis.com/v1beta", models = models, customHeaders = headers)
            }
            "anthropic" -> {
                val old = existing as? ProviderSetting.Claude ?: ProviderSetting.Claude()
                old.copy(id = providerId, name = name, enabled = record.enabled, apiKey = cleanKey, baseUrl = "https://api.anthropic.com/v1", models = models, customHeaders = headers)
            }
            else -> {
                val old = existing as? ProviderSetting.OpenAI ?: ProviderSetting.OpenAI()
                old.copy(id = providerId, name = name, enabled = record.enabled, apiKey = cleanKey, baseUrl = base.ifBlank { presets[record.provider] ?: presets["Custom"] ?: "https://api.openai.com/v1" }, models = models, customHeaders = headers)
            }
        }
    }

    /**
     * Prepare native chat for the selected credential and model, persist the link, then return the
     * intent to open the full native chat. No extra providers receive the prompt: only this one is set.
     */
    suspend fun prepareChatIntent(
        context: Context,
        settingsStore: SettingsStore,
        dao: CredentialDao,
        record: CredentialRecord,
        modelId: String,
    ): Result<Intent> {
        val chosen = modelId.ifBlank { parseDetails(record.details).model.ifBlank { parseDetails(record.details).models.firstOrNull().orEmpty() } }
        if (chosen.isBlank()) return Result.failure(IllegalStateException("No model selected for this key. Discover models or enter a model ID."))
        if (!record.enabled) return Result.failure(IllegalStateException("This credential is disabled. Enable it before opening Playground."))
        if (record.apiKey.isBlank()) return Result.failure(IllegalStateException("This credential has no API key."))
        val format = parseDetails(record.details).apiFormat.lowercase()
        if (format != "google" && format != "anthropic" && !isValidHttpsUrl(record.baseUrl())) {
            return Result.failure(IllegalStateException("Enter an HTTPS base URL before opening Playground."))
        }
        val d = parseDetails(record.details).copy(model = chosen)
        val updated = record.copy(details = d.encode(), updatedAt = System.currentTimeMillis())
        val providerId = linkedNativeProviderUuid(updated) ?: nativeProviderUuid(updated)
        if (updated.linkedProviderId != providerId.toString()) {
            dao.put(updated.copy(linkedProviderId = providerId.toString()).toEntity())
        }
        // Persist chosen model and key into the one linked native provider only.
        val targetModel = runCatching { syncAndSelectModel(settingsStore, updated, chosen, providerId) }.getOrElse { return Result.failure(it) }
        val intent = Intent(context, RouteActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("pixkey_playground", true)
        }
        return runCatching { targetModel; intent }
    }

    private suspend fun syncAndSelectModel(settingsStore: SettingsStore, record: CredentialRecord, modelId: String, providerId: Uuid): Boolean {
        val d = parseDetails(record.details)
        var ok = false
        settingsStore.update { s ->
            val existing = s.providers.firstOrNull { it.id == providerId }
            val models = buildModels(existing?.models.orEmpty(), d, modelId, forceModel = modelId)
            val provider = buildProvider(record, d, providerId, models, existing)
            val providers = if (existing == null) s.providers + provider else s.providers.map { if (it.id == providerId) provider else it }
            val target = models.firstOrNull { it.modelId == modelId } ?: models.first()
            ok = target.modelId == modelId
            s.copy(
                providers = providers,
                chatModelId = target.id,
                assistants = s.assistants.map { a ->
                    if (a.id == s.assistantId && a.chatModelId != null) a.copy(chatModelId = target.id) else a
                },
            )
        }
        return ok
    }

    fun launch(context: Context, intent: Intent) {
        context.startActivity(intent)
    }
}
