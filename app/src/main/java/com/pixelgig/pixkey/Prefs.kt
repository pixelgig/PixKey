package com.pixelgig.pixkey

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Non-secret application preferences for the PixKey shell. Never store API keys, PIN hashes in
 * plaintext, or vault passphrases here. Secrets use [SecretBox].
 */
class AppPrefs(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("pixkey_app", Context.MODE_PRIVATE)
    private val context = context.applicationContext

    // Every preference write bumps [changes], so theme and screens update without a restart.
    private val _changes = MutableStateFlow(0L)
    val changes: StateFlow<Long> = _changes
    private val changeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _changes.value = _changes.value + 1
    }

    fun notifyChanged() {
        _changes.value = _changes.value + 1
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(changeListener)
    }

    var onboardingDone: Boolean
        get() = prefs.getBoolean("onboarding_done", false)
        set(value) = prefs.edit().putBoolean("onboarding_done", value).apply()
    var lockEnabled: Boolean
        get() = prefs.getBoolean("lock_enabled", false)
        set(value) = prefs.edit().putBoolean("lock_enabled", value).apply()
    var lockTimeout: String
        get() = prefs.getString("lock_timeout", "background") ?: "background"
        set(value) = prefs.edit().putString("lock_timeout", value).apply()
    var authMode: String
        get() = prefs.getString("auth_mode", "biometric") ?: "biometric" // biometric | device | pin
        set(value) = prefs.edit().putString("auth_mode", value).apply()
    var pinHash: String
        get() = prefs.getString("pin_hash", "") ?: ""
        set(value) = prefs.edit().putString("pin_hash", value).apply()
    var pinSalt: String
        get() = prefs.getString("pin_salt", "") ?: ""
        set(value) = prefs.edit().putString("pin_salt", value).apply()

    // Appearance
    var themeMode: String
        get() = prefs.getString("theme_mode", "dark") ?: "dark" // system|light|dark|amoled
        set(value) = prefs.edit().putString("theme_mode", value).apply()
    var accent: String
        get() = prefs.getString("accent", "mint") ?: "mint" // mint|blue|purple|orange|custom
        set(value) = prefs.edit().putString("accent", value).apply()
    var customAccent: String
        get() = prefs.getString("custom_accent", "#00F5C4") ?: "#00F5C4"
        set(value) = prefs.edit().putString("custom_accent", value).apply()
    var materialYou: Boolean
        get() = prefs.getBoolean("material_you", false)
        set(value) = prefs.edit().putBoolean("material_you", value).apply()
    var fontScale: Float
        get() = prefs.getFloat("font_scale", 1.0f)
        set(value) = prefs.edit().putFloat("font_scale", value.coerceIn(0.8f, 1.6f)).apply()
    var density: String
        get() = prefs.getString("density", "comfortable") ?: "comfortable" // compact|comfortable|spacious
        set(value) = prefs.edit().putString("density", value).apply()
    var rounding: String
        get() = prefs.getString("rounding", "large") ?: "large" // small|medium|large
        set(value) = prefs.edit().putString("rounding", value).apply()
    var animations: Boolean
        get() = prefs.getBoolean("animations", true)
        set(value) = prefs.edit().putBoolean("animations", value).apply()
    var navLabels: Boolean
        get() = prefs.getBoolean("nav_labels", true)
        set(value) = prefs.edit().putBoolean("nav_labels", value).apply()
    var launcherIcon: String
        get() = prefs.getString("launcher_icon", "default") ?: "default" // default|alt
        set(value) = prefs.edit().putString("launcher_icon", value).apply()
    var language: String
        get() = prefs.getString("language", "en") ?: "en"
        set(value) = prefs.edit().putString("language", value).apply()

    // Dashboard
    var dashboardView: String
        get() = prefs.getString("dashboard_view", "cards") ?: "cards" // compact|cards|table
        set(value) = prefs.edit().putString("dashboard_view", value).apply()
    var sectionsOrder: String
        get() = prefs.getString("sections_order", DEFAULT_SECTIONS.joinToString(",")) ?: DEFAULT_SECTIONS.joinToString(",")
        set(value) = prefs.edit().putString("sections_order", value).apply()
    var sectionsHidden: String
        get() = prefs.getString("sections_hidden", "") ?: ""
        set(value) = prefs.edit().putString("sections_hidden", value).apply()
    var quotaAlertPercent: Float
        get() = prefs.getFloat("quota_alert_percent", 85f)
        set(value) = prefs.edit().putFloat("quota_alert_percent", value.coerceIn(50f, 99f)).apply()
    var budgetWindow: String
        get() = prefs.getString("budget_window", "monthly") ?: "monthly"
        set(value) = prefs.edit().putString("budget_window", value).apply()
    var autoRefresh: Boolean
        get() = prefs.getBoolean("auto_refresh", false)
        set(value) = prefs.edit().putBoolean("auto_refresh", value).apply()

    // Models
    var favorites: Set<String>
        get() = decodeStringList(prefs.getString("favorite_models", "[]") ?: "[]").toSet()
        set(value) = prefs.edit().putString("favorite_models", encodeStringList(value.toList())).apply()
    var pinned: Set<String>
        get() = decodeStringList(prefs.getString("pinned_models", "[]") ?: "[]").toSet()
        set(value) = prefs.edit().putString("pinned_models", encodeStringList(value.toList())).apply()
    var customModelOrder: List<String>
        get() = decodeStringList(prefs.getString("model_order", "[]") ?: "[]")
        set(value) = prefs.edit().putString("model_order", encodeStringList(value)).apply()
    var selectedModel: String
        get() = prefs.getString("selected_model", "") ?: ""
        set(value) = prefs.edit().putString("selected_model", value).apply()

    // Playground / privacy
    var routing: RoutingConfig
        get() = runCatching { PKJson.decodeFromString(RoutingConfig.serializer(), prefs.getString("routing", "{}") ?: "{}") }
            .getOrDefault(RoutingConfig())
        set(value) = prefs.edit().putString("routing", PKJson.encodeToString(RoutingConfig.serializer(), value)).apply()
    var localMetrics: Boolean
        get() = prefs.getBoolean("local_metrics", false)
        set(value) = prefs.edit().putBoolean("local_metrics", value).apply()
    var hideSecrets: Boolean
        get() = prefs.getBoolean("hide_secrets", true)
        set(value) = prefs.edit().putBoolean("hide_secrets", value).apply()
    var screenSecure: Boolean
        get() = prefs.getBoolean("screen_secure", lockEnabled)
        set(value) = prefs.edit().putBoolean("screen_secure", value).apply()
    var defaultReminders: String
        get() = prefs.getString("default_reminders", "30,7,3,1,0") ?: "30,7,3,1,0"
        set(value) = prefs.edit().putString("default_reminders", value).apply()
    var notificationEnabled: Boolean
        get() = prefs.getBoolean("notification_enabled", true)
        set(value) = prefs.edit().putBoolean("notification_enabled", value).apply()

    // Backups
    var backupDestination: String
        get() = prefs.getString("backup_destination", "folder") ?: "folder" // folder|webdav|drive|onedrive|dropbox|nextcloud
        set(value) = prefs.edit().putString("backup_destination", value).apply()
    var backupFolderUri: String
        get() = prefs.getString("backup_folder_uri", "") ?: ""
        set(value) = prefs.edit().putString("backup_folder_uri", value).apply()
    var webdavUrl: String
        get() = prefs.getString("webdav_url", "") ?: ""
        set(value) = prefs.edit().putString("webdav_url", value).apply()
    var webdavUser: String
        get() = prefs.getString("webdav_user", "") ?: ""
        set(value) = prefs.edit().putString("webdav_user", value).apply()
    var webdavPasswordSealed: String
        get() = prefs.getString("webdav_password_sealed", "") ?: ""
        set(value) = prefs.edit().putString("webdav_password_sealed", value).apply()
    var backupSchedule: String
        get() = prefs.getString("backup_schedule", "manual") ?: "manual" // manual|daily|weekly|monthly
        set(value) = prefs.edit().putString("backup_schedule", value).apply()
    var backupWifiOnly: Boolean
        get() = prefs.getBoolean("backup_wifi_only", true)
        set(value) = prefs.edit().putBoolean("backup_wifi_only", value).apply()
    var backupRetention: Int
        get() = prefs.getInt("backup_retention", 5)
        set(value) = prefs.edit().putInt("backup_retention", value.coerceIn(1, 50)).apply()
    var backupLastSuccess: Long
        get() = prefs.getLong("backup_last_success", 0L)
        set(value) = prefs.edit().putLong("backup_last_success", value).apply()
    var backupLastStatus: String
        get() = prefs.getString("backup_last_status", "Never") ?: "Never"
        set(value) = prefs.edit().putString("backup_last_status", value).apply()
    var backupPasswordSealed: String
        get() = prefs.getString("backup_password_sealed", "") ?: ""
        set(value) = prefs.edit().putString("backup_password_sealed", value).apply()
    var backupSavePassword: Boolean
        get() = prefs.getBoolean("backup_save_password", false)
        set(value) = prefs.edit().putBoolean("backup_save_password", value).apply()

    // Alerts index: anonymous hash -> "expiry|offsets"
    var alertIndex: String
        get() = prefs.getString("alert_index", "{}") ?: "{}"
        set(value) = prefs.edit().putString("alert_index", value).apply()
    var alertFired: String
        get() = prefs.getString("alert_fired", "{}") ?: "{}"
        set(value) = prefs.edit().putString("alert_fired", value).apply()
    var alertLastDate: String
        get() = prefs.getString("alert_last_date", "") ?: ""
        set(value) = prefs.edit().putString("alert_last_date", value).apply()

    fun getFlag(name: String): Boolean = prefs.getBoolean("flag_$name", false)
    fun setFlag(name: String) {
        prefs.edit().putBoolean("flag_$name", true).apply()
    }

    fun syncAlertIndex(records: List<CredentialRecord>, detailsOf: (CredentialRecord) -> CredentialDetails) {
        // Anonymous: only a salted hash of the record id, the expiry date and reminder days.
        val map = mutableMapOf<String, String>()
        for (r in records) {
            if (r.enabled && r.expiry.isNotBlank()) {
                val d = detailsOf(r)
                val hash = sha256Hex("pixkey-alert|" + r.id).take(24)
                map[hash] = r.expiry.trim() + "|" + d.reminders.joinToString(",")
            }
        }
        alertIndex = PKJson.encodeToString(MapSerializer(String.serializer(), String.serializer()), map)
    }

    fun snapshotNonSecret(): Map<String, String> {
        val out = linkedMapOf<String, String>()
        out["themeMode"] = themeMode
        out["accent"] = accent
        out["customAccent"] = customAccent
        out["materialYou"] = materialYou.toString()
        out["fontScale"] = fontScale.toString()
        out["density"] = density
        out["rounding"] = rounding
        out["animations"] = animations.toString()
        out["navLabels"] = navLabels.toString()
        out["dashboardView"] = dashboardView
        out["sectionsOrder"] = sectionsOrder
        out["sectionsHidden"] = sectionsHidden
        out["quotaAlertPercent"] = quotaAlertPercent.toString()
        out["budgetWindow"] = budgetWindow
        out["favoriteModels"] = prefs.getString("favorite_models", "[]") ?: "[]"
        out["pinnedModels"] = prefs.getString("pinned_models", "[]") ?: "[]"
        out["modelOrder"] = prefs.getString("model_order", "[]") ?: "[]"
        out["routing"] = PKJson.encodeToString(RoutingConfig.serializer(), routing)
        out["localMetrics"] = localMetrics.toString()
        out["hideSecrets"] = hideSecrets.toString()
        out["defaultReminders"] = defaultReminders
        out["notificationEnabled"] = notificationEnabled.toString()
        out["lockTimeout"] = lockTimeout
        return out
    }

    fun restoreNonSecret(values: Map<String, String>) {
        values["themeMode"]?.let { themeMode = it }
        values["accent"]?.let { accent = it }
        values["customAccent"]?.let { customAccent = it }
        values["materialYou"]?.let { materialYou = it.toBooleanStrictOrNull() ?: materialYou }
        values["fontScale"]?.let { it.toFloatOrNull()?.let { v -> fontScale = v } }
        values["density"]?.let { density = it }
        values["rounding"]?.let { rounding = it }
        values["animations"]?.let { animations = it.toBooleanStrictOrNull() ?: animations }
        values["navLabels"]?.let { navLabels = it.toBooleanStrictOrNull() ?: navLabels }
        values["dashboardView"]?.let { dashboardView = it }
        values["sectionsOrder"]?.let { sectionsOrder = it }
        values["sectionsHidden"]?.let { sectionsHidden = it }
        values["quotaAlertPercent"]?.let { it.toFloatOrNull()?.let { v -> quotaAlertPercent = v } }
        values["budgetWindow"]?.let { budgetWindow = it }
        values["favoriteModels"]?.let { prefs.edit().putString("favorite_models", it).apply() }
        values["pinnedModels"]?.let { prefs.edit().putString("pinned_models", it).apply() }
        values["modelOrder"]?.let { prefs.edit().putString("model_order", it).apply() }
        values["routing"]?.let { runCatching { routing = PKJson.decodeFromString(RoutingConfig.serializer(), it) } }
        values["localMetrics"]?.let { localMetrics = it.toBooleanStrictOrNull() ?: localMetrics }
        values["hideSecrets"]?.let { hideSecrets = it.toBooleanStrictOrNull() ?: hideSecrets }
        values["defaultReminders"]?.let { defaultReminders = it }
        values["notificationEnabled"]?.let { notificationEnabled = it.toBooleanStrictOrNull() ?: notificationEnabled }
        values["lockTimeout"]?.let { lockTimeout = it }
    }

    private fun encodeStringList(list: List<String>): String =
        PKJson.encodeToString(ListSerializer(String.serializer()), list)
    private fun decodeStringList(raw: String): List<String> =
        runCatching { PKJson.decodeFromString(ListSerializer(String.serializer()), raw) }.getOrDefault(emptyList())

    // Local metrics aggregation
    fun metricsSnapshot(): Map<String, LocalMetricAgg> = synchronized(LOCK) {
        runCatching {
            PKJson.decodeFromString(
                MapSerializer(String.serializer(), LocalMetricAgg.serializer()),
                prefs.getString("local_metrics_data", "{}") ?: "{}",
            )
        }.getOrDefault(emptyMap())
    }

    fun recordMetric(modelId: String, promptTokens: Int, completionTokens: Int, ttftMs: Long?, totalMs: Long?, ok: Boolean) {
        if (!localMetrics || modelId.isBlank()) return
        synchronized(LOCK) {
            val current = metricsSnapshot().toMutableMap()
            val old = current[modelId] ?: LocalMetricAgg(modelId)
            current[modelId] = old.copy(
                samples = old.samples + 1,
                ok = old.ok + if (ok) 1 else 0,
                ttftMsSum = old.ttftMsSum + (ttftMs ?: 0).toDouble(),
                totalMsSum = old.totalMsSum + (totalMs ?: 0).toDouble(),
                completionTokens = old.completionTokens + completionTokens,
                promptTokens = old.promptTokens + promptTokens,
                lastUsedAt = System.currentTimeMillis(),
            )
            prefs.edit().putString(
                "local_metrics_data",
                PKJson.encodeToString(MapSerializer(String.serializer(), LocalMetricAgg.serializer()), current),
            ).apply()
        }
    }

    fun clearMetrics() {
        prefs.edit().remove("local_metrics_data").apply()
    }

    private fun sealedBox(): SecretBox = SecretBox(context)

    fun setWebdavPassword(plain: String) {
        webdavPasswordSealed = if (plain.isBlank()) "" else runCatching { sealedBox().seal(plain) }.getOrDefault("")
    }
    fun getWebdavPassword(): String =
        if (webdavPasswordSealed.isBlank()) "" else runCatching { sealedBox().open(webdavPasswordSealed) }.getOrDefault("")

    fun setBackupPassword(plain: String) {
        backupPasswordSealed = if (plain.isBlank()) "" else runCatching { sealedBox().seal(plain, "pixkey-backup-pw") }.getOrDefault("")
    }
    fun getBackupPassword(): String =
        if (backupPasswordSealed.isBlank()) "" else runCatching { sealedBox().open(backupPasswordSealed, "pixkey-backup-pw") }.getOrDefault("")

    companion object {
        val DEFAULT_SECTIONS = listOf("budgets", "routing", "models", "alerts", "usage")
        private val LOCK = Any()
    }
}

