package com.pixelgig.pixkey

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.pixelgig.pixkey.data.sync.BackupManager
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.TimeUnit

const val BACKUP_WORK_NAME = "pixkey_scheduled_backup"
const val BACKUP_ITERATIONS = 600_000

data class RestoreSelection(
    val credentials: Boolean = true,
    val settings: Boolean = true,
    val usage: Boolean = true,
    val nativeArchive: Boolean = true,
)

object BackupOps {
    private val davClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun timestampName(): String =
        "pixkey-backup-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".json"

    suspend fun buildPayload(
        context: Context,
        records: List<CredentialRecord>,
        prefs: AppPrefs,
        nativeBackup: BackupManager?,
        includeNativeArchive: Boolean,
    ): BackupPayload = withContext(Dispatchers.IO) {
        var archiveB64 = ""
        if (includeNativeArchive) {
            checkNotNull(nativeBackup) { "Chat storage unavailable. Retry the backup after opening Playground." }
            archiveB64 = run {
                val file = nativeBackup.createBackup(includeDatabase = true, includeFiles = false)
                try {
                    Base64.getEncoder().encodeToString(file.readBytes())
                } finally {
                    file.delete()
                }
            }
        }
        BackupPayload(
            version = 2,
            exportedAt = System.currentTimeMillis(),
            appVersion = APP_VERSION_NAME,
            credentials = records,
            settings = prefs.snapshotNonSecret(),
            favorites = prefs.favorites.toList(),
            usage = emptyList(),
            nativeArchiveBase64 = archiveB64,
        )
    }

    suspend fun encrypt(payload: BackupPayload, password: String): String = withContext(Dispatchers.Default) {
        sealBackup(payload, password, BACKUP_ITERATIONS)
    }

    suspend fun decrypt(raw: String, password: String): BackupPayload = withContext(Dispatchers.Default) {
        openBackup(raw, password)
    }

    /** Upload or write an encrypted backup. Returns a short status message. */
    suspend fun saveEncrypted(context: Context, prefs: AppPrefs, encrypted: String, filename: String = timestampName()): String = withContext(Dispatchers.IO) {
        val destination = prefs.backupDestination
        val bytes = encrypted.toByteArray(Charsets.UTF_8)
        when (destination) {
            "webdav" -> {
                val url = prefs.webdavUrl.trim().trimEnd('/')
                if (!isValidHttpsUrl(url)) throw IllegalStateException("WebDAV URL must be HTTPS.")
                val password = prefs.getWebdavPassword()
                val target = "$url/$filename"
                val request = Request.Builder().url(target)
                    .put(bytes.toRequestBody("application/json".toMediaType()))
                    .header("Authorization", Credentials.basic(prefs.webdavUser, password))
                    .build()
                davClient.newCall(request).execute().use { response ->
                    if (response.isRedirect) throw IllegalStateException("Unexpected redirect was blocked.")
                    if (!response.isSuccessful) throw IllegalStateException("WebDAV upload failed (HTTP ${response.code}).")
                }
                runCatching { webdavRetention(prefs, url, prefs.backupRetention) }
                "Uploaded to WebDAV: $filename"
            }
            "folder", "drive", "onedrive", "dropbox", "nextcloud" -> {
                val tree = prefs.backupFolderUri
                if (tree.isBlank()) throw IllegalStateException("Choose a backup folder first.")
                val treeUri = Uri.parse(tree)
                val resolver = context.contentResolver
                val parentDoc = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                val doc = DocumentsContract.createDocument(resolver, parentDoc, "application/json", filename)
                    ?: throw IllegalStateException("Could not create the backup file in the selected folder.")
                resolver.openOutputStream(doc)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: throw IllegalStateException("Could not open the backup file for writing.")
                runCatching { safRetention(context, treeUri, prefs.backupRetention) }
                "Saved backup: $filename"
            }
            else -> throw IllegalStateException("Unknown backup destination.")
        }
    }

