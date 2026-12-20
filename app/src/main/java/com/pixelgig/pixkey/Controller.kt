package com.pixelgig.pixkey

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.pixelgig.pixkey.RouteActivity
import com.pixelgig.pixkey.data.datastore.Settings
import com.pixelgig.pixkey.data.datastore.SettingsStore
import com.pixelgig.pixkey.data.db.AppDatabase
import com.pixelgig.pixkey.data.sync.BackupManager
import org.koin.core.context.GlobalContext
import java.util.UUID

class PixController(private val activity: FragmentActivity, val prefs: AppPrefs) {
    private val vault = Vault(activity)
    val settingsStore: SettingsStore by lazy { GlobalContext.get().get() }
    val appDatabase: AppDatabase by lazy { GlobalContext.get().get() }
    val backupManager: BackupManager by lazy { GlobalContext.get().get() }
    private val settings: Settings get() = settingsStore.settingsFlow.value

    var unlocked by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var refreshing by mutableStateOf(false)
    var records by mutableStateOf(emptyList<CredentialRecord>())
    var usage by mutableStateOf(emptyList<UsageEvent>())
    var message by mutableStateOf("")
    var lastUpdate by mutableStateOf(0L)
    var offline by mutableStateOf(false)
    var keyLost by mutableStateOf(false)
    var errors by mutableStateOf(emptyList<String>())
    var nativeSettings by mutableStateOf<Settings?>(null)
    var lastRefreshNote by mutableStateOf("")
    var pinPromptTitle by mutableStateOf<String?>(null)
    var pinPromptError by mutableStateOf("")
    private var pinPromptAction: (() -> Unit)? = null
    private var pinPromptIsVerifyOnly = true

    var pendingPinSetup by mutableStateOf(false)
    var pendingOnboardingAction by mutableStateOf("")

    private var db: VaultDatabase? = null
    private var generation = 0
    private var prompt: BiometricPrompt? = null
    private var backgroundAt = 0L
    private var lockJob: Job? = null
    private var idleJob: Job? = null
    private var lastInteraction = 0L
    private var clipboardLabel: String? = null
    private var clipboardJob: Job? = null
    var pinFailures by mutableStateOf(0)
    var pinLockedUntil by mutableStateOf(0L)
    var onboardingDone by mutableStateOf(prefs.onboardingDone)
    var uiTick by mutableStateOf(0)
    var requestedTab by mutableStateOf<String?>(null)

    // Built-in Playground state (embeds polished ChatPage inside PixKey MainShell).
    var playgroundConversationId by mutableStateOf(kotlin.uuid.Uuid.random().toString())
    var playgroundCredentialId by mutableStateOf<String?>(null)
    var playgroundModelId by mutableStateOf("")
    var playgroundMessages by mutableStateOf<List<PlaygroundMessage>>(emptyList())
    var playgroundStreaming by mutableStateOf(false)
    var playgroundSystemPrompt by mutableStateOf("")
    var playgroundTemperature by mutableStateOf(0.7f)
    var playgroundMaxTokens by mutableStateOf(0)
    private var playgroundJob: Job? = null

    fun bump() {
        prefs.notifyChanged()
        uiTick++
    }

    init {
        applySecureFlag()
        runCatching { scheduleAlerts(activity) }
        runCatching { BackupOps.schedule(activity, prefs) }
    }