/** AES-GCM box backed by a non-exportable Android Keystore key. Used for optional WebDAV/backup passwords. */
class SecretBox(context: Context) {
    private val alias = "pixkey.prefs.box.v1"
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(): SecretKey {
        if (!keyStore.containsAlias(alias)) {
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            gen.init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            gen.generateKey()
        }
        return keyStore.getKey(alias, null) as SecretKey
    }

    fun seal(plain: String, aad: String = "pixkey-prefs"): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val out = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(out)
    }

    fun open(sealed: String, aad: String = "pixkey-prefs"): String {
        val bytes = Base64.getDecoder().decode(sealed)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }
}

/** Hook used by the native UsageRecorder to feed opt-in local metrics without storing secrets. */
object PixMetricsHook {
    @Volatile
    private var prefs: AppPrefs? = null

    fun init(context: Context) {
        if (prefs == null) prefs = AppPrefs(context)
    }

    fun record(modelId: String, promptTokens: Int, completionTokens: Int, ttftMs: Long?, totalMs: Long?, ok: Boolean) {
        runCatching { prefs?.recordMetric(modelId, promptTokens, completionTokens, ttftMs, totalMs, ok) }
    }
}

fun pinHash(pin: String, saltHex: String): String {
    val salt = hexToBytes(saltHex)
    val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)
    return try {
        javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            .joinToString("") { "%02x".format(it) }
    } finally {
        spec.clearPassword()
    }
}

fun newSaltHex(): String {
    val bytes = ByteArray(16)
    java.security.SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it) }
}

private fun hexToBytes(hex: String): ByteArray {
    if (hex.length % 2 != 0) return ByteArray(0)
    return ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}

fun isDeviceSecure(context: Context): Boolean {
    val km = context.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
    return km.isDeviceSecure
}

fun sdkAtLeast(api: Int): Boolean = Build.VERSION.SDK_INT >= api