    suspend fun runBackupNow(
        context: Context,
        prefs: AppPrefs,
        records: List<CredentialRecord>,
        password: String,
        nativeBackup: BackupManager?,
        includeNativeArchive: Boolean = true,
    ): String {
        if (password.length < 12) return "Backup password must have at least 12 characters."
        return try {
            val payload = buildPayload(context, records, prefs, nativeBackup, includeNativeArchive)
            val encrypted = encrypt(payload, password)
            check(decrypt(encrypted, password) == payload) { "Backup verification failed" }
            val message = saveEncrypted(context, prefs, encrypted)
            prefs.backupLastSuccess = System.currentTimeMillis()
            prefs.backupLastStatus = message
            message
        } catch (e: Exception) {
            val message = "Backup failed: ${redactSecrets(e.message ?: e.javaClass.simpleName, listOf(password))}"
            prefs.backupLastStatus = message
            message
        }
    }

    suspend fun restorePayload(
        context: Context,
        db: VaultDatabase,
        payload: BackupPayload,
        replace: Boolean,
        selection: RestoreSelection,
        nativeBackup: BackupManager?,
    ): String = withContext(Dispatchers.IO) {
        var credCount = 0
        var usageCount = 0
        withContext(Dispatchers.Main) {
            db.withTransaction {
                if (selection.credentials) {
                    if (replace) db.credentials().clear()
                    val entities = payload.credentials.map { it.toEntity() }
                    if (replace) {
                        entities.forEach { db.credentials().put(it) }
                        credCount = entities.size
                    } else {
                        db.credentials().insertBackup(entities)
                        credCount = entities.count { db.credentials().get(it.id) != null }
                    }
                }
                if (selection.usage && payload.usage.isNotEmpty()) {
                    val entities = payload.usage.map {
                        UsageEntity(
                            externalKey = it.key, credentialId = it.credentialId, provider = it.provider,
                            model = it.model, timestamp = it.timestamp, promptTokens = it.promptTokens,
                            completionTokens = it.completionTokens, cachedTokens = it.cachedTokens,
                            source = it.source, ttftMs = it.ttftMs, totalMs = it.totalMs,
                        )
                    }
                    db.usage().insertIgnore(entities)
                    usageCount = entities.size
                }
            }
        }
        if (selection.settings) {
            AppPrefs(context).restoreNonSecret(payload.settings)
        }
        var nativeMsg = ""
        if (selection.nativeArchive && payload.nativeArchiveBase64.isNotBlank() && nativeBackup != null) {
            val tmp = File(context.cacheDir, "pixkey-native-restore.zip")
            runCatching {
                tmp.writeBytes(Base64.getDecoder().decode(payload.nativeArchiveBase64))
                nativeBackup.stageRestore(tmp, includeDatabase = true, includeFiles = false)
                "Native chats/settings staged. Restart PixKey to apply."
            }.onFailure { nativeMsg = "Native archive restore failed: ${it.message}" }.onSuccess { nativeMsg = it }
            tmp.delete()
        }
        val parts = buildList {
            if (selection.credentials) add("$credCount credential(s) ${if (replace) "restored" else "merged"}")
            if (selection.settings) add("settings restored")
            if (selection.usage) add("$usageCount usage row(s)")
            if (nativeMsg.isNotBlank()) add(nativeMsg)
        }
        parts.joinToString(" · ").ifBlank { "Nothing selected" }
    }