    fun applySecureFlag() {
        if (prefs.screenSecure) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    // ------------------------------------------------------------------
    // Onboarding and authentication
    // ------------------------------------------------------------------

    fun completeOnboardingWithoutLock() {
        prefs.lockEnabled = false
        prefs.screenSecure = false
        prefs.onboardingDone = true
        onboardingDone = true
        applySecureFlag()
        bump()
        openVaultDirect()
    }

    fun requestEnableLockOnboarding(pin: String? = null) {
        if (pin != null) {
            prefs.pinSalt = newSaltHex()
            prefs.pinHash = pinHash(pin, prefs.pinSalt)
            prefs.authMode = "pin"
            prefs.lockEnabled = true
            prefs.screenSecure = true
            prefs.onboardingDone = true
            onboardingDone = true
            applySecureFlag()
            bump()
            openVaultDirect()
            return
        }
        if (!isDeviceSecure(activity)) {
            message = "Set a device PIN, pattern or password in Android Settings first, or use an app PIN."
            return
        }
        authenticate("Turn on app lock", "Confirm it is you to protect the vault") {
            prefs.authMode = if (prefs.authMode == "device") "device" else "biometric"
            prefs.lockEnabled = true
            prefs.screenSecure = true
            prefs.onboardingDone = true
            onboardingDone = true
            applySecureFlag()
            bump()
            openVaultDirect()
        }
    }

    fun unlockRequested() {
        if (busy) return
        if (!prefs.lockEnabled) {
            openVaultDirect()
            return
        }
        if (prefs.authMode == "pin" && prefs.pinHash.isNotBlank()) return // PIN UI handles this
        if (!isDeviceSecure(activity)) {
            message = "Set a device PIN, pattern or password in Android Settings first."
            return
        }
        authenticate("Unlock PixKey", "Use your device screen lock") {
            openVaultDirect()
        }
    }

    fun verifyPin(pin: String, onSuccess: () -> Unit) {
        val now = System.currentTimeMillis()
        if (now < pinLockedUntil) {
            pinPromptError = "Too many attempts. Wait ${((pinLockedUntil - now) / 1000) + 1}s."
            return
        }
        val ok = prefs.pinHash.isNotBlank() && pinHash(pin, prefs.pinSalt) == prefs.pinHash
        if (ok) {
            pinFailures = 0
            pinPromptError = ""
            onSuccess()
        } else {
            pinFailures++
            pinPromptError = "Wrong PIN."
            if (pinFailures >= 5) {
                pinLockedUntil = now + 30_000
                pinFailures = 0
                pinPromptError = "Too many wrong PINs. Wait 30 seconds."
            }
        }
    }

    fun openVaultDirect() {
        if (busy) return
        busy = true
        val current = ++generation
        activity.lifecycleScope.launch {
            var opened: VaultDatabase? = null
            try {
                opened = withContext(Dispatchers.IO) { vault.open() }
                if (current != generation) { opened.close(); vault.close(); return@launch }
                db = opened
                opened = null
                refreshNativeLink()
                val imported = withContext(Dispatchers.IO) {
                    var count = 0
                    if (!prefs.getFlag("native_initial_import")) {
                        count = runCatching { NativeBridge.importNativeProviders(settingsStore, db!!.credentials()) }.getOrDefault(0)
                        if (count >= 0) prefs.setFlag("native_initial_import")
                    }
                    runCatching {
                        NativeBridge.importNativeUsage(appDatabase, db!!.usage(), db!!.credentials().all().map { it.toRecord() })
                    }
                    count
                }
                val recs = withContext(Dispatchers.IO) { db!!.credentials().all().map { it.toRecord() } }
                val ev = withContext(Dispatchers.IO) { db!!.usage().all().map { it.toEvent() } }
                records = recs
                usage = ev
                withContext(Dispatchers.IO) { vault.syncMetadata(recs) }
                runCatching { NativeBridge.syncAllRecordsToNative(settingsStore, recs) }
                runCatching { rescheduleAlertsNow(activity) }
                keyLost = false
                unlocked = true
                errors = emptyList()
                lastUpdate = System.currentTimeMillis()
                lastInteraction = System.currentTimeMillis()
                if (imported > 0) lastRefreshNote = "Imported $imported provider key(s) from chat."
            } catch (e: VaultKeyLostException) {
                keyLost = true
                message = e.message ?: "Vault key unavailable."
                vault.close()
            } catch (e: Exception) {
                message = "Unable to open the vault. ${redactSecrets(e.message ?: e.javaClass.simpleName, emptyList())}"
                vault.close()
            } finally {
                opened?.close()
                if (current == generation) busy = false
            }
        }
    }

    private fun refreshNativeLink() {
        nativeSettings = settingsStore.settingsFlow.value
    }

    fun resetVault() {
        scopeLaunch {
            withContext(Dispatchers.IO) {
                vault.close()
                val dbFile = activity.getDatabasePath("pixkey.db")
                dbFile.delete()
                java.io.File(dbFile.path + "-wal").delete()
                java.io.File(dbFile.path + "-shm").delete()
                activity.getDatabasePath("pixkey.db.pre-upgrade").delete()
                activity.getSharedPreferences("vault_wrapper", Context.MODE_PRIVATE).edit().clear().commit()
            }
            keyLost = false
            message = "The vault was reset. Restore a backup or add keys again."
            openVaultDirect()
        }
    }

    fun lock() {
        generation++
        prompt?.cancelAuthentication()
        prompt = null
        lockJob?.cancel()
        idleJob?.cancel()
        db?.close()
        db = null
        vault.close()
        unlocked = false
        busy = false
        records = emptyList()
        usage = emptyList()
        pinPromptTitle = null
        pinPromptAction = null
    }

    fun authenticate(title: String, subtitle: String, onSuccess: () -> Unit) {
        val current = generation
        val allowed = when {
            prefs.authMode == "device" -> Authenticators.DEVICE_CREDENTIAL
            else -> Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL
        }
        val availability = BiometricManager.from(activity).canAuthenticate(allowed)
        if (availability != BiometricManager.BIOMETRIC_SUCCESS) {
            message = when (availability) {
                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "No strong biometric or screen lock is enrolled. Set one in Android Settings."
                BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "This device has no suitable screen lock."
                else -> "Screen lock is not available right now."
            }
            return
        }
        prompt?.cancelAuthentication()
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(allowed)
        prompt = BiometricPrompt(activity, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (current == generation) onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (current == generation) {
                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON && errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_CANCELED) {
                        message = errString.toString()
                    }
                }
            }
        })
        prompt?.authenticate(builder.build())
    }

    /** Fresh authentication for plaintext secrets. PIN mode asks for the app PIN. */
    fun authenticateFresh(title: String, onSuccess: () -> Unit) {
        if (prefs.lockEnabled && prefs.authMode == "pin" && prefs.pinHash.isNotBlank()) {
            showPinPrompt(title) { onSuccess() }
            return
        }
        if (!isDeviceSecure(activity)) {
            message = "Set a device screen lock before exporting plaintext secrets."
            return
        }
        authenticate(title, "Confirm it is you") { onSuccess() }
    }

    fun showPinPrompt(title: String, onSuccess: () -> Unit) {
        pinPromptTitle = title
        pinPromptError = ""
        pinPromptAction = onSuccess
    }

    fun submitPinPrompt(pin: String) {
        val action = pinPromptAction ?: return
        verifyPin(pin) {
            pinPromptTitle = null
            pinPromptAction = null
            action()
        }
    }

    fun dismissPinPrompt() {
        pinPromptTitle = null
        pinPromptAction = null
        pinPromptError = ""
    }

    // ------------------------------------------------------------------
    // Lock state settings
    // ------------------------------------------------------------------

    fun enableLock(authMode: String, pin: String? = null) {
        fun apply() {
            if (authMode == "pin") {
                if (pin.isNullOrBlank() || pin.length < 4) {
                    message = "Enter a PIN of at least 4 digits."
                    return
                }
                prefs.pinSalt = newSaltHex()
                prefs.pinHash = pinHash(pin, prefs.pinSalt)
            }
            if (authMode != "pin" && !isDeviceSecure(activity)) {
                message = "Set a device screen lock in Android Settings first, or use an app PIN."
                return
            }
            prefs.authMode = authMode
            prefs.lockEnabled = true
            prefs.screenSecure = true
            applySecureFlag()
            val ok = vault.swapLockState(true)
            message = if (ok) "App lock turned on. Storage was rewrapped with the locked Keystore slot." else "Could not rewrap vault storage. Unlock and try again."
            if (!ok) prefs.lockEnabled = false
        }
        if (authMode == "pin") apply()
        else authenticate("Turn on app lock", "Confirm it is you") { apply() }
    }

    fun disableLock() {
        fun apply() {
            prefs.lockEnabled = false
            prefs.screenSecure = false
            applySecureFlag()
            val ok = vault.swapLockState(false)
            message = if (ok) "App lock turned off. Storage was rewrapped with the open Keystore slot." else "Could not rewrap vault storage. App lock stays on."
            if (!ok) {
                prefs.lockEnabled = true
                prefs.screenSecure = true
                applySecureFlag()
            }
            prefs.authMode = "biometric"
        }
        authenticateFresh("Turn off app lock") { apply() }
    }

    fun changeTimeout(value: String) {
        prefs.lockTimeout = value
    }

    fun changePin(newPin: String) {
        if (newPin.length < 4) {
            message = "PIN must have at least 4 digits."
            return
        }
        prefs.pinSalt = newSaltHex()
        prefs.pinHash = pinHash(newPin, prefs.pinSalt)
        prefs.authMode = "pin"
        if (unlocked) vault.swapLockState(prefs.lockEnabled)
        message = "App PIN updated."
    }

    // ------------------------------------------------------------------
    // Lifecycle lock timing
    // ------------------------------------------------------------------

    private fun timeoutMillis(): Long? = when (prefs.lockTimeout) {
        "30s" -> 30_000L
        "1m" -> 60_000L
        "5m" -> 300_000L
        "15m" -> 900_000L
        else -> null
    }

    fun onBackgrounded() {
        if (!unlocked || !prefs.lockEnabled) return
        when (prefs.lockTimeout) {
            "immediate", "background" -> lock()
            "never" -> Unit
            else -> {
                backgroundAt = System.currentTimeMillis()
                lockJob?.cancel()
                lockJob = activity.lifecycleScope.launch {
                    val t = timeoutMillis() ?: return@launch
                    delay(t)
                    if (unlocked && prefs.lockEnabled) lock()
                }
            }
        }
    }

    fun onForegrounded() {
        if (!unlocked || !prefs.lockEnabled) {
            backgroundAt = 0L
            return
        }
        lockJob?.cancel()
        val t = timeoutMillis() ?: return
        if (backgroundAt > 0 && System.currentTimeMillis() - backgroundAt >= t) lock()
        backgroundAt = 0L
        touch()
    }

    fun touch() {
        lastInteraction = System.currentTimeMillis()
        if (!unlocked || !prefs.lockEnabled) return
        val t = timeoutMillis() ?: return
        idleJob?.cancel()
        idleJob = activity.lifecycleScope.launch {
            delay(t)
            if (unlocked && prefs.lockEnabled && System.currentTimeMillis() - lastInteraction >= t) lock()
        }
    }

    // ------------------------------------------------------------------
    // Vault records
    // ------------------------------------------------------------------

    private fun scopeLaunch(block: suspend () -> Unit): Job =
        activity.lifecycleScope.launch { runCatching { block() }.onFailure { message = redactSecrets(it.message ?: "Operation failed", listOf()) } }

    private suspend fun reload() {
        val database = db ?: return
        val recs = withContext(Dispatchers.IO) { database.credentials().all().map { it.toRecord() } }
        val ev = withContext(Dispatchers.IO) { database.usage().all().map { it.toEvent() } }
        records = recs
        usage = ev
        withContext(Dispatchers.IO) { vault.syncMetadata(recs) }
        runCatching { rescheduleAlertsNow(activity) }
    }

    fun saveRecord(input: CredentialRecord, rotating: Boolean = false, onDone: () -> Unit = {}) {
        val database = db ?: return
        scopeLaunch {
            val now = System.currentTimeMillis()
            val old = records.firstOrNull { it.id == input.id }
            val providerId = NativeBridge.linkedNativeProviderUuid(input) ?: NativeBridge.nativeProviderUuid(input)
            var updated = input.copy(
                createdAt = old?.createdAt ?: input.createdAt.takeIf { it > 0 } ?: now,
                updatedAt = now,
                linkedProviderId = input.linkedProviderId.ifBlank { providerId.toString() },
            )
            val oldD = old?.let { parseDetails(it.details) }
            val newD = parseDetails(updated.details)
            val credentialChanged = old != null && (
                old.apiKey != updated.apiKey || old.baseUrl() != updated.baseUrl() || oldD?.headers != newD.headers
                )
            if (credentialChanged || rotating) {
                // Health is reset on rotation or credential change. Metadata, notes and preferences stay.
                updated = updated.copy(
                    details = newD.copy(
                        status = "", statusKind = "unknown", checkedAt = 0L, refreshError = "",
                        rateLimits = emptyList(), live = "",
                        quotas = newD.quotas.filter { it.source.lowercase() != "live" },
                    ).encode()
                )
            }
            withContext(Dispatchers.IO) { database.credentials().put(updated.toEntity()) }
            if (updated.apiKey.isNotBlank()) {
                val override = if (rotating) old?.apiKey else null
                val syncResult = runCatching {
                    if (override == null || override == updated.apiKey) {
                        NativeBridge.syncRecordToNative(settingsStore, updated)
                    } else {
                        NativeBridge.syncRecordToNative(settingsStore, updated)
                    }
                }
                if (syncResult.isFailure) {
                    errors = errors + "Saved in vault, but native chat link failed: ${redactSecrets(syncResult.exceptionOrNull()?.message ?: "", listOf(updated.apiKey))}"
                }
            }
            reload()
            message = if (rotating) "Key replaced. Health reset and reminders rescheduled." else "Saved."
            onDone()
        }
    }

    fun deleteRecord(record: CredentialRecord, onDone: () -> Unit = {}) {
        val database = db ?: return
        scopeLaunch {
            withContext(Dispatchers.IO) { database.credentials().remove(record.toEntity()) }
            reload()
            message = "Vault entry deleted. Reminders rescheduled."
            onDone()
        }
    }

    fun toggleFavorite(record: CredentialRecord) = updateRecord(record) { it.copy(favorite = !it.favorite) }
    fun togglePinned(record: CredentialRecord) = updateRecord(record) { it.copy(pinned = !it.pinned) }
    fun toggleEnabled(record: CredentialRecord) {
        val updated = record.copy(enabled = !record.enabled)
        updateRecord(updated) { it }
        if (parseDetails(record.details).apiFormat.lowercase() in listOf("openai", "google", "anthropic")) {
            scopeLaunch { runCatching { NativeBridge.syncRecordToNative(settingsStore, updated) } }
        }
    }
    fun toggleCredentialFavorite(record: CredentialRecord) = updateRecord(record) { it.copy(favorite = !it.favorite) }

    private fun updateRecord(record: CredentialRecord, transform: (CredentialRecord) -> CredentialRecord) {
        val database = db ?: return
        scopeLaunch {
            val updated = transform(record).copy(updatedAt = System.currentTimeMillis())
            withContext(Dispatchers.IO) { database.credentials().put(updated.toEntity()) }
            reload()
        }
    }

    fun mergeDuplicate(group: List<CredentialRecord>, keep: CredentialRecord) {
        val database = db ?: return
        scopeLaunch {
            withContext(Dispatchers.IO) {
                for (r in group) if (r.id != keep.id) database.credentials().remove(r.toEntity())
            }
            reload()
            message = "Kept one entry and removed ${group.size - 1} duplicate(s)."
        }
    }

    fun refreshCredential(record: CredentialRecord, checkQuota: Boolean = true, onDone: (ProviderCheckResult) -> Unit = {}) {
        val database = db ?: return
        scopeLaunch {
            val result = checkCredential(record, checkQuota)
            val updated = applyCheckResult(record, result)
            withContext(Dispatchers.IO) { database.credentials().put(updated.toEntity()) }
            if (!result.reachable) {
                offline = true
                errors = errors + "${record.label.ifBlank { record.provider }}: ${result.statusText}"
            } else {
                errors = errors.filterNot { it.startsWith(record.label.ifBlank { record.provider } + ":") }
            }
            reload()
            lastUpdate = System.currentTimeMillis()
            onDone(result)
        }
    }

    fun refreshAll() {
        if (refreshing) return
        val database = db ?: return
        refreshing = true
        offline = false
        scopeLaunch {
            var updatedCount = 0
            val newErrors = mutableListOf<String>()
            var anyReachable = false
            for (record in records.filter { it.enabled }) {
                val result = checkCredential(record, checkQuota = true)
                if (result.reachable) {
                    anyReachable = true
                    updatedCount++
                } else {
                    newErrors += "${record.label.ifBlank { record.provider }}: ${result.statusText}"
                }
                val updated = applyCheckResult(record, result)
                withContext(Dispatchers.IO) { database.credentials().put(updated.toEntity()) }
            }
            offline = records.isNotEmpty() && !anyReachable
            errors = newErrors
            reload()
            lastUpdate = System.currentTimeMillis()
            lastRefreshNote = if (offline && records.isNotEmpty()) "Offline · showing cached data" else "Updated $updatedCount of ${records.count { it.enabled }} enabled keys"
            refreshing = false
        }
    }

    fun importFromNative() {
        val database = db ?: return
        scopeLaunch {
            val count = withContext(Dispatchers.IO) {
                NativeBridge.importNativeProviders(settingsStore, database.credentials()) +
                    runCatching { NativeBridge.importNativeUsage(appDatabase, database.usage(), database.credentials().all().map { it.toRecord() }) }.getOrDefault(0)
            }
            reload()
            message = if (count > 0) "Imported $count record(s) from native chat." else "No new native providers or usage to import."
        }
    }

    // ------------------------------------------------------------------
    // Playground (self-contained in PixKey shell)
    // ------------------------------------------------------------------

    fun selectPlaygroundModel(record: CredentialRecord, modelId: String) {
        playgroundCredentialId = record.id
        playgroundModelId = modelId
        prefs.selectedModel = modelId
        bump()
    }

    fun openPlayground(record: CredentialRecord, modelId: String) {
        val chosen = modelId.ifBlank {
            val d = parseDetails(record.details)
            d.model.ifBlank { d.models.firstOrNull().orEmpty() }
        }
        if (chosen.isBlank()) {
            message = "No model selected for this key. Discover models in Vault or enter a model ID."
            return
        }
        if (!record.enabled) {
            message = "This credential is disabled. Enable it in Vault before using Playground."
            return
        }
        if (record.apiKey.isBlank() && !isValidHttpsUrl(record.baseUrl().trim())) {
            message = "This credential has no API key or valid HTTPS base URL."
            return
        }
        selectPlaygroundModel(record, chosen)
        scopeLaunch {
            runCatching {
                val updatedDetails = parseDetails(record.details).copy(model = chosen)
                val updated = record.copy(details = updatedDetails.encode(), updatedAt = System.currentTimeMillis())
                NativeBridge.syncRecordToNative(settingsStore, updated, forceModel = chosen)
                nativeSettings = settingsStore.settingsFlow.value
            }
        }
        requestedTab = "Playground"
    }

    fun openRoutedPlayground() {
        val detailsMap = records.associate { it.id to parseDetails(it.details) }
        val rows = buildModelRows(records, { detailsMap[it.id] ?: CredentialDetails() }, prefs.favorites, prefs.pinned, usage)
        val decision = chooseRoute(rows, prefs.metricsSnapshot(), prefs.routing, prefs.selectedModel.takeIf { it.isNotBlank() })
        val modelId = decision.modelId
        if (modelId == null) {
            requestedTab = "Playground"
            message = decision.reason
            return
        }
        val row = rows.firstOrNull { it.meta.id == modelId }
        val offer = row?.offers?.firstOrNull { it.credentialId == decision.credentialId } ?: row?.offers?.firstOrNull { it.enabled }
        val record = records.firstOrNull { it.id == offer?.credentialId }
        if (record == null) {
            requestedTab = "Playground"
            message = "Selected provider is not available."
            return
        }
        openPlayground(record, modelId)
    }

    fun sendPlaygroundMessage(prompt: String, record: CredentialRecord, modelId: String) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty() || playgroundStreaming) return
        val userMsg = PlaygroundMessage(role = "user", content = trimmed)
        val assistantMsg = PlaygroundMessage(
            role = "assistant",
            content = "",
            modelId = modelId,
            provider = record.label.ifBlank { record.provider },
            streaming = true,
        )
        val historyForRequest = playgroundMessages + userMsg
        playgroundMessages = historyForRequest + assistantMsg
        startPlaygroundStream(record, modelId, historyForRequest, assistantMsg.id)
    }

    fun regeneratePlaygroundLast(record: CredentialRecord, modelId: String) {
        if (playgroundStreaming) return
        val lastUserIdx = playgroundMessages.indexOfLast { it.role == "user" }
        if (lastUserIdx < 0) return
        val historyForRequest = playgroundMessages.take(lastUserIdx + 1)
        val assistantMsg = PlaygroundMessage(
            role = "assistant",
            content = "",
            modelId = modelId,
            provider = record.label.ifBlank { record.provider },
            streaming = true,
        )
        playgroundMessages = historyForRequest + assistantMsg
        startPlaygroundStream(record, modelId, historyForRequest, assistantMsg.id)
    }

    fun stopPlaygroundGeneration() {
        playgroundJob?.cancel()
        playgroundJob = null
        playgroundStreaming = false
        playgroundMessages = playgroundMessages.map { if (it.streaming) it.copy(streaming = false) else it }
    }

    fun clearPlaygroundChat() {
        stopPlaygroundGeneration()
        playgroundMessages = emptyList()
    }

    private fun startPlaygroundStream(
        record: CredentialRecord,
        modelId: String,
        historyForRequest: List<PlaygroundMessage>,
        assistantMsgId: String,
    ) {
        playgroundJob?.cancel()
        playgroundStreaming = true
        val options = PlaygroundRequestOptions(
            systemPrompt = playgroundSystemPrompt,
            temperature = playgroundTemperature,
            maxTokens = playgroundMaxTokens,
        )
        playgroundJob = activity.lifecycleScope.launch {
            val result = streamPlaygroundChat(
                record = record,
                modelId = modelId,
                history = historyForRequest,
                options = options,
                onDelta = { delta ->
                    withContext(Dispatchers.Main.immediate) {
                        playgroundMessages = playgroundMessages.map { msg ->
                            if (msg.id == assistantMsgId) msg.copy(content = msg.content + delta) else msg
                        }
                    }
                },
            )
            playgroundStreaming = false
            result.onSuccess { res ->
                playgroundMessages = playgroundMessages.map { msg ->
                    if (msg.id == assistantMsgId) {
                        msg.copy(
                            content = res.text,
                            ttftMs = res.ttftMs,
                            totalMs = res.totalMs,
                            promptTokens = res.promptTokens,
                            completionTokens = res.completionTokens,
                            streaming = false,
                        )
                    } else msg
                }
                prefs.recordMetric(
                    modelId = modelId,
                    promptTokens = res.promptTokens,
                    completionTokens = res.completionTokens,
                    ttftMs = res.ttftMs,
                    totalMs = res.totalMs,
                    ok = true,
                )
            }.onFailure { err ->
                val errMsg = redactSecrets(err.message ?: "Request failed.", listOf(record.apiKey))
                playgroundMessages = playgroundMessages.map { msg ->
                    if (msg.id == assistantMsgId) msg.copy(error = errMsg, streaming = false) else msg
                }
                prefs.recordMetric(
                    modelId = modelId,
                    promptTokens = 0,
                    completionTokens = 0,
                    ttftMs = null,
                    totalMs = null,
                    ok = false,
                )
            }
        }
    }

    fun copyText(text: String, sensitive: Boolean = true, notice: String = "Copied.") {
        val cm = activity.getSystemService(ClipboardManager::class.java) ?: return
        val label = "pixkey-owned-" + UUID.randomUUID()
        val clip = ClipData.newPlainText(label, text)
        if (sensitive) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        cm.setPrimaryClip(clip)
        if (sensitive) {
            clipboardLabel = label
            clipboardJob?.cancel()
            clipboardJob = activity.lifecycleScope.launch {
                delay(30_000)
                runCatching {
                    if (cm.primaryClipDescription?.label?.toString() == label) cm.clearPrimaryClip()
                }
            }
            message = notice + " Clipboard clears in 30s if unchanged; Android may block clearing in the background."
        } else {
            message = notice
        }
    }

    fun copyModelId(modelId: String) = copyText(modelId, sensitive = false, notice = "Model ID copied.")

    fun setModelEnabled(modelId: String, enabled: Boolean) {
        val database = db ?: return
        scopeLaunch {
            withContext(Dispatchers.IO) {
                for (record in records) {
                    val d = parseDetails(record.details)
                    if (d.models.contains(modelId) || d.modelMeta.containsKey(modelId)) {
                        val disabled = d.disabledModels.toMutableSet()
                        if (enabled) disabled.remove(modelId) else disabled.add(modelId)
                        database.credentials().put(record.copy(details = d.copy(disabledModels = disabled.toList()).encode()).toEntity())
                    }
                }
            }
            reload()
        }
    }

    fun toggleModelFavorite(modelId: String) {
        val set = prefs.favorites.toMutableSet()
        if (!set.add(modelId)) set.remove(modelId)
        prefs.favorites = set
    }

    fun toggleModelPinned(modelId: String) {
        val set = prefs.pinned.toMutableSet()
        if (!set.add(modelId)) set.remove(modelId)
        prefs.pinned = set
    }

    fun moveModel(modelId: String, up: Boolean) {
        val order = prefs.customModelOrder.toMutableList()
        val all = buildModelRows(records, { parseDetails(it.details) }, prefs.favorites, prefs.pinned, usage).map { it.meta.id }
        val base = if (order.isEmpty()) all else (order + all.filter { it !in order })
        val idx = base.indexOf(modelId)
        if (idx < 0) return
        val target = if (up) idx - 1 else idx + 1
        if (target !in base.indices) return
        val mutable = base.toMutableList()
        val tmp = mutable[idx]; mutable[idx] = mutable[target]; mutable[target] = tmp
        prefs.customModelOrder = mutable
    }

    // ------------------------------------------------------------------
    // Backup and restore
    // ------------------------------------------------------------------

    fun backupNow(password: String, includeNativeArchive: Boolean, onResult: (String) -> Unit) {
        scopeLaunch {
            val result = BackupOps.runBackupNow(activity, prefs, records, password, backupManager, includeNativeArchive)
            onResult(result)
        }
    }

    suspend fun decryptBackup(raw: String, password: String): BackupPayload =
        if (raw.trimStart().contains("\"version\":1") || raw.trimStart().contains("\"version\": 1")) {
            withContext(Dispatchers.Default) { openLegacyBackupV1(raw, password) }
        } else BackupOps.decrypt(raw, password)

    fun restore(payload: BackupPayload, replace: Boolean, selection: RestoreSelection, onResult: (String) -> Unit) {
        val database = db ?: return
        scopeLaunch {
            val result = BackupOps.restorePayload(activity, database, payload, replace, selection, backupManager)
            reload()
            onResult(result)
        }
    }

    fun clearMeasuredUsage() {
        val database = db ?: return
        scopeLaunch {
            withContext(Dispatchers.IO) { database.usage().clear() }
            reload()
            message = "Measured usage history cleared."
        }
    }

    fun openNativeScreen(screen: String) {
        val intent = Intent(activity, RouteActivity::class.java).apply {
            putExtra("pixkey_screen", screen)
        }
        activity.startActivity(intent)
    }

    fun currentSettingsSnapshot(): Settings? = nativeSettings

    fun dismissMessage() { message = "" }

    fun refreshNativeSettings() {
        nativeSettings = settingsStore.settingsFlow.value
    }
}