    private fun safRetention(context: Context, treeUri: Uri, keep: Int) {
        if (keep <= 0) return
        val resolver = context.contentResolver
        val treeId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId)
        val docs = mutableListOf<Pair<String, String>>() // documentId to name
        resolver.query(childrenUri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val name = c.getString(1)
                if (name.startsWith("pixkey-backup-") && name.endsWith(".json")) docs += id to name
            }
        }
        val sorted = docs.sortedByDescending { it.second }
        for ((id, _) in sorted.drop(keep)) {
            runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, id)) }
        }
    }

    private fun webdavRetention(prefs: AppPrefs, baseUrl: String, keep: Int) {
        if (keep <= 0) return
        val auth = Credentials.basic(prefs.webdavUser, prefs.getWebdavPassword())
        val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:displayname/></d:prop></d:propfind>"""
        val listRequest = Request.Builder().url("$baseUrl/")
            .method("PROPFIND", body.toRequestBody("application/xml".toMediaType()))
            .header("Depth", "1")
            .header("Authorization", auth)
            .build()
        val names = mutableListOf<String>()
        davClient.newCall(listRequest).execute().use { response ->
            if (!response.isSuccessful) return
            val xml = response.body?.string().orEmpty()
            Regex("<[^:>]*:?href>([^<]+)</[^:>]*:?href>").findAll(xml).forEach { m ->
                val href = m.groupValues[1]
                val name = href.substringAfterLast('/')
                if (name.startsWith("pixkey-backup-") && name.endsWith(".json")) names += name
            }
        }
        names.distinct().sortedDescending().drop(keep).forEach { old ->
            runCatching {
                val del = Request.Builder().url("$baseUrl/$old").delete().header("Authorization", auth).build()
                davClient.newCall(del).execute().close()
            }
        }
    }

    fun providerAvailability(context: Context, destination: String): String {
        val pkg = when (destination) {
            "drive" -> "com.google.android.apps.docs"
            "onedrive" -> "com.microsoft.skydrive"
            "dropbox" -> "com.dropbox.android"
            "nextcloud" -> "com.nextcloud.client"
            else -> null
        } ?: return "Local files (Android folder picker)"
        val installed = runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        return if (installed) "App installed · pick a folder through the system picker (direct OAuth not configured)"
        else "App not installed · use the system folder picker or WebDAV (direct OAuth not configured)"
    }

    fun schedule(context: Context, prefs: AppPrefs) {
        val wm = WorkManager.getInstance(context)
        val schedule = prefs.backupSchedule
        if (schedule == "manual") {
            wm.cancelUniqueWork(BACKUP_WORK_NAME)
            return
        }
        val interval = when (schedule) {
            "daily" -> 1L
            "weekly" -> 7L
            "monthly" -> 30L
            else -> 1L
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (prefs.backupWifiOnly && prefs.backupDestination == "webdav") NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<BackupWorker>(interval, TimeUnit.DAYS)
            .setConstraints(constraints)
            .setInitialDelay(1, TimeUnit.HOURS)
            .build()
        wm.enqueueUniquePeriodicWork(BACKUP_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
}

class BackupWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = AppPrefs(context)
        if (prefs.backupSchedule == "manual") return Result.success()
        // Unattended backup never weakens the vault: while app lock is enabled the worker cannot open it.
        if (prefs.lockEnabled) {
            prefs.backupLastStatus = "Skipped: app lock is on. Run a manual backup while unlocked."
            return Result.success()
        }
        if (prefs.backupWifiOnly && !isOnWifi()) {
            prefs.backupLastStatus = "Skipped: waiting for Wi-Fi."
            return Result.success()
        }
        val password = if (prefs.backupSavePassword) prefs.getBackupPassword() else ""
        if (password.length < 12) {
            prefs.backupLastStatus = "Skipped: enable saved backup password for scheduled backups."
            return Result.success()
        }
        val vault = Vault(context)
        return try {
            val db = vault.open()
            try {
                val records = db.credentials().all().map { it.toRecord() }
                val nativeBackup = runCatching {
                    org.koin.core.context.GlobalContext.get().get<BackupManager>()
                }.getOrNull()
                val payload = BackupOps.buildPayload(context, records, prefs, nativeBackup, includeNativeArchive = true)
                val encrypted = BackupOps.encrypt(payload, password)
                val message = BackupOps.saveEncrypted(context, prefs, encrypted)
                prefs.backupLastSuccess = System.currentTimeMillis()
                prefs.backupLastStatus = message
            } finally {
                db.close()
                vault.close()
            }
            Result.success()
        } catch (e: Exception) {
            prefs.backupLastStatus = "Scheduled backup failed: ${redactSecrets(e.message ?: e.javaClass.simpleName, listOf(password))}"
            Result.retry()
        }
    }

    private fun isOnWifi(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }
}
